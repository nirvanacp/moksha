package hacklet.nirvana.computer.settings.screens;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.GitRemote;
import hacklet.nirvana.computer.git.Accounts;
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
import hacklet.nirvana.computer.settings.data.DemoData;
import hacklet.nirvana.computer.settings.data.Models.Account;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.CheckRun;
import hacklet.nirvana.computer.settings.data.Models.CheckStatus;
import hacklet.nirvana.computer.settings.data.Models.Comment;
import hacklet.nirvana.computer.settings.data.Models.FactoryItem;
import hacklet.nirvana.computer.settings.data.Models.Issue;
import hacklet.nirvana.computer.settings.data.Models.LiveProblem;
import hacklet.nirvana.computer.settings.data.Models.Pull;
import hacklet.nirvana.computer.settings.data.Models.Release;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Factory tab, plan 7.4. Wired: the repositories of installed applets and added ones, Add
 * repository, live Git branches and tags, and Open on GitHub. With a real Git account
 * ({@code Data.live()}) repositories, pull requests, issues, releases and checks are read from
 * GitHub or GitLab. Without one the rest is sample data from {@link DemoData}, shown only with
 * previews on. Every write (try, comment, approve, merge) stays on the provider's website for now.
 */
public final class FactoryScreens {
    private FactoryScreens() {}

    private static int[] letterColors() {
        return new int[] {Brand.TILE_LOGS, Brand.TILE_FACTORY, Brand.TILE_ASSISTANT, Brand.TILE_UPDATES, Brand.TILE_RUNTIME};
    }

    // -----------------------------------------------------------------------------------------
    // Shared pieces

