package computer.nirvana.moksha.settings.data

import computer.nirvana.moksha.ui.Ui
import org.json.JSONObject
import java.util.Locale

/**
 * User-facing strings that need logic: error-code translations (PRD section 2), channel text,
 * sizes and relative times. Sizes, times and lists reuse `ui/Ui`'s helpers.
 */
object Copy {
    const val ERASING: String = "Erasing data…"
    const val INCOMPATIBLE: String = "Incompatible with this version of Moksha"
    const val PREVIEW_FOOTER: String = "This preview uses sample data."
    const val COMING_LATER: String = "Not available yet"
    const val AFTER_SIGN_IN: String = "Requires Git sign-in, which isn't available yet"

    /** What an error code means, in the PRD section 2 user copy, or null for an unknown code. */
    fun error(code: String?): String? {
        if (code == null) return null
        when (code) {
            "NOT_FOUND" -> return "The website changed and the applet couldn't find what it needed"
            "DEADLINE" -> return "The website took too long to respond"
            "RETIRED", "SOURCE_REPLACED" -> return "The page changed before the action finished"
            "CONFLICT" -> return "This was changed somewhere else. Try again"
            "SERVICE_FAILURE" -> return "This feature is temporarily unavailable"
            "QUOTA_EXCEEDED" -> return "Too many requests at once. Try again in a moment"
            else -> return null
        }
    }

    /** SERVICE_FAILURE caused by a newer servelet schema. */
    fun serviceNeedsUpdate(): String {
        return "Update required to use this feature"
    }

    /** A translated error with its code: "The website changed … (NOT_FOUND)". */
    fun errorWithCode(code: String?): String? {
        val text = error(code)
        return if (text == null) code else text + " (" + code + ")"
    }

    /** "Version 1.2.0 · from github.com/owner/name" (or gitlab.com/…), from a launcher entry. */
    fun versionLine(entry: JSONObject): String {
        val version = Ui.str(entry, "version")
        val from: String
        when (entry.optString("sourceKind")) {
            "github" -> from = "from github.com/" + entry.optString(
                "repository",
                Ui.sourceText(Ui.str(entry, "source"))
            )

            "gitlab" -> from = "from gitlab.com/" + entry.optString(
                "repository",
                Ui.sourceText(Ui.str(entry, "source"))
            )

            "file" -> from = "from a file"
            "bundled" -> from = "bundled with Moksha"
            "dev" -> from = "development build"
            else -> from = if (Ui.str(entry, "source") == null) "" else "from " + Ui.sourceText(
                Ui.str(
                    entry,
                    "source"
                )
            )
        }
        if (version == null) return if (from.isEmpty()) from else from.get(0).uppercaseChar()
            .toString() + from.substring(1)
        return "Version " + version + (if (from.isEmpty()) "" else " · " + from)
    }

    /** The channel an installed applet is on, from its source kind: Dev build, File, Bundled or Releases. */
    fun channel(sourceKind: String?): String {
        if ("dev" == sourceKind) return "Dev build"
        if ("file" == sourceKind) return "File"
        if ("bundled" == sourceKind) return "Bundled"
        return "Releases"
    }

    fun size(bytes: Long): String? {
        return if (bytes < 0) "—" else Ui.size(bytes)
    }

    /** Megabytes as the mockups show them: "12.6 MB", "184 MB", and "7.3 GB" from a gigabyte up. */
    fun megabytes(bytes: Long): String {
        if (bytes < 0) return "—"
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1024) return String.format(Locale.US, "%.1f GB", mb / 1024.0)
        if (mb >= 100) return Math.round(mb).toString() + " MB"
        if (mb >= 1) return String.format(Locale.US, "%.1f MB", mb)
        return Ui.size(bytes)
    }

    /** "184 megabytes used", for a meter's spoken description. */
    fun spokenSize(bytes: Long): String {
        if (bytes < 0) return "Size unknown"
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1024) return String.format(Locale.US, "%.1f GB", mb / 1024.0)
        if (mb >= 1) return (if (mb >= 100) Math.round(mb).toString() else String.format(
            Locale.US,
            "%.1f",
            mb
        )) + " megabytes"
        return Math.round(bytes / 1024.0).toString() + " kilobytes"
    }

    fun ago(millis: Long): String? {
        return if (millis <= 0) null else Ui.ago(millis)
    }

    fun date(millis: Long): String? {
        return if (millis <= 0) null else Ui.date(millis)
    }

    fun and(values: List<String?>): String? {
        return Ui.and(values)
    }

    fun host(origin: String?): String {
        return Ui.host(origin)
    }

    fun shortHash(sha: String?): String? {
        return Ui.shortHash(sha)
    }

    /** "1 applet", "3 applets". */
    fun count(n: Int, one: String?, many: String?): String {
        return n.toString() + " " + (if (n == 1) one else many)
    }

    /** "Last checked 12 min ago", or "Not checked yet". */
    fun lastChecked(millis: Long): String {
        return if (millis <= 0) "Not checked yet" else "Last checked " + Ui.ago(millis)
    }
}
