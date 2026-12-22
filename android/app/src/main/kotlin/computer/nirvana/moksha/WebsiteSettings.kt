package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.math.roundToInt

/** Apply the profile before touching settings, including for popups. */
internal object WebsiteSettings {
    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    @JvmStatic fun apply(web: WebView, website: Boolean, site: WebViewSites) {
        if (!site.isDefault()) WebViewCompat.setProfile(web, site.profile)
        val settings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = true
        settings.setSupportMultipleWindows(website)
        if (website) {
            if (WebFeatures.has(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
            }
            configurationChanged(web, website)
        }
        settings.setGeolocationEnabled(website)
        site.acceptCookies(web, website)
    }

    /** Foregrounds choose their own font scale in CSS. */
    @JvmStatic fun configurationChanged(web: WebView, website: Boolean) {
        if (website) web.settings.textZoom = (web.resources.configuration.fontScale * 100).roundToInt()
    }
}
