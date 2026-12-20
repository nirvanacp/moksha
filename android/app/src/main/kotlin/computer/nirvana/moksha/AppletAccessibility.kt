package computer.nirvana.moksha

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView

/** Foreground applet buttons only. Use one semantic activation, never click and then retry. */
internal class AppletAccessibility(
    private val web: WebView,
    val provider: AccessibilityNodeProvider,
    private val current: () -> Boolean
) : AccessibilityNodeProvider() {
    private var sequence = 0

    fun cancel() { sequence++ }

    override fun createAccessibilityNodeInfo(id: Int) = provider.createAccessibilityNodeInfo(id)
    override fun findFocus(focus: Int) = provider.findFocus(focus)
    override fun findAccessibilityNodeInfosByText(text: String, id: Int) =
        provider.findAccessibilityNodeInfosByText(text, id)
    override fun addExtraDataToAccessibilityNodeInfo(id: Int, info: AccessibilityNodeInfo, key: String, args: Bundle?) =
        provider.addExtraDataToAccessibilityNodeInfo(id, info, key, args)

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        val ticket = ++sequence
        if (action != AccessibilityNodeInfo.ACTION_CLICK) return provider.performAction(id, action, args)
        if (!current()) return false
        val target = provider.createAccessibilityNodeInfo(id) ?: return false
        if (target.className?.toString() != "android.widget.Button" || target.isEditable || target.isCheckable) {
            return provider.performAction(id, action, args)
        }
        if (!target.isEnabled || !target.isVisibleToUser || !target.isClickable) return false
        // WebView may accept ACTION_CLICK without a DOM event. Request input focus and verify
        // the exact same virtual control before dispatching Enter, without guessing coordinates.
        if (!target.isFocused && !provider.performAction(id, AccessibilityNodeInfo.ACTION_FOCUS, null)) return false
        val until = SystemClock.uptimeMillis() + 500
        fun activate() {
            if (sequence != ticket || !current() || SystemClock.uptimeMillis() > until) return
            val node = provider.createAccessibilityNodeInfo(id) ?: return
            if (node != target || node.isEditable || node.isCheckable || !node.isEnabled || !node.isClickable || !node.isVisibleToUser ||
                node.className != target.className || node.text?.toString() != target.text?.toString() ||
                node.contentDescription?.toString() != target.contentDescription?.toString()) return
            if (!node.isFocused || !web.hasFocus()) {
                web.postOnAnimation { activate() }
                return
            }
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0)
            web.dispatchKeyEvent(down)
            web.dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
        }
        web.postOnAnimation { activate() }
        return true
    }
}
