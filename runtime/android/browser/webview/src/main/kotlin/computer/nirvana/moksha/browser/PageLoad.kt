package computer.nirvana.moksha.browser

import android.os.Handler
import android.os.Looper
import android.webkit.WebView

/**
 * Follows the main document of one browser. A host waits here so that it uncovers the page it asked
 * for, already painted, and never the page that was there before.
 */
class PageLoad internal constructor(private val view: WebView, private val changed: () -> Unit) {
    private enum class State { IDLE, REQUESTED, STARTED, COMMITTED, READY, FAILED }

    private companion object {
        /** A redirect made by the page itself starts within this time of the first finish. */
        const val SETTLE = 60L
        /** A page that has painted is shown even while its slowest resources still load. */
        const val PAINTED = 2000L
        const val LIMIT = 15_000L
        const val PROGRESS = 250L
    }

    private val main = Handler(Looper.getMainLooper())
    private val waiting = mutableListOf<(Boolean) -> Unit>()
    private var state = State.IDLE
        set(value) {
            field = value
            changed()
        }
    private var serial = 0L
    private var closed = false

    val busy get() = state == State.REQUESTED || state == State.STARTED || state == State.COMMITTED
    val failed get() = state == State.FAILED

    /** Call before loadUrl. The previous document can still report progress until the next one starts. */
    fun requested() {
        serial++
        state = State.REQUESTED
    }

    internal fun started() {
        serial++
        state = State.STARTED
        follow(serial, false)
    }

    /** Progress also tells that a document is complete, in case its finish is never reported. */
    private fun follow(current: Long, full: Boolean) {
        main.postDelayed({
            if (current != serial || state != State.STARTED) return@postDelayed
            val complete = view.progress == 100
            if (full && complete) picture(current) else follow(current, complete)
        }, PROGRESS)
    }

    internal fun committed() {
        if (state != State.STARTED) return
        state = State.COMMITTED
        settle(PAINTED)
    }

    internal fun finished() {
        if (state == State.STARTED || state == State.COMMITTED) settle(SETTLE)
    }

    internal fun failed() {
        serial++
        state = State.FAILED
        resolve(false)
    }

    private fun settle(delay: Long) {
        val current = serial
        main.postDelayed({ if (current == serial && busy) picture(current) }, delay)
    }

    private fun picture(current: Long) {
        // Only the browser knows that this document is on its surface. A clock never stands in for it.
        view.postVisualStateCallback(current, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (closed || current != serial || !busy) return
                state = State.READY
                resolve(true)
            }
        })
    }

    /** Runs at once for a page that has painted or failed. False means there is no new page to show. */
    fun await(done: (Boolean) -> Unit) {
        if (state == State.READY || state == State.FAILED) return done(state == State.READY)
        waiting.add(done)
        main.postDelayed({ if (waiting.remove(done)) done(false) }, LIMIT)
    }

    private fun resolve(shown: Boolean) {
        val current = waiting.toList()
        waiting.clear()
        current.forEach { it(shown) }
    }

    internal fun close() {
        if (closed) return
        closed = true
        serial++
        resolve(false)
    }
}
