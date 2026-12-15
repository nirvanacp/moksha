package hacklet.nirvana.computer.settings.screens;

import android.content.Intent;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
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
import hacklet.nirvana.computer.settings.data.HostData;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.Category;
import hacklet.nirvana.computer.settings.data.Models.CheckState;
import hacklet.nirvana.computer.settings.data.Models.DiagnosticCheck;
import hacklet.nirvana.computer.settings.data.Models.Level;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.LogState;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Logs, a log entry, Export logs and Diagnostics, plan 7.3. The lines are the applets' detailed
 * logs, read from their files and followed live while the page shows; recent problems, the
 * export's redaction options and the servelet checks are preview.
 */
public final class LogScreens {
    private LogScreens() {}

    /** The LogDetail route's filter for a sample line, which has no file behind it. */
    static final String PREVIEW = "preview";
    private static final int LIMIT = 500;

    static int levelColor(Level level) {
        switch (level) {
            case ERROR: return Brand.DOT_RED;
            case WARNING: return Brand.DOT_AMBER;
            case DEBUG: return Brand.DOT_GRAY;
            default: return Brand.DOT_BLUE;
        }
    }

    static String levelName(Level level) {
        switch (level) {
            case ERROR: return "Error";
            case WARNING: return "Warning";
            case DEBUG: return "Debug";
            default: return "Info";
        }
    }

    /** The dot of a log row: the level for problems, else the kind of line. */
    private static int dotColor(LogLine line) {
        if (line.level != Level.INFO) return levelColor(line.level);
        if ("SERVELET".equals(line.type)) return Brand.DOT_GREEN;
        if ("SNAPSHOT".equals(line.type)) return Brand.DOT_BLUE;
        return Brand.DOT_GRAY;
    }

