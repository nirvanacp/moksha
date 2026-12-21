package computer.nirvana.moksha.probe.embedded

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import computer.nirvana.moksha.runtime.LaunchCache
import computer.nirvana.moksha.runtime.LaunchQuery
import computer.nirvana.moksha.runtime.OwnerGate
import org.json.JSONArray
import org.json.JSONObject

class BaselineTest {
    private val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val dev = "computer.nirvana.moksha.dev"

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun find(label: String): AccessibilityNodeInfo? {
        val root = ui.rootInActiveWindow ?: return null
        if (root.packageName?.toString() != dev) return null
        // WebView exposes virtual children but does not implement Android text search.
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (label == "Choose type" && node.isVisibleToUser &&
                (node.className?.toString() == "android.widget.Spinner" ||
                    node.text?.toString()?.contains("Current type") == true)) return node
            if (label == "Cache sample" && node.isVisibleToUser &&
                node.text?.toString()?.matches(Regex("Replay [0-9]+")) == true) return node
            if (label == "Work sample" && node.isVisibleToUser &&
                node.text?.toString()?.matches(Regex("Work( [0-9]+){7}")) == true) return node
            if (node.isVisibleToUser && (node.text?.toString()?.trim() == label ||
                    (label == "Submit with Enter" && node.isEditable && node.className?.toString() == "android.widget.EditText") ||
                    node.contentDescription?.toString()?.trim() == label)) return node
            for (i in 0 until minOf(node.childCount, 24)) {
                val child = node.getChild(i) ?: continue
                visit(child)?.let { return it }
            }
            return null
        }
        return visit(root)
    }

    private fun await(label: String): AccessibilityNodeInfo {
        val until = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < until) {
            find(label)?.let { return it }
            if (label.startsWith("Factory ") || label == "The applet includes its runtime. You can use it independently." || label == "Runtime baseline" || label.startsWith("Notes ")) find("Skip")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            SystemClock.sleep(50)
        }
        error("Dev did not display $label")
    }

    private fun click(label: String) {
        val deadline = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < deadline) {
            // The incoming screen can replace a label while walking to its clickable parent.
            var item = find(label)
            while (item != null && !item.isClickable) item = item.parent
            if (item != null && item.refresh() && item.isVisibleToUser && item.isEnabled && item.isClickable) {
                check(item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Could not click $label" }
                return
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            SystemClock.sleep(50)
        }
        error("Missing clickable control for $label")
    }

    // gfxinfo uses the monotonic clock. Completed frames include unrelated animations.
    private fun frameDurations(start: Long): List<Long> {
        var intended = -1
        var completed = -1
        return shell("dumpsys gfxinfo $dev framestats").lineSequence().mapNotNull { line ->
            val fields = line.split(',')
            if (fields.first() == "Flags") {
                intended = fields.indexOf("IntendedVsync")
                completed = fields.indexOf("FrameCompleted")
            }
            if (fields.first() != "0") return@mapNotNull null
            val begin = fields.getOrNull(intended)?.toLongOrNull() ?: return@mapNotNull null
            val end = fields.getOrNull(completed)?.toLongOrNull() ?: return@mapNotNull null
            if (begin >= start && end > begin && end <= System.nanoTime()) end - begin else null
        }.toList()
    }

    private fun tap(bounds: android.graphics.Rect) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.injectInputEvent(event, true)) } finally { event.recycle() }
        }
    }

    // Compose can expose a separate label child under the selected tab.
    private fun selectedTab(label: String): AccessibilityNodeInfo {
        var item = await(label)
        while (!item.isSelected && !item.isClickable) {
            item = checkNotNull(item.parent) { "Missing selected state for $label" }
        }
        check(item.isSelected) { "Wrong selection for $label" }
        return item
    }

    @Test fun managerIntentsAndAppearance() {
        val manager = "$dev/computer.nirvana.moksha.MainActivity"
        shell("am start -W -n $manager")
        await("The applet includes its runtime. You can use it independently.")
        shell("am start -W -n $manager -a android.intent.action.SEND -t application/json --es android.intent.extra.TEXT sample")
        await("Hosted bundles are retired. Install a Standalone or Lite APK from the developer. Your earlier data stays on this device.")
        click("Close")
        ui.waitForIdle(500, 5000)
        await("The applet includes its runtime. You can use it independently.")
        val settings = "Settings, tab, 5 of 5"
        val tabs = listOf("Data, tab, 2 of 5", "Factory, tab, 3 of 5", "Assistant, tab, 4 of 5")
        for (tab in tabs) {
            click(tab)
            ui.waitForIdle(500, 5000)
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            selectedTab(tab)
            if (tab.startsWith("Data,")) await("What lives on this phone and what is running.")
        }
        click("Report a problem")
        await("New issue")
        shell("input keyevent KEYCODE_BACK")
        await("Report a problem")
        click(settings)
        click("Appearance")
        click("Data, tab, 2 of 5")
        click(settings)
        await("Solarized theme. Warm cream, Cardinal red")
        val selected = selectedTab(settings)
        val home = selected.actionList.single { it.label?.toString() == "Return to Settings home" }
        check(selected.performAction(home.id))
        await("No account needed. Your settings stay on this phone.")
        click("Applets, tab, 1 of 5")
        await("The applet includes its runtime. You can use it independently.")
        val themes = listOf("Light theme. Crisp white", "Dimmed theme. Soft dark slate",
            "Dark theme. True black for OLED", "Solarized theme. Warm cream, Cardinal red")
        for (theme in themes) {
            ui.waitForIdle(300, 5000)
            click(settings)
            click("Appearance")
            click(theme)
            ui.waitForIdle(500, 5000)
            val item = await(theme)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                check(item.stateDescription?.toString() == "Selected") { "Theme selection missing for $theme" }
            }
            shell("input keyevent KEYCODE_BACK")
            await("No account needed. Your settings stay on this phone.")
            click("Applets, tab, 1 of 5")
            await("The applet includes its runtime. You can use it independently.")
            click("Search")
            await("Search by applet, setting, servelet or repository name.")
            ui.waitForIdle(300, 5000)
            fun search(query: String) {
                val input = checkNotNull(ui.rootInActiveWindow.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
                check(input.packageName.toString() == dev && input.isEditable)
                val args = android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                }
                check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }
            search("zzznomatch")
            await("No results")
            search("solarized")
            await("1 result")
            click("Clear search")
            await("Search by applet, setting, servelet or repository name.")
            click("Back to Applets")
            await("The applet includes its runtime. You can use it independently.")
        }
    }

    @Test fun referenceFeedRoundTrip() {
        shell("am force-stop $dev")
        check(shell("pidof $dev").isBlank())
        val start = SystemClock.elapsedRealtime()
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        await("Runtime baseline")
        click("Runtime baseline")
        val opened = SystemClock.elapsedRealtime()
        await("ready 5000")
        val bounds = android.graphics.Rect()
        await("Inspect row 1").getBoundsInScreen(bounds)
        check(!bounds.isEmpty)
        val frameStart = System.nanoTime()
        val ready = SystemClock.elapsedRealtime()
        if (InstrumentationRegistry.getArguments().getString("accessibility") == "1") {
            check(find("Confirmed row 1") == null)
            click("Inspect row 1")
        } else tap(bounds)
        await("Confirmed row 1")
        val confirmed = SystemClock.elapsedRealtime()
        SystemClock.sleep(150)
        val frames = frameDurations(frameStart)
        if (InstrumentationRegistry.getArguments().getString("measureWork") == "1") {
            Log.i("MokshaWork", await("Work sample").text.toString())
        }
        if (InstrumentationRegistry.getArguments().getString("measureCache") == "1") compareLaunchCache()
        check(frames.isNotEmpty()) { "No completed Dev frames after input" }
        Log.i("MokshaBaseline", "coldMs=${ready-start} openMs=${ready-opened} confirmMs=${confirmed-ready} frames=${frames.size} longestNs=${frames.max()}")
    }

    // Disposable, hash-checked reference Dev install. Only file size is read.
    private fun compareLaunchCache() {
        val file = "files/applets/runtime-baseline/store"
        val size = shell("run-as $dev find $file -name *.json -exec stat -c %s {} +").trim().substringBefore(" ").toLong()
        check(size > 0)
        shell("am force-stop $dev")
        check(shell("pidof $dev").isBlank())
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        await("Runtime baseline")
        click("Runtime baseline")
        val replay = await("Cache sample").text.toString()
        val app = java.util.UUID.randomUUID().toString()
        val gate = OwnerGate("local", "main", "https://example.com", "account") {}
        val query = LaunchQuery("launch", "1", false, setOf("title"))
        val rows = JSONArray().apply { repeat(32) { put(JSONObject().put("title", "Item $it")) } }
        fun openCache() = LaunchCache(InstrumentationRegistry.getInstrumentation().targetContext, app, gate)
        val start = System.nanoTime()
        openCache().use { check(it.save(query, null, "1", rows, null)) }
        val written = System.nanoTime()
        val restored = openCache().use { checkNotNull(it.read(query, null)) }
        val read = System.nanoTime()
        check(restored.getJSONArray("rows").toString() == rows.toString())
        Log.i("MokshaCache", "$replay $size ${(written-start)/1000} ${(read-written)/1000}")
    }
}
