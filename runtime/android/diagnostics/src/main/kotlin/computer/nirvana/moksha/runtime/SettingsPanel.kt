package computer.nirvana.moksha.runtime

import android.app.Activity
import androidx.core.view.WindowCompat
import android.app.Dialog
import android.content.Intent
import java.io.IOException
import kotlin.concurrent.thread
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import computer.nirvana.moksha.browser.engine.MokshaEngine
import computer.nirvana.moksha.runtime.DebugControls.Choice

/** The native presentation is optional. The preference store owns all effective values. */
internal fun showPreferences(activity: Activity, debug: Boolean, actions: List<Choice>,
                             extra: List<Choice>, offer: () -> Unit) {
    val config = activity.resources.configuration
    val dark = activity.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val colors = if (dark) MenuColors.DARK else MenuColors.SOLARIZED
    val dialog = Dialog(activity, if (dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    val context = dialog.context
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val body = column().apply { setPadding(dp(16), dp(8), dp(16), dp(32)) }
    fun label(title: String, size: Float, color: Int, heading: Boolean = false) = TextView(context).apply {
        text = title
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.1f)
        if (heading) {
            setTypeface(typeface, Typeface.BOLD)
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }
    fun button(title: String, click: () -> Unit) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        text = title
        isAllCaps = false
        minHeight = dp(48)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
        setTextColor(colors.accent)
        setOnClickListener { click() }
    }
    val heading = label("Moksha Settings", 22f, colors.ink, true)
    body.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(button(if (activity.window.decorView.layoutDirection == View.LAYOUT_DIRECTION_RTL) "→" else "←") { dialog.dismiss() }.apply {
            contentDescription = "Back"
            textSize = 24f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
        }, dp(48), WRAP_CONTENT)
        addView(heading)
    })
    fun section(title: String): LinearLayout {
        body.addView(label(title, 14f, colors.accent, true).apply {
            setPadding(dp(12), dp(24), dp(12), dp(8))
        })
        return column().apply {
            background = GradientDrawable().apply {
                setColor(colors.card)
                cornerRadius = dp(18).toFloat()
            }
            clipToOutline = true
            setPadding(0, dp(6), 0, dp(6))
            body.addView(this)
        }
    }
    fun LinearLayout.note(message: String) = addView(label(message, 14f, colors.muted).apply {
        setPadding(dp(16), dp(4), dp(16), dp(12))
    })
    val browser = section("Browser engine")
    val active = MokshaSettings.running(activity)
    val chosen = MokshaSettings.chosenEngine(activity)
    val default = MokshaSettings.defaultEngine(activity)
    val supply = MokshaEngine.state(activity)
    val ready = supply == MokshaEngine.State.READY
    val moksha = runCatching { MokshaEngine.trusted(activity.assets) }.getOrNull()?.label ?: "Moksha"
    fun select(engine: BrowserEngine?) {
        val next = (engine ?: default).takeIf { it != BrowserEngine.GECKO || ready } ?: BrowserEngine.WEBVIEW
        fun applyChoice() {
            dialog.dismiss()
            MokshaSettings.select(activity, engine)
        }
        if (next == active) return applyChoice()
        val recording = if (DebugRuns.current(activity.packageName) != null) " Recording will stop." else ""
        showActions(activity, "Switch to ${next.title}?",
            "The applet will reopen. Save unfinished work first. Each browser keeps its own sign-in.$recording",
            listOf(Choice("Switch and reopen") { applyChoice() }))
    }
    val group = RadioGroup(context).apply { setPadding(dp(12), 0, dp(12), 0) }
    browser.addView(group)
    for (engine in BrowserEngine.entries) {
        val name = engine.title + (if (engine == BrowserEngine.GECKO && ready) " · From $moksha" else "") +
            if (engine == default) " · Applet default" else ""
        group.addView(RadioButton(context).apply {
            id = View.generateViewId()
            text = name
            textSize = 16f
            minHeight = dp(56)
            setTextColor(colors.ink)
            buttonTintList = ColorStateList.valueOf(colors.accent)
            setPaddingRelative(dp(8), dp(8), dp(8), dp(8))
            isChecked = engine == active
            isEnabled = engine != BrowserEngine.GECKO || ready
            if (!isEnabled) alpha = 0.5f
            setOnClickListener {
                // A cancelled confirmation must leave the running browser selected.
                group.check(group.getChildAt(active.ordinal).id)
                // The choice can differ while GeckoView is unavailable, or since Moksha was installed.
                if (engine != active || engine != chosen) select(engine)
            }
        }, MATCH_PARENT, WRAP_CONTENT)
    }
    val missing = when (supply) {
        MokshaEngine.State.READY -> null
        MokshaEngine.State.UNNAMED -> "This build of the applet cannot use GeckoView from Moksha."
        MokshaEngine.State.MISSING -> "GeckoView needs $moksha. Install it, then reopen this applet."
        MokshaEngine.State.UNTRUSTED -> "The installed $moksha has an unexpected signature. GeckoView is blocked."
        MokshaEngine.State.OUTDATED -> "GeckoView needs a newer $moksha."
        MokshaEngine.State.FAILED -> "GeckoView from $moksha did not start on this device."
    }
    val waiting = chosen == BrowserEngine.GECKO && active == BrowserEngine.WEBVIEW
    if (ready && waiting) browser.note("GeckoView is ready. Select it to reopen the applet with it.")
    if (missing != null) browser.note(missing + if (waiting)
        " For now the applet uses Android System WebView." else "")
    // Only releases are published. A developer builds Moksha (Dev).
    if (moksha == "Moksha" && (supply == MokshaEngine.State.MISSING || supply == MokshaEngine.State.OUTDATED)) {
        val link = "https://github.com/nirvanacp/moksha/releases"
        browser.addView(button(if (supply == MokshaEngine.State.MISSING) "Get $moksha" else "Update $moksha") {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                .onFailure { showActions(activity, moksha, link, emptyList()) }
        })
    }
    if (ready) browser.note("GeckoView has separate sign-ins and limited support for files, popups, protected media, autoplay, muting and outside links.")
    if (MokshaSettings.engineOverride(activity)) browser.addView(button("Use applet default") { select(null) })

    fun addActions(group: LinearLayout, choices: List<Choice>) {
        for (choice in choices) {
            fun choose() {
                dialog.dismiss()
                choice.perform()
            }
            group.addView(button(choice.title) { choose() })
            ViewCompat.addAccessibilityAction(heading, choice.title) { _, _ -> choose(); true }
        }
    }
    if (debug || actions.isNotEmpty()) {
        val diagnostics = section("Diagnostics")
        if (debug) {
            fun tint(on: Int, off: Int) = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off))
            val toggle = Switch(context).apply {
                thumbTintList = tint(colors.accent, colors.muted)
                trackTintList = tint((colors.accent and 0xffffff) or 0x66000000, (colors.muted and 0xffffff) or 0x44000000)
                text = "Debug mode"
                textSize = 16f
                setTextColor(colors.ink)
                minHeight = dp(56)
                setPadding(dp(16), 0, dp(16), 0)
                isChecked = MokshaSettings.debugMode(activity)
            }
            diagnostics.addView(toggle)
            diagnostics.note("Ask to record on launch. Each recording requires your permission and stops after 30 minutes.")
            val reset = button("Use applet default") {}
            reset.setOnClickListener {
                MokshaSettings.setDebugMode(activity, null)
                toggle.isChecked = MokshaSettings.debugMode(activity)
                reset.visibility = View.GONE
            }
            reset.visibility = if (MokshaSettings.debugOverride(activity)) View.VISIBLE else View.GONE
            diagnostics.addView(reset)
            toggle.setOnClickListener {
                MokshaSettings.setDebugMode(activity, toggle.isChecked)
                reset.visibility = View.VISIBLE
                if (toggle.isChecked && DebugRuns.current(activity.packageName) == null) {
                    dialog.dismiss()
                    offer()
                }
            }
        }
        addActions(diagnostics, actions)
    }
    if (extra.isNotEmpty()) addActions(section("Applet"), extra)

    // Discover local notices only when Settings opens, never during applet launch.
    val assets = activity.assets
    thread(name = "moksha-licenses") {
        val files = try {
            licenseFiles(assets.list("licenses") ?: emptyArray())
        } catch (_: IOException) {
            emptyList()
        }
        if (files.isNotEmpty()) activity.runOnUiThread {
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            val licenses = section("Licenses")
            var reading = false
            for (file in files) {
                val title = file.dropLast(4).replace('_', ' ')
                licenses.addView(button(title) {
                    if (reading) return@button
                    reading = true
                    thread(name = "moksha-notice") {
                        val notice = readNotice { assets.open("licenses/$file") }
                        activity.runOnUiThread {
                            reading = false
                            if (dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                                showActions(activity, title, notice ?: "Couldn’t read this license.", emptyList())
                            }
                        }
                    }
                })
            }
        }
    }
    val scroll = ScrollView(context).apply {
        setBackgroundColor(colors.paper)
        addView(body, FrameLayout.LayoutParams(if (config.screenWidthDp > 640) dp(600) else MATCH_PARENT,
            WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }
    dialog.setContentView(scroll)
    dialog.window?.let { window ->
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = colors.paper
            window.navigationBarColor = colors.paper
        }
    }
    dialog.show()
}
