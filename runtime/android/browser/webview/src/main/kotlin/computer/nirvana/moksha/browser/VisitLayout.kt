package computer.nirvana.moksha.browser

import android.annotation.SuppressLint
import java.net.URI
import android.view.View
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** A reader's layout choice lasts only for this visit. Keep the mounted
 * page, its profile and its history. Never replay a form submission. */
@SuppressLint("RequiresFeature")
internal class VisitLayout private constructor(val page: View) {
    private val web = page as? WebView
    private val settings = web?.settings
    private val phone = settings?.userAgentString
    private val wide = settings?.useWideViewPort == true
    private val overview = settings?.loadWithOverviewMode == true
    private val zoom = settings?.supportZoom() == true
    private val controls = settings?.builtInZoomControls == true
    private val display = settings?.displayZoomControls == true
    private val hints = if (settings != null && WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA))
        WebSettingsCompat.getUserAgentMetadata(settings) else null
    private var viewport: ScriptHandler? = null
    var desktop = false
        private set

    companion object {
        fun forPage(page: View): VisitLayout? = when {
            page is WebView -> if (page.settings.userAgentString.contains("Android")) VisitLayout(page) else null
            page.browserPage?.supportsLayoutSwitch == true -> VisitLayout(page)
            else -> null
        }
    }

    fun switch() {
        val url = page.address ?: return
        val uri = runCatching { URI(url) }.getOrNull() ?: return
        if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null || uri.port > 65535) return
        if (desktop) restore(page) else {
            if (web != null && settings != null && phone != null) {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    viewport = try {
                        WebViewCompat.addDocumentStartJavaScript(web, PageLayout.viewport(1280), setOf("https://${uri.authority}"))
                    } catch (_: IllegalArgumentException) {
                        return
                    }
                }
                settings.userAgentString = PageLayout.agent(phone)
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                if (hints != null) WebSettingsCompat.setUserAgentMetadata(settings, UserAgentMetadata.Builder(hints)
                    .setMobile(false).setModel("").setPlatform("Linux").setPlatformVersion("").build())
            } else page.browserPage?.desktop(true)
            desktop = true
        }
        page.navigate(url)
    }

    fun restore(current: View) {
        if (!desktop || page !== current) return
        desktop = false
        viewport?.remove()
        viewport = null
        if (settings != null && phone != null) {
            settings.userAgentString = phone
            settings.useWideViewPort = wide
            settings.loadWithOverviewMode = overview
            settings.setSupportZoom(zoom)
            settings.builtInZoomControls = controls
            settings.displayZoomControls = display
            if (hints != null) WebSettingsCompat.setUserAgentMetadata(settings, hints)
        } else page.browserPage?.desktop(false)
    }
}

object PageLayout {
    private val PHONE = Regex("\\(Linux; Android [^)]*\\)")

    /** The installed engine's own version stays, because websites choose their scripts by it. */
    fun agent(phone: String) = phone.replaceFirst(PHONE, "(X11; Linux x86_64)")
        .replace(" Version/4.0", "").replace(" Mobile", "")

    /** A site written for phones as well asks for the width of the screen. It gets the desktop width instead. */
    fun viewport(width: Int) = """
        (() => {
          if (self !== top) return;
          const wanted = "width=$width";
          const correct = () => {
            for (const tag of document.querySelectorAll('meta[name="viewport" i]'))
              if (tag.content !== wanted) tag.content = wanted;
          };
          const watch = new MutationObserver(correct);
          const start = () => {
            if (!document.head) return false;
            watch.observe(document.head, { childList: true, subtree: true, attributes: true, attributeFilter: ["content", "name"] });
            if (!document.head.querySelector('meta[name="viewport" i]')) {
              const tag = document.createElement("meta");
              tag.name = "viewport";
              tag.content = wanted;
              document.head.prepend(tag);
            }
            correct();
            return true;
          };
          if (start()) return;
          const early = new MutationObserver(() => { if (start()) early.disconnect(); });
          early.observe(document, { childList: true, subtree: true });
        })();
    """.trimIndent()
}
