package computer.nirvana.moksha.sdk

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

/**
 * Keep at most one running and one pending read. Input never joins a cancelled
 * browser call. A newer request replaces the pending value even during cleanup.
 * Use only for disposable reads. Keep writes in the session receipt journal.
 */
suspend fun <Q, R> Flow<Q>.reconcileLatest(
    quietMs: Long,
    wanted: (Q) -> Boolean,
    read: suspend (Q, current: () -> Boolean) -> R,
    publish: (Q, R) -> Unit
) = coroutineScope {
    require(quietMs >= 0)
    val changes = Channel<Pair<Long, Q>>(Channel.CONFLATED)
    val revision = AtomicLong()
    val producer = launch {
        try {
            collect { query -> changes.send(revision.incrementAndGet() to query) }
        } finally { changes.close() }
    }
    try {
        var active: Job? = null
        for ((stamp, query) in changes) {
            active?.cancelAndJoin()
            fun current() = revision.get() == stamp && wanted(query)
            if (!current()) continue
            active = launch {
                delay(quietMs)
                if (!current()) return@launch
                val result = read(query, ::current)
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
    private val records = HashMap<K, MutableStateFlow<V?>>()
    fun values(): Sequence<V> = records.values.asSequence().mapNotNull { it.value }
    operator fun get(id: K): V? = records[id]?.value
    fun put(id: K, value: V): V {
        val cell = records.getOrPut(id) { MutableStateFlow(null) }
        val next = merge(cell.value, value)
        cell.value = next
        return cell.value!!
    }
    fun <T> observe(id: K, select: (V?) -> T): Flow<T> =
        records.getOrPut(id) { MutableStateFlow(null) }.map(select).distinctUntilChanged()

    fun clear() {
        records.values.forEach { it.value = null }
        records.clear()
    }
}
