package computer.nirvana.moksha.settings;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The bottom tab bar: five tabs, each an outline icon over a label. White at 94% with a hairline
 * top border; the active tab gets an {@code ACCENT_TINT} pill behind its icon and an
 * {@code ACCENT} label. Tabs carry an optional red count badge. Each tab is a selectable
 * accessibility item ("Applets, tab, 2 of 5, selected, 2 updates").
 */
public final class TabBar extends LinearLayout {
    private final Map<Nav.Tab, Item> items = new EnumMap<>(Nav.Tab.class);
    private final Map<Nav.Tab, Integer> badges = new EnumMap<>(Nav.Tab.class);
    private Nav.Tab selected;

    private static final class Item {
        LinearLayout root;
        FrameLayout pill;
        ImageView icon;
        TextView label;
        TextView badge;
    }

    public TabBar(Context context, Consumer<Nav.Tab> select) {
        super(context);
        setOrientation(HORIZONTAL);
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(Brand.TAB_BAR);
        GradientDrawable line = new GradientDrawable();
        line.setColor(Brand.LINE);
        LayerDrawable background = new LayerDrawable(new android.graphics.drawable.Drawable[] {line, fill});
        background.setLayerInset(1, 0, Math.max(1, Brand.hairline(context)), 0, 0);
        setBackground(background);
        setPadding(Brand.dp(context, 4), Brand.dp(context, 6), Brand.dp(context, 4), Brand.dp(context, 6));
        Nav.Tab[] tabs = Nav.Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            Nav.Tab tab = tabs[i];
            Item item = item(context, tab);
            item.root.setOnClickListener(v -> select.accept(tab));
            items.put(tab, item);
            addView(item.root, new LayoutParams(0, -2, 1));
        }
    }

    private Item item(Context context, Nav.Tab tab) {
        Item item = new Item();
        item.root = new LinearLayout(context);
        item.root.setOrientation(VERTICAL);
        item.root.setGravity(Gravity.CENTER_HORIZONTAL);
        item.root.setMinimumHeight(Brand.dp(context, 52));
        item.root.setBackground(Brand.pressable(context, Brand.rounded(context, 0x00000000, 12), 12));
        FrameLayout holder = new FrameLayout(context);
        item.pill = new FrameLayout(context);
        item.icon = Brand.icon(context, tab.icon, Brand.MUTED);
        item.pill.addView(item.icon, new FrameLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22), Gravity.CENTER));
        holder.addView(item.pill, new FrameLayout.LayoutParams(Brand.dp(context, 56), Brand.dp(context, 30), Gravity.CENTER));
        item.badge = new TextView(context);
        item.badge.setVisibility(GONE);
        FrameLayout.LayoutParams badgeLayout = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        holder.addView(item.badge, badgeLayout);
        item.root.addView(holder, new LinearLayout.LayoutParams(Brand.dp(context, 64), Brand.dp(context, 32)));
        item.label = Brand.text(context, tab.label, Brand.Style.TAB, Brand.MUTED);
        item.label.setSingleLine(true);
        // Five labels share the bar: past 1.3x font scale "Assistant" no longer fits, and each tab's description reads its full name.
        float scale = Math.min(context.getResources().getConfiguration().fontScale, 1.3f);
        item.label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, Brand.Style.TAB.size * scale);
        item.label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        item.label.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(-1, -2);
        labelLayout.topMargin = Brand.dp(context, 2);
        item.root.addView(item.label, labelLayout);
        item.root.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        holder.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        item.label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return item;
    }

    /** Marks the active tab. */
    public void select(Nav.Tab tab) {
        selected = tab;
        for (Map.Entry<Nav.Tab, Item> entry : items.entrySet()) {
            Item item = entry.getValue();
            boolean on = entry.getKey() == tab;
            item.pill.setBackground(on ? Brand.pill(Brand.ACCENT_TINT) : null);
            item.icon.setImageTintList(android.content.res.ColorStateList.valueOf(on ? Brand.ACCENT : Brand.MUTED));
            item.label.setTextColor(on ? Brand.ACCENT : Brand.MUTED);
            item.root.setSelected(on);
            describe(entry.getKey());
        }
    }

    /** Sets a tab's badge count; 0 hides it. */
    public void badge(Nav.Tab tab, int count, String meaning) {
        Item item = items.get(tab);
        Integer old = badges.get(tab);
        if (old != null && old == count) return;
        badges.put(tab, count);
        FrameLayout holder = (FrameLayout) item.badge.getParent();
        int index = holder.indexOfChild(item.badge);
        holder.removeView(item.badge);
        if (count > 0) {
            item.badge = Status.badge(getContext(), count);
            item.badge.setTag(meaning);
        } else {
            item.badge = new TextView(getContext());
            item.badge.setVisibility(GONE);
        }
        item.badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        holder.addView(item.badge, index, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        describe(tab);
    }

    private void describe(Nav.Tab tab) {
        Item item = items.get(tab);
        Integer count = badges.get(tab);
        StringBuilder text = new StringBuilder(tab.label).append(", tab, ").append(tab.ordinal() + 1).append(" of ").append(Nav.Tab.values().length);
        if (count != null && count > 0) {
            Object meaning = item.badge.getTag();
            text.append(", ").append(count).append(' ').append(meaning == null ? "new" : meaning);
        }
        item.root.setContentDescription(text);
        Controls.stateDescription(item.root, tab == selected ? "Selected" : null);
    }
}
