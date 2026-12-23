package computer.nirvana.moksha.settings.screens

import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.DemoData
import computer.nirvana.moksha.settings.data.HostData
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.LogLine
import computer.nirvana.moksha.settings.data.Models.RuntimeInfo
import org.json.JSONException
import org.json.JSONObject
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.function.Consumer
import java.util.regex.Pattern

/**
 * The Assistant tab (plan 7.5): the home with the three intents and recent drafts, and the
 * issue composer for a problem (AssistantDraft) or a feature request (AssistantFeature).
 *
 *
 * Wired: drafts (pref `settings:drafts`), the included context (the applet's entry,
 * Moksha and the device, warning and error lines of the detailed log), the Markdown preview and
 * the signed-out submit, which opens GitHub's new-issue page with the title and body filled in.
 * Preview: AI drafting, the duplicate check, the coding agent, page reader records and
 * screenshots. Nothing here sends anything itself: GitHub opens in the browser for the user to file.
 */
object AssistantScreens {
    /** GitHub's new-issue URL stays at or under this length; longer bodies are cut. */
    const val URL_MAX: Int = 8000
    const val CUT_COPIED: String = "\n\n…(full context copied to clipboard)"
    const val CUT_PLAIN: String = "\n\n…(cut to fit the link)"
    private val LOG_WINDOW = 5L * 60 * 1000
    private val REPO: Pattern = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")

