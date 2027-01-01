package computer.nirvana.moksha.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import kotlin.math.abs

/**
 * Holds the applet's own surface. It covers the browser, or slides down and leaves a header at the
 * bottom of the window. The surface keeps its size, so the applet never lays out again for this.
 */
internal class AppletSheet(context: Context, private val foreground: View, @ColorInt private val background: Int) :
    FrameLayout(context) {
    /** The person dragged or tapped the header. The host decides what covering means. */
    var returned: (() -> Unit)? = null
    var showControls: (() -> Unit)? = null
    var moved: (() -> Unit)? = null
    var resized: (() -> Unit)? = null

    /** Slid away behind its header, or on the way there. */
    var open = false
        private set
    /** 0 covers the browser and 1 leaves only the header. */
    var position = 0f
        private set
    // A covered Compose hierarchy can still expose virtual editors to accessibility services.
    // Hide the host when parked. Keep the applet's own flags, layout and attachment intact.
    private val applet = FrameLayout(context)
    private val header = LinearLayout(context)
    private val handle = View(context)
    private val row = LinearLayout(context)
    private var panel: SourcePanel? = null
    val hasPanel get() = panel != null
    private var shortPanel = false
    private var summaryDepth = 0
    private val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    // Empty space in the applet controls must not close the page or touch the screen behind them.
    private val content = FrameLayout(context).apply {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val icon = ImageView(context)
    private val title = TextView(context)
    private val detail = TextView(context)
    private val corner = context.dp(20f)
    /** A shadow does not show on black, so the sheet also draws its edge. */
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1f)
    }
    private var animator: ValueAnimator? = null
    private var inset = 0
    private var clearance = 0
    /** The keyboard needs the room more than the header does. */
    var tucked = false
        set(value) {
            if (field == value) return
            field = value
            place(position)
        }

    /** How much of the window the parked sheet keeps, including the navigation bar. */
    var peek = 0
        private set
    /** A discussion can grow over the page without laying the whole article out again. */
    val pageBottom: Int get() {
        val reserve = if (panel == null) peek
            else minOf(peek, inset + (summaryDepth.takeIf { it > 0 } ?: (measuredHeight / 3)))
        if (panel != null && accessibility.isTouchExplorationEnabled) return reserve
        return (reserve - corner.toInt()).coerceAtLeast(0)
    }
    /** Nothing of what is behind the sheet can be seen. */
    val covers get() = visibility == View.VISIBLE && position == 0f && !open
    private val travel get() = (height - peek).coerceAtLeast(0)

    init {
        isClickable = true
        isFocusableInTouchMode = true
        // The sheet only parks focus. The default highlight would tint the whole applet grey.
        defaultFocusHighlightEnabled = false
        applet.addView(foreground, -1, -1)
        addView(applet, -1, -1)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = radius()
                // Extend past the bottom edge so that only the top corners are round.
                outline.setRoundRect(0, 0, view.width, view.height + corner.toInt(), radius)
            }
        }
        build()
    }

    fun unmount() {
        reset()
        source(null)
        applet.removeView(foreground)
    }

    /** Restore before the previous keyboard focus is requested, including with reduced motion. */
    fun revealApplet() {
        applet.visibility = VISIBLE
        applet.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        applet.descendantFocusability = FOCUS_BEFORE_DESCENDANTS
    }

    /**
     * The surface paints every pixel itself, as an opaque background of its own promises, so painting
     * under it would only cost the graphics chip a second full window for each frame. A clip or an
     * old-style animation leaves part of the window bare without making the surface less opaque.
     */
    private var filled = false
    private val watch = ViewTreeObserver.OnPreDrawListener {
        val fills = covers && foreground.visibility == VISIBLE && foreground.isOpaque && foreground.matrix.isIdentity &&
            foreground.clipBounds == null && !foreground.clipToOutline && foreground.animation == null &&
            foreground.left == 0 && foreground.top == 0 && foreground.width == width && foreground.height == height
        if (fills != filled) {
            filled = fills
            invalidate()
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(watch)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(watch)
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!filled) canvas.drawColor(background)
        super.dispatchDraw(canvas)
    }

    private fun radius() = corner * (position * 6f).coerceAtMost(1f)

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        if (position == 0f) return
        val inset = rim.strokeWidth / 2f
        val radius = radius()
        canvas.drawRoundRect(inset, inset, width - inset, height + corner, radius, radius, rim)
    }

    private fun build() {
        header.orientation = LinearLayout.VERTICAL
        header.visibility = View.INVISIBLE
        header.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        header.addView(handle, LinearLayout.LayoutParams(context.dp(36), context.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = context.dp(8)
        })
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = context.dp(36)
        val edge = context.dp(16)
        row.setPaddingRelative(edge, context.dp(8), edge, context.dp(12))
        icon.setImageDrawable(context.applicationInfo.loadIcon(context.packageManager))
        row.addView(icon, LinearLayout.LayoutParams(context.dp(36), context.dp(36)))
        val words = LinearLayout(context)
        words.orientation = LinearLayout.VERTICAL
        title.textSize = 15f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.maxLines = 2
        detail.textSize = 13f
        detail.maxLines = 1
        for (text in listOf(title, detail)) {
            text.ellipsize = TextUtils.TruncateAt.END
            text.includeFontPadding = false
        }
        words.addView(title, LinearLayout.LayoutParams(-1, -2))
        words.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
        header.addView(row, LinearLayout.LayoutParams(-1, -2))
        content.visibility = GONE
        header.addView(content, LinearLayout.LayoutParams(-1, -2))
        addView(header, LayoutParams(-1, -2, Gravity.TOP))
        describe("", "", Look(background, null))
    }

    /** Never take a view away from its owner. A stale or reused view leaves the ordinary row. */
    fun source(next: SourcePanel?) {
        if (next == null && panel == null) return
        grabbed = null
        content.removeAllViews()
        panel = next?.takeIf { it.view.parent == null && !it.view.isAttachedToWindow }
        shortPanel = false
        summaryDepth = 0
        val view = panel?.view
        handle.layoutParams = (handle.layoutParams as LinearLayout.LayoutParams).apply {
            topMargin = context.dp(if (view == null) 8 else 14)
            bottomMargin = context.dp(if (view == null) 0 else 14)
        }
        if (view != null) content.addView(view, FrameLayout.LayoutParams(-1, -2))
        content.visibility = if (view == null) GONE else VISIBLE
        row.visibility = if (view == null) VISIBLE else GONE
        measurePeek(width)
    }

    fun back(): Boolean = open && !tucked && position == 1f && panel?.back?.invoke() == true

    /** Keep the source title and a full touch target when the reader scrolls past the byline. */
    fun compact(short: Boolean): Boolean {
        panel?.let {
            if (shortPanel != short) {
                shortPanel = short
                it.compact(short)
            }
            // Its layout callback tells the browser when the new size is actually available.
            return false
        }
        if (short == (detail.visibility == View.GONE)) return false
        detail.visibility = if (short) View.GONE else View.VISIBLE
        icon.visibility = detail.visibility
        title.maxLines = if (short) 1 else 2
        measurePeek(width)
        if (position > 0f) place(position)
        return true
    }

    fun describe(name: String, note: String, look: Look) {
        compact(false)
        title.text = name.ifBlank { context.applicationInfo.loadLabel(context.packageManager) }
        detail.text = note.ifBlank { context.getString(R.string.moksha_tap) }
        title.setTextColor(look.ink)
        detail.setTextColor(look.muted)
        header.background = ColorDrawable(look.paper)
        rim.color = look.line
        handle.background = GradientDrawable().apply { cornerRadius = context.dp(2f); setColor(look.line) }
        measurePeek(width)
    }

    /** Known before the next layout, so that the page and the sheet agree on the first frame. */
    private fun measurePeek(width: Int) {
        if (width <= 0) return
        val room = measuredHeight
        val maximum = minOf(room * 4 / 5, (room - clearance).coerceAtLeast(0))
        val bound = if (panel == null) MeasureSpec.UNSPECIFIED
            else MeasureSpec.makeMeasureSpec(maximum, MeasureSpec.AT_MOST)
        header.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), bound)
        peek = header.measuredHeight
        // A late title or action can wrap after attachment. Only an open overlay may cover the page.
        if (panel?.isExpanded?.invoke() == false && content.measuredHeight > 0) {
            summaryDepth = (peek - inset).coerceAtLeast(0)
        }
    }

    fun inset(bottom: Int, above: Int) {
        if (inset == bottom && clearance == above) return
        clearance = above
        inset = bottom
        header.setPadding(0, 0, 0, bottom)
        measurePeek(width)
        if (panel != null) requestLayout()
        if (position > 0f) place(position)
    }

    private fun place(value: Float) {
        val covered = covers
        position = value
        applet.visibility = if (open && value == 1f) INVISIBLE else VISIBLE
        translationY = if (tucked && open) height.toFloat() else travel * value
        header.importantForAccessibility = if (panel != null && open && !tucked && value == 1f)
            IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        header.alpha = (value * 2.5f).coerceAtMost(1f)
        header.visibility = if (value > 0f) View.VISIBLE else View.INVISIBLE
        clipToOutline = value > 0f
        elevation = if (value > 0f) context.dp(12f) else 0f
        invalidateOutline()
        invalidate()
        // Moving the sheet alone does not make the parent draw again.
        if (covers != covered) (parent as? View)?.invalidate()
        moved?.invoke()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val before = peek
        val reserved = summaryDepth
        if (changed && panel != null) summaryDepth = 0
        measurePeek(right - left)
        super.onLayout(changed, left, top, right, bottom)
        if (position > 0f) place(position)
        if (panel != null && (changed || before != peek || reserved != summaryDepth)) resized?.invoke()
    }

    /** The host decided where the sheet goes, so a finger still on it has no more say. */
    private fun release() {
        grabbed = null
        speed?.recycle()
        speed = null
        dragging = false
        pressed = false
    }

    fun move(show: Boolean, done: () -> Unit = {}) {
        release()
        if (!show && panel != null) {
            header.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            content.cancelPendingInputEvents()
        }
        open = show
        (parent as? View)?.invalidate()
        if (show) {
            applet.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            applet.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        } else revealApplet()
        // While parked, only the visible source controls can be reached inside the sheet.
        importantForAccessibility = if (show) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        animator?.cancel()
        animator = null
        moved?.invoke()
        val target = if (show) 1f else 0f
        // Reduced motion and a window that is not drawing both skip straight to the end.
        if (position == target || !ValueAnimator.areAnimatorsEnabled() || !isShown || height == 0) {
            place(target)
            return done()
        }
        animator = ValueAnimator.ofFloat(position, target).apply {
            duration = (380 * abs(target - position)).toLong().coerceAtLeast(160)
            interpolator = settle
            addUpdateListener { place(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(animation: Animator) { stopped = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                    if (!stopped) {
                        place(target)
                        done()
                    }
                }
            })
            start()
        }
    }

    /** The browser below is gone. There is nothing to slide away from. */
    fun reset() {
        animator?.cancel()
        animator = null
        release()
        open = false
        visibility = View.VISIBLE
        revealApplet()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        (parent as? View)?.invalidate()
        place(0f)
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var grabbed: SourcePanel? = null
    private var gripX = 0f
    private var dragging = false
    private var pressed = false
    private var from = 0f
    private var start = 0f
    private var speed: VelocityTracker? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!open && position == 0f) return false
        if (panel == null || !open || position < 1f || tucked || pressed) return true
        // The handle owns a gesture that begins above the controls, even if it crosses them.
        return event.actionMasked == MotionEvent.ACTION_DOWN && (event.y < content.top || event.y >= content.bottom)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!open && position == 0f && !pressed) return super.onTouchEvent(event)
        panel?.let { return grip(event, it) }
        // The view follows the finger, so measure against the window.
        val y = event.rawY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!open) return true
                pressed = true
                from = y
                speed = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> if (pressed) {
                if (!dragging && abs(y - from) > slop) {
                    animator?.cancel()
                    dragging = true
                    from = y
                    start = position
                }
                if (dragging && travel > 0) place((start + (y - from) / travel).coerceIn(0f, 1f))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pressed) {
                speed?.addMovement(event)
                speed?.computeCurrentVelocity(1000)
                val velocity = speed?.yVelocity ?: 0f
                val dragged = dragging
                release()
                val up = event.actionMasked == MotionEvent.ACTION_UP
                when {
                    !dragged -> if (up) performClick()
                    up && velocity < context.dp(400f) && (velocity < -context.dp(500f) || position < 0.8f) -> returned?.invoke()
                    else -> move(true)
                }
                return true
            }
        }
        if (pressed) {
            // Offset to window coordinates before measuring speed.
            val copy = MotionEvent.obtain(event)
            copy.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            speed?.addMovement(copy)
            copy.recycle()
        }
        return true
    }

    /** An imprecise tap near a source action must never dismiss the article. */
    private fun grip(event: MotionEvent, source: SourcePanel): Boolean {
        if (!open || tucked || position != 1f || event.pointerCount != 1) {
            grabbed = null
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                grabbed = source.takeIf { event.y >= 0 && event.y < content.top }
                gripX = event.rawX
                from = event.rawY
            }
            MotionEvent.ACTION_CANCEL -> grabbed = null
            MotionEvent.ACTION_UP -> if (grabbed === source) {
                grabbed = null
                val dy = event.rawY - from
                val dx = abs(event.rawX - gripX)
                if (dx > slop && dx > abs(dy)) return true
                val threshold = maxOf(slop, context.dp(24))
                showControls?.invoke()
                if (dy >= threshold) {
                    if (!back()) compact(true)
                } else {
                    compact(false)
                    if (dy <= -threshold && panel === source) source.expand?.invoke()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (open && panel == null) returned?.invoke()
        return true
    }
}
