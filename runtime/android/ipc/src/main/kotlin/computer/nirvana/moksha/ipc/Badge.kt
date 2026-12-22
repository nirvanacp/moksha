package computer.nirvana.moksha.ipc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** The Moksha badge on a Lite applet's icon. Its manifest declares two launcher aliases, and one is enabled. */
object Badge {
    const val SHOW = "show"
    const val HIDE = "hide"
    private const val AUTHORITY = ".moksha.badge"

    fun badged(name: String) = ComponentName(name, "computer.nirvana.moksha.launcher.Badged")
    fun plain(name: String) = ComponentName(name, "computer.nirvana.moksha.launcher.Plain")

    /** The installed Lite applets built for the Moksha that calls this. */
    fun applets(context: Context): List<String> {
        val pm = context.packageManager
        val mode = if (context.packageName.endsWith(".dev")) "developer" else "release"
        return pm.queryIntentContentProviders(Intent("computer.nirvana.moksha.action.BADGE"), 0)
            .map { it.providerInfo.packageName }.distinct().filter { name ->
                shown(pm, name) != null && runCatching {
                    pm.getResourcesForApplication(name).assets.open("moksha-runtime.txt")
                        .bufferedReader().use { it.readLine() }
                }.getOrNull() == mode
            }
    }

    /** Null when the applet was built without the two aliases. */
    @Suppress("DEPRECATION")
    fun shown(pm: PackageManager, name: String): Boolean? = try {
        pm.getActivityInfo(badged(name), PackageManager.MATCH_DISABLED_COMPONENTS)
        pm.getActivityInfo(plain(name), PackageManager.MATCH_DISABLED_COMPONENTS)
        pm.getComponentEnabledSetting(plain(name)) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } catch (_: PackageManager.NameNotFoundException) { null }

    /** Starts the applet's process when it is not running. Do not call this on the main thread. */
    @Suppress("DEPRECATION")
    fun set(context: Context, name: String, shown: Boolean) {
        val authority = name + AUTHORITY
        require(context.packageManager.resolveContentProvider(authority, 0)?.packageName == name)
        // Android would stop Moksha along with an applet that dies during a stable provider call.
        val client = requireNotNull(context.contentResolver.acquireUnstableContentProviderClient(authority))
        client.use { requireNotNull(it.call(if (shown) SHOW else HIDE, null, null)) }
    }
}
