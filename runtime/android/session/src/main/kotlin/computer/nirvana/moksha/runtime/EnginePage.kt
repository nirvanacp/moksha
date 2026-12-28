package computer.nirvana.moksha.runtime

import android.content.Context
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

    val view: View

    init {
        // Recorded first, because a page that fails to open may still have stored something.
        used(context).edit().putBoolean(profile, true).apply()
        val code = (desktop?.let { DesktopSite.viewport(it.widthCssPx) + "\n;\n" } ?: "") + bridge.isolated(agent)
        view = MokshaEngine.page(context, profile, origin, code, desktop != null, BiFunction(::heard))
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

    override val address get() = MokshaEngine.call("address", view) as String?
    override val percent get() = MokshaEngine.call("percent", view) as Int
    override fun navigate(url: String) { MokshaEngine.call("navigate", view, url) }
    override fun refreshPage() { MokshaEngine.call("refresh", view) }
    override fun active(started: Boolean) { MokshaEngine.call("active", view, started) }
    override fun revealed(shown: Boolean) { MokshaEngine.call("revealed", view, shown) }
    override fun painted(done: () -> Unit) { MokshaEngine.call("painted", view, Runnable(done)) }
    override fun dispose() {
        if (closed) return
        closed = true
        receive = null
        val left = (live[profile] ?: 1) - 1
        if (left == 0) live.remove(profile) else live[profile] = left
        MokshaEngine.call("dispose", view)
    }
}
