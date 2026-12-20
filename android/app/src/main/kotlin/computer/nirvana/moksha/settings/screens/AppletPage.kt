package computer.nirvana.moksha.settings.screens

import computer.nirvana.moksha.ui.Connections.Store
import java.util.function.IntConsumer
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.SiteData
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.AppletRuntime
import computer.nirvana.moksha.settings.data.Models.StorageBreakdown
import computer.nirvana.moksha.ui.Connections
import computer.nirvana.moksha.ui.Ui
import java.util.function.Consumer
import org.json.JSONObject

/**
 * The applet page (AppletDetail) and its sub-pages: Runtime, Websites &amp; sign-in, Storage,
 * Version &amp; channel and the Uninstall modal, plan 7.1. The settings and actions port the old
 * applet info page (`ui/Manage`) one to one; what Moksha doesn't report yet is preview.
 */
object AppletPage {
    const val WEBVIEW: String = "webview"
    const val GECKO: String = "gecko"

    /** The Uninstall route's filter for the Clear data mode. */
    const val CLEAR: String = "clear"

    // -----------------------------------------------------------------------------------------
    // AppletDetail
    fun detail(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        ctx.title(applet.name)
        val page: Kit.Page = Kit.Page(
            ctx.context, Kit.bar(
                ctx.context, ctx.backLabel(), ctx::back, "",
                if (applet.erasing) null else Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_more,
                    "More actions",
                    0,
                    Runnable { AppletSheets.quickActions(ctx, applet) })
            )
        )
        val runs = !applet.incompatible && !applet.erasing
        val offered = AppletsScreens.offered(applet)

        page.add(
            Kit.hero(
                ctx.context,
                Visuals.appletTile(
                    ctx.context,
                    applet.name,
                    applet.accent,
                    applet.icon,
                    80,
                    false,
                    !runs
                ),
                80,
                applet.name,
                heroMeta(applet),
                channelPill(ctx, applet)
            )
        )

        if (applet.erasing) {
            page.inset(
                Status.note(
                    ctx.context, Status.Note.GRAY, R.drawable.ns_clock, Copy.ERASING,
                    "Moksha is erasing " + applet.name + "'s data. You can open it when this finishes."
                ), 8
            )
        } else if (applet.incompatible) {
            val why =
                if (applet.mismatches.isEmpty()) "Update Moksha or choose a compatible applet version." else java.lang.String.join(
                    " ",
                    applet.mismatches
                )
            page.inset(Status.note(ctx.context, Status.Note.ERROR, "Can't run.", why), 8)
        } else if (applet.update != null && applet.update.withdrawn) {
            page.inset(
                Status.note(
                    ctx.context, Status.Note.ERROR, "Withdrawn.",
                    "The publisher withdrew this version. Choose another under Version & channel."
                ), 8
            )
        }
        if (!applet.erasing) updateProblem(ctx, page, applet, 8)

        if (!applet.erasing) {
            val open: View = Controls.primary(
                ctx.context,
                "Open",
                R.drawable.ns_play,
                Runnable { ctx.actions.openApplet(applet.id) })
            open.setEnabled(runs)
            val second: View? = if (offered != null)
                Controls.secondary(
                    ctx.context,
                    "Update to " + offered,
                    R.drawable.ns_arrow_up,
                    Runnable { ctx.actions.checkUpdates(applet.id, true) })
            else
                null
            page.inset(if (second == null) open else Controls.pair(ctx.context, open, second), 16)

            val share = AppletSheets.shareUrl(applet)
            page.inset(
                Kit.quickActions(
                    ctx.context,
                    Kit.Action(
                        R.drawable.ns_home_screen,
                        "Home screen",
                        Runnable { AppletSheets.homeDrawer(ctx, applet) },
                        runs
                    ),
                    Kit.Action(
                        R.drawable.ns_bug,
                        "Report",
                        Runnable {
                            ctx.open(
                                Nav.Tab.ASSISTANT,
                                Route.of(Route.Name.AssistantDraft).applet(applet.id)
                            )
                        }),
                    Kit.Action(
                        R.drawable.ns_list,
                        "Logs",
                        Runnable {
                            ctx.open(
                                Nav.Tab.DATA,
                                Route.of(Route.Name.Logs).applet(applet.id)
                            )
                        }),
                    Kit.Action(
                        R.drawable.ns_share,
                        "Share link",
                        if (share == null) null else Runnable {
                            AppletSheets.shareLink(
                                ctx,
                                applet,
                                share
                            )
                        },
                        share != null
                    )
                ), 16
            )
        }

        about(ctx, page, applet)
        settings(ctx, page, applet, runs)
        services(ctx, page, applet)
        troubleshooting(ctx, page, applet)
        details(ctx, page, applet)
        development(ctx, page, applet)

        if (!applet.erasing) {
            page.add(Kit.section(ctx.context, "Danger zone"))
            val danger: Card = page.card()
            if (applet.storage) {
                danger.add(
                    Kit.action(
                        ctx.context, "Clear data…", true, null,
                        Runnable {
                            ctx.push(
                                Route.of(Route.Name.Uninstall).applet(applet.id).filter(CLEAR)
                            )
                        })
                )
            }
            danger.add(
                Kit.action(
                    ctx.context,
                    "Uninstall…",
                    true,
                    null,
                    Runnable { ctx.push(Route.of(Route.Name.Uninstall).applet(applet.id)) })
            )
        }

