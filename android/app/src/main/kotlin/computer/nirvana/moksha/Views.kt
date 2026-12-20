package computer.nirvana.moksha

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceResponse
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewAssetLoader.InternalStoragePathHandler
import androidx.webkit.WebViewAssetLoader.PathHandler
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.WeakHashMap
import java.util.function.Consumer
import java.util.regex.Pattern

/**
 * The shell's record of each applet document and the listener its pages report to. The pages
 * themselves are `WebsitePage`s; `WebViewPage` runs them in Android WebView, `GeckoPage` in GeckoView.
  */
internal class Views(private val activity: Activity, private val listener: Listener) {
    /** What a view reports back to the shell. */
    internal interface Listener {
        fun documentStarted(page: Page, url: String?)
        fun documentMessage(page: Page, payload: String?)

        /** A `hacklet.blob` text message: the page agent's answer to the shell's blob download request. */
        fun blobMessage(page: Page, payload: String)

        /** An `ArrayBuffer` from the page agent: the bytes of the blob download it announced. */
        fun blobBytes(page: Page, bytes: ByteArray)
        fun contextNavigated(page: Page, committed: Committed)

        /** Starts another app for a tapped link. Returns false when no app can handle it. */
        fun handOff(intent: Intent): Boolean
        fun acceptsActivation(page: Page): Boolean
        fun activated(page: Page)
        fun beginActivation(page: Page): (Boolean) -> Boolean
        fun windowInFront(): Boolean
        fun windowVisible(): Boolean
        fun presentsWebsite(page: Page?): Boolean
        fun rendererGone(page: Page)
        fun rendererUnresponsive(page: Page)
        fun rendererProbed(page: Page, token: Long, responsive: Boolean?)
        fun showFullScreen(screen: Requests.FullScreen)

        /**
         * The page is about to use a feature `SitePolicy.mayUse` allowed. A hidden context's grant
         * ends here as used; for the shown website this does nothing.
          */
        fun useGrant(page: Page)
        fun hideFullScreen()

        /** The shown website's file input. Returns false when no picker opens; the request is then unanswered. */
        fun chooseFiles(page: Page, request: Requests.FileRequest): Boolean

        /**
         * The revealed context, or a hidden one with a window grant, opened a window from a tap.
         * Returns the popup to load it into, or null to refuse.
          */
        fun openWindow(opener: Page): Page?
        fun closeWindow(popup: Page?)

        /** The revealed context's tapped link, or a granted hidden context's, asks for a new window at `url`. */
        fun windowRequested(page: Page, url: String?)
        fun popupNavigated(popup: Page?, url: String?)

        /**
         * The shown website asks to use these `SiteGrants` permissions. `allowed` runs once, on the
         * main thread, with those the user and Android both allowed; empty when refused or cancelled.
          */
        fun askSite(
        page: Page,
        origin: String,
        permissions: MutableList<String>,
        allowed: Consumer<MutableSet<String?>?>
    )

        /** The website withdrew its question. */
        fun cancelAsk()

        /** A page started a download; Android reports no gesture for it. */
        fun download(
        page: Page,
        url: String,
        userAgent: String?,
        disposition: String?,
        mimeType: String?
    )

        /**
         * A page started a download whose response its engine already holds, as GeckoView does, so
         * the file arrives through the page's own session. The shell always closes `body`.
         * `length` is the expected size, or -1 when unknown.
          */
        fun downloadResponse(
        page: Page,
        url: String,
        body: InputStream,
        disposition: String?,
        mimeType: String?,
        length: Long
    )

        /** The shown website's server asks for a username and password. */
        fun httpAuth(
        page: Page?,
        handler: Requests.AuthRequest,
        host: String?,
        realm: String?
    )

        /** The page ran into a feature its engine lacks; the shell may offer the other engine. */
        fun featureNeeded(page: Page, feature: EngineFeatures.Feature)

        /**
         * A context's page opened a JavaScript dialog (`alert`, `confirm`, `prompt` or
         * `beforeunload`) and waits until `result` is answered. `defaultValue` is a prompt's, else null.
          */
        fun jsDialog(
        page: Page,
        kind: String?,
        message: String?,
        defaultValue: String?,
        result: Requests.DialogResult
    )

        /**
         * The applet UI loads a picked file from `/hacklet-files/<id>`. Called on WebView's request
         * thread; unknown ids answer 404. The applet UI always runs in WebView.
         */
        fun pickedFile(id: String?): WebResourceResponse?
    }

