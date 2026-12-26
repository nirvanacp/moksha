package computer.nirvana.moksha.client

import android.os.Handler
import android.os.Looper
import computer.nirvana.moksha.contracts.*
import computer.nirvana.moksha.runtime.LaunchFeed
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal fun bounds(value: Bounds): JSONObject {
    if (value.start < 0 || value.end < value.start || value.end - value.start > 256)
        throw ClientFailure(FailureCode.invalidInput)
    return JSONObject().put("start", value.start).put("end", value.end)
}

internal fun <T> failed(code: FailureCode) =
    CompletableFuture<T>().apply { completeExceptionally(ClientFailure(code)) }

data class Row(val id: String, val json: String)
class Snapshot internal constructor(
    val revision: String, val start: Int, val total: Int, val complete: Boolean,
    val rows: List<Row>, internal val scope: List<String>, val ageMs: String, val cached: Boolean = false
)

/** A value from a single delivery. Strings need quoting only for text decoders. */
class ValueRow internal constructor(val id: String, val value: Any) {
    fun json(): String = if (value is String) JSONObject.quote(value) else value.toString()
}

class ValueSnapshot internal constructor(
    val revision: String, val start: Int, val total: Int, val complete: Boolean,
    val rows: List<ValueRow>, internal val scope: List<String>, val ageMs: String, val cached: Boolean = false
) {
    internal fun asStrings() = Snapshot(revision, start, total, complete,
        Collections.unmodifiableList(rows.map { Row(it.id, it.json()) }), scope, ageMs, cached)
}

/** No pending acknowledgement or refresh needs to retain the delivered objects. */
private class Delivery(val revision: String, val scope: List<String>, val ageMs: String, val count: Int)

/** Apply snapshots to a bounded state holder on the client worker. Never block for UI work. */
class FeedClient(private val transport: Transport, private val onTerminal: (ClientFailure) -> Unit) : Closeable {
    private val live = ConcurrentHashMap<String, Watch>()
    private val stopped = AtomicBoolean()
    val frames = FrameClient.parsed(transport, ::receive) { fault ->
        if (stopped.compareAndSet(false, true)) {
            live.values.forEach { it.finish(fault) }
            onTerminal(fault)
        }
    }

    private fun receive(frame: JSONObject) {
        val watch = live[frame.getString("stream")] ?: return
        if (frame.getString("lifetime") != watch.lifetime) return
        val body = frame.getJSONObject("body")
        when (frame.getString("operation")) {
            "feed" -> watch.accept(body)
            "status" -> watch.finish(ClientFailure(FailureCode.valueOf(body.getString("code")),
                body.getString("recovery"), body.opt("currentRevision") as? String))
        }
    }

    fun observe(query: Query, range: Bounds, apply: (Snapshot) -> Unit,
                error: (ClientFailure) -> Unit): CompletableFuture<Watch> =
        observeValues(query, range, { apply(it.asStrings()) }, error)

    internal fun observeValues(query: Query, range: Bounds, apply: (ValueSnapshot) -> Unit,
                               error: (ClientFailure) -> Unit): CompletableFuture<Watch> {
        val result = CompletableFuture<Watch>()
        val input = try {
            val source = JSONObject().put("context", query.context).put("feed", query.feed)
                .put("arguments", JSONObject(query.arguments)).put("ownerScope", query.ownerScope)
                .put("projection", JSONArray(query.projection)).put("cache", query.cache)
            JSONObject().put("query", source).put("range", bounds(range)).toString()
        } catch (_: Exception) { return failed(FailureCode.invalidInput) }
        val launch = if (range.start == 0 && range.end > 0 && query.cache in setOf("public", "private"))
            transport.launchRequest(query.context, query.cache == "private")
            else null
        // Register on the worker before the next event can run, even for an immediate reply.
        frames.exchange(Operation.observe, input, 15000) { body ->
            val ticket = JSONObject(body)
            val id = ticket.getString("subscriptionId")
            val watch = Watch(id, ticket.getString("lifetime"), query.context, apply, error)
            live[id] = watch
            if (launch != null) watch.restore(input, launch)
            if (stopped.get() || !result.complete(watch)) watch.close()
        }.whenComplete { _, failure ->
            if (failure != null) result.completeExceptionally(failure)
            else if (!result.isDone) result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
        }
        return result
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        // Complete normal disposal before retiring the transport. Otherwise
        // cancelled acknowledgements can race close and report a watch error.
        live.values.toList().forEach { it.close() }
        frames.close()
    }

