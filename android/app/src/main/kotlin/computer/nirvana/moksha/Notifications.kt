package computer.nirvana.moksha

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager.Companion.getInstance
import computer.nirvana.moksha.ui.Ui
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

/**
 * Applet notifications. Each applet has its own channel group, named after it, so Android's
 * settings list its notifications under its name. An applet notifies only after the user turned
 * it on in Applet info. An applet that declares a service and path also has periodic work that
 * asks its backend for news (`NotificationWorker`). Everything the work needs is kept here, in
 * preferences, so it runs without the host.
 */
internal class Notifications(context: Context) {
    private val app: Context
    private val settings: SharedPreferences

    init {
        app = context.getApplicationContext()
        settings = app.getSharedPreferences("hacklet-notifications", Context.MODE_PRIVATE)
    }

    /** Whether the user turned the applet's notifications on. */
    fun on(appletId: String?): Boolean {
        return settings.getBoolean(PREFIX + appletId, false)
    }

    /** The applet's name, look, origins and polling, as of the last launcher entries. */
    fun schedule(appletId: String?): JSONObject? {
        val text = settings.getString(PREFIX + appletId + "/schedule", null)
        if (text == null) return null
        try {
            return JSONObject(text)
        } catch (error: JSONException) {
            return null
        }
    }

    fun cursor(appletId: String?): String? {
        return settings.getString(PREFIX + appletId + "/cursor", "")
    }

    fun saveCursor(appletId: String?, cursor: String?) {
        settings.edit().putString(PREFIX + appletId + "/cursor", cursor).apply()
    }

    private fun saveSchedule(entry: JSONObject, declaration: JSONObject) {
        try {
            val schedule = JSONObject()
                .put("name", entry.optString("name"))
                .put("accent", entry.opt("accent"))
                .put("icon", entry.opt("icon"))
                .put(
                    "origins",
                    if (entry.optJSONArray("origins") == null) JSONArray() else entry.optJSONArray("origins")
                )
                .put("service", declaration.opt("service"))
                .put("path", declaration.opt("path"))
                .put("intervalMinutes", declaration.optInt("intervalMinutes", INTERVAL_DEFAULT))
            settings.edit()
                .putString(PREFIX + entry.optString("appletId") + "/schedule", schedule.toString())
                .apply()
        } catch (error: JSONException) {
            throw IllegalStateException(error)
        }
    }

    /** Turns the applet's notifications on: its channels, and its polling when it has a backend. */
    fun turnOn(entry: JSONObject) {
        val declaration: JSONObject? = declaration(entry)
        if (declaration == null) return
        val appletId = entry.optString("appletId")
        saveSchedule(entry, declaration)
        settings.edit().putBoolean(PREFIX + appletId, true).apply()
        createChannels(appletId, entry.optString("name"))
        schedulePolling(appletId)
    }

    /** Turns them off: its notifications and channels go, its polling stops. The cursor stays, so news is not repeated. */
    fun turnOff(appletId: String) {
        settings.edit().remove(PREFIX + appletId).apply()
        cancelAll(appletId)
        val manager = app.getSystemService<NotificationManager?>(NotificationManager::class.java)
        if (manager != null) manager.deleteNotificationChannelGroup(group(appletId))
        getInstance(app).cancelUniqueWork(work(appletId))
    }

    /** A removed or erased applet's notifications and everything kept for them go with it. */
    fun forget(appletId: String) {
        turnOff(appletId)
        settings.edit().remove(PREFIX + appletId + "/cursor")
            .remove(PREFIX + appletId + "/schedule").apply()
    }

    /**
     * Keeps every applet's schedule in step with the launcher entries: a new name renames its
     * group, a new interval replaces its work. An applet that no longer declares notifications
     * is turned off; one that is missing or cannot run here stops polling.
    */
    fun sync(entries: JSONArray) {
        val listed: MutableSet<String?> = HashSet<String?>()
        for (i in 0..<entries.length()) {
            val entry = entries.optJSONObject(i)
            if (entry == null) continue
            val appletId = entry.optString("appletId")
            listed.add(appletId)
            if (!on(appletId)) continue
            val declaration: JSONObject? = declaration(entry)
            if (declaration == null) {
                if ("incompatible" == entry.optString("status")) getInstance(app).cancelUniqueWork(
                    work(appletId)
                )
                else turnOff(appletId)
                continue
            }
            val before = schedule(appletId)
            saveSchedule(entry, declaration)
            if (before == null || entry.optString("name") != before.optString("name")) createChannels(
                appletId,
                entry.optString("name")
            )
            schedulePolling(appletId)
        }
        for (key in settings.getAll().keys) {
            if (!key.startsWith(PREFIX) || key.indexOf('/', PREFIX.length) >= 0) continue
            val appletId: String = key.substring(PREFIX.length)
            if (!listed.contains(appletId)) {
                getInstance(app).cancelUniqueWork(work(appletId))
                cancelAll(appletId)
            }
        }
    }

