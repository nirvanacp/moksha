package computer.nirvana.moksha.settings

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.FrameLayout
import computer.nirvana.moksha.R
import java.util.function.Predicate

/** Each tab retains a home and a stack of lazily created pages. */
class Nav(private val content: FrameLayout, private val builder: Builder, private val listener: Listener) {
    enum class Tab(@JvmField val home: Route.Name, @JvmField val label: String, @JvmField val icon: Int) {
        APPLETS(Route.Name.Main, "Applets", R.drawable.ns_grid),
        DATA(Route.Name.Data, "Data", R.drawable.ns_database),
        PROJECTS(Route.Name.Projects, "Projects", R.drawable.ns_branch),
        ASSISTANT(Route.Name.Assistant, "Assistant", R.drawable.ns_sparkle),
        YOU(Route.Name.You, "Settings", R.drawable.ns_settings)
    }

    fun interface Builder { fun build(route: Route): View }
    fun interface Listener { fun changed() }

    private class Entry(val route: Route) {
        var view: View? = null
        var scrollY = 0
        var stale = false
        var title = route.name.title
    }

    private val stacks = Tab.entries.associateWith { mutableListOf(Entry(Route.of(it.home))) }
    private var active = Tab.APPLETS
    private val stack get() = stacks.getValue(active)
    private var shown: View? = null

    fun tab() = active
    fun top() = top(active)
    fun top(of: Tab) = stacks.getValue(of).last().route
    fun depth() = stack.size
    fun modal() = top().modal()
    fun backLabel() = stack.getOrNull(stack.lastIndex - 1)?.title
    fun title(title: String?) { if (title != null) stack.last().title = title }
    fun show() = display(0)

    fun push(route: Route) {
        if (top() == route) return
        save()
        stack.add(Entry(route))
        display(1)
    }

    fun open(target: Tab, route: Route) {
        save()
        active = target
        if (route == stack.first().route) clearToHome()
        else if (route != top()) stack.add(Entry(route))
        show()
    }

    private fun clearToHome() = stack.subList(1, stack.size).clear()

    fun select(target: Tab) {
        if (target != active) {
            save()
            active = target
        } else if (stack.size == 1) {
            (stack.first().view?.tag as? Kit.Page)?.scroll?.smoothScrollTo(0, 0)
            return
        } else clearToHome()
        show()
    }

    fun pop(): Boolean {
        if (stack.size == 1) return false
        stack.removeAt(stack.lastIndex)
        display(-1)
        return true
    }

    fun popTo(name: Route.Name): Boolean {
        val index = stack.indexOfLast { it.route.name == name }
        if (index < 0) return false
        if (index == stack.lastIndex) return true
        stack.subList(index + 1, stack.size).clear()
        display(-1)
        return true
    }

    fun replace(route: Route) {
        if (stack.size == 1) return push(route)
        stack[stack.lastIndex] = Entry(route)
        show()
    }

    fun has(target: Tab, match: Predicate<Route>) = stacks.getValue(target).asReversed().any { match.test(it.route) }

    fun drop(target: Tab, match: Predicate<Route>) {
        val entries = stacks.getValue(target)
        val previous = entries.last()
        entries.subList(1, entries.size).removeIf { match.test(it.route) }
        if (active == target && previous !== entries.last()) display(-1)
    }

    fun back(): Boolean {
        if (pop()) return true
        if (active == Tab.APPLETS) return false
        select(Tab.APPLETS)
        return true
    }

    fun restore(target: Tab, vararg routes: Route) {
        save()
        active = target
        clearToHome()
        for (route in routes) {
            if (route != stack.first().route && route != top()) stack.add(Entry(route))
        }
        show()
    }

    fun refresh() {
        save()
        for (entries in stacks.values) for (entry in entries) entry.stale = true
        show()
    }

    private fun save() {
        val entry = stack.last()
        val page = entry.view?.tag as? Kit.Page ?: return
        entry.scrollY = page.scroll.scrollY
    }

    private fun display(direction: Int) {
        val entry = stack.last()
        val previous = shown
        val next = entry.view?.takeUnless { entry.stale } ?: builder.build(entry.route).also {
            entry.view = it
            entry.stale = false
        }
        val scroll = (next.tag as? Kit.Page)?.scroll
        val position = entry.scrollY
        if (scroll != null && scroll.scrollY != position) {
            scroll.post { if (shown === next) scroll.scrollTo(0, position) }
        }
        // A departing editor stays attached during the slide. Retire its IME before
        // another screen takes focus so Back cannot be consumed by the old editor.
        if (previous !== next) {
            previous?.findFocus()?.takeIf { it.onCheckIsTextEditor() }?.let { editor ->
                ViewCompat.getWindowInsetsController(editor)?.hide(WindowInsetsCompat.Type.ime())
                editor.clearFocus()
            }
        }
        shown = next
        if (next.parent !== content) {
            (next.parent as? ViewGroup)?.removeView(next)
            content.addView(next, FrameLayout.LayoutParams(-1, -1))
        }
        if (previous !== next) {
            transition(previous, next, direction)
            ViewCompat.setAccessibilityPaneTitle(next, entry.title)
        }
        listener.changed()
    }

    private fun transition(previous: View?, next: View, direction: Int) {
        // A second Back or a tab change can interrupt either half of a slide.
        for (index in content.childCount - 1 downTo 0) {
            val child = content.getChildAt(index)
            child.animate().cancel()
            child.translationX = 0f
            if (child !== next && child !== previous) content.removeViewAt(index)
        }
        next.visibility = View.VISIBLE
        if (previous == null) return
        if (direction == 0 || !ValueAnimator.areAnimatorsEnabled() || content.width == 0) {
            content.removeView(previous)
            return
        }
        val width = content.width * if (content.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
        val moving = if (direction > 0) next else previous
        moving.bringToFront()
        moving.translationX = if (direction > 0) width else 0f
        moving.animate().translationX(if (direction > 0) 0f else width).setDuration(200).withEndAction {
            if (shown === next) {
                previous.translationX = 0f
                content.removeView(previous)
            }
        }.start()
    }
}
