package computer.nirvana.moksha

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.NameNotFoundException
import android.util.Log
import org.json.JSONArray

/**
 * The app drawer entries of bundled applets. The build adds each one as an alias of
 * `AppletEntryActivity` whose meta-data names the applet. An entry is shown only while its
 * applet is installed and can run on this device, so a removed or incompatible applet leaves
 * the drawer.
 */
internal class DrawerEntries(private val app: Context) {
    /** Alias component by applet id, read once from the package. */
    private var aliases: Map<String, ComponentName>? = null

    /** Shows the entries of the applets the launcher lists and can run, and hides the others. */
    fun sync(entries: JSONArray) {
        val runnable: MutableSet<String?> = HashSet<String?>()
        for (i in 0..<entries.length()) {
            val entry = entries.optJSONObject(i)
            if (entry != null && "incompatible" != entry.optString("status")) runnable.add(
                entry.optString(
                    "appletId"
                )
            )
        }
        val packages = app.getPackageManager()
        for (alias in aliases().entries) {
            val show = runnable.contains(alias.key)
            val state = packages.getComponentEnabledSetting(alias.value)
            val shown =
                state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            if (show == shown) continue
            packages.setComponentEnabledSetting(
                alias.value,
                if (show) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    /** Whether the build gave the applet a drawer entry. */
    fun has(appletId: String?): Boolean {
        return appletId != null && aliases().containsKey(appletId)
    }

    private fun aliases(): Map<String, ComponentName> {
        aliases?.let { return it }
        val found = mutableMapOf<String, ComponentName>()
        try {
            val info = app.getPackageManager().getPackageInfo(
                app.getPackageName(),
                PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS
            )
            for (activity in info.activities.orEmpty()) {
                val appletId =
                    activity.metaData?.getString(
                        AppletEntryActivity.APPLET_ID
                    )
                if (appletId != null && AppletEntryActivity::class.java.getName() == activity.targetActivity) {
                    found.put(appletId, ComponentName(app, activity.name))
                }
            }
        } catch (impossible: NameNotFoundException) {
            Log.w(TAG, "Could not read the drawer entries", impossible)
        }
        return found.also { aliases = it }
    }

    companion object {
        private const val TAG = "MokshaDrawer"
    }
}
