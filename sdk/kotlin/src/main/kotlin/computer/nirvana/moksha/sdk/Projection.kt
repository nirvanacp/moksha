package computer.nirvana.moksha.sdk

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A local transition withdraws old page demand without navigating to a placeholder.
 * A request that needs a settled layout can be superseded while waiting. The host
 * still validates identity and destination at the browser boundary.
 */
data class PageDemand<T : Any>(val target: T?, val waitForLayout: Boolean = false)

suspend fun <T : Any> Flow<PageDemand<T>>.bindPages(
    withdraw: () -> Unit,
    awaitLayout: suspend () -> Unit,
    current: (T) -> Boolean,
    request: (T) -> Unit
) {
    try {
        distinctUntilChanged().collectLatest { demand ->
            withdraw()
            val target = demand.target ?: return@collectLatest
            if (demand.waitForLayout) withTimeoutOrNull(800) { awaitLayout() }
            if (current(target)) request(target)
        }
    } finally {
        withdraw()
    }
}

/**
 * Reconcile one complete, bounded, ordered result. Decode changed records only.
 * Each returned snapshot owns its index, so a cancelled decoder cannot mutate a
 * published result. Use one window per query and discard it when its owner changes.
 */
class RowWindow<T : Any> private constructor(
    private val index: Map<String, Pair<String, T>>,
    val rows: List<T>
) {
    constructor() : this(emptyMap(), emptyList())

    fun reconcile(items: List<Item<String>>, decode: (Item<String>) -> T?): RowWindow<T> {
        val next = LinkedHashMap<String, Pair<String, T>>(items.size)
        var unchanged = index.size == items.size
        val order = index.keys.iterator()
        for (item in items) {
            if (!order.hasNext() || order.next() != item.id) unchanged = false
            val previous = index[item.id]
            if (previous != null && previous.first == item.value) next[item.id] = previous
            else {
                unchanged = false
                val value = decode(item) ?: continue
                next[item.id] = item.value to value
            }
        }
        return if (unchanged) this else RowWindow(next, next.values.map { it.second })
    }
}

/** Select and retain the active video using separate entry and exit thresholds. */
class PlaybackChoice<T : Any>(
    private val start: Float = .65f,
    private val retain: Float = .45f
) {
    init { require(start in 0f..1f && retain in 0f..start) }

    fun choose(visible: List<Pair<T, Float>>, playing: (T) -> Boolean, autoplay: Boolean): T? {
        val active = visible.firstOrNull { playing(it.first) && it.second >= retain }
        if (!autoplay) return active?.first
        val next = visible.maxByOrNull { it.second }
        return if (next != null && next.second >= start) next.first else active?.first
    }
}
