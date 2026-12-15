package hacklet.nirvana.computer.settings.screens;

import android.os.Build;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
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
import hacklet.nirvana.computer.settings.data.DemoData;
import hacklet.nirvana.computer.settings.data.HostData;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.Draft;
import hacklet.nirvana.computer.settings.data.Models.Level;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputLayout;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The Assistant tab (plan 7.5): the home with the three intents and recent drafts, and the
 * issue composer for a problem (AssistantDraft) or a feature request (AssistantFeature).
 *
 * <p>Wired: drafts (pref {@code settings:drafts}), the included context (the applet's entry,
 * Moksha and the device, warning and error lines of the detailed log), the Markdown preview and
 * the signed-out submit, which opens GitHub's new-issue page with the title and body filled in.
 * Preview: AI drafting, the duplicate check, the coding agent, page reader records and
 * screenshots. Nothing here sends anything itself: GitHub opens in the browser for the user to file.
 */
public final class AssistantScreens {
    private AssistantScreens() {}

    /** GitHub's new-issue URL stays at or under this length; longer bodies are cut. */
    static final int URL_MAX = 8000;
    static final String CUT_COPIED = "\n\n…(full context copied to clipboard)";
    static final String CUT_PLAIN = "\n\n…(cut to fit the link)";
    private static final long LOG_WINDOW = 5L * 60 * 1000;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");

    // -----------------------------------------------------------------------------------------
    // Home

