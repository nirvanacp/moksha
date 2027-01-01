package computer.nirvana.moksha.sdk

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class OrderedPagesTest {
    @Test fun slowFirstPageDoesNotBlockTheNextFreeWorker() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val thirdStarted = CompletableDeferred<Unit>()
        val read = async {
            OrderedPages(2).read(sequenceOf(1, 2, 3), { true }) {
                when (it) {
                    1 -> release.await()
                    3 -> thirdStarted.complete(Unit)
                }
                it * 100
            }
        }
        withTimeout(5_000) { thirdStarted.await() }
        assertFalse(read.isCompleted)
        release.complete(Unit)
        assertEquals(listOf(100, 200, 300), read.await())
    }

    @Test fun concurrentListsShareOneBoundAndKeepTheirOwnOrder() = runBlocking<Unit> {
        val pool = OrderedPages(3)
        val busy = AtomicInteger()
        val peak = AtomicInteger()
        val full = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val reads = (0..3).map { list ->
            async(Dispatchers.Default) {
                pool.read((0 until 60).asSequence(), { true }) {
                    val count = busy.incrementAndGet()
                    peak.updateAndGet { old -> maxOf(count, old) }
                    if (count == 3) full.complete(Unit)
                    try {
                        resume.await()
                        yield()
                        list to it
                    } finally { busy.decrementAndGet() }
                }
            }
        }
        withTimeout(5_000) { full.await() }
        resume.complete(Unit)
        reads.forEachIndexed { list, result ->
            assertEquals((0 until 60).map { list to it }, result.await())
        }
        assertEquals(3, peak.get())
        assertEquals(0, busy.get())
    }

    @Test fun losingProofCancelsTheOtherPageAndReleasesBothPermits() = runBlocking<Unit> {
        val pool = OrderedPages(2)
        var current = true
        var closed = false
        val first = CompletableDeferred<Unit>()
        val result = withTimeout(5_000) {
            pool.read(sequenceOf(0, 1, 2), { current }) {
                when (it) {
                    0 -> try { first.complete(Unit); awaitCancellation() } finally { closed = true }
                    1 -> { first.await(); current = false; it }
                    else -> error("Superseded work started")
                }
            }
        }
        assertNull(result)
        assertTrue(closed)
        assertEquals(listOf(8, 9), pool.read(sequenceOf(8, 9), { true }) { it })
    }

    @Test fun cancelledReaderDoesNotEnumerateOrOpenRemainingPages() = runBlocking<Unit> {
        val pool = OrderedPages(2)
        var enumerated = 0
        var open = 0
        val source = generateSequence { ++enumerated }
        val started = CompletableDeferred<Unit>()
        val job = async {
            pool.read<Int, Int>(source, { true }) {
                if (++open == 2) started.complete(Unit)
                try { awaitCancellation() } finally { open-- }
            }
        }
        withTimeout(5_000) { started.await() }
        assertEquals(2, enumerated)
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(0, open)
        assertEquals(2, enumerated)
    }

    @Test fun pageFailureStopsSiblingsAndCannotPublishAPartialList() = runBlocking<Unit> {
        val first = CompletableDeferred<Unit>()
        var closed = false
        val pool = OrderedPages(2)
        val failure = IllegalStateException("Page rejected")
        val result = runCatching {
            withTimeout(5_000) {
                pool.read<Int, Int>(sequenceOf(1, 2, 3), { true }) {
                    if (it == 1) try {
                        first.complete(Unit)
                        awaitCancellation()
                    } finally { closed = true }
                    first.await()
                    throw failure
                }
            }
        }
        assertTrue(closed)
        assertEquals(failure.message, result.exceptionOrNull()?.message)
        assertEquals(listOf(1), pool.read(sequenceOf(1), { true }) { it })
    }

    @Test fun emptySingleAndQueuedReadsCheckTheirOwnProof() = runBlocking<Unit> {
        val pool = OrderedPages(1)
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            pool.read(sequenceOf(1), { true }) { ready.complete(Unit); release.await(); it }
        }
        ready.await()
        var current = true
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            pool.read<Int, Int>(sequenceOf(1), { current }) { error("Stale query ran") }
        }
        current = false
        release.complete(Unit)
        assertEquals(listOf(1), first.await())
        assertNull(queued.await())
        assertNull(pool.read(emptySequence<Int>(), { false }) { it })
        assertEquals(emptyList<Int>(), pool.read(emptySequence<Int>(), { true }) { it })
        assertNull(pool.read<Int, Int>(sequenceOf(1, 2), { true }) { null })
    }

    @Test fun losingProofWhileAWatchFailsDropsOnlyTheStaleError() = runBlocking<Unit> {
        val pool = OrderedPages(2)
        for (count in 1..2) {
            var current = true
            val pages = pool.read<Int, Int>((1..count).asSequence(), { current }) {
                current = false
                error("The old document closed")
            }
            assertNull(pages)
        }
        val error = runCatching {
            pool.read<Int, Int>(sequenceOf(1), { true }) { error("Current error") }
        }.exceptionOrNull()
        assertEquals("Current error", error?.message)
    }

    @Test fun stalledPrefixBoundsSpeculationAndLeavesAPermitForAnInteractiveList() = runBlocking<Unit> {
        val pool = OrderedPages(2)
        val release = CompletableDeferred<Unit>()
        val full = CompletableDeferred<Unit>()
        val began = mutableListOf<Int>()
        val history = async {
            pool.read((1..100).asSequence(), { true }) {
                began.add(it)
                if (it == 1) release.await()
                if (it == 4) full.complete(Unit)
                it
            }
        }
        withTimeout(5_000) {
            full.await()
            val foreground = pool.read(sequenceOf(200), { true }) { it }
            assertEquals(listOf(200), foreground)
            assertEquals(listOf(1, 2, 3, 4), began)
            release.complete(Unit)
            assertEquals((1..100).toList(), history.await())
        }
    }
}
