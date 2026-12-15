package hacklet.nirvana.computer.settings.screens;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Nav;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;
import hacklet.nirvana.computer.settings.Sheets;
import hacklet.nirvana.computer.settings.Status;
import hacklet.nirvana.computer.settings.Visuals;
import hacklet.nirvana.computer.settings.data.Copy;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/**
 * The applet sheets of plan 7.1: QuickActions (the long-press sheet, a port of Home.options) and
 * HomeDrawer (home screen and app drawer). Every action here is wired.
 */
public final class AppletSheets {
    private AppletSheets() {}

    /** HOME-3: the applet's header, Open / Update / Home screen / Share link, then the rows. */
    public static BottomSheetDialog quickActions(Screen ctx, Applet applet) {
        if (applet == null || applet.erasing) return null;
        LinearLayout content = Kit.vertical(ctx.context);
        BottomSheetDialog[] sheet = new BottomSheetDialog[1];
        Runnable dismiss = () -> { if (sheet[0] != null) sheet[0].dismiss(); };

        content.addView(header(ctx, applet));

        String offered = AppletsScreens.offered(applet);
        boolean runs = !applet.incompatible;
        String share = shareUrl(applet);
        LinearLayout actions = Kit.quickActions(ctx.context,
            new Kit.Action(R.drawable.ns_play, "Open", () -> { dismiss.run(); ctx.actions.openApplet(applet.id); }, runs),
            offered != null
                ? new Kit.Action(R.drawable.ns_arrow_up, "Update to " + offered, () -> { dismiss.run(); ctx.actions.checkUpdates(applet.id, true); })
                : new Kit.Action(R.drawable.ns_refresh, "Check for update", () -> { dismiss.run(); ctx.actions.checkUpdates(applet.id, true); }),
            new Kit.Action(R.drawable.ns_home_screen, "Home screen", () -> { dismiss.run(); ctx.actions.addToHomeScreen(applet.id); }, runs),
            new Kit.Action(R.drawable.ns_share, "Share link", share == null ? null : () -> { dismiss.run(); shareLink(ctx, applet, share); }, share != null));
        LinearLayout grey = Kit.vertical(ctx.context);
        grey.setBackgroundColor(Brand.PAGE);
        grey.setPadding(Brand.dp(ctx.context, 16), Brand.dp(ctx.context, 12), Brand.dp(ctx.context, 16), Brand.dp(ctx.context, 16));
        grey.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        Kit.Card card = new Kit.Card(ctx.context);
        card.add(Kit.nav(ctx.context, R.drawable.ns_grid, Brand.TILE_APPLETS, "Home screen & app drawer", null,
            () -> { dismiss.run(); homeDrawer(ctx, applet); }));
        if (ctx.nav.top().name != Route.Name.AppletDetail) {
            card.add(Kit.nav(ctx.context, R.drawable.ns_info, Brand.TILE_ABOUT, "Applet info", null,
                () -> { dismiss.run(); ctx.push(Route.of(Route.Name.AppletDetail).applet(applet.id)); }));
        }
        card.add(Kit.nav(ctx.context, R.drawable.ns_list, Brand.TILE_LOGS, "View logs", null,
            () -> { dismiss.run(); ctx.open(Nav.Tab.DATA, Route.of(Route.Name.Logs).applet(applet.id)); }));
        card.add(Kit.nav(ctx.context, R.drawable.ns_bug, Brand.TILE_ASSISTANT, "Report a problem", null,
            () -> { dismiss.run(); ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft).applet(applet.id)); }));
        grey.addView(card, Kit.margins(ctx.context, 0, 12, 0));

        Kit.Card danger = new Kit.Card(ctx.context);
        danger.add(Kit.action(ctx.context, "Uninstall", true, null,
            () -> { dismiss.run(); ctx.push(Route.of(Route.Name.Uninstall).applet(applet.id)); }));
        grey.addView(danger, Kit.margins(ctx.context, 0, 12, 0));

        content.addView(grey, new LinearLayout.LayoutParams(-1, -2));
        sheet[0] = Sheets.show(ctx.context, null, content);
        return sheet[0];
    }

    /** The tile, name and "Version 0.4.0 · from github.com/…" line at the top of the applet sheets. */
    private static View header(Screen ctx, Applet applet) {
        LinearLayout header = Kit.horizontal(ctx.context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), Brand.dp(ctx.context, 12));
        header.addView(Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, 48, false, applet.incompatible),
            new LinearLayout.LayoutParams(Brand.dp(ctx.context, 48), Brand.dp(ctx.context, 48)));
        LinearLayout text = Kit.vertical(ctx.context);
        text.addView(Brand.heading(ctx.context, applet.name, Brand.Style.SHEET_TITLE));
        String line = applet.entry != null ? Copy.versionLine(applet.entry) : applet.version;
        text.addView(Brand.text(ctx.context, line, Brand.Style.SUBTITLE, Brand.MUTED));
        if (applet.incompatible) {
            LinearLayout.LayoutParams pill = new LinearLayout.LayoutParams(-2, -2);
            pill.topMargin = Brand.dp(ctx.context, 4);
            text.addView(Status.pill(ctx.context, "Can't run", Status.Tone.RED), pill);
        }
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
        layout.setMarginStart(Brand.dp(ctx.context, 14));
        header.addView(text, layout);
        return header;
    }

    /** The applet's repository page, which anyone can add it from; null when it has none. */
    static String shareUrl(Applet applet) {
        if (applet.repository == null) return null;
        return (applet.fromGitlab() ? "https://gitlab.com/" : "https://github.com/") + applet.repository;
    }

    /** Android's share sheet with the applet's repository link. */
    static void shareLink(Screen ctx, Applet applet, String url) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, applet.name);
        send.putExtra(Intent.EXTRA_TEXT, url);
        ctx.activity.startActivity(Intent.createChooser(send, "Share " + applet.name));
    }

    /** HomeDrawer (PRD 3i): pin a shortcut, and whether the applet has an app drawer entry. */
    public static BottomSheetDialog homeDrawer(Screen ctx, Applet applet) {
        if (applet == null) return null;
        LinearLayout content = Kit.vertical(ctx.context);
        BottomSheetDialog[] sheet = new BottomSheetDialog[1];
        content.addView(header(ctx, applet));
        LinearLayout grey = Kit.vertical(ctx.context);
        grey.setBackgroundColor(Brand.PAGE);
        grey.setPadding(Brand.dp(ctx.context, 16), Brand.dp(ctx.context, 4), Brand.dp(ctx.context, 16), Brand.dp(ctx.context, 16));

        Kit.Card card = new Kit.Card(ctx.context);
        Kit.Row home = new Kit.Row(ctx.context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS).title("Add to home screen")
            .subtitle("Open " + applet.name + " directly");
        if (applet.incompatible) home.enabled(false, "Can't run on this version of Moksha");
        else home.click(() -> { if (sheet[0] != null) sheet[0].dismiss(); ctx.actions.addToHomeScreen(applet.id); });
        card.add(home.build());
        boolean drawer = ctx.actions.inAppDrawer(applet.id);
        Kit.Row drawerRow = new Kit.Row(ctx.context).tile(R.drawable.ns_grid, Brand.TILE_RUNTIME).title("In the app drawer");
        if (drawer) drawerRow.subtitle(applet.name + " comes with Moksha and has its own icon in the app drawer.").subtitleLines(3)
            .pill("On", Status.Tone.GREEN);
        else drawerRow.subtitle("Only applets that come with Moksha appear in the app drawer.").subtitleLines(3)
            .enabled(false, "Only for bundled applets");
        card.add(drawerRow.build());
        grey.addView(card, new LinearLayout.LayoutParams(-1, -2));
        grey.addView(Kit.footer(ctx.context, "Open Moksha to see all your applets. "
            + "Touch and hold the Moksha icon for shortcuts to your four most recent applets."));
        content.addView(grey, new LinearLayout.LayoutParams(-1, -2));
        sheet[0] = Sheets.show(ctx.context, null, content);
        return sheet[0];
    }
}
