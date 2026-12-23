package computer.nirvana.moksha

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView
import org.json.JSONObject

/** Foreground applet controls only. Never issue two activations for one service request. */
internal class AppletAccessibility(
    private val web: WebView,
    val provider: AccessibilityNodeProvider,
    private val begin: () -> (Boolean) -> Boolean,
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
        if (!target.isEnabled || !target.isVisibleToUser) return false
        if (target.isEditable) return provider.performAction(id, AccessibilityNodeInfo.ACTION_FOCUS, null)
        if (target.rangeInfo != null) return provider.performAction(id, action, args)
        val label = target.contentDescription?.toString()?.takeIf { it.isNotBlank() } ?: target.text?.toString()
        if (label.isNullOrBlank() || label.length > 2048) return provider.performAction(id, action, args)
        val visible = Rect()
        if (!web.getLocalVisibleRect(visible)) return false
        val origin = IntArray(2)
        web.getLocationOnScreen(origin)
        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        bounds.offset(-origin[0], -origin[1])
        if (!bounds.intersect(visible) || !current()) return false
        // The renderer resolves and clicks the same element in one task. A touch at the
        // centre of a stale accessibility rectangle could instead land on an overlay.
        val box = "[${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}]"
        val finish = begin()
        web.evaluateJavascript("($ACTIVATE)($box,${JSONObject.quote(label)})") { clicked ->
            val active = finish(clicked == "true" && target.isClickable && current())
            // An explicit miss is safe to delegate. An exception or lost reply could
            // follow a successful click, so never retry those or grant on a fallback.
            if (active && clicked != "true" && clicked != "null" && current()) {
                val live = provider.createAccessibilityNodeInfo(id) ?: return@evaluateJavascript
                val before = Rect()
                val after = Rect()
                target.getBoundsInScreen(before)
                live.getBoundsInScreen(after)
                if (live != target || !live.isEnabled || !live.isVisibleToUser || before != after ||
                    live.className != target.className || live.text?.toString() != target.text?.toString() ||
                    live.contentDescription?.toString() != target.contentDescription?.toString()) return@evaluateJavascript
                if (clicked == "false") provider.performAction(id, action, args)
                else clicked?.toIntOrNull()?.takeIf { it in 0..8 }?.let { openPicker(bounds, it) }
            }
        }
        return true
    }

    // Browser pickers require a real input event. Use only the visible point verified
    // by the renderer, never a coordinate supplied by a page or a second click.
    private fun openPicker(bounds: Rect, sample: Int) {
        val fractions = floatArrayOf(.5f, .1f, .9f)
        val x = bounds.left + bounds.width() * fractions[sample % 3]
        val y = bounds.top + bounds.height() * fractions[sample / 3]
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { if (!web.dispatchTouchEvent(event)) return } finally { event.recycle() }
        }
    }

    private companion object {
        val ACTIVATE = """
            (box, name) => {
                const viewport = window.visualViewport;
                const scale = devicePixelRatio * viewport.scale;
                const [l,t,r,b] = box.map(n => n / scale);
                const norm = s => String(s ?? '').trim().replace(/\s+/g, ' ');
                const selector = 'button,a[href],input,select,summary,[role],[tabindex]';
                const matches = new Map();
                const checked = new Map();
                // Reject unrelated containers before reading labels. A fixed button can
                // cover thousands of descendants in the scrolling content below it.
                const fits = el => {
                    if (!checked.has(el)) {
                        const rect = el.getBoundingClientRect();
                        const edges = [Math.max(0,rect.left), Math.max(0,rect.top),
                            Math.min(viewport.width,rect.right), Math.min(viewport.height,rect.bottom)];
                        checked.set(el, edges.every((v,i) => Math.abs(v*scale-box[i]) <= 4));
                    }
                    return checked.get(el);
                };
                let sample = -1, covered = false;
                for (const fy of [.5,.1,.9]) for (const fx of [.5,.1,.9]) {
                    ++sample;
                    const stack = document.elementsFromPoint(l + (r-l)*fx, t + (b-t)*fy);
                    const hit = stack[0];
                    const el = hit?.onclick ? hit : hit?.closest(selector);
                    if (stack.slice(1,17).some(n => n !== el && !n.contains(hit) && fits(n) &&
                        norm(n.getAttribute('aria-label') || n.innerText) === norm(name))) covered = true;
                    if (!(el instanceof HTMLElement) || matches.has(el) || !fits(el) || el.matches(':disabled,[aria-disabled=true],[inert],input[type=range]')) continue;
                    const refs = (el.getAttribute('aria-labelledby') || '').trim().split(/\s+/).slice(0,16);
                    const labelled = refs.map(id => document.getElementById(id)?.textContent).join(' ').trim();
                    const text = labelled || el.getAttribute('aria-label') || el.labels?.[0]?.innerText ||
                        el.innerText.trim() || el.querySelector('img[alt]')?.alt || el.value || el.title;
                    const option = el.selectedOptions?.[0]?.text;
                    if (norm(text) !== norm(name) && !(option && norm(name).includes(norm(option)))) continue;
                    matches.set(el,sample);
                }
                if (matches.size > 1) return null;
                if (!matches.size) return covered ? null : false;
                const [[target,point]] = matches;
                if (!target.isConnected) return null;
                if (target.matches('select,input:is([type=file],[type=date],[type=color],[type=time],[type=month],[type=week],[type=datetime-local])')) return point;
                target.click();
                return true;
            }
        """.trimIndent()
    }
}
