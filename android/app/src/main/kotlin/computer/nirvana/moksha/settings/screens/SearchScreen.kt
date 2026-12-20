package computer.nirvana.moksha.settings.screens

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.data.Copy
import java.util.function.Consumer

/**
 * Search across Moksha: installed applets, settings pages (by name and synonyms),
 * servelets and Factory repositories. Results are grouped, each with the path that leads to it.
 */
object SearchScreen {
    private fun settings() = arrayOf(
        Entry(
            "Updates",
            "Applets",
            "update upgrade new version release",
            R.drawable.ns_arrow_up,
            Brand.TILE_UPDATES,
            Nav.Tab.APPLETS,
            Route.Name.Updates
        ),
        Entry(
            "Add applet",
            "Applets",
            "add install new repository github file",
            R.drawable.ns_plus,
            Brand.TILE_APPLETS,
            Nav.Tab.APPLETS,
            Route.Name.AddApplet
        ),
        Entry(
            "Storage",
            "Data",
            "storage space size disk memory clear cache",
            R.drawable.ns_drive,
            Brand.TILE_STORAGE,
            Nav.Tab.DATA,
            Route.Name.StorageOverview
        ),
        Entry(
            "Servelets",
            "Data",
            "servelet service server backend local",
            R.drawable.ns_server,
            Brand.TILE_SERVELETS,
            Nav.Tab.DATA,
            Route.Name.Servelets
        ),
        Entry(
            "Logs",
            "Data",
            "log logs debug problem error crash",
            R.drawable.ns_list,
            Brand.TILE_LOGS,
            Nav.Tab.DATA,
            Route.Name.Logs
        ),
        Entry(
            "Diagnostics",
            "Data",
            "diagnostics health check troubleshoot",
            R.drawable.ns_stethoscope,
            Brand.TILE_LOGS,
            Nav.Tab.DATA,
            Route.Name.Diagnostics
        ),
        Entry(
            "Factory",
            "Factory",
            "factory repository repo build pull request issue",
            R.drawable.ns_branch,
            Brand.TILE_FACTORY,
            Nav.Tab.FACTORY,
            Route.Name.Factory
        ),
        Entry(
            "Assistant",
            "Assistant",
            "assistant help report feature idea",
            R.drawable.ns_sparkle,
            Brand.TILE_ASSISTANT,
            Nav.Tab.ASSISTANT,
            Route.Name.Assistant
        ),
        Entry(
            "Settings",
            "Settings",
            "preferences configuration options",
            R.drawable.ns_settings,
            Brand.TILE_RUNTIME,
            Nav.Tab.YOU,
            Route.Name.You
        ),
        Entry(
            "Git accounts",
            "Settings",
            "account sign in github login profile",
            R.drawable.ns_person,
            Brand.TILE_ABOUT,
            Nav.Tab.YOU,
            Route.Name.Account
        ),
        Entry(
            "Runtime",
            "Settings",
            "runtime moksha engine webview gecko version health",
            R.drawable.ns_cpu,
            Brand.TILE_RUNTIME,
            Nav.Tab.YOU,
            Route.Name.Runtime
        ),
        Entry(
            "Permissions",
            "Settings",
            "permissions camera microphone location notifications privacy",
            R.drawable.ns_shield,
            Brand.TILE_SITES,
            Nav.Tab.YOU,
            Route.Name.Permissions
        ),
        Entry(
            "Home screen & drawer",
            "Settings",
            "home screen launcher drawer shortcut icon",
            R.drawable.ns_home_screen,
            Brand.TILE_APPLETS,
            Nav.Tab.YOU,
            Route.Name.HomeDrawer
        ),
        Entry(
            "Developer options",
            "Settings",
            "developer options previews advanced debug",
            R.drawable.ns_code,
            Brand.TILE_DEVELOPER,
            Nav.Tab.YOU,
            Route.Name.DeveloperOptions
        ),
        Entry(
            "Appearance",
            "Settings",
            "appearance theme dark light dimmed solarized colours colors night mode",
            R.drawable.ns_contrast,
            Brand.TILE_ABOUT,
            Nav.Tab.YOU,
            Route.Name.Appearance
        ),
        Entry(
            "About",
            "Settings",
            "about version licenses moksha",
            R.drawable.ns_info,
            Brand.TILE_ABOUT,
            Nav.Tab.YOU,
            Route.Name.About
        ),
    )

