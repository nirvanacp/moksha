package computer.nirvana.moksha.ui

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import computer.nirvana.moksha.SiteData
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.function.Consumer
import java.util.function.LongConsumer
import kotlin.math.max

/**
 * What the shell's screens share, Moksha and the in-applet pages alike: the tokens, the
 * page stack, the user's actions the shell forwards to the host, and the host's latest list of
 * installed applets.
 */
class Ui(@JvmField val activity: Activity, @JvmField var tokens: Tokens, private val shellActions: Actions?) {
    // The WebView upgrade notice runs before a shell exists and only needs layout helpers.
    val actions: Actions get() = checkNotNull(shellActions) { "No shell for the upgrade notice" }

    /** User decisions the shell turns into host events or local work. */
    interface Actions {
        fun openApplet(appletId: String?)

        /** The Moksha theme changed in Settings: rebuild every native view in its colors. */
        fun themeChanged()

        /** The user pressed the applet's icon: its website engine may start before the window opens. */
        fun warmEngine(appletId: String?)
        fun addFromRepository(input: String?)
        fun pickFile()

        /** Opens the system folder picker for a folder with a built applet. */
        fun pickFolder()

        /** `version` null is the newest compatible stable version. */
        fun chooseCandidate(appletId: String?, version: String?)
        fun cancelFlow()

        /** `replace` is "keep" or "erase" for a replacement, null otherwise. */
        fun reviewDecision(reviewId: String?, accept: Boolean, replace: String?)
        fun checkUpdates(appletId: String?, manual: Boolean)
        fun removeApplet(appletId: String?)
        fun clearData(appletId: String?)
        fun keepVersion(appletId: String?)

        /** A Moksha menu action the host handles: home (open Moksha), reload or viewWebsite. */
        fun menu(action: String?)

        /** "Go to Home" on a notice: an applet window opens the Moksha list. */
        fun goHome()
        fun openExternal(url: String?)
        fun connections(): Connections.Store

        /** The shared cookies and site storage of the websites applets use. */
        fun sites(): SiteData

        /** The applet's own profile when it keeps a separate sign-in, otherwise `sites()`. */
        fun sitesFor(appletId: String?): SiteData

        /** Whether this phone's WebView can keep a separate sign-in per applet. */
        fun separateSignInAvailable(): Boolean
        fun separateSignIn(appletId: String?): Boolean

        /** Offers to move the applet to GeckoView, where a separate sign-in works on every phone. */
        fun offerSeparateSignIn(appletId: String?)
        fun setSeparateSignIn(appletId: String?, on: Boolean)

        /** Gives a newly installed applet its own sign-in before it first opens. */
        fun startSeparateSignIn(appletId: String?)

        /** Websites' cookies and storage were removed, so Moksha forgets the page values it kept. */
        fun websiteDataRemoved()

        /** The engine the applet's websites run in: "webview" (the default) or "gecko". */
        fun engine(appletId: String?): String

        /** Moves the applet's websites to the engine; an open applet reopens on it. */
        fun setEngine(appletId: String?, engine: String?)

        /** Whether the applet's Recents card hides its screen. */
        fun hiddenInRecents(appletId: String?): Boolean
        fun setHiddenInRecents(appletId: String?, on: Boolean)

        /** Whether the applet's debug log is on. Turning it on or off reloads an open applet. */
        fun debugLog(appletId: String?): Boolean
        fun setDebugLog(appletId: String?, on: Boolean)

        /** Whether the applet has a debug log to share or delete. */
        fun debugLogExists(appletId: String?): Boolean

        /** Copies the debug log to one file and opens the share sheet with it. */
        fun shareDebugLog(appletId: String?)

        /** Copies the debug log to one file and saves it to the phone's Downloads folder. */
        fun saveDebugLog(appletId: String?)
        fun deleteDebugLog(appletId: String?)

