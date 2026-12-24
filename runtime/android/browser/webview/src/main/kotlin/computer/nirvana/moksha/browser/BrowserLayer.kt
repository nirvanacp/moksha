package computer.nirvana.moksha.browser

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.ColorInt
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/** Whether a page is part of the applet's own layout, and who gets its touches. */
enum class InPlace { NO, PICTURE, TOUCH }

/** One window owns both surfaces. Covering keeps the document laid out and running. */
class BrowserLayer private constructor(
    activity: Activity,
    private val lifecycle: Lifecycle,
    private val foreground: View,
    @ColorInt background: Int,
    private val configure: (WebView) -> Unit,
    private val navigation: WebViewClient?,
    private val onLost: () -> Unit,
    private val retire: () -> Unit
) : DefaultLifecycleObserver, AutoCloseable {
    companion object {
        fun attach(
            activity: Activity,
            container: FrameLayout,
            foreground: View,
            @ColorInt background: Int,
            configure: (WebView) -> Unit,
            retire: () -> Unit,
            navigation: WebViewClient? = null,
            onLost: () -> Unit = {}
        ): BrowserLayer {
            checkMain()
            require(activity is LifecycleOwner) { "The host Activity must own its lifecycle" }
            val lifecycle = activity.lifecycle
            require(lifecycle.currentState != Lifecycle.State.DESTROYED)
            require(container.childCount == 0 && foreground.parent == null && foreground !== container)
            require(background ushr 24 == 255) { "The foreground must have an opaque backing" }
            val layer = BrowserLayer(activity, lifecycle, foreground, background, configure, navigation, onLost, retire)
            try {
                container.addView(layer.root, -1, -1)
                lifecycle.addObserver(layer)
                return layer
            } catch (error: Throwable) {
                layer.close()
                throw error
            }
        }

        private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper())
    }

    val root: FrameLayout = object : FrameLayout(activity) {
        // Input that a command sends goes to the page itself, so it does not pass through here.
        override fun onInterceptTouchEvent(event: android.view.MotionEvent) = inPlace == InPlace.PICTURE
    }
    /** Kept across a replaced document. A visit to the site covers it for a while. */
    internal var inPlace = InPlace.NO
        private set
    private var autoplay = false
    internal val sheet = AppletSheet(activity, foreground, background)
    private var active: WebView? = null
    /** Follows the active document. A replacement document starts over. */
    var load: PageLoad? = null
        private set
    internal var loading: (() -> Unit)? = null
    internal var lost: (() -> Unit)? = null
    /** The address of each new document, after any redirects. */
    internal var arrived: ((String) -> Unit)? = null
    val page: WebView get() = checkNotNull(active) { "No active browser document" }
    val available: Boolean get() = active != null
    var closed = false
        private set
    private var lastFocus: View? = null

    init {
        try {
            root.setBackgroundColor(background)
            root.addView(sheet, -1, -1)
            replace()
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    /** Explicit recovery starts a fresh document. Never restore a form submission or replay input. */
    fun replace() {
        checkMain()
        check(!closed && active == null)
        val next = WebView(root.context)
        active = next
        val progress = PageLoad(next) { if (next === active) loading?.invoke() }
        load = progress
        try {
            // The caller installs its profile and settings before the first other WebView call.
            configure(next)
            next.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (view !== active) return
                    progress.started()
                    navigation?.onPageStarted(view, url, favicon)
                    arrived?.invoke(url)
                }

                override fun onPageCommitVisible(view: WebView, url: String) = progress.committed()
                override fun onPageFinished(view: WebView, url: String) = progress.finished()

                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                    view !== active || navigation?.shouldOverrideUrlLoading(view, request) == true

                override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest,
                                             error: android.webkit.WebResourceError) {
                    if (view !== active) return
                    // The host explains the failure first, so whoever waits for this page knows that.
                    navigation?.onReceivedError(view, request, error)
                    if (request.isForMainFrame) progress.failed()
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view !== active) return true
                    lost?.invoke()
                    sheet.visibility = View.VISIBLE
                    if (!sheet.open) sheet.requestFocus()
                    lastFocus = null
                    detach(view, lost = true)
                    if (!closed) onLost()
                    return true
                }
            }
            root.addView(next, 0, FrameLayout.LayoutParams(-1, -1))
            next.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            next.isFocusable = false
            next.isFocusableInTouchMode = false
            // A page of its own can still be in front or on its way out. The sheet belongs to that one.
            if (!sheet.open && !sheet.hasFocus()) sheet.requestFocus()
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) next.onPause()
            if (inPlace != InPlace.NO) place(inPlace, autoplay)
        } catch (error: Throwable) {
            if (active === next) detach(next, lost = false)
            throw error
        }
    }

    private fun detach(view: WebView, lost: Boolean) {
        active = null
        load?.close()
        load = null
        root.removeView(view)
        try {
            retire()
        } finally {
            if (!lost) {
                view.webChromeClient = null
                view.stopLoading()
            }
            view.destroy()
        }
    }

    /** Uncover the whole window at once, without the applet's header. */
    fun reveal(show: Boolean) {
        checkMain()
        check(!closed && available)
        focus(show)
        sheet.reset()
        sheet.visibility = if (show) View.GONE else View.VISIBLE
        if (!show && !sheet.hasFocus()) sheet.requestFocus()
    }

    /**
     * Draw the page where the applet mounted it. It takes no part in focus unless the person uses it
     * directly, so nothing here moves the applet's own focus to a page.
     */
    internal fun place(next: InPlace, autoplay: Boolean) {
        checkMain()
        check(!closed)
        inPlace = next
        this.autoplay = autoplay
        val page = active ?: return
        val used = next == InPlace.TOUCH
        if (!used && page.hasFocus()) page.clearFocus()
        page.isFocusable = used
        page.isFocusableInTouchMode = used
        page.importantForAccessibility = if (used) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        page.settings.mediaPlaybackRequiresUserGesture = !autoplay || next == InPlace.NO
        sheet.visibility = if (next == InPlace.NO) View.VISIBLE else View.GONE
    }

    /** Input and accessibility follow the surface in front. Its movement is a separate concern. */
    internal fun focus(show: Boolean) {
        if (show && !page.isFocusable) leaveApplet()
        page.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        page.isFocusable = show
        page.isFocusableInTouchMode = show
        if (show) page.requestFocus() else returnToApplet()
    }

    internal fun leaveApplet() {
        lastFocus = sheet.findFocus()
    }

    internal fun returnToApplet() {
        if (lastFocus?.takeIf { it.isShown }?.requestFocus() != true) sheet.requestFocus()
        lastFocus = null
    }

    // In split screen a paused Activity may still be visible and processing
    // a website action. Pause only the browser belonging to a stopped window.
    override fun onStart(owner: LifecycleOwner) {
        active?.onResume()
    }

    override fun onStop(owner: LifecycleOwner) {
        active?.onPause()
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        lifecycle.removeObserver(this)
        lastFocus = null
        try {
            active?.let { detach(it, lost = false) }
        } finally {
            (root.parent as? ViewGroup)?.removeView(root)
            sheet.reset()
            sheet.removeView(foreground)
            root.removeAllViews()
        }
    }
}
