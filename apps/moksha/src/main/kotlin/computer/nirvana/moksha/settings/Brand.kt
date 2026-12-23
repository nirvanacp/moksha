package computer.nirvana.moksha.settings

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.MetricAffectingSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsetsController
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import computer.nirvana.moksha.R
import kotlin.math.ceil
import kotlin.math.max

/**
 * The Moksha theme: the website palette mapped to Settings tokens (plan section 5), the
 * Manrope and JetBrains Mono typefaces, the type scale, and the dp/sp and shape helpers every
 * component uses. Colours are plain ARGB ints set by the current [Theme]: read them when a
 * view is built, never into a constant, because a theme change rebuilds the views with new values.
 */
object Brand {
    private const val PREFERENCES = "moksha.appearance"
    private const val KEY_THEME = "theme"
    private var theme: Theme? = null

    /** Loads the saved theme once per process. Safe to call from every window. */
    @Synchronized
    @JvmStatic
    fun init(context: Context) {
        if (theme != null) return
        val saved =
            context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString(
                    KEY_THEME, null
                )
        apply(Theme.Companion.of(saved))
    }

    /** The current theme. */
    @JvmStatic
    fun theme(): Theme {
        return theme ?: Theme.SOLARIZED
    }

    /** True for the dark themes: light text on dark surfaces. */
    @JvmStatic
    fun dark(): Boolean {
        return theme().dark
    }

    /** Saves and applies `next`. Built views keep their colours: the caller rebuilds them. */
    @Synchronized
    fun setTheme(context: Context, next: Theme) {
        context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(
                KEY_THEME, next.id
            ).apply()
        apply(next)
    }

    /**
     * The Material style of the current theme (res/values/themes.xml), for an activity's
     * `setTheme` and for themed contexts. It follows the chosen theme, never the system.
    */
    @JvmStatic
    fun style(): Int {
        when (theme()) {
            Theme.LIGHT -> return R.style.Theme_Moksha_Light
            Theme.DIMMED -> return R.style.Theme_Moksha_Dimmed
            Theme.DARK -> return R.style.Theme_Moksha_Dark
            else -> return R.style.Theme_Moksha_Solarized
        }
    }

    /** The Android 12+ system splash style of the current theme; `applet` hides the app icon. */
    fun splashStyle(applet: Boolean): Int {
        when (theme()) {
            Theme.LIGHT -> return if (applet) R.style.Splash_Moksha_Applet_Light else R.style.Splash_Moksha_Light
            Theme.DIMMED -> return if (applet) R.style.Splash_Moksha_Applet_Dimmed else R.style.Splash_Moksha_Dimmed
            Theme.DARK -> return if (applet) R.style.Splash_Moksha_Applet_Dark else R.style.Splash_Moksha_Dark
            else -> return if (applet) R.style.Splash_Moksha_Applet_Solarized else R.style.Splash_Moksha_Solarized
        }
    }

    /**
     * `base` with the Material style and night mode of the current theme (not the system), so
     * Material widgets, dialogs, sheets and pickers built from it match the Brand palette.
    */
    @JvmStatic
    fun themed(base: Context): Context {
        val override = Configuration(base.getResources().getConfiguration())
        override.uiMode = ((override.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv())
                or (if (dark()) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO))
        val themed = ContextThemeWrapper(base, style())
        themed.applyOverrideConfiguration(override)
        return themed
    }

    /** A Material dialog in the current theme: the sheet surface, rounded, with accent buttons. */
    @JvmStatic
    fun dialog(base: Context): MaterialAlertDialogBuilder {
        val themed = themed(base)
        return MaterialAlertDialogBuilder(themed)
            .setBackground(rounded(themed, SHEET, SHEET_RADIUS.toFloat()))
    }

    /** The page background. */
    @JvmField var PAGE: Int = 0

    /** Grouped cards, the tab bar base and inline surfaces. */
    @JvmField var CARD: Int = 0

    /** Bottom sheets and dialogs: [.CARD], lifted a step in the dark themes. */
    @JvmField var SHEET: Int = 0

