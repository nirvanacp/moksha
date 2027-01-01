package computer.nirvana.moksha.sdk

import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Query
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Read complete, immutable pages named by a single feed revision. Share a reader
 * across lists in one context. The caller owns proof and revision invalidation.
 * Cancel the collecting job on proof or revision loss. The current predicate
 * guards dispatch and publication, but cannot wake a blocked browser call.
 * Decode must be pure. Apply site-specific merges only after the whole read succeeds.
 */
class BatchReader(private val session: Session, private val parallelism: Int,
                  private val rows: Int, private val timeoutMs: Long) {
    init { require(parallelism > 0 && rows > 0 && timeoutMs > 0) }
    private val pages = OrderedPages(parallelism)

    /** Null means superseded. Incomplete pages, closed watches and timeouts fail the read. */
    suspend fun <T : Any> read(
        queries: Sequence<Query>, current: () -> Boolean,
        decode: (List<Item<JSONObject>>) -> T
    ): List<T>? = coroutineScope {
        pages.read(queries, current) { query ->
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
            if (current()) withContext(Dispatchers.Default) { decode(items) } else null
        }
    }
}
