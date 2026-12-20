package computer.nirvana.moksha.probe.embedded

import android.content.Intent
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

    private fun runPage(journeys: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launch = Intent(context, ProbeActivity::class.java).putExtra("journeys", journeys)
        ActivityScenario.launch<ProbeActivity>(launch).use { activity ->
            lateinit var outcome: CompletableFuture<Boolean>
            activity.onActivity { outcome = it.result }
            assertTrue(outcome.get(30, TimeUnit.SECONDS))
        }
    }
}
