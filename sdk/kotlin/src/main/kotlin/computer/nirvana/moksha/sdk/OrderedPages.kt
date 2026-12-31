package computer.nirvana.moksha.sdk

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Each free worker takes the next page. Keep only the cursor and result slots
 * under the lock. Neither the browser wait nor a decoder holds it.
 */
internal class OrderedPages(private val parallelism: Int) {
    private val permits = Semaphore(parallelism)
    private class Superseded : CancellationException()

    suspend fun <Q, R : Any> read(
        queries: Sequence<Q>,
        current: () -> Boolean,
        load: suspend (Q) -> R?
    ): List<R>? {
        currentCoroutineContext().ensureActive()
        if (!current()) return null
        val input = queries.iterator()
        if (!input.hasNext()) return emptyList()
        val first = input.next()
        suspend fun fetch(query: Q): R = permits.withPermit {
            if (!current()) throw Superseded()
            load(query) ?: throw Superseded()
        }
        return try {
            // Appending one page is common. Avoid a worker and its queue for that case.
            if (!input.hasNext()) {
                val result = fetch(first)
                currentCoroutineContext().ensureActive()
                if (current()) listOf(result) else null
            } else coroutineScope {
                val result = ArrayList<R?>()
                result.add(null)
                fun next(): Pair<Int, Q>? = synchronized(result) {
                    if (!input.hasNext()) return@synchronized null
                    val index = result.size
                    result.add(null)
                    index to input.next()
                }
                val workers = ArrayList<Deferred<Unit>>()
                while (workers.size < parallelism) {
                    val initial = if (workers.isEmpty()) 0 to first else next() ?: break
                    workers.add(async {
                        var work = initial
                        while (true) {
                            ensureActive()
                            val value = fetch(work.second)
                            if (!current()) throw Superseded()
                            synchronized(result) { result[work.first] = value }
                            work = next() ?: break
                        }
                    })
                }
                workers.awaitAll()
                ensureActive()
                if (current()) result.requireNoNulls() else null
            }
        } catch (_: Superseded) {
            // The scope has cancelled and joined the other workers at this point.
            currentCoroutineContext().ensureActive()
            null
        }
    }
}
