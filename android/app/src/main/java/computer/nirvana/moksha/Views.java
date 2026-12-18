package computer.nirvana.moksha;

import android.app.Activity;
import android.net.Uri;
import android.view.View;
import androidx.webkit.WebViewAssetLoader;
import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONObject;

/**
 * The shell's record of each applet document and the listener its pages report to. The pages
 * themselves are `WebsitePage`s; `WebViewPage` runs them in Android WebView, `GeckoPage` in GeckoView.
 */
final class Views {
    static final String BRIDGE = "__hackletBridge";
    /** A path inside one revision folder of an applet: `<digits>/<file>`. */
    private static final java.util.regex.Pattern REVISION_PATH = java.util.regex.Pattern.compile("[0-9]+/.+");
    /** Where the applet UI previews picked files, on the applet's own origin. */
    static final String PICKED_FILES = "/hacklet-files/";
    /** The start of the page agent's blob download messages, which stay in the shell. */
    static final String BLOB_MESSAGE = "{\"type\":\"hacklet.blob";

    /** What a view reports back to the shell. */
    interface Listener {
        void documentStarted(Page page, String url);
        void documentMessage(Page page, String payload);

        /** A `hacklet.blob` text message: the page agent's answer to the shell's blob download request. */
        void blobMessage(Page page, String payload);

        /** An `ArrayBuffer` from the page agent: the bytes of the blob download it announced. */
        void blobBytes(Page page, byte[] bytes);
        void contextNavigated(Page page, Committed committed);
        /** Starts another app for a tapped link. Returns false when no app can handle it. */
        boolean handOff(android.content.Intent intent);
        boolean windowInFront();
        boolean windowVisible();
        boolean presentsWebsite(Page page);
        void rendererGone(Page page);
        void rendererUnresponsive(Page page);
        void rendererProbed(Page page, long token, Boolean responsive);
        void showFullScreen(Requests.FullScreen screen);
        /**
         * The page is about to use a feature `SitePolicy.mayUse` allowed. A hidden context's grant
         * ends here as used; for the shown website this does nothing.
         */
        void useGrant(Page page);
        void hideFullScreen();
        /** The shown website's file input. Returns false when no picker opens; the request is then unanswered. */
        boolean chooseFiles(Page page, Requests.FileRequest request);
        /**
         * The revealed context, or a hidden one with a window grant, opened a window from a tap.
         * Returns the popup to load it into, or null to refuse.
         */
        Page openWindow(Page opener);
        void closeWindow(Page popup);
        /** The revealed context's tapped link, or a granted hidden context's, asks for a new window at `url`. */
        void windowRequested(Page page, String url);
        void popupNavigated(Page popup, String url);
        /**
         * The shown website asks to use these `SiteGrants` permissions. `allowed` runs once, on the
         * main thread, with those the user and Android both allowed; empty when refused or cancelled.
         */
        void askSite(Page page, String origin, List<String> permissions, Consumer<Set<String>> allowed);
        /** The website withdrew its question. */
        void cancelAsk();
        /** A page started a download; Android reports no gesture for it. */
        void download(Page page, String url, String userAgent, String disposition, String mimeType);
        /**
         * A page started a download whose response its engine already holds, as GeckoView does, so
         * the file arrives through the page's own session. The shell always closes `body`.
         * `length` is the expected size, or -1 when unknown.
         */
        void downloadResponse(Page page, String url, java.io.InputStream body, String disposition, String mimeType, long length);
        /** The shown website's server asks for a username and password. */
        void httpAuth(Page page, Requests.AuthRequest request, String host, String realm);
        /** The page ran into a feature its engine lacks; the shell may offer the other engine. */
        void featureNeeded(Page page, EngineFeatures.Feature feature);
        /**
         * A context's page opened a JavaScript dialog (`alert`, `confirm`, `prompt` or
         * `beforeunload`) and waits until `result` is answered. `defaultValue` is a prompt's, else null.
         */
        void jsDialog(Page page, String kind, String message, String defaultValue, Requests.DialogResult result);
        /**
         * The applet UI loads a picked file from `/hacklet-files/<id>`. Called on WebView's request
         * thread; unknown ids answer 404. The applet UI always runs in WebView.
         */
        android.webkit.WebResourceResponse pickedFile(String id);
    }

