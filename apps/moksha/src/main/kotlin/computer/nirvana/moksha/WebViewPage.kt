package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.security.KeyChain
import android.security.KeyChainAliasCallback
import android.security.KeyChainException
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.ClientCertRequest
import android.webkit.ConsoleMessage
import android.webkit.ConsoleMessage.MessageLevel
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebView.WebViewTransport
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewCompat.WebMessageListener
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewRenderProcess
import androidx.webkit.WebViewRenderProcessClient
import computer.nirvana.moksha.SitePolicy.mayHandOff
import computer.nirvana.moksha.SitePolicy.mayShowUi
import computer.nirvana.moksha.SitePolicy.mayUse
import computer.nirvana.moksha.SitePolicy.usersGesture
import computer.nirvana.moksha.WebFeatures.has
import computer.nirvana.moksha.WebsitePage.History
import computer.nirvana.moksha.WebsiteSettings.apply
import computer.nirvana.moksha.WebsiteSettings.configurationChanged
import computer.nirvana.moksha.legacy.LegacyNames
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.Collections
import java.util.function.Consumer
import java.util.regex.Pattern
import kotlin.concurrent.Volatile

/**
 * A page in Android WebView: the applet's foreground, a website context or a popup. It enforces
 * each view's origin policy and reports to the shell through `Views.Listener`.
  */
