package computer.nirvana.moksha

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile

/**
 * The shell's side of an applet's debug log: which applets have it on, and the shell events it
 * records. The host writes the file. The preference `debugLog:<appletId>` holds the time the user
 * turned the log on; the log turns off on its own `ON_MS` later. Call sites check `any` first, so a
 * log that is off costs one field read.
 */
internal object DebugLog {
    val ON_MS: Long = 7L * 24 * 60 * 60 * 1000

    /** A shared copy is for the share sheet that just used it; later starts delete it. */
    private val SHARED_MS = 24L * 60 * 60 * 1000
    private const val PREFIX = "debugLog:"

    /** Whether any applet's log is on. */
    @Volatile
    var any: Boolean = false
    private val applets: MutableSet<String?> = ConcurrentHashMap.newKeySet<String?>()

    /** The applets that have log files, so a settings row never lists a directory. */
    private val written: MutableSet<String?> = ConcurrentHashMap.newKeySet<String?>()
    private var runtime: MokshaRuntime? = null

    /** Right after `attach`, before any window opens an applet: tells the host which applets log, turns expired logs off and deletes old shared copies. */
    fun start(runtime: MokshaRuntime) {
        DebugLog.runtime = runtime
        val state = state(runtime.app)
        for (entry in state.getAll().entries) {
            if (!entry.key.startsWith(PREFIX)) continue
            val appletId = entry.key.substring(PREFIX.length)
            if (expired(entry.value)) state.edit().remove(entry.key).apply()
            else {
                applets.add(appletId)
                runtime.send(switchEvent(appletId, true))
            }
        }
        any = !applets.isEmpty()
        val files = runtime.app.getFilesDir()
        val cache = runtime.app.getCacheDir()
        UserActions.IO.execute(Runnable {
            // A log that was turned off keeps its files, so every applet's folder counts.
            val logs = File(files, "logs").listFiles()
            for (applet in if (logs == null) arrayOfNulls<File>(0) else logs) {
                val names = applet!!.list()
                if (names != null && names.size > 0) written.add(applet.getName())
            }
            val shared = File(cache, "shared-logs").listFiles()
            val now = System.currentTimeMillis()
            for (file in if (shared == null) arrayOfNulls<File>(0) else shared) if (now - file!!.lastModified() > SHARED_MS) file.delete()
        })
    }

    /** The applet opens: a log on for longer than `ON_MS` turns off. */
    fun opened(appletId: String?) {
        val runtime = runtime ?: return
        if (!applets.contains(appletId)) return
        val state = state(runtime.app)
        if (!expired(state.getAll().get(PREFIX + appletId))) return
        state.edit().remove(PREFIX + appletId).apply()
        applets.remove(appletId)
        any = !applets.isEmpty()
        // The host is running the command that opened the applet; it hears this right after.
        val event = switchEvent(appletId, false)
        runtime.main.post(Runnable { runtime.send(event) })
    }

    fun on(appletId: String?): Boolean {
        return applets.contains(appletId)
    }

    /**
     * The user's switch, from the UI thread outside any host command. The host hears it at once,
     * so the reload the caller sends next gives the applet's pages the new limit.
      */
    fun set(context: Context, appletId: String?, on: Boolean) {
        val state = state(context)
        if (on) state.edit().putLong(PREFIX + appletId, System.currentTimeMillis()).apply()
        else state.edit().remove(PREFIX + appletId).apply()
        if (on) applets.add(appletId)
        else applets.remove(appletId)
        any = !applets.isEmpty()
        runtime?.send(switchEvent(appletId, on))
    }

    /** Whether the applet has log files to share: files found at startup, or a line recorded since. */
    fun exists(appletId: String?): Boolean {
        return written.contains(appletId)
    }

    /** The host deleted the applet's log files. */
    fun deleted(appletId: String?) {
        written.remove(appletId)
    }

    /** A removed or erased applet's switch goes with it; the host deletes its files. */
    fun forget(context: Context, appletId: String?) {
        state(context).edit().remove(PREFIX + appletId).apply()
        applets.remove(appletId)
        written.remove(appletId)
        any = !applets.isEmpty()
    }

    /**
     * Records one shell event for the applet when its log is on. `fields` are name and value
     * pairs. The event goes to the host after the work under way, since the host may be the caller.
      */
    fun log(appletId: String?, ev: String?, vararg fields: Any?) {
        val runtime = runtime ?: return
        if (!any || appletId == null || !applets.contains(appletId)) return
        try {
            val entry = JSONObject().put("t", System.currentTimeMillis()).put("ev", ev)
            if (fields.size > 0) {
                val d = JSONObject()
                var i = 0
                while (i + 1 < fields.size) {
                    d.put(
                        fields[i].toString(),
                        if (fields[i + 1] == null) JSONObject.NULL else fields[i + 1]
                    )
                    i += 2
                }
                entry.put("d", d)
            }
            val event = Bridge.event("log").put("appletId", appletId).put("entry", entry)
            written.add(appletId)
            runtime.main.post(Runnable { runtime.send(event) })
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /** Records the event for the applet, or, with a null id, for every applet whose log is on. */
    fun logTo(appletId: String?, ev: String?, vararg fields: Any?) {
        if (appletId != null) {
            log(appletId, ev, *fields)
            return
        }
        for (applet in applets) log(applet, ev, *fields)
    }

    private fun switchEvent(appletId: String?, on: Boolean): JSONObject {
        try {
            return Bridge.event("debugLog").put("appletId", appletId).put("on", on)
        } catch (error: JSONException) {
            throw IllegalStateException(error)
        }
    }

    private fun expired(since: Any?): Boolean {
        return since !is Long || System.currentTimeMillis() - since > ON_MS
    }

    private fun state(context: Context): SharedPreferences {
        return context.getSharedPreferences("hacklet-shell", Context.MODE_PRIVATE)
    }
}
