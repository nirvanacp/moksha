package applet;

import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

/** Compiled only into the two disposable standalone test applications. */
final class Fixture {
    private static WebView browser(View view) {
        if (view instanceof WebView) return (WebView) view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView found = browser(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    static void load(View root) {
        WebView page = java.util.Objects.requireNonNull(browser(root));
        page.stopLoading();
        page.getSettings().setBlockNetworkLoads(true);
        String url = "https://example.invalid/";
        String html = "<meta name=viewport content='width=device-width'><body><h1></h1><script>"
            + "const active=document.cookie.split('; ').includes('fixture=present');"
            + "document.querySelector('h1').textContent=active?'Fixture active':'Fixture empty';"
            + "document.addEventListener('click',e=>{if(e.isTrusted&&e.target.id==='moksha-sample'){"
            + "document.cookie='fixture=present; Max-Age=3600; Secure; Path=/';"
            + "if(document.cookie.includes('fixture=present'))document.querySelector('h1').textContent='Fixture active';"
            + "}},true);"
            + "</script></body>";
        page.loadDataWithBaseURL(url, html, "text/html", "UTF-8", url);
    }
}
