package computer.nirvana.moksha.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import computer.nirvana.moksha.ipc.Badge

/** Android lets only the applet change its own icon, so Moksha asks here. Holds no data. */
class BadgeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = requireNotNull(context)
        val moksha = SharedProvider.trusted(context.assets).verify(context.packageManager)
        if (Binder.getCallingUid() != moksha) throw SecurityException("Only Moksha changes the badge")
        val (on, off) = when (method) {
            Badge.SHOW -> Badge.badged(context.packageName) to Badge.plain(context.packageName)
            Badge.HIDE -> Badge.plain(context.packageName) to Badge.badged(context.packageName)
            else -> throw IllegalArgumentException("Unknown request")
        }
        val pm = context.packageManager
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val flags = PackageManager.DONT_KILL_APP
        if (Build.VERSION.SDK_INT >= 33) pm.setComponentEnabledSettings(listOf(
            PackageManager.ComponentEnabledSetting(on, enabled, flags),
            PackageManager.ComponentEnabledSetting(off, disabled, flags)))
        else {
            // Enable first, so the applet never lacks a launcher icon.
            pm.setComponentEnabledSetting(on, enabled, flags)
            pm.setComponentEnabledSetting(off, disabled, flags)
        }
        return Bundle.EMPTY
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, arguments: Array<String>?,
                       order: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, arguments: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?) = 0
}
