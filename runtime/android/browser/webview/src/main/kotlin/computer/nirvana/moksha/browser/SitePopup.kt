package computer.nirvana.moksha.browser

import android.content.Context
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * A window the site opened for the person, such as a sign-in that reports back to it. It shares the
 * site's profile and nothing else: no page module, no bridge and no windows of its own.
 */
internal class SitePopup(context: Context, configure: (WebView) -> Unit, private val owner: Owner) {
    interface Owner {
        fun loading(popup: SitePopup)
        /** The page closed itself, or its renderer is gone. */
        fun ended(popup: SitePopup)
    }

    val view = WebView(context)
    val load = PageLoad(view) { if (!closed) owner.loading(this) }
    private var closed = false

    init {
        configure(view)
        view.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) {
                if (!closed) owner.ended(this@SitePopup)
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) = load.started()
            override fun onPageCommitVisible(view: WebView, url: String) = load.committed()
            override fun onPageFinished(view: WebView, url: String) = load.finished()
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https" || request.url.userInfo != null

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) load.failed()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!closed) owner.ended(this@SitePopup)
                return true
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        load.close()
        (view.parent as? ViewGroup)?.removeView(view)
        view.webChromeClient = null
        view.stopLoading()
        view.destroy()
    }
}
