package computer.nirvana.moksha.browser

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Window-owned chrome. Notices take their own row above the applet. Website controls float over the
 * page and name only its host. The full address leaves through an explicit choice in their menu.
 */
class BrowserControls(context: Context) : FrameLayout(context) {
    companion object {
        /** Only the host owns this view. Its measured width includes translated text and font scaling. */
        val diagnosticTag = Any()
    }

    val content = FrameLayout(context)
    internal val chrome = WebsiteChrome(context)
    /** The window's edges or this view's place in it changed. */
    internal var edges: (() -> Unit)? = null
    private val column = LinearLayout(context)
    private val bar = LinearLayout(context)
    private val message = TextView(context)
    private val action = Button(context)
    private var generation = 0L
    private var noticed = false
    private var floating = false
    private var covered = false
    private var beneath = false

    init {
        column.orientation = LinearLayout.VERTICAL
        bar.orientation = LinearLayout.VERTICAL
        bar.gravity = Gravity.START
        bar.visibility = GONE
        val colors = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        try {
            colors.getDrawable(0)?.let { bar.background = it }
        } finally {
            colors.recycle()
        }
        val inset = context.dp(16)
        bar.setPaddingRelative(inset, 0, inset, 0)
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        message.gravity = Gravity.CENTER_VERTICAL
        message.textSize = 15f
        message.setPadding(0, inset / 2, 0, 0)
        action.isAllCaps = false
        action.minimumHeight = context.dp(48)
        action.stateListAnimator = null
        action.setPadding(0, 0, inset, 0)
        action.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        val ripple = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        try {
            action.background = ripple.getDrawable(0)
        } finally {
            ripple.recycle()
        }
        bar.addView(message, LinearLayout.LayoutParams(-1, -2))
        bar.addView(action, LinearLayout.LayoutParams(-2, -2))
        column.addView(bar, LinearLayout.LayoutParams(-1, -2))
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(column, LayoutParams(-1, -1))
        addView(chrome, LayoutParams(-1, -1))
    }

    private var diagnostic: View? = null
    private val update = Runnable {
        positionBar()
        edges?.invoke()
    }
    private val changed = OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        val moved = left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom
        if (moved || bar.visibility == VISIBLE) {
            removeCallbacks(update)
            post(update)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        diagnostic = rootView.findViewWithTag(diagnosticTag)
        diagnostic?.addOnLayoutChangeListener(changed)
        addOnLayoutChangeListener(changed)
        positionBar()
    }

    override fun onDetachedFromWindow() {
        diagnostic?.removeOnLayoutChangeListener(changed)
        diagnostic?.translationY = 0f
        diagnostic = null
        removeCallbacks(update)
        removeOnLayoutChangeListener(changed)
        super.onDetachedFromWindow()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        positionBar(insets)
        removeCallbacks(update)
        post(update)
        return super.onApplyWindowInsets(insets)
    }

    @Suppress("DEPRECATION")
    private fun positionBar(insets: WindowInsets? = rootWindowInsets) {
        if (bar.visibility != VISIBLE) return
        val location = IntArray(2)
        getLocationInWindow(location)
        val top = ((insets?.systemWindowInsetTop ?: 0) - location[1]).coerceAtLeast(0)
        val end = diagnostic?.takeIf { it.visibility == VISIBLE }
        val space = context.dp(16)
        if (bar.paddingTop != top) bar.setPaddingRelative(space, top, space, 0)
        // Keep the return and retry targets on their own row below the recording control.
        // TextView requests layout even for an unchanged minimum. A redundant
        // assignment here can keep the website toolbar laying out every frame.
        val height = if (end == null) 0 else end.height + space
        val width = end?.width ?: 0
        if (message.minimumHeight != height) message.minimumHeight = height
        if (message.paddingEnd != width) message.setPaddingRelative(0, 0, width, 0)
    }

    /**
     * A toolkit draws over this view, so it places the notice and the page controls above its own
     * views instead. The notice floats there, because it cannot push those views down.
     */
    fun release(): View {
        column.removeView(bar)
        removeView(chrome)
        floating = true
        // A press beside the button must not reach what the notice covers.
        bar.isClickable = true
        return FrameLayout(context).apply {
            addView(bar, LayoutParams(-1, -2, Gravity.TOP))
            addView(chrome, LayoutParams(-1, -1))
        }
    }

    private fun notice() {
        bar.visibility = if (!noticed) GONE else if (floating && (covered || beneath)) INVISIBLE else VISIBLE
        positionBar()
    }

    /** Another browser's page is in front of the applet, and a floating notice would lie over it. */
    fun behind(other: Boolean) {
        if (beneath == other) return
        beneath = other
        notice()
    }

    /** The recording control keeps its place in the applet, but a page's own header needs that corner. */
    internal fun lift(website: Boolean) {
        if (covered != website) {
            covered = website
            notice()
        }
        val button = diagnostic ?: return
        val target = if (!website) 0f else (rootView.height - chrome.clearance - button.height - button.top).toFloat()
        if (button.translationY != target) button.translationY = target
    }

    fun show(label: Int, button: Int, clicked: () -> Unit) {
        val version = ++generation
        message.setText(label)
        action.setText(button)
        action.setOnClickListener {
            if (version == generation) {
                hide()
                clicked()
            }
        }
        noticed = true
        notice()
    }

    fun hide() {
        generation++
        action.setOnClickListener(null)
        noticed = false
        notice()
    }
}
