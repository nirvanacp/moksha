package hacklet.nirvana.computer.settings.screens;

import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Controls;
import hacklet.nirvana.computer.settings.data.Copy;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Nav;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;
import hacklet.nirvana.computer.settings.Status;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import hacklet.nirvana.computer.settings.data.Models.Servelet;
import java.util.Locale;

/**
 * Search across Moksha: installed applets, settings pages (by name and synonyms),
 * servelets and Factory repositories. Results are grouped, each with the path that leads to it.
 */
public final class SearchScreen {
    private SearchScreen() {}

    /** A settings page in the index: its title, where it lives, the words that find it. */
    private static final class Entry {
        final String title, path, words;
        final int icon, tile;
        final Nav.Tab tab;
        final Route.Name name;

        Entry(String title, String path, String words, int icon, int tile, Nav.Tab tab, Route.Name name) {
            this.title = title; this.path = path; this.words = words; this.icon = icon; this.tile = tile; this.tab = tab; this.name = name;
        }
    }

    private static final Entry[] SETTINGS = {
        new Entry("Updates", "Applets", "update upgrade new version release", R.drawable.ns_arrow_up, Brand.TILE_UPDATES, Nav.Tab.APPLETS, Route.Name.Updates),
        new Entry("Add applet", "Applets", "add install new repository github file", R.drawable.ns_plus, Brand.TILE_APPLETS, Nav.Tab.APPLETS, Route.Name.AddApplet),
        new Entry("Storage", "Data", "storage space size disk memory clear cache", R.drawable.ns_drive, Brand.TILE_STORAGE, Nav.Tab.DATA, Route.Name.StorageOverview),
        new Entry("Servelets", "Data", "servelet service server backend local", R.drawable.ns_server, Brand.TILE_SERVELETS, Nav.Tab.DATA, Route.Name.Servelets),
        new Entry("Logs", "Data", "log logs debug problem error crash", R.drawable.ns_list, Brand.TILE_LOGS, Nav.Tab.DATA, Route.Name.Logs),
        new Entry("Diagnostics", "Data", "diagnostics health check troubleshoot", R.drawable.ns_stethoscope, Brand.TILE_LOGS, Nav.Tab.DATA, Route.Name.Diagnostics),
        new Entry("Factory", "Factory", "factory repository repo build pull request issue", R.drawable.ns_branch, Brand.TILE_FACTORY, Nav.Tab.FACTORY, Route.Name.Factory),
        new Entry("Assistant", "Assistant", "assistant help report feature idea", R.drawable.ns_sparkle, Brand.TILE_ASSISTANT, Nav.Tab.ASSISTANT, Route.Name.Assistant),
        new Entry("Settings", "Settings", "preferences configuration options", R.drawable.ns_settings, Brand.TILE_RUNTIME, Nav.Tab.YOU, Route.Name.You),
        new Entry("Git accounts", "Settings", "account sign in github login profile", R.drawable.ns_person, Brand.TILE_ABOUT, Nav.Tab.YOU, Route.Name.Account),
        new Entry("Runtime", "Settings", "runtime moksha engine webview gecko version health", R.drawable.ns_cpu, Brand.TILE_RUNTIME, Nav.Tab.YOU, Route.Name.Runtime),
        new Entry("Permissions", "Settings", "permissions camera microphone location notifications privacy", R.drawable.ns_shield, Brand.TILE_SITES, Nav.Tab.YOU, Route.Name.Permissions),
        new Entry("Home screen & drawer", "Settings", "home screen launcher drawer shortcut icon", R.drawable.ns_home_screen, Brand.TILE_APPLETS, Nav.Tab.YOU, Route.Name.HomeDrawer),
        new Entry("Developer options", "Settings", "developer options previews advanced debug", R.drawable.ns_code, Brand.TILE_DEVELOPER, Nav.Tab.YOU, Route.Name.DeveloperOptions),
        new Entry("Appearance", "Settings", "appearance theme dark light dimmed solarized colours colors night mode", R.drawable.ns_contrast, Brand.TILE_ABOUT, Nav.Tab.YOU, Route.Name.Appearance),
        new Entry("About", "Settings", "about version licenses moksha", R.drawable.ns_info, Brand.TILE_ABOUT, Nav.Tab.YOU, Route.Name.About),
    };

    /** A page of every installed applet, found as "Hacker News › Storage". */
    private static final class AppletEntry {
        final String title, words;
        final int icon, tile;
        final Route.Name name;
        final String filter;

        AppletEntry(String title, String words, int icon, int tile, Route.Name name, String filter) {
            this.title = title; this.words = words; this.icon = icon; this.tile = tile; this.name = name; this.filter = filter;
        }
    }

    private static final AppletEntry[] APPLET_PAGES = {
        new AppletEntry("Runtime", "runtime contexts reload restart stop running", R.drawable.ns_cpu, Brand.TILE_RUNTIME, Route.Name.AppletRuntime, null),
        new AppletEntry("Websites & sign-in", "websites sites sign in signin cookies engine webview gecko profile",
            R.drawable.ns_globe, Brand.TILE_SITES, Route.Name.AppletSites, null),
        new AppletEntry("Storage", "storage space size documents records cache", R.drawable.ns_drive, Brand.TILE_STORAGE, Route.Name.AppletStorage, null),
        new AppletEntry("Version & channel", "version channel release pre-release prerelease rollback provenance",
            R.drawable.ns_tag, Brand.TILE_UPDATES, Route.Name.AppletVersion, null),
        new AppletEntry("Clear data", "clear erase reset data", R.drawable.ns_database, Brand.TILE_STORAGE, Route.Name.Uninstall, AppletPage.CLEAR),
        new AppletEntry("Uninstall", "uninstall remove delete", R.drawable.ns_trash, Brand.TILE_STORAGE, Route.Name.Uninstall, null),
    };

