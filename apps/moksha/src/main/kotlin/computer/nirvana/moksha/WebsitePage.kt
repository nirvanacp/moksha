package computer.nirvana.moksha

import android.os.SystemClock
import android.view.View
import org.json.JSONArray

/** A browser document or popup owned by the window. Both engines share this contract. */
internal interface WebsitePage {
    fun view(): View
    fun logConsoleCounts() = Unit
    fun url(): String?
    fun load(url: String)
    fun saveState(): Any?
    fun restore(state: Any?, url: String)

    /** Wait for the restored document to commit or time out. Destroy cancels the callback. */
    fun afterRestore(action: Runnable)
    fun replace(url: String)
    fun followLink(url: String)

    /** Try a link, then a history move, then a load. Later navigation cancels pending fallbacks. */
    fun route(url: String, replace: Boolean, linkHint: String?)
    fun go(delta: Int, unmoved: Runnable)
    fun reload()
    fun ping(id: Int): Boolean
    fun history(): History
    fun canGoBack(): Boolean
    fun goBack()
    fun post(message: String)

    /** Each committed document gets a distinct channel. Retire transfers when it changes. */
    fun channel(): Any?
    fun postsBytes(): Boolean
    fun postBytes(bytes: ByteArray)
    fun userAgent(): String?

    @Throws(Input.Refused::class)
    fun input(events: JSONArray)
    fun setRevealed(revealed: Boolean)

    /** Covered documents can draw (awake), run without drawing (running), or pause (resting). */
    fun setActivity(level: String)
    fun setLight(on: Boolean)
    fun configurationChanged()
    fun destroy()

    data class History(
        @get:JvmName("index") val index: Int,
        @get:JvmName("size") val size: Int,
        @get:JvmName("urls") val urls: List<String>
    )

    companion object {
        const val RESTORE_WAIT_MS = 5000L
        const val ROUTE_ANSWER_MS = 400L

        @JvmStatic fun tryLink(replace: Boolean, linkHint: String?) = !replace && linkHint != "absent"

        @JvmStatic fun logRoute(page: Views.Page, step: String, hint: String?, answered: Boolean, startedMs: Long) {
            if (!DebugLog.any || !page.isContext()) return
            DebugLog.log(page.ref.optString("appletId"), "context.route", "id", page.role.removePrefix("context:"),
                "step", step, "hint", hint, "answered", answered, "ms", SystemClock.uptimeMillis() - startedMs)
        }

        @JvmStatic fun logLink(page: Views.Page, hint: String?, found: Boolean, taken: Boolean,
                               answered: Boolean, startedMs: Long) {
            if (!DebugLog.any || !page.isContext()) return
            DebugLog.log(page.ref.optString("appletId"), "context.route", "id", page.role.removePrefix("context:"),
                "step", "link", "hint", hint, "found", found, "taken", taken, "answered", answered,
                "ms", SystemClock.uptimeMillis() - startedMs)
        }
    }
}
