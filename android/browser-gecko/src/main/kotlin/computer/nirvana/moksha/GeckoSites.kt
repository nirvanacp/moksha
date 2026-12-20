package computer.nirvana.moksha

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoResult.OnValueListener
import org.mozilla.geckoview.StorageController

/**
 * A GeckoView profile's site data: Gecko's default cookie jar, shared by every applet that runs in
 * GeckoView, or a session context (`contextId`) an applet keeps for itself. GeckoView keeps its own
 * jars, apart from WebView's, so an applet that changes engine signs in again.
 */
class GeckoSites private constructor(
    context: Context,
    profile: String,
    grants: SiteGrants
) : SiteData(profile, grants) {
    private val context: Context
    private val main = Handler(Looper.getMainLooper())

    init {
        this.context = context.getApplicationContext()
    }

    override fun isDefault(): Boolean {
        return DEFAULT == profile
    }

    /** The session context a page in this profile opens with; null for the shared jar. */
    fun contextId(): String? {
        return if (isDefault()) null else profile
    }

    /** GeckoView reads no cookies outside a page; a download reaches the shell with its body instead. */
    override fun cookies(url: String): String? {
        return null
    }

    /** GeckoView reads no cookies outside a page, so Settings cannot tell. */
    override fun hasCookies(origin: String): Boolean {
        return false
    }

    override fun readsCookies(): Boolean {
        return false
    }

    /**
     * GeckoView clears by host and by site (base domain), across every jar, which is coarser than
     * WebView's per-origin clearing; signing out of a site signs every GeckoView applet out of it.
     */
    override fun signOut(
        origins: List<String>,
        visitedUrls: List<String?>,
        done: Runnable
    ) {
        val storage = GeckoEngine.runtime(context).getStorageController()
        var all = GeckoResult.fromValue<Void?>(null)
        for (origin in origins) {
            val host = Uri.parse(origin).getHost()
            if (host == null) continue
            all = all.then<Void?>(OnValueListener { ignored: Void? ->
                storage.clearDataFromHost(
                    host,
                    StorageController.ClearFlags.SITE_DATA
                )
            })
                .then<Void?>(OnValueListener { ignored: Void? ->
                    storage.clearDataFromBaseDomain(
                        host,
                        StorageController.ClearFlags.SITE_DATA
                    )
                })
            grants.clear(origin)
        }
        all.accept(
            GeckoResult.Consumer { ignored: Void? -> main.post(done) },
            GeckoResult.Consumer { error: Throwable? -> main.post(done) })
    }

    /** Development cookie imports write through WebView's API, which GeckoView has no counterpart for. */
    @Throws(JSONException::class)
    override fun importCookies(payload: JSONObject): Int {
        throw JSONException("Cookie imports need the applet to run in Android WebView")
    }

    override fun clearAll(done: Runnable) {
        grants.clearAll()
        val storage = GeckoEngine.runtime(context).getStorageController()
        if (!isDefault()) {
            storage.clearDataForSessionContext(profile)
            main.post(done)
            return
        }
        storage.clearData(StorageController.ClearFlags.SITE_DATA).accept(
            GeckoResult.Consumer { ignored: Void? -> main.post(done) },
            GeckoResult.Consumer { error: Throwable? -> main.post(done) })
    }

    companion object {
        /** The shared profile's name; a separate sign-in uses the profile name Moksha stores for the applet. */
        private const val DEFAULT = "gecko"

        /** The jar every GeckoView applet shares. Its permission answers are its own, apart from WebView's. */
        @JvmStatic
        fun defaultProfile(context: Context): GeckoSites {
            return GeckoSites(context, DEFAULT, SiteGrants(context, DEFAULT))
        }

        /** An applet's own jar, a session context named like its WebView profile would be. */
        @JvmStatic
        fun profile(context: Context, name: String): GeckoSites {
            return GeckoSites(context, name, SiteGrants(context, GeckoEngine.ID + ":" + name))
        }

        /** Deletes a separate sign-in's jar and permission answers. GeckoView can do so while pages use it. */
        @JvmStatic
        fun delete(context: Context, name: String): Boolean {
            GeckoEngine.runtime(context).getStorageController().clearDataForSessionContext(name)
            SiteGrants(context, GeckoEngine.ID + ":" + name).clearAll()
            return true
        }
    }
}
