package computer.nirvana.moksha.probe.embedded

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import computer.nirvana.moksha.runtime.RendererBridge
import computer.nirvana.moksha.runtime.WebsitePort
import computer.nirvana.moksha.runtime.LaunchCache
import computer.nirvana.moksha.runtime.LaunchQuery
import computer.nirvana.moksha.runtime.LaunchWorker
import computer.nirvana.moksha.runtime.OwnerGate
import android.view.InputDevice
import android.view.MotionEvent
import computer.nirvana.moksha.runtime.ActionLane
import computer.nirvana.moksha.runtime.ReceiptStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun endpointConfig(id: String) = """{
        "appletId":"$id","revision":"1","target":"kotlin","entry":"Main",
        "origins":["https://example.org"],"contexts":[
            {"id":"$id","startUrl":"https://example.org/","lazy":true}],
        "websiteRoutes":[{"id":"root","pattern":"/","screen":"home","onError":"website"}],
        "routes":["home","edit","preview","details"],"capabilities":[],"feeds":{"rows":{"context":"$id"}},"commands":{},
        "services":[],"classification":"memory"
    }"""

class EndpointTest {
    private fun open(renderer: RendererBridge, id: String): String {
        val response = JSONObject(renderer.request("""{
            "contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
            "body":{"appletId":"$id","contracts":[1],"lifetime":"view","features":["storage"]}
        }"""))
        val ready = response.getJSONObject("body")
        assertEquals(0, ready.getJSONArray("capabilities").length())
        assertEquals(id, ready.getJSONArray("contexts").getString(0))
        return ready.getString("session")
    }

