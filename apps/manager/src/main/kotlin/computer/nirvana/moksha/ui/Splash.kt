package computer.nirvana.moksha.ui

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Covers the applet while it starts: its tile and name, and a progress bar once opening takes a while. */
class Splash(context: Context, private var tokens: Tokens) : FrameLayout(context) {
    private val monogram: FrameLayout
    private val name: TextView
    private val progress: LinearProgressIndicator
    private val showProgress: Runnable

    init {
        setBackgroundColor(tokens.surface)
        setClickable(true)
        val column = LinearLayout(context)
        column.setOrientation(LinearLayout.VERTICAL)
        column.setGravity(Gravity.CENTER_HORIZONTAL)
        column.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        monogram = FrameLayout(context)
        column.addView(monogram, LinearLayout.LayoutParams(tokens.dp(72f), tokens.dp(72f)))
        name = tokens.text("", Tokens.Type.TITLE_LARGE, tokens.onSurface)
        name.setGravity(Gravity.CENTER)
        name.setPadding(tokens.dp(24f), tokens.dp(16f), tokens.dp(24f), tokens.dp(24f))
        column.addView(name, LinearLayout.LayoutParams(-1, -2))
        progress = LinearProgressIndicator(context)
        progress.setIndicatorColor(tokens.primary)
        progress.setTrackColor(tokens.surfaceContainerHigh)
        progress.setIndeterminate(true)
        progress.setVisibility(INVISIBLE)
        column.addView(progress, LinearLayout.LayoutParams(tokens.dp(160f), -2))
        addView(column, LayoutParams(-1, -2, Gravity.CENTER))
        showProgress = Runnable { progress.setVisibility(VISIBLE) }
    }

    fun show(appletName: String?, accent: String?, iconPath: String?) {
        monogram.removeAllViews()
        monogram.addView(
            tokens.appletTile(appletName, accent, iconPath, 72, false, false),
            LayoutParams(-1, -1)
        )
        name.setText(appletName)
        setContentDescription("Opening " + appletName)
        removeCallbacks(showProgress)
        progress.setVisibility(INVISIBLE)
        setVisibility(VISIBLE)
        postDelayed(showProgress, PROGRESS_DELAY_MS)
    }

    /** Takes the colors of a new appearance; the next `show` uses them for the tile too. */
    fun restyle(tokens: Tokens) {
        this.tokens = tokens
        setBackgroundColor(tokens.surface)
        name.setTextColor(tokens.onSurface)
    }

    fun hide() {
        removeCallbacks(showProgress)
        progress.setVisibility(INVISIBLE)
        setVisibility(GONE)
    }

    companion object {
        /** Fast starts never show the progress bar. */
        private const val PROGRESS_DELAY_MS: Long = 1000
    }
}
