package computer.nirvana.moksha

import android.app.Activity
import android.app.DatePickerDialog
import android.app.DatePickerDialog.OnDateSetListener
import android.app.Dialog
import android.app.TimePickerDialog
import android.app.TimePickerDialog.OnTimeSetListener
import android.content.ContentResolver
import android.content.DialogInterface
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.security.KeyChain
import android.security.KeyChainAliasCallback
import android.text.format.DateFormat
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AdapterView.OnItemClickListener
import android.widget.ArrayAdapter
import android.widget.DatePicker
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TimePicker
import android.widget.Toast
import computer.nirvana.moksha.SitePolicy.granted
import computer.nirvana.moksha.SitePolicy.mayHandOff
import computer.nirvana.moksha.SitePolicy.mayShowUi
import computer.nirvana.moksha.SitePolicy.mayUse
import computer.nirvana.moksha.SitePolicy.usersGesture
import computer.nirvana.moksha.WebsitePage.History
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.ui.Ui
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.HistoryDelegate
import org.mozilla.geckoview.GeckoSession.HistoryDelegate.HistoryList
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaCallback
import org.mozilla.geckoview.GeckoSession.ProgressDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BeforeUnloadPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.CertificateRequest
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt.Choice
import org.mozilla.geckoview.GeckoSession.PromptDelegate.DateTimePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptInstanceDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtension.MessageDelegate
import org.mozilla.geckoview.WebExtension.Port
import org.mozilla.geckoview.WebExtension.PortDelegate
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.Consumer
import java.util.function.Function
import java.util.regex.Pattern
import kotlin.math.max
import kotlin.math.min

/**
 * A website context in GeckoView. The built-in extension (`assets/moksha-gecko/`) connects a
 * native port from each top-level document; on the context's declared origins the page sends the
 * start script through it, and the port carries the page agent's messages both ways, as WebView's
 * message listener does. Navigation reports match `WebViewPage`'s: `documentStarted` for a new
 * document, then `contextNavigated` with the session history's index and size. A popup is a page
 * of its own session, which GeckoView opens, so the website keeps `window.opener`.
  */
