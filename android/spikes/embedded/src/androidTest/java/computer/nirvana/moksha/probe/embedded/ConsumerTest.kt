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
            if (node.isVisibleToUser && node.text?.toString() == label) return node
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

    @Test fun restoreKotlin() = restore("app.moksha.a60fa5234f656724ee233.dev")
    @Test fun restoreJava() = restore("app.moksha.a1ac3f3111d4e6ee72ac5.dev")
}
