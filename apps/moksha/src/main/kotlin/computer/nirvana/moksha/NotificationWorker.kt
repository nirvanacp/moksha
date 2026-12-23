package computer.nirvana.moksha

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import computer.nirvana.moksha.ui.Ui
import org.json.JSONObject
import java.io.IOException
import java.io.UnsupportedEncodingException
import java.net.URLEncoder

/**
 * Asks an applet's backend for news: `GET <path>?since=<cursor>` answers
 * `{cursor, notifications: [{id, title, body?, url?}]}`. It shows at most five per run and keeps
 * the new cursor, so the backend decides what is new. Only a network failure is retried; a
 * backend that answers with something else waits for the next run.
</cursor></path> */
class NotificationWorker(context: Context, parameters: WorkerParameters) :
    Worker(context, parameters) {
    override fun doWork(): Result {
        val appletId = inputData.getString(APPLET_ID) ?: return Result.success()
        val notifications = Notifications(getApplicationContext())
        val schedule = notifications.schedule(appletId)
        if (schedule == null || !notifications.on(appletId)) return Result.success()
        val service = Ui.str(schedule, "service")
        val path = Ui.str(schedule, "path")
        if (service == null || path == null) return Result.success()
        val target = path + (if (path.contains("?")) "&" else "?") + "since=" + encode(
            notifications.cursor(appletId)
        )
        val answer: Any?
        try {
            answer =
                ServiceClient.getSync(getApplicationContext(), appletId, service, target)
        } catch (unreachable: IOException) {
            Log.i(TAG, appletId + " backend unreachable: " + unreachable.message)
            return Result.retry()
        }
        val news = if (answer is JSONObject) answer else null
        val cursor = if (news == null) null else news.opt("cursor")
        val items = if (news == null) null else news.optJSONArray("notifications")
        if ((cursor !is String) || cursor.length > Notifications.CURSOR_MAX || items == null) {
            Log.w(TAG, appletId + " backend answered without a usable {cursor, notifications}")
            return Result.success()
        }
        var shown = 0
        var i = 0
        while (i < items.length() && shown < Notifications.PER_RUN_MAX) {
            val item = items.optJSONObject(i)
            if (item == null) {
                i++
                continue
            }
            if (notifications.post(
                    appletId,
                    Ui.str(item, "id"),
                    Ui.str(item, "title"),
                    Ui.str(item, "body"),
                    Ui.str(item, "url")
                )
            ) shown++
            i++
        }
        notifications.saveCursor(appletId, cursor)
        return Result.success()
    }

    companion object {
        private const val TAG = "MokshaNotifications"
        const val APPLET_ID: String = "appletId"

        private fun encode(text: String?): String? {
            try {
                return URLEncoder.encode(text, "UTF-8")
            } catch (error: UnsupportedEncodingException) {
                throw IllegalStateException(error)
            }
        }
    }
}