    /**
     * The container a revealed context is reparented into, above the foreground, and the one a
     * website's full screen shows in. Only user input on this container counts toward a website share.
      */
    internal class Revealed(context: Context) : FrameLayout(context) {
        /** Called for a touch or handled activation key on the revealed context. */
        var touched: Runnable? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val handled = super.dispatchKeyEvent(event)
            if (handled && hasWindowFocus() && isShown && hasFocus() &&
                event.isActivationKey(findFocus()?.onCheckIsTextEditor() == true)) touched?.run()
            return handled
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) touched?.run()
            return super.dispatchTouchEvent(event)
        }
    }

    /** The container a revealed context's popup shows in, in place of the revealed context. */
    internal class PopupSheet(context: Context) : FrameLayout(context)

    /** A committed navigation of a context, as `ContextNavigated` reports it. */
    internal class Committed {
        var url: String? = null
        var index: Int = 0
        var size: Int = 0
        var sameDocument: Boolean = false
        var reload: Boolean = false

        /** Index-derived: WebView's own canGoBack() counts entries that history.go() would skip. */
        fun canGoBack(): Boolean {
            return index > 0
        }

        fun canGoForward(): Boolean {
            return index < size - 1
        }
    }

    /** One document the shell keeps: its role and origins, and the engine page that shows it. */
    internal class Page(
        val ref: JSONObject,
        val role: String,
        opener: Page?,
        site: SiteData
    ) {
        val origins: MutableSet<String> = linkedSetOf()

        /** The engine's page; set once by `Views` right after the record is made. */
        lateinit var tab: WebsitePage
        private var dialog = false
        var probe: RendererProbe? = null
        var restartTap: Long = 0
        var reloadPrompt: Dialog? = null

        /** Suppress duplicate requests while WebView delivers the loss callbacks. */
        var terminating: Boolean = false

        /** A tapped retry can bypass backoff only while the host dispatches its answer. */
        var retrying: Boolean = false

        /** Keep consent for a late loss until this document is replaced. */
        var reloadRequested: Boolean = false
        var sharedReload: Boolean = false

        /** The revealed context that opened this popup; null for the applet's own documents. */
        val opener: Page?

        /** The user let this document use the camera or microphone; covering the page reloads it to stop them. */
        var capturing: Boolean = false

        /** Downloads this document started; a second one asks first. */
        var downloads: Int = 0

        /** The page's own view fills the screen for the website's full screen, which counts as shown. */
        var fullScreen: Boolean = false

        /** The last activity level the host chose for this covered context, or null for none. */
        var activity: String? = null

        /** `SystemClock.uptimeMillis()` of the user's last touch on this revealed context; 0 for none or used. */
        var touchedAt: Long = 0

        /** `SystemClock.uptimeMillis()` of the last trusted input dispatched here; 0 for none. */
        var trustedInputAt: Long = 0

        /** The one feature the user let this hidden context use (a `SitePolicy` grant kind), or null. */
        var grant: String? = null

        /** `SystemClock.uptimeMillis()` until which `grant` is live. */
        var grantUntil: Long = 0

        /** Ends `grant` unused when it expires. */
        var grantExpiry: Runnable? = null

        /** Until when the window this hidden page opened with its grant may still show; 0 for none. */
        var windowUntil: Long = 0

        /** The foreground got its first `page.emit`, logged once with `Perf.trace()`. */
        var emitTraced: Boolean = false
        var bridgeTraced: Boolean = false
        var startedTraced: Boolean = false

        fun applyActivity(level: String) {
            tab.setActivity(level)
            Perf.level(this, level)
        }

        /** The profile the page's cookies and permission answers belong to. */
        val site: SiteData

        constructor(ref: JSONObject, site: SiteData) : this(ref, ref.optString("role"), null, site)

        init {
            this.opener = opener
            this.site = site
            live.add(this)
            if (opener != null) resetProfileProbes()
        }

        fun sharesProfile(other: Page): Boolean {
            return site.javaClass == other.site.javaClass && site.profile == other.site.profile
        }

        fun expectTermination() {
            terminating = true
            // Resume checks if WebView misses the callback. A late loss can still
            // belong to the document the user asked to reload.
            Handler(Looper.getMainLooper()).postDelayed(Runnable {
                if (!live.contains(this)) return@Runnable
                terminating = false
                if (probe != null) probe!!.reset()
            }, 5000)
        }

        fun terminationPending(): Boolean {
            for (other in live) {
                if (other.terminating && sharesProfile(other)) return true
            }
            return false
        }

        fun rendererBlocked(): Boolean {
            for (other in live) {
                if ((other.dialog || other.opener != null) && sharesProfile(other)) return true
            }
            return false
        }

        fun dialog(open: Boolean) {
            if (dialog == open) return
            dialog = open
            resetProfileProbes()
        }

        private fun resetProfileProbes() {
            for (other in live) {
                if (other.probe != null && sharesProfile(other)) other.probe!!.reset()
            }
        }

        fun isForeground(): Boolean = "foreground" == role
        fun isContext(): Boolean = role.startsWith("context:")

        /** A popup hides the revealed context under it until the popup closes. */
        fun isRevealed(): Boolean {
            if (fullScreen) return true
            val parent = tab.view().parent
            return parent is PopupSheet || (parent is Revealed && parent.visibility == View.VISIBLE)
        }

        fun post(payload: String) {
            tab.post(payload)
        }

        fun destroy() {
            live.remove(this)
            if (dialog || opener != null) resetProfileProbes()
            if (probe != null) probe!!.destroy()
            tab.destroy()
        }

        companion object {
            // All windows on the main thread may share a renderer within one engine and profile.
            val live: MutableSet<Page> =
                Collections.newSetFromMap(WeakHashMap<Page, Boolean>())
        }
    }

    private val applets: File

    init {
        applets = File(activity.getFilesDir(), "applets")
    }

    /**
     * The files an applet's own screens may load: only its revision folders, at `/hacklet/<id>/`
     * on its own origin, which the host names as the page's one origin. Its stored values, resume
     * file and every other applet's files stay out of reach.
     */
    private fun assets(appletId: String, origins: MutableSet<String?>): WebViewAssetLoader? {
        val host = if (origins.isEmpty()) null else Uri.parse(origins.iterator().next()).getHost()
        if (host == null || appletId.isEmpty()) return null
        return WebViewAssetLoader.Builder()
            .setDomain(host)
            .addPathHandler("/hacklet/" + appletId + "/", revisions(File(applets, appletId)))
            .build()
    }

    /**
     * Serves `<revision>/<path>` from the applet's folder, and nothing outside a numbered revision.
     * The loader decodes the path, so `..%2F` arrives as a `..` segment that would climb out of the
     * revision to the applet's resume file and stored values; such a path is refused.
     */
    private fun revisions(folder: File): PathHandler {
        val files = InternalStoragePathHandler(activity, folder)
        return PathHandler { path ->
            if (path != null && REVISION_PATH.matcher(path).matches() && ".." !in path.split('/')) {
                files.handle(path)
            } else null
        }
    }

    /** A foreground or context page. The bridge listener and start script apply on the page's origins only. */
    fun document(
        ref: JSONObject,
        origins: MutableSet<String?>,
        startScript: String?,
        site: SiteData
    ): Page {
        val page = Page(ref, site)
        page.origins.addAll(origins.filterNotNull())
        if (page.isContext()) page.probe = RendererProbe(page, listener)
        page.tab = if (site is GeckoSites)
            GeckoPage.document(activity, listener, page, startScript)
        else
            WebViewPage.document(
                activity,
                listener,
                if (page.isForeground()) assets(ref.optString("appletId"), origins) else null,
                page,
                startScript
            )
        return page
    }

    /**
     * A window the revealed context opened, in the opener's engine. It shares the opener's site data
     * and has no bridge or start script. Its own windows load in place, so there is never more than
     * one popup.
      */
    fun popup(opener: Page): Page {
        val page = Views.Page(opener.ref, "popup", opener, opener.site)
        page.tab = if (opener.site is GeckoSites)
            GeckoPage.popup(activity, listener, page)
        else
            WebViewPage.popup(activity, listener, page)
        return page
    }

    companion object {
        const val BRIDGE: String = "__hackletBridge"

        /** A path inside one revision folder of an applet: `<digits>/<file>`. </file></digits> */
        private val REVISION_PATH: Pattern = Pattern.compile("[0-9]+/.+")

        /** Where the applet UI previews picked files, on the applet's own origin. */
        const val PICKED_FILES: String = "/hacklet-files/"

        /** The start of the page agent's blob download messages, which stay in the shell. */
        const val BLOB_MESSAGE: String = "{\"type\":\"hacklet.blob"

        fun origin(url: String?): String {
            val uri = Uri.parse(url)
            if (uri.getScheme() == null || uri.getHost() == null) return ""
            val port = uri.getPort()
            val defaultPort =
                port == -1 || ("https" == uri.getScheme() && port == 443) || ("http" == uri.getScheme() && port == 80)
            return uri.getScheme() + "://" + uri.getHost() + (if (defaultPort) "" else ":" + port)
        }
    }
}

internal fun KeyEvent.isEnter() = keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

internal fun KeyEvent.isActivationKey(editing: Boolean): Boolean {
    if (action != KeyEvent.ACTION_DOWN || repeatCount != 0 || !hasNoModifiers() || isCanceled) return false
    return when (keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> true
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE -> !editing
        else -> false
    }
}
