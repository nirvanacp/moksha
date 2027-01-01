package computer.nirvana.moksha.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import computer.nirvana.moksha.Handoff

/**
 * Any web page the applet links to. It has its own profile, so it shares no session with the
 * applet's site, and it gets neither the page module nor a bridge.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class LinkPage(private val activity: Activity, profile: String, private val address: String,
                        private val owner: Owner) {
    interface Owner {
        fun loading(page: LinkPage)
        fun lost(page: LinkPage)
        /** The address is a file, which another app must open. See [LinkPage.file]. */
        fun file(page: LinkPage)
        fun fullscreen(view: View?, done: (() -> Unit)?)
    }

    companion object {
        /** Only a web address opens here. The applet never loads clear text. */
        fun address(url: String): String? {
            if (url.length > 8192 || url.any { it.isWhitespace() || it.isISOControl() }) return null
            val uri = android.net.Uri.parse(url)
            if (uri.host.isNullOrEmpty() || uri.userInfo != null) return null
            return when (uri.scheme?.lowercase()) {
                "https" -> url
                "http" -> "https" + url.substring(4)
                else -> null
            }
        }
    }

    val view = WebView(activity)
    /** Covers the applet's own site, including the edges the page leaves free. */
    @SuppressLint("ClickableViewAccessibility")
    val frame = FrameLayout(activity).apply {
        addView(view, FrameLayout.LayoutParams(-1, -1))
        // Children get first refusal. A tap in a margin or under the moving toolbar must stop here,
        // without exposing an extra button or reaching the signed-in site below the link.
        setOnTouchListener { _, _ -> true }
    }
    val load = PageLoad(view) { owner.loading(this) }
    /** A download on offer. It leaves this window only when the person asks for it. */
    data class FileOffer(val url: String, val pdfName: String?, val bytes: Long)
    var file: FileOffer? = null
    private var closed = false
    private var upgraded: String? = null
    val location get() = view.url?.takeIf { it.startsWith("http") } ?: address

    // The page owns all article text. Never pass a URL or page data into the script.
    private val readerScript by lazy {
        activity.resources.openRawResource(R.raw.moksha_reader).bufferedReader().use { it.readText() }
    }
    private var request = 0L
    private var readingAt: String? = null
    var readerSize = 0
        private set
    val canRead get() = !closed && file == null && !load.busy && !load.failed &&
        view.url?.startsWith("https://") == true

    fun read(size: Int, dark: Boolean, result: (Boolean) -> Unit) {
        if (!canRead || size !in 16..30) return
        val current = ++request
        readingAt = view.url
        view.evaluateJavascript("$readerScript($size, $dark) === true") { value ->
            if (closed || request != current) return@evaluateJavascript
            if (readingAt != view.url || !canRead) {
                exitReader()
                owner.loading(this)
                return@evaluateJavascript
            }
            readerSize = if (value == "true") size else 0
            if (readerSize == 0) readingAt = null
            result(readerSize != 0)
        }
    }

    /** Back can arrive before the renderer answers. Queue removal after any outstanding request. */
    fun exitReader(): Boolean {
        if (closed || readingAt == null) return false
        request++
        readerSize = 0
        readingAt = null
        view.evaluateJavascript("$readerScript(0, false)", null)
        return true
    }

    init {
        WebViewCompat.setProfile(view, profile)
        view.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(custom: View, callback: CustomViewCallback) =
                owner.fullscreen(custom) { callback.onCustomViewHidden() }
            override fun onHideCustomView() = owner.fullscreen(null, null)
        }
        view.setDownloadListener { url, _, disposition, type, length ->
            if (!closed) {
                exitReader()
                file = address(url)?.let { safe ->
                    val pdf = type?.substringBefore(';')?.trim().equals("application/pdf", ignoreCase = true)
                    // A server-supplied label is for display only. Never use it as a path or intent target.
                    val name = if (pdf) try {
                        URLUtil.guessFileName(safe, disposition?.take(1024), "application/pdf")
                            .substringAfterLast('/').substringAfterLast('\\')
                            .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
                            .take(120).trim().ifEmpty { null }
                    } catch (_: IllegalArgumentException) {
                        null
                    } else null
                    FileOffer(safe, name, length)
                }
                if (file != null) owner.file(this) else load.failed()
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                exitReader()
                file = null
                load.started()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (readingAt != url && exitReader()) owner.loading(this@LinkPage)
            }
            override fun onPageCommitVisible(view: WebView, url: String) = load.committed()
            override fun onPageFinished(view: WebView, url: String) = load.finished()

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                when (request.url.scheme?.lowercase()) {
                    "https" -> return false
                    "http" -> {
                        val secure = address(url)
                        // The site sends its own https address back to http.
                        if (secure == null || secure == upgraded) {
                            if (request.isForMainFrame) load.failed()
                        } else if (request.isForMainFrame) {
                            upgraded = secure
                            view.loadUrl(secure)
                        }
                    }
                    // Another app opens only because the person tapped, never because a page loaded.
                    else -> if (request.isForMainFrame && request.hasGesture()) launch(url)
                }
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) load.failed()
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (error.url == view.url || view.url == null || error.url == address) load.failed()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!closed) owner.lost(this@LinkPage)
                return true
            }
        }
    }

    private fun launch(url: String): Boolean {
        val intent = Handoff.intent(url)
        try {
            if (intent != null) {
                activity.startActivity(intent)
                return true
            }
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
        val fallback = Handoff.fallback(url)?.let(::address) ?: return false
        view.loadUrl(fallback)
        return true
    }

    fun start() {
        file = null
        load.requested(address)
        view.loadUrl(address)
    }

    fun close() {
        if (closed) return
        closed = true
        load.close()
        (frame.parent as? ViewGroup)?.removeView(frame)
        frame.removeView(view)
        view.webChromeClient = null
        view.stopLoading()
        view.destroy()
    }
}
