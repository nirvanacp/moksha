package computer.nirvana.moksha.browser

import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Window-owned chrome. Never cover the applet's rows or expose the URL of a private document. */
class BrowserControls(context: Context) : LinearLayout(context) {
    val content = FrameLayout(context)
    private val bar = LinearLayout(context)
    private val message = TextView(context)
    private val action = Button(context)
    private var generation = 0L

    init {
        orientation = VERTICAL
        bar.gravity = Gravity.CENTER_VERTICAL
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
        bar.addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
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
    }

    fun hide() {
        generation++
        action.setOnClickListener(null)
        bar.visibility = GONE
    }
}
