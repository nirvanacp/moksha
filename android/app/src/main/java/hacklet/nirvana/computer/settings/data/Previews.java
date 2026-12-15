package hacklet.nirvana.computer.settings.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;

/**
 * The "Feature previews" switch (pref {@code settings:previews}). It defaults on in debuggable
 * builds (debug and developer) and off in release. When it is off, a preview-only screen shows
 * "Coming in a later update" and a preview-only section is hidden.
 *
 * <p>Also holds the other Settings preferences, in one file ({@link #PREFS}).
 */
public final class Previews {
    /** The SharedPreferences file of Moksha. */
    public static final String PREFS = "hacklet-settings";
    public static final String KEY_PREVIEWS = "settings:previews";
    public static final String KEY_WELCOMED = "settings:welcomed";
    public static final String KEY_REPOS = "settings:repos";
    public static final String KEY_DRAFTS = "settings:drafts";
    public static final String KEY_PREVIEW_SIGNED_IN = "settings:previewSignedIn";
    public static final String KEY_DEV_OPTIONS = "settings:devOptions";

    private final SharedPreferences prefs;
    private final boolean debuggable;

    public Previews(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        debuggable = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    public SharedPreferences prefs() { return prefs; }

    /** A debug or developer build. */
    public boolean debuggable() { return debuggable; }

    /** Whether feature previews are on. */
    public boolean on() { return prefs.getBoolean(KEY_PREVIEWS, debuggable); }

    public void set(boolean on) { prefs.edit().putBoolean(KEY_PREVIEWS, on).apply(); }

    /** Whether a value may show: wired values always, preview values only with previews on. */
    public boolean show(boolean preview) { return !preview || on(); }

    /** Developer options are visible: always in debuggable builds, after unlocking in release. */
    public boolean developerOptions() { return debuggable || prefs.getBoolean(KEY_DEV_OPTIONS, false); }

    public void unlockDeveloperOptions() { prefs.edit().putBoolean(KEY_DEV_OPTIONS, true).apply(); }

    /** The preview account is signed in (only meaningful with previews on). */
    public boolean previewSignedIn() { return on() && prefs.getBoolean(KEY_PREVIEW_SIGNED_IN, false); }

    public void setPreviewSignedIn(boolean on) { prefs.edit().putBoolean(KEY_PREVIEW_SIGNED_IN, on).apply(); }

    public boolean welcomed() { return prefs.getBoolean(KEY_WELCOMED, false); }

    public void setWelcomed(boolean on) { prefs.edit().putBoolean(KEY_WELCOMED, on).apply(); }
}
