package computer.nirvana.moksha.settings.data

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.core.content.edit

/** Preview data defaults on only for debuggable builds. */
class Previews(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun prefs() = prefs
    fun debuggable() = debuggable
    fun on() = prefs.getBoolean(KEY_PREVIEWS, debuggable)
    fun set(on: Boolean) = prefs.edit { putBoolean(KEY_PREVIEWS, on) }
    fun show(preview: Boolean) = !preview || on()

    fun developerOptions() = debuggable || prefs.getBoolean(KEY_DEV_OPTIONS, false)
    fun unlockDeveloperOptions() = prefs.edit { putBoolean(KEY_DEV_OPTIONS, true) }

    fun previewSignedIn() = on() && prefs.getBoolean(KEY_PREVIEW_SIGNED_IN, false)
    fun setPreviewSignedIn(on: Boolean) = prefs.edit { putBoolean(KEY_PREVIEW_SIGNED_IN, on) }

    fun welcomed() = prefs.getBoolean(KEY_WELCOMED, false)
    fun setWelcomed(on: Boolean) = prefs.edit { putBoolean(KEY_WELCOMED, on) }

    companion object {
        /** The SharedPreferences file of Moksha. */
        const val PREFS: String = "hacklet-settings"
        const val KEY_PREVIEWS: String = "settings:previews"
        const val KEY_WELCOMED: String = "settings:welcomed"
        const val KEY_REPOS: String = "settings:repos"
        const val KEY_DRAFTS: String = "settings:drafts"
        const val KEY_PREVIEW_SIGNED_IN: String = "settings:previewSignedIn"
        const val KEY_DEV_OPTIONS: String = "settings:devOptions"
    }
}