        val meta: MutableList<String?> = ArrayList<String?>()
        val installed: String? = Copy.date(applet.installedAt)
        if (installed != null) meta.add("Installed " + installed)
        meta.add(Ui.sourceText(applet.source))
        page.add(
            Kit.footerMeta(
                ctx.context,
                Kit.mono(ctx.context, applet.id).toString() + "\n" + java.lang.String.join(
                    " · ",
                    meta
                )
            )
        )
        return page.root
    }

    /**
     * Why the last update check couldn't check the applet, such as a signed-out account or a
     * removed repository, with a sign-in button when signing in fixes it. Nothing when there's none.
    */
    /** The host's problems are fragments, some without a full stop: "Sign in to GitHub to check for updates". */
    private fun sentence(text: String): String {
        val trimmed = text.trim { it <= ' ' }
        return if (trimmed.matches(".*[.!?]$".toRegex())) trimmed else trimmed + "."
    }

    fun updateProblem(ctx: Screen, page: Kit.Page, applet: Models.Applet, top: Int) {
        if (applet.updateProblem == null) return
        page.inset(
            Status.note(
                ctx.context, Status.Note.WARN, "Couldn't check for updates.",
                sentence(applet.updateProblem) + " The installed version keeps working."
            ), top
        )
        // The branch it followed was deleted: offer the repository's releases instead. The add flow
        // reads releases unless a link names a branch, and keeps the applet's data for the same source.
        if (applet.updateProblem.contains("no longer exists") && applet.fromRepository()) {
            page.inset(
                Controls.block(
                    ctx.context, Controls.secondary(
                        ctx.context, "Switch to releases", R.drawable.ns_branch,
                        Runnable {
                            AddScreens.changeVersion(
                                ctx,
                                Ui.repositoryInput(applet.sourceKind, applet.repository),
                                applet.id
                            )
                        }), 0
                ), 8
            )
            return
        }
        if (!applet.updateProblem.contains("Sign in")) return
        val provider = if (applet.fromGitlab()) "GitLab" else "GitHub"
        page.inset(
            Controls.block(
                ctx.context, Controls.secondary(
                    ctx.context, "Sign in to " + provider, R.drawable.ns_person,
                    Runnable {
                        ctx.open(
                            Nav.Tab.YOU,
                            Route.of(Route.Name.SignIn).filter(provider)
                        )
                    }), 0
            ), 8
        )
    }

    /** "Version 0.4.0 · from github.com/owner/name". */
    private fun heroMeta(applet: Models.Applet): String? {
        return if (applet.entry != null) Copy.versionLine(applet.entry) else applet.version
    }

    /** The channel pill: Dev build, File, Bundled, or Releases; pre-release, branch and PR channels are previews. */
    private fun channelPill(ctx: Screen, applet: Models.Applet): View? {
        val pills: LinearLayout = Kit.horizontal(ctx.context)
        pills.setGravity(Gravity.CENTER)
        var channel: String =
            if (applet.channel != null) applet.channel else Copy.channel(applet.sourceKind)
        if (applet.channelPreview && !ctx.previews.on()) channel = Copy.channel(applet.sourceKind)
        val tone: Tone =
            if (applet.dev()) Status.Tone.PURPLE else if (applet.fromRepository()) Status.Tone.GREEN else Status.Tone.GRAY
        pills.addView(Status.pill(ctx.context, channel, tone))
        if (applet.privateRepo) {
            val gap: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
            gap.setMarginStart(Brand.dp(ctx.context, 6f))
            pills.addView(
                Status.iconPill(
                    ctx.context,
                    "Private",
                    Status.Tone.GRAY,
                    R.drawable.ns_lock
                ), gap
            )
        }
        return if (pills.getChildCount() == 0) null else pills
    }

    /** The description (preview), then what it uses: its websites and servelets (wired). */
    private fun about(ctx: Screen, page: Kit.Page, applet: Models.Applet) {
        if (ctx.previews.on() && applet.description != null) {
            page.add(Kit.sectionPreview(ctx.context, "About"))
            page.card()
                .padded(Brand.text(ctx.context, applet.description, Brand.Style.BODY, Brand.INK))
            page.add(Kit.previewFooter(ctx.context))
        }
        if (applet.origins.isEmpty() && applet.localServices.isEmpty()) return
        page.add(Kit.section(ctx.context, "Uses"))
        val card: Card = page.card()
        for (origin in applet.origins) {
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES)
                    .title(Copy.host(origin)).subtitle("Website").build()
            )
        }
        for (servelet in applet.localServices) {
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS)
                    .title(servelet).subtitle("Servelet")
                    .chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.DATA,
                            Route.of(Route.Name.ServeletDetail).servelet(servelet)
                        )
                    }).build()
            )
        }
    }

    /** The settings rows: sub-pages, Permissions, and the notifications and recents switches. */
    private fun settings(ctx: Screen, page: Kit.Page, applet: Models.Applet, runs: Boolean) {
        page.add(Kit.section(ctx.context, "Settings"))
        val card: Card = page.card()
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_cpu, Brand.TILE_RUNTIME, "Runtime", null,
                Runnable { ctx.push(Route.of(Route.Name.AppletRuntime).applet(applet.id)) })
        )
        if (!applet.origins.isEmpty()) {
            card.add(
                Kit.nav(
                    ctx.context, R.drawable.ns_globe, Brand.TILE_SITES, "Websites & sign-in",
                    if (ctx.actions.separateSignIn(applet.id)) "Separate" else "Shared",
                    Runnable { ctx.push(Route.of(Route.Name.AppletSites).applet(applet.id)) })
            )
        }
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_drive, Brand.TILE_STORAGE, "Storage", null,
                Runnable { ctx.push(Route.of(Route.Name.AppletStorage).applet(applet.id)) })
        )
        card.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_tag,
                Brand.TILE_UPDATES,
                "Version & channel",
                applet.version,
                Runnable { ctx.push(Route.of(Route.Name.AppletVersion).applet(applet.id)) })
        )
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_shield, Brand.TILE_SITES, "Permissions", null,
                Runnable {
                    ctx.open(
                        Nav.Tab.YOU,
                        Route.of(Route.Name.Permissions).applet(applet.id)
                    )
                })
        )
        if (applet.notificationsDeclared && runs) card.add(notifications(ctx, applet))
        val recents = if (Build.VERSION.SDK_INT >= 33)
            "Hide the screen preview in recent apps."
        else
            "Hide the preview in recent apps and block screenshots."
        card.add(
            Controls.switchRow(
                ctx.context,
                R.drawable.ns_lock,
                Brand.TILE_RUNTIME,
                "Hide screen preview",
                recents,
                ctx.actions.hiddenInRecents(applet.id),
                null,
                Consumer { on: Boolean -> ctx.actions.setHiddenInRecents(applet.id, on) })
        )
    }

    /** "Notifications", off until the user turns it on. Android may refuse, which turns it back off. */
    private fun notifications(ctx: Screen, applet: Models.Applet): View? {
        val declaration: JSONObject? =
            if (applet.entry == null) null else applet.entry.optJSONObject("notifications")
        val detail: String = if (declaration != null && declaration.has("service"))
            applet.name + " checks for notifications about every " + Ui.minutes(
                declaration.optInt(
                    "intervalMinutes",
                    60
                )
            ) + "."
        else
            applet.name + " can notify you while it runs."
        return Controls.switchRow(
            ctx.context, R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS, "Notifications", detail,
            ctx.actions.notificationsOn(applet.id), null, Consumer { on: Boolean ->
                if (on == ctx.actions.notificationsOn(applet.id)) return@Consumer
                ctx.actions.setNotificationsOn(
                    applet.id,
                    on,
                    { result -> if (result != on) ctx.refresh() })
            })
    }

    /** Outside services: each with its connection state, opening Service connections. */
    private fun services(ctx: Screen, page: Kit.Page, applet: Models.Applet) {
        if (applet.services.isEmpty()) return
        page.add(Kit.section(ctx.context, "Outside services"))
        val card: Card = page.card()
        val store: Store = ctx.actions.connections()
        for (service in applet.services) {
            val status: Connections.Status = store.status(applet.id, service)
            val row: Kit.Row =
                Kit.Row(ctx.context).icon(R.drawable.ns_link, Brand.MUTED).title(service)
                    .subtitle(if (status.connected && status.address != null) Copy.host(status.address) else null)
                    .chevron()
                    .click(Runnable { ctx.actions.openConnections(applet.id) })
            if (status.failure != null) row.pill("Last request failed", Status.Tone.RED)
            else if (status.connected) row.pill("Connected", Status.Tone.GREEN)
            else row.pill("Not connected", Status.Tone.GRAY)
            card.add(row.build())
        }
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_key, Brand.TILE_SERVELETS, "Service connections", null,
                Runnable { ctx.actions.openConnections(applet.id) })
        )
        page.add(Kit.footer(ctx.context, "Manage server addresses and access tokens."))
    }

    /** Troubleshooting: the debug log switch, and sharing or deleting the log. */
    private fun troubleshooting(ctx: Screen, page: Kit.Page, applet: Models.Applet) {
        page.add(Kit.section(ctx.context, "Troubleshooting"))
        val card: Card = page.card()
        card.add(
            Controls.switchRow(
                ctx.context, R.drawable.ns_bug, Brand.TILE_LOGS, "Debug log",
                "Record applet activity to troubleshoot problems. Recording stops after 7 days.",
                ctx.actions.debugLog(applet.id), null, Consumer { on: Boolean ->
                    ctx.actions.setDebugLog(applet.id, on)
                    ctx.refresh()
                })
        )
        if (ctx.actions.debugLogExists(applet.id)) {
            card.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_share, Brand.MUTED).title("Share debug log")
                    .subtitle("Choose who receives the log for " + applet.name)
                    .click(Runnable { ctx.actions.shareDebugLog(applet.id) }).build()
            )
            card.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_trash, Brand.MUTED)
                    .title("Delete debug log")
                    .click(Runnable {
                        ctx.actions.deleteDebugLog(applet.id)
                        ctx.refresh()
                    }).build()
            )
        }
    }

    /** The old info page's Details, as key-value rows. */
    private fun details(ctx: Screen, page: Kit.Page, applet: Models.Applet) {
        page.add(Kit.section(ctx.context, "Details"))
        val card: Card = page.card()
        if (applet.publisher != null) card.add(
            Kit.keyValue(
                ctx.context,
                "Publisher",
                applet.publisher,
                false
            )
        )
        card.add(Kit.keyValue(ctx.context, "Source", Ui.sourceText(applet.source), false))
        if (applet.path != null && "." != applet.path) card.add(
            Kit.keyValue(
                ctx.context,
                "Folder",
                "/" + applet.path,
                true
            )
        )
        val installed: String? = Copy.date(applet.installedAt)
        if (installed != null) card.add(Kit.keyValue(ctx.context, "Installed", installed, false))
        if (applet.bundleSha256 != null) card.add(
            Kit.keyValue(
                ctx.context,
                "Files",
                "Checked · " + Copy.shortHash(applet.bundleSha256),
                false
            )
        )
        card.add(
            Kit.keyValue(
                ctx.context,
                "Storage",
                if (applet.storage) "Keeps data on this phone" else "None",
                false
            )
        )
        card.add(Kit.keyValue(ctx.context, "Applet id", applet.id, true))
    }

    /** Development: the repository (wired), and issue and pull request counts (preview). */
    private fun development(ctx: Screen, page: Kit.Page, applet: Models.Applet) {
        if (applet.repository == null) return
        val counts: Boolean = ctx.previews.on()
        page.add(
            if (counts) Kit.sectionPreview(
                ctx.context,
                "Development"
            ) else Kit.section(ctx.context, "Development")
        )
        val card: Card = page.card()
        card.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY).title("Repository")
                .subtitle(applet.repository)
                .subtitleMono().chevron().click(Runnable {
                    ctx.open(
                        Nav.Tab.FACTORY,
                        Route.of(Route.Name.Repo).repo(applet.repository)
                    )
                }).build()
        )
        if (counts) {
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_issue, Brand.TILE_FACTORY)
                    .title("Open issues")
                    .value(applet.openIssues.toString()).build()
            )
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_pull_request, Brand.TILE_FACTORY)
                    .title("Open pull requests")
                    .value(applet.openPulls.toString()).build()
            )
            page.add(Kit.previewFooter(ctx.context))
        }
    }

    /** An applet that is gone (removed while its page was open). */
    private fun gone(ctx: Screen): View? {
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""))
        page.inset(
            Kit.empty(
                ctx.context,
                R.drawable.ns_grid,
                "This applet isn't installed",
                "Moksha may still be deleting its data.",
                "Back to Applets",
                Runnable { ctx.nav.popTo(Route.Name.Main) }), 24
        )
        return page.root
    }

    /** The sub-pages' header: back link and title, with the applet's name and tile above the intro. */
    private fun subPage(
        ctx: Screen,
        applet: Models.Applet?,
        title: String?,
        intro: CharSequence?
    ): Kit.Page {
        ctx.title(title)
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, title, intro))
        return page
    }

    // -----------------------------------------------------------------------------------------
    // AppletRuntime
    fun runtime(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        val page: Kit.Page =
            subPage(ctx, applet, "Runtime", "How " + applet.name + " runs on this phone.")

        page.add(Kit.section(ctx.context, "Website engine"))
        val engine = if (GECKO == ctx.actions.engine(applet.id)) GECKO else WEBVIEW
        page.inset(
            Controls.segmented(
                ctx.context,
                arrayOf<String>("WebView", "GeckoView"),
                if (GECKO == engine) 1 else 0,
                IntConsumer { index: Int ->
                    val picked = if (index == 1) GECKO else WEBVIEW
                    if (picked == engine) return@IntConsumer
                    confirmEngine(ctx, applet, picked, ctx::refresh)
                }), 0
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Choose how " + applet.name + " loads websites. Applet screens always use Android WebView."
            )
        )

        if (!ctx.previews.on()) {
            page.add(Kit.footer(ctx.context, "Live activity isn't available yet."))
            runtimeControls(ctx, page)
            return page.root
        }
        val runtime: AppletRuntime = ctx.data.runtime(applet.id)
        page.add(Kit.sectionPreview(ctx.context, "State"))
        val state: Card = page.card()
        state.add(
            Kit.Row(ctx.context)
                .dot(if (runtime.running) Brand.DOT_GREEN else Brand.DOT_GRAY, runtime.state)
                .title(runtime.state).subtitle(runtime.detail)
                .value(if (runtime.memoryBytes >= 0) Copy.size(runtime.memoryBytes) else null)
                .build()
        )
        if (!runtime.contexts.isEmpty()) {
            val started: Int = runtime.contexts.size
            val count =
                if (runtime.contextsDeclared > started) started.toString() + " of " + runtime.contextsDeclared + " started" else started.toString()
            page.add(Kit.sectionPreview(ctx.context, "Contexts · " + count))
            val contexts: Card = page.card()
            for (slot in runtime.contexts) {
                contexts.add(
                    Kit.Row(ctx.context).dot(
                        if (slot.ready) Brand.DOT_GREEN else Brand.DOT_AMBER,
                        if (slot.ready) "Ready" else "Loading"
                    )
                        .title(slot.name).subtitle(slot.url + "\n" + slot.document).subtitleLines(2)
                        .build()
                )
            }
        }
        page.add(Kit.sectionPreview(ctx.context, "Activity"))
        val activity: Card = page.card()
        activity.add(Kit.keyValue(ctx.context, "Watches", runtime.watches.toString(), false))
        activity.add(
            Kit.keyValue(
                ctx.context,
                "Inputs today",
                runtime.inputsToday.toString(),
                false
            )
        )
        activity.add(
            Kit.keyValue(
                ctx.context,
                "Pending requests",
                runtime.pendingRequests.toString() + " of " + runtime.pendingMax,
                false
            )
        )
        if (runtime.lastSnapshot != null) activity.add(
            Kit.keyValue(
                ctx.context,
                "Last snapshot",
                runtime.lastSnapshot,
                false
            )
        )
        if (runtime.largestDocument > 0) {
            activity.add(
                Kit.keyValue(
                    ctx.context,
                    "Largest document",
                    Copy.size(runtime.largestDocument) + " of " + Copy.size(runtime.documentMax),
                    false
                )
            )
        }
        if (!runtime.failedInputs.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Failed inputs"))
            val failed: Card = page.card()
            for (input in runtime.failedInputs) {
                failed.add(
                    Kit.Row(ctx.context).dot(Brand.DOT_RED, "Failed").title(input.input)
                        .subtitle(input.target + " · " + input.code)
                        .value(input.time).build()
                )
            }
        }
        page.add(Kit.sectionPreview(ctx.context, "Limits"))
        val limits: Card = page.card()
        limits.padded(
            Visuals.meter(
                ctx.context,
                "Pending requests",
                runtime.pendingRequests.toString() + " / " + runtime.pendingMax,
                if (runtime.pendingMax == 0) 0f else runtime.pendingRequests.toFloat() / runtime.pendingMax,
                Brand.ACCENT,
                null
            )
        )
        if (runtime.largestDocument > 0) {
            limits.padded(
                Visuals.meter(
                    ctx.context,
                    "Largest stored document",
                    Copy.size(runtime.largestDocument) + " / " + Copy.size(runtime.documentMax),
                    runtime.largestDocument.toFloat() / runtime.documentMax,
                    Brand.ACCENT,
                    null
                )
            )
        }
        page.add(Kit.previewFooter(ctx.context))
        runtimeControls(ctx, page)
        return page.root
    }

    /** Reload, Restart and Stop: shown at the end, disabled until the host can do them for one applet. */
    private fun runtimeControls(ctx: Screen, page: Kit.Page) {
        page.add(Kit.section(ctx.context, "Controls"))
        val controls: Card = page.card()
        val reason = "Not available yet"
        controls.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_refresh, Brand.MUTED).title("Reload")
                .subtitle(reason).enabled(false, reason).build()
        )
        controls.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_play, Brand.MUTED).title("Restart")
                .subtitle(reason).enabled(false, reason).build()
        )
        controls.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_stop, Brand.MUTED).title("Stop")
                .subtitle(reason).enabled(false, reason).build()
        )
        page.column.addView(Kit.space(ctx.context, 24))
    }

    // -----------------------------------------------------------------------------------------
    // AppletSites
    fun sites(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        val page: Kit.Page = subPage(
            ctx,
            applet,
            "Websites & sign-in",
            applet.name + " uses these websites. Sign in to them in Moksha."
        )
        val separate: Boolean = ctx.actions.separateSignIn(applet.id)
        val engine = if (GECKO == ctx.actions.engine(applet.id)) GECKO else WEBVIEW
        val site: SiteData = ctx.actions.sitesFor(applet.id)

        if (!applet.origins.isEmpty()) {
            page.add(Kit.section(ctx.context, "Websites"))
            val card: Card = page.card()
            for (origin in applet.origins) {
                val row: Kit.Row = Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES)
                    .title(Copy.host(origin))
                if (!site.readsCookies()) {
                    row.subtitle("Sign-in state unknown in GeckoView")
                } else if (site.hasCookies(origin)) {
                    row.pill("Signed in", Status.Tone.GREEN)
                } else {
                    row.subtitle("Not signed in")
                }
                if (!applet.incompatible && !applet.erasing) {
                    row.accessory(
                        Controls.small(
                            ctx.context,
                            "Sign in",
                            Runnable { ctx.actions.openSite(applet.id, origin) })
                    )
                }
                card.add(row.build())
            }
        }

        page.add(Kit.section(ctx.context, "Sign-in profile"))
        val profile: Card = page.card()
        val available = ctx.actions.separateSignInAvailable() || GECKO == engine
        profile.add(
            Controls.radioRow(
                ctx.context,
                "Shared",
                "Use the same website accounts as your other applets.",
                !separate,
                true,
                Runnable {
                    if (!separate) return@Runnable
                    Sheets.confirm(
                        ctx.context, "Switch to shared sign-in?",
                        applet.name + " will use your shared website accounts. This deletes its separate sign-ins.",
                        "Sign out", true, Runnable {
                            ctx.actions.setSeparateSignIn(applet.id, false)
                            ctx.refresh()
                        })
                })
        )
        if (available) {
            profile.add(
                Controls.radioRow(
                    ctx.context,
                    "Separate",
                    "Sign in separately without changing accounts in other applets.",
                    separate,
                    true,
                    Runnable {
                        if (separate) return@Runnable
                        ctx.actions.setSeparateSignIn(applet.id, true)
                        ctx.refresh()
                    })
            )
        } else {
            profile.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_lock, Brand.MUTED)
                    .title("Use a separate sign-in")
                    .subtitle("Needs GeckoView on this phone").chevron()
                    .click(Runnable { ctx.actions.offerSeparateSignIn(applet.id) }).build()
            )
        }
        if (!separate) {
            val sharing = sharingWith(ctx, applet)
            if (!sharing.isEmpty()) page.add(
                Kit.footer(
                    ctx.context,
                    "Shares sign-ins with " + Copy.and(sharing) + "."
                )
            )
        }

        page.add(Kit.section(ctx.context, "Website engine"))
        val engines: Card = page.card()
        engines.add(
            Controls.radioRow(
                ctx.context, engineName(WEBVIEW), "Built into Android", WEBVIEW == engine, true,
                Runnable {
                    if (WEBVIEW != engine) confirmEngine(
                        ctx,
                        applet,
                        WEBVIEW,
                        ctx::refresh
                    )
                })
        )
        engines.add(
            Controls.radioRow(
                ctx.context,
                engineName(GECKO),
                "Firefox's engine, included in Moksha",
                GECKO == engine,
                true,
                Runnable { if (GECKO != engine) confirmEngine(ctx, applet, GECKO, ctx::refresh) })
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Choose how " + applet.name + " loads websites. Applet screens always use Android WebView."
            )
        )

        if (!applet.origins.isEmpty()) {
            page.column.addView(Kit.space(ctx.context, 16))
            val out: Card = page.card()
            out.add(
                Kit.action(
                    ctx.context,
                    "Sign out of these websites",
                    true,
                    null,
                    Runnable { signOut(ctx, applet, site) })
            )
        }
        return page.root
    }

    /** Other applets on the shared sign-in that use one of this applet's websites. */
    private fun sharingWith(ctx: Screen, applet: Models.Applet): MutableList<String?> {
        val names: MutableList<String?> = ArrayList<String?>()
        for (other in ctx.data.applets()) {
            if (other.id == applet.id || ctx.actions.separateSignIn(other.id)) continue
            for (origin in other.origins) {
                if (applet.origins.contains(origin)) {
                    names.add(other.name)
                    break
                }
            }
        }
        return names
    }

    private fun engineName(engine: String?): String {
        return if (GECKO == engine) "GeckoView" else "Android WebView (default)"
    }

    /** Switching engines reloads the applet and signs it in again there, so it asks first. */
    fun confirmEngine(ctx: Screen, applet: Models.Applet, engine: String?, done: Runnable?) {
        val name: String = applet.name
        val to = if (GECKO == engine) "GeckoView" else "Android WebView"
        val from = if (GECKO == engine) "WebView" else "GeckoView"
        val losesSeparate =
            ctx.actions.separateSignIn(applet.id) && (GECKO != engine) && !ctx.actions.separateSignInAvailable()
        val shared = if (losesSeparate)
            " This phone's WebView can't keep a separate sign-in, so " + name + " will share the sign-in other applets use there."
        else
            ""
        Sheets.confirm(
            ctx.context, "Switch " + name + " to " + to + "?",
            name + " will reload. Sign in again to its websites in " + to + ". You'll stay signed in on " + from + "." + shared,
            "Switch", false, Runnable {
                ctx.actions.setEngine(applet.id, engine)
                if (done != null) done.run()
            })
    }

    /** "Sign out of these websites": deletes the cookies and site data of the applet's websites. */
    private fun signOut(ctx: Screen, applet: Models.Applet, site: SiteData) {
        val users: MutableList<String?> = ArrayList<String?>()
        users.add(applet.name)
        if (!ctx.actions.separateSignIn(applet.id)) for (other in sharingWith(
            ctx,
            applet
        )) if (!users.contains(other)) users.add(other)
        val title = if (applet.origins.size == 1)
            "Sign out of " + Copy.host(applet.origins.get(0)) + "?"
        else
            "Sign out of " + applet.origins.size + " sites?"
        Sheets.confirm(
            ctx.context,
            title,
            ("Moksha deletes the cookies and site data these websites stored on this phone. "
                    + Copy.and(users) + " will ask you to sign in again. You keep your applet data."),
            "Sign out",
            true,
            Runnable {
                site.signOut(
                    ArrayList<String>(applet.origins),
                    ctx.actions.visitedUrls(),
                    Runnable {
                        ctx.actions.websiteDataRemoved()
                        ctx.refresh()
                    })
            })
    }

    // -----------------------------------------------------------------------------------------
    // AppletStorage
    fun storage(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        val page: Kit.Page =
            subPage(ctx, applet, "Storage", "What " + applet.name + " keeps on this phone.")

        if (ctx.previews.on()) {
            val storage: StorageBreakdown = ctx.data.storage(applet.id)
            page.add(Kit.sectionPreview(ctx.context, "Breakdown"))
            val segments: MutableList<Visuals.Segment?> = ArrayList<Visuals.Segment?>()
            val colors = intArrayOf(
                Brand.TILE_APPLETS,
                Brand.TILE_LOGS,
                Brand.TILE_SITES,
                Brand.GOLD,
                Brand.TILE_RUNTIME
            )
            for (i in storage.buckets.indices) {
                val bucket: Models.Bucket = storage.buckets.get(i)
                segments.add(
                    Visuals.Segment(
                        bucket.label,
                        Copy.size(bucket.bytes),
                        bucket.bytes.toFloat(),
                        colors[i % colors.size]
                    )
                )
            }
            val total: Array<String?> =
                Copy.megabytes(storage.totalBytes).split(" ".toRegex(), limit = 2).toTypedArray()
            val card: Card = page.card()
            card.padded(
                Visuals.storageSummary(
                    ctx.context,
                    total[0],
                    if (total.size > 1) total[1] else "",
                    "Used by " + applet.name,
                    segments
                )
            )
            if (!storage.documents.isEmpty()) {
                page.add(Kit.sectionPreview(ctx.context, "Stored documents"))
                val documents: Card = page.card()
                for (document in storage.documents) documents.add(
                    Kit.keyValue(
                        ctx.context,
                        document[0],
                        document[1],
                        true
                    )
                )
            }
            if (storage.servelet != null) {
                val servelet: Card = page.card()
                (servelet.getLayoutParams() as LinearLayout.LayoutParams).topMargin =
                    Brand.dp(ctx.context, 12f)
                servelet.add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS)
                        .title(storage.servelet.label)
                        .subtitle(storage.servelet.detail).value(Copy.size(storage.servelet.bytes))
                        .build()
                )
            }
            page.add(Kit.previewFooter(ctx.context))
        } else {
            page.add(Kit.section(ctx.context, "Breakdown"))
            page.card().add(
                Kit.Row(ctx.context).tile(R.drawable.ns_drive, Brand.TILE_STORAGE)
                    .title(if (applet.storage) "Keeps data on this phone" else "Keeps no data")
                    .subtitle("Sizes unavailable").build()
            )
        }

        page.add(Kit.section(ctx.context, "Actions"))
        val actions: Card = page.card()
        val later = "Not available yet"
        actions.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_refresh, Brand.MUTED)
                .title("Clear saved screens").subtitle(Copy.COMING_LATER)
                .enabled(false, later).build()
        )
        if (ctx.actions.debugLogExists(applet.id)) {
            actions.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_trash, Brand.MUTED)
                    .title("Delete debug log")
                    .click(Runnable {
                        ctx.actions.deleteDebugLog(applet.id)
                        ctx.refresh()
                    }).build()
            )
        }
        if (applet.storage && !applet.erasing) {
            actions.add(
                Kit.action(
                    ctx.context, "Clear applet data…", true, null,
                    Runnable {
                        ctx.push(
                            Route.of(Route.Name.Uninstall).applet(applet.id).filter(CLEAR)
                        )
                    })
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Clearing data leaves the applet installed and keeps your sign-ins and service connections."
            )
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // AppletVersion
    fun version(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        val page: Kit.Page = subPage(ctx, applet, "Version & channel", null)

        page.add(Kit.section(ctx.context, "Installed"))
        val installed: Card = page.card()
        installed.add(
            Kit.keyValue(
                ctx.context,
                "Version",
                if (applet.version == null) "—" else applet.version,
                true
            )
        )
        installed.add(Kit.keyValue(ctx.context, "Source", Ui.sourceText(applet.source), false))
        val date: String? = Copy.date(applet.installedAt)
        if (date != null) installed.add(Kit.keyValue(ctx.context, "Installed", date, false))

        if (applet.update != null) {
            if (applet.update.withdrawn) {
                page.inset(
                    Status.note(
                        ctx.context, Status.Note.ERROR, "Withdrawn.",
                        "The publisher withdrew " + applet.version + ". Install another version or keep this one to dismiss this notice."
                    ), 16
                )
                page.inset(Controls.secondary(ctx.context, "Keep this version", Runnable {
                    ctx.actions.keepVersion(applet.id)
                    ctx.refresh()
                }), 8)
            } else if (applet.update.incompatible != null) {
                page.inset(
                    Status.note(
                        ctx.context, Status.Note.WARN, "Needs a newer version of Moksha.",
                        applet.update.version + " is out, but " + applet.update.incompatible
                    ), 16
                )
            }
        }

        page.add(Kit.section(ctx.context, "Updates"))
        val updates: Card = page.card()
        val offered = AppletsScreens.offered(applet)
        if (offered != null) {
            updates.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_arrow_up, Brand.TILE_UPDATES)
                    .title("Update to " + offered)
                    .pill(
                        if (applet.update.prerelease) "Pre-release" else "Ready",
                        Status.Tone.BLUE
                    )
                    .click(Runnable { ctx.actions.checkUpdates(applet.id, true) }).build()
            )
        }
        updates.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_refresh, Brand.TILE_UPDATES)
                .title("Check for updates")
                .subtitle(Copy.lastChecked(ctx.data.updatesCheckedAt()))
                .click(Runnable { ctx.actions.checkUpdates(applet.id, true) }).build()
        )
        if (applet.fromRepository()) {
            updates.add(
                Kit.nav(
                    ctx.context,
                    R.drawable.ns_branch,
                    Brand.TILE_FACTORY,
                    "Install another version",
                    null,
                    Runnable {
                        AddScreens.changeVersion(
                            ctx,
                            Ui.repositoryInput(applet.sourceKind, applet.repository),
                            applet.id
                        )
                    })
            )
        }
        updateProblem(ctx, page, applet, 16)

        if (ctx.previews.on() && applet.fromGithub()) {
            page.add(Kit.sectionPreview(ctx.context, "Channel"))
            val channel: Card = page.card()
            val pre = "Pre-release" == applet.channel
            channel.add(
                Controls.radioRow(
                    ctx.context,
                    "Releases",
                    "Stable releases",
                    !pre,
                    false,
                    null
                )
            )
            channel.add(
                Controls.radioRow(
                    ctx.context,
                    "Pre-releases",
                    "Try versions before their public release",
                    pre,
                    false,
                    null
                )
            )
            channel.add(
                Controls.radioRow(
                    ctx.context,
                    "A branch or pull request",
                    "Builds from Factory",
                    false,
                    false,
                    null
                )
            )
            page.add(
                Kit.footer(
                    ctx.context,
                    "These channels are examples. You can't switch channels yet."
                )
            )
        }

        page.add(Kit.section(ctx.context, "Provenance"))
        val provenance: Card = page.card()
        if (applet.publisher != null) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Publisher",
                applet.publisher,
                false
            )
        )
        if (applet.repository != null) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Repository",
                applet.repository,
                true
            )
        )
        if (applet.privateRepo) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Visibility",
                "Private",
                false
            )
        )
        if (applet.path != null && "." != applet.path) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Folder",
                "/" + applet.path,
                true
            )
        )
        if (applet.bundleSha256 != null) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Files",
                "Checked · " + Copy.shortHash(applet.bundleSha256),
                false
            )
        )
        if (provenance.getChildCount() == 0) provenance.add(
            Kit.keyValue(
                ctx.context,
                "Source",
                Ui.sourceText(applet.source),
                false
            )
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // Uninstall
    /** The Uninstall modal: Remove, or Clear data when the route's filter is [.CLEAR]. */
    fun uninstall(ctx: Screen, route: Route): View? {
        val applet: Models.Applet? = ctx.data.applet(route.appletId)
        if (applet == null) return gone(ctx)
        val clear = CLEAR == route.filter
        ctx.title(if (clear) "Clear data" else "Uninstall")
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.flowBar(ctx.context, "Cancel", ctx::back, null, null))

        val top: LinearLayout = Kit.horizontal(ctx.context)
        top.setGravity(Gravity.CENTER_VERTICAL)
        top.addView(
            Visuals.appletTile(
                ctx.context,
                applet.name,
                applet.accent,
                applet.icon,
                56,
                false,
                false
            ),
            LinearLayout.LayoutParams(Brand.dp(ctx.context, 56f), Brand.dp(ctx.context, 56f))
        )
        val titleLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        titleLayout.setMarginStart(Brand.dp(ctx.context, 14f))
        top.addView(
            Brand.heading(
                ctx.context,
                (if (clear) "Clear " + applet.name + " data?" else "Uninstall " + applet.name + "?"),
                Brand.Style.HEADLINE
            ),
            titleLayout
        )
        page.inset(top, 8)

        page.add(Kit.section(ctx.context, "Also erased"))
        val erased: Card = page.card()
        if (clear) {
            erased.add(erasedRow(ctx, R.drawable.ns_database, "Everything it saved on this phone"))
        } else {
            erased.add(erasedRow(ctx, R.drawable.ns_file, "Its screens and files"))
            if (applet.storage) erased.add(
                erasedRow(
                    ctx,
                    R.drawable.ns_database,
                    "Everything it saved on this phone"
                )
            )
            if (!applet.services.isEmpty()) erased.add(
                erasedRow(
                    ctx,
                    R.drawable.ns_key,
                    "Its service addresses and tokens"
                )
            )
        }

        val body: MutableList<String?> = ArrayList<String?>()
        if (clear) body.add("This erases everything " + applet.name + " saved on this phone. The applet, your website sign-ins and service connections stay.")
        val shared = sharedServelets(ctx, applet)
        if (shared != null) body.add(shared)
        val hosts: MutableList<String?> = ArrayList<String?>()
        for (origin in applet.origins) hosts.add(Copy.host(origin))
        val sites: String? = if (hosts.isEmpty()) "the websites it used" else Copy.and(hosts)
        val separate: Boolean = ctx.actions.separateSignIn(applet.id)
        if (!clear) {
            body.add(
                if (separate)
                    "Its separate sign-in to " + sites + " is deleted with it."
                else
                    "You stay signed in to " + sites + ". Other applets that use them keep working."
            )
        }
        for (text in body) page.column.addView(
            Brand.text(
                ctx.context,
                text,
                Brand.Style.BODY,
                Brand.MUTED
            ), Kit.margins(ctx.context, 28, 14, 0)
        )

        val signOut = booleanArrayOf(false)
        if (!clear && !separate && !applet.origins.isEmpty()) {
            page.column.addView(Kit.space(ctx.context, 12))
            page.card().add(
                Controls.checkboxRow(
                    ctx.context, null, 0, "Also sign out of these websites", sites, false, true,
                    Consumer { on: Boolean -> signOut[0] = on })
            )
        }

        val site: SiteData = ctx.actions.sitesFor(applet.id)
        val origins: MutableList<String> = ArrayList<String>(applet.origins)
        val label = if (clear) "Clear data" else "Uninstall and erase"
        val button: View = Controls.danger(ctx.context, label, Runnable {
            if (signOut[0]) site.signOut(
                origins,
                ctx.actions.visitedUrls(),
                ctx.actions::websiteDataRemoved
            )
            ctx.data.markErasing(applet.id)
            if (clear) {
                ctx.actions.clearData(applet.id)
                ctx.back()
            } else {
                ctx.actions.removeApplet(applet.id)
                ctx.nav.popTo(Route.Name.Main)
            }
            ctx.refresh()
        })
        button.setEnabled(!applet.erasing)
        page.bottom(Controls.actionBar(ctx.context, button))
        return page.root
    }

    private fun erasedRow(ctx: Screen, icon: Int, title: String?): View? {
        return Kit.Row(ctx.context).icon(icon, Brand.DANGER).title(title).build()
    }

    /** "Its servelet bookmarks stays: X uses it too." when another installed applet lists the same servelet. */
    private fun sharedServelets(ctx: Screen, applet: Models.Applet): String? {
        val sentences: MutableList<String?> = ArrayList<String?>()
        for (servelet in applet.localServices) {
            val users: MutableList<String?> = ArrayList<String?>()
            for (other in ctx.data.applets()) if (other.id != applet.id && other.localServices.contains(
                    servelet
                )
            ) users.add(other.name)
            if (users.isEmpty()) continue
            sentences.add("The servelet " + servelet + " stays because " + Copy.and(users) + (if (users.size == 1) " uses" else " use") + " it too.")
        }
        return if (sentences.isEmpty()) null else java.lang.String.join(" ", sentences)
    }
}
