package computer.nirvana.moksha.client

import android.os.Handler
import android.os.Looper
import computer.nirvana.moksha.runtime.EmbeddedRuntime
import computer.nirvana.moksha.runtime.RendererBridge
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** Complete replies without waiting on the client executor. Events are immutable wire snapshots. */
interface Transport : Closeable {
    fun connect(events: (String) -> Unit, retired: () -> Unit)
    fun start(): Long
    fun exchange(frame: String, started: Long): CompletableFuture<String>
}

/** Attach on the Activity thread. Every endpoint and browser operation stays on that thread. */
class EmbeddedTransport(private val window: EmbeddedRuntime.Window) : Transport {
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()

    override fun connect(events: (String) -> Unit, retired: () -> Unit) {
        check(!closed.get())
        window.connect(events) {
            closed.set(true)
            retired()
        }
    }

    override fun start() = RendererBridge.startRequest()

    override fun exchange(frame: String, started: Long): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        main.post {
            if (closed.get() || window.closed || result.isCancelled) {
                result.cancel(false)
            } else {
                try {
                    result.complete(window.exchange(frame, started))
                } catch (failure: RuntimeException) {
                    result.completeExceptionally(failure)
                }
            }
        }
        return result
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (Looper.myLooper() == main.looper) window.close() else main.post { window.close() }
    }
}