    private fun appletPages() = arrayOf(
        AppletEntry(
            "Runtime",
            "runtime contexts reload restart stop running",
            R.drawable.ns_cpu,
            Brand.TILE_RUNTIME,
            Route.Name.AppletRuntime,
            null
        ),
        AppletEntry(
            "Websites & sign-in",
            "websites sites sign in signin cookies engine webview gecko profile",
            R.drawable.ns_globe,
            Brand.TILE_SITES,
            Route.Name.AppletSites,
            null
        ),
        AppletEntry(
            "Storage",
            "storage space size documents records cache",
            R.drawable.ns_drive,
            Brand.TILE_STORAGE,
            Route.Name.AppletStorage,
            null
        ),
        AppletEntry(
            "Version & channel",
            "version channel release pre-release prerelease rollback provenance",
            R.drawable.ns_tag,
            Brand.TILE_UPDATES,
            Route.Name.AppletVersion,
            null
        ),
        AppletEntry(
            "Clear data",
            "clear erase reset data",
            R.drawable.ns_database,
            Brand.TILE_STORAGE,
            Route.Name.Uninstall,
            AppletPage.CLEAR
        ),
        AppletEntry(
            "Uninstall",
            "uninstall remove delete",
            R.drawable.ns_trash,
            Brand.TILE_STORAGE,
            Route.Name.Uninstall,
            null
        ),
    )

