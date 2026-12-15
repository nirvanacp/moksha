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
 * component uses. Colours are plain ARGB ints set by the current {@link Theme}: read them when a
 * view is built, never into a constant, because a theme change rebuilds the views with new values.
 */
public final class Brand {
    private Brand() {}

    // -----------------------------------------------------------------------------------------
    // Themes and colours

    /**
     * The four looks. Solarized is the original cream and Cardinal palette and the default;
     * Light is plain white; Dimmed is a soft slate dark; Dark is true black for OLED screens.
     * The choice is saved on the phone and applied before any Moksha view is built.
     */
    public enum Theme {
        SOLARIZED("solarized", "Solarized", "Warm cream, Cardinal red", false),
        LIGHT("light", "Light", "Crisp white", false),
        DIMMED("dimmed", "Dimmed", "Soft dark slate", true),
        DARK("dark", "Dark", "True black for OLED", true);

        public final String id, label, description;
        public final boolean dark;

        Theme(String id, String label, String description, boolean dark) {
            this.id = id; this.label = label; this.description = description; this.dark = dark;
        }

        /** The theme saved as {@code id}, or Solarized. */
        public static Theme of(String id) {
            for (Theme theme : values()) if (theme.id.equals(id)) return theme;
            return SOLARIZED;
        }
    }

    private static final String PREFERENCES = "moksha.appearance", KEY_THEME = "theme";
    private static Theme theme;

