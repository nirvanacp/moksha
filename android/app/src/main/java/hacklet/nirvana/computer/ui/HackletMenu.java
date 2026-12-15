package hacklet.nirvana.computer.ui;

import android.graphics.Color;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/**
 * The Moksha menu over an applet (S18, S18b): a dark header naming the applet and the page it
 * is on, then Home, Reload, View website (or, while a website is revealed, Open in browser and
 * Copy link), Service connections when the applet declares any, and Applet info.
 */
public final class HackletMenu {
    public enum Action { HOME, RELOAD, VIEW_WEBSITE, OPEN_IN_BROWSER, COPY_LINK, SERVICES, INFO, REPORT }

    public interface Listener { void onMenuAction(Action action); }

    private HackletMenu() {}

    /** `entry` is the applet's launcher entry, or null; `url` the page shown or behind the applet. */
    public static void show(Ui ui, String name, org.json.JSONObject entry, String url, boolean websiteRevealed, Listener listener) {
        Tokens t = ui.tokens;
        BottomSheetDialog dialog = new BottomSheetDialog(hacklet.nirvana.computer.settings.Brand.themed(ui.activity));
        LinearLayout column = ui.column();
        column.setBackgroundColor(t.surface);

        LinearLayout header = new LinearLayout(ui.activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(t.chrome);
        header.setPadding(t.dp(20), t.dp(20), t.dp(20), t.dp(18));
        header.addView(t.appletTile(name, entry == null ? null : Ui.str(entry, "accent"), entry == null ? null : Ui.str(entry, "icon"), 44, false, false), new LinearLayout.LayoutParams(t.dp(44), t.dp(44)));
        LinearLayout text = ui.column();
        String version = entry == null ? null : Ui.str(entry, "version");
        TextView title = t.text(name + (version != null ? "  " + version : ""), Tokens.Type.TITLE_MEDIUM, t.onChrome);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        text.addView(title);
        String host = url == null ? null : Uri.parse(url).getHost();
        if (host != null) {
            LinearLayout line = new LinearLayout(ui.activity);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(t.icon(R.drawable.ic_lock, t.onChromeVariant), new LinearLayout.LayoutParams(t.dp(14), t.dp(14)));
            TextView site = t.text(host, Tokens.Type.BODY_MEDIUM, t.onChromeVariant);
            site.setSingleLine(true);
            site.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
            layout.setMarginStart(t.dp(6));
            line.addView(site, layout);
            text.addView(line);
        }
        LinearLayout.LayoutParams textLayout = new LinearLayout.LayoutParams(0, -2, 1);
        textLayout.setMarginStart(t.dp(14));
        header.addView(text, textLayout);
        header.addView(t.text("HACKLET", Tokens.Type.SECTION, t.onChromeVariant));
        column.addView(header);

        column.addView(row(ui, dialog, listener, R.drawable.ic_home, "Open Moksha", null, Action.HOME));
        column.addView(row(ui, dialog, listener, R.drawable.ic_reload, "Reload " + name, null, Action.RELOAD));
        if (websiteRevealed) {
            column.addView(row(ui, dialog, listener, R.drawable.ic_open_in_browser, "Open in browser", null, Action.OPEN_IN_BROWSER));
            column.addView(row(ui, dialog, listener, R.drawable.ic_link, "Copy link", null, Action.COPY_LINK));
        } else {
            column.addView(row(ui, dialog, listener, R.drawable.ic_website, "View website", host == null ? null : "Show " + host + " itself", Action.VIEW_WEBSITE));
        }
        View divider = t.divider();
        LinearLayout.LayoutParams dividerLayout = new LinearLayout.LayoutParams(-1, Math.max(1, t.dp(1)));
        dividerLayout.setMargins(t.dp(20), t.dp(4), t.dp(20), t.dp(4));
        column.addView(divider, dividerLayout);
        if (entry != null && entry.has("services")) {
            column.addView(row(ui, dialog, listener, R.drawable.ic_services, "Service connections", null, Action.SERVICES));
        }
        column.addView(row(ui, dialog, listener, R.drawable.ic_info, "Applet info", "Version, sites, data and removal", Action.INFO));
        column.addView(row(ui, dialog, listener, R.drawable.ns_bug, "Report a problem", "Draft an issue for this applet's repository", Action.REPORT));
        View bottom = new View(ui.activity);
        column.addView(bottom, new LinearLayout.LayoutParams(1, t.dp(12)));

        android.widget.ScrollView scroll = new android.widget.ScrollView(ui.activity);
        scroll.addView(column);
        dialog.setContentView(scroll);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }

    private static View row(Ui ui, BottomSheetDialog dialog, Listener listener, int icon, String label, String detail, Action action) {
        Tokens t = ui.tokens;
        return t.row(icon, label, detail, null, false, t.onSurface, () -> {
            dialog.dismiss();
            listener.onMenuAction(action);
        });
    }

    /** The floating Moksha button: a light surface behind the wheel for contrast over applets in a 48 dp target. */
    public static View button(Tokens t, Runnable click) {
        android.widget.ImageView mark = new android.widget.ImageView(t.context());
        mark.setImageResource(R.drawable.ic_hacklet_mark);
        mark.setImageTintList(android.content.res.ColorStateList.valueOf(Brand.ACCENT));
        mark.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int inset = t.dp(7);
        mark.setPadding(inset, inset, inset, inset);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(Brand.PAGE);
        circle.setStroke(Math.max(1, t.dp(1.5f)), hacklet.nirvana.computer.settings.Brand.alpha(hacklet.nirvana.computer.settings.Brand.ACCENT, 0.14f));
        android.widget.FrameLayout target = new android.widget.FrameLayout(t.context());
        target.addView(mark, new android.widget.FrameLayout.LayoutParams(t.dp(36), t.dp(36), Gravity.CENTER));
        mark.setBackground(circle);
        target.setContentDescription("Moksha menu");
        target.setClickable(true);
        target.setFocusable(true);
        target.setBackground(t.pressable(Color.TRANSPARENT, 24, 24));
        target.setOnClickListener(v -> click.run());
        target.setElevation(t.dp(4));
        return target;
    }

    /** The button's look while a website is revealed (light on the dark bar) or over the applet. */
    public static void tint(View button, Tokens t, boolean revealed) {
        android.widget.ImageView mark = (android.widget.ImageView) ((android.widget.FrameLayout) button).getChildAt(0);
        android.graphics.drawable.GradientDrawable circle = (android.graphics.drawable.GradientDrawable) mark.getBackground();
        circle.setColor(revealed ? Color.TRANSPARENT : Brand.PAGE);
        mark.setImageTintList(android.content.res.ColorStateList.valueOf(revealed ? t.onChrome : Brand.ACCENT));
    }
}
