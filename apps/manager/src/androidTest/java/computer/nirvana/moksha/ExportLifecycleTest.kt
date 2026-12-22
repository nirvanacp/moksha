package computer.nirvana.moksha

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportLifecycleTest {
    @Test fun saveCancelShareAndRetire() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val exports = File(context.cacheDir, "shared-exports").apply { mkdirs() }
        val source = File.createTempFile("transfer", ".txt", context.cacheDir)
        val destination = File.createTempFile("destination", ".txt", exports)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", destination)
        val action = JSONObject().put("path", source.absolutePath).put("mime", "text/plain").put("remainingMs", 60000)
        val events = LinkedBlockingQueue<JSONObject>()
        val cancelled = Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
        // Hold chooser intents inside the test. All output stays in the disposable Dev cache.
        val picker = runner.addMonitor(IntentFilter(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("text/plain")
        }, cancelled, true)
        val chooser = runner.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), null, true)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var files: GeneratedFiles
                scenario.onActivity { activity ->
                    files = GeneratedFiles(activity) { events.add(requireNotNull(it)) }
                    // A fresh host sweeps abandoned exports during startup.
                    exports.mkdirs()
                    destination.writeText("previous")
                    source.writeText("example")
                    files.deliver(action, 1)
                    assertTrue(files.result(47001, Activity.RESULT_CANCELED, null))
                    assertFalse(files.result(47001, Activity.RESULT_OK, Intent().setData(uri)))
                    assertFalse(events.remove().getJSONObject("result").getBoolean("saved"))
                    files.deliver(action, 2)
                    assertTrue(files.result(47002, Activity.RESULT_OK, Intent().setData(uri)))
                }
                val saved = requireNotNull(events.poll(5, TimeUnit.SECONDS))
                assertTrue(saved.getJSONObject("result").getBoolean("saved"))
                assertEquals("example", destination.readText())
                scenario.onActivity {
                    files.deliver(action, 3)
                    files.clear()
                    assertFalse(files.result(47003, Activity.RESULT_OK, Intent().setData(uri)))
                    assertTrue(events.isEmpty())
                    files.deliver(action.put("share", true), 4)
                    assertTrue(events.remove().getJSONObject("result").getBoolean("opened"))
                    val copy = exports.walkTopDown().single { it.name == source.name }
                    assertEquals("example", copy.readText())
                    files.clear()
                    assertFalse(copy.exists())
                    assertEquals(3, picker.hits)
                    assertEquals(1, chooser.hits)
                }
            }
        } finally {
            runner.removeMonitor(picker)
            runner.removeMonitor(chooser)
            source.delete()
            destination.delete()
        }
    }
}
