package computer.nirvana.moksha.settings

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import computer.nirvana.moksha.R
import java.util.Locale

/**
 * Status marks: pills, count and corner badges, dots, the status chip and notes (banners and
 * callouts), and the "Preview" marker. Every mark carries text, so colour is never the only signal.
 */
object Status {
    /** Re-reads the tones and notes from the current [Brand] theme. */
    fun reload() {
        Tone.GREEN.set(Brand.PILL_GREEN_BG, Brand.PILL_GREEN_FG, Brand.DOT_GREEN)
        Tone.RED.set(Brand.PILL_RED_BG, Brand.PILL_RED_FG, Brand.DOT_RED)
        Tone.AMBER.set(Brand.PILL_AMBER_BG, Brand.PILL_AMBER_FG, Brand.DOT_AMBER)
        Tone.BLUE.set(Brand.PILL_BLUE_BG, Brand.PILL_BLUE_FG, Brand.DOT_BLUE)
        Tone.PURPLE.set(Brand.PILL_PURPLE_BG, Brand.PILL_PURPLE_FG, Brand.TILE_ASSISTANT)
        Tone.GRAY.set(Brand.PILL_GRAY_BG, Brand.PILL_GRAY_FG, Brand.DOT_GRAY)
        note(Note.INFO, Brand.NOTE_INFO_BG, Brand.NOTE_INFO_FG)
        note(Note.WARN, Brand.NOTE_WARN_BG, Brand.NOTE_WARN_FG)
        note(Note.ERROR, Brand.NOTE_ERROR_BG, Brand.NOTE_ERROR_FG)
        note(Note.GRAY, Brand.PILL_GRAY_BG, Brand.INK)
    }

    private fun note(note: Note, background: Int, foreground: Int) {
        note.background = background
        note.foreground = foreground
    }

    // -----------------------------------------------------------------------------------------
    // Pills
    /** A status pill: text on a tinted, fully rounded background. */
    fun pill(context: Context, text: String?, tone: Tone): TextView {
        val pill = Brand.text(context, text, Brand.Style.LABEL, tone.foreground)
        pill.setGravity(Gravity.CENTER)
        pill.setSingleLine(true)
        pill.setPadding(
            Brand.dp(context, 9f),
            Brand.dp(context, 3f),
            Brand.dp(context, 9f),
            Brand.dp(context, 3f)
        )
        pill.setBackground(Brand.pill(tone.background))
        return pill
    }

    /** A pill with a leading dot ("● Running"). */
    fun dotPill(context: Context, text: String?, tone: Tone): TextView {
        val pill = pill(context, text, tone)
        val size = Brand.dp(context, 6f)
        val dot = Brand.oval(tone.dot)
        dot.setSize(size, size)
        pill.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
        pill.setCompoundDrawablePadding(Brand.dp(context, 5f))
        return pill
    }

    /** A pill with a leading 12 dp line icon (check, close, clock). */
    fun iconPill(context: Context, text: String?, tone: Tone, icon: Int): TextView {
        val pill = pill(context, text, tone)
        var drawable = context.getDrawable(icon)
        if (drawable != null) {
            drawable = drawable.mutate()
            drawable.setTint(tone.foreground)
            val size = Brand.dp(context, 12f)
            drawable.setBounds(0, 0, size, size)
            pill.setCompoundDrawablesRelative(drawable, null, null, null)
            pill.setCompoundDrawablePadding(Brand.dp(context, 4f))
        }
        return pill
    }

    /** A monospace error-code pill, "NOT_FOUND". */
    fun codePill(context: Context, code: String?): TextView {
        val pill = pill(context, code, Tone.RED)
        Brand.style(pill, Brand.Style.MONO_MEDIUM, Tone.RED.foreground)
        pill.setPadding(
            Brand.dp(context, 7f),
            Brand.dp(context, 2f),
            Brand.dp(context, 7f),
            Brand.dp(context, 2f)
        )
        pill.setBackground(Brand.rounded(context, Tone.RED.background, 6f))
        return pill
    }

    /** Log type pills: INPUT, SNAPSHOT, NAV, SERVELET, HOST, CONSOLE. */
    fun typePill(context: Context, type: String?): TextView {
        val tone: Tone?
        when (if (type == null) "" else type.uppercase(Locale.getDefault())) {
            "INPUT" -> tone = Tone.BLUE
            "SNAPSHOT" -> tone = Tone.GREEN
            "NAV" -> tone = Tone.PURPLE
            "SERVELET" -> tone = Tone.AMBER
            "HOST", "ERROR" -> tone = Tone.RED
            else -> tone = Tone.GRAY
        }
        val pill =
            pill(context, if (type == null) "" else type.uppercase(Locale.getDefault()), tone)
        Brand.style(pill, Brand.Style.MONO_MEDIUM, tone.foreground)
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        pill.setPadding(
            Brand.dp(context, 6f),
            Brand.dp(context, 1f),
            Brand.dp(context, 6f),
            Brand.dp(context, 1f)
        )
        pill.setBackground(Brand.rounded(context, tone.background, 5f))
        return pill
    }

    /** The gray "Preview" marker for sample data. */
    fun preview(context: Context): TextView {
        val pill = pill(context, "Preview", Tone.GRAY)
        pill.setContentDescription("Preview, sample data")
        return pill
    }

    // -----------------------------------------------------------------------------------------
    // Badges and dots
    /** A red numeric badge for icons, tabs and chips; "99+" over 99. */
    fun badge(context: Context, count: Int): TextView {
        val badge = Brand.text(
            context,
            if (count > 99) "99+" else count.toString(),
            Brand.Style.LABEL,
            if (Brand.dark()) Brand.PAGE else Color.WHITE
        )
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        badge.setGravity(Gravity.CENTER)
        badge.setSingleLine(true)
        val min = Brand.dp(context, 18f)
        badge.setMinWidth(min)
        badge.setMinHeight(min)
        badge.setPadding(Brand.dp(context, 5f), 0, Brand.dp(context, 5f), 0)
        badge.setBackground(Brand.pill(Brand.BRICK))
        badge.setContentDescription(if (count == 1) "1 new" else count.toString() + " new")
        return badge
    }

