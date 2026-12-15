package hacklet.nirvana.computer.settings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;
import hacklet.nirvana.computer.AppletIcons;
import hacklet.nirvana.computer.R;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Data visuals and decorated surfaces: applet and section tiles, tile stacks, the meter, the
 * storage summary, the applet tile grid, stat cards, the ember banner, timelines and numbered
 * steps, code blocks, the env grid, the device code, chat bubbles, rich text and the page
 * indicator.
 */
public final class Visuals {
    private Visuals() {}

    // -----------------------------------------------------------------------------------------
    // Tiles

    /** The tile radius for a size: the plan's 8/11/16/19 dp steps, about a quarter otherwise. */
    public static float radius(int sizeDp) {
        if (sizeDp == Brand.TILE_ROW) return Brand.TILE_ROW_RADIUS;
        if (sizeDp == Brand.TILE_LIST) return Brand.TILE_LIST_RADIUS;
        if (sizeDp == Brand.TILE_GRID) return Brand.TILE_GRID_RADIUS;
        if (sizeDp == Brand.TILE_HERO) return Brand.TILE_HERO_RADIUS;
        return Math.max(4, sizeDp * 0.26f);
    }

    /** A section tile: a line glyph in {@code color} on a soft tint of it. */
    public static FrameLayout sectionTile(Context context, int icon, int color, int sizeDp) {
        FrameLayout tile = new FrameLayout(context);
        tile.setBackground(Brand.rounded(context, Brand.tileTint(color), radius(sizeDp)));
        int size = Math.round(sizeDp * 0.58f);
        tile.addView(Brand.icon(context, icon, color), new FrameLayout.LayoutParams(Brand.dp(context, size), Brand.dp(context, size), Gravity.CENTER));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tile;
    }

