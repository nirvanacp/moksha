package computer.nirvana.moksha.legacy

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.SecretKey

/**
 * Moves what Moksha 0.10.0 and earlier saved under the retired framework's name to the current names.
 * It runs once per process, before anything opens a setting or the database. Each step moves one file
 * and skips it when the new one exists, so a stopped run continues at the next start.
 */
internal object LegacyStorage {
    private const val TAG = "MokshaLegacy"
    private const val KEY = "hacklet-service-key"
    private const val SERVICES = "hacklet-services"

    /** Under the app's files. The write-ahead log moves before its database, never after it. */
    private val files = listOf(
        "hacklet.sqlite3-wal" to "moksha.sqlite3-wal",
        "hacklet.sqlite3-shm" to "moksha.sqlite3-shm",
        "hacklet.sqlite3" to "moksha.sqlite3",
        "hacklet" to "moksha",
        "hacklet-fetch" to "moksha-fetch",
        "hacklet-bundled" to "moksha-bundled"
    )
    private val preferences = listOf("shell", "notifications", "settings", "site-grants")

    /** `reseal` encrypts a service token with the current key. */
    fun migrate(context: Context, open: (String, SecretKey) -> String, reseal: (String) -> String) {
        for ((from, to) in files) move(File(context.filesDir, from), File(context.filesDir, to))
        val saved = File(context.dataDir, "shared_prefs")
        for (name in preferences) for (suffix in listOf(".xml.bak", ".xml"))
            move(File(saved, "hacklet-$name$suffix"), File(saved, "moksha-$name$suffix"))
        if (File(saved, "$SERVICES.xml").exists() || File(saved, "$SERVICES.xml.bak").exists()) try {
            services(context, open, reseal)
        } catch (error: Exception) {
            // The Keystore can refuse for a while. The old settings stay for the next start.
            Log.w(TAG, "Service connections were not moved: ${error.javaClass.simpleName}")
        }
    }

    private fun move(from: File, to: File) {
        if (!from.exists() || to.exists()) return
        // A failure stops the start: opening an empty database here would hide the saved one.
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    /** A Keystore key cannot be renamed, so each token is opened with the old key and sealed with the new one. */
    private fun services(context: Context, open: (String, SecretKey) -> String, reseal: (String) -> String) {
        val old = context.getSharedPreferences(SERVICES, Context.MODE_PRIVATE)
        val current = context.getSharedPreferences("moksha-services", Context.MODE_PRIVATE)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(KEY, null) as SecretKey?
        val editor = current.edit()
        for ((name, value) in old.all) {
            if (current.contains(name) || value !is String) continue
            editor.putString(name, if (key != null && name.endsWith("/token") && value.isNotEmpty()) reseal(open(value, key)) else value)
        }
        if (!editor.commit()) return
        context.deleteSharedPreferences(SERVICES)
        if (key != null) store.deleteEntry(KEY)
    }
}
