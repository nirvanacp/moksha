package computer.nirvana.moksha.probe.embedded

import computer.nirvana.moksha.client.*
import computer.nirvana.moksha.sdk.FeedState
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import computer.nirvana.moksha.runtime.Submission
import computer.nirvana.moksha.runtime.AppletAssets
import computer.nirvana.moksha.runtime.LocalService
import computer.nirvana.moksha.runtime.ProviderFailure
import computer.nirvana.moksha.runtime.RuntimeWindow
import computer.nirvana.moksha.client.Snapshot
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.runtime.EmbeddedAssets
import computer.nirvana.moksha.runtime.EmbeddedSite
import computer.nirvana.moksha.runtime.LaunchWorker
import androidx.test.core.app.ActivityScenario
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.EmbeddedTransport
import computer.nirvana.moksha.client.FrameClient
import computer.nirvana.moksha.client.Transport
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Operation
import computer.nirvana.moksha.contracts.Versions
import computer.nirvana.moksha.runtime.EmbeddedRuntime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class ClientTest {
    private val open = """{"appletId":"main","contracts":[${Versions.SDK_CONTRACT}],"lifetime":"view","features":[]}"""
    private fun <T> CompletableFuture<T>.waitFor() = get(5, TimeUnit.SECONDS)
    private fun failure(request: CompletableFuture<String>, expected: FailureCode) {
        val error = assertThrows(ExecutionException::class.java) { request.waitFor() }
        assertEquals(expected, (error.cause as ClientFailure).code)
    }

    // Serve a real HTTPS navigation without depending on the timing of a DNS error
    // from the initial .invalid address or reusing its URL for a data document.
    private fun serveFixture(page: android.webkit.WebView, html: String, start: Boolean = true) {
        val navigation = page.webViewClient
        val url = "https://example.invalid/client-fixture"
        page.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldInterceptRequest(view: android.webkit.WebView, request: android.webkit.WebResourceRequest) =
                if (request.url.toString() == url)
                    android.webkit.WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                else android.webkit.WebResourceResponse("text/plain", "UTF-8", "".byteInputStream())

            override fun onPageStarted(view: android.webkit.WebView, address: String, icon: android.graphics.Bitmap?) =
                navigation.onPageStarted(view, address, icon)
        }
        if (start) page.loadUrl(url)
    }

    @Test fun toolkitSession() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            val events = java.util.concurrent.LinkedBlockingQueue<JSONObject>()
            lateinit var activity: ProbeActivity
            scenario.onActivity { activity = it }
            fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256")
                .digest(activity.assets.open(name).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
            val host = object : ToolkitHost {
                override val configurationHash = hash("moksha.json")
                override val moduleHash = hash("reader.js")
            }
            lateinit var bridge: ToolkitBridge
            scenario.onActivity { bridge = ToolkitBridge(it, host) { event -> events.add(JSONObject(event)) } }
            fun call(name: String, input: String = "{}"): JSONObject {
                lateinit var answer: CompletableFuture<String>
                scenario.onActivity { answer = bridge.request(name, input) }
                return JSONObject(answer.get(10, TimeUnit.SECONDS))
            }
            fun value(name: String, input: String = "{}") = call(name, input).getJSONObject("value")
            assertEquals("incompatible", call("open", """{"contract":9}""").getJSONObject("error").getString("code"))
            assertEquals("home", value("open", """{"contract":1}""").getJSONObject("route").getString("name"))
            val debug = computer.nirvana.moksha.runtime.DebugRuns
            val run = debug.start(activity, activity.packageName, computer.nirvana.moksha.runtime.DebugEngine.WEBVIEW)
            try {
                value("diagnostic", """{"category":"render","elapsedMs":111}""")
                assertEquals("invalidInput", call("diagnostic", """{"category":"unregistered","elapsedMs":1}""")
                    .getJSONObject("error").getString("code"))
                assertEquals("invalidInput", call("diagnostic", """{"category":"render","elapsedMs":1,"url":"canary"}""")
                    .getJSONObject("error").getString("code"))
                value("navigate", """{"mode":"push","destination":{"name":"edit","parameters":{"x":"canary"}}}""")
                value("back")
                events.clear()
                run.close()
                debug.preview(activity, activity.packageName).waitFor()
                val entries = debug.recent(activity, activity.packageName, 100)
                assertTrue(entries.any { it.optString("stage") == "RENDER" && it.optInt("duration") == 111 })
                assertTrue(entries.any { it.optInt("route", -1) == 1 && it.optInt("parent") > 0 })
                assertFalse(entries.toString().contains("canary"))
                val first = entries.first { it.optString("stage") == "REQUEST" }.getInt("op")
                assertTrue(entries.filter { it.optInt("op") == first }.map { it.getString("layer") }
                    .containsAll(listOf("CLIENT", "TRANSPORT", "RUNTIME")))
            } finally {
                debug.delete(activity, activity.packageName).waitFor()
            }
            val push = """{"mode":"push","destination":{"name":"edit","parameters":{}}}"""
            assertEquals("edit", value("navigate", push).getString("name"))
            assertTrue(value("back").getBoolean("handled"))
            assertEquals(listOf("edit", "home"), events.filter { it.optString("type") == "route" }
                .map { it.getJSONObject("value").getString("name") })
            val key = java.util.UUID.randomUUID().toString()
            val address = """"collection":"notes","key":"$key""""
            val revision = value("storagePut", """{$address,"value":[1,2],"expectedRevision":null}""").getString("revision")
            val stored = value("storageGet", "{$address}")
            assertEquals(revision, stored.getString("revision"))
            assertEquals(2, stored.getJSONArray("value").length())
            value("observe", """{"id":"read","query":{"context":"main","feed":"rows","arguments":{},
                "ownerScope":"memory","projection":[],"cache":"memory"},"range":{"start":0,"end":5}}""")
            lateinit var panel: android.view.View
            val context = """{"context":"main"}"""
            scenario.onActivity { owner ->
                fun page(view: android.view.View): android.webkit.WebView? = when (view) {
                    is android.webkit.WebView -> view
                    is android.view.ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { page(view.getChildAt(it)) }
                    else -> null
                }
                val root = owner.findViewById<android.widget.FrameLayout>(android.R.id.content)
                panel = root.getChildAt(0)
                assertEquals(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, panel.importantForAccessibility)
                val site = checkNotNull(page(panel))
                serveFixture(site, "<body data-owner=first><main>Toolkit</main></body>", start = false)
            }
            assertFalse(value("loadPath", """{"context":"main","path":"//other.invalid/"}""").getBoolean("handled"))
            assertTrue(value("loadPath", """{"context":"main","path":"/client-fixture"}""").getBoolean("handled"))
            fun rows(): JSONObject {
                while (true) {
                    val next = checkNotNull(events.poll(10, TimeUnit.SECONDS))
                    if (next.has("delivery")) {
                        val delivery = next.getJSONObject("delivery")
                        assertEquals("rows", delivery.getString("type"))
                        val sequence = next.getString("sequence")
                        val ack = """{"id":"read","sequence":"$sequence"}"""
                        value("acknowledge", ack)
                        assertEquals("outOfSync", call("acknowledge", ack).getJSONObject("error").getString("code"))
                        assertTrue(delivery.getJSONObject("value").getString("ageMs").toLong() >= 0)
                        return delivery.getJSONObject("value")
                    }
                    assertNotEquals("error", next.getString("type"))
                }
            }
            assertTrue(rows().getJSONObject("upserts").toString().contains("Toolkit"))
            assertTrue(value("verifyAccount", context).getBoolean("verified"))
            assertTrue(value("verifyAccount", context).getBoolean("verified"))
            assertTrue(value("showWebsite", context).getBoolean("handled"))
            scenario.onActivity { assertEquals(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, panel.importantForAccessibility) }
            lateinit var replacement: android.view.View
            scenario.onActivity {
                replacement = android.view.View(it)
                it.setContentView(replacement)
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertEquals(android.view.View.INVISIBLE, replacement.visibility)
                assertTrue(panel.isAttachedToWindow)
            }
            assertFalse(value("verifyAccount", context).getBoolean("verified"))
            assertTrue(value("showWebsite", """{"context":"main","visible":false}""").getBoolean("handled"))
            assertTrue(value("verifyAccount", context).getBoolean("verified"))
            scenario.onActivity {
                assertEquals(android.view.View.VISIBLE, replacement.visibility)
                assertEquals(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, panel.importantForAccessibility)
            }
            assertEquals(listOf(true, false, true), events.filter { it.optString("type") == "account" }
                .map { it.getJSONObject("value").getBoolean("verified") })
            val image = java.io.File(activity.cacheDir, "test-images/thumbnail.png")
            image.parentFile!!.mkdirs()
            image.outputStream().use { output ->
                android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
            }
            val selected = androidx.core.content.FileProvider.getUriForFile(activity, activity.packageName + ".fixture", image)
            val picker = CompletableFuture<Int>()
            lateinit var choice: CompletableFuture<String>
            scenario.onActivity {
                it.onPick = { code -> picker.complete(code) }
                choice = bridge.request("pickFiles", """{"types":["image/png"],"multiple":false}""")
            }
            val code = picker.waitFor()
            scenario.onActivity {
                assertTrue(activity.activityResultRegistry.dispatchResult(code, android.app.Activity.RESULT_OK,
                    android.content.Intent().setData(selected)))
            }
            val file = JSONObject(choice.waitFor()).getJSONObject("value").getJSONArray("files").getJSONObject(0)
            val size = file.put("width", 8).put("height", 8)
            val png = android.util.Base64.decode(value("preview", size.toString()).getString("png"), android.util.Base64.DEFAULT)
            assertEquals(8, android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size).width)
            assertEquals("invalidInput", call("preview", size.put("width", 257).toString()).getJSONObject("error").getString("code"))
            value("releaseFile", file.toString())
            assertEquals("permissionDenied", call("preview", size.put("width", 8).toString()).getJSONObject("error").getString("code"))
            image.delete()
            value("unsubscribe", """{"id":"read"}""")
            assertEquals("contextReplaced", call("refresh", """{"id":"read"}""").getJSONObject("error").getString("code"))
            scenario.onActivity {
                bridge.close()
                bridge.close()
                assertEquals(1, it.findViewById<android.widget.FrameLayout>(android.R.id.content).childCount)
            }
        }
    }

    @Test fun roundTripAndLifecycle() {
        val end = CompletableFuture<ClientFailure>()
        lateinit var client: FrameClient
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            scenario.onActivity {
                val runtime = EmbeddedRuntime(endpointConfig("main"), setOf("edit"))
                val window = runtime.attach(it, "test")
                assertThrows(IllegalArgumentException::class.java) { runtime.attach(it, "test") }
                client = FrameClient(EmbeddedTransport(window), { fail("Unexpected event") }, end::complete)
            }
            val ready = JSONObject(client.request(Operation.open, open).waitFor())
            assertEquals("home", ready.getJSONObject("route").getString("name"))
            val push = """{"mode":"push","destination":{"name":"edit","parameters":{}}}"""
            val route = JSONObject(client.request(Operation.navigate, push).waitFor())
            assertEquals("edit", route.getString("name"))
            assertTrue(JSONObject(client.request(Operation.back, "{}").waitFor()).getBoolean("handled"))
            failure(client.request(Operation.open, open), FailureCode.conflict)
            client.request(Operation.navigate, push).waitFor()
            scenario.recreate()
            assertEquals(FailureCode.contextReplaced, end.waitFor().code)
            failure(client.request(Operation.back, "{}"), FailureCode.contextReplaced)
            client.close()
            scenario.onActivity {
                val window = EmbeddedRuntime(endpointConfig("main"), setOf("edit")).attach(it, "test")
                client = FrameClient(EmbeddedTransport(window), { fail() }, { fail() })
            }
            val restored = JSONObject(client.request(Operation.open, open).waitFor())
            assertEquals("edit", restored.getJSONObject("route").getString("name"))
            client.close()
        }
    }

    @Test fun openingCancelsPendingProvider() {
        class Pending : AppletAssets {
            override val applet = "main"
            override val capabilities = emptyList<String>()
            override val initialContexts = emptyList<String>()
            val future = CompletableFuture<RuntimeWindow>()
            override fun attach(activity: android.app.Activity, slot: String, restore: Set<String>,
                                services: Map<String, LocalService>) = future
        }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            val cancelled = Pending()
            val denied = Pending()
            lateinit var result: CompletableFuture<NativeSession>
            scenario.onActivity { activity ->
                fun open(assets: AppletAssets) = NativeSession.open(activity, "probe", assets, emptyMap(), emptySet()) { fail() }
                val first = open(cancelled)
                assertFalse(first.isDone)
                first.cancel(false)
                assertTrue(cancelled.future.isCancelled)
                result = open(denied)
            }
            denied.future.completeExceptionally(ProviderFailure(FailureCode.permissionDenied))
            val failure = assertThrows(ExecutionException::class.java) { result.waitFor() }
            assertEquals(FailureCode.permissionDenied, (failure.cause as ClientFailure).code)
        }
    }

    @Test fun consentRestartsOpeningBudget() {
        val prompt = object : CompletableFuture<RuntimeWindow>(), computer.nirvana.moksha.runtime.InteractiveOpening {
            override var waitingForUser = true
            override var lastResumeUptime = android.os.SystemClock.uptimeMillis()
        }
        val assets = object : AppletAssets {
            override val applet = "main"
            override val capabilities = emptyList<String>()
            override val initialContexts = emptyList<String>()
            override fun attach(activity: android.app.Activity, slot: String, restore: Set<String>,
                                services: Map<String, LocalService>) = prompt
        }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<NativeSession>
            scenario.onActivity {
                ready = NativeSession.open(it, "prompt", assets, emptyMap(), emptySet()) { fail() }
            }
            android.os.SystemClock.sleep(12000)
            scenario.onActivity {
                prompt.lastResumeUptime = android.os.SystemClock.uptimeMillis()
                prompt.waitingForUser = false
            }
            android.os.SystemClock.sleep(4000)
            scenario.onActivity {
                assertFalse(ready.isDone)
                ready.cancel(false)
                assertTrue(prompt.isCancelled)
            }
        }
    }

    @Test fun lateProviderClosesOnce() {
        for (cause in listOf("cancel", "destroy", "deadline")) {
            // A non-cancellable provider makes the lost race observable in the client.
            val late = object : CompletableFuture<RuntimeWindow>() {
                override fun cancel(mayInterruptIfRunning: Boolean) = false
            }
            val assets = object : AppletAssets {
                override val applet = "main"
                override val capabilities = emptyList<String>()
                override val initialContexts = emptyList<String>()
                override fun attach(activity: android.app.Activity, slot: String, restore: Set<String>,
                                    services: Map<String, LocalService>) = late
            }
            val count = java.util.concurrent.atomic.AtomicInteger()
            val closed = CompletableFuture<Boolean>()
            val transport = object : Transport {
                override fun connect(events: (String) -> Unit, retired: () -> Unit) = error("Late connection")
                override fun start() = error("Late start")
                override fun exchange(frame: String, started: Long) = error("Late request")
                override fun close() {
                    count.incrementAndGet()
                    closed.complete(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                }
            }
            val type = RuntimeWindow::class.java
            val window = java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                check(method.name == "getTransport")
                transport
            } as RuntimeWindow
            ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
                lateinit var opened: CompletableFuture<NativeSession>
                scenario.onActivity { opened = NativeSession.open(it, "delayed", assets, emptyMap(), emptySet()) { fail() } }
                if (cause == "cancel") assertTrue(opened.cancel(false))
                else {
                    if (cause == "destroy") scenario.moveToState(androidx.lifecycle.Lifecycle.State.DESTROYED)
                    val error = assertThrows(ExecutionException::class.java) { opened.get(20, TimeUnit.SECONDS) }
                    assertEquals(if (cause == "destroy") FailureCode.contextReplaced else FailureCode.deadline,
                        (error.cause as ClientFailure).code)
                }
                assertTrue(late.complete(window))
                assertTrue(closed.waitFor())
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEquals(1, count.get())
            }
        }
    }

    @Test fun closingInterruptsUnansweredExchange() {
        val entered = CompletableFuture<Unit>()
        val stalled = CompletableFuture<String>()
        val transport = object : Transport {
            override fun connect(events: (String) -> Unit, retired: () -> Unit) {}
            override fun start() = 0L
            override fun exchange(frame: String, started: Long): CompletableFuture<String> {
                entered.complete(Unit)
                return stalled
            }
            override fun close() {}
        }
        val client = FrameClient(transport, { fail() }, { fail() })
        val opening = client.request(Operation.open, open, 120000)
        entered.waitFor()
        client.close()
        client.close()
        failure(opening, FailureCode.cancelled)
        assertTrue(stalled.isCancelled)
        assertFalse(stalled.complete("{}"))
    }

    @Test fun boundedDeliveryAndStaleReplies() {
        val started = CompletableFuture<Unit>()
        val response = CompletableFuture<String>()
        val end = CompletableFuture<ClientFailure>()
        val transport = object : Transport {
            override fun connect(events: (String) -> Unit, retired: () -> Unit) {}
            override fun start() = 0L
            override fun exchange(frame: String, startedAt: Long): CompletableFuture<String> {
                started.complete(Unit)
                return response
            }
            override fun close() {}
        }
        val client = FrameClient(transport, { fail("Unexpected delivery") }, end::complete)
        try {
            val first = client.request(Operation.open, open)
            started.waitFor()
            val queued = List(63) { client.request(Operation.back, "{}") }
            failure(client.request(Operation.back, "{}"), FailureCode.overload)
            assertTrue(queued.first().cancel(false))
            response.complete("""{"contract":${Versions.SDK_CONTRACT},"kind":"reply","operation":"open","id":"2","body":{"session":"stale"}}""")
            failure(first, FailureCode.outOfSync)
            assertEquals(FailureCode.outOfSync, end.waitFor().code)
            assertTrue(queued.first().isCancelled)
            queued.drop(1).forEach { failure(it, FailureCode.outOfSync) }
            assertTrue(client.isClosed)
        } finally {
            client.close()
        }
    }

    private class Stream : Transport {
        lateinit var emit: (String) -> Unit
        val calls = java.util.concurrent.LinkedBlockingQueue<String>()
        var watermark = 1
        val ticket = """{"subscriptionId":"rows","lifetime":"owner"}"""
        override fun connect(events: (String) -> Unit, retired: () -> Unit) { emit = events }
        override fun start() = 0L
        override fun close() {}
        override fun exchange(frame: String, started: Long): CompletableFuture<String> {
            val reply = JSONObject(frame).put("kind", "reply")
            val op = reply.getString("operation")
            val body = when (op) {
                "open" -> """{"session":"session"}"""
                "observe" -> { batch(1, 1, more = true); ticket }
                "refresh" -> """{"revision":"$watermark"}"""
                else -> "{}"
            }
            val code = when {
                op == "acknowledge" && reply.getJSONObject("body").getString("sequence") == "3" -> "outOfSync"
                op == "unsubscribe" -> "contextReplaced"
                else -> null
            }
            calls.add(op)
            if (code != null) {
                reply.put("kind", "error").put("body", JSONObject().put("code", code).put("recovery", "none"))
            } else reply.put("body", JSONObject(body))
            return CompletableFuture.completedFuture(reply.toString())
        }
        fun next(name: String) = assertEquals(name, calls.poll(5, TimeUnit.SECONDS))
        fun batch(seq: Int, revision: Int, offset: Int = 0, more: Boolean = false, lifetime: String = "owner") {
            val data = JSONObject(ticket).put("context", "main").put("sequence", seq.toString())
                .put("generation", "1").put("turn", "1").put("ownerEpoch", "0")
                .put("kind", "snapshot").put("revision", revision.toString())
                .put("start", offset).put("offset", offset).put("total", 2)
                .put("ageMs", "123").put("truncated", more).put("complete", true)
                .put("orderedIds", org.json.JSONArray().put("row$offset"))
                .put("upserts", JSONObject().put("row$offset", "data$seq"))
            emit(JSONObject().put("kind", "event").put("operation", "feed").put("session", "session")
                .put("contract", Versions.SDK_CONTRACT).put("stream", "rows").put("lifetime", lifetime)
                .put("body", data).toString())
        }
    }

    @Test fun snapshotRetryCoalescesAndCancels() {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val capped = computer.nirvana.moksha.runtime.SnapshotRetry(main, 18000)
        assertEquals(18000L, capped.nextDelay)
        capped.schedule { fail("Cancelled retry fired") }
        assertEquals(32000L, capped.nextDelay)
        capped.cancel()
        assertEquals(18000L, capped.nextDelay)
        val retry = computer.nirvana.moksha.runtime.SnapshotRetry(main, 10)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val settled = java.util.concurrent.CountDownLatch(1)
        main.post {
            retry.schedule {
                reads.incrementAndGet()
                retry.schedule {
                    reads.incrementAndGet()
                    retry.schedule { reads.incrementAndGet() }
                    retry.cancel()
                    main.postDelayed({ settled.countDown() }, 30)
                }
            }
            retry.schedule { reads.incrementAndGet() }
        }
        assertTrue(settled.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(2, reads.get())
    }

    @Test fun transientServiceFailuresPreserveSession() {
        val stream = Stream()
        var code = FailureCode.overload
        val transport = object : Transport by stream {
            override fun exchange(frame: String, started: Long): CompletableFuture<String> {
                if (JSONObject(frame).getString("operation") != "service") return stream.exchange(frame, started)
                return CompletableFuture<String>().apply { completeExceptionally(ProviderFailure(code)) }
            }
        }
        FrameClient(transport, { fail() }, { fail(it.message) }).use { client ->
            client.request(Operation.open, open).waitFor()
            for (reason in listOf(FailureCode.overload, FailureCode.deadline, FailureCode.uncertainExecution)) {
                code = reason
                failure(client.request(Operation.service, "{}"), reason)
                client.request(Operation.refresh, "{}").waitFor()
            }
        }
    }

    @Test fun feedDeliveryAndRefresh() {
        val stream = Stream()
        val states = java.util.concurrent.LinkedBlockingQueue<Snapshot>()
        val query = Query("main", "rows", emptyMap(), "memory", emptyList(), "memory")
        FeedClient(stream) { fail(it.message) }.use { client ->
            client.frames.request(Operation.open, open).waitFor()
            stream.next("open")
            val watch = client.observe(query, Bounds(0, 2), { states.add(it) }, { fail(it.message) }).waitFor()
            stream.next("observe")
            stream.next("acknowledge")
            assertTrue(states.isEmpty())
            stream.batch(1, 1, more = true)
            stream.batch(2, 1, offset = 1)
            stream.next("acknowledge")
            val original = states.poll(5, TimeUnit.SECONDS)!!
            assertEquals("123", original.ageMs)
            assertEquals(listOf("row0", "row1"), original.rows.map { it.id })
            watch.setVisibleRange(Bounds(0, 1)).waitFor()
            stream.next("setVisibleRange")
            failure(watch.setVisibleRange(Bounds(2, 1)), FailureCode.invalidInput)
            val refresh = watch.refresh()
            stream.next("refresh")
            failure(watch.refresh(), FailureCode.conflict)
            stream.batch(3, 2)
            stream.next("acknowledge")
            client.frames.request(Operation.back, "{}").waitFor()
            stream.next("back")
            assertFalse(refresh.isDone)
            stream.batch(4, 2, lifetime = "old")
            stream.batch(5, 2)
            assertEquals("2", refresh.waitFor())
            stream.next("acknowledge")
            assertEquals(listOf("2", "2"), states.map { it.revision })
            assertEquals("\"data1\"", original.rows.first().json)
            stream.watermark = 2
            val pending = watch.refresh()
            stream.next("refresh")
            watch.close()
            failure(pending, FailureCode.cancelled)
            stream.next("unsubscribe")
            watch.close()
            stream.batch(6, 3)
            client.frames.request(Operation.back, "{}").waitFor()
            stream.next("back")
            assertEquals(2, states.size)
            val rejected = CompletableFuture<ClientFailure>()
            val disposed = CompletableFuture<Unit>()
            val bad = client.observe(query, Bounds(0, 2), { error("bad row") }, rejected::complete).waitFor()
            bad.onClosed { disposed.complete(Unit) }
            stream.next("observe")
            stream.next("acknowledge")
            stream.batch(2, 1, offset = 1)
            assertEquals(FailureCode.invalidInput, rejected.waitFor().code)
            disposed.waitFor()
            stream.next("unsubscribe")
            client.frames.request(Operation.back, "{}").waitFor()
            stream.next("back")
        }
    }

    @Test fun embeddedDomLifecycle() {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(assets.open(name).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
        val config = hash("moksha.json")
        val script = hash("reader.js")
        assertThrows(IllegalArgumentException::class.java) { EmbeddedAssets.load(assets, config, "", emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { EmbeddedAssets.load(assets, config, script, setOf("extra")) }
        val module = EmbeddedAssets.load(assets, config, script, emptySet())
        val states = java.util.concurrent.LinkedBlockingQueue<Snapshot>()
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        lateinit var window: EmbeddedRuntime.Window
        lateinit var site: EmbeddedSite
        lateinit var client: FeedClient
        val query = Query("main", "rows", emptyMap(), "memory", listOf("label"), "memory")
        fun expect(label: String) {
            val snapshot = checkNotNull(states.poll(12, TimeUnit.SECONDS)) { "No rows, failures $failures" }
            assertEquals(label, JSONObject(snapshot.rows.single().json).getString("label"))
        }
        fun document(label: String) {
            val url = "https://example.invalid/"
            site.layer.page.loadDataWithBaseURL(url, "<main>$label</main>", "text/html", "UTF-8", url)
        }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                window = EmbeddedRuntime(module.configuration, emptySet()).attach(activity, "browser")
                client = FeedClient(EmbeddedTransport(window)) {
                    if (it.code != FailureCode.contextReplaced) failures.add(it.code.name)
                }
            }
            client.use {
                client.frames.request(Operation.open, open).waitFor()
                val watch = client.observe(query, Bounds(0, 3), { states.add(it) }, { failures.add(it.code.name) }).waitFor()
                scenario.onActivity { activity ->
                    val parent = android.widget.FrameLayout(activity)
                    activity.layer.root.addView(parent, -1, -1)
                    site = module.mount(window, "main", parent, android.widget.TextView(activity),
                        android.graphics.Color.WHITE) { failures.add(it) }
                    document("One")
                }
                expect("One")
                scenario.onActivity {
                    site.reveal(true)
                    assertTrue(site.layer.page.isFocusable)
                    site.reveal(false)
                    assertFalse(site.layer.page.isFocusable)
                    site.layer.page.evaluateJavascript("document.querySelector('main').textContent='Two'", null)
                }
                expect("Two")
                scenario.onActivity { document("Three") }
                expect("Three")
                watch.close()
                client.frames.request(Operation.back, "{}").waitFor()
                scenario.onActivity {
                    assertEquals(0, site.port!!.activeWatches)
                    assertEquals(0, window.bridge.activeSubscriptions)
                    window.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                    window.close()
                    assertTrue(window.closed)
                    assertTrue(site.layer.closed)
                    assertTrue(client.frames.isClosed)
                }
                assertTrue(failures.toString(), failures.isEmpty())
            }
        }
    }

    // Inspect only the instrumented process. Drive the real timer and subscription
    // without changing the emulator clock or publishing a test hook in the SDK.
    private fun launchWorker(window: EmbeddedRuntime.Window, context: String): LaunchWorker {
        val feeds = window.launches.getValue(context)
        return feeds.javaClass.getDeclaredField("worker").apply { isAccessible = true }.get(feeds) as LaunchWorker
    }

    private fun expirePreviews(worker: LaunchWorker) {
        val field = worker.javaClass.getDeclaredField("bindings").apply { isAccessible = true }
        val bindings = (field.get(worker) as Set<*>).filterIsInstance<LaunchWorker.Binding>()
        assertEquals(1, bindings.size)
        bindings.single().recheck(Long.MAX_VALUE)
    }

    @Test fun startupProjection() {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(assets.open(name).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
        val module = EmbeddedAssets.load(assets, hash("moksha.json"), hash("reader.js"), emptySet())
        val query = Query("guest", "launchRows", emptyMap(), "public", emptyList(), "public")
        val token = java.util.UUID.randomUUID().toString()
        repeat(3) { pass ->
            ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
                val events = java.util.concurrent.LinkedBlockingQueue<Snapshot>()
                lateinit var window: EmbeddedRuntime.Window
                lateinit var site: EmbeddedSite
                lateinit var client: FeedClient
                scenario.onActivity { activity ->
                    window = EmbeddedRuntime(module.configuration, emptySet()).attach(activity, "browser")
                    client = FeedClient(EmbeddedTransport(window)) {}
                }
                client.use session@{
                    client.frames.request(Operation.open, open).waitFor()
                    scenario.onActivity { activity ->
                        val parent = android.widget.FrameLayout(activity)
                        activity.layer.root.addView(parent, -1, -1)
                        site = module.mount(window, "guest", parent, android.widget.TextView(activity),
                            android.graphics.Color.WHITE) { fail(it) }
                    }
                    val error = CompletableFuture<ClientFailure>()
                    val watch = client.observe(query, Bounds(0, 3), { events.add(it) }, error::complete).waitFor()
                    if (pass != 0) {
                        val cached = checkNotNull(events.poll(8, TimeUnit.SECONDS)) { "No saved projection" }
                        assertTrue(cached.cached && !cached.complete)
                        val row = cached.rows.single()
                        assertEquals("first", row.id)
                        assertEquals(token + (pass - 1), JSONObject(row.json).getString("label"))
                        assertEquals(1, JSONObject(row.json).length())
                    }
                    val worker = launchWorker(window, "guest")
                    if (pass == 2) {
                        watch.setVisibleRange(Bounds(1, 2)).waitFor()
                        scenario.onActivity { expirePreviews(worker) }
                        assertEquals(FailureCode.unavailable, error.waitFor().code)
                        scenario.onActivity { window.close() }
                        return@session
                    }
                    scenario.onActivity {
                        val url = "https://example.invalid/"
                        site.layer.page.loadDataWithBaseURL(url, "<body data-owner=first><main>$token$pass</main></body>", "text/html", "UTF-8", url)
                    }
                    var live: Snapshot
                    do { live = checkNotNull(events.poll(8, TimeUnit.SECONDS)) } while (live.cached)
                    assertEquals(token + pass, JSONObject(live.rows.single().json).getString("label"))
                    val verified = CompletableFuture<Boolean>()
                    scenario.onActivity { window.verifyAccount("guest", verified::complete) }
                    assertTrue(verified.waitFor())
                    scenario.onActivity {
                        var lost = false
                        window.signal = { kind, data ->
                            if (kind == "account" && !data.getBoolean("verified")) lost = true
                        }
                        worker.recheckClock()
                        assertFalse(lost)
                        window.signal = null
                    }
                    watch.close()
                    scenario.onActivity { window.close() }
                }
            }
        }
    }

    @Test fun privateProjection() {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(assets.open(name).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
        val module = EmbeddedAssets.load(assets, hash("moksha.json"), hash("reader.js"), emptySet())
        val query = Query("main", "secured", emptyMap(), "account", emptyList(), "private")
        val token = java.util.UUID.randomUUID().toString()
        repeat(3) { pass ->
            ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
                val events = java.util.concurrent.LinkedBlockingQueue<Snapshot>()
                lateinit var window: EmbeddedRuntime.Window
                lateinit var site: EmbeddedSite
                lateinit var client: FeedClient
                scenario.onActivity { activity ->
                    window = EmbeddedRuntime(module.configuration, emptySet()).attach(activity, "browser")
                    client = FeedClient(EmbeddedTransport(window)) {}
                }
                client.use {
                    client.frames.request(Operation.open, open).waitFor()
                    scenario.onActivity { activity ->
                        val parent = android.widget.FrameLayout(activity)
                        activity.layer.root.addView(parent, -1, -1)
                        site = module.mount(window, "main", parent, android.widget.TextView(activity),
                            android.graphics.Color.WHITE) { fail(it) }
                    }
                    val ready = CompletableFuture<Unit>()
                    val observer = client.observe(Query("main", "rows", emptyMap(), "memory", emptyList(), "memory"),
                        Bounds(0, 1), { ready.complete(Unit) }, ready::completeExceptionally).waitFor()
                    val owner = if (pass == 2) "other" else "first"
                    scenario.onActivity {
                        val url = "https://example.invalid/"
                        val hold = if (pass == 0) "" else "data-hold"
                        val html = "<body data-owner=$owner><main $hold>$token</main></body>"
                        site.layer.page.loadDataWithBaseURL(url, html, "text/html", "UTF-8", url)
                    }
                    ready.get(10, TimeUnit.SECONDS)
                    observer.close()
                    val proof = CompletableFuture<Boolean>()
                    scenario.onActivity { window.verifyAccount("main", proof::complete) }
                    assertTrue(proof.waitFor())
                    val revoked = CompletableFuture<ClientFailure>()
                    val watch = client.observe(query, Bounds(0, 3), { events.add(it) }, revoked::complete).waitFor()
                    if (pass == 2) {
                        assertNull(events.poll(600, TimeUnit.MILLISECONDS))
                        assertFalse(revoked.isDone)
                    } else {
                        var batch: Snapshot
                        do { batch = checkNotNull(events.poll(8, TimeUnit.SECONDS)) { "Missing pass $pass" } }
                        while (pass == 0 && batch.cached)
                        assertEquals(pass == 1, batch.cached)
                        assertEquals(token, JSONObject(batch.rows.single().json).getString("label"))
                        if (pass == 0) {
                            // Read behind the queued write on its own lane. Closing the browser
                            // earlier must revoke permission to finish a private transaction.
                            val saved = CompletableFuture<String>()
                            val input = JSONObject().put("query", JSONObject()
                                .put("context", "main").put("feed", "secured").put("arguments", JSONObject())
                                .put("ownerScope", "account").put("projection", org.json.JSONArray())
                                .put("cache", "private")).put("range", JSONObject().put("start", 0).put("end", 3))
                            scenario.onActivity {
                                val request = checkNotNull(window.launchRequest("main", true))
                                checkNotNull(request.bind(input.toString(), {}) { data ->
                                    saved.complete(data.getJSONArray("rows").getJSONObject(0).getString("label"))
                                })
                            }
                            assertEquals(token, saved.waitFor())
                        }
                        if (pass == 1) {
                            watch.setVisibleRange(Bounds(1, 3)).waitFor()
                            scenario.onActivity { expirePreviews(launchWorker(window, "main")) }
                            assertEquals(FailureCode.ownerChanged, revoked.waitFor().code)
                            assertTrue(events.isEmpty())
                        }
                    }
                    watch.close()
                    scenario.onActivity { window.close() }
                }
            }
        }
    }

    @Test fun storageAndServices() {
        val config = JSONObject(endpointConfig("main"))
            .put("services", org.json.JSONArray().put("example"))
            .put("capabilities", org.json.JSONArray().put("services").put("storage"))
        val options = JSONObject(open).put("features", config.getJSONArray("capabilities")).toString()
        val key = JSONObject().put("collection", "drafts").put("key", java.util.UUID.randomUUID().toString())
        val create = JSONObject(key.toString()).put("expectedRevision", JSONObject.NULL).put("value", "first")
        val started = CompletableFuture<Unit>()
        val release = CompletableFuture<Unit>()
        val handler = computer.nirvana.moksha.runtime.LocalService { operation, arguments ->
            check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
            if (operation == "unfinished") throw NotImplementedError()
            if (operation == "slow") {
                started.complete(Unit)
                release.waitFor()
            } else check(operation == "echo")
            arguments
        }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var client: FrameClient
            fun attach(features: String, packaged: Boolean = false) {
                scenario.onActivity {
                    val service = if (packaged) computer.nirvana.moksha.runtime.PackagedServelet(it, "main", "notes") else handler
                    val bindings = mutableMapOf("example" to service)
                    if (packaged) {
                        config.put("services", org.json.JSONArray(listOf("example", "second", "altered")))
                        for (name in listOf("second", "altered")) {
                            bindings[name] = computer.nirvana.moksha.runtime.PackagedServelet(it, "main", name)
                        }
                    }
                    val window = EmbeddedRuntime(config.toString(), emptySet(), bindings)
                        .attach(it, "local")
                    client = FrameClient(EmbeddedTransport(window), { fail() }, { fail() })
                }
                client.request(Operation.open, features).waitFor()
            }
            attach(open)
            failure(client.request(Operation.storageGet, key.toString()), FailureCode.permissionDenied)
            client.close()
            attach(options)
            val first = JSONObject(client.request(Operation.storagePut, create.toString()).waitFor()).getString("revision")
            val stale = assertThrows(ExecutionException::class.java) {
                client.request(Operation.storagePut, create.toString()).waitFor()
            }.cause as ClientFailure
            assertEquals(FailureCode.conflict, stale.code)
            assertEquals(first, stale.revision)
            val update = create.put("expectedRevision", first).put("value", "second")
            val second = JSONObject(client.request(Operation.storagePut, update.toString()).waitFor()).getString("revision")
            assertNotEquals(first, second)
            client.close()
            attach(options)
            val latest = JSONObject(client.request(Operation.storageGet, key.toString()).waitFor())
            assertEquals(second, latest.getString("revision"))
            assertEquals("second", latest.getString("value"))
            val service = JSONObject().put("service", "example").put("operation", "echo").put("arguments", 42)
            assertEquals(42, JSONObject(client.request(Operation.service, service.toString()).waitFor()).getInt("value"))
            failure(client.request(Operation.service, service.put("operation", "bad").toString()), FailureCode.unavailable)
            failure(client.request(Operation.service, service.put("operation", "unfinished").toString()), FailureCode.unavailable)
            val slow = client.request(Operation.service, service.put("operation", "slow").toString(), 1500)
            started.waitFor()
            try {
                client.request(Operation.storageGet, key.toString()).waitFor()
                assertEquals(42, JSONObject(client.request(Operation.service,
                    service.put("operation", "echo").toString()).waitFor()).getInt("value"))
                assertFalse(slow.isDone)
                failure(slow, FailureCode.deadline)
            } finally { release.complete(Unit) }
            assertEquals(42, JSONObject(client.request(Operation.service,
                service.put("operation", "echo").toString()).waitFor()).getInt("value"))
            failure(client.request(Operation.service, service.put("service", "other").toString()), FailureCode.permissionDenied)
            client.close()
            fun local(method: String, path: String, body: JSONObject? = null, name: String = "example"): Int {
                val input = JSONObject().put("method", method).put("path", path).put("body", body)
                val message = JSONObject().put("service", name).put("operation", "request").put("arguments", input)
                val answer = client.request(Operation.service, message.toString(), 30000).get(32, TimeUnit.SECONDS)
                return JSONObject(answer).getJSONObject("value").getInt("status")
            }
            val id = java.util.UUID.randomUUID().toString()
            attach(options, packaged = true)
            assertEquals(200, local("GET", "/health"))
            assertEquals(200, local("GET", "/health", name = "second"))
            val changed = assertThrows(ExecutionException::class.java) {
                local("GET", "/health", name = "altered")
            }.cause as ClientFailure
            assertEquals(FailureCode.unavailable, changed.code)
            val start = android.os.SystemClock.elapsedRealtime()
            repeat(3) {
                assertEquals(200, local("GET", "/health"))
                assertEquals(200, local("GET", "/health", name = "second"))
            }
            android.util.Log.i("ServiceProbe", "six warm calls ms=" + (android.os.SystemClock.elapsedRealtime() - start))
            assertEquals(201, local("POST", "/v1/notes", JSONObject().put("id", id).put("title", "Example").put("body", "text")))
            client.close()
            attach(options, packaged = true)
            assertEquals(200, local("GET", "/v1/notes/$id"))
            assertEquals(204, local("DELETE", "/v1/notes/$id?revision=1"))
            assertEquals(404, local("GET", "/v1/notes/$id"))
            client.close()
        }
    }

    @Test fun publicKotlinSession() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var activity: ProbeActivity
            scenario.onActivity { activity = it }
            fun hash(name: String) = java.security.MessageDigest.getInstance("SHA-256")
                .digest(activity.assets.open(name).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
            val codec = object : Codec<String> {
                override fun encode(value: String) = JSONObject.quote(value)
                override fun decode(json: String) = org.json.JSONTokener(json).nextValue() as String
            }
            val config = hash("moksha.json")
            val module = hash("reader.js")
            val key = java.util.UUID.randomUUID().toString()
            runBlocking {
                val started = android.os.SystemClock.elapsedRealtime()
                val timeline = mutableListOf<String>()
                fun mark(stage: String) {
                    timeline.add("$stage=${android.os.SystemClock.elapsedRealtime() - started}")
                }
                mark("open")
                // ActivityScenario blocks the test thread while Android stops/resumes
                // the Activity. Charge only those synchronous calls to the harness.
                var lifecycleMs = 0L
                fun moveTo(state: androidx.lifecycle.Lifecycle.State) {
                    val before = android.os.SystemClock.elapsedRealtime()
                    scenario.moveToState(state)
                    lifecycleMs += android.os.SystemClock.elapsedRealtime() - before
                }
                val completed = withTimeoutOrNull(45000) {
                    suspend fun openSession() = Session.open(activity, config, module)
                    val broken = runCatching { Session.open(activity, "bad", module) }
                    assertEquals(FailureCode.invalidInput, (broken.exceptionOrNull() as ClientFailure).code)
                    val pending = launch(start = CoroutineStart.UNDISPATCHED) { openSession().close() }
                    pending.cancelAndJoin()
                    val session = openSession()
                    session.use {
                        assertEquals("home", it.initial.name)
                        mark("navigation")
                        val changes = java.util.concurrent.CopyOnWriteArrayList<String>()
                        val registration = it.onSignal { event ->
                            if (event is SessionSignal.Route) changes.add(event.destination.name)
                        }
                        assertEquals("edit", it.navigate(Destination("edit")).name)
                        assertTrue(it.back())
                        registration.close()
                        assertEquals(listOf("edit", "home"), changes)
                        assertNull(it.get("notes", key, codec))
                        mark("storage")
                        val revision = it.put("notes", key, "saved", null, codec)
                        assertEquals(Document(revision, "saved"), it.get("notes", key, codec))
                        val query = Query("main", "rows", emptyMap(), "memory", emptyList(), "memory")
                        val sub = it.observe(query, Bounds(0, 3), Decoder { raw -> raw })
                        assertEquals(FeedState.Loading, sub.states.value)
                        sub.setVisibleRange(0, 4)
                        sub.close()
                        assertEquals(FeedState.Closed, sub.states.value)
                        mark("website")
                        lateinit var website: android.webkit.WebView
                        val live = session.observe(query, Bounds(0, 3), Decoder { raw -> raw })
                        withContext(Dispatchers.Main) {
                            val root = android.widget.FrameLayout(activity)
                            activity.addContentView(root, android.view.ViewGroup.LayoutParams(-1, -1))
                            session.mount("main", root, android.widget.TextView(activity), android.graphics.Color.WHITE) {}
                            fun browser(view: android.view.View): android.webkit.WebView? = when (view) {
                                is android.webkit.WebView -> view
                                is android.view.ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull {
                                    browser(view.getChildAt(it))
                                }
                                else -> null
                            }
                            val page = checkNotNull(browser(root))
                            website = page
                            serveFixture(page, """<meta name=viewport content='width=device-width'>
                                <body data-owner=first><main>Kotlin</main>
                                <button data-count=1 style="position:fixed;inset:0;width:100%;height:100%"
                                onclick="if(event.isTrusted)this.dataset.count=String(Number(this.dataset.count)+1)">Tap</button>""", start = false)
                        }
                        for (invalid in listOf("https://example.invalid/", "//other.invalid", "/\\\\other.invalid",
                            "/a\n/b", "/a#b", "/%xx", "relative", "")) {
                            assertFalse(session.loadPath("main", invalid))
                        }
                        assertFalse(session.loadPath("unknown", "/"))
                        assertTrue(session.loadPath("main", "/client-fixture"))
                        live.states.first { it is FeedState.Rows }
                        mark("long list")
                        val longList = Query("main", "longList", emptyMap(), "memory", emptyList(), "memory")
                        session.observe(longList, Bounds(0, 200)) { raw -> JSONObject(raw).getString("label") }.use { list ->
                            val all = list.states.first { state ->
                                state is FeedState.Failed || state is FeedState.Rows && state.complete
                            }
                            assertTrue("Expected a complete multi-part list", all is FeedState.Rows)
                            assertEquals((0 until 180).map(Int::toString), (all as FeedState.Rows).items.map { it.value })
                        }
                        mark("detail")
                        val detail = Query("main", "detail", mapOf("feedKey" to "b"), "memory", listOf("value"), "memory")
                        session.observe(detail, Bounds(0, 1)) { raw ->
                            JSONObject(raw).getJSONObject("value").getString("label")
                        }.use { keyed ->
                            val rows = keyed.states.first { it is FeedState.Rows } as FeedState.Rows
                            assertTrue(rows.complete)
                            assertEquals("second", rows.items.single().value)
                        }
                        assertTrue(session.verifyAccount("main"))
                        val visibility = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
                        session.onSignal { signal ->
                            if (signal is SessionSignal.Website && signal.context == "main") visibility.add(signal.visible)
                        }.use {
                            assertTrue(session.showWebsite("main", true))
                            assertFalse(session.verifyAccount("main"))
                            assertTrue(session.showWebsite("main", false))
                            assertEquals(listOf(true, false), visibility)
                        }
                        assertTrue(session.verifyAccount("main"))
                        moveTo(androidx.lifecycle.Lifecycle.State.STARTED)
                        assertEquals("2", session.actionRevision("main", "activate", "control"))
                        moveTo(androidx.lifecycle.Lifecycle.State.CREATED)
                        assertFalse(session.verifyAccount("main"))
                        moveTo(androidx.lifecycle.Lifecycle.State.RESUMED)
                        assertTrue(runCatching { session.actionRevision("main", "activate", "control") }.isFailure)
                        val checks = withContext(Dispatchers.Main) {
                            List(33) { async(start = CoroutineStart.UNDISPATCHED) { session.verifyAccount("main") } }
                                .awaitAll()
                        }
                        assertEquals(List(32) { true } + false, checks)
                        mark("action revision")
                        val parallel = List(2) { async { session.actionRevision("main", "activate", "control") } }
                        val before = parallel.awaitAll().distinct().single()
                        assertEquals("2", before)
                        val stale = Submission("main", "activate", "control", "stale", "old", "0")
                        val args = object : Codec<Unit> {
                            override fun encode(value: Unit) = "{}"
                            override fun decode(json: String) = Unit
                        }
                        val invalid = session.perform(stale, Unit, object : Codec<Unit> {
                            override fun encode(value: Unit): String = error("encoding failed")
                            override fun decode(json: String) = Unit
                        })
                        assertEquals(FailureCode.invalidInput, (runCatching { invalid.await() }.exceptionOrNull() as ClientFailure).code)
                        assertFalse(invalid.cancel())
                        assertEquals("cancelled", session.perform(stale, Unit, args).await().status)
                        assertEquals(before, session.actionRevision("main", "activate", "control"))
                        session.markReviewed(stale)
                        mark("submission")
                        val fresh = Submission("main", "activate", "control", "second", "second-try", before)
                        val operation = session.perform(fresh, Unit, args)
                        assertEquals("confirmed", operation.await().status)
                        assertTrue(operation.states.value is computer.nirvana.moksha.sdk.ActionState.Completed)
                        assertEquals("confirmed", session.lookup(fresh)?.status)
                        assertEquals("confirmed", session.markReviewed(fresh)?.status)
                        assertTrue(session.showWebsite("main", true))
                        val blocked = fresh.copy(submissionId = "revealed", attemptId = "revealed")
                        assertTrue(runCatching { session.perform(blocked, Unit, args).await() }.isFailure)
                        assertTrue(session.showWebsite("main", false))
                        assertTrue(session.verifyAccount("main"))
                        val image = java.io.File(activity.cacheDir, "test-images/picker.png")
                        image.parentFile!!.mkdirs()
                        image.outputStream().use { stream ->
                            android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
                        }
                        val uri = androidx.core.content.FileProvider.getUriForFile(activity,
                            activity.packageName + ".fixture", image)
                        suspend fun pick(change: Boolean, early: Boolean? = null) = kotlinx.coroutines.coroutineScope {
                            val request = kotlinx.coroutines.CompletableDeferred<Int>()
                            mark("picker-start")
                            withContext(Dispatchers.Main) { activity.onPick = { code -> request.complete(code) } }
                            val selection = async { runCatching { session.pickFiles(listOf("image/png")).single() } }
                            val code = request.await()
                            mark("picker-stop")
                            moveTo(androidx.lifecycle.Lifecycle.State.CREATED)
                            withContext(Dispatchers.Main) {
                                if (change) {
                                    val updated = kotlinx.coroutines.CompletableDeferred<Unit>()
                                    website.evaluateJavascript("document.body.dataset.owner='second'") { updated.complete(Unit) }
                                    updated.await()
                                }
                                assertTrue(activity.activityResultRegistry.dispatchResult(code,
                                    android.app.Activity.RESULT_OK, android.content.Intent().setData(uri)))
                            }
                            kotlinx.coroutines.yield()
                            assertFalse(selection.isCompleted)
                            val verification = CompletableDeferred<Boolean>()
                            val checkOwner: () -> Unit = {
                                launch(start = CoroutineStart.UNDISPATCHED) {
                                    verification.complete(session.verifyAccount("main"))
                                }
                                Unit
                            }
                            withContext(Dispatchers.Main) {
                                activity.starting = checkOwner.takeIf { early == true }
                                activity.resuming = checkOwner.takeIf { early == false }
                            }
                            mark("picker-resume")
                            moveTo(androidx.lifecycle.Lifecycle.State.RESUMED)
                            mark("picker-proof")
                            if (early != null) {
                                assertTrue(verification.await())
                                assertEquals("3", session.actionRevision("main", "activate", "control"))
                            }
                            selection.await().also { mark("picker-result") }
                        }
                        mark("picker")
                        val grant = pick(false).getOrThrow()
                        assertTrue(session.preview(grant, 8, 8).width > 0)
                        for (early in listOf(true, false)) {
                            val next = pick(false, early).getOrThrow()
                            assertTrue(session.preview(next, 8, 8).width > 0)
                            assertTrue(session.preview(grant, 8, 8).width > 0)
                        }
                        mark("changed owner")
                        assertTrue(pick(true).isFailure)
                        assertTrue(runCatching { session.preview(grant, 8, 8) }.isFailure)
                        image.delete()
                        mark("closing")
                        live.close()
                        val abandoned = it.observe(query, Bounds(0, 1), Decoder { raw -> raw })
                        it.close()
                        assertEquals(FeedState.Closed, abandoned.states.value)
                    }
                    assertTrue(session.closed)
                    mark("reopen")
                    openSession().use { assertEquals("saved", it.get("notes", key, codec)?.value) }
                    true
                }
                val elapsed = android.os.SystemClock.elapsedRealtime() - started
                check(completed == true && elapsed <= 45000 && elapsed - lifecycleMs <= 15000) {
                    "Kotlin session took ${elapsed}ms including ${lifecycleMs}ms in ActivityScenario. Stages $timeline"
                }
            }
        }
    }
}
