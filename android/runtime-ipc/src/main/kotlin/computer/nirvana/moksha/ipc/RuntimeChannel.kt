package computer.nirvana.moksha.ipc

import android.content.*
import android.os.*
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ChannelFailure(val reason: String) : IllegalStateException(reason)

/** A window owns one connection. Only the worker touches the request queue.
 * Never retry a request across a disconnect, even if no result reached us. */
class RuntimeChannel private constructor(
    private val context: Context,
    private val target: RuntimeTarget,
    private val retired: (String) -> Unit,
) : Closeable {
    private val thread = HandlerThread("MokshaClient").apply { start() }
    private val worker = Handler(thread.looper)
    private val stopped = AtomicBoolean()
    private val count = AtomicInteger()
    private var bound = false
    @Volatile private var uid = -1
    private var remote: IBinder? = null
    private var generation = ""
    private var limit = Wire.MAX_PACKET
    private var next = 0L
    private val ready = CompletableFuture<RuntimeChannel>()
    private val receiver = Wire.Receiver()
    private data class Pending(val frame: Wire.Frame, val result: CompletableFuture<String>)
    private val queue = ArrayDeque<Pending>()
    private var busy = false
    private var finished = 0L

    private fun remove(pending: Pending) {
        worker.removeCallbacksAndMessages(pending)
        if (queue.firstOrNull() === pending) {
            busy = false
            finished = pending.frame.sequence
        }
        check(queue.remove(pending))
        count.decrementAndGet()
    }

    private fun expire(pending: Pending) {
        val sent = busy && queue.firstOrNull() === pending
        remove(pending)
        pending.result.completeExceptionally(ChannelFailure(if (sent) "uncertainExecution" else "deadline"))
        pump()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            worker.post {
                if (stopped.get()) return@post
                try {
                    if (name != target.service().component || target.verify(context.packageManager) != uid)
                        return@post stop("untrusted")
                    remote = service
                    pump()
                } catch (_: Exception) { stop("untrusted") }
            }
        }
        override fun onServiceDisconnected(name: ComponentName) = stop("disconnected")
        override fun onBindingDied(name: ComponentName) = stop("disconnected")
        override fun onNullBinding(name: ComponentName) = stop("incompatible")
    }

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != Wire.RESULT || getCallingUid() != uid || stopped.get()) return false
            val (owner, packet) = try { Wire.decode(data) } catch (_: Exception) {
                stop("incompatible")
                return false
            }
            return worker.post {
                if (stopped.get() || remote != owner) return@post
                try {
                    if (packet.action != Wire.Action.CLOSE && packet.sequence <= finished) return@post
                    val frame = receiver.accept(packet, SystemClock.elapsedRealtime()) ?: return@post
                    if (frame.action == Wire.Action.CLOSE && frame.generation == generation)
                        return@post stop(frame.status.name)
                    val pending = queue.firstOrNull() ?: return@post stop("incompatible")
                    require(busy && frame.sequence == pending.frame.sequence && frame.action == pending.frame.action)
                    if (frame.status != Wire.Status.ok) {
                        val reason = frame.status.name
                        if (frame.action == Wire.Action.HELLO || frame.action == Wire.Action.OPEN ||
                            frame.status !in setOf(Wire.Status.deadline, Wire.Status.overload)) return@post stop(reason)
                        remove(pending)
                        pending.result.completeExceptionally(ChannelFailure(reason))
                        pump()
                        return@post
                    }
                    if (frame.action == Wire.Action.HELLO) {
                        require(frame.generation.isNotEmpty())
                        require(Wire.compatible(frame.body))
                        limit = minOf(Wire.MAX_PACKET, frame.body.split('|')[1].toInt())
                        generation = frame.generation
                    } else {
                        require(frame.generation == generation)
                        if (frame.action == Wire.Action.OPEN) require(frame.body == "ready")
                    }
                    remove(pending)
                    pending.result.complete(frame.body)
                    pump()
                } catch (_: Exception) { stop("incompatible") }
            }
        }
    }

    private fun pump() {
        val service = remote ?: return
        if (busy || stopped.get()) return
        while (queue.firstOrNull()?.result?.isCancelled == true)
            remove(queue.first())
        val pending = queue.firstOrNull() ?: return
        if (SystemClock.elapsedRealtime() >= pending.frame.deadline) return expire(pending)
        busy = true
        try {
            Wire.send(service, Wire.CALL, pending.frame.copy(generation = generation), callback, limit)
        } catch (_: Exception) { stop("disconnected") }
    }

    private fun submit(action: Wire.Action, context: String, body: String, timeout: Long, invalidation: Boolean = false): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        val deadline = SystemClock.elapsedRealtime() + timeout
        if (stopped.get()) {
            result.completeExceptionally(ChannelFailure("disconnected"))
            return result
        }
        // Reserve four slots for two contexts invalidating both account and document. Preserve sequence order.
        if (count.incrementAndGet() > (if (invalidation) 36 else 32)) {
            count.decrementAndGet()
            result.completeExceptionally(ChannelFailure("overload"))
            return result
        }
        if (stopped.get() || !worker.post {
                if (stopped.get()) {
                    result.completeExceptionally(ChannelFailure("disconnected"))
                    return@post
                }
                val pending = Pending(Wire.Frame(action, ++next, deadline, context = context, body = body), result)
                queue.addLast(pending)
                worker.postAtTime({ expire(pending) }, pending,
                    SystemClock.uptimeMillis() + 1000 + (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                pump()
            }) result.completeExceptionally(ChannelFailure("disconnected"))
        return result
    }

    fun request(body: String, timeout: Long = 10000) =
        submit(Wire.Action.REQUEST, "", body, timeout.coerceIn(1, 15000))
    fun browser(context: String, body: String) = submit(Wire.Action.BROWSER, context, body, 10000)

    fun invalidate(context: String, body: String) =
        submit(Wire.Action.BROWSER, context, body, 15000, invalidation = true)

    private fun stop(reason: String) {
        if (!stopped.compareAndSet(false, true)) return
        worker.post {
            val code = if (reason in errors) reason else "disconnected"
            val service = remote
            if (service != null && generation.isNotEmpty()) runCatching {
                Wire.send(service, Wire.CALL, Wire.Frame(Wire.Action.CLOSE, ++next,
                    SystemClock.elapsedRealtime() + 2000, generation), callback)
            }
            if (bound) runCatching { context.unbindService(connection) }
            remote = null
            thread.quitSafely()
            ready.completeExceptionally(ChannelFailure(code))
            queue.forEach { it.result.completeExceptionally(ChannelFailure(code)) }
            queue.clear()
            if (code != "cancelled") retired(code)
        }
    }

    fun abort(reason: String) = stop(reason)

    override fun close() = stop("cancelled")

    companion object {
        private val errors = setOf("disconnected", "cancelled", "unavailable", "untrusted", "incompatible",
            "permissionDenied", "invalidInput", "deadline", "contextReplaced", "overload", "conflict")

        fun open(context: Context, target: RuntimeTarget, hash: String, slot: String,
                 retired: (String) -> Unit): CompletableFuture<RuntimeChannel> {
            val channel = RuntimeChannel(context.applicationContext, target, retired)
            channel.start(hash, slot)
            return channel.ready
        }
    }

    private fun start(hash: String, slot: String) {
        ready.whenComplete { _, _ -> if (ready.isCancelled) close() }
        worker.post {
            try {
                uid = target.verify(context.packageManager)
                val nonce = RuntimeTarget.nonce(context)
                bound = context.bindService(target.service(), connection, Context.BIND_AUTO_CREATE)
                if (!bound) return@post stop("unavailable")
                submit(Wire.Action.HELLO, "", Wire.hello(nonce, hash), 6000)
                    .thenCompose { submit(Wire.Action.OPEN, "", slot, 6000) }
                    .whenComplete { _, cause ->
                        if (cause != null) stop("disconnected")
                        else if (!ready.complete(this)) close()
                    }
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                stop("unavailable")
            } catch (_: SecurityException) {
                stop("untrusted")
            } catch (_: Exception) {
                stop("disconnected")
            }
        }
    }
}
