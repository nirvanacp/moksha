package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Makes a page lay out and introduce itself as a desktop browser of the same engine. */
internal object DesktopSite {
    private val PHONE = Regex("\\(Linux; Android [^)]*\\)")

    /** The installed engine's own version stays, because websites choose their scripts by it. */
    fun agent(phone: String) = phone.replaceFirst(PHONE, "(X11; Linux x86_64)")
        .replace(" Version/4.0", "").replace(" Mobile", "")

    /** Call after the profile is chosen and before anything loads. */
    @SuppressLint("RequiresFeature")
    fun apply(page: WebView, desktop: DesktopPage, origin: String?) {
        page.settings.apply {
            userAgentString = agent(userAgentString)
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
            WebViewCompat.addDocumentStartJavaScript(page, viewport(desktop.widthCssPx), setOf(origin))
    }

    /** A site written for phones as well asks for the width of the screen. It gets the desktop width instead. */
    private fun viewport(width: Int) = """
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