    /** Titles and row text. */
    @JvmField var INK: Int = 0

    /** Subtitles, values, section headers. */
    @JvmField var MUTED: Int = 0

    /** Disabled text, placeholders and chevrons only, never information. */
    @JvmField var FAINT: Int = 0

    /** 0.5 dp separators and outlines. */
    @JvmField var LINE: Int = 0

    /** A hairline around cards on themes where the card and page are close; transparent otherwise. */
    @JvmField var CARD_STROKE: Int = 0

    /** The brand accent: links, back links, primary buttons, the active tab, action rows. */
    @JvmField var ACCENT: Int = 0

    /** Pressed accent. */
    @JvmField var ACCENT_PRESSED: Int = 0

    /** Text and glyphs on [.ACCENT]. */
    @JvmField var ON_ACCENT: Int = 0

    /** Accent at about 10%: secondary buttons and the active-tab pill. */
    @JvmField var ACCENT_TINT: Int = 0

    /** The one highlight call to action per screen. */
    @JvmField var GOLD: Int = 0
    @JvmField var GOLD_GRADIENT: IntArray = intArrayOf()
    @JvmField var GOLD_INK: Int = 0

    /** Count badges and the focus outline. */
    @JvmField var BRICK: Int = 0

    /** Destructive rows and buttons. */
    @JvmField var DANGER: Int = 0

    /** Text and glyphs on [.DANGER]. */
    @JvmField var ON_DANGER: Int = 0

    /** Code blocks: a dark box in every theme, and its text and copy glyph. */
    @JvmField var CODE_BG: Int = 0
    @JvmField var CODE_FG: Int = 0

    /** Switches when on. */
    @JvmField var SWITCH_ON: Int = 0

    /** The ember mark, top to bottom (or 135 degrees on banners). Same in every theme. */
    val EMBER: IntArray = intArrayOf(0xFFEBA985.toInt(), 0xFFD8673F.toInt(), 0xFFA0322F.toInt(), 0xFF4E1430.toInt())

    /** A 24% black scrim for white text on the ember gradient. */
    const val EMBER_SCRIM: Int = 0x3D000000

    /** The search field and inputs. */
    @JvmField var FIELD: Int = 0

    /** Ripple colour. */
    @JvmField var RIPPLE: Int = 0

    /** Bottom sheet and dialog scrim. */
    @JvmField var SCRIM: Int = 0

    /** The tab bar, slightly translucent. */
    @JvmField var TAB_BAR: Int = 0

    /** Skeleton bars in the loading state. */
    @JvmField var SKELETON: Int = 0

    // Pills: background and text, text at least 4.5:1 on its background.
    @JvmField var PILL_GREEN_BG: Int = 0
    @JvmField var PILL_GREEN_FG: Int = 0
    @JvmField var PILL_RED_BG: Int = 0
    @JvmField var PILL_RED_FG: Int = 0
    @JvmField var PILL_AMBER_BG: Int = 0
    @JvmField var PILL_AMBER_FG: Int = 0
    @JvmField var PILL_BLUE_BG: Int = 0
    @JvmField var PILL_BLUE_FG: Int = 0
    @JvmField var PILL_PURPLE_BG: Int = 0
    @JvmField var PILL_PURPLE_FG: Int = 0
    @JvmField var PILL_GRAY_BG: Int = 0
    @JvmField var PILL_GRAY_FG: Int = 0

    // Status dots.
    @JvmField var DOT_GREEN: Int = 0
    @JvmField var DOT_RED: Int = 0
    @JvmField var DOT_AMBER: Int = 0
    @JvmField var DOT_GRAY: Int = 0
    @JvmField var DOT_BLUE: Int = 0

    // Notes: background and text.
    @JvmField var NOTE_INFO_BG: Int = 0
    @JvmField var NOTE_INFO_FG: Int = 0
    @JvmField var NOTE_WARN_BG: Int = 0
    @JvmField var NOTE_WARN_FG: Int = 0
    @JvmField var NOTE_ERROR_BG: Int = 0
    @JvmField var NOTE_ERROR_FG: Int = 0

