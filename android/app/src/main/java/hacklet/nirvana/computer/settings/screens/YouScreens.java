package hacklet.nirvana.computer.settings.screens;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.SiteData;
import hacklet.nirvana.computer.SiteGrants;
import hacklet.nirvana.computer.git.Accounts;
import hacklet.nirvana.computer.git.DeviceFlow;
import hacklet.nirvana.computer.git.GitProvider;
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
import hacklet.nirvana.computer.settings.data.Models.Account;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import hacklet.nirvana.computer.settings.data.Previews;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Settings tab: Runtime, Sites &amp; permissions, Home screen &amp; drawer,
 * Developer options and About, plus Git sign-in (Account, SignIn, DeviceCode). Real accounts come
 * from {@link Accounts}: a personal access token, or a code when the build has an OAuth client ID.
 * With no real account and previews on, the sample account from {@code DemoData} still shows; its
 * "signed in" is only the pref {@code settings:previewSignedIn}.
 */
public final class YouScreens {
    private YouScreens() {}

    static final String RUNTIME_REPO = "https://github.com/nirvanacp/runtime";
    private static final String GECKO = "gecko";
    /** Taps on About › Build that unlock Developer options in a release build. */
    private static final int UNLOCK_TAPS = 7;

    // -----------------------------------------------------------------------------------------
    // Settings (tab root)

