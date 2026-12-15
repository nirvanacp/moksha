package hacklet.nirvana.computer.settings.screens;

import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.SiteData;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Controls;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Nav;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;
import hacklet.nirvana.computer.settings.Sheets;
import hacklet.nirvana.computer.settings.Status;
import hacklet.nirvana.computer.settings.Visuals;
import hacklet.nirvana.computer.settings.data.Copy;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.AppletRuntime;
import hacklet.nirvana.computer.settings.data.Models.Bucket;
import hacklet.nirvana.computer.settings.data.Models.ContextSlot;
import hacklet.nirvana.computer.settings.data.Models.FailedInput;
import hacklet.nirvana.computer.settings.data.Models.StorageBreakdown;
import hacklet.nirvana.computer.ui.Connections;
import hacklet.nirvana.computer.ui.Ui;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * The applet page (AppletDetail) and its sub-pages: Runtime, Websites &amp; sign-in, Storage,
 * Version &amp; channel and the Uninstall modal, plan 7.1. The settings and actions port the old
 * applet info page ({@code ui/Manage}) one to one; what Moksha doesn't report yet is preview.
 */
public final class AppletPage {
    private AppletPage() {}

    static final String WEBVIEW = "webview", GECKO = "gecko";
    /** The Uninstall route's filter for the Clear data mode. */
    static final String CLEAR = "clear";

    // -----------------------------------------------------------------------------------------
    // AppletDetail

