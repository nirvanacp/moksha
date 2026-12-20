package computer.nirvana.moksha.probe.embedded

import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class DebugTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private fun <T> java.util.concurrent.CompletableFuture<T>.await() = get(30, TimeUnit.SECONDS)

    @Test fun debugPrivacyAndExpiry() {
        val canary = "private.invalid/session-canary"
        val run = DebugRuns.start(app, canary, DebugEngine.WEBVIEW)
        val other = DebugRuns.start(app, "second", DebugEngine.NATIVE)
        try {
            val op = run.operation()
            run.event(DebugLayer.CLIENT, DebugStage.REQUEST, op)
            run.event(DebugLayer.RUNTIME, DebugStage.REPLY, op, duration = 12)
            val forbidden = listOf("url", "query", "dom", "screenshot", "cookie", "form", "header",
                "content", "message", "path", "token", "identity", "exception", "account", "website")
            for (field in forbidden + listOf("stage", "layer", "count", "code", "run")) {
                val line = run.line(DebugLayer.UI, DebugStage.INPUT).put(field, canary)
                assertThrows(IllegalArgumentException::class.java) { DebugSchema.checked(line, run.id) }
            }
            other.event(DebugLayer.SYSTEM, DebugStage.ERROR)
            run.close()
            assertNull(DebugRuns.current(canary))
            val report = DebugRuns.preview(app, canary).await()
            assertEquals(4, report.lines)
            assertTrue(report.timeline.isEmpty())
            assertFalse(report.interrupted)
            val uri = DebugRuns.archive(app, canary, report).await()
            val raw = File(app.noBackupFilesDir, "diagnostics").walkTopDown()
                .single { it.parentFile?.name == run.id && it.isFile }
            val lines = raw.readLines()
            assertFalse(raw.readText().contains(canary))
            ZipInputStream(app.contentResolver.openInputStream(uri)!!).use { zip ->
                assertEquals("events-0.jsonl", zip.nextEntry.name)
                val exported = zip.bufferedReader().lineSequence().toList()
                assertEquals(lines, exported)
                assertTrue(exported.all { JSONObject(it).getString("run") == run.id })
                assertNull(zip.nextEntry)
            }
            raw.appendText(JSONObject(lines.first()).put("url", canary).toString() + "\n")
            assertThrows(java.util.concurrent.ExecutionException::class.java) {
                DebugRuns.archive(app, canary, report).await()
            }
            val copy = File(DebugRuns.shares(app), uri.lastPathSegment!!)
            assertTrue(copy.setLastModified(System.currentTimeMillis() - DebugRuns.SHARE_MS - 1000))
            assertThrows(java.io.FileNotFoundException::class.java) { app.contentResolver.openInputStream(uri) }
            assertTrue(raw.parentFile!!.setLastModified(System.currentTimeMillis() - DebugRuns.KEEP_MS - 1))
            assertThrows(java.util.concurrent.ExecutionException::class.java) { DebugRuns.preview(app, canary).await() }
            assertFalse(raw.exists())
            assertFalse(copy.exists())
            assertSame(other, DebugRuns.current("second"))
        } finally {
            DebugRuns.delete(app, canary).await()
            DebugRuns.delete(app, "second").await()
        }
    }

    @Test fun debugConsent() {
        val owner = app.packageName
        androidx.test.core.app.ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var choices: List<DebugControls.Choice>
            val prompt = DebugControls.Prompt { _, _, options -> choices = options }
            try {
                scenario.onActivity { activity ->
                    DebugControls.install(activity)
                    DebugControls.menu(activity, owner, prompt) { DebugRuns.start(app, owner, DebugEngine.WEBVIEW) }
                    assertNull(DebugRuns.current(owner))
                    choices.first().perform()
                    assertNotNull(DebugRuns.current(owner))
                    DebugControls.menu(activity, owner, prompt) { fail() }
                    assertEquals("Stop", choices.first().title)
                    choices.first().perform()
                    assertNull(DebugRuns.current(owner))
                }
                assertTrue(DebugRuns.preview(app, owner).await().lines >= 2)
            } finally { DebugRuns.delete(app, owner).await() }
        }
    }

    @Test fun debugStopAndDelete() {
        val owner = "disposable"
        val run = DebugRuns.start(app, owner, DebugEngine.NATIVE)
        try {
            assertSame(run, DebugRuns.start(app, owner, DebugEngine.NATIVE))
            run.timeout.run()
            run.event(DebugLayer.UI, DebugStage.INPUT)
            val report = DebugRuns.preview(app, owner).await()
            assertEquals(2, report.lines)
            assertTrue(report.timeline.single().contains("TIMEOUT"))
            val uri = DebugRuns.archive(app, owner, report).await()
            DebugRuns.delete(app, owner).await()
            assertFalse(DebugRuns.exists(owner))
            assertThrows(java.io.FileNotFoundException::class.java) { app.contentResolver.openInputStream(uri) }
        } finally { DebugRuns.delete(app, owner).await() }
    }
}
