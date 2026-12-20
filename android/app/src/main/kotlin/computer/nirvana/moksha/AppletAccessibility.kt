package computer.nirvana.moksha

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView
import org.json.JSONObject

/** Foreground applet controls only. Never issue two activations for one service request. */
internal class AppletAccessibility(
    private val web: WebView,
    val provider: AccessibilityNodeProvider,
    private val begin: () -> (Boolean) -> Unit,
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
        if (!target.isClickable || target.rangeInfo != null) return provider.performAction(id, action, args)
        val label = target.contentDescription?.toString()?.takeIf { it.isNotBlank() } ?: target.text?.toString()
        if (label.isNullOrBlank() || label.length > 2048) return false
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
            finish(clicked == "true" && current())
        }
        return true
    }

    private companion object {
        val ACTIVATE = """
            (box, name) => {
                const viewport = window.visualViewport;
                const scale = devicePixelRatio * viewport.scale;
                const [l,t,r,b] = box.map(n => n / scale);
                const norm = s => (s || '').trim().replace(/\s+/g, ' ');
                const selector = 'button,a[href],input,summary,[role],[tabindex]';
                const matches = new Set();
                for (const fy of [.5,.1,.9]) for (const fx of [.5,.1,.9]) {
                    const hit = document.elementFromPoint(l + (r-l)*fx, t + (b-t)*fy);
                    const el = hit?.closest(selector);
                    if (!(el instanceof HTMLElement) || el.matches(':disabled,[aria-disabled=true],[inert],input[type=range]')) continue;
                    const refs = (el.getAttribute('aria-labelledby') || '').trim().split(/\s+/).slice(0,16);
                    const labelled = refs.map(id => document.getElementById(id)?.textContent).join(' ').trim();
                    const text = labelled || el.getAttribute('aria-label') || el.labels?.[0]?.innerText ||
                        el.innerText.trim() || el.querySelector('img[alt]')?.alt || el.value || el.title;
                    if (norm(text) !== norm(name)) continue;
                    const rect = el.getBoundingClientRect();
                    const edges = [Math.max(0,rect.left), Math.max(0,rect.top),
                        Math.min(viewport.width,rect.right), Math.min(viewport.height,rect.bottom)];
                    if (edges.every((v,i) => Math.abs(v*scale-box[i]) <= 4)) matches.add(el);
                }
                if (matches.size !== 1) return false;
                const [target] = matches;
                if (!target.isConnected) return false;
                target.click();
                return true;
            }
        """.trimIndent()
    }
}