    // Section icon tiles: a glyph in the colour on a soft tint of it (see Visuals.sectionTile).
    @JvmField var TILE_APPLETS: Int = 0
    @JvmField var TILE_UPDATES: Int = 0
    @JvmField var TILE_SERVELETS: Int = 0
    @JvmField var TILE_STORAGE: Int = 0
    @JvmField var TILE_ABOUT: Int = 0
    @JvmField var TILE_SITES: Int = 0
    @JvmField var TILE_NOTIFICATIONS: Int = 0
    @JvmField var TILE_PROJECTS: Int = 0
    @JvmField var TILE_ASSISTANT: Int = 0
    @JvmField var TILE_LOGS: Int = 0
    @JvmField var TILE_RUNTIME: Int = 0
    @JvmField var TILE_DEVELOPER: Int = 0

    init {
        apply(Theme.SOLARIZED)
        theme = null
    }

    /** `next`'s colours for a preview, without switching to it: page, card, ink, muted, line, accent, on-accent, field. */
    @Synchronized
    fun swatch(next: Theme): IntArray {
        val current = theme
        apply(next)
        val colors = intArrayOf(PAGE, CARD, INK, MUTED, LINE, ACCENT, ON_ACCENT, FIELD)
        apply(if (current == null) Theme.SOLARIZED else current)
        theme = current
        return colors
    }