    public static View search(Screen ctx, Route route) {
        ctx.title("Search");
        LinearLayout results = Kit.vertical(ctx.context);
        Controls.SearchField field = Controls.search(ctx.context, "Search applets and settings", query -> fill(ctx, results, query));
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Search"));
        page.inset(field, 4);
        page.add(results);
        fill(ctx, results, "");
        field.input.requestFocus();
        field.input.post(() -> {
            InputMethodManager keyboard = (InputMethodManager) ctx.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(field.input, InputMethodManager.SHOW_IMPLICIT);
        });
        return page.root;
    }

    private static void fill(Screen ctx, LinearLayout results, String raw) {
        results.removeAllViews();
        String query = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            results.addView(Kit.footer(ctx.context, "Search by applet, setting, servelet or repository name."));
            return;
        }
        int found = 0;
        android.widget.TextView count = Brand.text(ctx.context, "", Brand.Style.SUBTITLE, Brand.MUTED);
        results.addView(count, Kit.margins(ctx.context, 20, 4, 0));

        Kit.Card applets = null;
        for (Applet applet : ctx.data.applets()) {
            String site = null;
            for (String origin : applet.origins) {
                if (Copy.host(origin).toLowerCase(Locale.ROOT).contains(query)) { site = Copy.host(origin); break; }
            }
            if (site == null && !applet.name.toLowerCase(Locale.ROOT).contains(query) && !applet.id.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (applets == null) applets = group(ctx, results, "Applets", false);
            applets.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 40).title(applet.name)
                .subtitle(site != null ? site : applet.id + (applet.version == null ? "" : " · " + applet.version)).chevron()
                .click(() -> ctx.push(Route.of(Route.Name.AppletDetail).applet(applet.id))).build());
            found++;
        }

        Kit.Card settings = null;
        for (Entry entry : SETTINGS) {
            if (!entry.title.toLowerCase(Locale.ROOT).contains(query) && !entry.words.contains(query)) continue;
            if (settings == null) settings = group(ctx, results, "Settings", false);
            settings.add(new Kit.Row(ctx.context).tile(entry.icon, entry.tile).title(entry.title).subtitle(entry.path.equals(entry.title) ? "Tab" : entry.path + " › " + entry.title)
                .chevron().click(() -> {
                    if (entry.tab == Nav.Tab.APPLETS) ctx.push(entry.name);
                    else ctx.open(entry.tab, Route.of(entry.name));
                }).build());
            found++;
        }
        for (Applet applet : ctx.data.applets()) {
            for (AppletEntry entry : APPLET_PAGES) {
                if (entry.name == Route.Name.AppletSites && applet.origins.isEmpty()) continue;
                if (!entry.title.toLowerCase(Locale.ROOT).contains(query) && !entry.words.contains(query)) continue;
                if (settings == null) settings = group(ctx, results, "Settings", false);
                Route target = Route.of(entry.name).applet(applet.id);
                Route open = entry.filter == null ? target : target.filter(entry.filter);
                settings.add(new Kit.Row(ctx.context).tile(entry.icon, entry.tile).title(entry.title).subtitle(applet.name + " › " + entry.title)
                    .chevron().click(() -> ctx.push(open)).build());
                found++;
            }
        }

        Kit.Card servelets = null;
        for (Servelet servelet : ctx.data.servelets()) {
            String name = servelet.name != null ? servelet.name : servelet.id;
            if (!servelet.id.toLowerCase(Locale.ROOT).contains(query) && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (servelets == null) servelets = group(ctx, results, "Servelets", false);
            servelets.add(new Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS).title(name)
                .subtitle("Data › Servelets › " + name).chevron()
                .click(() -> ctx.open(Nav.Tab.DATA, Route.of(Route.Name.ServeletDetail).servelet(servelet.id))).build());
            found++;
        }

        Kit.Card repos = null;
        boolean previewRepos = false;
        for (Repo repo : ctx.data.repos()) {
            boolean wired = repo.added || !repo.installedApplets.isEmpty();
            if (!wired && !ctx.previews.on()) continue;
            if (!repo.fullName.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (repos == null) repos = group(ctx, results, "Repositories", false);
            Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY).title(repo.fullName)
                .subtitle("Factory › " + repo.fullName).chevron()
                .click(() -> ctx.open(Nav.Tab.FACTORY, Route.of(Route.Name.Repo).repo(repo.fullName)));
            if (!wired) { row.accessory(Status.preview(ctx.context)); previewRepos = true; }
            repos.add(row.build());
            found++;
        }
        if (previewRepos) results.addView(Kit.previewFooter(ctx.context));

        count.setText(found == 1 ? "1 result" : found + " results");
        if (found == 0) {
            results.removeView(count);
            results.addView(Kit.empty(ctx.context, R.drawable.ns_search, "No results",
                "Try a shorter name or a different spelling.", null, null), Kit.margins(ctx.context, 16, 24, 0));
        }
    }

    private static Kit.Card group(Screen ctx, LinearLayout results, String label, boolean preview) {
        results.addView(preview ? Kit.sectionPreview(ctx.context, label) : Kit.section(ctx.context, label));
        Kit.Card card = new Kit.Card(ctx.context);
        results.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        return card;
    }
}
