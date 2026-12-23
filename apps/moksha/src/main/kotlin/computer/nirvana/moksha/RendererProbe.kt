package computer.nirvana.moksha

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max

/** One website's main-thread checks. A late reply never answers a newer probe.  */
internal class RendererProbe(private val page: Views.Page, private val listener: Views.Listener) {
    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { this.check() }
    private val timeout = Runnable { finish(false) }
    private var afterLoad: Long = 0
    private var resting = false
    private var destroyed = false
    private var reported = false
    private var sequence = 0
    private var pending = 0
    private var misses = 0
    private var generation = 0
    private var request: Long? = null

    init {
        loading()
    }

    fun loading() {
        // A load request does not prove the renderer ran. Keep the first deadline and
        // any missed checks until an answer or a real document change.
        if (afterLoad != 0L && request == null) {
            generation++
        } else {
            documentChanged()
        }
    }

    fun documentChanged() {
        // Never count replies or misses from an old document against its replacement.
        if (afterLoad == 0L) afterLoad = SystemClock.uptimeMillis() + LOAD_GRACE_MS
        reset()
    }

    fun resting(value: Boolean) {
        if (resting == value) return
        resting = value
        reset()
    }

    fun covered() {
        // A user who chose to wait can leave the stalled website. Check it again under cover.
        if (reported) reset()
    }

    /** Wait or a reload without a new document can leave the same check outstanding.
     * Resume normal checks under cover. On screen, remind without queuing more scripts.  */
    fun recheckAfterPrompt() {
        if (!reported) return
        if (!page.isRevealed()) {
            reset()
            return
        }
        val stalled = pending
        main.postDelayed(Runnable {
            if (!reported || pending != stalled || paused() || page.terminationPending()) return@Runnable
            if (page.isRevealed()) listener.rendererUnresponsive(page)
            else reset()
        }, HANG_MISSES * HANG_PROBE_MS)
    }

    fun destroy() {
        destroyed = true
        reset()
    }

    private fun paused(): Boolean {
        return resting || destroyed || !listener.windowInFront() || page.rendererBlocked()
    }

    fun reset() {
        reset(false)
    }

    fun windowChanged() {
        // A fresh check still needs 15 seconds of silence. On return to a revealed
        // page that covers any remaining load grace, even for a recent navigation.
        reset(listener.windowInFront() && page.isRevealed())
    }

    private fun reset(checkNow: Boolean) {
        page.reloadPrompt?.dismiss()
        main.removeCallbacks(tick)
        generation++
        if (request != null) finish(null)
        misses = 0
        pending = misses
        reported = false
        if (paused() || !Perf.hangProbe()) return
        if (checkNow) main.post(tick)
        else main.postAtTime(tick, max(afterLoad, SystemClock.uptimeMillis()))
    }

    private fun check() {
        if (paused() || request != null) return
        if (page.terminationPending()) {
            main.postDelayed(tick, HANG_PROBE_MS)
            return
        }
        if (!reported && pending != 0 && ++misses >= HANG_MISSES) {
            reported = true
            listener.rendererUnresponsive(page)
            if (destroyed) return
        }
        // Bound queued scripts while a renderer is blocked. Any reply in this run proves life.
        if (!reported) ping()
        main.postDelayed(tick, HANG_PROBE_MS)
    }

    private fun ping(): Boolean {
        val id = ++sequence
        if (pending == 0) pending = id
        if (page.tab.ping(id)) return true
        misses = 0
        pending = misses
        return false
    }

    /** Android can report a stall before the next scheduled check. */
    fun unresponsive() {
        if (paused() || reported || request != null || SystemClock.uptimeMillis() < afterLoad) return
        // Start checking immediately, but give a long script the usual grace before recovery.
        if (pending == 0) {
            main.removeCallbacks(tick)
            check()
        }
    }

    fun responsive() {
        if (destroyed) return
        page.reloadPrompt?.dismiss()
        afterLoad = 0
        if (request == null) pending = 0
        misses = 0
        reported = false
    }

    fun answer(id: Int) {
        if (pending == 0 || id < pending || id > sequence) return
        if (request != null) finish(true)
        else responsive()
    }

    /** An explicit retry always needs its own fresh proof, even with automatic checks off. */
    fun restart(token: Long) {
        if (request != null) finish(null)
        page.reloadPrompt?.dismiss()
        main.removeCallbacks(tick)
        pending = 0
        reported = false
        request = token
        if (paused() || !ping()) {
            finish(null)
            if (!paused() && Perf.hangProbe()) main.postDelayed(tick, HANG_PROBE_MS)
            return
        }
        main.postDelayed(timeout, RESTART_MS)
    }

    private fun finish(responsive: Boolean?) {
        main.removeCallbacks(timeout)
        val token = request!!
        request = null
        if (java.lang.Boolean.TRUE == responsive) afterLoad = 0
        misses = 0
        pending = misses
        // Cancellation can run inside a batch of host commands. Finish that batch first.
        val load = generation
        main.post(Runnable {
            listener.rendererProbed(
                page,
                token,
                if (load == generation) responsive else null
            )
        })
        if (responsive != null && Perf.hangProbe()) main.postDelayed(tick, HANG_PROBE_MS)
    }

    companion object {
        private const val HANG_PROBE_MS: Long = 5000
        private const val HANG_MISSES = 3
        const val LOAD_GRACE_MS: Long = 15000
        private const val RESTART_MS: Long = 3000
    }
}
