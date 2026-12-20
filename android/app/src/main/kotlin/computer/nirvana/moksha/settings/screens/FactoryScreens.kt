package computer.nirvana.moksha.settings.screens

import android.widget.TextView
import android.widget.EditText
import java.util.function.IntConsumer
import computer.nirvana.moksha.GitRemote.Refs
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import android.widget.HorizontalScrollView
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import computer.nirvana.moksha.GitRemote
import computer.nirvana.moksha.R
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.GitProvider
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.Visuals.Stat
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.DemoData
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.CheckRun
import computer.nirvana.moksha.settings.data.Models.CheckStatus
import computer.nirvana.moksha.settings.data.Models.FactoryItem
import computer.nirvana.moksha.settings.data.Models.Issue
import computer.nirvana.moksha.settings.data.Models.LiveProblem
import computer.nirvana.moksha.settings.data.Models.Pull
import computer.nirvana.moksha.settings.data.Models.Repo
import java.text.DateFormat
import java.util.Date
import java.util.function.Consumer
import kotlin.math.abs

/**
 * The Factory tab, plan 7.4. Wired: the repositories of installed applets and added ones, Add
 * repository, live Git branches and tags, and Open on GitHub. With a real Git account
 * (`Data.live()`) repositories, pull requests, issues, releases and checks are read from
 * GitHub or GitLab. Without one the rest is sample data from [DemoData], shown only with
 * previews on. Every write (try, comment, approve, merge) stays on the provider's website for now.
 */
object FactoryScreens {
    private fun letterColors(): IntArray {
        return intArrayOf(
            Brand.TILE_LOGS,
            Brand.TILE_FACTORY,
            Brand.TILE_ASSISTANT,
            Brand.TILE_UPDATES,
            Brand.TILE_RUNTIME
        )
    }

