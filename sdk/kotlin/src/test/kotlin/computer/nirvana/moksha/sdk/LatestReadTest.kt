package computer.nirvana.moksha.sdk

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class LatestReadTest {
    @Test fun inputAgeIncludesCleanupButNeverStartsAReadEarly() {
        val clock = TestTimeSource()
        val first = PendingRead(1, "one", clock.markNow())
        clock += 55.milliseconds
        assertEquals(95L, first.remaining(150))
        val second = PendingRead(2, "two", clock.markNow())
        clock += 101.milliseconds
        assertEquals(0L, first.remaining(150))
        assertEquals(49L, second.remaining(150))
        clock += 50.milliseconds
        assertEquals(0L, second.remaining(150))
    }

    @Test fun repeatedInputDuringCleanupPublishesOnlyTheFinalResult() = runBlocking<Unit> {
        val running = CompletableDeferred<Unit>()
        val cleaning = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val starts = mutableListOf<String>()
        val responses = mutableListOf<String>()
        var cleaned = false
        withTimeout(5_000) {
            flow {
                emit("a")
                running.await()
                emit("ab")
                cleaning.await()
                emit("abc")
                emit("abcd")
                release.complete(Unit)
            }.reconcileLatest(0, { true }, { query, current ->
                starts.add(query)
                if (query == "a") {
                    try { running.complete(Unit); awaitCancellation() }
                    finally {
                        withContext(NonCancellable) {
                            cleaning.complete(Unit)
                            release.await()
                            assertFalse(current())
                            cleaned = true
                        }
                    }
                }
                assertTrue(cleaned)
                query
            }, { _, problem -> throw problem }, { _, result -> responses.add(result) })
        }
        assertEquals(listOf("a", "abcd"), starts)
        assertEquals(listOf("abcd"), responses)
    }

    @Test fun parentCancellationIsNotAnEditorFailure() = runBlocking<Unit> {
        val running = CompletableDeferred<Unit>()
        val job = launch {
            flow { emit("a") }.reconcileLatest<String, Unit>(0, { true }, { _, _ ->
                running.complete(Unit)
                awaitCancellation()
            }, { _, _ -> fail("Cancelled read failed") }, { _, _ -> fail("Cancelled read published") })
        }
        withTimeout(5_000) { running.await() }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }
}
