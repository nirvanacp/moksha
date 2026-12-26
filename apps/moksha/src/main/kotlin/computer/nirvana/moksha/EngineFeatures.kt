package computer.nirvana.moksha

import android.net.Uri
import computer.nirvana.moksha.WebViewSites.Companion.profilesSupported

/**
 * What each website engine can do that the other can't, and how the shell notices that an applet
 * needs it. When a page runs into a feature its engine lacks, `Shell.featureNeeded` offers to move
 * the applet to the engine that has it.
 *
 * | Feature | WebView | GeckoView | Noticed by |
 * | --- | --- | --- | --- |
 * | Google sign-in | no: Google refuses embedded WebViews | yes | Google's refusal or OAuth error page loads, in any frame |
 * | Client certificates | yes | yes (`onRequestCertificate`) | no alert needed |
 * | Sign-in import | yes | no: no cookie writes | a development cookie import |
 * | Separate sign-in | only with WebView multi-profile | yes | Applet info row |
 * | Renderer termination | GET_WEB_VIEW_RENDERER and WEB_VIEW_RENDERER_TERMINATE, otherwise Reload prompt only | Reload prompt only | stalled page |
 * | Network tap (`netTap`) | yes: the document-start script `moksha-webview/net.js` | yes: the extension's `bridge.js` | never lacking |
 * | Socket tap (`tapSocket`) | yes: `net.js` | no: does nothing there | never: the applet keeps another way to refresh |
 * | Resource blocking (`netBlock`) | yes: `shouldInterceptRequest` and the image switch | yes: `webRequest` in `background.js` | never lacking |
 *
 * Both engines give a context's page agent `window.__mokshaNet` with the same contract (`tap`,
 * `block`); the page agent reads it there, so an applet never has to guess its engine.
 *
 * Not detectable, so not listed: full screen from a context page (GeckoView lets only the active
 * session go full screen; the page gets no error), protected media (both answer key-system
 * requests; a refusal shows only as the site's own error), passkeys (no engine callback) and
 * colour inputs (GeckoView draws no colour picker and Moksha offers none there, so a colour
 * input keeps its value; the page gets no error).
  */
internal object EngineFeatures {
    /** Whether the engine's website contexts copy their own fetch and XMLHttpRequest responses to the page agent. */
    fun netTap(engine: String?): Boolean {
        return true
    }

    /** Whether the engine's hidden website contexts can block resource types and URL patterns for the page agent. */
    fun netBlock(engine: String?): Boolean {
        return true
    }

    /** The engine that has a feature the given engine lacks, or null when it isn't lacking or neither has it. */
    fun switchTarget(feature: Feature, engine: String?): String? {
        if (feature.worksIn(engine)) return null
        val other = if (GeckoEngine.ID == engine) WebViewSites.ENGINE else GeckoEngine.ID
        return if (feature.worksIn(other)) other else null
    }

    /**
     * `disallowed_useragent`, the OAuth error Google gives embedded WebViews, in base64 at each of
     * its three alignments, as Google's error pages carry it inside an encoded `authError`.
      */
    private val DISALLOWED = arrayOf<String?>(
        "disallowed_useragent",
        "ZGlzYWxsb3dlZF91c2VyYWdlbn",
        "Rpc2FsbG93ZWRfdXNlcmFnZW50",
        "kaXNhbGxvd2VkX3VzZXJhZ2Vud",
    )

    /**
     * Google's refusal of an embedded WebView: its "This browser or app may not be secure" pages,
     * its OAuth error pages, or any accounts.google.com URL that names the `disallowed_useragent`
     * error, plain or in base64. Seen in a main frame or, for Google's sign-in frames, a subframe.
      */
    fun googleRefused(url: String?): Boolean {
        if (url == null) return false
        val uri = Uri.parse(url)
        if ("accounts.google.com" != uri.getHost()) return false
        val path = if (uri.getPath() == null) "" else uri.getPath()
        if (path == "/signin/rejected" || path == "/v3/signin/rejected"
            || path!!.startsWith("/signin/oauth/error") || path.startsWith("/v3/signin/oauth/error")
        ) return true
        val query = if (uri.getEncodedQuery() == null) "" else uri.getEncodedQuery()
        for (marker in DISALLOWED) if (query!!.contains(marker!!)) return true
        return false
    }

    internal enum class Feature(
        /** The stable name in stored answers. */
        val key: String, val title: String,
        /** Whether the feature works in each engine; `SEPARATE_SIGN_IN` in WebView depends on the phone. */
        private val webView: Boolean, private val gecko: Boolean
    ) {
        GOOGLE_SIGN_IN("google-sign-in", "Google sign-in", false, true),
        SIGN_IN_IMPORT("sign-in-import", "Sign-in import", true, false),
        SEPARATE_SIGN_IN("separate-sign-in", "A separate sign-in", false, true);

        fun worksIn(engine: String?): Boolean {
            if (GeckoEngine.ID == engine) return gecko
            return if (this == SEPARATE_SIGN_IN) profilesSupported() else webView
        }
    }
}
