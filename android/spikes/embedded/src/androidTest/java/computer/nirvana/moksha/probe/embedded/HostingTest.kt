package computer.nirvana.moksha.probe.embedded

import android.content.Intent
import android.view.View
import android.view.MotionEvent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

class HostingTest {
    @Test fun loadsAndUpdatesBehindOpaqueNativeScreen() {
        runPage(false)
    }

    @Test fun exercisesLocalJourneyFixtures() {
        runPage(true)
    }

    @Test fun revealResumeAndRecreate() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            val state = CompletableFuture<String>()
            val painted = CompletableFuture<Unit>()
            scenario.onActivity {
                assertFalse(it.layer.page.isFocusable)
                it.layer.reveal(true)
                assertTrue(it.layer.page.isFocusable)
                assertEquals(View.GONE, it.layer.root.getChildAt(1).visibility)
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity {
                it.layer.reveal(false)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    it.layer.page.importantForAccessibility)
                it.layer.page.evaluateJavascript(
                    "button.style.cssText='position:fixed;inset:0;width:100%;height:100%';" +
                        "setTimeout(() => { append(); document.title='Resumed' }, 80)", null)
                it.layer.page.postVisualStateCallback(2, object : android.webkit.WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) { painted.complete(Unit) }
                })
            }
            painted.get(10, TimeUnit.SECONDS)
            tapCenter(scenario)
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (!state.isDone && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity {
                    it.layer.page.evaluateJavascript(
                        "list.childElementCount === 60 ? writes : null"
                    ) { value -> if (value != "null") state.complete(value) }
                }
                SystemClock.sleep(50)
            }
            assertEquals("1", state.get(1, TimeUnit.SECONDS))
            scenario.recreate()
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
        }
    }

    private fun tapCenter(activity: ActivityScenario<ProbeActivity>) {
        val point = IntArray(2)
        activity.onActivity {
            val page = it.layer.page
            page.getLocationOnScreen(point)
            point[0] += page.width / 2
            point[1] += page.height / 2
        }
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                point[0].toFloat(), point[1].toFloat(), 0)
            try { InstrumentationRegistry.getInstrumentation().sendPointerSync(event) }
            finally { event.recycle() }
        }
    }

    private fun runPage(journeys: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launch = Intent(context, ProbeActivity::class.java).putExtra("journeys", journeys)
        ActivityScenario.launch<ProbeActivity>(launch).use { activity ->
            lateinit var outcome: CompletableFuture<Boolean>
            lateinit var picker: CompletableFuture<Unit>
            activity.onActivity {
                outcome = it.result
                picker = it.pickerReady
            }
            if (journeys) {
                picker.get(10, TimeUnit.SECONDS)
                tapCenter(activity)
            }
            assertTrue(outcome.get(30, TimeUnit.SECONDS))
        }
    }
}
