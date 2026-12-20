package computer.nirvana.moksha.settings.screens

import android.view.View
import com.google.android.material.bottomsheet.BottomSheetDialog
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.Visuals.GridTile
import computer.nirvana.moksha.settings.Visuals.Legend
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models

/**
 * The Applets tab home (Main) and the full list (AllApplets), plan 7.1. Tiles, badges, the update
 * banner and the rows come from the host's launcher entries; "Needs sign-in" and sizes are
 * previews. Hold a home tile for details. List rows keep their quick actions.
 */
object AppletsScreens {
    /** The AllApplets filters, kept in the route's filter. */
    const val ALL: String = "all"
    const val UPDATES: String = "updates"
    const val DEV: String = "dev"
    const val ATTENTION: String = "attention"

    /** The AllApplets sort, kept in Settings' preferences. */
    private const val KEY_SORT = "settings:appletSort"
    private const val BY_NAME = "name"
    private const val BY_INSTALLED = "installed"
    private const val BY_SIZE = "size"

    // -----------------------------------------------------------------------------------------
    // Main
    fun main(ctx: Screen, route: Route): View? {
        val page = Kit.Page(ctx.context, null)
        page.add(
            Kit.largeTitle(
                ctx.context, "Applets",
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_search,
                    "Search",
                    0,
                    Runnable { ctx.push(Route.Name.Search) })
            )
        )
        val applets = ctx.data.applets()

        page.inset(runtimeChip(ctx), 4)

