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

    @Test fun debugRecovery() {
        val owner = "interruption"
        val run = DebugRuns.start(app, owner, DebugEngine.WEBVIEW)
        try {
            run.close()
            DebugRuns.preview(app, owner).await()
            val dir = File(DebugRuns.monitorDirectory(app, owner), run.id)
            val file = File(dir, "events-0.jsonl")
            file.writeText(file.readLines().first() + "\n" + "{\"url\":\"partial-canary")
            DebugRuns.submit { DebugRuns.recover(dir, app) }.await()
            DebugRuns.submit { DebugRuns.recover(dir, app) }.await()
            val report = DebugRuns.preview(app, owner).await()
            assertTrue(report.interrupted)
            assertEquals(2, report.lines)
            assertFalse(file.readText().contains("partial-canary"))
            file.writeText(file.readLines().first() + "\n")
            assertTrue(file.renameTo(File(dir, "events-1.jsonl")))
            DebugRuns.submit { DebugRuns.recover(dir, app) }.await()
            assertTrue(file.isFile)
            assertEquals(2, DebugRuns.preview(app, owner).await().lines)
            assertNull(DebugRuns.current(owner))
        } finally { DebugRuns.delete(app, owner).await() }
    }

    @Test fun debugEmptyAndFailed() {
        val owner = "failed"
        val run = DebugRuns.start(app, owner, DebugEngine.NATIVE)
        try {
            run.close()
            DebugRuns.preview(app, owner).await()
            val base = DebugRuns.monitorDirectory(app, owner)
            val empty = File(base, DebugSchema.id()).apply { mkdirs() }
            File(empty, "events-0.jsonl").createNewFile()
            assertEquals(run.id, DebugRuns.preview(app, owner).await().id)
            DebugRuns.submit { DebugRuns.recover(empty, app) }.await()
            assertFalse(empty.exists())
            val dir = File(base, run.id)
            val file = File(dir, "events-0.jsonl")
            file.writeText(file.readLines().first() + "\n")
            DebugRuns.submit { DebugRuns.recover(dir, app, 18) }.await()
            val report = DebugRuns.preview(app, owner).await()
            assertEquals(18, report.dropped)
            assertTrue(report.timeline.last().contains("FAILED"))
        } finally { DebugRuns.delete(app, owner).await() }
    }

    @Test fun debugEvictionOrder() {
        val owners = (1..5).map { "cap-$it" }
        try {
            val oldest = DebugRuns.start(app, owners.first(), DebugEngine.NATIVE)
            oldest.close()
            DebugRuns.preview(app, owners.first()).await()
            val old = File(DebugRuns.monitorDirectory(app, owners.first()), oldest.id)
            old.setLastModified(System.currentTimeMillis() - 60000)
            val next = DebugRuns.start(app, owners[1], DebugEngine.NATIVE)
            next.close()
            DebugRuns.preview(app, owners[1]).await()
            // Sparse fixture fills the remainder of one 8 MiB reservation.
            val dir = File(DebugRuns.monitorDirectory(app, owners[1]), next.id)
            val files = (0..3).map { File(dir, "events-$it.jsonl") }
            for (file in files) java.io.RandomAccessFile(file, "rw").use { it.setLength(DebugRuns.SEGMENT) }
            owners.drop(2).forEach { DebugRuns.start(app, it, DebugEngine.WEBVIEW) }
            DebugRuns.submit { Unit }.await()
            assertFalse(old.exists())
            assertTrue(dir.exists())
            assertTrue(owners.drop(2).all { DebugRuns.current(it) != null })
        } finally { owners.forEach { DebugRuns.delete(app, it).await() } }
    }

    @Test fun debugPressure() {
        val owner = "pressure"
        val run = DebugRuns.start(app, owner, DebugEngine.WEBVIEW)
        val gate = java.util.concurrent.CountDownLatch(1)
        try {
            DebugRuns.submit { gate.await(15, TimeUnit.SECONDS) }
            repeat(1100) { run.event(DebugLayer.UI, DebugStage.INPUT) }
            gate.countDown()
            run.close()
            val report = DebugRuns.preview(app, owner).await()
            assertEquals(76, report.dropped)
            val dir = File(DebugRuns.monitorDirectory(app, owner), run.id)
            DebugRuns.submit {
                DebugRuns.Journal(dir, File(dir, "events-0.jsonl").length()).use { journal ->
                    repeat(72000) {
                        journal.append(run.line(DebugLayer.CLIENT, DebugStage.BATCH)
                            .put("duration", 100).put("bytes", 200).put("count", 70))
                    }
                    journal.append(run.line(DebugLayer.SYSTEM, DebugStage.STOP))
                }
            }.await()
            assertEquals(4, dir.listFiles()!!.size)
            assertTrue(dir.listFiles()!!.all { it.length() <= DebugRuns.SEGMENT })
            val rotated = DebugRuns.preview(app, owner).await()
            assertEquals(4, rotated.files.size)
            val uri = DebugRuns.archive(app, owner, rotated).await()
            val output = requireNotNull(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir"))
            app.contentResolver.openInputStream(uri)!!.use { input ->
                File(output, "rotated-run.zip").outputStream().use { input.copyTo(it) }
            }
        } finally {
            gate.countDown()
            DebugRuns.delete(app, owner).await()
        }
    }

    @Test fun debugReplay() {
        val owner = "synthetic"
        fun replay(): Long {
            val start = System.nanoTime()
            repeat(400) { DebugRuns.current(owner)?.event(DebugLayer.CLIENT, DebugStage.INPUT) }
            return System.nanoTime() - start
        }
        replay()
        val off = replay()
        val run = DebugRuns.start(app, owner, DebugEngine.NATIVE)
        try {
            val on = replay()
            val op = run.operation()
            run.event(DebugLayer.CLIENT, DebugStage.REQUEST, op)
            run.event(DebugLayer.TRANSPORT, DebugStage.REQUEST, op)
            run.event(DebugLayer.RENDERER, DebugStage.UNCERTAIN, op, duration = 130)
            run.close()
            val report = DebugRuns.preview(app, owner).await()
            assertEquals(405, report.lines)
            val uri = DebugRuns.archive(app, owner, report).await()
            val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            if (output != null) {
                app.contentResolver.openInputStream(uri)!!.use { input ->
                    File(output, "synthetic-run.zip").outputStream().use { input.copyTo(it) }
                }
            }
            android.util.Log.i("MokshaReplay", "events=400 offNs=$off onNs=$on")
        } finally { DebugRuns.delete(app, owner).await() }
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
