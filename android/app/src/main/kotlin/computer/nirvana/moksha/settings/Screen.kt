package computer.nirvana.moksha.settings

import android.app.Activity
import android.content.Context
import computer.nirvana.moksha.settings.data.Data
import computer.nirvana.moksha.settings.data.Previews
import computer.nirvana.moksha.settings.screens.AddScreens
import computer.nirvana.moksha.ui.Ui

/** Window-scoped dependencies for a manager page. Never retain these in a process singleton. */
class Screen internal constructor(
    @JvmField val context: Context,
    @JvmField val activity: Activity,
    @JvmField val data: Data,
    @JvmField val nav: Nav,
    private val ui: Ui,
    @JvmField val previews: Previews,
    @JvmField val flow: AddScreens.Flow
) {
    @JvmField val actions = ui.actions
    @JvmField val prefs = previews.prefs()

    fun push(route: Route) = nav.push(route)
    fun push(name: Route.Name) = nav.push(Route.of(name))
    fun open(tab: Nav.Tab, route: Route) = nav.open(tab, route)
    fun back() { nav.pop() }
    fun refresh() = nav.refresh()
    fun title(title: String?) = nav.title(title)
    fun backLabel() = nav.backLabel() ?: "Back"
    fun ui() = ui
}
