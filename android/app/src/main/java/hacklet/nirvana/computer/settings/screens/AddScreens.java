package hacklet.nirvana.computer.settings.screens;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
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
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.ui.Ui;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Adding an applet (AddApplet and its steps: choose an applet, choose a version, checking), the
 * review before anything installs (InstallReview) and the installed confirmation (InstallDone),
 * plan 7.2. The host drives the flow: {@code Shell} hands its commands to {@code SettingsApp},
 * which calls the entry points here. What each command means and which event each button sends
 * is ported one to one from {@code ui/AddFlow} and {@code ui/Review}; only the presentation is new.
 *
 * <p>The steps are AddApplet routes on the Applets tab: no filter for the repository page, then
 * {@link #PICK}, {@link #VERSION} and {@link #CHECKING}. Their state lives in {@link Flow}, so a
 * rebuild (a host refresh, a font change) shows the same step.
 */
public final class AddScreens {
    private AddScreens() {}

    static final String PICK = "pick", VERSION = "version", CHECKING = "checking";
    /** "Your repositories" shows this many rows, and this many more per "Show more". */
    static final int REPO_STEP = 8;

    /** The flow's state: what {@code AddFlow} and {@code Review} kept in fields. */
    public static final class Flow {
        String input = "";
        boolean busy;
        String error;
        /** The applet to go straight to when its repository lists several. */
        String preferred;
        JSONObject repository, chosen;
        String selected;
        boolean prereleases, fromPick;
        String checkingName, checkingVersion;
        /** The applets checked on the pick step, in list order. */
        final List<JSONObject> checked = new ArrayList<>();
        /** Checked applets still to add after this one, and the repository they come from. */
        final List<JSONObject> queue = new ArrayList<>();
        String queueRepository;
        /** The "Your repositories" filter, and how many of the matches show. */
        String repoQuery = "";
        int repoLimit = REPO_STEP;
        /** Plain updates "Update all" still has to review, as launcher entries' ids and names. */
        final List<String[]> updates = new ArrayList<>();

        JSONObject review;
        boolean answered, awaitingTrust, eraseOnReplace = true, separate = true;
        /** How the accepted review changed the applet: "reinstall", "erase" (a replacement that erased the old data, so a new applet) or null. */
        String accepted;
        /** The applet whose new install asked for a separate sign-in, applied once it is installed. */
        String separatePending;
        JSONObject installed;
        /** The installed applet got its own sign-in, so InstallDone offers to sign in to its sites. */
        boolean installedSeparate;
    }

    // -----------------------------------------------------------------------------------------
    // Moving between steps

    private static Route add() { return Route.of(Route.Name.AddApplet); }

    private static Route add(String step) { return Route.of(Route.Name.AddApplet).filter(step); }

    private static boolean has(Screen ctx, Route route) { return ctx.nav.has(Nav.Tab.APPLETS, route::equals); }

    /** Shows a step on the Applets tab: rebuilt in place when on top, otherwise moved to the top. */
    static void step(Screen ctx, Route route) {
        if (ctx.nav.tab() == Nav.Tab.APPLETS && ctx.nav.top().equals(route)) {
            ctx.refresh();
            return;
        }
        ctx.nav.drop(Nav.Tab.APPLETS, route::equals);
        ctx.nav.open(Nav.Tab.APPLETS, route);
    }

    static void remove(Screen ctx, Route route) { ctx.nav.drop(Nav.Tab.APPLETS, route::equals); }

    /** Opens the repository page, optionally filled in and aimed at one applet of it. */
    public static void open(Screen ctx, String prefill, String appletId) {
        Flow flow = ctx.flow;
        flow.input = prefill == null ? "" : prefill;
        flow.preferred = appletId;
        flow.error = null;
        flow.busy = false;
        step(ctx, add());
        if (prefill != null) find(ctx);
    }

    /** Asks the host for another version of an installed GitHub or GitLab applet; GitLab's comes as "gitlab:group/project". */
    public static void changeVersion(Screen ctx, String repository, String appletId) {
        if (repository == null) return;
        ctx.flow.queue.clear();
        open(ctx, repository, appletId);
    }

    private static boolean finding(Screen ctx) { return ctx.flow.busy && has(ctx, add()); }

    /** A host error while the repository page is finding becomes the page's error box. */
    public static boolean error(Screen ctx, String message) {
        remove(ctx, add(CHECKING));
        ctx.flow.updates.clear();
        if (!finding(ctx)) return false;
        ctx.flow.busy = false;
        ctx.flow.error = message;
        step(ctx, add());
        return true;
    }

    /**
     * Progress the flow shows itself: "Reading…" while finding, and "Downloading NAME VERSION…"
     * as the checking step. Returns false for messages the shell shows as a dialog.
     */
    public static boolean progress(Screen ctx, String message) {
        if (message == null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> remove(ctx, add(CHECKING)));
            return true;
        }
        if (message.startsWith("Reading ") && has(ctx, add())) return true;
        if (message.startsWith("Downloading ")) {
            String rest = message.substring("Downloading ".length()).replaceAll("[….]+$", "");
            int space = rest.lastIndexOf(' ');
            ctx.flow.checkingName = space < 0 ? rest : rest.substring(0, space);
            ctx.flow.checkingVersion = space < 0 ? null : rest.substring(space + 1);
            step(ctx, add(CHECKING));
            return true;
        }
        return false;
    }

    public static void repositoryApplets(Screen ctx, JSONObject command) {
        Flow flow = ctx.flow;
        flow.busy = false;
        flow.error = null;
        flow.repository = command;
        JSONArray applets = command.optJSONArray("applets");
        if (applets == null || applets.length() == 0) {
            flow.error = Ui.str(command, "note") != null ? command.optString("note") : "This repository has no applets built with Hacklet.";
            step(ctx, add());
            return;
        }
        if (has(ctx, add())) step(ctx, add());
        JSONObject match = null;
        for (int i = 0; i < applets.length(); i++) {
            if (applets.optJSONObject(i).optString("appletId").equals(flow.preferred)) match = applets.optJSONObject(i);
        }
        if (match == null && applets.length() == 1) match = applets.optJSONObject(0);
        if (match != null) {
            flow.fromPick = false;
            choose(ctx, match);
        } else {
            flow.checked.clear();
            flow.checked.add(applets.optJSONObject(0));
            step(ctx, add(PICK));
        }
    }

    /** Closes every step of the add flow, after a review or an install. */
    static void finish(Screen ctx) {
        ctx.nav.drop(Nav.Tab.APPLETS, route -> route.name == Route.Name.AddApplet && route.filter != null);
        remove(ctx, add());
    }

    private static void cancel(Screen ctx) {
        // Back from the versions to the applet picker keeps the host's flow and its candidates.
        if (ctx.nav.top().equals(add(VERSION)) && ctx.flow.fromPick) {
            ctx.back();
            return;
        }
        ctx.actions.cancelFlow();
        ctx.flow.queue.clear();
        ctx.nav.drop(Nav.Tab.APPLETS, route -> route.name == Route.Name.AddApplet && route.filter != null);
    }

    private static void leaveAdd(Screen ctx) {
        Flow flow = ctx.flow;
        if (flow.busy) ctx.actions.cancelFlow();
        flow.busy = false;
        flow.error = null;
        flow.input = "";
        flow.preferred = null;
        flow.repoQuery = "";
        flow.repoLimit = REPO_STEP;
        flow.queue.clear();
        remove(ctx, add());
    }

    /** Android Back on a flow screen runs its own leave action; false for any other screen. */
    public static boolean back(Screen ctx) {
        Route top = ctx.nav.top();
        switch (top.name) {
            case AddApplet:
                if (top.filter == null) leaveAdd(ctx);
                else cancel(ctx);
                return true;
            case InstallReview:
            case UpdateReview:
                answer(ctx, false);
                return true;
            case InstallDone:
                done(ctx);
                return true;
            default:
                return false;
        }
    }

    // -----------------------------------------------------------------------------------------
    // AddApplet: the repository page

    public static View addApplet(Screen ctx, Route route) {
        if (PICK.equals(route.filter)) return ctx.flow.repository == null ? null : pick(ctx);
        if (VERSION.equals(route.filter)) return ctx.flow.chosen == null ? null : version(ctx);
        if (CHECKING.equals(route.filter)) return checking(ctx);
        Flow flow = ctx.flow;
        Context context = ctx.context;
        ctx.title("Add applet");
        Kit.Page page = new Kit.Page(context, Kit.bar(context, ctx.backLabel(), () -> leaveAdd(ctx), "Add applet"));

        page.add(Kit.section(context, "From a repository"));
        View submit = Controls.primary(context, flow.error == null ? "Find applet" : "Try again", () -> find(ctx));
        submit.setEnabled(!flow.busy && !flow.input.trim().isEmpty());
        TextInputLayout field = Controls.repositoryField(context, flow.input,
            "Enter owner/repo, or paste a GitHub or GitLab link to a repository, folder or release.", value -> {
                flow.input = value;
                submit.setEnabled(!flow.busy && !value.trim().isEmpty());
            });
        EditText edit = field.getEditText();
        field.setPlaceholderText("owner/repository");
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setImeOptions(EditorInfo.IME_ACTION_GO);
        edit.setSelection(flow.input.length());
        edit.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            find(ctx);
            return true;
        });
        field.setEnabled(!flow.busy);
        if (flow.error != null) field.setBoxStrokeColor(Brand.DANGER);
        page.inset(field, 0);

        if (flow.error != null) {
            page.inset(Status.note(context, Status.Note.ERROR, "Couldn't load this repository.", flow.error), 12);
        } else if (flow.busy) {
            page.inset(Kit.spinnerLine(context, "Finding applets…"), 8);
        }

        if (flow.error != null) {
            page.inset(Controls.pair(context, submit,
                Controls.secondary(context, "Back", () -> leaveAdd(ctx))), 16);
        } else if (!flow.busy) {
            page.add(Controls.block(context, submit, 16));
        }

        if (!flow.busy) {
            if (hacklet.nirvana.computer.git.Accounts.any()) ownRepositories(ctx, page);

            page.add(Kit.section(context, "Other ways"));
            Kit.Card other = page.card();
            other.add(new Kit.Row(context).tile(R.drawable.ns_file, Brand.TILE_APPLETS).title("Add from file")
                .subtitle("Choose a .bundle.json or .zip file from your phone.").subtitleLines(3).chevron()
                .click(ctx.actions::pickFile).build());
            other.add(new Kit.Row(context).tile(R.drawable.ns_folder, Brand.TILE_APPLETS).title("Add from folder")
                .subtitle("Choose a folder with a built applet.").subtitleLines(3).chevron()
                .click(ctx.actions::pickFolder).build());
            other.add(new Kit.Row(context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY).title("Browse repositories")
                .subtitle("Opens Factory").chevron()
                .click(() -> ctx.open(Nav.Tab.FACTORY, Route.of(Route.Name.Factory))).build());

            // Keyed by what the flow takes ("owner/name" or "gitlab:group/project"); the row shows the plain name.
            Map<String, String> before = new LinkedHashMap<>(), shown = new LinkedHashMap<>();
            for (JSONObject entry : ctx.ui().entries()) {
                String repo = Ui.str(entry, "repository");
                if (repo == null) continue;
                String input = Ui.repositoryInput(Ui.str(entry, "sourceKind"), repo);
                before.merge(input, entry.optString("name"), (a, b) -> a + ", " + b);
                shown.put(input, repo);
            }
            if (!before.isEmpty()) {
                page.add(Kit.section(context, "Previous repositories"));
                Kit.Card card = page.card();
                for (Map.Entry<String, String> item : before.entrySet()) {
                    card.add(new Kit.Row(context).icon(R.drawable.ns_branch, Brand.MUTED).title(shown.get(item.getKey())).subtitle(item.getValue())
                        .chevron().click(() -> {
                            flow.input = item.getKey();
                            flow.preferred = null;
                            find(ctx);
                        }).build());
                }
            }
        }
        page.add(Kit.footer(context, "You can check what each applet can access before you install it."));
        return page.root;
    }

    /**
     * The signed-in accounts' own repositories, private ones included: a filter, the matches
     * {@link #REPO_STEP} at a time, and a tap finds the applets in one.
     */
    private static void ownRepositories(Screen ctx, Kit.Page page) {
        Context context = ctx.context;
        Flow flow = ctx.flow;
        page.add(Kit.section(context, "Your repositories"));
        List<hacklet.nirvana.computer.settings.data.Models.Repo> repos = ctx.data.ownRepos();
        if (repos == null) {
            page.inset(Kit.spinnerLine(context, "Loading your repositories…"), 0);
            return;
        }
        if (repos.isEmpty()) {
            page.inset(Status.note(context, Status.Note.INFO, null, "No repositories found in your Git accounts."), 0);
            return;
        }
        LinearLayout rows = Kit.vertical(context);
        Controls.SearchField filter = Controls.search(context, "Filter your repositories", query -> {
            flow.repoQuery = query == null ? "" : query;
            flow.repoLimit = REPO_STEP;
            fillRepositories(ctx, rows, repos);
        });
        filter.input.setText(flow.repoQuery);
        filter.input.setSelection(flow.repoQuery.length());
        if (repos.size() > REPO_STEP) page.inset(filter, 0);
        page.add(rows);
        fillRepositories(ctx, rows, repos);
    }

    private static void fillRepositories(Screen ctx, LinearLayout rows, List<hacklet.nirvana.computer.settings.data.Models.Repo> repos) {
        Context context = ctx.context;
        Flow flow = ctx.flow;
        rows.removeAllViews();
        String query = flow.repoQuery.trim().toLowerCase(Locale.ROOT);
        List<hacklet.nirvana.computer.settings.data.Models.Repo> matches = new ArrayList<>();
        for (hacklet.nirvana.computer.settings.data.Models.Repo repo : repos) {
            if (query.isEmpty() || repo.fullName.toLowerCase(Locale.ROOT).contains(query)) matches.add(repo);
        }
        if (matches.isEmpty()) {
            rows.addView(Brand.text(context, "No repositories match.", Brand.Style.BODY, Brand.MUTED), Kit.margins(context, 20, 8, 8));
            return;
        }
        Kit.Card card = new Kit.Card(context);
        int count = Math.min(flow.repoLimit, matches.size());
        for (int i = 0; i < count; i++) {
            hacklet.nirvana.computer.settings.data.Models.Repo repo = matches.get(i);
            boolean gitlab = "GitLab".equals(repo.provider);
            boolean open = repo.visibility == null || "Public".equalsIgnoreCase(repo.visibility);
            String detail = repo.provider + (repo.visibility == null ? "" : " · " + repo.visibility);
            card.add(new Kit.Row(context).icon(open ? R.drawable.ns_branch : R.drawable.ns_lock, Brand.MUTED).title(repo.fullName)
                .subtitle(detail).chevron().click(() -> {
                    flow.input = Ui.repositoryInput(gitlab ? "gitlab" : "github", repo.fullName);
                    flow.preferred = null;
                    find(ctx);
                }).build());
        }
        if (matches.size() > count) {
            card.add(new Kit.Row(context).title("Show more").subtitle((matches.size() - count) + " more").click(() -> {
                flow.repoLimit += REPO_STEP;
                fillRepositories(ctx, rows, repos);
            }).build());
        }
        rows.addView(card, Kit.margins(context, Brand.CARD_MARGIN, 0, 0));
    }

    private static void find(Screen ctx) {
        Flow flow = ctx.flow;
        String value = flow.input.trim();
        if (value.isEmpty()) return;
        flow.busy = true;
        flow.error = null;
        step(ctx, add());
        ctx.actions.addFromRepository(value);
    }

    // -----------------------------------------------------------------------------------------
    // Choose applets: a repository with several

    private static View pick(Screen ctx) {
        Flow flow = ctx.flow;
        Context context = ctx.context;
        ctx.title("Choose applets");
        Kit.Page page = new Kit.Page(context, Kit.bar(context, ctx.backLabel(), () -> cancel(ctx), "Choose applets"));
        String repo = flow.repository.optString("repository");
        page.column.addView(Brand.text(context, repo + " has several applets. Choose the ones you want. You'll review each separately.",
            Brand.Style.BODY, Brand.MUTED), Kit.margins(context, 20, 8, 0));
        page.column.addView(Kit.space(context, 12));
        Kit.Card card = page.card();
        JSONArray applets = flow.repository.optJSONArray("applets");
        for (int i = 0; i < applets.length(); i++) {
            JSONObject applet = applets.optJSONObject(i);
            String detail = "Folder: /" + applet.optString("path").replaceFirst("^\\.?/?", "")
                + (Ui.str(applet, "version") != null ? " · latest " + applet.optString("version") : "");
            if (Ui.str(applet, "installed") != null) detail += " · installed " + applet.optString("installed");
            String name = applet.optString("name");
            card.add(Controls.checkboxRow(context, Visuals.appletTile(context, name, null, null, 40, false, false), 40, name, detail,
                checked(flow, applet), true, on -> {
                    flow.checked.removeIf(item -> item == applet);
                    if (on) flow.checked.add(applet);
                    sortChecked(flow, applets);
                    ctx.refresh();
                }));
        }
        int count = flow.checked.size();
        String label = count == 0 ? "Choose an applet" : count == 1 ? "Continue with " + flow.checked.get(0).optString("name")
            : "Continue with " + count + " applets";
        View next = Controls.primary(context, label, () -> {
            flow.fromPick = true;
            flow.queue.clear();
            flow.queue.addAll(flow.checked.subList(1, flow.checked.size()));
            flow.queueRepository = flow.input.trim().isEmpty() ? Ui.repositoryInput(provider(flow.repository), repo) : flow.input.trim();
            choose(ctx, flow.checked.get(0));
        });
        next.setEnabled(count > 0);
        page.bottom(Controls.actionBar(context, next));
        return page.root;
    }

    private static boolean checked(Flow flow, JSONObject applet) {
        for (JSONObject item : flow.checked) if (item == applet) return true;
        return false;
    }

    private static void sortChecked(Flow flow, JSONArray applets) {
        List<JSONObject> ordered = new ArrayList<>();
        for (int i = 0; i < applets.length(); i++) if (checked(flow, applets.optJSONObject(i))) ordered.add(applets.optJSONObject(i));
        flow.checked.clear();
        flow.checked.addAll(ordered);
    }

    // -----------------------------------------------------------------------------------------
    // Choose a version

    private static void choose(Screen ctx, JSONObject applet) {
        Flow flow = ctx.flow;
        flow.chosen = applet;
        flow.prereleases = false;
        flow.selected = defaultVersion(applet);
        step(ctx, add(VERSION));
    }

    private static String defaultVersion(JSONObject applet) {
        if (Ui.str(applet, "version") != null) return applet.optString("version");
        JSONArray versions = applet.optJSONArray("versions");
        for (int i = 0; versions != null && i < versions.length(); i++) {
            JSONObject version = versions.optJSONObject(i);
            if (version.optBoolean("compatible")) return version.optString("version");
        }
        return null;
    }

    private static View version(Screen ctx) {
        Flow flow = ctx.flow;
        Context context = ctx.context;
        JSONObject applet = flow.chosen;
        String name = applet.optString("name"), installed = Ui.str(applet, "installed"), latest = Ui.str(applet, "version");
        JSONArray versions = applet.optJSONArray("versions");
        int count = versions == null ? 0 : versions.length();
        boolean anyPrerelease = false;
        for (int i = 0; i < count; i++) anyPrerelease |= versions.optJSONObject(i).optBoolean("prerelease");

        ctx.title("Choose a version");
        Kit.Page page = new Kit.Page(context, Kit.bar(context, ctx.backLabel(), () -> cancel(ctx), "Choose a version"));
        String releases = count == 1 ? "1 release" : count + " releases";
        if ("branch".equals(applet.optString("channel"))) releases = "Branch build";
        String repo = flow.repository == null ? "" : flow.repository.optString("repository");
        page.add(Kit.hero(context, Visuals.appletTile(context, name, null, null, 64, false, false), 64, name,
            ("gitlab".equals(provider(flow.repository)) ? "gitlab.com/" : "github.com/") + repo + "\n" + (installed != null ? "Installed · " + installed + " · " + releases : releases), null));
        String note = Ui.str(applet, "note") != null ? applet.optString("note") : flow.repository == null ? null : Ui.str(flow.repository, "note");
        if (note != null) page.inset(Status.note(context, Status.Note.INFO, null, note), 8);

        page.add(Kit.section(context, "branch".equals(applet.optString("channel")) ? "Branch build" : "Releases"));
        Kit.Card card = page.card();
        if (anyPrerelease) {
            card.add(Controls.switchRow(context, 0, 0, "Show pre-releases", null, flow.prereleases, null, on -> {
                flow.prereleases = on;
                ctx.refresh();
            }));
        }
        for (int i = 0; i < count; i++) {
            JSONObject candidate = versions.optJSONObject(i);
            String version = candidate.optString("version");
            boolean compatible = candidate.optBoolean("compatible"), prerelease = candidate.optBoolean("prerelease");
            if (prerelease && !flow.prereleases && !version.equals(installed)) continue;
            LinearLayout pills = Kit.horizontal(context);
            if (version.equals(latest)) addPill(context, pills, "Latest", Status.Tone.BLUE);
            if (version.equals(installed)) addPill(context, pills, "Current", Status.Tone.GREEN);
            if (prerelease) addPill(context, pills, "Pre-release", Status.Tone.AMBER);
            if (!compatible) addPill(context, pills, "Can't run", Status.Tone.RED);
            List<String> details = new ArrayList<>();
            String date = Ui.isoDate(Ui.str(candidate, "publishedAt"));
            if (date != null) details.add(date);
            if (Ui.str(candidate, "notes") != null) details.add(candidate.optString("notes"));
            if (!compatible && Ui.str(candidate, "note") != null) details.add(candidate.optString("note"));
            boolean selected = version.equals(flow.selected);
            Kit.RowLayout row = new Kit.Row(context).leading(radio(context, selected, compatible), 22).title(version)
                .subtitle(details.isEmpty() ? null : String.join(" · ", details)).subtitleLines(3)
                .below(pills.getChildCount() == 0 ? null : pills).enabled(compatible, compatible ? null : "Can't run")
                .role("android.widget.RadioButton", selected).click(() -> {
                    flow.selected = version;
                    ctx.refresh();
                }).build();
            Controls.stateDescription(row, selected ? "Selected" : "Not selected");
            card.add(row);
        }
        if (count == 0) card.padded(Brand.text(context, "This version comes from the selected Git branch.", Brand.Style.BODY, Brand.MUTED));

        String label;
        String selected = flow.selected;
        if (selected != null && selected.equals(installed)) {
            label = "Reinstall " + selected;
        } else if (selected != null && installed != null && Ui.compareVersions(selected, installed) < 0) {
            page.inset(Status.note(context, Status.Note.WARN, null, "Older versions may not work with data saved by " + installed + "."), 16);
            label = "Downgrade to " + selected;
        } else {
            label = selected != null ? "Review version " + selected : "Check and review";
        }
        String appletId = applet.optString("appletId");
        View go = Controls.primary(context, label, () -> ctx.actions.chooseCandidate(appletId, selected));
        go.setEnabled(selected != null || count == 0);
        page.bottom(Controls.actionBar(context, go));
        return page.root;
    }

    private static void addPill(Context context, LinearLayout pills, String text, Status.Tone tone) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
        if (pills.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 6));
        layout.topMargin = Brand.dp(context, 4);
        pills.addView(Status.pill(context, text, tone), layout);
    }

    /** The radio circle of {@code Controls.radioRow}, for rows that need more than a title and subtitle. */
    static View radio(Context context, boolean selected, boolean enabled) {
        View circle = new View(context);
        GradientDrawable ring = Brand.oval(Brand.CARD);
        ring.setStroke(Brand.dp(context, selected ? 6 : 1.5f), selected ? Brand.ACCENT : (enabled ? Brand.MUTED : Brand.FAINT));
        circle.setBackground(ring);
        return circle;
    }

    // -----------------------------------------------------------------------------------------
    // Checking

    private static View checking(Screen ctx) {
        Flow flow = ctx.flow;
        Context context = ctx.context;
        String name = flow.checkingName == null ? "the applet" : flow.checkingName;
        String title = name + (flow.checkingVersion != null ? " " + flow.checkingVersion : "");
        ctx.title("Checking");
        Kit.Page page = new Kit.Page(context, Kit.bar(context, ctx.backLabel(), () -> cancel(ctx), "Checking"));
        page.add(Kit.hero(context, Visuals.appletTile(context, name, null, null, 72, false, false), 72, "Checking " + title,
            "Moksha checks the downloaded files before you review permissions.", null));
        List<Visuals.Step> steps = new ArrayList<>();
        steps.add(new Visuals.Step("Downloading the build", null, Visuals.StepState.ACTIVE));
        steps.add(new Visuals.Step("Verifying files", null, Visuals.StepState.PENDING));
        steps.add(new Visuals.Step("Preparing the review", null, Visuals.StepState.PENDING));
        page.column.addView(Kit.space(context, 16));
        page.card().padded(Visuals.timeline(context, steps));
        page.inset(Status.note(context, Status.Note.GRAY, R.drawable.ns_shield, null, "You decide whether to install after the checks finish."), 16);
        page.bottom(Controls.actionBar(context, Controls.secondary(context, "Cancel", () -> cancel(ctx))));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // InstallReview

    /** The host asks for a review: an update opens UpdateReview, anything else InstallReview. */
    public static void review(Screen ctx, JSONObject command) {
        Flow flow = ctx.flow;
        flow.review = command;
        flow.answered = false;
        flow.awaitingTrust = !"blocked".equals(kind(command));
        flow.eraseOnReplace = true;
        flow.accepted = null;
        flow.separate = separateByDefault(ctx, command);
        ctx.nav.drop(Nav.Tab.APPLETS, route -> route.name == Route.Name.InstallReview || route.name == Route.Name.UpdateReview
            || route.name == Route.Name.InstallDone);
        step(ctx, Route.of("update".equals(kind(command)) ? Route.Name.UpdateReview : Route.Name.InstallReview));
        if (flow.awaitingTrust) showTrustPolicy(ctx, command);
    }

    /** "github", "gitlab" or null: where a host command (a repository listing or a review) comes from. */
    private static String provider(JSONObject command) {
        if (command == null) return null;
        String provider = Ui.str(command, "provider");
        if (provider != null) return provider.toLowerCase(Locale.ROOT);
        String label = Ui.providerOf(Ui.str(command, "sourceLabel"));
        return label == null ? null : label.toLowerCase(Locale.ROOT);
    }

    /**
     * The repository a review comes from. A GitLab source label can't tell the project from the
     * applet's folder, so the listing the flow found it in names the project when they agree.
     */
    private static String repository(Screen ctx, JSONObject review) {
        String repo = Ui.repositoryOf(review.optString("sourceLabel"));
        JSONObject listing = ctx.flow.repository;
        if (repo != null && "gitlab".equals(provider(review)) && "gitlab".equals(provider(listing))) {
            String project = Ui.str(listing, "repository");
            if (project != null && (repo.equals(project) || repo.startsWith(project + "/"))) return project;
        }
        return repo;
    }

    /** Consent applies to this review only. Continue never installs the build. */
    private static void showTrustPolicy(Screen ctx, JSONObject review) {
        Context context = ctx.context;
        String repo = repository(ctx, review);
        String provider = Ui.providerOf(review.optString("sourceLabel"));
        LinearLayout body = Kit.vertical(context);
        int inset = Brand.dp(context, 20);
        body.setPadding(inset, 0, inset, 0);

        LinearLayout source = Kit.horizontal(context);
        source.setGravity(Gravity.CENTER_VERTICAL);
        source.setBackground(Brand.rounded(context, Brand.PAGE, Brand.CARD_RADIUS));
        int pad = Brand.dp(context, 14);
        source.setPadding(pad, pad, pad, pad);
        int size = Brand.dp(context, 26);
        int icon = repo == null ? R.drawable.ns_file : R.drawable.ns_branch;
        source.addView(Brand.icon(context, icon, Brand.ACCENT), new LinearLayout.LayoutParams(size, size));
        LinearLayout details = Kit.vertical(context);
        details.setPadding(Brand.dp(context, 12), 0, 0, 0);
        details.addView(Brand.text(context, title(review), Brand.Style.BODY_STRONG, Brand.INK));
        details.addView(Brand.text(context, repo == null ? "Local file" : provider != null ? repo + " · " + provider : repo,
            Brand.Style.SUBTITLE, Brand.MUTED));
        source.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(source, Kit.margins(context, 0, 6, 16));

        String origin = repo == null ? "Moksha can't check this applet for updates. Add a newer file to update it."
            : review.optBoolean("private") ? "From your private repository " + repo + (provider != null ? " on " + provider : "") + "." : null;
        if (origin != null) body.addView(Brand.text(context, origin, Brand.Style.BODY, Brand.MUTED), Kit.margins(context, 0, 0, 12));

        String policy = repo == null
            ? "Only install this applet if you trust its developers and whoever shared the file."
            : "Only install this applet if you trust the developers of this repository.";
        body.addView(Brand.text(context, policy, Brand.Style.BODY_STRONG, Brand.INK));
        body.addView(Brand.text(context, "This applet can read private data and act on your behalf on sites you allow. "
            + "It may share data with its developers. You can review its access next.", Brand.Style.BODY, Brand.MUTED),
            Kit.margins(context, 0, 8, 20));

        View next = Controls.primary(context, "Continue", null);
        View cancel = Controls.text(context, "Cancel", null);
        body.addView(next, Kit.margins(context, 0, 0, 6));
        body.addView(cancel, Kit.margins(context, 0, 0, 0));
        var sheet = Sheets.show(context, "Before you install", body);
        next.setOnClickListener(v -> {
            if (ctx.flow.review == review) ctx.flow.awaitingTrust = false;
            sheet.dismiss();
        });
        cancel.setOnClickListener(v -> sheet.cancel());
        sheet.setOnDismissListener(dialog -> {
            if (ctx.flow.review == review && ctx.flow.awaitingTrust) answer(ctx, false);
        });
    }

    /**
     * A new applet keeps a separate sign-in unless an installed applet comes from the same
     * publisher (the same GitHub owner), which the user already trusts with their sign-ins.
     */
    private static boolean separateByDefault(Screen ctx, JSONObject review) {
        String owner = owner(repository(ctx, review));
        if (owner == null) return true;
        String id = review.optString("appletId");
        for (Applet applet : ctx.data.applets()) {
            if (!applet.id.equals(id) && owner.equalsIgnoreCase(owner(applet.repository))) return false;
        }
        return true;
    }

    private static String owner(String repository) {
        if (repository == null) return null;
        int slash = repository.indexOf('/');
        return slash <= 0 ? null : repository.substring(0, slash);
    }

    static String kind(JSONObject review) {
        JSONObject outcome = review.optJSONObject("outcome");
        return outcome == null ? "install" : outcome.optString("kind");
    }

    static void answer(Screen ctx, boolean accept) {
        Flow flow = ctx.flow;
        if (flow.answered || flow.review == null || (accept && flow.awaitingTrust)) return;
        flow.answered = true;
        JSONObject review = flow.review;
        String kind = kind(review);
        String replace = accept && "replace".equals(kind) ? (flow.eraseOnReplace ? "erase" : "keep") : null;
        flow.accepted = !accept ? null : "erase".equals(replace) ? "erase" : "reinstall".equals(kind) ? "reinstall" : null;
        flow.separatePending = accept && asksSignIn(flow, kind) && flow.separate && ctx.actions.separateSignInAvailable()
            ? review.optString("appletId") : null;
        if (!accept) {
            flow.queue.clear();
            flow.updates.clear();
        }
        if (!"blocked".equals(kind) || !accept) ctx.actions.reviewDecision(review.optString("reviewId"), accept, replace);
        ctx.nav.drop(Nav.Tab.APPLETS, route -> route.name == Route.Name.InstallReview || route.name == Route.Name.UpdateReview);
        finish(ctx);
    }

    /** A new applet chooses its sign-in: a first install, or a replacement that erases the old data. */
    private static boolean asksSignIn(Flow flow, String kind) {
        return "install".equals(kind) || ("replace".equals(kind) && flow.eraseOnReplace);
    }

    static String name(JSONObject review) { return review.optString("name"); }

    static String version(JSONObject review) { return Ui.str(review, "version"); }

    static String title(JSONObject review) { return name(review) + (version(review) != null ? " " + version(review) : ""); }

    static List<String> origins(JSONObject review) { return Ui.strings(review.optJSONArray("origins")); }

    static List<String> services(JSONObject review) {
        JSONObject capabilities = review.optJSONObject("capabilities");
        return capabilities == null ? new ArrayList<>() : Ui.strings(capabilities.optJSONArray("services"));
    }

    static boolean storage(JSONObject review) {
        JSONObject capabilities = review.optJSONObject("capabilities");
        return capabilities != null && capabilities.optBoolean("storage");
    }

    public static View installReview(Screen ctx, Route route) {
        Flow flow = ctx.flow;
        JSONObject review = flow.review;
        if (review == null) return null;
        Context context = ctx.context;
        String kind = kind(review);
        JSONObject outcome = review.optJSONObject("outcome");
        ctx.title("Review");
        Kit.Page page = new Kit.Page(context, Kit.flowBar(context, "Cancel", () -> answer(ctx, false), null, null));
        if ("blocked".equals(kind)) return blocked(ctx, page, review, outcome);

        page.add(identity(ctx, review));
        String lead;
        switch (kind) {
            case "reinstall": lead = "You already have this version. Reinstalling keeps your data."; break;
            case "downgrade": lead = "You have " + outcome.optString("from") + ". The older version may not be able to read your saved data."; break;
            case "replace": lead = null; break;
            default: lead = "Check what " + name(review) + " can access before you install it.";
        }
        if (lead != null) page.column.addView(Brand.text(context, lead, Brand.Style.BODY, Brand.MUTED), Kit.margins(context, 20, 4, 0));
        if ("replace".equals(kind)) replace(ctx, page, review, outcome);
        else page.inset(Status.note(context, Status.Note.GRAY, R.drawable.ns_shield, null, summary(review)), 12);

        publisher(ctx, page, review);
        websites(ctx, page, origins(review));
        if (asksSignIn(flow, kind)) signIn(ctx, page, review);
        capabilities(ctx, page, services(review), storage(review));
        warnings(ctx, page, review);
        notes(ctx, page, review);
        identityAndSource(ctx, page, review);

        View accept;
        View cancel = Controls.secondary(context, "Cancel", () -> answer(ctx, false));
        switch (kind) {
            case "reinstall": accept = Controls.primary(context, "Reinstall", () -> answer(ctx, true)); break;
            case "downgrade": accept = Controls.primary(context, "Downgrade", () -> answer(ctx, true)); break;
            case "replace":
                accept = flow.eraseOnReplace ? Controls.danger(context, "Replace and erase", () -> answer(ctx, true))
                    : Controls.primary(context, "Replace and keep", () -> answer(ctx, true));
                break;
            default: accept = Controls.primary(context, "Install", () -> answer(ctx, true));
        }
        if (!"replace".equals(kind)) page.add(Kit.footer(context, "To uninstall later, touch and hold the applet in Applets."));
        page.bottom(Controls.actionBar(context, cancel, accept));
        return page.root;
    }

    /** The tile, name and "Version 1.2.0 · from github.com/owner/name". */
    static View identity(Screen ctx, JSONObject review) {
        Context context = ctx.context;
        String detail = (version(review) != null ? "Version " + version(review) + " · " : "") + Ui.sourceText(review.optString("sourceLabel"));
        return Kit.hero(context, Visuals.appletTile(context, name(review), null, null, 64, false, false), 64, name(review), detail, null);
    }

    /** "Runs on 2 websites · uses 1 outside service · keeps data on this phone". */
    private static String summary(JSONObject review) {
        List<String> parts = new ArrayList<>();
        List<String> origins = origins(review);
        int sites = origins.size();
        parts.add("Runs on " + (sites == 1 ? Ui.host(origins.get(0)) : sites + " websites"));
        int count = services(review).size();
        if (count > 0) parts.add("uses " + (count == 1 ? "1 outside service" : count + " outside services"));
        if (storage(review)) parts.add("keeps data on this phone");
        return String.join(" · ", parts);
    }

    /** Who published it and whether its files check out. */
    static void publisher(Screen ctx, Kit.Page page, JSONObject review) {
        Context context = ctx.context;
        String repo = Ui.repositoryOf(review.optString("sourceLabel"));
        String publisher = Ui.str(review, "publisher") != null ? review.optString("publisher") : repo;
        page.add(Kit.section(context, "Publisher"));
        Kit.Card card = page.card();
        card.add(new Kit.Row(context).icon(R.drawable.ns_person, Brand.MUTED).title(publisher != null ? "Publisher: " + publisher : "No publisher")
            .subtitle(Ui.sourceText(review.optString("sourceLabel"))).build());
        String hash = Ui.str(review, "bundleSha256");
        card.add(new Kit.Row(context).icon(R.drawable.ns_check_circle, Brand.SWITCH_ON).title("Files checked")
            .subtitle(hash == null ? null : Kit.mono(context, "code hash " + Ui.shortHash(hash))).build());
    }

    /** Each website, as a permission: it acts as you there. */
    static void websites(Screen ctx, Kit.Page page, List<String> origins) {
        if (origins.isEmpty()) return;
        Context context = ctx.context;
        page.add(Kit.section(context, "Websites"));
        Kit.Card card = page.card();
        for (String origin : origins) {
            card.add(new Kit.Row(context).icon(R.drawable.ns_globe, Brand.MUTED).title("Can read and change your data on " + Ui.host(origin))
                .subtitle("Can act on your behalf while you're signed in").subtitleLines(2).build());
        }
    }

    /** The sign-in profile: separate (starts signed out) or shared with the sign-ins the user has. */
    private static void signIn(Screen ctx, Kit.Page page, JSONObject review) {
        Context context = ctx.context;
        Flow flow = ctx.flow;
        String name = name(review), hosts = Ui.and(Ui.hosts(origins(review)));
        page.add(Kit.section(context, "Sign-in"));
        if (!ctx.actions.separateSignInAvailable()) {
            page.inset(Status.note(context, Status.Note.WARN, null,
                "This phone's WebView can't separate sign-ins. " + name + " will use the sign-ins you already have on " + hosts + "."), 0);
            return;
        }
        Kit.Card card = page.card();
        card.add(Controls.radioRow(context, "Separate sign-in", name + " starts signed out. Other applets keep their own sign-ins.",
            flow.separate, true, () -> { flow.separate = true; ctx.refresh(); }));
        card.add(Controls.radioRow(context, "Use my sign-ins", name + " uses the sign-ins you already have on " + hosts + ".",
            !flow.separate, true, () -> { flow.separate = false; ctx.refresh(); }));
    }

    /** OUTSIDE SERVICES and DATA ON THIS PHONE. */
    static void capabilities(Screen ctx, Kit.Page page, List<String> services, boolean storage) {
        Context context = ctx.context;
        if (!services.isEmpty()) {
            page.add(Kit.section(context, "Outside services"));
            Kit.Card card = page.card();
            for (String service : services) {
                card.add(new Kit.Row(context).icon(R.drawable.ns_server, Brand.MUTED).title(service)
                    .subtitle("Can send data to the developer's server once you connect it in Service connections.").subtitleLines(3).build());
            }
        }
        page.add(Kit.section(context, "Data on this phone"));
        page.card().add(new Kit.Row(context).icon(R.drawable.ns_database, Brand.MUTED)
            .title(storage ? "Keeps its own data on this phone" : "Keeps no data of its own")
            .subtitle(storage ? "Erased when you remove the applet" : null).build());
    }

    static void warnings(Screen ctx, Kit.Page page, JSONObject review) {
        List<String> warnings = Ui.strings(review.optJSONArray("warnings"));
        if (warnings.isEmpty()) return;
        page.add(Kit.section(ctx.context, "Warnings"));
        for (int i = 0; i < warnings.size(); i++) page.inset(Status.note(ctx.context, Status.Note.WARN, null, warnings.get(i)), i == 0 ? 0 : 8);
    }

    /** "Developer notes": the release notes, marked as unchecked. */
    static void notes(Screen ctx, Kit.Page page, JSONObject review) {
        String notes = Ui.str(review, "notes");
        if (notes == null) return;
        Context context = ctx.context;
        page.add(Kit.section(context, "Developer notes"));
        page.card().padded(Brand.text(context, notes, Brand.Style.BODY, Brand.INK));
        page.add(Kit.footer(context, "Moksha hasn't verified these notes."));
    }

    static void identityAndSource(Screen ctx, Kit.Page page, JSONObject review) {
        Context context = ctx.context;
        page.add(Kit.section(context, "Identity and source"));
        Kit.Card card = page.card();
        card.add(Kit.keyValue(context, "Applet id", review.optString("appletId"), true));
        card.add(Kit.keyValue(context, "Source", Ui.sourceText(review.optString("sourceLabel")), false));
        if (Ui.str(review, "publisher") != null) card.add(Kit.keyValue(context, "Publisher", review.optString("publisher"), false));
        String date = Ui.isoDate(Ui.str(review, "publishedAt"));
        if (date != null) card.add(Kit.keyValue(context, "Released", date, false));
        if (review.optLong("bundleBytes") > 0) card.add(Kit.keyValue(context, "Size", Ui.size(review.optLong("bundleBytes")), false));
    }

    // Replace: a build from another source

    private static void replace(Screen ctx, Kit.Page page, JSONObject review, JSONObject outcome) {
        Context context = ctx.context;
        Flow flow = ctx.flow;
        JSONObject previous = review.optJSONObject("previous");
        page.inset(Status.note(context, Status.Note.ERROR, "The source has changed.",
            "Check the publisher before giving this version of " + name(review) + " access to your saved data."), 8);

        page.add(Kit.section(context, "What's different"));
        Kit.Card table = page.card();
        String oldSource = previous != null && Ui.str(previous, "source") != null ? previous.optString("source") : outcome.optString("fromSource");
        compare(ctx, table, "Source", Ui.sourceText(oldSource), Ui.sourceText(review.optString("sourceLabel")));
        compare(ctx, table, "Publisher", previous == null ? null : Ui.str(previous, "publisher"), Ui.str(review, "publisher"));
        compare(ctx, table, "Websites", previous == null ? null : String.join(", ", Ui.hosts(Ui.strings(previous.optJSONArray("origins")))),
            String.join(", ", Ui.hosts(origins(review))));
        compare(ctx, table, "Services", previous == null ? null : String.join(", ", Ui.strings(previous.optJSONArray("services"))),
            String.join(", ", services(review)));

        page.add(Kit.section(context, "Your data"));
        Kit.Card data = page.card();
        data.add(Controls.radioRow(context, "Erase and start fresh", "Deletes your saved applet data before installing this version.",
            flow.eraseOnReplace, true, () -> { flow.eraseOnReplace = true; ctx.refresh(); }));
        data.add(Controls.radioRow(context, "Keep my data", "The new version can read your saved data.",
            !flow.eraseOnReplace, true, () -> { flow.eraseOnReplace = false; ctx.refresh(); }));
    }

    /** One row of the installed-versus-new table; a changed value shows a red "Changed" pill. */
    private static void compare(Screen ctx, Kit.Card table, String label, String before, String after) {
        String left = before == null || before.isEmpty() ? "None" : before, right = after == null || after.isEmpty() ? "None" : after;
        boolean differs = !left.equals(right);
        Kit.Row row = new Kit.Row(ctx.context).title(label).subtitle("Installed: " + left + "\nNew build: " + right).subtitleLines(6);
        if (differs) row.pill("Changed", Status.Tone.RED);
        table.add(row.build());
    }

    // Blocked

    private static View blocked(Screen ctx, Kit.Page page, JSONObject review, JSONObject outcome) {
        Context context = ctx.context;
        FrameLayoutTile tile = new FrameLayoutTile(context);
        page.add(Kit.hero(context, tile.view, 72, "Moksha blocked " + title(review),
            "This version doesn't meet Moksha's installation requirements.", Status.pill(context, "Cause: Applet", Status.Tone.RED)));
        page.add(Kit.section(context, "Finding"));
        page.inset(Status.note(context, Status.Note.ERROR, null, outcome == null ? "" : outcome.optString("reason")), 0);
        page.add(Kit.section(context, "What happens now"));
        page.card().padded(Brand.text(context, "Nothing changed on your phone. If you already have "
            + name(review) + ", it keeps working as before.", Brand.Style.BODY, Brand.INK));
        View home = Controls.primary(context, "Back to Applets", () -> answer(ctx, false));
        String repo = repository(ctx, review);
        boolean gitlab = "gitlab".equals(provider(review));
        View tell = repo == null ? null : Controls.secondary(context, "Tell the developer",
            () -> ctx.actions.openExternal(Ui.repositoryUrl(gitlab ? "gitlab" : "github", repo) + (gitlab ? "/-/issues" : "/issues")));
        page.bottom(tell == null ? Controls.actionBar(context, home) : Controls.actionBar(context, tell, home));
        return page.root;
    }

    /** The blocked mark: a red circle with a cross. */
    private static final class FrameLayoutTile {
        final View view;

        FrameLayoutTile(Context context) {
            android.widget.FrameLayout circle = new android.widget.FrameLayout(context);
            circle.setBackground(Brand.oval(Brand.NOTE_ERROR_BG));
            circle.addView(Brand.icon(context, R.drawable.ns_x_circle, Brand.DANGER),
                new android.widget.FrameLayout.LayoutParams(Brand.dp(context, 36), Brand.dp(context, 36), Gravity.CENTER));
            view = circle;
        }
    }

    // -----------------------------------------------------------------------------------------
    // InstallDone

    public static void installed(Screen ctx, JSONObject command) {
        Flow flow = ctx.flow;
        String id = command.optString("appletId");
        // Applied only now, so a cancelled or failed install leaves no sign-in behind. A replacement
        // that erased the old applet reports `updated` too; its old sign-in is already forgotten.
        flow.installedSeparate = id.equals(flow.separatePending);
        if (flow.installedSeparate) ctx.actions.startSeparateSignIn(id);
        flow.separatePending = null;
        flow.installed = command;
        finish(ctx);
        step(ctx, Route.of(Route.Name.InstallDone));
    }

    private static void done(Screen ctx) {
        ctx.flow.queue.clear();
        ctx.flow.updates.clear();
        remove(ctx, Route.of(Route.Name.InstallDone));
    }

    public static View installDone(Screen ctx, Route route) {
        Flow flow = ctx.flow;
        JSONObject command = flow.installed;
        if (command == null) return null;
        Context context = ctx.context;
        String name = command.optString("name"), version = Ui.str(command, "version"), id = command.optString("appletId");
        boolean reinstalled = "reinstall".equals(flow.accepted);
        boolean updated = command.optBoolean("updated") && !reinstalled && !"erase".equals(flow.accepted);
        List<String> origins = Ui.strings(command.optJSONArray("origins"));
        List<String> hosts = Ui.hosts(origins);
        String done = reinstalled ? "Reinstalled" : updated ? "Updated" : "Installed";
        ctx.title(done);
        Kit.Page page = new Kit.Page(context, Kit.flowBar(context, null, null, "Done", () -> done(ctx)));
        Applet applet = ctx.data.applet(id);
        View tile = applet != null ? Visuals.appletTile(context, applet.name, applet.accent, applet.icon, 88, false, false)
            : Visuals.appletTile(context, name, null, null, 88, false, false);
        String detail = (version != null ? "Version " + version : "") + (hosts.isEmpty() ? "" : (version != null ? " · " : "") + "runs on " + Ui.and(hosts));
        page.add(Kit.hero(context, tile, 88, name + " is " + done.toLowerCase(Locale.ROOT), detail.isEmpty() ? null : detail,
            Status.iconPill(context, done, Status.Tone.GREEN, R.drawable.ns_check)));

        page.inset(Status.note(context, Status.Note.INFO, R.drawable.ns_info, null, "While " + name
            + " is open, tap the Moksha button to go home, view the website or see applet details."), 16);

        if (flow.installedSeparate && !origins.isEmpty()) {
            page.add(Kit.section(context, "Sign in"));
            Kit.Card card = page.card();
            for (String origin : origins) {
                card.add(new Kit.Row(context).icon(R.drawable.ns_key, Brand.ACCENT).title("Sign in to " + Ui.host(origin)).titleColor(Brand.ACCENT)
                    .subtitle(name + " uses a separate sign-in. Sign in the first time you open it.").chevron().click(() -> {
                        done(ctx);
                        ctx.actions.openSite(id, origin);
                    }).build());
            }
        }
        page.add(Kit.section(context, "More"));
        page.card().add(new Kit.Row(context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS).title("Add to home screen")
            .click(() -> ctx.actions.addToHomeScreen(id)).build());

        View primary;
        if (!flow.queue.isEmpty()) {
            JSONObject next = flow.queue.get(0);
            primary = Controls.primary(context, "Next: " + next.optString("name"), () -> {
                flow.queue.remove(0);
                remove(ctx, Route.of(Route.Name.InstallDone));
                open(ctx, flow.queueRepository, next.optString("appletId"));
            });
        } else if (!flow.updates.isEmpty()) {
            String[] next = flow.updates.get(0);
            primary = Controls.primary(context, "Next: update " + next[1], () -> {
                flow.updates.remove(0);
                remove(ctx, Route.of(Route.Name.InstallDone));
                ctx.actions.checkUpdates(next[0], true);
            });
        } else {
            primary = Controls.primary(context, "Open " + name, () -> {
                done(ctx);
                ctx.actions.openApplet(id);
            });
        }
        page.bottom(Controls.actionBar(context, Controls.secondary(context, "Done", () -> done(ctx)), primary));
        return page.root;
    }
}
