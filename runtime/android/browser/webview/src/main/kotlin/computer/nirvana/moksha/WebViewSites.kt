package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import computer.nirvana.moksha.legacy.LegacyNames
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class WebViewSites private constructor(
    name: String,
    private val jar: CookieManager,
    private val storage: WebStorage,
    grants: SiteGrants
) : SiteData(name, grants) {
    private val main = Handler(Looper.getMainLooper())

    companion object {
        const val ENGINE = "webview"
        private const val COOKIE_ENVELOPE = 1

        @JvmStatic fun defaultProfile(context: Context) = WebViewSites(Profile.DEFAULT_PROFILE_NAME,
            CookieManager.getInstance(), WebStorage.getInstance(), SiteGrants(context, "default"))

        @JvmStatic fun profilesSupported() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        @SuppressLint("UnsafeOptInUsageError")
        @JvmStatic fun canPreconnect() = profilesSupported() &&
            WebViewFeature.isFeatureSupported(WebViewFeature.PRECONNECT)

        @SuppressLint("RequiresFeature")
        @JvmStatic fun profile(context: Context, name: String): WebViewSites {
            check(profilesSupported()) { "This WebView cannot isolate profiles" }
            val target = ProfileStore.getInstance().getOrCreateProfile(name)
            return WebViewSites(name, target.cookieManager, target.webStorage, SiteGrants(context, name))
        }

        @JvmStatic fun ui(context: Context, isolate: Boolean) =
            if (isolate && profilesSupported()) profile(context, LegacyNames.UI_PROFILE) else defaultProfile(context)

        /** A live view can still own this profile. Leave its grants intact until deletion succeeds. False when it is still there. */
        @SuppressLint("RequiresFeature")
        @JvmStatic fun delete(context: Context, name: String): Boolean {
            if (name == LegacyNames.UI_PROFILE) return true
            // An older engine cannot open the profile, and its data is still there.
            if (!profilesSupported()) return false
            try {
                ProfileStore.getInstance().deleteProfile(name)
            } catch (_: IllegalStateException) {
                return false
            }
            SiteGrants(context, name).clearAll()
            return true
        }
    }

    @SuppressLint("RequiresFeature", "UnsafeOptInUsageError")
    fun preconnect(origin: String) {
        if (canPreconnect()) ProfileStore.getInstance().getProfile(profile)?.preconnect(origin)
    }

    override fun isDefault() = profile == Profile.DEFAULT_PROFILE_NAME

    fun acceptCookies(web: WebView, thirdParty: Boolean) {
        jar.setAcceptCookie(true)
        jar.setAcceptThirdPartyCookies(web, thirdParty)
    }

    override fun cookies(url: String): String? = try {
        jar.getCookie(url)
    } catch (_: RuntimeException) {
        null
    }

    override fun hasCookies(origin: String) = !cookies(origin).isNullOrBlank()

    override fun signOut(origins: List<String>, visitedUrls: List<String?>, done: Runnable) {
        for (origin in origins) {
            val uri = Uri.parse(origin)
            val host = uri.host ?: continue
            val paths = linkedSetOf("/")
            for (url in visitedUrls) {
                val visited = Uri.parse(url ?: continue)
                if (visited.host != host) continue
                var prefix = ""
                for (segment in visited.encodedPath.orEmpty().split('/').filter { it.isNotEmpty() }) {
                    prefix += "/$segment"
                    paths.add(prefix)
                }
            }
            val domains = mutableListOf(host)
            if (host.indexOf('.') != host.lastIndexOf('.')) domains.add(host.substring(host.indexOf('.')))
            val secure = if (uri.scheme == "https") "; Secure" else ""
            for (path in paths) {
                val header = jar.getCookie(if (path == "/") origin else origin + path) ?: continue
                for (pair in header.split(';')) {
                    val name = pair.substringBefore('=').trim()
                    if (name.isEmpty()) continue
                    val expiry = "$name=; Max-Age=0; Path=$path"
                    jar.setCookie(origin, expiry + secure)
                    if (name.startsWith("__Host-")) continue
                    for (domain in domains) jar.setCookie(origin, "$expiry; Domain=$domain$secure")
                }
            }
            storage.deleteOrigin(origin)
            grants.clear(origin)
        }
        jar.flush()
        main.post(done)
    }

    @Throws(JSONException::class)
    override fun importCookies(payload: JSONObject): Int {
        if (payload.optInt("version") != COOKIE_ENVELOPE) throw JSONException("Unsupported cookie import version")
        val list = payload.getJSONArray("cookies")
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        for (index in 0 until list.length()) {
            val cookie = list.getJSONObject(index)
            val domain = cookie.getString("domain")
            val header = buildString {
                append(cookie.getString("name")).append('=').append(cookie.getString("value"))
                if (domain.startsWith('.')) append("; Domain=").append(domain)
                append("; Path=").append(cookie.optString("path", "/"))
                val expires = cookie.optLong("expires", -1)
                if (expires > 0) append("; Expires=").append(date.format(Date(expires * 1000)))
                if (cookie.optBoolean("secure")) append("; Secure")
                if (cookie.optBoolean("httpOnly")) append("; HttpOnly")
                val sameSite = cookie.optString("sameSite")
                if (sameSite.isNotEmpty()) append("; SameSite=").append(sameSite)
            }
            jar.setCookie(cookie.getString("url"), header)
        }
        jar.flush()
        return list.length()
    }

    override fun clearAll(done: Runnable) {
        storage.deleteAllData()
        grants.clearAll()
        jar.removeAllCookies {
            jar.flush()
            main.post(done)
        }
    }
}
