package computer.nirvana.moksha.settings.screens

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.Visuals.Stat
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.Servelet
import computer.nirvana.moksha.settings.data.Models.StorageBreakdown
import java.util.Locale
import java.util.function.LongConsumer
import kotlin.math.max

/**
 * The Data tab, plan 7.3: the home, Storage, Servelets and a servelet's page. The logs, a log
 * entry, Export logs and Diagnostics are in [LogScreens]. The storage total, the servelet
 * ids and members, and the tools are wired; sizes, states and recent problems are preview.
 */
object DataScreens {
    // -----------------------------------------------------------------------------------------
    // Data (tab root)
    fun home(ctx: Screen, route: Route): View? {
        ctx.title("Data")
        val page = Kit.Page(ctx.context, null)
        page.add(Kit.largeTitle(ctx.context, "Data"))
        page.add(Kit.intro(ctx.context, "What lives on this phone and what is running."))
        val applets = ctx.data.applets()
        val previews = ctx.previews.on()

        page.add(Kit.section(ctx.context, "Storage on this phone", "Details", Runnable {
            ctx.push(
                Route.Name.StorageOverview
            )
        }))
        storageCard(
            ctx,
            page.card(),
            if (previews) ctx.data.storage() else null,
            "across " + Copy.count(applets.size, "applet", "applets")
        )
        if (previews) page.add(
            Kit.footer(
                ctx.context,
                "The split by applet is sample data. The total is what Moksha stores."
            )
        )

        val servelets = ctx.data.servelets()
        if (previews) {
            val breakdown = ctx.data.storage()
            var running = 0
            for (servelet in servelets) if (servelet.running) running++
            var errors = 0
            for (line in ctx.data.recentProblems()) if (line.level == Models.Level.ERROR) errors++
            var website: Long = 0
            for (kind in breakdown.kinds) if ("Website data" == kind.label) website = kind.bytes
            val stats: MutableList<Stat> = ArrayList<Stat>()
            stats.add(
                Stat(
                    R.drawable.ns_server,
                    Brand.TILE_SERVELETS,
                    "Servelets",
                    running.toString() + " of " + servelets.size,
                    "running",
                    Runnable { ctx.push(Route.Name.Servelets) })
            )
            stats.add(
                Stat(
                    R.drawable.ns_warning,
                    Brand.DANGER,
                    "Errors (24 h)",
                    errors.toString(),
                    "From recent problems",
                    Runnable { ctx.push(Route.Name.Logs) })
            )
            stats.add(
                Stat(
                    R.drawable.ns_globe,
                    Brand.TILE_SITES,
                    "Website data",
                    Copy.megabytes(website),
                    "Sign-ins and site storage",
                    Runnable { ctx.push(Route.Name.StorageOverview) })
            )
            stats.add(
                Stat(
                    R.drawable.ns_refresh,
                    Brand.TILE_STORAGE,
                    "Cached",
                    Copy.megabytes(breakdown.cacheBytes),
                    "Safe to clear",
                    Runnable { ctx.push(Route.Name.StorageOverview) })
            )
            page.add(Kit.sectionPreview(ctx.context, "At a glance"))
            page.inset(Visuals.statGrid(ctx.context, stats), 0)
            page.add(Kit.previewFooter(ctx.context))
        }

        page.add(
            Kit.section(
                ctx.context,
                "Servelets",
                "Manage",
                Runnable { ctx.push(Route.Name.Servelets) })
        )
        val list = page.card()
        if (servelets.isEmpty()) {
            list.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_STORAGE)
                    .title("No servelets")
                    .subtitle("None of your applets bundles a servelet").build()
            )
        }
        for (servelet in servelets) list.add(serveletRow(ctx, servelet, previews, false))
        if (previews && !servelets.isEmpty()) page.add(
            Kit.footer(
                ctx.context,
                "Sizes and states are sample data."
            )
        )

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Recent problems"))
            val problems = page.card()
            for (line in ctx.data.recentProblems()) {
                problems.add(
                    Kit.Row(ctx.context)
                        .dot(LogScreens.levelColor(line.level), LogScreens.levelName(line.level))
                        .title(if (line.title != null) line.title else line.message)
                        .subtitle(line.appletName + (if (line.code != null) " · " + line.code else ""))
                        .subtitleMono()
                        .value(LogScreens.clock(line.time)).chevron()
                        .click(Runnable {
                            ctx.push(
                                of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json)
                                    .filter(
                                        LogScreens.PREVIEW
                                    )
                            )
                        }).build()
                )
            }
            problems.add(Kit.action(ctx.context, "View all logs", false, null, Runnable {
                ctx.push(
                    Route.Name.Logs
                )
            }))
            page.add(Kit.previewFooter(ctx.context))
        } else {
            page.add(Kit.section(ctx.context, "Logs"))
            page.card().add(
                Kit.nav(
                    ctx.context,
                    R.drawable.ns_list,
                    Brand.TILE_LOGS,
                    "Logs",
                    null,
                    Runnable {
                        ctx.push(
                            Route.Name.Logs
                        )
                    })
            )
        }

        page.add(Kit.section(ctx.context, "Tools"))
        val tools = page.card()
        tools.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_pulse, Brand.TILE_SITES)
                .title("Run diagnostics")
                .subtitle("Engines, network, storage and applets").chevron()
                .click(Runnable { ctx.push(Route.Name.Diagnostics) }).build()
        )
        tools.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_upload, Brand.TILE_UPDATES)
                .title("Export logs")
                .subtitle("A file to attach to an issue").chevron()
                .click(Runnable { ctx.push(Route.Name.ExportLogs) }).build()
        )
        return page.root
    }

    /**
     * Fills the card with the storage summary once the wired total arrives. The per-applet
     * segments are preview and only drawn when `breakdown` is given.
    */
    private fun storageCard(
        ctx: Screen,
        card: Card,
        breakdown: StorageBreakdown?,
        caption: String?
    ) {
        val holder = FrameLayout(ctx.context)
        holder.addView(Kit.spinnerLine(ctx.context, "Adding up…"))
        card.padded(holder)
        ctx.data.storageTotal(LongConsumer { total: Long ->
            val segments: MutableList<Visuals.Segment> = ArrayList<Visuals.Segment>()
            if (breakdown != null) {
                // The split is sample proportions laid over the real total, so the legend adds up.
                var sum: Long = 0
                for (bucket in breakdown.buckets) sum += max(0, bucket.bytes)
                var i = 0
                for (bucket in breakdown.buckets) {
                    val bytes = if (sum > 0 && total > 0) Math.round(
                        max(
                            0,
                            bucket.bytes
                        ).toDouble() * total / sum
                    ) else bucket.bytes
                    segments.add(
                        Visuals.Segment(
                            bucket.label, Copy.size(bytes), bytes.toFloat(),
                            Visuals.segmentColors()[i++ % Visuals.segmentColors().size]
                        )
                    )
                }
            }
            val parts: Array<String?> =
                Copy.megabytes(total).split(" ".toRegex(), limit = 2).toTypedArray()
            holder.removeAllViews()
            holder.addView(
                Visuals.storageSummary(
                    ctx.context,
                    parts[0],
                    if (parts.size > 1) parts[1] else "",
                    caption,
                    segments
                )
            )
        })
    }

    /** A servelet row: wired id and members; size and state are preview. */
    private fun serveletRow(
        ctx: Screen,
        servelet: Servelet,
        previews: Boolean,
        usedBy: Boolean
    ): View? {
        var used = (if (usedBy) "Used by " else "") + servelet.memberNames()
        if (previews && servelet.sizeBytes >= 0) used += " · " + Copy.size(servelet.sizeBytes)
        val row = Kit.Row(ctx.context).tile(
            R.drawable.ns_server,
            if (!previews || servelet.running) Brand.TILE_SERVELETS else Brand.TILE_STORAGE
        )
            .title(Kit.mono(ctx.context, servelet.id.orEmpty())).subtitle(used).chevron()
            .click(Runnable { ctx.push(of(Route.Name.ServeletDetail).servelet(servelet.id)) })
        if (previews) row.pill(
            if (servelet.running) "Running" else "Stopped",
            if (servelet.running) Tone.GREEN else Tone.GRAY
        )
        return row.build()
    }

    // -----------------------------------------------------------------------------------------
    // StorageOverview
    fun storageOverview(ctx: Screen, route: Route): View? {
        ctx.title("Storage")
        val page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "Storage",
                null
            )
        )
        val applets = ctx.data.applets()
        val previews = ctx.previews.on()
        val storage = ctx.data.storage()

        page.add(Kit.section(ctx.context, "Total"))
        storageCard(
            ctx,
            page.card(),
            if (previews) storage else null,
            "Used by " + Copy.count(applets.size, "applet", "applets")
        )

        if (!previews) {
            page.add(
                Kit.footer(
                    ctx.context,
                    "What Moksha stores on this phone. Sizes per applet and per kind come in a later update."
                )
            )
            page.add(Kit.section(ctx.context, "By applet"))
            val card = page.card()
            for (applet in applets) {
                card.add(
                    Kit.Row(ctx.context)
                        .applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW)
                        .title(applet.name)
                        .subtitle(if (applet.storage) "Keeps data on this phone" else "Keeps no data")
                        .chevron()
                        .click(Runnable {
                            ctx.open(
                                Nav.Tab.APPLETS,
                                of(Route.Name.AppletStorage).applet(applet.id)
                            )
                        }).build()
                )
            }
            return page.root
        }

        page.add(Kit.sectionPreview(ctx.context, "By applet"))
        val byApplet = page.card()
        for (bucket in storage.buckets) {
            val applet = ctx.data.applet(bucket.appletId)
            val row =
                Kit.Row(ctx.context).title(bucket.label).value(Copy.size(bucket.bytes)).chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.APPLETS,
                            of(Route.Name.AppletStorage).applet(bucket.appletId)
                        )
                    })
            if (applet != null) row.applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW)
            byApplet.add(row.build())
        }
        page.add(Kit.sectionPreview(ctx.context, "Shared"))
        val shared = page.card()
        for (i in storage.shared.indices) {
            val bucket = storage.shared.get(i)
            shared.add(
                Kit.Row(ctx.context).tile(
                    if (i == 0) R.drawable.ns_server else R.drawable.ns_cpu,
                    if (i == 0) Brand.TILE_SERVELETS else Brand.TILE_RUNTIME
                )
                    .title(bucket.label).subtitle(bucket.detail).value(Copy.size(bucket.bytes))
                    .build()
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Servelet data is also counted in each member applet's size."
            )
        )
        page.add(Kit.sectionPreview(ctx.context, "By kind"))
        val kinds = page.card()
        for (bucket in storage.kinds) {
            kinds.add(
                Kit.Row(ctx.context).title(bucket.label).subtitle(bucket.detail)
                    .value(Copy.size(bucket.bytes)).build()
            )
        }
        val clear = page.card()
        (clear.getLayoutParams() as LinearLayout.LayoutParams).topMargin =
            Brand.dp(ctx.context, 16f)
        clear.add(
            Kit.Row(ctx.context).title("Clear all caches").titleColor(Brand.DANGER)
                .subtitle(Copy.COMING_LATER)
                .enabled(false, "Moksha can't do this yet").build()
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Website sign-ins are kept. Clearing caches frees about " + Copy.megabytes(storage.cacheBytes) + "."
            )
        )
        page.add(Kit.previewFooter(ctx.context))
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // Servelets
    fun servelets(ctx: Screen, route: Route): View? {
        ctx.title("Servelets")
        val page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context, ctx.backLabel(), ctx::back, "Servelets",
                "Small backends that run on this phone. Applets that bundle the same servelet share one database and see only their own data."
            )
        )
        val previews = ctx.previews.on()
        val servelets = ctx.data.servelets()
        if (servelets.isEmpty()) {
            page.inset(
                Kit.empty(
                    ctx.context, R.drawable.ns_server, "No servelets",
                    "None of the applets on this phone bundles a servelet.", null, null
                ), 24
            )
            return page.root
        }
        val card = page.card()
        (card.getLayoutParams() as LinearLayout.LayoutParams).topMargin = Brand.dp(ctx.context, 16f)
        for (servelet in servelets) card.add(serveletRow(ctx, servelet, previews, true))
        if (previews) {
            page.add(
                Kit.footer(
                    ctx.context,
                    "A stopped servelet starts again on the next request from its applet. Sizes and states are sample data."
                )
            )
            val info = ctx.data.runtimeInfo()
            page.add(Kit.sectionPreview(ctx.context, "Runtime"))
            val runtime = page.card()
            runtime.add(
                Kit.keyValue(
                    ctx.context,
                    "Instances running",
                    info.serveletInstances.toString() + " of " + info.serveletInstancesMax,
                    false
                )
            )
            runtime.add(
                Kit.keyValue(
                    ctx.context,
                    "Queued requests",
                    info.queuedRequests.toString() + " / " + info.queueMax,
                    false
                )
            )
            runtime.add(Kit.keyValue(ctx.context, "Engine", "WebAssembly", false))
            page.add(
                Kit.footer(
                    ctx.context,
                    "Each request gets 5 s and up to 256 KiB of body. Each servelet gets up to 256 MiB of memory."
                )
            )
            page.add(Kit.previewFooter(ctx.context))
        } else {
            page.add(
                Kit.footer(
                    ctx.context,
                    "Whether a servelet is running, and how much it stores, come in a later update."
                )
            )
        }
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // ServeletDetail
    fun serveletDetail(ctx: Screen, route: Route): View? {
        val servelet = ctx.data.servelet(route.servelet)
        if (servelet == null) {
            val page = Kit.Page(
                ctx.context,
                Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "")
            )
            page.inset(
                Kit.empty(
                    ctx.context, R.drawable.ns_server, "This servelet is gone",
                    "No installed applet bundles it any more.", "Back", ctx::back), 24
            )
            return page.root
        }
        val name = if (servelet.name != null) servelet.name else servelet.id
        ctx.title(name)
        val previews = ctx.previews.on()
        val page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "")
        )
        page.add(
            Kit.hero(
                ctx.context,
                Visuals.sectionTile(ctx.context, R.drawable.ns_server, Brand.TILE_SERVELETS, 72),
                72,
                name,
                Kit.mono(
                    ctx.context,
                    if (previews && servelet.stack != null) servelet.id + " · " + servelet.stack else servelet.id.orEmpty()
                ),
                null
            )
        )

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Status"))
            val status = page.card()
            status.add(
                Kit.Row(ctx.context)
                    .dot(if (servelet.running) Brand.DOT_GREEN else Brand.DOT_GRAY, servelet.state)
                    .title(servelet.state).build()
            )
            status.add(Kit.keyValue(ctx.context, "Health /health", servelet.health, false))
            status.add(Kit.keyValue(ctx.context, "Started", servelet.startedAgo, false))
        }

        page.add(Kit.section(ctx.context, "Members"))
        val members = page.card()
        for (member in servelet.members) {
            val row =
                Kit.Row(ctx.context).applet(member.name, member.accent, member.icon, Brand.TILE_ROW)
                    .title(member.name).chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.APPLETS,
                            of(Route.Name.AppletDetail).applet(member.appletId)
                        )
                    })
            if (previews) {
                row.subtitle("Namespace " + member.namespace + (if (member.items > 0) " · " + member.items + " items" else ""))
                if (member.sizeBytes >= 0) row.value(Copy.size(member.sizeBytes))
            }
            members.add(row.build())
        }
        if (previews) page.add(Kit.footer(ctx.context, "Namespaces and sizes are sample data."))

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Database"))
            val database = page.card()
            database.add(
                Kit.keyValue(
                    ctx.context,
                    "Schema step",
                    servelet.schema.toString(),
                    false
                )
            )
            database.add(Kit.keyValue(ctx.context, "Size", Copy.size(servelet.sizeBytes), false))
            if (servelet.buildSha != null) database.add(
                Kit.keyValue(
                    ctx.context,
                    "Build",
                    "sha256 " + servelet.buildSha,
                    true
                )
            )
            if (servelet.sourceRepo != null) {
                database.add(
                    Kit.Row(ctx.context).title("Source")
                        .subtitle(servelet.sourceRepo + " @ " + servelet.sourceCommit)
                        .subtitleMono().build()
                )
            }
            page.add(Kit.sectionPreview(ctx.context, "Requests today"))
            val requests = page.card()
            requests.padded(
                Visuals.statRow(
                    ctx.context,
                    arrayOf<String>(
                        String.format(Locale.US, "%,d", servelet.requestsToday),
                        servelet.errorsToday.toString(),
                        servelet.p95Ms.toString() + " ms"
                    ),
                    arrayOf<String>("requests", "errors", "p95")
                )
            )
            if (servelet.memoryBytes >= 0) {
                requests.padded(
                    Visuals.meter(
                        ctx.context,
                        "Memory",
                        Copy.megabytes(servelet.memoryBytes) + " of " + Copy.megabytes(servelet.memoryMax),
                        servelet.memoryBytes.toFloat() / servelet.memoryMax,
                        Brand.TILE_SERVELETS,
                        Copy.spokenSize(servelet.memoryBytes) + " of memory used"
                    )
                )
            }
            page.add(Kit.previewFooter(ctx.context))
        }

        page.add(Kit.section(ctx.context, "Actions"))
        val actions = page.card()
        if (!servelet.members.isEmpty()) {
            val first = servelet.members.get(0).appletId
            actions.add(Kit.action(ctx.context, "View servelet logs", false, null, Runnable {
                ctx.push(
                    of(Route.Name.Logs).applet(first)
                )
            }))
        }
        var repository: String? = null
        for (member in servelet.members) {
            val applet = ctx.data.applet(member.appletId)
            if (applet != null && applet.repository != null) {
                repository = applet.repository
                break
            }
        }
        if (repository != null) {
            val repo: String? = repository
            actions.add(Kit.action(ctx.context, "Open repository", false, null, Runnable {
                ctx.open(
                    Nav.Tab.PROJECTS, of(Route.Name.Repo).repo(repo)
                )
            }))
        }
        if (previews) {
            val later = "Moksha can't do this yet"
            actions.add(
                Kit.Row(ctx.context).title("Run health check").subtitle(Copy.COMING_LATER)
                    .enabled(false, later).build()
            )
            actions.add(
                Kit.Row(ctx.context).title("Erase data for an applet…").subtitle(Copy.COMING_LATER)
                    .enabled(false, later).build()
            )
            actions.add(
                Kit.Row(ctx.context).title("Stop servelet").titleColor(Brand.DANGER)
                    .subtitle(Copy.COMING_LATER).enabled(false, later).build()
            )
            page.add(
                Kit.footer(
                    ctx.context,
                    "Clearing an applet erases only the namespaces it owns."
                )
            )
        }
        return page.root
    }
}