internal class WebViewPage private constructor(
    private val activity: Activity,
    private val listener: Views.Listener,
    private val page: Views.Page,
    /** Serves the applet's files to the foreground; null for websites. */
    private val assets: WebViewAssetLoader?,
    private val bridge: PageBridge = PageBridge.of(null)
) : WebsitePage {
    /** A website's console messages since its last debug log line, and the origin of the newest. */
    private var consoleErrors = 0
    private var consoleWarnings = 0
    private var consoleOther = 0
    private var consoleOrigin: String? = null
    val web: WebView

    /** True for a website context or popup; false for the applet's foreground. */
    private val website: Boolean
    private var reply: JavaScriptReplyProxy? = null
    private var mediaSubscriber: JavaScriptReplyProxy? = null
    private var script: ScriptHandler? = null

    /** The last navigation the AndroidX listener reported committed; it precedes doUpdateVisitedHistory. */
    private var completed: Navigation? = null

    /** Without the listener: an onPageStarted since the last committed navigation. */
    private var startedSinceCommit = false
    private var lastIndex = -1
    private var lastUrl: String? = null

    /** Counts navigation starts and commits, so a fallback can see whether anything moved. */
    private var moves = 0

    /** The id of the latest `route`; a step of an earlier one, or one a later load, move or reload overtook, stops. */
    private var routing = 0

    /** The latest `route`'s link hint, for its debug log; null when the applet gave none. */
    private var routeHint: String? = null

    /** Counts documents started, so a `route` step can see that the site answered with a load of its own. */
    private var documents = 0
    private var appletProvider: AppletAccessibility? = null
    private var activeEditor: InputConnection? = null
    private var destroyed = false
    private var rendererLost = false
    private var dialogFocus: OnWindowFocusChangeListener? = null

    /** Actions waiting for the page `restore` opened from saved state to commit; null when none waits. */
    private var restoring: MutableList<Runnable>? = null

    /** The level last applied; a new page is awake. */
    private var level = "awake"

    /** The page skips images while covered. */
    private var light = false

    /** True while the shell shows this page; a block rule holds only while it is false. */
    @Volatile
    private var shown = false

    /** The resource block the page module set for the current document; read on WebView's network thread. */
    @Volatile
    private var blocking: NetBlock = NetBlock.NONE

    private fun attach() {
        web.setWebViewClient(Client())
        web.setWebChromeClient(Chrome())
        web.setDownloadListener(DownloadListener { url: String?, userAgent: String?, disposition: String?, mimeType: String?, length: Long ->
            listener.download(
                page,
                url ?: return@DownloadListener,
                userAgent,
                disposition,
                mimeType
            )
        })
    }

    override fun view(): View {
        return web
    }

    override fun url(): String? {
        return web.getUrl()
    }

    override fun load(url: String) {
        page.probe?.loading()
        routing++
        Perf.span("loadUrl", page.role).use { ignored ->
            web.loadUrl(url)
        }
    }

    override fun saveState(): Any? {
        if (rendererLost) return null
        val state = Bundle()
        return if (web.saveState(state) == null) null else state
    }

    override fun restore(state: Any?, url: String) {
        routing++
        if (state !is Bundle || web.restoreState(state) == null) {
            web.loadUrl(url)
            return
        }
        restoring = ArrayList<Runnable>()
        web.postDelayed(Runnable { this.restored() }, WebsitePage.RESTORE_WAIT_MS)
    }

    override fun afterRestore(action: Runnable) {
        if (restoring != null) restoring!!.add(action)
        else if (!destroyed) action.run()
    }

    /** The restored page committed, or waited long enough: the actions sent meanwhile run in order. */
    private fun restored() {
        val actions = restoring
        restoring = null
        if (actions == null || destroyed) return
        for (action in actions) action.run()
    }

    override fun replace(url: String) {
        routing++
        val replace = "(location.replace(" + JSONObject.quote(url) + "), true)"
        web.evaluateJavascript(replace, ValueCallback { result: String? ->
            if (!destroyed && "true" != result) web.loadUrl(url)
        })
    }

    /**
     * When the page takes the click and starts no navigation within LINK_FALLBACK_MS of the script's
     * callback, the URL loads as before. The time counts from the callback, as in go().
      */
    override fun followLink(url: String) {
        routing++
        val before = moves
        web.evaluateJavascript(
            FOLLOW_LINK + "(" + JSONObject.quote(url) + ")",
            ValueCallback { result: String? ->
                if (destroyed) return@ValueCallback
                if ("2" != result) {
                    web.loadUrl(url)
                    return@ValueCallback
                }
                web.postDelayed(Runnable {
                    if (!destroyed && moves == before) web.loadUrl(url)
                }, LINK_FALLBACK_MS)
            })
    }

    /** Each step waits ROUTE_ANSWER_MS from its script's callback, as followLink and go() count. */
    override fun route(url: String, replace: Boolean, linkHint: String?) {
        val id = ++routing
        val docs = documents
        routeHint = linkHint
        if (!WebsitePage.tryLink(replace, linkHint)) {
            routeHistory(id, url, replace, docs)
            return
        }
        val before = moves
        val started = SystemClock.uptimeMillis()
        web.evaluateJavascript(
            FOLLOW_LINK + "(" + JSONObject.quote(url) + ")",
            ValueCallback { result: String? ->
                if (destroyed || id != routing) return@ValueCallback
                val found = "1" == result || "2" == result
                if ("2" != result) {
                    WebsitePage.logLink(page, routeHint, found, false, false, started)
                    routeHistory(id, url, false, docs)
                    return@ValueCallback
                }
                web.postDelayed(Runnable {
                    if (destroyed || id != routing) return@Runnable
                    val moved = moves != before
                    WebsitePage.logLink(page, routeHint, true, true, moved, started)
                    if (!moved) routeHistory(id, url, false, docs)
                }, WebsitePage.ROUTE_ANSWER_MS)
            })
    }

    /**
     * A document the site started since `route` began (`docs`) is its answer: the check would run in
     * that document, or in the old one mid-unload, and a fallback load would land on top of it.
      */
    private fun routeHistory(id: Int, url: String, replace: Boolean, docs: Int) {
        val started = SystemClock.uptimeMillis()
        web.evaluateJavascript(
            ROUTE + "(" + JSONObject.quote(url) + ", " + replace + ")",
            ValueCallback { result: String? ->
                if (destroyed || id != routing) return@ValueCallback
                if ("2" == result || documents != docs) {
                    WebsitePage.logRoute(page, "history", routeHint, true, started)
                    return@ValueCallback
                }
                if ("1" != result) {
                    WebsitePage.logRoute(page, "history", routeHint, false, started)
                    routeLoad(url, replace, "3" == result)
                    return@ValueCallback
                }
                web.postDelayed(Runnable {
                    if (destroyed || id != routing) return@Runnable
                    web.evaluateJavascript(ROUTE_ANSWER, ValueCallback { answer: String? ->
                        if (destroyed || id != routing) return@ValueCallback
                        val answered = "true" == answer || documents != docs
                        WebsitePage.logRoute(
                            page,
                            "history",
                            routeHint,
                            answered,
                            started
                        )
                        if (!answered) routeLoad(url, replace, true)
                    })
                }, WebsitePage.ROUTE_ANSWER_MS)
            })
    }

    /** The last step of `route`: a load that replaces the entry the history step made, if it made one. */
    private fun routeLoad(url: String, replace: Boolean, changed: Boolean) {
        WebsitePage.logRoute(page, "load", routeHint, false, SystemClock.uptimeMillis())
        if (changed || replace) replace(url)
        else load(url)
    }

    /**
     * Moves through history in the page, since WebView's own goBack() skips entries left without
     * a user gesture. If nothing starts moving within a second of the page running the script, the
     * native call runs; when it cannot move either, `unmoved` runs. The second counts from the
     * script's callback, so a busy renderer that has not run the script yet is not taken for a
     * page that cannot move.
      */
    override fun go(delta: Int, unmoved: Runnable) {
        routing++
        val before = moves
        web.evaluateJavascript("history.go(" + delta + ")", ValueCallback { ran: String? ->
            web.postDelayed(
                Runnable {
                    if (destroyed || moves != before) return@Runnable
                    if (web.canGoBackOrForward(delta)) {
                        web.goBackOrForward(delta)
                        return@Runnable
                    }
                    unmoved.run()
                }, HISTORY_FALLBACK_MS
            )
        })
    }

    override fun ping(id: Int): Boolean {
        if (destroyed || rendererLost) return false
        web.evaluateJavascript("1", ValueCallback { value: String? ->
            if ("1" == value) page.probe?.answer(id)
        })
        return true
    }

    private fun repeatedHang(): Boolean {
        val cutoff: Long = SystemClock.elapsedRealtime() - HANG_WINDOW_MS
        terminations.values.removeIf { times: ArrayDeque<Long?>? ->
            while (!times!!.isEmpty() && times.getFirst()!! <= cutoff) times.removeFirst()
            times.isEmpty()
        }
        val times: ArrayDeque<Long?>? = terminations.get(page.site.profile)
        return times != null && times.size >= AUTO_RECOVERIES
    }

    fun reloadOnly(confirmed: Boolean): Boolean {
        if (!has(WebViewFeature.GET_WEB_VIEW_RENDERER) || !has(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE) || page.rendererBlocked()) return true
        // Don't count another automatic termination while a confirmed loss is overdue.
        if (!confirmed && !page.retrying && (page.reloadRequested || page.sharedReload || repeatedHang())) return true
        for (other in Views.Page.live) {
            if (!page.sharesProfile(other)) continue
            if (other.isForeground()) return true
            val tab = other.tab as? WebViewPage ?: continue
            if (!tab.listener.presentsWebsite(other)) continue
            // A background window keeps its website revealed. Ask before replacing it,
            // then protect only a sibling the user can still see at the time of the tap.
            if (!confirmed || (other != page && tab.listener.windowVisible())) return true
        }
        return false
    }

    @SuppressLint("RequiresFeature")
    fun terminateRenderer(requested: Boolean): Boolean {
        if (!has(WebViewFeature.GET_WEB_VIEW_RENDERER)
            || !has(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)
        ) return false
        val renderer = WebViewCompat.getWebViewRenderProcess(web)
        if (renderer == null) return false
        // Capture the affected views before termination. Each gets its own loss callback,
        // in no guaranteed order. A replacement view must never inherit the old request.
        val affected: MutableList<Views.Page> = ArrayList<Views.Page>()
        for (other in Views.Page.live) {
            val tab = other.tab as? WebViewPage ?: continue
            if (other != page && page.sharesProfile(other)
                && WebViewCompat.getWebViewRenderProcess(tab.web) === renderer
            ) affected.add(other)
        }
        if (!renderer.terminate()) return false
        page.reloadRequested = requested
        page.expectTermination()
        for (other in affected) {
            other.expectTermination()
            other.sharedReload = other.sharedReload or requested
        }
        if (!requested) {
            terminations.computeIfAbsent(page.site.profile) { key: String? -> java.util.ArrayDeque<Long?>() }!!
                .addLast(SystemClock.elapsedRealtime())
        }
        return true
    }

    override fun reload() {
        page.probe?.loading()
        routing++
        web.reload()
    }

    override fun history(): History {
        val list = web.copyBackForwardList()
        val urls: MutableList<String> = ArrayList<String>()
        for (i in 0..<list.getSize()) urls.add(list.getItemAtIndex(i).getUrl())
        return History(list.getCurrentIndex(), list.getSize(), urls)
    }

    override fun canGoBack(): Boolean {
        return web.canGoBack()
    }

    override fun goBack() {
        routing++
        web.goBack()
    }

    @SuppressLint("RequiresFeature") // MainActivity checks WEB_MESSAGE_LISTENER before creating any view.
    override fun post(message: String) {
        if (reply != null) reply!!.postMessage(bridge.outgoing(message))
    }

    override fun channel(): Any? {
        return reply
    }

    override fun postsBytes(): Boolean {
        return has(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)
    }

    @SuppressLint("RequiresFeature") // Callers check postsBytes() first.
    override fun postBytes(bytes: ByteArray) {
        if (reply != null) reply!!.postMessage(bytes)
    }

    override fun userAgent(): String? {
        return web.getSettings().getUserAgentString()
    }

    @Throws(Input.Refused::class)
    override fun input(events: JSONArray) {
        if (!Perf.awakeClip()) {
            Input.dispatch(web, events)
            return
        }
        web.setClipBounds(null)
        try {
            Input.dispatch(web, events)
        } finally {
            applyClip()
        }
    }

    /** Keep the full viewport and visible document while limiting drawing under the applet. */
    private fun applyClip() {
        if (!page.isContext() || !Perf.awakeClip()) return
        val covered = !shown && !page.fullScreen && (web.getParent() !is Views.Revealed)
        web.setClipBounds(if (covered && "awake" == level) Rect(0, 0, 1, 1) else null)
    }

    /**
     * WebView runs a hidden page as it runs a shown one; the shell's reparenting is enough. Only
     * the page module's resource block changes: it is lifted while the page is shown, and the
     * images it held back load without a reload.
      */
    override fun setRevealed(revealed: Boolean) {
        if (page.probe != null && shown != revealed) {
            if (revealed) page.probe?.reset()
            else page.probe?.covered()
        }
        shown = revealed
        notifyMedia()
        applyClip()
        applyImages()
    }

    /** Never `pauseTimers()`: it stops every WebView in the process, the applet's own page too. */
    override fun setActivity(level: String) {
        if (level == this.level) {
            applyClip()
            return
        }
        this.level = level
        applyClip()
        page.probe?.resting("resting" == level)
        if ("resting" == level) {
            web.setVisibility(View.INVISIBLE)
            web.onPause()
        } else {
            web.onResume()
            web.setVisibility(if ("awake" == level) View.VISIBLE else View.INVISIBLE)
        }
        sampleFrames()
    }

    private var sampleId = 0

    // A callback loop itself requests frames. Keep it out of ordinary traces and CPU runs.
    private fun sampleFrames() {
        if (!Perf.frameProbe() || !page.isContext() || destroyed || rendererLost) return
        val id = ++sampleId
        frameSnapshot(id, false)
        web.postDelayed(Runnable {
            if (!destroyed && !rendererLost && id == sampleId) frameSnapshot(id, true)
        }, 3000)
    }

    private fun frameSnapshot(id: Int, end: Boolean) {
        val state = ("frames " + page.ref.optString("appletId") + " " + page.role + " " + level
                + " sample=" + id + " phase=" + (if (end) "end" else "start") + " visibility=" + web.getVisibility()
                + " shown=" + web.isShown() + " window=" + web.getWindowVisibility()
                + " parent=" + (if (web.getParent() == null) "none" else web.getParent().javaClass.getName()))
        Perf.log(state)
        val script = if (end) """
            (() => {
              const sample = window.__mokshaFrameProbe;
              if (!sample) return null;
              delete window.__mokshaFrameProbe;
              return [document.visibilityState, Math.round(sample.count * 1000 / (performance.now() - sample.start))];
            })()

            """.trimIndent() else """
            (() => {
              const sample = window.__mokshaFrameProbe = { start: performance.now(), count: 0 };
              function frame() {
                if (window.__mokshaFrameProbe !== sample || performance.now() - sample.start > 3500) return;
                sample.count++;
                requestAnimationFrame(frame);
              }
              requestAnimationFrame(frame);
              return [document.visibilityState, null];
            })()

            """.trimIndent()
        web.evaluateJavascript(script, ValueCallback { result: String? ->
            if (destroyed || rendererLost || id != sampleId || result == null) return@ValueCallback
            // Never log arbitrary page output.
            try {
                val values = JSONArray(result)
                val visibility = values.optString(0)
                if ("hidden" != visibility && "visible" != visibility) return@ValueCallback
                Perf.log(
                    ("document " + page.role + " sample=" + id + " visibility=" + visibility
                            + (if (end) " rafPerS=" + values.optInt(1, -1) else ""))
                )
            } catch (ignored: JSONException) { /* Navigation interrupted the sample. */
            }
        })
    }

    /** Turning it off fetches the images the shown document already references, without a reload. */
    override fun setLight(on: Boolean) {
        if (on == light) return
        light = on
        applyImages()
    }

    /** Images load unless the host made the page light or the page module blocks them while hidden. */
    private fun applyImages() {
        val block = light || (!shown && blocking.images)
        if (web.getSettings().getBlockNetworkImage() != block) web.getSettings()
            .setBlockNetworkImage(block)
    }

    init {
        website = !page.isForeground()
        Perf.span("constructor", page.role).use { ignored ->
            web = object : WebView(
                activity
            ) {
                override fun onAttachedToWindow() {
                    super.onAttachedToWindow()
                    // The cover animation has finished when the view rejoins the hidden container.
                    applyClip()
                }

                private var imeEnter = Long.MIN_VALUE

                override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
                    activeEditor = null
                    val connection = super.onCreateInputConnection(info) ?: return null
                    if (!page.isForeground()) return connection
                    val wrapper = object : InputConnectionWrapper(connection, false) {
                        override fun performEditorAction(action: Int): Boolean {
                            if (action != EditorInfo.IME_ACTION_GO && action != EditorInfo.IME_ACTION_DONE &&
                                action != EditorInfo.IME_ACTION_SEND && action != EditorInfo.IME_ACTION_SEARCH) {
                                return super.performEditorAction(action)
                            }
                            return submit { super.performEditorAction(action) }
                        }

                        override fun sendKeyEvent(event: KeyEvent): Boolean {
                            if (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0 || !event.isEnter() ||
                                !event.isActivationKey(true)) return super.sendKeyEvent(event)
                            return submit { super.sendKeyEvent(event) }
                        }

                        private fun submit(forward: () -> Boolean): Boolean {
                            // Chromium can serve the IME on a worker. Queue the guard before
                            // submitting, since the page can request an action during submission.
                            val editor = this
                            var finish: ((Boolean) -> Boolean)? = null
                            var document = -1
                            val ui = android.os.Handler(android.os.Looper.getMainLooper())
                            fun onMain(work: () -> Unit) {
                                if (android.os.Looper.myLooper() === ui.looper) work() else ui.post(work)
                            }
                            onMain {
                                if (activeEditor === editor && isShown && hasFocus() && hasWindowFocus() &&
                                    !destroyed && !rendererLost && listener.acceptsActivation(page)) {
                                    document = documents
                                    finish = listener.beginActivation(page)
                                }
                            }
                            var handled = false
                            try {
                                handled = forward()
                                return handled
                            } finally {
                                onMain { finish?.invoke(handled && document == documents && !destroyed && !rendererLost) }
                            }
                        }
                    }
                    activeEditor = wrapper
                    return wrapper
                }

                override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
                    // The IME can translate Enter to submit without a second dispatch to WebView.
                    if (page.isForeground() && isShown && hasFocus() && hasWindowFocus() &&
                        onCheckIsTextEditor() && event.isEnter() && event.isActivationKey(true) && listener.acceptsActivation(page)) {
                        imeEnter = event.downTime
                        listener.activated(page)
                    }
                    return super.dispatchKeyEventPreIme(event)
                }

                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val handled = super.dispatchKeyEvent(event)
                    if (handled && page.isForeground() && isShown && hasFocus() && hasWindowFocus() &&
                        !(event.isEnter() && event.downTime == imeEnter) &&
                        event.isActivationKey(onCheckIsTextEditor())) listener.activated(page)
                    return handled
                }

                override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
                    if (page.isContext() && !shown) return null
                    val delegate = super.getAccessibilityNodeProvider() ?: return null
                    if (!page.isForeground()) return delegate
                    val existing = appletProvider
                    if (existing?.provider === delegate) return existing
                    lateinit var next: AppletAccessibility
                    next = AppletAccessibility(this, delegate, { listener.beginActivation(page) }) {
                        !destroyed && !rendererLost && appletProvider === next &&
                            isShown && hasWindowFocus() && listener.acceptsActivation(page)
                    }
                    appletProvider = next
                    return next
                }
            }
        }
        // A WebView page always runs in a WebView profile.
        apply(web, website, page.site as WebViewSites)
    }

    /**
     * A message of the network script: a new document starts without a block, and a `block` from
     * the page module replaces the last one. Only the main frame's script reaches here.
      */
    private fun netMessage(data: String, sender: JavaScriptReplyProxy?) {
        if (!page.isContext()) return
        try {
            val message = JSONObject(data)
            val type = message.optString("type")
            if ("moksha.net.document" == type) mediaSubscriber = null
            if ("moksha.net.holdMedia" == type) {
                mediaSubscriber = if (message.optBoolean("on")) sender else null
                notifyMedia()
                return
            }
            if (!EngineFeatures.netBlock(WebViewSites.ENGINE)) return
            blocking =
                if (NetBlock.Companion.BLOCK == message.optString("type")) NetBlock.of(
                    message
                ) else NetBlock.NONE
        } catch (error: JSONException) {
            blocking = NetBlock.NONE
        }
        applyImages()
        if (DebugLog.any && blocking != NetBlock.NONE) {
            DebugLog.log(
                page.ref.optString("appletId"),
                "website.block",
                "role",
                page.role,
                "rule",
                blocking.describe()
            )
        }
    }

    @SuppressLint("RequiresFeature")
    private fun notifyMedia() {
        if (mediaSubscriber == null || rendererLost || destroyed) return
        mediaSubscriber!!.postMessage(if (shown) "{\"type\":\"moksha.media.shown\"}" else "{\"type\":\"moksha.media.covered\"}")
    }

    override fun configurationChanged() {
        configurationChanged(web, website)
    }

    private fun endNativeDialog() {
        if (dialogFocus == null) return
        activity.getWindow().getDecorView().getViewTreeObserver()
            .removeOnWindowFocusChangeListener(dialogFocus)
        dialogFocus = null
        page.dialog(false)
    }

    override fun destroy() {
        destroyed = true
        endNativeDialog()
        restoring = null
        reply = null
        mediaSubscriber = null
        if (!rendererLost) {
            if (script != null) script!!.remove()
            web.stopLoading()
            web.setWebChromeClient(null)
        }
        if (web.getParent() is ViewGroup) (web.getParent() as ViewGroup).removeView(web)
        web.destroy()
    }

    /**
     * Reads the history list and the flags of the navigation that just committed. The listener's
     * navigation describes this commit only when it ended on the same URL; otherwise the flags
     * come from the start and history bookkeeping.
      */
    private fun committed(): Views.Committed {
        val result = Views.Committed()
        val list = web.copyBackForwardList()
        val item = list.getCurrentItem()
        result.index = list.getCurrentIndex()
        result.size = list.getSize()
        result.url = if (item == null) web.getUrl() else item.getUrl()
        if (completed != null && result.url != null && result.url == completed!!.getUrl()) {
            result.sameDocument = completed!!.isSameDocument()
            result.reload = completed!!.isReload()
        } else {
            result.sameDocument = !startedSinceCommit
            result.reload =
                startedSinceCommit && result.index == lastIndex && result.url != null && result.url == lastUrl
        }
        completed = null
        startedSinceCommit = false
        lastIndex = result.index
        lastUrl = result.url
        return result
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame()) return false
            val url = request.getUrl().toString()
            val scheme = request.getUrl().getScheme()
            val web = "https" == scheme || "http" == scheme
            if (page.isForeground()) return !page.origins.contains(Views.origin(url))
            // A context browses any website; the bridge exists only on declared origins.
            if (web) return false
            // Only the revealed page may hand a link to another app, and only from a tap. A server
            // redirect from a tapped link to mailto: arrives without a gesture and is blocked too.
            // A hidden context may with a `handoff` grant, which also lifts the block after trusted input.
            if (!mayHandOff(page, usersGesture(page, request.hasGesture(), SitePolicy.HANDOFF))) return true
            listener.useGrant(page)
            val intent = Handoff.intent(url)
            if (intent == null) return true
            if (listener.handOff(intent)) return true
            val fallback = Handoff.fallback(url)
            if (fallback != null) view.loadUrl(fallback)
            else Toast.makeText(activity, "No app can open this link", Toast.LENGTH_SHORT).show()
            return true
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.getUrl()
            // Google's sign-in frames load its refusal in a subframe, which doUpdateVisitedHistory never sees.
            if (!request.isForMainFrame() && EngineFeatures.googleRefused(url.toString())) {
                view.post(Runnable {
                    listener.featureNeeded(
                        page,
                        EngineFeatures.Feature.GOOGLE_SIGN_IN
                    )
                })
            }
            val rule = blocking
            if (website && !shown && rule != NetBlock.NONE && !request.isForMainFrame() && rule.blocks(
                    request
                )
            ) return NetBlock.empty()
            val path = url.getPath()
            if (assets == null || !page.origins.contains(Views.origin(url.toString()))) return null
            if (path != null && path.startsWith(LegacyNames.PICKED_FILES)) return listener.pickedFile(
                path.substring(
                    LegacyNames.PICKED_FILES.length
                )
            )
            val file = assets.shouldInterceptRequest(url)
            // Nothing else on the applet's origin exists: its origin never reaches the network.
            return if (file != null) file else notFound()
        }

        // onPageStarted fires at commit, once per cross-document navigation, with the final URL.
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (Perf.trace() && !page.startedTraced) {
                page.startedTraced = true
                Perf.mark(page.role + ".pageStarted")
            }
            appletProvider = null
            activeEditor = null
            endNativeDialog()
            page.sharedReload = false
            page.reloadRequested = page.sharedReload
            page.capturing = false
            page.downloads = 0
            // A document off the declared origins has no network script to start it without a block.
            if (blocking != NetBlock.NONE && !page.origins.contains(
                    Views.origin(
                        url
                    )
                )
            ) {
                blocking = NetBlock.NONE
                applyImages()
            }
            if (!page.isContext()) return
            page.probe?.documentChanged()
            startedSinceCommit = true
            moves++
            documents++
            sampleFrames()
            listener.documentStarted(page, url)
        }

        // The callback's isReload is wrong for reloads; committed() takes the flags from the listener.
        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (EngineFeatures.googleRefused(url)) listener.featureNeeded(
                page,
                EngineFeatures.Feature.GOOGLE_SIGN_IN
            )
            if (page.opener != null) {
                listener.popupNavigated(page, url)
                return
            }
            if (!page.isContext()) return
            moves++
            listener.contextNavigated(page, committed())
            if (restoring != null) web.post(Runnable { this@WebViewPage.restored() })
        }

        /** A hidden page can't ask; its server's error page shows, and Reload asks once it is shown. */
        override fun onReceivedHttpAuthRequest(
            view: WebView?,
            handler: HttpAuthHandler,
            host: String?,
            realm: String?
        ) {
            if (!mayShowUi(page)) {
                handler.cancel()
                return
            }
            listener.httpAuth(page, object : Requests.AuthRequest {
                override fun proceed(user: String, password: String) {
                    handler.proceed(user, password)
                }

                override fun cancel() {
                    handler.cancel()
                }
            }, host, realm)
        }

        /**
         * A hidden page's request is ignored rather than cancelled: WebView remembers a cancel for
         * the session, and ignoring lets the site ask again once it is shown.
          */
        override fun onReceivedClientCertRequest(view: WebView?, request: ClientCertRequest) {
            if (!mayShowUi(page)) {
                request.ignore()
                return
            }
            KeyChain.choosePrivateKeyAlias(
                activity,
                KeyChainAliasCallback { alias: String? ->
                    if (alias == null) {
                        request.cancel()
                        return@KeyChainAliasCallback
                    }
                    Thread(Runnable {
                        try {
                            val key = KeyChain.getPrivateKey(activity, alias)
                            val chain = KeyChain.getCertificateChain(activity, alias)
                            if (key == null || chain == null) request.cancel()
                            else request.proceed(key, chain)
                        } catch (error: KeyChainException) {
                            request.cancel()
                        } catch (error: InterruptedException) {
                            request.cancel()
                        }
                    }, "moksha-client-cert").start()
                },
                request.getKeyTypes(),
                request.getPrincipals(),
                request.getHost(),
                request.getPort(),
                null
            )
        }

        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?
        ): Boolean {
            rendererLost = true
            listener.rendererGone(page)
            page.sharedReload = false
            page.reloadRequested = page.sharedReload
            return true
        }
    }

    override fun logConsoleCounts() {
        if (consoleErrors + consoleWarnings + consoleOther == 0) return
        DebugLog.log(
            page.ref.optString("appletId"),
            "website.console",
            "role",
            page.role,
            "error",
            consoleErrors,
            "warning",
            consoleWarnings,
            "other",
            consoleOther,
            "origin",
            consoleOrigin
        )
        consoleOther = 0
        consoleWarnings = consoleOther
        consoleErrors = consoleWarnings
    }

    private inner class Chrome : WebChromeClient() {
        /** The media request being asked about; null once answered or withdrawn. */
        private var asking: PermissionRequest? = null

        /** The origin whose location question is open, or null, and its callback. */
        private var locating: String? = null
        private var located: GeolocationPermissions.Callback? = null

        /**
         * The question the website is withdrawing while its dialog closes. Every other answer
         * reaches its own request, including one a newer question replaced, which is refused.
          */
        private var withdrawn: Any? = null

        /**
         * With the applet's debug log on: the applet page's errors and warnings, cut short, with
         * their script path and line; for a website only a count per level and the origin, never
         * its text. Returning false keeps WebView's own logcat line.
          */
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (!DebugLog.any) return false
            val level = message.messageLevel()
            val appletId = page.ref.optString("appletId")
            val name = level.name.lowercase()
            val source = Uri.parse(message.sourceId().toString())
            if (!page.isForeground()) {
                if (level == MessageLevel.ERROR) consoleErrors++
                else if (level == MessageLevel.WARNING) consoleWarnings++
                else consoleOther++
                // An inline script has no source address.
                consoleOrigin =
                    if (source.getScheme() == null) "inline" else source.getScheme() + "://" + source.getAuthority()
                if (consoleErrors + consoleWarnings + consoleOther >= CONSOLE_COUNT_MAX) logConsoleCounts()
            } else if (level == MessageLevel.ERROR || level == MessageLevel.WARNING) {
                val text = message.message().toString()
                DebugLog.log(
                    appletId,
                    "console",
                    "level",
                    name,
                    "message",
                    if (text.length > CONSOLE_MAX_CHARS) text.substring(
                        0,
                        CONSOLE_MAX_CHARS
                    ) else text,
                    "source",
                    source.getPath(),
                    "line",
                    message.lineNumber()
                )
            }
            return false
        }

        /**
         * Website pages get protected media (EME, such as Widevine) without asking, shown or hidden,
         * like a browser's default. Camera and microphone only for the shown website, after the user
         * allows them. The applet's own page and MIDI are always refused.
          */
        override fun onPermissionRequest(request: PermissionRequest) {
            val website = page.isContext() || page.opener != null
            var media: String? = null
            val wanted = linkedMapOf<String, String>()
            for (resource in request.getResources()) {
                if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID == resource) {
                    if (website) media = resource
                } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE == resource) wanted.put(
                    SiteGrants.CAMERA,
                    resource
                )
                else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE == resource) wanted.put(
                    SiteGrants.MICROPHONE,
                    resource
                )
            }
            if (wanted.isEmpty() || !mayShowUi(page)) {
                if (media != null) request.grant(arrayOf<String>(media))
                else request.deny()
                return
            }
            val protectedMedia = media
            asking = request
            listener.askSite(
                page,
                Views.origin(request.getOrigin().toString()),
                ArrayList<String>(wanted.keys),
                Consumer { allowed: MutableSet<String?>? ->
                    if (withdrawn === request) return@Consumer
                    if (asking === request) asking = null
                    val grant: MutableList<String?> = ArrayList<String?>()
                    for (entry in wanted.entries) if (allowed!!.contains(entry.key)) grant.add(entry.value)
                    if (!grant.isEmpty()) page.capturing = true
                    if (protectedMedia != null) grant.add(protectedMedia)
                    if (grant.isEmpty()) {
                        request.deny()
                        return@Consumer
                    }
                    request.grant(grant.toTypedArray<String?>())
                })
        }

        /** WebView keeps nothing (`retain` false); `SiteGrants` remembers the answer instead. */
        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: GeolocationPermissions.Callback
        ) {
            if (!mayUse(page, SitePolicy.LOCATION)) {
                callback.invoke(origin, false, false)
                return
            }
            listener.useGrant(page)
            locating = origin
            located = callback
            listener.askSite(
                page,
                Views.origin(origin),
                mutableListOf(SiteGrants.LOCATION),
                Consumer { allowed: MutableSet<String?>? ->
                    if (withdrawn === callback) return@Consumer
                    if (origin == locating) locating = null
                    callback.invoke(origin, allowed!!.contains(SiteGrants.LOCATION), false)
                })
        }

        override fun onGeolocationPermissionsHidePrompt() {
            if (locating == null) return
            locating = null
            withdraw(located)
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest?) {
            if (asking !== request) return
            asking = null
            withdraw(request)
        }

        fun withdraw(question: Any?) {
            withdrawn = question
            try {
                listener.cancelAsk()
            } finally {
                withdrawn = null
            }
        }

        override fun onShowFileChooser(
            view: WebView?,
            callback: ValueCallback<Array<Uri>?>,
            params: FileChooserParams
        ): Boolean {
            if (!mayShowUi(page)) return false
            val mode = params.getMode()
            val open =
                mode == FileChooserParams.MODE_OPEN || mode == FileChooserParams.MODE_OPEN_MULTIPLE
            return listener.chooseFiles(
                page, Requests.FileRequest(
                    params.getAcceptTypes(),
                    mode == FileChooserParams.MODE_OPEN_MULTIPLE,
                    open,
                    Consumer { t: Array<Uri>? -> callback.onReceiveValue(t) })
            )
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            // WebView ignores an exit inside this call, which would leave the page in fullscreen; exit after it.
            if (!mayUse(page, SitePolicy.FULLSCREEN)) {
                web.post(Runnable { callback.onCustomViewHidden() })
                return
            }
            listener.useGrant(page)
            listener.showFullScreen(
                Requests.FullScreen(
                    page,
                    view,
                    Runnable { callback.onCustomViewHidden() })
            )
        }

        override fun onHideCustomView() {
            listener.hideFullScreen()
        }

        override fun onJsAlert(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult
        ): Boolean {
            return contextDialog("alert", message, null, result)
        }

        override fun onJsConfirm(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult
        ): Boolean {
            return contextDialog("confirm", message, null, result)
        }

        override fun onJsPrompt(
            view: WebView?,
            url: String?,
            message: String?,
            defaultValue: String?,
            result: JsPromptResult
        ): Boolean {
            return contextDialog("prompt", message, defaultValue, result)
        }

        override fun onJsBeforeUnload(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult
        ): Boolean {
            return contextDialog("beforeunload", message, null, result)
        }

        fun contextDialog(
            kind: String?,
            message: String?,
            defaultValue: String?,
            result: JsResult
        ): Boolean {
            if (!page.isContext() || page.isRevealed()) {
                // WebView owns the result and gives us no dismissal callback. Its dialog
                // takes window focus until the user answers. A popup already pauses probes.
                if (page.opener == null && dialogFocus == null) {
                    page.dialog(true)
                    val decor = activity.getWindow().getDecorView()
                    dialogFocus =
                        OnWindowFocusChangeListener { focused: Boolean -> if (focused) endNativeDialog() }
                    decor.getViewTreeObserver().addOnWindowFocusChangeListener(dialogFocus)
                    // A suppressed dialog never takes focus.
                    decor.postDelayed(
                        Runnable { if (decor.hasWindowFocus()) endNativeDialog() },
                        1000
                    )
                }
                return false
            }
            listener.jsDialog(
                page,
                kind,
                if (message == null) "" else message,
                defaultValue,
                object : Requests.DialogResult {
                    override fun confirm(value: String?) {
                        if (result is JsPromptResult) result.confirm(value)
                        else result.confirm()
                    }

                    override fun cancel() {
                        result.cancel()
                    }
                })
            return true
        }

        /**
         * Only the revealed context opens a window, and only from a tap; a popup's own windows load
         * in place. A hidden context may too with a `window` grant, from the trusted tap that used it.
         * A tapped link goes to the host, which opens it in this context, in another
         * applet or in a popup. A script's window, such as a sign-in, opens as a popup at once so
         * it keeps `window.opener`.
          */
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message
        ): Boolean {
            if (page.opener != null || !usersGesture(page, isUserGesture, SitePolicy.WINDOW) || !mayUse(
                    page,
                    SitePolicy.WINDOW
                )
            ) return false
            listener.useGrant(page)
            val hit = view.getHitTestResult()
            val link =
                if (hit == null || hit.getType() != WebView.HitTestResult.SRC_ANCHOR_TYPE) null else hit.getExtra()
            if (link != null && (link.startsWith("https:") || link.startsWith("http:"))) {
                listener.windowRequested(page, link)
                return false
            }
            val popup = listener.openWindow(page)
            if (popup == null) return false
            // A WebView opener's popup is always a WebView page (Views.popup follows the opener's engine).
            (resultMsg.obj as WebViewTransport).setWebView((popup.tab as WebViewPage).web)
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView?) {
            if (page.opener != null) listener.closeWindow(page)
        }
    }

    /**
     * A page module's resource block for one document of a hidden website: `image` through WebView's
     * image switch, so lifting it loads the images the document already references; `media` and
     * `font` by request, from the file extension or the headers WebView's loaders send; `urls` as
     * globs on the whole URL, where `*` matches any run of characters. Immutable, so WebView's
     * network thread reads it without a lock.
      */
    internal class NetBlock private constructor(
        val images: Boolean,
        private val media: Boolean,
        private val fonts: Boolean,
        private val globs: MutableList<String?>?,
        private val urls: MutableList<Pattern>
    ) {
        /** Whether a subresource request of the hidden page is blocked. Images are left to the image switch. */
        fun blocks(request: WebResourceRequest): Boolean {
            val uri = request.getUrl()
            val scheme = uri.getScheme()
            if ("https" != scheme && "http" != scheme) return false
            val url = uri.toString()
            for (pattern in urls) if (pattern.matcher(url).matches()) return true
            if (!media && !fonts) return false
            val path = if (uri.getPath() == null) "" else uri.getPath()
            val dot = path!!.lastIndexOf('.')
            val extension =
                if (dot < 0 || dot < path.lastIndexOf('/')) "" else path.substring(dot + 1)
                    .lowercase()
            val accept: String = header(request, "Accept")
            if (fonts && (FONTS.contains(extension) || accept.startsWith("font/") || accept.startsWith(
                    "application/font"
                ))
            ) return true
            if (media) {
                if (MEDIA.contains(extension) || accept.startsWith("video/") || accept.startsWith("audio/")) return true
                // Chromium's media loader asks for a byte range with no compression.
                if (!header(request, "Range").isEmpty() && header(
                        request,
                        "Accept-Encoding"
                    ).startsWith("identity;q=1")
                ) return true
            }
            return false
        }

        fun describe(): String {
            val types: MutableList<String?> = ArrayList<String?>()
            if (images) types.add("image")
            if (media) types.add("media")
            if (fonts) types.add("font")
            return types.toString() + " " + globs
        }

        companion object {
            /** The start of the network script's messages on the bridge; the page agent's messages never start so. */
            const val MESSAGE: String = PageBridge.MESSAGE + "net."
            const val BLOCK: String = "moksha.net.block"
            val NONE: NetBlock = WebViewPage.NetBlock(
                false,
                false,
                false,
                mutableListOf<String?>(),
                mutableListOf<Pattern>()
            )
            private val MEDIA = mutableSetOf<String?>(
                "mp4", "m4v", "m4s", "m4a", "mov", "webm", "mkv", "ogg", "ogv", "oga",
                "opus", "mp3", "aac", "wav", "flac", "m3u8", "mpd", "ts"
            )
            private val FONTS = mutableSetOf<String?>("woff", "woff2", "ttf", "otf", "eot")

            fun of(message: JSONObject): NetBlock {
                val types = message.optJSONArray("types")
                val patterns = message.optJSONArray("urls")
                val kinds: MutableSet<String?> = HashSet<String?>()
                run {
                    var i = 0
                    while (types != null && i < types.length()) {
                        kinds.add(types.optString(i))
                        i++
                    }
                }
                val globs: MutableList<String?> = ArrayList<String?>()
                val urls: MutableList<Pattern> = ArrayList<Pattern>()
                var i = 0
                while (patterns != null && i < patterns.length()) {
                    val glob = patterns.optString(i)
                    if (glob.isEmpty()) {
                        i++
                        continue
                    }
                    globs.add(glob)
                    urls.add(glob(glob))
                    i++
                }
                val images = kinds.contains("image")
                val media = kinds.contains("media")
                val fonts = kinds.contains("font")
                if (!images && !media && !fonts && urls.isEmpty()) return NONE
                return NetBlock(
                    images,
                    media,
                    fonts,
                    Collections.unmodifiableList<String?>(globs),
                    Collections.unmodifiableList<Pattern>(urls)
                )
            }

            private fun glob(glob: String): Pattern {
                val regex = StringBuilder()
                val parts: Array<String> = glob.split("\\*".toRegex()).toTypedArray()
                for (i in parts.indices) {
                    if (i > 0) regex.append(".*")
                    regex.append(Pattern.quote(parts[i]))
                }
                return Pattern.compile(regex.toString(), Pattern.DOTALL)
            }

            private fun header(request: WebResourceRequest, name: String): String {
                val headers = request.getRequestHeaders()
                if (headers == null) return ""
                for (entry in headers.entries) {
                    if (name.equals(
                            entry.key,
                            ignoreCase = true
                        ) && entry.value != null
                    ) return entry.value!!.lowercase()
                }
                return ""
            }

            /** The answer to a blocked request: no content, as if the server had nothing. */
            fun empty(): WebResourceResponse {
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    204,
                    "No Content",
                    mutableMapOf<String?, String?>(),
                    ByteArrayInputStream(
                        ByteArray(0)
                    )
                )
            }
        }
    }

    companion object {
        /** How long history.go() may take to start moving before the native fallback runs. */
        private const val HISTORY_FALLBACK_MS: Long = 1000

        /** How long a page that took a link click has to start moving before the URL loads anyway. */
        private const val LINK_FALLBACK_MS: Long = 1000

        /**
         * Offers a navigation to the page as a click on its own link to the URL. A single-page website
         * takes the click and routes inside the document, so its state, such as playing audio, stays.
         * Answers 2 when the page's script prevented the click's default, or stopped the click before
         * the window, which leaves the page to route or follow the link itself. Otherwise the click is
         * cancelled before the link moves, and the shell loads the URL itself: 1 when the page has the
         * link, 0 when it has none. Links written as the URL's path or the whole URL are tried before
         * a scan of every link, which costs a long page much more.
          */
        private val FOLLOW_LINK = """
        (function (target) {
          try {
            var url = new URL(target);
            if (url.origin !== location.origin) return 0;
            var fits = function (a) {
              return a.href === url.href && (!a.target || a.target === "_self") && !a.hasAttribute("download");
            };
            var link;
            if (window.CSS && CSS.escape) {
              var local = url.pathname + url.search + url.hash;
              var exact = 'a[href="' + CSS.escape(local) + '"], a[href="' + CSS.escape(url.href) + '"]';
              link = Array.prototype.find.call(document.querySelectorAll(exact), fits);
            }
            if (!link) link = Array.prototype.find.call(document.querySelectorAll("a[href]"), fits);
            if (!link) return 0;
            var taken = false;
            var reached = false;
            var last = function (event) {
              reached = true;
              taken = event.defaultPrevented;
              if (!taken) event.preventDefault();
            };
            addEventListener("click", last);
            try {
              link.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true, view: window, button: 0 }));
            } finally {
              removeEventListener("click", last);
            }
            return !reached || taken ? 2 : 1;
          } catch (error) {
            return 0;
          }
        })
        """.trimIndent()

        /**
         * The history step of `route`, in the page. Pushes (or replaces) the entry, tells the site with
         * a `popstate` event and watches for a node added or removed under `<html>`; `ROUTE_ANSWER`
         * reads the result later. Answers 0 for another origin or an error before the entry changed,
         * 1 when it changed, 2 when the page is already at the URL, 3 for an error after the change.
         */
        private val ROUTE = """
        (function (target, replace) {
          var key = Symbol.for("moksha.route");
          var changed = false;
          try {
            var url = new URL(target);
            if (url.origin !== location.origin) return 0;
            if (url.href === location.href) return 2;
            var last = window[key];
            if (last) last.observer.disconnect();
            var state = { origin: url.origin, changed: false, observer: null };
            state.observer = new MutationObserver(function (records) {
              for (var i = 0; i < records.length; i++) {
                if (records[i].addedNodes.length || records[i].removedNodes.length) {
                  state.changed = true;
                  state.observer.disconnect();
                  return;
                }
              }
            });
            Object.defineProperty(window, key, { value: state, configurable: true });
            state.observer.observe(document.documentElement, { childList: true, subtree: true });
            history[replace ? "replaceState" : "pushState"](null, "", url.href);
            changed = true;
            dispatchEvent(new PopStateEvent("popstate", { state: null }));
            return 1;
          } catch (error) {
            return changed ? 3 : 0;
          }
        })
        """.trimIndent()

        /** Whether the site answered the `ROUTE` step: a node changed and the document is on the target's origin. */
        private val ROUTE_ANSWER = """
        (function () {
          var key = Symbol.for("moksha.route");
          var state = window[key];
          if (!state) return false;
          state.observer.disconnect();
          delete window[key];
          return state.changed && location.origin === state.origin;
        })()
        """.trimIndent()

        /** The longest applet console message the debug log keeps. */
        private const val CONSOLE_MAX_CHARS = 300

        /** A website's console messages are counted, and one debug log line is written for this many. */
        private const val CONSOLE_COUNT_MAX = 50

        /** A foreground or context view. The bridge listener and start script apply on the page's origins only. */
        @SuppressLint("RequiresFeature") // WebFeatures.supported() and the NAVIGATION_LISTENER check gate every feature call.
        fun document(
            activity: Activity,
            listener: Views.Listener,
            assets: WebViewAssetLoader?,
            page: Views.Page,
            startScript: String?
        ): WebViewPage {
            val tab = WebViewPage(activity, listener, page, assets, PageBridge.of(startScript))
            WebViewCompat.addWebMessageListener(
                tab.web,
                tab.bridge.name,
                page.origins,
                WebMessageListener { view: WebView?, message: WebMessageCompat?, sourceOrigin: Uri?, isMainFrame: Boolean, reply: JavaScriptReplyProxy? ->
                    if (!isMainFrame) return@WebMessageListener
                    // Only the page agent posts bytes, and only for a download the shell asked it to read.
                    if (message!!.getType() == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                        if (tab.reply === reply) listener.blobBytes(
                            page,
                            message.getArrayBuffer()
                        )
                        return@WebMessageListener
                    }
                    val data = tab.bridge.incoming(message.getData() ?: return@WebMessageListener)
                    if (data.startsWith(NetBlock.MESSAGE)) {
                        tab.netMessage(data, reply)
                        return@WebMessageListener
                    }
                    tab.reply = reply
                    if (data.startsWith(Views.BLOB_MESSAGE)) listener.blobMessage(
                        page,
                        data
                    )
                    else listener.documentMessage(page, data)
                })
            if (startScript != null) {
                // A context's agent gets the network tap first, in the same script, so the tap's object is
                // there when the agent starts and gone before any website script runs. The closing read
                // removes it, and ends the early window, when the agent was built without the tap.
                val tap = page.isContext() && EngineFeatures.netTap(WebViewSites.ENGINE)
                val script =
                    if (tap) tab.bridge.script(netScript(activity)!!) + "\n;\n" + startScript +
                        tab.bridge.script("\n;void window.${PageBridge.NET};") else startScript
                tab.script = WebViewCompat.addDocumentStartJavaScript(tab.web, script, page.origins)
            }
            tab.attach()
            if (page.isContext()) {
                if (Perf.hangProbe() && has(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
                    WebViewCompat.setWebViewRenderProcessClient(
                        tab.web,
                        object : WebViewRenderProcessClient() {
                            override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                                page.probe?.unresponsive()
                            }

                            override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
                                page.probe?.responsive()
                            }
                        })
                }
                tab.web.setFocusable(false)
                tab.web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
                if (has(WebViewFeature.NAVIGATION_LISTENER)) {
                    WebViewCompat.addNavigationListener(tab.web, object : NavigationListener {
                        override fun onNavigationStarted(navigation: Navigation) {
                            tab.moves++
                            if (!navigation.isSameDocument()) page.probe?.loading()
                        }

                        override fun onNavigationCompleted(navigation: Navigation) {
                            if (navigation.didCommit()) tab.completed = navigation
                        }
                    })
                }
            }
            return tab
        }

        /**
         * A window the revealed context opened. It shares the opener's site data and has no bridge or
         * start script. Its own windows load in place, so there is never more than one popup.
          */
        fun popup(activity: Activity, listener: Views.Listener, page: Views.Page): WebViewPage {
            val tab = WebViewPage(activity, listener, page, null)
            tab.web.getSettings().setSupportMultipleWindows(false)
            tab.attach()
            return tab
        }

        // A renderer may serve several applets. Count successful automatic terminations by
        // profile, once per process loss, independently of the host's short crash window.
        private val HANG_WINDOW_MS = (10 * 60000).toLong()
        private const val AUTO_RECOVERIES = 2
        private val terminations: MutableMap<String?, ArrayDeque<Long?>?> =
            LinkedHashMap<String?, ArrayDeque<Long?>?>()

        /** The network script (`assets/moksha-webview/net.js`), read once. */
        private var netScript: String? = null

        @Synchronized
        private fun netScript(context: Context): String? {
            if (netScript != null) return netScript
            try {
                context.getAssets().open("moksha-webview/net.js").use { `in` ->
                    val out = ByteArrayOutputStream()
                    val chunk = ByteArray(16384)
                    var n: Int
                    while ((`in`.read(chunk).also { n = it }) > 0) {
                        out.write(chunk, 0, n)
                    }
                    netScript = out.toString("UTF-8")
                }
            } catch (error: IOException) {
                throw IllegalStateException(
                    "The WebView network script is missing from the APK",
                    error
                )
            }
            return netScript
        }

        /** An empty 404, for a path on an applet's origin that has no file. */
        private fun notFound(): WebResourceResponse {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                404,
                "Not Found",
                mutableMapOf<String?, String?>(),
                ByteArrayInputStream(
                    ByteArray(0)
                )
            )
        }
    }
}