        /** Whether the user turned the applet's notifications on. */
        fun notificationsOn(appletId: String?): Boolean

        /** Turning them on may ask Android first; `result` gets whether they are on afterwards. */
        fun setNotificationsOn(appletId: String?, on: Boolean, result: Consumer<Boolean?>?)

        /** Asks the launcher to add the applet to the home screen. */
        fun addToHomeScreen(appletId: String?)

        /** Every URL the open applet's pages have visited, for signing out of cookies on deeper paths. */
        fun visitedUrls(): List<String>

        /** Total bytes Moksha stores for applets on this phone, computed off the UI thread. */
        fun storageSize(result: LongConsumer?)

        /** Whether the applet is bundled with an app drawer entry of its own. */
        fun inAppDrawer(appletId: String?): Boolean

        /** Whether the launcher shows a pinned home-screen shortcut of the applet. */
        fun pinnedToHome(appletId: String?): Boolean

        /** Opens the applet's service connections: addresses and tokens for its outside services. */
        fun openConnections(appletId: String?)

        /** Opens `url` in the applet, as a link the user picked for it. */
        fun openSite(appletId: String?, url: String?)
    }

    @JvmField val pages: Pages

    /** The host's launcher entries and when every applet was last checked for updates. */
    @JvmField var applets: JSONArray = JSONArray()
    @JvmField var updatesCheckedAt: Long = 0

    init {
        pages = Pages(activity)
    }

    fun root(): View {
        return pages.root
    }

    fun entry(appletId: String?): JSONObject? {
        for (i in 0..<applets.length()) {
            val entry = applets.optJSONObject(i)
            if (entry != null && entry.optString("appletId") == appletId) return entry
        }
        return null
    }

    fun entries(): MutableList<JSONObject> {
        val result: MutableList<JSONObject> = ArrayList<JSONObject>()
        for (i in 0..<applets.length()) if (applets.optJSONObject(i) != null) result.add(
            applets.optJSONObject(
                i
            )
        )
        return result
    }

