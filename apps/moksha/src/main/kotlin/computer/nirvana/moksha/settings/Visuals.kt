package computer.nirvana.moksha.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.View.OnLayoutChangeListener
import android.view.View.OnLongClickListener
import android.view.View.OnTouchListener
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.accessibility.AccessibilityViewCommand
import androidx.core.view.accessibility.AccessibilityViewCommand.CommandArguments
import computer.nirvana.moksha.AppletIcons
import computer.nirvana.moksha.R
import kotlin.math.max
import kotlin.math.min

/**
 * Data visuals and decorated surfaces: applet and section tiles, tile stacks, the meter, the
 * storage summary, the applet tile grid, stat cards, the ember banner, timelines and numbered
 * steps, code blocks, the env grid, the device code, chat bubbles, rich text and the page
 * indicator.
 */
object Visuals {
    // -----------------------------------------------------------------------------------------
    // Tiles
    /** The tile radius for a size: the plan's 8/11/16/19 dp steps, about a quarter otherwise. */
    fun radius(sizeDp: Int): Float {
        if (sizeDp == Brand.TILE_ROW) return Brand.TILE_ROW_RADIUS.toFloat()
        if (sizeDp == Brand.TILE_LIST) return Brand.TILE_LIST_RADIUS.toFloat()
        if (sizeDp == Brand.TILE_GRID) return Brand.TILE_GRID_RADIUS.toFloat()
        if (sizeDp == Brand.TILE_HERO) return Brand.TILE_HERO_RADIUS.toFloat()
        return max(4f, sizeDp * 0.26f)
    }

    /** A section tile: a line glyph in `color` on a soft tint of it. */
    fun sectionTile(context: Context, icon: Int, color: Int, sizeDp: Int): FrameLayout {
        val tile = FrameLayout(context)
        tile.setBackground(Brand.rounded(context, Brand.tileTint(color), radius(sizeDp)))
        val size = Math.round(sizeDp * 0.58f)
        tile.addView(
            Brand.icon(context, icon, color),
            FrameLayout.LayoutParams(
                Brand.dp(context, size.toFloat()),
                Brand.dp(context, size.toFloat()),
                Gravity.CENTER
            )
        )
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return tile
    }

