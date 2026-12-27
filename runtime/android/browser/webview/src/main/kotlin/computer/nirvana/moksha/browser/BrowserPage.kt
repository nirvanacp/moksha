package computer.nirvana.moksha.browser

import android.view.View
import android.webkit.WebView

/** A browser view supplied by an engine with its own session and compositor. */
interface BrowserPage {
    val address: String?
    val percent: Int
    fun navigate(url: String)
    fun refreshPage()
    fun active(started: Boolean)
    fun revealed(shown: Boolean)
    fun painted(done: () -> Unit)
    fun dispose()

    interface Events {
        fun started(url: String)
        fun committed()
        fun finished()
        fun failed()
        fun lost()
    }
}

val View.address get() = if (this is WebView) url else (this as BrowserPage).address
val View.percent get() = if (this is WebView) progress else (this as BrowserPage).percent
fun View.navigate(url: String) = if (this is WebView) loadUrl(url) else (this as BrowserPage).navigate(url)
fun View.refreshPage() = if (this is WebView) reload() else (this as BrowserPage).refreshPage()
