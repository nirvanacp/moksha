package computer.nirvana.moksha.sdk

import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Query
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

/**
 * Read complete, immutable pages named by a single feed revision. Share a reader
 * across lists in one context. The caller owns proof and revision invalidation.
 * Decode must be pure. Apply site-specific merges only after the whole read succeeds.
 */
class BatchReader(private val session: Session, private val parallelism: Int,
                  private val rows: Int, private val timeoutMs: Long) {
    init { require(parallelism > 0 && rows > 0 && timeoutMs > 0) }
    private val slots = Semaphore(parallelism)

    /** Null means superseded. Incomplete pages, closed watches and timeouts fail the read. */
    suspend fun <T : Any> read(
        queries: Sequence<Query>, current: () -> Boolean,
        decode: (List<Item<JSONObject>>) -> T
    ): List<T>? = coroutineScope {
        val result = ArrayList<T>()
        // Iterate lazily. Never allocate one coroutine per page of a restored feed.
        for (group in queries.chunked(parallelism)) {
            if (!current()) return@coroutineScope null
            val batch = group.map { query ->
                async {
                    slots.withPermit {
                        if (!current()) return@withPermit null
                        val items = withTimeoutOrNull(timeoutMs) {
                            session.observeObjects(query, Bounds(0, rows)).use { subscription ->
                                when (val page = subscription.states.first {
                                    it is FeedState.Closed || it is FeedState.Failed ||
                                        it is FeedState.Rows && it.complete && !it.cached
                                }) {
                                    is FeedState.Failed -> throw page.failure
                                    is FeedState.Rows -> page.items.takeIf {
                                        page.start == 0 && it.size == page.total && page.total <= rows
                                    }
                                    else -> null
                                }
                            }
                        } ?: throw ClientFailure(FailureCode.unavailable)
                        if (!current()) return@withPermit null
                        withContext(Dispatchers.Default) { decode(items) }
                    }
                }
            }.awaitAll()
            for (page in batch) result.add(page ?: return@coroutineScope null)
        }
        ensureActive()
        result.takeIf { current() }
    }
}
