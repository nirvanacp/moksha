package computer.nirvana.moksha

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.UUID
import java.util.function.Consumer

internal class GeneratedFiles(activity: WindowActivity, answer: Consumer<JSONObject?>) {
    private val activity: WindowActivity
    private val answer: Consumer<JSONObject?>
    private val main = Handler(Looper.getMainLooper())
    private val grants: MutableSet<File> = HashSet<File>()
    private var code = 47000
    private var pending: File? = null
    private var token: Long = 0

    init {
        this.activity = activity
        this.answer = answer
        activity.export = this
    }

    fun deliver(action: JSONObject, token: Long) {
        val file = File(action.optString("path"))
        val mime = action.optString("mime")
        try {
            if (action.optBoolean("share")) {
                // The chooser reads after the RPC returns. Move the completed transfer into the read-only grant directory.
                val dir = File(activity.getCacheDir(), "shared-exports/" + UUID.randomUUID())
                if (!dir.mkdirs()) throw IOException()
                val link = File(dir, file.getName())
                try {
                    if (!file.renameTo(link)) throw IOException()
                    val uri = FileProvider.getUriForFile(
                        activity!!,
                        activity.getPackageName() + ".logs",
                        link
                    )
                    val send =
                        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.setClipData(ClipData.newRawUri(file.getName(), uri))
                    activity.startActivity(Intent.createChooser(send, null))
                } catch (failure: Exception) {
                    release(link)
                    throw failure
                }
                grants.add(link)
                main.postDelayed(Runnable { release(link) }, 300000)
                answer.accept(
                    UserActions.done(
                        token,
                        null,
                        null,
                        UserActions.`object`("opened", true)
                    )
                )
            } else {
                this.token = token
                pending = file
                code = if (code == 49999) 47000 else code + 1
                activity.startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                        .putExtra(Intent.EXTRA_TITLE, file.getName()), code
                )
                main.postDelayed(Runnable {
                    if (pending === file) {
                        pending = null
                        fail(token)
                    }
                }, action.optLong("remainingMs"))
            }
        } catch (ignored: Exception) {
            pending = null
            fail(token)
        }
    }

    fun result(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != code || pending == null) return false
        val file = pending
        val current = token
        pending = null
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            answer.accept(
                UserActions.done(
                    current,
                    null,
                    null,
                    UserActions.`object`("saved", false)
                )
            )
            return true
        }
        val uri = data.getData()
        UserActions.IO.execute(Runnable {
            if ("content" != uri!!.getScheme()) {
                fail(current)
                return@Runnable
            }
            try {
                FileInputStream(file).use { input ->
                    activity.getContentResolver().openOutputStream(uri, "wt").use { output ->
                        if (output == null) throw IOException()
                        val bytes = ByteArray(65536)
                        var n: Int
                        while ((input.read(bytes).also { n = it }) >= 0) {
                            if (!file!!.exists()) throw IOException()
                            output.write(bytes, 0, n)
                        }
                    }
                }
            } catch (ignored: Exception) {
                fail(current)
                return@Runnable
            }
            answer.accept(
                UserActions.done(
                    current,
                    null,
                    null,
                    UserActions.`object`("saved", true)
                )
            )
        })
        return true
    }

    private fun fail(token: Long) {
        answer.accept(
            UserActions.done(
                token,
                "FILE_UNAVAILABLE",
                "File delivery failed",
                null
            )
        )
    }

    private fun release(link: File) {
        grants.remove(link)
        link.delete()
        link.parentFile?.delete()
    }

    fun clear() {
        pending = null
        for (link in HashSet<File>(grants)) release(link)
    }
}
