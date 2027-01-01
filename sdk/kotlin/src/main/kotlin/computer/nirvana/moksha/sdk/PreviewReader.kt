package computer.nirvana.moksha.sdk

import android.widget.FrameLayout
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * A spare, read-only lazy context. Its manifest URL must be safe to visit without input.
 * Give it a dedicated empty container behind the foreground. One instance per context.
 * Call on Main and cancel the read as soon as eligibility changes. An unavailable slot is a cache miss, never work to queue.
 */
class PreviewReader(
    private val session: Session,
    private val host: FrameLayout,
    private val query: Query
) {
    enum class Stage { MOUNTED, VERIFIED, NAVIGATED, OBSERVING, RECEIVED, RELEASED }

    private class PageLost : CancellationException()
    private var busy = false
    private var mounted = false

    init {
        require(query.ownerScope == "account" && query.cache == "private")
    }

    /** Return only a fresh, complete answer for the same proven account.
     * Check the caller's generation again after decode and before displaying rows. */
    suspend fun read(
        owner: String, limit: Int, timeoutMs: Long, path: String? = null,
        stage: (Stage) -> Unit = {}, current: () -> Boolean
    ): List<Item<JSONObject>>? = withContext(Dispatchers.Main.immediate) {
        require(limit > 0 && timeoutMs > 0)
        if (busy || session.closed || owner.isBlank() || !current()) return@withContext null
        busy = true
        val context = query.context
        fun wanted() = !session.closed && current()
        try {
            withTimeoutOrNull(timeoutMs) {
                if (mounted) return@withTimeoutOrNull null
                // The provider rolls back a partial mount. Only retire a mount we own.
                val attempt = coroutineContext.job
                try {
                    session.mountPreview(context, host) { attempt.cancel(PageLost()) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: RuntimeException) {
                    return@withTimeoutOrNull null
                }
                mounted = true
                ensureActive()
                stage(Stage.MOUNTED)
                var wait = 100L
                while (wanted() && !session.verifyAccount(context)) {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(500L)
                }
                if (!wanted() || session.accountScope(context) != owner) return@withTimeoutOrNull null
                stage(Stage.VERIFIED)
                if (path != null) {
                    if (!wanted() || !session.openPath(context, path)) return@withTimeoutOrNull null
                    if (!wanted() || session.accountScope(context) != owner) return@withTimeoutOrNull null
                    stage(Stage.NAVIGATED)
                }
                if (!wanted()) return@withTimeoutOrNull null
                session.observeObjects(query, Bounds(0, limit)).use { sub ->
                    stage(Stage.OBSERVING)
                    val answer = sub.states.first {
                        it is FeedState.Closed || it is FeedState.Failed ||
                            it is FeedState.Rows && !it.cached && it.complete
                    } as? FeedState.Rows ?: return@use null
                    stage(Stage.RECEIVED)
                    if (answer.items.isEmpty() || answer.items.size != answer.total ||
                        !wanted() || session.accountScope(context) != owner || !wanted()) null
                    else answer.items
                }
            }
        } catch (_: PageLost) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: ClientFailure) {
            null
        } finally {
            try {
                if (mounted) withContext(NonCancellable) {
                    try {
                        if (session.closed || session.unmount(context)) {
                            mounted = false
                            host.removeAllViews()
                            stage(Stage.RELEASED)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: RuntimeException) {
                        // Keep the slot reserved until retirement succeeds or the session ends.
                    }
                }
            } finally { busy = false }
        }
    }
}