    inner class Watch internal constructor(
        private val id: String, internal val lifetime: String, private val context: String,
        private val apply: (ValueSnapshot) -> Unit, private val error: (ClientFailure) -> Unit
    ) : Closeable {
        private val closed = AtomicBoolean()
        private val disposed = CompletableFuture<Unit>()
        fun onClosed(listener: Runnable) { disposed.whenComplete { _, _ -> listener.run() } }
        fun onNormalClose(listener: Runnable) { disposed.thenRun(listener) }
        private val timer = Handler(Looper.getMainLooper())
        private var rows = ArrayList<ValueRow>()
        private var scope = emptyList<String>()
        private var revision = ""
        private var start = 0
        private var total = 0
        private var sequence = 0uL
        private var committed: Delivery? = null
        private var refreshing: CompletableFuture<String>? = null
        private var watermark: ULong? = null
        @Volatile private var launch: LaunchFeed? = null
        private val detached = AtomicBoolean()
        private var preview = false
        private var initialRange: Bounds? = null
        private val moved = AtomicBoolean()

        private fun deliver(task: () -> Unit) {
            try { frames.enqueue(task) }
            catch (_: java.util.concurrent.RejectedExecutionException) {
                if (!closed.get()) finish(ClientFailure(FailureCode.overload))
            }
        }

        internal fun restore(input: String, request: computer.nirvana.moksha.runtime.LaunchRequest) {
            val owner = request.owner
            val range = JSONObject(input).getJSONObject("range")
            initialRange = Bounds(range.getInt("start"), range.getInt("end"))
            timer.post {
                if (closed.get() || detached.get()) return@post
                launch = request.bind(input, clear = {
                    deliver {
                        if (!detached.get() && (preview || owner != 0L))
                            finish(ClientFailure(if (owner == 0L) FailureCode.unavailable else FailureCode.ownerChanged))
                    }
                }, draw = { data ->
                    deliver {
                        if (closed.get() || detached.get() || moved.get() || sequence != 0uL) return@deliver
                        val batch = data.getJSONArray("rows")
                        if (batch.length() == 0) return@deliver
                        val items = (0 until batch.length()).map {
                            val row = batch.getJSONObject(it)
                            ValueRow(row.remove(LaunchFeed.ID) as String, row)
                        }
                        val now = System.currentTimeMillis()
                        if (launch?.valid() != true || now !in data.getLong("saved") until data.getLong("expires"))
                            return@deliver
                        preview = true
                        try {
                            apply(ValueSnapshot(data.getString("revision"), 0, items.size, false,
                                Collections.unmodifiableList(items), listOf("0", "0", owner.toString()),
                                (now - data.getLong("saved")).toString(), true))
                        } catch (_: Exception) { finish(ClientFailure(FailureCode.invalidInput)) }
                    }
                })
                // A feed without launch fields has no cache. Until bind returns, a live
                // batch may still need to queue a publish behind this main-thread task.
                if (launch == null) detached.set(true)
            }
        }

        private fun persist(value: ValueSnapshot) {
            preview = false
            val range = initialRange ?: return
            if (detached.get()) return
            val batch = if (value.start != 0 || value.rows.size < minOf(range.end, value.total, 32)) null
                else try {
                    JSONArray().apply {
                        for (row in value.rows.take(minOf(32, range.end)))
                            put(JSONObject(row.json()).put(LaunchFeed.ID, row.id))
                    }
                } catch (_: org.json.JSONException) { null }
            val epoch = value.scope.last().toLong()
            val publishedRevision = value.revision
            timer.post { launch?.publish(epoch, publishedRevision, batch) }
        }

        private fun detach() {
            if (detached.compareAndSet(false, true)) timer.post {
                launch?.close()
                launch = null
            }
        }

        private fun ticket() = JSONObject().put("subscriptionId", id).put("lifetime", lifetime)
        private fun requireSync(value: Boolean) {
            if (!value) throw ClientFailure(FailureCode.outOfSync)
        }

        internal fun accept(body: JSONObject) {
            if (closed.get() || stopped.get()) return
            requireSync(body.getString("subscriptionId") == id && body.getString("lifetime") == lifetime &&
                body.getString("context") == context && body.getString("kind") == "snapshot")
            val seq = body.getString("sequence").toULong()
            if (seq <= sequence) return
            sequence = seq
            val owner = listOf("generation", "turn", "ownerEpoch").map(body::getString)
            val offset = body.getInt("offset")
            if (offset == 0) {
                rows.clear()
                scope = owner
                revision = body.getString("revision")
                start = body.getInt("start")
                total = body.getInt("total")
            }
            val ids = body.getJSONArray("orderedIds")
            val values = body.getJSONObject("upserts")
            requireSync(scope == owner && revision == body.getString("revision") &&
                start >= 0 && total == body.getInt("total") && rows.size == offset &&
                start + offset == body.getInt("start") && rows.size + ids.length() <= 768 &&
                start.toLong() + offset + ids.length() <= total)
            for (i in 0 until ids.length()) {
                val key = ids.getString(i)
                rows.add(ValueRow(key, values.get(key)))
            }
            val delivery = if (body.getBoolean("truncated")) null else {
                val snapshot = ValueSnapshot(revision, start, total, body.getBoolean("complete"),
                    Collections.unmodifiableList(rows), scope, body.getString("ageMs"))
                // Transfer this list once. Only offset zero may start the next batch.
                rows = ArrayList()
                try {
                    // Copy the launch rows before the consumer can mutate nested objects.
                    persist(snapshot)
                    apply(snapshot)
                } catch (_: Exception) {
                    return finish(ClientFailure(FailureCode.invalidInput))
                }
                Delivery(revision, scope, snapshot.ageMs, snapshot.rows.size)
            }
            if (closed.get() || stopped.get()) return
            val ack = ticket().put("sequence", seq.toString()).put("revision", revision)
            frames.request(Operation.acknowledge, ack.toString()).whenComplete { _, fault ->
                // Navigation or a resend retired this delivery. The watch still owns
                // the next batch, but this one cannot satisfy a pending refresh.
                if (fault is ClientFailure && fault.streamRejected && fault.code == FailureCode.outOfSync)
                    return@whenComplete
                if (fault != null) finish(fault as? ClientFailure ?: ClientFailure(FailureCode.outOfSync))
                else if (delivery != null) commit(delivery)
            }
        }

        @Synchronized private fun commit(value: Delivery) {
            if (closed.get()) return
            transport.batch(value.ageMs != "0", value.count)
            val old = committed
            committed = value
            if (old != null && old.scope != value.scope)
                refreshing?.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
            checkRefresh()
        }

        private fun checkRefresh() {
            val mark = watermark ?: return
            val value = committed ?: return
            if (value.revision.toULong() > mark) refreshing?.complete(value.revision)
        }

        @Synchronized fun refresh(): CompletableFuture<String> {
            if (closed.get()) return failed(FailureCode.contextReplaced)
            if (refreshing != null) return failed(FailureCode.conflict)
            if (committed == null) return failed(FailureCode.outOfSync)
            val future = CompletableFuture<String>()
            refreshing = future
            watermark = null
            val deadline = Runnable { future.completeExceptionally(ClientFailure(FailureCode.deadline)) }
            timer.postDelayed(deadline, 15000)
            future.whenComplete { _, _ ->
                timer.removeCallbacks(deadline)
                synchronized(this) { if (refreshing === future) refreshing = null }
            }
            frames.request(Operation.refresh, ticket().toString()).whenComplete { reply, fault ->
                synchronized(this) {
                    if (refreshing === future) {
                        if (fault != null) future.completeExceptionally(fault)
                        else {
                            watermark = JSONObject(reply).getString("revision").toULong()
                            checkRefresh()
                        }
                    }
                }
            }
            return future
        }

        fun setVisibleRange(range: Bounds): CompletableFuture<String> {
            if (closed.get()) return failed(FailureCode.contextReplaced)
            val body = try { ticket().put("range", bounds(range)) }
                catch (_: ClientFailure) { return failed(FailureCode.invalidInput) }
            if (range != initialRange) moved.set(true)
            return frames.request(Operation.setVisibleRange, body.toString())
        }

        internal fun finish(reason: ClientFailure?) {
            if (!closed.compareAndSet(false, true)) return
            detach()
            live.remove(id, this)
            synchronized(this) {
                refreshing?.completeExceptionally(reason ?: ClientFailure(FailureCode.cancelled))
                committed = null
            }
            if (!stopped.get() && !frames.isClosed) frames.request(Operation.unsubscribe, ticket().toString())
            if (reason == null) disposed.complete(Unit)
            else {
                disposed.completeExceptionally(reason)
                try { error(reason) } catch (_: Exception) { /* Isolate observer failures. */ }
            }
        }

        override fun close() = finish(null)
    }
}
