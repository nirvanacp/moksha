package hacklet.nirvana.computer.settings;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsetsController;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.res.ResourcesCompat;
import hacklet.nirvana.computer.R;

/**
 * The Moksha theme: the website palette mapped to Settings tokens (plan section 5), the
 * Manrope and JetBrains Mono typefaces, the type scale, and the dp/sp and shape helpers every
 * component uses. The manager window is always light, so there is one palette.
 *
 * <p>Colours are plain ARGB ints. Each comment names the website token the value comes from.
 */
public final class Brand {
    private Brand() {}

    // -----------------------------------------------------------------------------------------
    // Colours (plan 5.1)

    /** {@code --sx-card}, the website's cream surface. The background of every page. */
    public static final int PAGE = 0xFFFBF7EF;
    /** {@code --sx-bg}, the website page white. Grouped cards, sheets, the tab bar base. */
    public static final int CARD = 0xFFFFFFFF;
    /** {@code --sx-fg}. Titles and row text. */
    public static final int INK = 0xFF1E1419;
    /** {@code --sx-muted}. Subtitles, values, section headers (7.6:1 on white). */
    public static final int MUTED = 0xFF5E5157;
    /** {@code --sx-faint}. Disabled text and placeholders only, never information. */
    public static final int FAINT = 0xFF978A8F;
    /** {@code --sx-line} (#3C1828 at 12%) flattened on white. 0.5 dp separators. */
    public static final int LINE = 0xFFE7E2E4;
    /** Cardinal, {@code --sx-brand}. Links, back link, primary buttons, the active tab, action rows. */
    public static final int ACCENT = 0xFF5E1A14;
    /** The website's hover Cardinal. */
    public static final int ACCENT_PRESSED = 0xFF4A140F;
    /** Cardinal at 10% on white. Secondary buttons and the active-tab pill. */
    public static final int ACCENT_TINT = 0xFFEFE8E8;
    /** The website's primary (gold) button: the one highlight call to action per screen. */
    public static final int GOLD = 0xFFD9A441;
    /** The gold button gradient, top to bottom. */
    public static final int[] GOLD_GRADIENT = {0xFFF7D98C, 0xFFE8BA5C, 0xFFD29A3C};
    /** Text on the gold button. */
    public static final int GOLD_INK = 0xFF22100C;
    /** {@code --sx-accent}. Count badges and the focus outline. */
    public static final int BRICK = 0xFFB0372F;
    /** Destructive rows and buttons; kept apart from {@link #BRICK}. */
    public static final int DANGER = 0xFFB3261E;
    /** {@code --g-ok}, the website success green. Switches when on. */
    public static final int SWITCH_ON = 0xFF175E54;
    /** The website ember mark, top to bottom (or 135 degrees on banners). */
    public static final int[] EMBER = {0xFFEBA985, 0xFFD8673F, 0xFFA0322F, 0xFF4E1430};
    /** A 24% black scrim for white text on the ember gradient. */
    public static final int EMBER_SCRIM = 0x3D000000;
    /** The search field and the gray pill background. */
    public static final int FIELD = 0xFFF0EBE4;
    /** Ripple colour: ink at 12%. */
    public static final int RIPPLE = 0x1F1E1419;
    /** Bottom sheet and dialog scrim. */
    public static final int SCRIM = 0x661E1419;
    /** The tab bar: white at 94%. */
    public static final int TAB_BAR = 0xF0FFFFFF;
    /** Skeleton bars in the loading state. */
    public static final int SKELETON = 0xFFEFEAE3;

    // Pills: background and text, text at least 4.5:1 on its background.
    /** Verified, Passing, Running, Signed in. */
    public static final int PILL_GREEN_BG = 0xFFE3EEEB, PILL_GREEN_FG = 0xFF175E54;
    /** Failing, Withdrawn, error. */
    public static final int PILL_RED_BG = 0xFFF7E4E2, PILL_RED_FG = 0xFF8C2A22;
    /** Pre-release, Sign in, Migration (from the website warn #B26F16). */
    public static final int PILL_AMBER_BG = 0xFFF8EEDC, PILL_AMBER_FG = 0xFF7A4A0C;
    /** Update, New, Primary. */
    public static final int PILL_BLUE_BG = 0xFFE6ECF6, PILL_BLUE_FG = 0xFF2F4F8F;
    /** Dev build, Branch, PR, from Assistant (the website's plum stop). */
    public static final int PILL_PURPLE_BG = 0xFFF1E6EE, PILL_PURPLE_FG = 0xFF6E1B3F;
    /** Stopped, Preview, default. */
    public static final int PILL_GRAY_BG = 0xFFF0EBE4, PILL_GRAY_FG = 0xFF5E5157;

