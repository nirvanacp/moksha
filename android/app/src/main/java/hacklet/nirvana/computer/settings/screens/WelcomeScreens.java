package hacklet.nirvana.computer.settings.screens;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Controls;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;

/** First-run introduction. Skip and Get started both dismiss it permanently. */
public final class WelcomeScreens {
    private WelcomeScreens() {}

    public static View welcome(Screen ctx, Route route) {
        Runnable done = () -> {
            ctx.previews.setWelcomed(true);
            ctx.back();
        };
        ctx.title("Welcome");
        Kit.Page page = new Kit.Page(ctx.context, Kit.flowBar(ctx.context, null, null, "Skip", done));

        LinearLayout head = Kit.vertical(ctx.context);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        int side = Brand.dp(ctx.context, 28);
        head.setPadding(side, Brand.dp(ctx.context, 24), side, Brand.dp(ctx.context, 24));
        int tile = Brand.dp(ctx.context, 80);
        head.addView(Brand.icon(ctx.context, R.drawable.ns_wheel, Brand.ACCENT), new LinearLayout.LayoutParams(tile, tile));
        TextView title = Brand.heading(ctx.context, "Truly Personal Computing", Brand.Style.HEADLINE);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Brand.dp(ctx.context, 24), 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView body = Brand.text(ctx.context,
            "Vibecode your own new features into the apps that you use everyday.",
            Brand.Style.BODY, Brand.MUTED);
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, Brand.dp(ctx.context, 10), 0, 0);
        head.addView(body, new LinearLayout.LayoutParams(-1, -2));
        page.add(head);

        Kit.Card features = page.card();
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_globe, Brand.TILE_APPLETS).title("Your browser is an app store")
            .subtitle("Turn a website you use into an applet that works with your existing sign-in.").subtitleLines(3).build());
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER).title("Vibecode your own features")
            .subtitle("Tell a coding agent what you want to change, then try it on your phone.").subtitleLines(3).build());
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_branch, Brand.TILE_SITES).title("Manage work on GitHub or GitLab")
            .subtitle("Save your code in a repository, track changes and share your applet.").subtitleLines(3).build());

        View start = Controls.gold(ctx.context, "Get started", done);
        start.setMinimumWidth(Brand.dp(ctx.context, 184));
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.CENTER_HORIZONTAL;
        action.topMargin = Brand.dp(ctx.context, 28);
        page.column.addView(start, action);

        // Push the credit down on tall screens and let it scroll with the page on short ones.
        page.column.addView(Kit.space(ctx.context, 24), new LinearLayout.LayoutParams(-1, Brand.dp(ctx.context, 24), 1));
        LinearLayout credit = Kit.horizontal(ctx.context);
        credit.setGravity(Gravity.CENTER);
        int size = Brand.dp(ctx.context, 20);
        credit.addView(Brand.icon(ctx.context, R.drawable.ns_wheel, Brand.ACCENT), new LinearLayout.LayoutParams(size, size));
        TextView company = Brand.text(ctx.context, ctx.context.getString(R.string.company_name), Brand.Style.SUBTITLE, Brand.ACCENT);
        company.setPaddingRelative(Brand.dp(ctx.context, 8), 0, 0, 0);
        credit.addView(company);
        page.add(credit);
        return page.root;
    }
}
