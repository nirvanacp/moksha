package computer.nirvana.moksha.browser

import android.view.View
import android.webkit.WebView

/** The page of an engine with its own session and compositor. Its view carries it as the tag. */
interface BrowserPage {
    val address: String?
    val percent: Int
    fun navigate(url: String)
    fun refreshPage()
    val supportsLayoutSwitch: Boolean get() = false
    fun desktop(enabled: Boolean) {}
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

val View.browserPage get() = tag as? BrowserPage
private val View.page get() = checkNotNull(browserPage) { "Not a browser view" }

val View.address get() = if (this is WebView) url else page.address
val View.percent get() = if (this is WebView) progress else page.percent
fun View.navigate(url: String) = if (this is WebView) loadUrl(url) else page.navigate(url)
fun View.refreshPage() = if (this is WebView) reload() else page.refreshPage()
