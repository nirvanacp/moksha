package computer.nirvana.moksha.client

import android.os.SystemClock
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugStage
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Operation
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ClientFailure(val code: FailureCode, val recovery: String = "none", val revision: String? = null) :
    RuntimeException(code.name) {
    // Set only for a validated host reply, never a local framing or transport error.
    internal var streamRejected = false
        private set

    internal fun forOperation(operation: Operation) = apply {
        streamRejected = when (code) {
            FailureCode.outOfSync -> operation == Operation.acknowledge
            FailureCode.contextReplaced -> operation in setOf(Operation.acknowledge, Operation.unsubscribe,
                Operation.refresh, Operation.setVisibleRange)
            else -> false
        }
    }
}

/**
 * Shared by the language bindings. The caller supplies only an operation body.
 * One bounded worker orders exchanges and events. Only that worker waits for the
 * independent Android dispatcher. Consumers must dispatch UI work asynchronously.
 */
class FrameClient(
    private val transport: Transport,
    private val event: (String) -> Unit,
    private val terminal: (ClientFailure) -> Unit
) : Closeable {
    private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(64), java.util.concurrent.ThreadFactory { Thread(it, "Moksha-client") })
    private val closed = AtomicBoolean()
    private val waiting = AtomicReference<CompletableFuture<String>?>()
    private val deadlines = java.util.concurrent.ScheduledThreadPoolExecutor(1).apply {
        removeOnCancelPolicy = true
    }
    private var serial = 0L
    private var session: String? = null
    private val pending = mutableSetOf<CompletableFuture<String>>()

    init {
        transport.connect(::receive) { stop(ClientFailure(FailureCode.contextReplaced)) }
    }

    val isClosed: Boolean get() = closed.get()

    private fun bounded(value: String) = value.length <= Versions.MAX_BYTES &&
        value.toByteArray().size <= Versions.MAX_BYTES

    internal fun enqueue(task: () -> Unit) {
        synchronized(pending) {
            if (closed.get()) throw RejectedExecutionException()
            worker.execute(task)
        }
    }

    private fun receive(raw: String) {
        if (closed.get()) return
        if (!bounded(raw)) return stop(ClientFailure(FailureCode.overload))
        try {
            enqueue {
                if (closed.get()) return@enqueue
                try {
                    val frame = JSONObject(raw)
                    if (session == null || frame.getInt("contract") != Versions.SDK_CONTRACT ||
                        frame.getString("session") != session || frame.getString("kind") != "event") {
                        throw ClientFailure(FailureCode.outOfSync)
                    }
                    if (!closed.get()) event(raw)
                } catch (failure: Exception) {
                    stop(failure as? ClientFailure ?: ClientFailure(FailureCode.invalidInput))
                }
            }
        } catch (_: RejectedExecutionException) {
            // A dropped event would leave a gap in the next patch.
            stop(ClientFailure(FailureCode.overload))
        }
    }

    @JvmOverloads
    fun request(operation: Operation, body: String, timeoutMs: Int = 15000): CompletableFuture<String> =
        exchange(operation, body, timeoutMs) {}

    internal fun exchange(operation: Operation, body: String, timeoutMs: Int,
                          accepted: (String) -> Unit): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        val embedded = transport as? EmbeddedTransport
        val run = embedded?.diagnostics()
        val op = run?.operation() ?: 0
        if (run != null) {
            val start = run.elapsed
            val layer = if (operation == Operation.service) DebugLayer.SERVICE else DebugLayer.CLIENT
            run.event(layer, DebugStage.REQUEST, op, depth = worker.queue.size)
            result.whenComplete { _, fault ->
                run.event(layer, when {
                    result.isCancelled -> DebugStage.CANCELLED
                    fault != null -> DebugStage.ERROR
                    else -> DebugStage.REPLY
                }, op, duration = run.elapsed - start, code = (fault as? ClientFailure)?.code)
            }
        }
        fun reject(code: FailureCode): CompletableFuture<String> {
            result.completeExceptionally(ClientFailure(code))
            return result
        }
        if (timeoutMs !in 1..120000 || !bounded(body)) return reject(FailureCode.invalidInput)
        synchronized(pending) {
            if (closed.get()) return reject(FailureCode.contextReplaced)
            if (pending.size >= 64) return reject(FailureCode.overload)
            pending.add(result)
        }
        result.whenComplete { _, _ -> synchronized(pending) { pending.remove(result) } }
        val started = transport.start()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        try {
            enqueue {
                if (result.isDone || closed.get()) return@enqueue
                try {
                    if ((operation == Operation.open) != (session == null)) throw ClientFailure(FailureCode.conflict)
                    val id = (++serial).toString()
                    val message = JSONObject().put("contract", Versions.SDK_CONTRACT).put("kind", "request")
                        .put("operation", operation.name).put("session", session).put("timeoutMs", timeoutMs)
                        .put("id", id).put("body", JSONObject(body)).toString()
                    if (!bounded(message)) throw ClientFailure(FailureCode.invalidInput)
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0) throw ClientFailure(FailureCode.deadline)
                    if (result.isDone || closed.get()) return@enqueue
                    val exchange = if (run == null) transport.exchange(message, started)
                        else embedded.send(message, started, run, op)
                    // Local handlers are independent of renderer ordering. Never hold
                    // the event and navigation worker while one is running.
                    if (operation == Operation.service) {
                        val alarm = deadlines.schedule({
                            result.completeExceptionally(ClientFailure(FailureCode.deadline))
                        }, remaining, TimeUnit.MILLISECONDS)
                        result.whenComplete { _, _ ->
                            alarm.cancel(false)
                            if (!exchange.isDone) exchange.cancel(false)
                        }
                        exchange.whenComplete { raw, error ->
                            if (result.isDone || closed.get()) return@whenComplete
                            try {
                                enqueue {
                                    if (!result.isDone && !closed.get()) try {
                                        if (SystemClock.elapsedRealtime() >= deadline)
                                            throw ClientFailure(FailureCode.deadline)
                                        if (error != null) throw ClientFailure(FailureCode.serviceFailure)
                                        val answer = decode(raw, id, operation)
                                        accepted(answer)
                                        result.complete(answer)
                                    } catch (failure: Exception) {
                                        val fault = failure as? ClientFailure ?: ClientFailure(FailureCode.invalidInput)
                                        result.completeExceptionally(fault)
                                        if (fault.code in setOf(FailureCode.contextReplaced,
                                                FailureCode.serviceFailure, FailureCode.outOfSync)) stop(fault)
                                    }
                                }
                            } catch (_: RejectedExecutionException) {
                                result.completeExceptionally(ClientFailure(FailureCode.overload))
                            }
                        }
                        return@enqueue
                    }
                    waiting.set(exchange)
                    if (closed.get()) exchange.cancel(false)
                    val raw = try {
                        exchange.get(remaining, TimeUnit.MILLISECONDS)
                    } catch (timeout: TimeoutException) {
                        exchange.cancel(false)
                        throw timeout
                    } finally {
                        waiting.compareAndSet(exchange, null)
                    }
                    val answer = decode(raw, id, operation)
                    if (!closed.get()) {
                        accepted(answer)
                        result.complete(answer)
                    }
                    if (operation == Operation.close) close()
                } catch (failure: Exception) {
                    if (closed.get()) return@enqueue
                    val fault = when (failure) {
                        is ClientFailure -> failure
                        is TimeoutException -> ClientFailure(FailureCode.deadline)
                        is ExecutionException -> ClientFailure(FailureCode.serviceFailure)
                        else -> ClientFailure(FailureCode.invalidInput)
                    }
                    result.completeExceptionally(fault)
                    if (!fault.streamRejected && (failure is TimeoutException || fault.code in setOf(
                            FailureCode.contextReplaced, FailureCode.serviceFailure, FailureCode.outOfSync))) stop(fault)
                }
            }
        } catch (_: RejectedExecutionException) {
            reject(if (closed.get()) FailureCode.contextReplaced else FailureCode.overload)
        }
        return result
    }

    private fun decode(raw: String, id: String, operation: Operation): String {
        if (!bounded(raw)) throw ClientFailure(FailureCode.overload)
        val reply = JSONObject(raw)
        if (reply.has("transportError")) throw ClientFailure(FailureCode.valueOf(reply.getString("transportError")))
        if (reply.getInt("contract") != Versions.SDK_CONTRACT || reply.getString("id") != id ||
            reply.getString("operation") != operation.name || reply.opt("session") != session) {
            throw ClientFailure(FailureCode.outOfSync)
        }
        val body = reply.getJSONObject("body")
        when (reply.getString("kind")) {
            "error" -> throw ClientFailure(FailureCode.valueOf(body.getString("code")),
                body.getString("recovery"), body.opt("currentRevision") as? String).forOperation(operation)
            "reply" -> if (operation == Operation.open) session = body.getString("session")
            else -> throw ClientFailure(FailureCode.outOfSync)
        }
        return body.toString()
    }

    private fun stop(reason: ClientFailure?) {
        if (!closed.compareAndSet(false, true)) return
        val abandoned = synchronized(pending) { pending.toList() }
        waiting.getAndSet(null)?.cancel(false)
        worker.queue.clear()
        worker.execute {
            for (request in abandoned) request.completeExceptionally(reason ?: ClientFailure(FailureCode.cancelled))
            if (reason != null) terminal(reason)
        }
        deadlines.shutdownNow()
        worker.shutdown()
        transport.close()
    }

    override fun close() = stop(null)
}