        val ready: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in applets) if (offered(applet) != null) ready.add(applet)
        if (!ready.isEmpty()) page.inset(updateBanner(ctx, ready), 16)

        if (applets.isEmpty()) {
            page.inset(
                Kit.empty(
                    ctx.context, R.drawable.ns_grid, "No applets yet",
                    "Add an applet from GitHub or choose a file on your phone.",
                    "Add applet", Runnable { AddScreens.open(ctx, null, null) }), 24
            )
            return page.root
        }

        page.add(
            Kit.section(
                ctx.context, "Installed · " + applets.size, "See all",
                Runnable { ctx.push(of(Route.Name.AllApplets).filter(ALL)) })
        )
        val installed = page.card()
        val grid = grid(ctx, applets)
        grid.setPadding(
            Brand.dp(ctx.context, 8f),
            Brand.dp(ctx.context, 8f),
            Brand.dp(ctx.context, 8f),
            Brand.dp(ctx.context, 10f)
        )
        installed.add(grid)

        page.add(Kit.footer(ctx.context, "Tap an applet to open it. Touch and hold for details."))
        return page.root
    }

    /** "Running normally · Moksha 0.4.0", or amber "Needs attention" when an applet can't run or the host reported a problem. */
    private fun runtimeChip(ctx: Screen): View {
        val info = ctx.data.runtimeInfo()
        val healthy = ctx.data.healthy()
        val text =
            (if (healthy) "Running normally" else "Needs attention") + " · Moksha " + info.versionName
        val wrap = Kit.horizontal(ctx.context)
        wrap.addView(
            Status.statusChip(
                ctx.context, text, if (healthy) Brand.DOT_GREEN else Brand.DOT_AMBER,
                Runnable { ctx.open(Nav.Tab.YOU, of(Route.Name.Runtime)) })
        )
        return wrap
    }

    /** HOME-5: "N updates ready", the versions, the applets' tiles and "Review", which opens Updates. */
    private fun updateBanner(ctx: Screen, ready: MutableList<Models.Applet>): View? {
        val lines: MutableList<String?> = ArrayList<String?>()
        val tiles: MutableList<View?> = ArrayList<View?>()
        for (applet in ready) {
            lines.add(applet.name + " " + offered(applet))
            tiles.add(
                Visuals.appletTile(
                    ctx.context,
                    applet.name,
                    applet.accent,
                    applet.icon,
                    28,
                    false,
                    false
                )
            )
        }
        val title = Copy.count(ready.size, "update ready", "updates ready")
        val body =
            Copy.and(lines) + (if (ready.size == 1) " is ready to install." else " are ready to install.")
        val buttons: MutableList<View?> = ArrayList<View?>()
        buttons.add(
            Controls.onGradient(
                ctx.context,
                "Review",
                true,
                Runnable { ctx.push(Route.Name.Updates) })
        )
        return Visuals.emberBanner(
            ctx.context, R.drawable.ns_download_circle, title, body, buttons,
            Visuals.tileStack(ctx.context, tiles, 28, 4)
        )
    }

    /** The version an applet can update to, or null (none, or only a withdrawn or incompatible notice). */
    @JvmStatic fun offered(applet: Models.Applet): String? {
        return if (applet.update == null || applet.update.withdrawn || applet.update.incompatible != null) null else applet.update.version
    }

    /** HOME-2: the 4-column tile grid with one corner badge per tile, the Add tile and the legend. */
    private fun grid(ctx: Screen, applets: MutableList<Models.Applet>): View {
        val previews = ctx.previews.on()
        val tiles: MutableList<GridTile?> = ArrayList<GridTile?>()
        var anyUpdate = false
        var anyDev = false
        var anyRed = false
        var anySignIn = false
        var anyErasing = false
        for (applet in applets) {
            val red = applet.incompatible || (applet.update != null && applet.update.withdrawn)
            val tile = Visuals.appletTile(
                ctx.context,
                applet.name,
                applet.accent,
                applet.icon,
                60,
                false,
                applet.incompatible || applet.erasing
            )
            var color = 0
            var icon = 0
            var meaning: String? = null
            if (applet.erasing) {
                color = Brand.DOT_GRAY
                icon = R.drawable.ns_clock
                meaning = Copy.ERASING
                anyErasing = true
            } else if (red) {
                color = Brand.DOT_RED
                icon = R.drawable.ns_warning
                meaning = if (applet.incompatible) "Can't run" else "Withdrawn"
                anyRed = true
            } else if (offered(applet) != null) {
                color = Brand.DOT_BLUE
                icon = R.drawable.ns_arrow_up
                meaning = "Update available"
                anyUpdate = true
            } else if (applet.dev()) {
                color = Brand.TILE_ASSISTANT
                icon = R.drawable.ns_code
                meaning = "Dev build"
                anyDev = true
            } else if (previews && applet.needsSignIn) {
                color = Brand.DOT_AMBER
                meaning = "Needs sign-in"
                anySignIn = true
            }
            val details: Runnable? = if (applet.erasing) null else Runnable {
                ctx.push(
                    of(Route.Name.AppletDetail).applet(
                        applet.id
                    )
                )
            }
            val canOpen = !applet.erasing && !applet.incompatible
            val click: Runnable? =
                if (canOpen) Runnable { ctx.actions.openApplet(applet.id) } else details
            tiles.add(
                GridTile(
                    tile, applet.name, color, icon, meaning, click,
                    details, if (canOpen) Runnable { ctx.actions.warmEngine(applet.id) } else null))
        }
        val legend: MutableList<Legend?> = ArrayList<Legend?>()
        if (anyUpdate) legend.add(Legend(Brand.DOT_BLUE, "Update"))
        if (anyDev) legend.add(Legend(Brand.TILE_ASSISTANT, "Dev build"))
        if (anyRed) legend.add(Legend(Brand.DOT_RED, "Unavailable"))
        if (anyErasing) legend.add(Legend(Brand.DOT_GRAY, "Erasing data"))
        if (anySignIn) legend.add(Legend(Brand.DOT_AMBER, "Needs sign-in · Preview"))
        return Visuals.tileGrid(
            ctx.context,
            tiles,
            4,
            "Add",
            Runnable { AddScreens.open(ctx, null, null) },
            legend
        )
    }

    // -----------------------------------------------------------------------------------------
    // Rows shared by the lists
    /**
     * An applet row: tile, name, the given subtitle, the most urgent state as a pill, a chevron.
     * Tapping opens the applet page; long-press opens quick actions.
    */
    fun row(ctx: Screen, applet: Models.Applet, subtitle: CharSequence?): Kit.Row {
        val row = Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 40)
            .title(applet.name).subtitle(subtitle)
        if (applet.erasing) return row.erasing()
        if (applet.incompatible) row.incompatible()
        else pill(ctx, row, applet)
        return row.chevron()
            .click(Runnable { ctx.push(of(Route.Name.AppletDetail).applet(applet.id)) })
            .longClick(Runnable { AppletSheets.quickActions(ctx, applet) })
    }

    /** The row's state pill: withdrawn, update, dev build, or needs sign-in (preview). */
    private fun pill(ctx: Screen, row: Kit.Row, applet: Models.Applet) {
        if (applet.update != null && applet.update.withdrawn) row.pill("Withdrawn", Tone.RED)
        else if (offered(applet) != null) row.pill("Update", Tone.BLUE)
        else if (applet.dev()) row.pill("Dev build", Tone.PURPLE)
        else if (ctx.previews.on() && applet.needsSignIn) row.pill("Needs sign-in", Tone.AMBER)
    }

    /** "0.4.0 · Releases" and the websites, as the list's two-line subtitle. */
    fun versionLine(applet: Models.Applet): String {
        val parts: MutableList<String?> = ArrayList<String?>()
        if (applet.version != null) parts.add(applet.version)
        if (applet.channel != null) parts.add(applet.channel)
        val first = java.lang.String.join(" · ", parts)
        if (applet.origins.isEmpty()) return first
        val hosts =
            Copy.host(applet.origins.get(0)) + (if (applet.origins.size > 1) " +" + (applet.origins.size - 1) else "")
        return if (first.isEmpty()) hosts else first + "\n" + hosts
    }

    // -----------------------------------------------------------------------------------------
    // AllApplets
    fun all(ctx: Screen, route: Route): View? {
        val filter = route.filter ?: ALL
        val page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "Applets",
                null
            )
        )
        ctx.title("Applets")
        val applets = ctx.data.applets()

        val keys = arrayOf<String>(ALL, UPDATES, DEV, ATTENTION)
        val labels = arrayOf<String?>("All", "Updates", "Dev builds", "Needs attention")
        val chips: MutableList<Controls.Chip?> = ArrayList<Controls.Chip?>()
        var selected = 0
        for (i in keys.indices) {
            val key = keys[i]
            if (key == filter) selected = i
            chips.add(
                Controls.Chip(
                    labels[i], count(ctx, applets, key), false, null,
                    Runnable { ctx.nav.replace(of(Route.Name.AllApplets).filter(key)) })
            )
        }
        page.add(Controls.chips(ctx.context, chips, selected))

        val shown: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in applets) if (matches(ctx, applet, filter)) shown.add(applet)
        var sort = sort(ctx)
        if (BY_SIZE == sort && !ctx.previews.on()) sort = BY_NAME
        sortApplets(shown, sort)

        val sortLabel =
            if (BY_INSTALLED == sort) "Recently installed" else if (BY_SIZE == sort) "Size" else "Name"
        page.add(
            Kit.section(
                ctx.context,
                Copy.count(shown.size, "applet", "applets"),
                "Sort: " + sortLabel,
                Runnable { chooseSort(ctx) })
        )
        if (shown.isEmpty()) {
            page.inset(
                Kit.empty(
                    ctx.context,
                    R.drawable.ns_grid,
                    "No matching applets",
                    emptyBody(filter),
                    null,
                    null
                ), 8
            )
        } else {
            val card = page.card()
            for (applet in shown) {
                val row = row(ctx, applet, versionLine(applet)).subtitleLines(2)
                if (BY_SIZE == sort && applet.sizeBytes >= 0) row.value(Copy.size(applet.sizeBytes))
                card.add(row.build())
            }
            if (BY_SIZE == sort) page.add(Kit.previewFooter(ctx.context))
            page.add(Kit.footer(ctx.context, "Touch and hold an applet for more options."))
        }
        page.fab(
            Kit.fab(
                ctx.context,
                R.drawable.ns_plus,
                "Add applet",
                Runnable { AddScreens.open(ctx, null, null) })
        )
        return page.root
    }

    private fun emptyBody(filter: String): String {
        when (filter) {
            UPDATES -> return "Every applet is up to date."
            DEV -> return "No development builds installed."
            ATTENTION -> return "No applets need attention."
            else -> return "Add an applet from GitHub or a file."
        }
    }

    private fun count(ctx: Screen, applets: MutableList<Models.Applet>, filter: String): Int {
        var count = 0
        for (applet in applets) if (matches(ctx, applet, filter)) count++
        return count
    }

    fun matches(ctx: Screen, applet: Models.Applet, filter: String): Boolean {
        when (filter) {
            UPDATES -> return offered(applet) != null
            DEV -> return applet.dev()
            ATTENTION -> return needsAttention(ctx, applet)
            else -> return true
        }
    }

    /** Can't run, erasing, withdrawn, an update that needs a newer version of Moksha, or (preview) needs sign-in. */
    fun needsAttention(ctx: Screen, applet: Models.Applet): Boolean {
        if (applet.incompatible || applet.erasing) return true
        if (applet.update != null && (applet.update.withdrawn || applet.update.incompatible != null)) return true
        return ctx.previews.on() && applet.needsSignIn
    }

    private fun sort(ctx: Screen): String? {
        return ctx.prefs.getString(KEY_SORT, BY_NAME)
    }

    private fun sortApplets(applets: MutableList<Models.Applet>, sort: String?) {
        when (sort) {
            BY_INSTALLED -> applets.sortByDescending { it.installedAt }
            BY_SIZE -> applets.sortByDescending { it.sizeBytes }
            else -> applets.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
    }

    private fun chooseSort(ctx: Screen) {
        val current = sort(ctx)
        val sheet = arrayOfNulls<BottomSheetDialog>(1)
        val card = Card(ctx.context)
        card.add(
            Controls.checkRow(
                ctx.context,
                "Name",
                null,
                BY_NAME == current,
                Runnable { pick(ctx, sheet[0], BY_NAME) })
        )
        card.add(
            Controls.checkRow(
                ctx.context,
                "Recently installed",
                "Sorting by last opened isn't available yet",
                BY_INSTALLED == current,
                Runnable { pick(ctx, sheet[0], BY_INSTALLED) })
        )
        if (ctx.previews.on()) {
            card.add(
                Controls.checkRow(
                    ctx.context,
                    "Size",
                    "Sample sizes · Preview",
                    BY_SIZE == current,
                    Runnable { pick(ctx, sheet[0], BY_SIZE) })
            )
        } else {
            card.add(
                Kit.Row(ctx.context).title("Size").subtitle(Copy.COMING_LATER)
                    .enabled(false, Copy.COMING_LATER).build()
            )
        }
        val list = Kit.vertical(ctx.context)
        list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        sheet[0] = Sheets.show(ctx.context, "Sort applets", list)
    }

    private fun pick(ctx: Screen, sheet: BottomSheetDialog?, sort: String?) {
        if (sheet != null) sheet.dismiss()
        ctx.prefs.edit().putString(KEY_SORT, sort).apply()
        ctx.refresh()
    }
}