    private fun apply(next: Theme) {
        theme = next
        when (next) {
            Theme.LIGHT -> {
                surfaces(
                    0xFFF4F4F6.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFF111114.toInt(),
                    0xFF5D5D66.toInt(),
                    0xFF9C9CA5.toInt(),
                    0xFFE6E6EA.toInt(),
                    0x00000000,
                    0xFFEEEEF1.toInt()
                )
                accent(0xFF6B1E16.toInt(), 0xFF55170F.toInt(), 0xFFFFFFFF.toInt())
            }

            Theme.DIMMED -> {
                surfaces(
                    0xFF15181D.toInt(),
                    0xFF1E2228.toInt(),
                    0xFF252A31.toInt(),
                    0xFFE9EAED.toInt(),
                    0xFF9DA3AE.toInt(),
                    0xFF6A707B.toInt(),
                    0xFF2D323A.toInt(),
                    0x00000000,
                    0xFF262B33.toInt()
                )
                accent(0xFFEFA37F.toInt(), 0xFFF4B898.toInt(), 0xFF2A120A.toInt())
            }

            Theme.DARK -> {
                surfaces(
                    0xFF000000.toInt(),
                    0xFF111113.toInt(),
                    0xFF1A1A1D.toInt(),
                    0xFFF4F4F5.toInt(),
                    0xFFA1A1AA.toInt(),
                    0xFF686870.toInt(),
                    0xFF232327.toInt(),
                    0xFF1C1C20.toInt(),
                    0xFF1A1A1D.toInt()
                )
                accent(0xFFEFA37F.toInt(), 0xFFF4B898.toInt(), 0xFF2A120A.toInt())
            }

            else -> {
                surfaces(
                    0xFFFBF7EF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFF1E1419.toInt(),
                    0xFF5E5157.toInt(),
                    0xFF978A8F.toInt(),
                    0xFFE7E2E4.toInt(),
                    0x00000000,
                    0xFFF0EBE4.toInt()
                )
                accent(0xFF5E1A14.toInt(), 0xFF4A140F.toInt(), 0xFFFFFFFF.toInt())
            }
        }
        val dark = next.dark
        GOLD = 0xFFD9A441.toInt()
        GOLD_GRADIENT = intArrayOf(0xFFF7D98C.toInt(), 0xFFE8BA5C.toInt(), 0xFFD29A3C.toInt())
        GOLD_INK = 0xFF22100C.toInt()
        RIPPLE = if (dark) 0x24FFFFFF else 0x1F1E1419
        SCRIM = if (dark) 0x99000000.toInt() else 0x661E1419
        TAB_BAR = alpha(if (dark) PAGE else CARD, 0.96f)
        SKELETON = if (dark) blend(INK, CARD, 0.08f) else blend(INK, PAGE, 0.06f)
        if (dark) {
            BRICK = 0xFFE5655C.toInt()
            DANGER = 0xFFFF7A6E.toInt()
            ON_DANGER = 0xFF2A0A07.toInt()
            SWITCH_ON = 0xFF3FA392.toInt()
            CODE_BG = FIELD
            CODE_FG = INK
            DOT_GREEN = 0xFF4CC2A9.toInt()
            DOT_RED = 0xFFFF6F63.toInt()
            DOT_AMBER = 0xFFF2B84B.toInt()
            DOT_GRAY = FAINT
            DOT_BLUE = 0xFF86A5F2.toInt()
            tones(0xFF7FD3BF.toInt(), 0xFFFF9C91.toInt(), 0xFFF3C877.toInt(), 0xFFA3BDF7.toInt(), 0xFFE6A6C8.toInt(), 0.16f)
            NOTE_INFO_FG = 0xFFCAD7F7.toInt()
            NOTE_WARN_FG = 0xFFF6DDA8.toInt()
            NOTE_ERROR_FG = 0xFFFFC7C0.toInt()
            NOTE_INFO_BG = blend(PILL_BLUE_FG, CARD, 0.13f)
            NOTE_WARN_BG = blend(PILL_AMBER_FG, CARD, 0.13f)
            NOTE_ERROR_BG = blend(PILL_RED_FG, CARD, 0.13f)
            TILE_APPLETS = ACCENT
            TILE_UPDATES = 0xFF86A5F2.toInt()
            TILE_SERVELETS = 0xFF6CC4BC.toInt()
            TILE_STORAGE = 0xFFB4AAA4.toInt()
            TILE_ABOUT = 0xFFB4AAA4.toInt()
            TILE_SITES = 0xFF6CC9A8.toInt()
            TILE_NOTIFICATIONS = 0xFFFF8A7E.toInt()
            TILE_PROJECTS = 0xFFE4DAD3.toInt()
            TILE_ASSISTANT = 0xFFE6A6C8.toInt()
            TILE_LOGS = 0xFFF2A07A.toInt()
            TILE_RUNTIME = 0xFFAEB5C4.toInt()
            TILE_DEVELOPER = 0xFFF2C46B.toInt()
        } else {
            BRICK = 0xFFB0372F.toInt()
            DANGER = 0xFFB3261E.toInt()
            ON_DANGER = 0xFFFFFFFF.toInt()
            SWITCH_ON = 0xFF175E54.toInt()
            CODE_BG = INK
            CODE_FG = if (next == Theme.LIGHT) 0xFFF1F1F3.toInt() else 0xFFF3EDE6.toInt()
            DOT_GREEN = 0xFF1F7A6B.toInt()
            DOT_RED = 0xFFB3261E.toInt()
            DOT_AMBER = 0xFFD29A3C.toInt()
            DOT_GRAY = 0xFF978A8F.toInt()
            DOT_BLUE = 0xFF3F64B5.toInt()
            PILL_GREEN_BG = 0xFFE3EEEB.toInt()
            PILL_GREEN_FG = 0xFF175E54.toInt()
            PILL_RED_BG = 0xFFF7E4E2.toInt()
            PILL_RED_FG = 0xFF8C2A22.toInt()
            PILL_AMBER_BG = 0xFFF8EEDC.toInt()
            PILL_AMBER_FG = 0xFF7A4A0C.toInt()
            PILL_BLUE_BG = 0xFFE6ECF6.toInt()
            PILL_BLUE_FG = 0xFF2F4F8F.toInt()
            PILL_PURPLE_BG = 0xFFF1E6EE.toInt()
            PILL_PURPLE_FG = 0xFF6E1B3F.toInt()
            PILL_GRAY_BG = FIELD
            PILL_GRAY_FG = MUTED
            NOTE_INFO_BG = 0xFFE6ECF6.toInt()
            NOTE_INFO_FG = 0xFF22345F.toInt()
            NOTE_WARN_BG = 0xFFF8EEDC.toInt()
            NOTE_WARN_FG = 0xFF5E3A08.toInt()
            NOTE_ERROR_BG = 0xFFF7E4E2.toInt()
            NOTE_ERROR_FG = 0xFF7A1F18.toInt()
            TILE_APPLETS = ACCENT
            TILE_UPDATES = 0xFF3F64B5.toInt()
            TILE_SERVELETS = 0xFF2C6E6A.toInt()
            TILE_STORAGE = 0xFF7A6F69.toInt()
            TILE_ABOUT = 0xFF7A6F69.toInt()
            TILE_SITES = 0xFF175E54.toInt()
            TILE_NOTIFICATIONS = 0xFFB0372F.toInt()
            TILE_PROJECTS = 0xFF22100C.toInt()
            TILE_ASSISTANT = 0xFF6E1B3F.toInt()
            TILE_LOGS = 0xFFC0562F.toInt()
            TILE_RUNTIME = 0xFF4A4F5C.toInt()
            TILE_DEVELOPER = 0xFF9A6A12.toInt()
            if (next == Theme.LIGHT) {
                TILE_ABOUT = 0xFF6B6B74.toInt()
                TILE_STORAGE = TILE_ABOUT
                TILE_PROJECTS = 0xFF1C1C21.toInt()
            }
        }
        Status.reload()
    }

