package computer.nirvana.moksha.settings.screens

import android.content.DialogInterface
import android.widget.TextView.OnEditorActionListener
import android.widget.TextView
import android.widget.FrameLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.google.android.material.textfield.TextInputLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Controls.SearchField
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Kit.RowLayout
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.Visuals.Step
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.Repo
import computer.nirvana.moksha.ui.Ui
import java.util.function.Consumer
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

/**
 * Adding an applet (AddApplet and its steps: choose an applet, choose a version, checking), the
 * review before anything installs (InstallReview) and the installed confirmation (InstallDone),
 * plan 7.2. The host drives the flow: `Shell` hands its commands to `SettingsApp`,
 * which calls the entry points here. What each command means and which event each button sends
 * is ported one to one from `ui/AddFlow` and `ui/Review`; only the presentation is new.
 *
 *
 * The steps are AddApplet routes on the Applets tab: no filter for the repository page, then
 * [.PICK], [.VERSION] and [.CHECKING]. Their state lives in [Flow], so a
 * rebuild (a host refresh, a font change) shows the same step.
 */
object AddScreens {
    const val PICK: String = "pick"
    const val VERSION: String = "version"
    const val CHECKING: String = "checking"

    /** "Your repositories" shows this many rows, and this many more per "Show more". */
    const val REPO_STEP: Int = 8

    // -----------------------------------------------------------------------------------------
    // Moving between steps
    private fun add(): Route {
        return Route.of(Route.Name.AddApplet)
    }

    private fun add(step: String?): Route {
        return Route.of(Route.Name.AddApplet).filter(step)
    }

    private fun has(ctx: Screen, route: Route): Boolean {
        return ctx.nav.has(Nav.Tab.APPLETS, route::equals)
    }

    /** Shows a step on the Applets tab: rebuilt in place when on top, otherwise moved to the top. */
    fun step(ctx: Screen, route: Route) {
        if (ctx.nav.tab() === Nav.Tab.APPLETS && ctx.nav.top().equals(route)) {
            ctx.refresh()
            return
        }
        ctx.nav.drop(Nav.Tab.APPLETS, route::equals)
        ctx.nav.open(Nav.Tab.APPLETS, route)
    }

    fun remove(ctx: Screen, route: Route) {
        ctx.nav.drop(Nav.Tab.APPLETS, route::equals)
    }

    /** Opens the repository page, optionally filled in and aimed at one applet of it. */
    fun open(ctx: Screen, prefill: String?, appletId: String?) {
        val flow: Flow = ctx.flow
        flow.input = if (prefill == null) "" else prefill
        flow.preferred = appletId
        flow.error = null
        flow.busy = false
        step(ctx, add())
        if (prefill != null) find(ctx)
    }

    /** Asks the host for another version of an installed GitHub or GitLab applet; GitLab's comes as "gitlab:group/project". */
    @JvmStatic
    fun changeVersion(ctx: Screen, repository: String?, appletId: String?) {
        if (repository == null) return
        ctx.flow.queue.clear()
        open(ctx, repository, appletId)
    }

    private fun finding(ctx: Screen): Boolean {
        return ctx.flow.busy && has(ctx, add())
    }

    /** A host error while the repository page is finding becomes the page's error box. */
    fun error(ctx: Screen, message: String?): Boolean {
        remove(ctx, add(CHECKING))
        ctx.flow.updates.clear()
        if (!finding(ctx)) return false
        ctx.flow.busy = false
        ctx.flow.error = message
        step(ctx, add())
        return true
    }

    /**
     * Progress the flow shows itself: "Reading…" while finding, and "Downloading NAME VERSION…"
     * as the checking step. Returns false for messages the shell shows as a dialog.
    */
    fun progress(ctx: Screen, message: String?): Boolean {
        if (message == null) {
            Handler(Looper.getMainLooper()).post(Runnable { remove(ctx, add(CHECKING)) })
            return true
        }
        if (message.startsWith("Reading ") && has(ctx, add())) return true
        if (message.startsWith("Downloading ")) {
            val rest = message.substring("Downloading ".length).replace("[….]+$".toRegex(), "")
            val space = rest.lastIndexOf(' ')
            ctx.flow.checkingName = if (space < 0) rest else rest.substring(0, space)
            ctx.flow.checkingVersion = if (space < 0) null else rest.substring(space + 1)
            step(ctx, add(CHECKING))
            return true
        }
        return false
    }

    fun repositoryApplets(ctx: Screen, command: JSONObject) {
        val flow: Flow = ctx.flow
        flow.busy = false
        flow.error = null
        flow.repository = command
        val applets: JSONArray? = command.optJSONArray("applets")
        if (applets == null || applets.length() == 0) {
            flow.error = if (Ui.str(
                    command,
                    "note"
                ) != null
            ) command.optString("note") else "This repository has no applets built with Hacklet."
            step(ctx, add())
            return
        }
        if (has(ctx, add())) step(ctx, add())
        var match: JSONObject? = null
        for (i in 0..<applets.length()) {
            if (applets.optJSONObject(i).optString("appletId") == flow.preferred) match =
                applets.optJSONObject(i)
        }
        if (match == null && applets.length() == 1) match = applets.optJSONObject(0)
        if (match != null) {
            flow.fromPick = false
            choose(ctx, match)
        } else {
            flow.checked.clear()
            flow.checked.add(applets.optJSONObject(0))
            step(ctx, add(PICK))
        }
    }

    /** Closes every step of the add flow, after a review or an install. */
    fun finish(ctx: Screen) {
        ctx.nav.drop(
            Nav.Tab.APPLETS,
            { route -> route.name === Route.Name.AddApplet && route.filter != null })
        remove(ctx, add())
    }

    private fun cancel(ctx: Screen) {
        // Back from the versions to the applet picker keeps the host's flow and its candidates.
        if (ctx.nav.top().equals(add(VERSION)) && ctx.flow.fromPick) {
            ctx.back()
            return
        }
        ctx.actions.cancelFlow()
        ctx.flow.queue.clear()
        ctx.nav.drop(
            Nav.Tab.APPLETS,
            { route -> route.name === Route.Name.AddApplet && route.filter != null })
    }

    private fun leaveAdd(ctx: Screen) {
        val flow: Flow = ctx.flow
        if (flow.busy) ctx.actions.cancelFlow()
        flow.busy = false
        flow.error = null
        flow.input = ""
        flow.preferred = null
        flow.repoQuery = ""
        flow.repoLimit = REPO_STEP
        flow.queue.clear()
        remove(ctx, add())
    }

    /** Android Back on a flow screen runs its own leave action; false for any other screen. */
    fun back(ctx: Screen): Boolean {
        val top: Route = ctx.nav.top()
        when (top.name) {
            Route.Name.AddApplet -> {
                if (top.filter == null) leaveAdd(ctx)
                else cancel(ctx)
                return true
            }

            Route.Name.InstallReview, Route.Name.UpdateReview -> {
                answer(ctx, false)
                return true
            }

            Route.Name.InstallDone -> {
                done(ctx)
                return true
            }

            else -> return false
        }
    }

