package computer.nirvana.moksha.probe.embedded

import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

class HostingTest {
    @Test fun loadsAndUpdatesBehindOpaqueNativeScreen() {
        ActivityScenario.launch(ProbeActivity::class.java).use { activity ->
            lateinit var outcome: CompletableFuture<Boolean>
            activity.onActivity { outcome = it.result }
            assertTrue(outcome.get(30, TimeUnit.SECONDS))
        }
    }
}
