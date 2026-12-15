package hacklet.nirvana.computer.settings.data;

import hacklet.nirvana.computer.ui.Ui;
import java.util.List;
import java.util.Locale;

/**
 * User-facing strings that need logic: error-code translations (PRD section 2), channel text,
 * sizes and relative times. Sizes, times and lists reuse {@code ui/Ui}'s helpers.
 */
public final class Copy {
    private Copy() {}

    public static final String ERASING = "Erasing data…";
    public static final String INCOMPATIBLE = "Incompatible with this version of Moksha";
    public static final String PREVIEW_FOOTER = "This preview uses sample data.";
    public static final String COMING_LATER = "Not available yet";
    public static final String AFTER_SIGN_IN = "Requires Git sign-in, which isn't available yet";

    /** What an error code means, in the PRD section 2 user copy, or null for an unknown code. */
    public static String error(String code) {
        if (code == null) return null;
        switch (code) {
            case "NOT_FOUND": return "The website changed and the applet couldn't find what it needed";
            case "DEADLINE": return "The website took too long to respond";
            case "RETIRED": case "SOURCE_REPLACED": return "The page changed before the action finished";
            case "CONFLICT": return "This was changed somewhere else. Try again";
            case "SERVICE_FAILURE": return "This feature is temporarily unavailable";
            case "QUOTA_EXCEEDED": return "Too many requests at once. Try again in a moment";
            default: return null;
        }
    }

    /** SERVICE_FAILURE caused by a newer servelet schema. */
    public static String serviceNeedsUpdate() { return "Update required to use this feature"; }

    /** A translated error with its code: "The website changed … (NOT_FOUND)". */
    public static String errorWithCode(String code) {
        String text = error(code);
        return text == null ? code : text + " (" + code + ")";
    }

    /** "Version 1.2.0 · from github.com/owner/name" (or gitlab.com/…), from a launcher entry. */
    public static String versionLine(org.json.JSONObject entry) {
        String version = Ui.str(entry, "version");
        String from;
        switch (entry.optString("sourceKind")) {
            case "github": from = "from github.com/" + entry.optString("repository", Ui.sourceText(Ui.str(entry, "source"))); break;
            case "gitlab": from = "from gitlab.com/" + entry.optString("repository", Ui.sourceText(Ui.str(entry, "source"))); break;
            case "file": from = "from a file"; break;
            case "bundled": from = "bundled with Moksha"; break;
            case "dev": from = "development build"; break;
            default: from = Ui.str(entry, "source") == null ? "" : "from " + Ui.sourceText(Ui.str(entry, "source"));
        }
        if (version == null) return from.isEmpty() ? from : Character.toUpperCase(from.charAt(0)) + from.substring(1);
        return "Version " + version + (from.isEmpty() ? "" : " · " + from);
    }

    /** The channel an installed applet is on, from its source kind: Dev build, File, Bundled or Releases. */
    public static String channel(String sourceKind) {
        if ("dev".equals(sourceKind)) return "Dev build";
        if ("file".equals(sourceKind)) return "File";
        if ("bundled".equals(sourceKind)) return "Bundled";
        return "Releases";
    }

    public static String size(long bytes) { return bytes < 0 ? "—" : Ui.size(bytes); }

    /** Megabytes as the mockups show them: "12.6 MB", "184 MB", and "7.3 GB" from a gigabyte up. */
    public static String megabytes(long bytes) {
        if (bytes < 0) return "—";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024) return String.format(Locale.US, "%.1f GB", mb / 1024.0);
        if (mb >= 100) return Math.round(mb) + " MB";
        if (mb >= 1) return String.format(Locale.US, "%.1f MB", mb);
        return Ui.size(bytes);
    }

    /** "184 megabytes used", for a meter's spoken description. */
    public static String spokenSize(long bytes) {
        if (bytes < 0) return "Size unknown";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024) return String.format(Locale.US, "%.1f GB", mb / 1024.0);
        if (mb >= 1) return (mb >= 100 ? String.valueOf(Math.round(mb)) : String.format(Locale.US, "%.1f", mb)) + " megabytes";
        return Math.round(bytes / 1024.0) + " kilobytes";
    }

    public static String ago(long millis) { return millis <= 0 ? null : Ui.ago(millis); }

    public static String date(long millis) { return millis <= 0 ? null : Ui.date(millis); }

    public static String and(List<String> values) { return Ui.and(values); }

    public static String host(String origin) { return Ui.host(origin); }

    public static String shortHash(String sha) { return Ui.shortHash(sha); }

    /** "1 applet", "3 applets". */
    public static String count(int n, String one, String many) { return n + " " + (n == 1 ? one : many); }

    /** "Last checked 12 min ago", or "Not checked yet". */
    public static String lastChecked(long millis) {
        return millis <= 0 ? "Not checked yet" : "Last checked " + Ui.ago(millis);
    }
}
