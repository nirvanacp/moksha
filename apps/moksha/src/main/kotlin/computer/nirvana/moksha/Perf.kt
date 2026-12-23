package computer.nirvana.moksha

import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import java.lang.AutoCloseable
import java.util.function.Function

/**
 * Debug switches, read from `adb shell setprop debug.moksha.<name> <value>` before the app starts.
 * Unset properties keep the normal behavior. Automatic hang checks are on by default.
 * Set hang_probe to off before debugging JavaScript at a breakpoint.
 *
 * perf.trace: 1 logs each host dispatch with its duration under the tag MokshaPerf, marks the
 * shell's message handling as trace sections, and logs `firstEmit <appletId>` when
 * an applet's screens get their first watch value (`tools/verification/bench.mjs` cold reads it).
 * activity:   off keeps every covered website awake, as before the host chose activity levels.
 * ui_profile: off keeps the applet's screens in the websites' WebView profile and renderer.
 * light:      off lets covered websites load images, as before light pages.
 * webview_startup: off starts the WebView engine on the main thread at its first use, instead of
 * on a background thread when the first window opens.
 * frame_probe: on samples WebView animation callbacks for three seconds per level under perf.trace.
 * light_registry: on tries a single typed parse for current installs.
 * activate_early: on starts fresh windows at creation.
 * website_first: on creates the first website before the foreground on fresh starts.
 * preconnect: on warms the first website connection when WebView supports it.
 * early_start: on asks for WebView and loads the host library in the main application process.
 * awake_clip: on clips an awake covered WebView to one pixel for comparison.
 * hang_probe: off disables automatic renderer checks.
 * store:      off makes the host keep no cached watch values; live values arrive as before.
 */
internal object Perf {
    const val TAG: String = "MokshaPerf"
    private val VALUES: MutableMap<String?, String> = HashMap<String?, String>()

    /** Reads a switch once: the properties are set before the app starts, and a read reflects. */
    private fun get(name: String?): String {
        return VALUES.computeIfAbsent(name) { Perf.read(it) }
    }

    private fun read(name: String?): String {
        try {
            val value =
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, "debug.moksha." + name)
            return value?.toString()?.trim().orEmpty()
        } catch (error: ReflectiveOperationException) {
            return ""
        } catch (error: RuntimeException) {
            return ""
        }
    }

    private val TRACE = "1" == get("perf.trace")

    fun trace(): Boolean {
        return TRACE
    }

    fun mark(name: String?) {
        if (TRACE) log("launch " + name + " " + (SystemClock.uptimeMillis() - Process.getStartUptimeMillis()))
    }

    fun span(name: String?): Span? {
        return if (TRACE) Span(name) else null
    }

    fun span(name: String?, role: String?): Span? {
        return if (TRACE) Span(role + "." + name) else null
    }

    fun level(page: Views.Page, level: String?) {
        if (TRACE && page.isContext()) log("view.activity " + page.ref.optString("appletId") + " " + page.role + " " + level)
    }

    fun activityOff(): Boolean {
        return "off" == get("activity")
    }

    fun uiProfileOff(): Boolean {
        return "off" == get("ui_profile")
    }

    fun lightOff(): Boolean {
        return "off" == get("light")
    }

    fun webViewStartUpOff(): Boolean {
        return "off" == get("webview_startup")
    }

    fun frameProbe(): Boolean {
        return TRACE && "on" == get("frame_probe")
    }

    fun lightRegistry(): Boolean {
        return "on" == get("light_registry")
    }

    fun activateEarly(): Boolean {
        return "on" == get("activate_early")
    }

    fun websiteFirst(): Boolean {
        return "on" == get("website_first")
    }

    fun preconnect(): Boolean {
        return "on" == get("preconnect")
    }

    fun earlyStart(): Boolean {
        return "on" == get("early_start")
    }

    fun awakeClip(): Boolean {
        return "on" == get("awake_clip")
    }

    fun hangProbe(): Boolean {
        return "off" != get("hang_probe")
    }

    fun storeOff(): Boolean {
        return "off" == get("store")
    }

    fun log(message: String?) {
        Log.i(TAG, SystemClock.uptimeMillis().toString() + " " + message)
    }

    internal class Span(private val name: String?) : AutoCloseable {
        init {
            mark(name + ".start")
            Trace.beginSection("moksha." + name)
        }

        override fun close() {
            Trace.endSection()
            mark(name + ".end")
        }
    }
}