    /** Opens a GitHub page in the browser (ACTION_VIEW). */
    static void openGitHub(Screen ctx, String url) {
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            ctx.activity.startActivity(view);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx.context, "No app can open " + url, Toast.LENGTH_SHORT).show();
        }
    }

    private static View githubButton(Screen ctx, String url) {
        return openButton(ctx, url, "GitHub");
    }

    private static View openButton(Screen ctx, String url, String provider) {
        return Kit.iconButton(ctx.context, R.drawable.ns_external, "Open on " + provider, 0, () -> openGitHub(ctx, url));
    }

    /** "GitLab" for a gitlab.com address, else "GitHub". */
    private static String providerOf(String url) {
        GitProvider provider = url == null ? null : GitProvider.forHost(Uri.parse(url).getHost());
        return provider == null ? "GitHub" : provider.label;
    }

    /** The repository's provider: from Factory's list, else GitHub. */
    private static String providerOfRepo(Screen ctx, String fullName) {
        Repo repo = fullName == null ? null : ctx.data.repo(fullName);
        return repo == null ? "GitHub" : repo.provider;
    }

    /** A page under a repository on its provider's website: GitLab keeps them under "/-/". */
    private static String repoPage(Repo repo, String github, String gitlab) {
        return repo.url() + "/" + ("GitLab".equals(repo.provider) ? gitlab : github);
    }

    /**
     * The notes at the top of Factory's live pages: a token the provider stopped accepting, no
     * connection, a rate limit or another failed read, and a token that expires within a week.
     */
    private static void liveNotes(Screen ctx, Kit.Page page) {
        if (!ctx.data.live()) return;
        LiveProblem problem = ctx.data.liveProblem();
        if (problem != null) {
            switch (problem.kind) {
                case TOKEN:
                    page.inset(Status.note(ctx.context, Status.Note.ERROR, R.drawable.ns_lock, "Sign in again.",
                        problem.message + " Factory shows " + problem.provider + " again once you sign in with a new token."), 12);
                    page.inset(Controls.block(ctx.context, Controls.secondary(ctx.context, "Sign in to " + problem.provider, R.drawable.ns_person,
                        () -> ctx.push(Route.of(Route.Name.SignIn).filter(problem.provider))), 0), 8);
                    break;
                case OFFLINE:
                    page.inset(Kit.offline(ctx.context, null), 12);
                    break;
                case RATE_LIMITED:
                    String reset = problem.resetAt > 0
                        ? java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(problem.resetAt)) : null;
                    page.inset(Status.note(ctx.context, Status.Note.WARN, R.drawable.ns_clock, problem.provider + " limit reached.",
                        reset == null ? "Try again in a few minutes." : "It resets at " + reset + "."), 12);
                    break;
                default:
                    page.inset(Kit.error(ctx.context, problem.message, ctx.data::liveRetry), 12);
            }
        }
        for (hacklet.nirvana.computer.git.Account account : Accounts.accounts()) {
            if (account.needsSignIn() || !account.expiresSoon()) continue;
            String date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(new java.util.Date(account.expiresAt));
            page.inset(Status.note(ctx.context, Status.Note.WARN, R.drawable.ns_clock, "Your " + account.provider.label + " token expires soon.",
                "It stops working on " + date + ". Make a new one and sign in with it before then."), 12);
        }
    }

    /** A live list's section: skeleton rows while the first read runs. */
    private static boolean liveLoading(Screen ctx, LinearLayout column, boolean empty) {
        if (!empty || !ctx.data.liveLoading()) return false;
        column.addView(Kit.loading(ctx.context, 3), Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        return true;
    }

    /** The repository's tile: its installed applet's icon, a servelet tile, or its first letter. */
    private static View repoTile(Screen ctx, Repo repo, int sizeDp) {
        for (String id : repo.installedApplets) {
            Applet applet = ctx.data.applet(id);
            if (applet != null) return Visuals.appletTile(ctx.context, applet.name, applet.accent, applet.icon, sizeDp, false, false);
        }
        if ("Servelet".equals(repo.kind)) return Visuals.sectionTile(ctx.context, R.drawable.ns_server, Brand.TILE_SERVELETS, sizeDp);
        String name = repo.shortName();
        String letter = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        return Visuals.letterTile(ctx.context, letter, letterColors()[Math.abs(repo.fullName.hashCode() % letterColors().length)], sizeDp);
    }

    /** "Hacker News", "Hacker News, X" or "Added by you": wired. */
    private static String appletNames(Screen ctx, Repo repo) {
        List<String> names = new ArrayList<>();
        for (String id : repo.installedApplets) {
            Applet applet = ctx.data.applet(id);
            names.add(applet == null ? id : applet.name);
        }
        if (!names.isEmpty()) return String.join(", ", names);
        if (repo.added) return "Added by you";
        return repo.summary != null ? repo.summary : "";
    }

    private static View repoRow(Screen ctx, Repo repo, String subtitle) {
        return new Kit.Row(ctx.context).leading(repoTile(ctx, repo, Brand.TILE_ROW), Brand.TILE_ROW).title(repo.fullName).subtitle(subtitle)
            .chevron().click(() -> ctx.push(Route.of(Route.Name.Repo).repo(repo.fullName))).build();
    }

    private static View checkPill(Screen ctx, CheckStatus status) {
        switch (status) {
            case FAILING: return Status.iconPill(ctx.context, "Failing", Status.Tone.RED, R.drawable.ns_x_circle);
            case RUNNING: return Status.iconPill(ctx.context, "Running", Status.Tone.AMBER, R.drawable.ns_clock);
            case NONE: return Status.pill(ctx.context, "No checks", Status.Tone.GRAY);
            case UNKNOWN: return null;
            default: return Status.iconPill(ctx.context, "Passing", Status.Tone.GREEN, R.drawable.ns_check);
        }
    }

    private static int checkColor(CheckStatus status) {
        switch (status) {
            case FAILING: return Brand.DANGER;
            case RUNNING: return Brand.DOT_AMBER;
            case NONE: case UNKNOWN: return Brand.DOT_GRAY;
            default: return Brand.DOT_GREEN;
        }
    }

    private static int checkIcon(CheckStatus status) {
        switch (status) {
            case FAILING: return R.drawable.ns_x_circle;
            case RUNNING: return R.drawable.ns_clock;
            default: return R.drawable.ns_check;
        }
    }

    private static View checkRow(Screen ctx, CheckRun check) {
        String detail = check.detail + (check.duration != null ? " · " + check.duration : "");
        return new Kit.Row(ctx.context).tile(checkIcon(check.status), checkColor(check.status)).title(check.name).subtitle(detail).build();
    }

    /** A write button: disabled until sign-in ships, and says so to TalkBack. */
    private static <T extends View> T later(T view) {
        view.setEnabled(false);
        CharSequence label = view instanceof android.widget.TextView ? ((android.widget.TextView) view).getText() : "";
        view.setContentDescription(label + ", " + Copy.AFTER_SIGN_IN);
        return view;
    }

    /** Add repository: an owner/name field; saved to {@code settings:repos}. */
    private static void addRepository(Screen ctx) {
        LinearLayout content = Kit.vertical(ctx.context);
        int pad = Brand.dp(ctx.context, 16);
        content.setPadding(pad, 0, pad, pad);
        String[] value = {""};
        com.google.android.material.textfield.TextInputLayout field = Controls.repositoryField(ctx.context, "",
            "GitHub owner/repo, for example nirvana-applets/hacker-news", text -> value[0] = text.trim());
        content.addView(field);
        com.google.android.material.bottomsheet.BottomSheetDialog[] sheet = new com.google.android.material.bottomsheet.BottomSheetDialog[1];
        content.addView(Controls.block(ctx.context, Controls.primary(ctx.context, "Add repository", () -> {
            String name = value[0].replaceFirst("^(https?://)?(www\\.)?github\\.com/", "").replaceAll("(\\.git)?/*$", "");
            if (!GitRemote.valid(name)) {
                field.setError("Enter a GitHub owner and repository name separated by /.");
                return;
            }
            ctx.data.addRepo(name);
            sheet[0].dismiss();
            ctx.refresh();
        }), 16));
        sheet[0] = Sheets.show(ctx.context, "Add repository", content);
    }

    // -----------------------------------------------------------------------------------------
    // Factory home

    public static View home(Screen ctx, Route route) {
        if (!ctx.data.signedIn()) return signedOut(ctx, route);
        if (ctx.data.live()) return liveHome(ctx);
        ctx.title("Factory");
        Account account = ctx.data.accounts().isEmpty() ? null : ctx.data.accounts().get(0);
        String initials = account == null ? "?" : account.initials;
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Factory",
            Kit.iconButton(ctx.context, R.drawable.ns_inbox, "Needs you", ctx.data.factoryBadge(), () -> ctx.push(Route.of(Route.Name.PullRequests))),
            Kit.avatar(ctx.context, initials, 32, "Git accounts", () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)))));
        if (account != null) {
            page.inset(Controls.accountChip(ctx.context, initials, account.handle + " · " + account.provider,
                () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account))), 0);
        }

        page.add(Kit.sectionPreview(ctx.context, "At a glance"));
        String[][] numbers = DemoData.factoryStats();
        List<Visuals.Stat> stats = new ArrayList<>();
        stats.add(new Visuals.Stat(R.drawable.ns_pull_request, Brand.DOT_GREEN, numbers[0][1], numbers[0][0], null,
            () -> ctx.push(Route.Name.PullRequests)));
        stats.add(new Visuals.Stat(R.drawable.ns_issue, Brand.TILE_UPDATES, numbers[1][1], numbers[1][0], null, () -> ctx.push(Route.Name.Issues)));
        stats.add(new Visuals.Stat(R.drawable.ns_x_circle, Brand.DANGER, "Checks failing", numbers[2][0], null,
            () -> ctx.push(Route.of(Route.Name.PullRequests).filter("failing"))));
        stats.add(new Visuals.Stat(R.drawable.ns_tag, Brand.TILE_ASSISTANT, "Release ready", numbers[3][0], null,
            () -> ctx.push(Route.of(Route.Name.PullRequests).filter("release"))));
        page.inset(Visuals.statGrid(ctx.context, stats), 0);

        page.add(Kit.sectionPreview(ctx.context, "Needs you"));
        Kit.Card needs = page.card();
        for (FactoryItem item : ctx.data.needsYou()) needs.add(itemRow(ctx, item));

        page.add(Kit.section(ctx.context, "Your repositories"));
        Kit.Card repos = page.card();
        for (Repo repo : ctx.data.repos()) {
            String detail = repo.preview ? repo.kind + " · " + repo.summary : appletNames(ctx, repo);
            repos.add(repoRow(ctx, repo, detail));
        }
        repos.add(Kit.addRow(ctx.context, "Add repository", () -> addRepository(ctx)));

        page.add(Kit.sectionPreview(ctx.context, "Recent activity"));
        Kit.Card activity = page.card();
        for (FactoryItem item : ctx.data.activity()) activity.add(itemRow(ctx, item));
        page.add(Kit.previewFooter(ctx.context));
        page.add(Kit.space(ctx.context, 72));
        page.fab(Kit.fab(ctx.context, R.drawable.ns_plus, "New issue", () -> ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft))));
        return page.root;
    }

    /** Factory home with a real Git account: everything is read from GitHub or GitLab. */
    private static View liveHome(Screen ctx) {
        ctx.title("Factory");
        List<Account> accounts = ctx.data.accounts();
        Account account = accounts.isEmpty() ? null : accounts.get(0);
        String initials = account == null ? "?" : account.initials;
        List<FactoryItem> needsYou = ctx.data.needsYou();
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Factory",
            Kit.iconButton(ctx.context, R.drawable.ns_refresh, "Refresh", 0, ctx.data::liveRetry),
            Kit.iconButton(ctx.context, R.drawable.ns_inbox, "Needs you", needsYou.size(), () -> ctx.push(Route.of(Route.Name.PullRequests))),
            Kit.avatar(ctx.context, initials, 32, "Git accounts", () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)))));
        if (account != null) {
            String chip = account.handle + " · " + account.provider + (accounts.size() > 1 ? " and " + accounts.get(1).provider : "");
            page.inset(Controls.accountChip(ctx.context, initials, chip, () -> ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account))), 0);
        }
        liveNotes(ctx, page);

        List<Pull> pulls = ctx.data.pulls(null);
        List<Issue> issues = ctx.data.issues(null);
        List<FactoryItem> activity = ctx.data.activity();
        boolean waiting = ctx.data.liveLoading() && pulls.isEmpty() && issues.isEmpty();
        int failing = 0, review = 0;
        for (FactoryItem item : needsYou) {
            if ("failing".equals(item.kind)) failing++;
            if ("review".equals(item.kind)) review++;
        }
        page.add(Kit.section(ctx.context, "At a glance"));
        List<Visuals.Stat> stats = new ArrayList<>();
        stats.add(new Visuals.Stat(R.drawable.ns_pull_request, Brand.DOT_GREEN, "Pull requests", waiting ? "–" : String.valueOf(pulls.size()),
            "Yours and review requests", () -> ctx.push(Route.Name.PullRequests)));
        stats.add(new Visuals.Stat(R.drawable.ns_issue, Brand.TILE_UPDATES, "Issues", waiting ? "–" : String.valueOf(issues.size()),
            "Yours and assigned", () -> ctx.push(Route.Name.Issues)));
        stats.add(new Visuals.Stat(R.drawable.ns_x_circle, Brand.DANGER, "Checks failing", waiting ? "–" : String.valueOf(failing),
            "On your pull requests", () -> ctx.push(Route.of(Route.Name.PullRequests).filter("failing"))));
        stats.add(new Visuals.Stat(R.drawable.ns_eye, Brand.DOT_AMBER, "Reviews", waiting ? "–" : String.valueOf(review),
            "Asked of you", () -> ctx.push(Route.Name.PullRequests)));
        page.inset(Visuals.statGrid(ctx.context, stats), 0);

        page.add(Kit.section(ctx.context, "Needs you"));
        if (!liveLoading(ctx, page.column, needsYou.isEmpty())) {
            Kit.Card needs = page.card();
            for (FactoryItem item : needsYou) needs.add(itemRow(ctx, item));
            if (needsYou.isEmpty()) {
                needs.add(new Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN).title("Nothing needs you")
                    .subtitle("Review requests and failing checks show here").build());
            }
        }

        page.add(Kit.section(ctx.context, "Your repositories"));
        List<Repo> repos = ctx.data.repos();
        if (!liveLoading(ctx, page.column, repos.isEmpty())) {
            Kit.Card card = page.card();
            for (Repo repo : repos) {
                String detail = appletNames(ctx, repo);
                if (detail.isEmpty()) detail = repo.visibility != null ? repo.visibility + " · " + repo.provider : repo.provider;
                else if ("Private".equals(repo.visibility)) detail += " · Private";
                card.add(repoRow(ctx, repo, detail));
            }
            card.add(Kit.addRow(ctx.context, "Add repository", () -> addRepository(ctx)));
        }

        page.add(Kit.section(ctx.context, "Recent activity"));
        if (!liveLoading(ctx, page.column, activity.isEmpty())) {
            Kit.Card card = page.card();
            for (FactoryItem item : activity) card.add(itemRow(ctx, item));
            if (activity.isEmpty()) {
                card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_clock, Brand.TILE_STORAGE).title("No recent activity")
                    .subtitle("Your pull requests and issues show here").build());
            }
        }
        page.add(Kit.space(ctx.context, 72));
        page.fab(Kit.fab(ctx.context, R.drawable.ns_plus, "New issue", () -> ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft))));
        return page.root;
    }

    private static View itemRow(Screen ctx, FactoryItem item) {
        int icon, color;
        Runnable click;
        switch (item.kind) {
            case "failing": icon = R.drawable.ns_x_circle; color = Brand.DANGER; break;
            case "review": icon = R.drawable.ns_eye; color = Brand.DOT_AMBER; break;
            case "release": icon = R.drawable.ns_tag; color = Brand.TILE_ASSISTANT; break;
            case "passed": icon = R.drawable.ns_check; color = Brand.DOT_GREEN; break;
            case "merged": icon = R.drawable.ns_merge; color = Brand.TILE_ASSISTANT; break;
            case "pull": icon = R.drawable.ns_pull_request; color = Brand.DOT_GREEN; break;
            case "issue": icon = item.at > 0 ? R.drawable.ns_issue : R.drawable.ns_sparkle; color = Brand.TILE_UPDATES; break;
            default: icon = R.drawable.ns_sparkle; color = Brand.TILE_UPDATES;
        }
        if (item.number == 0) click = () -> ctx.push(Route.of(Route.Name.Repo).repo(item.repo));
        else if ("issue".equals(item.kind)) click = () -> ctx.push(Route.of(Route.Name.Issue).repo(item.repo).number(item.number));
        else click = () -> ctx.push(Route.of(Route.Name.PullRequest).repo(item.repo).number(item.number));
        return new Kit.Row(ctx.context).tile(icon, color).title(item.title).subtitle(item.detail).chevron().click(click).build();
    }

    // -----------------------------------------------------------------------------------------
    // FactorySignedOut

    public static View signedOut(Screen ctx, Route route) {
        ctx.title("Factory");
        Kit.Page page = new Kit.Page(ctx.context, null);
        boolean previews = ctx.previews.on();
        page.add(Kit.largeTitle(ctx.context, "Factory"));
        page.add(Kit.intro(ctx.context, "Browse public GitHub and GitLab repositories, branches and tags without signing in."));
        List<View> buttons = new ArrayList<>();
        buttons.add(Controls.onGradient(ctx.context, "GitHub", true, () -> ctx.push(Route.of(Route.Name.SignIn).filter("GitHub"))));
        buttons.add(Controls.onGradient(ctx.context, "GitLab", false, () -> ctx.push(Route.of(Route.Name.SignIn).filter("GitLab"))));
        page.inset(Visuals.emberBanner(ctx.context, R.drawable.ns_branch, "Sign in to Factory",
            "See your repositories, review pull requests, file issues and ship releases.", buttons, null), 16);
        page.add(Kit.section(ctx.context, "Public repositories"));
        Kit.Card card = page.card();
        List<Repo> repos = ctx.data.repos();
        if (repos.isEmpty()) {
            card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_STORAGE).title("No repositories yet")
                .subtitle("Install an applet from GitHub, or add a repository").build());
        }
        for (Repo repo : repos) {
            String subtitle = appletNames(ctx, repo);
            subtitle += (subtitle.isEmpty() ? "" : " · ") + repo.provider;
            if (previews) {
                subtitle += (subtitle.isEmpty() ? "" : " · ") + Copy.count(repo.openPulls, "open PR", "open PRs") + " · "
                    + Copy.count(repo.openIssues, "issue", "issues");
            }
            card.add(repoRow(ctx, repo, subtitle));
        }
        card.add(Kit.addRow(ctx.context, "Add repository", () -> addRepository(ctx)));
        page.add(Kit.footer(ctx.context, "Moksha adds repositories here when you install applets from GitHub or GitLab."
            + (previews ? " Issue and pull request counts are examples." : "")));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // Repo

    private static void showRefs(Screen ctx, Repo repo) {
        LinearLayout content = Kit.vertical(ctx.context);
        content.addView(Kit.spinnerLine(ctx.context, "Loading branches and tags…"));
        var sheet = Sheets.show(ctx.context, repo.fullName, content);
        GitRemote.load(ctx.context, GitProvider.GITLAB.label.equals(repo.provider) ? GitProvider.GITLAB : GitProvider.GITHUB, repo.fullName, refs -> {
            if (!sheet.isShowing()) return;
            content.removeAllViews();
            if (refs.branches.isEmpty() && refs.tags.isEmpty()) {
                content.addView(Kit.footer(ctx.context, "This repository has no branches or tags yet."));
                return;
            }
            refRows(ctx, content, repo, refs.branches, refs.defaultBranch, true);
            refRows(ctx, content, repo, refs.tags, null, false);
        }, message -> {
            if (!sheet.isShowing()) return;
            content.removeAllViews();
            content.addView(Kit.footer(ctx.context, message));
        });
    }

    private static void refRows(Screen ctx, LinearLayout content, Repo repo, Map<String, String> refs,
                                String defaultBranch, boolean branches) {
        if (refs.isEmpty()) return;
        content.addView(Kit.section(ctx.context, (branches ? "Branches" : "Tags") + " · " + refs.size()));
        Kit.Card card = new Kit.Card(ctx.context);
        int shown = 0;
        for (Map.Entry<String, String> entry : refs.entrySet()) {
            if (shown++ == 30) break;
            String name = entry.getKey();
            Kit.Row row = new Kit.Row(ctx.context).icon(branches ? R.drawable.ns_branch : R.drawable.ns_tag, Brand.ACCENT)
                .title(name).subtitle(entry.getValue().substring(0, 10)).subtitleMono().chevron()
                .click(() -> openGitHub(ctx, repoPage(repo, "tree/", "-/tree/") + Uri.encode(name, "/")));
            if (name.equals(defaultBranch)) row.pill("Default", Status.Tone.GRAY);
            card.add(row.build());
        }
        if (refs.size() > 30) card.add(Kit.action(ctx.context, "See all on " + repo.provider, false, null,
            () -> openGitHub(ctx, branches ? repoPage(repo, "branches", "-/branches") : repoPage(repo, "tags", "-/tags"))));
        content.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
    }

    public static View repo(Screen ctx, Route route) {
        Repo repo = ctx.data.repo(route.repo);
        if (repo == null) {
            repo = new Repo();
            repo.fullName = route.repo == null ? "" : route.repo;
        }
        Repo shown = repo;
        ctx.title(repo.shortName());
        List<View> trailing = new ArrayList<>();
        if (repo.added) {
            trailing.add(Kit.iconButton(ctx.context, R.drawable.ns_more, "More", 0, () -> {
                List<Sheets.Item> items = new ArrayList<>();
                items.add(new Sheets.Item(R.drawable.ns_trash, "Remove from Factory", true, () ->
                    Sheets.confirm(ctx.context, "Remove " + shown.fullName + "?", "This removes the repository from your list. It stays on " + shown.provider + ".",
                        "Remove", true, () -> { ctx.data.removeRepo(shown.fullName); ctx.back(); })));
                Sheets.actions(ctx.context, shown.fullName, items);
            }));
        }
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "", trailing.toArray(new View[0])));
        boolean previews = ctx.previews.on();

        LinearLayout head = Kit.horizontal(ctx.context);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int tile = Brand.dp(ctx.context, Brand.TILE_LIST);
        head.addView(repoTile(ctx, repo, Brand.TILE_LIST), new LinearLayout.LayoutParams(tile, tile));
        LinearLayout names = Kit.vertical(ctx.context);
        names.setPadding(Brand.dp(ctx.context, 12), 0, 0, 0);
        names.addView(Brand.text(ctx.context, repo.fullName, Brand.Style.HEADLINE, Brand.INK));
        String meta = repo.live
            ? (repo.visibility != null ? repo.visibility + " · " : "") + repo.provider
                + (repo.defaultBranch != null ? " · " + repo.defaultBranch + " (default)" : "")
            : repo.preview && previews && repo.defaultBranch != null
            ? (repo.visibility != null ? repo.visibility + " · " : "") + repo.defaultBranch + " (default)"
                + (repo.releaseBranch != null ? " · " + repo.releaseBranch + " (releases)" : "")
            : appletNames(ctx, repo);
        if (!meta.isEmpty()) names.addView(Brand.text(ctx.context, meta, Brand.Style.SUBTITLE, Brand.MUTED));
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        page.inset(head, 8);
        if (repo.live && repo.summary != null) page.inset(Brand.text(ctx.context, repo.summary, Brand.Style.BODY, Brand.INK), 12);
        page.inset(Controls.secondary(ctx.context, "Open on " + repo.provider, R.drawable.ns_external,
            () -> openGitHub(ctx, shown.url())), 16);
        if (repo.live) liveNotes(ctx, page);

        if (!repo.preview) {
            page.add(Kit.section(ctx.context, "Git"));
            page.card().add(Kit.nav(ctx.context, R.drawable.ns_branch, Brand.TILE_FACTORY,
                "Branches and tags", null, () -> showRefs(ctx, shown)));
        }

        if (!repo.installedApplets.isEmpty()) {
            page.add(Kit.section(ctx.context, "Applets in this repository"));
            Kit.Card applets = page.card();
            for (String id : repo.installedApplets) {
                Applet applet = ctx.data.applet(id);
                if (applet == null) continue;
                Kit.Row row = new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW).title(applet.name)
                    .subtitle(applet.id + (applet.version == null ? "" : " · Installed " + applet.version)).subtitleMono().chevron()
                    .click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(applet.id)));
                if (AppletsScreens.offered(applet) != null) row.pill("Update", Status.Tone.BLUE);
                applets.add(row.build());
            }
        }

        if (repo.live) {
            liveRepoTabs(ctx, page, repo);
            return page.root;
        }
        List<Pull> pulls = previews ? ctx.data.pulls(repo.fullName) : new ArrayList<>();
        List<Issue> issues = previews ? ctx.data.issues(repo.fullName) : new ArrayList<>();
        // Sample tabs only when there is a sample to show; an installed repository's empty tabs would read as broken.
        boolean sample = previews && repo.defaultBranch != null
            && (repo.preview || !pulls.isEmpty() || !issues.isEmpty() || !repo.releases.isEmpty());
        if (!sample) {
            page.add(Kit.footer(ctx.context, "Sign in to " + repo.provider + " to see this repository's pull requests, issues and releases here."));
            return page.root;
        }

        FrameLayout body = new FrameLayout(ctx.context);
        int[] counts = {-1, pulls.size(), issues.size(), repo.releases.size()};
        page.inset(Controls.tabs(ctx.context, new String[] {"Overview", "Pull requests", "Issues", "Releases"}, counts, 0, index -> {
            body.removeAllViews();
            body.addView(repoTab(ctx, shown, index, pulls, issues));
        }), 16);
        body.addView(repoTab(ctx, repo, 0, pulls, issues));
        page.add(body);
        page.add(Kit.previewFooter(ctx.context));
        return page.root;
    }

    /** A live repository's tabs: open pull requests, open issues and releases, read from its provider. */
    private static void liveRepoTabs(Screen ctx, Kit.Page page, Repo repo) {
        List<Pull> pulls = ctx.data.pulls(repo.fullName);
        List<Issue> issues = ctx.data.issues(repo.fullName);
        List<Release> releases = ctx.data.releases(repo.fullName);
        boolean gitlab = "GitLab".equals(repo.provider);
        FrameLayout body = new FrameLayout(ctx.context);
        int[] counts = {pulls.size(), issues.size(), releases.size()};
        String[] labels = {gitlab ? "Merge requests" : "Pull requests", "Issues", "Releases"};
        int[] selected = {0};
        Runnable render = () -> {
            body.removeAllViews();
            body.addView(liveRepoTab(ctx, repo, selected[0], pulls, issues, releases));
        };
        page.inset(Controls.tabs(ctx.context, labels, counts, 0, index -> { selected[0] = index; render.run(); }), 16);
        render.run();
        page.add(body);
        page.column.addView(Kit.space(ctx.context, 24));
    }

    private static View liveRepoTab(Screen ctx, Repo repo, int tab, List<Pull> pulls, List<Issue> issues, List<Release> releases) {
        LinearLayout column = Kit.vertical(ctx.context);
        boolean gitlab = "GitLab".equals(repo.provider);
        if (tab == 0) {
            column.addView(Kit.section(ctx.context, gitlab ? "Open merge requests" : "Open pull requests"));
            if (liveLoading(ctx, column, pulls.isEmpty())) return column;
            Kit.Card card = new Kit.Card(ctx.context);
            for (Pull pull : pulls) card.add(pullRow(ctx, pull, false));
            if (pulls.isEmpty()) card.add(new Kit.Row(ctx.context).title(gitlab ? "No open merge requests" : "No open pull requests").build());
            card.add(Kit.action(ctx.context, "All on " + repo.provider, false, null,
                () -> openGitHub(ctx, repoPage(repo, "pulls", "-/merge_requests"))));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        } else if (tab == 1) {
            column.addView(Kit.section(ctx.context, "Open issues"));
            if (liveLoading(ctx, column, issues.isEmpty())) return column;
            Kit.Card card = new Kit.Card(ctx.context);
            for (Issue issue : issues) card.add(issueRow(ctx, issue, false));
            if (issues.isEmpty()) card.add(new Kit.Row(ctx.context).title("No open issues").build());
            card.add(Kit.action(ctx.context, "All on " + repo.provider, false, null, () -> openGitHub(ctx, repoPage(repo, "issues", "-/issues"))));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        } else {
            column.addView(Kit.section(ctx.context, "Releases"));
            if (liveLoading(ctx, column, releases.isEmpty())) return column;
            Kit.Card card = new Kit.Card(ctx.context);
            for (Release release : releases) card.add(releaseRow(ctx, release));
            if (releases.isEmpty()) card.add(new Kit.Row(ctx.context).title("No releases yet").build());
            card.add(Kit.action(ctx.context, "All on " + repo.provider, false, null, () -> openGitHub(ctx, repoPage(repo, "releases", "-/releases"))));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        }
        return column;
    }

    /** One tab of a repository: all sample data. */
    private static View repoTab(Screen ctx, Repo repo, int tab, List<Pull> pulls, List<Issue> issues) {
        LinearLayout column = Kit.vertical(ctx.context);
        if (tab == 1) {
            column.addView(Kit.sectionPreview(ctx.context, "Open pull requests"));
            Kit.Card card = new Kit.Card(ctx.context);
            for (Pull pull : pulls) card.add(pullRow(ctx, pull, false));
            if (pulls.isEmpty()) card.add(new Kit.Row(ctx.context).title("No open pull requests").build());
            card.add(Kit.action(ctx.context, "All on GitHub", false, null, () -> openGitHub(ctx, repo.url() + "/pulls")));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            return column;
        }
        if (tab == 2) {
            column.addView(Kit.sectionPreview(ctx.context, "Open issues"));
            Kit.Card card = new Kit.Card(ctx.context);
            for (Issue issue : issues) card.add(issueRow(ctx, issue, false));
            if (issues.isEmpty()) card.add(new Kit.Row(ctx.context).title("No open issues").build());
            card.add(Kit.action(ctx.context, "All on GitHub", false, null, () -> openGitHub(ctx, repo.url() + "/issues")));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            return column;
        }
        if (tab == 3) {
            column.addView(Kit.sectionPreview(ctx.context, "Releases"));
            Kit.Card card = new Kit.Card(ctx.context);
            for (Release release : repo.releases) card.add(releaseRow(ctx, release));
            if (repo.releases.isEmpty()) card.add(new Kit.Row(ctx.context).title("No releases yet").build());
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            return column;
        }
        if (!repo.serveletRefs.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "Servelets"));
            Kit.Card card = new Kit.Card(ctx.context);
            for (String[] ref : repo.serveletRefs) {
                card.add(new Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS).title(ref[0])
                    .subtitle(ref[1]).subtitleLines(2).pill("External ref", Status.Tone.GRAY).build());
            }
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        }
        if (!repo.releases.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "Latest release"));
            Kit.Card card = new Kit.Card(ctx.context);
            card.add(releaseRow(ctx, repo.releases.get(0)));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        }
        if (!repo.checks.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "CI"));
            Kit.Card card = new Kit.Card(ctx.context);
            for (CheckRun check : repo.checks) card.add(checkRow(ctx, check));
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
        }
        return column;
    }

    private static View releaseRow(Screen ctx, Release release) {
        Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_tag, Brand.TILE_ASSISTANT).title(release.tag).subtitle(release.detail);
        if (release.prerelease) row.pill("Pre-release", Status.Tone.AMBER);
        else if (release.verified) row.pill("Verified", Status.Tone.GREEN);
        return row.build();
    }

    // -----------------------------------------------------------------------------------------
    // PullRequests and Issues

    private static View pullRow(Screen ctx, Pull pull, boolean showRepo) {
        List<View> pills = new ArrayList<>();
        View checks = checkPill(ctx, pull.checks);
        if (checks != null) pills.add(checks);
        if (pull.release) pills.add(Status.pill(ctx.context, "Ready to release", Status.Tone.PURPLE));
        if (pull.fromReport) pills.add(Status.pill(ctx.context, "From a report", Status.Tone.BLUE));
        String meta = (showRepo ? pull.repo + " · " : "") + "#" + pull.number + (pull.ago != null ? " · " + pull.ago : "");
        String line = (pull.branch != null && pull.base != null ? pull.branch + " → " + pull.base + " · " : "") + (pull.author == null ? "" : pull.author);
        return Kit.workRow(ctx.context, meta, pull.title, line, pills,
            () -> ctx.push(Route.of(Route.Name.PullRequest).repo(pull.repo).number(pull.number)));
    }

    private static View issueRow(Screen ctx, Issue issue, boolean showRepo) {
        List<View> pills = new ArrayList<>();
        for (String label : issue.labels) pills.add(labelPill(ctx, label));
        String meta = (showRepo ? issue.repo + " · " : "") + "#" + issue.number + (issue.ago != null ? " · " + issue.ago : "");
        String line = (issue.author == null ? "" : issue.author) + (issue.comments > 0 ? (issue.author == null ? "" : " · ")
            + Copy.count(issue.comments, "comment", "comments") : "");
        return Kit.workRow(ctx.context, meta, issue.title, line, pills,
            () -> ctx.push(Route.of(Route.Name.Issue).repo(issue.repo).number(issue.number)));
    }

    private static View labelPill(Screen ctx, String label) {
        Status.Tone tone = "bug".equals(label) ? Status.Tone.RED : "from-assistant".equals(label) ? Status.Tone.PURPLE
            : "enhancement".equals(label) ? Status.Tone.BLUE : Status.Tone.AMBER;
        return Status.pill(ctx.context, label, tone);
    }

    /** A list page's frame: bar with Open on GitHub (or GitLab), a large title, then the repository line. */
    private static Kit.Page listPage(Screen ctx, String title, String repo, String githubPath, String gitlabPath) {
        Repo known = repo == null ? null : ctx.data.repo(repo);
        String provider = known == null ? "GitHub" : known.provider;
        String url = known != null ? repoPage(known, githubPath, gitlabPath)
            : repo != null ? "https://github.com/" + repo + "/" + githubPath : "https://github.com/" + githubPath;
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "", openButton(ctx, url, provider)));
        page.inset(Brand.text(ctx.context, title, Brand.Style.LARGE_TITLE, Brand.INK), 0);
        if (repo != null) page.inset(Brand.text(ctx.context, repo, Brand.Style.MONO, Brand.MUTED), 4);
        if (ctx.data.live()) {
            liveNotes(ctx, page);
        } else if (!ctx.previews.on()) {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_clock, Copy.COMING_LATER, title + " show here once Moksha can read them. GitHub has them now.",
                "Open on GitHub", () -> openGitHub(ctx, url)), 24);
        }
        return page;
    }

    public static View pullRequests(Screen ctx, Route route) {
        ctx.title("Pull requests");
        Kit.Page page = listPage(ctx, "Pull requests", route.repo, "pulls", "-/merge_requests");
        boolean live = ctx.data.live();
        if (!ctx.previews.on() && !live) return page.root;
        List<Pull> all = ctx.data.pulls(route.repo);
        int start = "failing".equals(route.filter) ? 1 : "release".equals(route.filter) ? 2 : 0;
        FrameLayout chips = new FrameLayout(ctx.context);
        page.inset(chips, 16);
        LinearLayout list = Kit.vertical(ctx.context);
        page.add(list);
        Runnable[] render = new Runnable[1];
        int[] selected = {start};
        String[] labels = {"Open", "Checks failing", "Ready to release"};
        render[0] = () -> {
            List<Controls.Chip> row = new ArrayList<>();
            for (int i = 0; i < labels.length; i++) {
                int index = i;
                row.add(new Controls.Chip(labels[i], () -> { selected[0] = index; render[0].run(); }));
            }
            chips.removeAllViews();
            chips.addView(Controls.chips(ctx.context, row, selected[0]));
            list.removeAllViews();
            list.addView(live ? Kit.section(ctx.context, labels[selected[0]]) : Kit.sectionPreview(ctx.context, labels[selected[0]]));
            if (live && liveLoading(ctx, list, all.isEmpty())) return;
            Kit.Card card = new Kit.Card(ctx.context);
            for (Pull pull : all) {
                if (!pull.open) continue;
                if (selected[0] == 1 && pull.checks != CheckStatus.FAILING) continue;
                if (selected[0] == 2 && !pull.release) continue;
                card.add(pullRow(ctx, pull, route.repo == null));
            }
            if (card.getChildCount() == 0) card.add(new Kit.Row(ctx.context).title("Nothing here").subtitle("No pull request matches").build());
            list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            if (!live) list.addView(Kit.previewFooter(ctx.context));
        };
        render[0].run();
        page.add(Kit.footer(ctx.context, "Release pull requests merge develop into main; merging one tags the release and publishes it to installed phones."));
        return page.root;
    }

    public static View issues(Screen ctx, Route route) {
        ctx.title("Issues");
        Kit.Page page = listPage(ctx, "Issues", route.repo, "issues", "-/issues");
        boolean live = ctx.data.live();
        if (!ctx.previews.on() && !live) return page.root;
        List<Issue> all = ctx.data.issues(route.repo);
        FrameLayout chips = new FrameLayout(ctx.context);
        page.inset(chips, 16);
        LinearLayout list = Kit.vertical(ctx.context);
        page.add(list);
        Runnable[] render = new Runnable[1];
        int[] selected = {0};
        String[] labels = {"Open", "Bugs", "From Assistant"};
        render[0] = () -> {
            List<Controls.Chip> row = new ArrayList<>();
            for (int i = 0; i < labels.length; i++) {
                int index = i;
                row.add(new Controls.Chip(labels[i], () -> { selected[0] = index; render[0].run(); }));
            }
            chips.removeAllViews();
            chips.addView(Controls.chips(ctx.context, row, selected[0]));
            list.removeAllViews();
            list.addView(live ? Kit.section(ctx.context, labels[selected[0]]) : Kit.sectionPreview(ctx.context, labels[selected[0]]));
            if (live && liveLoading(ctx, list, all.isEmpty())) return;
            Kit.Card card = new Kit.Card(ctx.context);
            for (Issue issue : all) {
                if (!issue.open) continue;
                if (selected[0] == 1 && !issue.bug()) continue;
                if (selected[0] == 2 && !issue.fromAssistant) continue;
                card.add(issueRow(ctx, issue, route.repo == null));
            }
            if (card.getChildCount() == 0) card.add(new Kit.Row(ctx.context).title("Nothing here").subtitle("No issue matches").build());
            list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            if (!live) list.addView(Kit.previewFooter(ctx.context));
        };
        render[0].run();
        page.add(Kit.space(ctx.context, 72));
        page.fab(Kit.fab(ctx.context, R.drawable.ns_plus, "New issue",
            () -> ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft))));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // PullRequest (modal) and Issue

    /** A detail page that has no sample to show: the number, Open on GitHub and why. */
    private static View missing(Screen ctx, String what, String url, int number) {
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + number, githubButton(ctx, url)));
        page.inset(Kit.empty(ctx.context, R.drawable.ns_clock, Copy.COMING_LATER, what + " show here once Moksha can read them. GitHub has this one now.",
            "Open on GitHub", () -> openGitHub(ctx, url)), 24);
        return page.root;
    }

    private static void headline(Screen ctx, Kit.Page page, String repo, String title) {
        page.inset(Brand.text(ctx.context, repo, Brand.Style.MONO, Brand.MUTED), 4);
        page.inset(Brand.text(ctx.context, title, Brand.Style.HEADLINE, Brand.INK), 4);
    }

    private static void comments(Screen ctx, Kit.Page page, List<Comment> comments) { comments(ctx, page, comments, true); }

    private static void comments(Screen ctx, Kit.Page page, List<Comment> comments, boolean preview) {
        if (comments.isEmpty()) return;
        String label = "Latest comments · " + comments.size();
        page.add(preview ? Kit.sectionPreview(ctx.context, label) : Kit.section(ctx.context, label));
        Kit.Card card = page.card();
        for (Comment comment : comments) card.padded(Kit.comment(ctx.context, comment.author, comment.bot, comment.time, comment.body));
    }

    public static View pullRequest(Screen ctx, Route route) {
        ctx.title("Pull request");
        if (ctx.data.live()) return livePull(ctx, route);
        Pull pull = ctx.previews.on() ? ctx.data.pull(route.repo, route.number) : null;
        if (pull == null) return missing(ctx, "Pull requests", "https://github.com/" + route.repo + "/pull/" + route.number, route.number);
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + pull.number, githubButton(ctx, pull.url())));
        headline(ctx, page, pull.repo, pull.title);
        LinearLayout state = Kit.horizontal(ctx.context);
        state.setGravity(android.view.Gravity.CENTER_VERTICAL);
        state.addView(pull.open ? Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_pull_request)
            : Status.iconPill(ctx.context, "Merged", Status.Tone.PURPLE, R.drawable.ns_merge));
        android.widget.TextView wants = Brand.text(ctx.context, pull.author + " wants to merge " + pull.branch + " into " + pull.base,
            Brand.Style.SUBTITLE, Brand.MUTED);
        wants.setPadding(Brand.dp(ctx.context, 8), 0, 0, 0);
        state.addView(wants, new LinearLayout.LayoutParams(0, -2, 1));
        page.inset(state, 8);

        boolean allPassed = true;
        for (CheckRun check : pull.checkRuns) if (check.status != CheckStatus.PASSING) allPassed = false;
        page.add(Kit.sectionPreview(ctx.context, "Checks" + (pull.checkRuns.isEmpty() ? "" : allPassed ? " · all passed" : " · some failing")));
        Kit.Card checks = page.card();
        for (CheckRun check : pull.checkRuns) checks.add(checkRow(ctx, check));
        if (pull.checkRuns.isEmpty()) checks.add(new Kit.Row(ctx.context).title("No checks ran").build());

        page.add(Kit.sectionPreview(ctx.context, "Try it"));
        Kit.Card tryIt = page.card();
        if (pull.hasBuild) {
            tryIt.padded(Brand.text(ctx.context, "Install this pull request's build on your phone. It replaces the installed version until you go "
                + "back to the release.", Brand.Style.BODY, Brand.INK));
            tryIt.padded(later(Controls.primary(ctx.context, "Try this PR", R.drawable.ns_phone, () -> {})));
        } else {
            tryIt.padded(Brand.text(ctx.context, "No build yet: the checks have to pass first.", Brand.Style.BODY, Brand.INK));
            tryIt.padded(later(Controls.secondary(ctx.context, "Ask for a build", R.drawable.ns_refresh, () -> {})));
        }

        if (!pull.changes.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Changes summary"));
            Kit.Card changes = page.card();
            for (String[] change : pull.changes) changes.add(Kit.keyValue(ctx.context, change[0], change[1], false));
        }
        if (pull.body != null) {
            page.add(Kit.sectionPreview(ctx.context, "Description"));
            page.card().padded(Visuals.richText(ctx.context, pull.body));
        }
        comments(ctx, page, pull.commentList);
        page.add(Kit.previewFooter(ctx.context));
        page.add(Kit.footer(ctx.context, "Comment, Approve and Merge: " + Copy.AFTER_SIGN_IN.toLowerCase(Locale.ROOT) + "."));
        page.bottom(Controls.actionBar(ctx.context,
            later(Controls.secondary(ctx.context, "Comment", () -> {})),
            later(Controls.primary(ctx.context, "Approve", () -> {})),
            later(Controls.secondary(ctx.context, "Merge", () -> {}))));
        return page.root;
    }

    /**
     * The frame of a live detail page that has nothing to show yet: skeleton rows while it is
     * read, else why it is missing and a way to open it on the provider. Returns the page's root.
     */
    private static View liveMissing(Screen ctx, Kit.Page page, String what, String provider, String url) {
        liveNotes(ctx, page);
        if (ctx.data.liveLoading()) {
            page.inset(Kit.loading(ctx.context, 4), 16);
        } else {
            page.inset(Kit.empty(ctx.context, R.drawable.ns_eye, "Can't show this " + what,
                provider + " didn't send it. It may be private to another account, or it was deleted.",
                "Open on " + provider, () -> openGitHub(ctx, url)), 24);
        }
        return page.root;
    }

    /** A pull request (merge request) read from GitHub or GitLab. Writes happen on the provider's website. */
    private static View livePull(Screen ctx, Route route) {
        String provider = providerOfRepo(ctx, route.repo);
        boolean gitlab = "GitLab".equals(provider);
        Pull pull = ctx.data.pull(route.repo, route.number);
        String url = pull != null ? pull.url() : gitlab ? "https://gitlab.com/" + route.repo + "/-/merge_requests/" + route.number
            : "https://github.com/" + route.repo + "/pull/" + route.number;
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + route.number, openButton(ctx, url, provider)));
        if (pull == null) return liveMissing(ctx, page, gitlab ? "merge request" : "pull request", provider, url);
        headline(ctx, page, pull.repo, pull.title);
        LinearLayout state = Kit.horizontal(ctx.context);
        state.setGravity(android.view.Gravity.CENTER_VERTICAL);
        state.addView(pull.open ? Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_pull_request)
            : pull.merged ? Status.iconPill(ctx.context, "Merged", Status.Tone.PURPLE, R.drawable.ns_merge)
            : Status.pill(ctx.context, "Closed", Status.Tone.GRAY));
        String who = pull.author == null ? "" : pull.author;
        if (pull.branch != null && pull.base != null) {
            who += (who.isEmpty() ? "" : " · ") + pull.branch + " → " + pull.base;
        }
        if (pull.ago != null) who += (who.isEmpty() ? "" : " · ") + pull.ago;
        android.widget.TextView line = Brand.text(ctx.context, who, Brand.Style.SUBTITLE, Brand.MUTED);
        line.setPadding(Brand.dp(ctx.context, 8), 0, 0, 0);
        state.addView(line, new LinearLayout.LayoutParams(0, -2, 1));
        page.inset(state, 8);
        liveNotes(ctx, page);

        if (!pull.checkRuns.isEmpty() || pull.checks != CheckStatus.UNKNOWN) {
            String summary = pull.checks == CheckStatus.PASSING ? " · all passed" : pull.checks == CheckStatus.FAILING ? " · some failing"
                : pull.checks == CheckStatus.RUNNING ? " · running" : "";
            page.add(Kit.section(ctx.context, "Checks" + summary));
            Kit.Card checks = page.card();
            for (CheckRun check : pull.checkRuns) checks.add(checkRow(ctx, check));
            if (pull.checkRuns.isEmpty()) {
                checks.add(new Kit.Row(ctx.context).tile(checkIcon(pull.checks), checkColor(pull.checks))
                    .title(pull.checks == CheckStatus.NONE ? "No checks ran" : "Checks " + summary.replace(" · ", "")).build());
            }
        }
        if (pull.files > 0 || pull.additions > 0 || pull.deletions > 0) {
            page.add(Kit.section(ctx.context, "Changes"));
            Kit.Card changes = page.card();
            if (pull.files > 0) changes.add(Kit.keyValue(ctx.context, "Files changed", String.valueOf(pull.files), false));
            changes.add(Kit.keyValue(ctx.context, "Lines", "+" + pull.additions + " −" + pull.deletions, true));
        }
        if (pull.body != null) {
            page.add(Kit.section(ctx.context, "Description"));
            page.card().padded(Visuals.richText(ctx.context, pull.body));
        }
        comments(ctx, page, pull.commentList, false);
        page.add(Kit.footer(ctx.context, "Comment, review and merge on " + provider + ". Moksha shows what " + provider + " has."));
        page.bottom(Controls.actionBar(ctx.context,
            Controls.primary(ctx.context, "Open on " + provider, R.drawable.ns_external, () -> openGitHub(ctx, url))));
        return page.root;
    }

    /** An issue read from GitHub or GitLab. Comments happen on the provider's website. */
    private static View liveIssue(Screen ctx, Route route) {
        String provider = providerOfRepo(ctx, route.repo);
        boolean gitlab = "GitLab".equals(provider);
        Issue issue = ctx.data.issue(route.repo, route.number);
        String url = issue != null ? issue.url() : gitlab ? "https://gitlab.com/" + route.repo + "/-/issues/" + route.number
            : "https://github.com/" + route.repo + "/issues/" + route.number;
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + route.number, openButton(ctx, url, provider)));
        if (issue == null) return liveMissing(ctx, page, "issue", provider, url);
        headline(ctx, page, issue.repo, issue.title);
        LinearLayout pills = Kit.horizontal(ctx.context);
        pills.addView(issue.open ? Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_issue)
            : Status.pill(ctx.context, "Closed", Status.Tone.GRAY));
        for (String label : issue.labels) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(ctx.context, 6));
            pills.addView(labelPill(ctx, label), layout);
        }
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(ctx.context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(pills);
        page.inset(scroll, 8);
        String opened = (issue.author != null ? "Opened by " + issue.author : "Opened") + (issue.ago != null ? " · " + issue.ago : "");
        page.inset(Brand.text(ctx.context, opened, Brand.Style.SUBTITLE, Brand.MUTED), 6);
        liveNotes(ctx, page);
        if (issue.body != null) {
            page.add(Kit.section(ctx.context, "Description"));
            page.card().padded(Visuals.richText(ctx.context, issue.body));
        }
        comments(ctx, page, issue.commentList, false);
        page.add(Kit.footer(ctx.context, "Comment and close issues on " + provider + "."));
        page.bottom(Controls.actionBar(ctx.context,
            Controls.primary(ctx.context, "Comment on " + provider, R.drawable.ns_external, () -> openGitHub(ctx, url))));
        return page.root;
    }

    public static View issue(Screen ctx, Route route) {
        ctx.title("Issue");
        if (ctx.data.live()) return liveIssue(ctx, route);
        Issue issue = ctx.previews.on() ? ctx.data.issue(route.repo, route.number) : null;
        if (issue == null) return missing(ctx, "Issues", "https://github.com/" + route.repo + "/issues/" + route.number, route.number);
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + issue.number, githubButton(ctx, issue.url())));
        headline(ctx, page, issue.repo, issue.title);
        LinearLayout pills = Kit.horizontal(ctx.context);
        pills.addView(issue.open ? Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_issue)
            : Status.pill(ctx.context, "Closed", Status.Tone.GRAY));
        for (String label : issue.labels) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(ctx.context, 6));
            pills.addView(labelPill(ctx, label), layout);
        }
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(ctx.context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(pills);
        page.inset(scroll, 8);
        page.inset(Brand.text(ctx.context, "Opened by " + issue.author + (issue.fromAssistant ? " via Moksha Assistant" : "")
            + (issue.ago != null ? " · " + issue.ago : ""), Brand.Style.SUBTITLE, Brand.MUTED), 6);

        if (issue.body != null) {
            page.add(Kit.sectionPreview(ctx.context, "Report"));
            page.card().padded(Visuals.richText(ctx.context, issue.body));
        }
        if (!issue.environment.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Environment"));
            page.card().padded(Visuals.envGrid(ctx.context, issue.environment));
        }
        if (!issue.attachments.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Attachments"));
            Kit.Card card = page.card();
            for (String[] attachment : issue.attachments) {
                boolean image = attachment[0].endsWith(".png") || attachment[0].endsWith(".jpg");
                card.add(new Kit.Row(ctx.context).tile(image ? R.drawable.ns_image : R.drawable.ns_file, image ? Brand.TILE_RUNTIME : Brand.TILE_UPDATES)
                    .title(attachment[0]).subtitle(attachment[1]).build());
            }
        }
        if (issue.linkedPull > 0) {
            page.add(Kit.sectionPreview(ctx.context, "Timeline"));
            Pull linked = ctx.data.pull(issue.repo, issue.linkedPull);
            Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_pull_request, Brand.DOT_GREEN)
                .title("Linked PR #" + issue.linkedPull + (linked != null ? " " + linked.title : "")).chevron()
                .click(() -> ctx.push(Route.of(Route.Name.PullRequest).repo(issue.repo).number(issue.linkedPull)));
            if (linked != null) {
                row.subtitle(linked.author + (linked.ago != null ? " · " + linked.ago : "") + (linked.checks == CheckStatus.FAILING ? " · check failing" : ""));
            }
            page.card().add(row.build());
        }
        comments(ctx, page, issue.commentList);

        page.add(Kit.section(ctx.context, "Add a comment"));
        android.widget.EditText box = Controls.multiline(ctx.context, "Write a comment", "", 3, text -> {});
        box.setEnabled(false);
        page.inset(box, 0);
        LinearLayout right = Kit.horizontal(ctx.context);
        right.setGravity(android.view.Gravity.END);
        right.addView(later(Controls.smallPrimary(ctx.context, "Comment", () -> {})));
        page.inset(right, 8);
        Kit.Card agent = page.card();
        agent.add(new Kit.Row(ctx.context).tile(R.drawable.ns_bot, Brand.TILE_ASSISTANT).title("Assign to coding agent")
            .subtitle("claude-agent opens a pull request for you to review").enabled(false, Copy.AFTER_SIGN_IN).build());
        page.add(Kit.previewFooter(ctx.context));
        page.add(Kit.footer(ctx.context, "Comments and assignments: " + Copy.AFTER_SIGN_IN.toLowerCase(Locale.ROOT) + "."));
        page.add(Kit.space(ctx.context, 24));
        return page.root;
    }
}
