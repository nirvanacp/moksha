package computer.nirvana.moksha.probe.embedded

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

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
            if (node.isVisibleToUser && (node.text?.toString()?.trim() == label ||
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
            if (label == "Runtime baseline") find("Skip")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            SystemClock.sleep(50)
        }
        error("Dev did not display $label")
    }

    private fun click(label: String) {
        var item = await(label)
        while (!item.isClickable) item = checkNotNull(item.parent)
        check(item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Could not click $label" }
    }

    @Test fun referenceFeedRoundTrip() {
        shell("am force-stop $dev")
        check(shell("pidof $dev").isBlank())
        val start = SystemClock.elapsedRealtime()
        shell("am start -W -n $dev/computer.nirvana.moksha.MainActivity")
        click("Runtime baseline")
        val opened = SystemClock.elapsedRealtime()
        await("ready 5000")
        val bounds = android.graphics.Rect()
        await("Inspect row 1").getBoundsInScreen(bounds)
        check(!bounds.isEmpty)
        val ready = SystemClock.elapsedRealtime()
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        await("Confirmed row 1")
        val confirmed = SystemClock.elapsedRealtime()
        Log.i("MokshaBaseline", "coldMs=${ready-start} openMs=${ready-opened} confirmMs=${confirmed-ready}")
    }
}