    /** A small round corner badge for grid tiles: a white ring around a coloured disc with a glyph. */
    fun cornerBadge(context: Context, color: Int, icon: Int, description: String?): View {
        val badge = FrameLayout(context)
        val shape = Brand.oval(color)
        shape.setStroke(Brand.dp(context, 2f), Brand.CARD)
        badge.setBackground(shape)
        if (icon != 0) {
            val glyph = Brand.icon(context, icon, Color.WHITE)
            val size = Brand.dp(context, 11f)
            badge.addView(glyph, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }
        badge.setContentDescription(description)
        return badge
    }

    /** A status dot; `description` is spoken, since a dot alone carries no text. */
    fun dot(context: Context, color: Int, sizeDp: Int, description: String?): View {
        val dot = View(context)
        dot.setBackground(Brand.oval(color))
        dot.setLayoutParams(
            LinearLayout.LayoutParams(
                Brand.dp(context, sizeDp.toFloat()),
                Brand.dp(context, sizeDp.toFloat())
            )
        )
        if (description != null) dot.setContentDescription(description)
        else dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return dot
    }

    /** A status chip with a dot, "● Runtime healthy · Moksha 0.3.1", on white with a hairline border. */
    fun statusChip(context: Context, text: String?, dotColor: Int, click: Runnable?): LinearLayout {
        val chip = LinearLayout(context)
        chip.setOrientation(LinearLayout.HORIZONTAL)
        chip.setGravity(Gravity.CENTER_VERTICAL)
        chip.setPadding(
            Brand.dp(context, 12f),
            Brand.dp(context, 6f),
            Brand.dp(context, 14f),
            Brand.dp(context, 6f)
        )
        val shape = Brand.pill(Brand.CARD)
        shape.setStroke(Brand.hairline(context) * 2, Brand.LINE)
        chip.setBackground(if (click == null) shape else Brand.pressable(context, shape, 999f))
        val dot = dot(context, dotColor, 8, null)
        val dotLayout = LinearLayout.LayoutParams(Brand.dp(context, 8f), Brand.dp(context, 8f))
        dotLayout.setMarginEnd(Brand.dp(context, 8f))
        chip.addView(dot, dotLayout)
        chip.addView(Brand.text(context, text, Brand.Style.SUBTITLE, Brand.INK))
        chip.setContentDescription(text)
        if (click != null) {
            chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
            chip.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        }
        return chip
    }

    // -----------------------------------------------------------------------------------------
    // Notes
    /**
     * A note (banner or callout): icon, an optional bold lead-in, and body text, on the kind's tint.
     * Used for warnings, information, errors and the offline and rate-limited states.
    */
    fun note(context: Context, kind: Note, lead: String?, body: CharSequence?): LinearLayout {
        return note(context, kind, kind.icon, lead, body)
    }

    fun note(
        context: Context,
        kind: Note,
        icon: Int,
        lead: String?,
        body: CharSequence?
    ): LinearLayout {
        val note = LinearLayout(context)
        note.setOrientation(LinearLayout.HORIZONTAL)
        val pad = Brand.dp(context, 14f)
        note.setPadding(pad, Brand.dp(context, 12f), pad, Brand.dp(context, 12f))
        note.setBackground(Brand.rounded(context, kind.background, 12f))
        if (icon != 0) {
            val glyph = Brand.icon(context, icon, kind.foreground)
            val layout = LinearLayout.LayoutParams(Brand.dp(context, 20f), Brand.dp(context, 20f))
            layout.setMarginEnd(Brand.dp(context, 10f))
            layout.topMargin = Brand.dp(context, 1f)
            note.addView(glyph, layout)
        }
        val text = SpannableStringBuilder()
        if (lead != null && !lead.isEmpty()) {
            text.append(lead)
            text.setSpan(
                Brand.weight(context, 700),
                0,
                lead.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (body != null && body.length > 0) text.append(' ')
        }
        if (body != null) text.append(body)
        val label = Brand.text(context, text, Brand.Style.SUBTITLE, kind.foreground)
        label.setLineSpacing(0f, 1f)
        if (Build.VERSION.SDK_INT >= 28) label.setLineHeight(Brand.sp(context, 18f))
        note.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        note.setFocusable(true)
        note.setContentDescription(text.toString())
        return note
    }

    /** Pill tones (plan 5.1). */
    enum class Tone(background: Int, foreground: Int, dot: Int) {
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

        var background: Int = 0
        var foreground: Int = 0
        var dot: Int = 0

        init {
            set(background, foreground, dot)
        }

        fun set(background: Int, foreground: Int, dot: Int) {
            this.background = background
            this.foreground = foreground
            this.dot = dot
        }
    }

    /** Note kinds: blue information, amber warning, red error, gray neutral (offline). */
    enum class Note(var background: Int, var foreground: Int, val icon: Int) {
        INFO(Brand.NOTE_INFO_BG, Brand.NOTE_INFO_FG, R.drawable.ns_info),
        WARN(Brand.NOTE_WARN_BG, Brand.NOTE_WARN_FG, R.drawable.ns_warning),
        ERROR(Brand.NOTE_ERROR_BG, Brand.NOTE_ERROR_FG, R.drawable.ns_warning),
        GRAY(Brand.PILL_GRAY_BG, Brand.INK, R.drawable.ns_info)
    }
}
