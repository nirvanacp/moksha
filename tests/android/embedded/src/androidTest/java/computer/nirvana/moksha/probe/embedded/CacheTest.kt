package computer.nirvana.moksha.probe.embedded

import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.LaunchCache
import computer.nirvana.moksha.runtime.LaunchQuery
import computer.nirvana.moksha.runtime.OwnerGate
import computer.nirvana.moksha.runtime.LaunchWorker
import java.security.KeyStore
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = UUID.randomUUID().toString()
    private val origin = "https://example.org"
    private var wall = 1_800_000_000_000L
    private var tick = 10_000L
    private val hour = 3_600_000L
    private var clears = 0
    private val gate = OwnerGate("p", "main", origin, "account") { clears++ }
    private val query = LaunchQuery("feed", "1", true, setOf("title"))
    private val rows = JSONArray().apply {
        repeat(40) { put(JSONObject().put("title", "Item $it").put("draft", "omit")) }
    }
    private fun cache() = LaunchCache(context, app, gate, { wall }, { tick }, 1)
    private fun advance(hours: Int) {
        wall += hours * hour
        tick += hours * hour
    }
    private fun proof(name: String): OwnerGate.Proof {
        gate.document("p", "main", "$origin/", 1, 1)
        return checkNotNull(gate.observed(checkNotNull(gate.begin()), "account", name))
    }

    @Test fun bindingOwnershipAndDisposal() {
        val public = LaunchQuery("public", "1", false, setOf("title"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val owner = proof("a")
            var removed = 0
            var released = 0
            LaunchWorker(context, app, gate).use { worker ->
                assertNull(worker.bind(public, owner, {}, {}))
                assertNull(worker.bind(query, null, {}, {}))
                val privateBinding = checkNotNull(worker.bind(query, owner, { removed++ }, { fail() }) { released++ })
                val open = checkNotNull(worker.bind(public, null, { removed++ }, { fail() }) { released++ })
                assertTrue(privateBinding.publish("1", rows, null))
                assertTrue(open.publish("1", rows, null))
                worker.recheckClock()
                assertFalse(gate.accepts(owner))
                worker.purgePrivate()
                assertEquals(1, removed)
                assertEquals(1, released)
                assertFalse(privateBinding.publish("2", rows, null))
                assertTrue(open.publish("2", rows, null))
                assertNull(worker.bind(query, owner, {}, {}))
                repeat(40) { checkNotNull(worker.bind(public, null, {}, { fail() })).close() }
            }
            assertEquals(2, removed)
            assertEquals(2, released)
        }
    }

    @Test fun visibleExpiry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val owner = proof("a")
        LaunchCache(context, app, gate).use { assertTrue(it.save(query, owner, "1", rows, null)) }
        val drawn = java.util.concurrent.CompletableFuture<Long>()
        lateinit var worker: LaunchWorker
        lateinit var binding: LaunchWorker.Binding
        var cleared = 0
        instrumentation.runOnMainSync {
            worker = LaunchWorker(context, app, gate)
            binding = checkNotNull(worker.bind(query, owner, { cleared++ },
                { drawn.complete(it.getLong("expires")) }))
        }
        try {
            val deadline = drawn.get(10, java.util.concurrent.TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                binding.recheck(deadline - hour)
                assertEquals(0, cleared)
                binding.recheck(deadline)
                assertEquals(1, cleared)
                assertTrue(gate.accepts(owner))
            }
        } finally {
            instrumentation.runOnMainSync { worker.close() }
        }
    }

    @Test fun lateReadsLoseToLiveAndRevocation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val public = LaunchQuery("public", "1", false, setOf("title"))
        val owner = proof("a")
        LaunchCache(context, app, gate).use {
            assertTrue(it.save(public, null, "1", rows, null))
            assertTrue(it.save(query, owner, "2", rows, null))
        }
        val done = java.util.concurrent.CompletableFuture<Boolean>()
        val unexpected = java.util.concurrent.atomic.AtomicInteger()
        lateinit var worker: LaunchWorker
        instrumentation.runOnMainSync {
            worker = LaunchWorker(context, app, gate)
            val privateSlot = worker.Slot(query)
            val live = worker.Slot(public)
            val disposed = worker.Slot(public)
            check(privateSlot.restore(owner) { unexpected.incrementAndGet() })
            check(live.restore(null) { unexpected.incrementAndGet() })
            check(disposed.restore(null) { unexpected.incrementAndGet() })
            disposed.close()
            gate.invalidate()
            check(live.publish(null, "3", rows, null))
            check(worker.Slot(public).restore(null) { done.complete(it.getString("revision") == "3") })
        }
        try {
            assertTrue(done.get(15, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0, unexpected.get())
        } finally {
            instrumentation.runOnMainSync { worker.close() }
        }
    }

    @Test fun evictionAndProfileIsolation() {
        val first = LaunchQuery("0", "1", false, setOf("title"))
        val large = JSONArray().apply {
            repeat(4) { put(JSONObject().put("title", "x".repeat(64_000))) }
        }
        cache().use { disk ->
            repeat(32) { index ->
                val key = LaunchQuery(index.toString(), "1", false, setOf("title"))
                assertTrue(disk.save(key, null, "1", large, null))
            }
            assertNotNull(disk.read(first, null))
            val newest = LaunchQuery("32", "1", false, setOf("title"))
            assertTrue(disk.save(newest, null, "1", large, null))
            assertNull(disk.read(LaunchQuery("1", "1", false, setOf("title")), null))
            assertNotNull(disk.read(first, null))
            assertNotNull(disk.read(newest, null))
        }
        val other = OwnerGate("other", "main", origin, "account") {}
        LaunchCache(context, app, other, { wall }, { tick }, 1).use {
            assertNull(it.read(first, null))
        }
        LaunchCache(context, app, gate, { wall }, { tick }, 2).use {
            assertNull(it.read(first, null))
        }
    }

    @Test fun damagedCacheAndByteLimit() {
        val owner = proof("a")
        val large = JSONArray().apply {
            repeat(10) { put(JSONObject().put("title", "x".repeat(60_000))) }
        }
        cache().use { disk ->
            assertTrue(disk.save(query, owner, "8", large, null))
            val result = checkNotNull(disk.read(query, owner))
            assertEquals(4, result.getJSONArray("rows").length())
            assertTrue(result.getBoolean("truncated"))
            val file = context.noBackupFilesDir.listFiles()!!.single { it.name == disk.fileName }
            android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, 0).use { db ->
                db.execSQL("UPDATE snapshots SET payload=zeroblob(length(payload))")
            }
            assertNull(disk.read(query, owner))
        }
    }

    @Test fun privateProofAndExpiry() {
        assertNull(gate.begin())
        gate.document("p", "main", "https://example.org.other/", 1, 1)
        assertNull(gate.begin())
        val first = proof("a")
        val stale = checkNotNull(gate.begin())
        cache().use { assertTrue(it.save(query, first, "3", rows, "row")) }
        gate.invalidate()
        assertEquals(1, clears)
        assertNull(gate.observed(stale, "account", "a"))
        cache().use { disk ->
            assertNull(disk.read(query, null))
            assertNull(disk.read(query, first))
            advance(71)
            val current = proof("a")
            val cached = checkNotNull(disk.read(query, current))
            assertTrue(cached.getBoolean("truncated"))
            assertEquals(32, cached.getJSONArray("rows").length())
            assertFalse(cached.getJSONArray("rows").getJSONObject(0).has("draft"))
            assertEquals("row", cached.getString("anchor"))
            advance(1)
            assertNull(disk.read(query, current))
            assertTrue(disk.save(query, current, "4", rows, null))
            val other = proof("b")
            assertFalse(gate.accepts(current))
            assertNull(disk.read(query, other))
            assertFalse(disk.save(query, current, "5", rows, null))
            assertTrue(disk.save(query, other, "6", rows, null))
            disk.revoke()
            assertNull(disk.read(query, other))
        }
    }

    @Test fun publicExpiryClockAndKeyLoss() {
        val public = LaunchQuery("public", "1", false, setOf("title"))
        cache().use { disk ->
            assertTrue(disk.save(public, null, "1", rows, null))
            advance(23)
            assertNotNull(disk.read(public, null))
            advance(1)
            assertNull(disk.read(public, null))
            assertTrue(disk.save(public, null, "2", rows, null))
            wall--
            assertNull(disk.read(public, null))
            assertTrue(disk.save(public, null, "3", rows, null))
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.deleteEntry(disk.alias)
            assertNull(disk.read(public, null))
            assertTrue(disk.save(public, null, "4", rows, null))
            assertNotNull(disk.read(public, null))
        }
    }
}
