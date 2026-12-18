package computer.nirvana.moksha;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.security.KeyChain;
import android.view.View;
import android.webkit.ClientCertRequest;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.Navigation;
import androidx.webkit.NavigationListener;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.WebViewRenderProcess;
import androidx.webkit.WebViewRenderProcessClient;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A page in Android WebView: the applet's foreground, a website context or a popup. It enforces
 * each view's origin policy and reports to the shell through `Views.Listener`.
 */
final class WebViewPage implements WebsitePage {
    /** How long history.go() may take to start moving before the native fallback runs. */
    private static final long HISTORY_FALLBACK_MS = 1000;
    /** How long a page that took a link click has to start moving before the URL loads anyway. */
    private static final long LINK_FALLBACK_MS = 1000;

    /**
     * Offers a navigation to the page as a click on its own link to the URL. A single-page website
     * takes the click and routes inside the document, so its state, such as playing audio, stays.
     * Answers 2 when the page's script prevented the click's default, or stopped the click before
     * the window, which leaves the page to route or follow the link itself. Otherwise the click is
     * cancelled before the link moves, and the shell loads the URL itself: 1 when the page has the
     * link, 0 when it has none. Links written as the URL's path or the whole URL are tried before
     * a scan of every link, which costs a long page much more.
     */
    private static final String FOLLOW_LINK = """
        (function (target) {
          try {
            var url = new URL(target);
            if (url.origin !== location.origin) return 0;
            var fits = function (a) {
              return a.href === url.href && (!a.target || a.target === "_self") && !a.hasAttribute("download");
            };
            var link;
            if (window.CSS && CSS.escape) {
              var local = url.pathname + url.search + url.hash;
              var exact = 'a[href="' + CSS.escape(local) + '"], a[href="' + CSS.escape(url.href) + '"]';
              link = Array.prototype.find.call(document.querySelectorAll(exact), fits);
            }
            if (!link) link = Array.prototype.find.call(document.querySelectorAll("a[href]"), fits);
            if (!link) return 0;
            var taken = false;
            var reached = false;
            var last = function (event) {
              reached = true;
              taken = event.defaultPrevented;
              if (!taken) event.preventDefault();
            };
            addEventListener("click", last);
            try {
              link.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true, view: window, button: 0 }));
            } finally {
              removeEventListener("click", last);
            }
            return !reached || taken ? 2 : 1;
          } catch (error) {
            return 0;
          }
        })""";

    /**
     * The history step of `route`, in the page. Pushes (or replaces) the entry, tells the site with
     * a `popstate` event and watches for a node added or removed under `<html>`; `ROUTE_ANSWER`
     * reads the result later. Answers 0 for another origin or an error before the entry changed,
     * 1 when it changed, 2 when the page is already at the URL, 3 for an error after the change.
     */
    private static final String ROUTE = """
        (function (target, replace) {
          var key = Symbol.for("hacklet.route");
          var changed = false;
          try {
            var url = new URL(target);
            if (url.origin !== location.origin) return 0;
            if (url.href === location.href) return 2;
            var last = window[key];
            if (last) last.observer.disconnect();
            var state = { origin: url.origin, changed: false, observer: null };
            state.observer = new MutationObserver(function (records) {
              for (var i = 0; i < records.length; i++) {
                if (records[i].addedNodes.length || records[i].removedNodes.length) {
                  state.changed = true;
                  state.observer.disconnect();
                  return;
                }
              }
            });
            Object.defineProperty(window, key, { value: state, configurable: true });
            state.observer.observe(document.documentElement, { childList: true, subtree: true });
            history[replace ? "replaceState" : "pushState"](null, "", url.href);
            changed = true;
            dispatchEvent(new PopStateEvent("popstate", { state: null }));
            return 1;
          } catch (error) {
            return changed ? 3 : 0;
          }
        })""";

    /** Whether the site answered the `ROUTE` step: a node changed and the document is on the target's origin. */
    private static final String ROUTE_ANSWER = """
        (function () {
          var key = Symbol.for("hacklet.route");
          var state = window[key];
          if (!state) return false;
          state.observer.disconnect();
          delete window[key];
          return state.changed && location.origin === state.origin;
        })()""";

    private final Activity activity;
    private final Views.Listener listener;
    private final Views.Page page;
    /** The longest applet console message the debug log keeps. */
    private static final int CONSOLE_MAX_CHARS = 300;
    /** A website's console messages are counted, and one debug log line is written for this many. */
    private static final int CONSOLE_COUNT_MAX = 50;
    /** A website's console messages since its last debug log line, and the origin of the newest. */
    private int consoleErrors, consoleWarnings, consoleOther;
    private String consoleOrigin;
    /** Serves the applet's files to the foreground; null for websites. */
    private final WebViewAssetLoader assets;
    final WebView web;
    /** True for a website context or popup; false for the applet's foreground. */
    private final boolean website;
    private JavaScriptReplyProxy reply;
    private JavaScriptReplyProxy mediaSubscriber;
    private ScriptHandler script;
    /** The last navigation the AndroidX listener reported committed; it precedes doUpdateVisitedHistory. */
    private Navigation completed;
    /** Without the listener: an onPageStarted since the last committed navigation. */
    private boolean startedSinceCommit;
    private int lastIndex = -1;
    private String lastUrl;
    /** Counts navigation starts and commits, so a fallback can see whether anything moved. */
    private int moves;
    /** The id of the latest `route`; a step of an earlier one, or one a later load, move or reload overtook, stops. */
    private int routing;
    /** The latest `route`'s link hint, for its debug log; null when the applet gave none. */
    private String routeHint;
    /** Counts documents started, so a `route` step can see that the site answered with a load of its own. */
    private int documents;
    private boolean destroyed;
    private boolean rendererLost;
    private android.view.ViewTreeObserver.OnWindowFocusChangeListener dialogFocus;
    /** Actions waiting for the page `restore` opened from saved state to commit; null when none waits. */
    private java.util.List<Runnable> restoring;
    /** The level last applied; a new page is awake. */
    private String level = "awake";
    /** The page skips images while covered. */
    private boolean light;
    /** True while the shell shows this page; a block rule holds only while it is false. */
    private volatile boolean shown;
    /** The resource block the page module set for the current document; read on WebView's network thread. */
    private volatile NetBlock blocking = NetBlock.NONE;