    public static View home(Screen ctx, Route route) {
        ctx.title("Assistant");
        Kit.Page page = new Kit.Page(ctx.context, null);
        page.add(Kit.largeTitle(ctx.context, "Assistant", AppletsScreens.settingsButton(ctx)));
        TextView intro = Brand.text(ctx.context, "Tell it what's wrong or what you want. It gathers the context, drafts an issue, "
            + "and opens it on GitHub for you to file in the right repository.", Brand.Style.BODY, Brand.MUTED);
        intro.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), Brand.dp(ctx.context, 6));
        page.add(intro);

        Applet scoped = route.appletId == null ? null : ctx.data.applet(route.appletId);
        String scopedId = scoped == null ? null : scoped.id;
        Kit.Row report = new Kit.Row(ctx.context).tile(R.drawable.ns_bug, Brand.DANGER).title("Report a problem")
            .subtitle("Context is attached automatically; you review it before filing").chevron()
            .click(() -> ctx.push(Route.of(Route.Name.AssistantDraft).applet(scopedId)));
        if (scoped != null) {
            LinearLayout chips = Kit.horizontal(ctx.context);
            chips.setPadding(0, Brand.dp(ctx.context, 6), 0, 0);
            chips.addView(Status.pill(ctx.context, scoped.name + (scoped.version == null ? "" : " " + scoped.version), Status.Tone.GRAY));
            report.below(chips);
        }
        page.inset(Kit.card(ctx.context).add(report.build()), 4);
        page.inset(Kit.card(ctx.context).add(new Kit.Row(ctx.context).tile(R.drawable.ns_lightbulb, Brand.TILE_UPDATES).title("Request a feature")
            .subtitle("Turns an idea into a user story with acceptance criteria").chevron()
            .click(() -> ctx.push(Route.of(Route.Name.AssistantFeature).applet(scopedId))).build()), 10);
        page.inset(Kit.card(ctx.context).add(new Kit.Row(ctx.context).tile(R.drawable.ns_question, Brand.TILE_SERVELETS).title("Ask about an applet")
            .subtitle("What it can see, where its data lives, why it stopped").chevron()
            .click(() -> askAbout(ctx)).build()), 10);

        List<Draft> drafts = ctx.data.drafts();
        if (!drafts.isEmpty()) {
            page.add(Kit.section(ctx.context, "Recent drafts"));
            Kit.Card card = page.card();
            boolean anyPreview = false;
            for (Draft draft : drafts) {
                card.add(draftRow(ctx, draft));
                anyPreview |= draft.preview;
            }
            page.add(Kit.footer(ctx.context, "Touch and hold a draft to delete it." + (anyPreview ? " Drafts marked Preview are sample data." : "")));
        }

        page.bottom(Controls.composer(ctx.context, "Describe the problem…", null, null, text -> {
            Draft draft = new Draft();
            draft.kind = "bug";
            draft.happened = text;
            draft.appletId = scopedId;
            draft.repo = defaultRepo(scoped);
            ctx.data.saveDraft(draft);
            ctx.push(Route.of(Route.Name.AssistantDraft).applet(draft.appletId).filter(draft.id));
        }));
        return page.root;
    }

    private static View draftRow(Screen ctx, Draft draft) {
        boolean feature = "feature".equals(draft.kind);
        String title = "Draft: " + (blank(draft.title) ? (blank(draft.happened) ? "Untitled" : firstLine(draft.happened)) : draft.title);
        List<String> meta = new ArrayList<>();
        if (!blank(draft.repo)) meta.add(draft.repo);
        meta.add(feature ? "enhancement" : "bug");
        String ago = Copy.ago(draft.updatedAt);
        if (ago != null) meta.add(ago);
        Kit.Row row = new Kit.Row(ctx.context).tile(R.drawable.ns_pencil, Brand.TILE_ABOUT).title(title)
            .subtitle(String.join(" · ", meta)).chevron()
            .click(() -> ctx.push(Route.of(feature ? Route.Name.AssistantFeature : Route.Name.AssistantDraft).applet(draft.appletId).filter(draft.id)))
            .longClick(() -> Sheets.confirm(ctx.context, "Delete this draft?", title, "Delete draft", true, () -> {
                ctx.data.deleteDraft(draft.id);
                ctx.refresh();
            }));
        if (draft.preview) row.accessory(Status.preview(ctx.context));
        return row.build();
    }

    /** "Ask about an applet": its page answers what it can see and where its data lives. */
    private static void askAbout(Screen ctx) {
        List<Sheets.Item> items = new ArrayList<>();
        for (Applet applet : ctx.data.applets()) {
            if (applet.preview) continue;
            items.add(new Sheets.Item(0, applet.name, false, () -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(applet.id))));
        }
        if (items.isEmpty()) {
            Sheets.confirm(ctx.context, "No applets yet", "Add an applet first; then its page answers what it can see and where its data lives.",
                "Add applet", false, () -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AddApplet)));
            return;
        }
        Sheets.actions(ctx.context, "Which applet?", items);
    }

    // -----------------------------------------------------------------------------------------
    // The issue composer

    public static View draft(Screen ctx, Route route) { return composer(ctx, route, false); }

    public static View feature(Screen ctx, Route route) { return composer(ctx, route, true); }

    /** What a composer keeps across rebuilds of the same stack entry. */
    static final class State {
        Draft draft;
        boolean includeApplet = true, includeDevice = true, includeLogs = true;
        /** Warning and error lines from the last five minutes; null until read. */
        List<LogLine> logs;
        boolean reading;
    }

    /** Keyed by the route object of the stack entry, so a rebuild finds its draft again. */
    private static final Map<Route, State> STATES = new IdentityHashMap<>();

    private static State state(Screen ctx, Route route, boolean feature) {
        State state = STATES.get(route);
        if (state != null) return state;
        if (STATES.size() > 24) STATES.clear();
        state = new State();
        Draft saved = route.filter == null ? null : ctx.data.draft(route.filter);
        if (saved != null) {
            state.draft = saved;
        } else {
            Draft draft = new Draft();
            draft.kind = feature ? "feature" : "bug";
            draft.appletId = route.appletId != null && ctx.data.applet(route.appletId) != null ? route.appletId : null;
            draft.repo = defaultRepo(draft.appletId == null ? null : ctx.data.applet(draft.appletId));
            if (route.logLine != null) prefillFromLog(ctx, draft, route.logLine);
            state.draft = draft;
        }
        STATES.put(route, state);
        return state;
    }

    private static void prefillFromLog(Screen ctx, Draft draft, String json) {
        try {
            Applet applet = draft.appletId == null ? null : ctx.data.applet(draft.appletId);
            LogLine line = HostData.line(new JSONObject(json), json, draft.appletId, applet == null ? null : applet.name);
            String what = line.event != null ? line.event : line.title != null ? line.title : "Something";
            draft.title = what + (line.code != null ? " fails with " + line.code : " fails");
            String meaning = line.code == null ? null : Copy.error(line.code);
            draft.happened = (line.message != null ? line.message : what + " failed.")
                + (meaning != null ? " (" + meaning + ")" : "")
                + (line.time > 0 ? "\nLogged at " + time(line.time) + "." : "");
        } catch (JSONException ignored) { /* Not a log line: start empty. */ }
    }

    private static View composer(Screen ctx, Route route, boolean feature) {
        State state = state(ctx, route, feature);
        Draft draft = state.draft;
        String screenTitle = feature ? "Feature request" : "New issue";
        ctx.title(screenTitle);
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, screenTitle));
        Applet applet = draft.appletId == null ? null : ctx.data.applet(draft.appletId);
        MaterialButton submit = Controls.primary(ctx.context, "Open on GitHub", R.drawable.ns_external, () -> submit(ctx, state));
        Runnable changed = () -> {
            boolean hasText = !blank(draft.title) || !blank(draft.happened) || !blank(draft.steps) || !blank(draft.expected);
            if (hasText || draft.id != null) ctx.data.saveDraft(draft);
            submit.setEnabled(canSubmit(draft));
        };

        if (route.logLine != null) {
            page.inset(Status.note(ctx.context, Status.Note.INFO, "From the log.", "The title and description start from the log line you reported. Edit them before filing."), 8);
        }

        // Applet, repository and the text
        page.add(Kit.section(ctx.context, feature ? "Feature request" : "Draft issue",
            Status.pill(ctx.context, feature ? "enhancement" : "bug", feature ? Status.Tone.BLUE : Status.Tone.RED)));
        Kit.Card where = page.card();
        Kit.Row appletRow = new Kit.Row(ctx.context).title("Applet").chevron().click(() -> chooseApplet(ctx, state));
        if (applet != null) appletRow.applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW).value(applet.name);
        else appletRow.icon(R.drawable.ns_wheel, Brand.ACCENT).value("Moksha itself");
        where.add(appletRow.build());
        LinearLayout fields = Kit.vertical(ctx.context);
        TextInputLayout repo = Controls.field(ctx.context, "Repository", draft.repo, "owner/name on GitHub",
            text -> { draft.repo = text.trim(); changed.run(); });
        fields.addView(repo, new LinearLayout.LayoutParams(-1, -2));
        fields.addView(Controls.field(ctx.context, "Title", draft.title, null, text -> { draft.title = text; changed.run(); }),
            Kit.margins(ctx.context, 0, 12, 0));
        fields.addView(label(ctx, feature ? "What would you like?" : "What happened"));
        fields.addView(Controls.multiline(ctx.context, feature ? "As a reader, I want…, so I can…" : "Upvoting on a story page does nothing",
            draft.happened, 3, text -> { draft.happened = text; changed.run(); }));
        fields.addView(label(ctx, feature ? "How would you know it works?" : "Steps to reproduce"));
        fields.addView(Controls.multiline(ctx.context, feature ? "One acceptance criterion per line" : "1. Open a story\n2. Tap the arrow",
            draft.steps, 2, text -> { draft.steps = text; changed.run(); }));
        if (!feature) {
            fields.addView(label(ctx, "What you expected"));
            fields.addView(Controls.multiline(ctx.context, "The story is upvoted", draft.expected, 2, text -> { draft.expected = text; changed.run(); }));
        }
        where.padded(fields);
        if (applet != null && applet.path != null) {
            page.add(Kit.footer(ctx.context, "This repository holds several applets, so the title starts with [" + applet.id + "]."));
        }

        // Included context
        page.add(Kit.section(ctx.context, "Included context"));
        Kit.Card context = page.card();
        if (applet != null) {
            context.add(Controls.switchRow(ctx.context, R.drawable.ns_grid, Brand.TILE_APPLETS, "Applet and version",
                appletLine(applet) + " · " + Copy.size(appletContext(applet).length()), state.includeApplet, null, on -> state.includeApplet = on));
        }
        context.add(Controls.switchRow(ctx.context, R.drawable.ns_phone, Brand.TILE_RUNTIME, "Device and runtime details",
            deviceLine(ctx) + " · " + Copy.size(deviceContext(ctx, applet).length()), state.includeDevice, null, on -> state.includeDevice = on));
        if (!feature && applet != null) {
            String logTitle = "Warnings and errors, last 5 minutes";
            if (!ctx.data.logState(applet.id).on) {
                context.add(Controls.switchRow(ctx.context, R.drawable.ns_file, Brand.TILE_LOGS, logTitle,
                    "Turn on the detailed log for " + applet.name + " to include them", false, "Detailed log is off", null));
            } else if (state.logs == null) {
                context.add(Controls.switchRow(ctx.context, R.drawable.ns_file, Brand.TILE_LOGS, logTitle,
                    "Reading the log…", state.includeLogs, null, on -> state.includeLogs = on));
                readLogs(ctx, applet.id, state);
            } else if (state.logs.isEmpty()) {
                context.add(Controls.switchRow(ctx.context, R.drawable.ns_file, Brand.TILE_LOGS, logTitle,
                    "None in the last 5 minutes", false, "Nothing to include", null));
            } else {
                context.add(Controls.switchRow(ctx.context, R.drawable.ns_file, Brand.TILE_LOGS, logTitle,
                    Copy.count(state.logs.size(), "line", "lines") + " · " + Copy.size(logContext(state.logs).length()),
                    state.includeLogs, null, on -> state.includeLogs = on));
            }
        }
        if (ctx.previews.on()) {
            if (!feature) {
                context.add(Controls.switchRow(ctx.context, R.drawable.ns_eye, Brand.DOT_AMBER, "Page reader records",
                    "May contain personal data", false, Copy.COMING_LATER, null));
            }
            context.add(Controls.switchRow(ctx.context, R.drawable.ns_image, Brand.TILE_ABOUT, feature ? "Annotated screenshot" : "Screenshot",
                Copy.COMING_LATER, false, Copy.COMING_LATER, null));
        }
        page.add(Kit.footer(ctx.context, "Only what's switched on goes into the issue body. Preview shows exactly what GitHub receives."));

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Before filing"));
            Kit.Card later = page.card();
            later.add(new Kit.Row(ctx.context).icon(R.drawable.ns_sparkle, Brand.ACCENT).title("Draft with AI")
                .subtitle("Sample text; the real model comes later").chevron().click(() -> aiDraft(ctx, applet, feature)).build());
            later.add(new Kit.Row(ctx.context).icon(R.drawable.ns_search, Brand.MUTED).title("Check for similar issues")
                .subtitle(Copy.AFTER_SIGN_IN).enabled(false, Copy.AFTER_SIGN_IN).build());
            later.add(new Kit.Row(ctx.context).icon(R.drawable.ns_bot, Brand.MUTED).title(feature ? "Start a coding agent on it" : "Ask the coding agent")
                .subtitle(Copy.AFTER_SIGN_IN).enabled(false, Copy.AFTER_SIGN_IN).build());
            page.add(Kit.previewFooter(ctx.context));
        }

        if (draft.id != null) {
            page.add(Kit.space(ctx.context, 24));
            Kit.Card danger = page.card();
            danger.add(Kit.action(ctx.context, "Delete draft", true, null, () -> Sheets.confirm(ctx.context, "Delete this draft?",
                "It's removed from this phone. Nothing was sent.", "Delete draft", true, () -> {
                    ctx.data.deleteDraft(draft.id);
                    STATES.remove(route);
                    ctx.back();
                })));
        }
        page.add(Kit.footer(ctx.context, "Drafts are saved on this phone as you type. Open on GitHub fills in a new issue in your browser; "
            + "nothing is sent until you submit it there."));

        submit.setEnabled(canSubmit(draft));
        page.bottom(Controls.actionBar(ctx.context, Controls.secondary(ctx.context, "Preview", R.drawable.ns_eye, () -> preview(ctx, state)), submit));
        return page.root;
    }

    private static TextView label(Screen ctx, String text) {
        TextView view = Brand.text(ctx.context, text, Brand.Style.LABEL, Brand.MUTED);
        view.setPadding(Brand.dp(ctx.context, 2), Brand.dp(ctx.context, 14), 0, Brand.dp(ctx.context, 6));
        return view;
    }

    private static boolean canSubmit(Draft draft) {
        return draft.repo != null && REPO.matcher(draft.repo).matches() && !blank(draft.title);
    }

    private static void chooseApplet(Screen ctx, State state) {
        List<Sheets.Item> items = new ArrayList<>();
        items.add(new Sheets.Item(R.drawable.ns_wheel, "Moksha itself", false, () -> setApplet(ctx, state, null)));
        for (Applet applet : ctx.data.applets()) {
            if (applet.preview) continue;
            items.add(new Sheets.Item(0, applet.name, false, () -> setApplet(ctx, state, applet)));
        }
        Sheets.actions(ctx.context, "Which applet is it about?", items);
    }

    private static void setApplet(Screen ctx, State state, Applet applet) {
        Draft draft = state.draft;
        String oldDefault = defaultRepo(draft.appletId == null ? null : ctx.data.applet(draft.appletId));
        draft.appletId = applet == null ? null : applet.id;
        if (blank(draft.repo) || draft.repo.equals(oldDefault)) draft.repo = defaultRepo(applet);
        state.logs = null;
        if (draft.id != null) ctx.data.saveDraft(draft);
        ctx.refresh();
    }

    /** The applet's own repository, or the runtime's for Moksha itself. */
    private static String defaultRepo(Applet applet) {
        if (applet == null) return "nirvanacp/runtime";
        return applet.repository;
    }

    private static void readLogs(Screen ctx, String appletId, State state) {
        if (state.reading) return;
        state.reading = true;
        ctx.data.logs(appletId, 500, lines -> {
            state.reading = false;
            long since = System.currentTimeMillis() - LOG_WINDOW;
            List<LogLine> kept = new ArrayList<>();
            for (LogLine line : lines) {
                if (line.time >= since && (line.level == Level.ERROR || line.level == Level.WARNING)) kept.add(line);
            }
            state.logs = kept;
            if (ctx.activity.isDestroyed()) return;
            ctx.refresh();
        });
    }

    // -----------------------------------------------------------------------------------------
    // Context and body

    private static String appletLine(Applet applet) {
        return applet.name + (applet.version == null ? "" : " " + applet.version) + " · " + Copy.channel(applet.sourceKind);
    }

    private static String appletContext(Applet applet) {
        StringBuilder text = new StringBuilder();
        text.append("- Applet: ").append(applet.name).append(" (`").append(applet.id).append("`)");
        if (applet.version != null) text.append(" ").append(applet.version);
        text.append("\n- Source: ").append(Copy.channel(applet.sourceKind));
        if (applet.repository != null) text.append(" · ").append(applet.repository);
        if (applet.path != null) text.append(" · `").append(applet.path).append("`");
        if (applet.bundleSha256 != null) text.append("\n- Bundle: `").append(Copy.shortHash(applet.bundleSha256)).append("`");
        return text.append('\n').toString();
    }

    private static String deviceLine(Screen ctx) {
        RuntimeInfo info = ctx.data.runtimeInfo();
        return Build.MODEL + " · Android " + Build.VERSION.RELEASE + " · Moksha " + info.versionName;
    }

    private static String deviceContext(Screen ctx, Applet applet) {
        RuntimeInfo info = ctx.data.runtimeInfo();
        StringBuilder text = new StringBuilder();
        text.append("- Moksha: ").append(info.versionName).append(" (").append(info.buildType).append(")");
        if (applet != null) text.append(" · engine: ").append(engineName(ctx, applet.id, info));
        text.append("\n- Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")");
        text.append("\n- Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        return text.toString();
    }

    private static String engineName(Screen ctx, String appletId, RuntimeInfo info) {
        String engine;
        try { engine = ctx.actions.engine(appletId); } catch (RuntimeException error) { engine = null; }
        if ("gecko".equals(engine)) return "GeckoView " + info.geckoVersion;
        return "Android System WebView" + (info.webViewVersion == null ? "" : " " + info.webViewVersion);
    }

    private static String logContext(List<LogLine> lines) {
        StringBuilder text = new StringBuilder();
        for (int i = lines.size() - 1; i >= 0; i--) {
            LogLine line = lines.get(i);
            text.append(time(line.time)).append(' ').append(line.level.name());
            if (line.event != null) text.append(' ').append(line.event);
            if (line.code != null) text.append(' ').append(line.code);
            if (line.message != null) text.append(' ').append(line.message.replace('\n', ' '));
            text.append('\n');
        }
        return text.toString();
    }

    /** The issue title, with the applet id first for a repository that holds several applets. */
    static String title(Screen ctx, Draft draft) {
        String title = draft.title == null ? "" : draft.title.trim();
        Applet applet = draft.appletId == null ? null : ctx.data.applet(draft.appletId);
        if (applet != null && applet.path != null && !title.startsWith("[" + applet.id + "]")) title = "[" + applet.id + "] " + title;
        return title.length() > 256 ? title.substring(0, 256) : title;
    }

    /** The exact Markdown body GitHub receives, before any cut to fit the link. */
    static String body(Screen ctx, State state) {
        Draft draft = state.draft;
        boolean feature = "feature".equals(draft.kind);
        Applet applet = draft.appletId == null ? null : ctx.data.applet(draft.appletId);
        StringBuilder body = new StringBuilder();
        if (feature) {
            section(body, "What I'd like", draft.happened);
            section(body, "Acceptance criteria", bullets(draft.steps));
        } else {
            section(body, "What happened", draft.happened);
            section(body, "Steps to reproduce", draft.steps);
            section(body, "Expected", draft.expected);
        }
        boolean appletOn = applet != null && state.includeApplet;
        if (appletOn || state.includeDevice) {
            body.append("### Context\n");
            if (appletOn) body.append(appletContext(applet));
            if (state.includeDevice) body.append(deviceContext(ctx, applet));
            body.append('\n');
        }
        if (!feature && applet != null && state.includeLogs && state.logs != null && !state.logs.isEmpty()
            && ctx.data.logState(applet.id).on) {
            body.append("<details><summary>Warnings and errors, last 5 minutes (").append(state.logs.size()).append(")</summary>\n\n```\n")
                .append(logContext(state.logs)).append("```\n</details>\n\n");
        }
        body.append("_Drafted with the Assistant in Moksha._");
        return body.toString();
    }

    private static void section(StringBuilder body, String heading, String text) {
        if (blank(text)) return;
        body.append("### ").append(heading).append('\n').append(text.trim()).append("\n\n");
    }

    private static String bullets(String lines) {
        if (blank(lines)) return null;
        StringBuilder out = new StringBuilder();
        for (String line : lines.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!trimmed.startsWith("- ") && !trimmed.startsWith("* ")) trimmed = "- [ ] " + trimmed;
            out.append(trimmed).append('\n');
        }
        return out.toString();
    }

    /**
     * GitHub's new-issue URL with the title and body filled in, kept to {@link #URL_MAX}
     * characters: a longer body is cut at a character boundary and ends with {@code suffix}.
     */
    static String issueUrl(String repo, String title, String body, String suffix) {
        String base = "https://github.com/" + repo + "/issues/new?title=" + encode(title) + "&body=";
        String full = base + encode(body);
        if (full.length() <= URL_MAX) return full;
        int low = 0, high = body.length();
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if ((base + encode(body.substring(0, mid) + suffix)).length() <= URL_MAX) low = mid;
            else high = mid - 1;
        }
        if (low > 0 && Character.isHighSurrogate(body.charAt(low - 1))) low--;
        return base + encode(body.substring(0, low) + suffix);
    }

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Preview and submit

    private static void preview(Screen ctx, State state) {
        LinearLayout column = Kit.vertical(ctx.context);
        column.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), 0);
        String title = title(ctx, state.draft);
        column.addView(Brand.text(ctx.context, title.isEmpty() ? "No title yet" : title, Brand.Style.BODY_STRONG, title.isEmpty() ? Brand.FAINT : Brand.INK));
        String repo = blank(state.draft.repo) ? "No repository yet" : state.draft.repo;
        column.addView(Brand.text(ctx.context, repo, Brand.Style.SUBTITLE, Brand.MUTED), Kit.margins(ctx.context, 0, 2, 12));
        column.addView(Visuals.codeBlock(ctx.context, body(ctx, state), "Issue body"));
        TextView note = Brand.text(ctx.context, "This is the Markdown GitHub receives. A body longer than a link can carry is cut, "
            + "and you're offered a full copy first.", Brand.Style.FOOTER, Brand.MUTED);
        note.setPadding(0, Brand.dp(ctx.context, 10), 0, 0);
        column.addView(note);
        Sheets.show(ctx.context, "Preview", column);
    }

    /**
     * The signed-out submit (AST-3): asks whether to copy the full report first, then opens
     * GitHub's new-issue page in the browser. Nothing is sent from the phone.
     */
    private static void submit(Screen ctx, State state) {
        Draft draft = state.draft;
        if (!canSubmit(draft)) return;
        if (draft.id == null) ctx.data.saveDraft(draft);
        String title = title(ctx, draft);
        String body = body(ctx, state);
        boolean cut = !issueUrl(draft.repo, title, body, CUT_COPIED).endsWith(encode(body));
        LinearLayout column = Kit.vertical(ctx.context);
        column.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), 0);
        column.addView(Brand.text(ctx.context, cut
            ? "The report is longer than a link can carry, so GitHub opens with the body cut short. Copy the full report to the clipboard first, so you can paste it there?"
            : "GitHub opens in your browser with the title and body filled in, for you to review and submit. Copy the full report to the clipboard first, as a backup?",
            Brand.Style.BODY, Brand.MUTED));
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        column.addView(Controls.block(ctx.context, Controls.primary(ctx.context, "Copy and open GitHub", () -> {
            dialog[0].dismiss();
            Kit.copy(ctx.context, "Issue report", title + "\n\n" + body);
            FactoryScreens.openGitHub(ctx, issueUrl(draft.repo, title, body, CUT_COPIED));
        }), 18));
        column.addView(Controls.block(ctx.context, Controls.secondary(ctx.context, "Open without copying", () -> {
            dialog[0].dismiss();
            FactoryScreens.openGitHub(ctx, issueUrl(draft.repo, title, body, CUT_PLAIN));
        }), 8));
        column.addView(Controls.block(ctx.context, Controls.text(ctx.context, "Cancel", () -> dialog[0].dismiss()), 6));
        dialog[0] = Sheets.show(ctx.context, "Open on GitHub", column);
    }

    /** (P) AI drafting: a canned draft and the note that it needs a model provider. */
    private static void aiDraft(Screen ctx, Applet applet, boolean feature) {
        LinearLayout column = Kit.vertical(ctx.context);
        column.setPadding(Brand.dp(ctx.context, 20), 0, Brand.dp(ctx.context, 20), 0);
        column.addView(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_sparkle, "Preview.", "AI drafting needs a model provider. Coming later."));
        String[] sample = DemoData.aiDraft(applet == null ? "Moksha" : applet.name, feature);
        column.addView(Kit.space(ctx.context, 12));
        column.addView(Visuals.bubble(ctx.context, sample[0], true));
        column.addView(Visuals.bubble(ctx.context, sample[1], false));
        TextView note = Brand.text(ctx.context, "Sample data. Moksha doesn't report this yet.", Brand.Style.FOOTER, Brand.MUTED);
        note.setPadding(0, Brand.dp(ctx.context, 10), 0, 0);
        column.addView(note);
        Sheets.show(ctx.context, "Draft with AI", column);
    }

    // -----------------------------------------------------------------------------------------

    private static boolean blank(String text) { return text == null || text.trim().isEmpty(); }

    private static String firstLine(String text) {
        String line = text.trim();
        int end = line.indexOf('\n');
        if (end >= 0) line = line.substring(0, end);
        return line.length() > 60 ? line.substring(0, 60) + "…" : line;
    }

    private static String time(long millis) {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(millis));
    }
}