    private fun surfaces(
        page: Int,
        card: Int,
        sheet: Int,
        ink: Int,
        muted: Int,
        faint: Int,
        line: Int,
        cardStroke: Int,
        field: Int
    ) {
        PAGE = page
        CARD = card
        SHEET = sheet
        INK = ink
        MUTED = muted
        FAINT = faint
        LINE = line
        CARD_STROKE = cardStroke
        FIELD = field
    }

    private fun accent(accent: Int, pressed: Int, on: Int) {
        ACCENT = accent
        ACCENT_PRESSED = pressed
        ON_ACCENT = on
        ACCENT_TINT = blend(accent, CARD, if (theme().dark) 0.16f else 0.09f)
    }

    /** Dark-theme pills: a light tone on a faint tint of itself. */
    private fun tones(green: Int, red: Int, amber: Int, blue: Int, purple: Int, tint: Float) {
        PILL_GREEN_FG = green
        PILL_RED_FG = red
        PILL_AMBER_FG = amber
        PILL_BLUE_FG = blue
        PILL_PURPLE_FG = purple
        PILL_GREEN_BG = blend(green, CARD, tint)
        PILL_RED_BG = blend(red, CARD, tint)
        PILL_AMBER_BG = blend(amber, CARD, tint)
        PILL_BLUE_BG = blend(blue, CARD, tint)
        PILL_PURPLE_BG = blend(purple, CARD, tint)
        PILL_GRAY_BG = FIELD
        PILL_GRAY_FG = MUTED
    }

    /** `top` at `amount` (0 to 1) over the opaque `bottom`. */
    @JvmStatic
    fun blend(top: Int, bottom: Int, amount: Float): Int {
        val r = Math.round(Color.red(top) * amount + Color.red(bottom) * (1 - amount))
        val g = Math.round(Color.green(top) * amount + Color.green(bottom) * (1 - amount))
        val b = Math.round(Color.blue(top) * amount + Color.blue(bottom) * (1 - amount))
        return Color.rgb(r, g, b)
    }

    /** The soft background of a section tile drawn in `color`. */
    fun tileTint(color: Int): Int {
        return blend(color, CARD, if (dark()) 0.2f else 0.12f)
    }

    // -----------------------------------------------------------------------------------------
    // Shape (plan 5.3), in dp
    const val CARD_RADIUS: Int = 16
    const val CARD_MARGIN: Int = 16
    const val SHEET_RADIUS: Int = 24
    const val BUTTON_RADIUS: Int = 12
    const val BUTTON_HEIGHT: Int = 48
    const val BUTTON_SMALL_HEIGHT: Int = 40
    const val SEARCH_RADIUS: Int = 12
    const val SEARCH_HEIGHT: Int = 40