    /**
     * The container a revealed context is reparented into, above the foreground, and the one a
     * website's full screen shows in. A finger lifted on it is the user's own touch.
     */
    static final class Revealed extends android.widget.FrameLayout {
        /** Runs when the user lifts a finger on the revealed context, or null. */
        Runnable touched;

        Revealed(android.content.Context context) { super(context); }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP && touched != null) touched.run();
            return super.dispatchTouchEvent(event);
        }
    }

    /** The container a revealed context's popup shows in, in place of the revealed context. */
    static final class PopupSheet extends android.widget.FrameLayout {
        PopupSheet(android.content.Context context) { super(context); }
    }

    /** A committed navigation of a context, as `ContextNavigated` reports it. */
    static final class Committed {
        String url;
        int index, size;
        boolean sameDocument, reload;

        /** Index-derived: WebView's own canGoBack() counts entries that history.go() would skip. */
        boolean canGoBack() { return index > 0; }
        boolean canGoForward() { return index < size - 1; }
    }

    /** One document the shell keeps: its role and origins, and the engine page that shows it. */
    static final class Page {
        final JSONObject ref;
        final String role;
        final Set<String> origins = new LinkedHashSet<>();
        /** The engine's page; set once by `Views` right after the record is made. */
        WebsitePage tab;
        // All windows on the main thread may share a renderer within one engine and profile.
        static final Set<Page> live = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        private boolean dialog;
        RendererProbe probe;
        long restartTap;
        android.app.Dialog reloadPrompt;
        /** Suppress duplicate requests while WebView delivers the loss callbacks. */
        boolean terminating;
        /** A tapped retry can bypass backoff only while the host dispatches its answer. */
        boolean retrying;
        /** Keep consent for a late loss until this document is replaced. */
        boolean reloadRequested, sharedReload;

        /** The revealed context that opened this popup; null for the applet's own documents. */
        final Page opener;

        /** The user let this document use the camera or microphone; covering the page reloads it to stop them. */
        boolean capturing;
        /** Downloads this document started; a second one asks first. */
        int downloads;
        /** The page's own view fills the screen for the website's full screen, which counts as shown. */
        boolean fullScreen;
        /** The last activity level the host chose for this covered context, or null for none. */
        String activity;
        /** `SystemClock.uptimeMillis()` of the user's last touch on this revealed context; 0 for none or used. */
        long touchedAt;
        /** `SystemClock.uptimeMillis()` of the last trusted input dispatched here; 0 for none. */
        long trustedInputAt;
        /** The one feature the user let this hidden context use (a `SitePolicy` grant kind), or null. */
        String grant;
        /** `SystemClock.uptimeMillis()` until which `grant` is live. */
        long grantUntil;
        /** Ends `grant` unused when it expires. */
        Runnable grantExpiry;
        /** Until when the window this hidden page opened with its grant may still show; 0 for none. */
        long windowUntil;
        /** The foreground got its first `page.emit`, logged once with `Perf.trace()`. */
        boolean emitTraced;
        boolean bridgeTraced;
        boolean startedTraced;

        void applyActivity(String level) {
            tab.setActivity(level);
            Perf.level(this, level);
        }

        /** The profile the page's cookies and permission answers belong to. */
        final SiteData site;

        Page(JSONObject ref, SiteData site) { this(ref, ref.optString("role"), null, site); }

        private Page(JSONObject ref, String role, Page opener, SiteData site) {
            this.ref = ref;
            this.role = role;
            this.opener = opener;
            this.site = site;
            live.add(this);
            if (opener != null) resetProfileProbes();
        }

        boolean sharesProfile(Page other) {
            return site.getClass() == other.site.getClass() && site.profile.equals(other.site.profile);
        }

        void expectTermination() {
            terminating = true;
            // Resume checks if WebView misses the callback. A late loss can still
            // belong to the document the user asked to reload.
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (!live.contains(this)) return;
                terminating = false;
                if (probe != null) probe.reset();
            }, 5_000);
        }

        boolean terminationPending() {
            for (Page other : live) {
                if (other.terminating && sharesProfile(other)) return true;
            }
            return false;
        }

        boolean rendererBlocked() {
            for (Page other : live) {
                if ((other.dialog || other.opener != null) && sharesProfile(other)) return true;
            }
            return false;
        }

        void dialog(boolean open) {
            if (dialog == open) return;
            dialog = open;
            resetProfileProbes();
        }

        private void resetProfileProbes() {
            for (Page other : live) {
                if (other.probe != null && sharesProfile(other)) other.probe.reset();
            }
        }

        boolean isForeground() { return "foreground".equals(role); }
        boolean isContext() { return role.startsWith("context:"); }
        /**
         * True exactly while the shell shows this context above the foreground, or this popup over it,
         * or the page's view fills the screen. A context whose popup covers it stays in the hidden
         * `Revealed` container and is not shown.
         */
        boolean isRevealed() {
            if (fullScreen) return true;
            android.view.ViewParent parent = tab.view().getParent();
            return parent instanceof PopupSheet || (parent instanceof Revealed && ((View) parent).getVisibility() == View.VISIBLE);
        }

        void post(String payload) { tab.post(payload); }

        void destroy() {
            live.remove(this);
            if (dialog || opener != null) resetProfileProbes();
            if (probe != null) probe.destroy();
            tab.destroy();
        }
    }

    private final Activity activity;
    private final Listener listener;
    private final File applets;

    Views(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        applets = new File(activity.getFilesDir(), "applets");
    }

    /**
     * The files an applet's own screens may load: only its revision folders, at `/hacklet/<id>/`
     * on its own origin, which the host names as the page's one origin. Its stored values, resume
     * file and every other applet's files stay out of reach.
     */
    private WebViewAssetLoader assets(String appletId, Set<String> origins) {
        String host = origins.isEmpty() ? null : Uri.parse(origins.iterator().next()).getHost();
        if (host == null || appletId.isEmpty()) return null;
        return new WebViewAssetLoader.Builder()
            .setDomain(host)
            .addPathHandler("/hacklet/" + appletId + "/", revisions(new File(applets, appletId)))
            .build();
    }

    /**
     * Serves `<revision>/<path>` from the applet's folder, and nothing outside a numbered revision.
     * The loader decodes the path, so `..%2F` arrives as a `..` segment that would climb out of the
     * revision to the applet's resume file and stored values; such a path is refused.
     */
    private WebViewAssetLoader.PathHandler revisions(File folder) {
        WebViewAssetLoader.InternalStoragePathHandler files = new WebViewAssetLoader.InternalStoragePathHandler(activity, folder);
        return path -> REVISION_PATH.matcher(path).matches() && !java.util.Arrays.asList(path.split("/")).contains("..") ? files.handle(path) : null;
    }

    static String origin(String url) {
        Uri uri = Uri.parse(url);
        if (uri.getScheme() == null || uri.getHost() == null) return "";
        int port = uri.getPort();
        boolean defaultPort = port == -1 || ("https".equals(uri.getScheme()) && port == 443) || ("http".equals(uri.getScheme()) && port == 80);
        return uri.getScheme() + "://" + uri.getHost() + (defaultPort ? "" : ":" + port);
    }

    /** A foreground or context page. The bridge listener and start script apply on the page's origins only. */
    Page document(JSONObject ref, Set<String> origins, String startScript, SiteData site) {
        Page page = new Page(ref, site);
        page.origins.addAll(origins);
        if (page.isContext()) page.probe = new RendererProbe(page, listener);
        page.tab = site instanceof GeckoSites
            ? GeckoPage.document(activity, listener, page, startScript)
            : WebViewPage.document(activity, listener, page.isForeground() ? assets(ref.optString("appletId"), origins) : null, page, startScript);
        return page;
    }

    /**
     * A window the revealed context opened, in the opener's engine. It shares the opener's site data
     * and has no bridge or start script. Its own windows load in place, so there is never more than
     * one popup.
     */
    Page popup(Page opener) {
        Page page = new Page(opener.ref, "popup", opener, opener.site);
        page.tab = opener.site instanceof GeckoSites
            ? GeckoPage.popup(activity, listener, page)
            : WebViewPage.popup(activity, listener, page);
        return page;
    }
}
