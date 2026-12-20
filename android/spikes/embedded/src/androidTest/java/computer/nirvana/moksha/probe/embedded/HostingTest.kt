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
                it.layer.page.evaluateJavascript("writes", state::complete)
            }
            assertEquals("1", state.get(10, TimeUnit.SECONDS))
            scenario.recreate()
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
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
            assertTrue(outcome.get(30, TimeUnit.SECONDS))
        }
    }
}