internal class GeckoPage private constructor(
    private val activity: Activity,
    private val listener: Views.Listener,
    private val page: Views.Page,
    private val startScript: String?,
    open: Boolean
) : WebsitePage {
    private val bridge = PageBridge.of(startScript)
    private val session: GeckoSession
    private val view: GeckoView

    /** The level last applied; a new page is awake. */
    private var level = "awake"
    private val main = Handler(Looper.getMainLooper())

    /** Loads asked for before the bridge extension was ready, in order. */
    private var waiting: MutableList<Runnable>? = ArrayList<Runnable>()

    /** The current top-level document's port, whatever its origin; null between documents. */
    private var port: Port? = null

    /** An installed extension can predate the probe even after an app upgrade. */
    private var supportsPing = false

    /** The old port can survive a reload until the replacement document connects. */
    private var reloadUntil: Long = 0

    /** Whether `port`'s document is on a declared origin, so the agent runs there and may message. */
    private var bound = false

    /** Whether the shell shows this page, as `setRevealed` last said; the bridge lifts its block while it is. */
    private var revealed = false
    private var url: String? = null
    private var history = History(-1, 0, emptyList())

    /** A document started loading since the last commit, so the next commit is a new document. */
    private var startedSinceCommit = false

    /** The loading document was reported to the listener, by its bridge or its commit, whichever came first. */
    private var startReported = false

    /** The entry a history move or a replacing load asked for; the next commit lands there. */
    private var expectedIndex = -1
    private var lastUrl: String? = null

    /** Counts navigation starts and commits, so a fallback can see whether anything moved. */
    private var moves = 0

    /** The id of the latest followLink request, and what to do with the page's answer to it. */
    private var followed = 0
    private var following: Consumer<JSONObject?>? = null

    /**
     * The id of the latest `route`, and what to do with the page's answer to its history step. A
     * later load, move or reload raises the id, so the steps still waiting stop.
      */
    private var routing = 0

    /** The latest `route`'s link hint, for its debug log; null when the applet gave none. */
    private var routeHint: String? = null
    private var routed: Consumer<JSONObject?>? = null

    /** Ends the waiting history step without the bridge's answer; null when none waits. */
    private var routeEnd: Runnable? = null

    /** Counts documents started, so a `route` step can see that the site answered with a load of its own. */
    private var documents = 0
    private var canGoBack = false
    private var destroyed = false

    /** The website's own dialog (alert, confirm, prompt) on screen; null when none. */
    private var dialog: Dialog? = null

    /** The session's last saved state, which a session whose content process Android killed is restored from. */
    private var saved: GeckoSession.SessionState? = null

    /**
     * Actions waiting for the page `restore` opened from saved state, until its history list
     * arrives after the commit; null when none waits.
      */
    private var restoring: MutableList<Runnable>? = null

    /** Android killed the content process; the session restores when the page is next needed. */
    private var killed = false

    /** When Android killed this page's content process recently, oldest first. */
    private val kills = ArrayDeque<Long?>()

    /** Where the view sat before the website took the full screen; null when not full screen. */
    private var fullParent: ViewGroup? = null
    private var fullIndex = 0
    private var fullParams: ViewGroup.LayoutParams? = null

    /** Runs a load now, or once the bridge extension is ready. */
    private fun whenReady(load: Runnable) {
        if (waiting != null) waiting!!.add(load)
        else if (!destroyed) {
            revive()
            if (!session.isOpen()) session.open(GeckoEngine.runtime(activity))
            load.run()
        }
    }

    override fun view(): View {
        return view
    }

    override fun url(): String? {
        return url
    }

    override fun load(url: String) {
        routing++
        whenReady(Runnable { session.loadUri(url) })
    }

    override fun saveState(): Any? {
        return saved
    }

    override fun restore(state: Any?, url: String) {
        routing++
        if (state !is GeckoSession.SessionState) {
            whenReady(Runnable { session.loadUri(url) })
            return
        }
        restoring = ArrayList<Runnable>()
        main.postDelayed(Runnable { this.restored() }, WebsitePage.RESTORE_WAIT_MS)
        whenReady(Runnable { session.restoreState(state) })
    }

    override fun afterRestore(action: Runnable) {
        if (restoring != null) restoring!!.add(action)
        else if (!destroyed) action.run()
    }

    /** The restored page's history arrived, or it waited long enough: the actions sent meanwhile run in order. */
    private fun restored() {
        val actions = restoring
        restoring = null
        if (actions == null || destroyed) return
        for (action in actions) action.run()
    }

    override fun replace(url: String) {
        routing++
        whenReady(Runnable {
            expectedIndex = max(0, history.index)
            session.load(
                GeckoSession.Loader().uri(url).flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY)
            )
        })
    }

    /**
     * The bridge content script runs the same link step as WebView's FOLLOW_LINK script. Without a
     * port, or when the page does not take the click, or takes it and does not move within
     * LINK_FALLBACK_MS, the URL loads.
      */
    override fun followLink(url: String) {
        val route = ++routing
        if (port == null || SystemClock.uptimeMillis() < reloadUntil) {
            load(url)
            return
        }
        val id = ++followed
        val before = moves
        following = Consumer { answer: JSONObject? ->
            if (destroyed || route != routing || moves != before) return@Consumer
            if (!answer!!.optBoolean("taken")) {
                load(url)
                return@Consumer
            }
            main.postDelayed(Runnable {
                if (!destroyed && route == routing && moves == before) load(
                    url
                )
            }, LINK_FALLBACK_MS)
        }
        try {
            port!!.postMessage(JSONObject().put("type", "followLink").put("id", id).put("url", url))
        } catch (error: JSONException) {
            following = null
            load(url)
            return
        } catch (error: IllegalStateException) {
            following = null
            load(url)
            return
        }
        // An inactive content script can accept a message without ever answering it.
        main.postDelayed(Runnable {
            if (destroyed || route != routing || id != followed || following == null) return@Runnable
            following = null
            if (moves == before) load(url)
        }, ROUTE_LATE_MS)
    }

    /**
     * The bridge content script runs both page steps: the link step of followLink, then the
     * history step, which answers `routed` once the site changed the page or ROUTE_ANSWER_MS passed.
      */
    override fun route(url: String, replace: Boolean, linkHint: String?) {
        val id = ++routing
        val docs = documents
        routeHint = linkHint
        if (!WebsitePage.tryLink(replace, linkHint) || port == null) {
            routeHistory(id, url, replace, docs)
            return
        }
        val link = ++followed
        val before = moves
        val started = SystemClock.uptimeMillis()
        following = Consumer { answer: JSONObject? ->
            if (destroyed || id != routing) return@Consumer
            if (!answer!!.optBoolean("taken")) {
                WebsitePage.logLink(
                    page,
                    routeHint,
                    answer.optBoolean("found"),
                    false,
                    false,
                    started
                )
                routeHistory(id, url, false, docs)
                return@Consumer
            }
            main.postDelayed(Runnable {
                if (destroyed || id != routing) return@Runnable
                val moved = moves != before
                WebsitePage.logLink(page, routeHint, true, true, moved, started)
                if (!moved) routeHistory(id, url, false, docs)
            }, WebsitePage.ROUTE_ANSWER_MS)
        }
        try {
            port!!.postMessage(
                JSONObject().put("type", "followLink").put("id", link).put("url", url)
            )
        } catch (error: JSONException) {
            following = null
            routeHistory(id, url, false, docs)
        }
    }

    /**
     * A document the site started since `route` began (`docs`) is its answer, and no load follows.
     * The bridge's answer can also never come: the site loaded a document, or the content process
     * or the port went away after the message was posted. The step then ends at once when the port
     * disconnects or the process is killed, else after ROUTE_LATE_MS, and a load follows only when
     * no document started; a `pushState` commit raised `moves`.
      */
    private fun routeHistory(id: Int, url: String, replace: Boolean, docs: Int) {
        val started = SystemClock.uptimeMillis()
        // A replacing step's commit stays on the current entry, as `replace` does.
        if (replace) expectedIndex = max(0, history.index)
        routed = Consumer { answer: JSONObject? ->
            routeEnd = null
            if (destroyed || id != routing) return@Consumer
            val answered = answer!!.optBoolean("answered") || documents != docs
            WebsitePage.logRoute(page, "history", routeHint, answered, started)
            if (!answered) routeLoad(url, replace, answer.optBoolean("pushed"))
        }
        if (port == null) {
            routed!!.accept(JSONObject())
            return
        }
        val before = moves
        try {
            port!!.postMessage(
                JSONObject().put("type", "route").put("id", id).put("url", url)
                    .put("replace", replace)
                    .put("waitMs", WebsitePage.ROUTE_ANSWER_MS)
            )
        } catch (error: JSONException) {
            routed!!.accept(JSONObject())
            return
        }
        val end: Runnable = object : Runnable {
            override fun run() {
                if (routeEnd !== this) return
                routeEnd = null
                if (destroyed || id != routing || routed == null) return
                routed = null
                val answered = documents != docs
                WebsitePage.logRoute(page, "history", routeHint, answered, started)
                if (!answered) routeLoad(url, replace, moves != before)
            }
        }
        routeEnd = end
        main.postDelayed(end, WebsitePage.ROUTE_ANSWER_MS + ROUTE_LATE_MS)
    }

    /**
     * The bridge can no longer answer the waiting history step: its port disconnected or the
     * content process was killed. The step ends once the main thread's pending callbacks ran, so
     * a document start GeckoView already queued still counts as the site's answer.
      */
    private fun routeGone() {
        val end = routeEnd
        if (end != null) main.post(end)
    }

    /** The last step of `route`: a load that replaces the entry the history step made, if it made one. */
    private fun routeLoad(url: String, replace: Boolean, pushed: Boolean) {
        routed = null
        WebsitePage.logRoute(page, "load", routeHint, false, SystemClock.uptimeMillis())
        if (pushed || replace) replace(url)
        else load(url)
    }

    /** GeckoView moves to the exact entry; there is no entry skipping to work around, as in WebView. */
    override fun go(delta: Int, unmoved: Runnable) {
        routing++
        val target = history.index + delta
        if (history.index < 0 || target < 0 || target >= history.size) {
            main.post(unmoved)
            return
        }
        revive()
        expectedIndex = target
        session.gotoHistoryIndex(target)
    }

    /** A killed session's restore is its reload. */
    override fun reload() {
        page.probe?.loading()
        routing++
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "view.reloadRequested",
            "role",
            page.role,
            "killed",
            killed
        )
        if (killed) revive()
        else {
            // The first load's probe grace may already have expired. Avoid the old port on every reload.
            reloadUntil = SystemClock.uptimeMillis() + RendererProbe.LOAD_GRACE_MS
            session.reload()
        }
    }

    override fun history(): History {
        return history
    }

    override fun canGoBack(): Boolean {
        return canGoBack
    }

    override fun goBack() {
        routing++
        revive()
        if (history.index > 0) expectedIndex = history.index - 1
        session.goBack()
    }

    override fun ping(id: Int): Boolean {
        if (!supportsPing || port == null || destroyed || SystemClock.uptimeMillis() < reloadUntil || startedSinceCommit && !startReported) return false
        try {
            port!!.postMessage(JSONObject().put("type", "ping").put("id", id))
            return true
        } catch (e: JSONException) {
            return false
        } catch (e: IllegalStateException) {
            return false
        }
    }

    override fun post(message: String) {
        if (port == null || !bound) return
        try {
            port!!.postMessage(JSONObject().put("type", "message").put("data", bridge.outgoing(message)))
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    override fun channel(): Any? {
        return if (bound) port else null
    }

    /** The bridge carries text only; bytes go as base64 messages. */
    override fun postsBytes(): Boolean {
        return false
    }

    override fun postBytes(bytes: ByteArray) {}

    override fun userAgent(): String {
        return GeckoSession.getDefaultUserAgent()
    }

    /**
     * Gecko refuses full screen to a document that is not focused, and a hidden context is not, so
     * input to a hidden context holding a fullscreen grant focuses it first. The focus goes back
     * when the grant runs out unused, or when its full screen ends.
      */
    @Throws(Input.Refused::class)
    override fun input(events: JSONArray) {
        if (!revealed && granted(page, SitePolicy.FULLSCREEN)) {
            session.setFocused(true)
            main.removeCallbacks(unfocus)
            main.postDelayed(unfocus, max(0, page.grantUntil - SystemClock.uptimeMillis()))
        }
        Input.dispatch(view, events)
    }

    /** Takes back the focus a fullscreen grant lent a hidden context, unless it is full screen. */
    private val unfocus = Runnable { this.unfocus() }

    private fun unfocus() {
        if (!destroyed && !revealed && fullParent == null) session.setFocused(false)
    }

    /** A hidden page loses focus, its page tree for accessibility services and its open dialog; the bridge hears the new state. */
    override fun setRevealed(revealed: Boolean) {
        this.revealed = revealed
        if (revealed) revive()
        if (!revealed) view.clearFocus()
        session.setFocused(revealed)
        if (port != null) {
            try {
                port!!.postMessage(JSONObject().put("type", "revealed").put("revealed", revealed))
            } catch (ignored: JSONException) { /* Unreachable for a boolean value. */
            }
        }
        session.getAccessibility().setView(if (revealed) view else null)
        if (!revealed) closeDialog()
    }

    /**
     * Only an awake page is an active session. A running page that stayed active kept Gecko's
     * frame clock going at the display's rate though nothing of it is drawn: the website's endless
     * animations (loading placeholders, spinners) cost most of a core across the content, parent
     * and GPU processes. An inactive session's document is hidden to the website: its scripts,
     * requests and media go on, its timers fire at most about once a second, and its animations
     * and frame callbacks stop. A killed page comes back unless it rests.
      */
    override fun setActivity(level: String) {
        if (level == this.level) return
        this.level = level
        page.probe?.resting("resting" == level)
        if ("resting" != level) revive()
        session.setActive("awake" == level)
        view.setVisibility(if ("awake" == level) View.VISIBLE else View.INVISIBLE)
        main.removeCallbacks(dropSurface)
        if ("awake" == level) surface(true)
        else main.postDelayed(dropSurface, SURFACE_LINGER_MS)
    }

    private val dropSurface = Runnable { this.dropSurface() }

    private fun dropSurface() {
        if (!destroyed && !revealed && fullParent == null && ("awake" != level)) surface(false)
    }

    private fun surface(shown: Boolean) {
        for (i in 0..<view.getChildCount()) {
            val child = view.getChildAt(i)
            if (child is SurfaceView) child.setVisibility(if (shown) View.VISIBLE else View.INVISIBLE)
        }
    }

    /**
     * Android killed this page's content process, as its low-memory killer does to a background
     * session; the applet's other pages live on. A page in use (shown, a popup, or not resting)
     * restores at once; a resting one when it is next shown, woken or moved. Killed again and again
     * within KILL_WINDOW_MS, the page is gone as after a crash, and the host retires the applet.
      */
    private fun killed() {
        if (destroyed) return
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "view.killed",
            "role",
            page.ref.optString("role")
        )
        val now = SystemClock.elapsedRealtime()
        kills.addLast(now)
        while (now - kills.peekFirst()!! > KILL_WINDOW_MS) kills.removeFirst()
        if (kills.size >= KILLS) {
            listener.rendererGone(page)
            return
        }
        killed = true
        port = null
        bound = false
        following = null
        routeGone()
        closeDialog()
        if (page.opener != null || page.isRevealed() || ("resting" != level)) main.post(Runnable { this.revive() })
    }

    /**
     * Reopens a killed session at its last saved state, or reloads its last URL, quietly: the
     * restored document reports as a reload of the current entry, and its bridge connects again.
      */
    private fun revive() {
        if (!killed || destroyed) return
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "view.revive",
            "role",
            page.ref.optString("role")
        )
        killed = false
        view.releaseSession()
        if (!session.isOpen()) session.open(GeckoEngine.runtime(activity))
        view.setSession(session)
        session.getAccessibility().setView(if (page.isRevealed()) view else null)
        session.setActive("awake" == level)
        session.setFocused(page.isRevealed())
        GeckoEngine.extension(activity, Consumer { extension: WebExtension? ->
            if (!destroyed) session.getWebExtensionController()
                .setMessageDelegate(extension!!, Bridge(), "moksha")
        }, Runnable { if (!destroyed) listener.rendererGone(page) })
        if (saved != null) session.restoreState(saved!!)
        else if (url != null) session.loadUri(url!!)
    }

    /** GeckoView has no per-page switch for images, so its pages always load in full. */
    override fun setLight(on: Boolean) {}

    /** The runtime follows Android's font size and appearance for every page. */
    override fun configurationChanged() {}

    override fun destroy() {
        destroyed = true
        restoring = null
        main.removeCallbacksAndMessages(null)
        port = null
        closeDialog()
        page.fullScreen = false
        forgetAnswers()
        if (fullParent != null) {
            fullParent = null
            listener.hideFullScreen()
        }
        if (view.getParent() is ViewGroup) (view.getParent() as ViewGroup).removeView(view)
        view.releaseSession()
        session.close()
    }

    /**
     * GeckoView sends its history list about a second after the commit, too late for the applet,
     * so a commit is reported at once with the entry it must have landed on; see `afterCommit`.
      */
    private fun committed(committed: Views.Committed) {
        history = afterCommit(
            history,
            expectedIndex,
            committed.url ?: return,
            committed.sameDocument,
            committed.reload
        )
        expectedIndex = -1
        report(committed)
    }

    private fun report(committed: Views.Committed) {
        committed.index = history.index
        committed.size = history.size
        lastUrl = committed.url
        if (page.opener != null) listener.popupNavigated(page, committed.url)
        else listener.contextNavigated(page, committed)
    }

    private inner class Bridge : MessageDelegate {
        /** A port from this session's top-level document. One from a frame or another session is refused. */
        override fun onConnect(connected: Port) {
            if (destroyed || !connected.sender.isTopLevel() || connected.sender.session !== session) {
                connected.disconnect()
                return
            }
            port = connected
            reloadUntil = 0
            supportsPing = false
            page.probe?.documentChanged()
            // The bridge can connect before GeckoView reports the commit; the shell must see the new
            // document before the agent's first message, as WebView's onPageStarted guarantees.
            documentStarted(connected.sender.url)
            bound =
                startScript != null && page.origins.contains(Views.origin(connected.sender.url))
            connected.setDelegate(object : PortDelegate {
                override fun onPortMessage(message: Any, from: Port) {
                    if (from === port && message is JSONObject) received(message)
                }

                override fun onDisconnect(from: Port) {
                    if (from !== port) return
                    port = null
                    supportsPing = false
                    bound = false
                    page.probe?.documentChanged()
                    routeGone()
                }
            })
        }
    }

    private fun received(message: JSONObject) {
        when (message.optString("type")) {
            "hello" -> {
                supportsPing = message.optBoolean("ping")
                if (!bound) return
                try {
                    port!!.postMessage(
                        JSONObject().put("type", "start").put("revealed", revealed)
                            .put("code", bridge.isolated(startScript!!))
                    )
                } catch (ignored: JSONException) { /* Unreachable for string values. */
                }
            }

            "pong" -> {
                page.probe?.answer(message.optInt("id"))
            }

            "message" -> {
                if (!bound || !message.has("data")) return
                val data = bridge.incoming(message.optString("data"))
                if (data.startsWith(Views.BLOB_MESSAGE)) listener.blobMessage(page, data)
                else listener.documentMessage(page, data)
            }

            "windowLink" -> windowLink(message.optString("url"))
            "followed" -> {
                if (message.optInt("id") != followed || following == null) return
                val result = following
                following = null
                result!!.accept(message)
            }

            "routed" -> {
                if (message.optInt("id") != routing || routed == null) return
                val result = routed
                routed = null
                result!!.accept(message)
            }

            else -> {}
        }
    }

    /**
     * A tapped link that opens a new window, which the bridge stopped. The revealed context hands it
     * to the host, as WebView's hit test does; a popup's own windows load in place.
      */
    private fun windowLink(link: String) {
        val scheme = Uri.parse(link).getScheme()
        if ("https" != scheme && "http" != scheme) return
        if (page.opener != null) {
            load(link)
            return
        }
        if (!usersGesture(page, true, SitePolicy.WINDOW) || !mayUse(page, SitePolicy.WINDOW)) return
        listener.useGrant(page)
        listener.windowRequested(page, link)
    }

    /** Reports a new document once, whether its bridge or its commit arrives first. */
    private fun documentStarted(location: String?) {
        if (!startedSinceCommit || startReported) return
        startReported = true
        page.capturing = false
        page.downloads = 0
        listener.documentStarted(page, location)
    }

    private inner class Navigation : NavigationDelegate {
        /**
         * A context browses any http(s) website. Another scheme is a link for another app: only the
         * revealed page may hand it over, and only from a tap, as in WebView. A new window opens
         * from the revealed context only, from a tap, and `onNewSession` puts it in the popup
         * sheet; a popup's own windows load in place.
          */
        override fun onLoadRequest(s: GeckoSession, request: LoadRequest): GeckoResult<AllowOrDeny?> {
            val scheme = Uri.parse(request.uri).getScheme()
            val web = "https" == scheme || "http" == scheme
            val local = "about" == scheme || "data" == scheme || "blob" == scheme
            if (request.target == NavigationDelegate.TARGET_WINDOW_NEW && (web || local)) {
                if (page.opener != null) {
                    if (web) session.loadUri(request.uri)
                    return GeckoResult.fromValue<AllowOrDeny?>(AllowOrDeny.DENY)
                }
                val opens =
                    usersGesture(page, request.hasUserGesture, SitePolicy.WINDOW) && mayUse(page, SitePolicy.WINDOW)
                if (opens) listener.useGrant(page)
                return GeckoResult.fromValue<AllowOrDeny?>(if (opens) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            if (web || local) return GeckoResult.fromValue<AllowOrDeny?>(AllowOrDeny.ALLOW)
            if (!mayHandOff(
                    page,
                    usersGesture(page, request.hasUserGesture, SitePolicy.HANDOFF)
                )
            ) return GeckoResult.fromValue<AllowOrDeny?>(AllowOrDeny.DENY)
            listener.useGrant(page)
            val intent = Handoff.intent(request.uri)
            if (intent == null || listener.handOff(intent)) return GeckoResult.fromValue<AllowOrDeny?>(
                AllowOrDeny.DENY
            )
            val fallback = Handoff.fallback(request.uri)
            if (fallback != null) session.loadUri(fallback)
            else Toast.makeText(activity, "No app can open this link", Toast.LENGTH_SHORT).show()
            return GeckoResult.fromValue<AllowOrDeny?>(AllowOrDeny.DENY)
        }

        /** GeckoView reports the commit here, before the history list. */
        override fun onLocationChange(s: GeckoSession, location: String?, permissions: MutableList<ContentPermission?>, gesture: Boolean) {
            if (location == null || location == "about:blank" && url == null) return
            url = location
            moves++
            val committed = Views.Committed()
            committed.url = location
            committed.sameDocument = !startedSinceCommit
            committed.reload = startedSinceCommit && expectedIndex < 0 && location == lastUrl
            if (startedSinceCommit && !startReported) {
                // The commit beat the new connection. Stop sending to the preceding document,
                // even when Gecko retains its port in the back-forward cache.
                port = null
                supportsPing = false
                bound = supportsPing
                page.probe?.documentChanged()
                routeGone()
                documentStarted(location)
            }
            startedSinceCommit = false
            committed(committed)
        }

        override fun onCanGoBack(s: GeckoSession, can: Boolean) {
            canGoBack = can
        }

        /**
         * The window `onLoadRequest` allowed, which used any window grant; the shell checks again
         * that this page may open one. GeckoView opens the popup's session itself.
          */
        override fun onNewSession(s: GeckoSession, uri: String): GeckoResult<GeckoSession?>? {
            if (page.opener != null) return null
            val popup = listener.openWindow(page)
            if (popup == null) return null
            // A Gecko opener's popup is always a Gecko page (Views.popup follows the opener's engine).
            return GeckoResult.fromValue<GeckoSession?>((popup.tab as GeckoPage).session)
        }
    }

    private inner class Progress : ProgressDelegate {
        override fun onPageStart(s: GeckoSession, location: String) {
            page.probe?.loading()
            startedSinceCommit = true
            startReported = false
            moves++
            documents++
        }

        /** A load that ended without a commit, such as a download, leaves the next commit in the same document. */
        override fun onPageStop(s: GeckoSession, success: Boolean) {
            startedSinceCommit = false
            reloadUntil = 0
        }

        override fun onSessionStateChange(s: GeckoSession, state: GeckoSession.SessionState) {
            saved = state
        }
    }

    /**
     * GeckoView's own list replaces the reported one. When it disagrees, as after a website's own
     * history.go(), the shell gets the true entry as a same-document report of the current URL.
      */
    private inner class HistoryWatch : HistoryDelegate {
        override fun onHistoryStateChange(s: GeckoSession, list: HistoryList) {
            // The list of the blank document a session opens with; the first commit replaces it.
            if (url == null || destroyed) return
            val urls: MutableList<String> = ArrayList<String>()
            for (item in list) urls.add(item.getUri())
            val moved = list.getCurrentIndex() != history.index || urls.size != history.size
            history = History(list.getCurrentIndex(), urls.size, urls)
            if (restoring != null) main.post(Runnable { this@GeckoPage.restored() })
            if (!moved) return
            val corrected = Views.Committed()
            corrected.url = url
            corrected.sameDocument = true
            report(corrected)
        }
    }

    private inner class Content : ContentDelegate {
        override fun onCrash(s: GeckoSession) {
            listener.rendererGone(page)
        }

        /** Android reclaimed the content process, which is not a failure of the page; see `killed`. */
        override fun onKill(s: GeckoSession) {
            killed()
        }

        override fun onCloseRequest(s: GeckoSession) {
            if (page.opener != null) listener.closeWindow(page)
        }

        /**
         * The website's element fills the page's own view, so the view itself goes full screen and
         * returns to its container afterwards. Only the shown website goes full screen, or a hidden
         * context with a fullscreen grant; a refused request exits after this call returns.
          */
        override fun onFullScreen(s: GeckoSession, full: Boolean) {
            if (!full) {
                leaveFullScreen()
                return
            }
            if (fullParent != null) return
            if (!mayUse(page, SitePolicy.FULLSCREEN) || view.getParent() !is ViewGroup) {
                main.post(Runnable { if (!destroyed) session.exitFullScreen() })
                return
            }
            listener.useGrant(page)
            fullParent = view.getParent() as ViewGroup?
            fullIndex = fullParent!!.indexOfChild(view)
            fullParams = view.getLayoutParams()
            fullParent!!.removeView(view)
            page.fullScreen = true
            listener.showFullScreen(Requests.FullScreen(page, view, Runnable {
                restoreView()
                if (!destroyed) session.exitFullScreen()
            }))
        }

        /**
         * A response GeckoView does not show, such as an attachment, goes to the shell's download.
         * The body GeckoView already fetched with the page's session is saved as is, so the file
         * comes with the site's cookies; GeckoView has no cookie read for a second fetch.
          */
        override fun onExternalResponse(s: GeckoSession, response: WebResponse) {
            var type: String? = header(response.headers, "Content-Type")
            if (type != null && type.contains(";")) type =
                type.substring(0, type.indexOf(';')).trim { it <= ' ' }
            val disposition: String? = header(response.headers, "Content-Disposition")
            val body = response.body
            if (body == null) {
                listener.download(
                    page,
                    response.uri,
                    GeckoSession.getDefaultUserAgent(),
                    disposition,
                    type
                )
                return
            }
            // The body arrives decoded, so a `Content-Length` of an encoded response is not its size.
            val length: Long =
                if (header(response.headers, "Content-Encoding") != null) -1 else length(
                    header(response.headers, "Content-Length")
                )
            listener.downloadResponse(page, response.uri, body, disposition, type, length)
        }
    }

    /**
     * GeckoView reads chosen files from paths, and can't resolve a document provider's `content:`
     * URIs, so each file is copied into the cache first, off the main thread. `done` runs on the main
     * thread with the copies' `file:` URIs, or null when one couldn't be read. A process's first
     * copy clears the copies of the one before, whose pages are gone.
      */
    private fun copyForUpload(files: Array<Uri>, done: Consumer<Array<Uri>?>) {
        val resolver = activity.getContentResolver()
        val root = File(activity.getCacheDir(), UPLOADS)
        UPLOAD_WORKER.execute(Runnable {
            if (!uploadsCleared) {
                deleteTree(root)
                uploadsCleared = true
            }
            val folder = File(root, UUID.randomUUID().toString())
            var copies: MutableList<Uri>? = ArrayList(files.size)
            try {
                if (!folder.mkdirs()) throw IOException("No upload folder")
                for (i in files.indices) {
                    val copy =
                        File(File(folder, i.toString()), Companion.uploadName(resolver, files[i]))
                    if (copy.parentFile?.mkdirs() != true) throw IOException("No upload folder")
                    resolver.openInputStream(files[i]).use { `in` ->
                        FileOutputStream(copy).use { out ->
                            if (`in` == null) throw IOException("Unreadable file")
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while ((`in`.read(buffer).also { read = it }) != -1) {
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    copies!!.add(Uri.fromFile(copy))
                }
            } catch (error: IOException) {
                deleteTree(folder)
                copies = null
            } catch (error: RuntimeException) {
                deleteTree(folder)
                copies = null
            }
            val result = copies?.toTypedArray()
            main.post(Runnable { done.accept(result) })
        })
    }

    private fun leaveFullScreen() {
        if (fullParent == null) return
        listener.hideFullScreen()
        restoreView()
    }

    /** Puts the view back where it was before the full screen. */
    private fun restoreView() {
        page.fullScreen = false
        val parent = fullParent
        fullParent = null
        if (!destroyed) session.setFocused(revealed)
        if (parent == null || destroyed) return
        if (view.getParent() is ViewGroup) (view.getParent() as ViewGroup).removeView(view)
        view.setBackground(null)
        parent.addView(view, min(fullIndex, parent.getChildCount()), fullParams)
    }

    private fun closeDialog() {
        val shown = dialog
        dialog = null
        if (shown != null) page.dialog(false)
        if (shown != null) shown.dismiss()
    }

    /**
     * One website prompt on screen, in one dialog or several in turn. The prompt is answered once:
     * by `answer`, or with a dismissal when its last dialog closes unanswered, as when the page is
     * hidden or destroyed. When GeckoView withdraws the prompt, its dialog closes.
      */
    private inner class Asking(private val prompt: BasePrompt) {
        val result: GeckoResult<PromptResponse?> = GeckoResult<PromptResponse?>()
        private var answered = false

        /** The prompt's dialog on screen; one that a following dialog replaced no longer answers. */
        private var current: Dialog? = null

        init {
            prompt.setDelegate(object : PromptInstanceDelegate {
                override fun onPromptDismiss(dismissed: BasePrompt) {
                    answered = true
                    if (current != null) current!!.dismiss()
                }
            })
        }

        fun answer(response: PromptResponse?) {
            if (answered) return
            answered = true
            result.complete(response)
        }

        /** Shows `next` as the prompt's dialog, in place of the one before. */
        fun show(next: Dialog) {
            current = next
            dialog = next
            page.dialog(true)
            next.setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? ->
                if (dialog === next) {
                    dialog = null
                    page.dialog(false)
                }
                if (current === next && !answered) answer(prompt.dismiss())
            })
            next.show()
        }
    }

    /**
     * Starts a prompt's dialogs, only while the page is shown; a hidden page's prompt is dismissed,
     * as the page's own navigation dismisses an open one. Returns null when it was dismissed.
      */
    private fun ask(prompt: BasePrompt): Asking? {
        if (!mayShowUi(page)) return null
        closeDialog()
        return Asking(prompt)
    }

    /**
     * One website dialog. `field` is the text field's start value, or null for none; `ok` turns
     * the field's text into the answer.
      */
    private fun showDialog(
        prompt: BasePrompt,
        message: String?, field: String?, cancel: Boolean, ok: Function<String?, PromptResponse?>
    ): GeckoResult<PromptResponse?> {
        val asking = ask(prompt)
        if (asking == null) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
        var input: EditText? = null
        if (field != null) {
            input = EditText(activity)
            input.setSingleLine(true)
            input.setText(field)
        }
        val text = input
        val builder = Brand.dialog(activity)
            .setTitle(Ui.host(Views.origin(if (url == null) "" else url)) + " says")
            .setMessage(message)
            .setPositiveButton(
                android.R.string.ok,
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    asking.answer(
                        ok.apply(if (text == null) null else text.getText().toString())
                    )
                })
        if (cancel) builder.setNegativeButton(android.R.string.cancel, null)
        if (text != null) {
            val frame = FrameLayout(activity)
            val pad = Math.round(20 * activity.getResources().getDisplayMetrics().density)
            frame.setPadding(pad, 0, pad, 0)
            frame.addView(text)
            builder.setView(frame)
        }
        asking.show(builder.create())
        return asking.result
    }

    /**
     * A `<select>`: single and menu choices answer on a tap, a multiple choice with OK. Group
     * labels show as disabled rows above their options; separators are left out.
     */
    private fun choose(prompt: ChoicePrompt): GeckoResult<PromptResponse?> {
        val asking = ask(prompt)
        if (asking == null) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
        val rows: MutableList<Choice> = ArrayList<Choice>()
        val enabled: MutableList<Boolean> = ArrayList<Boolean>()
        addChoices(prompt.choices, false, rows, enabled)
        val multiple = prompt.type == ChoicePrompt.Type.MULTIPLE
        val single = prompt.type == ChoicePrompt.Type.SINGLE
        val labels: MutableList<String?> = ArrayList<String?>()
        for (choice in rows) labels.add(choice.label)
        val layout = if (multiple)
            android.R.layout.simple_list_item_multiple_choice
        else
            if (single) android.R.layout.simple_list_item_single_choice else android.R.layout.simple_list_item_1
        val adapter: ArrayAdapter<String?> =
            object : ArrayAdapter<String?>(activity, layout, labels) {
                override fun areAllItemsEnabled(): Boolean {
                    return false
                }

                override fun isEnabled(position: Int): Boolean {
                    return enabled.get(position)!!
                }

                override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                    val row = super.getView(position, convert, parent)
                    row.setEnabled(enabled.get(position)!!)
                    return row
                }
            }
        val list = ListView(activity)
        list.setAdapter(adapter)
        list.setChoiceMode(
            if (multiple)
                ListView.CHOICE_MODE_MULTIPLE
            else
                if (single) ListView.CHOICE_MODE_SINGLE else ListView.CHOICE_MODE_NONE
        )
        for (i in rows.indices) if (rows.get(i).selected && enabled.get(i)) list.setItemChecked(
            i,
            true
        )
        val builder = Brand.dialog(activity).setView(list)
        val title =
            if (prompt.title != null && !prompt.title!!.isEmpty()) prompt.title else prompt.message
        if (title != null && !title.isEmpty()) builder.setTitle(title)
        if (multiple) {
            builder.setNegativeButton(android.R.string.cancel, null).setPositiveButton(
                android.R.string.ok,
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    val chosen: MutableList<Choice?> = ArrayList<Choice?>()
                    // A disabled option the website selected stays selected; the user cannot change it.
                    for (i in rows.indices) {
                        val row = rows.get(i)
                        val kept =
                            if (enabled.get(i)) list.isItemChecked(i) else row.items == null && row.selected
                        if (kept) chosen.add(row)
                    }
                    asking.answer(prompt.confirm(chosen.toTypedArray<Choice?>()))
                })
        }
        val shown: Dialog = builder.create()
        if (!multiple) {
            list.setOnItemClickListener(OnItemClickListener { parent: AdapterView<*>?, row: View?, position: Int, id: Long ->
                asking.answer(prompt.confirm(rows.get(position)))
                shown.dismiss()
            })
        }
        asking.show(shown)
        return asking.result
    }

    /**
     * A date, month, time or local date and time input: Android's date picker, then its time
     * picker for a date and time. The pickers start at the input's value and keep within its
     * minimum and maximum dates. Clear empties the input. A week input has no Android picker and
     * is dismissed.
      */
    private fun pickDateTime(prompt: DateTimePrompt): GeckoResult<PromptResponse?> {
        val type = prompt.type
        if (type == DateTimePrompt.Type.WEEK) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
        val asking = ask(prompt)
        if (asking == null) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
        val value: String = (if (prompt.defaultValue == null) "" else prompt.defaultValue)!!
        val date: IntArray = parseDate(if (type == DateTimePrompt.Type.TIME) "" else value)
        val time: IntArray = parseTime(
            if (type == DateTimePrompt.Type.TIME)
                value
            else
                if (value.indexOf('T') >= 0) value.substring(value.indexOf('T') + 1) else ""
        )
        if (type == DateTimePrompt.Type.TIME) {
            asking.show(timeDialog(asking, prompt, time, null))
            return asking.result
        }
        val picker = DatePickerDialog(
            Brand.themed(activity),
            OnDateSetListener { view: DatePicker?, year: Int, month: Int, day: Int ->
                val picked = intArrayOf(year, month, day)
                if (type == DateTimePrompt.Type.DATETIME_LOCAL) asking.show(
                    timeDialog(
                        asking,
                        prompt,
                        time,
                        picked
                    )
                )
                else if (type == DateTimePrompt.Type.MONTH) asking.answer(
                    prompt.confirm(
                        String.format(
                            Locale.ROOT, "%04d-%02d", year, month + 1
                        )
                    )
                )
                else asking.answer(prompt.confirm(formatDate(picked)))
            },
            date[0],
            date[1],
            date[2]
        )
        val min: IntArray? = parseDateOrNull(prompt.minValue)
        val max: IntArray? = parseDateOrNull(prompt.maxValue)
        try {
            if (min != null) picker.getDatePicker().setMinDate(millis(min))
            if (max != null) picker.getDatePicker().setMaxDate(millis(max))
        } catch (ignored: IllegalArgumentException) { /* A minimum after the maximum; the picker keeps its full range. */
        }
        picker.setButton(
            DialogInterface.BUTTON_NEUTRAL,
            "Clear",
            DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                asking.answer(
                    prompt.confirm("")
                )
            })
        asking.show(picker)
        return asking.result
    }

    /** The time picker; with `date`, it completes a local date and time. */
    private fun timeDialog(
        asking: Asking,
        prompt: DateTimePrompt,
        time: IntArray,
        date: IntArray?
    ): Dialog {
        val picker = TimePickerDialog(
            Brand.themed(activity),
            OnTimeSetListener { view: TimePicker?, hour: Int, minute: Int ->
                val picked = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
                asking.answer(prompt.confirm(if (date == null) picked else formatDate(date) + "T" + picked))
            },
            time[0],
            time[1],
            DateFormat.is24HourFormat(activity)
        )
        picker.setButton(
            DialogInterface.BUTTON_NEUTRAL,
            "Clear",
            DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                asking.answer(
                    prompt.confirm("")
                )
            })
        return picker
    }

    /**
     * A hidden context's dialog shows as Moksha's own dialog over the applet UI, and the website
     * stays hidden, as in WebView. Returns null for any other page, which shows its own.
      */
    private fun hiddenDialog(
        prompt: BasePrompt,
        kind: String?,
        message: String?,
        defaultValue: String?,
        ok: Function<String?, PromptResponse?>
    ): GeckoResult<PromptResponse?>? {
        if (!page.isContext() || page.isRevealed()) return null
        val result = GeckoResult<PromptResponse?>()
        listener.jsDialog(
            page,
            kind,
            if (message == null) "" else message,
            defaultValue,
            object : Requests.DialogResult {
                override fun confirm(value: String?) {
                    if (!prompt.isComplete()) result.complete(ok.apply(value))
                }

                override fun cancel() {
                    if (!prompt.isComplete()) result.complete(prompt.dismiss())
                }
            })
        return result
    }

    private inner class Prompts : GeckoSession.PromptDelegate {
        override fun onAlertPrompt(s: GeckoSession, prompt: AlertPrompt): GeckoResult<PromptResponse?>? {
            val hidden = hiddenDialog(
                prompt,
                "alert",
                prompt.message,
                null,
                Function { text: String? -> prompt.dismiss() })
            return if (hidden != null) hidden else showDialog(
                prompt,
                prompt.message,
                null,
                false,
                Function { text: String? -> prompt.dismiss() })
        }

        override fun onButtonPrompt(s: GeckoSession, prompt: ButtonPrompt): GeckoResult<PromptResponse?>? {
            val hidden = hiddenDialog(
                prompt,
                "confirm",
                prompt.message,
                null,
                Function { text: String? -> prompt.confirm(ButtonPrompt.Type.POSITIVE) })
            return if (hidden != null) hidden else showDialog(
                prompt,
                prompt.message,
                null,
                true,
                Function { text: String? -> prompt.confirm(ButtonPrompt.Type.POSITIVE) })
        }

        override fun onTextPrompt(s: GeckoSession, prompt: TextPrompt): GeckoResult<PromptResponse?>? {
            val start: String = (if (prompt.defaultValue == null) "" else prompt.defaultValue)!!
            val hidden = hiddenDialog(
                prompt,
                "prompt",
                prompt.message,
                prompt.defaultValue,
                Function { s: String -> prompt.confirm(s) })
            return if (hidden != null) hidden else showDialog(
                prompt,
                prompt.message,
                start,
                true,
                Function { s: String -> prompt.confirm(s) })
        }

        /** A hidden context asks through the shell; the shown page keeps GeckoView's default, which leaves. */
        override fun onBeforeUnloadPrompt(s: GeckoSession, prompt: BeforeUnloadPrompt): GeckoResult<PromptResponse?>? {
            return hiddenDialog(
                prompt,
                "beforeunload",
                "",
                null,
                Function { text: String? -> prompt.confirm(AllowOrDeny.ALLOW) })
        }

        /** A `<select>`'s options; a hidden page's is dismissed, as its file input is. </select> */
        override fun onChoicePrompt(s: GeckoSession, prompt: ChoicePrompt): GeckoResult<PromptResponse?> {
            return choose(prompt)
        }

        /** A date or time input's picker; a hidden page's is dismissed, as its file input is. */
        override fun onDateTimePrompt(s: GeckoSession, prompt: DateTimePrompt): GeckoResult<PromptResponse?> {
            return pickDateTime(prompt)
        }

        /** The same file selection as WebView's chooser; a hidden page gets none. */
        override fun onFilePrompt(s: GeckoSession, prompt: FilePrompt): GeckoResult<PromptResponse?> {
            if (!mayShowUi(page)) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
            val result = GeckoResult<PromptResponse?>()
            val request = Requests.FileRequest(
                prompt.mimeTypes, prompt.type == FilePrompt.Type.MULTIPLE,
                prompt.type != FilePrompt.Type.FOLDER, Consumer { files: Array<Uri>? ->
                    if (prompt.isComplete()) return@Consumer
                    if (files == null || files.size == 0) {
                        result.complete(prompt.dismiss())
                        return@Consumer
                    }
                    copyForUpload(files, Consumer { copies: Array<Uri>? ->
                        if (prompt.isComplete()) return@Consumer
                        result.complete(
                            if (destroyed || copies == null) prompt.dismiss() else prompt.confirm(
                                activity,
                                copies
                            )
                        )
                    })
                })
            if (!listener.chooseFiles(page, request)) request.cancel()
            return result
        }

        /**
         * The site asks for a client certificate from Android's key store, as WebView does. A hidden
         * page gets none and the handshake fails; Reload asks once the page is shown.
          */
        override fun onRequestCertificate(s: GeckoSession, request: CertificateRequest): GeckoResult<PromptResponse?> {
            if (!mayShowUi(page)) return GeckoResult.fromValue<PromptResponse?>(request.dismiss())
            val result = GeckoResult<PromptResponse?>()
            KeyChain.choosePrivateKeyAlias(activity, KeyChainAliasCallback { alias: String? ->
                main.post(
                    Runnable {
                        if (request.isComplete()) return@Runnable
                        result.complete(
                            if (alias == null) request.dismiss() else request.confirm(
                                alias
                            )
                        )
                    })
            }, null, request.issuers, request.host, -1, null)
            return result
        }

        /** A hidden page can't ask; its server's error page shows, as in WebView. */
        override fun onAuthPrompt(s: GeckoSession, prompt: AuthPrompt): GeckoResult<PromptResponse?> {
            if (!mayShowUi(page)) return GeckoResult.fromValue<PromptResponse?>(prompt.dismiss())
            val result = GeckoResult<PromptResponse?>()
            val onlyPassword =
                (prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0
            val host = Uri.parse(if (prompt.authOptions.uri == null) "" else prompt.authOptions.uri)
                .getHost()
            listener.httpAuth(page, object : Requests.AuthRequest {
                override fun proceed(user: String, password: String) {
                    if (!prompt.isComplete()) result.complete(
                        if (onlyPassword) prompt.confirm(
                            password
                        ) else prompt.confirm(user, password)
                    )
                }

                override fun cancel() {
                    if (!prompt.isComplete()) result.complete(prompt.dismiss())
                }
            }, if (host == null) "" else host, null)
            return result
        }
    }

    /**
     * Permissions follow WebView's: website pages get protected media (EME) without asking, shown
     * or hidden; location, camera and microphone only for the shown website, through `SiteGrants`.
     * Everything else is refused. A refusal by policy answers "ask again", so Gecko stores no denial
     * for a page that never asked the user, and the user's location answers last only as long as the
     * page, as WebView's do: `destroy` resets them. One the process ends before resetting stays.
      */
    private inner class Permissions : PermissionDelegate {
        override fun onContentPermissionRequest(s: GeckoSession, permission: ContentPermission): GeckoResult<Int?> {
            when (permission.permission) {
                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS, PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> return GeckoResult.fromValue<Int?>(
                    ContentPermission.VALUE_ALLOW
                )

                PermissionDelegate.PERMISSION_GEOLOCATION -> {
                    if (!mayUse(page, SitePolicy.LOCATION)) return GeckoResult.fromValue<Int?>(
                        ContentPermission.VALUE_PROMPT
                    )
                    listener.useGrant(page)
                    val result = GeckoResult<Int?>()
                    val origin: String = Views.origin(permission.uri)
                    listener.askSite(
                        page,
                        origin,
                        mutableListOf(SiteGrants.LOCATION),
                        Consumer { allowed: MutableSet<String?>? ->
                            // Only the user's own Allow or Don't allow is an answer Gecko keeps, until
                            // `destroy` resets it. A cancelled or interrupted question asks again.
                            var answer = if (allowed!!.contains(SiteGrants.LOCATION))
                                ContentPermission.VALUE_ALLOW
                            else
                                if (java.lang.Boolean.FALSE == page.site.grants()
                                        .get(origin, SiteGrants.LOCATION)
                                )
                                    ContentPermission.VALUE_DENY
                                else
                                    ContentPermission.VALUE_PROMPT
                            if (destroyed) answer = ContentPermission.VALUE_PROMPT
                            if (answer != ContentPermission.VALUE_PROMPT) answers.add(permission)
                            result.complete(answer)
                        })
                    return result
                }

                else -> return GeckoResult.fromValue<Int?>(ContentPermission.VALUE_PROMPT)
            }
        }

        /**
         * GeckoView asks for Android's permission before the website's own question. A hidden page is
         * refused first, even for a permission Moksha already holds, unless its location grant
         * covers the request. One Moksha holds is then granted; otherwise the shown website asks
         * through `SiteGrants`, whose question includes Android's request.
          */
        override fun onAndroidPermissionsRequest(s: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
            if (permissions == null || permissions.size == 0) {
                callback.grant()
                return
            }
            val wanted = linkedSetOf<String>()
            var unknown = false
            for (name in permissions) {
                val grant: String? = siteGrant(name)
                if (grant == null) unknown = true
                else wanted.add(grant)
            }
            // A hidden context's location grant is used by the website's own question, which follows.
            val located = !unknown && wanted == setOf(SiteGrants.LOCATION) && granted(
                page,
                SitePolicy.LOCATION
            )
            if (!mayShowUi(page) && !located) {
                callback.reject()
                return
            }
            if (held(permissions)) {
                callback.grant()
                return
            }
            if (unknown) {
                callback.reject()
                return
            }
            listener.askSite(
                page,
                Views.origin(if (url == null) "" else url),
                ArrayList<String>(wanted),
                Consumer { allowed: MutableSet<String?>? ->
                    if (allowed!!.containsAll(wanted)) callback.grant()
                    else callback.reject()
                })
        }

        override fun onMediaPermissionRequest(s: GeckoSession, uri: String, video: Array<PermissionDelegate.MediaSource>?, audio: Array<PermissionDelegate.MediaSource>?, callback: MediaCallback) {
            val camera: PermissionDelegate.MediaSource? =
                first(video, PermissionDelegate.MediaSource.SOURCE_CAMERA)
            val microphone: PermissionDelegate.MediaSource? =
                first(audio, PermissionDelegate.MediaSource.SOURCE_MICROPHONE)
            if (camera == null && microphone == null || !mayShowUi(page)) {
                callback.reject()
                return
            }
            val wanted = mutableListOf<String>()
            if (camera != null) wanted.add(SiteGrants.CAMERA)
            if (microphone != null) wanted.add(SiteGrants.MICROPHONE)
            listener.askSite(
                page,
                Views.origin(uri),
                wanted,
                Consumer { allowed: MutableSet<String?>? ->
                    val grantVideo = if (allowed!!.contains(SiteGrants.CAMERA)) camera else null
                    val grantAudio =
                        if (allowed.contains(SiteGrants.MICROPHONE)) microphone else null
                    if (grantVideo == null && grantAudio == null) {
                        callback.reject()
                        return@Consumer
                    }
                    page.capturing = true
                    callback.grant(grantVideo, grantAudio)
                })
        }
    }

    /** The user's location answers for this page, which `destroy` turns back to "ask". */
    private val answers: MutableList<ContentPermission> = ArrayList<ContentPermission>()

    /** A popup's session stays closed until it loads, or until GeckoView opens it for the opener's window. */
    init {
        val sites = page.site as GeckoSites
        session = GeckoSession(
            GeckoSessionSettings.Builder()
                .contextId(sites.contextId())
                .allowJavascript(true)
                .build()
        )
        session.setNavigationDelegate(Navigation())
        session.setProgressDelegate(Progress())
        session.setHistoryDelegate(HistoryWatch())
        session.setContentDelegate(Content())
        session.setPromptDelegate(Prompts())
        session.setPermissionDelegate(Permissions())
        view = GeckoView(activity)
        if (open) {
            session.open(GeckoEngine.runtime(activity))
            GeckoEngine.closePrimer()
        }
        view.setSession(session)
        // GeckoView's page tree ignores the view's accessibility importance; only a shown page has one.
        session.getAccessibility().setView(null)
        // Hidden contexts keep running, as they do in WebView; only the revealed one has focus.
        session.setActive(true)
        session.setFocused(false)
        GeckoEngine.extension(activity, Consumer { extension: WebExtension? ->
            if (destroyed) return@Consumer
            session.getWebExtensionController()
                .setMessageDelegate(extension!!, Bridge(), "moksha")
            val loads = waiting
            waiting = null
            for (load in loads!!) load.run()
        }, Runnable {
            // Without its bridge the page can't run; the host offers Reload, which opens it again.
            if (!destroyed) listener.rendererGone(page)
        })
    }

    private fun forgetAnswers() {
        if (answers.isEmpty()) return
        val storage = GeckoEngine.runtime(activity).getStorageController()
        for (answer in answers) {
            storage.setPermission(answer, ContentPermission.VALUE_PROMPT)
        }
        answers.clear()
    }

    private fun held(permissions: Array<String>): Boolean {
        for (name in permissions) if (activity.checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED) return false
        return true
    }

    companion object {
        /** How long a page that took a link click has to start moving before the URL loads anyway. */
        private const val LINK_FALLBACK_MS: Long = 1000

        /**
         * How long past ROUTE_ANSWER_MS the history step waits for the bridge's answer before it ends on
         * its own. Only for an answer that never comes: a busy page answers late, and the bridge's
         * answer, measured in the page's own time, decides whether the step worked.
          */
        private const val ROUTE_LATE_MS: Long = 5000

        /** Android killing a page's content process this many times within KILL_WINDOW_MS ends it as a crash does. */
        private const val KILLS = 3
        private const val KILL_WINDOW_MS: Long = 60000

        /** The cache folder chosen files are copied into for upload. */
        private const val UPLOADS = "gecko-uploads"
        private val UPLOAD_WORKER: ExecutorService = Executors.newSingleThreadExecutor()
        private var uploadsCleared = false

        /** A context view. Its bridge and start script apply on the page's declared origins only. */
        fun document(
            activity: Activity,
            listener: Views.Listener,
            page: Views.Page,
            startScript: String?
        ): GeckoPage {
            val tab = GeckoPage(activity, listener, page, startScript, true)
            tab.view.setFocusable(false)
            tab.view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
            return tab
        }

        /** A window the revealed context opened, in the opener's profile; no bridge or start script. */
        fun popup(activity: Activity, listener: Views.Listener, page: Views.Page): GeckoPage {
            return GeckoPage(activity, listener, page, null, false)
        }

        /**
         * How long a page that stopped being awake keeps its drawing surface. Gecko's compositor goes
         * on drawing the last frame it got for as long as it has a surface: when that frame holds one
         * of the website's endless animations (a spinner, a loading placeholder), the GPU process
         * draws it at the display's rate though the session is inactive and the page is covered,
         * most of a core. Android before 12 keeps a SurfaceView's surface while only an ancestor is
         * invisible, so the surface view itself is hidden, which pauses the compositor. The wait keeps
         * a page that wakes again within moments from making its surface anew each time.
          */
        private const val SURFACE_LINGER_MS: Long = 3000

        /**
         * The history a commit of `url` leaves: at the entry a history move or a replacing load or
         * history step asked for (`expected`), the same one for a reload or for a same-document commit
         * of the current entry's own URL, otherwise a new entry after the current one, which drops the
         * entries forward of it. A website that updates the entry it just loaded, as X does with
         * `replaceState` of the same URL, so adds no entry; GeckoView's own list corrects a same-URL
         * `pushState` about a second later.
          */
        fun afterCommit(
            history: History,
            expected: Int,
            url: String,
            sameDocument: Boolean,
            reload: Boolean
        ): History {
            var index = history.index
            var urls: MutableList<String> = ArrayList<String>(history.urls)
            val sameEntry =
                sameDocument && index >= 0 && index < urls.size && url == urls.get(index)
            if (expected >= 0 && expected < max(urls.size, 1)) index = expected
            else if (sameEntry) { /* The current entry, unchanged. */
            } else if (!reload || index < 0) {
                index++
                urls = ArrayList<String>(urls.subList(0, min(index, urls.size)))
                urls.add(url)
            }
            if (index < urls.size) urls.set(index, url)
            else urls.add(url)
            return History(index, urls.size, urls)
        }

        /** A `Content-Length` value, or -1 when it is missing or not a number. */
        private fun length(value: String?): Long {
            if (value == null) return -1
            try {
                return value.trim { it <= ' ' }.toLong()
            } catch (error: NumberFormatException) {
                return -1
            }
        }

        private fun header(headers: MutableMap<String?, String?>?, name: String): String? {
            if (headers == null) return null
            for (entry in headers.entries) if (name.equals(
                    entry.key,
                    ignoreCase = true
                )
            ) return entry.value
            return null
        }

        /** The file's own name, so the page sees it; path separators and an empty name become safe ones. */
        private fun uploadName(resolver: ContentResolver, uri: Uri): String {
            var name: String? = null
            try {
                resolver.query(uri, arrayOf<String>(OpenableColumns.DISPLAY_NAME), null, null, null)
                    .use { cursor ->
                        if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name =
                            cursor.getString(0)
                    }
            } catch (ignored: RuntimeException) { /* Falls back to a generic name. */
            }
            if (name != null) name =
                name.replace('/', '_').replace('\u0000', '_').trim { it <= ' ' }
            return if (name == null || name.isEmpty() || name == "." || name == "..") "file" else name
        }

        private fun deleteTree(file: File) {
            val children = file.listFiles()
            if (children != null) for (child in children) deleteTree(child)
            file.delete()
        }

        /** Flattens choices into rows; a group's label is a disabled row, and a disabled group disables its options. */
        private fun addChoices(
            choices: Array<Choice>?, disabled: Boolean,
            rows: MutableList<Choice>, enabled: MutableList<Boolean>
        ) {
            if (choices == null) return
            for (choice in choices) {
                if (choice.separator) continue
                val off = disabled || choice.disabled
                rows.add(choice)
                enabled.add(choice.items == null && !off)
                if (choice.items != null) addChoices(choice.items, off, rows, enabled)
            }
        }

        private fun formatDate(date: IntArray): String {
            return String.format(Locale.ROOT, "%04d-%02d-%02d", date[0], date[1] + 1, date[2])
        }

        /** `yyyy-MM-dd` or `yyyy-MM` (the start of an input's value) as year, zero-based month and day; today when unreadable. */
        private fun parseDate(value: String?): IntArray {
            val date: IntArray? = parseDateOrNull(value)
            if (date != null) return date
            val now = Calendar.getInstance()
            return intArrayOf(
                now.get(Calendar.YEAR),
                now.get(Calendar.MONTH),
                now.get(Calendar.DAY_OF_MONTH)
            )
        }

        private fun parseDateOrNull(value: String?): IntArray? {
            if (value == null) return null
            val match = Pattern.compile("^(\\d{4,})-(\\d{2})(?:-(\\d{2}))?").matcher(value)
            if (!match.find()) return null
            try {
                val month = (match.group(2)?.toIntOrNull() ?: return null) - 1
                val day = match.group(3)?.toIntOrNull() ?: 1
                if (month < 0 || month > 11 || day < 1 || day > 31) return null
                return intArrayOf(match.group(1)?.toIntOrNull() ?: return null, month, day)
            } catch (error: NumberFormatException) {
                return null
            }
        }

        /** `HH:mm`, with optional seconds, as hour and minute; the current time when unreadable. */
        private fun parseTime(value: String): IntArray {
            val match = Pattern.compile("^(\\d{2}):(\\d{2})").matcher(value)
            if (match.find()) {
                val hour = match.group(1)?.toIntOrNull() ?: 24
                val minute = match.group(2)?.toIntOrNull() ?: 60
                if (hour < 24 && minute < 60) return intArrayOf(hour, minute)
            }
            val now = Calendar.getInstance()
            return intArrayOf(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE))
        }

        /** The start of the local day, as the date picker's limits take it. */
        private fun millis(date: IntArray): Long {
            val day = Calendar.getInstance()
            day.clear()
            day.set(date[0], date[1], date[2])
            return day.getTimeInMillis()
        }

        /** The `SiteGrants` permission an Android permission GeckoView asks for belongs to; null for others. */
        private fun siteGrant(permission: String): String? {
            when (permission) {
                android.Manifest.permission.CAMERA -> return SiteGrants.CAMERA
                android.Manifest.permission.RECORD_AUDIO -> return SiteGrants.MICROPHONE
                android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION -> return SiteGrants.LOCATION
                else -> return null
            }
        }

        private fun first(
            sources: Array<PermissionDelegate.MediaSource>?,
            kind: Int
        ): PermissionDelegate.MediaSource? {
            if (sources == null) return null
            for (source in sources) if (source.source == kind) return source
            return null
        }
    }
}
