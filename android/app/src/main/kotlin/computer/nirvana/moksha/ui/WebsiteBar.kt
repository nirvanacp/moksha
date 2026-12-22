package computer.nirvana.moksha.ui

import android.content.Context
import android.content.res.ColorStateList
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import computer.nirvana.moksha.R

/**
 * The dark bar over a revealed website (S19, S22): the page title with a lock and its host, and
 * Done, which returns to the applet. Below it a banner says why the website is showing. The end
 * padding leaves room for the Moksha button floating above it.
 */
class WebsiteBar(context: Context, private var tokens: Tokens, private val done: Runnable) :
    LinearLayout(context) {
    private var title: String? = ""
    private var url: String? = null
    private var applet: String = ""
    private var chosen = false
    private var update = false

    fun setTitle(value: String?) {
        title = if (value == null) "" else value
        render()
    }

    /** Shows the host of the page's current URL, or nothing when it has none. */
    fun setUrl(value: String?) {
        url = value
        render()
    }

    /**
     * `chosen` is true when the user picked View website, false when the applet showed a page
     * it has no screen for; `update` offers the applet's update in that banner.
    */
    fun setReason(appletName: String?, chosen: Boolean, update: Boolean) {
        applet = if (appletName == null) "" else appletName
        this.chosen = chosen
        this.update = update
        render()
    }

    fun restyle(tokens: Tokens) {
        this.tokens = tokens
        render()
    }

    private var onUpdate: Runnable? = null

    init {
        setOrientation(VERTICAL)
        render()
    }

    fun setOnUpdate(action: Runnable?) {
        onUpdate = action
    }

    private fun render() {
        val t = tokens
        removeAllViews()
        val bar = LinearLayout(getContext())
        bar.setGravity(Gravity.CENTER_VERTICAL)
        bar.setBackgroundColor(t.chrome)
        bar.setMinimumHeight(t.dp(64f))
        bar.setPadding(t.dp(16f), t.dp(8f), t.dp(MENU_ROOM_DP.toFloat()), t.dp(8f))
        val text = LinearLayout(getContext())
        text.setOrientation(VERTICAL)
        val name = t.text(title, Tokens.Type.TITLE_MEDIUM, t.onChrome)
        name.setSingleLine(true)
        name.setEllipsize(TextUtils.TruncateAt.END)
        text.addView(name)
        val host = if (url == null) null else Uri.parse(url).getHost()
        if (host != null && !host.isEmpty()) {
            val line = LinearLayout(getContext())
            line.setGravity(Gravity.CENTER_VERTICAL)
            line.addView(
                t.icon(R.drawable.ic_lock, t.onChromeVariant),
                LayoutParams(t.dp(12f), t.dp(12f))
            )
            val site = t.text(host, Tokens.Type.LABEL_MEDIUM, t.onChromeVariant)
            site.setSingleLine(true)
            site.setEllipsize(TextUtils.TruncateAt.MIDDLE)
            val layout = LayoutParams(0, -2, 1f)
            layout.setMarginStart(t.dp(4f))
            line.addView(site, layout)
            text.addView(line)
        }
        bar.addView(text, LayoutParams(0, -2, 1f))
        val button = MaterialButton(getContext())
        button.setText("Done")
        button.setAllCaps(false)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        button.setBackgroundTintList(ColorStateList.valueOf(t.onChrome))
        button.setTextColor(t.chrome)
        button.setCornerRadius(t.dp(20f))
        button.setInsetTop(t.dp(4f))
        button.setInsetBottom(t.dp(4f))
        button.setMinHeight(t.dp(48f))
        button.setMinimumHeight(t.dp(48f))
        button.setContentDescription("Done, back to " + (if (applet.isEmpty()) "the applet" else applet))
        button.setOnClickListener(OnClickListener { v: View? -> done.run() })
        val layout = LayoutParams(-2, -2)
        layout.setMarginStart(t.dp(8f))
        bar.addView(button, layout)
        addView(bar)

        if (applet.isEmpty()) return
        val banner = LinearLayout(getContext())
        banner.setGravity(Gravity.CENTER_VERTICAL)
        banner.setPadding(t.dp(16f), t.dp(8f), t.dp(8f), t.dp(8f))
        // Sign-in pages and other website pages are ordinary steps, so only an available update,
        // which may add the missing screen, gets the warning.
        val offer = !chosen && update && onUpdate != null
        val background = if (offer) t.warningContainer else t.secondaryContainer
        val foreground = if (offer) t.onWarningContainer else t.onSecondaryContainer
        banner.setBackgroundColor(background)
        banner.addView(
            t.icon(if (offer) R.drawable.ic_warning else R.drawable.ic_info, foreground),
            LayoutParams(t.dp(18f), t.dp(18f))
        )
        val message = t.text(
            if (chosen)
                "The real website. Done takes you back to " + applet + "."
            else
                if (offer)
                    applet + " doesn't have a screen for this page yet, so here's the website."
                else
                    "This page opens on the website. Done takes you back to " + applet + ".",
            Tokens.Type.BODY_SMALL,
            foreground
        )
        val messageLayout = LayoutParams(0, -2, 1f)
        messageLayout.setMarginStart(t.dp(10f))
        banner.addView(message, messageLayout)
        if (offer) {
            val action = t.linkButton("Update")
            action.setTextColor(foreground)
            action.setOnClickListener(OnClickListener { v: View? -> onUpdate?.run() })
            banner.addView(action)
        } else {
            val spacer = View(getContext())
            banner.addView(spacer, LayoutParams(t.dp(8f), t.dp(32f)))
        }
        addView(banner)
    }

    companion object {
        /** Width kept free at the end for the floating Moksha button (48 dp target, 6 dp margin, 6 dp gap). */
        private const val MENU_ROOM_DP = 60
    }
}