    private fun createChannels(appletId: String, name: String?) {
        val manager = app.getSystemService<NotificationManager?>(NotificationManager::class.java)
        if (manager == null) return
        val label: String? = if (name == null || name.isEmpty()) appletId else name
        manager.createNotificationChannelGroup(NotificationChannelGroup(group(appletId), label))
        val updates = NotificationChannel(
            channel(appletId),
            "Updates",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        updates.setGroup(group(appletId))
        manager.createNotificationChannel(updates)
    }

    /** UPDATE keeps the work's timing and replaces its interval when the applet changed it. */
    private fun schedulePolling(appletId: String) {
        val schedule = schedule(appletId)
        val work = getInstance(app)
        if (schedule == null || Ui.str(schedule, "service") == null || Ui.str(
                schedule,
                "path"
            ) == null
        ) {
            work.cancelUniqueWork(work(appletId))
            return
        }
        val request = PeriodicWorkRequest.Builder(
            NotificationWorker::class.java,
            schedule.optInt("intervalMinutes", INTERVAL_DEFAULT).toLong(), TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setInputData(
                Data.Builder().putString(NotificationWorker.Companion.APPLET_ID, appletId).build()
            )
            .build()
        work.enqueueUniquePeriodicWork(work(appletId), ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Shows one of the applet's notifications, when the user turned them on and Android allows
     * them. Tapping it opens the applet's window, at `url` when there is one. A notification
     * with the same id replaces the earlier one. Returns whether it was shown.
    */
    fun post(appletId: String, id: String?, title: String?, body: String?, url: String?): Boolean {
        val schedule = schedule(appletId)
        if (!on(appletId) || schedule == null) return false
        val problem: String? =
            problem(id, title, body, url, Ui.strings(schedule.optJSONArray("origins")))
        if (problem != null) {
            Log.w(TAG, appletId + " notification has an invalid " + problem)
            return false
        }
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val name = Ui.str(schedule, "name")
        createChannels(appletId, name)
        val open = Router.appletIntent(app, appletId)
        if (url != null) open.putExtra(AppletActivity.Companion.EXTRA_URL, url)
        // Each notification gets its own request code, so one tap target never replaces another's URL.
        val code: Int = nextRequest.getAndIncrement()
        val content = PendingIntent.getActivity(
            app,
            code,
            open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: NotificationCompat.Builder =
            NotificationCompat.Builder(app, channel(appletId))
                .setSmallIcon(R.drawable.ic_stat_moksha)
                .setLargeIcon(
                    AppletIcons.taskIcon(
                        if (name == null) appletId else name,
                        Ui.str(schedule, "accent"),
                        Ui.str(schedule, "icon")
                    )
                )
                .setColor(AppletIcons.accentColor(Ui.str(schedule, "accent")))
                .setContentTitle(title)
                .setShortcutId("applet:" + appletId)
                .setContentIntent(content)
                .setAutoCancel(true)
        if (body != null) notification.setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        try {
            manager.notify(tag(appletId, id), 0, notification.build())
            return true
        } catch (refused: SecurityException) {
            return false
        }
    }

    private fun cancelAll(appletId: String) {
        val manager = app.getSystemService<NotificationManager?>(NotificationManager::class.java)
        if (manager == null) return
        for (shown in manager.getActiveNotifications()) {
            val tag = shown.getTag()
            if (tag != null && tag.startsWith(group(appletId) + "/")) manager.cancel(
                tag,
                shown.getId()
            )
        }
    }

    companion object {
        private const val TAG = "MokshaNotifications"
        private const val PREFIX = "applet-notifications/"
        const val PER_RUN_MAX: Int = 5
        const val CURSOR_MAX: Int = 256
        private const val INTERVAL_DEFAULT = 60
        private val ID: Pattern = Pattern.compile("[A-Za-z0-9._-]{1,64}")

        /**
         * Request codes for tap targets, shared by the runtime and the worker. Starting from the clock
         * keeps them away from the codes that notifications posted by an earlier process still hold.
        */
        private val nextRequest = AtomicInteger(System.currentTimeMillis().toInt())

        private fun group(appletId: String): String {
            return "applet:" + appletId
        }

        /** A notification's tag holds its full id, since different ids can share a hash. */
        private fun tag(appletId: String, id: String?): String {
            return group(appletId) + "/" + id
        }

        private fun channel(appletId: String): String {
            return group(appletId) + ":updates"
        }

        private fun work(appletId: String): String {
            return "notifications:" + appletId
        }

        /** The launcher entry's notification declaration, when the applet runs here and declares one. */
        private fun declaration(entry: JSONObject): JSONObject? {
            return if ("incompatible" == entry.optString("status")) null else entry.optJSONObject("notifications")
        }

        /**
         * Why Moksha cannot show this notification, or null. The id is 1 to 64 letters, digits,
         * dots, dashes or underscores; the title 1 to 120 characters; the body at most 500; a link
         * is https on one of the applet's websites.
        */
        fun problem(
            id: String?,
            title: String?,
            body: String?,
            url: String?,
            origins: List<String?>
        ): String? {
            if (id == null || !ID.matcher(id).matches()) return "id"
            // Characters, not UTF-16 units, as the host counts them.
            if (title == null || title.isEmpty() || title.codePointCount(
                    0,
                    title.length
                ) > 120
            ) return "title"
            if (body != null && body.codePointCount(0, body.length) > 500) return "body"
            if (url != null) {
                val origin: String? = httpsOrigin(url)
                var declared = false
                for (allowed in origins) declared =
                    declared or (origin != null && origin == httpsOrigin(allowed))
                if (!declared) return "url"
            }
            return null
        }

        /** `https://host[:port]` of an https link, without the default port, or null. */
        private fun httpsOrigin(url: String?): String? {
            val link = Uri.parse(url ?: return null)
            val host = link.host ?: return null
            if (!"https".equals(
                    link.getScheme(),
                    ignoreCase = true
                ) || link.getUserInfo() != null
            ) return null
            val port = link.getPort()
            return "https://" + host.lowercase() + (if (port == -1 || port == 443) "" else ":" + port)
        }
    }
}
