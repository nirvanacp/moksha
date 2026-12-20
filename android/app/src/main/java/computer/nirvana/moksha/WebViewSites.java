package computer.nirvana.moksha;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import androidx.annotation.OptIn;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A WebView profile's site data: the default profile, which is Android's shared cookie jar and
 * web storage, or a WebView profile an applet keeps for itself.
 */
final class WebViewSites extends SiteData {
    /** The engine prefix of this engine's profile deletion entries. */
    static final String ENGINE = "webview";
    /** The `cookieEnvelope` version of the compatibility table. */
    private static final int COOKIE_ENVELOPE = 1;
    private final CookieManager cookies;
    private final WebStorage storage;
    private final Handler main = new Handler(Looper.getMainLooper());

    private WebViewSites(String profile, CookieManager cookies, WebStorage storage, SiteGrants grants) {
        super(profile, grants);
        this.cookies = cookies;
        this.storage = storage;
    }

    /** Grants recorded before profiles existed are keyed "default", so they stay with the shared profile. */
    static WebViewSites defaultProfile(Context context) {
        return new WebViewSites(Profile.DEFAULT_PROFILE_NAME, CookieManager.getInstance(), WebStorage.getInstance(), new SiteGrants(context, "default"));
    }

    /** Whether this WebView can keep separate profiles. */
    static boolean profilesSupported() { return WebFeatures.has(WebViewFeature.MULTI_PROFILE); }

    @OptIn(markerClass = Profile.ExperimentalPreconnect.class)
    static boolean canPreconnect() { return profilesSupported() && WebFeatures.has(WebViewFeature.PRECONNECT); }

    @OptIn(markerClass = Profile.ExperimentalPreconnect.class)
    @SuppressLint("RequiresFeature")
    void preconnect(String origin) {
        Profile target = ProfileStore.getInstance().getProfile(profile);
        if (target != null) target.preconnect(origin);
    }

    /** A named profile, created on first use. Only call it when `profilesSupported()`. */
    @SuppressLint("RequiresFeature")
    static WebViewSites profile(Context context, String name) {
        Profile profile = ProfileStore.getInstance().getOrCreateProfile(name);
        return new WebViewSites(name, profile.getCookieManager(), profile.getWebStorage(), new SiteGrants(context, name));
    }

    /** The profile of every applet's own screens, so they run in a renderer of their own. Never a website profile. */
    static final String UI_PROFILE = "hacklet-ui";

    /**
     * The site data of the applet's own screens: the `hacklet-ui` profile, whose renderer a busy
     * website never blocks, or the default profile where WebView has no profiles or the
     * `ui_profile` switch is off. Its cookies stay first-party only, as before.
     */
    static WebViewSites ui(Context context) {
        return profilesSupported() && !Perf.uiProfileOff() ? profile(context, UI_PROFILE) : defaultProfile(context);
    }

    /**
     * Deletes a named profile with its cookies, storage and permission answers. Returns false
     * while a WebView still uses it, so the caller can try again later.
     */
    @SuppressLint("RequiresFeature")
    static boolean delete(Context context, String name) {
        if (!profilesSupported()) return true;
        if (UI_PROFILE.equals(name)) return true; // The applets' own screens, never a website profile.
        try { ProfileStore.getInstance().deleteProfile(name); }
        catch (IllegalStateException inUse) { return false; }
        new SiteGrants(context, name).clearAll();
        return true;
    }

    @Override boolean isDefault() { return Profile.DEFAULT_PROFILE_NAME.equals(profile); }