    /** The minimum touch target. */
    const val TOUCH: Int = 44

    /** Icon tile sizes and radii: rows, lists, the home grid, the applet hero. */
    const val TILE_ROW: Int = 30
    const val TILE_ROW_RADIUS: Int = 8
    const val TILE_LIST: Int = 44
    const val TILE_LIST_RADIUS: Int = 11
    const val TILE_GRID: Int = 60
    const val TILE_GRID_RADIUS: Int = 16
    const val TILE_HERO: Int = 76
    const val TILE_HERO_RADIUS: Int = 19

    /** Separators start this far in after a row with an icon tile. */
    const val ROW_INSET: Int = 56

    private val fonts = mutableMapOf<Int, Typeface>()

    fun manrope(context: Context, weight: Int): Typeface = when {
        weight >= 800 -> cachedFont(context, R.font.manrope_extrabold, 800)
        weight >= 700 -> cachedFont(context, R.font.manrope_bold, 700)
        weight >= 600 -> cachedFont(context, R.font.manrope_semibold, 600)
        weight >= 500 -> cachedFont(context, R.font.manrope_medium, 500)
        else -> cachedFont(context, R.font.manrope_regular, 400)
    }

    fun mono(context: Context, weight: Int): Typeface =
        if (weight >= 500) cachedFont(context, R.font.jetbrainsmono_medium, 500)
        else cachedFont(context, R.font.jetbrainsmono_regular, 400)

    // Resolve each weight on first use. A title alone should not load all seven faces.
    @Synchronized
    private fun cachedFont(context: Context, res: Int, weight: Int): Typeface =
        fonts.getOrPut(res) { font(context.applicationContext ?: context, res, weight) }

    /** A font resource, falling back to the system sans serif at the same weight if it cannot load. */
    private fun font(context: Context, res: Int, weight: Int): Typeface {
        var typeface: Typeface? = null
        try {
            typeface = ResourcesCompat.getFont(context, res)
        } catch (ignored: RuntimeException) {
            // A missing or unreadable font falls back below.
        }
        if (typeface != null) return typeface
        if (Build.VERSION.SDK_INT >= 28) return Typeface.create(Typeface.DEFAULT, weight, false)
        return if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    // -----------------------------------------------------------------------------------------
    // Units
    fun dp(context: Context, value: Float): Int {
        return Math.round(value * context.getResources().getDisplayMetrics().density)
    }

    /** At least one pixel: for 0.5 dp hairlines. */
    fun hairline(context: Context): Int {
        return max(1, dp(context, 0.5f))
    }

    fun sp(context: Context, value: Float): Int {
        return Math.round(
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                value,
                context.getResources().getDisplayMetrics()
            )
        )
    }

    /** The system font scale, 1 at default. */
    fun fontScale(context: Context): Float {
        return context.getResources().getConfiguration().fontScale
    }

    // -----------------------------------------------------------------------------------------
    // Text
    /** A text view in a style and colour. Sizes are in sp, so they follow the font scale. */
    fun text(context: Context, value: CharSequence?, style: Style, color: Int): TextView {
        val view = TextView(context)
        view.setText(value)
        style(view, style, color)
        return view
    }

