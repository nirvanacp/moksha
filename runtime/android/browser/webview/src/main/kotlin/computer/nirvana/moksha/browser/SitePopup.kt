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
 * site's profile and nothing else: no page module, no bridge and no windows of its own. [link] is the
 * link that was tapped, if there was one.
 */
internal class SitePopup(context: Context, configure: (WebView) -> Unit, private val owner: Owner,
                         private var link: String? = null) {
    interface Owner {
        fun loading(popup: SitePopup)
        /** The window asked for its first page: the tapped [link], or null when it is another one. */
        fun decided(popup: SitePopup, link: String?)
        /** The page closed itself, or its renderer is gone. */
        fun ended(popup: SitePopup)
    }

    val view = WebView(context)
    val load = PageLoad(view) { if (!closed) owner.loading(this) }
    private var closed = false
    /** It is known what the window is for. Until then the person still sees the site. */
    val decided get() = link == null

    /**
     * Answers true when the first page is the tapped link, which the site opens itself. [asked] is null
     * for a window that is wanted for itself.
     */
    private fun decide(asked: String?): Boolean {
        val tapped = link ?: return false
        link = null
        if (closed) return false
        val follows = tapped == asked
        owner.decided(this, tapped.takeIf { follows })
        return follows
    }

    init {
        configure(view)
        // A window the site writes into itself may never ask for a page.
        if (link != null) view.postDelayed({ decide(null) }, DECIDE_MS)
        view.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) {
                if (!closed) owner.ended(this@SitePopup)
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                // WebView asks about a plain link first. A page that started unasked, such as a form
                // sent to the link's address, would lose what it carries if the site opened it again.
                decide(null)
                load.started()
            }
            override fun onPageCommitVisible(view: WebView, url: String) = load.committed()
            override fun onPageFinished(view: WebView, url: String) = load.finished()
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.isForMainFrame && decide(request.url.toString().takeIf { request.method == "GET" }) ||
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

    private companion object {
        const val DECIDE_MS = 1_000L
    }
}
