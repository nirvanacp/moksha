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
        val until = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < until) {
            if (check()) return
            SystemClock.sleep(100)
        }
        error(message)
    }

    private fun screen(id: String, label: String, tap: Boolean = false) {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && node.text?.toString()?.lineSequence()?.any { it == label } == true) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it) }?.let { return it }
            return null
        }
        waitFor("Missing $label in $id") {
            val root = ui.rootInActiveWindow ?: return@waitFor false
            if (root.packageName?.toString() != id) return@waitFor false
            var item = find(root) ?: return@waitFor false
            if (!tap) return@waitFor true
            while (!item.isClickable) item = item.parent ?: return@waitFor false
            item.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun restore(id: String) {
        check(InstrumentationRegistry.getArguments().getString("samples") == "disposable")
        val launch = "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-f 0x10200000 -n $id/applet.MainActivity"
        shell("am force-stop $id")
        shell(launch)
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

    @Test fun independentSessions() {
        val first = "app.moksha.a06870666fafbf201b721.dev"
        val second = "app.moksha.a338ffc3a736f95b58f36.dev"
        val mode = InstrumentationRegistry.getArguments().getString("isolation")
        check(mode in listOf("standalone", "coexist", "survivor"))
        val packages = shell("pm list packages").lines()
        check(("package:computer.nirvana.moksha.dev" in packages) == (mode == "coexist"))
        check(("package:$first" in packages) == (mode != "survivor"))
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
        if (mode == "standalone") start(second)
        if (mode != "standalone") return

        val rotation = shell("settings get system user_rotation").toInt()
        val locked = shell("settings get system accelerometer_rotation") == "0"
        try {
            check(ui.setRotation((rotation + 1) % 4))
            ui.waitForIdle(500, 4000)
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
            shell("am send-trim-memory $first RUNNING_LOW")
            shell("am send-trim-memory $second RUNNING_LOW")
            ui.waitForIdle(500, 4000)
        } finally {
            shell("$split exitSplitScreen $top")
        }
        start(first)
        screen(first, "Fixture active")
        start(second)
        screen(second, "Fixture empty")
    }

    @Test fun restoreKotlin() = restore("app.moksha.a60fa5234f656724ee233.dev")
    @Test fun restoreJava() = restore("app.moksha.a1ac3f3111d4e6ee72ac5.dev")
}
