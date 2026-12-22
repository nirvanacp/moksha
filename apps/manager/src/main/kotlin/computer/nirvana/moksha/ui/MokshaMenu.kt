package computer.nirvana.moksha.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import org.json.JSONObject
import kotlin.math.max

/**
 * The Moksha menu over an applet (S18, S18b): a dark header naming the applet and the page it
 * is on, then Home, Reload, View website (or, while a website is revealed, Open in browser and
 * Copy link), Service connections when the applet declares any, and Applet info.
 */
object MokshaMenu {
    /** `entry` is the applet's launcher entry, or null; `url` the page shown or behind the applet. */
    @JvmStatic
    fun show(
        ui: Ui,
        name: String?,
        entry: JSONObject?,
        url: String?,
        websiteRevealed: Boolean,
        listener: Listener
    ) {
        val t = ui.tokens
        val dialog = BottomSheetDialog(Brand.themed(ui.activity))
        val column = ui.column()
        column.setBackgroundColor(t.surface)

        val header = LinearLayout(ui.activity)
        header.setGravity(Gravity.CENTER_VERTICAL)
        header.setBackgroundColor(t.chrome)
        header.setPadding(t.dp(20f), t.dp(20f), t.dp(20f), t.dp(18f))
        header.addView(
            t.appletTile(
                name,
                if (entry == null) null else Ui.str(entry, "accent"),
                if (entry == null) null else Ui.str(entry, "icon"),
                44,
                false,
                false
            ), LinearLayout.LayoutParams(t.dp(44f), t.dp(44f))
        )
        val text = ui.column()
        val version: String? = if (entry == null) null else Ui.str(entry, "version")
        val title = t.text(
            name + (if (version != null) "  " + version else ""),
            Tokens.Type.TITLE_MEDIUM,
            t.onChrome
        )
        ViewCompat.setAccessibilityHeading(title, true)
        text.addView(title)
        val host = if (url == null) null else Uri.parse(url).getHost()
        if (host != null) {
            val line = LinearLayout(ui.activity)
            line.setGravity(Gravity.CENTER_VERTICAL)
            line.addView(
                t.icon(R.drawable.ic_lock, t.onChromeVariant),
                LinearLayout.LayoutParams(t.dp(14f), t.dp(14f))
            )
            val site = t.text(host, Tokens.Type.BODY_MEDIUM, t.onChromeVariant)
            site.setSingleLine(true)
            site.setEllipsize(TextUtils.TruncateAt.MIDDLE)
            val layout = LinearLayout.LayoutParams(0, -2, 1f)
            layout.setMarginStart(t.dp(6f))
            line.addView(site, layout)
            text.addView(line)
        }
        val textLayout = LinearLayout.LayoutParams(0, -2, 1f)
        textLayout.setMarginStart(t.dp(14f))
        header.addView(text, textLayout)
        header.addView(t.text("MOKSHA", Tokens.Type.SECTION, t.onChromeVariant))
        column.addView(header)

        column.addView(
            row(
                ui,
                dialog,
                listener,
                R.drawable.ic_home,
                "Open Moksha",
                null,
                Action.HOME
            )
        )
        column.addView(
            row(
                ui,
                dialog,
                listener,
                R.drawable.ic_reload,
                "Reload " + name,
                null,
                Action.RELOAD
            )
        )
        column.addView(row(ui, dialog, listener, R.drawable.ns_bug, "Debug controls", null, Action.DEBUG))
        if (websiteRevealed) {
            column.addView(
                row(
                    ui,
                    dialog,
                    listener,
                    R.drawable.ic_open_in_browser,
                    "Open in browser",
                    null,
                    Action.OPEN_IN_BROWSER
                )
            )
            column.addView(
                row(
                    ui,
                    dialog,
                    listener,
                    R.drawable.ic_link,
                    "Copy link",
                    null,
                    Action.COPY_LINK
                )
            )
        } else {
            column.addView(
                row(
                    ui,
                    dialog,
                    listener,
                    R.drawable.ic_website,
                    "View website",
                    if (host == null) null else "Show " + host + " itself",
                    Action.VIEW_WEBSITE
                )
            )
        }
        val divider = t.divider()
        val dividerLayout = LinearLayout.LayoutParams(-1, max(1, t.dp(1f)))
        dividerLayout.setMargins(t.dp(20f), t.dp(4f), t.dp(20f), t.dp(4f))
        column.addView(divider, dividerLayout)
        if (entry != null && entry.has("services")) {
            column.addView(
                row(
                    ui,
                    dialog,
                    listener,
                    R.drawable.ic_services,
                    "Service connections",
                    null,
                    Action.SERVICES
                )
            )
        }
        column.addView(
            row(
                ui,
                dialog,
                listener,
                R.drawable.ic_info,
                "Applet info",
                "Version, sites, data and removal",
                Action.INFO
            )
        )
        column.addView(
            row(
                ui,
                dialog,
                listener,
                R.drawable.ns_bug,
                "Report a problem",
                "Draft an issue for this applet's repository",
                Action.REPORT
            )
        )
        val bottom = View(ui.activity)
        column.addView(bottom, LinearLayout.LayoutParams(1, t.dp(12f)))

        val scroll = ScrollView(ui.activity)
        scroll.addView(column)
        dialog.setContentView(scroll)
        dialog.getBehavior().setSkipCollapsed(true)
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED)
        dialog.show()
    }

    private fun row(
        ui: Ui,
        dialog: BottomSheetDialog,
        listener: Listener,
        icon: Int,
        label: String?,
        detail: String?,
        action: Action?
    ): View {
        val t = ui.tokens
        return t.row(icon, label, detail, null, false, t.onSurface, Runnable {
            dialog.dismiss()
            listener.onMenuAction(action)
        })
    }

    /** The floating Moksha button: a light surface behind the wheel for contrast over applets in a 48 dp target. */
    @JvmStatic
    fun button(t: Tokens, click: Runnable): View {
        val mark = ImageView(t.context())
        mark.setImageResource(R.drawable.ic_moksha_mark)
        mark.setImageTintList(ColorStateList.valueOf(Brand.ACCENT))
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER)
        val inset = t.dp(7f)
        mark.setPadding(inset, inset, inset, inset)
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        val circle = GradientDrawable()
        circle.setShape(GradientDrawable.OVAL)
        circle.setColor(Brand.PAGE)
        circle.setStroke(max(1, t.dp(1.5f)), Brand.alpha(Brand.ACCENT, 0.14f))
        val target = FrameLayout(t.context())
        target.addView(mark, FrameLayout.LayoutParams(t.dp(36f), t.dp(36f), Gravity.CENTER))
        mark.setBackground(circle)
        target.setContentDescription("Moksha menu")
        target.setClickable(true)
        target.setFocusable(true)
        target.setBackground(t.pressable(Color.TRANSPARENT, 24f, 24f))
        target.setOnClickListener(View.OnClickListener { v: View? -> click.run() })
        target.setElevation(t.dp(4f).toFloat())
        return target
    }

    /** The button's look while a website is revealed (light on the dark bar) or over the applet. */
    @JvmStatic
    fun tint(button: View, t: Tokens, revealed: Boolean) {
        val mark = (button as FrameLayout).getChildAt(0) as ImageView
        val circle = mark.getBackground() as GradientDrawable
        circle.setColor(if (revealed) Color.TRANSPARENT else Brand.PAGE)
        mark.setImageTintList(ColorStateList.valueOf(if (revealed) t.onChrome else Brand.ACCENT))
    }

    enum class Action {
        HOME, RELOAD, DEBUG, VIEW_WEBSITE, OPEN_IN_BROWSER, COPY_LINK, SERVICES, INFO, REPORT
    }

    interface Listener {
        fun onMenuAction(action: Action?)
    }
}
