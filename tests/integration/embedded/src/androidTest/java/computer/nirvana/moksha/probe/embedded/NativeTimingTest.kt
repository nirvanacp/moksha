package computer.nirvana.moksha.probe.embedded

import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/** Opt-in Dev measurement on fresh, disposable Kotlin clients with a deterministic local page. */
class NativeTimingTest {
    private val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val service = "computer.nirvana.moksha.dev"
    private val apps = listOf("app.moksha.a60fa5234f656724ee233.dev", "app.moksha.a60fa5234f656724ee233.lite.dev")
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun await(id: String, label: String): Rect {
        fun find(node: AccessibilityNodeInfo): Rect? {
            if (node.isVisibleToUser && node.text?.toString().equals(label, true)) {
                return Rect().also { node.getBoundsInScreen(it) }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it) }?.let { return it }
            return null
        }
        val end = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < end) {
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            ui.rootInActiveWindow?.takeIf { it.packageName?.toString() == id }?.let { find(it) }?.let { return it }
            SystemClock.sleep(16)
        }
        error("Missing $label in disposable $id")
    }

    private fun touch(rect: Rect, distance: Int = 0) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rect.centerX().toFloat(), y.toFloat(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        val start = rect.centerY() - distance / 2
        send(MotionEvent.ACTION_DOWN, start)
        if (distance != 0) for (i in 1..10) {
            SystemClock.sleep(16)
            send(MotionEvent.ACTION_MOVE, start + distance * i / 10)
        }
        send(MotionEvent.ACTION_UP, start + distance)
    }

    private fun open(id: String) {
        shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $id/applet.MainActivity")
    }

    private fun sample(id: String, stage: String, milliseconds: Long) {
        android.util.Log.i("NativeTiming", "$id $stage $milliseconds")
    }

    // Only read the disposable app's numeric frame markers. Keep shell and
    // accessibility response time separate from the application's own frames.
    private fun frames(id: String, stages: List<String>) {
        val pid = shell("pidof $id")
        check(pid.matches(Regex("[0-9]+")))
        val deadline = SystemClock.elapsedRealtime() + 5000
        val rows = mutableMapOf<String, Long>()
        do {
            val buffer = shell("logcat --pid=$pid -d -v raw -s MokshaFixtureFrame:I")
            for (line in buffer.lines()) {
                val match = Regex("""(rows|resume|tap[0-9]+) ([0-9]+)""").matchEntire(line.trim())
                match?.let { rows[it.groupValues[1]] = it.groupValues[2].toLong() }
            }
            if (rows.keys.containsAll(stages)) break
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        for (stage in stages) sample(id, if (stage.startsWith("tap")) "tapFrame" else stage + "Frame",
            checkNotNull(rows[stage]) { "Missing frame marker for $stage" })
    }

    private fun measureInterval(id: String, scroll: Boolean, duration: Long) {
        val window = Rect()
        ui.rootInActiveWindow!!.getBoundsInScreen(window)
        val ids = if (id == apps.last()) listOf(id, service) else listOf(id)
        fun cpu(pid: String): Long {
            val fields = shell("cat /proc/$pid/stat").substringAfterLast(") ").split(" ")
            return fields[11].toLong() + fields[12].toLong()
        }
        val pids = ids.map { shell("pidof $it").also { pid -> check(pid.matches(Regex("[0-9]+"))) } }
        val key = if (scroll) "scroll" else "idle"
        shell("dumpsys gfxinfo $id reset")
        val before = pids.sumOf(::cpu)
        val end = SystemClock.elapsedRealtime() + duration
        var n = 0
        while (SystemClock.elapsedRealtime() < end) {
            if (scroll) {
                check(ui.rootInActiveWindow?.packageName?.toString() == id)
                touch(window, window.height() / 3 * if (n++ % 2 == 0) -1 else 1)
            } else SystemClock.sleep(250)
        }
        sample(id, key + "CpuTicks", pids.sumOf(::cpu) - before)
        sample(id, key + "PssKiB", pids.sumOf { pid ->
            Regex("""TOTAL PSS:\s+(\d+)""").find(shell("dumpsys meminfo $pid"))!!.groupValues[1].toLong()
        })
        val frames = shell("dumpsys gfxinfo $id")
        for (label in listOf("Total frames rendered", "Janky frames")) {
            val count = Regex("$label: +([0-9]+)").find(frames)?.groupValues?.get(1)?.toLong()
            sample(id, key + label.substringBefore(" "), checkNotNull(count) { "Missing gfxinfo counter" })
        }
    }

    @Test fun pairedLatency() {
        val args = InstrumentationRegistry.getArguments()
        check(args.getString("samples") == "disposable")
        val expected = checkNotNull(args.getString("timingApks")).split(':')
        check(expected.size == 3)
        // Check all three before opening an app, granting consent or stopping a process.
        for ((index, id) in (apps + service).withIndex()) {
            val path = shell("pm path $id").removePrefix("package:")
            check(path.matches(Regex("/data/app/[A-Za-z0-9_./=~-]+/base[.]apk")))
            val digest = shell("sha256sum $path").substringBefore(' ')
            check(digest.matches(Regex("[0-9a-f]{64}")) && digest == expected[index])
        }
        val smoke = args.getString("timingSmoke") == "1"
        for (id in apps) {
            open(id)
            if (id == apps.last()) {
                await(service, "$id will use Moksha on this phone to process its own website data. Other apps’ sign-ins stay separate. You can revoke access in Moksha under Settings › Runtime.")
                touch(await(service, "Allow"))
            }
            await(id, "Fixture empty")
            shell("input keyevent KEYCODE_HOME")
        }
        repeat(if (smoke) 1 else 30) { round ->
            for (id in if (round % 2 == 0) apps else apps.reversed()) {
                shell("am force-stop $id")
                val cold = SystemClock.elapsedRealtime()
                open(id)
                await(id, "Fixture empty")
                sample(id, "coldRows", SystemClock.elapsedRealtime() - cold)
                shell("input keyevent KEYCODE_HOME")
                val stopBy = SystemClock.elapsedRealtime() + 10000
                while (shell("dumpsys activity activities").split("* Hist").drop(1).none {
                    it.substringBefore('\n').contains("$id/applet.MainActivity") && it.contains("state=STOPPED", true)
                }) {
                    check(SystemClock.elapsedRealtime() < stopBy) { "Sample did not stop before warm launch" }
                    SystemClock.sleep(100)
                }
                val warm = SystemClock.elapsedRealtime()
                open(id)
                await(id, "Fixture empty")
                sample(id, "warmRows", SystemClock.elapsedRealtime() - warm)
                SystemClock.sleep(300)
                frames(id, listOf("rows", "resume"))
                shell("input keyevent KEYCODE_HOME")
            }
        }
        for (id in apps) {
            open(id)
            var button = await(id, "Tap 0")
            repeat(if (smoke) 3 else 100) { index ->
                val start = SystemClock.elapsedRealtime()
                touch(button)
                button = await(id, "Tap " + (index + 1))
                sample(id, "tap", SystemClock.elapsedRealtime() - start)
            }
            SystemClock.sleep(300)
            frames(id, (1..(if (smoke) 3 else 100)).map { "tap$it" })
            repeat(if (smoke) 1 else 3) {
                for (scroll in listOf(true, false)) measureInterval(id, scroll, if (smoke) 2000L else 60000L)
            }
            shell("input keyevent KEYCODE_HOME")
        }
    }
}
