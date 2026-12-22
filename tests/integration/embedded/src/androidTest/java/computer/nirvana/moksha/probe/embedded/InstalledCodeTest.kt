package computer.nirvana.moksha.probe.embedded

import android.app.usage.StorageStatsManager
import android.os.Process
import android.os.storage.StorageManager
import android.util.Log
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

class InstalledCodeTest {
    @SdkSuppress(minSdkVersion = 29)
    @Test fun measurePairs() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val stats = instrumentation.targetContext.getSystemService(StorageStatsManager::class.java)
        val automation = instrumentation.uiAutomation
        automation.adoptShellPermissionIdentity("android.permission.PACKAGE_USAGE_STATS")
        try {
            fun bytes(id: String): Long = stats.queryStatsForPackage(
                StorageManager.UUID_DEFAULT, id, Process.myUserHandle()
            ).appBytes.also { check(it > 0) }
            val provider = bytes("computer.nirvana.moksha.runtime.dev")
            var standalone = 0L
            var lite = provider
            for (i in 1..10) {
                val base = "app.moksha.measure.sample$i"
                standalone += bytes("$base.dev")
                lite += bytes("$base.lite.dev")
                if (i in listOf(1, 2, 5, 10)) {
                    Log.i("MokshaInstalled", "clients=$i standalone=$standalone lite=$lite service=$provider")
                }
            }
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }
}
