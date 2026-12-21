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
            if (label.startsWith("Factory ") || label == "Example" || label == "Runtime baseline" || label.startsWith("Notes ")) find("Skip")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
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
        await("Example")
        shell("am start -W -n $manager -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT sample")
        await("This doesn't contain a website link")
        click("Close")
        ui.waitForIdle(500, 5000)
        await("Example")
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
        await("Example")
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
            await("Example")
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
            await("Example")
        }
    }

    @Test fun readerAccessibilityActivation() {
        val button = freshReaderButton()
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await("Links checked")
    }

    @Test fun readerKeyboardActivation() {
        pressEnter(freshReaderButton())
        await("Links checked")
    }

    private fun pressEnter(button: AccessibilityNodeInfo) {
        check(button.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (button.refresh() && !button.isFocused && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50)
        }
        check(button.isFocused)
        if (button.isEditable) {
            // Wait for the input connection and keyboard transition before sending the key.
            ui.waitForIdle(500, 5000)
            check(button.refresh() && button.isFocused && button.isEditable)
        }
        shell("input keyevent KEYCODE_ENTER")
    }

    private fun pressGo() {
        val info = ui.serviceInfo
        val old = info.flags
        try {
            info.flags = old or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            ui.serviceInfo = info
            val deadline = SystemClock.elapsedRealtime() + 5000
            var found = false
            val previous = android.graphics.Rect()
            var stableSince = 0L
            while (SystemClock.elapsedRealtime() < deadline) {
                val keyboard = ui.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                if (keyboard != null) {
                    found = true
                    fun go(node: AccessibilityNodeInfo): Boolean {
                        if (node.isVisibleToUser && (node.text?.toString().equals("Go", true) ||
                            node.contentDescription?.toString().equals("Go", true))) {
                            val bounds = android.graphics.Rect()
                            node.getBoundsInScreen(bounds)
                            // The IME exposes keys during its slide-in animation.
                            if (bounds.isEmpty) return false
                            if (bounds != previous) {
                                previous.set(bounds)
                                stableSince = SystemClock.elapsedRealtime()
                                return false
                            }
                            if (SystemClock.elapsedRealtime() - stableSince < 500) return false
                            tap(bounds)
                            return true
                        }
                        for (i in 0 until node.childCount) if (node.getChild(i)?.let { go(it) } == true) return true
                        return false
                    }
                    if (keyboard.root?.let { go(it) } == true) return
                }
                SystemClock.sleep(100)
            }
            error("No Go key, keyboard shown=$found")
        } finally {
            info.flags = old
            ui.serviceInfo = info
        }
    }

    @Test fun keyboardAndServicePicker() {
        shell("am force-stop $dev")
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        await("Runtime baseline")
        ui.waitForIdle(350, 5000)
        click("Runtime baseline")
        await("Hidden key blocked")
        var blocked = await("Blocked row")
        while (!blocked.isClickable) blocked = checkNotNull(blocked.parent)
        check(find("No activation") == null)
        blocked.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        await("No activation")
        val plain = await("Plain handler")
        check(plain.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Plain click rejected, clickable=${plain.isClickable}" }
        await("Plain activated")
        val select = await("Choose type")
        check(select.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Select rejected, role=${select.className}" }
        click("New type")
        await("Type changed")
        val targets = listOf("Choose document", "Choose document", "Document link", "Document checkbox",
            "Document tab", "Custom document", "Document menu item", "Redirect focus", "Covered row", "Wrapped link", "Scrolled row", "Submit with Enter", "Submit with Enter")
        for ((index, label) in targets.withIndex()) {
            ui.waitForIdle(350, 5000)
            var button = await(label)
            val role = button.className
            while (!button.isClickable && !button.isEditable) {
                button = checkNotNull(button.parent) { "No clickable ancestor at $index for $label ($role)" }
            }
            if (index == targets.lastIndex - 1) {
                check(!button.isFocused) { "Editor was already focused" }
                check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val focusDeadline = SystemClock.elapsedRealtime() + 5000
                while (!button.refresh() || !button.isFocused) {
                    check(SystemClock.elapsedRealtime() < focusDeadline) { "Editor did not receive focus" }
                    SystemClock.sleep(50)
                }
                pressGo()
            } else if (index == 0 || button.isEditable) pressEnter(button)
            else check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Failed click on $label" }
            val until = SystemClock.elapsedRealtime() + 10000
            while (ui.rootInActiveWindow?.packageName?.toString()?.endsWith(".documentsui") != true) {
                check(SystemClock.elapsedRealtime() < until) {
                    val state = listOf("Choosing $label", "USER_ACTION_REQUIRED", "Wrong target", "Picker failed",
                        "Unexpected result").firstOrNull { find(it) != null } ?: "no request"
                    "Picker did not open at $index for $label ($state)"
                }
                SystemClock.sleep(100)
            }
            // The IME can consume Back after a keyboard submission. Only
            // dismiss again if DocumentsUI still owns the foreground window.
            fun pickerOpen() = ui.rootInActiveWindow?.packageName?.toString()?.endsWith(".documentsui") == true
            ui.waitForIdle(350, 5000)
            check(pickerOpen())
            shell("input keyevent KEYCODE_BACK")
            val closing = SystemClock.elapsedRealtime() + 2000
            while (pickerOpen() && SystemClock.elapsedRealtime() < closing) SystemClock.sleep(100)
            if (pickerOpen()) shell("input keyevent KEYCODE_BACK")
            await("Reuse blocked ${index + 1} $label")
        }
        click("Show website")
        await("Example Domain")
        ui.waitForIdle(500, 5000)
        click("Done")
        await("Covered request blocked")
    }

    private fun freshReaderButton(): AccessibilityNodeInfo {
        shell("am force-stop $dev")
        check(shell("pidof $dev").isBlank())
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        await("Example")
        ui.waitForIdle(500, 5000)
        click("Example")
        await("Learn more")
        ui.waitForIdle(500, 5000)
        var button = await("Check links")
        while (button.className?.toString() != "android.widget.Button") {
            button = checkNotNull(button.parent) { "Expected a native accessibility button role" }
        }
        check(find("Links checked") == null)
        check(button.isEnabled && button.isClickable)
        return button
    }

    @Test fun windowSwitchAndRotation() {
        val manager = "$dev/computer.nirvana.moksha.MainActivity"
        bundledReader()
        val initial = ui.rootInActiveWindow.windowId
        val rotation = shell("settings get system user_rotation").trim().toInt()
        val locked = shell("settings get system accelerometer_rotation").trim() == "0"
        val displays = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(android.hardware.display.DisplayManager::class.java)
        fun actual() = displays.getDisplay(android.view.Display.DEFAULT_DISPLAY).rotation
        val start = actual()
        fun rotate(to: Int) {
            check(ui.setRotation(to))
            val until = SystemClock.elapsedRealtime() + 10000
            while (actual() != to) {
                check(SystemClock.elapsedRealtime() < until) { "Display did not rotate to $to" }
                SystemClock.sleep(50)
            }
            ui.waitForIdle(500, 5000)
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
        }
        fun landscape(): Boolean {
            val bounds = android.graphics.Rect()
            ui.rootInActiveWindow.getBoundsInScreen(bounds)
            check(!bounds.isEmpty)
            return bounds.width() > bounds.height()
        }
        // Rotation is reported by Display before the app window finishes relayout.
        fun awaitLayout(expected: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 10000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
                val root = ui.rootInActiveWindow
                if (root?.windowId == initial && root.packageName.toString() == dev && landscape() == expected) return
                SystemClock.sleep(100)
            }
            error("Original window did not resize, expected landscape=$expected")
        }
        val initialLandscape = landscape()
        try {
            rotate((start + 1) % 4)
            await("Links checked")
            awaitLayout(!initialLandscape)
            check(ui.rootInActiveWindow.windowId == initial)
            rotate(start)
            awaitLayout(initialLandscape)
            await("Links checked")
            shell("am start -W -n $manager")
            await("Example")
            check(ui.rootInActiveWindow.windowId != initial)
            click("Example")
            await("Links checked")
            check(ui.rootInActiveWindow.windowId == initial)
            shell("input keyevent KEYCODE_BACK")
            await("Example")
            click("Settings, tab, 5 of 5")
            click("Appearance")
            await("Light theme. Crisp white")
            shell("input keyevent KEYCODE_BACK")
            await("No account needed. Your settings stay on this phone.")
        } finally {
            try { rotate(rotation) } finally {
                if (!locked) check(ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE))
            }
        }
    }

    @Test fun geckoReader() {
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        var tile = await("Example")
        while (!tile.isLongClickable) tile = checkNotNull(tile.parent)
        check(tile.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        click("Runtime")
        click("GeckoView")
        await("Switch Example to GeckoView?")
        click("Switch")
        ui.waitForIdle(500, 5000)
        check(await("GeckoView").isSelected)
        // Relaunch to exercise the saved choice and a fresh browser process.
        shell("am force-stop $dev")
        bundledReader()
    }

    @Test fun generatedHostedConsumers() {
        for (name in listOf("Factory vanilla", "Factory react")) {
            shell("am force-stop $dev")
            shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
            await(name)
            ui.waitForIdle(350, 5000)
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            val tile = android.graphics.Rect()
            await(name).getBoundsInScreen(tile)
            check(!tile.isEmpty)
            tap(tile)
            try {
                await("Links")
            } catch (timeout: IllegalStateException) {
                val state = listOf(name, "Loading…", "Open detail", "No links on this page.", "Retry", "Skip")
                    .firstOrNull { find(it) != null }
                error("Hosted consumer $name did not show Links, last recognized state=$state")
            }
            val link = await("Open detail")
            check(link.isVisibleToUser && link.isEnabled)
            ui.waitForIdle(350, 5000)
            click("Open detail")
            await("Detail loaded")
            ui.waitForIdle(350, 5000)
            shell("input keyevent KEYCODE_BACK")
            await("Open detail")
        }
    }

    @Test fun bundledReader() {
        shell("am force-stop $dev")
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        await("Example")
        ui.waitForIdle(350, 5000)
        click("Example")
        await("Links")
        await("Learn more")
        ui.waitForIdle(350, 5000)
        val bounds = android.graphics.Rect()
        await("Check links").getBoundsInScreen(bounds)
        check(!bounds.isEmpty)
        tap(bounds)
        await("Links checked")
        await("Learn more")
    }

    @Test fun localServiceRecovery() {
        val name = checkNotNull(InstrumentationRegistry.getArguments().getString("fixtureName"))
        check(Regex("Notes [a-f0-9]{8}").matches(name))
        for (expected in listOf("Created note", "Recovered note")) {
            shell("am force-stop $dev")
            check(shell("pidof $dev").isBlank())
            shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
            await(name)
            ui.waitForIdle(350, 5000)
            val start = SystemClock.elapsedRealtime()
            val tile = android.graphics.Rect()
            await(name).getBoundsInScreen(tile)
            check(!tile.isEmpty)
            tap(tile)
            try {
                await(expected)
            } catch (timeout: IllegalStateException) {
                val state = listOf("Connecting", "Reading", "Writing", "Startup deadline", "Startup trap", "Check mismatch", "Read mismatch",
                    "Service error", "Created note", "Recovered note", name).firstOrNull { find(it) != null }
                val active = ui.rootInActiveWindow?.packageName?.toString() == dev
                val running = shell("pidof $dev").isNotBlank()
                error("Expected $expected, state=$state, active=$active, running=$running")
            }
            Log.i("MokshaService", "coldMs=" + (SystemClock.elapsedRealtime() - start))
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
