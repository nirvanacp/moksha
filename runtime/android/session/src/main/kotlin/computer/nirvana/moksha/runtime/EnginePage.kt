package computer.nirvana.moksha.runtime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import computer.nirvana.moksha.PageBridge
import computer.nirvana.moksha.browser.BrowserPage
import computer.nirvana.moksha.browser.engine.MokshaEngine
import java.util.function.BiFunction
import java.util.function.Consumer

/** A page of Moksha's GeckoView. The engine draws it in [view], and this translates what crosses. */
internal class EnginePage(
    context: Context, private val profile: String, origin: String, agent: String, desktop: DesktopPage?,
    private val events: BrowserPage.Events, private val changed: (String) -> Unit, private val offline: (String?) -> Unit
) : BrowserPage {
    companion object {
        private val live = mutableMapOf<String, Int>()
        private fun used(context: Context) = context.getSharedPreferences("moksha.gecko", Context.MODE_PRIVATE)
        fun inUse(profile: String) = live.containsKey(profile)

        /** Only Moksha's code can erase what GeckoView stored. The record stays until it has. */
        fun erase(context: Context, profile: String): Boolean {
            if (!used(context).contains(profile)) return true
            if (!MokshaEngine.remove(context, profile)) return false
            used(context).edit().remove(profile).apply()
            return true
        }
    }

    private val bridge = PageBridge.of(agent)
    private var channel: DocumentReply? = null
    private var closed = false
    var receive: ((String, DocumentReply) -> Unit)? = null

    /** False when the engine could not open the page. A blank view then stands in, and the page counts as lost. */
    private val opened: Boolean
    val view: View

    init {
        // Recorded first, because a page that fails to open may still have stored something.
        used(context).edit().putBoolean(profile, true).apply()
        val code = (desktop?.let { computer.nirvana.moksha.browser.PageLayout.viewport(it.widthCssPx) + "\n;\n" } ?: "") + bridge.isolated(agent)
        val page = MokshaEngine.page(context, profile, origin, code, desktop != null, BiFunction(::heard))
        opened = page != null
        view = page ?: View(context)
        // Whoever asked for the page has to hold it before it can be lost.
        if (!opened) Handler(Looper.getMainLooper()).post { if (!closed) events.lost() }
        view.tag = this
        live[profile] = (live[profile] ?: 0) + 1
    }

    /** A newer Moksha may tell of things that this applet does not know. */
    private fun heard(event: String, values: Array<Any?>): Any? {
        when (event) {
            "started" -> events.started(values[0] as String)
            "committed" -> events.committed()
            "finished" -> events.finished()
            "failed" -> events.failed()
            "lost" -> events.lost()
            "changed" -> changed(values[0] as String)
            "offline" -> offline(values[0] as String?)
            "connected" -> {
                @Suppress("UNCHECKED_CAST") val reply = values[0] as Consumer<String>
                channel = DocumentReply { text -> reply.accept(bridge.outgoing(text)) }
            }
            "message" -> channel?.let { receive?.invoke(bridge.incoming(values[0] as String), it) }
        }
        return null
    }

    private fun call(name: String, vararg values: Any?) = if (opened) MokshaEngine.call(name, view, *values) else null

    override val address get() = call("address") as String?
    override val percent get() = call("percent") as Int? ?: 0
    override fun navigate(url: String) { call("navigate", url) }
    override fun refreshPage() { call("refresh") }
    // Older installed engine providers have no layout command.
    override val supportsLayoutSwitch by lazy {
        desktop == null && runCatching { call("canSwitchLayout") == true }.getOrDefault(false)
    }
    override fun desktop(enabled: Boolean) { call("desktop", enabled) }
    override fun active(started: Boolean) { call("active", started) }
    override fun revealed(shown: Boolean) { call("revealed", shown) }
    override fun painted(done: () -> Unit) { call("painted", Runnable(done)) }
    override fun dispose() {
        if (closed) return
        closed = true
        receive = null
        val left = (live[profile] ?: 1) - 1
        if (left == 0) live.remove(profile) else live[profile] = left
        call("dispose")
    }
}