    public static View home(Screen ctx, Route route) {
        ctx.title("Settings");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Settings",
            Kit.iconButton(ctx.context, R.drawable.ns_search, "Search", 0, () -> ctx.push(Route.Name.Search))));
        RuntimeInfo info = ctx.data.runtimeInfo();

        page.add(Kit.intro(ctx.context, "No account needed. Your settings stay on this phone."));

        page.add(Kit.section(ctx.context, "General"));
        page.card().add(Kit.nav(ctx.context, R.drawable.ns_contrast, Brand.TILE_ABOUT, "Appearance",
            Brand.theme().label, () -> ctx.push(Route.Name.Appearance)));

        page.add(Kit.section(ctx.context, "System"));
        Kit.Card system = page.card();
        system.add(Kit.nav(ctx.context, R.drawable.ns_cpu, Brand.TILE_RUNTIME, "Runtime",
            info.versionName == null ? "Moksha" : "Moksha " + info.versionName, () -> ctx.push(Route.Name.Runtime)));
        system.add(Kit.nav(ctx.context, R.drawable.ns_shield, Brand.TILE_SITES, "Sites & permissions",
            Copy.count(ctx.data.sites().size(), "site", "sites"), () -> ctx.push(Route.Name.Permissions)));
        system.add(Kit.nav(ctx.context, R.drawable.ns_home_screen, Brand.TILE_APPLETS, "Home screen & drawer", null,
            () -> ctx.push(Route.Name.HomeDrawer)));
        int notifying = 0;
        for (Applet applet : ctx.data.applets()) if (applet.notificationsDeclared && ctx.actions.notificationsOn(applet.id)) notifying++;
        system.add(Kit.nav(ctx.context, R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS, "Notifications",
            notifying == 0 ? "Off" : notifying + " on", () -> ctx.push(Route.of(Route.Name.Permissions).filter("notifications"))));

        page.add(Kit.section(ctx.context, "Factory"));
        page.card().add(Kit.nav(ctx.context, R.drawable.ns_branch, Brand.TILE_FACTORY, "Git accounts", accountsValue(ctx),
            () -> ctx.push(ctx.data.signedIn() ? Route.Name.Account : Route.Name.SignIn)));

        if (ctx.previews.developerOptions()) {
            page.add(Kit.section(ctx.context, "Developer"));
            Kit.Card developer = page.card();
            Kit.Row options = new Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER).title("Developer options").chevron()
                .click(() -> ctx.push(Route.Name.DeveloperOptions));
            if (ctx.previews.on()) options.pill("Previews on", Status.Tone.PURPLE);
            developer.add(options.build());
            developer.add(new Kit.Row(ctx.context).tile(R.drawable.ns_refresh, Brand.TILE_SERVELETS).title("Welcome screen")
                .subtitle("See the introduction again").chevron().click(() -> {
                    ctx.previews.setWelcomed(false);
                    ctx.push(Route.Name.Welcome);
                }).build());
        }

        page.add(Kit.section(ctx.context, "About"));
        Kit.Card about = page.card();
        about.add(Kit.nav(ctx.context, R.drawable.ns_info, Brand.TILE_ABOUT, "About Moksha", null, () -> ctx.push(Route.Name.About)));
        about.add(Kit.nav(ctx.context, R.drawable.ns_chat, Brand.TILE_ASSISTANT, "Send feedback", null, () -> sendFeedback(ctx)));

        // One centred block: the version over the package name, not two blocks with a gap between them.
        page.add(Kit.footerMeta(ctx.context, new android.text.SpannableStringBuilder(info.versionName == null ? "Moksha" : "Moksha " + info.versionName)
            .append("\n").append(Kit.mono(ctx.context, info.packageName))));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // Appearance

    public static View appearance(Screen ctx, Route route) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Appearance"));
        ctx.title("Appearance");
        page.add(Kit.section(ctx.context, "Theme"));
        LinearLayout grid = Kit.vertical(ctx.context);
        Brand.Theme[] themes = Brand.Theme.values();
        for (int i = 0; i < themes.length; i += 2) {
            LinearLayout line = Kit.horizontal(ctx.context);
            line.setBaselineAligned(false);
            line.setGravity(Gravity.TOP);
            for (int j = i; j < i + 2; j++) {
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -2, 1);
                if (j == i) cell.setMarginEnd(Brand.dp(ctx.context, 6));
                else cell.setMarginStart(Brand.dp(ctx.context, 6));
                line.addView(j < themes.length ? themeCard(ctx, themes[j]) : new View(ctx.context), cell);
            }
            grid.addView(line, Kit.margins(ctx.context, 0, i == 0 ? 0 : 12, 0));
        }
        page.inset(grid, 0);
        page.column.addView(Kit.space(ctx.context, 8));
        page.add(Kit.footer(ctx.context, "The theme changes Moksha's own screens. Applets keep their own colours."));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** One theme to pick: a small preview of a page in its colours, its name and a short line. */
    private static View themeCard(Screen ctx, Brand.Theme theme) {
        android.content.Context c = ctx.context;
        boolean selected = Brand.theme() == theme;
        int[] p = Brand.swatch(theme);
        int page = p[0], card = p[1], ink = p[2], muted = p[3], line = p[4], accent = p[5], onAccent = p[6], field = p[7];

        LinearLayout item = Kit.vertical(c);
        // The preview: a page with a title bar, a card of two rows and an accent button.
        LinearLayout preview = Kit.vertical(c);
        android.graphics.drawable.GradientDrawable frame = Brand.rounded(c, page, 14);
        frame.setStroke(Brand.dp(c, selected ? 2 : 1), selected ? Brand.ACCENT : Brand.LINE);
        preview.setBackground(frame);
        int pad = Brand.dp(c, 12);
        preview.setPadding(pad, pad, pad, pad);
        preview.addView(bar(c, ink, 46, 7));
        LinearLayout mini = Kit.vertical(c);
        android.graphics.drawable.GradientDrawable miniShape = Brand.rounded(c, card, 8);
        if (card == page || Color.luminance(card) < 0.02f) miniShape.setStroke(Math.max(1, Brand.dp(c, 0.75f)), line);
        mini.setBackground(miniShape);
        int miniPad = Brand.dp(c, 8);
        mini.setPadding(miniPad, miniPad, miniPad, miniPad);
        for (int r = 0; r < 2; r++) {
            LinearLayout rowLine = Kit.horizontal(c);
            rowLine.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(c);
            dot.setBackground(Brand.rounded(c, Brand.blend(accent, card, 0.22f), 4));
            rowLine.addView(dot, new LinearLayout.LayoutParams(Brand.dp(c, 14), Brand.dp(c, 14)));
            LinearLayout lines = Kit.vertical(c);
            lines.setPadding(Brand.dp(c, 6), 0, 0, 0);
            lines.addView(bar(c, ink, 40, 4));
            View second = bar(c, muted, 26, 3);
            ((LinearLayout.LayoutParams) second.getLayoutParams()).topMargin = Brand.dp(c, 3);
            lines.addView(second);
            rowLine.addView(lines);
            mini.addView(rowLine, Kit.margins(c, 0, r == 0 ? 0 : 7, 0));
        }
        preview.addView(mini, Kit.margins(c, 0, 10, 0));
        LinearLayout buttons = Kit.horizontal(c);
        View primary = new View(c);
        primary.setBackground(Brand.rounded(c, accent, 5));
        buttons.addView(primary, new LinearLayout.LayoutParams(0, Brand.dp(c, 12), 1));
        View secondary = new View(c);
        secondary.setBackground(Brand.rounded(c, field, 5));
        LinearLayout.LayoutParams secondaryLayout = new LinearLayout.LayoutParams(0, Brand.dp(c, 12), 1);
        secondaryLayout.setMarginStart(Brand.dp(c, 6));
        buttons.addView(secondary, secondaryLayout);
        preview.addView(buttons, Kit.margins(c, 0, 10, 0));
        item.addView(preview, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout label = Kit.horizontal(c);
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMinimumHeight(Brand.dp(c, 30));
        label.setPadding(Brand.dp(c, 2), Brand.dp(c, 8), Brand.dp(c, 2), 0);
        TextView name = Brand.text(c, theme.label, Brand.Style.ROW_TITLE, Brand.INK);
        label.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) label.addView(Brand.icon(c, R.drawable.ns_check_circle, Brand.ACCENT), new LinearLayout.LayoutParams(Brand.dp(c, 20), Brand.dp(c, 20)));
        item.addView(label);
        TextView description = Brand.text(c, theme.description, Brand.Style.SUBTITLE, Brand.MUTED);
        description.setPadding(Brand.dp(c, 2), Brand.dp(c, 2), Brand.dp(c, 2), 0);
        item.addView(description);

        item.setBackground(Brand.pressable(c, Brand.rounded(c, Color.TRANSPARENT, 14), 14));
        item.setContentDescription(theme.label + " theme. " + theme.description);
        Controls.stateDescription(item, selected ? "Selected" : "Not selected");
        item.setOnClickListener(v -> {
            if (Brand.theme() == theme) return;
            Brand.setTheme(c, theme);
            ctx.actions.themeChanged();
        });
        return item;
    }

    /** A rounded bar standing for a line of text in a theme preview. */
    private static View bar(android.content.Context c, int color, int widthDp, int heightDp) {
        View bar = new View(c);
        bar.setBackground(Brand.rounded(c, color, heightDp / 2f));
        bar.setLayoutParams(new LinearLayout.LayoutParams(Brand.dp(c, widthDp), Brand.dp(c, heightDp)));
        return bar;
    }

    /** Feedback about Moksha itself: an Assistant request for the runtime's repository. */
    private static void sendFeedback(Screen ctx) {
        ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantFeature));
    }

    /** The Git accounts row's value: who is signed in, what needs fixing, or the preview state. */
    private static String accountsValue(Screen ctx) {
        List<hacklet.nirvana.computer.git.Account> live = Accounts.accounts();
        if (!live.isEmpty()) {
            for (hacklet.nirvana.computer.git.Account each : live) if (each.needsSignIn()) return "Sign in again";
            return live.size() == 1 ? "Signed in as " + live.get(0).handle() : live.size() + " accounts";
        }
        return ctx.data.signedIn() ? "Connected · Preview" : "Not signed in";
    }

    // -----------------------------------------------------------------------------------------
    // Account

    /**
     * Git accounts: the real accounts when any are saved, else the sample account when previews
     * are on, else a sign-in prompt.
     */
    public static View account(Screen ctx, Route route) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Git accounts"));
        ctx.title("Git accounts");
        List<hacklet.nirvana.computer.git.Account> live = Accounts.accounts();
        if (!live.isEmpty()) return liveAccount(ctx, page, live);
        if (!ctx.previews.on()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_person, "Not signed in",
                "Sign in to GitHub or GitLab to see your repositories, pull requests and issues in Factory.", "Sign in",
                () -> ctx.push(Route.Name.SignIn)), 24);
            return page.root;
        }
        List<Account> accounts = ctx.data.accounts();
        if (!ctx.data.signedIn() || accounts.isEmpty()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_person, "Not signed in",
                "Try a sample account to explore issues and pull requests.", "Sign in",
                () -> ctx.push(Route.Name.SignIn)), 24);
            return page.root;
        }
        Account primary = accounts.get(0);
        page.add(Kit.hero(ctx.context, Kit.avatar(ctx.context, primary.initials, 72, null, null), 72, primary.name,
            primary.handle + " · signed in to Factory", Status.preview(ctx.context)));

        page.add(Kit.sectionPreview(ctx.context, "Connected accounts"));
        Kit.Card connected = page.card();
        for (Account each : accounts) {
            boolean gitlab = "GitLab".equals(each.provider);
            Kit.Row row = new Kit.Row(ctx.context).tile(gitlab ? R.drawable.ns_merge : R.drawable.ns_branch, gitlab ? Brand.TILE_LOGS : Brand.TILE_FACTORY)
                .title(each.provider + " " + each.handle).subtitle(each.host + " · scopes " + each.scopes);
            if (each.primary) row.pill("Primary", Status.Tone.BLUE);
            else row.accessory(disabledSmall(ctx, "Make primary"));
            connected.add(row.build());
        }
        connected.add(Kit.addRow(ctx.context, "Add another account", () -> ctx.push(Route.Name.SignIn)));

        page.add(Kit.sectionPreview(ctx.context, "Factory preferences"));
        Kit.Card prefs = page.card();
        prefs.add(new Kit.Row(ctx.context).title("Default provider for new issues").value("GitHub").enabled(false, Copy.AFTER_SIGN_IN).build());
        prefs.add(new Kit.Row(ctx.context).title("Default repository for Assistant reports").value("Applet's own")
            .enabled(false, Copy.AFTER_SIGN_IN).build());
        prefs.add(new Kit.Row(ctx.context).title("Coding agent").value("Claude · per repository").enabled(false, Copy.AFTER_SIGN_IN).build());

        page.add(Kit.sectionPreview(ctx.context, "Notifications"));
        Kit.Card notify = page.card();
        notify.add(Controls.switchRow(ctx.context, R.drawable.ns_eye, Brand.DOT_AMBER, "Review requests",
            "When someone asks you to review a pull request", true, Copy.AFTER_SIGN_IN, null));
        notify.add(Controls.switchRow(ctx.context, R.drawable.ns_x_circle, Brand.DANGER, "Failing checks",
            "hacklet-check or CI fails on your pull requests", true, Copy.AFTER_SIGN_IN, null));
        notify.add(Controls.switchRow(ctx.context, R.drawable.ns_tag, Brand.TILE_ASSISTANT, "New releases of installed applets",
            "For prereleases, see Developer options", false, Copy.AFTER_SIGN_IN, null));

        page.inset(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Privacy.",
            "Factory uses sample accounts. It cannot access your website sign-ins."), 16);

        page.add(Kit.section(ctx.context, "Sign out"));
        Kit.Card out = page.card();
        out.add(Kit.action(ctx.context, "Sign out of " + primary.provider, true, null, () -> signOutPreview(ctx, primary.provider)));
        out.add(Kit.action(ctx.context, "Sign out of Factory", true, null, () -> signOutPreview(ctx, null)));
        page.add(Kit.footer(ctx.context, "This only signs out the sample account. You keep your applets and data."));
        page.add(Kit.previewFooter(ctx.context));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** The real accounts: who is signed in, what to fix, and sign-out. */
    private static View liveAccount(Screen ctx, Kit.Page page, List<hacklet.nirvana.computer.git.Account> live) {
        hacklet.nirvana.computer.git.Account primary = live.get(0);
        String name = primary.name == null || primary.name.isEmpty() ? primary.login : primary.name;
        page.add(Kit.hero(ctx.context, Kit.avatar(ctx.context, ctx.data.accounts().get(0).initials, 72, null, null), 72, name,
            primary.handle() + " · " + primary.provider.label, null));

        for (hacklet.nirvana.computer.git.Account each : live) {
            String provider = each.provider.label;
            if (each.needsSignIn()) {
                page.inset(Status.note(ctx.context, Status.Note.ERROR, "Sign in again.",
                    provider + " no longer accepts your token. It expired or was revoked."), 12);
                page.inset(Controls.primary(ctx.context, "Sign in to " + provider, R.drawable.ns_branch,
                    () -> ctx.push(Route.of(Route.Name.SignIn).filter(provider))), 8);
            } else if (each.expiresSoon()) {
                page.inset(Status.note(ctx.context, Status.Note.WARN, "Token expires soon.",
                    "Your " + provider + " token expires " + expiry(each.expiresAt)
                        + ". Make a new one and sign in again to keep Factory working."), 12);
            }
        }

        page.add(Kit.section(ctx.context, "Connected accounts"));
        Kit.Card connected = page.card();
        for (hacklet.nirvana.computer.git.Account each : live) {
            boolean gitlab = each.provider == GitProvider.GITLAB;
            String detail = each.kindLabel() + (each.scopes.isEmpty() ? "" : " · " + String.join(", ", each.scopes));
            Kit.Row row = new Kit.Row(ctx.context).tile(gitlab ? R.drawable.ns_merge : R.drawable.ns_branch,
                    gitlab ? Brand.TILE_LOGS : Brand.TILE_FACTORY)
                .title(each.provider.label + " " + each.handle()).subtitle(detail);
            if (each.needsSignIn()) row.pill("Sign in again", Status.Tone.RED);
            else if (each.expiresSoon()) row.pill("Expires soon", Status.Tone.AMBER);
            connected.add(row.build());
        }
        for (GitProvider provider : GitProvider.values()) {
            if (Accounts.has(provider)) continue;
            connected.add(Kit.addRow(ctx.context, "Add " + provider.label + " account",
                () -> ctx.push(Route.of(Route.Name.SignIn).filter(provider.label))));
        }

        page.inset(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Privacy.",
            "Your tokens stay on this phone, encrypted, and are sent only to the provider they belong to."), 16);

        page.add(Kit.section(ctx.context, "Sign out"));
        Kit.Card out = page.card();
        for (hacklet.nirvana.computer.git.Account each : live) {
            out.add(Kit.action(ctx.context, "Sign out of " + each.provider.label, true, null, () -> signOut(ctx, each)));
        }
        page.add(Kit.footer(ctx.context, "Signing out forgets the token on this phone. You keep your applets and data."));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** "on 3 Jan" or "today"; "has expired" when it is past. */
    private static String expiry(long at) {
        long left = at - System.currentTimeMillis();
        if (left <= 0) return "now";
        if (left < 24L * 3600_000) return "today";
        return "on " + new java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(new java.util.Date(at));
    }

    /** Forgets one account on this phone, then offers to revoke it on the provider too. */
    private static void signOut(Screen ctx, hacklet.nirvana.computer.git.Account account) {
        String provider = account.provider.label;
        Sheets.confirm(ctx.context, "Sign out of " + provider + "?",
            "Moksha forgets your " + provider + " token. You keep your applets and their data.", "Sign out", true, () -> {
                Accounts.signOut(account.provider);
                ctx.nav.restore(Nav.Tab.YOU);
                ctx.nav.restore(Nav.Tab.FACTORY);
                ctx.refresh();
                LinearLayout content = Kit.vertical(ctx.context);
                int pad = Brand.dp(ctx.context, 16);
                content.setPadding(pad, 0, pad, pad);
                String text = account.source == hacklet.nirvana.computer.git.Account.Source.DEVICE
                    ? "Moksha only forgot it on this phone. To end its access, revoke Moksha under Applications on " + provider + "."
                    : "Moksha only forgot it on this phone. The token still works until you delete it on " + provider + ".";
                content.addView(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Signed out.", text));
                BottomSheetDialog[] sheet = new BottomSheetDialog[1];
                content.addView(Controls.block(ctx.context, Controls.primary(ctx.context, "Revoke on " + provider, R.drawable.ns_external, () -> {
                    sheet[0].dismiss();
                    FactoryScreens.openGitHub(ctx, account.revokeUrl());
                }), 16));
                content.addView(Controls.block(ctx.context, Controls.secondary(ctx.context, "Not now", () -> sheet[0].dismiss()), 8));
                sheet[0] = Sheets.show(ctx.context, "Revoke it on " + provider + " too", content);
            });
    }

    /** Ends the preview account: only the pref changes. */
    private static void signOutPreview(Screen ctx, String provider) {
        Sheets.confirm(ctx.context, provider == null ? "Sign out of Factory?" : "Sign out of " + provider + "?",
            "You keep your applets and their data.", "Sign out", true, () -> {
                ctx.previews.setPreviewSignedIn(false);
                ctx.nav.restore(Nav.Tab.YOU);
                ctx.refresh();
            });
    }

    private static View disabledSmall(Screen ctx, String label) {
        View button = Controls.small(ctx.context, label, () -> {});
        button.setEnabled(false);
        button.setContentDescription(label + ", " + Copy.AFTER_SIGN_IN);
        return button;
    }

    // -----------------------------------------------------------------------------------------
    // SignIn and DeviceCode

    /** GitHub fills these in from the query; the repositories still need choosing on the page. */
    private static final String FINE_GRAINED_URL = "https://github.com/settings/personal-access-tokens/new"
        + "?name=Moksha&description=Moksha%20on%20this%20phone"
        + "&contents=read&issues=read&pull_requests=read&statuses=read&metadata=read";

    /**
     * Sign in with a personal access token: make one on the provider, paste it, and Moksha checks
     * it with the provider before saving it encrypted. With a client ID in the build, "Sign in with
     * a code" comes first. The route's filter picks the provider; without one the page asks.
     */
    public static View signIn(Screen ctx, Route route) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.flowBar(ctx.context, "Cancel", ctx::back, null, null));
        ctx.title("Sign in");
        LinearLayout body = Kit.vertical(ctx.context);
        GitProvider first = route.filter == null ? GitProvider.GITHUB : GitProvider.of(route.filter);
        if (route.filter == null) {
            page.inset(Controls.segmented(ctx.context, new String[] {"GitHub", "GitLab"}, 0, index -> {
                body.removeAllViews();
                tokenSignIn(ctx, body, GitProvider.values()[index]);
            }), 8);
        }
        page.add(body);
        tokenSignIn(ctx, body, first);

        if (ctx.previews.on() && !ctx.data.live()) {
            page.add(Kit.sectionPreview(ctx.context, "Preview"));
            page.card().add(new Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN).title("Try sample account")
                .subtitle("Use sample repositories and issues on this phone").chevron().click(() -> {
                    ctx.previews.setPreviewSignedIn(true);
                    ctx.nav.restore(Nav.Tab.YOU);
                    ctx.refresh();
                }).build());
        }
        page.inset(Controls.text(ctx.context, "Not now", ctx::back), 12);
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** The token steps for one provider, into {@code body}. */
    private static void tokenSignIn(Screen ctx, LinearLayout body, GitProvider provider) {
        LinearLayout head = Kit.vertical(ctx.context);
        head.setPadding(Brand.dp(ctx.context, 20), Brand.dp(ctx.context, 12), Brand.dp(ctx.context, 20), 0);
        head.addView(Brand.heading(ctx.context, "Sign in to " + provider.label, Brand.Style.HEADLINE));
        TextView intro = Brand.text(ctx.context, "A token is a password just for Moksha. You can delete it on " + provider.label + " any time.",
            Brand.Style.BODY, Brand.MUTED);
        intro.setPadding(0, Brand.dp(ctx.context, 8), 0, 0);
        head.addView(intro);
        body.addView(head);

        if (DeviceFlow.available(provider)) {
            body.addView(Controls.primary(ctx.context, "Sign in with a code", R.drawable.ns_key,
                () -> ctx.push(Route.of(Route.Name.DeviceCode).filter(provider.label))), Kit.margins(ctx.context, Brand.CARD_MARGIN, 16, 0));
            body.addView(Kit.section(ctx.context, "Or use a token"));
        } else {
            body.addView(Kit.space(ctx.context, 16));
        }

        LinearLayout steps = Kit.vertical(ctx.context);
        LinearLayout linkButtons = Kit.horizontal(ctx.context);
        linkButtons.addView(Controls.small(ctx.context, "Copy link", () -> Kit.copy(ctx.context, provider.label + " token page", provider.newTokenUrl)));
        LinearLayout.LayoutParams openLayout = new LinearLayout.LayoutParams(-2, -2);
        openLayout.setMarginStart(Brand.dp(ctx.context, 8));
        linkButtons.addView(Controls.small(ctx.context, "Open", () -> FactoryScreens.openGitHub(ctx, provider.newTokenUrl)), openLayout);
        String scopes = android.text.TextUtils.join(", ", provider.scopes);
        String create = "Moksha fills in the name and the " + scopes + " scopes. Scroll down, choose Generate token, then copy it.";
        LinearLayout createActions = Kit.vertical(ctx.context);
        createActions.addView(linkButtons);
        if (provider == GitProvider.GITHUB) {
            TextView fine = Brand.text(ctx.context, "Prefer a fine-grained token? Moksha fills in read access to Contents, Pull requests, "
                + "Issues and Commit statuses. Under Repository access, choose All repositories or the ones you want.", Brand.Style.FOOTER, Brand.MUTED);
            fine.setPadding(0, Brand.dp(ctx.context, 10), 0, 0);
            createActions.addView(fine);
            View fineLink = Controls.text(ctx.context, "Make a fine-grained token", () -> FactoryScreens.openGitHub(ctx, FINE_GRAINED_URL));
            createActions.addView(fineLink, new LinearLayout.LayoutParams(-2, -2));
        }
        steps.addView(step(ctx, 1, "Create a token", create, createActions));
        steps.addView(stepLine(ctx));

        LinearLayout pasteActions = Kit.vertical(ctx.context);
        String[] value = {""};
        com.google.android.material.textfield.TextInputLayout field = Controls.field(ctx.context, provider.label + " token", "", null,
            text -> value[0] = text);
        android.widget.EditText input = field.getEditText();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setTypeface(Brand.manrope(ctx.context, 400));
        hideFromAccessibility(input, provider.label + " token");
        field.setEndIconMode(com.google.android.material.textfield.TextInputLayout.END_ICON_CUSTOM);
        field.setEndIconDrawable(R.drawable.ns_clipboard);
        field.setEndIconTintList(android.content.res.ColorStateList.valueOf(Brand.ACCENT));
        field.setEndIconContentDescription("Paste token from clipboard");
        field.setErrorIconDrawable(null);
        field.setEndIconOnClickListener(v -> {
            String pasted = clipboardText(ctx);
            if (pasted == null) {
                Toast.makeText(ctx.context, "Nothing to paste. Copy the token on " + provider.label + " first.", Toast.LENGTH_SHORT).show();
                return;
            }
            field.setError(null);
            input.setText(pasted);
            input.setSelection(input.length());
        });
        // Coming back from the browser with a token copied fills the field. It never signs in by itself.
        Runnable fromClipboard = () -> {
            if (input.length() > 0) return;
            String copied = clipboardText(ctx);
            if (copied == null || !provider.looksLikeToken(copied)) return;
            input.setText(copied);
            input.setSelection(input.length());
            field.setHelperText("Token pasted from clipboard");
        };
        android.view.ViewTreeObserver.OnWindowFocusChangeListener focus = hasFocus -> { if (hasFocus) fromClipboard.run(); };
        field.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                // The token is on screen: keep it out of screenshots and the recent-apps preview.
                ctx.activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                view.getViewTreeObserver().addOnWindowFocusChangeListener(focus);
                if (view.hasWindowFocus()) view.post(fromClipboard);
            }
            @Override public void onViewDetachedFromWindow(View view) {
                ctx.activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                view.getViewTreeObserver().removeOnWindowFocusChangeListener(focus);
            }
        });
        pasteActions.addView(field, new LinearLayout.LayoutParams(-1, -2));
        com.google.android.material.button.MaterialButton submit = Controls.primary(ctx.context, "Sign in", null);
        submit.setOnClickListener(v -> {
            String token = value[0] == null ? "" : value[0].replaceAll("\\s+", "");
            if (token.isEmpty()) {
                field.setError("Paste your token first.");
                return;
            }
            field.setError(null);
            submit.setEnabled(false);
            submit.setText("Checking with " + provider.label + "…");
            Accounts.signIn(provider, token, result -> {
                submit.setEnabled(true);
                submit.setText("Sign in");
                if (!result.ok()) {
                    field.setError(result.error);
                    return;
                }
                input.setText("");
                clearClipboard(ctx, token);
                signedIn(ctx, result);
            });
        });
        LinearLayout.LayoutParams submitLayout = new LinearLayout.LayoutParams(-1, -2);
        submitLayout.topMargin = Brand.dp(ctx.context, 10);
        pasteActions.addView(submit, submitLayout);
        steps.addView(step(ctx, 2, "Paste it here", null, pasteActions));

        Kit.Card card = new Kit.Card(ctx.context);
        card.padded(steps);
        body.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        body.addView(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Private.",
            "Your token stays on this phone, encrypted, and is sent only to " + provider.label + "."), Kit.margins(ctx.context, Brand.CARD_MARGIN, 12, 0));
    }

    /** The clipboard's text without whitespace, or null when it holds none. */
    private static String clipboardText(Screen ctx) {
        ClipboardManager manager = ctx.context.getSystemService(ClipboardManager.class);
        ClipData clip = manager == null ? null : manager.getPrimaryClip();
        ClipData.Item item = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0);
        CharSequence text = item == null ? null : item.getText();
        String result = text == null ? "" : text.toString().replaceAll("\\s+", "");
        return result.isEmpty() ? null : result;
    }

    /** Clears the clipboard when it still holds the token just saved. */
    private static void clearClipboard(Screen ctx, String token) {
        if (!token.equals(clipboardText(ctx))) return;
        ClipboardManager manager = ctx.context.getSystemService(ClipboardManager.class);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 28) manager.clearPrimaryClip();
        else manager.setPrimaryClip(ClipData.newPlainText("", ""));
    }

    /** A sign-in finished: show Factory, then say who is signed in and anything to fix. */
    private static void signedIn(Screen ctx, Accounts.SignInResult result) {
        ctx.nav.restore(Nav.Tab.YOU);
        ctx.nav.restore(Nav.Tab.FACTORY);
        ctx.refresh();
        String provider = result.account.provider.label;
        String title = "Signed in to " + provider + " as " + result.account.handle();
        if (result.warning == null && result.notice == null) {
            Toast.makeText(ctx.context, title, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout content = Kit.vertical(ctx.context);
        int pad = Brand.dp(ctx.context, 16);
        content.setPadding(pad, 0, pad, pad);
        if (result.warning != null) content.addView(Status.note(ctx.context, Status.Note.WARN, "Check the token.", result.warning));
        if (result.notice != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
            layout.topMargin = Brand.dp(ctx.context, result.warning == null ? 0 : 10);
            content.addView(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Good to know.", result.notice), layout);
        }
        BottomSheetDialog[] sheet = new BottomSheetDialog[1];
        content.addView(Controls.block(ctx.context, Controls.primary(ctx.context, "Done", () -> sheet[0].dismiss()), 16));
        sheet[0] = Sheets.show(ctx.context, title, content);
    }

    public static View deviceCode(Screen ctx, Route route) {
        GitProvider git = GitProvider.of(route.filter);
        if (DeviceFlow.available(git)) return liveDeviceCode(ctx, git);
        boolean gitlab = "GitLab".equals(route.filter);
        String provider = gitlab ? "GitLab" : "GitHub";
        String url = gitlab ? "https://gitlab.com/oauth/device" : "https://github.com/login/device";
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, provider));
        ctx.title(provider);
        if (!ctx.previews.on()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_key, "Use a token instead",
                "This build of Moksha can't sign in to " + provider + " with a code.", "Sign in with a token",
                () -> { ctx.back(); ctx.push(Route.of(Route.Name.SignIn).filter(provider)); }), 24);
            return page.root;
        }
        page.add(Kit.hero(ctx.context, Visuals.sectionTile(ctx.context, gitlab ? R.drawable.ns_merge : R.drawable.ns_code,
            gitlab ? Brand.TILE_LOGS : Brand.TILE_FACTORY, 56), 56, "Sign in with " + provider,
            "Approve Moksha on " + provider + "'s website with a one-time code. You never type your password into Moksha.", null));
        page.inset(Status.note(ctx.context, Status.Note.WARN, "Preview only.",
            "This sample code doesn't work on " + provider + "."), 4);
        page.column.addView(Kit.space(ctx.context, 12));

        String code = ctx.data.deviceCode();
        String shortUrl = url.replace("https://", "");
        LinearLayout steps = Kit.vertical(ctx.context);

        LinearLayout codeActions = Kit.vertical(ctx.context);
        codeActions.addView(Visuals.deviceCode(ctx.context, code), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout codeButtons = Kit.horizontal(ctx.context);
        codeButtons.setPadding(0, Brand.dp(ctx.context, 6), 0, 0);
        codeButtons.addView(Controls.small(ctx.context, "Copy code", () -> Kit.copy(ctx.context, provider + " code", code)));
        codeActions.addView(codeButtons);
        steps.addView(step(ctx, 1, "Copy this code", null, codeActions));

        steps.addView(stepLine(ctx));
        LinearLayout linkButtons = Kit.horizontal(ctx.context);
        linkButtons.addView(Controls.small(ctx.context, "Copy link", () -> Kit.copy(ctx.context, provider + " sign-in link", url)));
        LinearLayout.LayoutParams openLayout = new LinearLayout.LayoutParams(-2, -2);
        openLayout.setMarginStart(Brand.dp(ctx.context, 8));
        linkButtons.addView(Controls.small(ctx.context, "Open", () -> FactoryScreens.openGitHub(ctx, url)), openLayout);
        steps.addView(step(ctx, 2, "Open the " + provider + " sign-in page", Kit.mono(ctx.context, shortUrl), linkButtons));

        steps.addView(stepLine(ctx));
        steps.addView(step(ctx, 3, "Paste the code and authorize Moksha",
            "Moksha notices the approval and finishes signing in. Come back here when you're done.", null));
        page.card().padded(steps);

        long expires = System.currentTimeMillis() + 15 * 60_000L;
        LinearLayout waiting = Kit.spinnerLine(ctx.context, countdown(provider, expires));
        page.add(waiting);
        TextView status = (TextView) waiting.getChildAt(1);
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() {
            @Override public void run() {
                String text = countdown(provider, expires);
                status.setText(text);
                waiting.setContentDescription(text);
                if (status.isAttachedToWindow() && System.currentTimeMillis() < expires) handler.postDelayed(this, 1000);
            }
        };
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { handler.removeCallbacks(tick); handler.post(tick); }
            @Override public void onViewDetachedFromWindow(View view) { handler.removeCallbacks(tick); }
        });

        page.add(Kit.sectionPreview(ctx.context, "Preview"));
        page.card().add(new Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN).title("Try sample account")
            .subtitle("Use sample repositories and issues on this phone").chevron().click(() -> {
                ctx.previews.setPreviewSignedIn(true);
                ctx.nav.restore(Nav.Tab.YOU);
                ctx.refresh();
            }).build());
        page.column.addView(Kit.space(ctx.context, 16));
        page.bottom(Controls.actionBar(ctx.context,
            Controls.primary(ctx.context, "Copy code and open " + provider, R.drawable.ns_external, () -> {
                Kit.copy(ctx.context, provider + " code", code);
                FactoryScreens.openGitHub(ctx, url);
            })));
        return page.root;
    }

    /**
     * Sign in with a code (OAuth device flow): Moksha asks the provider for a code, the user
     * approves it on the provider's website, and the page finishes by itself. The sign-in starts
     * when the page shows and stops when it goes away.
     */
    private static View liveDeviceCode(Screen ctx, GitProvider git) {
        String provider = git.label;
        boolean gitlab = git == GitProvider.GITLAB;
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, provider));
        ctx.title(provider);
        page.add(Kit.hero(ctx.context, Visuals.sectionTile(ctx.context, gitlab ? R.drawable.ns_merge : R.drawable.ns_code,
            gitlab ? Brand.TILE_LOGS : Brand.TILE_FACTORY, 56), 56, "Sign in with " + provider,
            "Approve Moksha on " + provider + "'s website with a one-time code. You never type your password into Moksha.", null));
        page.column.addView(Kit.space(ctx.context, 12));
        LinearLayout body = Kit.vertical(ctx.context);
        page.add(body);
        body.addView(Kit.spinnerLine(ctx.context, "Getting a code from " + provider + "…"));
        page.inset(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Private.",
            "Moksha keeps the sign-in on this phone, encrypted, and sends it only to " + provider + "."), 12);
        page.column.addView(Kit.space(ctx.context, 16));

        String[] code = {null, null};
        com.google.android.material.button.MaterialButton open = Controls.primary(ctx.context, "Copy code and open " + provider,
            R.drawable.ns_external, () -> {
                if (code[0] == null) return;
                Kit.copy(ctx.context, provider + " code", code[0]);
                FactoryScreens.openGitHub(ctx, code[1]);
            });
        open.setEnabled(false);
        page.bottom(Controls.actionBar(ctx.context, open));

        Handler handler = new Handler(Looper.getMainLooper());
        DeviceFlow.Listener listener = new DeviceFlow.Listener() {
            @Override public void code(DeviceFlow.Code given) {
                code[0] = given.userCode;
                code[1] = given.openUrl();
                open.setEnabled(true);
                body.removeAllViews();
                body.addView(codeSteps(ctx, provider, given.userCode, given.openUrl(), given.verificationUri), Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
                LinearLayout waiting = Kit.spinnerLine(ctx.context, countdown(provider, given.expiresAt));
                body.addView(waiting);
                TextView status = (TextView) waiting.getChildAt(1);
                Runnable tick = new Runnable() {
                    @Override public void run() {
                        String text = countdown(provider, given.expiresAt);
                        status.setText(text);
                        waiting.setContentDescription(text);
                        if (status.isAttachedToWindow() && System.currentTimeMillis() < given.expiresAt) handler.postDelayed(this, 1000);
                    }
                };
                handler.post(tick);
            }
            @Override public void done(Accounts.SignInResult result) {
                handler.removeCallbacksAndMessages(null);
                if (result.ok()) {
                    signedIn(ctx, result);
                    return;
                }
                failed(result.error);
            }
            @Override public void failed(String message) {
                handler.removeCallbacksAndMessages(null);
                open.setEnabled(false);
                body.removeAllViews();
                body.addView(Kit.error(ctx.context, message, () -> {
                    body.removeAllViews();
                    body.addView(Kit.spinnerLine(ctx.context, "Getting a code from " + provider + "…"));
                    RunningSignIn.show(git, this);
                }), Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            }
        };
        body.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { RunningSignIn.show(git, listener); }
            @Override public void onViewDetachedFromWindow(View view) {
                RunningSignIn.hide(git, listener);
                handler.removeCallbacksAndMessages(null);
            }
        });
        return page.root;
    }

    /**
     * The device sign-in running for each provider, kept apart from its page. Moksha rebuilds the
     * visible screen whenever the host sends new data, as it does when Moksha comes back from the
     * browser where the user approved the code; the rebuilt page takes the running sign-in over
     * instead of starting another one with a new code. The sign-in stops when no page shows it.
     */
    private static final class RunningSignIn implements DeviceFlow.Listener {
        private static final Map<GitProvider, RunningSignIn> RUNNING = new java.util.EnumMap<>(GitProvider.class);
        /** How long a sign-in waits for a rebuilt page before it stops. */
        private static final long REBUILD_GRACE_MS = 1000;

        private final GitProvider provider;
        private DeviceFlow.Session session;
        private DeviceFlow.Code code;
        private DeviceFlow.Listener page;

        private RunningSignIn(GitProvider provider) { this.provider = provider; }

        /** Shows the provider's running sign-in on {@code page}, or starts one when none runs. */
        static void show(GitProvider provider, DeviceFlow.Listener page) {
            RunningSignIn running = RUNNING.get(provider);
            if (running == null || running.session.cancelled()) {
                running = new RunningSignIn(provider);
                RUNNING.put(provider, running);
                running.page = page;
                running.session = DeviceFlow.begin(provider, running);
                return;
            }
            running.page = page;
            if (running.code != null) page.code(running.code);
        }

        /** {@code page} went away: stop the sign-in unless a rebuilt page shows it again soon. */
        static void hide(GitProvider provider, DeviceFlow.Listener page) {
            RunningSignIn running = RUNNING.get(provider);
            if (running == null || running.page != page) return;
            running.page = null;
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (running.page != null) return;
                running.session.cancel();
                running.finish();
            }, REBUILD_GRACE_MS);
        }

        private void finish() { if (RUNNING.get(provider) == this) RUNNING.remove(provider); }

        @Override public void code(DeviceFlow.Code given) {
            code = given;
            if (page != null) page.code(given);
        }
        @Override public void done(Accounts.SignInResult result) {
            finish();
            if (page != null) page.done(result);
        }
        @Override public void failed(String message) {
            finish();
            if (page != null) page.failed(message);
        }
    }

    /** The three steps of a device sign-in: copy the code, open the page, approve. */
    private static View codeSteps(Screen ctx, String provider, String code, String openUrl, String pageUrl) {
        LinearLayout steps = Kit.vertical(ctx.context);
        LinearLayout codeActions = Kit.vertical(ctx.context);
        codeActions.addView(Visuals.deviceCode(ctx.context, code), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout codeButtons = Kit.horizontal(ctx.context);
        codeButtons.setPadding(0, Brand.dp(ctx.context, 6), 0, 0);
        codeButtons.addView(Controls.small(ctx.context, "Copy code", () -> Kit.copy(ctx.context, provider + " code", code)));
        codeActions.addView(codeButtons);
        steps.addView(step(ctx, 1, "Copy this code", null, codeActions));
        steps.addView(stepLine(ctx));
        LinearLayout linkButtons = Kit.horizontal(ctx.context);
        linkButtons.addView(Controls.small(ctx.context, "Copy link", () -> Kit.copy(ctx.context, provider + " sign-in link", pageUrl)));
        LinearLayout.LayoutParams openLayout = new LinearLayout.LayoutParams(-2, -2);
        openLayout.setMarginStart(Brand.dp(ctx.context, 8));
        linkButtons.addView(Controls.small(ctx.context, "Open", () -> FactoryScreens.openGitHub(ctx, openUrl)), openLayout);
        steps.addView(step(ctx, 2, "Open the " + provider + " sign-in page", Kit.mono(ctx.context, pageUrl.replace("https://", "")), linkButtons));
        steps.addView(stepLine(ctx));
        steps.addView(step(ctx, 3, "Paste the code and authorize Moksha",
            "Moksha notices the approval and finishes signing in. Come back here when you're done.", null));
        Kit.Card card = new Kit.Card(ctx.context);
        card.padded(steps);
        return card;
    }

    /** One numbered step: a number circle, a title, an optional detail line and optional actions under it. */
    private static LinearLayout step(Screen ctx, int number, String title, CharSequence detail, View actions) {
        LinearLayout row = Kit.horizontal(ctx.context);
        row.setGravity(Gravity.TOP);
        TextView circle = Brand.text(ctx.context, String.valueOf(number), Brand.Style.LABEL, Brand.ON_ACCENT);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(Brand.oval(Brand.ACCENT));
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams circleLayout = new LinearLayout.LayoutParams(Brand.dp(ctx.context, 24), Brand.dp(ctx.context, 24));
        circleLayout.setMarginEnd(Brand.dp(ctx.context, 12));
        row.addView(circle, circleLayout);
        LinearLayout body = Kit.vertical(ctx.context);
        TextView heading = Brand.text(ctx.context, title, Brand.Style.BODY_STRONG, Brand.INK);
        heading.setContentDescription("Step " + number + ", " + title);
        heading.setPadding(0, Brand.dp(ctx.context, 2), 0, 0);
        body.addView(heading);
        if (detail != null) {
            TextView text = Brand.text(ctx.context, detail, Brand.Style.FOOTER, Brand.MUTED);
            text.setPadding(0, Brand.dp(ctx.context, 4), 0, 0);
            body.addView(text);
        }
        if (actions != null) {
            LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(-1, -2);
            actionLayout.topMargin = Brand.dp(ctx.context, 10);
            body.addView(actions, actionLayout);
        }
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private static View stepLine(Screen ctx) {
        View line = new View(ctx.context);
        line.setBackgroundColor(Brand.LINE);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, Brand.hairline(ctx.context));
        layout.topMargin = Brand.dp(ctx.context, 16);
        layout.bottomMargin = Brand.dp(ctx.context, 16);
        layout.setMarginStart(Brand.dp(ctx.context, 36));
        line.setLayoutParams(layout);
        return line;
    }

    private static String countdown(String provider, long expires) {
        long left = Math.max(0, expires - System.currentTimeMillis()) / 1000;
        if (left == 0) return "The code expired. Go back and start again.";
        return String.format(Locale.US, "Waiting for %s · code expires in %d:%02d", provider, left / 60, left % 60);
    }

    // -----------------------------------------------------------------------------------------
    // Runtime

    public static View runtime(Screen ctx, Route route) {
        ctx.title("Runtime");
        RuntimeInfo info = ctx.data.runtimeInfo();
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Runtime",
            "Check which software runs your applets and websites."));
        boolean healthy = ctx.data.healthy();
        page.card().add(new Kit.Row(ctx.context).icon(R.drawable.ns_wheel, Brand.ACCENT)
            .title("Moksha " + (info.versionName == null ? "" : info.versionName)).subtitle(info.packageName).subtitleMono()
            .pill(healthy ? "Healthy" : "Needs attention", healthy ? Status.Tone.GREEN : Status.Tone.AMBER).build());

        page.add(Kit.section(ctx.context, "Build"));
        Kit.Card build = page.card();
        build.add(Kit.keyValue(ctx.context, "Version", info.versionName, false));
        build.add(Kit.keyValue(ctx.context, "Build type", buildType(info), false));
        build.add(Kit.keyValue(ctx.context, "Package", info.packageName, true));

        page.add(Kit.section(ctx.context, "Engines"));
        Kit.Card engines = page.card();
        engines.add(new Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_UPDATES)
            .title("Android System WebView" + (info.webViewVersion == null ? "" : " " + major(info.webViewVersion)))
            .subtitle(info.webViewVersion == null ? "Not found on this phone" : "Default for applet screens and websites · " + info.webViewVersion)
            .subtitleLines(2).build());
        List<String> gecko = new ArrayList<>();
        for (Applet applet : ctx.data.applets()) if (GECKO.equals(ctx.actions.engine(applet.id))) gecko.add(applet.name);
        Kit.Row geckoRow = new Kit.Row(ctx.context).tile(R.drawable.ns_compass, Brand.TILE_LOGS)
            .title("GeckoView " + major(info.geckoVersion))
            .subtitle(gecko.isEmpty() ? "Included · not in use" : "Included · used by " + Copy.and(gecko)).subtitleLines(2);
        if (!gecko.isEmpty()) geckoRow.pill(Copy.count(gecko.size(), "applet", "applets"), Status.Tone.GRAY);
        engines.add(geckoRow.build());

        List<String> live = ctx.data.liveApplets();
        if (!live.isEmpty()) {
            page.add(Kit.section(ctx.context, "Open now"));
            Kit.Card open = page.card();
            for (String id : live) {
                Applet applet = ctx.data.applet(id);
                if (applet == null) continue;
                open.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32).title(applet.name).chevron()
                    .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(applet.id))).build());
            }
        }

        page.add(Kit.section(ctx.context, "Updates"));
        Kit.Card updates = page.card();
        updates.add(new Kit.Row(ctx.context).icon(R.drawable.ns_refresh, Brand.ACCENT).title("Check applets for updates").titleColor(Brand.ACCENT)
            .subtitle(Copy.lastChecked(ctx.data.updatesCheckedAt())).click(() -> ctx.actions.checkUpdates(null, true)).build());
        updates.add(new Kit.Row(ctx.context).icon(R.drawable.ns_external, Brand.ACCENT).title("Moksha releases").titleColor(Brand.ACCENT)
            .subtitle("nirvanacp/runtime on GitHub").click(() -> FactoryScreens.openGitHub(ctx, RUNTIME_REPO + "/releases")).build());
        page.add(Kit.footer(ctx.context, "Moksha checks each applet's repository. To update Moksha itself, go back to where you installed it."));

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Running now"));
            Kit.Card running = page.card();
            running.add(Kit.keyValueCompact(ctx.context, "Servelet instances", info.serveletInstances + " of " + info.serveletInstancesMax, false));
            running.add(Kit.keyValueCompact(ctx.context, "Queued requests", info.queuedRequests + " of " + info.queueMax, false));
            page.add(Kit.sectionPreview(ctx.context, "Compatibility"));
            Kit.Card compat = page.card();
            compat.add(Kit.keyValueCompact(ctx.context, "Manifest schema", info.manifestSchema, false));
            compat.add(Kit.keyValueCompact(ctx.context, "Bundle format", info.bundleFormat, false));
            compat.add(Kit.keyValueCompact(ctx.context, "Document protocol", info.documentProtocol, false));
            compat.add(Kit.keyValueCompact(ctx.context, "Hacklet SDK", info.sdkVersion, true));
            compat.add(Kit.keyValueCompact(ctx.context, "Servelet ABI", info.serveletAbi, false));
            page.add(Kit.sectionPreview(ctx.context, "Limits"));
            Kit.Card limits = page.card();
            for (String[] limit : info.limits) limits.add(Kit.keyValueCompact(ctx.context, limit[0], limit[1], false));
            page.add(Kit.sectionPreview(ctx.context, "Background"));
            Kit.Card background = page.card();
            background.add(new Kit.Row(ctx.context).title("Keep applets in memory").value("30 seconds").enabled(false, Copy.COMING_LATER).build());
            background.add(Controls.switchRow(ctx.context, R.drawable.ns_clock, Brand.TILE_RUNTIME, "Restore last screen after restart", null,
                true, Copy.COMING_LATER, null));
            background.add(new Kit.Row(ctx.context).title("Servelet instances kept").value("3").enabled(false, Copy.COMING_LATER).build());
            page.add(Kit.sectionPreview(ctx.context, "Security"));
            Kit.Card security = page.card();
            security.add(Controls.switchRow(ctx.context, R.drawable.ns_lock, Brand.TILE_SITES, "Verified builds only",
                "Check that each release came from the stated source", true, Copy.COMING_LATER, null));
            security.add(Controls.switchRow(ctx.context, R.drawable.ns_shield, Brand.TILE_SITES, "Separate website sign-in for third-party applets",
                "Keep website cookies separate for applets from other publishers", true, Copy.COMING_LATER, null));
            page.add(Kit.previewFooter(ctx.context));
        }
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    static String buildType(RuntimeInfo info) {
        if ("developer".equals(info.buildType)) return "Developer";
        if ("debug".equals(info.buildType)) return "Debug";
        return "Release";
    }

    private static String major(String version) {
        if (version == null) return "";
        int dot = version.indexOf('.');
        return dot > 0 ? version.substring(0, dot) : version;
    }

    // -----------------------------------------------------------------------------------------
    // Permissions (Sites & permissions), ported from ui/Settings.sitesPage

    /** One sign-in profile and the sites its applets use, each with the names of the applets that use it. */
    private static final class Group {
        /** Null for the shared sign-in of the only engine in use. */
        String title;
        final SiteData site;
        final Map<String, List<String>> origins = new LinkedHashMap<>();

        Group(String title, SiteData site) { this.title = title; this.site = site; }
    }

    /**
     * The shared sign-in of each engine first, then each applet that keeps a separate one. An
     * applet on GeckoView also shows under WebView's shared sign-in where it is still signed in
     * there. GeckoView's group exists only when an applet runs on GeckoView, so drawing the page
     * never starts GeckoView. {@code only} limits it to one applet.
     */
    private static List<Group> groups(Screen ctx, String only) {
        Group shared = new Group(null, ctx.actions.sites());
        Group geckoShared = null;
        List<Group> result = new ArrayList<>(List.of(shared));
        for (Applet applet : ctx.data.applets()) {
            if (only != null && !only.equals(applet.id)) continue;
            Group group = shared;
            if (ctx.actions.separateSignIn(applet.id)) {
                group = new Group(applet.name + "'s separate sign-in", ctx.actions.sitesFor(applet.id));
                result.add(group);
            } else if (GECKO.equals(ctx.actions.engine(applet.id))) {
                if (geckoShared == null) {
                    geckoShared = new Group(null, ctx.actions.sitesFor(applet.id));
                    result.add(1, geckoShared);
                }
                group = geckoShared;
                for (String origin : applet.origins) if (shared.site.hasCookies(origin)) add(shared, origin, applet.name);
            }
            for (String origin : applet.origins) add(group, origin, applet.name);
        }
        if (geckoShared != null && geckoShared.origins.isEmpty()) result.remove(geckoShared);
        if (shared.origins.isEmpty() && result.size() > 1) result.remove(shared);
        if (geckoShared != null && result.contains(geckoShared)) {
            if (result.contains(shared)) shared.title = "Shared sign-in in Android WebView";
            geckoShared.title = result.contains(shared) ? "Shared sign-in in GeckoView" : null;
        }
        return result;
    }

    private static void add(Group group, String origin, String name) {
        List<String> names = group.origins.computeIfAbsent(origin, key -> new ArrayList<>());
        if (!names.contains(name)) names.add(name);
    }

    public static View permissions(Screen ctx, Route route) {
        Applet only = route.appletId == null ? null : ctx.data.applet(route.appletId);
        ctx.title("Sites & permissions");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Sites & permissions",
            (only == null ? "" : "Showing " + only.name + "'s websites. ")
                + "Signing out clears cookies and site data on this phone. It signs out every applet that shares that sign-in."));

        boolean notificationsFirst = "notifications".equals(route.filter);
        if (notificationsFirst) notifications(ctx, page, only);

        List<Group> groups = groups(ctx, only == null ? null : only.id);
        if (groups.get(0).origins.isEmpty()) {
            page.add(Kit.section(ctx.context, "By site"));
            page.card().add(new Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES)
                .title(only == null ? "No applet uses a website yet" : only.name + " doesn't use a website").build());
        }
        List<Group> signed = new ArrayList<>();
        for (Group group : groups) {
            if (group.origins.isEmpty()) continue;
            page.add(Kit.section(ctx.context, group.title != null ? group.title : groups.size() > 1 ? "Shared sign-in" : "By site"));
            Kit.Card card = page.card();
            boolean holding = false;
            // GeckoView can't say whether a site is signed in, so each of its sites offers sign-out.
            boolean known = group.site.readsCookies();
            for (Map.Entry<String, List<String>> site : group.origins.entrySet()) {
                String origin = site.getKey();
                boolean signedIn = known && group.site.hasCookies(origin);
                boolean mayHold = signedIn || !known;
                holding |= mayHold;
                String granted = group.site.grants().describe(origin);
                Kit.Row row = new Kit.Row(ctx.context)
                    .leading(Visuals.letterTile(ctx.context, letter(Copy.host(origin)), Brand.TILE_SITES, 32), 32)
                    .title(Copy.host(origin)).subtitle("Used by " + Copy.and(site.getValue()) + (granted == null ? "" : " · " + granted)).subtitleLines(3);
                if (known) row.pill(signedIn ? "Signed in" : "Signed out", signedIn ? Status.Tone.GREEN : Status.Tone.GRAY);
                if (mayHold) row.chevron().click(() -> signOut(ctx, List.of(group), List.of(origin), false));
                else if (granted != null) row.chevron().click(() -> resetPermissions(ctx, group.site, origin, granted));
                card.add(row.build());
            }
            if (holding) signed.add(group);
        }
        byPermission(ctx, page, groups);
        if (!signed.isEmpty()) {
            List<String> origins = new ArrayList<>();
            List<String> users = new ArrayList<>();
            for (Group group : signed) {
                for (Map.Entry<String, List<String>> site : group.origins.entrySet()) {
                    if (!origins.contains(site.getKey())) origins.add(site.getKey());
                    for (String name : site.getValue()) if (!users.contains(name)) users.add(name);
                }
            }
            page.column.addView(Kit.space(ctx.context, 20));
            page.card().add(Kit.action(ctx.context, only == null ? "Sign out of all sites" : "Sign out of " + only.name + "'s sites",
                true, null, () -> signOut(ctx, signed, origins, true)));
            page.add(Kit.footer(ctx.context, "Affects " + Copy.and(users) + ". You keep your applet data but will need to sign in again."));
        }
        if (!notificationsFirst) notifications(ctx, page, only);
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** The applets whose websites were allowed camera, microphone or location, from the recorded answers. */
    private static void byPermission(Screen ctx, Kit.Page page, List<Group> groups) {
        String[] permissions = { SiteGrants.CAMERA, SiteGrants.MICROPHONE, SiteGrants.LOCATION };
        String[] titles = { "Camera", "Microphone", "Location" };
        int[] icons = { R.drawable.ns_camera, R.drawable.ns_mic, R.drawable.ns_location };
        boolean any = false;
        for (Group group : groups) any |= !group.origins.isEmpty();
        if (!any) return;
        page.add(Kit.section(ctx.context, "By permission"));
        Kit.Card card = page.card();
        for (int i = 0; i < permissions.length; i++) {
            List<String> names = new ArrayList<>();
            for (Group group : groups) {
                for (Map.Entry<String, List<String>> site : group.origins.entrySet()) {
                    if (!Boolean.TRUE.equals(group.site.grants().get(site.getKey(), permissions[i]))) continue;
                    for (String name : site.getValue()) if (!names.contains(name)) names.add(name);
                }
            }
            card.add(new Kit.Row(ctx.context).tile(icons[i], Brand.TILE_RUNTIME).title(titles[i])
                .subtitle(names.isEmpty() ? null : Copy.and(names))
                .value(names.isEmpty() ? "None" : Copy.count(names.size(), "applet", "applets")).build());
        }
        page.add(Kit.footer(ctx.context, "Websites ask before using your camera, microphone or location."));
    }

    private static String letter(String host) {
        String name = host.startsWith("www.") ? host.substring(4) : host;
        return name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    /** Per-applet notification switches (PRM-3): off until the user turns them on; Android may refuse. */
    private static void notifications(Screen ctx, Kit.Page page, Applet only) {
        List<Applet> applets = new ArrayList<>();
        for (Applet applet : ctx.data.applets()) {
            if (only != null && !only.id.equals(applet.id)) continue;
            if (applet.notificationsDeclared) applets.add(applet);
        }
        page.add(Kit.section(ctx.context, "Notifications"));
        if (applets.isEmpty()) {
            page.card().add(new Kit.Row(ctx.context).tile(R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS)
                .title(only == null ? "No applet sends notifications" : only.name + " doesn't send notifications").build());
            return;
        }
        Kit.Card card = page.card();
        for (Applet applet : applets) {
            card.add(Controls.switchRow(ctx.context, R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS, applet.name, "Off until you turn it on",
                ctx.actions.notificationsOn(applet.id), null, on -> {
                    if (on == ctx.actions.notificationsOn(applet.id)) return;
                    ctx.actions.setNotificationsOn(applet.id, on, result -> { if (result != on) ctx.refresh(); });
                }));
        }
        page.add(Kit.footer(ctx.context, "Android may ask for permission when you turn on notifications."));
    }

    /** Signs out of {@code origins} in one group, or clears every site of each group when {@code all}. */
    private static void signOut(Screen ctx, List<Group> groups, List<String> origins, boolean all) {
        List<String> users = new ArrayList<>();
        for (Group group : groups) {
            for (String origin : origins) for (String name : group.origins.getOrDefault(origin, List.of())) if (!users.contains(name)) users.add(name);
        }
        SiteData site = groups.get(0).site;
        String title = origins.size() == 1 ? "Sign out of " + Copy.host(origins.get(0)) + "?" : "Sign out of " + origins.size() + " sites?";
        LinearLayout content = Kit.vertical(ctx.context);
        content.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), Brand.dp(ctx.context, 8));
        content.addView(Brand.text(ctx.context, "Moksha will clear cookies and site data for these websites. "
            + Copy.and(users) + " will ask you to sign in again. You keep your applet data.", Brand.Style.BODY, Brand.MUTED));
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        Runnable dismiss = () -> { if (dialog[0] != null) dialog[0].dismiss(); };
        content.addView(Controls.block(ctx.context, Controls.danger(ctx.context, "Sign out", () -> {
            dismiss.run();
            // GeckoView answers later, maybe off the main thread.
            Runnable done = () -> ctx.activity.runOnUiThread(() -> {
                ctx.actions.websiteDataRemoved();
                ctx.refresh();
            });
            if (all) {
                // Every group clears on its own; the page refreshes once the last one is done.
                int[] left = { groups.size() };
                for (Group group : groups) group.site.clearAll(() -> { if (--left[0] == 0) done.run(); });
            } else site.signOut(origins, ctx.actions.visitedUrls(), done);
        }), 18));
        if (!all && site.grants().describe(origins.get(0)) != null) {
            content.addView(Controls.block(ctx.context, Controls.secondary(ctx.context, "Reset permissions", () -> {
                dismiss.run();
                site.grants().clear(origins.get(0));
                ctx.refresh();
            }), 8));
        }
        content.addView(Controls.block(ctx.context, Controls.text(ctx.context, "Cancel", dismiss), 6));
        dialog[0] = Sheets.show(ctx.context, title, content);
    }

    /** A signed-out site that still has permission answers: forgetting them makes it ask again. */
    private static void resetPermissions(Screen ctx, SiteData site, String origin, String granted) {
        Sheets.confirm(ctx.context, "Reset permissions for " + Copy.host(origin) + "?",
            granted + ". The website will ask again the next time it needs them.", "Reset permissions", false, () -> {
                site.grants().clear(origin);
                ctx.refresh();
            });
    }

    // -----------------------------------------------------------------------------------------
    // HomeDrawer

    public static View homeDrawer(Screen ctx, Route route) {
        ctx.title("Home screen & drawer");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Home screen & drawer",
            "Tap an applet to add a shortcut that opens it directly from your home screen."));
        List<Applet> applets = ctx.data.applets();
        page.add(Kit.section(ctx.context, "Applets"));
        Kit.Card card = page.card();
        if (applets.isEmpty()) {
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_grid, Brand.TILE_APPLETS).title("No applets installed").build());
        }
        for (Applet applet : applets) {
            boolean drawer = ctx.actions.inAppDrawer(applet.id);
            Kit.Row row = new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 36).title(applet.name)
                .subtitle(drawer ? "Has its own app drawer icon" : "Add a home-screen shortcut").chevron()
                .click(() -> AppletSheets.homeDrawer(ctx, applet));
            if (drawer) row.pill("Drawer", Status.Tone.GREEN);
            card.add(row.build());
        }
        page.add(Kit.footer(ctx.context, "Only applets that come with Moksha appear in the app drawer."));

        page.add(Kit.section(ctx.context, "Pinned to home screen"));
        Kit.Card pinned = page.card();
        boolean anyPinned = false;
        for (Applet applet : applets) {
            if (!ctx.actions.pinnedToHome(applet.id)) continue;
            anyPinned = true;
            pinned.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 36).title(applet.name)
                .subtitle("Shortcut on the Android home screen").build());
        }
        if (!anyPinned) pinned.add(new Kit.Row(ctx.context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS).title("No shortcuts yet")
            .subtitle("Tap an applet above to add one").build());
        page.add(Kit.footer(ctx.context, "Android asks before adding a shortcut. Removing it leaves the applet installed."));
        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Behaviour"));
            Kit.Card behaviour = page.card();
            behaviour.add(Controls.switchRow(ctx.context, R.drawable.ns_play, Brand.TILE_APPLETS, "Reopen the last applet",
                "Skip the applet list when you start Moksha", false, Copy.COMING_LATER, null));
            behaviour.add(Controls.switchRow(ctx.context, R.drawable.ns_bell, Brand.TILE_UPDATES, "Show update badges on icons",
                "A dot on applets with a new version", true, Copy.COMING_LATER, null));
            behaviour.add(Controls.switchRow(ctx.context, R.drawable.ns_branch, Brand.TILE_ASSISTANT, "Group dev builds separately",
                "Dev builds appear in their own group", true, Copy.COMING_LATER, null));
            page.add(Kit.previewFooter(ctx.context));
        }
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // DeveloperOptions

    public static View developerOptions(Screen ctx, Route route) {
        ctx.title("Developer options");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Developer options", "Tools for building and testing applets."));
        if (!ctx.previews.developerOptions()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_lock, "Developer options are off",
                "Tap Build " + UNLOCK_TAPS + " times in About to turn them on.", "Open About", () -> ctx.push(Route.Name.About)), 16);
            return page.root;
        }

        page.add(Kit.section(ctx.context, "Feature previews"));
        page.card().add(Controls.switchRow(ctx.context, R.drawable.ns_sparkle, Brand.TILE_ASSISTANT, "Show feature previews",
            "Show unfinished features with sample data and a Preview label", ctx.previews.on(), null, on -> {
                ctx.previews.set(on);
                ctx.refresh();
            }));
        page.add(Kit.footer(ctx.context, (ctx.previews.debuggable() ? "On by default in debug and developer builds." : "Off by default in release builds.")
            + " Preview accounts use sample data."));

        page.add(Kit.section(ctx.context, "Dev builds"));
        Kit.Card dev = page.card();
        int count = 0;
        for (Applet applet : ctx.data.applets()) {
            if (!applet.dev()) continue;
            count++;
            String revision = applet.bundleSha256 == null ? "revision unknown" : "revision " + Copy.shortHash(applet.bundleSha256);
            String when = Copy.ago(applet.installedAt);
            dev.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32).title(applet.name)
                .subtitle(revision + (when == null ? "" : " · " + when)).subtitleMono().chevron()
                .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(applet.id))).build());
        }
        if (count == 0) dev.add(new Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER).title("No development builds installed")
            .subtitle("Use the command below on your computer").build());
        page.add(Kit.footer(ctx.context, "Only Moksha Dev (hacklet.nirvana.computer.dev) accepts development installs."));

        page.add(Kit.section(ctx.context, "Connection"));
        LinearLayout connection = Kit.vertical(ctx.context);
        connection.addView(Brand.text(ctx.context, "Install a dev build from your computer", Brand.Style.BODY, Brand.INK));
        LinearLayout.LayoutParams block = new LinearLayout.LayoutParams(-1, -2);
        block.topMargin = Brand.dp(ctx.context, 10);
        connection.addView(Visuals.codeBlock(ctx.context, "npx hacklet applet dev install . --device <serial> --application hacklet.nirvana.computer.dev",
            "Command"), block);
        page.card().padded(connection);
        page.add(Kit.footer(ctx.context, "Turn on USB debugging. Run adb devices to find the serial number, then run this command in the applet folder."));

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Tools"));
            Kit.Card tools = page.card();
            tools.add(new Kit.Row(ctx.context).tile(R.drawable.ns_key, Brand.TILE_SITES).title("Import sign-in cookies from desktop Chrome")
                .subtitle("hacklet applet dev cookies").subtitleMono().enabled(false, Copy.COMING_LATER).build());
            tools.add(new Kit.Row(ctx.context).tile(R.drawable.ns_file, Brand.TILE_LOGS).title("Last install receipt")
                .subtitle("hn-bookmarks · 3f9c2e1 · 2 min ago").subtitleMono().enabled(false, Copy.COMING_LATER).build());
            tools.add(Controls.switchRow(ctx.context, R.drawable.ns_tag, Brand.TILE_ASSISTANT, "Show prereleases",
                "Offer beta builds of installed applets", false, Copy.COMING_LATER, null));
            tools.add(Controls.switchRow(ctx.context, R.drawable.ns_branch, Brand.TILE_FACTORY, "Branch and PR channels",
                "Install an applet from a branch or pull request", false, Copy.COMING_LATER, null));
            tools.add(Controls.switchRow(ctx.context, R.drawable.ns_braces, Brand.TILE_RUNTIME, "Show ids inline",
                "Applet and servelet ids next to their names", false, Copy.COMING_LATER, null));
            page.add(Kit.previewFooter(ctx.context));
        }

        page.column.addView(Kit.space(ctx.context, 20));
        page.card().add(Kit.action(ctx.context, "Reset developer options", true, null, () ->
            Sheets.confirm(ctx.context, "Reset developer options?", ctx.previews.debuggable()
                    ? "Previews return to their default setting. Development builds stay installed."
                    : "This turns off previews and hides Developer options. Development builds stay installed.",
                "Reset", true, () -> {
                    ctx.prefs.edit().remove(Previews.KEY_PREVIEWS).remove(Previews.KEY_DEV_OPTIONS).apply();
                    if (!ctx.previews.developerOptions()) ctx.nav.restore(Nav.Tab.YOU);
                    ctx.refresh();
                })));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // About

    public static View about(Screen ctx, Route route) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "About"));
        ctx.title("About");
        RuntimeInfo info = ctx.data.runtimeInfo();
        String version = info.versionName == null ? "" : info.versionName;
        page.add(Kit.hero(ctx.context, Brand.icon(ctx.context, R.drawable.ns_wheel, Brand.ACCENT), 72, "Moksha",
            "Version " + version + " · " + buildType(info), null));
        TextView intro = Brand.text(ctx.context, "Moksha runs applets that let you change how you use websites on your phone.", Brand.Style.BODY, Brand.MUTED);
        intro.setGravity(Gravity.CENTER);
        page.inset(intro, 4);

        page.add(Kit.section(ctx.context, "This build"));
        Kit.Card build = page.card();
        int[] taps = {0};
        build.add(new Kit.Row(ctx.context).title("Build").value(buildType(info) + " · " + version).click(() -> buildTapped(ctx, taps)).build());
        build.add(Kit.keyValue(ctx.context, "Package", info.packageName, true));
        build.add(Kit.keyValue(ctx.context, "Android System WebView", info.webViewVersion == null ? "Not found" : info.webViewVersion, false));
        build.add(Kit.keyValue(ctx.context, "GeckoView", info.geckoVersion, false));
        build.add(new Kit.Row(ctx.context).icon(R.drawable.ns_external, Brand.ACCENT).title("Source code").titleColor(Brand.ACCENT)
            .subtitle("github.com/nirvanacp/runtime").click(() -> FactoryScreens.openGitHub(ctx, RUNTIME_REPO)).build());
        build.add(new Kit.Row(ctx.context).icon(R.drawable.ns_tag, Brand.ACCENT).title("Release notes").titleColor(Brand.ACCENT)
            .subtitle("nirvanacp/runtime releases").click(() -> FactoryScreens.openGitHub(ctx, RUNTIME_REPO + "/releases")).build());

        page.add(Kit.section(ctx.context, "Privacy and licences"));
        Kit.Card legal = page.card();
        legal.add(Kit.nav(ctx.context, R.drawable.ns_lock, Brand.TILE_SITES, "Privacy", null, () -> textSheet(ctx, "Privacy",
            "Moksha stores your settings and website sign-ins on this phone. You don't need a Moksha account.\n\n"
                + "Applets can read data on websites you allow and send it to connected services. Check each applet's access before installing it.\n\n"
                + "Moksha contacts GitHub to list branches and tags, download applets and check for updates. You can review reports on GitHub before submitting them.")));
        legal.add(Kit.nav(ctx.context, R.drawable.ns_file, Brand.TILE_ABOUT, "Open-source licences", null, () -> textSheet(ctx, "Open-source licences",
            "Moksha uses Eclipse JGit (EDL 1.0), AndroidX, Material Components for Android and Android System WebView (Apache License 2.0), GeckoView (Mozilla Public License 2.0), "
                + "and Rust crates under the MIT and Apache 2.0 licences.")));

        List<Applet> bundled = new ArrayList<>();
        for (Applet applet : ctx.data.applets()) if (applet.bundled()) bundled.add(applet);
        if (!bundled.isEmpty()) {
            page.add(Kit.section(ctx.context, "Bundled applets"));
            Kit.Card card = page.card();
            for (Applet applet : bundled) {
                card.add(new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32).title(applet.name)
                    .subtitle("Comes with Moksha" + (applet.version == null ? "" : " · " + applet.version)).chevron()
                    .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(applet.id))).build());
            }
        }

        page.add(Kit.section(ctx.context, "Help"));
        page.card().add(Kit.nav(ctx.context, R.drawable.ns_chat, Brand.TILE_ASSISTANT, "Send feedback", null, () -> sendFeedback(ctx)));
        page.add(Kit.footer(ctx.context, "Review your feedback in Assistant before sharing it."));
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }

    /** Seven taps on Build unlock Developer options in a release build (pref {@code settings:devOptions}). */
    private static void buildTapped(Screen ctx, int[] taps) {
        taps[0]++;
        if (ctx.previews.developerOptions()) {
            if (taps[0] >= 2) Toast.makeText(ctx.context, "Developer options are already on", Toast.LENGTH_SHORT).show();
            return;
        }
        int left = UNLOCK_TAPS - taps[0];
        if (left <= 0) {
            ctx.previews.unlockDeveloperOptions();
            Toast.makeText(ctx.context, "Developer options are on", Toast.LENGTH_SHORT).show();
            ctx.refresh();
        } else if (left <= 4) {
            Toast.makeText(ctx.context, left == 1 ? "1 more tap to turn on developer options" : left + " more taps to turn on developer options",
                Toast.LENGTH_SHORT).show();
        }
    }

    private static void textSheet(Screen ctx, String title, String text) {
        TextView body = Brand.text(ctx.context, text, Brand.Style.BODY, Brand.INK);
        body.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), Brand.dp(ctx.context, 24));
        body.setTextIsSelectable(true);
        Sheets.show(ctx.context, title, body);
    }

    /**
     * Keeps a token out of accessibility. TextInputLayout's delegate copies the raw text into the node,
     * past the password mask, so screen readers and UI automation would read the token. This delegate
     * replaces it: the node and its events say only whether a token is entered.
     */
    private static void hideFromAccessibility(android.widget.EditText input, String label) {
        input.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setPassword(true);
                info.setText(input.length() == 0 ? null : "Token entered");
                info.setContentDescription(null);
                info.setHintText(label);
                info.setTextSelection(-1, -1);
            }
            @Override public void onInitializeAccessibilityEvent(View host, android.view.accessibility.AccessibilityEvent event) {
                super.onInitializeAccessibilityEvent(host, event);
                event.setPassword(true);
                event.setBeforeText(null);
            }
            @Override public void onPopulateAccessibilityEvent(View host, android.view.accessibility.AccessibilityEvent event) {
                event.getText().clear();
                event.getText().add(input.length() == 0 ? label : "Token entered");
            }
            @Override public void sendAccessibilityEventUnchecked(View host, android.view.accessibility.AccessibilityEvent event) {
                event.setPassword(true);
                event.setBeforeText(null);
                event.getText().clear();
                event.getText().add(input.length() == 0 ? label : "Token entered");
                super.sendAccessibilityEventUnchecked(host, event);
            }
        });
    }
}
