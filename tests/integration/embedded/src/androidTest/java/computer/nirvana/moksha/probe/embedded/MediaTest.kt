package computer.nirvana.moksha.probe.embedded

import androidx.test.core.app.ActivityScenario
import computer.nirvana.moksha.runtime.FileFailure
import computer.nirvana.moksha.runtime.FileGrant
import computer.nirvana.moksha.runtime.WindowFiles
import computer.nirvana.moksha.contracts.FailureCode
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.MediaQueue
import computer.nirvana.moksha.runtime.MediaQueue.Image
import computer.nirvana.moksha.runtime.MediaQueue.Priority
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class MediaTest {
    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private fun image(): ByteArray {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    @Test fun grantsExpireAndStayInWindow() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val file = java.io.File(context.cacheDir, "test-images/test.png")
            file.parentFile!!.mkdirs()
            file.writeBytes(image())
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fixture", file)
            lateinit var first: WindowFiles
            lateinit var second: WindowFiles
            lateinit var short: WindowFiles
            lateinit var grant: FileGrant
            lateinit var expired: FileGrant
            val allowed = setOf("media", "files")
            scenario.onActivity {
                first = WindowFiles(it, allowed)
                second = WindowFiles(it, allowed)
                short = WindowFiles(it, allowed, 25)
                assertThrows(FileFailure::class.java) { first.grant(listOf(android.net.Uri.fromFile(file))) }
                grant = first.grant(listOf(uri, uri)).single()
                expired = short.grant(listOf(uri)).single()
            }
            fun denied(owner: WindowFiles, item: FileGrant, code: FailureCode = FailureCode.permissionDenied) {
                val error = assertThrows(java.util.concurrent.ExecutionException::class.java) {
                    owner.preview(item, 64, 32).get(5, TimeUnit.SECONDS)
                }
                assertEquals(code, (error.cause as FileFailure).code)
            }
            try {
                denied(second, grant)
                val bitmap = first.preview(grant, 64, 32).get(5, TimeUnit.SECONDS)
                assertTrue(bitmap.width in 64..128)
                // Queue the hold after the request and before the cached callback.
                lateinit var held: java.util.concurrent.CompletableFuture<Bitmap>
                main {
                    held = first.preview(grant, 64, 32)
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        first.hold("one")
                        first.hold("two")
                    }
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                main { first.trim(); first.resume("one") }
                denied(first, grant)
                assertFalse(held.isDone)
                main { first.resume("two") }
                val resumed = held.get(5, TimeUnit.SECONDS)
                assertNotSame(bitmap, resumed)
                assertTrue(resumed.width in 64..128)
                assertTrue(first.release(grant).get(5, TimeUnit.SECONDS))
                denied(first, grant)
                android.os.SystemClock.sleep(30)
                denied(short, expired)
                scenario.onActivity {
                    grant = first.grant(listOf(uri)).single()
                    first.clear()
                }
                denied(first, grant)
                scenario.onActivity { first.close() }
                denied(first, grant, FailureCode.contextReplaced)
            } finally {
                main { first.close(); second.close(); short.close() }
                file.delete()
            }
        }
    }

    @Test fun stalledProvidersReleaseDecoders() {
        val bytes = image()
        val blocked = CountDownLatch(4)
        val release = CountDownLatch(1)
        val timeouts = CountDownLatch(4)
        val delivered = CountDownLatch(1)
        val queue = MediaQueue({ true }, 500) { id, _, _ ->
            if (id != "ready") {
                blocked.countDown()
                while (release.count > 0) {
                    try { release.await() } catch (_: InterruptedException) { /* ignore cancellation */ }
                }
            }
            bytes
        }
        try {
            main {
                repeat(4) { i ->
                    queue.request(Image("blocked$i", 64, 32), Priority.BACKGROUND) {
                        if (it == null) timeouts.countDown()
                    }
                }
            }
            assertTrue(blocked.await(3, TimeUnit.SECONDS))
            assertTrue(timeouts.await(3, TimeUnit.SECONDS))
            val rejected = CountDownLatch(1)
            main {
                queue.request(Image("offscreen", 64, 32), Priority.NEARBY) {
                    if (it == null) rejected.countDown()
                }
            }
            assertTrue(rejected.await(3, TimeUnit.SECONDS))
            main {
                queue.request(Image("ready", 64, 32), Priority.VISIBLE) {
                    if (it != null) delivered.countDown()
                }
            }
            assertTrue(delivered.await(3, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            main { queue.close() }
        }
    }

    @Test fun sharedDecodeAndRevocation() {
        val bytes = image()
        val calls = AtomicInteger()
        val key = Image("asset", 64, 32)
        var current = true
        val queue = MediaQueue({ current }) { _, _, _ ->
            check(Looper.myLooper() != Looper.getMainLooper())
            calls.incrementAndGet()
            bytes
        }
        val ready = CountDownLatch(1)
        val late = AtomicInteger()
        try {
            main {
                val first = queue.request(key, Priority.NEARBY) { late.incrementAndGet() }
                val second = queue.request(key, Priority.VISIBLE) {
                    if (it != null && it.width in 64..128 && it.height in 32..64) ready.countDown()
                }
                assertNotEquals(first, second)
                queue.release(checkNotNull(first))
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            main {
                assertNotNull(queue.request(key, Priority.VISIBLE) { late.incrementAndGet() })
                current = false
                assertNull(queue.request(key, Priority.VISIBLE) { late.incrementAndGet() })
            }
            main { queue.trim() }
            assertEquals(1, calls.get())
            assertEquals(0, late.get())
        } finally { main { queue.close() } }
    }

    @Test fun trimCancelsHiddenWork() {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val released = CountDownLatch(56)
        val queue = MediaQueue({ true }) { _, _, cancelled ->
            started.countDown()
            while (!cancelled.get()) Thread.sleep(5)
            stopped.countDown()
            null
        }
        val key = Image("hidden", 80, 80)
        try {
            main {
                repeat(56) {
                    assertNotNull(queue.request(key, Priority.NEARBY) {
                        if (it == null) released.countDown()
                    })
                }
                assertNull(queue.request(key, Priority.NEARBY) {})
                val foreground = queue.request(key, Priority.VISIBLE) {}
                queue.release(checkNotNull(foreground))
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            main { queue.trim() }
            assertTrue(stopped.await(5, TimeUnit.SECONDS))
            assertTrue(released.await(5, TimeUnit.SECONDS))
        } finally { main { queue.close() } }
    }

    @Test fun saturatedQueueMakesProgress() {
        val bytes = image()
        val entered = CountDownLatch(2)
        val start = CountDownLatch(1)
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val queue = MediaQueue({ true }) { key, _, _ ->
            order.add(key)
            entered.countDown()
            check(start.await(10, TimeUnit.SECONDS))
            bytes
        }
        val done = CountDownLatch(25)
        val rejected = AtomicInteger()
        try {
            main {
                repeat(24) { i ->
                    val priority = if (i < 12) Priority.BACKGROUND else Priority.VISIBLE
                    assertNotNull(queue.request(Image("asset$i", 64, 32), priority) {
                        if (it == null) rejected.incrementAndGet()
                        done.countDown()
                    })
                }
                assertNull(queue.request(Image("overflow", 64, 32), Priority.BACKGROUND) {})
                assertNotNull(queue.request(Image("visible", 64, 32), Priority.VISIBLE) { done.countDown() })
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertEquals(1, rejected.get())
            assertTrue(order.indexOf("visible") in 2..22)
            assertTrue(order.indexOf("asset3") in 2..10)
            assertEquals(24, order.size)
        } finally {
            start.countDown()
            main { queue.close() }
        }
    }
}