    // -----------------------------------------------------------------------------------------
    // AddApplet: the repository page
    fun addApplet(ctx: Screen, route: Route): View? {
        if (PICK == route.filter) return if (ctx.flow.repository == null) null else pick(ctx)
        if (VERSION == route.filter) return if (ctx.flow.chosen == null) null else AddScreens.version(
            ctx
        )
        if (CHECKING == route.filter) return checking(ctx)
        val flow: Flow = ctx.flow
        val context: Context = ctx.context
        ctx.title("Add applet")
        val page: Kit.Page = Kit.Page(
            context,
            Kit.bar(context, ctx.backLabel(), Runnable { leaveAdd(ctx) }, "Add applet")
        )

        page.add(Kit.section(context, "From a repository"))
        val submit: View = Controls.primary(
            context,
            if (flow.error == null) "Find applet" else "Try again",
            Runnable { find(ctx) })
        submit.setEnabled(!flow.busy && !flow.input.trim { it <= ' ' }.isEmpty())
        val field: TextInputLayout = Controls.repositoryField(
            context,
            flow.input,
            "Enter owner/repo, or paste a GitHub or GitLab link to a repository, folder or release.",
            Consumer { value: String? ->
                flow.input = value.orEmpty()
                submit.setEnabled(!flow.busy && flow.input.isNotBlank())
            })
        val edit = requireNotNull(field.editText)
        field.setPlaceholderText("owner/repository")
        edit.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        edit.setImeOptions(EditorInfo.IME_ACTION_GO)
        edit.setSelection(flow.input.length)
        edit.setOnEditorActionListener(OnEditorActionListener { v: TextView?, action: Int, event: KeyEvent? ->
            if (action != EditorInfo.IME_ACTION_GO) return@OnEditorActionListener false
            find(ctx)
            true
        })
        field.setEnabled(!flow.busy)
        if (flow.error != null) field.setBoxStrokeColor(Brand.DANGER)
        page.inset(field, 0)

        if (flow.error != null) {
            page.inset(
                Status.note(
                    context,
                    Status.Note.ERROR,
                    "Couldn't load this repository.",
                    flow.error
                ), 12
            )
        } else if (flow.busy) {
            page.inset(Kit.spinnerLine(context, "Finding applets…"), 8)
        }

        if (flow.error != null) {
            page.inset(
                Controls.pair(
                    context, submit,
                    Controls.secondary(context, "Back", Runnable { leaveAdd(ctx) })
                ), 16
            )
        } else if (!flow.busy) {
            page.add(Controls.block(context, submit, 16))
        }

        if (!flow.busy) {
            if (Accounts.any()) ownRepositories(ctx, page)

            page.add(Kit.section(context, "Other ways"))
            val other: Card = page.card()
            other.add(
                Kit.Row(context).tile(R.drawable.ns_file, Brand.TILE_APPLETS).title("Add from file")
                    .subtitle("Choose a .bundle.json or .zip file from your phone.")
                    .subtitleLines(3).chevron()
                    .click(ctx.actions::pickFile).build()
            )
            other.add(
                Kit.Row(context).tile(R.drawable.ns_folder, Brand.TILE_APPLETS)
                    .title("Add from folder")
                    .subtitle("Choose a folder with a built applet.").subtitleLines(3).chevron()
                    .click(ctx.actions::pickFolder).build()
            )
            other.add(
                Kit.Row(context).tile(R.drawable.ns_branch, Brand.TILE_FACTORY)
                    .title("Browse repositories")
                    .subtitle("Opens Factory").chevron()
                    .click(Runnable { ctx.open(Nav.Tab.FACTORY, Route.of(Route.Name.Factory)) })
                    .build()
            )

            // Keyed by what the flow takes ("owner/name" or "gitlab:group/project"); the row shows the plain name.
            val before: MutableMap<String?, String?> = LinkedHashMap<String?, String?>()
            val shown: MutableMap<String?, String?> = LinkedHashMap<String?, String?>()
            for (entry in ctx.ui().entries()) {
                val repo: String? = Ui.str(entry, "repository")
                if (repo == null) continue
                val input: String? = Ui.repositoryInput(Ui.str(entry, "sourceKind"), repo)
                before.merge(
                    input,
                    entry.optString("name")
                ) { a: String?, b: String? -> a + ", " + b }
                shown.put(input, repo)
            }
            if (!before.isEmpty()) {
                page.add(Kit.section(context, "Previous repositories"))
                val card: Card = page.card()
                for (item in before.entries) {
                    card.add(
                        Kit.Row(context).icon(R.drawable.ns_branch, Brand.MUTED)
                            .title(shown.get(item.key)).subtitle(item.value)
                            .chevron().click(Runnable {
                                flow.input = item.key.orEmpty()
                                flow.preferred = null
                                find(ctx)
                            }).build()
                    )
                }
            }
        }
        page.add(
            Kit.footer(
                context,
                "You can check what each applet can access before you install it."
            )
        )
        return page.root
    }

    /**
     * The signed-in accounts' own repositories, private ones included: a filter, the matches
     * [.REPO_STEP] at a time, and a tap finds the applets in one.
    */
    private fun ownRepositories(ctx: Screen, page: Kit.Page) {
        val context: Context = ctx.context
        val flow: Flow = ctx.flow
        page.add(Kit.section(context, "Your repositories"))
        val repos: MutableList<Repo>? = ctx.data.ownRepos()
        if (repos == null) {
            page.inset(Kit.spinnerLine(context, "Loading your repositories…"), 0)
            return
        }
        if (repos.isEmpty()) {
            page.inset(
                Status.note(
                    context,
                    Status.Note.INFO,
                    null,
                    "No repositories found in your Git accounts."
                ), 0
            )
            return
        }
        val rows: LinearLayout = Kit.vertical(context)
        val filter: SearchField =
            Controls.search(context, "Filter your repositories", Consumer { query: String? ->
                flow.repoQuery = if (query == null) "" else query
                flow.repoLimit = REPO_STEP
                fillRepositories(ctx, rows, repos)
            })
        filter.input.setText(flow.repoQuery)
        filter.input.setSelection(flow.repoQuery.length)
        if (repos.size > REPO_STEP) page.inset(filter, 0)
        page.add(rows)
        fillRepositories(ctx, rows, repos)
    }

