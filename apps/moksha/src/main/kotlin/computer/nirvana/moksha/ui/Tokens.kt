package computer.nirvana.moksha.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton
import computer.nirvana.moksha.AppletIcons
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * The management UI's design tokens and shared pieces: the fixed Moksha palette in light and
 * dark, the type scale, and the tiles, chips, buttons, headers and rows every screen uses.
 */
class Tokens(private val context: Context) {
    /** Type roles, as {size sp, line height sp, weight}. */
    enum class Type(val size: Int, val line: Int, val weight: Int) {
        HEADLINE(26, 32, 700), TITLE_LARGE(22, 28, 600), TITLE(18, 24, 600), TITLE_MEDIUM(
            16,
            22,
            600
        ),
        BODY_LARGE(16, 24, 400), BODY_MEDIUM(14, 20, 400), BODY_SMALL(12, 16, 400),
        LABEL_LARGE(15, 20, 600), LABEL_MEDIUM(12, 16, 600), SECTION(12, 16, 700)
    }

    /** Chip colors: blue information, green verified, amber attention, red failure, grey neutral. */
    enum class Chip {
        INFO, SUCCESS, WARNING, DANGER, NEUTRAL, DARK
    }

    /** The Moksha theme these colours belong to. */
    @JvmField val theme: Brand.Theme?
    @JvmField val dark: Boolean
    @JvmField val surface: Int
    @JvmField val surfaceContainerLow: Int
    @JvmField val surfaceContainer: Int
    @JvmField val surfaceContainerHigh: Int
    @JvmField val onSurface: Int
    @JvmField val onSurfaceVariant: Int
    @JvmField val primary: Int
    @JvmField val onPrimary: Int
    @JvmField val secondaryContainer: Int
    @JvmField val onSecondaryContainer: Int
    @JvmField val errorContainer: Int
    @JvmField val onErrorContainer: Int
    @JvmField val outlineVariant: Int
    @JvmField val outline: Int

    /** The dark Moksha chrome: review header, menu header, website bar and notice headers. */
    @JvmField val chrome: Int
    @JvmField val onChrome: Int
    @JvmField val onChromeVariant: Int
    @JvmField val chromeButton: Int
    @JvmField val tile: Int
    @JvmField val onTile: Int
    @JvmField val danger: Int
    @JvmField val onDanger: Int
    @JvmField val successContainer: Int
    @JvmField val onSuccessContainer: Int
    @JvmField val warningContainer: Int
    @JvmField val onWarningContainer: Int
    @JvmField val scrim: Int

    init {
        // Every colour comes from the Moksha theme the person picked in Settings, so the shell,
        // its dialogs and the settings screens always match.
        Brand.init(context)
        theme = Brand.theme()
        dark = Brand.dark()
        surface = Brand.PAGE
        surfaceContainerLow = Brand.CARD
        surfaceContainer = if (Brand.dark()) Brand.SHEET else Brand.CARD
        surfaceContainerHigh = Brand.FIELD
        onSurface = Brand.INK
        onSurfaceVariant = Brand.MUTED
        primary = Brand.ACCENT
        onPrimary = Brand.ON_ACCENT
        secondaryContainer = Brand.ACCENT_TINT
        onSecondaryContainer = Brand.ACCENT
        errorContainer = Brand.PILL_RED_BG
        onErrorContainer = Brand.PILL_RED_FG
        outlineVariant = Brand.LINE
        outline = Brand.FAINT
        chrome = if (Brand.dark()) Brand.SHEET else Brand.INK
        onChrome = if (Brand.dark()) Brand.INK else Color.WHITE
        onChromeVariant =
            if (Brand.dark()) Brand.MUTED else Brand.blend(Color.WHITE, Brand.INK, 0.62f)
        chromeButton = if (Brand.dark()) Brand.FIELD else Brand.blend(Color.WHITE, Brand.INK, 0.18f)
        tile = Brand.FIELD
        onTile = Brand.MUTED
        danger = Brand.DANGER
        onDanger = Brand.ON_DANGER
        successContainer = Brand.PILL_GREEN_BG
        onSuccessContainer = Brand.PILL_GREEN_FG
        warningContainer = Brand.PILL_AMBER_BG
        onWarningContainer = Brand.PILL_AMBER_FG
        scrim = Brand.SCRIM
    }