    /** Applies a style and colour to an existing text view. */
    @JvmStatic
    fun style(view: TextView, style: Style, color: Int) {
        val context = view.getContext()
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.size)
        view.setTypeface(
            if (style.mono) mono(context, style.weight) else manrope(
                context,
                style.weight
            )
        )
        view.setLetterSpacing(style.spacing)
        view.setIncludeFontPadding(false)
        if (Build.VERSION.SDK_INT >= 28) {
            view.setLineHeight(sp(context, style.line))
        } else {
            view.setLineSpacing(
                max(0f, sp(context, style.line) - sp(context, style.size) * 1.17f),
                1f
            )
        }
        if (style == Style.SECTION) view.setAllCaps(true)
        view.setTextColor(color)
    }

    /**
     * A text view limited to `lines` lines, ending in an ellipsis. A limit of two or more grows with
     * the font scale, so large text wraps further instead of cutting a sentence short; one line stays one.
    */
    fun lines(view: TextView, lines: Int): TextView {
        val scale = view.getResources().getConfiguration().fontScale
        view.setMaxLines(if (lines > 1 && scale > 1f) ceil((lines * scale).toDouble()).toInt() else lines)
        view.setEllipsize(TextUtils.TruncateAt.END)
        return view
    }

    /** A Manrope span at a weight. */
    fun weight(context: Context, weight: Int): FontSpan {
        return FontSpan(manrope(context, weight))
    }

    /** A heading for screen readers. */
    fun heading(context: Context, value: CharSequence?, style: Style): TextView {
        val view = text(context, value, style, INK)
        ViewCompat.setAccessibilityHeading(view, true)
        return view
    }

    // -----------------------------------------------------------------------------------------
    // Icons and shapes
    /** A line icon tinted `color`, hidden from screen readers (its row or button speaks). */
    fun icon(context: Context, drawable: Int, color: Int): ImageView {
        val view = ImageView(context)
        view.setImageResource(drawable)
        view.setImageTintList(ColorStateList.valueOf(color))
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return view
    }

    fun rounded(context: Context, color: Int, radiusDp: Float): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.setCornerRadius(dp(context, radiusDp).toFloat())
        return shape
    }

    /** A rounded box with a border; `dashed` for dev builds and the Add tile. */
    fun outlined(
        context: Context,
        fill: Int,
        stroke: Int,
        radiusDp: Float,
        dashed: Boolean
    ): GradientDrawable {
        val shape = rounded(context, fill, radiusDp)
        if (dashed) shape.setStroke(
            max(1, dp(context, 1.5f)),
            stroke,
            dp(context, 5f).toFloat(),
            dp(context, 4f).toFloat()
        )
        else shape.setStroke(max(1, dp(context, 1f)), stroke)
        return shape
    }

    /** A fully rounded pill. */
    fun pill(color: Int): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.setCornerRadius(9999f)
        return shape
    }

    fun oval(color: Int): GradientDrawable {
        val shape = GradientDrawable()
        shape.setShape(GradientDrawable.OVAL)
        shape.setColor(color)
        return shape
    }

    /** A gradient, `orientation` as GradientDrawable takes it, with an optional corner radius. */
    fun gradient(
        context: Context,
        colors: IntArray?,
        orientation: GradientDrawable.Orientation?,
        radiusDp: Float
    ): GradientDrawable {
        val shape = GradientDrawable(orientation, colors)
        shape.setCornerRadius(dp(context, radiusDp).toFloat())
        return shape
    }

    /** A pressable background: `color` (transparent for none) with corner radii and an ink ripple. */
    fun pressable(context: Context, color: Int, topDp: Float, bottomDp: Float): Drawable {
        val top = dp(context, topDp).toFloat()
        val bottom = dp(context, bottomDp).toFloat()
        val radii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.setCornerRadii(radii)
        val mask = GradientDrawable()
        mask.setColor(Color.WHITE)
        mask.setCornerRadii(radii)
        return RippleDrawable(
            ColorStateList.valueOf(RIPPLE),
            if (color == Color.TRANSPARENT) null else shape,
            mask
        )
    }

    /** A ripple over any background. */
    fun pressable(context: Context, background: Drawable?, radiusDp: Float): Drawable {
        return RippleDrawable(
            ColorStateList.valueOf(RIPPLE),
            background,
            rounded(context, Color.WHITE, radiusDp)
        )
    }

    /** `color` at `alpha` (0 to 1). */
    @JvmStatic
    fun alpha(color: Int, alpha: Float): Int {
        return (color and 0x00FFFFFF) or (Math.round(alpha * 255) shl 24)
    }

    /** Parses an applet accent like `#5E1A14`, or returns `fallback`. */
    fun parse(color: String?, fallback: Int): Int {
        if (color == null || color.isEmpty()) return fallback
        try {
            return Color.parseColor(if (color.startsWith("#")) color else "#" + color)
        } catch (e: IllegalArgumentException) {
            return fallback
        }
    }

    // -----------------------------------------------------------------------------------------
    // Window
    /** The manager window's system bars: the page colour, with icons that contrast with it. */
    @Suppress("deprecation")
    @JvmStatic
    fun applySystemBars(activity: Activity) {
        activity.getWindow().setStatusBarColor(PAGE)
        activity.getWindow().setNavigationBarColor(if (dark()) PAGE else CARD)
        val lightBars = !dark()
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = activity.getWindow().getInsetsController()
            if (controller == null) return
            val mask =
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (lightBars) mask else 0, mask)
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(
                if (lightBars) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
            )
        }
    }
    // -----------------------------------------------------------------------------------------
    // Themes and colours
    /**
     * The four looks. Solarized is the original cream and Cardinal palette and the default;
     * Light is plain white; Dimmed is a soft slate dark; Dark is true black for OLED screens.
     * The choice is saved on the phone and applied before any Moksha view is built.
    */
    enum class Theme(
        val id: String,
        val label: String,
        val description: String,
        val dark: Boolean
    ) {
        SOLARIZED("solarized", "Solarized", "Warm cream, Cardinal red", false),
        LIGHT("light", "Light", "Crisp white", false),
        DIMMED("dimmed", "Dimmed", "Soft dark slate", true),
        DARK("dark", "Dark", "True black for OLED", true);

        companion object {
            /** The theme saved as `id`, or Solarized. */
            fun of(id: String?): Theme {
                for (theme in entries) if (theme.id == id) return theme
                return SOLARIZED
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Type (plan 5.2)
    /** Text styles as size sp, line height sp, Manrope weight, letter spacing em, mono. */
    enum class Style(
        val size: Float,
        val line: Float,
        val weight: Int,
        val spacing: Float,
        val mono: Boolean
    ) {
        LARGE_TITLE(32f, 38f, 700, -0.02f, false),
        BAR_TITLE(17f, 22f, 600, 0f, false),
        SHEET_TITLE(20f, 26f, 700, 0f, false),

        /** A card or hero heading between the bar title and the large title. */
        HEADLINE(22f, 28f, 700, -0.01f, false),
        ROW_TITLE(16f, 21f, 500, 0f, false),
        SUBTITLE(13f, 17f, 400, 0f, false),
        VALUE(15f, 20f, 400, 0f, false),

        /** Running text in pages, notes and sheets. */
        BODY(15f, 21f, 400, 0f, false),
        BODY_STRONG(15f, 21f, 600, 0f, false),
        SECTION(12f, 16f, 600, 0.08f, false),
        FOOTER(13f, 18f, 400, 0f, false),
        BUTTON(16f, 20f, 600, 0f, false),
        BUTTON_SMALL(14f, 18f, 600, 0f, false),

        /** Pills, badges and chips. */
        LABEL(12f, 16f, 600, 0.01f, false),

        /** Tab bar labels. */
        TAB(11f, 13f, 600, 0.01f, false),

        /** Large numbers in stat cards. */
        STAT(26f, 30f, 800, -0.02f, false),
        MONO(12.5f, 18f, 400, 0f, true),
        MONO_MEDIUM(12.5f, 18f, 500, 0f, true),

        /** The device code display. */
        MONO_LARGE(28f, 34f, 500, 0.08f, true)
    }

    /** A span that sets a typeface inside a text, for bold lead-ins and inline code. */
    class FontSpan(private val typeface: Typeface?) : MetricAffectingSpan() {
        override fun updateMeasureState(paint: TextPaint) {
            paint.setTypeface(typeface)
        }

        override fun updateDrawState(paint: TextPaint) {
            paint.setTypeface(typeface)
        }
    }
}
