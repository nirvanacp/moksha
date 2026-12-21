package computer.nirvana.moksha.client

import computer.nirvana.moksha.contracts.Operation
import android.os.Handler
import android.os.Looper
import computer.nirvana.moksha.runtime.EmbeddedRuntime
import computer.nirvana.moksha.runtime.RendererBridge
import computer.nirvana.moksha.runtime.DebugRuns
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugStage
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** Attach on the Activity thread. Every endpoint and browser operation stays on that thread. */
class EmbeddedTransport(internal val window: EmbeddedRuntime.Window) : Transport {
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

    override fun launchRequest(context: String, privateRows: Boolean) = window.launchRequest(context, privateRows)

    override fun batch(cached: Boolean, count: Int) {
        window.diagnostics()?.event(DebugLayer.CLIENT, if (cached) DebugStage.CACHE else DebugStage.BATCH, count = count)
    }

    override fun trace(operation: Operation, depth: Int, result: CompletableFuture<String>): Exchange? {
        val run = window.diagnostics() ?: return null
        val op = run.operation()
        val start = run.elapsed
        val layer = if (operation == Operation.service) DebugLayer.SERVICE else DebugLayer.CLIENT
        run.event(layer, DebugStage.REQUEST, op, depth = depth)
        result.whenComplete { _, fault ->
            run.event(layer, when {
                result.isCancelled -> DebugStage.CANCELLED
                fault != null -> DebugStage.ERROR
                else -> DebugStage.REPLY
            }, op, duration = run.elapsed - start, code = (fault as? ClientFailure)?.code)
        }
        return Exchange { frame, started -> send(frame, started, run, op) }
    }

    override fun exchange(frame: String, started: Long) = send(frame, started, null, 0)

    private fun send(frame: String, started: Long, run: DebugRuns.Run?, op: Int): CompletableFuture<String> {
        run?.event(DebugLayer.TRANSPORT, DebugStage.REQUEST, op, bytes = frame.toByteArray().size)
        val result = CompletableFuture<String>()
        main.post {
            if (closed.get() || window.closed || result.isCancelled) {
                result.cancel(false)
            } else {
                try {
                    run?.event(DebugLayer.RUNTIME, DebugStage.REQUEST, op)
                    window.exchange(frame, started, result, run, op)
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