    public static View detail(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        ctx.title(applet.name);
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "",
            applet.erasing ? null : Kit.iconButton(ctx.context, R.drawable.ns_more, "More actions", 0, () -> AppletSheets.quickActions(ctx, applet))));
        boolean runs = !applet.incompatible && !applet.erasing;
        String offered = AppletsScreens.offered(applet);

        page.add(Kit.hero(ctx.context, Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, 80, false, !runs), 80,
            applet.name, heroMeta(applet), channelPill(ctx, applet)));

        if (applet.erasing) {
            page.inset(Status.note(ctx.context, Status.Note.GRAY, R.drawable.ns_clock, Copy.ERASING,
                "Moksha is erasing " + applet.name + "'s data. You can open it when this finishes."), 8);
        } else if (applet.incompatible) {
            String why = applet.mismatches.isEmpty() ? "Update Moksha or choose a compatible applet version." : String.join(" ", applet.mismatches);
            page.inset(Status.note(ctx.context, Status.Note.ERROR, "Can't run.", why), 8);
        } else if (applet.update != null && applet.update.withdrawn) {
            page.inset(Status.note(ctx.context, Status.Note.ERROR, "Withdrawn.",
                "The publisher withdrew this version. Choose another under Version & channel."), 8);
        }
        if (!applet.erasing) updateProblem(ctx, page, applet, 8);

        if (!applet.erasing) {
            View open = Controls.primary(ctx.context, "Open", R.drawable.ns_play, () -> ctx.actions.openApplet(applet.id));
            open.setEnabled(runs);
            View second = offered != null
                ? Controls.secondary(ctx.context, "Update to " + offered, R.drawable.ns_arrow_up, () -> ctx.actions.checkUpdates(applet.id, true))
                : null;
            page.inset(second == null ? open : Controls.pair(ctx.context, open, second), 16);

            String share = AppletSheets.shareUrl(applet);
            page.inset(Kit.quickActions(ctx.context,
                new Kit.Action(R.drawable.ns_home_screen, "Home screen", () -> AppletSheets.homeDrawer(ctx, applet), runs),
                new Kit.Action(R.drawable.ns_bug, "Report", () -> ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft).applet(applet.id))),
                new Kit.Action(R.drawable.ns_list, "Logs", () -> ctx.open(Nav.Tab.DATA, Route.of(Route.Name.Logs).applet(applet.id))),
                new Kit.Action(R.drawable.ns_share, "Share link", share == null ? null : () -> AppletSheets.shareLink(ctx, applet, share), share != null)), 16);
        }

        about(ctx, page, applet);
        settings(ctx, page, applet, runs);
        services(ctx, page, applet);
        troubleshooting(ctx, page, applet);
        details(ctx, page, applet);
        development(ctx, page, applet);

        if (!applet.erasing) {
            page.add(Kit.section(ctx.context, "Danger zone"));
            Kit.Card danger = page.card();
            if (applet.storage) {
                danger.add(Kit.action(ctx.context, "Clear data…", true, null,
                    () -> ctx.push(Route.of(Route.Name.Uninstall).applet(applet.id).filter(CLEAR))));
            }
            danger.add(Kit.action(ctx.context, "Uninstall…", true, null, () -> ctx.push(Route.of(Route.Name.Uninstall).applet(applet.id))));
        }

        List<String> meta = new ArrayList<>();
        String installed = Copy.date(applet.installedAt);
        if (installed != null) meta.add("Installed " + installed);
        meta.add(Ui.sourceText(applet.source));
        page.add(Kit.footerMeta(ctx.context, Kit.mono(ctx.context, applet.id) + "\n" + String.join(" · ", meta)));
        return page.root;
    }

    /**
     * Why the last update check couldn't check the applet, such as a signed-out account or a
     * removed repository, with a sign-in button when signing in fixes it. Nothing when there's none.
     */
    /** The host's problems are fragments, some without a full stop: "Sign in to GitHub to check for updates". */
    private static String sentence(String text) {
        String trimmed = text.trim();
        return trimmed.matches(".*[.!?]$") ? trimmed : trimmed + ".";
    }

    static void updateProblem(Screen ctx, Kit.Page page, Applet applet, int top) {
        if (applet.updateProblem == null) return;
        page.inset(Status.note(ctx.context, Status.Note.WARN, "Couldn't check for updates.",
            sentence(applet.updateProblem) + " The installed version keeps working."), top);
        // The branch it followed was deleted: offer the repository's releases instead. The add flow
        // reads releases unless a link names a branch, and keeps the applet's data for the same source.
        if (applet.updateProblem.contains("no longer exists") && applet.fromRepository()) {
            page.inset(Controls.block(ctx.context, Controls.secondary(ctx.context, "Switch to releases", R.drawable.ns_branch,
                () -> AddScreens.changeVersion(ctx, Ui.repositoryInput(applet.sourceKind, applet.repository), applet.id)), 0), 8);
            return;
        }
        if (!applet.updateProblem.contains("Sign in")) return;
        String provider = applet.fromGitlab() ? "GitLab" : "GitHub";
        page.inset(Controls.block(ctx.context, Controls.secondary(ctx.context, "Sign in to " + provider, R.drawable.ns_person,
            () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.SignIn).filter(provider))), 0), 8);
    }

    /** "Version 0.4.0 · from github.com/owner/name". */
    private static String heroMeta(Applet applet) {
        return applet.entry != null ? Copy.versionLine(applet.entry) : applet.version;
    }

    /** The channel pill: Dev build, File, Bundled, or Releases; pre-release, branch and PR channels are previews. */
    private static View channelPill(Screen ctx, Applet applet) {
        LinearLayout pills = Kit.horizontal(ctx.context);
        pills.setGravity(Gravity.CENTER);
        String channel = applet.channel != null ? applet.channel : Copy.channel(applet.sourceKind);
        if (applet.channelPreview && !ctx.previews.on()) channel = Copy.channel(applet.sourceKind);
        Status.Tone tone = applet.dev() ? Status.Tone.PURPLE : applet.fromRepository() ? Status.Tone.GREEN : Status.Tone.GRAY;
        if (channel != null) pills.addView(Status.pill(ctx.context, channel, tone));
        if (applet.privateRepo) {
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-2, -2);
            gap.setMarginStart(Brand.dp(ctx.context, 6));
            pills.addView(Status.iconPill(ctx.context, "Private", Status.Tone.GRAY, R.drawable.ns_lock), gap);
        }
        return pills.getChildCount() == 0 ? null : pills;
    }

    /** The description (preview), then what it uses: its websites and servelets (wired). */
    private static void about(Screen ctx, Kit.Page page, Applet applet) {
        if (ctx.previews.on() && applet.description != null) {
            page.add(Kit.sectionPreview(ctx.context, "About"));
            page.card().padded(Brand.text(ctx.context, applet.description, Brand.Style.BODY, Brand.INK));
            page.add(Kit.previewFooter(ctx.context));
        }
        if (applet.origins.isEmpty() && applet.localServices.isEmpty()) return;
        page.add(Kit.section(ctx.context, "Uses"));
        Kit.Card card = page.card();
        for (String origin : applet.origins) {
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES).title(Copy.host(origin)).subtitle("Website").build());
        }
        for (String servelet : applet.localServices) {
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS).title(servelet).subtitle("Servelet")
                .chevron()
                .click(() -> ctx.open(Nav.Tab.DATA, Route.of(Route.Name.ServeletDetail).servelet(servelet))).build());
        }
    }

    /** The settings rows: sub-pages, Permissions, and the notifications and recents switches. */
    private static void settings(Screen ctx, Kit.Page page, Applet applet, boolean runs) {
        page.add(Kit.section(ctx.context, "Settings"));
        Kit.Card card = page.card();
        card.add(Kit.nav(ctx.context, R.drawable.ns_cpu, Brand.TILE_RUNTIME, "Runtime", null,
            () -> ctx.push(Route.of(Route.Name.AppletRuntime).applet(applet.id))));
        if (!applet.origins.isEmpty()) {
            card.add(Kit.nav(ctx.context, R.drawable.ns_globe, Brand.TILE_SITES, "Websites & sign-in",
                ctx.actions.separateSignIn(applet.id) ? "Separate" : "Shared",
                () -> ctx.push(Route.of(Route.Name.AppletSites).applet(applet.id))));
        }
        card.add(Kit.nav(ctx.context, R.drawable.ns_drive, Brand.TILE_STORAGE, "Storage", null,
            () -> ctx.push(Route.of(Route.Name.AppletStorage).applet(applet.id))));
        card.add(Kit.nav(ctx.context, R.drawable.ns_tag, Brand.TILE_UPDATES, "Version & channel", applet.version,
            () -> ctx.push(Route.of(Route.Name.AppletVersion).applet(applet.id))));
        card.add(Kit.nav(ctx.context, R.drawable.ns_shield, Brand.TILE_SITES, "Permissions", null,
            () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Permissions).applet(applet.id))));
        if (applet.notificationsDeclared && runs) card.add(notifications(ctx, applet));
        String recents = Build.VERSION.SDK_INT >= 33 ? "Hide the screen preview in recent apps."
            : "Hide the preview in recent apps and block screenshots.";
        card.add(Controls.switchRow(ctx.context, R.drawable.ns_lock, Brand.TILE_RUNTIME, "Hide screen preview", recents,
            ctx.actions.hiddenInRecents(applet.id), null, on -> ctx.actions.setHiddenInRecents(applet.id, on)));
    }

    /** "Notifications", off until the user turns it on. Android may refuse, which turns it back off. */
    private static View notifications(Screen ctx, Applet applet) {
        JSONObject declaration = applet.entry == null ? null : applet.entry.optJSONObject("notifications");
        String detail = declaration != null && declaration.has("service")
            ? applet.name + " checks for notifications about every " + Ui.minutes(declaration.optInt("intervalMinutes", 60)) + "."
            : applet.name + " can notify you while it runs.";
        return Controls.switchRow(ctx.context, R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS, "Notifications", detail,
            ctx.actions.notificationsOn(applet.id), null, on -> {
                if (on == ctx.actions.notificationsOn(applet.id)) return;
                ctx.actions.setNotificationsOn(applet.id, on, result -> { if (result != on) ctx.refresh(); });
            });
    }

    /** Outside services: each with its connection state, opening Service connections. */
    private static void services(Screen ctx, Kit.Page page, Applet applet) {
        if (applet.services.isEmpty()) return;
        page.add(Kit.section(ctx.context, "Outside services"));
        Kit.Card card = page.card();
        Connections.Store store = ctx.actions.connections();
        for (String service : applet.services) {
            Connections.Status status = store.status(applet.id, service);
            Kit.Row row = new Kit.Row(ctx.context).icon(R.drawable.ns_link, Brand.MUTED).title(service)
                .subtitle(status.connected && status.address != null ? Copy.host(status.address) : null).chevron()
                .click(() -> ctx.actions.openConnections(applet.id));
            if (status.failure != null) row.pill("Last request failed", Status.Tone.RED);
            else if (status.connected) row.pill("Connected", Status.Tone.GREEN);
            else row.pill("Not connected", Status.Tone.GRAY);
            card.add(row.build());
        }
        card.add(Kit.nav(ctx.context, R.drawable.ns_key, Brand.TILE_SERVELETS, "Service connections", null,
            () -> ctx.actions.openConnections(applet.id)));
        page.add(Kit.footer(ctx.context, "Manage server addresses and access tokens."));
    }

    /** Troubleshooting: the debug log switch, and sharing or deleting the log. */
    private static void troubleshooting(Screen ctx, Kit.Page page, Applet applet) {
        page.add(Kit.section(ctx.context, "Troubleshooting"));
        Kit.Card card = page.card();
        card.add(Controls.switchRow(ctx.context, R.drawable.ns_bug, Brand.TILE_LOGS, "Debug log",
            "Record applet activity to troubleshoot problems. Recording stops after 7 days.",
            ctx.actions.debugLog(applet.id), null, on -> { ctx.actions.setDebugLog(applet.id, on); ctx.refresh(); }));
        if (ctx.actions.debugLogExists(applet.id)) {
            card.add(new Kit.Row(ctx.context).icon(R.drawable.ns_share, Brand.MUTED).title("Share debug log")
                .subtitle("Choose who receives the log for " + applet.name)
                .click(() -> ctx.actions.shareDebugLog(applet.id)).build());
            card.add(new Kit.Row(ctx.context).icon(R.drawable.ns_trash, Brand.MUTED).title("Delete debug log")
                .click(() -> { ctx.actions.deleteDebugLog(applet.id); ctx.refresh(); }).build());
        }
    }

    /** The old info page's Details, as key-value rows. */
    private static void details(Screen ctx, Kit.Page page, Applet applet) {
        page.add(Kit.section(ctx.context, "Details"));
        Kit.Card card = page.card();
        if (applet.publisher != null) card.add(Kit.keyValue(ctx.context, "Publisher", applet.publisher, false));
        card.add(Kit.keyValue(ctx.context, "Source", Ui.sourceText(applet.source), false));
        if (applet.path != null && !".".equals(applet.path)) card.add(Kit.keyValue(ctx.context, "Folder", "/" + applet.path, true));
        String installed = Copy.date(applet.installedAt);
        if (installed != null) card.add(Kit.keyValue(ctx.context, "Installed", installed, false));
        if (applet.bundleSha256 != null) card.add(Kit.keyValue(ctx.context, "Files", "Checked · " + Copy.shortHash(applet.bundleSha256), false));
        card.add(Kit.keyValue(ctx.context, "Storage", applet.storage ? "Keeps data on this phone" : "None", false));
        card.add(Kit.keyValue(ctx.context, "Applet id", applet.id, true));
    }

    /** Development: the repository (wired), and issue and pull request counts (preview). */
    private static void development(Screen ctx, Kit.Page page, Applet applet) {
        if (applet.repository == null) return;
        boolean counts = ctx.previews.on();
        page.add(counts ? Kit.sectionPreview(ctx.context, "Development") : Kit.section(ctx.context, "Development"));
        Kit.Card card = page.card();
        card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY).title("Repository").subtitle(applet.repository)
            .subtitleMono().chevron().click(() -> ctx.open(Nav.Tab.FACTORY, Route.of(Route.Name.Repo).repo(applet.repository))).build());
        if (counts) {
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_issue, Brand.TILE_FACTORY).title("Open issues")
                .value(String.valueOf(applet.openIssues)).build());
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_pull_request, Brand.TILE_FACTORY).title("Open pull requests")
                .value(String.valueOf(applet.openPulls)).build());
            page.add(Kit.previewFooter(ctx.context));
        }
    }

    /** An applet that is gone (removed while its page was open). */
    private static View gone(Screen ctx) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""));
        page.inset(Kit.empty(ctx.context, R.drawable.ns_grid, "This applet isn't installed",
            "Moksha may still be deleting its data.", "Back to Applets", () -> ctx.nav.popTo(Route.Name.Main)), 24);
        return page.root;
    }

    /** The sub-pages' header: back link and title, with the applet's name and tile above the intro. */
    private static Kit.Page subPage(Screen ctx, Applet applet, String title, CharSequence intro) {
        ctx.title(title);
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, title, intro));
        return page;
    }

    // -----------------------------------------------------------------------------------------
    // AppletRuntime

    public static View runtime(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        Kit.Page page = subPage(ctx, applet, "Runtime", "How " + applet.name + " runs on this phone.");

        page.add(Kit.section(ctx.context, "Website engine"));
        String engine = GECKO.equals(ctx.actions.engine(applet.id)) ? GECKO : WEBVIEW;
        page.inset(Controls.segmented(ctx.context, new String[] {"WebView", "GeckoView"}, GECKO.equals(engine) ? 1 : 0, index -> {
            String picked = index == 1 ? GECKO : WEBVIEW;
            if (picked.equals(engine)) return;
            confirmEngine(ctx, applet, picked, ctx::refresh);
        }), 0);
        page.add(Kit.footer(ctx.context, "Choose how " + applet.name + " loads websites. Applet screens always use Android WebView."));

        if (!ctx.previews.on()) {
            page.add(Kit.footer(ctx.context, "Live activity isn't available yet."));
            runtimeControls(ctx, page);
            return page.root;
        }
        AppletRuntime runtime = ctx.data.runtime(applet.id);
        page.add(Kit.sectionPreview(ctx.context, "State"));
        Kit.Card state = page.card();
        state.add(new Kit.Row(ctx.context).dot(runtime.running ? Brand.DOT_GREEN : Brand.DOT_GRAY, runtime.state)
            .title(runtime.state).subtitle(runtime.detail).value(runtime.memoryBytes >= 0 ? Copy.size(runtime.memoryBytes) : null).build());
        if (!runtime.contexts.isEmpty()) {
            int started = runtime.contexts.size();
            String count = runtime.contextsDeclared > started ? started + " of " + runtime.contextsDeclared + " started" : String.valueOf(started);
            page.add(Kit.sectionPreview(ctx.context, "Contexts · " + count));
            Kit.Card contexts = page.card();
            for (ContextSlot slot : runtime.contexts) {
                contexts.add(new Kit.Row(ctx.context).dot(slot.ready ? Brand.DOT_GREEN : Brand.DOT_AMBER, slot.ready ? "Ready" : "Loading")
                    .title(slot.name).subtitle(slot.url + "\n" + slot.document).subtitleLines(2).build());
            }
        }
        page.add(Kit.sectionPreview(ctx.context, "Activity"));
        Kit.Card activity = page.card();
        activity.add(Kit.keyValue(ctx.context, "Watches", String.valueOf(runtime.watches), false));
        activity.add(Kit.keyValue(ctx.context, "Inputs today", String.valueOf(runtime.inputsToday), false));
        activity.add(Kit.keyValue(ctx.context, "Pending requests", runtime.pendingRequests + " of " + runtime.pendingMax, false));
        if (runtime.lastSnapshot != null) activity.add(Kit.keyValue(ctx.context, "Last snapshot", runtime.lastSnapshot, false));
        if (runtime.largestDocument > 0) {
            activity.add(Kit.keyValue(ctx.context, "Largest document", Copy.size(runtime.largestDocument) + " of " + Copy.size(runtime.documentMax), false));
        }
        if (!runtime.failedInputs.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Failed inputs"));
            Kit.Card failed = page.card();
            for (FailedInput input : runtime.failedInputs) {
                failed.add(new Kit.Row(ctx.context).dot(Brand.DOT_RED, "Failed").title(input.input).subtitle(input.target + " · " + input.code)
                    .value(input.time).build());
            }
        }
        page.add(Kit.sectionPreview(ctx.context, "Limits"));
        Kit.Card limits = page.card();
        limits.padded(Visuals.meter(ctx.context, "Pending requests", runtime.pendingRequests + " / " + runtime.pendingMax,
            runtime.pendingMax == 0 ? 0 : (float) runtime.pendingRequests / runtime.pendingMax, Brand.ACCENT, null));
        if (runtime.largestDocument > 0) {
            limits.padded(Visuals.meter(ctx.context, "Largest stored document", Copy.size(runtime.largestDocument) + " / " + Copy.size(runtime.documentMax),
                (float) runtime.largestDocument / runtime.documentMax, Brand.ACCENT, null));
        }
        page.add(Kit.previewFooter(ctx.context));
        runtimeControls(ctx, page);
        return page.root;
    }

    /** Reload, Restart and Stop: shown at the end, disabled until the host can do them for one applet. */
    private static void runtimeControls(Screen ctx, Kit.Page page) {
        page.add(Kit.section(ctx.context, "Controls"));
        Kit.Card controls = page.card();
        String reason = "Not available yet";
        controls.add(new Kit.Row(ctx.context).icon(R.drawable.ns_refresh, Brand.MUTED).title("Reload").subtitle(reason).enabled(false, reason).build());
        controls.add(new Kit.Row(ctx.context).icon(R.drawable.ns_play, Brand.MUTED).title("Restart").subtitle(reason).enabled(false, reason).build());
        controls.add(new Kit.Row(ctx.context).icon(R.drawable.ns_stop, Brand.MUTED).title("Stop").subtitle(reason).enabled(false, reason).build());
        page.column.addView(Kit.space(ctx.context, 24));
    }

    // -----------------------------------------------------------------------------------------
    // AppletSites

    public static View sites(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        Kit.Page page = subPage(ctx, applet, "Websites & sign-in", applet.name + " uses these websites. Sign in to them in Moksha.");
        boolean separate = ctx.actions.separateSignIn(applet.id);
        String engine = GECKO.equals(ctx.actions.engine(applet.id)) ? GECKO : WEBVIEW;
        SiteData site = ctx.actions.sitesFor(applet.id);

        if (!applet.origins.isEmpty()) {
            page.add(Kit.section(ctx.context, "Websites"));
            Kit.Card card = page.card();
            for (String origin : applet.origins) {
                Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES).title(Copy.host(origin));
                if (!site.readsCookies()) {
                    row.subtitle("Sign-in state unknown in GeckoView");
                } else if (site.hasCookies(origin)) {
                    row.pill("Signed in", Status.Tone.GREEN);
                } else {
                    row.subtitle("Not signed in");
                }
                if (!applet.incompatible && !applet.erasing) {
                    row.accessory(Controls.small(ctx.context, "Sign in", () -> ctx.actions.openSite(applet.id, origin)));
                }
                card.add(row.build());
            }
        }

        page.add(Kit.section(ctx.context, "Sign-in profile"));
        Kit.Card profile = page.card();
        boolean available = ctx.actions.separateSignInAvailable() || GECKO.equals(engine);
        profile.add(Controls.radioRow(ctx.context, "Shared", "Use the same website accounts as your other applets.", !separate, true, () -> {
            if (!separate) return;
            Sheets.confirm(ctx.context, "Switch to shared sign-in?",
                applet.name + " will use your shared website accounts. This deletes its separate sign-ins.",
                "Sign out", true, () -> { ctx.actions.setSeparateSignIn(applet.id, false); ctx.refresh(); });
        }));
        if (available) {
            profile.add(Controls.radioRow(ctx.context, "Separate", "Sign in separately without changing accounts in other applets.",
                separate, true, () -> {
                    if (separate) return;
                    ctx.actions.setSeparateSignIn(applet.id, true);
                    ctx.refresh();
                }));
        } else {
            profile.add(new Kit.Row(ctx.context).icon(R.drawable.ns_lock, Brand.MUTED).title("Use a separate sign-in")
                .subtitle("Needs GeckoView on this phone").chevron().click(() -> ctx.actions.offerSeparateSignIn(applet.id)).build());
        }
        if (!separate) {
            List<String> sharing = sharingWith(ctx, applet);
            if (!sharing.isEmpty()) page.add(Kit.footer(ctx.context, "Shares sign-ins with " + Copy.and(sharing) + "."));
        }

        page.add(Kit.section(ctx.context, "Website engine"));
        Kit.Card engines = page.card();
        engines.add(Controls.radioRow(ctx.context, engineName(WEBVIEW), "Built into Android", WEBVIEW.equals(engine), true,
            () -> { if (!WEBVIEW.equals(engine)) confirmEngine(ctx, applet, WEBVIEW, ctx::refresh); }));
        engines.add(Controls.radioRow(ctx.context, engineName(GECKO), "Firefox's engine, included in Moksha", GECKO.equals(engine), true,
            () -> { if (!GECKO.equals(engine)) confirmEngine(ctx, applet, GECKO, ctx::refresh); }));
        page.add(Kit.footer(ctx.context, "Choose how " + applet.name + " loads websites. Applet screens always use Android WebView."));

        if (!applet.origins.isEmpty()) {
            page.column.addView(Kit.space(ctx.context, 16));
            Kit.Card out = page.card();
            out.add(Kit.action(ctx.context, "Sign out of these websites", true, null, () -> signOut(ctx, applet, site)));
        }
        return page.root;
    }

    /** Other applets on the shared sign-in that use one of this applet's websites. */
    private static List<String> sharingWith(Screen ctx, Applet applet) {
        List<String> names = new ArrayList<>();
        for (Applet other : ctx.data.applets()) {
            if (other.id.equals(applet.id) || ctx.actions.separateSignIn(other.id)) continue;
            for (String origin : other.origins) {
                if (applet.origins.contains(origin)) { names.add(other.name); break; }
            }
        }
        return names;
    }

    private static String engineName(String engine) { return GECKO.equals(engine) ? "GeckoView" : "Android WebView (default)"; }

    /** Switching engines reloads the applet and signs it in again there, so it asks first. */
    static void confirmEngine(Screen ctx, Applet applet, String engine, Runnable done) {
        String name = applet.name;
        String to = GECKO.equals(engine) ? "GeckoView" : "Android WebView";
        String from = GECKO.equals(engine) ? "WebView" : "GeckoView";
        boolean losesSeparate = ctx.actions.separateSignIn(applet.id) && !GECKO.equals(engine) && !ctx.actions.separateSignInAvailable();
        String shared = losesSeparate
            ? " This phone's WebView can't keep a separate sign-in, so " + name + " will share the sign-in other applets use there." : "";
        Sheets.confirm(ctx.context, "Switch " + name + " to " + to + "?",
            name + " will reload. Sign in again to its websites in " + to + ". You'll stay signed in on " + from + "." + shared,
            "Switch", false, () -> {
                ctx.actions.setEngine(applet.id, engine);
                if (done != null) done.run();
            });
    }

    /** "Sign out of these websites": deletes the cookies and site data of the applet's websites. */
    private static void signOut(Screen ctx, Applet applet, SiteData site) {
        List<String> users = new ArrayList<>();
        users.add(applet.name);
        if (!ctx.actions.separateSignIn(applet.id)) for (String other : sharingWith(ctx, applet)) if (!users.contains(other)) users.add(other);
        String title = applet.origins.size() == 1 ? "Sign out of " + Copy.host(applet.origins.get(0)) + "?"
            : "Sign out of " + applet.origins.size() + " sites?";
        Sheets.confirm(ctx.context, title, "Moksha deletes the cookies and site data these websites stored on this phone. "
            + Copy.and(users) + " will ask you to sign in again. You keep your applet data.", "Sign out", true,
            () -> site.signOut(new ArrayList<>(applet.origins), ctx.actions.visitedUrls(), () -> {
                ctx.actions.websiteDataRemoved();
                ctx.refresh();
            }));
    }

    // -----------------------------------------------------------------------------------------
    // AppletStorage

    public static View storage(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        Kit.Page page = subPage(ctx, applet, "Storage", "What " + applet.name + " keeps on this phone.");

        if (ctx.previews.on()) {
            StorageBreakdown storage = ctx.data.storage(applet.id);
            page.add(Kit.sectionPreview(ctx.context, "Breakdown"));
            List<Visuals.Segment> segments = new ArrayList<>();
            int[] colors = {Brand.TILE_APPLETS, Brand.TILE_LOGS, Brand.TILE_SITES, Brand.GOLD, Brand.TILE_RUNTIME};
            for (int i = 0; i < storage.buckets.size(); i++) {
                Bucket bucket = storage.buckets.get(i);
                segments.add(new Visuals.Segment(bucket.label, Copy.size(bucket.bytes), bucket.bytes, colors[i % colors.length]));
            }
            String[] total = Copy.megabytes(storage.totalBytes).split(" ", 2);
            Kit.Card card = page.card();
            card.padded(Visuals.storageSummary(ctx.context, total[0], total.length > 1 ? total[1] : "", "Used by " + applet.name, segments));
            if (!storage.documents.isEmpty()) {
                page.add(Kit.sectionPreview(ctx.context, "Stored documents"));
                Kit.Card documents = page.card();
                for (String[] document : storage.documents) documents.add(Kit.keyValue(ctx.context, document[0], document[1], true));
            }
            if (storage.servelet != null) {
                Kit.Card servelet = page.card();
                ((LinearLayout.LayoutParams) servelet.getLayoutParams()).topMargin = Brand.dp(ctx.context, 12);
                servelet.add(new Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS).title(storage.servelet.label)
                    .subtitle(storage.servelet.detail).value(Copy.size(storage.servelet.bytes)).build());
            }
            page.add(Kit.previewFooter(ctx.context));
        } else {
            page.add(Kit.section(ctx.context, "Breakdown"));
            page.card().add(new Kit.Row(ctx.context).tile(R.drawable.ns_drive, Brand.TILE_STORAGE)
                .title(applet.storage ? "Keeps data on this phone" : "Keeps no data").subtitle("Sizes unavailable").build());
        }

        page.add(Kit.section(ctx.context, "Actions"));
        Kit.Card actions = page.card();
        String later = "Not available yet";
        actions.add(new Kit.Row(ctx.context).icon(R.drawable.ns_refresh, Brand.MUTED).title("Clear saved screens").subtitle(Copy.COMING_LATER)
            .enabled(false, later).build());
        if (ctx.actions.debugLogExists(applet.id)) {
            actions.add(new Kit.Row(ctx.context).icon(R.drawable.ns_trash, Brand.MUTED).title("Delete debug log")
                .click(() -> { ctx.actions.deleteDebugLog(applet.id); ctx.refresh(); }).build());
        }
        if (applet.storage && !applet.erasing) {
            actions.add(Kit.action(ctx.context, "Clear applet data…", true, null,
                () -> ctx.push(Route.of(Route.Name.Uninstall).applet(applet.id).filter(CLEAR))));
        }
        page.add(Kit.footer(ctx.context, "Clearing data leaves the applet installed and keeps your sign-ins and service connections."));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // AppletVersion

    public static View version(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        Kit.Page page = subPage(ctx, applet, "Version & channel", null);

        page.add(Kit.section(ctx.context, "Installed"));
        Kit.Card installed = page.card();
        installed.add(Kit.keyValue(ctx.context, "Version", applet.version == null ? "—" : applet.version, true));
        installed.add(Kit.keyValue(ctx.context, "Source", Ui.sourceText(applet.source), false));
        String date = Copy.date(applet.installedAt);
        if (date != null) installed.add(Kit.keyValue(ctx.context, "Installed", date, false));

        if (applet.update != null) {
            if (applet.update.withdrawn) {
                page.inset(Status.note(ctx.context, Status.Note.ERROR, "Withdrawn.",
                    "The publisher withdrew " + applet.version + ". Install another version or keep this one to dismiss this notice."), 16);
                page.inset(Controls.secondary(ctx.context, "Keep this version", () -> {
                    ctx.actions.keepVersion(applet.id);
                    ctx.refresh();
                }), 8);
            } else if (applet.update.incompatible != null) {
                page.inset(Status.note(ctx.context, Status.Note.WARN, "Needs a newer version of Moksha.",
                    applet.update.version + " is out, but " + applet.update.incompatible), 16);
            }
        }

        page.add(Kit.section(ctx.context, "Updates"));
        Kit.Card updates = page.card();
        String offered = AppletsScreens.offered(applet);
        if (offered != null) {
            updates.add(new Kit.Row(ctx.context).tile(R.drawable.ns_arrow_up, Brand.TILE_UPDATES).title("Update to " + offered)
                .pill(applet.update.prerelease ? "Pre-release" : "Ready", Status.Tone.BLUE)
                .click(() -> ctx.actions.checkUpdates(applet.id, true)).build());
        }
        updates.add(new Kit.Row(ctx.context).tile(R.drawable.ns_refresh, Brand.TILE_UPDATES).title("Check for updates")
            .subtitle(Copy.lastChecked(ctx.data.updatesCheckedAt())).click(() -> ctx.actions.checkUpdates(applet.id, true)).build());
        if (applet.fromRepository()) {
            updates.add(Kit.nav(ctx.context, R.drawable.ns_branch, Brand.TILE_FACTORY, "Install another version", null,
                () -> AddScreens.changeVersion(ctx, Ui.repositoryInput(applet.sourceKind, applet.repository), applet.id)));
        }
        updateProblem(ctx, page, applet, 16);

        if (ctx.previews.on() && applet.fromGithub()) {
            page.add(Kit.sectionPreview(ctx.context, "Channel"));
            Kit.Card channel = page.card();
            boolean pre = "Pre-release".equals(applet.channel);
            channel.add(Controls.radioRow(ctx.context, "Releases", "Stable releases", !pre, false, null));
            channel.add(Controls.radioRow(ctx.context, "Pre-releases", "Try versions before their public release", pre, false, null));
            channel.add(Controls.radioRow(ctx.context, "A branch or pull request", "Builds from Factory", false, false, null));
            page.add(Kit.footer(ctx.context, "These channels are examples. You can't switch channels yet."));
        }

        page.add(Kit.section(ctx.context, "Provenance"));
        Kit.Card provenance = page.card();
        if (applet.publisher != null) provenance.add(Kit.keyValue(ctx.context, "Publisher", applet.publisher, false));
        if (applet.repository != null) provenance.add(Kit.keyValue(ctx.context, "Repository", applet.repository, true));
        if (applet.privateRepo) provenance.add(Kit.keyValue(ctx.context, "Visibility", "Private", false));
        if (applet.path != null && !".".equals(applet.path)) provenance.add(Kit.keyValue(ctx.context, "Folder", "/" + applet.path, true));
        if (applet.bundleSha256 != null) provenance.add(Kit.keyValue(ctx.context, "Files", "Checked · " + Copy.shortHash(applet.bundleSha256), false));
        if (provenance.getChildCount() == 0) provenance.add(Kit.keyValue(ctx.context, "Source", Ui.sourceText(applet.source), false));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // Uninstall

    /** The Uninstall modal: Remove, or Clear data when the route's filter is {@link #CLEAR}. */
    public static View uninstall(Screen ctx, Route route) {
        Applet applet = ctx.data.applet(route.appletId);
        if (applet == null) return gone(ctx);
        boolean clear = CLEAR.equals(route.filter);
        ctx.title(clear ? "Clear data" : "Uninstall");
        Kit.Page page = new Kit.Page(ctx.context, Kit.flowBar(ctx.context, "Cancel", ctx::back, null, null));

        LinearLayout top = Kit.horizontal(ctx.context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, 56, false, false),
            new LinearLayout.LayoutParams(Brand.dp(ctx.context, 56), Brand.dp(ctx.context, 56)));
        LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, -2, 1);
        titleLayout.setMarginStart(Brand.dp(ctx.context, 14));
        top.addView(Brand.heading(ctx.context, (clear ? "Clear " + applet.name + " data?" : "Uninstall " + applet.name + "?"), Brand.Style.HEADLINE),
            titleLayout);
        page.inset(top, 8);

        page.add(Kit.section(ctx.context, "Also erased"));
        Kit.Card erased = page.card();
        if (clear) {
            erased.add(erasedRow(ctx, R.drawable.ns_database, "Everything it saved on this phone"));
        } else {
            erased.add(erasedRow(ctx, R.drawable.ns_file, "Its screens and files"));
            if (applet.storage) erased.add(erasedRow(ctx, R.drawable.ns_database, "Everything it saved on this phone"));
            if (!applet.services.isEmpty()) erased.add(erasedRow(ctx, R.drawable.ns_key, "Its service addresses and tokens"));
        }

        List<String> body = new ArrayList<>();
        if (clear) body.add("This erases everything " + applet.name + " saved on this phone. The applet, your website sign-ins and service connections stay.");
        String shared = sharedServelets(ctx, applet);
        if (shared != null) body.add(shared);
        List<String> hosts = new ArrayList<>();
        for (String origin : applet.origins) hosts.add(Copy.host(origin));
        String sites = hosts.isEmpty() ? "the websites it used" : Copy.and(hosts);
        boolean separate = ctx.actions.separateSignIn(applet.id);
        if (!clear) {
            body.add(separate ? "Its separate sign-in to " + sites + " is deleted with it."
                : "You stay signed in to " + sites + ". Other applets that use them keep working.");
        }
        for (String text : body) page.column.addView(Brand.text(ctx.context, text, Brand.Style.BODY, Brand.MUTED), Kit.margins(ctx.context, 28, 14, 0));

        boolean[] signOut = {false};
        if (!clear && !separate && !applet.origins.isEmpty()) {
            page.column.addView(Kit.space(ctx.context, 12));
            page.card().add(Controls.checkboxRow(ctx.context, null, 0, "Also sign out of these websites", sites, false, true,
                on -> signOut[0] = on));
        }

        SiteData site = ctx.actions.sitesFor(applet.id);
        List<String> origins = new ArrayList<>(applet.origins);
        String label = clear ? "Clear data" : "Uninstall and erase";
        View button = Controls.danger(ctx.context, label, () -> {
            if (signOut[0]) site.signOut(origins, ctx.actions.visitedUrls(), ctx.actions::websiteDataRemoved);
            ctx.data.markErasing(applet.id);
            if (clear) {
                ctx.actions.clearData(applet.id);
                ctx.back();
            } else {
                ctx.actions.removeApplet(applet.id);
                ctx.nav.popTo(Route.Name.Main);
            }
            ctx.refresh();
        });
        button.setEnabled(!applet.erasing);
        page.bottom(Controls.actionBar(ctx.context, button));
        return page.root;
    }

    private static View erasedRow(Screen ctx, int icon, String title) {
        return new Kit.Row(ctx.context).icon(icon, Brand.DANGER).title(title).build();
    }

    /** "Its servelet bookmarks stays: X uses it too." when another installed applet lists the same servelet. */
    private static String sharedServelets(Screen ctx, Applet applet) {
        List<String> sentences = new ArrayList<>();
        for (String servelet : applet.localServices) {
            List<String> users = new ArrayList<>();
            for (Applet other : ctx.data.applets()) if (!other.id.equals(applet.id) && other.localServices.contains(servelet)) users.add(other.name);
            if (users.isEmpty()) continue;
            sentences.add("The servelet " + servelet + " stays because " + Copy.and(users) + (users.size() == 1 ? " uses" : " use") + " it too.");
        }
        return sentences.isEmpty() ? null : String.join(" ", sentences);
    }
}
