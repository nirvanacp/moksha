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
        const val PICTURE = 400L
        const val LIMIT = 15_000L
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
        val ready = Runnable {
            if (closed || current != serial || !busy) return@Runnable
            state = State.READY
            resolve(true)
        }
        view.postVisualStateCallback(current, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) = ready.run()
        })
        // A stopped window does not draw, so its callback can stay outstanding.
        main.postDelayed(ready, PICTURE)
    }

    /** Runs at once unless a load is under way. False means there is no new page to show. */
    fun await(done: (Boolean) -> Unit) {
        if (!busy) return done(state != State.FAILED)
        waiting.add(done)
        main.postDelayed({ if (waiting.remove(done)) done(!closed && state == State.COMMITTED) }, LIMIT)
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
