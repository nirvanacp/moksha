package computer.nirvana.moksha.runtime

import android.content.Context
import android.net.Uri
import computer.nirvana.moksha.GeckoEngine
import computer.nirvana.moksha.PageBridge
import computer.nirvana.moksha.browser.BrowserPage
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtension.Port

/** One mounted context. Only the process runtime and installed extension outlive the mount. */
internal class GeckoDocument(
    context: Context, private val profile: String, private val origin: String, agent: String,
    desktop: DesktopPage?, private val events: BrowserPage.Events,
    private val changed: (String) -> Unit, private val offline: (String?) -> Unit
) : GeckoView(context), BrowserPage {
    companion object {
        private val live = mutableMapOf<String, Int>()
        fun inUse(name: String) = live.containsKey("gecko-$name")
        fun used(context: Context, name: String) =
            context.getSharedPreferences("moksha.gecko", Context.MODE_PRIVATE).contains("gecko-$name")
    }
    private val bridge = PageBridge.of(agent)
    private val code = (desktop?.let { DesktopSite.viewport(it.widthCssPx) + "\n;\n" } ?: "") + bridge.isolated(agent)
    private val tab = GeckoSession(GeckoSessionSettings.Builder().contextId(profile).apply {
        if (desktop != null) {
            userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
            viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
        }
    }.build())
    private var port: Port? = null
    private var closed = false
    private var ready = false
    private var requested: String? = null
    private var pending: String? = null
    private var visibleSite = false
    private var started = true
    private var loading = false
    private var committed = false
    private var painted = false
    private val prompts = GeckoPrompts(context) {
        address?.takeIf { !closed && started && visibleSite && isFocusable && isShown }
            ?.let { Uri.parse(it).host }
    }
    private var waiting: (() -> Unit)? = null
    var receive: ((String, DocumentReply) -> Unit)? = null
    override var address: String? = null
        private set
    override var percent = 0
        private set

    private fun retire() {
        val old = port
        port = null
        old?.disconnect()
    }

    /** Only a direct gesture in the visible top document can replace it with a new-window link. */
    private fun tapped(url: String) {
        val uri = Uri.parse(url)
        if (!closed && started && visibleSite && isFocusable && isShown && uri.scheme == "https" &&
            uri.host != null && uri.userInfo == null) tab.loadUri(url)
    }

    private val messages = object : WebExtension.MessageDelegate {
        override fun onConnect(connected: Port) {
            val sender = connected.sender
            val url = sender.url
            val uri = Uri.parse(url)
            if (closed || !sender.isTopLevel || sender.session !== tab || uri.userInfo != null ||
                uri.scheme != "https" || uri.host == null) {
                connected.disconnect()
                return
            }
            // The extension also forwards ordinary target=_blank taps during cross-origin sign-in.
            // Those documents never receive the agent or a channel into WebsitePort.
            val bound = "https://" + uri.encodedAuthority == origin
            retire()
            address = url
            if (!committed || !loading) changed(url)
            committed = true
            port = connected
            val channel = DocumentReply { text ->
                if (port === connected) connected.postMessage(JSONObject().put("type", "message")
                    .put("data", bridge.outgoing(text)))
            }
            connected.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, from: Port) {
                    if (from !== port || message !is JSONObject) return
                    when (message.optString("type")) {
                        "windowLink" -> tapped(message.optString("url"))
                        "hello" -> if (bound) from.postMessage(JSONObject().put("type", "start")
                            .put("code", code).put("revealed", visibleSite))
                        "message" -> if (bound) receive?.invoke(bridge.incoming(message.optString("data")), channel)
                    }
                }
                override fun onDisconnect(from: Port) {
                    if (from !== port) return
                    port = null
                    changed(url)
                }
            })
        }
    }

    init {
        setViewBackend(BACKEND_TEXTURE_VIEW)
        tab.promptDelegate = prompts
        tab.navigationDelegate = object : NavigationDelegate {
            override fun onLoadRequest(s: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny?> {
                val uri = Uri.parse(request.uri)
                if (request.target == NavigationDelegate.TARGET_WINDOW_NEW && request.hasUserGesture)
                    tapped(request.uri)
                val allowed = uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
                    request.target != NavigationDelegate.TARGET_WINDOW_NEW
                return GeckoResult.fromValue(if (allowed) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            override fun onLoadError(s: GeckoSession, uri: String?, error: org.mozilla.geckoview.WebRequestError): GeckoResult<String>? {
                if (!closed && uri != "about:blank") {
                    events.failed()
                    // Only our own loadUri is known to be a GET. Never reconstruct a site form.
                    offline(requested?.takeIf { it == uri })
                    requested = null
                }
                return null
            }
            override fun onLocationChange(s: GeckoSession, location: String?,
                                          permissions: MutableList<ContentPermission?>, gesture: Boolean) {
                if (closed || location == null || location == "about:blank") return
                address = location
                if (loading && !committed) {
                    retire()
                    changed(location)
                    committed = true
                }
            }
        }
        tab.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(s: GeckoSession, location: String) {
                if (closed || location == "about:blank") return
                // A download or a cancelled navigation leaves the old document and its port alive.
                prompts.dismiss()
                loading = true
                committed = false
                painted = false
                waiting = null
                percent = 0
                events.started(location)
            }
            override fun onProgressChange(s: GeckoSession, progress: Int) { percent = progress }
            override fun onPageStop(s: GeckoSession, success: Boolean) {
                if (closed || !loading) return
                loading = false
                requested = null
                if (address != null && (success || !committed)) {
                    // A blank or restored document may have no contentful paint.
                    painted = true
                    events.finished()
                    val done = waiting
                    waiting = null
                    done?.invoke()
                }
            }
        }
        tab.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstContentfulPaint(s: GeckoSession) {
                if (closed || address == null) return
                painted = true
                events.committed()
                val done = waiting
                waiting = null
                done?.invoke()
            }
            override fun onCrash(s: GeckoSession) = events.lost()
            override fun onKill(s: GeckoSession) = events.lost()
        }
        context.getSharedPreferences("moksha.gecko", Context.MODE_PRIVATE).edit().putBoolean(profile, true).apply()
        tab.open(GeckoEngine.runtime(context))
        live[profile] = (live[profile] ?: 0) + 1
        try {
            connect(context)
        } catch (error: Throwable) {
            dispose()
            throw error
        }
    }

    private fun connect(context: Context) {
        setSession(tab)
        tab.accessibility.setView(null)
        tab.setFocused(false)
        tab.setActive(true)
        GeckoEngine.extension(context, { extension ->
            if (!closed) {
                tab.webExtensionController.setMessageDelegate(extension, messages, "moksha")
                ready = true
                pending?.let { tab.loadUri(it) }
                pending = null
            }
        }, { post { if (!closed) events.lost() } })
    }

    override fun navigate(url: String) {
        if (!closed) {
            requested = url
            if (ready) tab.loadUri(url) else pending = url
        }
    }
    override fun refreshPage() { if (!closed && ready) tab.reload() }
    override fun active(started: Boolean) {
        this.started = started
        if (!started) prompts.dismiss()
        if (!closed) tab.setActive(started)
    }
    override fun painted(done: () -> Unit) { if (painted) done() else waiting = done }
    override fun revealed(shown: Boolean) {
        if (!shown || !isFocusable) prompts.dismiss()
        visibleSite = shown
        tab.accessibility.setView(if (shown && isFocusable) this else null)
        tab.setFocused(shown && isFocusable)
        port?.postMessage(JSONObject().put("type", "revealed").put("revealed", shown))
    }
    override fun dispose() {
        if (closed) return
        closed = true
        prompts.dismiss()
        receive = null
        waiting = null
        retire()
        try {
            if (session === tab) releaseSession()
        } finally {
            live.computeIfPresent(profile) { _, count -> (count - 1).takeIf { it > 0 } }
            if (tab.isOpen) tab.close()
        }
    }
}