    /** Loads the saved theme once per process. Safe to call from every window. */
    public static synchronized void init(Context context) {
        if (theme != null) return;
        String saved = context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_THEME, null);
        apply(Theme.of(saved));
    }

    /** The current theme. */
    public static Theme theme() { return theme == null ? Theme.SOLARIZED : theme; }

    /** True for the dark themes: light text on dark surfaces. */
    public static boolean dark() { return theme().dark; }

    /** Saves and applies {@code next}. Built views keep their colours: the caller rebuilds them. */
    public static synchronized void setTheme(Context context, Theme next) {
        context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY_THEME, next.id).apply();
        apply(next);
    }

    /**
     * The Material style of the current theme (res/values/themes.xml), for an activity's
     * {@code setTheme} and for themed contexts. It follows the chosen theme, never the system.
     */
    public static int style() {
        switch (theme()) {
            case LIGHT: return R.style.Theme_Hacklet_Light;
            case DIMMED: return R.style.Theme_Hacklet_Dimmed;
            case DARK: return R.style.Theme_Hacklet_Dark;
            default: return R.style.Theme_Hacklet_Solarized;
        }
    }

    /** The Android 12+ system splash style of the current theme; {@code applet} hides the app icon. */
    public static int splashStyle(boolean applet) {
        switch (theme()) {
            case LIGHT: return applet ? R.style.Splash_Hacklet_Applet_Light : R.style.Splash_Hacklet_Light;
            case DIMMED: return applet ? R.style.Splash_Hacklet_Applet_Dimmed : R.style.Splash_Hacklet_Dimmed;
            case DARK: return applet ? R.style.Splash_Hacklet_Applet_Dark : R.style.Splash_Hacklet_Dark;
            default: return applet ? R.style.Splash_Hacklet_Applet_Solarized : R.style.Splash_Hacklet_Solarized;
        }
    }

    /**
     * {@code base} with the Material style and night mode of the current theme (not the system), so
     * Material widgets, dialogs, sheets and pickers built from it match the Brand palette.
     */
    public static Context themed(Context base) {
        android.content.res.Configuration override = new android.content.res.Configuration(base.getResources().getConfiguration());
        override.uiMode = (override.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            | (dark() ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO);
        android.view.ContextThemeWrapper themed = new android.view.ContextThemeWrapper(base, style());
        themed.applyOverrideConfiguration(override);
        return themed;
    }

    /** A Material dialog in the current theme: the sheet surface, rounded, with accent buttons. */
    public static com.google.android.material.dialog.MaterialAlertDialogBuilder dialog(Context base) {
        Context themed = themed(base);
        return new com.google.android.material.dialog.MaterialAlertDialogBuilder(themed)
            .setBackground(rounded(themed, SHEET, SHEET_RADIUS));
    }

    /** The page background. */
    public static int PAGE;
    /** Grouped cards, the tab bar base and inline surfaces. */
    public static int CARD;
    /** Bottom sheets and dialogs: {@link #CARD}, lifted a step in the dark themes. */
    public static int SHEET;
    /** Titles and row text. */
    public static int INK;
    /** Subtitles, values, section headers. */
    public static int MUTED;
    /** Disabled text, placeholders and chevrons only, never information. */
    public static int FAINT;
    /** 0.5 dp separators and outlines. */
    public static int LINE;
    /** A hairline around cards on themes where the card and page are close; transparent otherwise. */
    public static int CARD_STROKE;
    /** The brand accent: links, back links, primary buttons, the active tab, action rows. */
    public static int ACCENT;
    /** Pressed accent. */
    public static int ACCENT_PRESSED;
    /** Text and glyphs on {@link #ACCENT}. */
    public static int ON_ACCENT;
    /** Accent at about 10%: secondary buttons and the active-tab pill. */
    public static int ACCENT_TINT;
    /** The one highlight call to action per screen. */
    public static int GOLD;
    public static int[] GOLD_GRADIENT;
    public static int GOLD_INK;
    /** Count badges and the focus outline. */
    public static int BRICK;
    /** Destructive rows and buttons. */
    public static int DANGER;
    /** Text and glyphs on {@link #DANGER}. */
    public static int ON_DANGER;
    /** Code blocks: a dark box in every theme, and its text and copy glyph. */
    public static int CODE_BG, CODE_FG;
    /** Switches when on. */
    public static int SWITCH_ON;
    /** The ember mark, top to bottom (or 135 degrees on banners). Same in every theme. */
    public static final int[] EMBER = {0xFFEBA985, 0xFFD8673F, 0xFFA0322F, 0xFF4E1430};
    /** A 24% black scrim for white text on the ember gradient. */
    public static final int EMBER_SCRIM = 0x3D000000;
    /** The search field and inputs. */
    public static int FIELD;
    /** Ripple colour. */
    public static int RIPPLE;
    /** Bottom sheet and dialog scrim. */
    public static int SCRIM;
    /** The tab bar, slightly translucent. */
    public static int TAB_BAR;
    /** Skeleton bars in the loading state. */
    public static int SKELETON;

    // Pills: background and text, text at least 4.5:1 on its background.
    public static int PILL_GREEN_BG, PILL_GREEN_FG, PILL_RED_BG, PILL_RED_FG, PILL_AMBER_BG, PILL_AMBER_FG,
        PILL_BLUE_BG, PILL_BLUE_FG, PILL_PURPLE_BG, PILL_PURPLE_FG, PILL_GRAY_BG, PILL_GRAY_FG;

    // Status dots.
    public static int DOT_GREEN, DOT_RED, DOT_AMBER, DOT_GRAY, DOT_BLUE;

    // Notes: background and text.
    public static int NOTE_INFO_BG, NOTE_INFO_FG, NOTE_WARN_BG, NOTE_WARN_FG, NOTE_ERROR_BG, NOTE_ERROR_FG;

    // Section icon tiles: a glyph in the colour on a soft tint of it (see Visuals.sectionTile).
    public static int TILE_APPLETS, TILE_UPDATES, TILE_SERVELETS, TILE_STORAGE, TILE_ABOUT, TILE_SITES,
        TILE_NOTIFICATIONS, TILE_FACTORY, TILE_ASSISTANT, TILE_LOGS, TILE_RUNTIME, TILE_DEVELOPER;

    static { apply(Theme.SOLARIZED); theme = null; }

    /** {@code next}'s colours for a preview, without switching to it: page, card, ink, muted, line, accent, on-accent, field. */
    public static synchronized int[] swatch(Theme next) {
        Theme current = theme;
        apply(next);
        int[] colors = {PAGE, CARD, INK, MUTED, LINE, ACCENT, ON_ACCENT, FIELD};
        apply(current == null ? Theme.SOLARIZED : current);
        theme = current;
        return colors;
    }

    private static void apply(Theme next) {
        theme = next;
        switch (next) {
            case LIGHT:
                surfaces(0xFFF4F4F6, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF111114, 0xFF5D5D66, 0xFF9C9CA5, 0xFFE6E6EA, 0x00000000, 0xFFEEEEF1);
                accent(0xFF6B1E16, 0xFF55170F, 0xFFFFFFFF);
                break;
            case DIMMED:
                surfaces(0xFF15181D, 0xFF1E2228, 0xFF252A31, 0xFFE9EAED, 0xFF9DA3AE, 0xFF6A707B, 0xFF2D323A, 0x00000000, 0xFF262B33);
                accent(0xFFEFA37F, 0xFFF4B898, 0xFF2A120A);
                break;
            case DARK:
                surfaces(0xFF000000, 0xFF111113, 0xFF1A1A1D, 0xFFF4F4F5, 0xFFA1A1AA, 0xFF686870, 0xFF232327, 0xFF1C1C20, 0xFF1A1A1D);
                accent(0xFFEFA37F, 0xFFF4B898, 0xFF2A120A);
                break;
            default:
                surfaces(0xFFFBF7EF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF1E1419, 0xFF5E5157, 0xFF978A8F, 0xFFE7E2E4, 0x00000000, 0xFFF0EBE4);
                accent(0xFF5E1A14, 0xFF4A140F, 0xFFFFFFFF);
                break;
        }
        boolean dark = next.dark;
        GOLD = 0xFFD9A441;
        GOLD_GRADIENT = new int[] {0xFFF7D98C, 0xFFE8BA5C, 0xFFD29A3C};
        GOLD_INK = 0xFF22100C;
        RIPPLE = dark ? 0x24FFFFFF : 0x1F1E1419;
        SCRIM = dark ? 0x99000000 : 0x661E1419;
        TAB_BAR = alpha(dark ? PAGE : CARD, 0.96f);
        SKELETON = dark ? blend(INK, CARD, 0.08f) : blend(INK, PAGE, 0.06f);
        if (dark) {
            BRICK = 0xFFE5655C; DANGER = 0xFFFF7A6E; ON_DANGER = 0xFF2A0A07; SWITCH_ON = 0xFF3FA392;
            CODE_BG = FIELD; CODE_FG = INK;
            DOT_GREEN = 0xFF4CC2A9; DOT_RED = 0xFFFF6F63; DOT_AMBER = 0xFFF2B84B; DOT_GRAY = FAINT; DOT_BLUE = 0xFF86A5F2;
            tones(0xFF7FD3BF, 0xFFFF9C91, 0xFFF3C877, 0xFFA3BDF7, 0xFFE6A6C8, 0.16f);
            NOTE_INFO_FG = 0xFFCAD7F7; NOTE_WARN_FG = 0xFFF6DDA8; NOTE_ERROR_FG = 0xFFFFC7C0;
            NOTE_INFO_BG = blend(PILL_BLUE_FG, CARD, 0.13f); NOTE_WARN_BG = blend(PILL_AMBER_FG, CARD, 0.13f); NOTE_ERROR_BG = blend(PILL_RED_FG, CARD, 0.13f);
            TILE_APPLETS = ACCENT; TILE_UPDATES = 0xFF86A5F2; TILE_SERVELETS = 0xFF6CC4BC; TILE_STORAGE = 0xFFB4AAA4;
            TILE_ABOUT = 0xFFB4AAA4; TILE_SITES = 0xFF6CC9A8; TILE_NOTIFICATIONS = 0xFFFF8A7E; TILE_FACTORY = 0xFFE4DAD3;
            TILE_ASSISTANT = 0xFFE6A6C8; TILE_LOGS = 0xFFF2A07A; TILE_RUNTIME = 0xFFAEB5C4; TILE_DEVELOPER = 0xFFF2C46B;
        } else {
            BRICK = 0xFFB0372F; DANGER = 0xFFB3261E; ON_DANGER = 0xFFFFFFFF; SWITCH_ON = 0xFF175E54;
            CODE_BG = INK; CODE_FG = next == Theme.LIGHT ? 0xFFF1F1F3 : 0xFFF3EDE6;
            DOT_GREEN = 0xFF1F7A6B; DOT_RED = 0xFFB3261E; DOT_AMBER = 0xFFD29A3C; DOT_GRAY = 0xFF978A8F; DOT_BLUE = 0xFF3F64B5;
            PILL_GREEN_BG = 0xFFE3EEEB; PILL_GREEN_FG = 0xFF175E54; PILL_RED_BG = 0xFFF7E4E2; PILL_RED_FG = 0xFF8C2A22;
            PILL_AMBER_BG = 0xFFF8EEDC; PILL_AMBER_FG = 0xFF7A4A0C; PILL_BLUE_BG = 0xFFE6ECF6; PILL_BLUE_FG = 0xFF2F4F8F;
            PILL_PURPLE_BG = 0xFFF1E6EE; PILL_PURPLE_FG = 0xFF6E1B3F; PILL_GRAY_BG = FIELD; PILL_GRAY_FG = MUTED;
            NOTE_INFO_BG = 0xFFE6ECF6; NOTE_INFO_FG = 0xFF22345F; NOTE_WARN_BG = 0xFFF8EEDC; NOTE_WARN_FG = 0xFF5E3A08;
            NOTE_ERROR_BG = 0xFFF7E4E2; NOTE_ERROR_FG = 0xFF7A1F18;
            TILE_APPLETS = ACCENT; TILE_UPDATES = 0xFF3F64B5; TILE_SERVELETS = 0xFF2C6E6A; TILE_STORAGE = 0xFF7A6F69;
            TILE_ABOUT = 0xFF7A6F69; TILE_SITES = 0xFF175E54; TILE_NOTIFICATIONS = 0xFFB0372F; TILE_FACTORY = 0xFF22100C;
            TILE_ASSISTANT = 0xFF6E1B3F; TILE_LOGS = 0xFFC0562F; TILE_RUNTIME = 0xFF4A4F5C; TILE_DEVELOPER = 0xFF9A6A12;
            if (next == Theme.LIGHT) { TILE_STORAGE = TILE_ABOUT = 0xFF6B6B74; TILE_FACTORY = 0xFF1C1C21; }
        }
        Status.reload();
    }

    private static void surfaces(int page, int card, int sheet, int ink, int muted, int faint, int line, int cardStroke, int field) {
        PAGE = page; CARD = card; SHEET = sheet; INK = ink; MUTED = muted; FAINT = faint; LINE = line; CARD_STROKE = cardStroke; FIELD = field;
    }

    private static void accent(int accent, int pressed, int on) {
        ACCENT = accent; ACCENT_PRESSED = pressed; ON_ACCENT = on;
        ACCENT_TINT = blend(accent, CARD, theme.dark ? 0.16f : 0.09f);
    }

    /** Dark-theme pills: a light tone on a faint tint of itself. */
    private static void tones(int green, int red, int amber, int blue, int purple, float tint) {
        PILL_GREEN_FG = green; PILL_RED_FG = red; PILL_AMBER_FG = amber; PILL_BLUE_FG = blue; PILL_PURPLE_FG = purple;
        PILL_GREEN_BG = blend(green, CARD, tint); PILL_RED_BG = blend(red, CARD, tint); PILL_AMBER_BG = blend(amber, CARD, tint);
        PILL_BLUE_BG = blend(blue, CARD, tint); PILL_PURPLE_BG = blend(purple, CARD, tint);
        PILL_GRAY_BG = FIELD; PILL_GRAY_FG = MUTED;
    }

    /** {@code top} at {@code amount} (0 to 1) over the opaque {@code bottom}. */
    public static int blend(int top, int bottom, float amount) {
        int r = Math.round(Color.red(top) * amount + Color.red(bottom) * (1 - amount));
        int g = Math.round(Color.green(top) * amount + Color.green(bottom) * (1 - amount));
        int b = Math.round(Color.blue(top) * amount + Color.blue(bottom) * (1 - amount));
        return Color.rgb(r, g, b);
    }

    /** The soft background of a section tile drawn in {@code color}. */
    public static int tileTint(int color) {
        return blend(color, CARD, dark() ? 0.2f : 0.12f);
    }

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

    /** The manager window's system bars: the page colour, with icons that contrast with it. */
    @SuppressWarnings("deprecation")
    public static void applySystemBars(Activity activity) {
        activity.getWindow().setStatusBarColor(PAGE);
        activity.getWindow().setNavigationBarColor(dark() ? PAGE : CARD);
        boolean lightBars = !dark();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = activity.getWindow().getInsetsController();
            if (controller == null) return;
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(lightBars ? mask : 0, mask);
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(
                lightBars ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
    }
}
