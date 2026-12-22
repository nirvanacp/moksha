package computer.nirvana.moksha.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.function.Supplier

/**
 * The stack of full-screen pages over Moksha and the applet: the notices, service
 * connections and "Create a new applet". Only the top page is shown. A live page is rebuilt when the host sends new launcher data, so it stays current.
 */
class Pages internal constructor(context: Context) {
    private class Entry(
        val tag: String,
        val build: Supplier<View?>,
        val back: Runnable?,
        val live: Boolean
    ) {
        lateinit var view: View
    }

    @JvmField val root: FrameLayout
    @JvmField var onChanged: Runnable? = null
    private val stack: MutableList<Entry> = ArrayList<Entry>()

    init {
        root = FrameLayout(context)
        root.setVisibility(View.GONE)
    }

    /**
     * Shows a page on top. A page with the same tag is replaced in place. `back` runs on system
     * Back or the header's Back; null pops the page.
    */
    fun push(tag: String, build: Supplier<View?>, back: Runnable?, live: Boolean) {
        val entry = Entry(tag, build, back, live)
        val existing = index(tag)
        if (existing >= 0) {
            root.removeView(stack.get(existing).view)
            stack.removeAt(existing)
        }
        val view = build.get() ?: run { show(); return }
        entry.view = view
        stack.add(entry)
        root.addView(entry.view, FrameLayout.LayoutParams(-1, -1))
        show()
    }

    fun remove(tag: String?) {
        val index = index(tag)
        if (index < 0) return
        root.removeView(stack.get(index).view)
        stack.removeAt(index)
        show()
    }

    fun top(): String? {
        return if (stack.isEmpty()) null else stack.get(stack.size - 1).tag
    }

    private fun pop() {
        if (stack.isEmpty()) return
        val top = stack.removeAt(stack.size - 1)
        root.removeView(top.view)
        show()
    }

    /** System Back: runs the top page's back action. Returns false when no page is open. */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        val top = stack.get(stack.size - 1)
        if (top.back != null) top.back.run()
        else pop()
        return true
    }

    /** Rebuilds every live page from current data; a live page whose build returns null is closed. */
    fun refresh() {
        for (entry in ArrayList<Entry>(stack)) {
            if (!entry.live) continue
            val fresh = entry.build.get()
            if (fresh == null) {
                root.removeView(entry.view)
                stack.remove(entry)
                continue
            }
            val at = root.indexOfChild(entry.view)
            root.removeView(entry.view)
            entry.view = fresh
            root.addView(
                fresh,
                if (at < 0) root.getChildCount() else at,
                FrameLayout.LayoutParams(-1, -1)
            )
        }
        show()
    }

    /** Rebuilds every page, live or not, for a theme change. */
    fun rebuildAll() {
        root.removeAllViews()
        for (entry in stack.toList()) {
            val view = entry.build.get()
            if (view == null) {
                stack.remove(entry)
                continue
            }
            entry.view = view
            root.addView(entry.view, FrameLayout.LayoutParams(-1, -1))
        }
        show()
    }

    fun clear() {
        stack.clear()
        root.removeAllViews()
        show()
    }

    private fun index(tag: String?): Int {
        for (i in stack.indices) if (stack.get(i).tag == tag) return i
        return -1
    }

    private fun show() {
        onChanged?.run()
        for (i in stack.indices) stack.get(i).view.setVisibility(if (i == stack.size - 1) View.VISIBLE else View.GONE)
        root.setVisibility(if (stack.isEmpty()) View.GONE else View.VISIBLE)
        // A screen reader reads only the top page, not Home or the applet under it.
        if (root.getParent() !is ViewGroup) return
        val parent = root.getParent() as ViewGroup
        val below =
            if (stack.isEmpty()) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        for (i in 0..<parent.getChildCount()) {
            val child = parent.getChildAt(i)
            if (child === root) break
            child.setImportantForAccessibility(below)
        }
    }
}