    private fun fillRepositories(ctx: Screen, rows: LinearLayout, repos: MutableList<Repo>) {
        val context: Context = ctx.context
        val flow: Flow = ctx.flow
        rows.removeAllViews()
        val query = flow.repoQuery.trim { it <= ' ' }.lowercase()
        val matches: MutableList<Repo> = ArrayList<Repo>()
        for (repo in repos) {
            if (query.isEmpty() || repo.fullName.lowercase().contains(query)) matches.add(repo)
        }
        if (matches.isEmpty()) {
            rows.addView(
                Brand.text(
                    context,
                    "No repositories match.",
                    Brand.Style.BODY,
                    Brand.MUTED
                ), Kit.margins(context, 20, 8, 8)
            )
            return
        }
        val card: Card = Card(context)
        val count = min(flow.repoLimit, matches.size)
        for (i in 0..<count) {
            val repo: Repo = matches.get(i)
            val gitlab = "GitLab" == repo.provider
            val open =
                repo.visibility == null || "Public".equals(repo.visibility, ignoreCase = true)
            val detail: String =
                repo.provider + (if (repo.visibility == null) "" else " · " + repo.visibility)
            card.add(
                Kit.Row(context)
                    .icon(if (open) R.drawable.ns_branch else R.drawable.ns_lock, Brand.MUTED)
                    .title(repo.fullName)
                    .subtitle(detail).chevron().click(Runnable {
                        flow.input =
                            Ui.repositoryInput(if (gitlab) "gitlab" else "github", repo.fullName)
                        flow.preferred = null
                        find(ctx)
                    }).build()
            )
        }
        if (matches.size > count) {
            card.add(
                Kit.Row(context).title("Show more")
                    .subtitle((matches.size - count).toString() + " more").click(
                        Runnable {
                            flow.repoLimit += REPO_STEP
                            fillRepositories(ctx, rows, repos)
                        }).build()
            )
        }
        rows.addView(card, Kit.margins(context, Brand.CARD_MARGIN, 0, 0))
    }

    private fun find(ctx: Screen) {
        val flow: Flow = ctx.flow
        val value = flow.input.trim { it <= ' ' }
        if (value.isEmpty()) return
        flow.busy = true
        flow.error = null
        step(ctx, add())
        ctx.actions.addFromRepository(value)
    }

    // -----------------------------------------------------------------------------------------
    // Choose applets: a repository with several
    private fun pick(ctx: Screen): View? {
        val flow: Flow = ctx.flow
        val context: Context = ctx.context
        ctx.title("Choose applets")
        val page: Kit.Page = Kit.Page(
            context,
            Kit.bar(context, ctx.backLabel(), Runnable { cancel(ctx) }, "Choose applets")
        )
        val repository = flow.repository ?: return null
        val repo = repository.optString("repository")
        page.column.addView(
            Brand.text(
                context,
                repo + " has several applets. Choose the ones you want. You'll review each separately.",
                Brand.Style.BODY,
                Brand.MUTED
            ), Kit.margins(context, 20, 8, 0)
        )
        page.column.addView(Kit.space(context, 12))
        val card: Card = page.card()
        val applets = repository.optJSONArray("applets") ?: return null
        for (i in 0..<applets.length()) {
            val applet = applets.optJSONObject(i) ?: continue
            var detail =
                ("Folder: /" + applet.optString("path").replaceFirst("^\\.?/?".toRegex(), "")
                        + (if (Ui.str(
                        applet,
                        "version"
                    ) != null
                ) " · latest " + applet.optString("version") else ""))
            if (Ui.str(
                    applet,
                    "installed"
                ) != null
            ) detail += " · installed " + applet.optString("installed")
            val name: String = applet.optString("name")
            card.add(
                Controls.checkboxRow(
                    context,
                    Visuals.appletTile(context, name, null, null, 40, false, false),
                    40,
                    name,
                    detail,
                    checked(flow, applet),
                    true,
                    Consumer { on: Boolean ->
                        flow.checked.removeIf { item: JSONObject? -> item === applet }
                        if (on) flow.checked.add(applet)
                        sortChecked(flow, applets)
                        ctx.refresh()
                    })
            )
        }
        val count = flow.checked.size
        val label = if (count == 0) "Choose an applet" else if (count == 1)
            "Continue with " + flow.checked.get(0).optString("name")
        else
            "Continue with " + count + " applets"
        val next: View = Controls.primary(context, label, Runnable {
            flow.fromPick = true
            flow.queue.clear()
            flow.queue.addAll(flow.checked.subList(1, flow.checked.size))
            flow.queueRepository = if (flow.input.trim { it <= ' ' }.isEmpty()) Ui.repositoryInput(
                provider(flow.repository), repo
            ) else flow.input.trim { it <= ' ' }
            choose(ctx, flow.checked.get(0))
        })
        next.setEnabled(count > 0)
        page.bottom(Controls.actionBar(context, next))
        return page.root
    }

    private fun checked(flow: Flow, applet: JSONObject?): Boolean {
        for (item in flow.checked) if (item === applet) return true
        return false
    }

    private fun sortChecked(flow: Flow, applets: JSONArray) {
        val ordered: MutableList<JSONObject> = ArrayList()
        for (i in 0..<applets.length()) if (checked(flow, applets.optJSONObject(i))) ordered.add(
            applets.optJSONObject(i)
        )
        flow.checked.clear()
        flow.checked.addAll(ordered)
    }

    // -----------------------------------------------------------------------------------------
    // Choose a version
    private fun choose(ctx: Screen, applet: JSONObject) {
        val flow: Flow = ctx.flow
        flow.chosen = applet
        flow.prereleases = false
        flow.selected = defaultVersion(applet)
        step(ctx, add(VERSION))
    }

    private fun defaultVersion(applet: JSONObject): String? {
        if (Ui.str(applet, "version") != null) return applet.optString("version")
        val versions = applet.optJSONArray("versions") ?: JSONArray()
        var i = 0
        while (i < versions.length()) {
            val version: JSONObject = versions.optJSONObject(i)
            if (version.optBoolean("compatible")) return version.optString("version")
            i++
        }
        return null
    }