    static String clock(long time) { return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(time)); }

    private static String seconds(long time) { return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(time)); }

    // -----------------------------------------------------------------------------------------
    // Logs

    /** What the Logs page filters by; it lives as long as the page's views. */
    private static final class Filter {
        int chip;
        String query = "";
        boolean paused, behind;
        List<LogLine> lines = new ArrayList<>();
    }

    public static View logs(Screen ctx, Route route) {
        ctx.title("Logs");
        Applet selected = route.appletId == null ? null : ctx.data.applet(route.appletId);
        String appletId = selected == null ? null : selected.id;
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Logs & diagnostics",
            Kit.iconButton(ctx.context, R.drawable.ns_upload, "Export logs", 0, () -> ctx.push(Route.of(Route.Name.ExportLogs).applet(appletId))),
            Kit.iconButton(ctx.context, R.drawable.ns_pulse, "Diagnostics", 0, () -> ctx.push(Route.Name.Diagnostics))));
        Filter filter = new Filter();
        List<Applet> applets = ctx.data.applets();

        FrameLayout filters = new FrameLayout(ctx.context);
        page.inset(filters, 8);
        if (selected != null) {
            LogState state = ctx.data.logState(selected.id);
            Kit.Card card = page.card();
            card.add(Controls.switchRow(ctx.context, R.drawable.ns_bug, Brand.TILE_LOGS, "Detailed log",
                state.on ? "On · turns off in " + Copy.count(state.daysLeft, "day", "days") + (state.bytes > 0 ? " · " + Copy.size(state.bytes) : "")
                    : "Off · record what " + selected.name + " does, for 7 days",
                state.on, null, on -> { ctx.actions.setDebugLog(selected.id, on); ctx.refresh(); }));
        }
        Controls.SearchField search = Controls.search(ctx.context, "Filter messages, codes, events", null);
        page.inset(search, 12);
        FrameLayout chips = new FrameLayout(ctx.context);
        page.inset(chips, 8);
        LinearLayout jump = Kit.vertical(ctx.context);
        page.inset(jump, 0);
        LinearLayout list = Kit.vertical(ctx.context);
        page.add(list);
        TextView footer = Kit.footer(ctx.context, "");
        page.add(footer);

        Handler main = new Handler(Looper.getMainLooper());
        Runnable[] render = new Runnable[1];
        Runnable[] load = new Runnable[1];
        Runnable drawFilters = () -> {
            filters.removeAllViews();
            List<Controls.Chip> row = new ArrayList<>();
            row.add(new Controls.Chip(selected == null ? "All applets" : selected.name, 0, true,
                selected == null ? null : Visuals.appletTile(ctx.context, selected.name, selected.accent, selected.icon, 20, false, false),
                () -> pickApplet(ctx, applets, id -> ctx.nav.replace(Route.of(Route.Name.Logs).applet(id)))));
            row.add(new Controls.Chip(filter.paused ? "Paused" : "Live", 0, false,
                Status.dot(ctx.context, filter.paused ? Brand.DOT_GRAY : Brand.DOT_GREEN, 8, null), () -> {
                    filter.paused = !filter.paused;
                    if (!filter.paused && filter.behind) load[0].run();
                    filter.behind = false;
                    render[0].run();
                }));
            filters.addView(Controls.chips(ctx.context, row, -1));
        };
        render[0] = () -> {
            drawFilters.run();
            List<Category> present = new ArrayList<>();
            int errors = 0;
            for (LogLine line : filter.lines) {
                if (line.level == Level.ERROR) errors++;
                if (!present.contains(line.category)) present.add(line.category);
            }
            present.sort((a, b) -> a.ordinal() - b.ordinal());
            List<Controls.Chip> kinds = new ArrayList<>();
            kinds.add(new Controls.Chip("All", () -> { filter.chip = 0; render[0].run(); }));
            kinds.add(new Controls.Chip("Errors", errors, false, null, () -> { filter.chip = 1; render[0].run(); }));
            for (int i = 0; i < present.size(); i++) {
                int index = i + 2;
                kinds.add(new Controls.Chip(present.get(i).label, () -> { filter.chip = index; render[0].run(); }));
            }
            if (filter.chip >= kinds.size()) filter.chip = 0;
            chips.removeAllViews();
            chips.addView(Controls.chips(ctx.context, kinds, filter.chip));

            jump.removeAllViews();
            if (filter.paused && filter.behind) {
                jump.addView(Controls.block(ctx.context, Controls.small(ctx.context, "Jump to latest", () -> {
                    filter.paused = false;
                    filter.behind = false;
                    load[0].run();
                    page.scroll.smoothScrollTo(0, 0);
                }), 8));
            }

            List<LogLine> shown = new ArrayList<>();
            String query = filter.query.toLowerCase(Locale.ROOT);
            for (LogLine line : filter.lines) {
                if (filter.chip == 1 && line.level != Level.ERROR) continue;
                if (filter.chip >= 2 && line.category != present.get(filter.chip - 2)) continue;
                if (!query.isEmpty() && !matches(line, query)) continue;
                shown.add(line);
            }
            list.removeAllViews();
            if (filter.lines.isEmpty()) {
                list.addView(emptyLogs(ctx, selected, applets));
            } else if (shown.isEmpty()) {
                list.addView(Kit.empty(ctx.context, R.drawable.ns_search, "Nothing matches", "No line matches these filters.", "Show all",
                    () -> { filter.chip = 0; filter.query = ""; search.input.setText(""); render[0].run(); }));
            }
            Kit.Card card = null;
            String group = null;
            for (LogLine line : shown) {
                String label = group(line.time);
                if (!label.equals(group)) {
                    group = label;
                    list.addView(Kit.section(ctx.context, label));
                    card = new Kit.Card(ctx.context);
                    list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
                }
                String message = (selected == null && line.appletName != null ? line.appletName + " · " : "") + line.message;
                card.add(Kit.logRow(ctx.context, dotColor(line), levelName(line.level), seconds(line.time), line.type, message,
                    () -> ctx.push(Route.of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json))));
            }
            String who = selected == null ? "All applets" : selected.name;
            footer.setText(filter.lines.isEmpty() ? "" : who + " · " + Copy.count(filter.lines.size(), "line", "lines")
                + (filter.lines.size() >= LIMIT ? " (the newest " + LIMIT + ")" : "") + (filter.paused ? " · paused" : " · live"));
        };
        load[0] = () -> ctx.data.logs(appletId, LIMIT, lines -> { filter.lines = lines; render[0].run(); });
        search.input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { filter.query = s.toString().trim(); render[0].run(); }
        });
        list.addView(Kit.loading(ctx.context, 6));
        drawFilters.run();
        load[0].run();

        // Follow the files while the page is on screen: a change reloads, at most twice a second.
        Runnable changed = () -> {
            if (filter.paused) { if (!filter.behind) { filter.behind = true; render[0].run(); } return; }
            load[0].run();
        };
        Runnable debounced = () -> { main.removeCallbacks(changed); main.postDelayed(changed, 500); };
        List<String> ids = new ArrayList<>();
        if (selected != null) ids.add(selected.id);
        else for (Applet applet : applets) ids.add(applet.id);
        List<FileObserver> observers = new ArrayList<>();
        page.root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                File root = null;
                for (String id : ids) {
                    File folder = ctx.data.logFolder(id);
                    root = folder.getParentFile();
                    observers.add(observe(folder, debounced));
                }
                // A first log creates its folder: watch the parent for that too.
                if (root != null) observers.add(observe(root, debounced));
                for (FileObserver observer : observers) observer.startWatching();
                load[0].run();
            }

            @Override public void onViewDetachedFromWindow(View view) {
                for (FileObserver observer : observers) observer.stopWatching();
                observers.clear();
                main.removeCallbacks(changed);
            }
        });

        List<LogLine> problems = new ArrayList<>();
        if (ctx.previews.on()) {
            for (LogLine line : ctx.data.recentProblems()) if (appletId == null || appletId.equals(line.appletId)) problems.add(line);
        }
        if (!problems.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Recent problems · always on"));
            Kit.Card card = page.card();
            for (LogLine line : problems) {
                card.add(Kit.logRow(ctx.context, dotColor(line), levelName(line.level), clock(line.time), line.type,
                    line.appletName + " · " + line.message,
                    () -> ctx.push(Route.of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json).filter(PREVIEW))));
            }
            page.add(Kit.previewFooter(ctx.context));
        }
        return page.root;
    }

    @SuppressWarnings("deprecation") // FileObserver(File) needs API 29.
    private static FileObserver observe(File folder, Runnable changed) {
        int events = FileObserver.MODIFY | FileObserver.CLOSE_WRITE | FileObserver.CREATE | FileObserver.MOVED_TO | FileObserver.DELETE;
        return new FileObserver(folder.getPath(), events) {
            @Override public void onEvent(int event, String path) { new Handler(Looper.getMainLooper()).post(changed); }
        };
    }

    private static boolean matches(LogLine line, String query) {
        for (String field : new String[] {line.message, line.code, line.event, line.type, line.src, line.appletName}) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(query)) return true;
        }
        return false;
    }

    /** "Today · 14:00", "Yesterday · 09:00" or "Dec 8 · 18:00". */
    private static String group(long time) {
        Calendar line = Calendar.getInstance();
        line.setTimeInMillis(time);
        Calendar now = Calendar.getInstance();
        String hour = String.format(Locale.US, "%02d:00", line.get(Calendar.HOUR_OF_DAY));
        if (line.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            int days = now.get(Calendar.DAY_OF_YEAR) - line.get(Calendar.DAY_OF_YEAR);
            if (days == 0) return "Today · " + hour;
            if (days == 1) return "Yesterday · " + hour;
        }
        return new SimpleDateFormat("MMM d", Locale.getDefault()).format(new Date(time)) + " · " + hour;
    }

    /** "Logs are off for {applet}" with the switch, or the reason there is nothing to show. */
    private static View emptyLogs(Screen ctx, Applet selected, List<Applet> applets) {
        if (selected != null) {
            if (!ctx.actions.debugLog(selected.id)) {
                return Kit.empty(ctx.context, R.drawable.ns_list, "Logs are off for " + selected.name,
                    "Turn on the detailed log, then use " + selected.name + ". What it does shows here as it happens.", "Turn on detailed log",
                    () -> { ctx.actions.setDebugLog(selected.id, true); ctx.refresh(); });
            }
            return Kit.empty(ctx.context, R.drawable.ns_list, "Nothing logged yet",
                "Open " + selected.name + "; what it does shows here as it happens.", "Open " + selected.name, () -> ctx.actions.openApplet(selected.id));
        }
        return Kit.empty(ctx.context, R.drawable.ns_list, "No detailed logs",
            "Pick an applet and turn on its detailed log to see what it does.", applets.isEmpty() ? null : "Pick an applet",
            applets.isEmpty() ? null : () -> pickApplet(ctx, applets, id -> ctx.nav.replace(Route.of(Route.Name.Logs).applet(id))));
    }

    /** A sheet of "All applets" and every installed applet; {@code null} is All. */
    private static void pickApplet(Screen ctx, List<Applet> applets, java.util.function.Consumer<String> picked) {
        List<Sheets.Item> items = new ArrayList<>();
        items.add(new Sheets.Item(R.drawable.ns_grid, "All applets", false, () -> picked.accept(null)));
        for (Applet applet : applets) {
            String on = ctx.actions.debugLog(applet.id) ? " · logging" : "";
            items.add(new Sheets.Item(R.drawable.ns_list, applet.name + on, false, () -> picked.accept(applet.id)));
        }
        Sheets.actions(ctx.context, "Show logs of", items);
    }

    // -----------------------------------------------------------------------------------------
    // LogDetail

    public static View logDetail(Screen ctx, Route route) {
        ctx.title("Log entry");
        boolean preview = PREVIEW.equals(route.filter);
        Applet applet = route.appletId == null ? null : ctx.data.applet(route.appletId);
        LogLine line;
        JSONObject json;
        try {
            json = new JSONObject(route.logLine == null ? "{}" : route.logLine);
            line = HostData.line(json, route.logLine, route.appletId, applet == null ? route.appletId : applet.name);
        } catch (JSONException e) {
            Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""));
            page.inset(Kit.error(ctx.context, "This log line can't be read.", null), 24);
            return page.root;
        }
        Kit.Page page = new Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, ""));

        LinearLayout pills = Kit.horizontal(ctx.context);
        Status.Tone tone = line.level == Level.ERROR ? Status.Tone.RED : line.level == Level.WARNING ? Status.Tone.AMBER : Status.Tone.GRAY;
        pills.addView(Status.pill(ctx.context, line.type + " · " + levelName(line.level).toUpperCase(Locale.ROOT), tone));
        if (preview) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(ctx.context, 6));
            pills.addView(Status.preview(ctx.context), layout);
        }
        page.inset(pills, 8);
        String title = line.event + (line.code != null ? ": " + line.code : "");
        page.inset(Brand.heading(ctx.context, title, Brand.Style.HEADLINE), 8);

        Kit.Card card = page.card();
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = Brand.dp(ctx.context, 16);
        if (applet != null) card.add(Kit.keyValue(ctx.context, "Applet", applet.name + (applet.version != null ? " " + applet.version : ""), false));
        card.add(Kit.keyValue(ctx.context, "Area", line.category.label, false));
        card.add(Kit.keyValue(ctx.context, "Source", line.src, true));
        card.add(Kit.keyValue(ctx.context, "Event", line.event, true));
        if (line.time > 0) {
            card.add(Kit.keyValue(ctx.context, "Time", new SimpleDateFormat("MMM d, HH:mm:ss.SSS", Locale.getDefault()).format(new Date(line.time)), true));
        }
        if (line.code != null) card.add(Kit.keyValue(ctx.context, "Code", line.code, true));
        if (line.documentId != null) card.add(Kit.keyValue(ctx.context, "Document", line.documentId, true));
        if (line.requestId != null) card.add(Kit.keyValue(ctx.context, "Request", line.requestId, true));

        if (line.code != null) {
            page.inset(Status.note(ctx.context, line.level == Level.ERROR ? Status.Note.ERROR : Status.Note.WARN, R.drawable.ns_info,
                "What this usually means.", Copy.error(line.code)), 16);
        }

        page.add(Kit.section(ctx.context, "Entry"));
        String pretty;
        try { pretty = json.toString(2); } catch (JSONException e) { pretty = route.logLine; }
        page.inset(Visuals.codeBlock(ctx.context, pretty, "Copy entry"), 0);

        if (!preview && route.appletId != null) {
            page.add(Kit.section(ctx.context, "Related"));
            FrameLayout related = new FrameLayout(ctx.context);
            related.addView(Kit.loading(ctx.context, 3));
            page.add(related);
            ctx.data.logs(route.appletId, LIMIT, lines -> {
                related.removeAllViews();
                Kit.Card around = new Kit.Card(ctx.context);
                for (LogLine other : lines) {
                    if (Math.abs(other.time - line.time) > 30_000 || other.json.equals(route.logLine) || around.getChildCount() >= 6) continue;
                    around.add(Kit.logRow(ctx.context, dotColor(other), levelName(other.level), seconds(other.time), other.type, other.message,
                        () -> ctx.push(Route.of(Route.Name.LogDetail).applet(other.appletId).logLine(other.json))));
                }
                if (around.getChildCount() == 0) related.addView(Kit.footer(ctx.context, "Nothing else happened within 30 seconds."));
                else related.addView(around, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            });
        }

        String entry = route.logLine;
        page.inset(Controls.primary(ctx.context, "Report this to the developer", R.drawable.ns_bug,
            () -> ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft).applet(route.appletId).logLine(entry))), 24);
        page.inset(Controls.pair(ctx.context,
            Controls.secondary(ctx.context, "Copy as JSON", R.drawable.ns_copy, () -> Kit.copy(ctx.context, "Log entry", entry)),
            Controls.secondary(ctx.context, "Share", R.drawable.ns_share, () -> {
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, entry);
                ctx.activity.startActivity(Intent.createChooser(send, "Share log entry"));
            })), 8);
        page.add(Kit.space(ctx.context, 24));
        return page.root;
    }

    // -----------------------------------------------------------------------------------------
    // ExportLogs (modal)

    public static View exportLogs(Screen ctx, Route route) {
        ctx.title("Export logs");
        List<Applet> applets = ctx.data.applets();
        Applet applet = route.appletId == null ? null : ctx.data.applet(route.appletId);
        if (applet == null) {
            for (Applet each : applets) if (ctx.actions.debugLogExists(each.id)) { applet = each; break; }
        }
        Kit.Page page = new Kit.Page(ctx.context, Kit.flowBar(ctx.context, "Cancel", ctx::back, null, null));
        page.inset(Brand.heading(ctx.context, "Export logs", Brand.Style.LARGE_TITLE), 8);
        page.add(Kit.footer(ctx.context, "One applet's detailed log as a JSONL file, to attach to an issue or send to someone who can help."));

        Kit.Card picker = page.card();
        ((LinearLayout.LayoutParams) picker.getLayoutParams()).topMargin = Brand.dp(ctx.context, 16);
        picker.add(new Kit.Row(ctx.context).title("Applet").value(applet == null ? "Choose" : applet.name).chevron()
            .click(() -> {
                List<Sheets.Item> items = new ArrayList<>();
                for (Applet each : applets) {
                    String has = ctx.actions.debugLogExists(each.id) ? "" : " · no log";
                    items.add(new Sheets.Item(R.drawable.ns_list, each.name + has, false,
                        () -> ctx.nav.replace(Route.of(Route.Name.ExportLogs).applet(each.id))));
                }
                Sheets.actions(ctx.context, "Export the log of", items);
            }).build());
        boolean exists = applet != null && ctx.actions.debugLogExists(applet.id);
        if (applet != null) {
            LogState state = ctx.data.logState(applet.id);
            TextView size = Kit.footer(ctx.context, exists ? "≈ " + Copy.size(state.bytes) : "");
            page.add(size);
            if (exists) {
                String id = applet.id;
                ctx.data.logs(id, Integer.MAX_VALUE, lines -> size.setText("≈ " + Copy.size(state.bytes) + " · " + Copy.count(lines.size(), "entry", "entries")));
            } else {
                size.setText(applet.name + " has no detailed log. Turn it on in Logs, then use the applet.");
            }
        }

        if (ctx.previews.on()) {
            String later = "Moksha can't do this yet";
            page.add(Kit.sectionPreview(ctx.context, "Time range"));
            View range = Controls.segmented(ctx.context, new String[] {"1 h", "24 h", "7 days"}, 1, index -> {});
            setEnabled(range, false);
            range.setAlpha(0.5f);
            page.inset(range, 0);
            page.add(Kit.sectionPreview(ctx.context, "Include"));
            Kit.Card include = page.card();
            String[][] parts = {{"Moksha host & shell logs", null, "1"}, {"Page agent inputs & snapshots", null, "1"}, {"Servelet logs", null, "1"},
                {"Console messages", null, "1"}, {"Snapshot contents", "The records read from pages", "0"}};
            for (String[] part : parts) include.add(disabledSwitch(ctx, part[0], part[1], "1".equals(part[2]), later));
            page.add(Kit.sectionPreview(ctx.context, "Privacy"));
            Kit.Card privacy = page.card();
            privacy.add(disabledSwitch(ctx, "Redact cookies & tokens", "Always on", true, later));
            privacy.add(disabledSwitch(ctx, "Remove URL query strings", null, true, later));
            privacy.add(disabledSwitch(ctx, "Hide record contents", null, true, later));
            page.add(Kit.previewFooter(ctx.context));
        }
        page.inset(Status.note(ctx.context, Status.Note.INFO, R.drawable.ns_shield, null,
            "The log already hides URL paths; more redaction options come in a later update."), 16);

        if (ctx.previews.on()) {
            View attach = Controls.primary(ctx.context, "Attach to a new issue", R.drawable.ns_issue, () -> {});
            attach.setEnabled(false);
            page.inset(attach, 24);
            page.add(Kit.footer(ctx.context, Copy.COMING_LATER));
        }
        String id = applet == null ? null : applet.id;
        View share = Controls.secondary(ctx.context, "Share…", R.drawable.ns_share, () -> ctx.actions.shareDebugLog(id));
        share.setEnabled(exists);
        page.inset(share, 16);
        View save = Controls.text(ctx.context, "Save to Downloads", () -> ctx.actions.saveDebugLog(id));
        save.setEnabled(exists);
        page.inset(save, 8);
        page.add(Kit.space(ctx.context, 24));
        return page.root;
    }

    private static View disabledSwitch(Screen ctx, String title, String subtitle, boolean on, String reason) {
        Kit.RowLayout row = Controls.switchRow(ctx.context, 0, 0, title, subtitle, on, null, value -> {});
        setEnabled(row, false);
        row.setAlpha(0.5f);
        row.setContentDescription(Kit.join(title, subtitle, on ? "On" : "Off", java.util.Collections.singletonList(reason)));
        return row;
    }

    private static void setEnabled(View view, boolean on) {
        view.setEnabled(on);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) setEnabled(group.getChildAt(i), on);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Diagnostics

    public static View diagnostics(Screen ctx, Route route) {
        ctx.title("Diagnostics");
        Kit.Page page = new Kit.Page(ctx.context, null);
        TextView intro = Brand.text(ctx.context, "Running checks…", Brand.Style.SUBTITLE, Brand.MUTED);
        page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, "Diagnostics", null));
        page.inset(intro, 0);
        page.add(Kit.section(ctx.context, "Checks"));
        FrameLayout checks = new FrameLayout(ctx.context);
        checks.addView(Kit.loading(ctx.context, 8));
        page.add(checks);
        FrameLayout previews = new FrameLayout(ctx.context);
        page.add(previews);
        LinearLayout buttons = Kit.vertical(ctx.context);
        page.add(buttons);
        RuntimeInfo info = ctx.data.runtimeInfo();

        ctx.data.diagnostics(results -> {
            checks.removeAllViews();
            Kit.Card wired = new Kit.Card(ctx.context);
            Kit.Card sample = new Kit.Card(ctx.context);
            int count = 0, attention = 0;
            StringBuilder summary = new StringBuilder("Moksha diagnostics · " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()) + "\n");
            summary.append("Moksha ").append(info.versionName).append(" (").append(info.buildType).append(") · Android ")
                .append(android.os.Build.VERSION.RELEASE).append(" · ").append(android.os.Build.MODEL).append("\n");
            for (DiagnosticCheck check : results) {
                if (check.preview) {
                    if (ctx.previews.on()) sample.add(checkRow(ctx, check));
                    continue;
                }
                count++;
                if (check.state == CheckState.WARNING || check.state == CheckState.FAILED) attention++;
                wired.add(checkRow(ctx, check));
                summary.append(stateMark(check.state)).append(' ').append(check.title).append(": ")
                    .append(check.value == null ? "" : check.value + " · ").append(check.detail == null ? "" : check.detail).append("\n");
            }
            checks.addView(wired, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            if (sample.getChildCount() > 0) {
                LinearLayout column = Kit.vertical(ctx.context);
                column.addView(Kit.sectionPreview(ctx.context, "Not reported yet"));
                column.addView(sample, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
                column.addView(Kit.previewFooter(ctx.context));
                previews.addView(column);
            }
            intro.setText("Last run just now · " + Copy.count(count, "check", "checks") + " · "
                + (attention == 0 ? "all passed" : Copy.count(attention, "needs", "need") + " attention"));
            String text = summary.toString();
            buttons.addView(Controls.block(ctx.context, Controls.primary(ctx.context, "Run all checks again", R.drawable.ns_refresh, ctx::refresh), 24));
            buttons.addView(Controls.block(ctx.context, Controls.secondary(ctx.context, "Copy diagnostics summary", R.drawable.ns_copy,
                () -> Kit.copy(ctx.context, "Diagnostics", text)), 8));
            if (ctx.previews.on()) {
                buttons.addView(Kit.sectionPreview(ctx.context, "Report"));
                Kit.Card report = new Kit.Card(ctx.context);
                report.add(new Kit.Row(ctx.context).tile(R.drawable.ns_file, Brand.TILE_ASSISTANT).title("Generate bug report")
                    .subtitle(Copy.COMING_LATER).enabled(false, "Moksha can't do this yet").build());
                buttons.addView(report, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0));
            }
            String footer = "Moksha " + info.versionName + (ctx.previews.on() ? " · Hacklet SDK " + info.sdkVersion + " · manifest schema " + info.manifestSchema : "");
            buttons.addView(Kit.footer(ctx.context, footer));
        });
        return page.root;
    }

    private static String stateMark(CheckState state) {
        switch (state) {
            case OK: return "[ok]";
            case WARNING: return "[warn]";
            case FAILED: return "[fail]";
            default: return "[info]";
        }
    }

    private static View checkRow(Screen ctx, DiagnosticCheck check) {
        int icon = R.drawable.ns_check_circle, tile = Brand.TILE_RUNTIME;
        String id = check.id == null ? "" : check.id;
        if (id.equals("webview")) { icon = R.drawable.ns_globe; tile = Brand.TILE_UPDATES; }
        else if (id.equals("gecko")) { icon = R.drawable.ns_compass; tile = Brand.TILE_LOGS; }
        else if (id.equals("bundles")) { icon = R.drawable.ns_shield; tile = Brand.TILE_SITES; }
        else if (id.startsWith("applet:")) { icon = R.drawable.ns_grid; tile = Brand.TILE_APPLETS; }
        else if (id.equals("storage")) { icon = R.drawable.ns_database; tile = Brand.TILE_STORAGE; }
        else if (id.equals("network")) { icon = R.drawable.ns_wifi; tile = Brand.TILE_UPDATES; }
        else if (id.equals("clock")) { icon = R.drawable.ns_clock; tile = Brand.TILE_RUNTIME; }
        else if (id.equals("updates")) { icon = R.drawable.ns_arrow_up; tile = Brand.TILE_UPDATES; }
        else if (id.equals("rate")) { icon = R.drawable.ns_pulse; tile = Brand.TILE_FACTORY; }
        else if (id.equals("servelets")) { icon = R.drawable.ns_server; tile = Brand.TILE_SERVELETS; }
        else if (id.equals("pending")) { icon = R.drawable.ns_inbox; tile = Brand.TILE_FACTORY; }
        else if (id.equals("crash")) { icon = R.drawable.ns_bolt; tile = Brand.TILE_NOTIFICATIONS; }
        String value = check.value == null ? "" : check.value;
        int color;
        switch (check.state) {
            case OK: color = Brand.PILL_GREEN_FG; value = "✓ " + value; break;
            case WARNING: color = Brand.PILL_AMBER_FG; value = "! " + value; break;
            case FAILED: color = Brand.DANGER; value = "✕ " + value; break;
            default: color = Brand.MUTED;
        }
        Kit.Row row = new Kit.Row(ctx.context).tile(icon, tile).title(check.title).subtitle(check.detail).value(value.trim()).valueColor(color)
            .state(check.state.name().toLowerCase(Locale.ROOT));
        if (id.equals("storage")) row.chevron().click(() -> ctx.push(Route.Name.StorageOverview));
        else if (id.equals("servelets")) row.chevron().click(() -> ctx.push(Route.Name.Servelets));
        else if (id.startsWith("applet:")) row.chevron().click(() -> ctx.open(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(id.substring(7))));
        return row.build();
    }
}
