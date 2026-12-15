package hacklet.nirvana.computer.settings;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import java.util.List;

/**
 * Bottom sheets: a white sheet with a 24 dp top radius, a drag handle, an optional title and a
 * scrolling body. {@link #actions} lists choices, {@link #confirm} asks before a destructive step.
 */
public final class Sheets {
    private Sheets() {}

    /** Shows {@code content} in a sheet titled {@code title} (null for none) and returns the dialog. */
    public static BottomSheetDialog show(Context context, String title, View content) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout column = Kit.vertical(context);
        float r = Brand.dp(context, Brand.SHEET_RADIUS);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Brand.SHEET);
        shape.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        column.setBackground(shape);
        column.addView(new BottomSheetDragHandleView(context));
        if (title != null) {
            TextView heading = Brand.text(context, title, Brand.Style.SHEET_TITLE, Brand.INK);
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
            heading.setPadding(Brand.dp(context, 20), 0, Brand.dp(context, 20), Brand.dp(context, 8));
            column.addView(heading);
        }
        ScrollView scroll = new ScrollView(context);
        scroll.setPadding(0, 0, 0, Brand.dp(context, 20));
        scroll.setClipToPadding(false);
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));
        column.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        dialog.setContentView(column);
        View parent = (View) column.getParent();
        if (parent != null) parent.setBackgroundColor(Color.TRANSPARENT);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
        return dialog;
    }

    /** One choice in an action sheet. */
    public static final class Item {
        public final int icon;
        public final String label;
        public final boolean danger;
        public final Runnable click;
        /** Set for an applet row: its tile leads the row instead of an icon. */
        String accent, iconPath;
        boolean applet;

        public Item(int icon, String label, boolean danger, Runnable click) {
            this.icon = icon; this.label = label; this.danger = danger; this.click = click;
        }

        /** A row led by the applet's own tile. */
        public static Item applet(String name, String accent, String iconPath, Runnable click) {
            Item item = new Item(0, name, false, click);
            item.applet = true; item.accent = accent; item.iconPath = iconPath;
            return item;
        }
    }

    /** An action sheet: one row per item; choosing one dismisses the sheet first. */
    public static BottomSheetDialog actions(Context context, String title, List<Item> items) {
        LinearLayout list = Kit.vertical(context);
        BottomSheetDialog[] holder = new BottomSheetDialog[1];
        boolean tiles = false;
        for (Item item : items) tiles |= item.applet;
        // With applet tiles in the list, every leading icon takes the tile's width so the labels line up.
        int lead = Brand.dp(context, tiles ? 28 : 22);
        for (Item item : items) {
            LinearLayout row = Kit.horizontal(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Brand.dp(context, 52));
            row.setPadding(Brand.dp(context, 20), 0, Brand.dp(context, 20), 0);
            row.setBackground(Brand.pressable(context, Brand.CARD, 0, 0));
            int color = item.danger ? Brand.DANGER : Brand.INK;
            if (item.applet || item.icon != 0) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(lead, lead);
                layout.setMarginEnd(Brand.dp(context, 14));
                View leading = item.applet
                    ? Visuals.appletTile(context, item.label, item.accent, item.iconPath, 28, false, false)
                    : Brand.icon(context, item.icon, item.danger ? Brand.DANGER : Brand.MUTED);
                if (!item.applet && tiles) leading.setPadding(Brand.dp(context, 3), Brand.dp(context, 3), Brand.dp(context, 3), Brand.dp(context, 3));
                row.addView(leading, layout);
            }
            row.addView(Brand.text(context, item.label, Brand.Style.ROW_TITLE, color), new LinearLayout.LayoutParams(0, -2, 1));
            Visuals.hideChildren(row);
            row.setContentDescription(item.label);
            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (item.click != null) item.click.run();
            });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        holder[0] = show(context, title, list);
        return holder[0];
    }

    /** A confirm sheet: body text, the confirming button (red when {@code danger}) and Cancel. */
    public static BottomSheetDialog confirm(Context context, String title, CharSequence body, String label, boolean danger, Runnable run) {
        LinearLayout column = Kit.vertical(context);
        column.setPadding(Brand.dp(context, 20), 0, Brand.dp(context, 20), 0);
        if (body != null) column.addView(Brand.text(context, body, Brand.Style.BODY, Brand.MUTED));
        BottomSheetDialog[] holder = new BottomSheetDialog[1];
        Runnable confirmed = () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (run != null) run.run();
        };
        View button = danger ? Controls.danger(context, label, confirmed) : Controls.primary(context, label, confirmed);
        column.addView(Controls.block(context, button, 18));
        column.addView(Controls.block(context, Controls.text(context, "Cancel", () -> { if (holder[0] != null) holder[0].dismiss(); }), 6));
        holder[0] = show(context, title, column);
        return holder[0];
    }
}