    private WebViewPage(Activity activity, Views.Listener listener, Views.Page page, WebViewAssetLoader assets) {
        this.activity = activity;
        this.listener = listener;
        this.page = page;
        this.assets = assets;
        website = !page.isForeground();
        // Accessibility services that include unimportant views can still walk
        // Chromium's virtual children. Expose them only for a revealed context.
        try (Perf.Span ignored = Perf.span("constructor", page.role)) {
            web = new WebView(activity) {
                @Override protected void onAttachedToWindow() {
                    super.onAttachedToWindow();
                    // The cover animation has finished when the view rejoins the hidden container.
                    applyClip();
                }

                @Override public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() {
                    return page.isContext() && !shown ? null : super.getAccessibilityNodeProvider();
                }
            };
        }
        // A WebView page always runs in a WebView profile.
        WebsiteSettings.apply(web, website, (WebViewSites) page.site);
    }

    /** A foreground or context view. The bridge listener and start script apply on the page's origins only. */
    @SuppressLint("RequiresFeature") // WebFeatures.supported() and the NAVIGATION_LISTENER check gate every feature call.
    static WebViewPage document(Activity activity, Views.Listener listener, WebViewAssetLoader assets, Views.Page page, String startScript) {
        WebViewPage tab = new WebViewPage(activity, listener, page, assets);
        WebViewCompat.addWebMessageListener(tab.web, Views.BRIDGE, page.origins, (view, message, sourceOrigin, isMainFrame, reply) -> {
            if (!isMainFrame) return;
            // Only the page agent posts bytes, and only for a download the shell asked it to read.
            if (message.getType() == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                if (tab.reply == reply) listener.blobBytes(page, message.getArrayBuffer());
                return;
            }
            String data = message.getData();
            if (data == null) return;
            if (data.startsWith(NetBlock.MESSAGE)) { tab.netMessage(data, reply); return; }
            tab.reply = reply;
            if (data.startsWith(Views.BLOB_MESSAGE)) listener.blobMessage(page, data);
            else listener.documentMessage(page, data);
        });
        if (startScript != null) {
            // A context's agent gets the network tap first, in the same script, so the tap's object is
            // there when the agent starts and gone before any website script runs. The closing read
            // removes it, and ends the early window, when the agent was built without the tap.
            boolean tap = page.isContext() && EngineFeatures.netTap(WebViewSites.ENGINE);
            String script = tap ? netScript(activity) + "\n;\n" + startScript + "\n;void window.__hackletNet;" : startScript;
            tab.script = WebViewCompat.addDocumentStartJavaScript(tab.web, script, page.origins);
        }
        tab.attach();
        if (page.isContext()) {
            if (Perf.hangProbe() && WebFeatures.has(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
                WebViewCompat.setWebViewRenderProcessClient(tab.web, new WebViewRenderProcessClient() {
                    @Override public void onRenderProcessUnresponsive(WebView view, WebViewRenderProcess renderer) {
                        page.probe.unresponsive();
                    }

                    @Override public void onRenderProcessResponsive(WebView view, WebViewRenderProcess renderer) {
                        page.probe.responsive();
                    }
                });
            }
            tab.web.setFocusable(false);
            tab.web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if (WebFeatures.has(WebViewFeature.NAVIGATION_LISTENER)) {
                WebViewCompat.addNavigationListener(tab.web, new NavigationListener() {
                    @Override public void onNavigationStarted(Navigation navigation) {
                        tab.moves++;
                        if (!navigation.isSameDocument()) page.probe.loading();
                    }

                    @Override public void onNavigationCompleted(Navigation navigation) {
                        if (navigation.didCommit()) tab.completed = navigation;
                    }
                });
            }
        }
        return tab;
    }

    /**
     * A window the revealed context opened. It shares the opener's site data and has no bridge or
     * start script. Its own windows load in place, so there is never more than one popup.
     */
    static WebViewPage popup(Activity activity, Views.Listener listener, Views.Page page) {
        WebViewPage tab = new WebViewPage(activity, listener, page, null);
        tab.web.getSettings().setSupportMultipleWindows(false);
        tab.attach();
        return tab;
    }

    private void attach() {
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((url, userAgent, disposition, mimeType, length) -> listener.download(page, url, userAgent, disposition, mimeType));
    }

    @Override public View view() { return web; }

    @Override public String url() { return web.getUrl(); }

    @Override public void load(String url) {
        if (page.probe != null) page.probe.loading();
        routing++;
        try (Perf.Span ignored = Perf.span("loadUrl", page.role)) {
            web.loadUrl(url);
        }
    }

    @Override public Object saveState() {
        if (rendererLost) return null;
        Bundle state = new Bundle();
        return web.saveState(state) == null ? null : state;
    }

    @Override public void restore(Object state, String url) {
        routing++;
        if (!(state instanceof Bundle) || web.restoreState((Bundle) state) == null) { web.loadUrl(url); return; }
        restoring = new java.util.ArrayList<>();
        web.postDelayed(this::restored, RESTORE_WAIT_MS);
    }

    @Override public void afterRestore(Runnable action) {
        if (restoring != null) restoring.add(action);
        else if (!destroyed) action.run();
    }

    /** The restored page committed, or waited long enough: the actions sent meanwhile run in order. */
    private void restored() {
        java.util.List<Runnable> actions = restoring;
        restoring = null;
        if (actions == null || destroyed) return;
        for (Runnable action : actions) action.run();
    }

    @Override public void replace(String url) {
        routing++;
        String replace = "(location.replace(" + JSONObject.quote(url) + "), true)";
        web.evaluateJavascript(replace, result -> {
            if (!destroyed && !"true".equals(result)) web.loadUrl(url);
        });
    }

    /**
     * When the page takes the click and starts no navigation within LINK_FALLBACK_MS of the script's
     * callback, the URL loads as before. The time counts from the callback, as in go().
     */
    @Override public void followLink(String url) {
        routing++;
        int before = moves;
        web.evaluateJavascript(FOLLOW_LINK + "(" + JSONObject.quote(url) + ")", result -> {
            if (destroyed) return;
            if (!"2".equals(result)) { web.loadUrl(url); return; }
            web.postDelayed(() -> {
                if (!destroyed && moves == before) web.loadUrl(url);
            }, LINK_FALLBACK_MS);
        });
    }

    /** Each step waits ROUTE_ANSWER_MS from its script's callback, as followLink and go() count. */
    @Override public void route(String url, boolean replace, String linkHint) {
        int id = ++routing;
        int docs = documents;
        routeHint = linkHint;
        if (!WebsitePage.tryLink(replace, linkHint)) { routeHistory(id, url, replace, docs); return; }
        int before = moves;
        long started = android.os.SystemClock.uptimeMillis();
        web.evaluateJavascript(FOLLOW_LINK + "(" + JSONObject.quote(url) + ")", result -> {
            if (destroyed || id != routing) return;
            boolean found = "1".equals(result) || "2".equals(result);
            if (!"2".equals(result)) {
                WebsitePage.logLink(page, routeHint, found, false, false, started);
                routeHistory(id, url, false, docs);
                return;
            }
            web.postDelayed(() -> {
                if (destroyed || id != routing) return;
                boolean moved = moves != before;
                WebsitePage.logLink(page, routeHint, true, true, moved, started);
                if (!moved) routeHistory(id, url, false, docs);
            }, ROUTE_ANSWER_MS);
        });
    }

    /**
     * A document the site started since `route` began (`docs`) is its answer: the check would run in
     * that document, or in the old one mid-unload, and a fallback load would land on top of it.
     */
    private void routeHistory(int id, String url, boolean replace, int docs) {
        long started = android.os.SystemClock.uptimeMillis();
        web.evaluateJavascript(ROUTE + "(" + JSONObject.quote(url) + ", " + replace + ")", result -> {
            if (destroyed || id != routing) return;
            if ("2".equals(result) || documents != docs) { WebsitePage.logRoute(page, "history", routeHint, true, started); return; }
            if (!"1".equals(result)) {
                WebsitePage.logRoute(page, "history", routeHint, false, started);
                routeLoad(url, replace, "3".equals(result));
                return;
            }
            web.postDelayed(() -> {
                if (destroyed || id != routing) return;
                web.evaluateJavascript(ROUTE_ANSWER, answer -> {
                    if (destroyed || id != routing) return;
                    boolean answered = "true".equals(answer) || documents != docs;
                    WebsitePage.logRoute(page, "history", routeHint, answered, started);
                    if (!answered) routeLoad(url, replace, true);
                });
            }, ROUTE_ANSWER_MS);
        });
    }

    /** The last step of `route`: a load that replaces the entry the history step made, if it made one. */
    private void routeLoad(String url, boolean replace, boolean changed) {
        WebsitePage.logRoute(page, "load", routeHint, false, android.os.SystemClock.uptimeMillis());
        if (changed || replace) replace(url);
        else load(url);
    }

    /**
     * Moves through history in the page, since WebView's own goBack() skips entries left without
     * a user gesture. If nothing starts moving within a second of the page running the script, the
     * native call runs; when it cannot move either, `unmoved` runs. The second counts from the
     * script's callback, so a busy renderer that has not run the script yet is not taken for a
     * page that cannot move.
     */
    @Override public void go(int delta, Runnable unmoved) {
        routing++;
        int before = moves;
        web.evaluateJavascript("history.go(" + delta + ")", ran -> web.postDelayed(() -> {
            if (destroyed || moves != before) return;
            if (web.canGoBackOrForward(delta)) { web.goBackOrForward(delta); return; }
            unmoved.run();
        }, HISTORY_FALLBACK_MS));
    }

    @Override public boolean ping(int id) {
        if (destroyed || rendererLost) return false;
        web.evaluateJavascript("1", value -> {
            if ("1".equals(value)) page.probe.answer(id);
        });
        return true;
    }

    // A renderer may serve several applets. Count successful automatic terminations by
    // profile, once per process loss, independently of the host's short crash window.
    private static final long HANG_WINDOW_MS = 10 * 60_000;
    private static final int AUTO_RECOVERIES = 2;
    private static final Map<String, java.util.ArrayDeque<Long>> terminations = new LinkedHashMap<>();

    private boolean repeatedHang() {
        long cutoff = android.os.SystemClock.elapsedRealtime() - HANG_WINDOW_MS;
        terminations.values().removeIf(times -> {
            while (!times.isEmpty() && times.getFirst() <= cutoff) times.removeFirst();
            return times.isEmpty();
        });
        var times = terminations.get(page.site.profile);
        return times != null && times.size() >= AUTO_RECOVERIES;
    }

    boolean reloadOnly(boolean confirmed) {
        if (!WebFeatures.has(WebViewFeature.GET_WEB_VIEW_RENDERER)
                || !WebFeatures.has(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)
                || page.rendererBlocked()) return true;
        // Don't count another automatic termination while a confirmed loss is overdue.
        if (!confirmed && !page.retrying && (page.reloadRequested || page.sharedReload || repeatedHang())) return true;
        for (Views.Page other : Views.Page.live) {
            if (!page.sharesProfile(other)) continue;
            if (other.isForeground()) return true;
            if (!(other.tab instanceof WebViewPage web) || !web.listener.presentsWebsite(other)) continue;
            // A background window keeps its website revealed. Ask before replacing it,
            // then protect only a sibling the user can still see at the time of the tap.
            if (!confirmed || (other != page && web.listener.windowVisible())) return true;
        }
        return false;
    }

    @SuppressLint("RequiresFeature")
    boolean terminateRenderer(boolean requested) {
        if (!WebFeatures.has(WebViewFeature.GET_WEB_VIEW_RENDERER)
                || !WebFeatures.has(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)) return false;
        WebViewRenderProcess renderer = WebViewCompat.getWebViewRenderProcess(web);
        if (renderer == null) return false;
        // Capture the affected views before termination. Each gets its own loss callback,
        // in no guaranteed order. A replacement view must never inherit the old request.
        List<Views.Page> affected = new ArrayList<>();
        for (Views.Page other : Views.Page.live) {
            if (other != page && page.sharesProfile(other) && other.tab instanceof WebViewPage sibling
                    && WebViewCompat.getWebViewRenderProcess(sibling.web) == renderer) affected.add(other);
        }
        if (!renderer.terminate()) return false;
        page.reloadRequested = requested;
        page.expectTermination();
        for (Views.Page other : affected) {
            other.expectTermination();
            other.sharedReload |= requested;
        }
        if (!requested) {
            terminations.computeIfAbsent(page.site.profile, key -> new java.util.ArrayDeque<>())
                .addLast(android.os.SystemClock.elapsedRealtime());
        }
        return true;
    }

    @Override public void reload() {
        if (page.probe != null) page.probe.loading();
        routing++;
        web.reload();
    }

    @Override public History history() {
        WebBackForwardList list = web.copyBackForwardList();
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < list.getSize(); i++) urls.add(list.getItemAtIndex(i).getUrl());
        return new History(list.getCurrentIndex(), list.getSize(), urls);
    }

