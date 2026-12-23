package computer.nirvana.moksha.probe.embedded

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/** Only the disposable APKs built by the consumer gate may be targeted. */
class ConsumerTest {
    private val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    private fun waitFor(message: String, check: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < until) {
            if (check()) return
            SystemClock.sleep(100)
        }
        error(message)
    }

    private fun screen(id: String, label: String, tap: Boolean = false) {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            // Only report validation stages from the synthetic conformance fixtures.
            val stage = node.text?.toString()
            if (label == "Ready" && node.isVisibleToUser && stage != null &&
                stage.matches(Regex("Failed [a-zA-Z-]{1,40}( [a-zA-Z-]{0,40})?"))) {
                error("Toolkit fixture: $stage")
            }
            if (node.isVisibleToUser && listOf(node.text, node.contentDescription).any { text ->
                    text?.toString()?.lineSequence()?.any { it.equals(label, ignoreCase = true) || it.split(", ").contains(label) } == true
                }) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it) }?.let { return it }
            return null
        }
        waitFor("Missing $label in $id") {
            val root = ui.rootInActiveWindow?.takeIf { it.packageName?.toString() == id }
                ?: ui.windows.firstNotNullOfOrNull { window -> window.root?.takeIf { it.packageName?.toString() == id } }
                ?: return@waitFor false
            var item = find(root) ?: return@waitFor false
            if (!tap) return@waitFor true
            while (!item.isClickable) item = item.parent ?: return@waitFor false
            item.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun toolkit(id: String) {
        check(InstrumentationRegistry.getArguments().getString("samples") == "disposable")
        shell("am force-stop $id")
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n $id/applet.MainActivity")
        if (id.endsWith(".lite.dev")) screen("computer.nirvana.moksha.dev", "Allow", true)
        screen(id, "Ready")
        screen(id, "Not bookmarked")
        screen(id, "Toggle bookmark", true)
        screen(id, "Bookmark: confirmed")
        screen(id, "View website", true)
        screen(id, "Remove bookmark")
        screen(id, "Return to applet", true)
        screen(id, "Bookmark: confirmed")
        shell("input keyevent KEYCODE_HOME")
    }

    @Test fun flutterReader() = toolkit("app.moksha.a36196a1dbc1f366c17f5.dev")
    @Test fun flutterLiteReader() = toolkit("app.moksha.a36196a1dbc1f366c17f5.lite.dev")
    @Test fun reactNativeReader() = toolkit("app.moksha.af9026f23082b010c4f93.dev")
    @Test fun reactNativeLiteReader() = toolkit("app.moksha.af9026f23082b010c4f93.lite.dev")

    private fun restore(id: String) {
        check(InstrumentationRegistry.getArguments().getString("samples") == "disposable")
        val launch = "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n $id/applet.MainActivity"
        shell("am force-stop $id")
        shell(launch)
        if (id.endsWith(".lite.dev")) screen("computer.nirvana.moksha.dev", "Allow", true)
        screen(id, "Open notebook", true)
        screen(id, "Notebook")
        val pid = shell("pidof $id")
        check(pid.isNotEmpty())
        shell("input keyevent KEYCODE_HOME")
        waitFor("Sample stayed foreground") { ui.rootInActiveWindow?.packageName?.toString()?.let { it != id } == true }
        // The home screen can appear before Android receives onSaveInstanceState.
        waitFor("Sample did not finish saving its task") {
            shell("dumpsys activity activities").split("* Hist").drop(1).any { state ->
                state.substringBefore('\n').contains("$id/applet.MainActivity ") &&
                    state.contains("mHaveState=true") && state.contains("state=STOPPED")
            }
        }
        // Keep the task and its saved state. A force-stop would discard both.
        waitFor("Old sample process survived") {
            shell("am kill $id")
            shell("pidof $id").isEmpty()
        }
        shell(launch)
        screen(id, "Notebook")
        check(shell("pidof $id").let { it.isNotEmpty() && it != pid })
        screen(id, "Back to reader", true)
        screen(id, "Open notebook")
        screen(id, "Ready")
        shell("input keyevent KEYCODE_HOME")
    }

    private val runtime = "computer.nirvana.moksha.dev"
    private val samples = listOf("app.moksha.a60fa5234f656724ee233", "app.moksha.a1ac3f3111d4e6ee72ac5")

    private fun launchSample(id: String) {
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n $id/applet.MainActivity")
    }

    @Test fun missingRuntime() {
        check(InstrumentationRegistry.getArguments().getString("samples") == "disposable")
        check(shell("pm path $runtime").isEmpty())
        for (base in samples) {
            val lite = "$base.lite.dev"
            shell("am force-stop $lite")
            launchSample(lite)
            screen(lite, "Install Moksha (Dev) to use this app. If you already have it, update it.")
            screen(lite, "Cancel", true)
            screen(lite, "Reconnect")
            val standalone = "$base.dev"
            shell("am force-stop $standalone")
            launchSample(standalone)
            screen(standalone, "Ready")
        }
    }

    @Test fun runtimeDeath() {
        check(InstrumentationRegistry.getArguments().getString("samples") == "disposable")
        for (base in samples) {
            val id = "$base.lite.dev"
            shell("am force-stop $id")
            launchSample(id)
            screen(runtime, "Allow", true)
            screen(id, "Ready")
        }
        // Two independent application processes have live windows in one service.
        val pid = shell("pidof $runtime")
        check(pid.isNotEmpty())
        shell("am force-stop $runtime")
        for (base in samples.reversed()) {
            val id = "$base.lite.dev"
            launchSample(id)
            screen(id, "Reconnect", true)
            screen(id, "Ready")
            check(shell("pidof $runtime").let { it.isNotEmpty() && it != pid })
        }
    }

    @Test fun independentSessions() {
        val first = "app.moksha.a06870666fafbf201b721.dev"
        val second = "app.moksha.a338ffc3a736f95b58f36.dev"
        val mode = InstrumentationRegistry.getArguments().getString("isolation")
        check(mode in listOf("standalone", "coexist", "survivor"))
        val packages = shell("pm list packages").lines()
        check(("package:computer.nirvana.moksha.dev" in packages) == (mode == "coexist"))
        check(("package:$first" in packages) == (mode != "survivor"))
        if (mode == "coexist") {
            val uids = listOf(first, second, "computer.nirvana.moksha.dev").map { id ->
                shell("pm list packages -U $id").lines().single { it.startsWith("package:$id uid:") }
                    .substringAfter("uid:").toInt()
            }
            check(uids.distinct().size == 3)
        }
        fun start(id: String) = shell("am start -W -a android.intent.action.MAIN " +
            "-c android.intent.category.LAUNCHER -f 0x10200000 -n $id/applet.MainActivity")
        fun show(id: String, signed: Boolean) {
            shell("am force-stop $id")
            val began = SystemClock.elapsedRealtime()
            start(id)
            screen(id, if (signed) "Fixture active" else "Fixture empty")
            val elapsed = SystemClock.elapsedRealtime() - began
            fun frames() = Regex("Total frames rendered: ([0-9]+)")
                .find(shell("dumpsys gfxinfo $id"))?.groupValues?.get(1)?.toLong() ?: error("Missing frames")
            ui.waitForIdle(350, 3000)
            val from = frames()
            SystemClock.sleep(2000)
            android.util.Log.i("MokshaIsolation", "$mode ${if (id == first) "kotlin" else "java"} readyMs=$elapsed idleFrames=${frames()-from}")
        }
        if (mode == "standalone") {
            show(first, false)
            screen(first, "Toggle bookmark", true)
            screen(first, "Bookmark: confirmed")
            screen(first, "Fixture active")
            shell("input keyevent KEYCODE_HOME")
            ui.waitForIdle(500, 4000)
        }
        show(second, false)
        if (mode != "survivor") show(first, true)
        if (mode != "standalone") return

        val rotation = shell("settings get system user_rotation").toInt()
        val locked = shell("settings get system accelerometer_rotation") == "0"
        try {
            check(ui.setRotation((rotation + 1) % 4))
            ui.waitForIdle(500, 4000)
            screen(first, "Fixture active")
            start(second)
            screen(second, "Fixture empty")
        } finally {
            try { ui.setRotation(rotation) } finally {
                if (!locked) ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
            }
        }
        ui.waitForIdle(500, 4000)
        screen(second, "Fixture empty")
        val split = "dumpsys activity service SystemUIService WMShell splitscreen"
        fun task(id: String) = Regex("ActivityRecord[^{]*\\{[^}]*" + Regex.escape("$id/applet.MainActivity") +
            " t([0-9]+)").find(shell("dumpsys activity activities"))?.groupValues?.get(1) ?: error("No sample task")
        val info = ui.serviceInfo
        val flags = info.flags
        info.flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        ui.serviceInfo = info
        val top = task(second)
        val side = task(first)
        try {
            shell("$split moveToSideStage $side 1")
            waitFor("The two samples did not enter split screen") {
                val windows = shell("dumpsys activity activities").lines()
                fun visible(id: String, task: String) = windows.any {
                    it.contains("* Task{") && it.contains("#$task ") && it.contains(":$id ") &&
                        it.contains("visible=true") && it.contains("mode=multi-window")
                }
                visible(first, side) && visible(second, top)
            }
            // Split-screen bounds can become visible before Activity recreation
            // and the new page's first feed delivery finish.
            ui.waitForIdle(750, 5000)
            screen(first, "Fixture active")
            screen(first, "Ready")
            screen(first, "Toggle bookmark", true)
            screen(first, "Bookmark: confirmed")
            screen(second, "Fixture empty")
            shell("am send-trim-memory $first RUNNING_LOW")
            shell("am send-trim-memory $second RUNNING_LOW")
            ui.waitForIdle(500, 4000)
        } finally {
            info.flags = flags
            ui.serviceInfo = info
            shell("$split exitSplitScreen $top")
        }
        start(first)
        screen(first, "Fixture active")
        start(second)
        screen(second, "Fixture empty")
    }

    @Test fun restoreLiteKotlin() = restore("app.moksha.a60fa5234f656724ee233.lite.dev")
    @Test fun restoreLiteJava() = restore("app.moksha.a1ac3f3111d4e6ee72ac5.lite.dev")
    @Test fun restoreKotlin() = restore("app.moksha.a60fa5234f656724ee233.dev")
    @Test fun restoreJava() = restore("app.moksha.a1ac3f3111d4e6ee72ac5.dev")
}
