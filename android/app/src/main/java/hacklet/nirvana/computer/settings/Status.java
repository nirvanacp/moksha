package hacklet.nirvana.computer.settings;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import hacklet.nirvana.computer.R;

/**
 * Status marks: pills, count and corner badges, dots, the status chip and notes (banners and
 * callouts), and the "Preview" marker. Every mark carries text, so colour is never the only signal.
 */
public final class Status {
    private Status() {}

    /** Pill tones (plan 5.1). */
    public enum Tone {
        /** Verified, Passing, Running, Signed in, Current, OK. */
        GREEN(Brand.PILL_GREEN_BG, Brand.PILL_GREEN_FG, Brand.DOT_GREEN),
        /** Failing, Withdrawn, error, bug. */
        RED(Brand.PILL_RED_BG, Brand.PILL_RED_FG, Brand.DOT_RED),
        /** Pre-release, Sign in, Migration, Beta. */
        AMBER(Brand.PILL_AMBER_BG, Brand.PILL_AMBER_FG, Brand.DOT_AMBER),
        /** Update, New, Primary, Available. */
        BLUE(Brand.PILL_BLUE_BG, Brand.PILL_BLUE_FG, Brand.DOT_BLUE),
        /** Dev build, Branch, PR, from Assistant. */
        PURPLE(Brand.PILL_PURPLE_BG, Brand.PILL_PURPLE_FG, Brand.TILE_ASSISTANT),
        /** Stopped, Preview, default. */
        GRAY(Brand.PILL_GRAY_BG, Brand.PILL_GRAY_FG, Brand.DOT_GRAY);

        public int background, foreground, dot;

        Tone(int background, int foreground, int dot) { set(background, foreground, dot); }

        void set(int background, int foreground, int dot) { this.background = background; this.foreground = foreground; this.dot = dot; }
    }

    /** Note kinds: blue information, amber warning, red error, gray neutral (offline). */
    public enum Note {
        INFO(Brand.NOTE_INFO_BG, Brand.NOTE_INFO_FG, R.drawable.ns_info),
        WARN(Brand.NOTE_WARN_BG, Brand.NOTE_WARN_FG, R.drawable.ns_warning),
        ERROR(Brand.NOTE_ERROR_BG, Brand.NOTE_ERROR_FG, R.drawable.ns_warning),
        GRAY(Brand.PILL_GRAY_BG, Brand.INK, R.drawable.ns_info);

        public int background, foreground;
        public final int icon;

        Note(int background, int foreground, int icon) { this.background = background; this.foreground = foreground; this.icon = icon; }
    }

    /** Re-reads the tones and notes from the current {@link Brand} theme. */
    static void reload() {
        Tone.GREEN.set(Brand.PILL_GREEN_BG, Brand.PILL_GREEN_FG, Brand.DOT_GREEN);
        Tone.RED.set(Brand.PILL_RED_BG, Brand.PILL_RED_FG, Brand.DOT_RED);
        Tone.AMBER.set(Brand.PILL_AMBER_BG, Brand.PILL_AMBER_FG, Brand.DOT_AMBER);
        Tone.BLUE.set(Brand.PILL_BLUE_BG, Brand.PILL_BLUE_FG, Brand.DOT_BLUE);
        Tone.PURPLE.set(Brand.PILL_PURPLE_BG, Brand.PILL_PURPLE_FG, Brand.TILE_ASSISTANT);
        Tone.GRAY.set(Brand.PILL_GRAY_BG, Brand.PILL_GRAY_FG, Brand.DOT_GRAY);
        note(Note.INFO, Brand.NOTE_INFO_BG, Brand.NOTE_INFO_FG);
        note(Note.WARN, Brand.NOTE_WARN_BG, Brand.NOTE_WARN_FG);
        note(Note.ERROR, Brand.NOTE_ERROR_BG, Brand.NOTE_ERROR_FG);
        note(Note.GRAY, Brand.PILL_GRAY_BG, Brand.INK);
    }

    private static void note(Note note, int background, int foreground) { note.background = background; note.foreground = foreground; }

