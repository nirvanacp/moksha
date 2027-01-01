package computer.nirvana.moksha.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

/** Outside links with a source panel put the controls above the article. Other visits float them. */
@SuppressLint("ViewConstructor")
internal class WebsiteChrome(context: Context) : FrameLayout(context) {
    enum class Mode { HIDDEN, OPENING, FAILED, FILE, PAGE, READER }
    interface Actions {
        val hasPanel: Boolean
        val canRead: Boolean
        val enteredReader: Boolean
        val readerSize: Int
        val fileDescription: String?
        val fileHost: String?
        fun read(size: Int)
        fun original()
        fun close()
        fun reload()
        val desktop: Boolean?
        fun switchLayout()
        fun share()
        fun copy()
        fun browser()
        fun file()
    }

    /** Keeps its text for assistive technology while drawing only the icon. */
    private class Round(context: Context) : Button(context) {
        var glyph: Glyph? = null
            set(value) {
                field = value
                invalidate()
            }

        init {
            isAllCaps = false
            stateListAnimator = null
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
        }

        override fun onDraw(canvas: Canvas) {
            glyph?.setBounds(0, 0, width, height)
            glyph?.draw(canvas)
        }
    }

    private val size = context.dp(48)
    private val gap = context.dp(12)
    val requiredHeight get() = size + gap
    private val line = View(context)
    private val row = LinearLayout(context)
    private val close = Round(context)
    private val pill = LinearLayout(context)
    private val place = TextView(context)
    private val more = Round(context)
    private val reload = Round(context)
    private val smaller = sizeButton(R.string.moksha_smaller, "A−", -2)
    private val larger = sizeButton(R.string.moksha_larger, "A+", 2)
    private val pageVisible get() = mode == Mode.PAGE || mode == Mode.READER
    private var menu: PopupWindow? = null
    private var look = Look(0xffffffff.toInt(), null)
    private var actions: Actions? = null
    private var away = false
    private var pinned = false
    val toolbarHeight get() = if (pinned) size else 0

    var mode = Mode.HIDDEN
        private set

    /** Space above the bottom sheet for any other buttons that float in this window. */
    var clearance = 0
        private set