    @Override public boolean canGoBack() { return web.canGoBack(); }

    @Override public void goBack() {
        routing++;
        web.goBack();
    }

    @SuppressLint("RequiresFeature") // MainActivity checks WEB_MESSAGE_LISTENER before creating any view.
    @Override public void post(String message) {
        if (reply != null) reply.postMessage(message);
    }

    @Override public Object channel() { return reply; }

    @Override public boolean postsBytes() { return WebFeatures.has(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER); }

    @SuppressLint("RequiresFeature") // Callers check postsBytes() first.
    @Override public void postBytes(byte[] bytes) {
        if (reply != null) reply.postMessage(bytes);
    }

    @Override public String userAgent() { return web.getSettings().getUserAgentString(); }

    @Override public void input(JSONArray events) throws Input.Refused {
        if (!Perf.awakeClip()) { Input.dispatch(web, events); return; }
        web.setClipBounds(null);
        try { Input.dispatch(web, events); }
        finally { applyClip(); }
    }

    /** Keep the full viewport and visible document while limiting drawing under the applet. */
    private void applyClip() {
        if (!page.isContext() || !Perf.awakeClip()) return;
        boolean covered = !shown && !page.fullScreen && !(web.getParent() instanceof Views.Revealed);
        web.setClipBounds(covered && "awake".equals(level) ? new Rect(0, 0, 1, 1) : null);
    }

