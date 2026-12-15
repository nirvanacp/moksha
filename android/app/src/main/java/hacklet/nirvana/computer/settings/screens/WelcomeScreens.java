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
import hacklet.nirvana.computer.settings.Visuals;

/**
 * The first-run Welcome (PRD 6.1), shown once as a modal. Signing in is optional and opens the
 * sign-in preview; finishing either way sets {@code settings:welcomed}.
 */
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
        head.setPadding(side, Brand.dp(ctx.context, 24), side, Brand.dp(ctx.context, 8));
        int tile = Brand.dp(ctx.context, 96);
        head.addView(Visuals.sectionTile(ctx.context, R.drawable.ns_wheel, Brand.ACCENT, 96), new LinearLayout.LayoutParams(tile, tile));
        TextView title = Brand.heading(ctx.context, "Your websites, as apps you design", Brand.Style.HEADLINE);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Brand.dp(ctx.context, 24), 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView body = Brand.text(ctx.context,
            "Moksha runs and manages applets: phone screens built on the sites you already use.",
            Brand.Style.BODY, Brand.MUTED);
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, Brand.dp(ctx.context, 10), 0, 0);
        head.addView(body, new LinearLayout.LayoutParams(-1, -2));
        page.add(head);

        Kit.Card features = page.card();
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_phone, Brand.TILE_APPLETS).title("Native screens over the real site")
            .subtitle("Applets use your own sign-in, in your own sessions").subtitleLines(2).build());
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_code, Brand.TILE_DEVELOPER).title("Build your own with a coding agent")
            .subtitle("Every applet is a repository you can fork and change").subtitleLines(2).build());
        features.add(new Kit.Row(ctx.context).tile(R.drawable.ns_shield, Brand.TILE_SITES).title("Your data stays on this phone")
            .subtitle("No account needed; nothing is sent unless you share it").subtitleLines(2).build());

        page.inset(Controls.gold(ctx.context, "Get started", done), 24);
        page.inset(Controls.text(ctx.context, "Sign in with GitHub or GitLab (optional)", () -> {
            done.run();
            ctx.push(Route.Name.SignIn);
        }), 6);
        page.column.addView(Kit.space(ctx.context, 24));
        return page.root;
    }
}
