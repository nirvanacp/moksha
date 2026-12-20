package computer.nirvana.moksha

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/** Only the requested applet's next export may go to Downloads. */
internal class LogExports(private val app: Context, private val start: (Intent) -> Unit) {
    private val saves = mutableSetOf<String>()
    private val main = Handler(Looper.getMainLooper())
    private val mime = "application/x-ndjson"

    fun saveNext(id: String) { saves.add(id) }

    fun deliver(id: String, path: String?) {
        val save = saves.remove(id)
        if (path == null) {
            val action = if (save) "save" else "share"
            Toast.makeText(app, "There is no debug log to $action", Toast.LENGTH_SHORT).show()
            return
        }
        val source = File(path)
        if (save) {
            UserActions.IO.execute {
                val message = try {
                    copyToDownloads(source)
                    "Saved to Downloads as ${source.name}"
                } catch (_: Exception) {
                    "Couldn't save the debug log"
                }
                main.post { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
            }
            return
        }

        val uri = FileProvider.getUriForFile(app, "${app.packageName}.logs", source)
        val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Moksha debug log: $id")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uri)
        start(Intent.createChooser(intent, "Share debug log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun copyToDownloads(source: File) {
        if (Build.VERSION.SDK_INT < 29) {
            val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No Downloads folder")
            val target = File(folder, source.name)
            source.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(app, arrayOf(target.path), arrayOf(mime), null)
            return
        }
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore refused the file")
        try {
            source.inputStream().use { input ->
                val output = resolver.openOutputStream(uri) ?: throw IOException("No Downloads stream")
                output.use { input.copyTo(it) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }
}
