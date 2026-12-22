package computer.nirvana.moksha

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.net.URISyntaxException

/**
 * Turns a tapped website link into an Intent another app may handle. An `intent:` link can only
 * reach an app's browsable activities: Moksha drops its component, selector, extras and URI grants,
 * and refuses one whose data is a local file or content address.
 */
object Handoff {
    private val SCHEMES = setOf("mailto", "tel", "sms", "smsto", "geo")
    private val LOCAL = setOf("content", "file", "android.resource")
    private val GRANTS =
        (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)

    /** A safe Intent for the link, or null for schemes Moksha never hands off (file:, content:, javascript:, data:). */
    @JvmStatic
    fun intent(url: String?): Intent? {
        if (url == null) return null
        var scheme = Uri.parse(url).scheme
        if (scheme == null) return null
        scheme = scheme.lowercase()
        if (SCHEMES.contains(scheme) || "http" == scheme || "https" == scheme) {
            return Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        }
        if ("intent" != scheme) return null
        try {
            val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            // A page may not point another app at this app's files or providers.
            val data = intent.getScheme()
            if (data != null && LOCAL.contains(data.lowercase())) return null
            intent.setComponent(null)
            intent.setSelector(null)
            intent.replaceExtras(null as Bundle?)
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.removeFlags(GRANTS)
            return intent
        } catch (error: URISyntaxException) {
            return null
        }
    }

    /** The `browser_fallback_url` of an `intent:` link when it is a web address, else null. */
    @JvmStatic
    fun fallback(url: String): String? {
        if (!url.regionMatches(0, "intent:", 0, 7, ignoreCase = true)) return null
        try {
            val fallback = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                .getStringExtra("browser_fallback_url")
            val scheme = if (fallback == null) null else Uri.parse(fallback).getScheme()
            return if ("https".equals(scheme, ignoreCase = true) || "http".equals(
                    scheme,
                    ignoreCase = true
                )
            ) fallback else null
        } catch (error: URISyntaxException) {
            return null
        }
    }
}
