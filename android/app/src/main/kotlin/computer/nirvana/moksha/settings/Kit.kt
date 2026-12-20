package computer.nirvana.moksha.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.View.OnLongClickListener
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import computer.nirvana.moksha.R
import java.util.Locale
import kotlin.math.max

/**
 * Layout components for Moksha screens: the page scaffold and its top bars (large
 * title, back + large title, centered title, full-screen flow), section headers and footers, the
 * grouped card, every row variant through [Row], the hero, quick-action tiles, the extended
 * FAB, comments, and the empty, loading, error, offline and rate-limited states.
 *
 *
 * Every factory is static and takes a [Context]. A typical screen:
 *
 * <pre>
 * Kit.Page page = new Kit.Page(context, null);
 * page.add(Kit.largeTitle(context, "Data"));
 * page.add(Kit.section(context, "Tools"));
 * Kit.Card card = page.card();
 * card.add(new Kit.Row(context).tile(R.drawable.ns_stethoscope, Brand.TILE_LOGS).title("Diagnostics").chevron().click(open).build());
 * return page.root;
</pre> *
 */
object Kit {
    /** Layout params: full width, `sideDp` side margins, top and bottom margins. */
    fun margins(
        context: Context,
        sideDp: Int,
        topDp: Int,
        bottomDp: Int
    ): LinearLayout.LayoutParams {
        val layout = LinearLayout.LayoutParams(-1, -2)
        layout.setMargins(
            Brand.dp(context, sideDp.toFloat()),
            Brand.dp(context, topDp.toFloat()),
            Brand.dp(context, sideDp.toFloat()),
            Brand.dp(context, bottomDp.toFloat())
        )
        return layout
    }