    init {
        line.pivotX = 0f
        line.visibility = GONE

        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        row.setPaddingRelative(gap, 0, gap, 0)
        clipChildren = false
        row.addView(close, LinearLayout.LayoutParams(size, size))
        pill.gravity = Gravity.CENTER_VERTICAL
        place.gravity = Gravity.CENTER
        place.textSize = 15f
        place.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        place.setSingleLine()
        place.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        // Balance the menu button so that the text stays centred.
        place.setPaddingRelative(context.dp(16), 0, context.dp(4), 0)
        pill.addView(place, LinearLayout.LayoutParams(0, -1, 1f))
        pill.addView(more, LinearLayout.LayoutParams(size, size))
        row.addView(pill, LinearLayout.LayoutParams(0, size, 1f).apply { marginStart = gap; marginEnd = gap })
        row.addView(reload, LinearLayout.LayoutParams(size, size))
        row.addView(smaller, LinearLayout.LayoutParams(size, size))
        row.addView(larger, LinearLayout.LayoutParams(size, size).apply { marginStart = gap / 2 })
        row.visibility = GONE
        addView(row, LayoutParams(-1, size, Gravity.BOTTOM))
        // Keep progress at the same edge through loading, presentation and the closing fade.
        addView(line, LayoutParams(-1, context.dp(3), Gravity.TOP))

        close.setOnClickListener { actions?.close() }
        reload.setText(R.string.moksha_reload)
        reload.setOnClickListener { if (mode == Mode.FILE) actions?.file() else actions?.reload() }
        more.setText(R.string.moksha_options)
        more.setOnClickListener { open() }
        val circle = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
        }
        for (view in listOf(close, pill, reload)) {
            view.outlineProvider = circle
            view.elevation = context.dp(4f)
        }
    }

    private fun sizeButton(label: Int, symbol: String, step: Int) = Button(context).apply {
        text = symbol
        contentDescription = context.getString(label)
        textSize = if (step < 0) 14f else 18f
        stateListAnimator = null
        setPadding(0, 0, 0, 0)
        setOnClickListener { actions?.let { it.read((it.readerSize + step).coerceIn(16, 30)) } }
    }

    /** Move the same accessible menu button to the end of the toolbar, outside the address. */
    private fun pin(value: Boolean) {
        if (value == pinned) return
        menu?.dismiss()
        pinned = value
        away = false
        row.animate().cancel()
        row.translationY = 0f
        row.alpha = 1f
        val inset = if (pinned) context.dp(4) else gap
        row.setPaddingRelative(inset, 0, inset, 0)
        (more.parent as LinearLayout).removeView(more)
        (if (pinned) row else pill).addView(more, LinearLayout.LayoutParams(size, size))
        (pill.layoutParams as LinearLayout.LayoutParams).marginStart = if (pinned) 0 else gap
        (larger.layoutParams as LinearLayout.LayoutParams).marginStart = if (pinned) 0 else gap / 2
        place.setPaddingRelative(if (pinned) context.dp(4) else context.dp(16), 0, context.dp(4), 0)
        for (view in listOf(close, pill, reload)) view.elevation = if (pinned) 0f else context.dp(4f)
    }

    fun show(next: Mode, host: String, style: Look, target: Actions?) {
        val before = mode
        if (before != next) menu?.dismiss()
        mode = next
        look = style
        actions = target
        pin(target?.hasPanel == true && (pageVisible || next == Mode.FILE))
        if (next == Mode.HIDDEN) {
            menu?.dismiss()
            row.animate().cancel()
            row.visibility = GONE
            return
        }
        val radius = size / 2f
        row.background = if (pinned) LayerDrawable(arrayOf(ColorDrawable(look.line), ColorDrawable(look.paper)))
            .apply { setLayerInset(1, 0, 0, 0, context.dp(1)) } else null
        fun buttonFace() = if (pinned) look.ripple(radius)
            else LayerDrawable(arrayOf(look.surface(context, radius), look.ripple(radius)))
        close.background = buttonFace()
        reload.background = buttonFace()
        pill.background = if (pinned) null else buttonFace()
        for (button in listOf(smaller, larger)) {
            button.visibility = if (next == Mode.READER) VISIBLE else GONE
            if (next != Mode.READER) continue
            button.background = buttonFace()
            button.setTextColor(look.ink)
            val current = target?.readerSize ?: 0
            button.isEnabled = if (button === smaller) current > 16 else current < 30
            button.alpha = if (button.isEnabled) 1f else 0.45f
        }
        more.background = look.ripple(radius)
        val icon = context.dp(22)
        close.glyph = Glyph(Glyph.Shape.CLOSE, icon, look.ink)
        reload.glyph = Glyph(if (next == Mode.FILE) Glyph.Shape.BROWSER else Glyph.Shape.RELOAD, icon, look.ink)
        reload.setText(if (next == Mode.FILE) R.string.moksha_download else R.string.moksha_reload)
        more.glyph = Glyph(Glyph.Shape.MORE, icon, look.ink)
        place.setTextColor(look.ink)
        place.ellipsize = if (pageVisible) TextUtils.TruncateAt.START else TextUtils.TruncateAt.END
        val text = when (next) {
            Mode.OPENING -> context.getString(R.string.moksha_opening, host)
            Mode.FAILED -> context.getString(R.string.moksha_failed, host)
            Mode.FILE -> target?.fileDescription?.let { context.getString(R.string.moksha_pdf, it) }
                ?: context.getString(R.string.moksha_file)
            else -> host
        }
        if (place.text.toString() != text) place.text = text
        close.setText(when (next) {
            Mode.PAGE -> R.string.moksha_cover
            Mode.READER -> if (target?.enteredReader == true) R.string.moksha_cover else R.string.moksha_original
            else -> android.R.string.cancel
        })
        more.visibility = if (next == Mode.OPENING) GONE else VISIBLE
        reload.visibility = if (next == Mode.OPENING || next == Mode.READER) GONE else VISIBLE
        (pill.layoutParams as LinearLayout.LayoutParams).marginEnd = if (pinned || next == Mode.OPENING) 0 else gap
        if (before == next && away) return
        row.visibility = VISIBLE
        if (before == Mode.HIDDEN && !pageVisible) {
            row.alpha = 0f
            row.translationY = context.dp(16f)
            row.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(settle).start()
        } else if (before != next) {
            row.animate().cancel()
            row.translationY = 0f
            row.alpha = 1f
        }
        away = false
    }

    /** The sheet passes under the controls, so they arrive with its last part. */
    fun follow(position: Float) {
        if ((!pageVisible && !pinned) || away) return
        if (pinned) {
            // The link frame absorbs touches in the exposed strip until the slide finishes.
            row.visibility = if (position == 1f) VISIBLE else INVISIBLE
            return
        }
        row.alpha = ((position - 0.6f) / 0.4f).coerceIn(0f, 1f)
    }

    /** Give the page its full height while the person reads on. */
    fun tuck(hide: Boolean) {
        if (pinned || !pageVisible || away == hide) return
        away = hide
        row.animate().translationY(if (hide) context.dp(28f) else 0f).alpha(if (hide) 0f else 1f)
            .setDuration(200).setInterpolator(settle)
            .withStartAction { if (!hide) row.visibility = VISIBLE }
            .withEndAction { if (hide && away) row.visibility = INVISIBLE }.start()
    }

    fun edges(top: Int, bottom: Int) {
        clearance = bottom + gap + if (pinned) 0 else size + gap
        val upper = line.layoutParams as LayoutParams
        if (upper.topMargin != top) {
            upper.topMargin = top
            line.layoutParams = upper
        }
        val layout = row.layoutParams as LayoutParams
        val gravity = if (pinned) Gravity.TOP else Gravity.BOTTOM
        val above = if (pinned) top else 0
        val below = if (pinned) 0 else bottom + gap
        if (layout.gravity != gravity || layout.topMargin != above || layout.bottomMargin != below) {
            layout.gravity = gravity
            layout.topMargin = above
            layout.bottomMargin = below
            row.layoutParams = layout
        }
    }

    private var source: (() -> Int?)? = null
    private var last = 0
    private var still = 0
    private val poll = object : Runnable {
        override fun run() {
            val value = source?.invoke()
            // A load that stopped moving may never end. The line goes, and returns with the next news.
            still = if (value == last) still + 1 else 0
            if (value == null || still > 15_000 / 120) return progress(null)
            last = value
            val target = (value / 100f).coerceIn(0.08f, 1f)
            if (target > line.scaleX) line.animate().scaleX(target).setDuration(180).start()
            postDelayed(this, 120)
        }
    }

    /** The source returns null once nothing is loading. */
    fun progress(next: (() -> Int?)?) {
        val running = source != null
        source = next
        still = 0
        if (next != null) {
            line.setBackgroundColor(look.accent)
            if (running) return
            line.animate().cancel()
            line.scaleX = 0f
            line.alpha = 1f
            line.visibility = VISIBLE
            removeCallbacks(poll)
            poll.run()
        } else if (running) {
            removeCallbacks(poll)
            line.animate().scaleX(1f).alpha(0f).setDuration(220).withEndAction {
                if (source == null) line.visibility = GONE
            }.start()
        }
    }

    fun tint(style: Look) { look = style }

    private fun open() {
        val list = LinearLayout(context)
        list.orientation = LinearLayout.VERTICAL
        list.background = look.surface(context, context.dp(18f))
        list.setPadding(0, context.dp(6), 0, context.dp(6))
        list.clipToOutline = true
        val popup = PopupWindow(list, context.dp(224), -2, true)
        popup.elevation = context.dp(8f)
        popup.setBackgroundDrawable(look.surface(context, context.dp(18f)))
        fun item(label: Int, shape: Glyph.Shape, chosen: () -> Unit) {
            val view = TextView(context)
            view.setText(label)
            view.textSize = 16f
            view.setTextColor(look.ink)
            view.gravity = Gravity.CENTER_VERTICAL
            view.minHeight = size
            view.setPaddingRelative(context.dp(18), 0, context.dp(18), 0)
            view.compoundDrawablePadding = context.dp(16)
            view.setCompoundDrawablesRelativeWithIntrinsicBounds(Glyph(shape, context.dp(22), look.ink), null, null, null)
            view.background = look.ripple(0f)
            view.setOnClickListener { popup.dismiss(); chosen() }
            list.addView(view, LinearLayout.LayoutParams(-1, -2))
        }
        if (mode == Mode.PAGE) actions?.desktop?.let { desktop ->
            item(if (desktop) R.string.moksha_mobile else R.string.moksha_desktop, Glyph.Shape.BROWSER) {
                actions?.switchLayout()
            }
        }
        if (mode == Mode.PAGE && actions?.canRead == true) {
            item(R.string.moksha_reader, Glyph.Shape.READER) { actions?.read(20) }
        } else if (mode == Mode.READER) {
            item(R.string.moksha_original, Glyph.Shape.BROWSER) { actions?.original() }
        } else if (mode == Mode.FILE) {
            val detail = TextView(context)
            detail.text = listOfNotNull(actions?.fileHost, actions?.fileDescription).joinToString("\n")
            detail.setTextColor(look.ink)
            detail.textSize = 14f
            detail.maxLines = 4
            detail.ellipsize = TextUtils.TruncateAt.END
            detail.setPaddingRelative(context.dp(18), gap, context.dp(18), gap)
            list.addView(detail, LinearLayout.LayoutParams(-1, -2))
        }
        item(R.string.moksha_share, Glyph.Shape.SHARE) { actions?.share() }
        item(R.string.moksha_browser, Glyph.Shape.BROWSER) { actions?.browser() }
        item(R.string.moksha_copy, Glyph.Shape.COPY) { actions?.copy() }
        list.measure(MeasureSpec.makeMeasureSpec(context.dp(224), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
        popup.setOnDismissListener { if (menu === popup) menu = null }
        menu = popup
        if (pinned) popup.showAsDropDown(more, 0, context.dp(4), Gravity.END)
        else popup.showAsDropDown(pill, pill.width - context.dp(224), -(size + list.measuredHeight + context.dp(8)))
    }

    override fun onDetachedFromWindow() {
        menu?.dismiss()
        removeCallbacks(poll)
        source = null
        line.visibility = GONE
        super.onDetachedFromWindow()
    }
}
