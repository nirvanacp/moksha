package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import computer.nirvana.moksha.browser.PageLayout
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Makes a page lay out and introduce itself as a desktop browser of the same engine. */
internal object DesktopSite {
    /** Call after the profile is chosen and before anything loads. */
    @SuppressLint("RequiresFeature")
    fun apply(page: WebView, desktop: DesktopPage, origin: String?) {
        page.settings.apply {
            userAgentString = PageLayout.agent(userAgentString)
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val metadata = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(this))
                    .setMobile(false).setModel("").setPlatform("Linux").setPlatformVersion("").build()
                WebSettingsCompat.setUserAgentMetadata(this, metadata)
            }
        }
        if (origin != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(page, PageLayout.viewport(desktop.widthCssPx), setOf(origin))
    }

}
