package computer.nirvana.moksha.engine

import android.content.Context
import android.net.Uri
import computer.nirvana.moksha.GeckoEngine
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
import java.util.function.BiFunction
import java.util.function.Consumer

/**
 * One mounted context. Only the process runtime and installed extension outlive the mount. The applet
 * supplies the start code and hears of the page through [events]. It sends the page calls to [command].
 */
internal class GeckoDocument(
    context: Context, profile: String, private val origin: String, private val code: String, desktop: Boolean,
    private val events: BiFunction<String, Array<Any?>, Any?>
) : GeckoView(context) {
    private val tab = GeckoSession(GeckoSessionSettings.Builder().contextId(profile).apply {
        if (desktop) {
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
    private var waiting: Runnable? = null
    private var address: String? = null
    private var percent = 0

    private fun tell(event: String, vararg values: Any?) { events.apply(event, arrayOf(*values)) }

    fun command(name: String, value: Any?): Any? {
        when (name) {
            "address" -> return address
            "percent" -> return percent
            "navigate" -> navigate(value as String)
            "refresh" -> if (!closed && ready) tab.reload()
            "canSwitchLayout" -> return true
            "desktop" -> if (!closed && ready) {
                val wide = value == true
                tab.settings.userAgentMode = if (wide) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                tab.settings.viewportMode = if (wide) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            }
            "active" -> active(value as Boolean)
            "revealed" -> revealed(value as Boolean)
            "painted" -> (value as Runnable).let { if (painted) it.run() else waiting = it }
            "dispose" -> dispose()
            else -> throw IllegalArgumentException("Unknown page call $name")
        }
        return null
    }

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
            if (!committed || !loading) tell("changed", url)
            committed = true
            port = connected
            if (bound) tell("connected", Consumer<String> { text ->
                if (port === connected) connected.postMessage(JSONObject().put("type", "message").put("data", text))
            })
            connected.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, from: Port) {
                    if (from !== port || message !is JSONObject) return
                    when (message.optString("type")) {
                        "windowLink" -> tapped(message.optString("url"))
                        "hello" -> if (bound) from.postMessage(JSONObject().put("type", "start")
                            .put("code", code).put("revealed", visibleSite))
                        "message" -> if (bound) tell("message", message.optString("data"))
                    }
                }
                override fun onDisconnect(from: Port) {
                    if (from !== port) return
                    port = null
                    tell("changed", url)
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
                    tell("failed")
                    // Only our own loadUri is known to be a GET. Never reconstruct a site form.
                    tell("offline", requested?.takeIf { it == uri })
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
                    tell("changed", location)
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
                tell("started", location)
            }
            override fun onProgressChange(s: GeckoSession, progress: Int) { percent = progress }
            override fun onPageStop(s: GeckoSession, success: Boolean) {
                if (closed || !loading) return
                loading = false
                requested = null
                if (address != null && (success || !committed)) {
                    // A blank or restored document may have no contentful paint.
                    painted = true
                    tell("finished")
                    val done = waiting
                    waiting = null
                    done?.run()
                }
            }
        }
        tab.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstContentfulPaint(s: GeckoSession) {
                if (closed || address == null) return
                painted = true
                tell("committed")
                val done = waiting
                waiting = null
                done?.run()
            }
            override fun onCrash(s: GeckoSession) = tell("lost")
            override fun onKill(s: GeckoSession) = tell("lost")
        }
        tab.open(GeckoEngine.runtime(context))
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
        }, { post { if (!closed) tell("unavailable") } })
    }

    private fun navigate(url: String) {
        if (closed) return
        requested = url
        if (ready) tab.loadUri(url) else pending = url
    }
    private fun active(started: Boolean) {
        this.started = started
        if (!started) prompts.dismiss()
        if (!closed) tab.setActive(started)
    }
    private fun revealed(shown: Boolean) {
        if (!shown || !isFocusable) prompts.dismiss()
        visibleSite = shown
        tab.accessibility.setView(if (shown && isFocusable) this else null)
        tab.setFocused(shown && isFocusable)
        port?.postMessage(JSONObject().put("type", "revealed").put("revealed", shown))
    }
    private fun dispose() {
        if (closed) return
        closed = true
        prompts.dismiss()
        waiting = null
        retire()
        try {
            if (session === tab) releaseSession()
        } finally {
            if (tab.isOpen) tab.close()
        }
    }
}
