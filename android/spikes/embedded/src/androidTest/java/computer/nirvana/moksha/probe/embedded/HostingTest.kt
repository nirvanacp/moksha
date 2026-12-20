package computer.nirvana.moksha.probe.embedded

import android.content.Intent
import android.view.View
import android.view.MotionEvent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

class HostingTest {
    @Test fun reactStoreLifecycle() {
        val script = InstrumentationRegistry.getInstrumentation().context.assets
            .open("react.js").bufferedReader().use { it.readText() }
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var loaded: CompletableFuture<Boolean>
            scenario.onActivity { loaded = it.result }
            assertTrue(loaded.get(30, TimeUnit.SECONDS))
            val result = CompletableFuture<String>()
            scenario.onActivity {
                val page = it.layer.page
                fun poll() {
                    if (result.isDone || it.isDestroyed) return
                    page.evaluateJavascript("globalThis.sdkResult") { value ->
                        if (value == null || value == "null") page.postDelayed({ poll() }, 50)
                        else result.complete(org.json.JSONTokener(value).nextValue().toString())
                    }
                }
                page.evaluateJavascript(script) { poll() }
            }
            assertEquals("passed", result.get(30, TimeUnit.SECONDS))
        }
    }

    @Test fun loadsAndUpdatesBehindOpaqueNativeScreen() {
        runPage(false)
    }

    @Test fun exercisesLocalJourneyFixtures() {
        runPage(true)
    }

    @Test fun replaceLostRenderer() {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            val loaded = CompletableFuture<Unit>()
            val gone = CompletableFuture<Unit>()
            val recovered = CompletableFuture<Unit>()
            var starts = 0
            var retirements = 0
            lateinit var layer: computer.nirvana.moksha.browser.BrowserLayer
            lateinit var old: android.webkit.WebView
            lateinit var parent: android.widget.FrameLayout
            lateinit var window: computer.nirvana.moksha.runtime.EmbeddedRuntime.Window
            scenario.onActivity { activity ->
                parent = android.widget.FrameLayout(activity)
                activity.layer.root.addView(parent, -1, -1)
                window = computer.nirvana.moksha.runtime.EmbeddedRuntime(endpointConfig("main"), emptySet())
                    .attach(activity, "recovery")
                layer = window.mount(
                    "main", parent, android.widget.TextView(activity), android.graphics.Color.WHITE,
                    configure = { web ->
                        starts++
                        check(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE))
                        androidx.webkit.WebViewCompat.setProfile(web, "renderer-probe")
                        web.settings.blockNetworkLoads = true
                        web.webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onReceivedTitle(view: android.webkit.WebView, title: String?) {
                                if (title == "First") loaded.complete(Unit)
                                if (title == "Recovered") recovered.complete(Unit)
                            }
                        }
                    },
                    retire = { retirements++ }, onLost = { gone.complete(Unit) },
                    recover = { it.loadData("<title>Recovered</title>", "text/html", "utf-8") }
                )
                old = layer.page
                old.loadData("<title>First</title>", "text/html", "utf-8")
            }
            loaded.get(15, TimeUnit.SECONDS)
            scenario.onActivity {
                window.reveal("main", true)
                check(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.GET_WEB_VIEW_RENDERER))
                check(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.WEB_VIEW_RENDERER_TERMINATE))
                val renderer = checkNotNull(androidx.webkit.WebViewCompat.getWebViewRenderProcess(old))
                check(renderer !== androidx.webkit.WebViewCompat.getWebViewRenderProcess(it.layer.page))
                check(renderer.terminate())
            }
            gone.get(15, TimeUnit.SECONDS)
            scenario.onActivity {
                assertFalse(layer.available)
                assertEquals(1, retirements)
                assertEquals(1, starts)
                assertEquals(1, layer.root.childCount)
                assertEquals(View.VISIBLE, layer.root.getChildAt(0).visibility)
                assertTrue(it.layer.available)
                val matches = arrayListOf<View>()
                parent.findViewsWithText(matches, "Try again", View.FIND_VIEWS_WITH_TEXT)
                val retry = matches.filterIsInstance<android.widget.Button>().single()
                retry.performClick()
                retry.performClick()
                assertTrue(layer.page !== old)
                assertFalse(layer.page.isFocusable)
            }
            recovered.get(15, TimeUnit.SECONDS)
            scenario.onActivity {
                assertEquals(2, starts)
                window.close()
                assertEquals(0, parent.childCount)
                assertEquals(2, retirements)
            }
        }
    }

    @Test fun revealResumeAndRecreate() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val original = ui.serviceInfo
        val filtered = ui.serviceInfo.apply {
            flags = flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS.inv()
        }
        ui.serviceInfo = filtered
        try {
            verifyCoveredBrowser(ui)
        } finally {
            ui.serviceInfo = original
        }
    }

    private fun verifyCoveredBrowser(ui: android.app.UiAutomation) {
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            lateinit var ready: CompletableFuture<Boolean>
            scenario.onActivity { ready = it.result }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
            val state = CompletableFuture<String>()
            val painted = CompletableFuture<Unit>()
            scenario.onActivity {
                assertFalse(it.layer.page.isFocusable)
                it.layer.reveal(true)
                assertTrue(it.layer.page.isFocusable)
                assertEquals(View.GONE, it.layer.root.getChildAt(1).visibility)
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity {
                it.layer.reveal(false)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    it.layer.page.importantForAccessibility)
                it.layer.page.evaluateJavascript(
                    "button.style.cssText='position:fixed;inset:0;width:100%;height:100%';" +
                        "setTimeout(() => { append(); document.title='Resumed' }, 80)", null)
                it.layer.page.postVisualStateCallback(2, object : android.webkit.WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) { painted.complete(Unit) }
                })
            }
            painted.get(10, TimeUnit.SECONDS)
            tapCenter(scenario)
            SystemClock.sleep(400) // Allow any leaked click to reach the renderer.
            val tree = (1..60).firstNotNullOfOrNull {
                ui.rootInActiveWindow?.takeIf { node -> node.packageName == "computer.nirvana.moksha.probe.embedded.dev" }
                    ?: run { SystemClock.sleep(50); null }
            } ?: error("No active probe accessibility window")
            check(tree.findAccessibilityNodeInfosByText("40 rows, saved once").isNotEmpty())
            fun hasBrowser(node: android.view.accessibility.AccessibilityNodeInfo): Boolean {
                if (node.className == "android.webkit.WebView") return true
                return (0 until node.childCount).any { node.getChild(it)?.let(::hasBrowser) == true }
            }
            assertFalse(hasBrowser(tree))
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (!state.isDone && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity {
                    it.layer.page.evaluateJavascript(
                        "list.childElementCount === 60 ? writes : null"
                    ) { value -> if (value != "null") state.complete(value) }
                }
                SystemClock.sleep(50)
            }
            assertEquals("1", state.get(1, TimeUnit.SECONDS))
            lateinit var previous: ProbeActivity
            scenario.onActivity { previous = it }
            scenario.recreate()
            scenario.onActivity {
                assertTrue(previous.layer.closed)
                assertEquals(null, previous.layer.root.parent)
                previous.layer.close()
                assertEquals(1, previous.retirements)
                assertFalse(it.layer.closed)
                ready = it.result
            }
            assertTrue(ready.get(30, TimeUnit.SECONDS))
        }
    }

    private fun tapCenter(activity: ActivityScenario<ProbeActivity>) {
        val point = IntArray(2)
        activity.onActivity {
            val page = it.layer.page
            page.getLocationOnScreen(point)
            point[0] += page.width / 2
            point[1] += page.height / 2
        }
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                point[0].toFloat(), point[1].toFloat(), 0)
            try { InstrumentationRegistry.getInstrumentation().sendPointerSync(event) }
            finally { event.recycle() }
        }
    }

    private fun runPage(journeys: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launch = Intent(context, ProbeActivity::class.java).putExtra("journeys", journeys)
        ActivityScenario.launch<ProbeActivity>(launch).use { activity ->
            lateinit var outcome: CompletableFuture<Boolean>
            lateinit var picker: CompletableFuture<Unit>
            activity.onActivity {
                outcome = it.result
                picker = it.pickerReady
            }
            if (journeys) {
                picker.get(10, TimeUnit.SECONDS)
                tapCenter(activity)
            }
            assertTrue(outcome.get(30, TimeUnit.SECONDS))
        }
    }
}