    fun search(ctx: Screen, route: Route): View {
        ctx.title("Search")
        val results = Kit.vertical(ctx.context)
        val settingsIndex = settings()
        val appletIndex = appletPages()
        val field = Controls.search(
            ctx.context,
            "Search applets and settings",
            Consumer { query: String? -> fill(ctx, results, query, settingsIndex, appletIndex) })
        val page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Search")
        )
        page.inset(field, 4)
        page.add(results)
        fill(ctx, results, "", settingsIndex, appletIndex)
        field.input.requestFocus()
        field.input.post(Runnable {
            val keyboard =
                ctx.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
            if (field.input.isAttachedToWindow && field.input.hasFocus()) keyboard?.showSoftInput(
                field.input,
                InputMethodManager.SHOW_IMPLICIT
            )
        })
        return page.root
    }

    private fun fill(ctx: Screen, results: LinearLayout, raw: String?,
                     settingsIndex: Array<Entry>, appletIndex: Array<AppletEntry>) {
        results.removeAllViews()
        val query = raw.orEmpty().trim().lowercase()
        if (query.isEmpty()) {
            results.addView(
                Kit.footer(
                    ctx.context,
                    "Search by applet, setting, servelet or repository name."
                )
            )
            return
        }
        var found = 0
        val count = Brand.text(ctx.context, "", Brand.Style.SUBTITLE, Brand.MUTED)
        results.addView(count, Kit.margins(ctx.context, 20, 4, 0))

        var applets: Card? = null
        for (applet in ctx.data.applets()) {
            var site: String? = null
            for (origin in applet.origins) {
                if (Copy.host(origin).lowercase().contains(query)) {
                    site = Copy.host(origin)
                    break
                }
            }
            if (site == null && !applet.name.lowercase().contains(query) && !applet.id.lowercase()
                    .contains(query)
            ) continue
            if (applets == null) applets = group(ctx, results, "Applets", false)
            applets.add(
                Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 40)
                    .title(applet.name)
                    .subtitle(if (site != null) site else applet.id + (if (applet.version == null) "" else " · " + applet.version))
                    .chevron()
                    .click(Runnable { ctx.push(of(Route.Name.AppletDetail).applet(applet.id)) })
                    .build()
            )
            found++
        }

        var settings: Card? = null
        for (entry in settingsIndex) {
            if (!entry.title.lowercase()
                    .contains(query) && !entry.words.contains(query)
            ) continue
            if (settings == null) settings = group(ctx, results, "Settings", false)
            settings.add(
                Kit.Row(ctx.context).tile(entry.icon, entry.tile).title(entry.title)
                    .subtitle(if (entry.path == entry.title) "Tab" else entry.path + " › " + entry.title)
                    .chevron().click(Runnable {
                        if (entry.tab == Nav.Tab.APPLETS) ctx.push(entry.name)
                        else ctx.open(entry.tab, of(entry.name))
                    }).build()
            )
            found++
        }
        for (applet in ctx.data.applets()) {
            for (entry in appletIndex) {
                if (entry.name == Route.Name.AppletSites && applet.origins.isEmpty()) continue
                if (!entry.title.lowercase()
                        .contains(query) && !entry.words.contains(query)
                ) continue
                if (settings == null) settings = group(ctx, results, "Settings", false)
                val target = of(entry.name).applet(applet.id)
                val open = if (entry.filter == null) target else target.filter(entry.filter)
                settings.add(
                    Kit.Row(ctx.context).tile(entry.icon, entry.tile)
                        .title(entry.title).subtitle(applet.name + " › " + entry.title)
                        .chevron().click(Runnable { ctx.push(open) }).build()
                )
                found++
            }
        }

        var servelets: Card? = null
        for (servelet in ctx.data.servelets()) {
            val name = servelet.name ?: servelet.id ?: continue
            if (!servelet.id.orEmpty().lowercase().contains(query) && !name.lowercase()
                    .contains(query)
            ) continue
            if (servelets == null) servelets = group(ctx, results, "Servelets", false)
            servelets.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS)
                    .title(name)
                    .subtitle("Data › Servelets › " + name).chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.DATA,
                            of(Route.Name.ServeletDetail).servelet(servelet.id)
                        )
                    }).build()
            )
            found++
        }

        var repos: Card? = null
        var previewRepos = false
        for (repo in ctx.data.repos()) {
            val wired = repo.added || !repo.installedApplets.isEmpty()
            if (!wired && !ctx.previews.on()) continue
            if (!repo.fullName.lowercase().contains(query)) continue
            if (repos == null) repos = group(ctx, results, "Repositories", false)
            val row = Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY)
                .title(repo.fullName)
                .subtitle("Factory › " + repo.fullName).chevron()
                .click(Runnable {
                    ctx.open(
                        Nav.Tab.FACTORY,
                        of(Route.Name.Repo).repo(repo.fullName)
                    )
                })
            if (!wired) {
                row.accessory(Status.preview(ctx.context))
                previewRepos = true
            }
            repos.add(row.build())
            found++
        }
        if (previewRepos) results.addView(Kit.previewFooter(ctx.context))

        count.setText(if (found == 1) "1 result" else found.toString() + " results")
        if (found == 0) {
            results.removeView(count)
            results.addView(
                Kit.empty(
                    ctx.context, R.drawable.ns_search, "No results",
                    "Try a shorter name or a different spelling.", null, null
                ), Kit.margins(ctx.context, 16, 24, 0)
            )
        }
    }

    private fun group(ctx: Screen, results: LinearLayout, label: String?, preview: Boolean): Card {
        results.addView(
            if (preview) Kit.sectionPreview(
                ctx.context,
                label
            ) else Kit.section(ctx.context, label)
        )
        val card = Card(ctx.context)
        results.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        return card
    }

    /** A settings page in the index: its title, where it lives, the words that find it. */
    private class Entry(
        val title: String,
        val path: String,
        val words: String,
        val icon: Int,
        val tile: Int,
        val tab: Nav.Tab,
        val name: Route.Name
    )

    /** A page of every installed applet, found by its page title. */
    private class AppletEntry(
        val title: String,
        val words: String,
        val icon: Int,
        val tile: Int,
        val name: Route.Name,
        val filter: String?
    )
}
