package computer.nirvana.moksha

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import computer.nirvana.moksha.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/**
 * Home-screen and launcher shortcuts of applets, with id `applet:<id>`. Every shortcut opens
 * `AppletEntryActivity`, which brings forward the applet's own window. Pinned shortcuts follow
 * the applet's name, icon and status; the launcher keeps the recent applets as dynamic shortcuts,
 * which also offer them in the share sheet.
</id> */
internal class Shortcuts(private val app: Context) {
    init {
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                Toast.makeText(app, "Added to home screen", Toast.LENGTH_SHORT).show()
            }
        }, IntentFilter(PINNED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * Asks the launcher to add the applet to the home screen. The launcher confirms with the
     * user; Moksha says so once it did. `unsupported` runs when the launcher cannot add icons.
    */
    fun pin(context: Context, entry: JSONObject?, unsupported: Runnable) {
        if (entry == null) return
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            unsupported.run()
            return
        }
        val done = PendingIntent.getBroadcast(
            app, 0, Intent(PINNED).setPackage(app.getPackageName()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            ShortcutManagerCompat.requestPinShortcut(
                context,
                shortcut(context, entry),
                done.getIntentSender()
            )
        } catch (error: RuntimeException) {
            Log.w(TAG, "Pin failed", error)
            unsupported.run()
        }
    }

    /** The applet just opened: it leads the launcher's list of recent applets and the share sheet. */
    fun opened(appletId: String, name: String?, accent: String?, icon: String?) {
        try {
            val builder: ShortcutInfoCompat.Builder =
                shortcut(app, appletId, name, accent, icon).setRank(0).setLongLived(true)
            builder.setCategories(mutableSetOf<String?>(SHARE_LINK))
            ShortcutManagerCompat.pushDynamicShortcut(app, builder.build())
        } catch (error: RuntimeException) {
            Log.w(TAG, "Dynamic shortcut failed", error)
        }
    }

    /**
     * Pinned shortcuts follow the launcher entries: a current applet's shortcut shows its name
     * and icon and opens, an incompatible one is greyed out until it is updated, and one whose
     * applet is gone stays greyed out until the same applet is installed again.
    */
    fun update(entries: JSONArray) {
        try {
            val byId: MutableMap<String?, JSONObject?> = HashMap<String?, JSONObject?>()
            for (i in 0..<entries.length()) {
                val entry = entries.optJSONObject(i)
                if (entry != null) byId.put(entry.optString("appletId"), entry)
            }
            val current: MutableList<ShortcutInfoCompat?> = ArrayList<ShortcutInfoCompat?>()
            val incompatible: MutableList<String?> = ArrayList<String?>()
            val removed: MutableList<String?> = ArrayList<String?>()
            for (pinned in ShortcutManagerCompat.getShortcuts(
                app,
                ShortcutManagerCompat.FLAG_MATCH_PINNED
            )) {
                val id: String? = appletId(pinned.getId())
                if (id == null) continue
                val entry = byId.get(id)
                if (entry == null) removed.add(pinned.getId())
                else if ("incompatible" == entry.optString("status")) incompatible.add(pinned.getId())
                else current.add(shortcut(app, entry))
            }
            if (!current.isEmpty()) {
                ShortcutManagerCompat.enableShortcuts(app, current)
                ShortcutManagerCompat.updateShortcuts(app, current)
            }
            if (!incompatible.isEmpty()) ShortcutManagerCompat.disableShortcuts(
                app, incompatible, "Needs an update in " + app.getString(
                    R.string.app_name
                )
            )
            if (!removed.isEmpty()) ShortcutManagerCompat.disableShortcuts(
                app,
                removed,
                "Open the native applet from your app drawer instead."
            )
            // A dynamic shortcut of an applet that is gone or cannot run leaves the launcher's list.
            val stale: MutableList<String?> = ArrayList<String?>()
            for (dynamic in ShortcutManagerCompat.getDynamicShortcuts(app)) {
                val id: String? = appletId(dynamic.getId())
                val entry = if (id == null) null else byId.get(id)
                if (entry == null || "incompatible" == entry.optString("status")) stale.add(dynamic.getId())
            }
            if (!stale.isEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(app, stale)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Shortcut update failed", error)
        }
    }

    /** A removed or erased applet's shortcuts stop opening it. */
    fun forget(appletId: String?) {
        val ids = mutableListOf<String?>(PREFIX + appletId)
        try {
            ShortcutManagerCompat.removeDynamicShortcuts(app, ids)
            ShortcutManagerCompat.disableShortcuts(app, ids, "This applet was removed")
        } catch (error: RuntimeException) {
            Log.w(TAG, "Shortcut removal failed", error)
        }
    }

    companion object {
        private const val TAG = "MokshaShortcuts"
        private const val PREFIX = "applet:"
        private const val SHARE_LINK = "computer.nirvana.moksha.category.SHARE_LINK"
        private const val PINNED = "computer.nirvana.moksha.SHORTCUT_PINNED"

        /** The applet id a shortcut id names, or null. */
        fun appletId(shortcutId: String?): String? {
            return if (shortcutId != null && shortcutId.startsWith(PREFIX) && shortcutId.length > PREFIX.length) shortcutId.substring(
                PREFIX.length
            ) else null
        }

        /** Whether the launcher holds a pinned shortcut of the applet. */
        @JvmStatic
        fun pinned(context: Context, appletId: String?): Boolean {
            try {
                for (info in ShortcutManagerCompat.getShortcuts(
                    context,
                    ShortcutManagerCompat.FLAG_MATCH_PINNED
                )) {
                    if ((PREFIX + appletId) == info.getId()) return true
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "pinned shortcuts unavailable", e)
            }
            return false
        }

        private fun shortcut(
            context: Context,
            appletId: String,
            name: String?,
            accent: String?,
            icon: String?
        ): ShortcutInfoCompat.Builder {
            val intent = Intent(
                context,
                AppletEntryActivity::class.java
            ).setAction(Router.OPEN_APPLET)
                .setData(Router.appletIntent(context, appletId).getData())
            val label = if (name == null || name.isEmpty()) appletId else name
            return ShortcutInfoCompat.Builder(context, PREFIX + appletId)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(
                    AppletIcons.shortcutIcon(
                        label,
                        accent,
                        icon
                    )
                ) // The launcher badges a shortcut with the icon of its activity. Without this it picks
                // any launcher activity of the app, which can be an applet's drawer alias (another
                // applet's icon); MainActivity carries the Moksha mark.
                .setActivity(ComponentName(context, MainActivity::class.java))
                .setIntent(intent)
        }

        private fun shortcut(context: Context, entry: JSONObject): ShortcutInfoCompat {
            return shortcut(
                context,
                entry.optString("appletId"),
                entry.optString("name"),
                Ui.str(entry, "accent"),
                Ui.str(entry, "icon")
            ).build()
        }
    }
}
