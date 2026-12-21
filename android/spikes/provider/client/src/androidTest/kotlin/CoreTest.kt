package computer.nirvana.moksha.probe.client

import computer.nirvana.moksha.runtime.RendererBridge
import android.content.*
import android.os.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class CoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val connections = LinkedBlockingQueue<Messenger>()
    private lateinit var remote: Messenger
    private val replies = LinkedBlockingQueue<Pair<Int, String>>()
    private var next = 0
    private val callback = Messenger(Handler(Looper.getMainLooper()) {
        replies.offer(it.arg1 to it.data.getString("frame").orEmpty())
    })
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            connections.offer(Messenger(binder))
        }
        override fun onServiceDisconnected(name: ComponentName) { replies.offer(-1 to "lost") }
    }

    private val control = context.packageName.endsWith(".control")
    private var handle = ""

    private fun local(op: Int, frame: String): String {
        if (frame.toByteArray().size > 65536) return "too-large"
        if (op == 1 && handle.isEmpty()) {
            handle = RendererBridge.exchange("", frame, RendererBridge.clock())
            check(handle.matches(Regex("[0-9a-f]{32}")))
            return "ready"
        }
        if (handle.isEmpty()) return "denied"
        return when (op) {
            2 -> RendererBridge.exchange(handle, frame, RendererBridge.clock())
            3 -> RendererBridge.observe(handle, "main", frame)
            4 -> {
                RendererBridge.exchange(handle, "", RendererBridge.clock())
                handle = ""
                "closed"
            }
            else -> "denied"
        }
    }

    private fun request(op: Int, frame: String, peer: Messenger? = null): String {
        check(Looper.myLooper() != Looper.getMainLooper())
        if (control) return local(op, frame)
        val message = Message.obtain().apply {
            what = op
            arg1 = ++next
            data = Bundle().apply { putString("frame", frame) }
            replyTo = this@CoreTest.callback
        }
        (peer ?: remote).send(message)
        val result = checkNotNull(replies.poll(10, TimeUnit.SECONDS))
        if (op == 6) {
            check(result.first == -1)
            return result.second
        }
        check(result.first == next)
        return result.second
    }

    private fun verifyPeer(session: String) {
        val connected = CompletableFuture<Messenger>()
        val died = CompletableFuture<Unit>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                connected.complete(Messenger(binder))
            }
            override fun onServiceDisconnected(name: ComponentName) { died.complete(Unit) }
        }
        val intent = Intent().setClassName("computer.nirvana.moksha.probe.client.dev.second",
            "computer.nirvana.moksha.probe.client.PeerProbe")
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            val second = connected.get(10, TimeUnit.SECONDS)
            check(request(1, CONFIG, second) == "ready")
            val other = JSONObject(request(2, OPEN, second)).getJSONObject("body").getString("session")
            check(other != session && request(8, "") == "2")
            fun rejected(token: String, peer: Messenger?) {
                val frame = JSONObject(OBSERVE).put("session", token).toString()
                check(JSONObject(request(2, frame, peer)).getString("transportError") == "contextReplaced")
            }
            rejected(session, second)
            rejected(other, null)
            second.send(Message.obtain().apply { what = 9 })
            died.get(10, TimeUnit.SECONDS)
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (request(8, "") != "1") {
                check(SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(30)
            }
        } finally {
            context.unbindService(connection)
        }
    }

    private fun inspect(screen: ActivityScenario<SurfaceActivity>, script: String): String {
        val result = CompletableFuture<String>()
        screen.onActivity { it.site.evaluateJavascript(script) { raw -> result.complete(raw) } }
        return result.get(5, TimeUnit.SECONDS)
    }

    @Test fun browserCoreRoundTrip() {
        val intent = Intent().setClassName("computer.nirvana.moksha.probe.service.dev",
            "computer.nirvana.moksha.probe.service.CoreProbe")
        if (context.packageName.endsWith(".untrusted")) {
            check(context.checkSelfPermission("computer.nirvana.moksha.probe.BIND") ==
                android.content.pm.PackageManager.PERMISSION_DENIED)
            try {
                if (context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                    context.unbindService(connection)
                    error("Untrusted client bound to the service")
                }
            } catch (_: SecurityException) {
                // Android enforces the signature permission before onBind.
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
                putString("stream", "\nPROBE denied\n")
            })
            return
        }
        if (!control) check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            if (!control) remote = checkNotNull(connections.poll(10, TimeUnit.SECONDS))
            check(request(3, BINDING) == "denied")
            check(request(1, CONFIG) == "ready")
            check(request(1, CONFIG) == "denied")
            val opened = JSONObject(request(2, OPEN)).getJSONObject("body")
            val route = opened.getJSONObject("route")
            check(route.getString("name") == "home")
            check(request(3, "x".repeat(65537)) == "too-large")
            val samples = mutableListOf<Long>()
            val ids = mutableSetOf<String>()
            ActivityScenario.launch(SurfaceActivity::class.java).use { screen ->
                val deadline = SystemClock.elapsedRealtime() + 10000
                while ((inspect(screen, "window.framesSeen || 0").toIntOrNull() ?: 0) < 2) {
                    check(SystemClock.elapsedRealtime() < deadline)
                    SystemClock.sleep(50)
                }
                if (context.packageName.endsWith(".first")) verifyPeer(opened.getString("session"))
                val observed = JSONObject(request(3, """{"kind":"observed","generation":1,"turn":1,"url":"https://example.invalid/"}"""))
                check(!observed.has("transportError"))
                val watch = JSONObject(OBSERVE).put("session", opened.getString("session"))
                val ticket = JSONObject(request(2, watch.toString())).getJSONObject("body")
                fun publish(revision: Int, expected: String) {
                    val text = JSONArray(inspect(screen, "[counter.textContent]")).getString(0)
                    val change = JSONObject().put("generation", 1).put("turn", 1).put("revision", revision)
                        .put("order", JSONArray().put("row")).put("upserts",
                            JSONObject().put("row", JSONObject().put("label", text)))
                    val update = JSONObject(ticket.toString()).put("kind", "publish").put("change", change)
                    val event = JSONObject(request(3, update.toString())).getJSONObject("body")
                    check(event.getJSONObject("upserts").getJSONObject("row").getString("label") == expected)
                    val ack = JSONObject(ticket.toString()).put("sequence", event.getString("sequence"))
                        .put("revision", event.getString("revision"))
                    val frame = JSONObject(OBSERVE).put("id", "ack$revision").put("operation", "acknowledge")
                        .put("session", opened.getString("session")).put("body", ack)
                    check(JSONObject(request(2, frame.toString())).getString("kind") == "reply")
                }
                publish(1, "Ready")
                inspect(screen, "counter.click()")
                publish(2, "done:1")
                check(inspect(screen, "scrollTo(0,500);scrollY").toDouble() > 0)
                repeat(100) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val raw = request(3, BINDING)
                    samples.add((SystemClock.elapsedRealtimeNanos() - start) / 1000)
                    check(ids.add(JSONObject(raw).getString("documentId")))
                }
                val measurement = JSONObject().put("clientPssKb", Debug.getPss())
                if (!control) {
                    val servicePss = request(7, "").toLong()
                    val offscreen = JSONObject(request(5, ""))
                    check(!offscreen.getBoolean("attached") && !offscreen.getBoolean("windowToken"))
                    screen.onActivity { check(it.site.isAttachedToWindow && it.site.windowToken != null && it.site.hasWindowFocus()) }
                    check(request(6, "") == "lost")
                    check(inspect(screen, "counter.textContent") == "\"done:1\"")
                    remote = checkNotNull(connections.poll(15, TimeUnit.SECONDS))
                    check(request(3, BINDING) == "denied")
                    check(request(1, CONFIG) == "ready")
                    val reopened = JSONObject(request(2, OPEN)).getJSONObject("body")
                    check(reopened.getString("session") != opened.getString("session"))
                    check(inspect(screen, "counter.textContent") == "\"done:1\"")
                    check(inspect(screen, "window.framesSeen").toInt() > 2)
                    measurement.put("detached", offscreen).put("servicePssKb", servicePss)
                }
                samples.sort()
                measurement.put("p50us", samples[49]).put("p95us", samples[94])
                InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
                    putString("stream", "\nPROBE " + measurement + "\n")
                })
            }
            check(request(4, "") == "closed")
            check(request(3, BINDING) == "denied")
        } finally {
            if (!control) context.unbindService(connection)
        }
    }

    private companion object {
        const val BINDING = """{"kind":"binding"}"""
        const val CONFIG = """{"appletId":"main","revision":"1","target":"kotlin","entry":"Main",
            "origins":["https://example.invalid"],"contexts":[
            {"id":"main","startUrl":"https://example.invalid/","lazy":true}],
            "routes":["home","edit"],"capabilities":[],"feeds":{"rows":{"context":"main"}},"commands":{},
            "services":[],"classification":"memory"}"""
        const val OBSERVE = """{"contract":1,"id":"2","kind":"request","operation":"observe","timeoutMs":1000,
            "body":{"query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
            "projection":["label"],"cache":"memory"},"range":{"start":0,"end":1}}}"""
        const val OPEN = """{"contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
            "body":{"appletId":"main","contracts":[1],"lifetime":"view","features":[]}}"""
    }
}