    // Status dots.
    public static final int DOT_GREEN = 0xFF1F7A6B, DOT_RED = 0xFFB3261E, DOT_AMBER = 0xFFD29A3C,
        DOT_GRAY = 0xFF978A8F, DOT_BLUE = 0xFF3F64B5;

    // Notes: background and text.
    public static final int NOTE_INFO_BG = 0xFFE6ECF6, NOTE_INFO_FG = 0xFF22345F;
    public static final int NOTE_WARN_BG = 0xFFF8EEDC, NOTE_WARN_FG = 0xFF5E3A08;
    public static final int NOTE_ERROR_BG = 0xFFF7E4E2, NOTE_ERROR_FG = 0xFF7A1F18;

    // Section icon tiles (PRD 8.3): a white line glyph on a solid tile.
    /** Add applet, All applets: Cardinal. */
    public static final int TILE_APPLETS = 0xFF5E1A14;
    public static final int TILE_UPDATES = 0xFF3F64B5;
    public static final int TILE_SERVELETS = 0xFF2C6E6A;
    /** Storage and About: warm gray. */
    public static final int TILE_STORAGE = 0xFF8A7F79;
    public static final int TILE_ABOUT = 0xFF8A7F79;
    public static final int TILE_SITES = 0xFF175E54;
    public static final int TILE_NOTIFICATIONS = 0xFFB0372F;
    public static final int TILE_FACTORY = 0xFF22100C;
    public static final int TILE_ASSISTANT = 0xFF6E1B3F;
    public static final int TILE_LOGS = 0xFFD8673F;
    public static final int TILE_RUNTIME = 0xFF4A4F5C;
    /** Developer options: gold, with an ink glyph ({@link #TILE_DEVELOPER_GLYPH}) for contrast. */
    public static final int TILE_DEVELOPER = 0xFFD9A441;
    public static final int TILE_DEVELOPER_GLYPH = 0xFF22100C;

    // -----------------------------------------------------------------------------------------
    // Shape (plan 5.3), in dp

    public static final int CARD_RADIUS = 16, CARD_MARGIN = 16, SHEET_RADIUS = 24;
    public static final int BUTTON_RADIUS = 12, BUTTON_HEIGHT = 48, BUTTON_SMALL_HEIGHT = 40;
    public static final int SEARCH_RADIUS = 12, SEARCH_HEIGHT = 40;
    /** The minimum touch target. */
    public static final int TOUCH = 44;
    /** Icon tile sizes and radii: rows, lists, the home grid, the applet hero. */
    public static final int TILE_ROW = 30, TILE_ROW_RADIUS = 8, TILE_LIST = 44, TILE_LIST_RADIUS = 11,
        TILE_GRID = 60, TILE_GRID_RADIUS = 16, TILE_HERO = 76, TILE_HERO_RADIUS = 19;
    /** Separators start this far in after a row with an icon tile. */
    public static final int ROW_INSET = 56;

    // -----------------------------------------------------------------------------------------
    // Type (plan 5.2)

