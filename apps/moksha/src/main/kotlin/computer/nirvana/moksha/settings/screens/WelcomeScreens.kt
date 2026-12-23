package computer.nirvana.moksha.settings.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Screen

/** First-run introduction. Skip and Get started both dismiss it permanently. */
object WelcomeScreens {
    fun welcome(ctx: Screen, route: Route): View {
        val done = Runnable {
            ctx.previews.setWelcomed(true)
            ctx.back()
        }
        ctx.title("Welcome")
        val page = Kit.Page(ctx.context, Kit.flowBar(ctx.context, null, null, "Skip", done))

        val head = Kit.vertical(ctx.context)
        head.setGravity(Gravity.CENTER_HORIZONTAL)
        val side = Brand.dp(ctx.context, 28f)
        head.setPadding(side, Brand.dp(ctx.context, 24f), side, Brand.dp(ctx.context, 24f))
        val tile = Brand.dp(ctx.context, 80f)
        head.addView(
            Brand.icon(ctx.context, R.drawable.ic_moksha_mark_large, Brand.ACCENT),
            LinearLayout.LayoutParams(tile, tile)
        )
        val title = Brand.heading(ctx.context, "Truly Personal Computing", Brand.Style.HEADLINE)
        title.setGravity(Gravity.CENTER)
        title.setPadding(0, Brand.dp(ctx.context, 24f), 0, 0)
        head.addView(title, LinearLayout.LayoutParams(-1, -2))
        val body = Brand.text(
            ctx.context,
            "Vibecode new features into the apps you use every day.",
            Brand.Style.BODY, Brand.MUTED
        )
        body.setGravity(Gravity.CENTER)
        body.setPadding(0, Brand.dp(ctx.context, 10f), 0, 0)
        head.addView(body, LinearLayout.LayoutParams(-1, -2))
        page.add(head)

        val features = page.card()
        features.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_APPLETS)
                .title("Choose a native applet")
                .subtitle("Some applets run on their own. Applets with a small Moksha badge on their icon use this app.")
                .subtitleLines(3).build()
        )
        features.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER)
                .title("Vibecode your own features")
                .subtitle("Describe the change you want to a coding agent. Try it on your phone.")
                .subtitleLines(3).build()
        )
        features.add(
            Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_SITES)
                .title("Your code on GitHub or GitLab")
                .subtitle("Follow repository changes and review issues in Projects.")
                .subtitleLines(3).build()
        )

        val start = Controls.gold(ctx.context, "Get started", done)
        page.column.addView(start, Kit.margins(ctx.context, Brand.CARD_MARGIN, 28, 0))

        // Push the credit down on tall screens and let it scroll with the page on short ones.
        page.column.addView(
            Kit.space(ctx.context, 24),
            LinearLayout.LayoutParams(-1, Brand.dp(ctx.context, 24f), 1f)
        )
        val credit = Kit.horizontal(ctx.context)
        credit.setGravity(Gravity.CENTER)
        val size = Brand.dp(ctx.context, 20f)
        credit.addView(
            Brand.icon(ctx.context, R.drawable.ic_moksha_mark, Brand.ACCENT),
            LinearLayout.LayoutParams(size, size)
        )
        val company = Brand.text(
            ctx.context,
            ctx.context.getString(R.string.company_name),
            Brand.Style.SUBTITLE,
            Brand.ACCENT
        )
        company.setPaddingRelative(Brand.dp(ctx.context, 8f), 0, 0, 0)
        credit.addView(company)
        page.add(credit)
        return page.root
    }
}
