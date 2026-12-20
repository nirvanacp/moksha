package computer.nirvana.moksha.settings

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.isVisible
import computer.nirvana.moksha.settings.data.GitLive
import computer.nirvana.moksha.settings.data.HostData
import computer.nirvana.moksha.settings.data.Previews
import computer.nirvana.moksha.settings.screens.AddScreens
import computer.nirvana.moksha.ui.Ui
import org.json.JSONObject

/** The manager window owns its navigation, pending link and install flow. */
class SettingsApp(private val activity: Activity, private val ui: Ui) {
    private val previews = Previews(activity)
    private val data = HostData(activity, ui, previews)
    private val flow = AddScreens.Flow()
    private var fontScale = activity.resources.configuration.fontScale
    private var shown = false
    private var pendingLink: Pair<String?, String?>? = null
    private val updates = Runnable { liveChanged() }

    @JvmField val root = FrameLayout(Brand.themed(activity))
    private val column = LinearLayout(root.context)
    private val content = FrameLayout(root.context)
    private var screen: Screen
    private val nav = Nav(content, ::buildScreen, ::changed)
    private var tabBar = TabBar(root.context, nav::select)

    init {
        root.setBackgroundColor(Brand.PAGE)
        content.setBackgroundColor(Brand.PAGE)
        column.orientation = LinearLayout.VERTICAL
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(tabBar.view, LinearLayout.LayoutParams(-1, -2))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        screen = Screen(root.context, activity, data, nav, ui, previews, flow)
        GitLive.get().listen(updates)
    }

    private fun buildScreen(route: Route): View = Screens.build(screen, route)

    fun destroy() {
        shown = false
        GitLive.get().stopListening(updates)
    }

    private fun liveChanged() {
        if (!shown) return
        val top = nav.top().name
        // Rebuilding the screen would discard text the user is still entering.
        if (top == Route.Name.SignIn || top == Route.Name.DeviceCode ||
            top == Route.Name.AddApplet && activity.currentFocus is EditText) changed()
        else nav.refresh()
    }

    fun nav() = nav
    fun data() = data

    fun render() {
        root.visibility = View.VISIBLE
        if (shown) return refresh()
        shown = true
        data.invalidate()
        nav.show()
        if (!previews.welcomed()) nav.push(Route.of(Route.Name.Welcome))
        pendingLink?.let { (page, id) ->
            pendingLink = null
            openLink(page, id)
        }
    }

    fun openLink(page: String?, appletId: String?) {
        if (!shown) {
            pendingLink = page to appletId
            return
        }
        if (nav.top().name == Route.Name.Welcome) return
        val applet = appletId?.let { data.applet(it) }
        when {
            page == "report" -> nav.restore(Nav.Tab.ASSISTANT,
                Route.of(Route.Name.AssistantDraft).applet(if (applet != null) appletId else null))
            page == "updates" -> nav.restore(Nav.Tab.APPLETS, Route.of(Route.Name.Updates))
            applet != null -> {
                nav.restore(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(appletId))
                if (page == "version") applet.entry?.let { changeVersion(it) }
            }
            else -> nav.restore(Nav.Tab.APPLETS)
        }
    }

    fun refresh() {
        data.invalidate()
        if (shown) nav.refresh()
    }

    fun hide() { root.visibility = View.GONE }
    fun visible() = root.isVisible
    fun back() = visible() && shown && (AddScreens.back(screen) || nav.back())

    fun configurationChanged() {
        if (activity.resources.configuration.fontScale != fontScale) rebuild()
    }

    fun rebuild() {
        root.setBackgroundColor(Brand.PAGE)
        content.setBackgroundColor(Brand.PAGE)
        Brand.applySystemBars(activity)
        fontScale = activity.resources.configuration.fontScale
        val themed = Brand.themed(activity)
        screen = Screen(themed, activity, data, nav, ui, previews, flow)
        column.removeView(tabBar.view)
        tabBar = TabBar(themed, nav::select)
        column.addView(tabBar.view, LinearLayout.LayoutParams(-1, -2))
        if (shown) nav.refresh() else changed()
    }

    fun progress(message: String?) = AddScreens.progress(screen, message)
    fun repositoryApplets(command: JSONObject) = AddScreens.repositoryApplets(screen, command)
    fun review(command: JSONObject) = AddScreens.review(screen, command)
    fun installed(command: JSONObject) = AddScreens.installed(screen, command)
    fun error(message: String?) = AddScreens.error(screen, message)
    fun addFromRepository(repository: String?) = AddScreens.open(screen, repository, null)

    fun changeVersion(entry: JSONObject) {
        AddScreens.changeVersion(screen, Ui.repositoryInput(entry.optString("sourceKind"),
            Ui.str(entry, "repository")), entry.optString("appletId"))
    }

    fun showsUpdates() = visible() && nav.tab() == Nav.Tab.APPLETS && nav.top().name == Route.Name.Updates
    fun context(): Context = screen.context

    private fun changed() {
        tabBar.select(nav.tab())
        tabBar.view.isVisible = !nav.modal()
        val count = data.applets().count { it.update != null }
        tabBar.badge(Nav.Tab.APPLETS, count, if (count == 1) "update" else "updates")
        tabBar.badge(Nav.Tab.FACTORY, data.factoryBadge(), "need you")
    }
}