    /**
     * WebView runs a hidden page as it runs a shown one; the shell's reparenting is enough. Only
     * the page module's resource block changes: it is lifted while the page is shown, and the
     * images it held back load without a reload.
     */
    @Override public void setRevealed(boolean revealed) {
        if (page.probe != null && shown != revealed) {
            if (revealed) page.probe.reset();
            else page.probe.covered();
        }
        shown = revealed;
        notifyMedia();
        applyClip();
        applyImages();
    }

    /** Never `pauseTimers()`: it stops every WebView in the process, the applet's own page too. */
    @Override public void setActivity(String level) {
        if (level.equals(this.level)) { applyClip(); return; }
        this.level = level;
        applyClip();
        if (page.probe != null) page.probe.resting("resting".equals(level));
        if ("resting".equals(level)) {
            web.setVisibility(View.INVISIBLE);
            web.onPause();
        } else {
            web.onResume();
            web.setVisibility("awake".equals(level) ? View.VISIBLE : View.INVISIBLE);
        }
        sampleFrames();
    }

    private int sampleId;

    // A callback loop itself requests frames. Keep it out of ordinary traces and CPU runs.
    private void sampleFrames() {
        if (!Perf.frameProbe() || !page.isContext() || destroyed || rendererLost) return;
        int id = ++sampleId;
        frameSnapshot(id, false);
        web.postDelayed(() -> {
            if (!destroyed && !rendererLost && id == sampleId) frameSnapshot(id, true);
        }, 3000);
    }

