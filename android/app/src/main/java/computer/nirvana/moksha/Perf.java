package computer.nirvana.moksha;

import android.os.Process;
import android.os.SystemClock;
import android.os.Trace;
import android.util.Log;
import java.util.HashMap;
import java.util.Map;

/**
 * Debug switches, read from `adb shell setprop debug.moksha.<name> <value>` before the app starts.
 * Unset properties keep the normal behavior. Automatic hang checks are on by default.
 * Set hang_probe to off before debugging JavaScript at a breakpoint.
 *
 * perf.trace: 1 logs each host dispatch with its duration under the tag MokshaPerf, marks the
 *             shell's message handling as trace sections, and logs `firstEmit <appletId>` when
 *             an applet's screens get their first watch value (`android/tools/bench.mjs` cold reads it).
 * activity:   off keeps every covered website awake, as before the host chose activity levels.
 * ui_profile: off keeps the applet's screens in the websites' WebView profile and renderer.
 * light:      off lets covered websites load images, as before light pages.
 * webview_startup: off starts the WebView engine on the main thread at its first use, instead of
 *             on a background thread when the first window opens.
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
final class Perf {
    private Perf() {}

    static final String TAG = "MokshaPerf";
    private static final Map<String, String> VALUES = new HashMap<>();

    /** Reads a switch once: the properties are set before the app starts, and a read reflects. */
    private static String get(String name) {
        return VALUES.computeIfAbsent(name, Perf::read);
    }

    private static String read(String name) {
        try {
            Object value = Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                .invoke(null, "debug.moksha." + name);
            return String.valueOf(value).trim();
        } catch (ReflectiveOperationException | RuntimeException error) {
            return "";
        }
    }

    private static final boolean TRACE = "1".equals(get("perf.trace"));

    static boolean trace() { return TRACE; }

    static void mark(String name) {
        if (TRACE) log("launch " + name + " " + (SystemClock.uptimeMillis() - Process.getStartUptimeMillis()));
    }

    static Span span(String name) { return TRACE ? new Span(name) : null; }

    static Span span(String name, String role) { return TRACE ? new Span(role + "." + name) : null; }

    static final class Span implements AutoCloseable {
        private final String name;

        Span(String name) {
            this.name = name;
            mark(name + ".start");
            Trace.beginSection("moksha." + name);
        }

        @Override public void close() {
            Trace.endSection();
            mark(name + ".end");
        }
    }

    static void level(Views.Page page, String level) {
        if (TRACE && page.isContext()) log("view.activity " + page.ref.optString("appletId") + " " + page.role + " " + level);
    }

    static boolean activityOff() { return "off".equals(get("activity")); }

    static boolean uiProfileOff() { return "off".equals(get("ui_profile")); }

    static boolean lightOff() { return "off".equals(get("light")); }

    static boolean webViewStartUpOff() { return "off".equals(get("webview_startup")); }

    static boolean frameProbe() { return TRACE && "on".equals(get("frame_probe")); }

    static boolean lightRegistry() { return "on".equals(get("light_registry")); }

    static boolean activateEarly() { return "on".equals(get("activate_early")); }

    static boolean websiteFirst() { return "on".equals(get("website_first")); }

    static boolean preconnect() { return "on".equals(get("preconnect")); }

    static boolean earlyStart() { return "on".equals(get("early_start")); }

    static boolean awakeClip() { return "on".equals(get("awake_clip")); }

    static boolean hangProbe() { return !"off".equals(get("hang_probe")); }

    static boolean storeOff() { return "off".equals(get("store")); }

    static void log(String message) { Log.i(TAG, SystemClock.uptimeMillis() + " " + message); }
}
