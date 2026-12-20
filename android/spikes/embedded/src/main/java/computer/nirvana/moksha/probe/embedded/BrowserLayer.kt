package computer.nirvana.moksha.probe.embedded

import android.app.Activity
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout

/** Activity-owned window. Covering a page keeps layout active. Backgrounding pauses it. */
internal class BrowserLayer(activity: Activity, private val foreground: View) : AutoCloseable {
    val root = FrameLayout(activity)
    val page = WebView(activity)
    private var closed = false

    init {
        root.addView(page, -1, -1)
        foreground.isClickable = true
        foreground.isFocusableInTouchMode = true
        root.addView(foreground, -1, -1)
        reveal(false)
    }

    fun reveal(show: Boolean) {
        check(!closed)
        page.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        page.isFocusable = show
        page.isFocusableInTouchMode = show
        foreground.visibility = if (show) View.GONE else View.VISIBLE
        if (show) page.requestFocus() else foreground.requestFocus()
    }

    fun resume() {
        if (!closed) page.onResume()
    }

    fun pause() {
        if (!closed) page.onPause()
    }

    override fun close() {
        if (closed) return
        closed = true
        page.webChromeClient = null
        page.stopLoading()
        root.removeView(page)
        page.destroy()
    }
}
