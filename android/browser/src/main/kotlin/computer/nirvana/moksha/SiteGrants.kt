package computer.nirvana.moksha

import android.content.Context

/** A missing decision must prompt the user. It never counts as an allow. */
class SiteGrants(context: Context, private val profile: String) {
    companion object {
        const val CAMERA = "camera"
        const val MICROPHONE = "microphone"
        const val LOCATION = "location"
        private val permissions = listOf(CAMERA, MICROPHONE, LOCATION)
    }

    private val prefs = context.getSharedPreferences("hacklet-site-grants", Context.MODE_PRIVATE)
    private fun key(origin: String, permission: String) = "$profile\n$origin\n$permission"

    fun get(origin: String, permission: String): Boolean? =
        prefs.getString(key(origin, permission), null)?.let { it == "allow" }

    fun set(origin: String, permission: String, allowed: Boolean) {
        prefs.edit().putString(key(origin, permission), if (allowed) "allow" else "deny").apply()
    }

    fun forget(origin: String, permission: String) {
        prefs.edit().remove(key(origin, permission)).apply()
    }

    fun describe(origin: String): String? = permissions.mapNotNull { permission ->
        get(origin, permission)?.let { permission + if (it) " allowed" else " blocked" }
    }.joinToString(", ").takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercaseChar() }

    fun clear(origin: String) {
        val editor = prefs.edit()
        permissions.forEach { editor.remove(key(origin, it)) }
        editor.apply()
    }

    fun clearAll() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$profile\n") }.forEach { editor.remove(it) }
        editor.apply()
    }
}
