package computer.nirvana.moksha.service

import android.content.*
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.ipc.Wire
import computer.nirvana.moksha.ipc.Wire.Action
import java.util.concurrent.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoundTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val connected = CompletableFuture<IBinder>()
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { connected.complete(binder) }
        override fun onServiceDisconnected(name: ComponentName) = Unit
    }
    private val replies = LinkedBlockingQueue<Wire.Frame>()
    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            require(code == Wire.RESULT)
            val (owner, frame) = Wire.decode(data)
            require(owner == connected.get())
            return replies.offer(frame)
        }
    }

    @Test fun registeredRenderer() {
        val owner = Installation.resolve(context.packageManager, android.os.Process.myUid())
        val hash = digest(context.assets.open("moksha.json").use { it.readBytes() })
        val grant = Grant(owner, "a".repeat(32), hash)
        val grants = Grants(context)
        assertTrue(context.bindService(Intent(context, RendererService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val binder = connected.get(5, TimeUnit.SECONDS)
            var seq = 0L
            var generation = ""
            fun call(action: Action, body: String): Wire.Frame {
                val request = Wire.Frame(action, ++seq, SystemClock.elapsedRealtime() + 5000, generation, body = body)
                Wire.send(binder, Wire.CALL, request, callback)
                return checkNotNull(replies.poll(5, TimeUnit.SECONDS)).also { assertEquals(seq, it.sequence) }
            }
            val hello = Wire.hello(grant.nonce, hash)
            for (bad in listOf("0|x|x", hello.replaceFirst("1|1|", "2|3|"),
                hello.replaceFirst("1|1|", "0|0|"), hello.replace("browser", "other")))
                assertEquals(Wire.Status.incompatible, call(Action.HELLO, bad).status)
            assertEquals("permissionDenied", call(Action.HELLO, hello).status.name)
            assertTrue(grants.approve(grant))
            val helloReply = call(Action.HELLO, hello.replaceFirst("1|1|", "1|3|").replace("close", "close,future"))
            assertTrue(Wire.compatible(helloReply.body))
            assertFalse(helloReply.body.contains("future"))
            assertTrue(Wire.compatible(helloReply.body.replace(Wire.MAX_PACKET.toString(), "65536")))
            val small = checkNotNull(Wire.negotiate(hello.replace(Wire.MAX_PACKET.toString(), Wire.MIN_PACKET.toString())))
            assertEquals(Wire.MIN_PACKET, small.limit)
            assertTrue(Wire.compatible(small.reply))
            assertNull(Wire.negotiate(hello.replace(Wire.MAX_PACKET.toString(), "1024")))
            val mixed = "a".repeat(16385) + "界".repeat(16383)
            val split = Wire.packets(Wire.Frame(Action.REQUEST, 1, 500, body = mixed), small.limit)
            assertEquals(2, split.size)
            assertTrue(split.all { it.body.toByteArray().size <= 33 * 1024 })
            assertEquals(mixed, split.joinToString("") { it.body })
            assertEquals(5, Action.CLOSE.code)
            assertEquals(4, Wire.Status.deadline.code)
            generation = helloReply.generation
            assertTrue(generation.isNotEmpty())
            assertEquals("ready", call(Action.OPEN, "primary").body)
            val request = """{"contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
                "body":{"appletId":"main","contracts":[1],"lifetime":"view","features":[]}}"""
            assertTrue(JSONObject(call(Action.REQUEST, request).body).getJSONObject("body").getString("session").isNotEmpty())
            Wire.send(binder, Wire.CALL, Wire.Frame(Action.REQUEST, ++seq, SystemClock.elapsedRealtime() - 1,
                generation, body = request.padEnd(63000)), callback)
            assertEquals(Wire.Status.deadline, replies.poll(5, TimeUnit.SECONDS)?.status)
            assertEquals(Wire.Status.ok, call(Action.BROWSER, """{"kind":"currentRoute"}""").status)
            val stale = """{"contract":1,"id":"2","kind":"request","operation":"back","timeoutMs":1000,
                "session":"old","body":{}}"""
            assertEquals("contextReplaced", JSONObject(call(Action.REQUEST, stale).body).getString("transportError"))
            assertEquals(Wire.Status.ok, call(Action.BROWSER, """{"kind":"currentRoute"}""").status)
            // Model either half being dropped by the Binder admission cap.
            for (part in listOf(1, 2)) {
                val packet = Wire.Frame(Action.REQUEST, ++seq,
                    SystemClock.elapsedRealtime() + 5000, generation, body = "partial", part = part)
                val parcel = Parcel.obtain()
                try {
                    Wire.encode(parcel, packet, callback)
                    assertTrue(binder.transact(Wire.CALL, parcel, null, IBinder.FLAG_ONEWAY))
                } finally { parcel.recycle() }
                assertEquals(Wire.Status.ok, call(Action.BROWSER, """{"kind":"currentRoute"}""").status)
            }
            val old = generation
            generation = "wrong"
            assertEquals(Wire.Status.contextReplaced, call(Action.REQUEST, request).status)
            generation = ""
            generation = call(Action.HELLO, hello).generation
            assertNotEquals(old, generation)
            assertEquals("ready", call(Action.OPEN, "primary").body)
            assertTrue(grants.revoke(owner.name))
            val revoked = checkNotNull(replies.poll(5, TimeUnit.SECONDS))
            assertEquals(Action.CLOSE, revoked.action)
            assertEquals("permissionDenied", revoked.status.name)
            assertEquals("contextReplaced", call(Action.REQUEST, request).status.name)
        } finally {
            grants.revoke(owner.name)
            context.unbindService(connection)
        }
    }
}
