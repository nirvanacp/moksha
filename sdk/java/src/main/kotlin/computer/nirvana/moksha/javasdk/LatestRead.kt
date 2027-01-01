package computer.nirvana.moksha.javasdk

import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier
import java.util.function.Supplier

/**
 * One main-thread owner for replaceable reads, such as a search field or a page destination.
 * A new submission replaces the queued start and cancels the previous original future. An
 * operation already accepted by the browser can still run. Never use this for writes.
 */
class LatestRead<T> : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private var current: Request? = null
    private var closed = false

    /**
     * Supply the original future, not a dependent stage. Keep [wanted] fast and side-effect free.
     * Both start and finish run on later main-loop turns, even for an already completed future.
     * Only the current eligible request receives a result or a failure.
     */
    fun submit(quietMs: Long, wanted: BooleanSupplier, start: Supplier<CompletableFuture<T>>,
               finish: BiConsumer<T?, Throwable?>) {
        checkMain()
        check(!closed) { "This reader is closed" }
        require(quietMs >= 0)
        val previous = current
        val next = Request(wanted, start, finish)
        current = next
        // Queue first. Cancellation can synchronously run callbacks, including a newer submit.
        main.postDelayed(next, quietMs)
        previous?.cancel()
    }

    /** Stop waiting without closing this reader. Use when a local screen needs no browser work. */
    fun withdraw() {
        checkMain()
        val previous = current
        current = null
        previous?.cancel()
    }

    /** Retire this reader when its screen or account lifetime ends. */
    override fun close() {
        checkMain()
        closed = true
        withdraw()
    }

    private fun checkMain() {
        check(Looper.myLooper() === main.looper) { "Use LatestRead on the main thread" }
    }

    private inner class Request(
        val wanted: BooleanSupplier,
        val start: Supplier<CompletableFuture<T>>,
        val finish: BiConsumer<T?, Throwable?>
    ) : Runnable {
        private var pending: CompletableFuture<T>? = null

        private fun eligible(): Boolean {
            if (current !== this) return false
            val keep = wanted.asBoolean
            if (current !== this) return false
            if (!keep) current = null
            return keep
        }

        override fun run() {
            if (!eligible()) return
            val future = try {
                requireNotNull(start.get())
            } catch (failure: Exception) {
                main.post { deliver(null, failure) }
                return
            }
            if (current !== this) {
                future.cancel(false)
                return
            }
            pending = future
            future.whenComplete { value, failure -> main.post { deliver(value, failure) } }
        }

        private fun deliver(value: T?, failure: Throwable?) {
            if (!eligible()) return
            current = null
            finish.accept(value, failure)
        }

        fun cancel() {
            main.removeCallbacks(this)
            pending?.cancel(false)
        }
    }
}
