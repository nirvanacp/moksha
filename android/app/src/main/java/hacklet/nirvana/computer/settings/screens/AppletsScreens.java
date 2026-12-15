package hacklet.nirvana.computer.settings.screens;

import android.view.View;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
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
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Applets tab home (Main) and the full list (AllApplets), plan 7.1. Tiles, badges, the update
 * banner and the rows come from the host's launcher entries; "Needs sign-in" and sizes are
 * previews. Hold a home tile for details. List rows keep their quick actions.
 */
public final class AppletsScreens {
    private AppletsScreens() {}

    /** The AllApplets filters, kept in the route's filter. */
    static final String ALL = "all", UPDATES = "updates", DEV = "dev", ATTENTION = "attention";
    /** The AllApplets sort, kept in Settings' preferences. */
    private static final String KEY_SORT = "settings:appletSort";
    private static final String BY_NAME = "name", BY_INSTALLED = "installed", BY_SIZE = "size";

    // -----------------------------------------------------------------------------------------
    // Main

    public static View main(Screen ctx, Route route) {
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Applets",
            Kit.iconButton(ctx.context, R.drawable.ns_search, "Search", 0, () -> ctx.push(Route.Name.Search)),
            avatar(ctx)));
        List<Applet> applets = ctx.data.applets();

        page.inset(runtimeChip(ctx), 4);

        List<Applet> ready = new ArrayList<>();
        for (Applet applet : applets) if (offered(applet) != null) ready.add(applet);
        if (!ready.isEmpty()) page.inset(updateBanner(ctx, ready), 16);

        if (applets.isEmpty()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_grid, "No applets yet",
                "Add one from a repository or a file. Nothing is installed until you review what it can reach.",
                "Add applet", () -> AddScreens.open(ctx, null, null)), 24);
            return page.root;
        }

        page.add(Kit.section(ctx.context, "Installed · " + applets.size(), "See all",
            () -> ctx.push(Route.of(Route.Name.AllApplets).filter(ALL))));
        page.inset(grid(ctx, applets), 0);

        // "Jump back in" needs last-opened times (SYS-1); until then the 3 newest installs.
        List<Applet> recent = new ArrayList<>(applets);
        Collections.sort(recent, (a, b) -> Long.compare(b.installedAt, a.installedAt));
        page.add(Kit.section(ctx.context, "Jump back in"));
        Kit.Card card = page.card();
        for (int i = 0; i < Math.min(3, recent.size()); i++) {
            Applet applet = recent.get(i);
            String ago = Copy.ago(applet.installedAt);
            card.add(row(ctx, applet, ago == null ? applet.version : "Installed " + ago).build());
        }

        Kit.Card hint = new Kit.Card(ctx.context);
        hint.add(new Kit.Row(ctx.context).tile(R.drawable.ns_hand, Brand.TILE_APPLETS).title("Touch and hold an applet icon")
            .subtitle("See applet details, manage settings or add a shortcut to your home screen.").subtitleLines(3).build());
        page.inset(hint, 16);
        return page.root;
    }

    /** The account avatar: initials when signed in (a preview in phase A), the person glyph otherwise. */
    static View avatar(Screen ctx) {
        String initials = null;
        if (ctx.data.signedIn() && !ctx.data.accounts().isEmpty()) {
            String name = ctx.data.accounts().get(0).name;
            if (name != null) initials = Visuals.initials(name);
        }
        return Kit.avatar(ctx.context, initials, 32, "You", () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.You)));
    }

    /** "Runtime healthy · Moksha 0.4.0", or amber "Needs attention" when an applet can't run or the host reported a problem. */
    private static View runtimeChip(Screen ctx) {
        RuntimeInfo info = ctx.data.runtimeInfo();
        boolean healthy = ctx.data.healthy();
        String text = (healthy ? "Runtime healthy" : "Needs attention") + " · Moksha " + info.versionName;
        LinearLayout wrap = Kit.horizontal(ctx.context);
        wrap.addView(Status.statusChip(ctx.context, text, healthy ? Brand.DOT_GREEN : Brand.DOT_AMBER,
            () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Runtime))));
        return wrap;
    }

    /** HOME-5: "N updates ready", the versions, the applets' tiles and "Review", which opens Updates. */
    private static View updateBanner(Screen ctx, List<Applet> ready) {
        List<String> lines = new ArrayList<>();
        List<View> tiles = new ArrayList<>();
        for (Applet applet : ready) {
            lines.add(applet.name + " " + offered(applet));
            tiles.add(Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, 28, false, false));
        }
        String title = Copy.count(ready.size(), "update ready", "updates ready");
        String body = Copy.and(lines) + (ready.size() == 1 ? " is ready to install." : " are ready to install.");
        List<View> buttons = new ArrayList<>();
        buttons.add(Controls.onGradient(ctx.context, "Review", true, () -> ctx.push(Route.Name.Updates)));
        return Visuals.emberBanner(ctx.context, R.drawable.ns_download_circle, title, body, buttons,
            Visuals.tileStack(ctx.context, tiles, 28, 4));
    }

    /** The version an applet can update to, or null (none, or only a withdrawn or incompatible notice). */
    static String offered(Applet applet) {
        return applet.update == null || applet.update.withdrawn || applet.update.incompatible != null ? null : applet.update.version;
    }

    /** HOME-2: the 4-column tile grid with one corner badge per tile, the Add tile and the legend. */
    private static View grid(Screen ctx, List<Applet> applets) {
        boolean previews = ctx.previews.on();
        List<Visuals.GridTile> tiles = new ArrayList<>();
        boolean anyUpdate = false, anyDev = false, anyRed = false, anySignIn = false, anyErasing = false;
        for (Applet applet : applets) {
            boolean red = applet.incompatible || (applet.update != null && applet.update.withdrawn);
            View tile = Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, 60, false, applet.incompatible || applet.erasing);
            int color = 0, icon = 0;
            String meaning = null;
            if (applet.erasing) { color = Brand.DOT_GRAY; icon = R.drawable.ns_clock; meaning = Copy.ERASING; anyErasing = true; }
            else if (red) { color = Brand.DOT_RED; icon = R.drawable.ns_warning; meaning = applet.incompatible ? "Can't run" : "Withdrawn"; anyRed = true; }
            else if (offered(applet) != null) { color = Brand.DOT_BLUE; icon = R.drawable.ns_arrow_up; meaning = "Update available"; anyUpdate = true; }
            else if (applet.dev()) { color = Brand.TILE_ASSISTANT; icon = R.drawable.ns_code; meaning = "Dev build"; anyDev = true; }
            else if (previews && applet.needsSignIn) { color = Brand.DOT_AMBER; meaning = "Needs sign-in"; anySignIn = true; }
            Runnable details = applet.erasing ? null : () -> ctx.push(Route.of(Route.Name.AppletDetail).applet(applet.id));
            boolean canOpen = !applet.erasing && !applet.incompatible;
            Runnable click = canOpen ? () -> ctx.actions.openApplet(applet.id) : details;
            tiles.add(new Visuals.GridTile(tile, applet.name, color, icon, meaning, click,
                details, canOpen ? () -> ctx.actions.warmEngine(applet.id) : null));
        }
        List<Visuals.Legend> legend = new ArrayList<>();
        if (anyUpdate) legend.add(new Visuals.Legend(Brand.DOT_BLUE, "Update"));
        if (anyDev) legend.add(new Visuals.Legend(Brand.TILE_ASSISTANT, "Dev build"));
        if (anyRed) legend.add(new Visuals.Legend(Brand.DOT_RED, "Can't run or withdrawn"));
        if (anyErasing) legend.add(new Visuals.Legend(Brand.DOT_GRAY, "Erasing data"));
        if (anySignIn) legend.add(new Visuals.Legend(Brand.DOT_AMBER, "Needs sign-in · Preview"));
        return Visuals.tileGrid(ctx.context, tiles, 4, "Add", () -> AddScreens.open(ctx, null, null), legend);
    }

    // -----------------------------------------------------------------------------------------
    // Rows shared by the lists

    /**
     * An applet row: tile, name, the given subtitle, the most urgent state as a pill, a chevron.
     * Tapping opens the applet page; long-press opens quick actions.
     */
    static Kit.Row row(Screen ctx, Applet applet, CharSequence subtitle) {
        Kit.Row row = new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 40).title(applet.name).subtitle(subtitle);
        if (applet.erasing) return row.erasing();
        if (applet.incompatible) row.incompatible();
        else pill(ctx, row, applet);
        return row.chevron()
            .click(() -> ctx.push(Route.of(Route.Name.AppletDetail).applet(applet.id)))
            .longClick(() -> AppletSheets.quickActions(ctx, applet));
    }

    /** The row's state pill: withdrawn, update, dev build, or needs sign-in (preview). */
    private static void pill(Screen ctx, Kit.Row row, Applet applet) {
        if (applet.update != null && applet.update.withdrawn) row.pill("Withdrawn", Status.Tone.RED);
        else if (offered(applet) != null) row.pill("Update", Status.Tone.BLUE);
        else if (applet.dev()) row.pill("Dev build", Status.Tone.PURPLE);
        else if (ctx.previews.on() && applet.needsSignIn) row.pill("Needs sign-in", Status.Tone.AMBER);
    }

    /** "0.4.0 · Releases" and the websites, as the list's two-line subtitle. */
    static String versionLine(Applet applet) {
        List<String> parts = new ArrayList<>();
        if (applet.version != null) parts.add(applet.version);
        if (applet.channel != null) parts.add(applet.channel);
        String first = String.join(" · ", parts);
        if (applet.origins.isEmpty()) return first;
        String hosts = Copy.host(applet.origins.get(0)) + (applet.origins.size() > 1 ? " +" + (applet.origins.size() - 1) : "");
        return first.isEmpty() ? hosts : first + "\n" + hosts;
    }

    // -----------------------------------------------------------------------------------------
    // AllApplets

    public static View all(Screen ctx, Route route) {
        String filter = route.filter == null ? ALL : route.filter;
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Applets", null));
        ctx.title("Applets");
        List<Applet> applets = ctx.data.applets();

        String[] keys = {ALL, UPDATES, DEV, ATTENTION};
        String[] labels = {"All", "Updates", "Dev & branch", "Needs attention"};
        List<Controls.Chip> chips = new ArrayList<>();
        int selected = 0;
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            if (key.equals(filter)) selected = i;
            chips.add(new Controls.Chip(labels[i], count(ctx, applets, key), false, null,
                () -> ctx.nav.replace(Route.of(Route.Name.AllApplets).filter(key))));
        }
        page.add(Controls.chips(ctx.context, chips, selected));

        List<Applet> shown = new ArrayList<>();
        for (Applet applet : applets) if (matches(ctx, applet, filter)) shown.add(applet);
        String sort = sort(ctx);
        if (BY_SIZE.equals(sort) && !ctx.previews.on()) sort = BY_NAME;
        sortApplets(shown, sort);

        String sortLabel = BY_INSTALLED.equals(sort) ? "Last installed" : BY_SIZE.equals(sort) ? "Size" : "Name";
        page.add(Kit.section(ctx.context, Copy.count(shown.size(), "applet", "applets"), "Sort: " + sortLabel, () -> chooseSort(ctx)));
        if (shown.isEmpty()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_grid, "Nothing here", emptyBody(filter), null, null), 8);
        } else {
            Kit.Card card = page.card();
            for (Applet applet : shown) {
                Kit.Row row = row(ctx, applet, versionLine(applet)).subtitleLines(2);
                if (BY_SIZE.equals(sort) && applet.sizeBytes >= 0) row.value(Copy.size(applet.sizeBytes));
                card.add(row.build());
            }
            if (BY_SIZE.equals(sort)) page.add(Kit.previewFooter(ctx.context));
            page.add(Kit.footer(ctx.context, "Long-press an applet for quick actions."));
        }
        page.fab(Kit.fab(ctx.context, R.drawable.ns_plus, "Add applet", () -> AddScreens.open(ctx, null, null)));
        return page.root;
    }

    private static String emptyBody(String filter) {
        switch (filter) {
            case UPDATES: return "Every applet is up to date.";
            case DEV: return "No applet runs a development build.";
            case ATTENTION: return "Every applet can run.";
            default: return "Add one from a repository or a file.";
        }
    }

    private static int count(Screen ctx, List<Applet> applets, String filter) {
        int count = 0;
        for (Applet applet : applets) if (matches(ctx, applet, filter)) count++;
        return count;
    }

    static boolean matches(Screen ctx, Applet applet, String filter) {
        switch (filter) {
            case UPDATES: return offered(applet) != null;
            case DEV: return applet.dev();
            case ATTENTION: return needsAttention(ctx, applet);
            default: return true;
        }
    }

    /** Can't run, erasing, withdrawn, an update that needs a newer version of Moksha, or (preview) needs sign-in. */
    static boolean needsAttention(Screen ctx, Applet applet) {
        if (applet.incompatible || applet.erasing) return true;
        if (applet.update != null && (applet.update.withdrawn || applet.update.incompatible != null)) return true;
        return ctx.previews.on() && applet.needsSignIn;
    }

    private static String sort(Screen ctx) { return ctx.prefs.getString(KEY_SORT, BY_NAME); }

    private static void sortApplets(List<Applet> applets, String sort) {
        if (BY_INSTALLED.equals(sort)) Collections.sort(applets, (a, b) -> Long.compare(b.installedAt, a.installedAt));
        else if (BY_SIZE.equals(sort)) Collections.sort(applets, (a, b) -> Long.compare(b.sizeBytes, a.sizeBytes));
        else Collections.sort(applets, (a, b) -> a.name.compareToIgnoreCase(b.name));
    }

    private static void chooseSort(Screen ctx) {
        String current = sort(ctx);
        BottomSheetDialog[] sheet = new BottomSheetDialog[1];
        Kit.Card card = new Kit.Card(ctx.context);
        card.add(Controls.checkRow(ctx.context, "Name", null, BY_NAME.equals(current), () -> pick(ctx, sheet[0], BY_NAME)));
        card.add(Controls.checkRow(ctx.context, "Last installed", "Last opened comes in a later update", BY_INSTALLED.equals(current),
            () -> pick(ctx, sheet[0], BY_INSTALLED)));
        if (ctx.previews.on()) {
            card.add(Controls.checkRow(ctx.context, "Size", "Sample sizes · Preview", BY_SIZE.equals(current), () -> pick(ctx, sheet[0], BY_SIZE)));
        } else {
            card.add(new Kit.Row(ctx.context).title("Size").subtitle(Copy.COMING_LATER).enabled(false, Copy.COMING_LATER).build());
        }
        LinearLayout list = Kit.vertical(ctx.context);
        list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        sheet[0] = Sheets.show(ctx.context, "Sort applets", list);
    }

    private static void pick(Screen ctx, BottomSheetDialog sheet, String sort) {
        if (sheet != null) sheet.dismiss();
        ctx.prefs.edit().putString(KEY_SORT, sort).apply();
        ctx.refresh();
    }
}
