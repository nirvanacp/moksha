package computer.nirvana.moksha.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import computer.nirvana.moksha.R
import org.json.JSONArray
import org.json.JSONObject
import java.util.function.Consumer
import java.util.function.Supplier

/**
 * Full-screen notices: an applet that stopped (S21), one that can't run on this version of Moksha (S23),
 * no connection (S26) and a WebView too old for Moksha (S27); and the import snackbar.
 */
class Notices(
    private val ui: Ui,
    /** "Use another version": asks the host for the applet's repository versions. */
    private val changeVersion: Consumer<JSONObject?>
) {
    // -----------------------------------------------------------------------------------------
    // S21
    fun stopped(entry: JSONObject?) {
        ui.pages.push(STOPPED, Supplier { stoppedPage(entry) }, null, false)
    }

    private fun stoppedPage(entry: JSONObject?): View {
        val t = ui.tokens
        val name = if (entry == null) "The applet" else entry.optString("name")
        val version: String? = if (entry == null) null else Ui.str(entry, "version")
        val header: View = t.chromeHeader(
            "Moksha",
            if (entry == null) null else name + (if (version != null) " " + version else ""),
            null
        )
        val content = ui.notice(
            t.circleIcon(R.drawable.ic_stop, t.errorContainer, t.onErrorContainer, 68),
            null,
            name + " stopped",
            "Its pages stopped responding, so Moksha closed them. Nothing you saved is lost. Reload opens " + name + " again where you were."
        )
        val reload = if (entry == null) null else t.button("Reload " + name)
        if (reload != null && entry != null) reload.setOnClickListener(View.OnClickListener { v: View? ->
            ui.pages.remove(STOPPED)
            ui.actions.openApplet(entry.optString("appletId"))
        })
        val home = t.outlinedButton("Go to Home")
        home.setOnClickListener(View.OnClickListener { v: View? ->
            ui.pages.remove(STOPPED)
            ui.actions.goHome()
        })
        return ui.page(header, content, ui.footer(reload, home))
    }

    // -----------------------------------------------------------------------------------------
    // S23 and S23b
    fun cantRun(entry: JSONObject?, details: String?) {
        if (entry == null) return
        val id = entry.optString("appletId")
        ui.pages.push(CANT_RUN + id, Supplier { cantRunPage(id, entry, details) }, null, true)
    }

    private fun cantRunPage(id: String?, fallback: JSONObject?, details: String?): View? {
        val t = ui.tokens
        val entry = ui.entry(id) ?: fallback ?: return null
        if ("incompatible" != entry.optString("status")) return null
        val name = entry.optString("name")
        val direction = entry.optString("direction")
        val newer = "newer" == direction
        val mixed = "mixed" == direction
        val dev = "dev" == entry.optString("sourceKind")
        val fromRepository = "github" == entry.optString("sourceKind")
                || "gitlab" == entry.optString("sourceKind")
        val body = if (newer)
            name + " needs a newer version of Moksha than the one on this phone. Update Moksha, then open " + name + " again."
        else
            if (mixed)
                name + " was built for a different version of Moksha. It needs both a newer version of Moksha and a rebuild of the applet."
            else
                name + " was built for an older version of Moksha. Its developer needs to publish a build for this one."
        val content = ui.notice(
            t.tile(name, 68, dev, true),
            if (newer) "Cause: Moksha" else "Cause: Applet",
            name + " can't run",
            body
        )

        val mismatches = entry.optJSONArray("mismatches")
        if (mismatches != null && mismatches.length() > 0) {
            content.addView(table(mismatches), t.margins(0, 20))
        } else if (details != null && !details.isEmpty()) {
            content.addView(
                t.text(details, Tokens.Type.BODY_MEDIUM, t.onSurfaceVariant),
                t.margins(0, 16)
            )
        }
        if (dev && !newer) {
            content.addView(
                t.text(
                    "Rebuild it on your computer and install it again:",
                    Tokens.Type.BODY_MEDIUM,
                    t.onSurface
                ), t.margins(0, 20)
            )
            content.addView(t.commandBox(REBUILD), t.margins(0, 8))
        }
        content.addView(
            t.banner(
                R.drawable.ic_storage,
                null,
                "Your " + name + " data is kept while it waits.",
                t.surfaceContainer,
                t.onSurfaceVariant,
                0
            ), t.margins(0, 20)
        )

        var check: MaterialButton? = null
        var other: MaterialButton? = null
        if (fromRepository) {
            check = t.button("Check for updates")
            check.setOnClickListener(View.OnClickListener { v: View? ->
                ui.actions.checkUpdates(
                    id,
                    true
                )
            })
            other = t.outlinedButton("Use another version")
            other.setOnClickListener(View.OnClickListener { v: View? -> changeVersion.accept(entry) })
        }
        val home = t.outlinedButton("Go to Home")
        home.setOnClickListener(View.OnClickListener { v: View? ->
            ui.pages.remove(CANT_RUN + id)
            ui.actions.goHome()
        })
        return ui.page(
            t.header("Can't run", false, Runnable { ui.pages.remove(CANT_RUN + id) }),
            content,
            ui.footer(check, other, if (fromRepository) null else home)
        )
    }

    /** Each mismatched version as "field  applet → Moksha", read aloud as "field: applet 5, Moksha 6". */
    private fun table(mismatches: JSONArray): View {
        val t = ui.tokens
        val table = ui.column()
        table.setBackground(t.rounded(t.surfaceContainer, 12f))
        table.setPadding(t.dp(16f), t.dp(10f), t.dp(16f), t.dp(10f))
        val header = LinearLayout(ui.activity)
        header.addView(
            t.text("What differs", Tokens.Type.LABEL_MEDIUM, t.onSurfaceVariant),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        header.addView(t.text("Applet → Moksha", Tokens.Type.LABEL_MEDIUM, t.onSurfaceVariant))
        header.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        table.addView(header)
        for (i in 0..<mismatches.length()) {
            val mismatch = mismatches.optJSONObject(i)
            if (mismatch == null) continue
            val field = mismatch.optString("field")
            val applet = mismatch.optString("applet")
            val host = mismatch.optString("host")
            val row = LinearLayout(ui.activity)
            row.setGravity(Gravity.CENTER_VERTICAL)
            row.setMinimumHeight(t.dp(32f))
            val name = t.text(field, Tokens.Type.BODY_MEDIUM, t.onSurface)
            name.setTypeface(Typeface.MONOSPACE)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(t.text(applet + " → " + host, Tokens.Type.BODY_MEDIUM, t.onSurface))
            row.setFocusable(true)
            row.setContentDescription(field + ": applet " + applet + ", Moksha " + host)
            table.addView(row)
        }
        return table
    }

    /** An imported applet that this version of Moksha can't run: a snackbar whose Details opens S23. */
    fun imported(entry: JSONObject?, details: String?) {
        if (entry == null) return
        val name = entry.optString("name")
        Snackbar.make(
            ui.activity.findViewById<View>(android.R.id.content) ?: return,
            name + " can't run on this version of Moksha",
            Snackbar.LENGTH_LONG
        )
            .setAction("Details", View.OnClickListener { v: View? -> cantRun(entry, details) })
            .show()
    }

    // -----------------------------------------------------------------------------------------
    // S26
    fun offline(appletId: String?) {
        val entry = ui.entry(appletId)
        val name = if (entry == null) "This applet" else entry.optString("name")
        ui.pages.push(OFFLINE, Supplier {
            val t = ui.tokens
            val content = ui.notice(
                t.circleIcon(
                    R.drawable.ic_wifi_off,
                    t.surfaceContainerHigh,
                    t.onSurfaceVariant,
                    68
                ),
                null,
                "You're offline",
                name + " runs on live websites and hasn't opened on this phone yet, so it needs a connection. Connect to Wi-Fi or mobile data and try again."
            )
            val retry = t.button("Retry")
            retry.setOnClickListener(View.OnClickListener { v: View? ->
                ui.pages.remove(OFFLINE)
                ui.actions.openApplet(appletId)
            })
            val home = t.outlinedButton("Go to Home")
            home.setOnClickListener(View.OnClickListener { v: View? -> ui.pages.remove(OFFLINE) })
            ui.page(t.chromeHeader("Moksha", null, null), content, ui.footer(retry, home))
        }, null, false)
    }

    companion object {
        const val STOPPED: String = "stopped"
        const val CANT_RUN: String = "cantRun:"
        const val OFFLINE: String = "offline"
        const val WEBVIEW: String = "webview"
        private const val REBUILD =
            "node node_modules/@moksha/cli/bin/moksha.mjs applet build <dir> && node node_modules/@moksha/cli/bin/moksha.mjs applet dev install <dir> --device <serial> --application computer.nirvana.moksha.dev"

        // -----------------------------------------------------------------------------------------
        // S27
        /** Shown instead of everything else when the system WebView can't run Moksha. */
        @JvmStatic
        fun webViewTooOld(ui: Ui, version: String?): View {
            val t = ui.tokens
            val content = ui.notice(
                t.circleIcon(R.drawable.ic_phone, t.warningContainer, t.onWarningContainer, 68),
                null,
                "Update Android System WebView",
                ("Moksha shows websites through Android System WebView. The version on this phone"
                        + (if (version != null) " (" + version + ")" else "") + " is too old to run applets safely. Update it from Google Play, then open Moksha again.")
            )
            val update = t.button("Open Google Play")
            update.setOnClickListener(View.OnClickListener { v: View? ->
                try {
                    ui.activity.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("market://details?id=com.google.android.webview")
                        )
                    )
                } catch (error: ActivityNotFoundException) {
                    // `unsupported` builds this page without shell actions, so open the link directly.
                    try {
                        ui.activity.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.webview")
                            )
                        )
                    } catch (ignored: ActivityNotFoundException) {
                        // No browser either: nothing can open the page.
                    }
                }
            })
            return ui.page(t.chromeHeader("Moksha", null, null), content, ui.footer(update))
        }
    }
}
