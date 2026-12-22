package computer.nirvana.moksha.runtime

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Only APK assets can supply code. A caller cannot choose a file or a caller ID. */
internal class PackagedServelet(context: Context, private val applet: String, private val name: String) : LocalService {
    private val app = context.applicationContext
    private val database by lazy {
        val key = MessageDigest.getInstance("SHA-256").digest((applet + "\u0000" + name).toByteArray())
            .joinToString("") { "%02x".format(it) }
        File(app.noBackupFilesDir, "service-$key.sqlite").absolutePath
    }

    override fun call(operation: String, arguments: Any): JSONObject {
        require(operation == "request" && arguments is JSONObject)
        val raw = arguments.toString()
        val cached = JSONObject(request(database, applet, raw, byteArrayOf()))
        val result = if (cached.optBoolean("load")) {
            val bytes = app.assets.open(asset(name)).use { source ->
                require(source.available() in 1..MAX_MODULE)
                source.readBytes().also { require(it.size in 1..MAX_MODULE) }
            }
            val expected = app.assets.open(digestAsset(name)).use {
                require(it.available() == 64)
                it.readBytes().toString(Charsets.US_ASCII)
            }
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            require(actual == expected) { "Packaged service integrity check failed" }
            DebugRuns.current(app.packageName)?.event(DebugLayer.SERVICE, DebugStage.LOAD, bytes = bytes.size)
            check(!Thread.currentThread().isInterrupted)
            JSONObject(request(database, applet, raw, bytes))
        } else cached
        val errors = result.optInt("guestErrors")
        result.remove("guestErrors")
        if (errors > 0 || result.has("transportError")) {
            DebugRuns.current(app.packageName)?.event(DebugLayer.SERVICE, DebugStage.ERROR, count = errors)
        }
        require(result.has("status") && result.has("body"))
        return result
    }

    companion object {
        const val MAX_MODULE = 32 * 1024 * 1024
        fun digestAsset(name: String) = asset(name) + ".sha256"
        fun asset(name: String): String {
            require(name.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")))
            return "moksha-services/$name.wasm"
        }

        @JvmStatic private external fun request(database: String, caller: String, raw: String, bytes: ByteArray): String
    }
}