    fun context(): Context {
        return context
    }

    fun dp(value: Float): Int {
        return Math.round(value * context.getResources().getDisplayMetrics().density)
    }

    // -----------------------------------------------------------------------------------------
    // Text and icons
    /** A text view in one of the type roles. Sizes are in sp, so they follow the system font scale. */
    fun text(value: CharSequence?, type: Type, color: Int): TextView {
        val view = TextView(context)
        view.setText(value)
        style(view, type, color)
        return view
    }

    fun style(view: TextView, type: Type, color: Int) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, type.size.toFloat())
        view.setLineSpacing(0f, 1f)
        if (Build.VERSION.SDK_INT >= 28) {
            view.setLineHeight(
                Math.round(
                    TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP,
                        type.line.toFloat(),
                        context.getResources().getDisplayMetrics()
                    )
                )
            )
            view.setTypeface(Typeface.create(Typeface.DEFAULT, type.weight, false))
        } else {
            view.setTypeface(
                if (type.weight >= 600) Typeface.DEFAULT_BOLD else if (type.weight >= 500) Typeface.create(
                    "sans-serif-medium",
                    Typeface.NORMAL
                ) else Typeface.DEFAULT
            )
        }
        if (type == Type.SECTION) view.setLetterSpacing(0.06f)
        view.setTextColor(color)
    }

    /** A heading for screen readers. */
    fun heading(value: CharSequence?, type: Type): TextView {
        val view = text(value, type, onSurface)
        ViewCompat.setAccessibilityHeading(view, true)
        return view
    }

    /** A 24 dp icon tinted with `color`. */
    fun icon(drawable: Int, color: Int): ImageView {
        val view = ImageView(context)
        view.setImageResource(drawable)
        view.setImageTintList(ColorStateList.valueOf(color))
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return view
    }

    /** An icon centered in a circle, as the notice screens lead with. */
    fun circleIcon(drawable: Int, background: Int, foreground: Int, sizeDp: Int): View {
        val circle = FrameLayout(context)
        val shape = GradientDrawable()
        shape.setShape(GradientDrawable.OVAL)
        shape.setColor(background)
        circle.setBackground(shape)
        val icon = Math.round(sizeDp * 0.45f)
        circle.addView(
            icon(drawable, foreground),
            FrameLayout.LayoutParams(dp(icon.toFloat()), dp(icon.toFloat()), Gravity.CENTER)
        )
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return circle
    }

    // -----------------------------------------------------------------------------------------
    // Shapes
    fun rounded(color: Int, radiusDp: Float): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.setCornerRadius(dp(radiusDp).toFloat())
        return shape
    }

    /** A rounded box with a 1 dp border; `dashed` for development builds and drop targets. */
    fun outlined(fill: Int, stroke: Int, radiusDp: Float, dashed: Boolean): GradientDrawable {
        val shape = rounded(fill, radiusDp)
        if (dashed) shape.setStroke(max(1, dp(1.5f)), stroke, dp(5f).toFloat(), dp(4f).toFloat())
        else shape.setStroke(max(1, dp(1f)), stroke)
        return shape
    }

    /** A pressable surface: `color` with top and bottom radii (dp) and an onSurface ripple. */
    fun pressable(color: Int, topDp: Float, bottomDp: Float): Drawable {
        val top = dp(topDp).toFloat()
        val bottom = dp(bottomDp).toFloat()
        val radii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.setCornerRadii(radii)
        val mask = GradientDrawable()
        mask.setColor(Color.WHITE)
        mask.setCornerRadii(radii)
        val ripple = (onSurface and 0x00ffffff) or 0x1f000000
        return RippleDrawable(
            ColorStateList.valueOf(ripple),
            if (color == Color.TRANSPARENT) null else shape,
            mask
        )
    }

    /** A ripple over any background drawable. */
    fun pressable(background: Drawable?, radiusDp: Float): Drawable {
        val mask = rounded(Color.WHITE, radiusDp)
        val ripple = (onSurface and 0x00ffffff) or 0x1f000000
        return RippleDrawable(ColorStateList.valueOf(ripple), background, mask)
    }

    fun divider(): View {
        val line = View(context)
        line.setBackgroundColor(outlineVariant)
        line.setLayoutParams(LinearLayout.LayoutParams(-1, max(1, dp(1f))))
        return line
    }

    /** The applet's grey rounded tile with its initials; `dashed` marks a development build, `faded` one that can't run. */
    fun tile(name: String?, sizeDp: Int, dashed: Boolean, faded: Boolean): TextView {
        val view = TextView(context)
        view.setText(initials(name))
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, max(12f, sizeDp * 0.32f))
        view.setTypeface(Typeface.DEFAULT_BOLD)
        view.setTextColor(if (faded) (onTile and 0x00ffffff) or 0x66000000 else onTile)
        view.setGravity(Gravity.CENTER)
        val fill = if (faded) (tile and 0x00ffffff) or -0x67000000 else tile
        view.setBackground(
            if (dashed) outlined(
                surface,
                outline,
                sizeDp * 0.24f,
                true
            ) else rounded(fill, sizeDp * 0.24f)
        )
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        view.setIncludeFontPadding(false)
        return view
    }

    /** The applet's `shell.icon` with rounded corners, or its letter tile when it has none. */
    /** The applet's icon on its accent, as the launcher shows it, or the letter tile when it has no icon. */
    fun appletTile(
        name: String?,
        accent: String?,
        iconPath: String?,
        sizeDp: Int,
        dashed: Boolean,
        faded: Boolean
    ): View {
        if (AppletIcons.decode(iconPath) == null) return tile(name, sizeDp, dashed, faded)
        val view = ImageView(context)
        view.setImageBitmap(AppletIcons.visible(name, accent, iconPath))
        view.setScaleType(ImageView.ScaleType.CENTER_CROP)
        val radius = dp(Math.round(sizeDp * 0.24f).toFloat()).toFloat()
        view.setOutlineProvider(object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius)
            }
        })
        view.setClipToOutline(true)
        if (faded) view.setAlpha(0.6f)
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return view
    }

    fun chip(label: String?, kind: Chip): TextView {
        val background: Int
        val foreground: Int
        when (kind) {
            Chip.INFO -> {
                background = secondaryContainer
                foreground = onSecondaryContainer
            }

            Chip.SUCCESS -> {
                background = successContainer
                foreground = onSuccessContainer
            }

            Chip.WARNING -> {
                background = warningContainer
                foreground = onWarningContainer
            }

            Chip.DANGER -> {
                background = errorContainer
                foreground = onErrorContainer
            }

            Chip.DARK -> {
                background = onSurface
                foreground = surface
            }

            else -> {
                background = surfaceContainerHigh
                foreground = onSurfaceVariant
            }
        }
        val chip = text(label, Type.LABEL_MEDIUM, foreground)
        chip.setGravity(Gravity.CENTER)
        chip.setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
        chip.setBackground(rounded(background, 8f))
        return chip
    }

    /** Reverse the wheel on dark chrome so it stays legible. */
    fun logo(sizeDp: Int): ImageView {
        val view = ImageView(context)
        view.setImageResource(R.drawable.ic_moksha_mark)
        view.setImageTintList(ColorStateList.valueOf(onChrome))
        view.setScaleType(ImageView.ScaleType.FIT_CENTER)
        val inset = Math.round(dp(sizeDp.toFloat()) * 0.14f)
        view.setPadding(inset, inset, inset, inset)
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return view
    }

    // -----------------------------------------------------------------------------------------
    // Buttons
    private fun base(label: String?, fill: Int, textColor: Int, stroke: Int): MaterialButton {
        val button = MaterialButton(context)
        button.setText(label)
        button.setAllCaps(false)
        button.setBackgroundTintList(ColorStateList.valueOf(fill))
        button.setTextColor(textColor)
        button.setRippleColor(ColorStateList.valueOf((textColor and 0x00ffffff) or 0x29000000))
        button.setCornerRadius(dp(12f))
        button.setInsetTop(0)
        button.setInsetBottom(0)
        button.setMinHeight(dp(52f))
        button.setMinimumHeight(dp(52f))
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        button.setLetterSpacing(0f)
        if (stroke != 0) {
            button.setStrokeColor(ColorStateList.valueOf(stroke))
            button.setStrokeWidth(max(1, dp(1f)))
        }
        button.setElevation(0f)
        button.setStateListAnimator(null)
        return button
    }

    /** The screen's main action: filled blue. */
    fun button(label: String?): MaterialButton {
        return base(label, primary, onPrimary, 0)
    }

    /** A secondary action: outlined. */
    fun outlinedButton(label: String?): MaterialButton {
        return base(label, surface, onSurface, outlineVariant)
    }

    /** An action that deletes or signs out: filled red. */
    fun dangerButton(label: String?): MaterialButton {
        return base(label, danger, onDanger, 0)
    }

    /** An outlined button with red text, for a destructive action that opens a confirmation. */
    fun dangerOutlinedButton(label: String?): MaterialButton {
        return base(label, surface, danger, outlineVariant)
    }

    /** A compact pill button for rows and cards. */
    fun smallButton(label: String?, filled: Boolean): MaterialButton {
        val button = if (filled) button(label) else outlinedButton(label)
        button.setCornerRadius(dp((if (filled) 22 else 12).toFloat()))
        button.setMinHeight(dp(44f))
        button.setMinimumHeight(dp(44f))
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        button.setPadding(dp(18f), 0, dp(18f), 0)
        return button
    }

    /** A blue text link, at least 48 dp tall. */
    fun linkButton(label: String?): MaterialButton {
        val button = MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle)
        button.setText(label)
        button.setAllCaps(false)
        button.setTextColor(primary)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        button.setLetterSpacing(0f)
        button.setMinHeight(dp(48f))
        return button
    }

    // -----------------------------------------------------------------------------------------
    // Headers and rows
    /** A page header: Back (or Close) and the title, over a divider. */
    fun header(title: String?, close: Boolean, back: Runnable): LinearLayout {
        val column = LinearLayout(context)
        column.setOrientation(LinearLayout.VERTICAL)
        val row = LinearLayout(context)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setMinimumHeight(dp(64f))
        row.setPadding(dp(4f), 0, dp(16f), 0)
        val button = iconButton(
            if (close) R.drawable.ic_close else R.drawable.ic_back,
            onSurface,
            if (close) "Close" else "Back"
        )
        button.setOnClickListener(View.OnClickListener { v: View? -> back.run() })
        row.addView(button, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        val text = heading(title, Type.TITLE_LARGE)
        text.setSingleLine(true)
        text.setEllipsize(TextUtils.TruncateAt.END)
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(dp(8f))
        row.addView(text, layout)
        column.addView(row)
        column.addView(divider())
        return column
    }

    /** The dark Moksha bar: the mark, a title, and an optional trailing label or Close. */
    fun chromeHeader(title: String?, trailing: String?, close: Runnable?): LinearLayout {
        val row = LinearLayout(context)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setBackgroundColor(chrome)
        row.setMinimumHeight(dp(56f))
        row.setPadding(dp(16f), 0, dp((if (close == null) 16 else 4).toFloat()), 0)
        row.addView(logo(26), LinearLayout.LayoutParams(dp(26f), dp(26f)))
        val text = text(title, Type.TITLE_MEDIUM, onChrome)
        ViewCompat.setAccessibilityHeading(text, true)
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(dp(12f))
        row.addView(text, layout)
        if (trailing != null) row.addView(text(trailing, Type.BODY_MEDIUM, onChromeVariant))
        if (close != null) {
            val button = iconButton(R.drawable.ic_close, onChrome, "Close")
            button.setOnClickListener(View.OnClickListener { v: View? -> close.run() })
            row.addView(button, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        }
        return row
    }

    fun iconButton(drawable: Int, color: Int, description: String?): ImageButton {
        val button = ImageButton(context)
        button.setImageResource(drawable)
        button.setImageTintList(ColorStateList.valueOf(color))
        button.setBackground(pressable(Color.TRANSPARENT, 24f, 24f))
        button.setContentDescription(description)
        return button
    }

    /** An uppercase section label. */
    fun section(label: String): TextView {
        val view = text(label.uppercase(Locale.getDefault()), Type.SECTION, onSurfaceVariant)
        ViewCompat.setAccessibilityHeading(view, true)
        view.setPadding(dp(20f), dp(20f), dp(20f), dp(8f))
        return view
    }

    /** A pressable list row: optional icon, label, optional detail, optional trailing view, optional chevron. */
    fun row(
        iconRes: Int,
        label: String?,
        detail: String?,
        trailing: View?,
        chevron: Boolean,
        labelColor: Int,
        click: Runnable?
    ): LinearLayout {
        val row = LinearLayout(context)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setMinimumHeight(dp(56f))
        row.setPadding(dp(20f), dp(10f), dp(16f), dp(10f))
        if (iconRes != 0) {
            row.addView(
                icon(
                    iconRes,
                    if (labelColor == onSurface) onSurfaceVariant else labelColor
                ), LinearLayout.LayoutParams(dp(22f), dp(22f))
            )
        }
        val text = LinearLayout(context)
        text.setOrientation(LinearLayout.VERTICAL)
        text.addView(text(label, Type.BODY_LARGE, labelColor))
        if (detail != null) text.addView(text(detail, Type.BODY_MEDIUM, onSurfaceVariant))
        val textLayout = LinearLayout.LayoutParams(0, -2, 1f)
        textLayout.setMarginStart(if (iconRes == 0) 0 else dp(16f))
        row.addView(text, textLayout)
        if (trailing != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(dp(8f))
            row.addView(trailing, layout)
        }
        if (chevron) {
            val layout = LinearLayout.LayoutParams(dp(20f), dp(20f))
            layout.setMarginStart(dp(8f))
            row.addView(icon(R.drawable.ic_chevron, onSurfaceVariant), layout)
        }
        if (click != null) {
            row.setBackground(pressable(Color.TRANSPARENT, 0f, 0f))
            row.setClickable(true)
            row.setFocusable(true)
            row.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        }
        return row
    }

    /** A label and value on one line, as in the details tables. */
    fun pair(label: String?, value: String?): LinearLayout {
        val row = LinearLayout(context)
        row.setPadding(dp(20f), dp(6f), dp(20f), dp(6f))
        row.addView(
            text(label, Type.BODY_MEDIUM, onSurfaceVariant),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val text = text(value, Type.BODY_MEDIUM, onSurface)
        text.setGravity(Gravity.END)
        text.setTypeface(text.getTypeface(), Typeface.BOLD)
        row.addView(text, LinearLayout.LayoutParams(0, -2, 1.4f))
        row.setFocusable(true)
        row.setContentDescription(label + ": " + value)
        return row
    }

    /** A colored box with an icon and text, for warnings and confirmations. */
    fun banner(
        iconRes: Int,
        title: String?,
        body: String?,
        background: Int,
        foreground: Int,
        border: Int
    ): LinearLayout {
        val box = LinearLayout(context)
        box.setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        box.setBackground(
            if (border == 0) rounded(background, 16f) else outlined(
                background,
                border,
                16f,
                false
            )
        )
        if (iconRes != 0) box.addView(
            icon(iconRes, foreground),
            LinearLayout.LayoutParams(dp(22f), dp(22f))
        )
        val text = LinearLayout(context)
        text.setOrientation(LinearLayout.VERTICAL)
        if (title != null) text.addView(text(title, Type.TITLE_MEDIUM, foreground))
        if (body != null) text.addView(text(body, Type.BODY_MEDIUM, foreground))
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(if (iconRes == 0) 0 else dp(12f))
        box.addView(text, layout)
        return box
    }

    /** Layout with horizontal page margins and a top gap. */
    fun margins(horizontalDp: Int, topDp: Int): LinearLayout.LayoutParams {
        val layout = LinearLayout.LayoutParams(-1, -2)
        layout.setMargins(
            dp(horizontalDp.toFloat()),
            dp(topDp.toFloat()),
            dp(horizontalDp.toFloat()),
            0
        )
        return layout
    }

    /**
     * A command the user runs on their computer, in a monospace box with a 48 dp Copy button.
     * Copying confirms itself on Android 13 and later; earlier versions get a short toast.
    */
    fun commandBox(command: String?): View {
        val box = LinearLayout(context)
        box.setGravity(Gravity.CENTER_VERTICAL)
        box.setBackground(rounded(surfaceContainer, 12f))
        box.setPadding(dp(16f), dp(4f), dp(4f), dp(4f))
        val code = text(command, Type.BODY_MEDIUM, onSurface)
        code.setTypeface(Typeface.MONOSPACE)
        code.setTextIsSelectable(true)
        code.setPadding(0, dp(8f), dp(8f), dp(8f))
        box.addView(code, LinearLayout.LayoutParams(0, -2, 1f))
        val copy = iconButton(R.drawable.ic_copy, onSurfaceVariant, "Copy command")
        copy.setOnClickListener(View.OnClickListener { v: View? ->
            copy(
                "Hacklet command",
                command
            )
        })
        box.addView(copy, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        return box
    }

    fun copy(label: String?, value: String?) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
        if (clipboard == null) return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    /** Dark status and navigation bar icons in light mode, light ones in dark mode. */
    @Suppress("deprecation")
    fun applySystemBars(activity: Activity) {
        applySystemBars(activity, surface, surface, !dark)
    }

    @Suppress("deprecation")
    fun applySystemBars(activity: Activity, status: Int, navigation: Int, darkIcons: Boolean) {
        activity.getWindow().setStatusBarColor(status)
        activity.getWindow().setNavigationBarColor(navigation)
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = activity.getWindow().getInsetsController()
            if (controller == null) return
            val light =
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (darkIcons) light else 0, light)
        } else if (darkIcons) {
            activity.getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            )
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(0)
        }
    }

    companion object {
        // -----------------------------------------------------------------------------------------
        // Applet tiles and chips
        /** Up to two letters for an applet: the first letters of its first two words, or its first two letters. */
        fun initials(name: String?): String {
            if (name == null || name.trim { it <= ' ' }.isEmpty()) return "?"
            val words: MutableList<String> = ArrayList<String>()
            for (word in name.trim { it <= ' ' }.split("[\\s_-]+".toRegex())
                .dropLastWhile { it.isEmpty() }.toTypedArray()) if (!word.isEmpty()) words.add(word)
            if (words.isEmpty()) return "?"
            val result = StringBuilder()
            if (words.size >= 2) {
                result.appendCodePoint(words.get(0).codePointAt(0))
                    .appendCodePoint(words.get(1).codePointAt(0))
            } else {
                val word = words.get(0)
                result.append(
                    word,
                    0,
                    min(
                        word.length,
                        word.offsetByCodePoints(0, min(2, word.codePointCount(0, word.length)))
                    )
                )
            }
            return result.toString().uppercase(Locale.getDefault())
        }
    }
}
