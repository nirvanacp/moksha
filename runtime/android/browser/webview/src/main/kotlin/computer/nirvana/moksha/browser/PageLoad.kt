package computer.nirvana.moksha.browser

import android.os.Handler
import android.os.Looper
import android.webkit.WebView

/**
 * Follows the main document of one browser. A host waits here so that it uncovers the page it asked
 * for, already painted, and never the page that was there before.
 */
class PageLoad internal constructor(private val view: android.view.View, private val changed: () -> Unit) {
    /** What became of the page somebody waited for. REPLACED means that the applet asked for another one. */
    internal enum class Outcome { SHOWN, FAILED, REPLACED }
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
    private val waiting = mutableListOf<(Outcome) -> Unit>()
    /** The address the applet asked for, until it has painted. */
    internal var target: String? = null
        private set
    private var state = State.IDLE
        set(value) {
            field = value
            changed()
        }
    private var serial = 0L
    private var closed = false
    /** Changes when the applet asks for another page, never for a redirect. */
    internal var turn = 0L
        private set

    val busy get() = state == State.REQUESTED || state == State.STARTED || state == State.COMMITTED
    val failed get() = state == State.FAILED

    /**
     * Call before loadUrl. The previous document can still report progress until the next one starts.
     * Whoever waits for another address hears that it will not come. Redirects do not pass here.
     */
    fun requested(address: String) {
        val replaced = state != State.IDLE && address != target
        serial++
        target = address
        if (replaced) turn++
        state = State.REQUESTED
        if (replaced) resolve(Outcome.REPLACED)
    }

    internal fun started() {
        serial++
        state = State.STARTED
        follow(serial, false, LIMIT / PROGRESS)
    }

    /** Progress also tells that a document is complete, in case its finish is never reported. */
    private fun follow(current: Long, full: Boolean, left: Long) {
        main.postDelayed({
            if (left == 0L || current != serial || state != State.STARTED) return@postDelayed
            val complete = view.percent == 100
            if (full && complete) picture(current) else follow(current, complete, left - 1)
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
        resolve(Outcome.FAILED)
    }

    private fun settle(delay: Long) {
        val current = serial
        main.postDelayed({ if (current == serial && busy) picture(current) }, delay)
    }

    private fun picture(current: Long) {
        // Only the browser knows that this document is on its surface. A clock never stands in for it.
        fun ready() {
            if (closed || current != serial || !busy) return
            target = null
            state = State.READY
            resolve(Outcome.SHOWN)
        }
        val page = view.browserPage
        if (page != null) page.painted(::ready)
        else (view as WebView).postVisualStateCallback(current, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) = ready()
        })
    }

    /** Runs at once for a page that has painted or failed. */
    internal fun await(done: (Outcome) -> Unit) {
        if (state == State.READY) return done(Outcome.SHOWN)
        if (state == State.FAILED) return done(Outcome.FAILED)
        waiting.add(done)
        main.postDelayed({ if (waiting.remove(done)) done(Outcome.FAILED) }, LIMIT)
    }

    private fun resolve(outcome: Outcome) {
        val current = waiting.toList()
        waiting.clear()
        current.forEach { it(outcome) }
    }

    internal fun close() {
        if (closed) return
        closed = true
        serial++
        resolve(Outcome.FAILED)
    }
}
