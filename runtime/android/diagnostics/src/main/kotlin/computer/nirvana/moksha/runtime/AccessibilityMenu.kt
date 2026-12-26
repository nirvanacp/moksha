package computer.nirvana.moksha.runtime

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.Window
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import computer.nirvana.moksha.runtime.DebugControls.Choice

/** Shell Solarized and Dark tokens from settings/Brand.kt, independent of the applet's theme. */
private enum class MenuColors(val paper: Int, val card: Int, val ink: Int, val muted: Int, val accent: Int) {
    SOLARIZED(0xfffbf7ef.toInt(), 0xffffffff.toInt(), 0xff1e1419.toInt(), 0xff5e5157.toInt(), 0xff5e1a14.toInt()),
    DARK(0xff111113.toInt(), 0xff1a1a1d.toInt(), 0xfff4f4f5.toInt(), 0xffa1a1aa.toInt(), 0xffefa37f.toInt())
}

internal fun showActions(activity: Activity, title: String, message: String, choices: List<Choice>, shortcuts: Boolean = false) {
    val config = activity.applicationContext.resources.configuration
    val dark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val colors = if (dark) MenuColors.DARK else MenuColors.SOLARIZED
    val dialog = Dialog(activity, if (dark) android.R.style.Theme_Material_Dialog else android.R.style.Theme_Material_Light_Dialog)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(true)
    val context = dialog.context
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
    fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(22), dp(20), dp(8))
    }
    val heading = TextView(context).apply {
        text = title
        textSize = 22f
        setTextColor(colors.ink)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(4), 0, dp(4), dp(12))
        ViewCompat.setAccessibilityHeading(this, true)
    }
    body.addView(heading)
    if (message.isNotEmpty()) body.addView(TextView(context).apply {
        text = message
        textSize = 15f
        setTextColor(colors.muted)
        setLineSpacing(0f, 1.15f)
        setPadding(dp(4), 0, dp(4), dp(12))
    })
    for (choice in choices) {
        fun select() {
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return
            dialog.dismiss()
            choice.perform()
        }
        body.addView(Button(context).apply {
            text = choice.title
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textSize = 16f
            setTextColor(colors.ink)
            stateListAnimator = null
            background = RippleDrawable(ColorStateList.valueOf(if (dark) 0x24ffffff else 0x1f1e1419),
                surface(colors.card, 14), null)
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { select() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        if (shortcuts) ViewCompat.addAccessibilityAction(heading, choice.title) { _, _ -> select(); true }
    }
    body.addView(Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        setText(android.R.string.cancel)
        isAllCaps = false
        minHeight = dp(48)
        setTextColor(colors.accent)
        setOnClickListener { dialog.cancel() }
    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
        gravity = Gravity.END
        topMargin = dp(8)
    })
    dialog.setContentView(ScrollView(context).apply { addView(body) })
    dialog.window?.apply {
        setBackgroundDrawable(surface(colors.paper, 24))
        setLayout(dp(minOf(420, config.screenWidthDp - 40)), WRAP_CONTENT)
    }
    dialog.show()
}
