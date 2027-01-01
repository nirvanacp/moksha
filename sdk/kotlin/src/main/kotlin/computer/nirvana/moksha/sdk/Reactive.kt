package computer.nirvana.moksha.sdk

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Quiet time starts at input, including any time the previous read spends cleaning up. */
internal class PendingRead<Q>(
    val stamp: Long,
    val query: Q,
    private val entered: TimeMark = TimeSource.Monotonic.markNow()
) {
    fun remaining(quietMs: Long): Long =
        (quietMs - entered.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L)
}

/**
 * Keep at most one running and one pending read. Input never joins a cancelled
 * browser call. A newer request replaces the pending value even during cleanup.
 * Include changing eligibility in the input flow. A false wanted() discards work,
 * it cannot restart a request by itself. A failed read reports only to its current
 * request. Parent cancellation is always propagated.
 * Use only for disposable reads. Keep writes in the session receipt journal.
 */
suspend fun <Q, R> Flow<Q>.reconcileLatest(
    quietMs: Long,
    wanted: (Q) -> Boolean,
    read: suspend (Q, current: () -> Boolean) -> R,
    failed: (Q, Exception) -> Unit,
    publish: (Q, R) -> Unit
) = coroutineScope {
    require(quietMs >= 0)
    val changes = Channel<PendingRead<Q>>(Channel.CONFLATED)
    val revision = AtomicLong()
    val producer = launch {
        try {
            collect { query -> changes.send(PendingRead(revision.incrementAndGet(), query)) }
        } finally { changes.close() }
    }
    try {
        var active: Job? = null
        for (pending in changes) {
            active?.cancelAndJoin()
            val query = pending.query
            fun current() = revision.get() == pending.stamp && wanted(query)
            if (!current()) continue
            active = launch {
                delay(pending.remaining(quietMs))
                ensureActive()
                if (!current()) return@launch
                val result = try {
                    read(query, ::current)
                } catch (failure: Exception) {
                    // A nested deadline or a cancelled dependency can fail while
                    // this request is still active. Only propagate our own cancellation.
                    ensureActive()
                    if (current()) failed(query, failure)
                    return@launch
                }
                ensureActive()
                if (current()) publish(query, result)
            }
        }
        active?.join()
    } finally {
        producer.cancel()
        changes.cancel()
    }
}

/**
 * A table belongs to one authorized account lifetime. Use immutable values. merge
 * decides which fields a sparse or older observation can replace. Clear on owner loss.
 * Read and edit on the owning UI dispatcher. Old observers receive null at clear and never see a new owner.
 */
class EntityTable<K : Any, V : Any>(private val merge: (V?, V) -> V) {
    private var generation = 0L
    private val records = HashMap<K, MutableStateFlow<V?>>()
    fun values(): Sequence<V> = records.values.asSequence().mapNotNull { it.value }
    operator fun get(id: K): V? = records[id]?.value
    fun put(id: K, value: V): V {
        val cell = records.getOrPut(id) { MutableStateFlow(null) }
        val next = merge(cell.value, value)
        cell.value = next
        return cell.value!!
    }
    fun <T> observe(id: K, select: (V?) -> T): Flow<T> {
        val owner = generation
        return flow<V?> {
            // A remembered flow can be recollected after retain dropped its idle cell.
            if (generation != owner) emit(null)
            else emitAll(records.getOrPut(id) { MutableStateFlow(null) })
        }.map(select).distinctUntilChanged()
    }

    /** Drop unreferenced data without disconnecting collectors still watching a row. */
    fun retain(ids: Set<K>) {
        records.entries.removeAll { (id, cell) ->
            id !in ids && cell.subscriptionCount.value == 0
        }
    }

    fun clear() {
        generation++
        val previous = records.values.toList()
        records.clear()
        previous.forEach { it.value = null }
    }
}
