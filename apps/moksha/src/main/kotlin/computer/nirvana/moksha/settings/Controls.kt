package computer.nirvana.moksha.settings

import android.R
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.function.Consumer
import java.util.function.IntConsumer
import kotlin.math.max

/**
 * Interactive controls: buttons (primary, gold, secondary, ghost, danger, small, text, on
 * gradient), button pairs and the sticky action bar, switch, radio, check and checkbox rows,
 * segmented controls, filter chips, the underlined tab row, and the text, search, multiline,
 * composer and dropdown inputs.
 */
object Controls {
    // -----------------------------------------------------------------------------------------
    // Buttons
    private val ENABLED_STATES = arrayOf<IntArray?>(intArrayOf(-R.attr.state_enabled), intArrayOf())

    private fun base(
        context: Context,
        label: String?,
        fill: Int,
        textColor: Int,
        stroke: Int,
        heightDp: Int,
        style: Brand.Style
    ): MaterialButton {
        val button = MaterialButton(context)
        button.setText(label)
        button.setAllCaps(false)
        button.setBackgroundTintList(
            ColorStateList(
                ENABLED_STATES,
                intArrayOf(if (fill == Color.TRANSPARENT) fill else Brand.FIELD, fill)
            )
        )
        button.setTextColor(ColorStateList(ENABLED_STATES, intArrayOf(Brand.FAINT, textColor)))
        button.setRippleColor(ColorStateList.valueOf(Brand.alpha(textColor, 0.16f)))
        button.setCornerRadius(Brand.dp(context, Brand.BUTTON_RADIUS.toFloat()))
        button.setInsetTop(0)
        button.setInsetBottom(0)
        val height = Brand.dp(context, heightDp.toFloat())
        button.setMinHeight(height)
        button.setMinimumHeight(height)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.size)
        button.setTypeface(Brand.manrope(context, style.weight))
        button.setLetterSpacing(0f)
        button.setPadding(Brand.dp(context, 18f), 0, Brand.dp(context, 18f), 0)
        if (stroke != 0) {
            button.setStrokeColor(ColorStateList.valueOf(stroke))
            button.setStrokeWidth(max(1, Brand.dp(context, 1f)))
        }
        button.setElevation(0f)
        button.setStateListAnimator(null)
        return button
    }

    private fun withIcon(
        context: Context,
        button: MaterialButton,
        icon: Int,
        color: Int
    ): MaterialButton {
        if (icon != 0) {
            button.setIconResource(icon)
            button.setIconTint(ColorStateList(ENABLED_STATES, intArrayOf(Brand.FAINT, color)))
            button.setIconSize(Brand.dp(context, 20f))
            button.setIconPadding(Brand.dp(context, 8f))
            button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START)
        }
        return button
    }

    private fun click(button: MaterialButton, click: Runnable?): MaterialButton {
        if (click != null) button.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return button
    }

    /** The full-width primary action: filled Cardinal, white text, optional leading icon. */
    fun primary(context: Context, label: String?, icon: Int, click: Runnable?): MaterialButton {
        return click(
            withIcon(
                context,
                base(
                    context,
                    label,
                    Brand.ACCENT,
                    Brand.ON_ACCENT,
                    0,
                    Brand.BUTTON_HEIGHT,
                    Brand.Style.BUTTON
                ),
                icon,
                Brand.ON_ACCENT
            ), click
        )
    }

    fun primary(context: Context, label: String?, click: Runnable?): MaterialButton {
        return primary(context, label, 0, click)
    }

    /** The one highlight call to action per screen: the website's gold gradient button. */
    fun gold(context: Context, label: String?, click: Runnable?): MaterialButton {
        val button = base(
            context,
            label,
            Brand.GOLD,
            Brand.GOLD_INK,
            0,
            Brand.BUTTON_HEIGHT,
            Brand.Style.BUTTON
        )
        val gradient = Brand.gradient(
            context,
            Brand.GOLD_GRADIENT,
            GradientDrawable.Orientation.TOP_BOTTOM,
            Brand.BUTTON_RADIUS.toFloat()
        )
        button.setBackgroundTintList(null)
        button.setBackground(Brand.pressable(context, gradient, Brand.BUTTON_RADIUS.toFloat()))
        return click(button, click)
    }

    /** A secondary (tonal) action: Cardinal text on the Cardinal tint. */
    fun secondary(context: Context, label: String?, icon: Int, click: Runnable?): MaterialButton {
        return click(
            withIcon(
                context,
                base(
                    context,
                    label,
                    Brand.ACCENT_TINT,
                    Brand.ACCENT,
                    0,
                    Brand.BUTTON_HEIGHT,
                    Brand.Style.BUTTON
                ),
                icon,
                Brand.ACCENT
            ), click
        )
    }

    fun secondary(context: Context, label: String?, click: Runnable?): MaterialButton {
        return secondary(context, label, 0, click)
    }

    /** A ghost (outlined) action on white. */
    fun ghost(context: Context, label: String?, icon: Int, click: Runnable?): MaterialButton {
        return click(
            withIcon(
                context,
                base(
                    context,
                    label,
                    Brand.CARD,
                    Brand.INK,
                    Brand.LINE,
                    Brand.BUTTON_HEIGHT,
                    Brand.Style.BUTTON
                ),
                icon,
                Brand.INK
            ), click
        )
    }

    /** A destructive action: filled red. */
    fun danger(context: Context, label: String?, click: Runnable?): MaterialButton {
        return click(
            base(
                context,
                label,
                Brand.DANGER,
                Brand.ON_DANGER,
                0,
                Brand.BUTTON_HEIGHT,
                Brand.Style.BUTTON
            ), click
        )
    }

    /** A small tonal pill ("Copy", "Get", "Update"): 32 dp to the eye, 44 dp to the finger. */
    fun small(context: Context, label: String?, click: Runnable?): MaterialButton {
        val button = base(
            context,
            label,
            Brand.ACCENT_TINT,
            Brand.ACCENT,
            0,
            Brand.TOUCH,
            Brand.Style.BUTTON_SMALL
        )
        val inset = Brand.dp(context, 6f)
        button.setInsetTop(inset)
        button.setInsetBottom(inset)
        button.setCornerRadius(Brand.dp(context, 999f))
        button.setPadding(Brand.dp(context, 14f), 0, Brand.dp(context, 14f), 0)
        button.setMinWidth(Brand.dp(context, 56f))
        button.setMinimumWidth(Brand.dp(context, 56f))
        return click(button, click)
    }

    /** A small filled button, 40 dp, for the main action inside a card. */
    fun smallPrimary(context: Context, label: String?, click: Runnable?): MaterialButton {
        val button = base(
            context,
            label,
            Brand.ACCENT,
            Brand.ON_ACCENT,
            0,
            Brand.BUTTON_SMALL_HEIGHT,
            Brand.Style.BUTTON_SMALL
        )
        button.setMinHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        return click(button, click)
    }

    /** A text (link) button in Cardinal, at least 44 dp tall. */
    fun text(context: Context, label: String?, click: Runnable?): MaterialButton {
        val button = base(
            context,
            label,
            Color.TRANSPARENT,
            Brand.ACCENT,
            0,
            Brand.TOUCH,
            Brand.Style.BUTTON_SMALL
        )
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        button.setPadding(Brand.dp(context, 10f), 0, Brand.dp(context, 10f), 0)
        return click(button, click)
    }

    /** A pill button on the ember gradient: solid white with Cardinal text, or translucent white. */
    fun onGradient(
        context: Context,
        label: String?,
        solid: Boolean,
        click: Runnable?
    ): MaterialButton {
        val button = base(
            context,
            label,
            if (solid) Color.WHITE else 0x38FFFFFF,
            if (solid) Brand.ACCENT else Color.WHITE,
            0,
            Brand.TOUCH,
            Brand.Style.BUTTON_SMALL
        )
        val inset = Brand.dp(context, 4f)
        button.setInsetTop(inset)
        button.setInsetBottom(inset)
        button.setCornerRadius(Brand.dp(context, 999f))
        return click(button, click)
    }

    /** Two buttons side by side, equal width. */
    fun pair(context: Context, start: View?, end: View?): LinearLayout {
        val pair = Kit.horizontal(context)
        pair.addView(start, LinearLayout.LayoutParams(0, -2, 1f))
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(Brand.dp(context, 10f))
        pair.addView(end, layout)
        return pair
    }

    /** A sticky bottom bar of one to three equal buttons, white with a hairline on top. */
    fun actionBar(context: Context, vararg buttons: View?): LinearLayout {
        val outer = Kit.vertical(context)
        val line = View(context)
        line.setBackgroundColor(Brand.LINE)
        outer.addView(line, LinearLayout.LayoutParams(-1, Brand.hairline(context)))
        val bar = Kit.horizontal(context)
        bar.setBackgroundColor(Brand.CARD)
        bar.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, 10f),
            Brand.dp(context, 16f),
            Brand.dp(context, 12f)
        )
        for (i in buttons.indices) {
            val layout = LinearLayout.LayoutParams(0, -2, 1f)
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8f))
            bar.addView(buttons[i], layout)
        }
        outer.addView(bar)
        return outer
    }

    /** A full-width button with the page side margin, as a page's main action. */
    fun block(context: Context, button: View?, topDp: Int): View {
        val frame = FrameLayout(context)
        frame.setPadding(
            Brand.dp(context, 16f),
            Brand.dp(context, topDp.toFloat()),
            Brand.dp(context, 16f),
            0
        )
        frame.addView(button, FrameLayout.LayoutParams(-1, -2))
        return frame
    }

    // -----------------------------------------------------------------------------------------
    // Switch, radio, check
    /** A switch in the Settings colours: green track when on. It announces its state. */
    fun switchView(context: Context, checked: Boolean): MaterialSwitch {
        val view = MaterialSwitch(context)
        view.setChecked(checked)
        val states = arrayOf<IntArray?>(
            intArrayOf(-R.attr.state_enabled),
            intArrayOf(R.attr.state_checked),
            intArrayOf()
        )
        view.setTrackTintList(
            ColorStateList(
                states,
                intArrayOf(Brand.LINE, Brand.SWITCH_ON, Brand.FIELD)
            )
        )
        view.setThumbTintList(
            ColorStateList(
                states,
                intArrayOf(Brand.CARD, Color.WHITE, Brand.FAINT)
            )
        )
        view.setTrackDecorationTintList(
            ColorStateList(
                states,
                intArrayOf(Brand.LINE, Brand.SWITCH_ON, Brand.FAINT)
            )
        )
        view.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        return view
    }

    /**
     * A switch row: optional section tile, title, subtitle and a switch. The whole row toggles,
     * and is read as a switch with its state. `lockedReason` non-null shows the switch
     * disabled with a lock (on or off as given) and adds the reason to the description.
    */
    fun switchRow(
        context: Context, icon: Int, tile: Int, title: String?, subtitle: String?,
        checked: Boolean, lockedReason: String?, change: Consumer<Boolean?>?
    ): Kit.RowLayout {
        val toggle = switchView(context, checked)
        toggle.setFocusable(false)
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        val locked = lockedReason != null
        val row = Kit.Row(context).title(title).subtitle(subtitle)
        if (icon != 0) row.tile(icon, tile)
        if (locked) {
            val lock = Brand.icon(context, computer.nirvana.moksha.R.drawable.ns_lock, Brand.FAINT)
            lock.setLayoutParams(
                LinearLayout.LayoutParams(
                    Brand.dp(context, 16f),
                    Brand.dp(context, 16f)
                )
            )
            row.accessory(lock)
            toggle.setEnabled(false)
            if (lockedReason != subtitle) row.state(lockedReason)
        }
        row.accessory(toggle)
        row.role("android.widget.Switch", checked)
        val built = row.click(if (locked) null else Runnable { toggle.toggle() }).build()
        toggle.setClickable(false)
        toggle.setOnCheckedChangeListener(CompoundButton.OnCheckedChangeListener { button: CompoundButton?, on: Boolean ->
            built.setAccessibilityDelegate(checkedDelegate("android.widget.Switch", on))
            stateDescription(built, if (on) "On" else "Off")
            if (change != null) change.accept(on)
        })
        stateDescription(built, if (checked) "On" else "Off")
        return built
    }

    /** A radio row: a leading circle, title and subtitle; part of a single-choice group. */
    fun radioRow(
        context: Context,
        title: String?,
        subtitle: String?,
        selected: Boolean,
        enabled: Boolean,
        click: Runnable?
    ): Kit.RowLayout {
        val circle = View(context)
        val ring = Brand.oval(Brand.CARD)
        ring.setStroke(
            Brand.dp(context, if (selected) 6f else 1.5f),
            if (selected) Brand.ACCENT else (if (enabled) Brand.MUTED else Brand.FAINT)
        )
        circle.setBackground(ring)
        val row = Kit.Row(context).leading(circle, 22).title(title).subtitle(subtitle)
            .enabled(enabled, null).role("android.widget.RadioButton", selected).click(click)
            .build()
        stateDescription(row, if (selected) "Selected" else "Not selected")
        return row
    }

    /** A checkmark-select row: title and subtitle, with a trailing check when selected. */
    fun checkRow(
        context: Context,
        title: String?,
        subtitle: String?,
        selected: Boolean,
        click: Runnable?
    ): Kit.RowLayout {
        val row =
            Kit.Row(context).title(title).subtitle(subtitle).check(selected).click(click).build()
        stateDescription(row, if (selected) "Selected" else "Not selected")
        return row
    }

    /** A checkbox row for multi-select lists: a leading box, then any leading tile, title, subtitle. */
    fun checkboxRow(
        context: Context, tile: View?, tileDp: Int, title: String?, subtitle: String?,
        checked: Boolean, enabled: Boolean, change: Consumer<Boolean?>?
    ): Kit.RowLayout {
        val box = FrameLayout(context)
        val state = booleanArrayOf(checked)
        val paint = Runnable {
            val shape = Brand.rounded(context, if (state[0]) Brand.ACCENT else Brand.CARD, 6f)
            if (!state[0]) shape.setStroke(
                Brand.dp(context, 1.5f),
                if (enabled) Brand.MUTED else Brand.FAINT
            )
            box.setBackground(shape)
            box.removeAllViews()
            if (state[0]) box.addView(
                Brand.icon(context, computer.nirvana.moksha.R.drawable.ns_check, Brand.ON_ACCENT),
                FrameLayout.LayoutParams(
                    Brand.dp(context, 16f), Brand.dp(context, 16f), Gravity.CENTER
                )
            )
        }
        paint.run()
        var leading: View = box
        var leadingDp = 22
        if (tile != null) {
            val both = Kit.horizontal(context)
            both.addView(
                box,
                LinearLayout.LayoutParams(Brand.dp(context, 22f), Brand.dp(context, 22f))
            )
            val layout = LinearLayout.LayoutParams(
                Brand.dp(context, tileDp.toFloat()),
                Brand.dp(context, tileDp.toFloat())
            )
            layout.setMarginStart(Brand.dp(context, 12f))
            both.addView(tile, layout)
            leading = both
            leadingDp = 22 + 12 + tileDp
        }
        val builder = Kit.Row(context).title(title).subtitle(subtitle).enabled(enabled, null)
            .role("android.widget.CheckBox", checked)
        val row = builder.build()
        // Leading is set after build so its width can differ from its height.
        row.leading = leading
        leading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        row.addView(
            leading,
            0,
            ViewGroup.LayoutParams(
                Brand.dp(context, leadingDp.toFloat()),
                Brand.dp(context, max(22, if (tile == null) 22 else tileDp).toFloat())
            )
        )
        row.inset = Brand.dp(context, (16 + leadingDp + 12).toFloat())
        row.setBackground(Brand.pressable(context, Color.TRANSPARENT, 0f, 0f))
        stateDescription(row, if (checked) "Checked" else "Not checked")
        row.setOnClickListener(View.OnClickListener { v: View? ->
            if (!enabled) return@OnClickListener
            state[0] = !state[0]
            paint.run()
            row.setAccessibilityDelegate(checkedDelegate("android.widget.CheckBox", state[0]))
            stateDescription(row, if (state[0]) "Checked" else "Not checked")
            if (change != null) change.accept(state[0])
        })
        return row
    }

    /** Sets the spoken state ("On", "Selected") on Android 11+, where the platform supports it. */
    fun stateDescription(view: View, state: String?) {
        if (Build.VERSION.SDK_INT >= 30) view.setStateDescription(state)
    }

    fun checkedDelegate(className: String?, checked: Boolean): View.AccessibilityDelegate {
        return object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfo
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.setClassName(className)
                info.setCheckable(true)
                info.setChecked(checked)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Segmented control, chips, tabs
    /** A 2- or 3-option segmented control. Each segment is read as a selected or unselected tab. */
    fun segmented(
        context: Context,
        options: Array<out String?>,
        selected: Int,
        change: IntConsumer?
    ): LinearLayout {
        val control = Kit.horizontal(context)
        val pad = Brand.dp(context, 3f)
        control.setPadding(pad, pad, pad, pad)
        control.setBackground(Brand.rounded(context, Brand.FIELD, 11f))
        var current = selected
        val segments = ArrayList<TextView>(options.size)
        val paint = Runnable {
            for (i in segments.indices) {
                val on = i == current
                segments[i].setBackground(
                    if (on) Brand.rounded(
                        context,
                        Brand.CARD,
                        9f
                    ) else null
                )
                segments[i].setTextColor(if (on) Brand.INK else Brand.MUTED)
                segments[i].setSelected(on)
            }
        }
        for (i in options.indices) {
            val index = i
            val segment = Brand.text(context, options[i], Brand.Style.BUTTON_SMALL, Brand.MUTED)
            segment.setGravity(Gravity.CENTER)
            segment.setMinHeight(Brand.dp(context, 38f))
            Brand.lines(segment, 1)
            segment.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfo
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.setClassName("android.widget.RadioButton")
                    info.setCheckable(true)
                    info.setChecked(index == current)
                }
            })
            segment.setOnClickListener(View.OnClickListener { v: View? ->
                if (current == index) return@OnClickListener
                current = index
                paint.run()
                if (change != null) change.accept(index)
            })
            segments.add(segment)
            control.addView(segment, LinearLayout.LayoutParams(0, -2, 1f))
        }
        paint.run()
        control.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        return control
    }

    /** A horizontally scrolling row of filter chips; the selected one is filled ink. */
    fun chips(context: Context, chips: MutableList<Chip>, selected: Int): HorizontalScrollView {
        val scroll = HorizontalScrollView(context)
        scroll.setHorizontalScrollBarEnabled(false)
        scroll.setClipToPadding(false)
        val row = Kit.horizontal(context)
        row.setPadding(Brand.dp(context, 16f), 0, Brand.dp(context, 16f), 0)
        for (i in chips.indices) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8f))
            row.addView(Controls.chip(context, chips[i], i == selected), layout)
        }
        scroll.addView(row)
        return scroll
    }

    /** One chip, on its own (the quick-reply chips under a chat use this too). */
    fun chip(context: Context, spec: Chip, selected: Boolean): LinearLayout {
        val chip = Kit.horizontal(context)
        chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        val fill = if (selected) Brand.INK else Brand.CARD
        val ink = if (selected) Brand.CARD else Brand.INK
        val shape = Brand.pill(fill)
        if (!selected) shape.setStroke(max(1, Brand.dp(context, 1f)), Brand.LINE)
        // Draw the 36 dp pill inside the 44 dp target.
        val inset = InsetDrawable(shape, 0, Brand.dp(context, 4f), 0, Brand.dp(context, 4f))
        chip.setBackground(Brand.pressable(context, inset, 999f))
        chip.setPadding(
            Brand.dp(context, (if (spec.tile != null) 8 else 14).toFloat()),
            0,
            Brand.dp(context, 14f),
            0
        )
        if (spec.tile != null) {
            // A view that sized itself (a status dot) keeps its size; a mini tile gets 20 dp.
            val own = spec.tile.getLayoutParams()
            val width = if (own != null && own.width > 0) own.width else Brand.dp(context, 20f)
            val height = if (own != null && own.height > 0) own.height else Brand.dp(context, 20f)
            val layout = LinearLayout.LayoutParams(width, height)
            layout.setMarginEnd(Brand.dp(context, 6f))
            spec.tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            chip.addView(spec.tile, layout)
        }
        chip.addView(Brand.text(context, spec.label, Brand.Style.BUTTON_SMALL, ink))
        if (spec.count > 0) {
            // A plain count, as in "All 6": a red badge here would read as an alert.
            val count = Brand.text(
                context, spec.count.toString(), Brand.Style.BUTTON_SMALL, if (selected) Brand.alpha(
                    Brand.CARD, 0.8f
                ) else Brand.MUTED
            )
            count.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(context, 5f))
            chip.addView(count, layout)
        }
        if (spec.dropdown) {
            val layout = LinearLayout.LayoutParams(Brand.dp(context, 16f), Brand.dp(context, 16f))
            layout.setMarginStart(Brand.dp(context, 4f))
            chip.addView(
                Brand.icon(
                    context,
                    computer.nirvana.moksha.R.drawable.ns_chevron_down,
                    ink
                ), layout
            )
        }
        chip.setContentDescription(spec.label + (if (spec.count > 0) ", " + spec.count else ""))
        chip.setSelected(selected)
        chip.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfo
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (!spec.dropdown) {
                    info.setCheckable(true)
                    info.setChecked(selected)
                }
            }
        })
        if (spec.click != null) chip.setOnClickListener(View.OnClickListener { v: View? -> spec.click.run() })
        return chip
    }

    /** The underlined tab row, with optional counts (`counts` may be null). */
    fun tabs(
        context: Context,
        labels: Array<out String?>,
        counts: IntArray?,
        selected: Int,
        change: IntConsumer?
    ): LinearLayout {
        val outer = Kit.vertical(context)
        val row = Kit.horizontal(context)
        row.setPadding(Brand.dp(context, 8f), 0, Brand.dp(context, 8f), 0)
        for (i in labels.indices) {
            val index = i
            val on = i == selected
            val tab = Kit.vertical(context)
            tab.setGravity(Gravity.CENTER_HORIZONTAL)
            val text = labels[i] + (if (counts != null && counts[i] >= 0) " " + counts[i] else "")
            val label = Brand.text(
                context,
                text,
                Brand.Style.BUTTON_SMALL,
                if (on) Brand.ACCENT else Brand.MUTED
            )
            label.setGravity(Gravity.CENTER)
            label.setMinHeight(Brand.dp(context, 42f))
            label.setPadding(Brand.dp(context, 10f), 0, Brand.dp(context, 10f), 0)
            tab.addView(label, LinearLayout.LayoutParams(-2, -2))
            val underline = View(context)
            underline.setBackground(if (on) Brand.rounded(context, Brand.ACCENT, 2f) else null)
            tab.addView(underline, LinearLayout.LayoutParams(-1, Brand.dp(context, 2.5f)))
            tab.setContentDescription(text)
            tab.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfo
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.setSelected(on)
                }
            })
            tab.setOnClickListener(View.OnClickListener { v: View? ->
                if (index != selected && change != null) change.accept(
                    index
                )
            })
            row.addView(tab, LinearLayout.LayoutParams(-2, -2))
        }
        outer.addView(row)
        val line = View(context)
        line.setBackgroundColor(Brand.LINE)
        outer.addView(line, LinearLayout.LayoutParams(-1, Brand.hairline(context)))
        return outer
    }

    // -----------------------------------------------------------------------------------------
    // Inputs
    /** Read the clipboard only when the user presses the field's paste button. */
    fun repositoryField(
        context: Context,
        value: String?,
        helper: String?,
        change: Consumer<String?>?
    ): TextInputLayout {
        val field = field(context, "Repository", value, helper, change)
        field.setEndIconMode(TextInputLayout.END_ICON_CUSTOM)
        field.setEndIconDrawable(computer.nirvana.moksha.R.drawable.ns_clipboard)
        field.setEndIconTintList(ColorStateList.valueOf(Brand.ACCENT))
        field.setEndIconContentDescription("Paste from clipboard")
        field.setEndIconCheckable(false)
        field.setErrorIconDrawable(null)
        field.setEndIconOnClickListener(View.OnClickListener { v: View? ->
            val manager = context.getSystemService<ClipboardManager?>(ClipboardManager::class.java)
            val clip = if (manager == null) null else manager.getPrimaryClip()
            val item = if (clip == null || clip.getItemCount() == 0) null else clip.getItemAt(0)
            var text = if (item == null) null else item.getText()
            if (text == null && item != null && item.getUri() != null) text =
                item.getUri().toString()
            val pasted = if (text == null) "" else text.toString().trim { it <= ' ' }
            if (pasted.isEmpty()) {
                Toast.makeText(
                    context, "Nothing to paste. Copy a repository link or name first.",
                    Toast.LENGTH_SHORT
                ).show()
                return@OnClickListener
            }
            field.setError(null)
            val input = field.editText ?: return@OnClickListener
            input.setText(pasted)
            input.setSelection(input.length())
        })
        return field
    }

    /**
     * An outlined text field with a floating label and helper text. `change` gets every
     * edit; the field is [TextInputLayout.getEditText].
    */
    fun field(
        context: Context,
        label: String?,
        value: String?,
        helper: String?,
        change: Consumer<String?>?
    ): TextInputLayout {
        val layout = TextInputLayout(
            context,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        )
        layout.setHint(label)
        layout.setBoxStrokeColor(Brand.ACCENT)
        layout.setHintTextColor(ColorStateList.valueOf(Brand.ACCENT))
        layout.setDefaultHintTextColor(ColorStateList.valueOf(Brand.MUTED))
        val radius = Brand.dp(context, 12f).toFloat()
        layout.setBoxCornerRadii(radius, radius, radius, radius)
        layout.setBoxBackgroundColor(Brand.CARD)
        layout.setTypeface(Brand.manrope(context, 400))
        if (helper != null) layout.setHelperText(helper)
        val edit = TextInputEditText(layout.getContext())
        edit.setText(value)
        Brand.style(edit, Brand.Style.VALUE, Brand.INK)
        edit.setSingleLine(true)
        edit.setMinHeight(Brand.dp(context, 52f))
        layout.addView(edit, LinearLayout.LayoutParams(-1, -2))
        watch(edit, change)
        return layout
    }

    fun search(context: Context, hint: String?, change: Consumer<String?>?): SearchField {
        return SearchField(context, hint, change)
    }

    /** A multiline field on white with a hairline border, for comments and report text. */
    fun multiline(
        context: Context,
        hint: String?,
        value: String?,
        minLines: Int,
        change: Consumer<String?>?
    ): EditText {
        val edit = EditText(context)
        edit.setHint(hint)
        edit.setHintTextColor(Brand.FAINT)
        edit.setText(value)
        Brand.style(edit, Brand.Style.BODY, Brand.INK)
        edit.setGravity(Gravity.TOP or Gravity.START)
        edit.setMinLines(minLines)
        edit.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val pad = Brand.dp(context, 14f)
        edit.setPadding(pad, Brand.dp(context, 12f), pad, Brand.dp(context, 12f))
        edit.setBackground(Kit.stroke(context, Brand.CARD, Brand.LINE, 12f))
        watch(edit, change)
        return edit
    }

    /** The chat composer bar: attach, the field, mic, and the round send button. */
    fun composer(
        context: Context,
        hint: String?,
        attach: Runnable?,
        mic: Runnable?,
        send: Consumer<String?>?
    ): LinearLayout {
        val bar = Kit.horizontal(context)
        bar.setBackgroundColor(Brand.CARD)
        bar.setPadding(
            Brand.dp(context, 8f),
            Brand.dp(context, 6f),
            Brand.dp(context, 8f),
            Brand.dp(context, 6f)
        )
        if (attach != null) bar.addView(
            Kit.iconButton(
                context,
                computer.nirvana.moksha.R.drawable.ns_paperclip,
                "Attach",
                0,
                attach
            )
        )
        val field = EditText(context)
        field.setHint(hint)
        field.setHintTextColor(Brand.FAINT)
        Brand.style(field, Brand.Style.VALUE, Brand.INK)
        field.setBackground(Brand.rounded(context, Brand.FIELD, 20f))
        field.setPadding(
            Brand.dp(context, 14f),
            Brand.dp(context, 8f),
            Brand.dp(context, 14f),
            Brand.dp(context, 8f)
        )
        field.setMaxLines(4)
        field.setMinHeight(Brand.dp(context, 40f))
        val fieldLayout = LinearLayout.LayoutParams(0, -2, 1f)
        fieldLayout.setMargins(Brand.dp(context, 4f), 0, Brand.dp(context, 4f), 0)
        bar.addView(field, fieldLayout)
        if (mic != null) bar.addView(
            Kit.iconButton(
                context,
                computer.nirvana.moksha.R.drawable.ns_mic,
                "Voice input",
                0,
                mic
            )
        )
        val sendButton = FrameLayout(context)
        sendButton.setBackground(Brand.pressable(context, Brand.oval(Brand.ACCENT), 20f))
        sendButton.addView(
            Brand.icon(context, computer.nirvana.moksha.R.drawable.ns_arrow_up, Brand.ON_ACCENT),
            FrameLayout.LayoutParams(
                Brand.dp(context, 20f), Brand.dp(context, 20f), Gravity.CENTER
            )
        )
        sendButton.setContentDescription("Send")
        sendButton.setOnClickListener(View.OnClickListener { v: View? ->
            val text = field.getText().toString().trim { it <= ' ' }
            if (text.isEmpty() || send == null) return@OnClickListener
            send.accept(text)
            field.setText("")
        })
        bar.addView(
            sendButton,
            LinearLayout.LayoutParams(
                Brand.dp(context, Brand.TOUCH.toFloat()),
                Brand.dp(context, Brand.TOUCH.toFloat())
            )
        )
        return bar
    }

    /** Dropdown value text with a ⌄, opening a picker (usually a sheet). */
    fun dropdown(context: Context, label: String?, value: String?, click: Runnable): LinearLayout {
        val drop = Kit.horizontal(context)
        drop.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        drop.setPadding(Brand.dp(context, 6f), 0, Brand.dp(context, 4f), 0)
        drop.setBackground(Brand.pressable(context, Color.TRANSPARENT, 8f, 8f))
        drop.addView(Brand.text(context, value, Brand.Style.VALUE, Brand.ACCENT))
        val layout = LinearLayout.LayoutParams(Brand.dp(context, 16f), Brand.dp(context, 16f))
        layout.setMarginStart(Brand.dp(context, 4f))
        drop.addView(
            Brand.icon(
                context,
                computer.nirvana.moksha.R.drawable.ns_chevron_down,
                Brand.ACCENT
            ), layout
        )
        drop.setContentDescription(label + ", " + value + ", change")
        drop.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return drop
    }

    /** The outlined account selector chip: avatar, text and ⌄. */
    fun accountChip(
        context: Context,
        initials: String?,
        text: String?,
        click: Runnable?
    ): LinearLayout {
        val chip = Kit.horizontal(context)
        chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
        val shape = Brand.pill(Brand.CARD)
        shape.setStroke(max(1, Brand.dp(context, 1f)), Brand.LINE)
        chip.setBackground(
            Brand.pressable(
                context,
                InsetDrawable(shape, 0, Brand.dp(context, 3f), 0, Brand.dp(context, 3f)),
                999f
            )
        )
        chip.setPadding(Brand.dp(context, 6f), 0, Brand.dp(context, 10f), 0)
        chip.addView(
            Kit.avatar(context, initials, 26, null, null),
            LinearLayout.LayoutParams(Brand.dp(context, 26f), Brand.dp(context, 26f))
        )
        val label = Brand.text(context, text, Brand.Style.BUTTON_SMALL, Brand.INK)
        label.setPadding(Brand.dp(context, 8f), 0, Brand.dp(context, 4f), 0)
        chip.addView(label)
        chip.addView(
            Brand.icon(context, computer.nirvana.moksha.R.drawable.ns_chevron_down, Brand.MUTED),
            LinearLayout.LayoutParams(
                Brand.dp(context, 16f), Brand.dp(context, 16f)
            )
        )
        chip.setContentDescription(text + ", switch account")
        if (click != null) chip.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        return chip
    }

    private fun watch(edit: EditText, change: Consumer<String?>?) {
        if (change == null) return
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                change.accept(s.toString())
            }
        })
    }

    /** One filter chip. */
    class Chip
    /** `count` 0 for none, `dropdown` adds a ⌄, `tile` a mini leading tile (or null). */(
        val label: String?,
        val count: Int,
        val dropdown: Boolean,
        val tile: View?,
        val click: Runnable?
    ) {
        constructor(label: String?, click: Runnable?) : this(label, 0, false, null, click)
    }

    /** The filled search field with a clear button. [.input] is the edit text. */
    class SearchField internal constructor(
        context: Context,
        hint: String?,
        change: Consumer<String?>?
    ) : LinearLayout(context) {
        val input: EditText

        init {
            setOrientation(HORIZONTAL)
            setGravity(Gravity.CENTER_VERTICAL)
            setPadding(Brand.dp(context, 10f), 0, Brand.dp(context, 2f), 0)
            setBackground(Brand.rounded(context, Brand.FIELD, Brand.SEARCH_RADIUS.toFloat()))
            setMinimumHeight(Brand.dp(context, Brand.TOUCH.toFloat()))
            addView(
                Brand.icon(context, computer.nirvana.moksha.R.drawable.ns_search, Brand.MUTED),
                LayoutParams(
                    Brand.dp(context, 18f), Brand.dp(context, 18f)
                )
            )
            input = EditText(context)
            input.setHint(hint)
            input.setHintTextColor(Brand.FAINT)
            Brand.style(input, Brand.Style.VALUE, Brand.INK)
            input.setBackground(null)
            input.setSingleLine(true)
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH)
            input.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER)
            input.setPadding(Brand.dp(context, 8f), 0, Brand.dp(context, 4f), 0)
            addView(input, LayoutParams(0, Brand.dp(context, Brand.TOUCH.toFloat()), 1f))
            val clear = Kit.iconButton(
                context,
                computer.nirvana.moksha.R.drawable.ns_close,
                "Clear search",
                0,
                Runnable { input.setText("") })
            (clear.getChildAt(0) as FrameLayout).setBackground(
                Brand.pressable(
                    context, Brand.oval(
                        Brand.alpha(Brand.MUTED, 0.18f)
                    ), 12f
                )
            )
            clear.getChildAt(0).setLayoutParams(
                FrameLayout.LayoutParams(
                    Brand.dp(context, 22f),
                    Brand.dp(context, 22f),
                    Gravity.CENTER
                )
            )
            ((clear.getChildAt(0) as FrameLayout).getChildAt(0) as ImageView).setLayoutParams(
                FrameLayout.LayoutParams(
                    Brand.dp(context, 13f), Brand.dp(context, 13f), Gravity.CENTER
                )
            )
            clear.setVisibility(GONE)
            addView(
                clear,
                LayoutParams(
                    Brand.dp(context, Brand.TOUCH.toFloat()),
                    Brand.dp(context, Brand.TOUCH.toFloat())
                )
            )
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {
                }

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    clear.setVisibility(if (s.length > 0) VISIBLE else GONE)
                    if (change != null) change.accept(s.toString())
                }
            })
        }
    }
}