    private void frameSnapshot(int id, boolean end) {
        String state = "frames " + page.ref.optString("appletId") + " " + page.role + " " + level
            + " sample=" + id + " phase=" + (end ? "end" : "start") + " visibility=" + web.getVisibility()
            + " shown=" + web.isShown() + " window=" + web.getWindowVisibility()
            + " parent=" + (web.getParent() == null ? "none" : web.getParent().getClass().getName());
        Perf.log(state);
        String script = end ? """
            (() => {
              const sample = window.__mokshaFrameProbe;
              if (!sample) return null;
              delete window.__mokshaFrameProbe;
              return [document.visibilityState, Math.round(sample.count * 1000 / (performance.now() - sample.start))];
            })()
            """ : """
            (() => {
              const sample = window.__mokshaFrameProbe = { start: performance.now(), count: 0 };
              function frame() {
                if (window.__mokshaFrameProbe !== sample || performance.now() - sample.start > 3500) return;
                sample.count++;
                requestAnimationFrame(frame);
              }
              requestAnimationFrame(frame);
              return [document.visibilityState, null];
            })()
            """;
        web.evaluateJavascript(script, result -> {
            if (destroyed || rendererLost || id != sampleId || result == null) return;
            // Never log arbitrary page output.
            try {
                org.json.JSONArray values = new org.json.JSONArray(result);
                String visibility = values.optString(0);
                if (!"hidden".equals(visibility) && !"visible".equals(visibility)) return;
                Perf.log("document " + page.role + " sample=" + id + " visibility=" + visibility
                    + (end ? " rafPerS=" + values.optInt(1, -1) : ""));
            } catch (org.json.JSONException ignored) { /* Navigation interrupted the sample. */ }
        });
    }

    /** Turning it off fetches the images the shown document already references, without a reload. */
    @Override public void setLight(boolean on) {
        if (on == light) return;
        light = on;
        applyImages();
    }

    /** Images load unless the host made the page light or the page module blocks them while hidden. */
    private void applyImages() {
        boolean block = light || (!shown && blocking.images);
        if (web.getSettings().getBlockNetworkImage() != block) web.getSettings().setBlockNetworkImage(block);
    }

    /** The network script (`assets/moksha-webview/net.js`), read once. */
    private static String netScript;

    private static synchronized String netScript(android.content.Context context) {
        if (netScript != null) return netScript;
        try (java.io.InputStream in = context.getAssets().open("moksha-webview/net.js")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            for (int n; (n = in.read(chunk)) > 0; ) out.write(chunk, 0, n);
            netScript = out.toString("UTF-8");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("The WebView network script is missing from the APK", error);
        }
        return netScript;
    }

    /**
     * A message of the network script: a new document starts without a block, and a `block` from
     * the page module replaces the last one. Only the main frame's script reaches here.
     */
    private void netMessage(String data, JavaScriptReplyProxy sender) {
        if (!page.isContext()) return;
        try {
            JSONObject message = new JSONObject(data);
            String type = message.optString("type");
            if ("hacklet.net.document".equals(type)) mediaSubscriber = null;
            if ("hacklet.net.holdMedia".equals(type)) {
                mediaSubscriber = message.optBoolean("on") ? sender : null;
                notifyMedia();
                return;
            }
            if (!EngineFeatures.netBlock(WebViewSites.ENGINE)) return;
            blocking = NetBlock.BLOCK.equals(message.optString("type")) ? NetBlock.of(message) : NetBlock.NONE;
        } catch (org.json.JSONException error) {
            blocking = NetBlock.NONE;
        }
        applyImages();
        if (DebugLog.any && blocking != NetBlock.NONE) {
            DebugLog.log(page.ref.optString("appletId"), "website.block", "role", page.role, "rule", blocking.describe());
        }
    }

    @SuppressLint("RequiresFeature")
    private void notifyMedia() {
        if (mediaSubscriber == null || rendererLost || destroyed) return;
        mediaSubscriber.postMessage(shown ? "{\"type\":\"hacklet.media.shown\"}" : "{\"type\":\"hacklet.media.covered\"}");
    }

    @Override public void configurationChanged() { WebsiteSettings.configurationChanged(web, website); }

    private void endNativeDialog() {
        if (dialogFocus == null) return;
        activity.getWindow().getDecorView().getViewTreeObserver().removeOnWindowFocusChangeListener(dialogFocus);
        dialogFocus = null;
        page.dialog(false);
    }

