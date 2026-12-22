package computer.nirvana.moksha

import android.content.Intent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserActionsTest {
    @Test fun validateFullBatchBeforeDispatch() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val received = mutableListOf<String>()
            val target = object : View(runner.targetContext) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    received.add("touch-${event.actionMasked}")
                    return true
                }

                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    received.add("key-${event.action}-${event.keyCode}")
                    return true
                }
            }
            target.layout(0, 0, 300, 300)
            val tap = JSONObject().put("type", "tap").put("x", 5).put("y", 6)
            val enter = JSONObject().put("type", "key").put("key", "Enter")
            val refused = listOf(
                JSONObject().put("type", "tap").put("x", -1).put("y", 5),
                JSONObject().put("type", "text").put("text", "x".repeat(Input.TEXT_MAX + 1)),
                JSONObject().put("type", "key").put("key", "v").put("modifiers", JSONArray().put("Control"))
            )
            for (event in refused) {
                try {
                    Input.dispatch(target, JSONArray().put(tap).put(event))
                    fail("Invalid batch was dispatched")
                } catch (_: Input.Refused) {
                    assertTrue(received.isEmpty())
                }
            }
            Input.dispatch(target, JSONArray().put(tap).put(enter))
            assertEquals(listOf("touch-0", "touch-1", "key-0-66", "key-1-66"), received)
        }
    }

    @Test fun handoffRequiresAnExternalDestination() {
        assertNull(Handoff.intent("file:///placeholder"))
        assertNull(Handoff.intent("content://example/placeholder"))
        assertNull(Handoff.intent("javascript:void(0)"))
        val link = requireNotNull(Handoff.intent("https://example.org/path"))
        assertEquals(Intent.ACTION_VIEW, link.action)
        assertTrue(link.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(link.component)
        assertNull(link.selector)
    }
}