    // -----------------------------------------------------------------------------------------
    // Layout
    /** A full page: a header, scrolling content, and an optional footer of actions over a divider. */
    fun page(header: View?, content: View?, footer: View?): View {
        val page = LinearLayout(activity)
        page.setOrientation(LinearLayout.VERTICAL)
        page.setBackgroundColor(tokens.surface)
        page.setClickable(true)
        if (header != null) page.addView(header, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(activity)
        scroll.setFillViewport(true)
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (footer != null) {
            page.addView(tokens.divider())
            page.addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        return page
    }

    fun column(): LinearLayout {
        val column = LinearLayout(activity)
        column.setOrientation(LinearLayout.VERTICAL)
        return column
    }

    /** Footer buttons, stacked full width with 12 dp between them. Null entries are skipped. */
    fun footer(vararg views: View?): LinearLayout {
        val footer = column()
        footer.setPadding(tokens.dp(20f), tokens.dp(16f), tokens.dp(20f), tokens.dp(16f))
        var first = true
        for (view in views) {
            if (view == null) continue
            val layout = LinearLayout.LayoutParams(-1, -2)
            if (!first) layout.topMargin = tokens.dp(12f)
            footer.addView(view, layout)
            first = false
        }
        return footer
    }

    /** A paragraph with page margins. */
    fun paragraph(value: String?, type: Tokens.Type, color: Int): TextView {
        val text = tokens.text(value, type, color)
        text.setPadding(tokens.dp(20f), tokens.dp(8f), tokens.dp(20f), tokens.dp(8f))
        return text
    }

    /** A centered column for the notice screens: icon, cause chip, headline, body. */
    fun notice(icon: View?, cause: String?, headline: String?, body: String?): LinearLayout {
        val column = column()
        column.setPadding(tokens.dp(24f), tokens.dp(28f), tokens.dp(24f), tokens.dp(16f))
        if (icon != null) column.addView(
            icon,
            LinearLayout.LayoutParams(tokens.dp(68f), tokens.dp(68f))
        )
        if (cause != null) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.topMargin = tokens.dp(16f)
            column.addView(tokens.chip(cause, Tokens.Chip.NEUTRAL), layout)
        }
        val title = tokens.heading(headline, Tokens.Type.HEADLINE)
        title.setPadding(0, tokens.dp(12f), 0, tokens.dp(10f))
        column.addView(title)
        if (body != null) column.addView(
            tokens.text(
                body,
                Tokens.Type.BODY_LARGE,
                tokens.onSurfaceVariant
            )
        )
        return column
    }

    companion object {
        // -----------------------------------------------------------------------------------------
        // Values
        /** A string field that is absent, null or empty reads as null. */
        @JvmStatic
        fun str(json: JSONObject?, key: String?): String? {
            if (json == null || json.isNull(key)) return null
            val value = json.optString(key)
            return if (value.isEmpty()) null else value
        }

        /** The entry offers an update, or its version was withdrawn or can't run on this version of Moksha. */
        @JvmStatic
        fun hasUpdate(entry: JSONObject): Boolean {
            val update = entry.optJSONObject("update")
            return update != null && (str(
                update,
                "version"
            ) != null || update.optBoolean("withdrawn") || str(update, "incompatible") != null)
        }

        /** "15 minutes", "hour", "2 hours" or "day", for "about every …". */
        fun minutes(minutes: Int): String {
            if (minutes >= 1440 && minutes % 1440 == 0) return if (minutes == 1440) "day" else (minutes / 1440).toString() + " days"
            if (minutes % 60 == 0) return if (minutes == 60) "hour" else (minutes / 60).toString() + " hours"
            return minutes.toString() + " minutes"
        }

        @JvmStatic
        fun strings(values: JSONArray?): MutableList<String> {
            val result = mutableListOf<String>()
            var i = 0
            while (values != null && i < values.length()) {
                result.add(values.optString(i))
                i++
            }
            return result
        }

        /** "a", "a and b", "a, b and c". */
        fun and(values: List<String?>): String {
            if (values.isEmpty()) return ""
            if (values.size == 1) return values.first().orEmpty()
            return java.lang.String.join(
                ", ",
                values.subList(0, values.size - 1)
            ) + " and " + values.get(values.size - 1)
        }

        /** The host part of an origin such as https://news.ycombinator.com. */
        @JvmStatic
        fun host(origin: String?): String {
            if (origin == null) return ""
            val value = origin.replaceFirst("^[a-z]+://".toRegex(), "")
            val slash = value.indexOf('/')
            return if (slash < 0) value else value.substring(0, slash)
        }

        fun hosts(origins: List<String?>): MutableList<String?> {
            val result: MutableList<String?> = ArrayList<String?>()
            for (origin in origins) result.add(host(origin))
            return result
        }

        /**
         * "GitHub owner/name, branch b" as "github.com/owner/name (branch b)", and "GitLab group/project"
         * as "gitlab.com/group/project"; other sources stay as they are.
        */
        fun sourceText(label: String?): String {
            val provider: String? = providerOf(label)
            if (provider == null) return if (label == null) "" else label
            val place = label.orEmpty().substring(provider.length + 1)
            val comma = place.indexOf(',')
            val host = if (provider == "GitLab") "gitlab.com/" else "github.com/"
            return host + (if (comma < 0) place else place.substring(
                0,
                comma
            ) + " (" + place.substring(comma + 1).trimStart() + ")")
        }

        /** "GitHub" or "GitLab" for a repository source label, or null for a file and every other source. */
        fun providerOf(label: String?): String? {
            if (label == null) return null
            if (label.startsWith("GitHub ")) return "GitHub"
            if (label.startsWith("GitLab ")) return "GitLab"
            return null
        }

        /**
         * The repository named by a source label: GitHub "owner/name"; GitLab the path before the
         * branch, which includes the applet's folder when it has one. Null for other sources.
        */
        fun repositoryOf(label: String?): String? {
            val provider: String? = providerOf(label)
            if (provider == null) return null
            var place = label.orEmpty().substring(provider.length + 1)
            val comma = place.indexOf(',')
            if (comma >= 0) place = place.substring(0, comma)
            place = place.trim { it <= ' ' }
            if (provider == "GitLab") return if (place.contains("/")) place else null
            val parts: Array<String> =
                place.split("/".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            return if (parts.size >= 2) parts[0].trim { it <= ' ' } + "/" + parts[1].trim { it <= ' ' } else null
        }

        /** What the add flow takes for a repository: "owner/name" for GitHub, "gitlab:group/project" for GitLab. */
        fun repositoryInput(sourceKind: String?, repository: String?): String? {
            if (repository == null) return null
            return if ("gitlab".equals(
                    sourceKind,
                    ignoreCase = true
                )
            ) "gitlab:" + repository else repository
        }

        /** The repository's web page: https://github.com/owner/name or https://gitlab.com/group/project. */
        fun repositoryUrl(sourceKind: String?, repository: String): String {
            return (if ("gitlab".equals(
                    sourceKind,
                    ignoreCase = true
                )
            ) "https://gitlab.com/" else "https://github.com/") + repository
        }

        fun shortHash(sha: String?): String? {
            if (sha == null || sha.length < 12) return sha
            return sha.substring(0, 4) + "…" + sha.substring(sha.length - 4)
        }

        fun date(millis: Long): String {
            return DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))
        }

        /** An ISO 8601 date from GitHub as a medium date, or null. */
        fun isoDate(iso: String?): String? {
            if (iso == null) return null
            try {
                val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                format.setTimeZone(TimeZone.getTimeZone("UTC"))
                val parsed = format.parse(if (iso.length >= 19) iso.substring(0, 19) else iso)
                return if (parsed == null) null else DateFormat.getDateInstance(DateFormat.MEDIUM)
                    .format(parsed)
            } catch (error: ParseException) {
                return null
            }
        }

        /** "just now", "10 min ago", "3 h ago", "2 days ago". */
        fun ago(millis: Long): String {
            val minutes = max(0, (System.currentTimeMillis() - millis) / 60000)
            if (minutes < 1) return "just now"
            if (minutes < 60) return minutes.toString() + " min ago"
            val hours = minutes / 60
            if (hours < 24) return hours.toString() + " h ago"
            val days = hours / 24
            return if (days == 1L) "1 day ago" else days.toString() + " days ago"
        }

        fun size(bytes: Long): String {
            if (bytes < 1024) return bytes.toString() + " B"
            if (bytes < 1024 * 1024) return Math.round(bytes / 1024.0).toString() + " KB"
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }

        /** Compares dotted versions with an optional prerelease suffix; a prerelease sorts before its release. */
        fun compareVersions(a: String, b: String): Int {
            val left: Array<String> = a.split("-".toRegex(), limit = 2).toTypedArray()
            val right: Array<String> = b.split("-".toRegex(), limit = 2).toTypedArray()
            val x: Array<String> =
                left[0].split("\\.".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            val y: Array<String> =
                right[0].split("\\.".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            for (i in 0..<max(x.size, y.size)) {
                val p = if (i < x.size) Companion.number(x[i]) else 0
                val q = if (i < y.size) Companion.number(y[i]) else 0
                if (p != q) return Integer.compare(p, q)
            }
            if (left.size == 1 && right.size == 1) return 0
            if (left.size == 1) return 1
            if (right.size == 1) return -1
            return left[1].compareTo(right[1])
        }

        private fun number(part: String): Int {
            try {
                return part.replace("[^0-9].*$".toRegex(), "").toInt()
            } catch (error: NumberFormatException) {
                return 0
            }
        }
    }
}
