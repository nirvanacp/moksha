package computer.nirvana.moksha.settings.screens

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View.OnAttachStateChangeListener
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.widget.EditText
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.widget.HorizontalScrollView
import com.google.android.material.button.MaterialButton
import java.util.EnumMap
import java.util.function.IntConsumer
import computer.nirvana.moksha.git.DeviceFlow.Code
import computer.nirvana.moksha.service.AccessActivity
import computer.nirvana.moksha.git.Accounts.SignInResult
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.SiteData
import computer.nirvana.moksha.SiteGrants
import computer.nirvana.moksha.git.Account
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.DeviceFlow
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
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.RuntimeInfo
import computer.nirvana.moksha.settings.data.Previews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.function.Consumer
import kotlin.math.max

/**
 * The Settings tab: Runtime, Sites &amp; permissions, Home screen &amp; drawer,
 * Developer options and About, plus Git sign-in (Account, SignIn, DeviceCode). Real accounts come
 * from [Accounts]: a personal access token, or a code when the build has an OAuth client ID.
 * With no real account and previews on, the sample account from `DemoData` still shows; its
 * "signed in" is only the pref `settings:previewSignedIn`.
 */
object YouScreens {
    const val RUNTIME_REPO: String = "https://github.com/nirvanacp/moksha"
    private const val GECKO = "gecko"

    /** Taps on About › Build that unlock Developer options in a release build. */
    private const val UNLOCK_TAPS = 7