    // -----------------------------------------------------------------------------------------
    // Pills

    /** A status pill: text on a tinted, fully rounded background. */
    public static TextView pill(Context context, String text, Tone tone) {
        TextView pill = Brand.text(context, text, Brand.Style.LABEL, tone.foreground);
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setPadding(Brand.dp(context, 9), Brand.dp(context, 3), Brand.dp(context, 9), Brand.dp(context, 3));
        pill.setBackground(Brand.pill(tone.background));
        return pill;
    }

    /** A pill with a leading dot ("● Running"). */
    public static TextView dotPill(Context context, String text, Tone tone) {
        TextView pill = pill(context, text, tone);
        int size = Brand.dp(context, 6);
        android.graphics.drawable.GradientDrawable dot = Brand.oval(tone.dot);
        dot.setSize(size, size);
        pill.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        pill.setCompoundDrawablePadding(Brand.dp(context, 5));
        return pill;
    }

    /** A pill with a leading 12 dp line icon (check, close, clock). */
    public static TextView iconPill(Context context, String text, Tone tone, int icon) {
        TextView pill = pill(context, text, tone);
        android.graphics.drawable.Drawable drawable = context.getDrawable(icon);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(tone.foreground);
            int size = Brand.dp(context, 12);
            drawable.setBounds(0, 0, size, size);
            pill.setCompoundDrawablesRelative(drawable, null, null, null);
            pill.setCompoundDrawablePadding(Brand.dp(context, 4));
        }
        return pill;
    }

    /** A monospace error-code pill, "NOT_FOUND". */
    public static TextView codePill(Context context, String code) {
        TextView pill = pill(context, code, Tone.RED);
        Brand.style(pill, Brand.Style.MONO_MEDIUM, Tone.RED.foreground);
        pill.setPadding(Brand.dp(context, 7), Brand.dp(context, 2), Brand.dp(context, 7), Brand.dp(context, 2));
        pill.setBackground(Brand.rounded(context, Tone.RED.background, 6));
        return pill;
    }

    /** Log type pills: INPUT, SNAPSHOT, NAV, SERVELET, HOST, CONSOLE. */
    public static TextView typePill(Context context, String type) {
        Tone tone;
        switch (type == null ? "" : type.toUpperCase()) {
            case "INPUT": tone = Tone.BLUE; break;
            case "SNAPSHOT": tone = Tone.GREEN; break;
            case "NAV": tone = Tone.PURPLE; break;
            case "SERVELET": tone = Tone.AMBER; break;
            case "HOST": case "ERROR": tone = Tone.RED; break;
            default: tone = Tone.GRAY; break;
        }
        TextView pill = pill(context, type == null ? "" : type.toUpperCase(), tone);
        Brand.style(pill, Brand.Style.MONO_MEDIUM, tone.foreground);
        pill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
        pill.setPadding(Brand.dp(context, 6), Brand.dp(context, 1), Brand.dp(context, 6), Brand.dp(context, 1));
        pill.setBackground(Brand.rounded(context, tone.background, 5));
        return pill;
    }

    /** The gray "Preview" marker for sample data. */
    public static TextView preview(Context context) {
        TextView pill = pill(context, "Preview", Tone.GRAY);
        pill.setContentDescription("Preview, sample data");
        return pill;
    }

    // -----------------------------------------------------------------------------------------
    // Badges and dots

    /** A red numeric badge for icons, tabs and chips; "99+" over 99. */
    public static TextView badge(Context context, int count) {
        TextView badge = Brand.text(context, count > 99 ? "99+" : String.valueOf(count), Brand.Style.LABEL, Brand.dark() ? Brand.PAGE : Color.WHITE);
        badge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setGravity(Gravity.CENTER);
        badge.setSingleLine(true);
        int min = Brand.dp(context, 18);
        badge.setMinWidth(min);
        badge.setMinHeight(min);
        badge.setPadding(Brand.dp(context, 5), 0, Brand.dp(context, 5), 0);
        badge.setBackground(Brand.pill(Brand.BRICK));
        badge.setContentDescription(count == 1 ? "1 new" : count + " new");
        return badge;
    }

    /** A small round corner badge for grid tiles: a white ring around a coloured disc with a glyph. */
    public static View cornerBadge(Context context, int color, int icon, String description) {
        FrameLayout badge = new FrameLayout(context);
        android.graphics.drawable.GradientDrawable shape = Brand.oval(color);
        shape.setStroke(Brand.dp(context, 2), Brand.CARD);
        badge.setBackground(shape);
        if (icon != 0) {
            ImageView glyph = Brand.icon(context, icon, Color.WHITE);
            int size = Brand.dp(context, 11);
            badge.addView(glyph, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        }
        badge.setContentDescription(description);
        return badge;
    }

    /** A status dot; {@code description} is spoken, since a dot alone carries no text. */
    public static View dot(Context context, int color, int sizeDp, String description) {
        View dot = new View(context);
        dot.setBackground(Brand.oval(color));
        dot.setLayoutParams(new LinearLayout.LayoutParams(Brand.dp(context, sizeDp), Brand.dp(context, sizeDp)));
        if (description != null) dot.setContentDescription(description);
        else dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    /** A status chip with a dot, "● Runtime healthy · Moksha 0.3.1", on white with a hairline border. */
    public static LinearLayout statusChip(Context context, String text, int dotColor, Runnable click) {
        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(Brand.dp(context, 12), Brand.dp(context, 6), Brand.dp(context, 14), Brand.dp(context, 6));
        android.graphics.drawable.GradientDrawable shape = Brand.pill(Brand.CARD);
        shape.setStroke(Brand.hairline(context) * 2, Brand.LINE);
        chip.setBackground(click == null ? shape : Brand.pressable(context, shape, 999));
        View dot = dot(context, dotColor, 8, null);
        LinearLayout.LayoutParams dotLayout = new LinearLayout.LayoutParams(Brand.dp(context, 8), Brand.dp(context, 8));
        dotLayout.setMarginEnd(Brand.dp(context, 8));
        chip.addView(dot, dotLayout);
        chip.addView(Brand.text(context, text, Brand.Style.SUBTITLE, Brand.INK));
        chip.setContentDescription(text);
        if (click != null) {
            chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
            chip.setOnClickListener(v -> click.run());
        }
        return chip;
    }

    // -----------------------------------------------------------------------------------------
    // Notes

    /**
     * A note (banner or callout): icon, an optional bold lead-in, and body text, on the kind's tint.
     * Used for warnings, information, errors and the offline and rate-limited states.
     */
    public static LinearLayout note(Context context, Note kind, String lead, CharSequence body) {
        return note(context, kind, kind.icon, lead, body);
    }

    public static LinearLayout note(Context context, Note kind, int icon, String lead, CharSequence body) {
        LinearLayout note = new LinearLayout(context);
        note.setOrientation(LinearLayout.HORIZONTAL);
        int pad = Brand.dp(context, 14);
        note.setPadding(pad, Brand.dp(context, 12), pad, Brand.dp(context, 12));
        note.setBackground(Brand.rounded(context, kind.background, 12));
        if (icon != 0) {
            ImageView glyph = Brand.icon(context, icon, kind.foreground);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 20), Brand.dp(context, 20));
            layout.setMarginEnd(Brand.dp(context, 10));
            layout.topMargin = Brand.dp(context, 1);
            note.addView(glyph, layout);
        }
        SpannableStringBuilder text = new SpannableStringBuilder();
        if (lead != null && !lead.isEmpty()) {
            text.append(lead);
            text.setSpan(Brand.weight(context, 700), 0, lead.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (body != null && body.length() > 0) text.append(' ');
        }
        if (body != null) text.append(body);
        TextView label = Brand.text(context, text, Brand.Style.SUBTITLE, kind.foreground);
        label.setLineSpacing(0, 1f);
        if (android.os.Build.VERSION.SDK_INT >= 28) label.setLineHeight(Brand.sp(context, 18));
        note.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        note.setFocusable(true);
        note.setContentDescription(text.toString());
        return note;
    }
}
