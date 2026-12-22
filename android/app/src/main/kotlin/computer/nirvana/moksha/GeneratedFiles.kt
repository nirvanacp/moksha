package computer.nirvana.moksha

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.function.Consumer

/** The native host owns the input file. Only finished exports receive a temporary read grant. */
internal class GeneratedFiles(
    private val activity: WindowActivity,
    private val answer: Consumer<JSONObject?>
) {
    private val main = Handler(Looper.getMainLooper())
    private val grants = mutableSetOf<File>()
    private var code = 47000
    private var pending: File? = null
    private var token = 0L
    private var timeout: Runnable? = null
    @Volatile private var generation = 0L

    init { activity.export = this }

    fun deliver(action: JSONObject, token: Long) {
        val file = File(action.optString("path"))
        val mime = action.optString("mime")
        if (!file.isFile || pending != null) return fail(token)
        try {
            if (action.optBoolean("share")) {
                share(file, mime)
                answer.accept(UserActions.done(token, null, null, JSONObject().put("opened", true)))
                return
            }
            this.token = token
            pending = file
            code = if (code == 49999) 47000 else code + 1
            val deadline = Runnable {
                if (pending === file) {
                    resetPicker()
                    fail(token)
                }
            }
            timeout = deadline
            main.postDelayed(deadline, action.getLong("remainingMs"))
            activity.startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).putExtra(Intent.EXTRA_TITLE, file.name), code
            )
        } catch (_: Exception) {
            resetPicker()
            fail(token)
        }
    }

    private fun share(file: File, mime: String) {
        val dir = File(activity.cacheDir, "shared-exports/" + UUID.randomUUID())
        if (!dir.mkdirs()) throw IOException()
        val link = File(dir, file.name)
        try {
            if (!file.renameTo(link)) throw IOException()
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".logs", link)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(file.name, uri)
            activity.startActivity(Intent.createChooser(send, null))
        } catch (failure: Exception) {
            release(link)
            throw failure
        }
        grants.add(link)
        main.postDelayed({ release(link) }, 300000)
    }

    fun result(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        val file = pending ?: return false
        if (requestCode != code) return false
        val current = token
        val owner = generation
        resetPicker()
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            saved(current, false)
            return true
        }
        if (uri.scheme != "content") {
            fail(current)
            return true
        }
        val resolver = activity.applicationContext.contentResolver
        UserActions.IO.execute {
            if (owner != generation) return@execute
            val success = try {
                file.inputStream().use { input ->
                    if (generation != owner) return@execute
                    resolver.openOutputStream(uri, "wt").use { output ->
                        if (output == null) throw IOException()
                        val bytes = ByteArray(65536)
                        while (true) {
                            val count = input.read(bytes)
                            if (count < 0) break
                            if (owner != generation || !file.exists()) throw IOException()
                            output.write(bytes, 0, count)
                        }
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
            main.post {
                if (owner == generation) {
                    if (success) saved(current, true) else fail(current)
                }
            }
        }
        return true
    }

    private fun resetPicker() {
        pending = null
        timeout?.let(main::removeCallbacks)
        timeout = null
    }

    private fun saved(token: Long, saved: Boolean) =
        answer.accept(UserActions.done(token, null, null, JSONObject().put("saved", saved)))

    private fun fail(token: Long) =
        answer.accept(UserActions.done(token, "FILE_UNAVAILABLE", "File delivery failed", null))

    private fun release(link: File) {
        grants.remove(link)
        link.delete()
        link.parentFile?.delete()
    }

    fun clear() {
        generation++
        resetPicker()
        main.removeCallbacksAndMessages(null)
        grants.toList().forEach(::release)
    }
}