    private fun version(ctx: Screen): View? {
        val flow: Flow = ctx.flow
        val context: Context = ctx.context
        val applet = flow.chosen ?: return null
        val name: String? = applet.optString("name")
        val installed: String? = Ui.str(applet, "installed")
        val latest: String? = Ui.str(applet, "version")
        val versions = applet.optJSONArray("versions") ?: JSONArray()
        val count = versions.length()
        var anyPrerelease = false
        for (i in 0..<count) anyPrerelease =
            anyPrerelease or versions.optJSONObject(i).optBoolean("prerelease")

        ctx.title("Choose a version")
        val page: Kit.Page = Kit.Page(
            context,
            Kit.bar(context, ctx.backLabel(), Runnable { cancel(ctx) }, "Choose a version")
        )
        var releases = if (count == 1) "1 release" else count.toString() + " releases"
        if ("branch" == applet.optString("channel")) releases = "Branch build"
        val repo = flow.repository?.optString("repository").orEmpty()
        page.add(
            Kit.hero(
                context,
                Visuals.appletTile(context, name, null, null, 64, false, false),
                64,
                name,
                (if ("gitlab" == provider(flow.repository)) "gitlab.com/" else "github.com/") + repo + "\n" + (if (installed != null) "Installed · " + installed + " · " + releases else releases),
                null
            )
        )
        val note: String? = if (Ui.str(
                applet,
                "note"
            ) != null
        ) applet.optString("note") else if (flow.repository == null) null else Ui.str(
            flow.repository,
            "note"
        )
        if (note != null) page.inset(Status.note(context, Status.Note.INFO, null, note), 8)

        page.add(
            Kit.section(
                context,
                if ("branch" == applet.optString("channel")) "Branch build" else "Releases"
            )
        )
        val card: Card = page.card()
        if (anyPrerelease) {
            card.add(
                Controls.switchRow(
                    context,
                    0,
                    0,
                    "Show pre-releases",
                    null,
                    flow.prereleases,
                    null,
                    Consumer { on: Boolean ->
                        flow.prereleases = on
                        ctx.refresh()
                    })
            )
        }
        for (i in 0..<count) {
            val candidate: JSONObject = versions.optJSONObject(i)
            val version: String = candidate.optString("version")
            val compatible: Boolean = candidate.optBoolean("compatible")
            val prerelease: Boolean = candidate.optBoolean("prerelease")
            if (prerelease && !flow.prereleases && (version != installed)) continue
            val pills: LinearLayout = Kit.horizontal(context)
            if (version == latest) addPill(context, pills, "Latest", Status.Tone.BLUE)
            if (version == installed) addPill(context, pills, "Current", Status.Tone.GREEN)
            if (prerelease) addPill(context, pills, "Pre-release", Status.Tone.AMBER)
            if (!compatible) addPill(context, pills, "Can't run", Status.Tone.RED)
            val details: MutableList<String?> = ArrayList<String?>()
            val date: String? = Ui.isoDate(Ui.str(candidate, "publishedAt"))
            if (date != null) details.add(date)
            if (Ui.str(candidate, "notes") != null) details.add(candidate.optString("notes"))
            if (!compatible && Ui.str(
                    candidate,
                    "note"
                ) != null
            ) details.add(candidate.optString("note"))
            val selected = version == flow.selected
            val row: RowLayout? =
                Kit.Row(context).leading(radio(context, selected, compatible), 22).title(version)
                    .subtitle(
                        if (details.isEmpty()) null else java.lang.String.join(
                            " · ",
                            details
                        )
                    ).subtitleLines(3)
                    .below(if (pills.getChildCount() == 0) null else pills)
                    .enabled(compatible, if (compatible) null else "Can't run")
                    .role("android.widget.RadioButton", selected).click(Runnable {
                        flow.selected = version
                        ctx.refresh()
                    }).build()
            Controls.stateDescription(row, if (selected) "Selected" else "Not selected")
            card.add(row)
        }
        if (count == 0) card.padded(
            Brand.text(
                context,
                "This version comes from the selected Git branch.",
                Brand.Style.BODY,
                Brand.MUTED
            )
        )

        val label: String?
        val selected = flow.selected
        if (selected != null && selected == installed) {
            label = "Reinstall " + selected
        } else if (selected != null && installed != null && Ui.compareVersions(
                selected,
                installed
            ) < 0
        ) {
            page.inset(
                Status.note(
                    context,
                    Status.Note.WARN,
                    null,
                    "Older versions may not work with data saved by " + installed + "."
                ), 16
            )
            label = "Downgrade to " + selected
        } else {
            label = if (selected != null) "Review version " + selected else "Check and review"
        }
        val appletId: String = applet.optString("appletId")
        val go: View = Controls.primary(
            context,
            label,
            Runnable { ctx.actions.chooseCandidate(appletId, selected) })
        go.setEnabled(selected != null || count == 0)
        page.bottom(Controls.actionBar(context, go))
        return page.root
    }