    /** Text styles as size sp, line height sp, Manrope weight, letter spacing em, mono. */
    public enum Style {
        LARGE_TITLE(32, 38, 700, -0.02f, false),
        BAR_TITLE(17, 22, 600, 0, false),
        SHEET_TITLE(20, 26, 700, 0, false),
        /** A card or hero heading between the bar title and the large title. */
        HEADLINE(22, 28, 700, -0.01f, false),
        ROW_TITLE(16, 21, 500, 0, false),
        SUBTITLE(13, 17, 400, 0, false),
        VALUE(15, 20, 400, 0, false),
        /** Running text in pages, notes and sheets. */
        BODY(15, 21, 400, 0, false),
        BODY_STRONG(15, 21, 600, 0, false),
        SECTION(12, 16, 600, 0.08f, false),
        FOOTER(13, 18, 400, 0, false),
        BUTTON(16, 20, 600, 0, false),
        BUTTON_SMALL(14, 18, 600, 0, false),
        /** Pills, badges and chips. */
        LABEL(12, 16, 600, 0.01f, false),
        /** Tab bar labels. */
        TAB(11, 13, 600, 0.01f, false),
        /** Large numbers in stat cards. */
        STAT(26, 30, 800, -0.02f, false),
        MONO(12.5f, 18, 400, 0, true),
        MONO_MEDIUM(12.5f, 18, 500, 0, true),
        /** The device code display. */
        MONO_LARGE(28, 34, 500, 0.08f, true);

        public final float size, line, spacing;
        public final int weight;
        public final boolean mono;

        Style(float size, float line, int weight, float spacing, boolean mono) {
            this.size = size; this.line = line; this.weight = weight; this.spacing = spacing; this.mono = mono;
        }
    }

    private static Typeface regular, medium, semibold, bold, extrabold, monoRegular, monoMedium;

    /** The Manrope typeface for a weight (400, 500, 600, 700 or 800), loaded once. */
    public static Typeface manrope(Context context, int weight) {
        load(context);
        if (weight >= 800) return extrabold;
        if (weight >= 700) return bold;
        if (weight >= 600) return semibold;
        if (weight >= 500) return medium;
        return regular;
    }

    /** The JetBrains Mono typeface, 400 or 500. */
    public static Typeface mono(Context context, int weight) {
        load(context);
        return weight >= 500 ? monoMedium : monoRegular;
    }

    private static synchronized void load(Context context) {
        if (regular != null) return;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        regular = font(app, R.font.manrope_regular, 400);
        medium = font(app, R.font.manrope_medium, 500);
        semibold = font(app, R.font.manrope_semibold, 600);
        bold = font(app, R.font.manrope_bold, 700);
        extrabold = font(app, R.font.manrope_extrabold, 800);
        monoRegular = font(app, R.font.jetbrainsmono_regular, 400);
        monoMedium = font(app, R.font.jetbrainsmono_medium, 500);
    }

