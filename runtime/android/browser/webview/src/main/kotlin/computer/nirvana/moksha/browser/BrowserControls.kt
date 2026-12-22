package computer.nirvana.moksha.browser

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Window-owned chrome. Never cover the applet's rows or expose the URL of a private document. */
class BrowserControls(context: Context) : LinearLayout(context) {
    companion object {
        /** Only the host owns this view. Its measured width includes translated text and font scaling. */
        val diagnosticTag = Any()
    }

    val content = FrameLayout(context)
    private val bar = LinearLayout(context)
    private val message = TextView(context)
    private val action = Button(context)
    private var generation = 0L

    init {
        orientation = VERTICAL
        bar.orientation = VERTICAL
        bar.gravity = Gravity.START
        bar.visibility = GONE
        val colors = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        try {
            colors.getDrawable(0)?.let { bar.background = it }
        } finally {
            colors.recycle()
        }
        val inset = (12 * resources.displayMetrics.density).toInt()
        bar.setPaddingRelative(inset, 0, inset, 0)
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        action.minimumHeight = (48 * resources.displayMetrics.density).toInt()
        message.gravity = Gravity.CENTER_VERTICAL
        bar.addView(message, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        bar.addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private var diagnostic: View? = null
    private val updateBar = Runnable { positionBar() }
    private val changed = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (bar.visibility == VISIBLE) {
            removeCallbacks(updateBar)
            post(updateBar)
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
        diagnostic = null
        removeCallbacks(updateBar)
        removeOnLayoutChangeListener(changed)
        super.onDetachedFromWindow()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        positionBar(insets)
        return super.onApplyWindowInsets(insets)
    }

    @Suppress("DEPRECATION")
    private fun positionBar(insets: WindowInsets? = rootWindowInsets) {
        if (bar.visibility != VISIBLE) return
        val location = IntArray(2)
        getLocationInWindow(location)
        val top = ((insets?.systemWindowInsetTop ?: 0) - location[1]).coerceAtLeast(0)
        val end = diagnostic?.takeIf { it.visibility == VISIBLE }
        val space = (12 * resources.displayMetrics.density).toInt()
        if (bar.paddingTop != top) bar.setPaddingRelative(space, top, space, 0)
        // Keep the return and retry targets on their own row below the recording control.
        // TextView requests layout even for an unchanged minimum. A redundant
        // assignment here can keep the website toolbar laying out every frame.
        val height = if (end == null) 0 else end.height + space
        val width = end?.width ?: 0
        if (message.minimumHeight != height) message.minimumHeight = height
        if (message.paddingEnd != width) message.setPaddingRelative(0, 0, width, 0)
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
        bar.visibility = VISIBLE
        positionBar()
    }

    fun hide() {
        generation++
        action.setOnClickListener(null)
        bar.visibility = GONE
    }
}