    /** A light tinted tile with a Cardinal glyph, for "+" (add) and pin rows. */
    public static FrameLayout plusTile(Context context, int sizeDp, int icon) {
        FrameLayout tile = new FrameLayout(context);
        tile.setBackground(Brand.rounded(context, Brand.ACCENT_TINT, radius(sizeDp)));
        int size = Math.round(sizeDp * 0.6f);
        tile.addView(Brand.icon(context, icon, Brand.ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, size), Brand.dp(context, size), Gravity.CENTER));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tile;
    }

    /** Up to two letters for an applet: the first letters of its first two words, or its first two letters. */
    public static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        List<String> words = new ArrayList<>();
        for (String word : name.trim().split("[\\s_-]+")) if (!word.isEmpty()) words.add(word);
        if (words.isEmpty()) return "?";
        StringBuilder result = new StringBuilder();
        if (words.size() >= 2) {
            result.appendCodePoint(words.get(0).codePointAt(0)).appendCodePoint(words.get(1).codePointAt(0));
            return result.toString().toUpperCase(Locale.ROOT);
        }
        String word = words.get(0);
        if (word.codePointCount(0, word.length()) == 1) return word.toUpperCase(Locale.ROOT);
        return word.substring(0, word.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
    }

    /** A letter tile: white letters on a colour, as preview applets and avatars use. */
    public static TextView letterTile(Context context, String letters, int color, int sizeDp) {
        TextView tile = new TextView(context);
        tile.setText(letters);
        tile.setTypeface(Brand.manrope(context, 700));
        tile.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(8, sizeDp * (letters.length() > 1 ? 0.36f : 0.44f)));
        tile.setTextColor(Color.WHITE);
        tile.setGravity(Gravity.CENTER);
        tile.setIncludeFontPadding(false);
        tile.setBackground(Brand.rounded(context, color, radius(sizeDp)));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tile;
    }

    /**
     * An applet's tile: its icon on its accent, as the launcher shows it, or its letter on its
     * accent. {@code dashed} marks a dev build, {@code faded} one that can't run.
     */
    public static View appletTile(Context context, String name, String accent, String iconPath, int sizeDp, boolean dashed, boolean faded) {
        float radius = Brand.dp(context, radius(sizeDp));
        View tile;
        Bitmap bitmap = iconPath == null ? null : AppletIcons.decode(iconPath);
        if (bitmap != null) {
            ImageView image = new ImageView(context);
            image.setImageBitmap(AppletIcons.visible(name, accent, iconPath));
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            image.setClipToOutline(true);
            tile = image;
        } else {
            tile = letterTile(context, initials(name), AppletIcons.accentColor(accent), sizeDp);
        }
        if (dashed) {
            FrameLayout frame = new FrameLayout(context);
            frame.addView(tile, new FrameLayout.LayoutParams(-1, -1));
            View ring = new View(context);
            ring.setBackground(Brand.outlined(context, Color.TRANSPARENT, Brand.PILL_PURPLE_FG, radius(sizeDp), true));
            frame.addView(ring, new FrameLayout.LayoutParams(-1, -1));
            tile = frame;
        }
        if (faded) tile.setAlpha(0.45f);
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tile;
    }

    /** Overlapping mini tiles, as the update banner and avatar stacks show them (20 dp by default). */
    public static LinearLayout tileStack(Context context, List<View> tiles, int sizeDp, int max) {
        LinearLayout stack = Kit.horizontal(context);
        int shown = Math.min(tiles.size(), max);
        for (int i = 0; i < shown; i++) {
            View tile = tiles.get(i);
            FrameLayout ring = new FrameLayout(context);
            int pad = Brand.dp(context, 1.5f);
            ring.setPadding(pad, pad, pad, pad);
            ring.setBackground(Brand.rounded(context, Brand.CARD, radius(sizeDp) + 1.5f));
            ring.addView(tile, new FrameLayout.LayoutParams(-1, -1));
            int size = Brand.dp(context, sizeDp) + 2 * pad;
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(size, size);
            if (i > 0) layout.setMarginStart(-Brand.dp(context, sizeDp * 0.3f));
            ring.setTranslationZ(shown - i);
            stack.addView(ring, layout);
        }
        if (tiles.size() > shown) {
            TextView more = Brand.text(context, "+" + (tiles.size() - shown), Brand.Style.LABEL, Brand.INK);
            more.setPadding(Brand.dp(context, 6), 0, 0, 0);
            stack.addView(more);
        }
        stack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return stack;
    }

    // -----------------------------------------------------------------------------------------
    // Meter and storage

    /** A thin rounded bar filled to {@code fraction} (0 to 1). */
    public static View bar(Context context, float fraction, int color, int heightDp) {
        FrameLayout track = new FrameLayout(context);
        track.setBackground(Brand.rounded(context, Brand.FIELD, heightDp / 2f));
        View fill = new View(context);
        fill.setBackground(Brand.rounded(context, color, heightDp / 2f));
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        float clamped = Math.max(0, Math.min(1, fraction));
        track.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = Math.round((r - l) * clamped);
            if (fill.getLayoutParams().width != width) {
                fill.getLayoutParams().width = width;
                fill.post(fill::requestLayout);
            }
        });
        track.setLayoutParams(new LinearLayout.LayoutParams(-1, Brand.dp(context, heightDp)));
        return track;
    }

    /** A meter: label, "x / y" value, and a thin progress bar. {@code description} is spoken. */
    public static LinearLayout meter(Context context, String label, String value, float fraction, int color, String description) {
        LinearLayout meter = Kit.vertical(context);
        LinearLayout head = Kit.horizontal(context);
        head.addView(Brand.text(context, label, Brand.Style.ROW_TITLE, Brand.INK), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Brand.text(context, value, Brand.Style.VALUE, Brand.MUTED));
        meter.addView(head);
        View bar = bar(context, fraction, color, 6);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, Brand.dp(context, 6));
        layout.topMargin = Brand.dp(context, 8);
        meter.addView(bar, layout);
        hideChildren(meter);
        meter.setFocusable(true);
        meter.setContentDescription(description != null ? description : label + ", " + value);
        return meter;
    }

    /** One segment of the stacked storage bar and its legend entry. */
    public static final class Segment {
        public final String label, value;
        public final float amount;
        public final int color;

        public Segment(String label, String value, float amount, int color) {
            this.label = label; this.value = value; this.amount = amount; this.color = color;
        }
    }

    /** Segment colours, in order, for applets in the storage bar. */
    public static int[] segmentColors() {
        return new int[] {Brand.ACCENT, Brand.TILE_LOGS, Brand.GOLD, Brand.TILE_SERVELETS, Brand.DOT_BLUE, Brand.TILE_ASSISTANT, Brand.TILE_STORAGE};
    }

    /**
     * The storage summary: a big value with a unit caption, a multi-segment stacked bar and a
     * two-column dot legend with values.
     */
    public static LinearLayout storageSummary(Context context, String value, String unit, String caption, List<Segment> segments) {
        LinearLayout summary = Kit.vertical(context);
        LinearLayout big = Kit.horizontal(context);
        big.setGravity(Gravity.BOTTOM);
        big.addView(Brand.text(context, value, Brand.Style.STAT, Brand.INK));
        if (unit != null) {
            TextView unitView = Brand.text(context, unit, Brand.Style.VALUE, Brand.MUTED);
            unitView.setPadding(Brand.dp(context, 6), 0, 0, Brand.dp(context, 3));
            big.addView(unitView);
        }
        summary.addView(big);
        if (caption != null) summary.addView(Brand.text(context, caption, Brand.Style.SUBTITLE, Brand.MUTED));
        StringBuilder spoken = new StringBuilder(value + (unit == null ? "" : " " + unit) + (caption == null ? "" : ", " + caption));
        if (segments != null && !segments.isEmpty()) {
            LinearLayout bar = Kit.horizontal(context);
            bar.setBackground(Brand.rounded(context, Brand.FIELD, 5));
            bar.setClipToOutline(true);
            float total = 0;
            for (Segment segment : segments) total += Math.max(0, segment.amount);
            for (int i = 0; i < segments.size(); i++) {
                Segment segment = segments.get(i);
                View part = new View(context);
                part.setBackgroundColor(segment.color);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -1, total <= 0 ? 1 : segment.amount / total);
                if (i > 0) layout.setMarginStart(Brand.dp(context, 1.5f));
                bar.addView(part, layout);
            }
            LinearLayout.LayoutParams barLayout = new LinearLayout.LayoutParams(-1, Brand.dp(context, 10));
            barLayout.topMargin = Brand.dp(context, 12);
            summary.addView(bar, barLayout);
            GridLayout legend = new GridLayout(context);
            legend.setColumnCount(2);
            for (Segment segment : segments) {
                LinearLayout item = Kit.horizontal(context);
                item.setPadding(0, Brand.dp(context, 8), Brand.dp(context, 8), 0);
                LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(Brand.dp(context, 8), Brand.dp(context, 8));
                dot.setMarginEnd(Brand.dp(context, 6));
                item.addView(Status.dot(context, segment.color, 8, null), dot);
                item.addView(Brand.lines(Brand.text(context, segment.label, Brand.Style.SUBTITLE, Brand.INK), 1), new LinearLayout.LayoutParams(0, -2, 1));
                if (segment.value != null) {
                    TextView amount = Brand.text(context, segment.value, Brand.Style.SUBTITLE, Brand.MUTED);
                    amount.setPadding(Brand.dp(context, 4), 0, 0, 0);
                    item.addView(amount);
                }
                GridLayout.LayoutParams cell = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
                cell.width = 0;
                legend.addView(item, cell);
                spoken.append(", ").append(segment.label).append(segment.value == null ? "" : " " + segment.value);
            }
            summary.addView(legend, new LinearLayout.LayoutParams(-1, -2));
        }
        hideChildren(summary);
        summary.setFocusable(true);
        summary.setContentDescription(spoken.toString());
        return summary;
    }

    // -----------------------------------------------------------------------------------------
    // Tile grid

    /** One applet in the tile grid. */
    public static final class GridTile {
        public final View tile;
        public final String label;
        /** Corner badge colour, 0 for none, and its glyph (0 for a plain dot) and meaning. */
        public final int badgeColor, badgeIcon;
        public final String badgeMeaning;
        public final Runnable click, longClick, touchDown;

        public GridTile(View tile, String label, int badgeColor, int badgeIcon, String badgeMeaning, Runnable click, Runnable longClick, Runnable touchDown) {
            this.tile = tile; this.label = label; this.badgeColor = badgeColor; this.badgeIcon = badgeIcon;
            this.badgeMeaning = badgeMeaning; this.click = click; this.longClick = longClick; this.touchDown = touchDown;
        }
    }

    /** One legend entry under the grid: a dot and its meaning. */
    public static final class Legend {
        public final int color;
        public final String label;

        public Legend(int color, String label) { this.color = color; this.label = label; }
    }

    /**
     * The home tile grid: {@code columns} columns of 60 dp tiles with names and corner badges,
     * an "Add" dashed tile at the end ({@code add} null for none) and a legend row of dots.
     */
    public static LinearLayout tileGrid(Context context, List<GridTile> tiles, int columns, String addLabel, Runnable add, List<Legend> legend) {
        LinearLayout outer = Kit.vertical(context);
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(columns);
        List<View> cells = new ArrayList<>();
        for (GridTile spec : tiles) cells.add(cell(context, spec));
        if (add != null) {
            FrameLayout plus = new FrameLayout(context);
            plus.setBackground(Brand.outlined(context, Brand.PAGE, Brand.FAINT, Brand.TILE_GRID_RADIUS, true));
            plus.addView(Brand.icon(context, R.drawable.ns_plus, Brand.ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, 26), Brand.dp(context, 26), Gravity.CENTER));
            cells.add(cell(context, new GridTile(plus, addLabel, 0, 0, null, add, null, null)));
        }
        // Weighted columns exist only where a cell is, so fill the last row to keep every column.
        while (cells.size() % columns != 0) cells.add(new android.widget.Space(context));
        for (View cell : cells) {
            GridLayout.LayoutParams layout = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            layout.width = 0;
            grid.addView(cell, layout);
        }
        outer.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        if (legend != null && !legend.isEmpty()) {
            LinearLayout row = Kit.horizontal(context);
            row.setPadding(Brand.dp(context, 4), Brand.dp(context, 10), 0, 0);
            for (Legend entry : legend) {
                LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(Brand.dp(context, 7), Brand.dp(context, 7));
                dot.setMarginEnd(Brand.dp(context, 5));
                row.addView(Status.dot(context, entry.color, 7, null), dot);
                TextView text = Brand.text(context, entry.label, Brand.Style.SUBTITLE, Brand.MUTED);
                text.setPadding(0, 0, Brand.dp(context, 12), 0);
                row.addView(text);
            }
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(context);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(row);
            outer.addView(scroll);
        }
        return outer;
    }

    private static View cell(Context context, GridTile spec) {
        LinearLayout cell = Kit.vertical(context);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(Brand.dp(context, 2), Brand.dp(context, 8), Brand.dp(context, 2), Brand.dp(context, 8));
        cell.setBackground(Brand.pressable(context, Color.TRANSPARENT, 14, 14));
        FrameLayout frame = new FrameLayout(context);
        frame.setClipChildren(false);
        int size = Brand.dp(context, Brand.TILE_GRID);
        frame.addView(spec.tile, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        if (spec.badgeColor != 0) {
            View badge = Status.cornerBadge(context, spec.badgeColor, spec.badgeIcon, spec.badgeMeaning);
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int badgeSize = Brand.dp(context, spec.badgeIcon != 0 ? 20 : 14);
            FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.TOP | Gravity.END);
            layout.setMargins(0, -Brand.dp(context, 5), -Brand.dp(context, 5), 0);
            frame.addView(badge, layout);
        }
        cell.addView(frame, new LinearLayout.LayoutParams(size + Brand.dp(context, 10), size + Brand.dp(context, 6)));
        TextView label = Brand.text(context, spec.label, Brand.Style.LABEL, Brand.INK);
        label.setTypeface(Brand.manrope(context, 500));
        label.setGravity(Gravity.CENTER);
        Brand.lines(label, 2);
        label.setPadding(0, Brand.dp(context, 4), 0, 0);
        cell.addView(label, new LinearLayout.LayoutParams(-1, -2));
        hideChildren(cell);
        spec.tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.setContentDescription(spec.badgeMeaning == null ? spec.label : spec.label + ", " + spec.badgeMeaning);
        if (spec.click != null) cell.setOnClickListener(v -> spec.click.run());
        if (spec.longClick != null) {
            cell.setOnLongClickListener(v -> { spec.longClick.run(); return true; });
            ViewCompat.replaceAccessibilityAction(cell, AccessibilityActionCompat.ACTION_LONG_CLICK,
                "Show applet details", (view, args) -> view.performLongClick());
        }
        if (spec.touchDown != null) cell.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) spec.touchDown.run();
            return false;
        });
        return cell;
    }

    // -----------------------------------------------------------------------------------------
    // Stats

    /** One stat: icon and colour, label, big number, caption. */
    public static final class Stat {
        public final int icon, color;
        public final String label, number, caption;
        public final Runnable click;

        public Stat(int icon, int color, String label, String number, String caption, Runnable click) {
            this.icon = icon; this.color = color; this.label = label; this.number = number; this.caption = caption; this.click = click;
        }
    }

    /** Stat cards in a 2-column grid: icon + label, big number, caption. */
    public static GridLayout statGrid(Context context, List<Stat> stats) {
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(2);
        int gap = Brand.dp(context, 5);
        for (int i = 0; i < stats.size(); i++) {
            Stat stat = stats.get(i);
            LinearLayout card = Kit.vertical(context);
            card.setPadding(Brand.dp(context, 14), Brand.dp(context, 12), Brand.dp(context, 14), Brand.dp(context, 12));
            card.setBackground(stat.click == null ? Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS) : Brand.pressable(context, Brand.CARD, Brand.CARD_RADIUS, Brand.CARD_RADIUS));
            LinearLayout head = Kit.horizontal(context);
            if (stat.icon != 0) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 24), Brand.dp(context, 24));
                layout.setMarginEnd(Brand.dp(context, 8));
                head.addView(sectionTile(context, stat.icon, stat.color, 24), layout);
            }
            head.addView(Brand.lines(Brand.text(context, stat.label, Brand.Style.SUBTITLE, Brand.MUTED), 1), new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(head);
            TextView number = Brand.text(context, stat.number, Brand.Style.STAT, Brand.INK);
            number.setPadding(0, Brand.dp(context, 8), 0, 0);
            card.addView(number);
            if (stat.caption != null) card.addView(Brand.lines(Brand.text(context, stat.caption, Brand.Style.SUBTITLE, Brand.MUTED), 2));
            hideChildren(card);
            card.setFocusable(true);
            card.setContentDescription(Kit.join(stat.label, stat.number, stat.caption, null));
            if (stat.click != null) card.setOnClickListener(v -> stat.click.run());
            GridLayout.LayoutParams layout = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL), GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL, 1f));
            layout.width = 0;
            layout.setMargins(i % 2 == 0 ? 0 : gap, gap, i % 2 == 0 ? gap : 0, gap);
            grid.addView(card, layout);
        }
        return grid;
    }

    /** A big number over a label, centered. */
    public static LinearLayout bigStat(Context context, String number, String label) {
        LinearLayout stat = Kit.vertical(context);
        stat.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView big = Brand.text(context, number, Brand.Style.STAT, Brand.INK);
        big.setGravity(Gravity.CENTER);
        stat.addView(big);
        TextView text = Brand.text(context, label, Brand.Style.SUBTITLE, Brand.MUTED);
        text.setGravity(Gravity.CENTER);
        stat.addView(text);
        hideChildren(stat);
        stat.setFocusable(true);
        stat.setContentDescription(number + " " + label);
        return stat;
    }

    /** Up to three stats inline in one card, with hairlines between them. */
    public static LinearLayout statRow(Context context, String[] numbers, String[] labels) {
        LinearLayout row = Kit.horizontal(context);
        row.setPadding(0, Brand.dp(context, 14), 0, Brand.dp(context, 14));
        row.setBackground(Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS));
        for (int i = 0; i < numbers.length; i++) {
            if (i > 0) {
                View line = new View(context);
                line.setBackgroundColor(Brand.LINE);
                row.addView(line, new LinearLayout.LayoutParams(Brand.hairline(context), Brand.dp(context, 36)));
            }
            LinearLayout stat = bigStat(context, numbers[i], labels[i]);
            Brand.style((TextView) stat.getChildAt(0), Brand.Style.HEADLINE, Brand.INK);
            row.addView(stat, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return row;
    }

    // -----------------------------------------------------------------------------------------
    // Ember banner

    /**
     * The ember gradient banner: optional icon tile, title, body, pill buttons, and an optional
     * trailing view (an avatar or tile stack). Drawn at 135 degrees with a scrim behind the text.
     */
    public static LinearLayout emberBanner(Context context, int icon, String title, CharSequence body, List<View> buttons, View trailing) {
        LinearLayout banner = Kit.vertical(context);
        int pad = Brand.dp(context, 18);
        banner.setPadding(pad, pad, pad, Brand.dp(context, 14));
        GradientDrawable gradient = Brand.gradient(context, Brand.EMBER, GradientDrawable.Orientation.TL_BR, 20);
        GradientDrawable scrim = Brand.gradient(context, new int[] {0x00000000, Brand.EMBER_SCRIM}, GradientDrawable.Orientation.TOP_BOTTOM, 20);
        banner.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {gradient, scrim}));
        LinearLayout head = Kit.horizontal(context);
        if (icon != 0) {
            FrameLayout tile = new FrameLayout(context);
            tile.setBackground(Brand.rounded(context, 0x33FFFFFF, 11));
            tile.addView(Brand.icon(context, icon, Color.WHITE), new FrameLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22), Gravity.CENTER));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 40), Brand.dp(context, 40));
            layout.setMarginEnd(Brand.dp(context, 12));
            head.addView(tile, layout);
        }
        TextView heading = Brand.text(context, title, Brand.Style.SHEET_TITLE, Color.WHITE);
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        head.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) head.addView(trailing);
        banner.addView(head);
        if (body != null) {
            TextView text = Brand.text(context, body, Brand.Style.BODY, Color.WHITE);
            text.setPadding(0, Brand.dp(context, 8), 0, 0);
            banner.addView(text);
        }
        if (buttons != null && !buttons.isEmpty()) {
            LinearLayout row = Kit.horizontal(context);
            row.setPadding(0, Brand.dp(context, 10), 0, 0);
            for (int i = 0; i < buttons.size(); i++) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) layout.setMarginStart(Brand.dp(context, 8));
                row.addView(buttons.get(i), layout);
            }
            banner.addView(row);
        }
        return banner;
    }

    // -----------------------------------------------------------------------------------------
    // Timeline and steps

    /** Step states in a timeline. */
    public enum StepState { DONE, ACTIVE, PENDING, FAILED }

    /** One timeline step. */
    public static final class Step {
        public final String title, detail;
        public final StepState state;

        public Step(String title, String detail, StepState state) { this.title = title; this.detail = detail; this.state = state; }
    }

    /** A vertical timeline: status circles joined by a connector line. */
    public static LinearLayout timeline(Context context, List<Step> steps) {
        LinearLayout column = Kit.vertical(context);
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            LinearLayout row = Kit.horizontal(context);
            row.setGravity(Gravity.TOP);
            LinearLayout rail = Kit.vertical(context);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout circle = new FrameLayout(context);
            int color, glyph;
            String spoken;
            switch (step.state) {
                case DONE: color = Brand.DOT_GREEN; glyph = R.drawable.ns_check; spoken = "done"; break;
                case FAILED: color = Brand.DOT_RED; glyph = R.drawable.ns_close; spoken = "failed"; break;
                case ACTIVE: color = Brand.DOT_AMBER; glyph = R.drawable.ns_clock; spoken = "in progress"; break;
                default: color = Brand.LINE; glyph = 0; spoken = "not started"; break;
            }
            GradientDrawable shape = Brand.oval(step.state == StepState.PENDING ? Brand.CARD : color);
            if (step.state == StepState.PENDING) shape.setStroke(Brand.dp(context, 1.5f), Brand.FAINT);
            circle.setBackground(shape);
            if (glyph != 0) circle.addView(Brand.icon(context, glyph, Brand.dark() ? Brand.PAGE : Color.WHITE), new FrameLayout.LayoutParams(Brand.dp(context, 13), Brand.dp(context, 13), Gravity.CENTER));
            rail.addView(circle, new LinearLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22)));
            if (i < steps.size() - 1) {
                View line = new View(context);
                line.setBackgroundColor(Brand.LINE);
                rail.addView(line, new LinearLayout.LayoutParams(Brand.dp(context, 2), 0, 1));
            }
            row.addView(rail, new LinearLayout.LayoutParams(Brand.dp(context, 22), -1));
            LinearLayout texts = Kit.vertical(context);
            texts.setPadding(Brand.dp(context, 12), Brand.dp(context, 1), 0, Brand.dp(context, 16));
            texts.addView(Brand.text(context, step.title, Brand.Style.ROW_TITLE, step.state == StepState.PENDING ? Brand.MUTED : Brand.INK));
            if (step.detail != null) texts.addView(Brand.text(context, step.detail, Brand.Style.SUBTITLE, Brand.MUTED));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            hideChildren(row);
            row.setFocusable(true);
            row.setContentDescription(Kit.join(step.title, step.detail, spoken, null));
            column.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return column;
    }

    /** A numbered step list with accent number circles. */
    public static LinearLayout numberedSteps(Context context, List<CharSequence> steps) {
        LinearLayout column = Kit.vertical(context);
        for (int i = 0; i < steps.size(); i++) {
            LinearLayout row = Kit.horizontal(context);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, i == 0 ? 0 : Brand.dp(context, 10), 0, 0);
            TextView number = Brand.text(context, String.valueOf(i + 1), Brand.Style.LABEL, Brand.ON_ACCENT);
            number.setGravity(Gravity.CENTER);
            number.setBackground(Brand.oval(Brand.ACCENT));
            row.addView(number, new LinearLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22)));
            TextView text = Brand.text(context, steps.get(i), Brand.Style.BODY, Brand.INK);
            text.setPadding(Brand.dp(context, 12), Brand.dp(context, 1), 0, 0);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            hideChildren(row);
            row.setFocusable(true);
            row.setContentDescription("Step " + (i + 1) + ", " + steps.get(i));
            column.addView(row);
        }
        return column;
    }

    // -----------------------------------------------------------------------------------------
    // Mono treatments

    /** A dark code block with a copy button. */
    public static FrameLayout codeBlock(Context context, String code, String copyLabel) {
        FrameLayout block = new FrameLayout(context);
        block.setBackground(Brand.rounded(context, Brand.dark() ? Brand.FIELD : Brand.INK, 12));
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        TextView text = Brand.text(context, code, Brand.Style.MONO, Brand.dark() ? Brand.INK : 0xFFF3EDE6);
        text.setTextIsSelectable(true);
        int pad = Brand.dp(context, 14);
        text.setPadding(pad, pad, pad, pad);
        scroll.addView(text);
        // The copy button keeps its own column, so a long line scrolls beside it, never under it.
        FrameLayout.LayoutParams scrollLayout = new FrameLayout.LayoutParams(-1, -2);
        if (copyLabel != null) scrollLayout.setMarginEnd(Brand.dp(context, 44));
        block.addView(scroll, scrollLayout);
        if (copyLabel != null) {
            FrameLayout copy = Kit.iconButton(context, R.drawable.ns_copy, "Copy " + copyLabel, 0, () -> Kit.copy(context, copyLabel, code));
            ((FrameLayout) copy.getChildAt(0)).setBackground(Brand.pressable(context, Brand.oval(0x26FFFFFF), 20));
            ((ImageView) ((FrameLayout) copy.getChildAt(0)).getChildAt(0)).setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            layout.setMargins(0, Brand.dp(context, 4), Brand.dp(context, 4), 0);
            block.addView(copy, layout);
        }
        return block;
    }

    /** An env grid: mono keys and values in two columns, on the page tint. */
    public static GridLayout envGrid(Context context, List<String[]> pairs) {
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(2);
        grid.setPadding(Brand.dp(context, 14), Brand.dp(context, 10), Brand.dp(context, 14), Brand.dp(context, 10));
        grid.setBackground(Brand.rounded(context, Brand.PAGE, 12));
        for (String[] pair : pairs) {
            TextView key = Brand.text(context, pair[0], Brand.Style.MONO, Brand.MUTED);
            key.setPadding(0, Brand.dp(context, 3), Brand.dp(context, 14), Brand.dp(context, 3));
            grid.addView(key);
            TextView value = Brand.text(context, pair[1], Brand.Style.MONO, Brand.INK);
            value.setPadding(0, Brand.dp(context, 3), 0, Brand.dp(context, 3));
            GridLayout.LayoutParams layout = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            layout.width = 0;
            grid.addView(value, layout);
        }
        return grid;
    }

    /** The large letter-spaced device code, read character by character. */
    public static TextView deviceCode(Context context, String code) {
        TextView view = Brand.text(context, code, Brand.Style.MONO_LARGE, Brand.INK);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Brand.dp(context, 16), Brand.dp(context, 18), Brand.dp(context, 16), Brand.dp(context, 18));
        view.setBackground(Brand.rounded(context, Brand.PAGE, 14));
        view.setTextIsSelectable(true);
        StringBuilder spoken = new StringBuilder("Code ");
        for (char c : code.toCharArray()) spoken.append(c == '-' ? "dash" : String.valueOf(c)).append(' ');
        view.setContentDescription(spoken.toString().trim());
        return view;
    }

    // -----------------------------------------------------------------------------------------
    // Chat and rich text

    /** A chat bubble: the user's on the right in Cardinal, the assistant's on the left in white with a "✦ Assistant" label. */
    public static LinearLayout bubble(Context context, CharSequence text, boolean user) {
        LinearLayout row = Kit.vertical(context);
        row.setGravity(user ? Gravity.END : Gravity.START);
        row.setPadding(Brand.dp(context, 16), Brand.dp(context, 4), Brand.dp(context, 16), Brand.dp(context, 4));
        if (!user) {
            TextView label = Brand.text(context, "✦ Assistant", Brand.Style.LABEL, Brand.TILE_ASSISTANT);
            label.setPadding(Brand.dp(context, 4), 0, 0, Brand.dp(context, 4));
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(label);
        }
        TextView bubble = Brand.text(context, text, Brand.Style.BODY, user ? Brand.ON_ACCENT : Brand.INK);
        int pad = Brand.dp(context, 14);
        bubble.setPadding(pad, Brand.dp(context, 10), pad, Brand.dp(context, 10));
        float r = Brand.dp(context, 18), small = Brand.dp(context, 6);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(user ? Brand.ACCENT : Brand.CARD);
        shape.setCornerRadii(user ? new float[] {r, r, r, r, small, small, r, r} : new float[] {r, r, r, r, r, r, small, small});
        bubble.setBackground(shape);
        bubble.setMaxWidth(Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.8f));
        bubble.setContentDescription((user ? "You: " : "Assistant: ") + text);
        row.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    /**
     * A document card from light Markdown: "## " subheads, "1. " numbered and "- " bulleted
     * lists, `inline code` and **bold**. Blank lines separate paragraphs.
     */
    public static LinearLayout richText(Context context, String markdown) {
        LinearLayout card = Kit.vertical(context);
        int pad = Brand.dp(context, 16);
        card.setPadding(pad, Brand.dp(context, 10), pad, pad);
        card.setBackground(Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS));
        for (String raw : markdown.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            TextView view;
            if (line.startsWith("#")) {
                view = Brand.text(context, inline(context, line.replaceFirst("^#+\\s*", "")), Brand.Style.BODY_STRONG, Brand.INK);
                androidx.core.view.ViewCompat.setAccessibilityHeading(view, true);
                view.setPadding(0, Brand.dp(context, 10), 0, Brand.dp(context, 2));
            } else if (line.matches("^\\d+[.)]\\s.*")) {
                String number = line.substring(0, line.indexOf(' '));
                view = Brand.text(context, inline(context, number + "  " + line.substring(line.indexOf(' ') + 1)), Brand.Style.BODY, Brand.INK);
                view.setPadding(Brand.dp(context, 4), Brand.dp(context, 3), 0, 0);
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                view = Brand.text(context, inline(context, "•  " + line.substring(2)), Brand.Style.BODY, Brand.INK);
                view.setPadding(Brand.dp(context, 4), Brand.dp(context, 3), 0, 0);
            } else {
                view = Brand.text(context, inline(context, line), Brand.Style.BODY, Brand.INK);
                view.setPadding(0, Brand.dp(context, 6), 0, 0);
            }
            card.addView(view);
        }
        return card;
    }

    /** Inline `code` (mono on a tint) and **bold** spans. */
    public static CharSequence inline(Context context, String text) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("**", i)) {
                int end = text.indexOf("**", i + 2);
                if (end > 0) {
                    int start = out.length();
                    out.append(text, i + 2, end);
                    out.setSpan(Brand.weight(context, 700), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (text.charAt(i) == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > 0) {
                    int start = out.length();
                    out.append(text, i + 1, end);
                    out.setSpan(new Brand.FontSpan(Brand.mono(context, 400)), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new android.text.style.BackgroundColorSpan(Brand.FIELD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            out.append(text.charAt(i));
            i++;
        }
        return out;
    }

    /** A page indicator: dots with an elongated active dot. */
    public static LinearLayout pageIndicator(Context context, int count, int active) {
        LinearLayout row = Kit.horizontal(context);
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < count; i++) {
            View dot = new View(context);
            dot.setBackground(Brand.pill(i == active ? Brand.ACCENT : Brand.LINE));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, i == active ? 20 : 7), Brand.dp(context, 7));
            if (i > 0) layout.setMarginStart(Brand.dp(context, 6));
            row.addView(dot, layout);
        }
        row.setFocusable(true);
        row.setContentDescription("Page " + (active + 1) + " of " + count);
        return row;
    }

    /** Hides a group's children from screen readers, so the group's own description speaks. */
    static void hideChildren(android.view.ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) group.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }
}
