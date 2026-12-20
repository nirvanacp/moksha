package computer.nirvana.moksha.probe.embedded

import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.ActionLane
import computer.nirvana.moksha.runtime.InputLease
import computer.nirvana.moksha.runtime.OwnerGate
import computer.nirvana.moksha.runtime.ReceiptStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ReceiptTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val gate = OwnerGate("profile", "page", "https://example.org", "account") {}
    private val app = UUID.randomUUID().toString()
    private val store = ReceiptStore(runner.targetContext, app, gate)
    private val attempt = ReceiptStore.Attempt("submission", "attempt", "save", "target", "7")
    private fun proof(): OwnerGate.Proof {
        gate.document("profile", "page", "https://example.org/", 1, 1)
        return checkNotNull(gate.observed(checkNotNull(gate.begin()), "account", "synthetic"))
    }

    @Test fun serializedEffectsAndSupersededToggles() {
        val owner = proof()
        val lane = ActionLane(gate, store)
        val applied = mutableListOf<String>()
        val results = java.util.concurrent.ConcurrentHashMap<String, String>()
        val done = java.util.concurrent.CountDownLatch(3)
        val entered = CompletableFuture<(ActionLane.Observation?) -> Unit>()
        fun job(name: String, toggle: Boolean) = ActionLane.Job(
            owner, attempt.copy(attempt = name, submission = name), toggle,
            SystemClock.elapsedRealtime() + 10000, { true },
            { input, finish ->
                check(input.step(0) { applied.add(name) })
                if (name == "send") entered.complete(finish)
                else finish(ActionLane.Observation(ReceiptStore.Evidence.SITE_OUTCOME, "9", true))
            },
            { results[name] = checkNotNull(it.status); done.countDown() }
        )
        try {
            runner.runOnMainSync {
                assertTrue(lane.submit(job("send", false)))
                assertFalse(lane.submit(job("send", false)))
                assertTrue(lane.submit(job("older", true)))
                assertTrue(lane.submit(job("latest", true)))
            }
            val finish = entered.get(10, TimeUnit.SECONDS)
            runner.runOnMainSync {
                assertEquals(listOf("send"), applied)
                finish(ActionLane.Observation(ReceiptStore.Evidence.INDEPENDENT_READ, "8", true))
                finish(null)
            }
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertEquals(listOf("send", "latest"), applied)
            assertEquals(mapOf("send" to "confirmed", "older" to "cancelled", "latest" to "confirmed"), results)
        } finally { runner.runOnMainSync { lane.close() } }
    }

    @Test fun cancellationAroundDispatch() {
        val owner = proof()
        val lane = ActionLane(gate, store)
        val results = java.util.concurrent.LinkedBlockingQueue<ActionLane.Result>()
        val late = CompletableFuture<(ActionLane.Observation?) -> Unit>()
        val effects = java.util.concurrent.atomic.AtomicInteger()
        fun job(id: ReceiptStore.Attempt) = ActionLane.Job(
            owner, id, false, SystemClock.elapsedRealtime() + 10000, { true },
            { input, finish ->
                check(input.step(0) { effects.incrementAndGet() })
                late.complete(finish)
            }, { results.add(it) })
        try {
            runner.runOnMainSync {
                assertTrue(lane.submit(job(attempt)))
                assertTrue(lane.cancel(attempt))
            }
            assertEquals("cancelled", results.poll(10, TimeUnit.SECONDS)?.status)
            val after = attempt.copy(attempt = "after", submission = "after")
            runner.runOnMainSync { assertTrue(lane.submit(job(after))) }
            val finish = late.get(10, TimeUnit.SECONDS)
            runner.runOnMainSync {
                assertTrue(lane.cancel(after))
                finish(ActionLane.Observation(ReceiptStore.Evidence.SITE_OUTCOME, "9", true))
            }
            assertEquals("uncertain", results.poll(10, TimeUnit.SECONDS)?.status)
            runner.runOnMainSync { assertTrue(lane.submit(job(after))) }
            assertEquals("uncertain", results.poll(10, TimeUnit.SECONDS)?.status)
            assertEquals(1, effects.get())
        } finally { runner.runOnMainSync { lane.close() } }
    }

    @Test fun navigationAfterInput() {
        val owner = proof()
        val lane = ActionLane(gate, store)
        var current = true
        val result = CompletableFuture<ActionLane.Result>()
        val consumed = CompletableFuture<ActionLane.Result>()
        try {
            runner.runOnMainSync {
                assertTrue(lane.submit(ActionLane.Job(owner, attempt, false,
                    SystemClock.elapsedRealtime() + 10000, { current }, { input, finish ->
                        assertTrue(input.step(0) { current = false })
                        assertFalse(input.step(1) { fail("step crossed navigation") })
                        finish(ActionLane.Observation(ReceiptStore.Evidence.SITE_OUTCOME, "9", true))
                    }, { result.complete(it) })))
            }
            assertEquals("uncertain", result.get(10, TimeUnit.SECONDS).status)
            assertFalse(checkNotNull(store.grant(owner, attempt)).execute)
            runner.runOnMainSync {
                assertTrue(lane.consume(owner, attempt) { consumed.complete(it) })
            }
            assertEquals("uncertain", consumed.get(10, TimeUnit.SECONDS).status)
            assertEquals("conflict", runCatching { store.grant(owner, attempt) }.exceptionOrNull()?.message)
        } finally { runner.runOnMainSync { lane.close() } }
    }

    @Test fun interruptedInputNeverReplays() {
        val owner = proof()
        val grant = checkNotNull(store.grant(owner, attempt))
        assertTrue(grant.execute)
        assertFalse(checkNotNull(store.grant(owner, attempt)).execute)
        val deadline = SystemClock.elapsedRealtime() + 5000
        val input = InputLease(grant, owner, attempt, gate, deadline) { true }
        assertTrue(runCatching { InputLease(grant, owner, attempt, gate, deadline) { true } }.isFailure)
        var effects = 0
        runner.runOnMainSync {
            assertTrue(input.step(0) { effects++ })
            assertFalse(input.step(0) { effects++ })
            gate.invalidate()
            assertFalse(input.step(1) { effects++ })
        }
        assertEquals(1, effects)
        store.interrupted(owner, attempt, input.inputPossible)
        assertNull(store.lookup(owner, attempt))
        val verified = proof()
        val restored = ReceiptStore(runner.targetContext, app, gate)
        assertEquals("uncertain", restored.lookup(verified, attempt)?.status)
        assertFalse(checkNotNull(restored.grant(verified, attempt)).execute)
        val other = attempt.copy(submission = "new", attempt = "new")
        assertEquals("conflict", runCatching { restored.grant(verified, other) }.exceptionOrNull()?.message)
        val read = ReceiptStore.Evidence.INDEPENDENT_READ
        assertEquals("outOfSync", runCatching { restored.settle(verified, attempt, read, "7", true) }.exceptionOrNull()?.message)
        assertEquals("confirmed", restored.settle(verified, attempt, read, "8", true)?.status)
        assertEquals("confirmed", restored.consume(verified, attempt)?.status)
        assertEquals("confirmed", restored.consume(verified, attempt)?.status)
        assertEquals("conflict", runCatching { restored.consume(verified, attempt.copy(target = "other-target")) }.exceptionOrNull()?.message)
        assertEquals("conflict", runCatching { restored.grant(verified, attempt) }.exceptionOrNull()?.message)
        assertTrue(checkNotNull(restored.grant(verified, other)).execute)
    }

    @Test fun oneBrowserEffectAfterLostConfirmation() {
        val trace = runner.context.assets.open("lost-confirmation.json").bufferedReader().use {
            org.json.JSONObject(it.readText())
        }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            val painted = CompletableFuture<Unit>()
            scenario.onActivity {
                val page = it.layer.page
                page.evaluateJavascript("""
                    const control = document.createElement("button");
                    control.style.cssText = "position:fixed;inset:0;width:100%;height:100%;z-index:2";
                    control.textContent = "Counter";
                    control.dataset.count = "0";
                    control.addEventListener("click", event => {
                        if (event.isTrusted) control.dataset.count = String(Number(control.dataset.count) + 1);
                    });
                    document.body.appendChild(control);
                """) {
                    page.postVisualStateCallback(4, object : android.webkit.WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) { painted.complete(Unit) }
                    })
                }
            }
            painted.get(10, TimeUnit.SECONDS)
            val pageGate = OwnerGate("profile", "page", "https://example.invalid", "account") {}
            pageGate.document("profile", "page", "https://example.invalid/", 1, 1)
            val owner = checkNotNull(pageGate.observed(checkNotNull(pageGate.begin()), "account", "a"))
            val ledger = ReceiptStore(runner.targetContext, app, pageGate)
            val permission = checkNotNull(ledger.grant(owner, attempt))
            scenario.onActivity {
                val page = it.layer.page
                val lease = InputLease(permission, owner, attempt, pageGate, SystemClock.elapsedRealtime() + 5000) {
                    page.isAttachedToWindow && page.url == "https://example.invalid/"
                }
                val down = SystemClock.uptimeMillis()
                assertTrue(lease.step(0) {
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                            page.width / 2f, page.height / 2f, 0)
                        try { page.dispatchTouchEvent(event) } finally { event.recycle() }
                    }
                })
                assertFalse(lease.step(0) { fail("duplicate effect") })
                lease.retire()
            }
            ledger.interrupted(owner, attempt, true)
            val retry = checkNotNull(ledger.grant(owner, attempt))
            assertEquals(trace.getInt("retryEffects"), if (retry.execute) 1 else 0)
            assertEquals(trace.getInt("grants"), listOf(permission, retry).count { it.execute })
            val until = SystemClock.elapsedRealtime() + 5000
            var count = 0
            while (count == 0 && SystemClock.elapsedRealtime() < until) {
                val read = CompletableFuture<String>()
                scenario.onActivity {
                    it.layer.page.evaluateJavascript("Number(control.dataset.count)") { value -> read.complete(value) }
                }
                count = read.get(2, TimeUnit.SECONDS).toInt()
                if (count == 0) SystemClock.sleep(16)
            }
            assertEquals(trace.getInt("effects"), count)
            // A changing DOM alone does not confirm a durable write.
            val outstanding = listOfNotNull(ledger.lookup(owner, attempt))
            assertEquals(trace.getInt("unresolved"), outstanding.count { it.status == "uncertain" })
            assertEquals("uncertain", ledger.consume(owner, attempt)?.status)
            val remaining = runCatching { ledger.lookup(owner, attempt) }.getOrElse {
                if (it.message == "conflict") null else throw it
            }
            assertEquals(trace.getInt("remainingAfterReview"), listOfNotNull(remaining).size)
        }
    }

    @Test fun expiredGrantDoesNotClick() {
        val owner = proof()
        val grant = checkNotNull(store.grant(owner, attempt))
        val lease = InputLease(grant, owner, attempt, gate, 0) { true }
        runner.runOnMainSync { assertFalse(lease.step(0) { fail("unexpected input") }) }
        assertEquals("cancelled", store.interrupted(owner, attempt, lease.inputPossible)?.status)
    }
}