    // -----------------------------------------------------------------------------------------
    // Home
    fun home(ctx: Screen, route: Route): View {
        ctx.title("Assistant")
        val page = Kit.Page(ctx.context, null)
        page.add(Kit.largeTitle(ctx.context, "Assistant"))
        page.add(
            Kit.intro(
                ctx.context,
                "Say what's wrong or what you want. Assistant drafts an issue with the context "
                        + "and opens it on GitHub, in the right repository."
            )
        )

        val scoped = if (route.appletId == null) null else ctx.data.applet(route.appletId)
        val scopedId = if (scoped == null) null else scoped.id
        val report =
            Kit.Row(ctx.context).tile(R.drawable.ns_bug, Brand.DANGER).title("Report a problem")
                .subtitle("Context is attached automatically; you review it before filing")
                .chevron()
                .click(Runnable { ctx.push(of(Route.Name.AssistantDraft).applet(scopedId)) })
        if (scoped != null) {
            val chips = Kit.horizontal(ctx.context)
            chips.setPadding(0, Brand.dp(ctx.context, 6f), 0, 0)
            chips.addView(
                Status.pill(
                    ctx.context,
                    scoped.name + (if (scoped.version == null) "" else " " + scoped.version),
                    Tone.GRAY
                )
            )
            report.below(chips)
        }
        page.inset(Kit.card(ctx.context).add(report.build()), 4)
        page.inset(
            Kit.card(ctx.context)
                .add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_lightbulb, Brand.TILE_UPDATES)
                        .title("Request a feature")
                        .subtitle("Turns an idea into a user story with acceptance criteria")
                        .chevron()
                        .click(Runnable { ctx.push(of(Route.Name.AssistantFeature).applet(scopedId)) })
                        .build()
                ), 10
        )
        page.inset(
            Kit.card(ctx.context)
                .add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_question, Brand.TILE_SERVELETS)
                        .title("Ask about an applet")
                        .subtitle("What it can see, where its data lives, why it stopped").chevron()
                        .click(Runnable { askAbout(ctx) }).build()
                ), 10
        )

        val drafts = ctx.data.drafts()
        if (!drafts.isEmpty()) {
            page.add(Kit.section(ctx.context, "Recent drafts"))
            val card = page.card()
            var anyPreview = false
            for (draft in drafts) {
                card.add(draftRow(ctx, draft))
                anyPreview = anyPreview or draft.preview
            }
            page.add(
                Kit.footer(
                    ctx.context,
                    "Touch and hold a draft to delete it." + (if (anyPreview) " Drafts marked Preview are sample data." else "")
                )
            )
        }

        page.bottom(
            Controls.composer(
                ctx.context,
                "Describe the problem…",
                null,
                null,
                Consumer { text: String? ->
                    val draft = Models.Draft()
                    draft.kind = "bug"
                    draft.happened = text
                    draft.appletId = scopedId
                    draft.repo = defaultRepo(scoped)
                    ctx.data.saveDraft(draft)
                    ctx.push(of(Route.Name.AssistantDraft).applet(draft.appletId).filter(draft.id))
                })
        )
        return page.root
    }

    private fun draftRow(ctx: Screen, draft: Models.Draft): View {
        val feature = "feature" == draft.kind
        val title =
            "Draft: " + (if (blank(draft.title)) (if (blank(draft.happened)) "Untitled" else firstLine(
                draft.happened.orEmpty()
            )) else draft.title)
        val meta: MutableList<String?> = ArrayList<String?>()
        if (!blank(draft.repo)) meta.add(draft.repo)
        meta.add(if (feature) "enhancement" else "bug")
        val ago = Copy.ago(draft.updatedAt)
        if (ago != null) meta.add(ago)
        val row = Kit.Row(ctx.context).tile(R.drawable.ns_pencil, Brand.TILE_ABOUT).title(title)
            .subtitle(java.lang.String.join(" · ", meta)).chevron()
            .click(Runnable {
                ctx.push(
                    of(if (feature) Route.Name.AssistantFeature else Route.Name.AssistantDraft).applet(
                        draft.appletId
                    ).filter(draft.id)
                )
            })
            .longClick(Runnable {
                Sheets.confirm(
                    ctx.context,
                    "Delete this draft?",
                    title,
                    "Delete draft",
                    true,
                    Runnable {
                        ctx.data.deleteDraft(draft.id)
                        ctx.refresh()
                    })
            })
        if (draft.preview) row.accessory(Status.preview(ctx.context))
        return row.build()
    }

    /** "Ask about an applet": its page answers what it can see and where its data lives. */
    private fun askAbout(ctx: Screen) {
        val items: MutableList<Sheets.Item> = ArrayList<Sheets.Item>()
        for (applet in ctx.data.applets()) {
            if (applet.preview) continue
            items.add(
                Sheets.Item.applet(
                    applet.name, applet.accent, applet.icon,
                    Runnable {
                        ctx.open(
                            Nav.Tab.APPLETS,
                            of(Route.Name.AppletDetail).applet(applet.id)
                        )
                    })
            )
        }
        if (items.isEmpty()) {
            Sheets.confirm(
                ctx.context,
                "No applets yet",
                "Add an applet first; then its page answers what it can see and where its data lives.",
                "Add applet",
                false,
                Runnable { ctx.open(Nav.Tab.APPLETS, of(Route.Name.AddApplet)) })
            return
        }
        Sheets.actions(ctx.context, "Which applet?", items)
    }

    // -----------------------------------------------------------------------------------------
    // The issue composer
    fun draft(ctx: Screen, route: Route): View {
        return composer(ctx, route, false)
    }

    fun feature(ctx: Screen, route: Route): View {
        return composer(ctx, route, true)
    }

    /** Keyed by the route object of the stack entry, so a rebuild finds its draft again. */
    private val STATES: MutableMap<Route?, State?> = IdentityHashMap<Route?, State?>()

    private fun state(ctx: Screen, route: Route, feature: Boolean): State {
        var state = STATES.get(route)
        if (state != null) return state
        if (STATES.size > 24) STATES.clear()
        state = State()
        val saved = if (route.filter == null) null else ctx.data.draft(route.filter)
        if (saved != null) {
            state.draft = saved
        } else {
            val draft = Models.Draft()
            draft.kind = if (feature) "feature" else "bug"
            draft.appletId =
                if (route.appletId != null && ctx.data.applet(route.appletId) != null) route.appletId else null
            draft.repo =
                defaultRepo(if (draft.appletId == null) null else ctx.data.applet(draft.appletId))
            route.logLine?.let { prefillFromLog(ctx, draft, it) }
            state.draft = draft
        }
        STATES.put(route, state)
        return state
    }

    private fun prefillFromLog(ctx: Screen, draft: Models.Draft, json: String) {
        try {
            val applet = if (draft.appletId == null) null else ctx.data.applet(draft.appletId)
            val line = HostData.line(
                JSONObject(json),
                json,
                draft.appletId,
                if (applet == null) null else applet.name
            )
            val what =
                if (line.event != null) line.event else if (line.title != null) line.title else "Something"
            draft.title = what + (if (line.code != null) " fails with " + line.code else " fails")
            val meaning = if (line.code == null) null else Copy.error(line.code)
            draft.happened = ((if (line.message != null) line.message else what + " failed.")
                    + (if (meaning != null) " (" + meaning + ")" else "")
                    + (if (line.time > 0) "\nLogged at " + time(line.time) + "." else ""))
        } catch (ignored: JSONException) { /* Not a log line: start empty. */
        }
    }

    private fun composer(ctx: Screen, route: Route, feature: Boolean): View {
        val state = state(ctx, route, feature)
        val draft = state.draft
        val screenTitle = if (feature) "Feature request" else "New issue"
        ctx.title(screenTitle)
        val page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), Runnable { ctx.back() }, screenTitle)
        )
        val applet = if (draft.appletId == null) null else ctx.data.applet(draft.appletId)
        val submit = Controls.primary(
            ctx.context,
            "Open on GitHub",
            R.drawable.ns_external,
            Runnable { submit(ctx, state) })
        val changed = Runnable {
            val hasText =
                !blank(draft.title) || !blank(draft.happened) || !blank(draft.steps) || !blank(draft.expected)
            if (hasText || draft.id != null) ctx.data.saveDraft(draft)
            submit.setEnabled(canSubmit(draft))
        }

        if (route.logLine != null) {
            page.inset(
                Status.note(
                    ctx.context,
                    Status.Note.INFO,
                    "From the log.",
                    "The title and description start from the log line you reported. Edit them before filing."
                ), 8
            )
        }

        // Applet, repository and the text
        page.add(
            Kit.section(
                ctx.context, if (feature) "Feature request" else "Draft issue",
                Status.pill(
                    ctx.context,
                    if (feature) "enhancement" else "bug",
                    if (feature) Tone.BLUE else Tone.RED
                )
            )
        )
        val where = page.card()
        val appletRow = Kit.Row(ctx.context).title("Applet").chevron()
            .click(Runnable { chooseApplet(ctx, state) })
        if (applet != null) appletRow.applet(
            applet.name,
            applet.accent,
            applet.icon,
            Brand.TILE_ROW
        ).value(applet.name)
        else appletRow.icon(R.drawable.ic_moksha_mark, Brand.ACCENT).value("Moksha itself")
        where.add(appletRow.build())
        val fields = Kit.vertical(ctx.context)
        val repo = Controls.field(
            ctx.context, "Repository", draft.repo, "owner/name on GitHub",
            Consumer { text: String? ->
                draft.repo = text.orEmpty().trim { it <= ' ' }
                changed.run()
            })
        fields.addView(repo, LinearLayout.LayoutParams(-1, -2))
        fields.addView(
            Controls.field(ctx.context, "Title", draft.title, null, Consumer { text: String? ->
                draft.title = text
                changed.run()
            }),
            Kit.margins(ctx.context, 0, 12, 0)
        )
        fields.addView(label(ctx, if (feature) "What would you like?" else "What happened"))
        fields.addView(
            Controls.multiline(
                ctx.context,
                if (feature) "As a reader, I want…, so I can…" else "Upvoting on a story page does nothing",
                draft.happened,
                3,
                Consumer { text: String? ->
                    draft.happened = text
                    changed.run()
                })
        )
        fields.addView(
            label(
                ctx,
                if (feature) "How would you know it works?" else "Steps to reproduce"
            )
        )
        fields.addView(
            Controls.multiline(
                ctx.context,
                if (feature) "One acceptance criterion per line" else "1. Open a story\n2. Tap the arrow",
                draft.steps,
                2,
                Consumer { text: String? ->
                    draft.steps = text
                    changed.run()
                })
        )
        if (!feature) {
            fields.addView(label(ctx, "What you expected"))
            fields.addView(
                Controls.multiline(
                    ctx.context,
                    "The story is upvoted",
                    draft.expected,
                    2,
                    Consumer { text: String? ->
                        draft.expected = text
                        changed.run()
                    })
            )
        }
        where.padded(fields)
        if (applet != null && applet.path != null) {
            page.add(
                Kit.footer(
                    ctx.context,
                    "This repository holds several applets, so the title starts with [" + applet.id + "]."
                )
            )
        }

        // Included context
        page.add(Kit.section(ctx.context, "Included context"))
        val context = page.card()
        if (applet != null) {
            context.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_grid,
                    Brand.TILE_APPLETS,
                    "Applet and version",
                    appletLine(applet) + " · " + Copy.size(appletContext(applet).length.toLong()),
                    state.includeApplet,
                    null,
                    Consumer { on: Boolean -> state.includeApplet = on })
            )
        }
        context.add(
            Controls.switchRow(
                ctx.context,
                R.drawable.ns_phone,
                Brand.TILE_RUNTIME,
                "Device and runtime details",
                deviceLine(ctx) + " · " + Copy.size(deviceContext(ctx, applet).length.toLong()),
                state.includeDevice,
                null,
                Consumer { on: Boolean -> state.includeDevice = on })
        )
        if (!feature && applet != null) {
            val logs = state.logs
            val logTitle = "Warnings and errors, last 5 minutes"
            if (!ctx.data.logState(applet.id).on) {
                context.add(
                    Controls.switchRow(
                        ctx.context,
                        R.drawable.ns_file,
                        Brand.TILE_LOGS,
                        logTitle,
                        "Turn on the detailed log for " + applet.name + " to include them",
                        false,
                        "Detailed log is off",
                        null
                    )
                )
            } else if (logs == null) {
                context.add(
                    Controls.switchRow(
                        ctx.context,
                        R.drawable.ns_file,
                        Brand.TILE_LOGS,
                        logTitle,
                        "Reading the log…",
                        state.includeLogs,
                        null,
                        Consumer { on: Boolean -> state.includeLogs = on })
                )
                readLogs(ctx, applet.id, state)
            } else if (logs.isEmpty()) {
                context.add(
                    Controls.switchRow(
                        ctx.context, R.drawable.ns_file, Brand.TILE_LOGS, logTitle,
                        "None in the last 5 minutes", false, "Nothing to include", null
                    )
                )
            } else {
                context.add(
                    Controls.switchRow(
                        ctx.context,
                        R.drawable.ns_file,
                        Brand.TILE_LOGS,
                        logTitle,
                        Copy.count(logs.size, "line", "lines") + " · " + Copy.size(
                            logContext(logs).length.toLong()
                        ),
                        state.includeLogs,
                        null,
                        Consumer { on: Boolean -> state.includeLogs = on })
                )
            }
        }
        if (ctx.previews.on()) {
            if (!feature) {
                context.add(
                    Controls.switchRow(
                        ctx.context, R.drawable.ns_eye, Brand.DOT_AMBER, "Page reader records",
                        "May contain personal data", false, Copy.COMING_LATER, null
                    )
                )
            }
            context.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_image,
                    Brand.TILE_ABOUT,
                    if (feature) "Annotated screenshot" else "Screenshot",
                    Copy.COMING_LATER,
                    false,
                    Copy.COMING_LATER,
                    null
                )
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Only what's switched on goes into the issue body. Preview shows exactly what GitHub receives."
            )
        )

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Before filing"))
            val later = page.card()
            later.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_sparkle, Brand.ACCENT)
                    .title("Draft with AI")
                    .subtitle("Sample text; the real model comes later").chevron()
                    .click(Runnable { aiDraft(ctx, applet, feature) }).build()
            )
            later.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_search, Brand.MUTED)
                    .title("Check for similar issues")
                    .subtitle(Copy.AFTER_SIGN_IN).enabled(false, Copy.AFTER_SIGN_IN).build()
            )
            later.add(
                Kit.Row(ctx.context).icon(R.drawable.ns_bot, Brand.MUTED)
                    .title(if (feature) "Start a coding agent on it" else "Ask the coding agent")
                    .subtitle(Copy.AFTER_SIGN_IN).enabled(false, Copy.AFTER_SIGN_IN).build()
            )
            page.add(Kit.previewFooter(ctx.context))
        }

        if (draft.id != null) {
            page.add(Kit.space(ctx.context, 24))
            val danger = page.card()
            danger.add(Kit.action(ctx.context, "Delete draft", true, null, Runnable {
                Sheets.confirm(
                    ctx.context,
                    "Delete this draft?",
                    "It's removed from this phone. Nothing was sent.",
                    "Delete draft",
                    true,
                    Runnable {
                        ctx.data.deleteDraft(draft.id)
                        STATES.remove(route)
                        ctx.back()
                    })
            }))
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Drafts are saved on this phone as you type. Open on GitHub fills in a new issue in your browser; "
                        + "nothing is sent until you submit it there."
            )
        )

        submit.setEnabled(canSubmit(draft))
        page.bottom(
            Controls.actionBar(
                ctx.context,
                Controls.secondary(
                    ctx.context,
                    "Preview",
                    R.drawable.ns_eye,
                    Runnable { preview(ctx, state) }),
                submit
            )
        )
        return page.root
    }

    private fun label(ctx: Screen, text: String?): TextView {
        val view = Brand.text(ctx.context, text, Brand.Style.LABEL, Brand.MUTED)
        view.setPadding(
            Brand.dp(ctx.context, 2f),
            Brand.dp(ctx.context, 14f),
            0,
            Brand.dp(ctx.context, 6f)
        )
        return view
    }

    private fun canSubmit(draft: Models.Draft): Boolean {
        return REPO.matcher(draft.repo.orEmpty()).matches() && !blank(draft.title)
    }

    private fun chooseApplet(ctx: Screen, state: State) {
        val items: MutableList<Sheets.Item> = ArrayList<Sheets.Item>()
        items.add(
            Sheets.Item(
                R.drawable.ic_moksha_mark,
                "Moksha itself",
                false,
                Runnable { setApplet(ctx, state, null) })
        )
        for (applet in ctx.data.applets()) {
            if (applet.preview) continue
            items.add(
                Sheets.Item.applet(
                    applet.name,
                    applet.accent,
                    applet.icon,
                    Runnable { setApplet(ctx, state, applet) })
            )
        }
        Sheets.actions(ctx.context, "Which applet is it about?", items)
    }

    private fun setApplet(ctx: Screen, state: State, applet: Models.Applet?) {
        val draft = state.draft
        val oldDefault =
            defaultRepo(if (draft.appletId == null) null else ctx.data.applet(draft.appletId))
        draft.appletId = if (applet == null) null else applet.id
        if (blank(draft.repo) || draft.repo == oldDefault) draft.repo = defaultRepo(applet)
        state.request = null
        state.logs = null
        if (draft.id != null) ctx.data.saveDraft(draft)
        ctx.refresh()
    }

    /** The applet's own repository, or the runtime's for Moksha itself. */
    private fun defaultRepo(applet: Models.Applet?): String? {
        if (applet == null) return "nirvanacp/moksha"
        return applet.repository
    }

    private fun readLogs(ctx: Screen, appletId: String?, state: State) {
        if (state.request != null) return
        val request = Any()
        state.request = request
        ctx.data.logs(appletId, 500, Consumer { lines ->
            // A previous applet's diagnostics must never enter a new issue.
            if (state.request !== request) return@Consumer
            state.request = null
            if (ctx.activity.isDestroyed || state.draft.appletId != appletId) return@Consumer
            val since = System.currentTimeMillis() - LOG_WINDOW
            state.logs = lines.filterTo(mutableListOf()) {
                it.time >= since && (it.level == Models.Level.ERROR || it.level == Models.Level.WARNING)
            }
            ctx.refresh()
        })
    }

    // -----------------------------------------------------------------------------------------
    // Context and body
    private fun appletLine(applet: Models.Applet): String {
        return applet.name + (if (applet.version == null) "" else " " + applet.version) + " · " + Copy.channel(
            applet.sourceKind
        )
    }

    private fun appletContext(applet: Models.Applet): String {
        val text = StringBuilder()
        text.append("- Applet: ").append(applet.name).append(" (`").append(applet.id).append("`)")
        if (applet.version != null) text.append(" ").append(applet.version)
        text.append("\n- Source: ").append(Copy.channel(applet.sourceKind))
        if (applet.repository != null) text.append(" · ").append(applet.repository)
        if (applet.path != null) text.append(" · `").append(applet.path).append("`")
        if (applet.bundleSha256 != null) text.append("\n- Bundle: `")
            .append(Copy.shortHash(applet.bundleSha256)).append("`")
        return text.append('\n').toString()
    }

    private fun deviceLine(ctx: Screen): String {
        val info = ctx.data.runtimeInfo()
        return Build.MODEL + " · Android " + Build.VERSION.RELEASE + " · Moksha " + info.versionName
    }

    private fun deviceContext(ctx: Screen, applet: Models.Applet?): String {
        val info = ctx.data.runtimeInfo()
        val text = StringBuilder()
        text.append("- Moksha: ").append(info.versionName).append(" (").append(info.buildType)
            .append(")")
        if (applet != null) text.append(" · engine: ").append(engineName(ctx, applet.id, info))
        text.append("\n- Android: ").append(Build.VERSION.RELEASE).append(" (API ")
            .append(Build.VERSION.SDK_INT).append(")")
        text.append("\n- Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append('\n')
        return text.toString()
    }

    private fun engineName(ctx: Screen, appletId: String?, info: RuntimeInfo): String {
        var engine: String?
        try {
            engine = ctx.actions.engine(appletId)
        } catch (error: RuntimeException) {
            engine = null
        }
        if ("gecko" == engine) return "GeckoView " + info.geckoVersion
        return "Android System WebView" + (if (info.webViewVersion == null) "" else " " + info.webViewVersion)
    }

    private fun logContext(lines: MutableList<LogLine>): String {
        val text = StringBuilder()
        for (i in lines.indices.reversed()) {
            val line = lines.get(i)
            text.append(time(line.time)).append(' ').append(line.level.name)
            if (line.event != null) text.append(' ').append(line.event)
            if (line.code != null) text.append(' ').append(line.code)
            line.message?.let { text.append(' ').append(it.replace('\n', ' ')) }
            text.append('\n')
        }
        return text.toString()
    }

    /** The issue title, with the applet id first for a repository that holds several applets. */
    fun title(ctx: Screen, draft: Models.Draft): String {
        var title = draft.title.orEmpty().trim { it <= ' ' }
        val applet = if (draft.appletId == null) null else ctx.data.applet(draft.appletId)
        if (applet != null && applet.path != null && !title.startsWith("[" + applet.id + "]")) title =
            "[" + applet.id + "] " + title
        return if (title.length > 256) title.substring(0, 256) else title
    }

    /** The exact Markdown body GitHub receives, before any cut to fit the link. */
    private fun body(ctx: Screen, state: State): String {
        val draft = state.draft
        val feature = "feature" == draft.kind
        val applet = if (draft.appletId == null) null else ctx.data.applet(draft.appletId)
        val body = StringBuilder()
        if (feature) {
            section(body, "What I'd like", draft.happened)
            section(body, "Acceptance criteria", bullets(draft.steps))
        } else {
            section(body, "What happened", draft.happened)
            section(body, "Steps to reproduce", draft.steps)
            section(body, "Expected", draft.expected)
        }
        val appletOn = applet != null && state.includeApplet
        if (appletOn || state.includeDevice) {
            body.append("### Context\n")
            if (appletOn) body.append(appletContext(applet))
            if (state.includeDevice) body.append(deviceContext(ctx, applet))
            body.append('\n')
        }
        val logs = state.logs
        if (!feature && applet != null && state.includeLogs && logs != null && !logs.isEmpty() && ctx.data.logState(
                applet.id
            ).on
        ) {
            body.append("<details><summary>Warnings and errors, last 5 minutes (")
                .append(logs.size).append(")</summary>\n\n```\n")
                .append(logContext(logs)).append("```\n</details>\n\n")
        }
        body.append("_Drafted with the Assistant in Moksha._")
        return body.toString()
    }

    private fun section(body: StringBuilder, heading: String?, text: String?) {
        if (blank(text)) return
        body.append("### ").append(heading).append('\n').append(text.orEmpty().trim { it <= ' ' })
            .append("\n\n")
    }

    private fun bullets(lines: String?): String? {
        if (lines.isNullOrBlank()) return null
        val out = StringBuilder()
        for (line in lines.split("\n".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()) {
            var trimmed = line.trim { it <= ' ' }
            if (trimmed.isEmpty()) continue
            if (!trimmed.startsWith("- ") && !trimmed.startsWith("* ")) trimmed = "- [ ] " + trimmed
            out.append(trimmed).append('\n')
        }
        return out.toString()
    }

    /**
     * GitHub's new-issue URL with the title and body filled in, kept to [.URL_MAX]
     * characters: a longer body is cut at a character boundary and ends with `suffix`.
    */
    fun issueUrl(repo: String, title: String?, body: String, suffix: String?): String {
        val base = "https://github.com/" + repo + "/issues/new?title=" + encode(title) + "&body="
        val full = base + encode(body)
        if (full.length <= URL_MAX) return full
        var low = 0
        var high = body.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if ((base + encode(body.substring(0, mid) + suffix)).length <= URL_MAX) low = mid
            else high = mid - 1
        }
        if (low > 0 && Character.isHighSurrogate(body.get(low - 1))) low--
        return base + encode(body.substring(0, low) + suffix)
    }

    private fun encode(text: String?): String {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        } catch (impossible: UnsupportedEncodingException) {
            throw IllegalStateException(impossible)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Preview and submit
    private fun preview(ctx: Screen, state: State) {
        val column = Kit.vertical(ctx.context)
        column.setPadding(Brand.dp(ctx.context, 20f), 0, Brand.dp(ctx.context, 20f), 0)
        val title = title(ctx, state.draft)
        column.addView(
            Brand.text(
                ctx.context,
                if (title.isEmpty()) "No title yet" else title,
                Brand.Style.BODY_STRONG,
                if (title.isEmpty()) Brand.FAINT else Brand.INK
            )
        )
        val repo = if (blank(state.draft.repo)) "No repository yet" else state.draft.repo
        column.addView(
            Brand.text(ctx.context, repo, Brand.Style.SUBTITLE, Brand.MUTED),
            Kit.margins(ctx.context, 0, 2, 12)
        )
        column.addView(Visuals.codeBlock(ctx.context, body(ctx, state), "Issue body"))
        val note = Brand.text(
            ctx.context,
            "This is the Markdown GitHub receives. A body longer than a link can carry is cut, "
                    + "and you're offered a full copy first.",
            Brand.Style.FOOTER,
            Brand.MUTED
        )
        note.setPadding(0, Brand.dp(ctx.context, 10f), 0, 0)
        column.addView(note)
        Sheets.show(ctx.context, "Preview", column)
    }

    /**
     * The signed-out submit (AST-3): asks whether to copy the full report first, then opens
     * GitHub's new-issue page in the browser. Nothing is sent from the phone.
    */
    private fun submit(ctx: Screen, state: State) {
        val draft = state.draft
        if (!canSubmit(draft)) return
        val destination = draft.repo ?: return
        if (draft.id == null) ctx.data.saveDraft(draft)
        val title = title(ctx, draft)
        val body = body(ctx, state)
        val cut = !issueUrl(destination, title, body, CUT_COPIED).endsWith(encode(body))
        val column = Kit.vertical(ctx.context)
        column.setPadding(Brand.dp(ctx.context, 20f), 0, Brand.dp(ctx.context, 20f), 0)
        column.addView(
            Brand.text(
                ctx.context, if (cut)
                    "The report is longer than a link can carry, so GitHub opens with the body cut short. Copy the full report to the clipboard first, so you can paste it there?"
                else
                    "GitHub opens in your browser with the title and body filled in, for you to review and submit. Copy the full report to the clipboard first, as a backup?",
                Brand.Style.BODY, Brand.MUTED
            )
        )
        lateinit var dialog: BottomSheetDialog
        column.addView(
            Controls.block(
                ctx.context,
                Controls.primary(ctx.context, "Copy and open GitHub", Runnable {
                    dialog.dismiss()
                    Kit.copy(ctx.context, "Issue report", title + "\n\n" + body)
                    ProjectScreens.openGitHub(ctx, issueUrl(destination, title, body, CUT_COPIED))
                }),
                18
            )
        )
        column.addView(
            Controls.block(
                ctx.context,
                Controls.secondary(ctx.context, "Open without copying", Runnable {
                    dialog.dismiss()
                    ProjectScreens.openGitHub(ctx, issueUrl(destination, title, body, CUT_PLAIN))
                }),
                8
            )
        )
        column.addView(
            Controls.block(
                ctx.context,
                Controls.text(ctx.context, "Cancel", Runnable { dialog.dismiss() }),
                6
            )
        )
        dialog = Sheets.show(ctx.context, "Open on GitHub", column)
    }

    /** (P) AI drafting: a canned draft and the note that it needs a model provider. */
    private fun aiDraft(ctx: Screen, applet: Models.Applet?, feature: Boolean) {
        val column = Kit.vertical(ctx.context)
        column.setPadding(Brand.dp(ctx.context, 20f), 0, Brand.dp(ctx.context, 20f), 0)
        column.addView(
            Status.note(
                ctx.context,
                Status.Note.INFO,
                R.drawable.ns_sparkle,
                "Preview.",
                "AI drafting needs a model provider. Coming later."
            )
        )
        val sample = DemoData.aiDraft(if (applet == null) "Moksha" else applet.name, feature)
        column.addView(Kit.space(ctx.context, 12))
        column.addView(Visuals.bubble(ctx.context, sample[0], true))
        column.addView(Visuals.bubble(ctx.context, sample[1], false))
        val note = Brand.text(
            ctx.context,
            "Sample data. Moksha doesn't report this yet.",
            Brand.Style.FOOTER,
            Brand.MUTED
        )
        note.setPadding(0, Brand.dp(ctx.context, 10f), 0, 0)
        column.addView(note)
        Sheets.show(ctx.context, "Draft with AI", column)
    }

    // -----------------------------------------------------------------------------------------
    private fun blank(text: String?): Boolean {
        return text == null || text.trim { it <= ' ' }.isEmpty()
    }

    private fun firstLine(text: String): String {
        var line = text.trim { it <= ' ' }
        val end = line.indexOf('\n')
        if (end >= 0) line = line.substring(0, end)
        return if (line.length > 60) line.substring(0, 60) + "…" else line
    }

    private fun time(millis: Long): String {
        return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(millis))
    }

    /** What a composer keeps across rebuilds of the same stack entry. */
    private class State {
        lateinit var draft: Models.Draft
        var includeApplet: Boolean = true
        var includeDevice: Boolean = true
        var includeLogs: Boolean = false

        /** Warning and error lines from the last five minutes; null until read. */
        var logs: MutableList<LogLine>? = null
        var request: Any? = null
    }
}
