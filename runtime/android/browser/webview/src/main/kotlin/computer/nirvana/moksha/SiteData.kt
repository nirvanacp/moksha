package computer.nirvana.moksha

import org.json.JSONException
import org.json.JSONObject

/** Profile data and decisions belong to one engine. A cookie alone does not prove account identity. */
abstract class SiteData(@JvmField val profile: String, @JvmField val grants: SiteGrants) {
    abstract fun isDefault(): Boolean
    fun grants() = grants
    abstract fun cookies(url: String): String?
    abstract fun hasCookies(origin: String): Boolean
    open fun readsCookies() = true

    /** Completion is posted to the main thread after the engine processes the request. */
    abstract fun signOut(origins: List<String>, visitedUrls: List<String?>, done: Runnable)

    @Throws(JSONException::class)
    abstract fun importCookies(payload: JSONObject): Int
    abstract fun clearAll(done: Runnable)
}