    // -----------------------------------------------------------------------------------------
    // Settings (tab root)
    fun home(ctx: Screen, route: Route?): View? {
        ctx.title("Settings")
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.largeTitle(
                ctx.context, "Settings",
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_search,
                    "Search",
                    0,
                    Runnable { ctx.push(Route.Name.Search) })
            )
        )
        val info: RuntimeInfo = ctx.data.runtimeInfo()

        page.add(Kit.intro(ctx.context, "No account needed. Your settings stay on this phone."))

        page.add(Kit.section(ctx.context, "General"))
        page.card().add(
            Kit.nav(
                ctx.context, R.drawable.ns_contrast, Brand.TILE_ABOUT, "Appearance",
                Brand.theme().label, Runnable { ctx.push(Route.Name.Appearance) })
        )

        page.add(Kit.section(ctx.context, "System"))
        val system: Card = page.card()
        system.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_cpu,
                Brand.TILE_RUNTIME,
                "Runtime",
                if (info.versionName == null) "Moksha" else "Moksha " + info.versionName,
                Runnable { ctx.push(Route.Name.Runtime) })
        )
        system.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_shield,
                Brand.TILE_SITES,
                "Sites & permissions",
                Copy.count(ctx.data.sites().size, "site", "sites"),
                Runnable { ctx.push(Route.Name.Permissions) })
        )
        system.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_home_screen,
                Brand.TILE_APPLETS,
                "Home screen & drawer",
                null,
                Runnable { ctx.push(Route.Name.HomeDrawer) })
        )
        var notifying = 0
        for (applet in ctx.data.applets()) if (applet.notificationsDeclared && ctx.actions.notificationsOn(
                applet.id
            )
        ) notifying++
        system.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_bell,
                Brand.TILE_NOTIFICATIONS,
                "Notifications",
                if (notifying == 0) "Off" else notifying.toString() + " on",
                Runnable { ctx.push(Route.of(Route.Name.Permissions).filter("notifications")) })
        )

        page.add(Kit.section(ctx.context, "Projects"))
        page.card().add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_branch,
                Brand.TILE_PROJECTS,
                "Git accounts",
                accountsValue(ctx),
                Runnable { ctx.push(if (ctx.data.signedIn()) Route.Name.Account else Route.Name.SignIn) })
        )

        if (ctx.previews.developerOptions()) {
            page.add(Kit.section(ctx.context, "Developer"))
            val developer: Card = page.card()
            val options: Kit.Row =
                Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER)
                    .title("Developer options").chevron()
                    .click(Runnable { ctx.push(Route.Name.DeveloperOptions) })
            if (ctx.previews.on()) options.pill("Previews on", Status.Tone.PURPLE)
            developer.add(options.build())
            developer.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_refresh, Brand.TILE_SERVELETS)
                    .title("Welcome screen")
                    .subtitle("See the introduction again").chevron().click(Runnable {
                        ctx.previews.setWelcomed(false)
                        ctx.push(Route.Name.Welcome)
                    }).build()
            )
        }

        page.add(Kit.section(ctx.context, "About"))
        val about: Card = page.card()
        about.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_info,
                Brand.TILE_ABOUT,
                "About Moksha",
                null,
                Runnable { ctx.push(Route.Name.About) })
        )
        about.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_chat,
                Brand.TILE_ASSISTANT,
                "Send feedback",
                null,
                Runnable { sendFeedback(ctx) })
        )

        // One centred block: the version over the package name, not two blocks with a gap between them.
        page.add(
            Kit.footerMeta(
                ctx.context,
                SpannableStringBuilder(if (info.versionName == null) "Moksha" else "Moksha " + info.versionName)
                    .append("\n").append(Kit.mono(ctx.context, info.packageName))
            )
        )
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // Appearance
    fun appearance(ctx: Screen, route: Route?): View? {
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Appearance"))
        ctx.title("Appearance")
        page.add(Kit.section(ctx.context, "Theme"))
        val grid: LinearLayout = Kit.vertical(ctx.context)
        val themes = Brand.Theme.entries
        var i = 0
        while (i < themes.size) {
            val line: LinearLayout = Kit.horizontal(ctx.context)
            line.setBaselineAligned(false)
            line.setGravity(Gravity.TOP)
            for (j in i..<i + 2) {
                val cell: LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                if (j == i) cell.setMarginEnd(Brand.dp(ctx.context, 6f))
                else cell.setMarginStart(Brand.dp(ctx.context, 6f))
                line.addView(
                    if (j < themes.size) themeCard(ctx, themes[j]) else View(ctx.context),
                    cell
                )
            }
            grid.addView(line, Kit.margins(ctx.context, 0, if (i == 0) 0 else 12, 0))
            i += 2
        }
        page.inset(grid, 0)
        page.column.addView(Kit.space(ctx.context, 8))
        page.add(
            Kit.footer(
                ctx.context,
                "The theme changes Moksha's own screens. Applets keep their own colours."
            )
        )
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** One theme to pick: a small preview of a page in its colours, its name and a short line. */
    private fun themeCard(ctx: Screen, theme: Brand.Theme): View {
        val c: Context = ctx.context
        val selected = Brand.theme() == theme
        val p: IntArray = Brand.swatch(theme)
        val page = p[0]
        val card = p[1]
        val ink = p[2]
        val muted = p[3]
        val line = p[4]
        val accent = p[5]
        val onAccent = p[6]
        val field = p[7]

        val item: LinearLayout = Kit.vertical(c)
        // The preview: a page with a title bar, a card of two rows and an accent button.
        val preview: LinearLayout = Kit.vertical(c)
        val frame: GradientDrawable = Brand.rounded(c, page, 14f)
        frame.setStroke(
            Brand.dp(c, (if (selected) 2 else 1).toFloat()),
            if (selected) Brand.ACCENT else Brand.LINE
        )
        preview.setBackground(frame)
        val pad: Int = Brand.dp(c, 12f)
        preview.setPadding(pad, pad, pad, pad)
        preview.addView(bar(c, ink, 46, 7))
        val mini: LinearLayout = Kit.vertical(c)
        val miniShape: GradientDrawable = Brand.rounded(c, card, 8f)
        if (card == page || Color.luminance(card) < 0.02f) miniShape.setStroke(
            max(
                1,
                Brand.dp(c, 0.75f)
            ), line
        )
        mini.setBackground(miniShape)
        val miniPad: Int = Brand.dp(c, 8f)
        mini.setPadding(miniPad, miniPad, miniPad, miniPad)
        for (r in 0..1) {
            val rowLine: LinearLayout = Kit.horizontal(c)
            rowLine.setGravity(Gravity.CENTER_VERTICAL)
            val dot: View = View(c)
            dot.setBackground(Brand.rounded(c, Brand.blend(accent, card, 0.22f), 4f))
            rowLine.addView(dot, LinearLayout.LayoutParams(Brand.dp(c, 14f), Brand.dp(c, 14f)))
            val lines: LinearLayout = Kit.vertical(c)
            lines.setPadding(Brand.dp(c, 6f), 0, 0, 0)
            lines.addView(bar(c, ink, 40, 4))
            val second: View = bar(c, muted, 26, 3)
            (second.getLayoutParams() as LinearLayout.LayoutParams).topMargin = Brand.dp(c, 3f)
            lines.addView(second)
            rowLine.addView(lines)
            mini.addView(rowLine, Kit.margins(c, 0, if (r == 0) 0 else 7, 0))
        }
        preview.addView(mini, Kit.margins(c, 0, 10, 0))
        val buttons: LinearLayout = Kit.horizontal(c)
        val primary: View = View(c)
        primary.setBackground(Brand.rounded(c, accent, 5f))
        buttons.addView(primary, LinearLayout.LayoutParams(0, Brand.dp(c, 12f), 1f))
        val secondary: View = View(c)
        secondary.setBackground(Brand.rounded(c, field, 5f))
        val secondaryLayout: LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(0, Brand.dp(c, 12f), 1f)
        secondaryLayout.setMarginStart(Brand.dp(c, 6f))
        buttons.addView(secondary, secondaryLayout)
        preview.addView(buttons, Kit.margins(c, 0, 10, 0))
        item.addView(preview, LinearLayout.LayoutParams(-1, -2))

        val label: LinearLayout = Kit.horizontal(c)
        label.setGravity(Gravity.CENTER_VERTICAL)
        label.setMinimumHeight(Brand.dp(c, 30f))
        label.setPadding(Brand.dp(c, 2f), Brand.dp(c, 8f), Brand.dp(c, 2f), 0)
        val name: TextView = Brand.text(c, theme.label, Brand.Style.ROW_TITLE, Brand.INK)
        label.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) label.addView(
            Brand.icon(c, R.drawable.ns_check_circle, Brand.ACCENT),
            LinearLayout.LayoutParams(Brand.dp(c, 20f), Brand.dp(c, 20f))
        )
        item.addView(label)
        val description: TextView =
            Brand.text(c, theme.description, Brand.Style.SUBTITLE, Brand.MUTED)
        description.setPadding(Brand.dp(c, 2f), Brand.dp(c, 2f), Brand.dp(c, 2f), 0)
        item.addView(description)

        item.setBackground(Brand.pressable(c, Brand.rounded(c, Color.TRANSPARENT, 14f), 14f))
        item.setContentDescription(theme.label + " theme. " + theme.description)
        Controls.stateDescription(item, if (selected) "Selected" else "Not selected")
        item.setOnClickListener(View.OnClickListener { v: View? ->
            if (Brand.theme() == theme) return@OnClickListener
            Brand.setTheme(c, theme)
            ctx.actions.themeChanged()
        })
        return item
    }

    /** A rounded bar standing for a line of text in a theme preview. */
    private fun bar(c: Context, color: Int, widthDp: Int, heightDp: Int): View {
        val bar: View = View(c)
        bar.setBackground(Brand.rounded(c, color, heightDp / 2f))
        bar.setLayoutParams(
            LinearLayout.LayoutParams(
                Brand.dp(c, widthDp.toFloat()),
                Brand.dp(c, heightDp.toFloat())
            )
        )
        return bar
    }

    /** Feedback about Moksha itself: an Assistant request for the runtime's repository. */
    private fun sendFeedback(ctx: Screen) {
        ctx.open(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantFeature))
    }

    /** The Git accounts row's value: who is signed in, what needs fixing, or the preview state. */
    private fun accountsValue(ctx: Screen): String {
        val live: MutableList<Account> = Accounts.accounts()
        if (!live.isEmpty()) {
            for (each in live) if (each.needsSignIn()) return "Sign in again"
            return if (live.size == 1) "Signed in as " + live.get(0)
                .handle() else live.size.toString() + " accounts"
        }
        return if (ctx.data.signedIn()) "Connected · Preview" else "Not signed in"
    }

    // -----------------------------------------------------------------------------------------
    // Account
    /**
     * Git accounts: the real accounts when any are saved, else the sample account when previews
     * are on, else a sign-in prompt.
    */
    fun account(ctx: Screen, route: Route?): View? {
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "Git accounts"))
        ctx.title("Git accounts")
        val live: MutableList<Account> = Accounts.accounts()
        if (!live.isEmpty()) return liveAccount(ctx, page, live)
        if (!ctx.previews.on()) {
            page.inset(
                Kit.empty(
                    ctx.context,
                    R.drawable.ns_person,
                    "Not signed in",
                    "Sign in to GitHub or GitLab to see your repositories, pull requests and issues in Projects.",
                    "Sign in",
                    Runnable { ctx.push(Route.Name.SignIn) }), 24
            )
            return page.root
        }
        val accounts: MutableList<Models.Account> = ctx.data.accounts()
        if (!ctx.data.signedIn() || accounts.isEmpty()) {
            page.inset(
                Kit.empty(
                    ctx.context, R.drawable.ns_person, "Not signed in",
                    "Try a sample account to explore issues and pull requests.", "Sign in",
                    Runnable { ctx.push(Route.Name.SignIn) }), 24
            )
            return page.root
        }
        val primary: Models.Account = accounts.get(0)
        page.add(
            Kit.hero(
                ctx.context,
                Kit.avatar(ctx.context, primary.initials, 72, null, null),
                72,
                primary.name,
                primary.handle + " · signed in to Projects",
                Status.preview(ctx.context)
            )
        )

        page.add(Kit.sectionPreview(ctx.context, "Connected accounts"))
        val connected: Card = page.card()
        for (each in accounts) {
            val gitlab = "GitLab" == each.provider
            val row: Kit.Row = Kit.Row(ctx.context).tile(
                if (gitlab) R.drawable.ns_merge else R.drawable.ns_branch,
                if (gitlab) Brand.TILE_LOGS else Brand.TILE_PROJECTS
            )
                .title(each.provider + " " + each.handle)
                .subtitle(each.host + " · scopes " + each.scopes)
            if (each.primary) row.pill("Primary", Status.Tone.BLUE)
            else row.accessory(disabledSmall(ctx, "Make primary"))
            connected.add(row.build())
        }
        connected.add(
            Kit.addRow(
                ctx.context,
                "Add another account",
                Runnable { ctx.push(Route.Name.SignIn) })
        )

        page.add(Kit.sectionPreview(ctx.context, "Projects preferences"))
        val prefs: Card = page.card()
        prefs.add(
            Kit.Row(ctx.context).title("Default provider for new issues").value("GitHub")
                .enabled(false, Copy.AFTER_SIGN_IN).build()
        )
        prefs.add(
            Kit.Row(ctx.context).title("Default repository for Assistant reports")
                .value("Applet's own")
                .enabled(false, Copy.AFTER_SIGN_IN).build()
        )
        prefs.add(
            Kit.Row(ctx.context).title("Coding agent").value("Claude · per repository")
                .enabled(false, Copy.AFTER_SIGN_IN).build()
        )

        page.add(Kit.sectionPreview(ctx.context, "Notifications"))
        val notify: Card = page.card()
        notify.add(
            Controls.switchRow(
                ctx.context, R.drawable.ns_eye, Brand.DOT_AMBER, "Review requests",
                "When someone asks you to review a pull request", true, Copy.AFTER_SIGN_IN, null
            )
        )
        notify.add(
            Controls.switchRow(
                ctx.context, R.drawable.ns_x_circle, Brand.DANGER, "Failing checks",
                "A check fails on your pull requests", true, Copy.AFTER_SIGN_IN, null
            )
        )
        notify.add(
            Controls.switchRow(
                ctx.context,
                R.drawable.ns_tag,
                Brand.TILE_ASSISTANT,
                "New releases of installed applets",
                "For prereleases, see Developer options",
                false,
                Copy.AFTER_SIGN_IN,
                null
            )
        )

        page.inset(
            Status.note(
                ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Privacy.",
                "Projects uses sample accounts. It cannot access your website sign-ins."
            ), 16
        )

        page.add(Kit.section(ctx.context, "Sign out"))
        val out: Card = page.card()
        out.add(
            Kit.action(
                ctx.context,
                "Sign out of " + primary.provider,
                true,
                null,
                Runnable { signOutPreview(ctx, primary.provider) })
        )
        out.add(
            Kit.action(
                ctx.context,
                "Sign out of Projects",
                true,
                null,
                Runnable { signOutPreview(ctx, null) })
        )
        page.add(
            Kit.footer(
                ctx.context,
                "This only signs out the sample account. You keep your applets and data."
            )
        )
        page.add(Kit.previewFooter(ctx.context))
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** The real accounts: who is signed in, what to fix, and sign-out. */
    private fun liveAccount(ctx: Screen, page: Kit.Page, live: MutableList<Account>): View? {
        val primary = live.get(0)
        val name =
            if (primary.name == null || primary.name.isEmpty()) primary.login else primary.name
        page.add(
            Kit.hero(
                ctx.context,
                Kit.avatar(ctx.context, ctx.data.accounts().get(0).initials, 72, null, null),
                72,
                name,
                primary.handle() + " · " + primary.provider.label,
                null
            )
        )

        for (each in live) {
            val provider = each.provider.label
            if (each.needsSignIn()) {
                page.inset(
                    Status.note(
                        ctx.context, Status.Note.ERROR, "Sign in again.",
                        provider + " no longer accepts your token. It expired or was revoked."
                    ), 12
                )
                page.inset(
                    Controls.primary(
                        ctx.context, "Sign in to " + provider, R.drawable.ns_branch,
                        Runnable { ctx.push(Route.of(Route.Name.SignIn).filter(provider)) }), 8
                )
            } else if (each.expiresSoon()) {
                page.inset(
                    Status.note(
                        ctx.context, Status.Note.WARN, "Token expires soon.",
                        ("Your " + provider + " token expires " + expiry(each.expiresAt)
                                + ". Make a new one and sign in again to keep Projects working.")
                    ), 12
                )
            }
        }

        page.add(Kit.section(ctx.context, "Connected accounts"))
        val connected: Card = page.card()
        for (each in live) {
            val gitlab = each.provider == GitProvider.GITLAB
            val detail =
                each.kindLabel() + (if (each.scopes.isEmpty()) "" else " · " + java.lang.String.join(
                    ", ",
                    each.scopes
                ))
            val row: Kit.Row = Kit.Row(ctx.context).tile(
                if (gitlab) R.drawable.ns_merge else R.drawable.ns_branch,
                if (gitlab) Brand.TILE_LOGS else Brand.TILE_PROJECTS
            )
                .title(each.provider.label + " " + each.handle()).subtitle(detail)
            if (each.needsSignIn()) row.pill("Sign in again", Status.Tone.RED)
            else if (each.expiresSoon()) row.pill("Expires soon", Status.Tone.AMBER)
            connected.add(row.build())
        }
        for (provider in GitProvider.entries) {
            if (Accounts.has(provider)) continue
            connected.add(
                Kit.addRow(
                    ctx.context, "Add " + provider.label + " account",
                    Runnable { ctx.push(Route.of(Route.Name.SignIn).filter(provider.label)) })
            )
        }

        page.inset(
            Status.note(
                ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Privacy.",
                "Your tokens stay on this phone, encrypted, and are sent only to the provider they belong to."
            ), 16
        )

        page.add(Kit.section(ctx.context, "Sign out"))
        val out: Card = page.card()
        for (each in live) {
            out.add(
                Kit.action(
                    ctx.context,
                    "Sign out of " + each.provider.label,
                    true,
                    null,
                    Runnable { signOut(ctx, each) })
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Signing out forgets the token on this phone. You keep your applets and data."
            )
        )
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** "on 3 Jan" or "today"; "has expired" when it is past. */
    private fun expiry(at: Long): String {
        val left = at - System.currentTimeMillis()
        if (left <= 0) return "now"
        if (left < 24L * 3600000) return "today"
        return "on " + SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(at))
    }

    /** Forgets one account on this phone, then offers to revoke it on the provider too. */
    private fun signOut(ctx: Screen, account: Account) {
        val provider = account.provider.label
        Sheets.confirm(
            ctx.context,
            "Sign out of " + provider + "?",
            "Moksha forgets your " + provider + " token. You keep your applets and their data.",
            "Sign out",
            true,
            Runnable {
                Accounts.signOut(account.provider)
                ctx.nav.restore(Nav.Tab.YOU)
                ctx.nav.restore(Nav.Tab.PROJECTS)
                ctx.refresh()
                val content: LinearLayout = Kit.vertical(ctx.context)
                val pad: Int = Brand.dp(ctx.context, 16f)
                content.setPadding(pad, 0, pad, pad)
                val text = if (account.source == Account.Source.DEVICE)
                    "Moksha only forgot it on this phone. To end its access, revoke Moksha under Applications on " + provider + "."
                else
                    "Moksha only forgot it on this phone. The token still works until you delete it on " + provider + "."
                content.addView(
                    Status.note(
                        ctx.context,
                        Status.Note.INFO,
                        R.drawable.ns_lock,
                        "Signed out.",
                        text
                    )
                )
                lateinit var sheet: BottomSheetDialog
                content.addView(
                    Controls.block(
                        ctx.context,
                        Controls.primary(
                            ctx.context,
                            "Revoke on " + provider,
                            R.drawable.ns_external,
                            Runnable {
                                sheet.dismiss()
                                ProjectScreens.openGitHub(ctx, account.revokeUrl())
                            }),
                        16
                    )
                )
                content.addView(
                    Controls.block(
                        ctx.context,
                        Controls.secondary(ctx.context, "Not now", Runnable { sheet.dismiss() }),
                        8
                    )
                )
                sheet = Sheets.show(ctx.context, "Revoke it on " + provider + " too", content)
            })
    }

    /** Ends the preview account: only the pref changes. */
    private fun signOutPreview(ctx: Screen, provider: String?) {
        Sheets.confirm(
            ctx.context,
            if (provider == null) "Sign out of Projects?" else "Sign out of " + provider + "?",
            "You keep your applets and their data.",
            "Sign out",
            true,
            Runnable {
                ctx.previews.setPreviewSignedIn(false)
                ctx.nav.restore(Nav.Tab.YOU)
                ctx.refresh()
            })
    }

    private fun disabledSmall(ctx: Screen, label: String?): View {
        val button: View = Controls.small(ctx.context, label, Runnable {})
        button.setEnabled(false)
        button.setContentDescription(label + ", " + Copy.AFTER_SIGN_IN)
        return button
    }

    // -----------------------------------------------------------------------------------------
    // SignIn and DeviceCode
    /** GitHub fills these in from the query; the repositories still need choosing on the page. */
    private val FINE_GRAINED_URL = ("https://github.com/settings/personal-access-tokens/new"
            + "?name=Moksha&description=Moksha%20on%20this%20phone"
            + "&contents=read&issues=read&pull_requests=read&statuses=read&metadata=read")

    /**
     * Sign in with a personal access token: make one on the provider, paste it, and Moksha checks
     * it with the provider before saving it encrypted. With a client ID in the build, "Sign in with
     * a code" comes first. The route's filter picks the provider; without one the page asks.
    */
    fun signIn(ctx: Screen, route: Route): View? {
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.flowBar(ctx.context, "Cancel", ctx::back, null, null))
        ctx.title("Sign in")
        val body: LinearLayout = Kit.vertical(ctx.context)
        val first: GitProvider =
            if (route.filter == null) GitProvider.GITHUB else GitProvider.of(route.filter)
        if (route.filter == null) {
            page.inset(
                Controls.segmented(
                    ctx.context,
                    arrayOf<String>("GitHub", "GitLab"),
                    0,
                    IntConsumer { index: Int ->
                        body.removeAllViews()
                        tokenSignIn(ctx, body, GitProvider.entries[index])
                    }), 8
            )
        }
        page.add(body)
        tokenSignIn(ctx, body, first)

        if (ctx.previews.on() && !ctx.data.live()) {
            page.add(Kit.sectionPreview(ctx.context, "Preview"))
            page.card().add(
                Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN)
                    .title("Try sample account")
                    .subtitle("Use sample repositories and issues on this phone").chevron()
                    .click(Runnable {
                        ctx.previews.setPreviewSignedIn(true)
                        ctx.nav.restore(Nav.Tab.YOU)
                        ctx.refresh()
                    }).build()
            )
        }
        page.inset(Controls.text(ctx.context, "Not now", ctx::back), 12)
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** The token steps for one provider, into `body`. */
    private fun tokenSignIn(ctx: Screen, body: LinearLayout, provider: GitProvider) {
        val head: LinearLayout = Kit.vertical(ctx.context)
        head.setPadding(
            Brand.dp(ctx.context, 20f),
            Brand.dp(ctx.context, 12f),
            Brand.dp(ctx.context, 20f),
            0
        )
        head.addView(
            Brand.heading(
                ctx.context,
                "Sign in to " + provider.label,
                Brand.Style.HEADLINE
            )
        )
        val intro: TextView = Brand.text(
            ctx.context,
            "A token is a password just for Moksha. You can delete it on " + provider.label + " any time.",
            Brand.Style.BODY,
            Brand.MUTED
        )
        intro.setPadding(0, Brand.dp(ctx.context, 8f), 0, 0)
        head.addView(intro)
        body.addView(head)

        if (DeviceFlow.available(provider)) {
            body.addView(
                Controls.primary(
                    ctx.context, "Sign in with a code", R.drawable.ns_key,
                    Runnable { ctx.push(Route.of(Route.Name.DeviceCode).filter(provider.label)) }),
                Kit.margins(ctx.context, Brand.CARD_MARGIN, 16, 0)
            )
            body.addView(Kit.section(ctx.context, "Or use a token"))
        } else {
            body.addView(Kit.space(ctx.context, 16))
        }

        val steps: LinearLayout = Kit.vertical(ctx.context)
        val linkButtons: LinearLayout = Kit.horizontal(ctx.context)
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Copy link",
                Runnable {
                    Kit.copy(
                        ctx.context,
                        provider.label + " token page",
                        provider.newTokenUrl
                    )
                })
        )
        val openLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
        openLayout.setMarginStart(Brand.dp(ctx.context, 8f))
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Open",
                Runnable { ProjectScreens.openGitHub(ctx, provider.newTokenUrl) }), openLayout
        )
        val scopes: String = TextUtils.join(", ", provider.scopes)
        val create =
            "Moksha fills in the name and the " + scopes + " scopes. Scroll down, choose Generate token, then copy it."
        val createActions: LinearLayout = Kit.vertical(ctx.context)
        createActions.addView(linkButtons)
        if (provider == GitProvider.GITHUB) {
            val fine: TextView = Brand.text(
                ctx.context,
                "Prefer a fine-grained token? Moksha fills in read access to Contents, Pull requests, "
                        + "Issues and Commit statuses. Under Repository access, choose All repositories or the ones you want.",
                Brand.Style.FOOTER,
                Brand.MUTED
            )
            fine.setPadding(0, Brand.dp(ctx.context, 10f), 0, 0)
            createActions.addView(fine)
            val fineLink: View? = Controls.text(
                ctx.context,
                "Make a fine-grained token",
                Runnable { ProjectScreens.openGitHub(ctx, FINE_GRAINED_URL) })
            createActions.addView(fineLink, LinearLayout.LayoutParams(-2, -2))
        }
        steps.addView(step(ctx, 1, "Create a token", create, createActions))
        steps.addView(stepLine(ctx))

        val pasteActions: LinearLayout = Kit.vertical(ctx.context)
        val value = arrayOf<String?>("")
        val field: TextInputLayout = Controls.field(
            ctx.context, provider.label + " token", "", null,
            Consumer { text: String? -> value[0] = text })
        val input = requireNotNull(field.editText)
        input.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO)
        input.setTypeface(Brand.manrope(ctx.context, 400))
        hideFromAccessibility(input, provider.label + " token")
        field.setEndIconMode(TextInputLayout.END_ICON_CUSTOM)
        field.setEndIconDrawable(R.drawable.ns_clipboard)
        field.setEndIconTintList(ColorStateList.valueOf(Brand.ACCENT))
        field.setEndIconContentDescription("Paste token from clipboard")
        field.setErrorIconDrawable(null)
        field.setEndIconOnClickListener(View.OnClickListener { v: View? ->
            val pasted = clipboardText(ctx)
            if (pasted == null) {
                Toast.makeText(
                    ctx.context,
                    "Nothing to paste. Copy the token on " + provider.label + " first.",
                    Toast.LENGTH_SHORT
                ).show()
                return@OnClickListener
            }
            field.setError(null)
            input.setText(pasted)
            input.setSelection(input.length())
        })
        // Coming back from the browser with a token copied fills the field. It never signs in by itself.
        val fromClipboard = Runnable {
            if (input.length() > 0) return@Runnable
            val copied = clipboardText(ctx)
            if (copied == null || !provider.looksLikeToken(copied)) return@Runnable
            input.setText(copied)
            input.setSelection(input.length())
            field.setHelperText("Token pasted from clipboard")
        }
        val focus: OnWindowFocusChangeListener =
            OnWindowFocusChangeListener { hasFocus: Boolean -> if (hasFocus) fromClipboard.run() }
        field.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                // The token is on screen: keep it out of screenshots and the recent-apps preview.
                ctx.activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                view.getViewTreeObserver().addOnWindowFocusChangeListener(focus)
                if (view.hasWindowFocus()) view.post(fromClipboard)
            }

            override fun onViewDetachedFromWindow(view: View) {
                ctx.activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                view.getViewTreeObserver().removeOnWindowFocusChangeListener(focus)
            }
        })
        pasteActions.addView(field, LinearLayout.LayoutParams(-1, -2))
        val submit: MaterialButton = Controls.primary(ctx.context, "Sign in", null)
        submit.setOnClickListener(View.OnClickListener { v: View? ->
            val token = if (value[0] == null) "" else value[0].orEmpty().replace("\\s+".toRegex(), "")
            if (token.isEmpty()) {
                field.setError("Paste your token first.")
                return@OnClickListener
            }
            field.setError(null)
            submit.setEnabled(false)
            submit.setText("Checking with " + provider.label + "…")
            Accounts.signIn(provider, token, Consumer { result: SignInResult ->
                submit.setEnabled(true)
                submit.setText("Sign in")
                if (!result.ok()) {
                    field.setError(result.error)
                    return@Consumer
                }
                input.setText("")
                clearClipboard(ctx, token)
                signedIn(ctx, result)
            })
        })
        val submitLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2)
        submitLayout.topMargin = Brand.dp(ctx.context, 10f)
        pasteActions.addView(submit, submitLayout)
        steps.addView(step(ctx, 2, "Paste it here", null, pasteActions))

        val card: Card = Card(ctx.context)
        card.padded(steps)
        body.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
        body.addView(
            Status.note(
                ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Private.",
                "Your token stays on this phone, encrypted, and is sent only to " + provider.label + "."
            ), Kit.margins(ctx.context, Brand.CARD_MARGIN, 12, 0)
        )
    }

    /** The clipboard's text without whitespace, or null when it holds none. */
    private fun clipboardText(ctx: Screen): String? {
        val manager: ClipboardManager? = ctx.context.getSystemService(ClipboardManager::class.java)
        val clip: ClipData? = if (manager == null) null else manager.getPrimaryClip()
        val item: ClipData.Item? =
            if (clip == null || clip.getItemCount() == 0) null else clip.getItemAt(0)
        val text: CharSequence? = if (item == null) null else item.getText()
        val result = if (text == null) "" else text.toString().replace("\\s+".toRegex(), "")
        return if (result.isEmpty()) null else result
    }

    /** Clears the clipboard when it still holds the token just saved. */
    private fun clearClipboard(ctx: Screen, token: String) {
        if (token != clipboardText(ctx)) return
        val manager: ClipboardManager? = ctx.context.getSystemService(ClipboardManager::class.java)
        if (manager == null) return
        if (Build.VERSION.SDK_INT >= 28) manager.clearPrimaryClip()
        else manager.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    /** A sign-in finished: show Projects, then say who is signed in and anything to fix. */
    private fun signedIn(ctx: Screen, result: SignInResult) {
        ctx.nav.restore(Nav.Tab.YOU)
        ctx.nav.restore(Nav.Tab.PROJECTS)
        ctx.refresh()
        val account = result.account ?: return
        val provider = account.provider.label
        val title = "Signed in to " + provider + " as " + account.handle()
        if (result.warning == null && result.notice == null) {
            Toast.makeText(ctx.context, title, Toast.LENGTH_SHORT).show()
            return
        }
        val content: LinearLayout = Kit.vertical(ctx.context)
        val pad: Int = Brand.dp(ctx.context, 16f)
        content.setPadding(pad, 0, pad, pad)
        if (result.warning != null) content.addView(
            Status.note(
                ctx.context,
                Status.Note.WARN,
                "Check the token.",
                result.warning
            )
        )
        if (result.notice != null) {
            val layout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2)
            layout.topMargin =
                Brand.dp(ctx.context, (if (result.warning == null) 0 else 10).toFloat())
            content.addView(
                Status.note(
                    ctx.context,
                    Status.Note.INFO,
                    R.drawable.ns_lock,
                    "Good to know.",
                    result.notice
                ), layout
            )
        }
        lateinit var sheet: BottomSheetDialog
        content.addView(
            Controls.block(
                ctx.context,
                Controls.primary(ctx.context, "Done", Runnable { sheet.dismiss() }),
                16
            )
        )
        sheet = Sheets.show(ctx.context, title, content)
    }

    fun deviceCode(ctx: Screen, route: Route): View? {
        val git: GitProvider = GitProvider.of(route.filter)
        if (DeviceFlow.available(git)) return liveDeviceCode(ctx, git)
        val gitlab = "GitLab" == route.filter
        val provider = if (gitlab) "GitLab" else "GitHub"
        val url =
            if (gitlab) "https://gitlab.com/oauth/device" else "https://github.com/login/device"
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, provider))
        ctx.title(provider)
        if (!ctx.previews.on()) {
            page.inset(
                Kit.empty(
                    ctx.context,
                    R.drawable.ns_key,
                    "Use a token instead",
                    "This build of Moksha can't sign in to " + provider + " with a code.",
                    "Sign in with a token",
                    Runnable {
                        ctx.back()
                        ctx.push(Route.of(Route.Name.SignIn).filter(provider))
                    }), 24
            )
            return page.root
        }
        page.add(
            Kit.hero(
                ctx.context,
                Visuals.sectionTile(
                    ctx.context, if (gitlab) R.drawable.ns_merge else R.drawable.ns_code,
                    if (gitlab) Brand.TILE_LOGS else Brand.TILE_PROJECTS, 56
                ),
                56,
                "Sign in with " + provider,
                "Approve Moksha on " + provider + "'s website with a one-time code. You never type your password into Moksha.",
                null
            )
        )
        page.inset(
            Status.note(
                ctx.context, Status.Note.WARN, "Preview only.",
                "This sample code doesn't work on " + provider + "."
            ), 4
        )
        page.column.addView(Kit.space(ctx.context, 12))

        val code: String = ctx.data.deviceCode()
        val shortUrl = url.replace("https://", "")
        val steps: LinearLayout = Kit.vertical(ctx.context)

        val codeActions: LinearLayout = Kit.vertical(ctx.context)
        codeActions.addView(
            Visuals.deviceCode(ctx.context, code),
            LinearLayout.LayoutParams(-1, -2)
        )
        val codeButtons: LinearLayout = Kit.horizontal(ctx.context)
        codeButtons.setPadding(0, Brand.dp(ctx.context, 6f), 0, 0)
        codeButtons.addView(
            Controls.small(
                ctx.context,
                "Copy code",
                Runnable { Kit.copy(ctx.context, provider + " code", code) })
        )
        codeActions.addView(codeButtons)
        steps.addView(step(ctx, 1, "Copy this code", null, codeActions))

        steps.addView(stepLine(ctx))
        val linkButtons: LinearLayout = Kit.horizontal(ctx.context)
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Copy link",
                Runnable { Kit.copy(ctx.context, provider + " sign-in link", url) })
        )
        val openLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
        openLayout.setMarginStart(Brand.dp(ctx.context, 8f))
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Open",
                Runnable { ProjectScreens.openGitHub(ctx, url) }), openLayout
        )
        steps.addView(
            step(
                ctx,
                2,
                "Open the " + provider + " sign-in page",
                Kit.mono(ctx.context, shortUrl),
                linkButtons
            )
        )

        steps.addView(stepLine(ctx))
        steps.addView(
            step(
                ctx,
                3,
                "Paste the code and authorize Moksha",
                "Moksha notices the approval and finishes signing in. Come back here when you're done.",
                null
            )
        )
        page.card().padded(steps)

        val expires = System.currentTimeMillis() + 15 * 60000L
        val waiting: LinearLayout = Kit.spinnerLine(ctx.context, countdown(provider, expires))
        page.add(waiting)
        val status: TextView = waiting.getChildAt(1) as TextView
        val handler: Handler = Handler(Looper.getMainLooper())
        val tick: Runnable = object : Runnable {
            override fun run() {
                val text = countdown(provider, expires)
                status.setText(text)
                waiting.setContentDescription(text)
                if (status.isAttachedToWindow() && System.currentTimeMillis() < expires) handler.postDelayed(
                    this,
                    1000
                )
            }
        }
        status.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                handler.removeCallbacks(tick)
                handler.post(tick)
            }

            override fun onViewDetachedFromWindow(view: View) {
                handler.removeCallbacks(tick)
            }
        })

        page.add(Kit.sectionPreview(ctx.context, "Preview"))
        page.card().add(
            Kit.Row(ctx.context).tile(R.drawable.ns_check_circle, Brand.DOT_GREEN)
                .title("Try sample account")
                .subtitle("Use sample repositories and issues on this phone").chevron()
                .click(Runnable {
                    ctx.previews.setPreviewSignedIn(true)
                    ctx.nav.restore(Nav.Tab.YOU)
                    ctx.refresh()
                }).build()
        )
        page.column.addView(Kit.space(ctx.context, 16))
        page.bottom(
            Controls.actionBar(
                ctx.context,
                Controls.primary(
                    ctx.context,
                    "Copy code and open " + provider,
                    R.drawable.ns_external,
                    Runnable {
                        Kit.copy(ctx.context, provider + " code", code)
                        ProjectScreens.openGitHub(ctx, url)
                    })
            )
        )
        return page.root
    }

    /**
     * Sign in with a code (OAuth device flow): Moksha asks the provider for a code, the user
     * approves it on the provider's website, and the page finishes by itself. The sign-in starts
     * when the page shows and stops when it goes away.
    */
    private fun liveDeviceCode(ctx: Screen, git: GitProvider): View? {
        val provider: String = git.label
        val gitlab = git == GitProvider.GITLAB
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, provider))
        ctx.title(provider)
        page.add(
            Kit.hero(
                ctx.context,
                Visuals.sectionTile(
                    ctx.context, if (gitlab) R.drawable.ns_merge else R.drawable.ns_code,
                    if (gitlab) Brand.TILE_LOGS else Brand.TILE_PROJECTS, 56
                ),
                56,
                "Sign in with " + provider,
                "Approve Moksha on " + provider + "'s website with a one-time code. You never type your password into Moksha.",
                null
            )
        )
        page.column.addView(Kit.space(ctx.context, 12))
        val body: LinearLayout = Kit.vertical(ctx.context)
        page.add(body)
        body.addView(Kit.spinnerLine(ctx.context, "Getting a code from " + provider + "…"))
        page.inset(
            Status.note(
                ctx.context, Status.Note.INFO, R.drawable.ns_lock, "Private.",
                "Moksha keeps the sign-in on this phone, encrypted, and sends it only to " + provider + "."
            ), 12
        )
        page.column.addView(Kit.space(ctx.context, 16))

        val code = arrayOf<String?>(null, null)
        val open: MaterialButton = Controls.primary(
            ctx.context, "Copy code and open " + provider,
            R.drawable.ns_external, Runnable {
                if (code[0] == null) return@Runnable
                Kit.copy(ctx.context, provider + " code", code[0])
                ProjectScreens.openGitHub(ctx, code[1])
            })
        open.setEnabled(false)
        page.bottom(Controls.actionBar(ctx.context, open))

        val handler: Handler = Handler(Looper.getMainLooper())
        val listener: DeviceFlow.Listener = object : DeviceFlow.Listener {
            override fun code(given: Code) {
                code[0] = given.userCode
                code[1] = given.openUrl()
                open.setEnabled(true)
                body.removeAllViews()
                body.addView(
                    codeSteps(
                        ctx,
                        provider,
                        given.userCode.orEmpty(),
                        given.openUrl(),
                        given.verificationUri.orEmpty()
                    ), Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0)
                )
                val waiting: LinearLayout =
                    Kit.spinnerLine(ctx.context, countdown(provider, given.expiresAt))
                body.addView(waiting)
                val status: TextView = waiting.getChildAt(1) as TextView
                val tick: Runnable = object : Runnable {
                    override fun run() {
                        val text = countdown(provider, given.expiresAt)
                        status.setText(text)
                        waiting.setContentDescription(text)
                        if (status.isAttachedToWindow() && System.currentTimeMillis() < given.expiresAt) handler.postDelayed(
                            this,
                            1000
                        )
                    }
                }
                handler.post(tick)
            }

            override fun done(result: SignInResult) {
                handler.removeCallbacksAndMessages(null)
                if (result.ok()) {
                    signedIn(ctx, result)
                    return
                }
                failed(result.error)
            }

            override fun failed(message: String?) {
                handler.removeCallbacksAndMessages(null)
                open.setEnabled(false)
                body.removeAllViews()
                body.addView(Kit.error(ctx.context, message, Runnable {
                    body.removeAllViews()
                    body.addView(
                        Kit.spinnerLine(
                            ctx.context,
                            "Getting a code from " + provider + "…"
                        )
                    )
                    RunningSignIn.Companion.show(git, this)
                }), Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            }
        }
        body.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                RunningSignIn.Companion.show(git, listener)
            }

            override fun onViewDetachedFromWindow(view: View) {
                RunningSignIn.Companion.hide(git, listener)
                handler.removeCallbacksAndMessages(null)
            }
        })
        return page.root
    }

    /** The three steps of a device sign-in: copy the code, open the page, approve. */
    private fun codeSteps(
        ctx: Screen,
        provider: String?,
        code: String,
        openUrl: String?,
        pageUrl: String
    ): View {
        val steps: LinearLayout = Kit.vertical(ctx.context)
        val codeActions: LinearLayout = Kit.vertical(ctx.context)
        codeActions.addView(
            Visuals.deviceCode(ctx.context, code),
            LinearLayout.LayoutParams(-1, -2)
        )
        val codeButtons: LinearLayout = Kit.horizontal(ctx.context)
        codeButtons.setPadding(0, Brand.dp(ctx.context, 6f), 0, 0)
        codeButtons.addView(
            Controls.small(
                ctx.context,
                "Copy code",
                Runnable { Kit.copy(ctx.context, provider + " code", code) })
        )
        codeActions.addView(codeButtons)
        steps.addView(step(ctx, 1, "Copy this code", null, codeActions))
        steps.addView(stepLine(ctx))
        val linkButtons: LinearLayout = Kit.horizontal(ctx.context)
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Copy link",
                Runnable { Kit.copy(ctx.context, provider + " sign-in link", pageUrl) })
        )
        val openLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)
        openLayout.setMarginStart(Brand.dp(ctx.context, 8f))
        linkButtons.addView(
            Controls.small(
                ctx.context,
                "Open",
                Runnable { ProjectScreens.openGitHub(ctx, openUrl) }), openLayout
        )
        steps.addView(
            step(
                ctx,
                2,
                "Open the " + provider + " sign-in page",
                Kit.mono(ctx.context, pageUrl.replace("https://", "")),
                linkButtons
            )
        )
        steps.addView(stepLine(ctx))
        steps.addView(
            step(
                ctx,
                3,
                "Paste the code and authorize Moksha",
                "Moksha notices the approval and finishes signing in. Come back here when you're done.",
                null
            )
        )
        val card: Card = Card(ctx.context)
        card.padded(steps)
        return card
    }

    /** One numbered step: a number circle, a title, an optional detail line and optional actions under it. */
    private fun step(
        ctx: Screen,
        number: Int,
        title: String?,
        detail: CharSequence?,
        actions: View?
    ): LinearLayout {
        val row: LinearLayout = Kit.horizontal(ctx.context)
        row.setGravity(Gravity.TOP)
        val circle: TextView =
            Brand.text(ctx.context, number.toString(), Brand.Style.LABEL, Brand.ON_ACCENT)
        circle.setGravity(Gravity.CENTER)
        circle.setBackground(Brand.oval(Brand.ACCENT))
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        val circleLayout: LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(Brand.dp(ctx.context, 24f), Brand.dp(ctx.context, 24f))
        circleLayout.setMarginEnd(Brand.dp(ctx.context, 12f))
        row.addView(circle, circleLayout)
        val body: LinearLayout = Kit.vertical(ctx.context)
        val heading: TextView = Brand.text(ctx.context, title, Brand.Style.BODY_STRONG, Brand.INK)
        heading.setContentDescription("Step " + number + ", " + title)
        heading.setPadding(0, Brand.dp(ctx.context, 2f), 0, 0)
        body.addView(heading)
        if (detail != null) {
            val text: TextView = Brand.text(ctx.context, detail, Brand.Style.FOOTER, Brand.MUTED)
            text.setPadding(0, Brand.dp(ctx.context, 4f), 0, 0)
            body.addView(text)
        }
        if (actions != null) {
            val actionLayout: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2)
            actionLayout.topMargin = Brand.dp(ctx.context, 10f)
            body.addView(actions, actionLayout)
        }
        row.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    private fun stepLine(ctx: Screen): View {
        val line: View = View(ctx.context)
        line.setBackgroundColor(Brand.LINE)
        val layout: LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(-1, Brand.hairline(ctx.context))
        layout.topMargin = Brand.dp(ctx.context, 16f)
        layout.bottomMargin = Brand.dp(ctx.context, 16f)
        layout.setMarginStart(Brand.dp(ctx.context, 36f))
        line.setLayoutParams(layout)
        return line
    }

    private fun countdown(provider: String, expires: Long): String {
        val left = max(0, expires - System.currentTimeMillis()) / 1000
        if (left == 0L) return "The code expired. Go back and start again."
        return String.format(
            Locale.US,
            "Waiting for %s · code expires in %d:%02d",
            provider,
            left / 60,
            left % 60
        )
    }

    // -----------------------------------------------------------------------------------------
    // Runtime
    fun runtime(ctx: Screen, route: Route?): View? {
        ctx.title("Runtime")
        val info: RuntimeInfo = ctx.data.runtimeInfo()
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context, ctx.backLabel(), ctx::back, "Runtime",
                "Check which software runs your applets and websites."
            )
        )
        val healthy: Boolean = ctx.data.healthy()
        page.card().add(
            Kit.Row(ctx.context).icon(R.drawable.ic_moksha_mark, Brand.ACCENT)
                .title("Moksha " + (if (info.versionName == null) "" else info.versionName))
                .subtitle(info.packageName).subtitleMono()
                .pill(
                    if (healthy) "Healthy" else "Needs attention",
                    if (healthy) Status.Tone.GREEN else Status.Tone.AMBER
                ).build()
        )

        page.add(Kit.section(ctx.context, "Build"))
        val build: Card = page.card()
        build.add(Kit.keyValue(ctx.context, "Version", info.versionName, false))
        build.add(Kit.keyValue(ctx.context, "Build type", buildType(info), false))
        build.add(Kit.keyValue(ctx.context, "Package", info.packageName, true))

        page.add(Kit.section(ctx.context, "Engines"))
        val engines: Card = page.card()
        engines.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_UPDATES)
                .title(
                    "Android System WebView" + (if (info.webViewVersion == null) "" else " " + major(
                        info.webViewVersion
                    ))
                )
                .subtitle(if (info.webViewVersion == null) "Not found on this phone" else "Default for applet screens and websites · " + info.webViewVersion)
                .subtitleLines(2).build()
        )
        val gecko: MutableList<String?> = ArrayList<String?>()
        for (applet in ctx.data.applets()) if (GECKO == ctx.actions.engine(applet.id)) gecko.add(
            applet.name
        )
        val geckoRow: Kit.Row = Kit.Row(ctx.context).tile(R.drawable.ns_compass, Brand.TILE_LOGS)
            .title("GeckoView " + major(info.geckoVersion))
            .subtitle(
                if (gecko.isEmpty()) "Included · not in use" else "Included · used by " + Copy.and(
                    gecko
                )
            ).subtitleLines(2)
        if (!gecko.isEmpty()) geckoRow.pill(
            Copy.count(gecko.size, "applet", "applets"),
            Status.Tone.GRAY
        )
        engines.add(geckoRow.build())

        val live = ctx.data.liveApplets()
        if (!live.isEmpty()) {
            page.add(Kit.section(ctx.context, "Open now"))
            val open: Card = page.card()
            for (id in live) {
                val applet: Models.Applet? = ctx.data.applet(id)
                if (applet == null) continue
                open.add(
                    Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32)
                        .title(applet.name).chevron()
                        .click(Runnable {
                            ctx.open(
                                Nav.Tab.APPLETS,
                                Route.of(Route.Name.AppletDetail).applet(applet.id)
                            )
                        }).build()
                )
            }
        }

        page.add(Kit.section(ctx.context, "Access"))
        page.card().add(
            Kit.nav(ctx.context, R.drawable.ns_shield, Brand.TILE_RUNTIME, "Applets that use Moksha", null) {
                ctx.activity.startActivity(Intent(ctx.activity, AccessActivity::class.java))
            }
        )

        page.add(Kit.section(ctx.context, "Updates"))
        val updates: Card = page.card()
        updates.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_external, Brand.ACCENT).title("Moksha releases")
                .titleColor(Brand.ACCENT)
                .subtitle("nirvanacp/moksha on GitHub")
                .click(Runnable { ProjectScreens.openGitHub(ctx, RUNTIME_REPO + "/releases") })
                .build()
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Update each native applet and Moksha from the source where you installed them."
            )
        )

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Running now"))
            val running: Card = page.card()
            running.add(
                Kit.keyValueCompact(
                    ctx.context,
                    "Servelet instances",
                    info.serveletInstances.toString() + " of " + info.serveletInstancesMax,
                    false
                )
            )
            running.add(
                Kit.keyValueCompact(
                    ctx.context,
                    "Queued requests",
                    info.queuedRequests.toString() + " of " + info.queueMax,
                    false
                )
            )
            page.add(Kit.sectionPreview(ctx.context, "Compatibility"))
            val compat: Card = page.card()
            compat.add(
                Kit.keyValueCompact(
                    ctx.context,
                    "Manifest schema",
                    info.manifestSchema,
                    false
                )
            )
            compat.add(Kit.keyValueCompact(ctx.context, "Bundle format", info.bundleFormat, false))
            compat.add(
                Kit.keyValueCompact(
                    ctx.context,
                    "Document protocol",
                    info.documentProtocol,
                    false
                )
            )
            compat.add(Kit.keyValueCompact(ctx.context, "Moksha SDK", info.sdkVersion, true))
            compat.add(Kit.keyValueCompact(ctx.context, "Servelet ABI", info.serveletAbi, false))
            page.add(Kit.sectionPreview(ctx.context, "Limits"))
            val limits: Card = page.card()
            for (limit in info.limits) limits.add(
                Kit.keyValueCompact(
                    ctx.context,
                    limit[0],
                    limit[1],
                    false
                )
            )
            page.add(Kit.sectionPreview(ctx.context, "Background"))
            val background: Card = page.card()
            background.add(
                Kit.Row(ctx.context).title("Keep applets in memory").value("30 seconds")
                    .enabled(false, Copy.COMING_LATER).build()
            )
            background.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_clock,
                    Brand.TILE_RUNTIME,
                    "Restore last screen after restart",
                    null,
                    true,
                    Copy.COMING_LATER,
                    null
                )
            )
            background.add(
                Kit.Row(ctx.context).title("Servelet instances kept").value("3")
                    .enabled(false, Copy.COMING_LATER).build()
            )
            page.add(Kit.sectionPreview(ctx.context, "Security"))
            val security: Card = page.card()
            security.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_lock,
                    Brand.TILE_SITES,
                    "Verified builds only",
                    "Check that each release came from the stated source",
                    true,
                    Copy.COMING_LATER,
                    null
                )
            )
            security.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_shield,
                    Brand.TILE_SITES,
                    "Separate website sign-in for third-party applets",
                    "Keep website cookies separate for applets from other publishers",
                    true,
                    Copy.COMING_LATER,
                    null
                )
            )
            page.add(Kit.previewFooter(ctx.context))
        }
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    fun buildType(info: RuntimeInfo): String {
        if ("developer" == info.buildType) return "Developer"
        if ("debug" == info.buildType) return "Debug"
        return "Release"
    }

    private fun major(version: String?): String {
        if (version == null) return ""
        val dot = version.indexOf('.')
        return if (dot > 0) version.substring(0, dot) else version
    }

    /**
     * The shared sign-in of each engine first, then each applet that keeps a separate one. An
     * applet on GeckoView also shows under WebView's shared sign-in where it is still signed in
     * there. GeckoView's group exists only when an applet runs on GeckoView, so drawing the page
     * never starts GeckoView. `only` limits it to one applet.
    */
    private fun groups(ctx: Screen, only: String?): MutableList<Group> {
        val shared = Group(null, ctx.actions.sites())
        var geckoShared: Group? = null
        val result: MutableList<Group> = mutableListOf(shared)
        for (applet in ctx.data.applets()) {
            if (only != null && only != applet.id) continue
            var group: Group = shared
            if (ctx.actions.separateSignIn(applet.id)) {
                group = Group(applet.name + "'s separate sign-in", ctx.actions.sitesFor(applet.id))
                result.add(group)
            } else if (GECKO == ctx.actions.engine(applet.id)) {
                if (geckoShared == null) {
                    geckoShared = Group(null, ctx.actions.sitesFor(applet.id))
                    result.add(1, geckoShared)
                }
                group = geckoShared
                for (origin in applet.origins) if (shared.site.hasCookies(origin)) add(
                    shared,
                    origin,
                    applet.name
                )
            }
            for (origin in applet.origins) YouScreens.add(group, origin, applet.name)
        }
        if (geckoShared != null && geckoShared.origins.isEmpty()) result.remove(geckoShared)
        if (shared.origins.isEmpty() && result.size > 1) result.remove(shared)
        if (geckoShared != null && result.contains(geckoShared)) {
            if (result.contains(shared)) shared.title = "Shared sign-in in Android WebView"
            geckoShared.title = if (result.contains(shared)) "Shared sign-in in GeckoView" else null
        }
        return result
    }

    private fun add(group: Group, origin: String, name: String?) {
        val names = group.origins.computeIfAbsent(origin) { _ -> ArrayList<String?>() }
        if (!names.contains(name)) names.add(name)
    }

    fun permissions(ctx: Screen, route: Route): View? {
        val only: Models.Applet? =
            if (route.appletId == null) null else ctx.data.applet(route.appletId)
        ctx.title("Sites & permissions")
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context, ctx.backLabel(), ctx::back, "Sites & permissions",
                (if (only == null) "" else "Showing " + only.name + "'s websites. ")
                        + "Signing out clears cookies and site data on this phone. It signs out every applet that shares that sign-in."
            )
        )

        val notificationsFirst = "notifications" == route.filter
        if (notificationsFirst) notifications(ctx, page, only)

        val groups = groups(ctx, if (only == null) null else only.id)
        if (groups.get(0).origins.isEmpty()) {
            page.add(Kit.section(ctx.context, "By site"))
            page.card().add(
                Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_SITES)
                    .title(if (only == null) "No applet uses a website yet" else only.name + " doesn't use a website")
                    .build()
            )
        }
        val signed: MutableList<Group> = ArrayList<Group>()
        for (group in groups) {
            if (group.origins.isEmpty()) continue
            page.add(
                Kit.section(
                    ctx.context,
                    if (group.title != null) group.title else if (groups.size > 1) "Shared sign-in" else "By site"
                )
            )
            val card: Card = page.card()
            var holding = false
            // GeckoView can't say whether a site is signed in, so each of its sites offers sign-out.
            val known = group.site.readsCookies()
            for (site in group.origins.entries) {
                val origin: String = site.key
                val signedIn = known && group.site.hasCookies(origin)
                val mayHold = signedIn || !known
                holding = holding or mayHold
                val granted = group.site.grants().describe(origin)
                val row: Kit.Row = Kit.Row(ctx.context)
                    .leading(
                        Visuals.letterTile(
                            ctx.context,
                            letter(Copy.host(origin)),
                            Brand.TILE_SITES,
                            32
                        ), 32
                    )
                    .title(Copy.host(origin))
                    .subtitle("Used by " + Copy.and(site.value) + (if (granted == null) "" else " · " + granted))
                    .subtitleLines(3)
                if (known) row.pill(
                    if (signedIn) "Signed in" else "Signed out",
                    if (signedIn) Status.Tone.GREEN else Status.Tone.GRAY
                )
                if (mayHold) row.chevron().click(Runnable {
                    signOut(
                        ctx,
                        mutableListOf(group),
                        mutableListOf(origin),
                        false
                    )
                })
                else if (granted != null) row.chevron()
                    .click(Runnable { resetPermissions(ctx, group.site, origin, granted) })
                card.add(row.build())
            }
            if (holding) signed.add(group)
        }
        byPermission(ctx, page, groups)
        if (!signed.isEmpty()) {
            val origins = mutableListOf<String>()
            val users: MutableList<String?> = ArrayList<String?>()
            for (group in signed) {
                for (site in group.origins.entries) {
                    if (!origins.contains(site.key)) origins.add(site.key)
                    for (name in site.value) if (!users.contains(name)) users.add(name)
                }
            }
            page.column.addView(Kit.space(ctx.context, 20))
            page.card().add(
                Kit.action(
                    ctx.context,
                    if (only == null) "Sign out of all sites" else "Sign out of " + only.name + "'s sites",
                    true,
                    null,
                    Runnable { signOut(ctx, signed, origins, true) })
            )
            page.add(
                Kit.footer(
                    ctx.context,
                    "Affects " + Copy.and(users) + ". You keep your applet data but will need to sign in again."
                )
            )
        }
        if (!notificationsFirst) notifications(ctx, page, only)
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** The applets whose websites were allowed camera, microphone or location, from the recorded answers. */
    private fun byPermission(ctx: Screen, page: Kit.Page, groups: MutableList<Group>) {
        val permissions = arrayOf(
            SiteGrants.Companion.CAMERA,
            SiteGrants.Companion.MICROPHONE,
            SiteGrants.Companion.LOCATION
        )
        val titles = arrayOf<String?>("Camera", "Microphone", "Location")
        val icons = intArrayOf(R.drawable.ns_camera, R.drawable.ns_mic, R.drawable.ns_location)
        var any = false
        for (group in groups) any = any or !group.origins.isEmpty()
        if (!any) return
        page.add(Kit.section(ctx.context, "By permission"))
        val card: Card = page.card()
        for (i in permissions.indices) {
            val names: MutableList<String?> = ArrayList<String?>()
            for (group in groups) {
                for (site in group.origins.entries) {
                    if (java.lang.Boolean.TRUE != group.site.grants()
                            .get(site.key, permissions[i])
                    ) continue
                    for (name in site.value) if (!names.contains(name)) names.add(name)
                }
            }
            card.add(
                Kit.Row(ctx.context).tile(icons[i], Brand.TILE_RUNTIME).title(titles[i])
                    .subtitle(if (names.isEmpty()) null else Copy.and(names))
                    .value(
                        if (names.isEmpty()) "None" else Copy.count(
                            names.size,
                            "applet",
                            "applets"
                        )
                    ).build()
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Websites ask before using your camera, microphone or location."
            )
        )
    }

    private fun letter(host: String): String {
        val name = if (host.startsWith("www.")) host.substring(4) else host
        return if (name.isEmpty()) "?" else name.substring(0, 1).uppercase()
    }

    /** Per-applet notification switches (PRM-3): off until the user turns them on; Android may refuse. */
    private fun notifications(ctx: Screen, page: Kit.Page, only: Models.Applet?) {
        val applets: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in ctx.data.applets()) {
            if (only != null && only.id != applet.id) continue
            if (applet.notificationsDeclared) applets.add(applet)
        }
        page.add(Kit.section(ctx.context, "Notifications"))
        if (applets.isEmpty()) {
            page.card().add(
                Kit.Row(ctx.context).tile(R.drawable.ns_bell, Brand.TILE_NOTIFICATIONS)
                    .title(if (only == null) "No applet sends notifications" else only.name + " doesn't send notifications")
                    .build()
            )
            return
        }
        val card: Card = page.card()
        for (applet in applets) {
            card.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_bell,
                    Brand.TILE_NOTIFICATIONS,
                    applet.name,
                    "Off until you turn it on",
                    ctx.actions.notificationsOn(applet.id),
                    null,
                    Consumer { on: Boolean ->
                        if (on == ctx.actions.notificationsOn(applet.id)) return@Consumer
                        ctx.actions.setNotificationsOn(
                            applet.id,
                            on,
                            { result -> if (result != on) ctx.refresh() })
                    })
            )
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Android may ask for permission when you turn on notifications."
            )
        )
    }

    /** Signs out of `origins` in one group, or clears every site of each group when `all`. */
    private fun signOut(
        ctx: Screen,
        groups: MutableList<Group>,
        origins: List<String>,
        all: Boolean
    ) {
        val users: MutableList<String?> = ArrayList<String?>()
        for (group in groups) {
            for (origin in origins) for (name in group.origins.getOrDefault(
                origin,
                mutableListOf<String?>()
            )) if (!users.contains(name)) users.add(name)
        }
        val site: SiteData = groups.get(0).site
        val title =
            if (origins.size == 1) "Sign out of " + Copy.host(origins.get(0)) + "?" else "Sign out of " + origins.size + " sites?"
        val content: LinearLayout = Kit.vertical(ctx.context)
        content.setPadding(
            Brand.dp(ctx.context, 20f),
            0,
            Brand.dp(ctx.context, 20f),
            Brand.dp(ctx.context, 8f)
        )
        content.addView(
            Brand.text(
                ctx.context,
                ("Moksha will clear cookies and site data for these websites. "
                        + Copy.and(users) + " will ask you to sign in again. You keep your applet data."),
                Brand.Style.BODY,
                Brand.MUTED
            )
        )
        lateinit var dialog: BottomSheetDialog
        val dismiss = Runnable { dialog.dismiss() }
        content.addView(
            Controls.block(
                ctx.context,
                Controls.danger(ctx.context, "Sign out", Runnable {
                    dismiss.run()
                    // GeckoView answers later, maybe off the main thread.
                    val done = Runnable {
                        ctx.activity.runOnUiThread({
                            ctx.actions.websiteDataRemoved()
                            ctx.refresh()
                        })
                    }
                    if (all) {
                        // Every group clears on its own; the page refreshes once the last one is done.
                        val left = intArrayOf(groups.size)
                        for (group in groups) group.site.clearAll(Runnable { if (--left[0] == 0) done.run() })
                    } else site.signOut(origins, ctx.actions.visitedUrls(), done)
                }),
                18
            )
        )
        if (!all && site.grants().describe(origins.get(0)) != null) {
            content.addView(
                Controls.block(
                    ctx.context,
                    Controls.secondary(ctx.context, "Reset permissions", Runnable {
                        dismiss.run()
                        site.grants().clear(origins.get(0))
                        ctx.refresh()
                    }),
                    8
                )
            )
        }
        content.addView(
            Controls.block(
                ctx.context,
                Controls.text(ctx.context, "Cancel", dismiss),
                6
            )
        )
        dialog = Sheets.show(ctx.context, title, content)
    }

    /** A signed-out site that still has permission answers: forgetting them makes it ask again. */
    private fun resetPermissions(ctx: Screen, site: SiteData, origin: String, granted: String?) {
        Sheets.confirm(
            ctx.context,
            "Reset permissions for " + Copy.host(origin) + "?",
            granted + ". The website will ask again the next time it needs them.",
            "Reset permissions",
            false,
            Runnable {
                site.grants().clear(origin)
                ctx.refresh()
            })
    }

    // -----------------------------------------------------------------------------------------
    // HomeDrawer
    fun homeDrawer(ctx: Screen, route: Route?): View? {
        ctx.title("Home screen & drawer")
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context, ctx.backLabel(), ctx::back, "Home screen & drawer",
                "Tap an applet to add a shortcut that opens it directly from your home screen."
            )
        )
        val applets: MutableList<Models.Applet> = ctx.data.applets()
        page.add(Kit.section(ctx.context, "Applets"))
        val card: Card = page.card()
        if (applets.isEmpty()) {
            card.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_grid, Brand.TILE_APPLETS)
                    .title("No applets installed").build()
            )
        }
        for (applet in applets) {
            val drawer: Boolean = ctx.actions.inAppDrawer(applet.id)
            val row: Kit.Row =
                Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 36)
                    .title(applet.name)
                    .subtitle(if (drawer) "Has its own app drawer icon" else "Add a home-screen shortcut")
                    .chevron()
                    .click(Runnable { AppletSheets.homeDrawer(ctx, applet) })
            if (drawer) row.pill("Drawer", Status.Tone.GREEN)
            card.add(row.build())
        }
        page.add(
            Kit.footer(
                ctx.context,
                "Only applets that come with Moksha appear in the app drawer."
            )
        )

        page.add(Kit.section(ctx.context, "Pinned to home screen"))
        val pinned: Card = page.card()
        var anyPinned = false
        for (applet in applets) {
            if (!ctx.actions.pinnedToHome(applet.id)) continue
            anyPinned = true
            pinned.add(
                Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 36)
                    .title(applet.name)
                    .subtitle("Shortcut on the Android home screen").build()
            )
        }
        if (!anyPinned) pinned.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS)
                .title("No shortcuts yet")
                .subtitle("Tap an applet above to add one").build()
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Android asks before adding a shortcut. Removing it leaves the applet installed."
            )
        )
        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Behaviour"))
            val behaviour: Card = page.card()
            behaviour.add(
                Controls.switchRow(
                    ctx.context, R.drawable.ns_play, Brand.TILE_APPLETS, "Reopen the last applet",
                    "Skip the applet list when you start Moksha", false, Copy.COMING_LATER, null
                )
            )
            behaviour.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_bell,
                    Brand.TILE_UPDATES,
                    "Show update badges on icons",
                    "A dot on applets with a new version",
                    true,
                    Copy.COMING_LATER,
                    null
                )
            )
            behaviour.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_branch,
                    Brand.TILE_ASSISTANT,
                    "Group dev builds separately",
                    "Dev builds appear in their own group",
                    true,
                    Copy.COMING_LATER,
                    null
                )
            )
            page.add(Kit.previewFooter(ctx.context))
        }
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // DeveloperOptions
    fun developerOptions(ctx: Screen, route: Route?): View? {
        ctx.title("Developer options")
        val page: Kit.Page = Kit.Page(ctx.context, null)
        page.add(
            Kit.backTitle(
                ctx.context,
                ctx.backLabel(),
                ctx::back,
                "Developer options",
                "Tools for building and testing applets."
            )
        )
        if (!ctx.previews.developerOptions()) {
            page.inset(
                Kit.empty(
                    ctx.context,
                    R.drawable.ns_lock,
                    "Developer options are off",
                    "Tap Build " + UNLOCK_TAPS + " times in About to turn them on.",
                    "Open About",
                    Runnable { ctx.push(Route.Name.About) }), 16
            )
            return page.root
        }

        page.add(Kit.section(ctx.context, "Feature previews"))
        page.card().add(
            Controls.switchRow(
                ctx.context,
                R.drawable.ns_sparkle,
                Brand.TILE_ASSISTANT,
                "Show feature previews",
                "Show unfinished features with sample data and a Preview label",
                ctx.previews.on(),
                null,
                Consumer { on: Boolean ->
                    ctx.previews.set(on)
                    ctx.refresh()
                })
        )
        page.add(
            Kit.footer(
                ctx.context,
                (if (ctx.previews.debuggable()) "On by default in debug and developer builds." else "Off by default in release builds.")
                        + " Preview accounts use sample data."
            )
        )

        page.add(Kit.section(ctx.context, "Dev builds"))
        val dev: Card = page.card()
        var count = 0
        for (applet in ctx.data.applets()) {
            if (!applet.dev()) continue
            count++
            val revision =
                if (applet.bundleSha256 == null) "revision unknown" else "revision " + Copy.shortHash(
                    applet.bundleSha256
                )
            val `when`: String? = Copy.ago(applet.installedAt)
            dev.add(
                Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32)
                    .title(applet.name)
                    .subtitle(revision + (if (`when` == null) "" else " · " + `when`))
                    .subtitleMono().chevron()
                    .click(Runnable {
                        ctx.open(
                            Nav.Tab.APPLETS,
                            Route.of(Route.Name.AppletDetail).applet(applet.id)
                        )
                    }).build()
            )
        }
        if (count == 0) dev.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER)
                .title("No development builds installed")
                .subtitle("Use the command below on your computer").build()
        )
        page.add(
            Kit.footer(
                ctx.context,
                "Only Moksha (Dev), computer.nirvana.moksha.dev, accepts development installs."
            )
        )

        page.add(Kit.section(ctx.context, "Connection"))
        val connection: LinearLayout = Kit.vertical(ctx.context)
        connection.addView(
            Brand.text(
                ctx.context,
                "Install a dev build from your computer",
                Brand.Style.BODY,
                Brand.INK
            )
        )
        val block: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2)
        block.topMargin = Brand.dp(ctx.context, 10f)
        connection.addView(
            Visuals.codeBlock(
                ctx.context,
                "node node_modules/@moksha/cli/bin/moksha.mjs applet dev install . --device <serial> --application computer.nirvana.moksha.dev",
                "Command"
            ), block
        )
        page.card().padded(connection)
        page.add(
            Kit.footer(
                ctx.context,
                "Turn on USB debugging. Run adb devices to find the serial number, then run this command in the applet folder."
            )
        )

        if (ctx.previews.on()) {
            page.add(Kit.sectionPreview(ctx.context, "Tools"))
            val tools: Card = page.card()
            tools.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_key, Brand.TILE_SITES)
                    .title("Import sign-in cookies from desktop Chrome")
                    .subtitle("moksha applet dev cookies").subtitleMono()
                    .enabled(false, Copy.COMING_LATER).build()
            )
            tools.add(
                Kit.Row(ctx.context).tile(R.drawable.ns_file, Brand.TILE_LOGS)
                    .title("Last install receipt")
                    .subtitle("hn-bookmarks · 3f9c2e1 · 2 min ago").subtitleMono()
                    .enabled(false, Copy.COMING_LATER).build()
            )
            tools.add(
                Controls.switchRow(
                    ctx.context, R.drawable.ns_tag, Brand.TILE_ASSISTANT, "Show prereleases",
                    "Offer beta builds of installed applets", false, Copy.COMING_LATER, null
                )
            )
            tools.add(
                Controls.switchRow(
                    ctx.context,
                    R.drawable.ns_branch,
                    Brand.TILE_PROJECTS,
                    "Branch and PR channels",
                    "Install an applet from a branch or pull request",
                    false,
                    Copy.COMING_LATER,
                    null
                )
            )
            tools.add(
                Controls.switchRow(
                    ctx.context, R.drawable.ns_braces, Brand.TILE_RUNTIME, "Show ids inline",
                    "Applet and servelet ids next to their names", false, Copy.COMING_LATER, null
                )
            )
            page.add(Kit.previewFooter(ctx.context))
        }

        page.column.addView(Kit.space(ctx.context, 20))
        page.card().add(Kit.action(ctx.context, "Reset developer options", true, null, Runnable {
            Sheets.confirm(
                ctx.context, "Reset developer options?", if (ctx.previews.debuggable())
                    "Previews return to their default setting. Development builds stay installed."
                else
                    "This turns off previews and hides Developer options. Development builds stay installed.",
                "Reset", true, Runnable {
                    ctx.prefs.edit().remove(Previews.KEY_PREVIEWS).remove(Previews.KEY_DEV_OPTIONS)
                        .apply()
                    if (!ctx.previews.developerOptions()) ctx.nav.restore(Nav.Tab.YOU)
                    ctx.refresh()
                })
        }))
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // About
    fun about(ctx: Screen, route: Route?): View? {
        val page: Kit.Page =
            Kit.Page(ctx.context, Kit.bar(ctx.context, ctx.backLabel(), ctx::back, "About"))
        ctx.title("About")
        val info: RuntimeInfo = ctx.data.runtimeInfo()
        val version = if (info.versionName == null) "" else info.versionName
        page.add(
            Kit.hero(
                ctx.context,
                Brand.icon(ctx.context, R.drawable.ic_moksha_mark_large, Brand.ACCENT),
                72,
                "Moksha",
                "Version " + version + " · " + buildType(info),
                null
            )
        )
        val intro: TextView = Brand.text(
            ctx.context,
            "Moksha runs applets that let you change how you use websites on your phone.",
            Brand.Style.BODY,
            Brand.MUTED
        )
        intro.setGravity(Gravity.CENTER)
        page.inset(intro, 4)

        page.add(Kit.section(ctx.context, "This build"))
        val build: Card = page.card()
        val taps = intArrayOf(0)
        build.add(
            Kit.Row(ctx.context).title("Build").value(buildType(info) + " · " + version).click(
                Runnable { buildTapped(ctx, taps) }).build()
        )
        build.add(Kit.keyValue(ctx.context, "Package", info.packageName, true))
        build.add(
            Kit.keyValue(
                ctx.context,
                "Android System WebView",
                if (info.webViewVersion == null) "Not found" else info.webViewVersion,
                false
            )
        )
        build.add(Kit.keyValue(ctx.context, "GeckoView", info.geckoVersion, false))
        build.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_external, Brand.ACCENT).title("Source code")
                .titleColor(Brand.ACCENT)
                .subtitle("github.com/nirvanacp/moksha")
                .click(Runnable { ProjectScreens.openGitHub(ctx, RUNTIME_REPO) }).build()
        )
        build.add(
            Kit.Row(ctx.context).icon(R.drawable.ns_tag, Brand.ACCENT).title("Release notes")
                .titleColor(Brand.ACCENT)
                .subtitle("nirvanacp/moksha releases")
                .click(Runnable { ProjectScreens.openGitHub(ctx, RUNTIME_REPO + "/releases") })
                .build()
        )

        page.add(Kit.section(ctx.context, "Privacy and licences"))
        val legal: Card = page.card()
        legal.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_lock,
                Brand.TILE_SITES,
                "Privacy",
                null,
                Runnable {
                    textSheet(
                        ctx, "Privacy",
                        ("Moksha stores your settings and website sign-ins on this phone. You don't need a Moksha account.\n\n"
                                + "Applets can read data on websites you allow and send it to connected services. Check each applet's access before installing it.\n\n"
                                + "Moksha contacts GitHub to list branches and tags, download applets and check for updates. You can review reports on GitHub before submitting them.")
                    )
                })
        )
        legal.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_file,
                Brand.TILE_ABOUT,
                "Open-source licences",
                null,
                Runnable {
                    textSheet(
                        ctx, "Open-source licences",
                        "Moksha uses AndroidX, Material Components for Android and Android System WebView (Apache License 2.0), GeckoView (Mozilla Public License 2.0), "
                                + "and Rust crates under the MIT and Apache 2.0 licences."
                    )
                })
        )

        val bundled: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in ctx.data.applets()) if (applet.bundled()) bundled.add(applet)
        if (!bundled.isEmpty()) {
            page.add(Kit.section(ctx.context, "Bundled applets"))
            val card: Card = page.card()
            for (applet in bundled) {
                card.add(
                    Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, 32)
                        .title(applet.name)
                        .subtitle("Comes with Moksha" + (if (applet.version == null) "" else " · " + applet.version))
                        .chevron()
                        .click(Runnable {
                            ctx.open(
                                Nav.Tab.APPLETS,
                                Route.of(Route.Name.AppletDetail).applet(applet.id)
                            )
                        }).build()
                )
            }
        }

        page.add(Kit.section(ctx.context, "Help"))
        page.card().add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_chat,
                Brand.TILE_ASSISTANT,
                "Send feedback",
                null,
                Runnable { sendFeedback(ctx) })
        )
        page.add(Kit.footer(ctx.context, "Review your feedback in Assistant before sharing it."))
        page.column.addView(Kit.space(ctx.context, 24))
        return page.root
    }

    /** Seven taps on Build unlock Developer options in a release build (pref `settings:devOptions`). */
    private fun buildTapped(ctx: Screen, taps: IntArray) {
        taps[0]++
        if (ctx.previews.developerOptions()) {
            if (taps[0] >= 2) Toast.makeText(
                ctx.context,
                "Developer options are already on",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val left = UNLOCK_TAPS - taps[0]
        if (left <= 0) {
            ctx.previews.unlockDeveloperOptions()
            Toast.makeText(ctx.context, "Developer options are on", Toast.LENGTH_SHORT).show()
            ctx.refresh()
        } else if (left <= 4) {
            Toast.makeText(
                ctx.context,
                if (left == 1) "1 more tap to turn on developer options" else left.toString() + " more taps to turn on developer options",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun textSheet(ctx: Screen, title: String?, text: String?) {
        val body: TextView = Brand.text(ctx.context, text, Brand.Style.BODY, Brand.INK)
        body.setPadding(
            Brand.dp(ctx.context, 20f),
            0,
            Brand.dp(ctx.context, 20f),
            Brand.dp(ctx.context, 24f)
        )
        body.setTextIsSelectable(true)
        Sheets.show(ctx.context, title, body)
    }

    /**
     * Keeps a token out of accessibility. TextInputLayout's delegate copies the raw text into the node,
     * past the password mask, so screen readers and UI automation would read the token. This delegate
     * replaces it: the node and its events say only whether a token is entered.
    */
    private fun hideFromAccessibility(input: EditText, label: String?) {
        input.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfo
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.setPassword(true)
                info.setText(if (input.length() == 0) null else "Token entered")
                info.setContentDescription(null)
                info.setHintText(label)
                info.setTextSelection(-1, -1)
            }

            override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.setPassword(true)
                event.setBeforeText(null)
            }

            override fun onPopulateAccessibilityEvent(host: View, event: AccessibilityEvent) {
                event.getText().clear()
                event.getText().add(if (input.length() == 0) label else "Token entered")
            }

            override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
                event.setPassword(true)
                event.setBeforeText(null)
                event.getText().clear()
                event.getText().add(if (input.length() == 0) label else "Token entered")
                super.sendAccessibilityEventUnchecked(host, event)
            }
        })
    }

    /**
     * The device sign-in running for each provider, kept apart from its page. Moksha rebuilds the
     * visible screen whenever the host sends new data, as it does when Moksha comes back from the
     * browser where the user approved the code; the rebuilt page takes the running sign-in over
     * instead of starting another one with a new code. The sign-in stops when no page shows it.
    */
    private class RunningSignIn(provider: GitProvider?) : DeviceFlow.Listener {
        private val provider: GitProvider?
        private lateinit var session: DeviceFlow.Session
        private var code: Code? = null
        private var page: DeviceFlow.Listener? = null

        init {
            this.provider = provider
        }

        fun finish() {
            if (RUNNING.get(provider) == this) RUNNING.remove(provider)
        }

        override fun code(given: Code) {
            code = given
            page?.code(given)
        }

        override fun done(result: SignInResult) {
            finish()
            page?.done(result)
        }

        override fun failed(message: String?) {
            finish()
            page?.failed(message)
        }

        companion object {
            private val RUNNING: MutableMap<GitProvider, RunningSignIn> =
                EnumMap<GitProvider, RunningSignIn>(GitProvider::class.java)

            /** How long a sign-in waits for a rebuilt page before it stops. */
            private const val REBUILD_GRACE_MS: Long = 1000

            /** Shows the provider's running sign-in on `page`, or starts one when none runs. */
            fun show(provider: GitProvider, page: DeviceFlow.Listener) {
                var running: RunningSignIn? = RUNNING.get(provider)
                if (running == null || running.session.cancelled()) {
                    running = RunningSignIn(provider)
                    RUNNING.put(provider, running)
                    running.page = page
                    running.session = DeviceFlow.begin(provider, running)
                    return
                }
                running.page = page
                running.code?.let(page::code)
            }

            /** `page` went away: stop the sign-in unless a rebuilt page shows it again soon. */
            fun hide(provider: GitProvider?, page: DeviceFlow.Listener?) {
                val running: RunningSignIn? = RUNNING.get(provider)
                if (running == null || running.page !== page) return
                running.page = null
                Handler(Looper.getMainLooper()).postDelayed(Runnable {
                    if (running.page != null) return@Runnable
                    running.session.cancel()
                    running.finish()
                }, REBUILD_GRACE_MS)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Permissions (Sites & permissions), ported from ui/Settings.sitesPage
    /** One sign-in profile and the sites its applets use, each with the names of the applets that use it. */
    private class Group(
        /** Null for the shared sign-in of the only engine in use. */
        var title: String?, site: SiteData
    ) {
        val site: SiteData
        val origins: MutableMap<String, MutableList<String?>> =
            LinkedHashMap<String, MutableList<String?>>()

        init {
            this.site = site
        }
    }
}