    private fun addPill(context: Context, pills: LinearLayout, text: String?, tone: Tone) {
        val layout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
        if (pills.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 6f))
        layout.topMargin = Brand.dp(context, 4f)
        pills.addView(Status.pill(context, text, tone), layout)
    }

    /** The radio circle of `Controls.radioRow`, for rows that need more than a title and subtitle. */
    fun radio(context: Context, selected: Boolean, enabled: Boolean): View {
        val circle: View = View(context)
        val ring: GradientDrawable = Brand.oval(Brand.CARD)
        ring.setStroke(
            Brand.dp(context, if (selected) 6f else 1.5f),
            if (selected) Brand.ACCENT else (if (enabled) Brand.MUTED else Brand.FAINT)
        )
        circle.setBackground(ring)
        return circle
    }

    // -----------------------------------------------------------------------------------------
    // Checking
    private fun checking(ctx: Screen): View? {
        val flow: Flow = ctx.flow
        val context: Context = ctx.context
        val name = flow.checkingName ?: "the applet"
        val title = name + (if (flow.checkingVersion != null) " " + flow.checkingVersion else "")
        ctx.title("Checking")
        val page: Kit.Page = Kit.Page(
            context,
            Kit.bar(context, ctx.backLabel(), Runnable { cancel(ctx) }, "Checking")
        )
        page.add(
            Kit.hero(
                context,
                Visuals.appletTile(context, name, null, null, 72, false, false),
                72,
                "Checking " + title,
                "Moksha checks the downloaded files before you review permissions.",
                null
            )
        )
        val steps: MutableList<Step?> = ArrayList<Step?>()
        steps.add(Step("Downloading the build", null, Visuals.StepState.ACTIVE))
        steps.add(Step("Verifying files", null, Visuals.StepState.PENDING))
        steps.add(Step("Preparing the review", null, Visuals.StepState.PENDING))
        page.column.addView(Kit.space(context, 16))
        page.card().padded(Visuals.timeline(context, steps))
        page.inset(
            Status.note(
                context,
                Status.Note.GRAY,
                R.drawable.ns_shield,
                null,
                "You decide whether to install after the checks finish."
            ), 16
        )
        page.bottom(
            Controls.actionBar(
                context,
                Controls.secondary(context, "Cancel", Runnable { cancel(ctx) })
            )
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // InstallReview
    /** The host asks for a review: an update opens UpdateReview, anything else InstallReview. */
    fun review(ctx: Screen, command: JSONObject) {
        val flow: Flow = ctx.flow
        flow.review = command
        flow.answered = false
        flow.awaitingTrust = "blocked" != kind(command)
        flow.eraseOnReplace = true
        flow.accepted = null
        flow.separate = separateByDefault(ctx, command)
        ctx.nav.drop(
            Nav.Tab.APPLETS,
            { route -> route.name === Route.Name.InstallReview || route.name === Route.Name.UpdateReview || route.name === Route.Name.InstallDone })
        step(
            ctx,
            Route.of(if ("update" == kind(command)) Route.Name.UpdateReview else Route.Name.InstallReview)
        )
        if (flow.awaitingTrust) showTrustPolicy(ctx, command)
    }

    /** "github", "gitlab" or null: where a host command (a repository listing or a review) comes from. */
    private fun provider(command: JSONObject?): String? {
        if (command == null) return null
        val provider: String? = Ui.str(command, "provider")
        if (provider != null) return provider.lowercase()
        val label: String? = Ui.providerOf(Ui.str(command, "sourceLabel"))
        return if (label == null) null else label.lowercase()
    }

    /**
     * The repository a review comes from. A GitLab source label can't tell the project from the
     * applet's folder, so the listing the flow found it in names the project when they agree.
    */
    private fun repository(ctx: Screen, review: JSONObject): String? {
        val repo: String? = Ui.repositoryOf(review.optString("sourceLabel"))
        val listing: JSONObject? = ctx.flow.repository
        if (repo != null && "gitlab" == provider(review) && "gitlab" == provider(listing)) {
            val project: String? = Ui.str(listing, "repository")
            if (project != null && (repo == project || repo.startsWith(project + "/"))) return project
        }
        return repo
    }

    /** Consent applies to this review only. Continue never installs the build. */
    private fun showTrustPolicy(ctx: Screen, review: JSONObject) {
        val context: Context = ctx.context
        val repo = repository(ctx, review)
        val provider: String? = Ui.providerOf(review.optString("sourceLabel"))
        val body: LinearLayout = Kit.vertical(context)
        val inset: Int = Brand.dp(context, 20f)
        body.setPadding(inset, 0, inset, 0)

        val source: LinearLayout = Kit.horizontal(context)
        source.setGravity(Gravity.CENTER_VERTICAL)
        source.setBackground(Brand.rounded(context, Brand.PAGE, Brand.CARD_RADIUS.toFloat()))
        val pad: Int = Brand.dp(context, 14f)
        source.setPadding(pad, pad, pad, pad)
        val size: Int = Brand.dp(context, 26f)
        val icon = if (repo == null) R.drawable.ns_file else R.drawable.ns_branch
        source.addView(
            Brand.icon(context, icon, Brand.ACCENT),
            LinearLayout.LayoutParams(size, size)
        )
        val details: LinearLayout = Kit.vertical(context)
        details.setPadding(Brand.dp(context, 12f), 0, 0, 0)
        details.addView(Brand.text(context, title(review), Brand.Style.BODY_STRONG, Brand.INK))
        details.addView(
            Brand.text(
                context,
                if (repo == null) "Local file" else if (provider != null) repo + " · " + provider else repo,
                Brand.Style.SUBTITLE,
                Brand.MUTED
            )
        )
        source.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(source, Kit.margins(context, 0, 6, 16))

        val origin = if (repo == null)
            "Moksha can't check this applet for updates. Add a newer file to update it."
        else
            if (review.optBoolean("private")) "From your private repository " + repo + (if (provider != null) " on " + provider else "") + "." else null
        if (origin != null) body.addView(
            Brand.text(context, origin, Brand.Style.BODY, Brand.MUTED),
            Kit.margins(context, 0, 0, 12)
        )

        val policy = if (repo == null)
            "Only install this applet if you trust its developers and whoever shared the file."
        else
            "Only install this applet if you trust the developers of this repository."
        body.addView(Brand.text(context, policy, Brand.Style.BODY_STRONG, Brand.INK))
        body.addView(
            Brand.text(
                context,
                "This applet can read private data and act on your behalf on sites you allow. "
                        + "It may share data with its developers. You can review its access next.",
                Brand.Style.BODY,
                Brand.MUTED
            ),
            Kit.margins(context, 0, 8, 20)
        )

        val next: View = Controls.primary(context, "Continue", null)
        val cancel: View = Controls.text(context, "Cancel", null)
        body.addView(next, Kit.margins(context, 0, 0, 6))
        body.addView(cancel, Kit.margins(context, 0, 0, 0))
        val sheet: BottomSheetDialog = Sheets.show(context, "Before you install", body)
        next.setOnClickListener(View.OnClickListener { v: View? ->
            if (ctx.flow.review === review) ctx.flow.awaitingTrust = false
            sheet.dismiss()
        })
        cancel.setOnClickListener(View.OnClickListener { v: View? -> sheet.cancel() })
        sheet.setOnDismissListener(DialogInterface.OnDismissListener { dialog: DialogInterface? ->
            if (ctx.flow.review === review && ctx.flow.awaitingTrust) answer(ctx, false)
        })
    }

    /**
     * A new applet keeps a separate sign-in unless an installed applet comes from the same
     * publisher (the same GitHub owner), which the user already trusts with their sign-ins.
    */
    private fun separateByDefault(ctx: Screen, review: JSONObject): Boolean {
        val owner = owner(repository(ctx, review))
        if (owner == null) return true
        val id: String = review.optString("appletId")
        for (applet in ctx.data.applets()) {
            if (applet.id != id && owner.equals(
                    owner(applet.repository),
                    ignoreCase = true
                )
            ) return false
        }
        return true
    }

    private fun owner(repository: String?): String? {
        if (repository == null) return null
        val slash = repository.indexOf('/')
        return if (slash <= 0) null else repository.substring(0, slash)
    }

    fun kind(review: JSONObject): String {
        val outcome: JSONObject? = review.optJSONObject("outcome")
        return if (outcome == null) "install" else outcome.optString("kind")
    }

    fun answer(ctx: Screen, accept: Boolean) {
        val flow: Flow = ctx.flow
        if (flow.answered || flow.review == null || (accept && flow.awaitingTrust)) return
        flow.answered = true
        val review = flow.review ?: return
        val kind = kind(review)
        val replace =
            if (accept && "replace" == kind) (if (flow.eraseOnReplace) "erase" else "keep") else null
        flow.accepted =
            if (!accept) null else if ("erase" == replace) "erase" else if ("reinstall" == kind) "reinstall" else null
        flow.separatePending = if (accept && asksSignIn(
                flow,
                kind
            ) && flow.separate && ctx.actions.separateSignInAvailable()
        )
            review.optString("appletId")
        else
            null
        if (!accept) {
            flow.queue.clear()
            flow.updates.clear()
        }
        if ("blocked" != kind || !accept) ctx.actions.reviewDecision(
            review.optString("reviewId"),
            accept,
            replace
        )
        ctx.nav.drop(
            Nav.Tab.APPLETS,
            { route -> route.name === Route.Name.InstallReview || route.name === Route.Name.UpdateReview })
        finish(ctx)
    }

    /** A new applet chooses its sign-in: a first install, or a replacement that erases the old data. */
    private fun asksSignIn(flow: Flow, kind: String?): Boolean {
        return "install" == kind || ("replace" == kind && flow.eraseOnReplace)
    }

    fun name(review: JSONObject): String {
        return review.optString("name")
    }

    fun version(review: JSONObject?): String? {
        return Ui.str(review, "version")
    }

    fun title(review: JSONObject): String {
        return name(review) + (if (AddScreens.version(review) != null) " " + AddScreens.version(
            review
        ) else "")
    }

    fun origins(review: JSONObject): MutableList<String?> {
        return Ui.strings(review.optJSONArray("origins"))
    }

    fun services(review: JSONObject): MutableList<String?> {
        val capabilities: JSONObject? = review.optJSONObject("capabilities")
        return if (capabilities == null) ArrayList<String?>() else Ui.strings(
            capabilities.optJSONArray(
                "services"
            )
        )
    }

    fun storage(review: JSONObject): Boolean {
        val capabilities: JSONObject? = review.optJSONObject("capabilities")
        return capabilities != null && capabilities.optBoolean("storage")
    }

    fun installReview(ctx: Screen, route: Route?): View? {
        val flow: Flow = ctx.flow
        val review: JSONObject? = flow.review
        if (review == null) return null
        val context: Context = ctx.context
        val kind = kind(review)
        val outcome: JSONObject? = review.optJSONObject("outcome")
        ctx.title("Review")
        val page: Kit.Page = Kit.Page(
            context,
            Kit.flowBar(context, "Cancel", Runnable { answer(ctx, false) }, null, null)
        )
        if ("blocked" == kind) return blocked(ctx, page, review, outcome)

        page.add(identity(ctx, review))
        val lead: String?
        when (kind) {
            "reinstall" -> lead = "You already have this version. Reinstalling keeps your data."
            "downgrade" -> lead =
                "You have " + outcome?.optString("from").orEmpty() + ". The older version may not be able to read your saved data."

            "replace" -> lead = null
            else -> lead = "Check what " + name(review) + " can access before you install it."
        }
        if (lead != null) page.column.addView(
            Brand.text(
                context,
                lead,
                Brand.Style.BODY,
                Brand.MUTED
            ), Kit.margins(context, 20, 4, 0)
        )
        if ("replace" == kind && outcome != null) replace(ctx, page, review, outcome)
        else page.inset(
            Status.note(
                context,
                Status.Note.GRAY,
                R.drawable.ns_shield,
                null,
                summary(review)
            ), 12
        )

        publisher(ctx, page, review)
        websites(ctx, page, origins(review))
        if (asksSignIn(flow, kind)) signIn(ctx, page, review)
        AddScreens.capabilities(ctx, page, services(review), storage(review))
        warnings(ctx, page, review)
        notes(ctx, page, review)
        identityAndSource(ctx, page, review)

        val accept: View?
        val cancel: View = Controls.secondary(context, "Cancel", Runnable { answer(ctx, false) })
        when (kind) {
            "reinstall" -> accept =
                Controls.primary(context, "Reinstall", Runnable { answer(ctx, true) })

            "downgrade" -> accept =
                Controls.primary(context, "Downgrade", Runnable { answer(ctx, true) })

            "replace" -> accept = if (flow.eraseOnReplace)
                Controls.danger(context, "Replace and erase", Runnable { answer(ctx, true) })
            else
                Controls.primary(context, "Replace and keep", Runnable { answer(ctx, true) })

            else -> accept = Controls.primary(context, "Install", Runnable { answer(ctx, true) })
        }
        if ("replace" != kind) page.add(
            Kit.footer(
                context,
                "To uninstall later, touch and hold the applet in Applets."
            )
        )
        page.bottom(Controls.actionBar(context, cancel, accept))
        return page.root
    }

    /** The tile, name and "Version 1.2.0 · from github.com/owner/name". */
    fun identity(ctx: Screen, review: JSONObject): View {
        val context: Context = ctx.context
        val detail =
            (if (AddScreens.version(review) != null) "Version " + AddScreens.version(review) + " · " else "") + Ui.sourceText(
                review.optString("sourceLabel")
            )
        return Kit.hero(
            context,
            Visuals.appletTile(context, name(review), null, null, 64, false, false),
            64,
            name(review),
            detail,
            null
        )
    }

    /** "Runs on 2 websites · uses 1 outside service · keeps data on this phone". */
    private fun summary(review: JSONObject): String {
        val parts: MutableList<String?> = ArrayList<String?>()
        val origins = origins(review)
        val sites = origins.size
        parts.add("Runs on " + (if (sites == 1) Ui.host(origins.get(0)) else sites.toString() + " websites"))
        val count = services(review).size
        if (count > 0) parts.add("uses " + (if (count == 1) "1 outside service" else count.toString() + " outside services"))
        if (storage(review)) parts.add("keeps data on this phone")
        return java.lang.String.join(" · ", parts)
    }

    /** Who published it and whether its files check out. */
    fun publisher(ctx: Screen, page: Kit.Page, review: JSONObject) {
        val context: Context = ctx.context
        val repo: String? = Ui.repositoryOf(review.optString("sourceLabel"))
        val publisher =
            if (Ui.str(review, "publisher") != null) review.optString("publisher") else repo
        page.add(Kit.section(context, "Publisher"))
        val card: Card = page.card()
        card.add(
            Kit.Row(context).icon(R.drawable.ns_person, Brand.MUTED)
                .title(if (publisher != null) "Publisher: " + publisher else "No publisher")
                .subtitle(Ui.sourceText(review.optString("sourceLabel"))).build()
        )
        val hash: String? = Ui.str(review, "bundleSha256")
        card.add(
            Kit.Row(context).icon(R.drawable.ns_check_circle, Brand.SWITCH_ON)
                .title("Files checked")
                .subtitle(
                    if (hash == null) null else Kit.mono(
                        context,
                        "code hash " + Ui.shortHash(hash)
                    )
                ).build()
        )
    }

    /** Each website, as a permission: it acts as you there. */
    fun websites(ctx: Screen, page: Kit.Page, origins: MutableList<String?>) {
        if (origins.isEmpty()) return
        val context: Context = ctx.context
        page.add(Kit.section(context, "Websites"))
        val card: Card = page.card()
        for (origin in origins) {
            card.add(
                Kit.Row(context).icon(R.drawable.ns_globe, Brand.MUTED)
                    .title("Can read and change your data on " + Ui.host(origin))
                    .subtitle("Can act on your behalf while you're signed in").subtitleLines(2)
                    .build()
            )
        }
    }

    /** The sign-in profile: separate (starts signed out) or shared with the sign-ins the user has. */
    private fun signIn(ctx: Screen, page: Kit.Page, review: JSONObject) {
        val context: Context = ctx.context
        val flow: Flow = ctx.flow
        val name = name(review)
        val hosts: String = Ui.and(Ui.hosts(origins(review)))
        page.add(Kit.section(context, "Sign-in"))
        if (!ctx.actions.separateSignInAvailable()) {
            page.inset(
                Status.note(
                    context, Status.Note.WARN, null,
                    "This phone's WebView can't separate sign-ins. " + name + " will use the sign-ins you already have on " + hosts + "."
                ), 0
            )
            return
        }
        val card: Card = page.card()
        card.add(
            Controls.radioRow(
                context,
                "Separate sign-in",
                name + " starts signed out. Other applets keep their own sign-ins.",
                flow.separate,
                true,
                Runnable {
                    flow.separate = true
                    ctx.refresh()
                })
        )
        card.add(
            Controls.radioRow(
                context,
                "Use my sign-ins",
                name + " uses the sign-ins you already have on " + hosts + ".",
                !flow.separate,
                true,
                Runnable {
                    flow.separate = false
                    ctx.refresh()
                })
        )
    }

    /** OUTSIDE SERVICES and DATA ON THIS PHONE. */
    fun capabilities(
        ctx: Screen,
        page: Kit.Page,
        services: MutableList<String?>,
        storage: Boolean
    ) {
        val context: Context = ctx.context
        if (!services.isEmpty()) {
            page.add(Kit.section(context, "Outside services"))
            val card: Card = page.card()
            for (service in services) {
                card.add(
                    Kit.Row(context).icon(R.drawable.ns_server, Brand.MUTED).title(service)
                        .subtitle("Can send data to the developer's server once you connect it in Service connections.")
                        .subtitleLines(3).build()
                )
            }
        }
        page.add(Kit.section(context, "Data on this phone"))
        page.card().add(
            Kit.Row(context).icon(R.drawable.ns_database, Brand.MUTED)
                .title(if (storage) "Keeps its own data on this phone" else "Keeps no data of its own")
                .subtitle(if (storage) "Erased when you remove the applet" else null).build()
        )
    }

    fun warnings(ctx: Screen, page: Kit.Page, review: JSONObject) {
        val warnings: MutableList<String?> = Ui.strings(review.optJSONArray("warnings"))
        if (warnings.isEmpty()) return
        page.add(Kit.section(ctx.context, "Warnings"))
        for (i in warnings.indices) page.inset(
            Status.note(
                ctx.context,
                Status.Note.WARN,
                null,
                warnings.get(i)
            ), if (i == 0) 0 else 8
        )
    }

    /** "Developer notes": the release notes, marked as unchecked. */
    fun notes(ctx: Screen, page: Kit.Page, review: JSONObject?) {
        val notes: String? = Ui.str(review, "notes")
        if (notes == null) return
        val context: Context = ctx.context
        page.add(Kit.section(context, "Developer notes"))
        page.card().padded(Brand.text(context, notes, Brand.Style.BODY, Brand.INK))
        page.add(Kit.footer(context, "Moksha hasn't verified these notes."))
    }

    fun identityAndSource(ctx: Screen, page: Kit.Page, review: JSONObject) {
        val context: Context = ctx.context
        page.add(Kit.section(context, "Identity and source"))
        val card: Card = page.card()
        card.add(Kit.keyValue(context, "Applet id", review.optString("appletId"), true))
        card.add(
            Kit.keyValue(
                context,
                "Source",
                Ui.sourceText(review.optString("sourceLabel")),
                false
            )
        )
        if (Ui.str(review, "publisher") != null) card.add(
            Kit.keyValue(
                context,
                "Publisher",
                review.optString("publisher"),
                false
            )
        )
        val date: String? = Ui.isoDate(Ui.str(review, "publishedAt"))
        if (date != null) card.add(Kit.keyValue(context, "Released", date, false))
        if (review.optLong("bundleBytes") > 0) card.add(
            Kit.keyValue(
                context,
                "Size",
                Ui.size(review.optLong("bundleBytes")),
                false
            )
        )
    }

    // Replace: a build from another source
    private fun replace(ctx: Screen, page: Kit.Page, review: JSONObject, outcome: JSONObject) {
        val context: Context = ctx.context
        val flow: Flow = ctx.flow
        val previous: JSONObject? = review.optJSONObject("previous")
        page.inset(
            Status.note(
                context, Status.Note.ERROR, "The source has changed.",
                "Check the publisher before giving this version of " + name(review) + " access to your saved data."
            ), 8
        )

        page.add(Kit.section(context, "What's different"))
        val table: Card = page.card()
        val oldSource: String = if (previous != null && Ui.str(
                previous,
                "source"
            ) != null
        ) previous.optString("source") else outcome.optString("fromSource")
        compare(
            ctx,
            table,
            "Source",
            Ui.sourceText(oldSource),
            Ui.sourceText(review.optString("sourceLabel"))
        )
        compare(
            ctx,
            table,
            "Publisher",
            if (previous == null) null else Ui.str(previous, "publisher"),
            Ui.str(review, "publisher")
        )
        compare(
            ctx,
            table,
            "Websites",
            if (previous == null) null else java.lang.String.join(
                ", ",
                Ui.hosts(Ui.strings(previous.optJSONArray("origins")))
            ),
            java.lang.String.join(", ", Ui.hosts(origins(review)))
        )
        compare(
            ctx,
            table,
            "Services",
            if (previous == null) null else java.lang.String.join(
                ", ",
                Ui.strings(previous.optJSONArray("services"))
            ),
            java.lang.String.join(", ", services(review))
        )

        page.add(Kit.section(context, "Your data"))
        val data: Card = page.card()
        data.add(
            Controls.radioRow(
                context,
                "Erase and start fresh",
                "Deletes your saved applet data before installing this version.",
                flow.eraseOnReplace,
                true,
                Runnable {
                    flow.eraseOnReplace = true
                    ctx.refresh()
                })
        )
        data.add(
            Controls.radioRow(
                context, "Keep my data", "The new version can read your saved data.",
                !flow.eraseOnReplace, true, Runnable {
                    flow.eraseOnReplace = false
                    ctx.refresh()
                })
        )
    }

    /** One row of the installed-versus-new table; a changed value shows a red "Changed" pill. */
    private fun compare(ctx: Screen, table: Card, label: String?, before: String?, after: String?) {
        val left = if (before == null || before.isEmpty()) "None" else before
        val right = if (after == null || after.isEmpty()) "None" else after
        val differs = left != right
        val row: Kit.Row = Kit.Row(ctx.context).title(label)
            .subtitle("Installed: " + left + "\nNew build: " + right).subtitleLines(6)
        if (differs) row.pill("Changed", Status.Tone.RED)
        table.add(row.build())
    }

    // Blocked
    private fun blocked(
        ctx: Screen,
        page: Kit.Page,
        review: JSONObject,
        outcome: JSONObject?
    ): View? {
        val context: Context = ctx.context
        val tile = FrameLayoutTile(context)
        page.add(
            Kit.hero(
                context,
                tile.view,
                72,
                "Moksha blocked " + title(review),
                "This version doesn't meet Moksha's installation requirements.",
                Status.pill(context, "Cause: Applet", Status.Tone.RED)
            )
        )
        page.add(Kit.section(context, "Finding"))
        page.inset(
            Status.note(
                context,
                Status.Note.ERROR,
                null,
                if (outcome == null) "" else outcome.optString("reason")
            ), 0
        )
        page.add(Kit.section(context, "What happens now"))
        page.card().padded(
            Brand.text(
                context,
                ("Nothing changed on your phone. If you already have "
                        + name(review) + ", it keeps working as before."),
                Brand.Style.BODY,
                Brand.INK
            )
        )
        val home: View =
            Controls.primary(context, "Back to Applets", Runnable { answer(ctx, false) })
        val repo = repository(ctx, review)
        val gitlab = "gitlab" == provider(review)
        val tell: View? = if (repo == null) null else Controls.secondary(
            context, "Tell the developer",
            Runnable {
                ctx.actions.openExternal(
                    Ui.repositoryUrl(
                        if (gitlab) "gitlab" else "github",
                        repo
                    ) + (if (gitlab) "/-/issues" else "/issues")
                )
            })
        page.bottom(
            if (tell == null) Controls.actionBar(context, home) else Controls.actionBar(
                context,
                tell,
                home
            )
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // InstallDone
    fun installed(ctx: Screen, command: JSONObject) {
        val flow: Flow = ctx.flow
        val id: String = command.optString("appletId")
        // Applied only now, so a cancelled or failed install leaves no sign-in behind. A replacement
        // that erased the old applet reports `updated` too; its old sign-in is already forgotten.
        flow.installedSeparate = id == flow.separatePending
        if (flow.installedSeparate) ctx.actions.startSeparateSignIn(id)
        flow.separatePending = null
        flow.installed = command
        finish(ctx)
        step(ctx, Route.of(Route.Name.InstallDone))
    }

    private fun done(ctx: Screen) {
        ctx.flow.queue.clear()
        ctx.flow.updates.clear()
        remove(ctx, Route.of(Route.Name.InstallDone))
    }

    fun installDone(ctx: Screen, route: Route?): View? {
        val flow: Flow = ctx.flow
        val command: JSONObject? = flow.installed
        if (command == null) return null
        val context: Context = ctx.context
        val name: String? = command.optString("name")
        val version: String? = Ui.str(command, "version")
        val id: String? = command.optString("appletId")
        val reinstalled = "reinstall" == flow.accepted
        val updated = command.optBoolean("updated") && !reinstalled && ("erase" != flow.accepted)
        val origins: MutableList<String?> = Ui.strings(command.optJSONArray("origins"))
        val hosts: MutableList<String?> = Ui.hosts(origins)
        val done = if (reinstalled) "Reinstalled" else if (updated) "Updated" else "Installed"
        ctx.title(done)
        val page: Kit.Page =
            Kit.Page(context, Kit.flowBar(context, null, null, "Done", Runnable { done(ctx) }))
        val applet: Models.Applet? = ctx.data.applet(id)
        val tile: View = if (applet != null)
            Visuals.appletTile(context, applet.name, applet.accent, applet.icon, 88, false, false)
        else
            Visuals.appletTile(context, name, null, null, 88, false, false)
        val detail =
            (if (version != null) "Version " + version else "") + (if (hosts.isEmpty()) "" else (if (version != null) " · " else "") + "runs on " + Ui.and(
                hosts
            ))
        page.add(
            Kit.hero(
                context,
                tile,
                88,
                name + " is " + done.lowercase(),
                if (detail.isEmpty()) null else detail,
                Status.iconPill(context, done, Status.Tone.GREEN, R.drawable.ns_check)
            )
        )

        page.inset(
            Status.note(
                context, Status.Note.INFO, R.drawable.ns_info, null, ("While " + name
                        + " is open, tap the Moksha button to go home, view the website or see applet details.")
            ), 16
        )

        if (flow.installedSeparate && !origins.isEmpty()) {
            page.add(Kit.section(context, "Sign in"))
            val card: Card = page.card()
            for (origin in origins) {
                card.add(
                    Kit.Row(context).icon(R.drawable.ns_key, Brand.ACCENT)
                        .title("Sign in to " + Ui.host(origin)).titleColor(Brand.ACCENT)
                        .subtitle(name + " uses a separate sign-in. Sign in the first time you open it.")
                        .chevron().click(
                            Runnable {
                                done(ctx)
                                ctx.actions.openSite(id, origin)
                            }).build()
                )
            }
        }
        page.add(Kit.section(context, "More"))
        page.card()
            .add(
                Kit.Row(context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS)
                    .title("Add to home screen")
                    .click(Runnable { ctx.actions.addToHomeScreen(id) }).build()
            )

        val primary: View?
        if (!flow.queue.isEmpty()) {
            val next: JSONObject = flow.queue.get(0)
            primary = Controls.primary(context, "Next: " + next.optString("name"), Runnable {
                flow.queue.removeAt(0)
                remove(ctx, Route.of(Route.Name.InstallDone))
                open(ctx, flow.queueRepository, next.optString("appletId"))
            })
        } else if (!flow.updates.isEmpty()) {
            val next = flow.updates.first()
            primary = Controls.primary(context, "Next: update " + next[1], Runnable {
                flow.updates.removeAt(0)
                remove(ctx, Route.of(Route.Name.InstallDone))
                ctx.actions.checkUpdates(next[0], true)
            })
        } else {
            primary = Controls.primary(context, "Open " + name, Runnable {
                done(ctx)
                ctx.actions.openApplet(id)
            })
        }
        page.bottom(
            Controls.actionBar(
                context,
                Controls.secondary(context, "Done", Runnable { done(ctx) }),
                primary
            )
        )
        return page.root
    }

    /** The flow's state: what `AddFlow` and `Review` kept in fields. */
    class Flow {
        var input: String = ""
        var busy: Boolean = false
        var error: String? = null

        /** The applet to go straight to when its repository lists several. */
        var preferred: String? = null
        var repository: JSONObject? = null
        var chosen: JSONObject? = null
        var selected: String? = null
        var prereleases: Boolean = false
        var fromPick: Boolean = false
        var checkingName: String? = null
        var checkingVersion: String? = null

        /** The applets checked on the pick step, in list order. */
        val checked: MutableList<JSONObject> = ArrayList()

        /** Checked applets still to add after this one, and the repository they come from. */
        val queue: MutableList<JSONObject> = ArrayList<JSONObject>()
        var queueRepository: String? = null

        /** The "Your repositories" filter, and how many of the matches show. */
        var repoQuery: String = ""
        var repoLimit: Int = REPO_STEP

        /** Plain updates "Update all" still has to review, as launcher entries' ids and names. */
        val updates: MutableList<Array<String?>> = ArrayList<Array<String?>>()

        var review: JSONObject? = null
        var answered: Boolean = false
        var awaitingTrust: Boolean = false
        var eraseOnReplace: Boolean = true
        var separate: Boolean = true

        /** How the accepted review changed the applet: "reinstall", "erase" (a replacement that erased the old data, so a new applet) or null. */
        var accepted: String? = null

        /** The applet whose new install asked for a separate sign-in, applied once it is installed. */
        var separatePending: String? = null
        var installed: JSONObject? = null

        /** The installed applet got its own sign-in, so InstallDone offers to sign in to its sites. */
        var installedSeparate: Boolean = false
    }

    /** The blocked mark: a red circle with a cross. */
    private class FrameLayoutTile(context: Context) {
        val view: View

        init {
            val circle: FrameLayout = FrameLayout(context)
            circle.setBackground(Brand.oval(Brand.NOTE_ERROR_BG))
            circle.addView(
                Brand.icon(context, R.drawable.ns_x_circle, Brand.DANGER),
                FrameLayout.LayoutParams(
                    Brand.dp(context, 36f),
                    Brand.dp(context, 36f),
                    Gravity.CENTER
                )
            )
            view = circle
        }
    }
}