    /** Accepts cookies, and third-party cookies only in a website context. */
    void acceptCookies(WebView web, boolean thirdParty) {
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, thirdParty);
    }

    /** The Cookie header for a request to `url`, or null; a download carries the page's sign-in with it. */
    @Override String cookies(String url) {
        try { return cookies.getCookie(url); } catch (RuntimeException error) { return null; }
    }

    /** Whether the origin has any cookie at its root, which Settings shows as signed in. */
    @Override public boolean hasCookies(String origin) {
        try {
            String cookie = cookies.getCookie(origin);
            return cookie != null && !cookie.trim().isEmpty();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Deletes the cookies, web storage and permission answers of these origins for every applet that uses them, then
     * runs `done` on the main thread. One site's cookies can't be listed with their paths, so each
     * one is expired at the root and at every path in `visitedUrls` on that site.
     */
    @Override public void signOut(List<String> origins, List<String> visitedUrls, Runnable done) {
        for (String origin : origins) {
            String host = Uri.parse(origin).getHost();
            if (host == null) continue;
            Set<String> paths = new LinkedHashSet<>();
            paths.add("/");
            for (String url : visitedUrls) {
                Uri uri = url == null ? null : Uri.parse(url);
                if (uri == null || !host.equals(uri.getHost())) continue;
                String prefix = "";
                for (String segment : uri.getPathSegments()) {
                    prefix += "/" + segment;
                    paths.add(prefix);
                }
            }
            List<String> domains = new ArrayList<>(List.of(host));
            if (host.indexOf('.') != host.lastIndexOf('.')) domains.add(host.substring(host.indexOf('.')));
            // A `__Secure-` or `__Host-` cookie is only replaced by a Secure one, and a `__Host-` one never has a Domain.
            String secure = "https".equals(Uri.parse(origin).getScheme()) ? "; Secure" : "";
            for (String path : paths) {
                String cookie = cookies.getCookie(origin + (path.equals("/") ? "" : path));
                if (cookie == null) continue;
                for (String pair : cookie.split(";")) {
                    String name = pair.split("=", 2)[0].trim();
                    if (name.isEmpty()) continue;
                    cookies.setCookie(origin, name + "=; Max-Age=0; Path=" + path + secure);
                    if (name.startsWith("__Host-")) continue;
                    for (String domain : domains) cookies.setCookie(origin, name + "=; Max-Age=0; Path=" + path + "; Domain=" + domain + secure);
                }
            }
            storage.deleteOrigin(origin);
            grants.clear(origin);
        }
        cookies.flush();
        main.post(done);
    }

    /**
     * Sets the cookies of a `hacklet applet dev cookies` import and returns how many it set. A
     * cookie whose domain has no leading dot stays host-only, so it gets no Domain attribute.
     */
    @Override int importCookies(JSONObject payload) throws JSONException {
        if (payload.optInt("version") != COOKIE_ENVELOPE) throw new JSONException("Unsupported cookie import version " + payload.opt("version"));
        JSONArray list = payload.getJSONArray("cookies");
        SimpleDateFormat date = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        date.setTimeZone(TimeZone.getTimeZone("GMT"));
        for (int i = 0; i < list.length(); i++) {
            JSONObject cookie = list.getJSONObject(i);
            String domain = cookie.getString("domain");
            StringBuilder header = new StringBuilder(cookie.getString("name")).append('=').append(cookie.getString("value"));
            if (domain.startsWith(".")) header.append("; Domain=").append(domain);
            header.append("; Path=").append(cookie.optString("path", "/"));
            long expires = cookie.optLong("expires", -1);
            if (expires > 0) header.append("; Expires=").append(date.format(new Date(expires * 1000)));
            if (cookie.optBoolean("secure")) header.append("; Secure");
            if (cookie.optBoolean("httpOnly")) header.append("; HttpOnly");
            String sameSite = cookie.optString("sameSite");
            if (!sameSite.isEmpty()) header.append("; SameSite=").append(sameSite);
            cookies.setCookie(cookie.getString("url"), header.toString());
        }
        cookies.flush();
        return list.length();
    }

    /** Clears every cookie, all site data and every permission answer, on any path, then runs `done` on the main thread. */
    @Override public void clearAll(Runnable done) {
        storage.deleteAllData();
        grants.clearAll();
        cookies.removeAllCookies(removed -> {
            cookies.flush();
            main.post(done);
        });
    }
}