    /** A light tinted tile with a Cardinal glyph, for "+" (add) and pin rows. */
    fun plusTile(context: Context, sizeDp: Int, icon: Int): FrameLayout {
        val tile = FrameLayout(context)
        tile.setBackground(Brand.rounded(context, Brand.ACCENT_TINT, radius(sizeDp)))
        val size = Math.round(sizeDp * 0.6f)
        tile.addView(
            Brand.icon(context, icon, Brand.ACCENT),
            FrameLayout.LayoutParams(
                Brand.dp(context, size.toFloat()),
                Brand.dp(context, size.toFloat()),
                Gravity.CENTER
            )
        )
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return tile
    }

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
            return result.toString().uppercase()
        }
        val word = words.get(0)
        if (word.codePointCount(0, word.length) == 1) return word.uppercase()
        return word.substring(0, word.offsetByCodePoints(0, 1)).uppercase()
    }

    /** A letter tile: white letters on a colour, as preview applets and avatars use. */
    fun letterTile(context: Context, letters: String, color: Int, sizeDp: Int): TextView {
        val tile = TextView(context)
        tile.setText(letters)
        tile.setTypeface(Brand.manrope(context, 700))
        tile.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            max(8f, sizeDp * (if (letters.length > 1) 0.36f else 0.44f))
        )
        tile.setTextColor(Color.WHITE)
        tile.setGravity(Gravity.CENTER)
        tile.setIncludeFontPadding(false)
        tile.setBackground(Brand.rounded(context, color, radius(sizeDp)))
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return tile
    }

    /**
     * An applet's tile: its icon on its accent, as the launcher shows it, or its letter on its
     * accent. `dashed` marks a dev build, `faded` one that can't run.
    */
    fun appletTile(
        context: Context,
        name: String?,
        accent: String?,
        iconPath: String?,
        sizeDp: Int,
        dashed: Boolean,
        faded: Boolean
    ): View {
        val radius = Brand.dp(context, radius(sizeDp)).toFloat()
        var tile: View
        val bitmap = if (iconPath == null) null else AppletIcons.decode(iconPath)
        if (bitmap != null) {
            val image = ImageView(context)
            image.setImageBitmap(AppletIcons.visible(name, accent, iconPath))
            image.setScaleType(ImageView.ScaleType.CENTER_CROP)
            image.setOutlineProvider(object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius)
                }
            })
            image.setClipToOutline(true)
            tile = image
        } else {
            tile = letterTile(context, initials(name), AppletIcons.accentColor(accent), sizeDp)
        }
        if (dashed) {
            val frame = FrameLayout(context)
            frame.addView(tile, FrameLayout.LayoutParams(-1, -1))
            val ring = View(context)
            ring.setBackground(
                Brand.outlined(
                    context,
                    Color.TRANSPARENT,
                    Brand.PILL_PURPLE_FG,
                    radius(sizeDp),
                    true
                )
            )
            frame.addView(ring, FrameLayout.LayoutParams(-1, -1))
            tile = frame
        }
        if (faded) tile.setAlpha(0.45f)
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return tile
    }

    /** Overlapping mini tiles, as the update banner and avatar stacks show them (20 dp by default). */
    fun tileStack(
        context: Context,
        tiles: MutableList<View?>,
        sizeDp: Int,
        max: Int
    ): LinearLayout {
        val stack = Kit.horizontal(context)
        val shown = min(tiles.size, max)
        for (i in 0..<shown) {
            val tile = tiles.get(i)
            val ring = FrameLayout(context)
            val pad = Brand.dp(context, 1.5f)
            ring.setPadding(pad, pad, pad, pad)
            ring.setBackground(Brand.rounded(context, Brand.CARD, radius(sizeDp) + 1.5f))
            ring.addView(tile, FrameLayout.LayoutParams(-1, -1))
            val size = Brand.dp(context, sizeDp.toFloat()) + 2 * pad
            val layout = LinearLayout.LayoutParams(size, size)
            if (i > 0) layout.setMarginStart(-Brand.dp(context, sizeDp * 0.3f))
            ring.setTranslationZ((shown - i).toFloat())
            stack.addView(ring, layout)
        }
        if (tiles.size > shown) {
            val more = Brand.text(context, "+" + (tiles.size - shown), Brand.Style.LABEL, Brand.INK)
            more.setPadding(Brand.dp(context, 6f), 0, 0, 0)
            stack.addView(more)
        }
        stack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        return stack
    }

    // -----------------------------------------------------------------------------------------
    // Meter and storage
    /** A thin rounded bar filled to `fraction` (0 to 1). */
    fun bar(context: Context, fraction: Float, color: Int, heightDp: Int): View {
        val track = FrameLayout(context)
        track.setBackground(Brand.rounded(context, Brand.FIELD, heightDp / 2f))
        val fill = View(context)
        fill.setBackground(Brand.rounded(context, color, heightDp / 2f))
        track.addView(fill, FrameLayout.LayoutParams(0, -1))
        val clamped = max(0f, min(1f, fraction))
        track.addOnLayoutChangeListener(OnLayoutChangeListener { v: View?, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int ->
            val width = Math.round((r - l) * clamped)
            if (fill.getLayoutParams().width != width) {
                fill.getLayoutParams().width = width
                fill.post(Runnable { fill.requestLayout() })
            }
        })
        track.setLayoutParams(LinearLayout.LayoutParams(-1, Brand.dp(context, heightDp.toFloat())))
        return track
    }

    /** A meter: label, "x / y" value, and a thin progress bar. `description` is spoken. */
    fun meter(
        context: Context,
        label: String?,
        value: String?,
        fraction: Float,
        color: Int,
        description: String?
    ): LinearLayout {
        val meter = Kit.vertical(context)
        val head = Kit.horizontal(context)
        head.addView(
            Brand.text(context, label, Brand.Style.ROW_TITLE, Brand.INK),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        head.addView(Brand.text(context, value, Brand.Style.VALUE, Brand.MUTED))
        meter.addView(head)
        val bar = bar(context, fraction, color, 6)
        val layout = LinearLayout.LayoutParams(-1, Brand.dp(context, 6f))
        layout.topMargin = Brand.dp(context, 8f)
        meter.addView(bar, layout)
        hideChildren(meter)
        meter.setFocusable(true)
        meter.setContentDescription(if (description != null) description else label + ", " + value)
        return meter
    }

    /** Segment colours, in order, for applets in the storage bar. */
    fun segmentColors(): IntArray {
        return intArrayOf(
            Brand.ACCENT,
            Brand.TILE_LOGS,
            Brand.GOLD,
            Brand.TILE_SERVELETS,
            Brand.DOT_BLUE,
            Brand.TILE_ASSISTANT,
            Brand.TILE_STORAGE
        )
    }

    /**
     * The storage summary: a big value with a unit caption, a multi-segment stacked bar and a
     * two-column dot legend with values.
    */
    fun storageSummary(
        context: Context,
        value: String?,
        unit: String?,
        caption: String?,
        segments: MutableList<Segment>?
    ): LinearLayout {
        val summary = Kit.vertical(context)
        val big = Kit.horizontal(context)
        big.setGravity(Gravity.BOTTOM)
        big.addView(Brand.text(context, value, Brand.Style.STAT, Brand.INK))
        if (unit != null) {
            val unitView = Brand.text(context, unit, Brand.Style.VALUE, Brand.MUTED)
            unitView.setPadding(Brand.dp(context, 6f), 0, 0, Brand.dp(context, 3f))
            big.addView(unitView)
        }
        summary.addView(big)
        if (caption != null) summary.addView(
            Brand.text(
                context,
                caption,
                Brand.Style.SUBTITLE,
                Brand.MUTED
            )
        )
        val spoken =
            StringBuilder(value + (if (unit == null) "" else " " + unit) + (if (caption == null) "" else ", " + caption))
        if (segments != null && !segments.isEmpty()) {
            val bar = Kit.horizontal(context)
            bar.setBackground(Brand.rounded(context, Brand.FIELD, 5f))
            bar.setClipToOutline(true)
            var total = 0f
            for (segment in segments) total += max(0f, segment.amount)
            for (i in segments.indices) {
                val segment = segments.get(i)
                val part = View(context)
                part.setBackgroundColor(segment.color)
                val layout =
                    LinearLayout.LayoutParams(0, -1, if (total <= 0) 1f else segment.amount / total)
                if (i > 0) layout.setMarginStart(Brand.dp(context, 1.5f))
                bar.addView(part, layout)
            }
            val barLayout = LinearLayout.LayoutParams(-1, Brand.dp(context, 10f))
            barLayout.topMargin = Brand.dp(context, 12f)
            summary.addView(bar, barLayout)
            val legend = GridLayout(context)
            legend.setColumnCount(2)
            for (segment in segments) {
                val item = Kit.horizontal(context)
                item.setPadding(0, Brand.dp(context, 8f), Brand.dp(context, 8f), 0)
                val dot = LinearLayout.LayoutParams(Brand.dp(context, 8f), Brand.dp(context, 8f))
                dot.setMarginEnd(Brand.dp(context, 6f))
                item.addView(Status.dot(context, segment.color, 8, null), dot)
                item.addView(
                    Brand.lines(
                        Brand.text(
                            context,
                            segment.label,
                            Brand.Style.SUBTITLE,
                            Brand.INK
                        ), 1
                    ), LinearLayout.LayoutParams(0, -2, 1f)
                )
                if (segment.value != null) {
                    val amount =
                        Brand.text(context, segment.value, Brand.Style.SUBTITLE, Brand.MUTED)
                    amount.setPadding(Brand.dp(context, 4f), 0, 0, 0)
                    item.addView(amount)
                }
                val cell = GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)
                )
                cell.width = 0
                legend.addView(item, cell)
                spoken.append(", ").append(segment.label)
                    .append(if (segment.value == null) "" else " " + segment.value)
            }
            summary.addView(legend, LinearLayout.LayoutParams(-1, -2))
        }
        hideChildren(summary)
        summary.setFocusable(true)
        summary.setContentDescription(spoken.toString())
        return summary
    }

    /**
     * The home tile grid: `columns` columns of 60 dp tiles with names and corner badges,
     * an "Add" dashed tile at the end (`add` null for none) and a legend row of dots.
    */
    fun tileGrid(
        context: Context,
        tiles: MutableList<GridTile>,
        columns: Int,
        addLabel: String?,
        add: Runnable?,
        legend: MutableList<Legend>?
    ): LinearLayout {
        val outer = Kit.vertical(context)
        val grid = GridLayout(context)
        grid.setColumnCount(columns)
        val cells: MutableList<View?> = ArrayList<View?>()
        for (spec in tiles) cells.add(cell(context, spec))
        if (add != null) {
            val plus = FrameLayout(context)
            plus.setBackground(
                Brand.outlined(
                    context,
                    Brand.PAGE,
                    Brand.FAINT,
                    Brand.TILE_GRID_RADIUS.toFloat(),
                    true
                )
            )
            plus.addView(
                Brand.icon(context, R.drawable.ns_plus, Brand.ACCENT), FrameLayout.LayoutParams(
                    Brand.dp(context, 26f), Brand.dp(context, 26f), Gravity.CENTER
                )
            )
            cells.add(cell(context, GridTile(plus, addLabel, 0, 0, null, add, null, null)))
        }
        // Weighted columns exist only where a cell is, so fill the last row to keep every column.
        while (cells.size % columns != 0) cells.add(Space(context))
        for (cell in cells) {
            val layout = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            )
            layout.width = 0
            grid.addView(cell, layout)
        }
        outer.addView(grid, LinearLayout.LayoutParams(-1, -2))
        if (legend != null && !legend.isEmpty()) {
            val row = Kit.horizontal(context)
            row.setPadding(Brand.dp(context, 4f), Brand.dp(context, 10f), 0, 0)
            for (entry in legend) {
                val dot = LinearLayout.LayoutParams(Brand.dp(context, 7f), Brand.dp(context, 7f))
                dot.setMarginEnd(Brand.dp(context, 5f))
                row.addView(Status.dot(context, entry.color, 7, null), dot)
                val text = Brand.text(context, entry.label, Brand.Style.SUBTITLE, Brand.MUTED)
                text.setPadding(0, 0, Brand.dp(context, 12f), 0)
                row.addView(text)
            }
            val scroll = HorizontalScrollView(context)
            scroll.setHorizontalScrollBarEnabled(false)
            scroll.addView(row)
            outer.addView(scroll)
        }
        return outer
    }

    private fun cell(context: Context, spec: GridTile): View {
        val cell = Kit.vertical(context)
        cell.setGravity(Gravity.CENTER_HORIZONTAL)
        cell.setPadding(
            Brand.dp(context, 2f),
            Brand.dp(context, 8f),
            Brand.dp(context, 2f),
            Brand.dp(context, 8f)
        )
        cell.setBackground(Brand.pressable(context, Color.TRANSPARENT, 14f, 14f))
        val frame = FrameLayout(context)
        frame.setClipChildren(false)
        val size = Brand.dp(context, Brand.TILE_GRID.toFloat())
        frame.addView(spec.tile, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        if (spec.badgeColor != 0) {
            val badge =
                Status.cornerBadge(context, spec.badgeColor, spec.badgeIcon, spec.badgeMeaning)
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            val badgeSize = Brand.dp(context, (if (spec.badgeIcon != 0) 20 else 14).toFloat())
            val layout = FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.TOP or Gravity.END)
            layout.setMargins(0, -Brand.dp(context, 5f), -Brand.dp(context, 5f), 0)
            frame.addView(badge, layout)
        }
        cell.addView(
            frame,
            LinearLayout.LayoutParams(size + Brand.dp(context, 10f), size + Brand.dp(context, 6f))
        )
        val label = Brand.text(context, spec.label, Brand.Style.LABEL, Brand.INK)
        label.setTypeface(Brand.manrope(context, 500))
        label.setGravity(Gravity.CENTER)
        Brand.lines(label, 2)
        label.setPadding(0, Brand.dp(context, 4f), 0, 0)
        cell.addView(label, LinearLayout.LayoutParams(-1, -2))
        hideChildren(cell)
        spec.tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        cell.setContentDescription(if (spec.badgeMeaning == null) spec.label else spec.label + ", " + spec.badgeMeaning)
        if (spec.click != null) cell.setOnClickListener(View.OnClickListener { v: View? -> spec.click.run() })
        if (spec.longClick != null) {
            cell.setOnLongClickListener(OnLongClickListener { v: View? ->
                spec.longClick.run()
                true
            })
            ViewCompat.replaceAccessibilityAction(
                cell,
                AccessibilityActionCompat.ACTION_LONG_CLICK,
                "Show applet details",
                AccessibilityViewCommand { view: View, _: CommandArguments? -> view.performLongClick() })
        }
        if (spec.touchDown != null) cell.setOnTouchListener(OnTouchListener { v: View?, event: MotionEvent? ->
            if (event?.actionMasked == MotionEvent.ACTION_DOWN) spec.touchDown.run()
            false
        })
        return cell
    }

    /** Stat cards in a 2-column grid: icon + label, big number, caption. */
    fun statGrid(context: Context, stats: MutableList<Stat>): GridLayout {
        val grid = GridLayout(context)
        grid.setColumnCount(2)
        val gap = Brand.dp(context, 5f)
        for (i in stats.indices) {
            val stat = stats.get(i)
            val card = Kit.vertical(context)
            card.setPadding(
                Brand.dp(context, 14f),
                Brand.dp(context, 12f),
                Brand.dp(context, 14f),
                Brand.dp(context, 12f)
            )
            card.setBackground(
                if (stat.click == null) Brand.rounded(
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
            val head = Kit.horizontal(context)
            if (stat.icon != 0) {
                val layout =
                    LinearLayout.LayoutParams(Brand.dp(context, 24f), Brand.dp(context, 24f))
                layout.setMarginEnd(Brand.dp(context, 8f))
                head.addView(sectionTile(context, stat.icon, stat.color, 24), layout)
            }
            head.addView(
                Brand.lines(
                    Brand.text(
                        context,
                        stat.label,
                        Brand.Style.SUBTITLE,
                        Brand.MUTED
                    ), 1
                ), LinearLayout.LayoutParams(0, -2, 1f)
            )
            card.addView(head)
            val number = Brand.text(context, stat.number, Brand.Style.STAT, Brand.INK)
            number.setPadding(0, Brand.dp(context, 8f), 0, 0)
            card.addView(number)
            if (stat.caption != null) card.addView(
                Brand.lines(
                    Brand.text(
                        context,
                        stat.caption,
                        Brand.Style.SUBTITLE,
                        Brand.MUTED
                    ), 2
                )
            )
            hideChildren(card)
            card.setFocusable(true)
            card.setContentDescription(Kit.join(stat.label, stat.number, stat.caption, null))
            if (stat.click != null) card.setOnClickListener(View.OnClickListener { v: View? -> stat.click.run() })
            val layout = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL),
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL, 1f)
            )
            layout.width = 0
            layout.setMargins(if (i % 2 == 0) 0 else gap, gap, if (i % 2 == 0) gap else 0, gap)
            grid.addView(card, layout)
        }
        return grid
    }

    /** A big number over a label, centered. */
    fun bigStat(context: Context, number: String?, label: String?): LinearLayout {
        val stat = Kit.vertical(context)
        stat.setGravity(Gravity.CENTER_HORIZONTAL)
        val big = Brand.text(context, number, Brand.Style.STAT, Brand.INK)
        big.setGravity(Gravity.CENTER)
        stat.addView(big)
        val text = Brand.text(context, label, Brand.Style.SUBTITLE, Brand.MUTED)
        text.setGravity(Gravity.CENTER)
        stat.addView(text)
        hideChildren(stat)
        stat.setFocusable(true)
        stat.setContentDescription(number + " " + label)
        return stat
    }

    /** Up to three stats inline in one card, with hairlines between them. */
    fun statRow(context: Context, numbers: Array<out String?>, labels: Array<out String?>): LinearLayout {
        val row = Kit.horizontal(context)
        row.setPadding(0, Brand.dp(context, 14f), 0, Brand.dp(context, 14f))
        row.setBackground(Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS.toFloat()))
        for (i in numbers.indices) {
            if (i > 0) {
                val line = View(context)
                line.setBackgroundColor(Brand.LINE)
                row.addView(
                    line,
                    LinearLayout.LayoutParams(Brand.hairline(context), Brand.dp(context, 36f))
                )
            }
            val stat = bigStat(context, numbers[i], labels[i])
            Brand.style(stat.getChildAt(0) as TextView, Brand.Style.HEADLINE, Brand.INK)
            row.addView(stat, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return row
    }

    // -----------------------------------------------------------------------------------------
    // Ember banner
    /**
     * The ember gradient banner: optional icon tile, title, body, pill buttons, and an optional
     * trailing view (an avatar or tile stack). Drawn at 135 degrees with a scrim behind the text.
    */
    fun emberBanner(
        context: Context,
        icon: Int,
        title: String?,
        body: CharSequence?,
        buttons: MutableList<View?>?,
        trailing: View?
    ): LinearLayout {
        val banner = Kit.vertical(context)
        val pad = Brand.dp(context, 18f)
        banner.setPadding(pad, pad, pad, Brand.dp(context, 14f))
        val gradient = Brand.gradient(context, Brand.EMBER, GradientDrawable.Orientation.TL_BR, 20f)
        val scrim = Brand.gradient(
            context,
            intArrayOf(0x00000000, Brand.EMBER_SCRIM),
            GradientDrawable.Orientation.TOP_BOTTOM,
            20f
        )
        banner.setBackground(LayerDrawable(arrayOf<Drawable>(gradient, scrim)))
        val head = Kit.horizontal(context)
        if (icon != 0) {
            val tile = FrameLayout(context)
            tile.setBackground(Brand.rounded(context, 0x33FFFFFF, 11f))
            tile.addView(
                Brand.icon(context, icon, Color.WHITE),
                FrameLayout.LayoutParams(
                    Brand.dp(context, 22f),
                    Brand.dp(context, 22f),
                    Gravity.CENTER
                )
            )
            val layout = LinearLayout.LayoutParams(Brand.dp(context, 40f), Brand.dp(context, 40f))
            layout.setMarginEnd(Brand.dp(context, 12f))
            head.addView(tile, layout)
        }
        val heading = Brand.text(context, title, Brand.Style.SHEET_TITLE, Color.WHITE)
        ViewCompat.setAccessibilityHeading(heading, true)
        head.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        if (trailing != null) head.addView(trailing)
        banner.addView(head)
        if (body != null) {
            val text = Brand.text(context, body, Brand.Style.BODY, Color.WHITE)
            text.setPadding(0, Brand.dp(context, 8f), 0, 0)
            banner.addView(text)
        }
        if (buttons != null && !buttons.isEmpty()) {
            val row = Kit.horizontal(context)
            row.setPadding(0, Brand.dp(context, 10f), 0, 0)
            for (i in buttons.indices) {
                val layout = LinearLayout.LayoutParams(-2, -2)
                if (i > 0) layout.setMarginStart(Brand.dp(context, 8f))
                row.addView(buttons.get(i), layout)
            }
            banner.addView(row)
        }
        return banner
    }

    /** A vertical timeline: status circles joined by a connector line. */
    fun timeline(context: Context, steps: MutableList<Step>): LinearLayout {
        val column = Kit.vertical(context)
        for (i in steps.indices) {
            val step = steps.get(i)
            val row = Kit.horizontal(context)
            row.setGravity(Gravity.TOP)
            val rail = Kit.vertical(context)
            rail.setGravity(Gravity.CENTER_HORIZONTAL)
            val circle = FrameLayout(context)
            val color: Int
            val glyph: Int
            val spoken: String?
            when (step.state) {
                StepState.DONE -> {
                    color = Brand.DOT_GREEN
                    glyph = R.drawable.ns_check
                    spoken = "done"
                }

                StepState.FAILED -> {
                    color = Brand.DOT_RED
                    glyph = R.drawable.ns_close
                    spoken = "failed"
                }

                StepState.ACTIVE -> {
                    color = Brand.DOT_AMBER
                    glyph = R.drawable.ns_clock
                    spoken = "in progress"
                }

                else -> {
                    color = Brand.LINE
                    glyph = 0
                    spoken = "not started"
                }
            }
            val shape = Brand.oval(if (step.state == StepState.PENDING) Brand.CARD else color)
            if (step.state == StepState.PENDING) shape.setStroke(
                Brand.dp(context, 1.5f),
                Brand.FAINT
            )
            circle.setBackground(shape)
            if (glyph != 0) circle.addView(
                Brand.icon(context, glyph, if (Brand.dark()) Brand.PAGE else Color.WHITE),
                FrameLayout.LayoutParams(
                    Brand.dp(context, 13f), Brand.dp(context, 13f), Gravity.CENTER
                )
            )
            rail.addView(
                circle,
                LinearLayout.LayoutParams(Brand.dp(context, 22f), Brand.dp(context, 22f))
            )
            if (i < steps.size - 1) {
                val line = View(context)
                line.setBackgroundColor(Brand.LINE)
                rail.addView(line, LinearLayout.LayoutParams(Brand.dp(context, 2f), 0, 1f))
            }
            row.addView(rail, LinearLayout.LayoutParams(Brand.dp(context, 22f), -1))
            val texts = Kit.vertical(context)
            texts.setPadding(
                Brand.dp(context, 12f),
                Brand.dp(context, 1f),
                0,
                Brand.dp(context, 16f)
            )
            texts.addView(
                Brand.text(
                    context,
                    step.title,
                    Brand.Style.ROW_TITLE,
                    if (step.state == StepState.PENDING) Brand.MUTED else Brand.INK
                )
            )
            if (step.detail != null) texts.addView(
                Brand.text(
                    context,
                    step.detail,
                    Brand.Style.SUBTITLE,
                    Brand.MUTED
                )
            )
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            hideChildren(row)
            row.setFocusable(true)
            row.setContentDescription(Kit.join(step.title, step.detail, spoken, null))
            column.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        return column
    }

    /** A numbered step list with accent number circles. */
    fun numberedSteps(context: Context, steps: MutableList<CharSequence?>): LinearLayout {
        val column = Kit.vertical(context)
        for (i in steps.indices) {
            val row = Kit.horizontal(context)
            row.setGravity(Gravity.TOP)
            row.setPadding(0, if (i == 0) 0 else Brand.dp(context, 10f), 0, 0)
            val number = Brand.text(context, (i + 1).toString(), Brand.Style.LABEL, Brand.ON_ACCENT)
            number.setGravity(Gravity.CENTER)
            number.setBackground(Brand.oval(Brand.ACCENT))
            row.addView(
                number,
                LinearLayout.LayoutParams(Brand.dp(context, 22f), Brand.dp(context, 22f))
            )
            val text = Brand.text(context, steps.get(i), Brand.Style.BODY, Brand.INK)
            text.setPadding(Brand.dp(context, 12f), Brand.dp(context, 1f), 0, 0)
            row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            hideChildren(row)
            row.setFocusable(true)
            row.setContentDescription("Step " + (i + 1) + ", " + steps.get(i))
            column.addView(row)
        }
        return column
    }

    // -----------------------------------------------------------------------------------------
    // Mono treatments
    /** A dark code block with a copy button. */
    fun codeBlock(context: Context, code: String?, copyLabel: String?): FrameLayout {
        val block = FrameLayout(context)
        block.setBackground(Brand.rounded(context, Brand.CODE_BG, 12f))
        val scroll = HorizontalScrollView(context)
        scroll.setHorizontalScrollBarEnabled(false)
        val text = Brand.text(context, code, Brand.Style.MONO, Brand.CODE_FG)
        text.setTextIsSelectable(true)
        val pad = Brand.dp(context, 14f)
        text.setPadding(pad, pad, pad, pad)
        scroll.addView(text)
        // The copy button keeps its own column, so a long line scrolls beside it, never under it.
        val scrollLayout = FrameLayout.LayoutParams(-1, -2)
        if (copyLabel != null) scrollLayout.setMarginEnd(Brand.dp(context, 44f))
        block.addView(scroll, scrollLayout)
        if (copyLabel != null) {
            val copy = Kit.iconButton(
                context,
                R.drawable.ns_copy,
                "Copy " + copyLabel,
                0,
                Runnable { Kit.copy(context, copyLabel, code) })
            (copy.getChildAt(0) as FrameLayout).setBackground(
                Brand.pressable(
                    context, Brand.oval(
                        Brand.alpha(Brand.CODE_FG, 0.15f)
                    ), 20f
                )
            )
            ((copy.getChildAt(0) as FrameLayout).getChildAt(0) as ImageView).setImageTintList(
                ColorStateList.valueOf(Brand.CODE_FG)
            )
            val layout = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
            layout.setMargins(0, Brand.dp(context, 4f), Brand.dp(context, 4f), 0)
            block.addView(copy, layout)
        }
        return block
    }

    /** An env grid: mono keys and values in two columns, on the page tint. */
    fun envGrid(context: Context, pairs: List<Array<String?>>): GridLayout {
        val grid = GridLayout(context)
        grid.setColumnCount(2)
        grid.setPadding(
            Brand.dp(context, 14f),
            Brand.dp(context, 10f),
            Brand.dp(context, 14f),
            Brand.dp(context, 10f)
        )
        grid.setBackground(Brand.rounded(context, Brand.PAGE, 12f))
        for (pair in pairs) {
            val key = Brand.text(context, pair[0], Brand.Style.MONO, Brand.MUTED)
            key.setPadding(0, Brand.dp(context, 3f), Brand.dp(context, 14f), Brand.dp(context, 3f))
            grid.addView(key)
            val value = Brand.text(context, pair[1], Brand.Style.MONO, Brand.INK)
            value.setPadding(0, Brand.dp(context, 3f), 0, Brand.dp(context, 3f))
            val layout = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            )
            layout.width = 0
            grid.addView(value, layout)
        }
        return grid
    }

    /** The large letter-spaced device code, read character by character. */
    fun deviceCode(context: Context, code: String): TextView {
        val view = Brand.text(context, code, Brand.Style.MONO_LARGE, Brand.INK)
        view.setGravity(Gravity.CENTER)
        view.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 18f),
            Brand.dp(context, 16f),
            Brand.dp(context, 18f)
        )
        view.setBackground(Brand.rounded(context, Brand.PAGE, 14f))
        view.setTextIsSelectable(true)
        val spoken = StringBuilder("Code ")
        for (c in code.toCharArray()) spoken.append(if (c == '-') "dash" else c.toString())
            .append(' ')
        view.setContentDescription(spoken.toString().trim { it <= ' ' })
        return view
    }

    // -----------------------------------------------------------------------------------------
    // Chat and rich text
    /** A chat bubble: the user's on the right in Cardinal, the assistant's on the left in white with a "✦ Assistant" label. */
    fun bubble(context: Context, text: CharSequence?, user: Boolean): LinearLayout {
        val row = Kit.vertical(context)
        row.setGravity(if (user) Gravity.END else Gravity.START)
        row.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 4f),
            Brand.dp(context, 16f),
            Brand.dp(context, 4f)
        )
        if (!user) {
            val label = Brand.text(context, "✦ Assistant", Brand.Style.LABEL, Brand.TILE_ASSISTANT)
            label.setPadding(Brand.dp(context, 4f), 0, 0, Brand.dp(context, 4f))
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            row.addView(label)
        }
        val bubble =
            Brand.text(context, text, Brand.Style.BODY, if (user) Brand.ON_ACCENT else Brand.INK)
        val pad = Brand.dp(context, 14f)
        bubble.setPadding(pad, Brand.dp(context, 10f), pad, Brand.dp(context, 10f))
        val r = Brand.dp(context, 18f).toFloat()
        val small = Brand.dp(context, 6f).toFloat()
        val shape = GradientDrawable()
        shape.setColor(if (user) Brand.ACCENT else Brand.CARD)
        shape.setCornerRadii(
            if (user) floatArrayOf(
                r,
                r,
                r,
                r,
                small,
                small,
                r,
                r
            ) else floatArrayOf(r, r, r, r, r, r, small, small)
        )
        bubble.setBackground(shape)
        bubble.setMaxWidth(
            Math.round(
                context.getResources().getDisplayMetrics().widthPixels * 0.8f
            )
        )
        bubble.setContentDescription((if (user) "You: " else "Assistant: ") + text)
        row.addView(bubble, LinearLayout.LayoutParams(-2, -2))
        return row
    }

    /**
     * A document card from light Markdown: "## " subheads, "1. " numbered and "- " bulleted
     * lists, `inline code` and **bold**. Blank lines separate paragraphs.
    */
    fun richText(context: Context, markdown: String): LinearLayout {
        val card = Kit.vertical(context)
        val pad = Brand.dp(context, 16f)
        card.setPadding(pad, Brand.dp(context, 10f), pad, pad)
        card.setBackground(Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS.toFloat()))
        for (raw in markdown.split("\n".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()) {
            val line = raw.trim { it <= ' ' }
            if (line.isEmpty()) continue
            val view: TextView?
            if (line.startsWith("#")) {
                view = Brand.text(
                    context,
                    inline(context, line.replaceFirst("^#+\\s*".toRegex(), "")),
                    Brand.Style.BODY_STRONG,
                    Brand.INK
                )
                ViewCompat.setAccessibilityHeading(view, true)
                view.setPadding(0, Brand.dp(context, 10f), 0, Brand.dp(context, 2f))
            } else if (line.matches("^\\d+[.)]\\s.*".toRegex())) {
                val number = line.substring(0, line.indexOf(' '))
                view = Brand.text(
                    context,
                    inline(context, number + "  " + line.substring(line.indexOf(' ') + 1)),
                    Brand.Style.BODY,
                    Brand.INK
                )
                view.setPadding(Brand.dp(context, 4f), Brand.dp(context, 3f), 0, 0)
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                view = Brand.text(
                    context,
                    inline(context, "•  " + line.substring(2)),
                    Brand.Style.BODY,
                    Brand.INK
                )
                view.setPadding(Brand.dp(context, 4f), Brand.dp(context, 3f), 0, 0)
            } else {
                view = Brand.text(context, inline(context, line), Brand.Style.BODY, Brand.INK)
                view.setPadding(0, Brand.dp(context, 6f), 0, 0)
            }
            card.addView(view)
        }
        return card
    }

    /** Inline `code` (mono on a tint) and **bold** spans. */
    fun inline(context: Context, text: String): CharSequence {
        val out = SpannableStringBuilder()
        var i = 0
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > 0) {
                    val start = out.length
                    out.append(text, i + 2, end)
                    out.setSpan(
                        Brand.weight(context, 700),
                        start,
                        out.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    i = end + 2
                    continue
                }
            }
            if (text.get(i) == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > 0) {
                    val start = out.length
                    out.append(text, i + 1, end)
                    out.setSpan(
                        Brand.FontSpan(Brand.mono(context, 400)),
                        start,
                        out.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    out.setSpan(
                        BackgroundColorSpan(Brand.FIELD),
                        start,
                        out.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    i = end + 1
                    continue
                }
            }
            out.append(text.get(i))
            i++
        }
        return out
    }

    /** A page indicator: dots with an elongated active dot. */
    fun pageIndicator(context: Context, count: Int, active: Int): LinearLayout {
        val row = Kit.horizontal(context)
        row.setGravity(Gravity.CENTER)
        for (i in 0..<count) {
            val dot = View(context)
            dot.setBackground(Brand.pill(if (i == active) Brand.ACCENT else Brand.LINE))
            val layout = LinearLayout.LayoutParams(
                Brand.dp(context, (if (i == active) 20 else 7).toFloat()),
                Brand.dp(context, 7f)
            )
            if (i > 0) layout.setMarginStart(Brand.dp(context, 6f))
            row.addView(dot, layout)
        }
        row.setFocusable(true)
        row.setContentDescription("Page " + (active + 1) + " of " + count)
        return row
    }

    /** Hides a group's children from screen readers, so the group's own description speaks. */
    fun hideChildren(group: ViewGroup) {
        for (i in 0..<group.getChildCount()) group.getChildAt(i)
            .setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
    }

    /** One segment of the stacked storage bar and its legend entry. */
    class Segment(val label: String?, val value: String?, val amount: Float, val color: Int)

    // -----------------------------------------------------------------------------------------
    // Tile grid
    /** One applet in the tile grid. */
    class GridTile(
        val tile: View,
        val label: String?,
        /** Corner badge colour, 0 for none, and its glyph (0 for a plain dot) and meaning. */
        val badgeColor: Int,
        val badgeIcon: Int,
        val badgeMeaning: String?,
        val click: Runnable?,
        val longClick: Runnable?,
        val touchDown: Runnable?
    )

    /** One legend entry under the grid: a dot and its meaning. */
    class Legend(val color: Int, val label: String?)

    // -----------------------------------------------------------------------------------------
    // Stats
    /** One stat: icon and colour, label, big number, caption. */
    class Stat(
        val icon: Int,
        val color: Int,
        val label: String?,
        val number: String?,
        val caption: String?,
        val click: Runnable?
    )

    // -----------------------------------------------------------------------------------------
    // Timeline and steps
    /** Step states in a timeline. */
    enum class StepState {
        DONE, ACTIVE, PENDING, FAILED
    }

    /** One timeline step. */
    class Step(val title: String?, val detail: String?, val state: StepState)
}
