package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import computer.nirvana.moksha.browser.engine.MokshaEngine
import java.util.WeakHashMap

/** Stable storage IDs. A missing override follows the installed applet's current default. */
enum class BrowserEngine(val id: String, val title: String, val debug: DebugEngine,
                         val supportsPageFiles: Boolean, val supportsOutsideLinks: Boolean) {
    WEBVIEW("webview", "Android System WebView", DebugEngine.WEBVIEW, true, true),
    GECKO("gecko", "GeckoView", DebugEngine.GECKO, false, false)
}

object MokshaSettings {
    private const val ENGINE = "moksha.browserEngine"
    private const val DEBUG = "moksha.debugMode"
    private fun store(context: Context) = context.getSharedPreferences("moksha.settings", Context.MODE_PRIVATE)
    @Suppress("DEPRECATION")
    private fun defaults(context: Context) =
        context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData

    /** The engine that a window opened now would use. GeckoView needs the installed Moksha. */
    @JvmStatic fun engine(context: Context): BrowserEngine = chosenEngine(context).let {
        if (it == BrowserEngine.GECKO && MokshaEngine.state(context) != MokshaEngine.State.READY) BrowserEngine.WEBVIEW
        else it
    }

    /** The person's choice, or the applet's default. It stays while GeckoView is unavailable. */
    internal fun chosenEngine(context: Context): BrowserEngine {
        val choice = store(context).all[ENGINE]
        return BrowserEngine.entries.find { it.id == choice } ?: defaultEngine(context)
    }

    internal fun defaultEngine(context: Context): BrowserEngine {
        val declared = defaults(context)?.getString(ENGINE)
        return BrowserEngine.entries.find { it.id == declared }
            ?: BrowserEngine.WEBVIEW
    }

    /** Offer a bounded recording on launch. Recording always requires explicit consent. */
    @JvmStatic fun debugMode(context: Context): Boolean =
        store(context).all[DEBUG] as? Boolean ?: defaults(context)?.getBoolean(DEBUG) ?: false

    internal fun engineOverride(context: Context) = store(context).contains(ENGINE)
    internal fun debugOverride(context: Context) = store(context).contains(DEBUG)

    /** Optional starter control. Applets can open the same panel from their own menus. */
    @JvmStatic fun gear(activity: Activity) = android.widget.Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
        text = "⚙︎"
        textSize = 26f
        contentDescription = "Moksha Settings"
        val size = (48 * resources.displayMetrics.density).toInt()
        minimumWidth = size
        minimumHeight = size
        minWidth = size
        minHeight = size
        setPadding(0, 0, 0, 0)
        setOnClickListener { show(activity) }
    }

    private val activities = WeakHashMap<Activity, Unit>()
    internal fun register(activity: Activity) { activities[activity] = Unit }

    @JvmStatic fun select(activity: Activity, engine: BrowserEngine?) {
        val before = engine(activity)
        store(activity).edit().putString(ENGINE, engine?.id).apply()
        if (before == engine(activity)) return
        DebugRuns.current(activity.packageName)?.close()
        (activities.keys.toList() + activity).distinct().forEach {
            if (!it.isDestroyed && !it.isFinishing) it.recreate()
        }
    }

    @JvmStatic fun setDebugMode(context: Context, enabled: Boolean?) {
        val edit = store(context).edit()
        if (enabled == null) edit.remove(DEBUG) else edit.putBoolean(DEBUG, enabled)
        edit.apply()
    }

    @JvmStatic fun show(activity: Activity) {
        DebugControls.install(activity)
        DebugControls.showSettings(activity)
    }
}
