package computer.nirvana.moksha

import android.graphics.Rect
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClientPolicyTest {
    @Test fun nativeFallbackRequiresAnExplicitCurrentMiss() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var response = "false"
            var active = true
            var clicks = 0
            var grants = 0
            val web = object : WebView(instrumentation.targetContext) {
                override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
                    callback?.onReceiveValue(response)
                }
            }
            try {
                web.layout(0, 0, 300, 300)
                val node = AccessibilityNodeInfo.obtain().apply {
                    text = "Fallback"
                    isClickable = true
                    isEnabled = true
                    isVisibleToUser = true
                    setBoundsInScreen(Rect(0, 0, 100, 100))
                }
                val delegate = object : AccessibilityNodeProvider() {
                    override fun createAccessibilityNodeInfo(id: Int) = node
                    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
                        assertEquals(42, id)
                        assertEquals(AccessibilityNodeInfo.ACTION_CLICK, action)
                        clicks++
                        return true
                    }
                }
                val provider = AppletAccessibility(web, delegate, {
                    { confirmed -> if (confirmed) grants++; active }
                }, { true })
                fun click() = assertTrue(provider.performAction(42, AccessibilityNodeInfo.ACTION_CLICK, null))
                click()
                assertEquals(1, clicks)
                assertEquals(0, grants)
                active = false
                click()
                active = true
                response = "null"
                click()
                response = "true"
                click()
                assertEquals(1, clicks)
                assertEquals(1, grants)
            } finally {
                web.destroy()
            }
        }
    }

    @Test fun onlyInitialUnmodifiedActivationKeysCount() {
        fun key(code: Int, repeat: Int = 0, meta: Int = 0) =
            KeyEvent(1, 1, KeyEvent.ACTION_DOWN, code, repeat, meta)
        assertTrue(key(KeyEvent.KEYCODE_ENTER).isActivationKey(true))
        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER).isActivationKey(false))
        assertTrue(key(KeyEvent.KEYCODE_SPACE).isActivationKey(false))
        assertFalse(key(KeyEvent.KEYCODE_SPACE).isActivationKey(true))
        assertFalse(key(KeyEvent.KEYCODE_ENTER, 1).isActivationKey(false))
        assertFalse(key(KeyEvent.KEYCODE_ENTER, meta = KeyEvent.META_CTRL_ON).isActivationKey(false))
        assertFalse(key(KeyEvent.KEYCODE_TAB).isActivationKey(false))
        assertFalse(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER).isActivationKey(false))
    }

    @Test fun copyHonorsExactLimitAcrossBuffers() {
        val data = ByteArray(65537) { it.toByte() }
        val output = ByteArrayOutputStream()
        Fetcher.copy(data.inputStream(), output, data.size.toLong())
        assertArrayEquals(data, output.toByteArray())
        output.reset()
        try {
            Fetcher.copy(data.inputStream(), output, 65536L)
            fail("Oversize download accepted")
        } catch (_: IOException) {
            assertTrue(output.size() <= 65536)
        }
    }

    @Test fun serviceRequiresAnHttpsOrigin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = ServiceClient(context, Files(context)) { fail("Unexpected service request") }
        try {
            for (url in listOf("http://example.org", "https://example.org/a", "https://example.org/?a")) {
                assertEquals("Enter an HTTPS origin without a path, query, or credentials.",
                    client.save("probe", "service", url, ""))
            }
            assertEquals("Enter a token for the new address.",
                client.save("probe", "service", "https://example.org", ""))
        } finally {
            client.close()
        }
    }
}