    @Override public void destroy() {
        destroyed = true;
        endNativeDialog();
        restoring = null;
        reply = null;
        mediaSubscriber = null;
        if (!rendererLost) {
            if (script != null) script.remove();
            web.stopLoading();
            web.setWebChromeClient(null);
        }
        if (web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) web.getParent()).removeView(web);
        web.destroy();
    }

    /**
     * Reads the history list and the flags of the navigation that just committed. The listener's
     * navigation describes this commit only when it ended on the same URL; otherwise the flags
     * come from the start and history bookkeeping.
     */
    private Views.Committed committed() {
        Views.Committed result = new Views.Committed();
        WebBackForwardList list = web.copyBackForwardList();
        WebHistoryItem item = list.getCurrentItem();
        result.index = list.getCurrentIndex();
        result.size = list.getSize();
        result.url = item == null ? web.getUrl() : item.getUrl();
        if (completed != null && result.url != null && result.url.equals(completed.getUrl())) {
            result.sameDocument = completed.isSameDocument();
            result.reload = completed.isReload();
        } else {
            result.sameDocument = !startedSinceCommit;
            result.reload = startedSinceCommit && result.index == lastIndex && result.url != null && result.url.equals(lastUrl);
        }
        completed = null;
        startedSinceCommit = false;
        lastIndex = result.index;
        lastUrl = result.url;
        return result;
    }

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (!request.isForMainFrame()) return false;
            String url = request.getUrl().toString();
            String scheme = request.getUrl().getScheme();
            boolean web = "https".equals(scheme) || "http".equals(scheme);
            if (page.isForeground()) return !page.origins.contains(Views.origin(url));
            // A context browses any website; the bridge exists only on declared origins.
            if (web) return false;
            // Only the revealed page may hand a link to another app, and only from a tap. A server
            // redirect from a tapped link to mailto: arrives without a gesture and is blocked too.
            // A hidden context may with a `handoff` grant, which also lifts the block after trusted input.
            if (!SitePolicy.mayHandOff(page, SitePolicy.usersGesture(page, request.hasGesture(), SitePolicy.HANDOFF))) return true;
            listener.useGrant(page);
            android.content.Intent intent = Handoff.intent(url);
            if (intent == null) return true;
            if (listener.handOff(intent)) return true;
            String fallback = Handoff.fallback(url);
            if (fallback != null) view.loadUrl(fallback);
            else android.widget.Toast.makeText(activity, "No app can open this link", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            // Google's sign-in frames load its refusal in a subframe, which doUpdateVisitedHistory never sees.
            if (!request.isForMainFrame() && EngineFeatures.googleRefused(url.toString())) {
                view.post(() -> listener.featureNeeded(page, EngineFeatures.Feature.GOOGLE_SIGN_IN));
            }
            NetBlock rule = blocking;
            if (website && !shown && rule != NetBlock.NONE && !request.isForMainFrame() && rule.blocks(request)) return NetBlock.empty();
            String path = url.getPath();
            if (assets == null || !page.origins.contains(Views.origin(url.toString()))) return null;
            if (path != null && path.startsWith(Views.PICKED_FILES)) return listener.pickedFile(path.substring(Views.PICKED_FILES.length()));
            WebResourceResponse file = assets.shouldInterceptRequest(url);
            // Nothing else on the applet's origin exists: its origin never reaches the network.
            return file != null ? file : notFound();
        }

        // onPageStarted fires at commit, once per cross-document navigation, with the final URL.
        @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (Perf.trace() && !page.startedTraced) {
                page.startedTraced = true;
                Perf.mark(page.role + ".pageStarted");
            }
            endNativeDialog();
            page.reloadRequested = page.sharedReload = false;
            page.capturing = false;
            page.downloads = 0;
            // A document off the declared origins has no network script to start it without a block.
            if (blocking != NetBlock.NONE && !page.origins.contains(Views.origin(url))) {
                blocking = NetBlock.NONE;
                applyImages();
            }
            if (!page.isContext()) return;
            page.probe.documentChanged();
            startedSinceCommit = true;
            moves++;
            documents++;
            sampleFrames();
            listener.documentStarted(page, url);
        }

        // The callback's isReload is wrong for reloads; committed() takes the flags from the listener.
        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (EngineFeatures.googleRefused(url)) listener.featureNeeded(page, EngineFeatures.Feature.GOOGLE_SIGN_IN);
            if (page.opener != null) { listener.popupNavigated(page, url); return; }
            if (!page.isContext()) return;
            moves++;
            listener.contextNavigated(page, committed());
            if (restoring != null) web.post(WebViewPage.this::restored);
        }

        /** A hidden page can't ask; its server's error page shows, and Reload asks once it is shown. */
        @Override public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String host, String realm) {
            if (!SitePolicy.mayShowUi(page)) { handler.cancel(); return; }
            listener.httpAuth(page, new Requests.AuthRequest() {
                @Override public void proceed(String user, String password) { handler.proceed(user, password); }
                @Override public void cancel() { handler.cancel(); }
            }, host, realm);
        }

        /**
         * A hidden page's request is ignored rather than cancelled: WebView remembers a cancel for
         * the session, and ignoring lets the site ask again once it is shown.
         */
        @Override public void onReceivedClientCertRequest(WebView view, ClientCertRequest request) {
            if (!SitePolicy.mayShowUi(page)) { request.ignore(); return; }
            KeyChain.choosePrivateKeyAlias(activity, alias -> {
                if (alias == null) { request.cancel(); return; }
                new Thread(() -> {
                    try {
                        java.security.PrivateKey key = KeyChain.getPrivateKey(activity, alias);
                        java.security.cert.X509Certificate[] chain = KeyChain.getCertificateChain(activity, alias);
                        if (key == null || chain == null) request.cancel();
                        else request.proceed(key, chain);
                    } catch (android.security.KeyChainException | InterruptedException error) {
                        request.cancel();
                    }
                }, "moksha-client-cert").start();
            }, request.getKeyTypes(), request.getPrincipals(), request.getHost(), request.getPort(), null);
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            rendererLost = true;
            listener.rendererGone(page);
            page.reloadRequested = page.sharedReload = false;
            return true;
        }
    }

    @Override public void logConsoleCounts() {
        if (consoleErrors + consoleWarnings + consoleOther == 0) return;
        DebugLog.log(page.ref.optString("appletId"), "website.console", "role", page.role, "error", consoleErrors, "warning", consoleWarnings,
            "other", consoleOther, "origin", consoleOrigin);
        consoleErrors = consoleWarnings = consoleOther = 0;
    }

    private final class Chrome extends WebChromeClient {
        /** The media request being asked about; null once answered or withdrawn. */
        private PermissionRequest asking;
        /** The origin whose location question is open, or null, and its callback. */
        private String locating;
        private GeolocationPermissions.Callback located;
        /**
         * The question the website is withdrawing while its dialog closes. Every other answer
         * reaches its own request, including one a newer question replaced, which is refused.
         */
        private Object withdrawn;

        /**
         * With the applet's debug log on: the applet page's errors and warnings, cut short, with
         * their script path and line; for a website only a count per level and the origin, never
         * its text. Returning false keeps WebView's own logcat line.
         */
        @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
            if (!DebugLog.any) return false;
            android.webkit.ConsoleMessage.MessageLevel level = message.messageLevel();
            String appletId = page.ref.optString("appletId"), name = level.name().toLowerCase(java.util.Locale.ROOT);
            Uri source = Uri.parse(String.valueOf(message.sourceId()));
            if (!page.isForeground()) {
                if (level == android.webkit.ConsoleMessage.MessageLevel.ERROR) consoleErrors++;
                else if (level == android.webkit.ConsoleMessage.MessageLevel.WARNING) consoleWarnings++;
                else consoleOther++;
                // An inline script has no source address.
                consoleOrigin = source.getScheme() == null ? "inline" : source.getScheme() + "://" + source.getAuthority();
                if (consoleErrors + consoleWarnings + consoleOther >= CONSOLE_COUNT_MAX) logConsoleCounts();
            } else if (level == android.webkit.ConsoleMessage.MessageLevel.ERROR || level == android.webkit.ConsoleMessage.MessageLevel.WARNING) {
                String text = String.valueOf(message.message());
                DebugLog.log(appletId, "console", "level", name, "message", text.length() > CONSOLE_MAX_CHARS ? text.substring(0, CONSOLE_MAX_CHARS) : text,
                    "source", source.getPath(), "line", message.lineNumber());
            }
            return false;
        }

        /**
         * Website pages get protected media (EME, such as Widevine) without asking, shown or hidden,
         * like a browser's default. Camera and microphone only for the shown website, after the user
         * allows them. The applet's own page and MIDI are always refused.
         */
        @Override public void onPermissionRequest(PermissionRequest request) {
            boolean website = page.isContext() || page.opener != null;
            String media = null;
            Map<String, String> wanted = new LinkedHashMap<>();
            for (String resource : request.getResources()) {
                if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(resource)) { if (website) media = resource; }
                else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) wanted.put(SiteGrants.CAMERA, resource);
                else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) wanted.put(SiteGrants.MICROPHONE, resource);
            }
            if (wanted.isEmpty() || !SitePolicy.mayShowUi(page)) {
                if (media != null) request.grant(new String[] {media});
                else request.deny();
                return;
            }
            String protectedMedia = media;
            asking = request;
            listener.askSite(page, Views.origin(request.getOrigin().toString()), new ArrayList<>(wanted.keySet()), allowed -> {
                if (withdrawn == request) return;
                if (asking == request) asking = null;
                List<String> grant = new ArrayList<>();
                for (Map.Entry<String, String> entry : wanted.entrySet()) if (allowed.contains(entry.getKey())) grant.add(entry.getValue());
                if (!grant.isEmpty()) page.capturing = true;
                if (protectedMedia != null) grant.add(protectedMedia);
                if (grant.isEmpty()) { request.deny(); return; }
                request.grant(grant.toArray(new String[0]));
            });
        }

        /** WebView keeps nothing (`retain` false); `SiteGrants` remembers the answer instead. */
        @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            if (!SitePolicy.mayUse(page, SitePolicy.LOCATION)) { callback.invoke(origin, false, false); return; }
            listener.useGrant(page);
            locating = origin;
            located = callback;
            listener.askSite(page, Views.origin(origin), List.of(SiteGrants.LOCATION), allowed -> {
                if (withdrawn == callback) return;
                if (origin.equals(locating)) locating = null;
                callback.invoke(origin, allowed.contains(SiteGrants.LOCATION), false);
            });
        }

        @Override public void onGeolocationPermissionsHidePrompt() {
            if (locating == null) return;
            locating = null;
            withdraw(located);
        }

        @Override public void onPermissionRequestCanceled(PermissionRequest request) {
            if (asking != request) return;
            asking = null;
            withdraw(request);
        }

        private void withdraw(Object question) {
            withdrawn = question;
            try { listener.cancelAsk(); } finally { withdrawn = null; }
        }

        @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (!SitePolicy.mayShowUi(page)) return false;
            int mode = params.getMode();
            boolean open = mode == FileChooserParams.MODE_OPEN || mode == FileChooserParams.MODE_OPEN_MULTIPLE;
            return listener.chooseFiles(page, new Requests.FileRequest(params.getAcceptTypes(),
                mode == FileChooserParams.MODE_OPEN_MULTIPLE, open, callback::onReceiveValue));
        }

        @Override public void onShowCustomView(View view, CustomViewCallback callback) {
            // WebView ignores an exit inside this call, which would leave the page in fullscreen; exit after it.
            if (!SitePolicy.mayUse(page, SitePolicy.FULLSCREEN)) { web.post(callback::onCustomViewHidden); return; }
            listener.useGrant(page);
            listener.showFullScreen(new Requests.FullScreen(page, view, callback::onCustomViewHidden));
        }

        @Override public void onHideCustomView() { listener.hideFullScreen(); }

        @Override public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            return contextDialog("alert", message, null, result);
        }

        @Override public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            return contextDialog("confirm", message, null, result);
        }

        @Override public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
            return contextDialog("prompt", message, defaultValue, result);
        }

        @Override public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
            return contextDialog("beforeunload", message, null, result);
        }

        private boolean contextDialog(String kind, String message, String defaultValue, JsResult result) {
            if (!page.isContext() || page.isRevealed()) {
                // WebView owns the result and gives us no dismissal callback. Its dialog
                // takes window focus until the user answers. A popup already pauses probes.
                if (page.opener == null && dialogFocus == null) {
                    page.dialog(true);
                    View decor = activity.getWindow().getDecorView();
                    dialogFocus = focused -> { if (focused) endNativeDialog(); };
                    decor.getViewTreeObserver().addOnWindowFocusChangeListener(dialogFocus);
                    // A suppressed dialog never takes focus.
                    decor.postDelayed(() -> { if (decor.hasWindowFocus()) endNativeDialog(); }, 1000);
                }
                return false;
            }
            listener.jsDialog(page, kind, message == null ? "" : message, defaultValue, new Requests.DialogResult() {
                @Override public void confirm(String value) {
                    if (result instanceof JsPromptResult) ((JsPromptResult) result).confirm(value);
                    else result.confirm();
                }

                @Override public void cancel() { result.cancel(); }
            });
            return true;
        }

        /**
         * Only the revealed context opens a window, and only from a tap; a popup's own windows load
         * in place. A hidden context may too with a `window` grant, from the trusted tap that used it.
         * A tapped link goes to the host, which opens it in this context, in another
         * applet or in a popup. A script's window, such as a sign-in, opens as a popup at once so
         * it keeps `window.opener`.
         */
        @Override public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
            if (page.opener != null || !SitePolicy.usersGesture(page, isUserGesture, SitePolicy.WINDOW) || !SitePolicy.mayUse(page, SitePolicy.WINDOW)) return false;
            listener.useGrant(page);
            WebView.HitTestResult hit = view.getHitTestResult();
            String link = hit == null || hit.getType() != WebView.HitTestResult.SRC_ANCHOR_TYPE ? null : hit.getExtra();
            if (link != null && (link.startsWith("https:") || link.startsWith("http:"))) {
                listener.windowRequested(page, link);
                return false;
            }
            Views.Page popup = listener.openWindow(page);
            if (popup == null) return false;
            // A WebView opener's popup is always a WebView page (Views.popup follows the opener's engine).
            ((WebView.WebViewTransport) resultMsg.obj).setWebView(((WebViewPage) popup.tab).web);
            resultMsg.sendToTarget();
            return true;
        }

        @Override public void onCloseWindow(WebView window) { if (page.opener != null) listener.closeWindow(page); }
    }

    /**
     * A page module's resource block for one document of a hidden website: `image` through WebView's
     * image switch, so lifting it loads the images the document already references; `media` and
     * `font` by request, from the file extension or the headers WebView's loaders send; `urls` as
     * globs on the whole URL, where `*` matches any run of characters. Immutable, so WebView's
     * network thread reads it without a lock.
     */
    static final class NetBlock {
        /** The start of the network script's messages on the bridge; the page agent's messages never start so. */
        static final String MESSAGE = "{\"type\":\"hacklet.net.";
        static final String BLOCK = "hacklet.net.block";
        static final NetBlock NONE = new NetBlock(false, false, false, List.of(), List.of());
        private static final java.util.Set<String> MEDIA = java.util.Set.of("mp4", "m4v", "m4s", "m4a", "mov", "webm", "mkv", "ogg", "ogv", "oga",
            "opus", "mp3", "aac", "wav", "flac", "m3u8", "mpd", "ts");
        private static final java.util.Set<String> FONTS = java.util.Set.of("woff", "woff2", "ttf", "otf", "eot");

        final boolean images;
        private final boolean media, fonts;
        private final List<String> globs;
        private final List<java.util.regex.Pattern> urls;

        private NetBlock(boolean images, boolean media, boolean fonts, List<String> globs, List<java.util.regex.Pattern> urls) {
            this.images = images;
            this.media = media;
            this.fonts = fonts;
            this.globs = globs;
            this.urls = urls;
        }

        static NetBlock of(JSONObject message) {
            JSONArray types = message.optJSONArray("types");
            JSONArray patterns = message.optJSONArray("urls");
            java.util.Set<String> kinds = new java.util.HashSet<>();
            for (int i = 0; types != null && i < types.length(); i++) kinds.add(types.optString(i));
            List<String> globs = new ArrayList<>();
            List<java.util.regex.Pattern> urls = new ArrayList<>();
            for (int i = 0; patterns != null && i < patterns.length(); i++) {
                String glob = patterns.optString(i);
                if (glob.isEmpty()) continue;
                globs.add(glob);
                urls.add(glob(glob));
            }
            boolean images = kinds.contains("image"), media = kinds.contains("media"), fonts = kinds.contains("font");
            if (!images && !media && !fonts && urls.isEmpty()) return NONE;
            return new NetBlock(images, media, fonts, Collections.unmodifiableList(globs), Collections.unmodifiableList(urls));
        }

        private static java.util.regex.Pattern glob(String glob) {
            StringBuilder regex = new StringBuilder();
            String[] parts = glob.split("\\*", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) regex.append(".*");
                regex.append(java.util.regex.Pattern.quote(parts[i]));
            }
            return java.util.regex.Pattern.compile(regex.toString(), java.util.regex.Pattern.DOTALL);
        }

        /** Whether a subresource request of the hidden page is blocked. Images are left to the image switch. */
        boolean blocks(WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme();
            if (!"https".equals(scheme) && !"http".equals(scheme)) return false;
            String url = uri.toString();
            for (java.util.regex.Pattern pattern : urls) if (pattern.matcher(url).matches()) return true;
            if (!media && !fonts) return false;
            String path = uri.getPath() == null ? "" : uri.getPath();
            int dot = path.lastIndexOf('.');
            String extension = dot < 0 || dot < path.lastIndexOf('/') ? "" : path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            String accept = header(request, "Accept");
            if (fonts && (FONTS.contains(extension) || accept.startsWith("font/") || accept.startsWith("application/font"))) return true;
            if (media) {
                if (MEDIA.contains(extension) || accept.startsWith("video/") || accept.startsWith("audio/")) return true;
                // Chromium's media loader asks for a byte range with no compression.
                if (!header(request, "Range").isEmpty() && header(request, "Accept-Encoding").startsWith("identity;q=1")) return true;
            }
            return false;
        }

        private static String header(WebResourceRequest request, String name) {
            Map<String, String> headers = request.getRequestHeaders();
            if (headers == null) return "";
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (name.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) return entry.getValue().toLowerCase(java.util.Locale.ROOT);
            }
            return "";
        }

        /** The answer to a blocked request: no content, as if the server had nothing. */
        static WebResourceResponse empty() {
            return new WebResourceResponse("text/plain", "utf-8", 204, "No Content", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        String describe() {
            List<String> types = new ArrayList<>();
            if (images) types.add("image");
            if (media) types.add("media");
            if (fonts) types.add("font");
            return types + " " + globs;
        }
    }

    /** An empty 404, for a path on an applet's origin that has no file. */
    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
}