    // -----------------------------------------------------------------------------------------
    // Shared pieces
    /** Opens a GitHub page in the browser (ACTION_VIEW). */
    @JvmStatic
    fun openGitHub(ctx: Screen, url: String?) {
        val view: Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            ctx.activity.startActivity(view)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx.context, "No app can open " + url, Toast.LENGTH_SHORT).show()
        }
    }

    private fun githubButton(ctx: Screen, url: String?): View {
        return openButton(ctx, url, "GitHub")
    }

    private fun openButton(ctx: Screen, url: String?, provider: String?): View {
        return Kit.iconButton(
            ctx.context,
            R.drawable.ns_external,
            "Open on " + provider,
            0,
            Runnable { openGitHub(ctx, url) })
    }

    /** "GitLab" for a gitlab.com address, else "GitHub". */
    private fun providerOf(url: String?): String? {
        val provider: GitProvider? =
            if (url == null) null else GitProvider.forHost(Uri.parse(url).getHost())
        return if (provider == null) "GitHub" else provider.label
    }

    /** The repository's provider: from Factory's list, else GitHub. */
    private fun providerOfRepo(ctx: Screen, fullName: String?): String? {
        val repo: Repo? = if (fullName == null) null else ctx.data.repo(fullName)
        return if (repo == null) "GitHub" else repo.provider
    }

    /** A page under a repository on its provider's website: GitLab keeps them under "/-/". */
    private fun repoPage(repo: Repo, github: String?, gitlab: String?): String {
        return repo.url() + "/" + (if ("GitLab" == repo.provider) gitlab else github)
    }

    /**
     * The notes at the top of Factory's live pages: a token the provider stopped accepting, no
     * connection, a rate limit or another failed read, and a token that expires within a week.
    */
    private fun liveNotes(ctx: Screen, page: Kit.Page) {
        if (!ctx.data.live()) return
        val problem: LiveProblem? = ctx.data.liveProblem()
        if (problem != null) {
            when (problem.kind) {
                LiveProblem.Kind.TOKEN -> {
                    page.inset(
                        Status.note(
                            ctx.context, Status.Note.ERROR, R.drawable.ns_lock, "Sign in again.",
                            problem.message + " Factory shows " + problem.provider + " again once you sign in with a new token."
                        ), 12
                    )
                    page.inset(
                        Controls.block(
                            ctx.context, Controls.secondary(
                                ctx.context, "Sign in to " + problem.provider, R.drawable.ns_person,
                                Runnable {
                                    ctx.push(
                                        Route.of(Route.Name.SignIn).filter(problem.provider)
                                    )
                                }), 0
                        ), 8
                    )
                }

                LiveProblem.Kind.OFFLINE -> page.inset(Kit.offline(ctx.context, null), 12)
                LiveProblem.Kind.RATE_LIMITED -> {
                    val reset = if (problem.resetAt > 0)
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(problem.resetAt))
                    else
                        null
                    page.inset(
                        Status.note(
                            ctx.context,
                            Status.Note.WARN,
                            R.drawable.ns_clock,
                            problem.provider + " limit reached.",
                            if (reset == null) "Try again in a few minutes." else "It resets at " + reset + "."
                        ), 12
                    )
                }

                else -> page.inset(Kit.error(ctx.context, problem.message, ctx.data::liveRetry), 12)
            }
        }
        for (account in Accounts.accounts()) {
            if (account.needsSignIn() || !account.expiresSoon()) continue
            val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(account.expiresAt))
            page.inset(
                Status.note(
                    ctx.context,
                    Status.Note.WARN,
                    R.drawable.ns_clock,
                    "Your " + account.provider.label + " token expires soon.",
                    "It stops working on " + date + ". Make a new one and sign in with it before then."
                ), 12
            )
        }
    }

    /** A live list's section: skeleton rows while the first read runs. */
    private fun liveLoading(ctx: Screen, column: LinearLayout, empty: Boolean): Boolean {
        if (!empty || !ctx.data.liveLoading()) return false
        column.addView(
            Kit.loading(ctx.context, 3),
            Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0)
        )
        return true
    }

    /** The repository's tile: its installed applet's icon, a servelet tile, or its first letter. */
    private fun repoTile(ctx: Screen, repo: Repo, sizeDp: Int): View {
        for (id in repo.installedApplets) {
            val applet: Models.Applet? = ctx.data.applet(id)
            if (applet != null) return Visuals.appletTile(
                ctx.context,
                applet.name,
                applet.accent,
                applet.icon,
                sizeDp,
                false,
                false
            )
        }
        if ("Servelet" == repo.kind) return Visuals.sectionTile(
            ctx.context,
            R.drawable.ns_server,
            Brand.TILE_SERVELETS,
            sizeDp
        )
        val name: String = repo.shortName()
        val letter = if (name.isEmpty()) "?" else name.substring(0, 1).uppercase()
        return Visuals.letterTile(
            ctx.context,
            letter,
            letterColors()[abs(repo.fullName.hashCode() % letterColors().size)],
            sizeDp
        )
    }

    /** "Hacker News", "Hacker News, X" or "Added by you": wired. */
    private fun appletNames(ctx: Screen, repo: Repo): String {
        val names: MutableList<String?> = ArrayList<String?>()
        for (id in repo.installedApplets) {
            val applet: Models.Applet? = ctx.data.applet(id)
            names.add(if (applet == null) id else applet.name)
        }
        if (!names.isEmpty()) return java.lang.String.join(", ", names)
        if (repo.added) return "Added by you"
        return if (repo.summary != null) repo.summary else ""
    }

    private fun repoRow(ctx: Screen, repo: Repo, subtitle: String?): View? {
        return Kit.Row(ctx.context).leading(repoTile(ctx, repo, Brand.TILE_ROW), Brand.TILE_ROW)
            .title(repo.fullName).subtitle(subtitle)
            .chevron().click(Runnable { ctx.push(Route.of(Route.Name.Repo).repo(repo.fullName)) })
            .build()
    }

    private fun checkPill(ctx: Screen, status: CheckStatus): View? {
        when (status) {
            CheckStatus.FAILING -> return Status.iconPill(
                ctx.context,
                "Failing",
                Status.Tone.RED,
                R.drawable.ns_x_circle
            )

            CheckStatus.RUNNING -> return Status.iconPill(
                ctx.context,
                "Running",
                Status.Tone.AMBER,
                R.drawable.ns_clock
            )

            CheckStatus.NONE -> return Status.pill(ctx.context, "No checks", Status.Tone.GRAY)
            CheckStatus.UNKNOWN -> return null
            else -> return Status.iconPill(
                ctx.context,
                "Passing",
                Status.Tone.GREEN,
                R.drawable.ns_check
            )
        }
    }

    private fun checkColor(status: CheckStatus): Int {
        when (status) {
            CheckStatus.FAILING -> return Brand.DANGER
            CheckStatus.RUNNING -> return Brand.DOT_AMBER
            CheckStatus.NONE, CheckStatus.UNKNOWN -> return Brand.DOT_GRAY
            else -> return Brand.DOT_GREEN
        }
    }

    private fun checkIcon(status: CheckStatus): Int {
        when (status) {
            CheckStatus.FAILING -> return R.drawable.ns_x_circle
            CheckStatus.RUNNING -> return R.drawable.ns_clock
            else -> return R.drawable.ns_check
        }
    }

    private fun checkRow(ctx: Screen, check: CheckRun): View? {
        val detail: String =
            check.detail + (if (check.duration != null) " · " + check.duration else "")
        return Kit.Row(ctx.context).tile(checkIcon(check.status), checkColor(check.status))
            .title(check.name).subtitle(detail).build()
    }

    /** A write button: disabled until sign-in ships, and says so to TalkBack. */
    private fun <T : View> later(view: T): T {
        view.setEnabled(false)
        val label: CharSequence? = if (view is TextView) (view as TextView).getText() else ""
        view.setContentDescription(label.toString() + ", " + Copy.AFTER_SIGN_IN)
        return view
    }

    /** Add repository: an owner/name field; saved to `settings:repos`. */
    private fun addRepository(ctx: Screen) {
        val content: LinearLayout = Kit.vertical(ctx.context)
        val pad: Int = Brand.dp(ctx.context, 16f)
        content.setPadding(pad, 0, pad, pad)
        val value = arrayOf<String?>("")
        val field: TextInputLayout = Controls.repositoryField(
            ctx.context,
            "",
            "GitHub owner/repo, for example nirvana-applets/hacker-news",
            Consumer { text: String? -> value[0] = text.orEmpty().trim { it <= ' ' } })
        content.addView(field)
        lateinit var sheet: BottomSheetDialog
        content.addView(
            Controls.block(
                ctx.context,
                Controls.primary(ctx.context, "Add repository", Runnable {
                    val name =
                        value[0].orEmpty().replaceFirst("^(https?://)?(www\\.)?github\\.com/".toRegex(), "")
                            .replace("(\\.git)?/*$".toRegex(), "")
                    if (!GitRemote.valid(name)) {
                        field.setError("Enter a GitHub owner and repository name separated by /.")
                        return@Runnable
                    }
                    ctx.data.addRepo(name)
                    sheet.dismiss()
                    ctx.refresh()
                }),
                16
            )
        )
        sheet = Sheets.show(ctx.context, "Add repository", content)
    }

    // -----------------------------------------------------------------------------------------
    // Factory home
    fun home(ctx: Screen, route: Route?): View? {
        if (!ctx.data.signedIn()) return signedOut(ctx, route)
        if (ctx.data.live()) return liveHome(ctx)
        ctx.title("Factory")
        val account: Models.Account? =
            if (ctx.data.accounts().isEmpty()) null else ctx.data.accounts().get(0)
        val initials: String? = if (account == null) "?" else account.initials
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.largeTitle(
                ctx.context, "Factory",
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_inbox,
                    "Needs you",
                    ctx.data.factoryBadge(),
                    Runnable { ctx.push(Route.of(Route.Name.PullRequests)) }),
                Kit.avatar(
                    ctx.context,
                    initials,
                    32,
                    "Git accounts",
                    Runnable { ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)) })
            )
        )
        if (account != null) {
            page.inset(
                Controls.accountChip(
                    ctx.context, initials, account.handle + " · " + account.provider,
                    Runnable { ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)) }), 0
            )
        }

        page.add(Kit.sectionPreview(ctx.context, "At a glance"))
        val numbers: Array<Array<String?>> = DemoData.factoryStats()
        val stats: MutableList<Stat?> = ArrayList<Stat?>()
        stats.add(
            Stat(
                R.drawable.ns_pull_request, Brand.DOT_GREEN, numbers[0][1], numbers[0][0], null,
                Runnable { ctx.push(Route.Name.PullRequests) })
        )
        stats.add(
            Stat(
                R.drawable.ns_issue,
                Brand.TILE_UPDATES,
                numbers[1][1],
                numbers[1][0],
                null,
                Runnable { ctx.push(Route.Name.Issues) })
        )
        stats.add(
            Stat(
                R.drawable.ns_x_circle, Brand.DANGER, "Checks failing", numbers[2][0], null,
                Runnable { ctx.push(Route.of(Route.Name.PullRequests).filter("failing")) })
        )
        stats.add(
            Stat(
                R.drawable.ns_tag, Brand.TILE_ASSISTANT, "Release ready", numbers[3][0], null,
                Runnable { ctx.push(Route.of(Route.Name.PullRequests).filter("release")) })
        )
        page.inset(Visuals.statGrid(ctx.context, stats), 0)

        page.add(Kit.sectionPreview(ctx.context, "Needs you"))
        val needs: Card = page.card()
        for (item in ctx.data.needsYou()) needs.add(itemRow(ctx, item))

        page.add(Kit.section(ctx.context, "Your repositories"))
        val repos: Card = page.card()
        for (repo in ctx.data.repos()) {
            val detail =
                if (repo.preview) repo.kind + " · " + repo.summary else appletNames(ctx, repo)
            repos.add(repoRow(ctx, repo, detail))
        }
        repos.add(Kit.addRow(ctx.context, "Add repository", Runnable { addRepository(ctx) }))

        page.add(Kit.sectionPreview(ctx.context, "Recent activity"))
        val activity: Card = page.card()
        for (item in ctx.data.activity()) activity.add(itemRow(ctx, item))
        page.add(Kit.previewFooter(ctx.context))
        page.add(Kit.space(ctx.context, 72))
        page.fab(
            Kit.fab(
                ctx.context,
                R.drawable.ns_plus,
                "New issue",
                Runnable { ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft)) })
        )
        return page.root
    }

    /** Factory home with a real Git account: everything is read from GitHub or GitLab. */
    private fun liveHome(ctx: Screen): View? {
        ctx.title("Factory")
        val accounts: MutableList<Models.Account> = ctx.data.accounts()
        val account: Models.Account? = if (accounts.isEmpty()) null else accounts.get(0)
        val initials: String? = if (account == null) "?" else account.initials
        val needsYou: MutableList<FactoryItem> = ctx.data.needsYou()
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.largeTitle(
                ctx.context, "Factory",
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_refresh,
                    "Refresh",
                    0,
                    ctx.data::liveRetry
                ),
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_inbox,
                    "Needs you",
                    needsYou.size,
                    Runnable { ctx.push(Route.of(Route.Name.PullRequests)) }),
                Kit.avatar(
                    ctx.context,
                    initials,
                    32,
                    "Git accounts",
                    Runnable { ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)) })
            )
        )
        if (account != null) {
            val chip: String =
                account.handle + " · " + account.provider + (if (accounts.size > 1) " and " + accounts.get(
                    1
                ).provider else "")
            page.inset(
                Controls.accountChip(
                    ctx.context,
                    initials,
                    chip,
                    Runnable { ctx.open(Nav.Tab.YOU, Route.of(Route.Name.Account)) }), 0
            )
        }
        liveNotes(ctx, page)

        val pulls: MutableList<Pull?> = ctx.data.pulls(null)
        val issues: MutableList<Issue?> = ctx.data.issues(null)
        val activity: MutableList<FactoryItem> = ctx.data.activity()
        val waiting = ctx.data.liveLoading() && pulls.isEmpty() && issues.isEmpty()
        var failing = 0
        var review = 0
        for (item in needsYou) {
            if ("failing" == item.kind) failing++
            if ("review" == item.kind) review++
        }
        page.add(Kit.section(ctx.context, "At a glance"))
        val stats: MutableList<Stat?> = ArrayList<Stat?>()
        stats.add(
            Stat(
                R.drawable.ns_pull_request,
                Brand.DOT_GREEN,
                "Pull requests",
                if (waiting) "–" else pulls.size.toString(),
                "Yours and review requests",
                Runnable { ctx.push(Route.Name.PullRequests) })
        )
        stats.add(
            Stat(
                R.drawable.ns_issue,
                Brand.TILE_UPDATES,
                "Issues",
                if (waiting) "–" else issues.size.toString(),
                "Yours and assigned",
                Runnable { ctx.push(Route.Name.Issues) })
        )
        stats.add(
            Stat(
                R.drawable.ns_x_circle,
                Brand.DANGER,
                "Checks failing",
                if (waiting) "–" else failing.toString(),
                "On your pull requests",
                Runnable { ctx.push(Route.of(Route.Name.PullRequests).filter("failing")) })
        )
        stats.add(
            Stat(
                R.drawable.ns_eye,
                Brand.DOT_AMBER,
                "Reviews",
                if (waiting) "–" else review.toString(),
                "Asked of you",
                Runnable { ctx.push(Route.Name.PullRequests) })
        )
        page.inset(Visuals.statGrid(ctx.context, stats), 0)

        page.add(Kit.section(ctx.context, "Needs you"))
        if (!liveLoading(ctx, page.column, needsYou.isEmpty())) {
            val needs: Card = page.card()
            for (item in needsYou) needs.add(itemRow(ctx, item))
            if (needsYou.isEmpty()) {
                needs.add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN)
                        .title("Nothing needs you")
                        .subtitle("Review requests and failing checks show here").build()
                )
            }
        }

        page.add(Kit.section(ctx.context, "Your repositories"))
        val repos: MutableList<Repo> = ctx.data.repos()
        if (!liveLoading(ctx, page.column, repos.isEmpty())) {
            val card: Card = page.card()
            for (repo in repos) {
                var detail = appletNames(ctx, repo)
                if (detail.isEmpty()) detail =
                    if (repo.visibility != null) repo.visibility + " · " + repo.provider else repo.provider
                else if ("Private" == repo.visibility) detail += " · Private"
                card.add(repoRow(ctx, repo, detail))
            }
            card.add(Kit.addRow(ctx.context, "Add repository", Runnable { addRepository(ctx) }))
        }

        page.add(Kit.section(ctx.context, "Recent activity"))
        if (!liveLoading(ctx, page.column, activity.isEmpty())) {
            val card: Card = page.card()
            for (item in activity) card.add(itemRow(ctx, item))
            if (activity.isEmpty()) {
                card.add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_clock, Brand.TILE_STORAGE)
                        .title("No recent activity")
                        .subtitle("Your pull requests and issues show here").build()
                )
            }
        }
        page.add(Kit.space(ctx.context, 72))
        page.fab(
            Kit.fab(
                ctx.context,
                R.drawable.ns_plus,
                "New issue",
                Runnable { ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft)) })
        )
        return page.root
    }

    private fun itemRow(ctx: Screen, item: FactoryItem): View? {
        val icon: Int
        val color: Int
        val click: Runnable?
        when (item.kind) {
            "failing" -> {
                icon = R.drawable.ns_x_circle
                color = Brand.DANGER
            }

            "review" -> {
                icon = R.drawable.ns_eye
                color = Brand.DOT_AMBER
            }

            "release" -> {
                icon = R.drawable.ns_tag
                color = Brand.TILE_ASSISTANT
            }

            "passed" -> {
                icon = R.drawable.ns_check
                color = Brand.DOT_GREEN
            }

            "merged" -> {
                icon = R.drawable.ns_merge
                color = Brand.TILE_ASSISTANT
            }

            "pull" -> {
                icon = R.drawable.ns_pull_request
                color = Brand.DOT_GREEN
            }

            "issue" -> {
                icon = if (item.at > 0) R.drawable.ns_issue else R.drawable.ns_sparkle
                color = Brand.TILE_UPDATES
            }

            else -> {
                icon = R.drawable.ns_sparkle
                color = Brand.TILE_UPDATES
            }
        }
        if (item.number == 0) click =
            Runnable { ctx.push(Route.of(Route.Name.Repo).repo(item.repo)) }
        else if ("issue" == item.kind) click =
            Runnable { ctx.push(Route.of(Route.Name.Issue).repo(item.repo).number(item.number)) }
        else click = Runnable {
            ctx.push(
                Route.of(Route.Name.PullRequest).repo(item.repo).number(item.number)
            )
        }
        return Kit.Row(ctx.context).tile(icon, color).title(item.title).subtitle(item.detail)
            .chevron().click(click).build()
    }

    // -----------------------------------------------------------------------------------------
    // FactorySignedOut
    fun signedOut(ctx: Screen, route: Route?): View? {
        ctx.title("Factory")
        val page: Kit.Page = Kit.Page(ctx.context, null)
        val previews: Boolean = ctx.previews.on()
        page.add(Kit.largeTitle(ctx.context, "Factory"))
        page.add(
            Kit.intro(
                ctx.context,
                "Browse public GitHub and GitLab repositories, branches and tags without signing in."
            )
        )
        val buttons: MutableList<View?> = ArrayList<View?>()
        buttons.add(
            Controls.onGradient(
                ctx.context,
                "GitHub",
                true,
                Runnable { ctx.push(Route.of(Route.Name.SignIn).filter("GitHub")) })
        )
        buttons.add(
            Controls.onGradient(
                ctx.context,
                "GitLab",
                false,
                Runnable { ctx.push(Route.of(Route.Name.SignIn).filter("GitLab")) })
        )
        page.inset(
            Visuals.emberBanner(
                ctx.context,
                R.drawable.ns_branch,
                "Sign in to Factory",
                "See your repositories, review pull requests, file issues and ship releases.",
                buttons,
                null
            ), 16
        )
        page.add(Kit.section(ctx.context, "Public repositories"))
        val card: Card = page.card()
        val repos: MutableList<Repo> = ctx.data.repos()
        if (repos.isEmpty()) {
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_STORAGE)
                    .title("No repositories yet")
                    .subtitle("Install an applet from GitHub, or add a repository").build()
            )
        }
        for (repo in repos) {
            var subtitle = appletNames(ctx, repo)
            subtitle += (if (subtitle.isEmpty()) "" else " · ") + repo.provider
            if (previews) {
                subtitle += ((if (subtitle.isEmpty()) "" else " · ") + Copy.count(
                    repo.openPulls,
                    "open PR",
                    "open PRs"
                ) + " · "
                        + Copy.count(repo.openIssues, "issue", "issues"))
            }
            card.add(repoRow(ctx, repo, subtitle))
        }
        card.add(Kit.addRow(ctx.context, "Add repository", Runnable { addRepository(ctx) }))
        page.add(
            Kit.footer(
                ctx.context,
                "Moksha adds repositories here when you install applets from GitHub or GitLab."
                        + (if (previews) " Issue and pull request counts are examples." else "")
            )
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // Repo
    private fun showRefs(ctx: Screen, repo: Repo) {
        val content: LinearLayout = Kit.vertical(ctx.context)
        content.addView(Kit.spinnerLine(ctx.context, "Loading branches and tags…"))
        val sheet: BottomSheetDialog = Sheets.show(ctx.context, repo.fullName, content)
        GitRemote.load(
            ctx.context,
            if (GitProvider.GITLAB.label == repo.provider) GitProvider.GITLAB else GitProvider.GITHUB,
            repo.fullName,
            Consumer { refs: Refs ->
                if (!sheet.isShowing()) return@Consumer
                content.removeAllViews()
                if (refs.branches.isEmpty() && refs.tags.isEmpty()) {
                    content.addView(
                        Kit.footer(
                            ctx.context,
                            "This repository has no branches or tags yet."
                        )
                    )
                    return@Consumer
                }
                refRows(ctx, content, repo, refs.branches, refs.defaultBranch, true)
                refRows(ctx, content, repo, refs.tags, null, false)
            },
            Consumer { message: String? ->
                if (!sheet.isShowing()) return@Consumer
                content.removeAllViews()
                content.addView(Kit.footer(ctx.context, message))
            })
    }

    private fun refRows(
        ctx: Screen, content: LinearLayout, repo: Repo, refs: MutableMap<String?, String?>,
        defaultBranch: String?, branches: Boolean
    ) {
        if (refs.isEmpty()) return
        content.addView(
            Kit.section(
                ctx.context,
                (if (branches) "Branches" else "Tags") + " · " + refs.size
            )
        )
        val card: Card = Card(ctx.context)
        var shown = 0
        for (entry in refs.entries) {
            if (shown++ == 30) break
            val name = entry.key ?: continue
            val row: Kit.Row = Kit.Row(ctx.context)
                .icon(if (branches) R.drawable.ns_branch else R.drawable.ns_tag, Brand.ACCENT)
                .title(name).subtitle(entry.value.orEmpty().take(10)).subtitleMono().chevron()
                .click(Runnable {
                    openGitHub(
                        ctx,
                        repoPage(repo, "tree/", "-/tree/") + Uri.encode(name, "/")
                    )
                })
            if (name == defaultBranch) row.pill("Default", Status.Tone.GRAY)
            card.add(row.build())
        }
        if (refs.size > 30) card.add(
            Kit.action(
                ctx.context, "See all on " + repo.provider, false, null,
                Runnable {
                    openGitHub(
                        ctx,
                        if (branches) repoPage(repo, "branches", "-/branches") else repoPage(
                            repo,
                            "tags",
                            "-/tags"
                        )
                    )
                })
        )
        content.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
    }

    fun repo(ctx: Screen, route: Route): View? {
        var repo: Repo? = ctx.data.repo(route.repo)
        if (repo == null) {
            repo = Repo()
            repo.fullName = if (route.repo == null) "" else route.repo
        }
        val shown = repo
        ctx.title(repo.shortName())
        val trailing = mutableListOf<View>()
        if (repo.added) {
            trailing.add(Kit.iconButton(ctx.context, R.drawable.ns_more, "More", 0, Runnable {
                val items: MutableList<Sheets.Item?> = ArrayList<Sheets.Item?>()
                items.add(Sheets.Item(R.drawable.ns_trash, "Remove from Factory", true, Runnable {
                    Sheets.confirm(
                        ctx.context,
                        "Remove " + shown.fullName + "?",
                        "This removes the repository from your list. It stays on " + shown.provider + ".",
                        "Remove",
                        true,
                        Runnable {
                            ctx.data.removeRepo(shown.fullName)
                            ctx.back()
                        })
                }))
                Sheets.actions(ctx.context, shown.fullName, items)
            }))
        }
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), Runnable { ctx.back() }, "", *trailing.toTypedArray())
        )
        val previews: Boolean = ctx.previews.on()

        val head: LinearLayout = Kit.horizontal(ctx.context)
        head.setGravity(Gravity.CENTER_VERTICAL)
        val tile: Int = Brand.dp(ctx.context, Brand.TILE_LIST.toFloat())
        head.addView(repoTile(ctx, repo, Brand.TILE_LIST), LinearLayout.LayoutParams(tile, tile))
        val names: LinearLayout = Kit.vertical(ctx.context)
        names.setPadding(Brand.dp(ctx.context, 12f), 0, 0, 0)
        names.addView(Brand.text(ctx.context, repo.fullName, Brand.Style.HEADLINE, Brand.INK))
        val meta = if (repo.live)
            ((if (repo.visibility != null) repo.visibility + " · " else "") + repo.provider
                    + (if (repo.defaultBranch != null) " · " + repo.defaultBranch + " (default)" else ""))
        else
            if (repo.preview && previews && repo.defaultBranch != null)
                ((if (repo.visibility != null) repo.visibility + " · " else "") + repo.defaultBranch + " (default)"
                        + (if (repo.releaseBranch != null) " · " + repo.releaseBranch + " (releases)" else ""))
            else
                appletNames(ctx, repo)
        if (!meta.isEmpty()) names.addView(
            Brand.text(
                ctx.context,
                meta,
                Brand.Style.SUBTITLE,
                Brand.MUTED
            )
        )
        head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        page.inset(head, 8)
        if (repo.live && repo.summary != null) page.inset(
            Brand.text(
                ctx.context,
                repo.summary,
                Brand.Style.BODY,
                Brand.INK
            ), 12
        )
        page.inset(
            Controls.secondary(
                ctx.context, "Open on " + repo.provider, R.drawable.ns_external,
                Runnable { openGitHub(ctx, shown.url()) }), 16
        )
        if (repo.live) liveNotes(ctx, page)

        if (!repo.preview) {
            page.add(Kit.section(ctx.context, "Git"))
            page.card().add(
                Kit.nav(
                    ctx.context, R.drawable.ns_branch, Brand.TILE_FACTORY,
                    "Branches and tags", null, Runnable { showRefs(ctx, shown) })
            )
        }

        if (!repo.installedApplets.isEmpty()) {
            page.add(Kit.section(ctx.context, "Applets in this repository"))
            val applets: Card = page.card()
            for (id in repo.installedApplets) {
                val applet: Models.Applet? = ctx.data.applet(id)
                if (applet == null) continue
                val row: Kit.Row = Kit.Row(ctx.context)
                    .applet(applet.name, applet.accent, applet.icon, Brand.TILE_ROW)
                    .title(applet.name)
                    .subtitle(applet.id + (if (applet.version == null) "" else " · Installed " + applet.version))
                    .subtitleMono().chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.APPLETS,
                            Route.of(Route.Name.AppletDetail).applet(applet.id)
                        )
                    })
                if (AppletsScreens.offered(applet) != null) row.pill("Update", Status.Tone.BLUE)
                applets.add(row.build())
            }
        }

        if (repo.live) {
            liveRepoTabs(ctx, page, repo)
            return page.root
        }
        val pulls: MutableList<Pull> =
            if (previews) ctx.data.pulls(repo.fullName) else ArrayList<Pull>()
        val issues: MutableList<Issue> =
            if (previews) ctx.data.issues(repo.fullName) else ArrayList<Issue>()
        // Sample tabs only when there is a sample to show; an installed repository's empty tabs would read as broken.
        val sample =
            previews && repo.defaultBranch != null && (repo.preview || !pulls.isEmpty() || !issues.isEmpty() || !repo.releases.isEmpty())
        if (!sample) {
            page.add(
                Kit.footer(
                    ctx.context,
                    "Sign in to " + repo.provider + " to see this repository's pull requests, issues and releases here."
                )
            )
            return page.root
        }

        val body: FrameLayout = FrameLayout(ctx.context)
        val counts = intArrayOf(-1, pulls.size, issues.size, repo.releases.size)
        page.inset(
            Controls.tabs(
                ctx.context,
                arrayOf<String>("Overview", "Pull requests", "Issues", "Releases"),
                counts,
                0,
                IntConsumer { index: Int ->
                    body.removeAllViews()
                    body.addView(repoTab(ctx, shown, index, pulls, issues))
                }), 16
        )
        body.addView(repoTab(ctx, repo, 0, pulls, issues))
        page.add(body)
        page.add(Kit.previewFooter(ctx.context))
        return page.root
    }

    /** A live repository's tabs: open pull requests, open issues and releases, read from its provider. */
    private fun liveRepoTabs(ctx: Screen, page: Kit.Page, repo: Repo) {
        val pulls: MutableList<Pull> = ctx.data.pulls(repo.fullName)
        val issues: MutableList<Issue> = ctx.data.issues(repo.fullName)
        val releases: MutableList<Models.Release> = ctx.data.releases(repo.fullName)
        val gitlab = "GitLab" == repo.provider
        val body: FrameLayout = FrameLayout(ctx.context)
        val counts = intArrayOf(pulls.size, issues.size, releases.size)
        val labels = arrayOf<String?>(
            if (gitlab) "Merge requests" else "Pull requests",
            "Issues",
            "Releases"
        )
        val selected = intArrayOf(0)
        val render = Runnable {
            body.removeAllViews()
            body.addView(liveRepoTab(ctx, repo, selected[0], pulls, issues, releases))
        }
        page.inset(Controls.tabs(ctx.context, labels, counts, 0, IntConsumer { index: Int ->
            selected[0] = index
            render.run()
        }), 16)
        render.run()
        page.add(body)
        page.column.addView(Kit.space(ctx.context, 24))
    }

    private fun liveRepoTab(
        ctx: Screen,
        repo: Repo,
        tab: Int,
        pulls: MutableList<Pull>,
        issues: MutableList<Issue>,
        releases: MutableList<Models.Release>
    ): View {
        val column: LinearLayout = Kit.vertical(ctx.context)
        val gitlab = "GitLab" == repo.provider
        if (tab == 0) {
            column.addView(
                Kit.section(
                    ctx.context,
                    if (gitlab) "Open merge requests" else "Open pull requests"
                )
            )
            if (liveLoading(ctx, column, pulls.isEmpty())) return column
            val card: Card = Card(ctx.context)
            for (pull in pulls) card.add(pullRow(ctx, pull, false))
            if (pulls.isEmpty()) card.add(
                Kit.Row(ctx.context)
                    .title(if (gitlab) "No open merge requests" else "No open pull requests")
                    .build()
            )
            card.add(
                Kit.action(
                    ctx.context, "All on " + repo.provider, false, null,
                    Runnable { openGitHub(ctx, repoPage(repo, "pulls", "-/merge_requests")) })
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        } else if (tab == 1) {
            column.addView(Kit.section(ctx.context, "Open issues"))
            if (liveLoading(ctx, column, issues.isEmpty())) return column
            val card: Card = Card(ctx.context)
            for (issue in issues) card.add(issueRow(ctx, issue, false))
            if (issues.isEmpty()) card.add(Kit.Row(ctx.context).title("No open issues").build())
            card.add(
                Kit.action(
                    ctx.context,
                    "All on " + repo.provider,
                    false,
                    null,
                    Runnable { openGitHub(ctx, repoPage(repo, "issues", "-/issues")) })
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        } else {
            column.addView(Kit.section(ctx.context, "Releases"))
            if (liveLoading(ctx, column, releases.isEmpty())) return column
            val card: Card = Card(ctx.context)
            for (release in releases) card.add(releaseRow(ctx, release))
            if (releases.isEmpty()) card.add(Kit.Row(ctx.context).title("No releases yet").build())
            card.add(
                Kit.action(
                    ctx.context,
                    "All on " + repo.provider,
                    false,
                    null,
                    Runnable { openGitHub(ctx, repoPage(repo, "releases", "-/releases")) })
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        }
        return column
    }

    /** One tab of a repository: all sample data. */
    private fun repoTab(
        ctx: Screen,
        repo: Repo,
        tab: Int,
        pulls: MutableList<Pull>,
        issues: MutableList<Issue>
    ): View {
        val column: LinearLayout = Kit.vertical(ctx.context)
        if (tab == 1) {
            column.addView(Kit.sectionPreview(ctx.context, "Open pull requests"))
            val card: Card = Card(ctx.context)
            for (pull in pulls) card.add(pullRow(ctx, pull, false))
            if (pulls.isEmpty()) card.add(
                Kit.Row(ctx.context).title("No open pull requests").build()
            )
            card.add(
                Kit.action(
                    ctx.context,
                    "All on GitHub",
                    false,
                    null,
                    Runnable { openGitHub(ctx, repo.url() + "/pulls") })
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            return column
        }
        if (tab == 2) {
            column.addView(Kit.sectionPreview(ctx.context, "Open issues"))
            val card: Card = Card(ctx.context)
            for (issue in issues) card.add(issueRow(ctx, issue, false))
            if (issues.isEmpty()) card.add(Kit.Row(ctx.context).title("No open issues").build())
            card.add(
                Kit.action(
                    ctx.context,
                    "All on GitHub",
                    false,
                    null,
                    Runnable { openGitHub(ctx, repo.url() + "/issues") })
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            return column
        }
        if (tab == 3) {
            column.addView(Kit.sectionPreview(ctx.context, "Releases"))
            val card: Card = Card(ctx.context)
            for (release in repo.releases) card.add(releaseRow(ctx, release))
            if (repo.releases.isEmpty()) card.add(
                Kit.Row(ctx.context).title("No releases yet").build()
            )
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            return column
        }
        if (!repo.serveletRefs.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "Servelets"))
            val card: Card = Card(ctx.context)
            for (ref in repo.serveletRefs) {
                card.add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_server, Brand.TILE_SERVELETS)
                        .title(ref[0])
                        .subtitle(ref[1]).subtitleLines(2).pill("External ref", Status.Tone.GRAY)
                        .build()
                )
            }
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        }
        if (!repo.releases.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "Latest release"))
            val card: Card = Card(ctx.context)
            card.add(releaseRow(ctx, repo.releases.get(0)))
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        }
        if (!repo.checks.isEmpty()) {
            column.addView(Kit.sectionPreview(ctx.context, "CI"))
            val card: Card = Card(ctx.context)
            for (check in repo.checks) card.add(checkRow(ctx, check))
            column.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        }
        return column
    }

    private fun releaseRow(ctx: Screen, release: Models.Release): View? {
        val row: Kit.Row =
            Kit.Row(ctx.context).tile(R.drawable.ns_tag, Brand.TILE_ASSISTANT).title(release.tag)
                .subtitle(release.detail)
        if (release.prerelease) row.pill("Pre-release", Status.Tone.AMBER)
        else if (release.verified) row.pill("Verified", Status.Tone.GREEN)
        return row.build()
    }

    // -----------------------------------------------------------------------------------------
    // PullRequests and Issues
    private fun pullRow(ctx: Screen, pull: Pull, showRepo: Boolean): View? {
        val pills: MutableList<View?> = ArrayList<View?>()
        val checks: View? = checkPill(ctx, pull.checks)
        if (checks != null) pills.add(checks)
        if (pull.release) pills.add(
            Status.pill(
                ctx.context,
                "Ready to release",
                Status.Tone.PURPLE
            )
        )
        if (pull.fromReport) pills.add(Status.pill(ctx.context, "From a report", Status.Tone.BLUE))
        val meta =
            (if (showRepo) pull.repo + " · " else "") + "#" + pull.number + (if (pull.ago != null) " · " + pull.ago else "")
        val line =
            (if (pull.branch != null && pull.base != null) pull.branch + " → " + pull.base + " · " else "") + (if (pull.author == null) "" else pull.author)
        return Kit.workRow(
            ctx.context, meta, pull.title, line, pills,
            Runnable {
                ctx.push(
                    Route.of(Route.Name.PullRequest).repo(pull.repo).number(pull.number)
                )
            })
    }

    private fun issueRow(ctx: Screen, issue: Issue, showRepo: Boolean): View? {
        val pills: MutableList<View?> = ArrayList<View?>()
        for (label in issue.labels) pills.add(labelPill(ctx, label))
        val meta =
            (if (showRepo) issue.repo + " · " else "") + "#" + issue.number + (if (issue.ago != null) " · " + issue.ago else "")
        val line =
            (if (issue.author == null) "" else issue.author) + (if (issue.comments > 0) ((if (issue.author == null) "" else " · ")
                    + Copy.count(issue.comments, "comment", "comments")) else "")
        return Kit.workRow(
            ctx.context, meta, issue.title, line, pills,
            Runnable { ctx.push(Route.of(Route.Name.Issue).repo(issue.repo).number(issue.number)) })
    }

    private fun labelPill(ctx: Screen, label: String?): View {
        val tone: Tone = if ("bug" == label) Status.Tone.RED else if ("from-assistant" == label)
            Status.Tone.PURPLE
        else
            if ("enhancement" == label) Status.Tone.BLUE else Status.Tone.AMBER
        return Status.pill(ctx.context, label, tone)
    }

    /** A list page's frame: bar with Open on GitHub (or GitLab), a large title, then the repository line. */
    private fun listPage(
        ctx: Screen,
        title: String?,
        repo: String?,
        githubPath: String?,
        gitlabPath: String?
    ): Kit.Page {
        val known: Repo? = if (repo == null) null else ctx.data.repo(repo)
        val provider: String? = if (known == null) "GitHub" else known.provider
        val url = if (known != null)
            repoPage(known, githubPath, gitlabPath)
        else
            if (repo != null) "https://github.com/" + repo + "/" + githubPath else "https://github.com/" + githubPath
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "", openButton(ctx, url, provider))
        )
        page.inset(Brand.text(ctx.context, title, Brand.Style.LARGE_TITLE, Brand.INK), 0)
        if (repo != null) page.inset(
            Brand.text(ctx.context, repo, Brand.Style.MONO, Brand.MUTED),
            4
        )
        if (ctx.data.live()) {
            liveNotes(ctx, page)
        } else if (!ctx.previews.on()) {
            page.inset(
                Kit.empty(
                    ctx.context,
                    R.drawable.ns_clock,
                    Copy.COMING_LATER,
                    title + " show here once Moksha can read them. GitHub has them now.",
                    "Open on GitHub",
                    Runnable { openGitHub(ctx, url) }), 24
            )
        }
        return page
    }

    fun pullRequests(ctx: Screen, route: Route): View? {
        ctx.title("Pull requests")
        val page: Kit.Page = listPage(ctx, "Pull requests", route.repo, "pulls", "-/merge_requests")
        val live: Boolean = ctx.data.live()
        if (!ctx.previews.on() && !live) return page.root
        val all: MutableList<Pull> = ctx.data.pulls(route.repo)
        val start = if ("failing" == route.filter) 1 else if ("release" == route.filter) 2 else 0
        val chips: FrameLayout = FrameLayout(ctx.context)
        page.inset(chips, 16)
        val list: LinearLayout = Kit.vertical(ctx.context)
        page.add(list)
        lateinit var render: Runnable
        val selected = intArrayOf(start)
        val labels = arrayOf<String?>("Open", "Checks failing", "Ready to release")
        render = Runnable {
            val row: MutableList<Controls.Chip?> = ArrayList<Controls.Chip?>()
            for (i in labels.indices) {
                val index = i
                row.add(Controls.Chip(labels[i], Runnable {
                    selected[0] = index
                    render.run()
                }))
            }
            chips.removeAllViews()
            chips.addView(Controls.chips(ctx.context, row, selected[0]))
            list.removeAllViews()
            list.addView(
                if (live) Kit.section(
                    ctx.context,
                    labels[selected[0]]
                ) else Kit.sectionPreview(ctx.context, labels[selected[0]])
            )
            if (live && liveLoading(ctx, list, all.isEmpty())) return@Runnable
            val card: Card = Card(ctx.context)
            for (pull in all) {
                if (!pull.open) continue
                if (selected[0] == 1 && pull.checks != CheckStatus.FAILING) continue
                if (selected[0] == 2 && !pull.release) continue
                card.add(pullRow(ctx, pull, route.repo == null))
            }
            if (card.getChildCount() == 0) card.add(
                Kit.Row(ctx.context).title("Nothing here").subtitle("No pull request matches")
                    .build()
            )
            list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            if (!live) list.addView(Kit.previewFooter(ctx.context))
        }
        render.run()
        page.add(
            Kit.footer(
                ctx.context,
                "Release pull requests merge develop into main; merging one tags the release and publishes it to installed phones."
            )
        )
        return page.root
    }

    fun issues(ctx: Screen, route: Route): View? {
        ctx.title("Issues")
        val page: Kit.Page = listPage(ctx, "Issues", route.repo, "issues", "-/issues")
        val live: Boolean = ctx.data.live()
        if (!ctx.previews.on() && !live) return page.root
        val all: MutableList<Issue> = ctx.data.issues(route.repo)
        val chips: FrameLayout = FrameLayout(ctx.context)
        page.inset(chips, 16)
        val list: LinearLayout = Kit.vertical(ctx.context)
        page.add(list)
        lateinit var render: Runnable
        val selected = intArrayOf(0)
        val labels = arrayOf<String?>("Open", "Bugs", "From Assistant")
        render = Runnable {
            val row: MutableList<Controls.Chip?> = ArrayList<Controls.Chip?>()
            for (i in labels.indices) {
                val index = i
                row.add(Controls.Chip(labels[i], Runnable {
                    selected[0] = index
                    render.run()
                }))
            }
            chips.removeAllViews()
            chips.addView(Controls.chips(ctx.context, row, selected[0]))
            list.removeAllViews()
            list.addView(
                if (live) Kit.section(
                    ctx.context,
                    labels[selected[0]]
                ) else Kit.sectionPreview(ctx.context, labels[selected[0]])
            )
            if (live && liveLoading(ctx, list, all.isEmpty())) return@Runnable
            val card: Card = Card(ctx.context)
            for (issue in all) {
                if (!issue.open) continue
                if (selected[0] == 1 && !issue.bug()) continue
                if (selected[0] == 2 && !issue.fromAssistant) continue
                card.add(issueRow(ctx, issue, route.repo == null))
            }
            if (card.getChildCount() == 0) card.add(
                Kit.Row(ctx.context).title("Nothing here").subtitle("No issue matches").build()
            )
            list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            if (!live) list.addView(Kit.previewFooter(ctx.context))
        }
        render.run()
        page.add(Kit.space(ctx.context, 72))
        page.fab(
            Kit.fab(
                ctx.context, R.drawable.ns_plus, "New issue",
                Runnable { ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft)) })
        )
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // PullRequest (modal) and Issue
    /** A detail page that has no sample to show: the number, Open on GitHub and why. */
    private fun missing(ctx: Screen, what: String?, url: String?, number: Int): View? {
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "#" + number, githubButton(ctx, url))
        )
        page.inset(
            Kit.empty(
                ctx.context,
                R.drawable.ns_clock,
                Copy.COMING_LATER,
                what + " show here once Moksha can read them. GitHub has this one now.",
                "Open on GitHub",
                Runnable { openGitHub(ctx, url) }), 24
        )
        return page.root
    }

    private fun headline(ctx: Screen, page: Kit.Page, repo: String?, title: String?) {
        page.inset(Brand.text(ctx.context, repo, Brand.Style.MONO, Brand.MUTED), 4)
        page.inset(Brand.text(ctx.context, title, Brand.Style.HEADLINE, Brand.INK), 4)
    }

    private fun comments(ctx: Screen, page: Kit.Page, comments: MutableList<Models.Comment>) {
        comments(ctx, page, comments, true)
    }

    private fun comments(
        ctx: Screen,
        page: Kit.Page,
        comments: MutableList<Models.Comment>,
        preview: Boolean
    ) {
        if (comments.isEmpty()) return
        val label = "Latest comments · " + comments.size
        page.add(
            if (preview) Kit.sectionPreview(ctx.context, label) else Kit.section(
                ctx.context,
                label
            )
        )
        val card: Card = page.card()
        for (comment in comments) card.padded(
            Kit.comment(
                ctx.context,
                comment.author,
                comment.bot,
                comment.time,
                comment.body
            )
        )
    }

    fun pullRequest(ctx: Screen, route: Route): View? {
        ctx.title("Pull request")
        if (ctx.data.live()) return livePull(ctx, route)
        val pull: Pull? = if (ctx.previews.on()) ctx.data.pull(route.repo, route.number) else null
        if (pull == null) return missing(
            ctx,
            "Pull requests",
            "https://github.com/" + route.repo + "/pull/" + route.number,
            route.number
        )
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "#" + pull.number,
                githubButton(ctx, pull.url())
            )
        )
        headline(ctx, page, pull.repo, pull.title)
        val state: LinearLayout = Kit.horizontal(ctx.context)
        state.setGravity(Gravity.CENTER_VERTICAL)
        state.addView(
            if (pull.open)
                Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_pull_request)
            else
                Status.iconPill(ctx.context, "Merged", Status.Tone.PURPLE, R.drawable.ns_merge)
        )
        val wants: TextView = Brand.text(
            ctx.context, pull.author + " wants to merge " + pull.branch + " into " + pull.base,
            Brand.Style.SUBTITLE, Brand.MUTED
        )
        wants.setPadding(Brand.dp(ctx.context, 8f), 0, 0, 0)
        state.addView(wants, LinearLayout.LayoutParams(0, -2, 1f))
        page.inset(state, 8)

        var allPassed = true
        for (check in pull.checkRuns) if (check.status != CheckStatus.PASSING) allPassed = false
        page.add(
            Kit.sectionPreview(
                ctx.context,
                "Checks" + (if (pull.checkRuns.isEmpty()) "" else if (allPassed) " · all passed" else " · some failing")
            )
        )
        val checks: Card = page.card()
        for (check in pull.checkRuns) checks.add(checkRow(ctx, check))
        if (pull.checkRuns.isEmpty()) checks.add(
            Kit.Row(ctx.context).title("No checks ran").build()
        )

        page.add(Kit.sectionPreview(ctx.context, "Try it"))
        val tryIt: Card = page.card()
        if (pull.hasBuild) {
            tryIt.padded(
                Brand.text(
                    ctx.context,
                    "Install this pull request's build on your phone. It replaces the installed version until you go "
                            + "back to the release.",
                    Brand.Style.BODY,
                    Brand.INK
                )
            )
            tryIt.padded(
                later(
                    Controls.primary(
                        ctx.context,
                        "Try this PR",
                        R.drawable.ns_phone,
                        Runnable {})
                )
            )
        } else {
            tryIt.padded(
                Brand.text(
                    ctx.context,
                    "No build yet: the checks have to pass first.",
                    Brand.Style.BODY,
                    Brand.INK
                )
            )
            tryIt.padded(
                later(
                    Controls.secondary(
                        ctx.context,
                        "Ask for a build",
                        R.drawable.ns_refresh,
                        Runnable {})
                )
            )
        }

        if (!pull.changes.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Changes summary"))
            val changes: Card = page.card()
            for (change in pull.changes) changes.add(
                Kit.keyValue(
                    ctx.context,
                    change[0],
                    change[1],
                    false
                )
            )
        }
        if (pull.body != null) {
            page.add(Kit.sectionPreview(ctx.context, "Description"))
            page.card().padded(Visuals.richText(ctx.context, pull.body))
        }
        comments(ctx, page, pull.commentList)
        page.add(Kit.previewFooter(ctx.context))
        page.add(
            Kit.footer(
                ctx.context,
                "Comment, Approve and Merge: " + Copy.AFTER_SIGN_IN.lowercase() + "."
            )
        )
        page.bottom(
            Controls.actionBar(
                ctx.context,
                later(
                    Controls.secondary(
                        ctx.context,
                        "Comment",
                        Runnable {})
                ),
                later(
                    Controls.primary(
                        ctx.context,
                        "Approve",
                        Runnable {})
                ),
                later(
                    Controls.secondary(
                        ctx.context,
                        "Merge",
                        Runnable {})
                )
            )
        )
        return page.root
    }

    /**
     * The frame of a live detail page that has nothing to show yet: skeleton rows while it is
     * read, else why it is missing and a way to open it on the provider. Returns the page's root.
    */
    private fun liveMissing(
        ctx: Screen,
        page: Kit.Page,
        what: String?,
        provider: String?,
        url: String?
    ): View? {
        liveNotes(ctx, page)
        if (ctx.data.liveLoading()) {
            page.inset(Kit.loading(ctx.context, 4), 16)
        } else {
            page.inset(
                Kit.empty(
                    ctx.context, R.drawable.ns_eye, "Can't show this " + what,
                    provider + " didn't send it. It may be private to another account, or it was deleted.",
                    "Open on " + provider, Runnable { openGitHub(ctx, url) }), 24
            )
        }
        return page.root
    }

    /** A pull request (merge request) read from GitHub or GitLab. Writes happen on the provider's website. */
    private fun livePull(ctx: Screen, route: Route): View? {
        val provider = providerOfRepo(ctx, route.repo)
        val gitlab = "GitLab" == provider
        val pull: Pull? = ctx.data.pull(route.repo, route.number)
        val url: String? = if (pull != null) pull.url() else if (gitlab)
            "https://gitlab.com/" + route.repo + "/-/merge_requests/" + route.number
        else
            "https://github.com/" + route.repo + "/pull/" + route.number
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "#" + route.number,
                openButton(ctx, url, provider)
            )
        )
        if (pull == null) return liveMissing(
            ctx,
            page,
            if (gitlab) "merge request" else "pull request",
            provider,
            url
        )
        headline(ctx, page, pull.repo, pull.title)
        val state: LinearLayout = Kit.horizontal(ctx.context)
        state.setGravity(Gravity.CENTER_VERTICAL)
        state.addView(
            if (pull.open)
                Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_pull_request)
            else
                if (pull.merged)
                    Status.iconPill(ctx.context, "Merged", Status.Tone.PURPLE, R.drawable.ns_merge)
                else
                    Status.pill(ctx.context, "Closed", Status.Tone.GRAY)
        )
        var who = if (pull.author == null) "" else pull.author
        if (pull.branch != null && pull.base != null) {
            who += (if (who.isEmpty()) "" else " · ") + pull.branch + " → " + pull.base
        }
        if (pull.ago != null) who += (if (who.isEmpty()) "" else " · ") + pull.ago
        val line: TextView = Brand.text(ctx.context, who, Brand.Style.SUBTITLE, Brand.MUTED)
        line.setPadding(Brand.dp(ctx.context, 8f), 0, 0, 0)
        state.addView(line, LinearLayout.LayoutParams(0, -2, 1f))
        page.inset(state, 8)
        liveNotes(ctx, page)

        if (!pull.checkRuns.isEmpty() || pull.checks != CheckStatus.UNKNOWN) {
            val summary =
                if (pull.checks == CheckStatus.PASSING) " · all passed" else if (pull.checks == CheckStatus.FAILING)
                    " · some failing"
                else
                    if (pull.checks == CheckStatus.RUNNING) " · running" else ""
            page.add(Kit.section(ctx.context, "Checks" + summary))
            val checks: Card = page.card()
            for (check in pull.checkRuns) checks.add(checkRow(ctx, check))
            if (pull.checkRuns.isEmpty()) {
                checks.add(
                    Kit.Row(ctx.context).tile(checkIcon(pull.checks), checkColor(pull.checks))
                        .title(
                            if (pull.checks == CheckStatus.NONE) "No checks ran" else "Checks " + summary.replace(
                                " · ",
                                ""
                            )
                        ).build()
                )
            }
        }
        if (pull.files > 0 || pull.additions > 0 || pull.deletions > 0) {
            page.add(Kit.section(ctx.context, "Changes"))
            val changes: Card = page.card()
            if (pull.files > 0) changes.add(
                Kit.keyValue(
                    ctx.context,
                    "Files changed",
                    pull.files.toString(),
                    false
                )
            )
            changes.add(
                Kit.keyValue(
                    ctx.context,
                    "Lines",
                    "+" + pull.additions + " −" + pull.deletions,
                    true
                )
            )
        }
        if (pull.body != null) {
            page.add(Kit.section(ctx.context, "Description"))
            page.card().padded(Visuals.richText(ctx.context, pull.body))
        }
        comments(ctx, page, pull.commentList, false)
        page.add(
            Kit.footer(
                ctx.context,
                "Comment, review and merge on " + provider + ". Moksha shows what " + provider + " has."
            )
        )
        page.bottom(
            Controls.actionBar(
                ctx.context,
                Controls.primary(
                    ctx.context,
                    "Open on " + provider,
                    R.drawable.ns_external,
                    Runnable { openGitHub(ctx, url) })
            )
        )
        return page.root
    }

    /** An issue read from GitHub or GitLab. Comments happen on the provider's website. */
    private fun liveIssue(ctx: Screen, route: Route): View? {
        val provider = providerOfRepo(ctx, route.repo)
        val gitlab = "GitLab" == provider
        val issue: Issue? = ctx.data.issue(route.repo, route.number)
        val url: String? = if (issue != null) issue.url() else if (gitlab)
            "https://gitlab.com/" + route.repo + "/-/issues/" + route.number
        else
            "https://github.com/" + route.repo + "/issues/" + route.number
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "#" + route.number,
                openButton(ctx, url, provider)
            )
        )
        if (issue == null) return liveMissing(ctx, page, "issue", provider, url)
        headline(ctx, page, issue.repo, issue.title)
        val pills: LinearLayout = Kit.horizontal(ctx.context)
        pills.addView(
            if (issue.open)
                Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_issue)
            else
                Status.pill(ctx.context, "Closed", Status.Tone.GRAY)
        )
        for (label in issue.labels) {
            val layout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(ctx.context, 6f))
            pills.addView(labelPill(ctx, label), layout)
        }
        val scroll: HorizontalScrollView = HorizontalScrollView(ctx.context)
        scroll.setHorizontalScrollBarEnabled(false)
        scroll.addView(pills)
        page.inset(scroll, 8)
        val opened =
            (if (issue.author != null) "Opened by " + issue.author else "Opened") + (if (issue.ago != null) " · " + issue.ago else "")
        page.inset(Brand.text(ctx.context, opened, Brand.Style.SUBTITLE, Brand.MUTED), 6)
        liveNotes(ctx, page)
        if (issue.body != null) {
            page.add(Kit.section(ctx.context, "Description"))
            page.card().padded(Visuals.richText(ctx.context, issue.body))
        }
        comments(ctx, page, issue.commentList, false)
        page.add(Kit.footer(ctx.context, "Comment and close issues on " + provider + "."))
        page.bottom(
            Controls.actionBar(
                ctx.context,
                Controls.primary(
                    ctx.context,
                    "Comment on " + provider,
                    R.drawable.ns_external,
                    Runnable { openGitHub(ctx, url) })
            )
        )
        return page.root
    }

    fun issue(ctx: Screen, route: Route): View? {
        ctx.title("Issue")
        if (ctx.data.live()) return liveIssue(ctx, route)
        val issue: Issue? =
            if (ctx.previews.on()) ctx.data.issue(route.repo, route.number) else null
        if (issue == null) return missing(
            ctx,
            "Issues",
            "https://github.com/" + route.repo + "/issues/" + route.number,
            route.number
        )
        val page: Kit.Page = Kit.Page(
            ctx.context,
            Kit.bar(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "#" + issue.number,
                githubButton(ctx, issue.url())
            )
        )
        headline(ctx, page, issue.repo, issue.title)
        val pills: LinearLayout = Kit.horizontal(ctx.context)
        pills.addView(
            if (issue.open)
                Status.iconPill(ctx.context, "Open", Status.Tone.GREEN, R.drawable.ns_issue)
            else
                Status.pill(ctx.context, "Closed", Status.Tone.GRAY)
        )
        for (label in issue.labels) {
            val layout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(ctx.context, 6f))
            pills.addView(labelPill(ctx, label), layout)
        }
        val scroll: HorizontalScrollView = HorizontalScrollView(ctx.context)
        scroll.setHorizontalScrollBarEnabled(false)
        scroll.addView(pills)
        page.inset(scroll, 8)
        page.inset(
            Brand.text(
                ctx.context,
                ("Opened by " + issue.author + (if (issue.fromAssistant) " via Moksha Assistant" else "")
                        + (if (issue.ago != null) " · " + issue.ago else "")),
                Brand.Style.SUBTITLE,
                Brand.MUTED
            ), 6
        )

        if (issue.body != null) {
            page.add(Kit.sectionPreview(ctx.context, "Report"))
            page.card().padded(Visuals.richText(ctx.context, issue.body))
        }
        if (!issue.environment.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Environment"))
            page.card().padded(Visuals.envGrid(ctx.context, issue.environment))
        }
        if (!issue.attachments.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Attachments"))
            val card: Card = page.card()
            for (attachment in issue.attachments) {
                val image = attachment[0].endsWith(".png") || attachment[0].endsWith(".jpg")
                card.add(
                    Kit.Row(ctx.context).tile(
                        if (image) R.drawable.ns_image else R.drawable.ns_file,
                        if (image) Brand.TILE_RUNTIME else Brand.TILE_UPDATES
                    )
                        .title(attachment[0]).subtitle(attachment[1]).build()
                )
            }
        }
        if (issue.linkedPull > 0) {
            page.add(Kit.sectionPreview(ctx.context, "Timeline"))
            val linked: Pull? = ctx.data.pull(issue.repo, issue.linkedPull)
            val row: Kit.Row =
                Kit.Row(ctx.context).tile(R.drawable.ns_pull_request, Brand.DOT_GREEN)
                    .title("Linked PR #" + issue.linkedPull + (if (linked != null) " " + linked.title else ""))
                    .chevron()
                    .click(Runnable {
                        ctx.push(
                            Route.of(Route.Name.PullRequest).repo(issue.repo)
                                .number(issue.linkedPull)
                        )
                    })
            if (linked != null) {
                row.subtitle(linked.author + (if (linked.ago != null) " · " + linked.ago else "") + (if (linked.checks == CheckStatus.FAILING) " · check failing" else ""))
            }
            page.card().add(row.build())
        }
        comments(ctx, page, issue.commentList)

        page.add(Kit.section(ctx.context, "Add a comment"))
        val box: EditText =
            Controls.multiline(ctx.context, "Write a comment", "", 3, Consumer { text: String? -> })
        box.setEnabled(false)
        page.inset(box, 0)
        val right: LinearLayout = Kit.horizontal(ctx.context)
        right.setGravity(Gravity.END)
        right.addView(
            later(
                Controls.smallPrimary(
                    ctx.context,
                    "Comment",
                    Runnable {})
            )
        )
        page.inset(right, 8)
        val agent: Card = page.card()
        agent.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_bot, Brand.TILE_ASSISTANT)
                .title("Assign to coding agent")
                .subtitle("claude-agent opens a pull request for you to review")
                .enabled(false, Copy.AFTER_SIGN_IN).build()
        )
        page.add(Kit.previewFooter(ctx.context))
        page.add(
            Kit.footer(
                ctx.context,
                "Comments and assignments: " + Copy.AFTER_SIGN_IN.lowercase() + "."
            )
        )
        page.add(Kit.space(ctx.context, 24))
        return page.root
    }
}
