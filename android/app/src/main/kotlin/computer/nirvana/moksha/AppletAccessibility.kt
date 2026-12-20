package computer.nirvana.moksha

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView

/** Foreground applet controls only. Never issue two activations for one service request. */
internal class AppletAccessibility(
    private val web: WebView,
    val provider: AccessibilityNodeProvider,
    private val activated: () -> Unit,
    private val current: () -> Boolean
) : AccessibilityNodeProvider() {
    override fun createAccessibilityNodeInfo(id: Int) = provider.createAccessibilityNodeInfo(id)
    override fun findFocus(focus: Int) = provider.findFocus(focus)
    override fun findAccessibilityNodeInfosByText(text: String, id: Int) =
        provider.findAccessibilityNodeInfosByText(text, id)
    override fun addExtraDataToAccessibilityNodeInfo(id: Int, info: AccessibilityNodeInfo, key: String, args: Bundle?) =
        provider.addExtraDataToAccessibilityNodeInfo(id, info, key, args)

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        if (action != AccessibilityNodeInfo.ACTION_CLICK) return provider.performAction(id, action, args)
        if (!current()) return false
        val target = provider.createAccessibilityNodeInfo(id) ?: return false
        if (target.isEditable) return provider.performAction(id, action, args)
        if (!target.isEnabled || !target.isVisibleToUser || !target.isClickable) return false
        // Chromium can acknowledge a virtual click without an event. Dispatch one touch to
        // this node, synchronously, without moving keyboard focus or scheduling a later key.
        val visible = Rect()
        if (!web.getLocalVisibleRect(visible)) return false
        val origin = IntArray(2)
        web.getLocationOnScreen(origin)
        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        bounds.offset(-origin[0], -origin[1])
        if (!bounds.intersect(visible) || !current()) return false
        val now = SystemClock.uptimeMillis()
        fun send(kind: Int): Boolean {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), kind,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            return try { web.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        if (!send(MotionEvent.ACTION_DOWN)) return false
        if (!current()) {
            send(MotionEvent.ACTION_CANCEL)
            return false
        }
        if (!send(MotionEvent.ACTION_UP)) return false
        if (current()) activated()
        return true
    }
}
