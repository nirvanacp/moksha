package computer.nirvana.moksha.sdk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.ArrayDeque

/**
 * One lane per independently navigable document. A running operation owns it until
 * its finally block, including cancellation cleanup. Waiting operations can withdraw
 * without ever acquiring the browser. Bound interactive bursts so a refresh progresses.
 */
class BrowserLane {
    enum class Priority { INTERACTION, VISIBLE, PREFETCH }

    @PublishedApi internal class Waiter(val priority: Priority, val order: Long) {
        val ready = CompletableDeferred<Unit>()
    }

    val isLocked: Boolean get() = synchronized(this) { owner != null }
    private val pending = ArrayDeque<Waiter>()
    private var owner: Waiter? = null
    private var serial = 0L
    private var granted = 0L

    private fun grant() {
        if (owner != null || pending.isEmpty()) return
        val next = if (++granted % 8L == 0L) pending.first
            else pending.minWith(compareBy<Waiter> { it.priority }.thenBy { it.order })
        pending.remove(next)
        owner = next
        next.ready.complete(Unit)
    }

    @PublishedApi internal fun enqueue(priority: Priority) = synchronized(this) {
        Waiter(priority, ++serial).also { pending.addLast(it); grant() }
    }

    @PublishedApi internal fun release(ticket: Waiter) = synchronized(this) {
        if (owner === ticket) owner = null else pending.remove(ticket)
        grant()
    }

    suspend inline fun <T> withLock(priority: Priority = Priority.VISIBLE, work: () -> T): T {
        val ticket = enqueue(priority)
        try {
            ticket.ready.await()
            currentCoroutineContext().ensureActive()
            return work()
        } finally {
            release(ticket)
        }
    }
}