    /** A font resource, falling back to the system sans serif at the same weight if it cannot load. */
    private static Typeface font(Context context, int res, int weight) {
        Typeface typeface = null;
        try {
            typeface = ResourcesCompat.getFont(context, res);
        } catch (RuntimeException ignored) {
            // A missing or unreadable font falls back below.
        }
        if (typeface != null) return typeface;
        if (Build.VERSION.SDK_INT >= 28) return Typeface.create(Typeface.DEFAULT, weight, false);
        return weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    // -----------------------------------------------------------------------------------------
    // Units

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** At least one pixel: for 0.5 dp hairlines. */
    public static int hairline(Context context) {
        return Math.max(1, dp(context, 0.5f));
    }

    public static int sp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.getResources().getDisplayMetrics()));
    }

    /** The system font scale, 1 at default. */
    public static float fontScale(Context context) {
        return context.getResources().getConfiguration().fontScale;
    }

    // -----------------------------------------------------------------------------------------
    // Text

    /** A text view in a style and colour. Sizes are in sp, so they follow the font scale. */
    public static TextView text(Context context, CharSequence value, Style style, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        style(view, style, color);
        return view;
    }

    /** Applies a style and colour to an existing text view. */
    public static void style(TextView view, Style style, int color) {
        Context context = view.getContext();
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.size);
        view.setTypeface(style.mono ? mono(context, style.weight) : manrope(context, style.weight));
        view.setLetterSpacing(style.spacing);
        view.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) {
            view.setLineHeight(sp(context, style.line));
        } else {
            view.setLineSpacing(Math.max(0, sp(context, style.line) - sp(context, style.size) * 1.17f), 1f);
        }
        if (style == Style.SECTION) view.setAllCaps(true);
        view.setTextColor(color);
    }

    /**
     * A text view limited to {@code lines} lines, ending in an ellipsis. A limit of two or more grows with
     * the font scale, so large text wraps further instead of cutting a sentence short; one line stays one.
     */
    public static TextView lines(TextView view, int lines) {
        float scale = view.getResources().getConfiguration().fontScale;
        view.setMaxLines(lines > 1 && scale > 1f ? (int) Math.ceil(lines * scale) : lines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    /** A span that sets a typeface inside a text, for bold lead-ins and inline code. */
    public static final class FontSpan extends android.text.style.MetricAffectingSpan {
        private final Typeface typeface;

        public FontSpan(Typeface typeface) { this.typeface = typeface; }

        @Override public void updateMeasureState(android.text.TextPaint paint) { paint.setTypeface(typeface); }

        @Override public void updateDrawState(android.text.TextPaint paint) { paint.setTypeface(typeface); }
    }

    /** A Manrope span at a weight. */
    public static FontSpan weight(Context context, int weight) { return new FontSpan(manrope(context, weight)); }

    /** A heading for screen readers. */
    public static TextView heading(Context context, CharSequence value, Style style) {
        TextView view = text(context, value, style, INK);
        androidx.core.view.ViewCompat.setAccessibilityHeading(view, true);
        return view;
    }

    // -----------------------------------------------------------------------------------------
    // Icons and shapes

    /** A line icon tinted {@code color}, hidden from screen readers (its row or button speaks). */
    public static ImageView icon(Context context, int drawable, int color) {
        ImageView view = new ImageView(context);
        view.setImageResource(drawable);
        view.setImageTintList(ColorStateList.valueOf(color));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    public static GradientDrawable rounded(Context context, int color, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        return shape;
    }

    /** A rounded box with a border; {@code dashed} for dev builds and the Add tile. */
    public static GradientDrawable outlined(Context context, int fill, int stroke, float radiusDp, boolean dashed) {
        GradientDrawable shape = rounded(context, fill, radiusDp);
        if (dashed) shape.setStroke(Math.max(1, dp(context, 1.5f)), stroke, dp(context, 5), dp(context, 4));
        else shape.setStroke(Math.max(1, dp(context, 1)), stroke);
        return shape;
    }

    /** A fully rounded pill. */
    public static GradientDrawable pill(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(9999);
        return shape;
    }

    public static GradientDrawable oval(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    /** A gradient, {@code orientation} as GradientDrawable takes it, with an optional corner radius. */
    public static GradientDrawable gradient(Context context, int[] colors, GradientDrawable.Orientation orientation, float radiusDp) {
        GradientDrawable shape = new GradientDrawable(orientation, colors);
        shape.setCornerRadius(dp(context, radiusDp));
        return shape;
    }

    /** A pressable background: {@code color} (transparent for none) with corner radii and an ink ripple. */
    public static Drawable pressable(Context context, int color, float topDp, float bottomDp) {
        float top = dp(context, topDp), bottom = dp(context, bottomDp);
        float[] radii = {top, top, top, top, bottom, bottom, bottom, bottom};
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadii(radii);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radii);
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), color == Color.TRANSPARENT ? null : shape, mask);
    }

    /** A ripple over any background. */
    public static Drawable pressable(Context context, Drawable background, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), background, rounded(context, Color.WHITE, radiusDp));
    }

    /** {@code color} at {@code alpha} (0 to 1). */
    public static int alpha(int color, float alpha) {
        return (color & 0x00FFFFFF) | (Math.round(alpha * 255) << 24);
    }

    /** Parses an applet accent like {@code #5E1A14}, or returns {@code fallback}. */
    public static int parse(String color, int fallback) {
        if (color == null || color.isEmpty()) return fallback;
        try {
            return Color.parseColor(color.startsWith("#") ? color : "#" + color);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    // -----------------------------------------------------------------------------------------
    // Window

    /** The manager window's system bars: {@link #PAGE} with dark icons, always light. */
    @SuppressWarnings("deprecation")
    public static void applySystemBars(Activity activity) {
        activity.getWindow().setStatusBarColor(PAGE);
        activity.getWindow().setNavigationBarColor(PAGE);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = activity.getWindow().getInsetsController();
            if (controller == null) return;
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(light, light);
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }
}