    // -----------------------------------------------------------------------------------------
    // Top bars
    /** (L) The root-tab header: a large title with trailing round buttons and the avatar. */
    fun largeTitle(context: Context, title: String?, vararg trailing: View?): LinearLayout {
        val bar = horizontal(context)
        bar.setPadding(
            Brand.dp(context, 20f),
            Brand.dp(context, 14f),
            Brand.dp(context, 12f),
            Brand.dp(context, 6f)
        )
        val text = Brand.heading(context, title, Brand.Style.LARGE_TITLE)
        bar.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        for (view in trailing) {
            if (view == null) continue
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(context, 4f))
            bar.addView(view, layout)
        }
        return bar
    }

    /** (B) An accent back link on its own row, the large title, and an optional intro paragraph. */
    fun backTitle(
        context: Context,
        parent: String?,
        back: Runnable,
        title: String?,
        intro: CharSequence?
    ): LinearLayout {
        val column = vertical(context)
        column.setPadding(0, Brand.dp(context, 4f), 0, Brand.dp(context, 6f))
        val link = backLink(context, parent, back)
        val linkLayout = LinearLayout.LayoutParams(-2, -2)
        linkLayout.setMarginStart(Brand.dp(context, 8f))
        column.addView(link, linkLayout)
        val text = Brand.heading(context, title, Brand.Style.LARGE_TITLE)
        text.setPadding(Brand.dp(context, 20f), Brand.dp(context, 2f), Brand.dp(context, 20f), 0)
        column.addView(text)
        if (intro != null) {
            val body = Brand.text(context, intro, Brand.Style.BODY, Brand.MUTED)
            body.setPadding(
                Brand.dp(context, 20f),
                Brand.dp(context, 8f),
                Brand.dp(context, 20f),
                0
            )
            column.addView(body)
        }
        return column
    }

    /** The accent "‹ Parent" link, at least 44 dp tall, read as "Back to Parent". */
    fun backLink(context: Context, parent: String?, back: Runnable): LinearLayout {
        val link = horizontal(context)
        link.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        link.setPadding(Brand.dp(context, 6f), 0, Brand.dp(context, 10f), 0)
        val chevron = Brand.icon(context, R.drawable.ns_chevron_left, Brand.ACCENT)
        link.addView(
            chevron,
            LinearLayout.LayoutParams(Brand.dp(context, 22f), Brand.dp(context, 22f))
        )
        val label = Brand.text(
            context,
            if (parent == null) "Back" else parent,
            Brand.Style.VALUE,
            Brand.ACCENT
        )
        Brand.lines(label, 1)
        link.addView(label)
        link.setBackground(Brand.pressable(context, Color.TRANSPARENT, 10f, 10f))
        link.setContentDescription(if (parent == null) "Back" else "Back to " + parent)
        link.setOnClickListener(View.OnClickListener { v: View? -> back.run() })
        return link
    }

    /** (C) A fixed bar: the back link at the start, a centered bold title, trailing icon buttons. */
    fun bar(
        context: Context,
        parent: String?,
        back: Runnable?,
        title: String?,
        vararg trailing: View?
    ): FrameLayout {
        val bar = FrameLayout(context)
        bar.setBackgroundColor(Brand.PAGE)
        bar.setMinimumHeight(Brand.dp(context, 52f))
        val side = Brand.dp(context, 8f)
        bar.setPadding(side, Brand.dp(context, 4f), side, Brand.dp(context, 4f))
        val text = Brand.heading(context, title, Brand.Style.BAR_TITLE)
        Brand.lines(text, 1)
        text.setGravity(Gravity.CENTER)
        val end = horizontal(context)
        for (view in trailing) if (view != null) end.addView(view)
        if (Brand.fontScale(context) > 1.3f) {
            // Large text outgrows the fixed room beside a centered title: lay the bar out as a row instead,
            // the title taking what the back link and buttons leave and wrapping once.
            val row = horizontal(context)
            row.setGravity(Gravity.CENTER_VERTICAL)
            if (back != null) row.addView(backLink(context, parent, back))
            text.setMaxLines(2)
            val titleLayout = LinearLayout.LayoutParams(0, -2, 1f)
            titleLayout.setMargins(Brand.dp(context, 4f), 0, Brand.dp(context, 4f), 0)
            row.addView(text, titleLayout)
            row.addView(end)
            bar.addView(row, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            return bar
        }
        if (back != null) bar.addView(
            backLink(context, parent, back),
            FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL)
        )
        val titleLayout = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        val room = Brand.dp(context, 96f)
        titleLayout.setMargins(room, 0, room, 0)
        bar.addView(text, titleLayout)
        bar.addView(end, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        return bar
    }

    /** (F) A full-screen flow bar with text actions such as "Skip" and "Done"; either can be null. */
    fun flowBar(
        context: Context,
        start: String?,
        startClick: Runnable?,
        end: String?,
        endClick: Runnable?
    ): FrameLayout {
        val bar = FrameLayout(context)
        bar.setMinimumHeight(Brand.dp(context, 52f))
        bar.setPadding(
            Brand.dp(context, 8f),
            Brand.dp(context, 4f),
            Brand.dp(context, 8f),
            Brand.dp(context, 4f)
        )
        if (start != null) bar.addView(
            Controls.text(context, start, startClick),
            FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL)
        )
        if (end != null) bar.addView(
            Controls.text(context, end, endClick),
            FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL)
        )
        return bar
    }

    /** A round 40 dp icon button inside a 44 dp target, with an optional count badge. */
    fun iconButton(
        context: Context,
        icon: Int,
        description: String?,
        badge: Int,
        click: Runnable
    ): FrameLayout {
        val frame = FrameLayout(context)
        val size = Brand.dp(context, Brand.TOUCH.toFloat())
        frame.setMinimumWidth(size)
        frame.setMinimumHeight(size)
        val circle = FrameLayout(context)
        circle.setBackground(Brand.pressable(context, Brand.oval(Brand.CARD), 20f))
        circle.addView(
            Brand.icon(context, icon, Brand.INK),
            FrameLayout.LayoutParams(Brand.dp(context, 21f), Brand.dp(context, 21f), Gravity.CENTER)
        )
        frame.addView(
            circle,
            FrameLayout.LayoutParams(Brand.dp(context, 40f), Brand.dp(context, 40f), Gravity.CENTER)
        )
        if (badge > 0) {
            val count = Status.badge(context, badge)
            count.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            frame.addView(count, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        }
        frame.setContentDescription(if (badge > 0) description + ", " + badge else description)
        frame.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return frame
    }

    /** A round avatar: initials on Cardinal, or a person glyph when `initials` is null. */
    fun avatar(
        context: Context,
        initials: String?,
        sizeDp: Int,
        description: String?,
        click: Runnable?
    ): FrameLayout {
        val frame = FrameLayout(context)
        val touch =
            Brand.dp(context, max(sizeDp, if (click == null) sizeDp else Brand.TOUCH).toFloat())
        frame.setMinimumWidth(touch)
        frame.setMinimumHeight(touch)
        val face: View?
        if (initials == null) {
            val circle = FrameLayout(context)
            circle.setBackground(Brand.oval(Brand.ACCENT_TINT))
            val glyph = Math.round(sizeDp * 0.56f)
            circle.addView(
                Brand.icon(context, R.drawable.ns_person, Brand.ACCENT), FrameLayout.LayoutParams(
                    Brand.dp(context, glyph.toFloat()),
                    Brand.dp(context, glyph.toFloat()),
                    Gravity.CENTER
                )
            )
            face = circle
        } else {
            val letters = Brand.text(context, initials, Brand.Style.LABEL, Brand.ON_ACCENT)
            letters.setTextSize(TypedValue.COMPLEX_UNIT_SP, max(10f, sizeDp * 0.38f))
            letters.setTypeface(Brand.manrope(context, 700))
            letters.setGravity(Gravity.CENTER)
            letters.setBackground(Brand.oval(Brand.ACCENT))
            face = letters
        }
        face.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        frame.addView(
            face,
            FrameLayout.LayoutParams(
                Brand.dp(context, sizeDp.toFloat()),
                Brand.dp(context, sizeDp.toFloat()),
                Gravity.CENTER
            )
        )
        if (description != null) frame.setContentDescription(description)
        if (click != null) {
            frame.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
            frame.setBackground(Brand.pressable(context, Color.TRANSPARENT, 999f, 999f))
        }
        return frame
    }

    /** A section header with a trailing accent link ("See all", "Manage"). */
    fun section(context: Context, label: String?, link: String?, click: Runnable): LinearLayout {
        val view = Brand.text(context, link, Brand.Style.SUBTITLE, Brand.ACCENT)
        view.setTypeface(Brand.manrope(context, 600))
        view.setGravity(Gravity.CENTER_VERTICAL)
        view.setMinHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        view.setPadding(Brand.dp(context, 8f), 0, Brand.dp(context, 8f), 0)
        view.setBackground(Brand.pressable(context, Color.TRANSPARENT, 8f, 8f))
        view.setContentDescription(link + ", " + label)
        view.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return section(context, label, view)
    }

    /** A section header with trailing muted meta text ("2 of 3 free", "Drag to reorder"). */
    fun sectionMeta(context: Context, label: String?, meta: String?): LinearLayout {
        return section(context, label, Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED))
    }

    /** A section header with the gray "Preview" pill: the section shows sample data. */
    fun sectionPreview(context: Context, label: String?): LinearLayout {
        return section(context, label, Status.preview(context))
    }

    /** A section header with any trailing view. */ // -----------------------------------------------------------------------------------------
    // Section header and footer
    /** A section header: small muted capitals over a card. */
    @JvmOverloads
    fun section(context: Context, label: String?, trailing: View? = null as View?): LinearLayout {
        val header = horizontal(context)
        header.setPadding(
            Brand.dp(context, 32f),
            Brand.dp(context, 22f),
            Brand.dp(
                context,
                (if (trailing is TextView && trailing.isClickable()) 20 else 32).toFloat()
            ),
            Brand.dp(context, 8f)
        )
        val text = Brand.text(context, label, Brand.Style.SECTION, Brand.MUTED)
        ViewCompat.setAccessibilityHeading(text, true)
        header.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        if (trailing != null) header.addView(trailing)
        if (trailing != null && trailing.isClickable()) header.setPadding(
            header.getPaddingLeft(),
            Brand.dp(context, 10f),
            header.getPaddingRight(),
            0
        )
        return header
    }

    /** The short paragraph under a root tab's large title, aligned with the title. */
    fun intro(context: Context, text: CharSequence?): TextView {
        val view = Brand.text(context, text, Brand.Style.BODY, Brand.MUTED)
        view.setPadding(Brand.dp(context, 20f), 0, Brand.dp(context, 24f), Brand.dp(context, 4f))
        return view
    }

    /** Footnote text under a card. */
    fun footer(context: Context, text: CharSequence?): TextView {
        val view = Brand.text(context, text, Brand.Style.FOOTER, Brand.MUTED)
        view.setPadding(Brand.dp(context, 32f), Brand.dp(context, 8f), Brand.dp(context, 32f), 0)
        return view
    }

    /** The footer under a preview section. */
    fun previewFooter(context: Context): TextView {
        return footer(context, "This preview uses sample data.")
    }

    /** Centered footer meta, such as the version and ids under a page; use [.mono] for ids. */
    fun footerMeta(context: Context, text: CharSequence?): TextView {
        val view = Brand.text(context, text, Brand.Style.FOOTER, Brand.MUTED)
        view.setGravity(Gravity.CENTER)
        view.setPadding(
            Brand.dp(context, 32f),
            Brand.dp(context, 24f),
            Brand.dp(context, 32f),
            Brand.dp(context, 8f)
        )
        view.setTextIsSelectable(true)
        return view
    }

    /** Text set in JetBrains Mono, to mix into other text. */
    fun mono(context: Context, text: String): CharSequence {
        val span = SpannableString(text)
        span.setSpan(
            Brand.FontSpan(Brand.mono(context, 400)),
            0,
            text.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return span
    }

    /** A new grouped card. */
    fun card(context: Context): Card {
        return Card(context)
    }

    /** Joins the parts of a row into one spoken description, skipping empty ones. */
    fun join(
        title: CharSequence?,
        subtitle: CharSequence?,
        value: CharSequence?,
        states: MutableList<String?>?
    ): String {
        val text = StringBuilder()
        for (part in arrayOf<CharSequence?>(title, subtitle, value)) {
            if (part == null || part.length == 0) continue
            if (text.length > 0) text.append(", ")
            text.append(part)
        }
        if (states != null) for (state in states) {
            if (state == null || state.isEmpty()) continue
            if (text.length > 0) text.append(", ")
            text.append(state)
        }
        return text.toString()
    }

    /** A navigation row: section tile, title, value and chevron. `tile` 0 for no tile. */
    fun nav(
        context: Context,
        icon: Int,
        tile: Int,
        title: String?,
        value: String?,
        click: Runnable?
    ): RowLayout {
        val row = Row(context).title(title).value(value).chevron().click(click)
        if (icon != 0) row.tile(icon, tile)
        return row.build()
    }

    /** A key-value row; `mono` for ids, hashes and versions. */
    fun keyValue(context: Context, key: String?, value: String?, mono: Boolean): RowLayout {
        val row = Row(context).title(key).value(value)
        if (mono) row.valueMono()
        val built = row.build()
        built.title().setTextColor(Brand.INK)
        built.value()?.setTextIsSelectable(false)
        return built
    }

    /** The compact key-value row in small text, for build details and env lists. */
    fun keyValueCompact(context: Context, key: String?, value: String?, mono: Boolean): RowLayout {
        val row = keyValue(context, key, value, mono)
        Brand.style(row.title(), Brand.Style.SUBTITLE, Brand.MUTED)
        row.value()?.let { Brand.style(
            it,
            if (mono) Brand.Style.MONO else Brand.Style.SUBTITLE,
            Brand.INK
        ) }
        row.setMinimumHeight(Brand.dp(context, 36f))
        row.setPadding(
            row.getPaddingLeft(),
            Brand.dp(context, 7f),
            row.getPaddingRight(),
            Brand.dp(context, 7f)
        )
        return row
    }

    /** An action-text row: accent text, or red for a destructive action, with an optional value. */
    fun action(
        context: Context,
        label: String?,
        danger: Boolean,
        value: String?,
        click: Runnable?
    ): RowLayout {
        return Row(context).title(label).titleColor(if (danger) Brand.DANGER else Brand.ACCENT)
            .value(value).click(click).build()
    }

    /** The add row: a light "+" tile and accent text. */
    fun addRow(context: Context, label: String?, click: Runnable?): RowLayout {
        return Row(context).leading(
            Visuals.plusTile(context, Brand.TILE_ROW, R.drawable.ns_plus),
            Brand.TILE_ROW
        )
            .title(label).titleColor(Brand.ACCENT).click(click).build()
    }

    /** A status-dot row: dot, title, subtitle, value. */
    fun dotRow(
        context: Context,
        color: Int,
        meaning: String?,
        title: String?,
        subtitle: String?,
        value: String?,
        click: Runnable?
    ): RowLayout {
        val row = Row(context).dot(color, meaning).title(title).subtitle(subtitle).value(value)
        if (click != null) row.chevron().click(click)
        return row.build()
    }

    /** The two-line PR or issue row: repository meta, bold title, mono branch line and pills. */
    fun workRow(
        context: Context,
        meta: String?,
        title: String?,
        monoLine: String?,
        pills: MutableList<View?>?,
        click: Runnable?
    ): RowLayout {
        val below = vertical(context)
        val row = Row(context).title(title).chevron().click(click)
        if (meta != null) row.state(meta)
        if (monoLine != null) {
            below.addView(
                Brand.lines(
                    Brand.text(context, monoLine, Brand.Style.MONO, Brand.MUTED),
                    1
                )
            )
            row.state(monoLine)
        }
        if (pills != null && !pills.isEmpty()) {
            val line = horizontal(context)
            for (pill in pills) {
                val layout = LinearLayout.LayoutParams(-2, -2)
                layout.setMarginEnd(Brand.dp(context, 6f))
                line.addView(pill, layout)
                if (pill is TextView) row.state(pill.getText().toString())
            }
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = Brand.dp(context, 6f)
            below.addView(line, layout)
        }
        if (below.getChildCount() > 0) row.below(below)
        val built = row.build()
        if (meta != null) {
            val line = Brand.lines(Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED), 1)
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            built.texts.addView(line, 0)
            (built.title().getLayoutParams() as LinearLayout.LayoutParams).topMargin =
                Brand.dp(context, 2f)
        }
        built.title().setTypeface(Brand.manrope(context, 700))
        return built
    }

    /** A log entry row: level dot, mono time, type pill and the message (2 lines). */
    fun logRow(
        context: Context,
        dotColor: Int,
        level: String?,
        time: String?,
        type: String?,
        message: String?,
        click: Runnable?
    ): RowLayout {
        val meta = horizontal(context)
        meta.addView(Brand.text(context, time, Brand.Style.MONO, Brand.MUTED))
        if (type != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(context, 8f))
            meta.addView(Status.typePill(context, type), layout)
        }
        val row = Row(context).dot(dotColor, level).title(message).below(meta).click(click)
        if (time != null) row.state(time)
        if (type != null) row.state(type)
        val built = row.build()
        Brand.style(built.title(), Brand.Style.SUBTITLE, Brand.INK)
        Brand.lines(built.title(), 2)
        built.setMinimumHeight(Brand.dp(context, 56f))
        return built
    }

    // -----------------------------------------------------------------------------------------
    // Hero and quick actions
    /** The hero header: a large centered tile, the title, a muted meta line and an optional pill. */
    fun hero(
        context: Context,
        tile: View?,
        tileDp: Int,
        title: String?,
        meta: CharSequence?,
        pill: View?
    ): LinearLayout {
        val hero = vertical(context)
        hero.setGravity(Gravity.CENTER_HORIZONTAL)
        hero.setPadding(
            Brand.dp(context, 24f),
            Brand.dp(context, 8f),
            Brand.dp(context, 24f),
            Brand.dp(context, 8f)
        )
        if (tile != null) {
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            hero.addView(
                tile,
                LinearLayout.LayoutParams(
                    Brand.dp(context, tileDp.toFloat()),
                    Brand.dp(context, tileDp.toFloat())
                )
            )
        }
        val name = Brand.heading(context, title, Brand.Style.HEADLINE)
        name.setGravity(Gravity.CENTER)
        name.setPadding(0, Brand.dp(context, 12f), 0, 0)
        hero.addView(name)
        if (meta != null) {
            val line = Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED)
            line.setGravity(Gravity.CENTER)
            line.setPadding(0, Brand.dp(context, 4f), 0, 0)
            hero.addView(line)
        }
        if (pill != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = Brand.dp(context, 8f)
            hero.addView(pill, layout)
        }
        return hero
    }

    /** The quick-action grid: equal white cards in one row, each an accent icon over a label. */
    fun quickActions(context: Context, vararg actions: Action): LinearLayout {
        val grid = horizontal(context)
        grid.setGravity(Gravity.TOP)
        for (i in actions.indices) {
            val action: Action = actions[i]
            val cell = vertical(context)
            cell.setGravity(Gravity.CENTER)
            cell.setMinimumHeight(Brand.dp(context, 72f))
            cell.setPadding(
                Brand.dp(context, 4f),
                Brand.dp(context, 12f),
                Brand.dp(context, 4f),
                Brand.dp(context, 10f)
            )
            cell.setBackground(
                Brand.pressable(
                    context,
                    Brand.CARD,
                    Brand.CARD_RADIUS.toFloat(),
                    Brand.CARD_RADIUS.toFloat()
                )
            )
            val color = if (action.enabled) Brand.ACCENT else Brand.FAINT
            cell.addView(
                Brand.icon(context, action.icon, color),
                LinearLayout.LayoutParams(Brand.dp(context, 22f), Brand.dp(context, 22f))
            )
            val label = Brand.text(
                context,
                action.label,
                Brand.Style.LABEL,
                if (action.enabled) Brand.INK else Brand.FAINT
            )
            label.setGravity(Gravity.CENTER)
            Brand.lines(label, 2)
            label.setPadding(0, Brand.dp(context, 6f), 0, 0)
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            cell.addView(label)
            cell.setContentDescription(action.label)
            cell.setEnabled(action.enabled)
            if (action.click != null) cell.setOnClickListener(View.OnClickListener { v: View? -> action.click.run() })
            val layout = LinearLayout.LayoutParams(0, -1, 1f)
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8f))
            grid.addView(cell, layout)
        }
        return grid
    }

    /** The extended FAB ("+ Add applet"): Cardinal, white text, the only shadow in the app. */
    fun fab(context: Context, icon: Int, label: String?, click: Runnable): View {
        val fab = horizontal(context)
        fab.setPadding(Brand.dp(context, 18f), 0, Brand.dp(context, 22f), 0)
        fab.setMinimumHeight(Brand.dp(context, 52f))
        fab.setBackground(Brand.pressable(context, Brand.rounded(context, Brand.ACCENT, 16f), 16f))
        fab.setElevation(Brand.dp(context, 6f).toFloat())
        if (Build.VERSION.SDK_INT >= 28) {
            fab.setOutlineSpotShadowColor(Brand.alpha(Brand.ACCENT, 0.35f))
            fab.setOutlineAmbientShadowColor(Brand.alpha(Brand.ACCENT, 0.35f))
        }
        if (icon != 0) {
            val layout = LinearLayout.LayoutParams(Brand.dp(context, 20f), Brand.dp(context, 20f))
            layout.setMarginEnd(Brand.dp(context, 8f))
            fab.addView(Brand.icon(context, icon, Brand.ON_ACCENT), layout)
        }
        val text = Brand.text(context, label, Brand.Style.BUTTON, Brand.ON_ACCENT)
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        fab.addView(text)
        fab.setContentDescription(label)
        fab.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return fab
    }

    // -----------------------------------------------------------------------------------------
    // Comments, profiles, status line
    /** A comment: avatar, author, optional "bot" pill, time, and the body. */
    fun comment(
        context: Context,
        author: String?,
        bot: Boolean,
        time: String?,
        body: CharSequence?
    ): LinearLayout {
        val item = horizontal(context)
        item.setGravity(Gravity.TOP)
        item.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 12f),
            Brand.dp(context, 16f),
            Brand.dp(context, 12f)
        )
        val letters =
            if (author == null || author.isEmpty()) "?" else author.replace("@", "").substring(0, 1)
                .uppercase(
                    Locale.getDefault()
                )
        val avatar: View = avatar(context, letters, 28, null, null)
        val avatarLayout = LinearLayout.LayoutParams(Brand.dp(context, 28f), Brand.dp(context, 28f))
        avatarLayout.setMarginEnd(Brand.dp(context, 10f))
        item.addView(avatar, avatarLayout)
        val column = vertical(context)
        val head = horizontal(context)
        val name = Brand.text(context, author, Brand.Style.BODY_STRONG, Brand.INK)
        head.addView(name)
        if (bot) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(context, 6f))
            head.addView(Status.pill(context, "bot", Status.Tone.GRAY), layout)
        }
        if (time != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(context, 8f))
            head.addView(Brand.text(context, time, Brand.Style.SUBTITLE, Brand.MUTED), layout)
        }
        column.addView(head)
        val text = Brand.text(context, body, Brand.Style.BODY, Brand.INK)
        text.setPadding(0, Brand.dp(context, 4f), 0, 0)
        column.addView(text)
        item.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        item.setFocusable(true)
        item.setContentDescription(
            join(
                author,
                if (bot) "bot" else null,
                time,
                mutableListOf<String?>(if (body == null) null else body.toString())
            )
        )
        return item
    }

    /**
     * The profile card: avatar, name and subtitle, with nested account tiles (such as GitHub and
     * GitLab) under it.
    */
    fun profile(
        context: Context,
        initials: String?,
        name: String?,
        subtitle: String?,
        accounts: MutableList<View?>?,
        click: Runnable?
    ): LinearLayout {
        val card = vertical(context)
        card.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 16f),
            Brand.dp(context, 16f),
            Brand.dp(context, 16f)
        )
        card.setBackground(
            if (click == null) Brand.rounded(
                context,
                Brand.CARD,
                Brand.CARD_RADIUS.toFloat()
            ) else Brand.pressable(
                context,
                Brand.CARD,
                Brand.CARD_RADIUS.toFloat(),
                Brand.CARD_RADIUS.toFloat()
            )
        )
        val head = horizontal(context)
        head.addView(
            avatar(context, initials, 52, null, null),
            LinearLayout.LayoutParams(Brand.dp(context, 52f), Brand.dp(context, 52f))
        )
        val texts = vertical(context)
        texts.setPadding(Brand.dp(context, 14f), 0, 0, 0)
        texts.addView(Brand.text(context, name, Brand.Style.SHEET_TITLE, Brand.INK))
        if (subtitle != null) texts.addView(
            Brand.text(
                context,
                subtitle,
                Brand.Style.SUBTITLE,
                Brand.MUTED
            )
        )
        head.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (click != null) head.addView(
            Brand.icon(context, R.drawable.ns_chevron_right, Brand.FAINT),
            LinearLayout.LayoutParams(
                Brand.dp(context, 18f), Brand.dp(context, 18f)
            )
        )
        card.addView(head)
        if (accounts != null && !accounts.isEmpty()) {
            val line = horizontal(context)
            line.setPadding(0, Brand.dp(context, 14f), 0, 0)
            for (i in accounts.indices) {
                val layout = LinearLayout.LayoutParams(0, -2, 1f)
                if (i > 0) layout.setMarginStart(Brand.dp(context, 8f))
                line.addView(accounts.get(i), layout)
            }
            card.addView(line)
        }
        card.setContentDescription(join(name, subtitle, null, null))
        if (click != null) card.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return card
    }

    /** A nested account tile for [.profile]: provider, handle and a pill. */
    fun accountTile(
        context: Context,
        provider: String?,
        handle: String?,
        pill: View?
    ): LinearLayout {
        val tile = vertical(context)
        tile.setPadding(
            Brand.dp(context, 12f),
            Brand.dp(context, 10f),
            Brand.dp(context, 12f),
            Brand.dp(context, 10f)
        )
        tile.setBackground(Brand.rounded(context, Brand.PAGE, 12f))
        tile.addView(Brand.text(context, provider, Brand.Style.SUBTITLE, Brand.MUTED))
        tile.addView(
            Brand.lines(
                Brand.text(context, handle, Brand.Style.BODY_STRONG, Brand.INK),
                1
            )
        )
        if (pill != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = Brand.dp(context, 6f)
            tile.addView(pill, layout)
        }
        return tile
    }

    /** A status line with a small spinner, such as "Checking github.com…". */
    fun spinnerLine(context: Context, text: String?): LinearLayout {
        val line = horizontal(context)
        line.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 10f),
            Brand.dp(context, 16f),
            Brand.dp(context, 10f)
        )
        val spinner = ProgressBar(context)
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Brand.ACCENT))
        val layout = LinearLayout.LayoutParams(Brand.dp(context, 18f), Brand.dp(context, 18f))
        layout.setMarginEnd(Brand.dp(context, 10f))
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        line.addView(spinner, layout)
        line.addView(
            Brand.text(context, text, Brand.Style.SUBTITLE, Brand.MUTED),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        line.setFocusable(true)
        line.setContentDescription(text)
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE)
        return line
    }

    // -----------------------------------------------------------------------------------------
    // States (PRD 8.6)
    /** The empty state: a centred icon, title, body and one action (label null for none). */
    fun empty(
        context: Context,
        icon: Int,
        title: String?,
        body: String?,
        action: String?,
        click: Runnable?
    ): LinearLayout {
        val column = vertical(context)
        column.setGravity(Gravity.CENTER_HORIZONTAL)
        column.setPadding(
            Brand.dp(context, 32f),
            Brand.dp(context, 40f),
            Brand.dp(context, 32f),
            Brand.dp(context, 24f)
        )
        if (icon != 0) {
            val circle = FrameLayout(context)
            circle.setBackground(Brand.oval(Brand.ACCENT_TINT))
            circle.addView(
                Brand.icon(context, icon, Brand.ACCENT),
                FrameLayout.LayoutParams(
                    Brand.dp(context, 28f),
                    Brand.dp(context, 28f),
                    Gravity.CENTER
                )
            )
            column.addView(
                circle,
                LinearLayout.LayoutParams(Brand.dp(context, 64f), Brand.dp(context, 64f))
            )
        }
        val heading = Brand.heading(context, title, Brand.Style.SHEET_TITLE)
        heading.setGravity(Gravity.CENTER)
        heading.setPadding(0, Brand.dp(context, 14f), 0, 0)
        column.addView(heading)
        if (body != null) {
            val text = Brand.text(context, body, Brand.Style.BODY, Brand.MUTED)
            text.setGravity(Gravity.CENTER)
            text.setPadding(0, Brand.dp(context, 6f), 0, 0)
            column.addView(text)
        }
        if (action != null && click != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = Brand.dp(context, 18f)
            column.addView(Controls.secondary(context, action, click), layout)
        }
        return column
    }

    /** The loading state: a card of skeleton rows shaped like icon rows. No spinner. */
    fun loading(context: Context, rows: Int): Card {
        val card = Card(context)
        for (i in 0..<rows) {
            val row = horizontal(context)
            row.setPadding(
                Brand.dp(context, 16f),
                Brand.dp(context, 14f),
                Brand.dp(context, 16f),
                Brand.dp(context, 14f)
            )
            val tile = View(context)
            tile.setBackground(
                Brand.rounded(
                    context,
                    Brand.SKELETON,
                    Brand.TILE_ROW_RADIUS.toFloat()
                )
            )
            row.addView(
                tile,
                LinearLayout.LayoutParams(
                    Brand.dp(context, Brand.TILE_ROW.toFloat()),
                    Brand.dp(context, Brand.TILE_ROW.toFloat())
                )
            )
            val bars = vertical(context)
            bars.setPadding(Brand.dp(context, 12f), 0, 0, 0)
            val first = View(context)
            first.setBackground(Brand.rounded(context, Brand.SKELETON, 6f))
            bars.addView(
                first,
                LinearLayout.LayoutParams(
                    Brand.dp(context, (140 + (i % 3) * 24).toFloat()),
                    Brand.dp(context, 12f)
                )
            )
            val second = View(context)
            second.setBackground(Brand.rounded(context, Brand.SKELETON, 6f))
            val layout = LinearLayout.LayoutParams(
                Brand.dp(context, (90 + (i % 2) * 30).toFloat()),
                Brand.dp(context, 10f)
            )
            layout.topMargin = Brand.dp(context, 8f)
            bars.addView(second, layout)
            row.addView(bars, LinearLayout.LayoutParams(0, -2, 1f))
            card.add(row)
        }
        card.setContentDescription("Loading")
        card.setFocusable(true)
        return card
    }

    /** The error state: a red note with the translated cause and "Try again". */
    fun error(context: Context, cause: String?, retry: Runnable?): LinearLayout {
        val column = vertical(context)
        column.addView(Status.note(context, Status.Note.ERROR, "Something went wrong.", cause))
        if (retry != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = Brand.dp(context, 10f)
            column.addView(Controls.small(context, "Try again", retry), layout)
        }
        return column
    }

    /** The offline state: a gray note with the cached age ("Showing what was saved 2 h ago"). */
    fun offline(context: Context, cachedAge: String?): LinearLayout {
        return Status.note(
            context, Status.Note.GRAY, R.drawable.ns_globe, "You're offline.",
            if (cachedAge == null) "Showing saved information." else "Showing what was saved " + cachedAge + "."
        )
    }

    /** The rate-limited state: an amber note with the reset time. */
    fun rateLimited(context: Context, resetTime: String?): LinearLayout {
        return Status.note(
            context, Status.Note.WARN, R.drawable.ns_clock, "GitHub limit reached.",
            if (resetTime == null) "Try again in a few minutes." else "It resets at " + resetTime + "."
        )
    }

    // -----------------------------------------------------------------------------------------
    // Helpers
    fun horizontal(context: Context): LinearLayout {
        val layout = LinearLayout(context)
        layout.setOrientation(LinearLayout.HORIZONTAL)
        layout.setGravity(Gravity.CENTER_VERTICAL)
        return layout
    }

    fun vertical(context: Context): LinearLayout {
        val layout = LinearLayout(context)
        layout.setOrientation(LinearLayout.VERTICAL)
        return layout
    }

    /** A fixed vertical gap. */
    fun space(context: Context, heightDp: Int): View {
        val space = View(context)
        space.setLayoutParams(LinearLayout.LayoutParams(1, Brand.dp(context, heightDp.toFloat())))
        space.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return space
    }

    /** Copies text to the clipboard; Android 13+ shows its own confirmation. */
    fun copy(context: Context, label: String?, value: String?) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
        if (clipboard == null) return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    /** A gradient drawable helper for callers that build their own surfaces. */
    fun stroke(context: Context, fill: Int, stroke: Int, radiusDp: Float): GradientDrawable {
        val shape = Brand.rounded(context, fill, radiusDp)
        shape.setStroke(max(1, Brand.dp(context, 1f)), stroke)
        return shape
    }
    // -----------------------------------------------------------------------------------------
    // Page scaffold
    /**
     * A page: a [Brand.PAGE] frame holding an optional fixed top bar, a vertical scroll of
     * content, an optional sticky bottom bar and an optional FAB. [.root] is what a screen
     * returns; its tag is the page, so `Nav` can save and restore [.scroll].
    */
    class Page(private val context: Context, fixedTop: View?) {
        val root: FrameLayout
        val scroll: ScrollView

        /** The scrolling column. Add with [.add], which applies the 16 dp side margin to cards. */
        val column: LinearLayout
        private val frame: LinearLayout

        /** `fixedTop` (such as [.bar]) stays put above the scroll; null for none. */
        init {
            root = FrameLayout(context)
            root.setBackgroundColor(Brand.PAGE)
            root.setTag(this)
            frame = LinearLayout(context)
            frame.setOrientation(LinearLayout.VERTICAL)
            root.addView(frame, FrameLayout.LayoutParams(-1, -1))
            if (fixedTop != null) frame.addView(fixedTop, LinearLayout.LayoutParams(-1, -2))
            scroll = ScrollView(context)
            scroll.setFillViewport(true)
            scroll.setClipToPadding(false)
            scroll.setVerticalScrollBarEnabled(false)
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS)
            column = LinearLayout(context)
            column.setOrientation(LinearLayout.VERTICAL)
            column.setPadding(0, 0, 0, Brand.dp(context, 32f))
            scroll.addView(column, FrameLayout.LayoutParams(-1, -2))
            frame.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        /** Adds a full-width view. */
        fun add(view: View?): Page {
            column.addView(view, LinearLayout.LayoutParams(-1, -2))
            return this
        }

        /** Adds a view with the card side margin (16 dp) and a top margin. */
        fun inset(view: View?, topDp: Int): Page {
            column.addView(view, margins(context, Brand.CARD_MARGIN, topDp, 0))
            return this
        }

        /** Adds and returns a new grouped card. */
        fun card(): Card {
            val card = Card(context)
            column.addView(card, margins(context, Brand.CARD_MARGIN, 0, 0))
            return card
        }

        /** A bar pinned under the scroll, such as [Controls.actionBar]. */
        fun bottom(bar: View?): Page {
            frame.addView(bar, LinearLayout.LayoutParams(-1, -2))
            return this
        }

        /** An extended FAB at the bottom end. Adds bottom padding so the last row stays reachable. */
        fun fab(fab: View?): Page {
            val layout = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END)
            val margin = Brand.dp(context, 16f)
            layout.setMargins(margin, margin, margin, margin)
            root.addView(fab, layout)
            column.setPadding(0, 0, 0, Brand.dp(context, 96f))
            return this
        }
    }

    // -----------------------------------------------------------------------------------------
    // Grouped card
    /** A white card, radius 16, no shadow. [.add] puts an inset hairline between rows. */
    class Card(context: Context) : LinearLayout(context) {
        init {
            setOrientation(VERTICAL)
            val shape = Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS.toFloat())
            // On true black a card needs a hairline to stand off the page.
            if (Color.alpha(Brand.CARD_STROKE) != 0) shape.setStroke(
                Brand.hairline(context) * 2,
                Brand.CARD_STROKE
            )
            setBackground(shape)
            setClipToOutline(true)
        }

        /** Adds a row. A divider goes before it, inset to start after the previous row's icon. */
        fun add(row: View?): Card {
            if (getChildCount() > 0) {
                val previous = getChildAt(getChildCount() - 1)
                val inset =
                    if (previous is RowLayout) previous.inset else Brand.dp(getContext(), 16f)
                val line = View(getContext())
                line.setBackgroundColor(Brand.LINE)
                line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO)
                val layout = LayoutParams(-1, Brand.hairline(getContext()))
                layout.setMarginStart(inset)
                addView(line, layout)
            }
            addView(row, LayoutParams(-1, -2))
            return this
        }

        /** Adds content with the card's 16 dp padding, for text, meters and summaries. */
        fun padded(content: View?): Card {
            val pad = Brand.dp(getContext(), 16f)
            val frame = FrameLayout(getContext())
            frame.setPadding(pad, pad, pad, pad)
            frame.addView(content, FrameLayout.LayoutParams(-1, -2))
            return add(frame)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Rows
    /**
     * A list row: optional leading view, title and subtitle, a value, and trailing accessories.
     * The value sits at the end while title and value fit side by side, and moves under the title
     * when they do not or when the font scale is over 1.3. Titles wrap to 2 lines.
    */
    class RowLayout internal constructor(context: Context) : ViewGroup(context) {
        var leading: View? = null
        val texts: LinearLayout
        var title: TextView? = null
        var value: TextView? = null
        val accessory: LinearLayout

        /** Where the divider after this row starts, in px. */
        var inset: Int
        var stacked: Boolean = false
        private val gap: Int
        private val accessoryGap: Int

        init {
            gap = Brand.dp(context, 12f)
            accessoryGap = Brand.dp(context, 8f)
            texts = LinearLayout(context)
            texts.setOrientation(LinearLayout.VERTICAL)
            addView(texts)
            accessory = LinearLayout(context)
            accessory.setOrientation(LinearLayout.HORIZONTAL)
            accessory.setGravity(Gravity.CENTER_VERTICAL)
            addView(accessory)
            setMinimumHeight(Brand.dp(context, 52f))
            setPadding(
                Brand.dp(context, 16f),
                Brand.dp(context, 11f),
                Brand.dp(context, 14f),
                Brand.dp(context, 11f)
            )
            inset = Brand.dp(context, 16f)
        }

        /** The title view. */
        fun title(): TextView {
            return requireNotNull(title)
        }

        /** The value view, or null. */
        fun value(): TextView? {
            return value
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            var width = MeasureSpec.getSize(widthSpec)
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) width =
                Brand.dp(getContext(), 360f)
            val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            val inner = width - getPaddingLeft() - getPaddingRight()
            var used = 0
            var height = 0
            val leading = this.leading
            if (leading != null && leading.getVisibility() != GONE) {
                val layout = leading.getLayoutParams()
                leading.measure(spec(layout.width), spec(layout.height))
                used += leading.getMeasuredWidth() + gap
                height = leading.getMeasuredHeight()
            }
            if (accessory.getChildCount() > 0) {
                accessory.measure(unspecified, unspecified)
                used += accessory.getMeasuredWidth() + accessoryGap
                height = max(height, accessory.getMeasuredHeight())
            } else {
                accessory.measure(
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY)
                )
            }
            val middle = max(0, inner - used)
            val value = this.value?.takeIf { it.visibility != GONE && it.text.isNotEmpty() }
            var valueWidth = 0
            if (value != null) {
                value.setMaxLines(1)
                value.measure(unspecified, unspecified)
                valueWidth = value.getMeasuredWidth()
                val titleWidth = title?.let { it.paint.measureText(it.text.toString()) } ?: 0f
                stacked =
                    Brand.fontScale(getContext()) > 1.3f || titleWidth + gap + valueWidth > middle
            } else {
                stacked = false
            }
            var textBlock: Int
            if (value != null && !stacked) {
                texts.measure(
                    MeasureSpec.makeMeasureSpec(
                        max(0, middle - valueWidth - gap),
                        MeasureSpec.EXACTLY
                    ), unspecified
                )
                value.measure(
                    MeasureSpec.makeMeasureSpec(valueWidth, MeasureSpec.EXACTLY),
                    unspecified
                )
                textBlock = max(texts.getMeasuredHeight(), value.getMeasuredHeight())
            } else {
                texts.measure(MeasureSpec.makeMeasureSpec(middle, MeasureSpec.EXACTLY), unspecified)
                textBlock = texts.getMeasuredHeight()
                if (value != null) {
                    value.setMaxLines(3)
                    value.measure(
                        MeasureSpec.makeMeasureSpec(middle, MeasureSpec.AT_MOST),
                        unspecified
                    )
                    textBlock += Brand.dp(getContext(), 2f) + value.getMeasuredHeight()
                }
            }
            height = max(height, textBlock) + getPaddingTop() + getPaddingBottom()
            setMeasuredDimension(width, max(height, getMinimumHeight()))
        }

        private fun spec(size: Int): Int {
            return if (size > 0) MeasureSpec.makeMeasureSpec(
                size,
                MeasureSpec.EXACTLY
            ) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val width = r - l
            val height = b - t
            var x = getPaddingLeft()
            var end = width - getPaddingRight()
            val leading = this.leading
            if (leading != null && leading.getVisibility() != GONE) {
                place(leading, x, (height - leading.getMeasuredHeight()) / 2, width)
                x += leading.getMeasuredWidth() + gap
            }
            if (accessory.getChildCount() > 0) {
                place(
                    accessory,
                    end - accessory.getMeasuredWidth(),
                    (height - accessory.getMeasuredHeight()) / 2,
                    width
                )
                end -= accessory.getMeasuredWidth() + accessoryGap
            }
            val value = this.value?.takeIf { it.visibility != GONE && it.text.isNotEmpty() }
            if (value != null && !stacked) {
                place(texts, x, (height - texts.getMeasuredHeight()) / 2, width)
                place(
                    value,
                    end - value.getMeasuredWidth(),
                    (height - value.getMeasuredHeight()) / 2,
                    width
                )
            } else {
                val block = texts.getMeasuredHeight() + (if (value != null) Brand.dp(
                    getContext(),
                    2f
                ) + value.getMeasuredHeight() else 0)
                val y = (height - block) / 2
                place(texts, x, y, width)
                if (value != null) place(
                    value,
                    x,
                    y + texts.getMeasuredHeight() + Brand.dp(getContext(), 2f),
                    width
                )
            }
        }

        /** Lays a child out at x from the start edge, mirrored for right-to-left. */
        private fun place(child: View, x: Int, y: Int, width: Int) {
            var x = x
            val w = child.getMeasuredWidth()
            val h = child.getMeasuredHeight()
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = width - x - w
            child.layout(x, y, x + w, y + h)
        }
    }

    /**
     * Builds a [RowLayout]. Every variant in the screen spec is a combination of these
     * calls; [Controls] adds the switch, radio and check rows on top. The row is one
     * focusable item whose description joins title, subtitle, value and state.
    */
    class Row(private val context: Context) {
        private val row: RowLayout
        private var titleText: CharSequence? = null
        private var subtitleText: CharSequence? = null
        private var valueText: CharSequence? = null
        private var titleColor = Brand.INK
        private var valueColor = Brand.MUTED
        private var subtitleLines = 2
        private var subtitleMono = false
        private var valueMono = false
        private var enabled = true
        private var chevron = false
        private var click: Runnable? = null
        private var longClick: Runnable? = null
        private val states: MutableList<String?> = ArrayList<String?>()
        private var description: String? = null
        private var role: String? = null
        private var checked: Boolean? = null
        private var below: View? = null
        private var leadingDp = 0

        init {
            row = RowLayout(context)
        }

        /** A 30 dp section tile: a solid colour with a white glyph (ink on the gold developer tile). */
        fun tile(icon: Int, color: Int): Row {
            return leading(
                Visuals.sectionTile(context, icon, color, Brand.TILE_ROW),
                Brand.TILE_ROW
            )
        }

        /** An applet's own tile, by default 40 dp. */
        fun applet(name: String?, accent: String?, iconPath: String?, sizeDp: Int): Row {
            return leading(
                Visuals.appletTile(
                    context,
                    name,
                    accent,
                    iconPath,
                    sizeDp,
                    false,
                    false
                ), sizeDp
            )
        }

        /** A plain 24 dp line icon in a colour. */
        fun icon(icon: Int, color: Int): Row {
            return leading(Brand.icon(context, icon, color), 24)
        }

        /** A leading status dot; its meaning is added to the row's description. */
        fun dot(color: Int, meaning: String?): Row {
            if (meaning != null) states.add(meaning)
            return leading(Status.dot(context, color, 10, null), 10)
        }

        /** A drag handle at the start, for reorderable rows. */
        fun drag(): Row {
            val handle = Brand.icon(context, R.drawable.ns_drag, Brand.FAINT)
            return leading(handle, 20)
        }

        /** Any leading view at a square size in dp. */
        fun leading(view: View, sizeDp: Int): Row {
            if (row.leading != null) row.removeView(row.leading)
            row.leading = view
            leadingDp = sizeDp
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            row.addView(
                view,
                0,
                ViewGroup.LayoutParams(
                    Brand.dp(context, sizeDp.toFloat()),
                    Brand.dp(context, sizeDp.toFloat())
                )
            )
            return this
        }

        fun title(text: CharSequence?): Row {
            titleText = text
            return this
        }

        /** The title in a colour: [Brand.ACCENT] for action rows, [Brand.DANGER] for destructive ones. */
        fun titleColor(color: Int): Row {
            titleColor = color
            return this
        }

        fun subtitle(text: CharSequence?): Row {
            subtitleText = text
            return this
        }

        /** The subtitle in mono, for ids, branches and hashes. */
        fun subtitleMono(): Row {
            subtitleMono = true
            return this
        }

        fun subtitleLines(lines: Int): Row {
            subtitleLines = lines
            return this
        }

        /** A muted value at the end (or under the title when it does not fit). */
        fun value(text: CharSequence?): Row {
            valueText = text
            return this
        }

        fun valueColor(color: Int): Row {
            valueColor = color
            return this
        }

        fun valueMono(): Row {
            valueMono = true
            return this
        }

        /** Any trailing view: a pill, a button, a switch. Added in order before the chevron. */
        fun accessory(view: View?): Row {
            if (view == null) return this
            val layout = LinearLayout.LayoutParams(-2, -2)
            if (row.accessory.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 8f))
            row.accessory.addView(view, layout)
            if (view is TextView && !view.isClickable()) states.add(view.getText().toString())
            else if (view.getContentDescription() != null && !view.isClickable()) states.add(
                view.getContentDescription().toString()
            )
            return this
        }

        /** A trailing pill. */
        fun pill(text: String?, tone: Status.Tone): Row {
            return accessory(Status.pill(context, text, tone))
        }

        /** A trailing chevron: the row opens a page. */
        fun chevron(): Row {
            chevron = true
            return this
        }

        /** A trailing check mark, for the selected row in a single-choice list. */
        fun check(selected: Boolean): Row {
            role = "android.widget.RadioButton"
            checked = selected
            if (selected) accessory(Brand.icon(context, R.drawable.ns_check, Brand.ACCENT))
            return this
        }

        /** Content under the subtitle, such as a row of pills. */
        fun below(view: View?): Row {
            below = view
            return this
        }

        fun click(action: Runnable?): Row {
            click = action
            return this
        }

        fun longClick(action: Runnable?): Row {
            longClick = action
            return this
        }

        /** A disabled row stays readable; `reason` is added to its description. */
        fun enabled(on: Boolean, reason: String?): Row {
            enabled = on
            if (!on && reason != null) states.add(reason)
            return this
        }

        /** Extra state words for the row's spoken description ("update available"). */
        fun state(text: String?): Row {
            if (text != null) states.add(text)
            return this
        }

        /** The accessibility role and checked state, as the switch and radio rows set them. */
        fun role(className: String?, isChecked: Boolean?): Row {
            role = className
            checked = isChecked
            return this
        }

        /** Replaces the joined description. */
        fun description(text: String?): Row {
            description = text
            return this
        }

        /** The erasing state: disabled, "Erasing data…" with an inline spinner. */
        fun erasing(): Row {
            subtitleText = "Erasing data…"
            enabled = false
            val spinner = ProgressBar(context)
            spinner.setIndeterminateTintList(ColorStateList.valueOf(Brand.MUTED))
            val size = Brand.dp(context, 18f)
            spinner.setLayoutParams(LinearLayout.LayoutParams(size, size))
            spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            row.accessory.addView(spinner, LinearLayout.LayoutParams(size, size))
            return this
        }

        /** The incompatible state: greyed, "Can't run on this version of Moksha · needs an update". */
        fun incompatible(): Row {
            subtitleText = "Can't run on this version of Moksha · needs an update"
            row.leading?.setAlpha(0.45f)
            titleColor = Brand.MUTED
            return this
        }

        fun build(): RowLayout {
            val title = Brand.text(
                context,
                if (titleText == null) "" else titleText,
                Brand.Style.ROW_TITLE,
                if (enabled) titleColor else Brand.FAINT
            )
            Brand.lines(title, 2)
            row.title = title
            row.texts.addView(title)
            if (!subtitleText.isNullOrEmpty()) {
                val subtitle = Brand.text(
                    context,
                    subtitleText,
                    if (subtitleMono) Brand.Style.MONO else Brand.Style.SUBTITLE,
                    if (enabled) Brand.MUTED else Brand.FAINT
                )
                Brand.lines(subtitle, subtitleLines)
                val layout = LinearLayout.LayoutParams(-1, -2)
                layout.topMargin = Brand.dp(context, 2f)
                row.texts.addView(subtitle, layout)
            }
            if (below != null) {
                val layout = LinearLayout.LayoutParams(-1, -2)
                layout.topMargin = Brand.dp(context, 6f)
                row.texts.addView(below, layout)
            }
            if (!valueText.isNullOrEmpty()) {
                val value = Brand.text(
                    context,
                    valueText,
                    if (valueMono) Brand.Style.MONO else Brand.Style.VALUE,
                    if (enabled) valueColor else Brand.FAINT
                )
                value.setEllipsize(TextUtils.TruncateAt.END)
                row.value = value
                row.addView(value)
            }
            if (chevron) {
                val arrow = Brand.icon(context, R.drawable.ns_chevron_right, Brand.FAINT)
                val layout =
                    LinearLayout.LayoutParams(Brand.dp(context, 18f), Brand.dp(context, 18f))
                if (row.accessory.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 6f))
                row.accessory.addView(arrow, layout)
            }
            if (row.leading != null) row.inset = Brand.dp(context, (16 + leadingDp + 12).toFloat())
            for (i in 0..<row.texts.getChildCount()) {
                row.texts.getChildAt(i)
                    .setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            }
            row.value?.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            row.setContentDescription(
                if (description != null) description else join(
                    titleText,
                    subtitleText,
                    valueText,
                    states
                )
            )
            row.setEnabled(enabled)
            if (click != null || longClick != null) {
                row.setBackground(Brand.pressable(context, Color.TRANSPARENT, 0f, 0f))
                if (click != null) row.setOnClickListener(View.OnClickListener { v: View? -> if (enabled) click?.run() })
                if (longClick != null) row.setOnLongClickListener(OnLongClickListener { v: View? ->
                    longClick?.run()
                    true
                })
                row.setClickable(enabled)
            } else {
                row.setFocusable(true)
            }
            val className = role
            val isChecked = checked
            if (className != null || isChecked != null) {
                row.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: AccessibilityNodeInfo
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        if (className != null) info.setClassName(className)
                        if (isChecked != null) {
                            info.setCheckable(true)
                            info.setChecked(isChecked)
                        }
                    }
                })
            }
            return row
        }
    }

    /** One quick action: an icon over a label. */
    class Action @JvmOverloads constructor(
        val icon: Int,
        val label: String?,
        val click: Runnable?,
        val enabled: Boolean = true
    )
}