    @Test fun grantDrivesPageCommand() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val script = instr.context.assets.open("reader.js").bufferedReader().use { it.readText() }
        val origin = "https://example.invalid"
        val gate = OwnerGate("local", "main", origin, "account") {}
        val journal = ReceiptStore(instr.targetContext, java.util.UUID.randomUUID().toString(), gate)
        val lane = ActionLane(gate, journal)
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            lateinit var port: WebsitePort
            lateinit var bridge: RendererBridge
            val live = CompletableFuture<Unit>()
            val proof = CompletableFuture<OwnerGate.Proof?>()
            val results = java.util.concurrent.LinkedBlockingQueue<ActionLane.Result>()
            var dispatches = 0
            scenario.onActivity {
                bridge = RendererBridge.attach(endpointConfig("main").replace("example.org", "example.invalid"))
                val session = open(bridge, "main")
                val page = it.layer.page
                port = WebsitePort(page, bridge, "main", 1, origin, script, { live.complete(Unit) },
                    { error -> live.completeExceptionally(IllegalStateException(error)) }, gate, "local",
                    setOf("activate"), { !page.isFocusable }) { events, current ->
                    val tap = events.getJSONObject(0)
                    check(tap.getString("type") == "tap" && events.length() == 1)
                    val density = page.resources.displayMetrics.density
                    val x = tap.getDouble("x").toFloat() * density
                    val y = tap.getDouble("y").toFloat() * density
                    check(x >= 0 && y >= 0 && x < page.width && y < page.height)
                    val now = android.os.SystemClock.uptimeMillis()
                    dispatches++
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        check(current()) { "Action expired before touch delivery" }
                        val event = MotionEvent.obtain(now, now, action, x, y, 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try { page.dispatchTouchEvent(event) } finally { event.recycle() }
                    }
                }
                assertTrue(JSONObject(bridge.request("""{
                  "contract":1,"id":"2","kind":"request","operation":"observe","timeoutMs":1000,"session":"$session",
                  "body":{"query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
                  "projection":["label"],"cache":"memory"},"range":{"start":0,"end":1}}
                }""")).has("body"))
                val html = """<meta name="viewport" content="width=device-width">
                    <body data-owner="active"><main>Ready</main>
                    <button style="position:fixed;inset:0;width:100%;height:100%" data-count="0"
                    onclick="if(event.isTrusted)this.dataset.count=String(Number(this.dataset.count)+1)">Tap</button>"""
                page.loadDataWithBaseURL("$origin/", html, "text/html", "UTF-8", "$origin/")
            }
            try {
                live.get(10, TimeUnit.SECONDS)
                scenario.onActivity { port.verifyAccount { proof.complete(it) } }
                val owner = checkNotNull(proof.get(10, TimeUnit.SECONDS))
                val attempt = ReceiptStore.Attempt("submission", "attempt", "activate", "control", "1")
                scenario.onActivity {
                    val deadline = android.os.SystemClock.elapsedRealtime() + 8000
                    assertFalse(port.perform(lane, owner, attempt.copy(command = "other"), JSONObject(), false, deadline) {})
                    it.layer.reveal(true)
                    assertFalse(port.perform(lane, owner, attempt, JSONObject(), false, deadline) {})
                    it.layer.reveal(false)
                }
                repeat(2) {
                    scenario.onActivity {
                        assertTrue(port.perform(lane, owner, attempt, JSONObject(), false,
                            android.os.SystemClock.elapsedRealtime() + 8000) { results.add(it) })
                    }
                    assertEquals("uncertain", results.poll(10, TimeUnit.SECONDS)?.status)
                }
                assertEquals(1, dispatches)
                val read = CompletableFuture<String>()
                scenario.onActivity {
                    it.layer.page.evaluateJavascript("Number(document.querySelector('button').dataset.count)") { read.complete(it) }
                }
                assertEquals("1", read.get(5, TimeUnit.SECONDS))
                val verified = attempt.copy(submission = "second", attempt = "second-try", beforeRevision = "2")
                fun submit(expected: ReceiptStore.Attempt, status: String) {
                    scenario.onActivity {
                        assertTrue(port.perform(lane, owner, expected, JSONObject(), false,
                            android.os.SystemClock.elapsedRealtime() + 8000, "receipt") { results.add(it) })
                    }
                    assertEquals(status, results.poll(10, TimeUnit.SECONDS)?.status)
                }
                scenario.onActivity {
                    assertTrue(port.perform(lane, owner, verified, JSONObject(), false,
                        android.os.SystemClock.elapsedRealtime() + 8000, "receipt") { results.add(it) })
                }
                assertEquals("conflict", results.poll(10, TimeUnit.SECONDS)?.fault)
                assertEquals(1, dispatches)
                scenario.onActivity { assertTrue(lane.consume(owner, attempt) { results.add(it) }) }
                assertEquals("uncertain", results.poll(10, TimeUnit.SECONDS)?.status)
                submit(verified, "confirmed")
                submit(verified, "confirmed")
                assertEquals(2, dispatches)
                submit(verified.copy(submission = "third", attempt = "third-try"), "uncertain")
                assertEquals(3, dispatches)
            } finally {
                scenario.onActivity { lane.close(); port.close(); bridge.close() }
            }
        }
    }

    @Test fun liveAccountControlsReplay() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val script = instr.context.assets.open("reader.js").bufferedReader().use { it.readText() }
        val app = java.util.UUID.randomUUID().toString()
        val origin = "https://example.invalid"
        val query = LaunchQuery("rows", "one", true, setOf("label"))
        val gate = OwnerGate("local", "main", origin, "account") {}
        val rows = JSONArray().put(JSONObject().put("label", "Stored"))
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            lateinit var port: WebsitePort
            lateinit var bridge: RendererBridge
            val live = java.util.concurrent.LinkedBlockingQueue<String>()
            val owner = java.util.concurrent.atomic.AtomicReference("a")
            fun awaitPage() = assertEquals("Live", live.poll(10, TimeUnit.SECONDS))
            val privateEvent = CompletableFuture<JSONObject>()
            val terminal = mutableListOf<JSONObject>()
            lateinit var session: String
            fun subscribe(id: Int) = JSONObject(bridge.request("""{
                "contract":1,"id":"$id","kind":"request","operation":"observe","timeoutMs":1000,"session":"$session",
                "body":{"query":{"context":"main","feed":"secured","arguments":{},"ownerScope":"account",
                "projection":["label"],"cache":"private"},"range":{"start":0,"end":1}}
            }"""))
            fun verify(): OwnerGate.Proof? {
                val result = CompletableFuture<OwnerGate.Proof?>()
                scenario.onActivity { port.verifyAccount { result.complete(it) } }
                return result.get(10, TimeUnit.SECONDS)
            }
            fun change(name: String) {
                val changed = CompletableFuture<Unit>()
                scenario.onActivity {
                    it.layer.page.evaluateJavascript("document.body.dataset.owner='$name'") { changed.complete(Unit) }
                }
                changed.get(10, TimeUnit.SECONDS)
            }
            scenario.onActivity {
                bridge = RendererBridge.attach(endpointConfig("main").replace("example.org", "example.invalid")
                    .replace(""""feeds":{""", """"feeds":{"secured":{"context":"main","cache":"private"},"""))
                session = open(bridge, "main")
                val page = it.layer.page
                port = WebsitePort(page, bridge, "main", 1, origin, script, { event ->
                    val body = event.getJSONObject("body")
                    if (event.getString("operation") == "status") terminal.add(event)
                    else if (body.getLong("ownerEpoch") == 0L) {
                        live.offer(body.getJSONObject("upserts").getJSONObject("first").getString("label"))
                    } else privateEvent.complete(body)
                },
                    { error -> live.offer(error) }, gate, "local", hidden = { page.isShown })
                assertTrue(JSONObject(bridge.request("""{
                  "contract":1,"id":"2","kind":"request","operation":"observe","timeoutMs":1000,"session":"$session",
                  "body":{"query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
                  "projection":["label"],"cache":"memory"},"range":{"start":0,"end":1}}
                }""")).has("body"))
                assertEquals("ownerChanged", subscribe(3).getJSONObject("body").getString("code"))
                // Serve the current identity on reload, just as a site would after switching accounts.
                page.webViewClient = object : android.webkit.WebViewClient() {
                    private var generation = 1L
                    override fun onPageStarted(view: android.webkit.WebView, url: String, icon: android.graphics.Bitmap?) {
                        port.navigating(++generation)
                    }

                    override fun shouldInterceptRequest(view: android.webkit.WebView, request: android.webkit.WebResourceRequest) =
                        android.webkit.WebResourceResponse("text/html", "UTF-8",
                            "<body data-owner='${owner.get()}'><main>Live</main></body>".byteInputStream())
                }
                page.loadUrl("$origin/")
            }
            try {
                awaitPage()
                val initial = CompletableFuture<String?>()
                val late = CompletableFuture<String?>()
                scenario.onActivity { activity ->
                    port.confirmAccount { proof ->
                        activity.layer.page.evaluateJavascript("document.body.dataset.owner='b'", null)
                        initial.complete(proof?.owner)
                    }
                    port.confirmAccount { proof -> late.complete(proof?.owner) }
                }
                assertEquals("a", initial.get(10, TimeUnit.SECONDS))
                assertNull(late.get(10, TimeUnit.SECONDS))
                awaitPage()
                val first = checkNotNull(verify())
                assertEquals("a", first.owner)
                LaunchCache(instr.targetContext, app, gate).use { cache ->
                    assertTrue(cache.save(query, first, "1", rows, null))
                    val retired = CompletableFuture<OwnerGate.Proof?>()
                    scenario.onActivity {
                        port.verifyAccount { result -> retired.complete(result) }
                        port.lockAccount()
                    }
                    assertNull(retired.get(5, TimeUnit.SECONDS))
                    assertNull(cache.read(query, first))
                    val again = checkNotNull(verify())
                    assertTrue(again.epoch > first.epoch)
                    assertNotNull(cache.read(query, again))
                    val displayed = CompletableFuture<String>()
                    var cleared = 0
                    lateinit var worker: LaunchWorker
                    val binding = CompletableFuture<LaunchWorker.Binding?>()
                    scenario.onActivity {
                        worker = LaunchWorker(instr.targetContext, app, gate)
                        port.launch(worker, query, { cleared++ }, {
                            displayed.complete(it.getJSONArray("rows").getJSONObject(0).getString("label"))
                        }) { binding.complete(it) }
                    }
                    val active = checkNotNull(binding.get(10, TimeUnit.SECONDS))
                    assertEquals("Stored", displayed.get(10, TimeUnit.SECONDS))
                    scenario.onActivity { assertEquals("reply", subscribe(4).getString("kind")) }
                    val body = privateEvent.get(10, TimeUnit.SECONDS)
                    assertTrue(body.getLong("ownerEpoch") > again.epoch)
                    assertEquals("Live", body.getJSONObject("upserts").getJSONObject("first").getString("label"))
                    scenario.onActivity {
                        assertTrue(active.applyFeed(body, null))
                        assertEquals(2, port.activeWatches)
                        val ticket = JSONObject()
                        for (key in listOf("subscriptionId", "lifetime", "sequence", "revision")) {
                            ticket.put(key, body.getString(key))
                        }
                        val ack = bridge.request("""{
                            "contract":1,"id":"5","kind":"request","operation":"acknowledge",
                            "timeoutMs":1000,"session":"$session","body":$ticket
                        }""")
                        assertEquals("reply", JSONObject(ack).getString("kind"))
                        worker.recheckClock()
                        val event = terminal.single()
                        assertEquals(session, event.getString("session"))
                        assertEquals(ticket.getString("subscriptionId"), event.getString("stream"))
                        assertEquals(ticket.getString("lifetime"), event.getString("lifetime"))
                        assertEquals("ownerChanged", event.getJSONObject("body").getString("code"))
                        assertEquals(1, cleared)
                    }
                    owner.set("b")
                    change("b")
                    assertNull(verify())
                    awaitPage()
                    val other = checkNotNull(verify())
                    assertEquals("b", other.owner)
                    scenario.onActivity {
                        assertEquals(1, cleared)
                        assertFalse(active.applyFeed(body, null))
                        assertEquals(1, port.activeWatches)
                        assertEquals(1, bridge.activeSubscriptions)
                        assertFalse(active.publish("2", rows, null))
                        worker.close()
                        assertEquals(1, cleared)
                    }
                    assertFalse(gate.accepts(again))
                    assertNull(cache.read(query, other))
                    change("")
                    assertNull(verify())
                    assertFalse(gate.accepts(other))
                }
            } finally {
                scenario.onActivity { port.close(); bridge.close() }
            }
        }
    }

    @Test fun adapterPublishesDomChanges() {
        val script = InstrumentationRegistry.getInstrumentation().context.assets
            .open("reader.js").bufferedReader().use { it.readText() }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            val events = java.util.concurrent.LinkedBlockingQueue<JSONObject>()
            lateinit var port: WebsitePort
            lateinit var bridge: RendererBridge
            lateinit var session: String
            lateinit var sub: JSONObject
            val faults = java.util.concurrent.ConcurrentLinkedQueue<String>()
            var serial = 1
            fun request(op: String, body: JSONObject): JSONObject {
                val frame = JSONObject().put("kind", "request").put("operation", op)
                    .put("contract", 1).put("timeoutMs", 1000).put("id", (++serial).toString())
                    .put("session", session).put("body", body)
                return JSONObject(bridge.request(frame.toString())).getJSONObject("body")
            }
            fun next(label: String): JSONObject {
                val event = checkNotNull(events.poll(10, TimeUnit.SECONDS)) { "Reader timed out" }
                assertFalse(event.optString("failure"), event.has("failure"))
                val body = event.getJSONObject("body")
                val row = body.getJSONObject("upserts").getJSONObject("first")
                assertEquals(label, row.getString("label"))
                assertFalse(row.has("other"))
                return body
            }
            scenario.onActivity { activity ->
                bridge = RendererBridge.attach(endpointConfig("main").replace("example.org", "example.invalid")
                    .replace(""""feeds":{""", """"feeds":{"account":{"context":"main"},"""))
                session = open(bridge, "main")
                sub = request("observe", JSONObject("""{
                    "query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
                        "projection":["label"],"cache":"memory"},"range":{"start":0,"end":5}
                }"""))
                val page = activity.layer.page
                port = WebsitePort(page, bridge, "main", 1, "https://example.invalid", script,
                    { events.add(it) }, { events.add(JSONObject().put("failure", it)) },
                    publish = { context, frame ->
                        when (val code = faults.poll()) {
                            null -> bridge.report(context, frame)
                            "channel" -> throw computer.nirvana.moksha.runtime.ProviderFailure(
                                computer.nirvana.moksha.contracts.FailureCode.overload)
                            else -> JSONObject().put("transportError", code).toString()
                        }
                    })
                page.loadDataWithBaseURL("https://example.invalid/", "<main>One</main>", "text/html", "UTF-8", "https://example.invalid/")
            }
            try {
                fun counts(): JSONArray {
                    val value = CompletableFuture<String>()
                    scenario.onActivity {
                        it.layer.page.evaluateJavascript("probeCounts()") { data -> value.complete(data) }
                    }
                    return JSONArray(value.get(5, TimeUnit.SECONDS))
                }
                val missed = next("One")
                val initial = counts()
                scenario.onActivity {
                    request("setVisibleRange", JSONObject(sub.toString())
                        .put("range", JSONObject("""{"start":0,"end":4}""")))
                }
                val first = next("One")
                assertEquals(missed.getString("revision"), first.getString("revision"))
                assertTrue(first.getLong("sequence") > missed.getLong("sequence"))
                scenario.onActivity {
                    request("acknowledge", JSONObject(sub.toString())
                        .put("sequence", first.getString("sequence")).put("revision", first.getString("revision")))
                    it.layer.page.evaluateJavascript("document.querySelector('main').textContent='Two'", null)
                }
                val second = next("Two")
                assertTrue(second.getLong("revision") > first.getLong("revision"))
                scenario.onActivity {
                    request("acknowledge", JSONObject(sub.toString())
                        .put("sequence", second.getString("sequence")).put("revision", second.getString("revision")))
                    // No further DOM change. A thrown channel error and two host
                    // rejections must each request another full snapshot.
                    faults.addAll(listOf("outOfSync", "channel", "overload"))
                    val base = request("refresh", sub)
                    assertEquals(second.getString("revision"), base.getString("revision"))
                }
                for ((index, expected) in listOf("outOfSync", "overload", "overload").withIndex()) {
                    // A fresh outOfSync requests its next snapshot before the 2010 ms timer.
                    val budgetMs = if (index == 1) 1900L else 10000L
                    val error = checkNotNull(events.poll(budgetMs, TimeUnit.MILLISECONDS)) { "No retry for $expected" }
                    assertEquals(expected, error.getString("failure"))
                }
                val checked = next("Two")
                assertTrue(checked.getLong("revision") > second.getLong("revision"))
                scenario.onActivity {
                    request("acknowledge", JSONObject(sub.toString())
                        .put("sequence", checked.getString("sequence")).put("revision", checked.getString("revision")))
                    // A terminal rejection permits one fresh snapshot, never a retry loop.
                    faults.addAll(listOf("invalidInput", "invalidInput"))
                    request("refresh", sub)
                }
                repeat(2) {
                    val rejected = checkNotNull(events.poll(5, TimeUnit.SECONDS))
                    assertEquals("invalidInput", rejected.getString("failure"))
                }
                org.junit.Assert.assertNull(events.poll(2500, TimeUnit.MILLISECONDS))
                scenario.onActivity {
                    request("unsubscribe", sub)
                    assertTrue(runCatching { port.watch(sub) }.isFailure)
                    repeat(40) {
                        val ticket = request("observe", JSONObject("""{
                            "query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
                            "projection":["label"],"cache":"memory"},"range":{"start":0,"end":5}
                        }"""))
                        request("unsubscribe", ticket)
                        val value = request("observe", JSONObject("""{
                            "query":{"context":"main","feed":"account","arguments":{},"ownerScope":"memory",
                            "projection":[],"cache":"memory"},"range":{"start":0,"end":1}
                        }"""))
                        request("unsubscribe", value)
                        assertEquals(0, port.activeWatches)
                        assertEquals(0, bridge.activeSubscriptions)
                    }
                    it.layer.page.evaluateJavascript("document.querySelector('main').textContent='Three'", null)
                }
                assertNull(events.poll(1200, TimeUnit.MILLISECONDS))
                val final = counts()
                assertTrue(final.getInt(0) >= initial.getInt(0) + 40)
                assertEquals(initial.getInt(1), final.getInt(1))
            } finally {
                scenario.onActivity { port.close(); bridge.close() }
            }
        }
    }

    @Test fun projectedDomRows() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            val snapshot = CompletableFuture<String>()
            scenario.onActivity { activity ->
                activity.layer.page.evaluateJavascript("""
                    (() => {
                        const rows = [...document.querySelectorAll("main div")];
                        return {generation:1,turn:1,revision:1,complete:true,
                            order:rows.map(row=>row.textContent),
                            upserts:Object.fromEntries(rows.map(row=>[row.textContent,
                                {label:row.textContent, other:"omitted"}]))};
                    })()
                """) { snapshot.complete(it) }
            }
            val rows = JSONObject(snapshot.get(10, TimeUnit.SECONDS))
            scenario.onActivity { activity ->
                val config = endpointConfig("main").replace("example.org", "example.invalid")
                RendererBridge.attach(config).use { bridge ->
                    val session = open(bridge, "main")
                    var serial = 1
                    fun request(op: String, body: JSONObject): JSONObject {
                        val frame = JSONObject().put("kind", "request").put("operation", op)
                            .put("contract", 1).put("timeoutMs", 1000).put("id", (++serial).toString())
                            .put("session", session).put("body", body)
                        return JSONObject(bridge.request(frame.toString())).getJSONObject("body")
                    }
                    fun observe(turn: Int) {
                        val url = checkNotNull(activity.layer.page.url)
                        assertEquals("https://example.invalid/", url)
                        val report = JSONObject().put("kind", "observed").put("url", url)
                            .put("generation", 1).put("turn", turn)
                        assertFalse(JSONObject(bridge.reportBrowser("main", report.toString())).getBoolean("website"))
                    }
                    observe(1)
                    val sub = request("observe", JSONObject("""{
                        "query":{"context":"main","feed":"rows","arguments":{},"ownerScope":"memory",
                            "projection":["label"],"cache":"memory"},"range":{"start":10,"end":15}
                    }"""))
                    fun driver(kind: String, change: JSONObject? = null): String {
                        val input = JSONObject(sub.toString()).put("kind", kind).put("change", change)
                        return bridge.reportBrowser("main", input.toString())
                    }
                    val feed = JSONObject(driver("publish", rows)).getJSONObject("body")
                    assertEquals(40, feed.getInt("total"))
                    assertEquals(5, feed.getInt("start"))
                    assertEquals(15, feed.getJSONArray("orderedIds").length())
                    assertEquals("11", feed.getJSONObject("upserts").getJSONObject("11").getString("label"))
                    assertFalse(feed.getJSONObject("upserts").getJSONObject("11").has("other"))
                    val range = JSONObject(sub.toString()).put("range", JSONObject("""{"start":35,"end":40}"""))
                    request("setVisibleRange", range)
                    assertEquals("null", driver("drain"))
                    request("acknowledge", JSONObject(sub.toString()).put("sequence", "1").put("revision", "1"))
                    val moved = JSONObject(driver("drain")).getJSONObject("body")
                    assertEquals(30, moved.getInt("start"))
                    assertEquals(10, moved.getJSONArray("orderedIds").length())
                    observe(2)
                    assertEquals("contextReplaced", JSONObject(driver("publish", rows)).getString("transportError"))
                    request("unsubscribe", sub)
                    assertEquals("contextReplaced", JSONObject(driver("drain")).getString("transportError"))
                }
            }
        }
    }

    @Test fun staleBrowserEvents() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            RendererBridge.attach(endpointConfig("main")).use { bridge ->
                open(bridge, "main")
                fun send(event: String) = JSONObject(bridge.reportBrowser("main", event))
                fun observe(turn: Int) = send("""{"kind":"observed","generation":1,"turn":$turn,
                    "url":"https://example.org/?page=$turn"}""")
                fun status(turn: Int, value: String, signedIn: Boolean = false) = send(
                    """{"kind":"page","generation":1,"turn":$turn,"status":"$value",
                        "signedIn":$signedIn,"stale":false}""")
                val first = observe(1)
                assertFalse(first.getBoolean("website"))
                val deadline = first.getLong("deadline")
                assertTrue(observe(1).isNull("deadline"))
                val next = observe(2).getLong("deadline")
                assertEquals("outOfSync", send("""{"kind":"deadline","token":$deadline}""").getString("transportError"))
                assertEquals("contextReplaced", status(1, "auth").getString("transportError"))
                assertTrue(send("""{"kind":"deadline","token":$next}""").getBoolean("website"))
                assertTrue(status(2, "auth").getBoolean("website"))
                assertTrue(status(2, "ready").getBoolean("website"))
                assertFalse(status(2, "ready", true).getBoolean("website"))
                assertTrue(send("""{"kind":"pin"}""").getBoolean("website"))
                assertTrue(observe(3).getBoolean("website"))
                assertFalse(send("""{"kind":"done"}""").getBoolean("website"))
                assertTrue(send("""{"kind":"lost","generation":1}""").getBoolean("website"))
                assertEquals("contextReplaced", status(3, "ready").getString("transportError"))
                assertEquals("contextReplaced", observe(4).getString("transportError"))
                assertTrue(send("""{"kind":"observed","generation":2,"turn":1,
                    "url":"https://example.org/unknown"}""").getBoolean("website"))
            }
        }
    }

    @Test fun newerNavigationWins() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            RendererBridge.attach(endpointConfig("main")).use { bridge ->
                open(bridge, "main")
                fun send(raw: String) = JSONObject(bridge.reportBrowser("main", raw))
                fun begin(target: String) = send("""{"kind":"intent","generation":1,"turn":0,
                    "mode":"push","url":"https://example.org/?item=$target"}""").getLong("intent")
                send("""{"kind":"observed","generation":1,"turn":0,"url":"https://example.org/"}""")
                val first = begin("one")
                val next = begin("two")
                assertNotEquals(first, next)
                assertEquals("outOfSync", send("""{"kind":"cancelIntent","token":$first}""").getString("transportError"))
                val old = send("""{"kind":"observed","generation":2,"turn":0,"invocation":$first,
                    "url":"https://example.org/?item=one"}""")
                assertEquals(next, old.getLong("intent"))
                val position = send("""{"kind":"position","generation":2,"turn":0,"index":1,"canBack":true}""")
                assertEquals(next, position.getLong("intent"))
                val ambiguous = send("""{"kind":"observed","generation":2,"turn":1,
                    "url":"https://example.org/?item=two"}""")
                assertEquals(next, ambiguous.getLong("intent"))
                val current = send("""{"kind":"observed","generation":2,"turn":2,"invocation":$next,
                    "url":"https://example.org/?item=two#details"}""")
                assertFalse(current.has("intent"))
                assertEquals("home", current.getString("route"))
                val back = send("""{"kind":"intent","generation":2,"turn":2,"mode":"back",
                    "url":"https://example.org/"}""").getLong("intent")
                val cancelled = send("""{"kind":"cancelIntent","token":$back}""")
                assertFalse(cancelled.has("intent"))
                assertFalse(cancelled.has("transportError"))
            }
        }
    }

    @Test fun replayBrowserHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val trace = instrumentation.context.assets.open("browser.json").bufferedReader().use {
            JSONArray(it.readText())
        }
        instrumentation.runOnMainSync {
            RendererBridge.attach(endpointConfig("main")).use { bridge ->
                open(bridge, "main")
                fun send(event: JSONObject) = JSONObject(bridge.reportBrowser("main", event.toString()))
                for (index in 0 until trace.length()) {
                    val row = trace.getJSONArray(index)
                    val result = send(row.getJSONObject(0))
                    assertFalse("step $index", result.has("transportError"))
                    val expected = row.optJSONObject(1)
                    val actual = result.optJSONObject("effect")
                    assertEquals("step $index", expected?.length(), actual?.length())
                    expected?.keys()?.forEach { key -> assertEquals("step $index", expected.get(key), actual?.get(key)) }
                }
                val unwanted = JSONObject("""{"kind":"page","generation":7,"turn":0,"status":"auth",
                    "stale":false,"signedIn":false,"signInUrl":"https://other.invalid/"}""")
                assertEquals("permissionDenied", send(unwanted).getString("transportError"))
            }
        }
    }

    @Test fun expiredQueuedRequest() {
        val beforeQueue = RendererBridge.startRequest()
        android.os.SystemClock.sleep(25)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            RendererBridge.attach(endpointConfig("main")).use { bridge ->
                val result = bridge.request("""{"contract":1,"id":"1","kind":"request","operation":"open",
                    "timeoutMs":5,"body":{"appletId":"main","contracts":[1],"lifetime":"view","features":[]}}""", beforeQueue)
                assertEquals("deadline", JSONObject(result).getJSONObject("body").getString("code"))
                assertNull(bridge.checkpoint())
            }
        }
    }

    @Test fun windowRestoresSafeRoute() {
        val runtime = computer.nirvana.moksha.runtime.EmbeddedRuntime(endpointConfig("main"), setOf("preview"))
        lateinit var old: computer.nirvana.moksha.runtime.EmbeddedRuntime.Window
        lateinit var replacement: computer.nirvana.moksha.runtime.EmbeddedRuntime.Window
        var released = 0
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                old = runtime.attach(activity, "primary")
                val session = open(old.bridge, "main")
                val destination = JSONObject(old.bridge.request("""{
                    "contract":1,"id":"2","kind":"request","session":"$session",
                    "operation":"navigate","timeoutMs":1000,"body":{"mode":"push",
                    "destination":{"name":"preview","parameters":{}}}}"""))
                assertEquals("reply", destination.getString("kind"))
                val parent = android.widget.FrameLayout(activity)
                activity.layer.root.addView(parent, -1, -1)
                val layer = old.mount("main", parent, android.widget.TextView(activity),
                    android.graphics.Color.WHITE, { it.settings.blockNetworkLoads = true }, { released++ })
                old.reveal("main", true)
                assertTrue(layer.page.isFocusable)
                fun button(label: String): android.widget.Button {
                    val matches = arrayListOf<android.view.View>()
                    parent.findViewsWithText(matches, label, android.view.View.FIND_VIEWS_WITH_TEXT)
                    return matches.filterIsInstance<android.widget.Button>().single()
                }
                val original = layer.page
                button("Return to applet").performClick()
                assertFalse(layer.page.isFocusable)
                assertTrue(original === layer.page)
                var reads = 0
                old.offline("main") { reads++ }
                val retry = button("Try again")
                retry.performClick()
                retry.performClick()
                assertEquals(1, reads)
                old.offline("main") { reads++ }
                old.online("main")
                retry.performClick()
                assertEquals(1, reads)
                assertTrue(original === layer.page)
                assertTrue(runCatching { runtime.attach(activity, "primary") }.isFailure)
                assertNotNull(old.bridge.checkpoint())
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertTrue(old.closed)
                assertEquals(1, released)
                assertTrue(runCatching { old.bridge.request("{}") }.isFailure)
                replacement = runtime.attach(activity, "primary")
                val response = JSONObject(replacement.bridge.request("""{
                    "contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
                    "body":{"appletId":"main","contracts":[1],"lifetime":"view","features":[]}}"""))
                assertEquals("preview", response.getJSONObject("body").getJSONObject("route").getString("name"))
                replacement.close()
                replacement.close()
                assertTrue(replacement.closed)
                runtime.attach(activity, "primary").close()
            }
        }
        assertEquals(1, released)
    }

    @Test fun safeScreenRecovery() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val configuration = endpointConfig("main")
            val safe = setOf("preview")
            val saved = RendererBridge.attach(configuration, safe, null).use { renderer ->
                val session = open(renderer, "main")
                assertNull(renderer.checkpoint())
                fun visit(id: Int, parameters: String) {
                    val result = renderer.request("""{"contract":1,"id":"$id","kind":"request","session":"$session",
                        "operation":"navigate","timeoutMs":1000,"body":{"mode":"push",
                        "destination":{"name":"preview","parameters":$parameters}}}""")
                    assertEquals("reply", JSONObject(result).getString("kind"))
                }
                visit(2, """{"item":"private"}""")
                assertNull(renderer.checkpoint())
                visit(3, "{}")
                checkNotNull(renderer.checkpoint())
            }
            fun restored(config: String, allowed: Set<String>, intent: String = ""): String {
                return RendererBridge.attach(config, allowed, saved).use { renderer ->
                    val frame = renderer.request("""{"contract":1,"id":"1","kind":"request","operation":"open",
                        "timeoutMs":1000,"body":{"appletId":"main","contracts":[1],"lifetime":"view",
                        "features":[]$intent}}""")
                    val late = renderer.reportBrowser("", """{"kind":"restore","screen":"edit"}""")
                    assertTrue(JSONObject(late).has("transportError"))
                    JSONObject(frame).getJSONObject("body").getJSONObject("route").getString("name")
                }
            }
            assertEquals("preview", restored(configuration, safe))
            assertEquals("home", restored(configuration, emptySet()))
            assertEquals("home", restored(configuration.replace(""""revision":"1"""", """"revision":"2""""), safe))
            assertEquals("edit", restored(configuration, safe, ""","route":{"name":"edit","parameters":{}}"""))
        }
    }

    @Test fun replayScreenHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val trace = instrumentation.context.assets.open("history.json").bufferedReader().use {
            JSONArray(it.readText())
        }
        instrumentation.runOnMainSync {
            RendererBridge.attach(endpointConfig("main")).use { bridge ->
                val session = open(bridge, "main")
                for (index in 0 until trace.length()) {
                    val step = trace.getJSONArray(index)
                    val body = JSONObject().put("mode", step.getString(0))
                    if (!step.isNull(1)) {
                        body.put("destination", JSONObject().put("name", step.getString(1))
                            .put("parameters", JSONObject()))
                    }
                    val request = JSONObject().put("contract", 1).put("kind", "request")
                        .put("session", session).put("id", (index + 2).toString())
                        .put("operation", "navigate").put("timeoutMs", 1000).put("body", body)
                    val reply = JSONObject(bridge.request(request.toString()))
                    assertEquals("reply", reply.getString("kind"))
                    assertEquals(step.getString(2), reply.getJSONObject("body").getString("name"))
                }
            }
        }
    }

    @Test fun isolatesAndRetires() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertTrue(runCatching {
                RendererBridge.attach(endpointConfig("a").replace("example.org/", "other.org/")).close()
            }.exceptionOrNull() is IllegalArgumentException)
            RendererBridge.attach(endpointConfig("a")).use { first ->
                RendererBridge.attach(endpointConfig("b")).use { second ->
                    val a = open(first, "a")
                    val b = open(second, "b")
                    assertNotEquals(a, b)
                    val close = """{"contract":1,"id":"2","kind":"request","operation":"close",
                        "timeoutMs":1000,"session":"$a","body":{}}"""
                    assertEquals("contextReplaced", JSONObject(second.request(close)).getString("transportError"))
                    assertEquals("reply", JSONObject(first.request(close)).getString("kind"))
                    assertEquals("contextReplaced", JSONObject(first.request(close)).getString("transportError"))
                    assertEquals("reply", JSONObject(second.request(close.replace(a, b))).getString("kind"))
                }
            }
            repeat(32) { RendererBridge.attach(endpointConfig("a")).use { open(it, "a") } }
        }
    }
}
