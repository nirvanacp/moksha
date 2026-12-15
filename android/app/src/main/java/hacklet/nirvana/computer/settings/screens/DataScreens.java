package hacklet.nirvana.computer.settings.screens;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Nav;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;
import hacklet.nirvana.computer.settings.Status;
import hacklet.nirvana.computer.settings.Visuals;
import hacklet.nirvana.computer.settings.data.Copy;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.Bucket;
import hacklet.nirvana.computer.settings.data.Models.Level;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import hacklet.nirvana.computer.settings.data.Models.Servelet;
import hacklet.nirvana.computer.settings.data.Models.ServeletMember;
import hacklet.nirvana.computer.settings.data.Models.StorageBreakdown;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Data tab, plan 7.3: the home, Storage, Servelets and a servelet's page. The logs, a log
 * entry, Export logs and Diagnostics are in {@link LogScreens}. The storage total, the servelet
 * ids and members, and the tools are wired; sizes, states and recent problems are preview.
 */
public final class DataScreens {
    private DataScreens() {}

    // -----------------------------------------------------------------------------------------
    // Data (tab root)

    public static View home(Screen ctx, Route route) {
        ctx.title("Data");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Data"));
        page.add(Kit.intro(ctx.context, "What lives on this phone and what is running."));
        List<Applet> applets = ctx.data.applets();
        boolean previews = ctx.previews.on();

        page.add(Kit.section(ctx.context, "Storage on this phone", "Details", () -> ctx.push(Route.Name.StorageOverview)));
        storageCard(ctx, page.card(), previews ? ctx.data.storage() : null, "across " + Copy.count(applets.size(), "applet", "applets"));
        if (previews) page.add(Kit.footer(ctx.context, "The split by applet is sample data. The total is what Moksha stores."));

        List<Servelet> servelets = ctx.data.servelets();
        if (previews) {
            StorageBreakdown breakdown = ctx.data.storage();
            int running = 0;
            for (Servelet servelet : servelets) if (servelet.running) running++;
            int errors = 0;
            for (LogLine line : ctx.data.recentProblems()) if (line.level == Level.ERROR) errors++;
            long website = 0;
            for (Bucket kind : breakdown.kinds) if ("Website data".equals(kind.label)) website = kind.bytes;
            List<Visuals.Stat> stats = new ArrayList<>();
            stats.add(new Visuals.Stat(R.drawable.ns_server, Brand.TILE_SERVELETS, "Servelets", running + " of " + servelets.size(),
                "running", () -> ctx.push(Route.Name.Servelets)));
            stats.add(new Visuals.Stat(R.drawable.ns_warning, Brand.DANGER, "Errors (24 h)", String.valueOf(errors), "From recent problems",
                () -> ctx.push(Route.Name.Logs)));
            stats.add(new Visuals.Stat(R.drawable.ns_globe, Brand.TILE_SITES, "Website data", Copy.megabytes(website), "Sign-ins and site storage",
                () -> ctx.push(Route.Name.StorageOverview)));
            stats.add(new Visuals.Stat(R.drawable.ns_refresh, Brand.TILE_STORAGE, "Cached", Copy.megabytes(breakdown.cacheBytes), "Safe to clear",
                () -> ctx.push(Route.Name.StorageOverview)));
            page.add(Kit.sectionPreview(ctx.context, "At a glance"));
            page.inset(Visuals.statGrid(ctx.context, stats), 0);
            page.add(Kit.previewFooter(ctx.context));
        }

        page.add(Kit.section(ctx.context, "Servelets", "Manage", () -> ctx.push(Route.Name.Servelets)));
        Kit.Card list = page.card();
        if (servelets.isEmpty()) {
            list.add(new Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_STORAGE).title("No servelets")
                .subtitle("None of your applets bundles a servelet").build());
        }
        for (Servelet servelet : servelets) list.add(serveletRow(ctx, servelet, previews, false));
        if (previews && !servelets.isEmpty()) page.add(Kit.footer(ctx.context, "Sizes and states are sample data."));

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Recent problems"));
            Kit.Card problems = page.card();
            for (LogLine line : ctx.data.recentProblems()) {
                problems.add(new Kit.Row(ctx.context).dot(LogScreens.levelColor(line.level), LogScreens.levelName(line.level))
                    .title(line.title != null ? line.title : line.message)
                    .subtitle(line.appletName + (line.code != null ? " · " + line.code : "")).subtitleMono()
                    .value(LogScreens.clock(line.time)).chevron()
                    .click(() -> ctx.push(Route.of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json).filter(LogScreens.PREVIEW))).build());
            }
            problems.add(Kit.action(ctx.context, "View all logs", false, null, () -> ctx.push(Route.Name.Logs)));
            page.add(Kit.previewFooter(ctx.context));
        } else {
            page.add(Kit.section(ctx.context, "Logs"));
            page.card().add(Kit.nav(ctx.context, R.drawable.ns_list, Brand.TILE_LOGS, "Logs", null, () -> ctx.push(Route.Name.Logs)));
        }

        page.add(Kit.section(ctx.context, "Tools"));
        Kit.Card tools = page.card();
        tools.add(new Kit.Row(ctx.context).tile(R.drawable.ns_pulse, Brand.TILE_SITES).title("Run diagnostics")
            .subtitle("Engines, network, storage and applets").chevron().click(() -> ctx.push(Route.Name.Diagnostics)).build());
        tools.add(new Kit.Row(ctx.context).tile(R.drawable.ns_upload, Brand.TILE_UPDATES).title("Export logs")
            .subtitle("A file to attach to an issue").chevron().click(() -> ctx.push(Route.Name.ExportLogs)).build());
        return page.root;
    }

    /**
     * Fills the card with the storage summary once the wired total arrives. The per-applet
     * segments are preview and only drawn when {@code breakdown} is given.
     */
    private static void storageCard(Screen ctx, Kit.Card card, StorageBreakdown breakdown, String caption) {
        FrameLayout holder = new FrameLayout(ctx.context);
        holder.addView(Kit.spinnerLine(ctx.context, "Adding up…"));
        card.padded(holder);
        ctx.data.storageTotal(total -> {
            List<Visuals.Segment> segments = new ArrayList<>();
            if (breakdown != null) {
                // The split is sample proportions laid over the real total, so the legend adds up.
                long sum = 0;
                for (Bucket bucket : breakdown.buckets) sum += Math.max(0, bucket.bytes);
                int i = 0;
                for (Bucket bucket : breakdown.buckets) {
                    long bytes = sum > 0 && total > 0 ? Math.round((double) Math.max(0, bucket.bytes) * total / sum) : bucket.bytes;
                    segments.add(new Visuals.Segment(bucket.label, Copy.size(bytes), bytes,
                        Visuals.segmentColors()[i++ % Visuals.segmentColors().length]));
                }
            }
            String[] parts = Copy.megabytes(total).split(" ", 2);
            holder.removeAllViews();
            holder.addView(Visuals.storageSummary(ctx.context, parts[0], parts.length > 1 ? parts[1] : "", caption, segments));
        });
    }

    /** A servelet row: wired id and members; size and state are preview. */
    private static View serveletRow(Screen ctx, Servelet servelet, boolean previews, boolean usedBy) {
        String used = (usedBy ? "Used by " : "") + servelet.memberNames();
        if (previews && servelet.sizeBytes >= 0) used += " · " + Copy.size(servelet.sizeBytes);
        Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_server, !previews || servelet.running ? Brand.TILE_SERVELETS : Brand.TILE_STORAGE)
            .title(Kit.mono(ctx.context, servelet.id)).subtitle(used).chevron()
            .click(() -> ctx.push(Route.of(Route.Name.ServeletDetail).servelet(servelet.id)));
        if (previews) row.pill(servelet.running ? "Running" : "Stopped", servelet.running ? Status.Tone.GREEN : Status.Tone.GRAY);
        return row.build();
    }

    // -----------------------------------------------------------------------------------------
    // StorageOverview

    public static View storageOverview(Screen ctx, Route route) {
        ctx.title("Storage");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Storage", null));
        List<Applet> applets = ctx.data.applets();
        boolean previews = ctx.previews.on();
        StorageBreakdown storage = ctx.data.storage();

        page.add(Kit.section(ctx.context, "Total"));
        storageCard(ctx, page.card(), previews ? storage : null, "Used by " + Copy.count(applets.size(), "applet", "applets"));

        if (!previews) {
            page.add(Kit.footer(ctx.context, "What Moksha stores on this phone. Sizes per applet and per kind come in a later update."));
            page.add(Kit.section(ctx.context, "By applet"));
            Kit.Card card = page.card();
            for (Applet applet : applets) {
                card.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW).title(applet.name)
                    .subtitle(applet.storage ? "Keeps data on this phone" : "Keeps no data").chevron()
                    .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletStorage).applet(applet.id))).build());
            }
            return page.root;
        }

        page.add(Kit.sectionPreview(ctx.context, "By applet"));
        Kit.Card byApplet = page.card();
        for (Bucket bucket : storage.buckets) {
            Applet applet = ctx.data.applet(bucket.appletId);
            Kit.Row row = new Kit.Row(ctx.context).title(bucket.label).value(Copy.size(bucket.bytes)).chevron()
                .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletStorage).applet(bucket.appletId)));
            if (applet != null) row.applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW);
            byApplet.add(row.build());
        }
        page.add(Kit.sectionPreview(ctx.context, "Shared"));
        Kit.Card shared = page.card();
        for (int i = 0; i < storage.shared.size(); i++) {
            Bucket bucket = storage.shared.get(i);
            shared.add(new Kit.Row(ctx.context).tile(i == 0 ? R.drawable.ns_server : R.drawable.ns_cpu, i == 0 ? Brand.TILE_SERVELETS : Brand.TILE_RUNTIME)
                .title(bucket.label).subtitle(bucket.detail).value(Copy.size(bucket.bytes)).build());
        }
        page.add(Kit.footer(ctx.context, "Servelet data is also counted in each member applet's size."));
        page.add(Kit.sectionPreview(ctx.context, "By kind"));
        Kit.Card kinds = page.card();
        for (Bucket bucket : storage.kinds) {
            kinds.add(new Kit.Row(ctx.context).title(bucket.label).subtitle(bucket.detail).value(Copy.size(bucket.bytes)).build());
        }
        Kit.Card clear = page.card();
        ((LinearLayout.LayoutParams) clear.getLayoutParams()).topMargin = Brand.dp(ctx.context, 16);
        clear.add(new Kit.Row(ctx.context).title("Clear all caches").titleColor(Brand.DANGER).subtitle(Copy.COMING_LATER)
            .enabled(false, "Moksha can't do this yet").build());
        page.add(Kit.footer(ctx.context, "Website sign-ins are kept. Clearing caches frees about " + Copy.megabytes(storage.cacheBytes) + "."));
        page.add(Kit.previewFooter(ctx.context));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // Servelets

    public static View servelets(Screen ctx, Route route) {
        ctx.title("Servelets");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Servelets",
            "Small backends that run on this phone. Applets that bundle the same servelet share one database and see only their own data."));
        boolean previews = ctx.previews.on();
        List<Servelet> servelets = ctx.data.servelets();
        if (servelets.isEmpty()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_server, "No servelets",
                "None of the applets on this phone bundles a servelet.", null, null), 24);
            return page.root;
        }
        Kit.Card card = page.card();
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = Brand.dp(ctx.context, 16);
        for (Servelet servelet : servelets) card.add(serveletRow(ctx, servelet, previews, true));
        if (previews) {
            page.add(Kit.footer(ctx.context, "A stopped servelet starts again on the next request from its applet. Sizes and states are sample data."));
            RuntimeInfo info = ctx.data.runtimeInfo();
            page.add(Kit.sectionPreview(ctx.context, "Runtime"));
            Kit.Card runtime = page.card();
            runtime.add(Kit.keyValue(ctx.context, "Instances running", info.serveletInstances + " of " + info.serveletInstancesMax, false));
            runtime.add(Kit.keyValue(ctx.context, "Queued requests", info.queuedRequests + " / " + info.queueMax, false));
            runtime.add(Kit.keyValue(ctx.context, "Engine", "WebAssembly", false));
            page.add(Kit.footer(ctx.context, "Each request gets 5 s and up to 256 KiB of body. Each servelet gets up to 256 MiB of memory."));
            page.add(Kit.previewFooter(ctx.context));
        } else {
            page.add(Kit.footer(ctx.context, "Whether a servelet is running, and how much it stores, come in a later update."));
        }
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // ServeletDetail

    public static View serveletDetail(Screen ctx, Route route) {
        Servelet servelet = ctx.data.servelet(route.servelet);
        if (servelet == null) {
            Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""));
            page.inset(Kit.empty(ctx.context, R.drawable.ns_server, "This servelet is gone",
                "No installed applet bundles it any more.", "Back", ctx::back), 24);
            return page.root;
        }
        String name = servelet.name != null ? servelet.name : servelet.id;
        ctx.title(name);
        boolean previews = ctx.previews.on();
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""));
        page.add(Kit.hero(ctx.context, Visuals.sectionTile(ctx.context, R.drawable.ns_server, Brand.TILE_SERVELETS, 72), 72, name,
            Kit.mono(ctx.context, previews && servelet.stack != null ? servelet.id + " · " + servelet.stack : servelet.id), null));

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Status"));
            Kit.Card status = page.card();
            status.add(new Kit.Row(ctx.context).dot(servelet.running ? Brand.DOT_GREEN : Brand.DOT_GRAY, servelet.state)
                .title(servelet.state).build());
            status.add(Kit.keyValue(ctx.context, "Health /health", servelet.health, false));
            status.add(Kit.keyValue(ctx.context, "Started", servelet.startedAgo, false));
        }

        page.add(Kit.section(ctx.context, "Members"));
        Kit.Card members = page.card();
        for (ServeletMember member : servelet.members) {
            Kit.Row row = new Kit.Row(ctx.context).applet(member.name, member.accent, member.icon, Brand.TILE_ROW).title(member.name).chevron()
                .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(member.appletId)));
            if (previews) {
                row.subtitle("Namespace " + member.namespace + (member.items > 0 ? " · " + member.items + " items" : ""));
                if (member.sizeBytes >= 0) row.value(Copy.size(member.sizeBytes));
            }
            members.add(row.build());
        }
        if (previews) page.add(Kit.footer(ctx.context, "Namespaces and sizes are sample data."));

        if (previews) {
            page.add(Kit.sectionPreview(ctx.context, "Database"));
            Kit.Card database = page.card();
            database.add(Kit.keyValue(ctx.context, "Schema step", String.valueOf(servelet.schema), false));
            database.add(Kit.keyValue(ctx.context, "Size", Copy.size(servelet.sizeBytes), false));
            if (servelet.buildSha != null) database.add(Kit.keyValue(ctx.context, "Build", "sha256 " + servelet.buildSha, true));
            if (servelet.sourceRepo != null) {
                database.add(new Kit.Row(ctx.context).title("Source").subtitle(servelet.sourceRepo + " @ " + servelet.sourceCommit).subtitleMono().build());
            }
            page.add(Kit.sectionPreview(ctx.context, "Requests today"));
            Kit.Card requests = page.card();
            requests.padded(Visuals.statRow(ctx.context,
                new String[] {String.format(Locale.US, "%,d", servelet.requestsToday), String.valueOf(servelet.errorsToday), servelet.p95Ms + " ms"},
                new String[] {"requests", "errors", "p95"}));
            if (servelet.memoryBytes >= 0) {
                requests.padded(Visuals.meter(ctx.context, "Memory", Copy.megabytes(servelet.memoryBytes) + " of " + Copy.megabytes(servelet.memoryMax),
                    (float) servelet.memoryBytes / servelet.memoryMax, Brand.TILE_SERVELETS, Copy.spokenSize(servelet.memoryBytes) + " of memory used"));
            }
            page.add(Kit.previewFooter(ctx.context));
        }

        page.add(Kit.section(ctx.context, "Actions"));
        Kit.Card actions = page.card();
        if (!servelet.members.isEmpty()) {
            String first = servelet.members.get(0).appletId;
            actions.add(Kit.action(ctx.context, "View servelet logs", false, null, () -> ctx.push(Route.of(Route.Name.Logs).applet(first))));
        }
        String repository = null;
        for (ServeletMember member : servelet.members) {
            Applet applet = ctx.data.applet(member.appletId);
            if (applet != null && applet.repository != null) { repository = applet.repository; break; }
        }
        if (repository != null) {
            String repo = repository;
            actions.add(Kit.action(ctx.context, "Open repository", false, null, () -> ctx.open(Nav.Tab.FACTORY, Route.of(Route.Name.Repo).repo(repo))));
        }
        if (previews) {
            String later = "Moksha can't do this yet";
            actions.add(new Kit.Row(ctx.context).title("Run health check").subtitle(Copy.COMING_LATER).enabled(false, later).build());
            actions.add(new Kit.Row(ctx.context).title("Erase data for an applet…").subtitle(Copy.COMING_LATER).enabled(false, later).build());
            actions.add(new Kit.Row(ctx.context).title("Stop servelet").titleColor(Brand.DANGER).subtitle(Copy.COMING_LATER).enabled(false, later).build());
            page.add(Kit.footer(ctx.context, "Clearing an applet erases only the namespaces it owns."));
        }
        return page.root;
    }
}
