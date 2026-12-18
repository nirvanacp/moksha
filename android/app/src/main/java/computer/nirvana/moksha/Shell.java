package computer.nirvana.moksha;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.ValueCallback;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import computer.nirvana.moksha.settings.Brand;
import computer.nirvana.moksha.settings.SettingsApp;
import computer.nirvana.moksha.settings.Sheets;
import computer.nirvana.moksha.ui.Connections;
import computer.nirvana.moksha.ui.CreateApplet;
import computer.nirvana.moksha.ui.MokshaMenu;
import computer.nirvana.moksha.ui.Notices;
import computer.nirvana.moksha.ui.Splash;
import computer.nirvana.moksha.ui.Tokens;
import computer.nirvana.moksha.ui.Ui;
import computer.nirvana.moksha.ui.WebsiteBar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One window's view tree. The manager window (`window` null) shows Home and the Moksha pages;
 * an applet window shows the applet container (hidden contexts, foreground, splash, the revealed
 * context with its website bar, Moksha button) and the Moksha pages above both. It executes
 * commands and reports user input; it holds no applet policy.
 */
final class Shell implements Views.Listener, Ui.Actions {
    /** The activity services the shell needs. */
    interface Owner {
        void send(JSONObject event);
        void launcherShown();
        boolean chooseFiles(Requests.FileRequest request, java.util.function.BooleanSupplier valid);
        void cancelInvalidFiles();
        /** Opens the system picker for the applet UI's `files.pick`; `callback` gets null when nothing usable was picked. */
        void chooseAppletFiles(String[] accept, boolean multiple, ValueCallback<Uri[]> callback, java.util.function.BooleanSupplier valid);
        /** The applet's "Hide in recent apps" choice changed; its window applies it. */
        void privacyChanged(String appletId);
        /** Opens the system picker for a bundle file, with its release record if the user picks one. */
        void pickAppletFile();
        /** Opens the system folder picker for a folder with a built applet. */
        void pickAppletFolder();
        Connections.Store connections();
        void storageSize(java.util.function.LongConsumer result);
        /**
         * Asks Android for these permissions, skipping those already held, and reports the granted
         * ones on the main thread, or null when the request was interrupted before the user answered.
         */
        void requestPermissions(String[] permissions, java.util.function.Consumer<Set<String>> granted);
    }

    private final Activity activity;
    private final Owner owner;
    /** The applet this window belongs to, or null for the manager. */
    private final String window;
    /** The shared sign-in, and the profiles of applets that keep their own, by applet id. */
    private final SiteData sites;
    private final Map<String, SiteData> profiles = new HashMap<>();
    /** The applets' own screens' profile, made on first use; never listed or cleared as a website's. */
    private SiteData uiSites;
    private final android.content.SharedPreferences state;
    private final Views views;
    private Tokens tokens;
    private final FrameLayout root;
    private final FrameLayout applet, sources, foreground;
    private final Splash splash;
    private final Views.Revealed revealed;
    /** Shows the revealed context's popup in place of the context, which keeps running behind it. */
    private final Views.PopupSheet popupSheet;
    private final WebsiteBar bar;
    private final View menu, barrier;
    /** The website bar with the revealed context or popup: the layer that slides up on reveal and fades on cover. */
    private final LinearLayout website;
    /** Lands the running reveal or cover motion in its final state, or null when none runs. */
    private Runnable motionEnd;
    /** Changes with every motion, so a late callback of an ended one does nothing. */
    private int motionToken;
    /** The cover's fade has begun. */
    private boolean fading;
    private final Ui ui;
    /** Moksha, the manager window's content; null in an applet window. */
    private final SettingsApp settingsApp;
    private final Connections connections;
    private final Notices notices;
    private final Map<String, Views.Page> pages = new HashMap<>();
    /** The saved history of each discarded context page, by view, until the host restores the page. */
    private final Map<String, Object> discarded = new HashMap<>();
    /** The applet UI's user actions, the tap that allows them, and its picked files. */
    private final UserActions actions;
    /** Hidden pages' open JavaScript dialogs by token, until answered or closed. */
    private final Map<Long, PendingDialog> dialogs = new HashMap<>();
    /** The website downloads of this window. */
    private final Downloads downloads;
    private static long nextDialog;
    private Views.Page revealedPage;
    /** The applet's own page drew its first frame with content, so it may show. */
    private boolean foregroundReady;
    /** The one window the revealed context opened, or null. */
    private Views.Page popup;
    /** The website question being asked, or null. */
    private Asking asking;
    /** Dismisses the open website sign-in prompt and cancels it, or null. */
    private Runnable cancelAuth;
    private String appletId, appletName;
    /** The user chose View website, so the next revealed context is their choice, not the applet's. */
    private boolean websiteChosen;
    private Requests.FullScreen customView;
    /** The container `customView` shows in, which records the user's touches on it, or null. */
    private Views.Revealed customFrame;
    private int visualState;
    /** Dialogs `destroy` closes: messages, choosers and settings prompts. */
    private final List<android.app.Dialog> dialogsShown = new ArrayList<>();
    /** The window is gone; dismiss listeners no longer navigate. */
    private boolean destroyed;
    /** The host's progress message for flows that have no page of their own. */
    private androidx.appcompat.app.AlertDialog progress;
    private TextView progressText;

    Shell(Activity activity, Owner owner, String window) {
        this.activity = activity;
        this.owner = owner;
        this.window = window;
        if (window != null && activity.getLastNonConfigurationInstance() instanceof Bars previous) retainedBars = previous;
        sites = WebViewSites.defaultProfile(activity);
        state = state(activity);
        views = new Views(activity, this);
        actions = new UserActions(activity, this, owner);
        downloads = new Downloads(activity, this);
        tokens = new Tokens(activity);
        ui = new Ui(activity, tokens, this);
        connections = new Connections(ui);
        notices = new Notices(ui, this::changeVersion);

        // Edge-to-edge Android draws transparent bars over the inset margins.
        root = new FrameLayout(activity) {
            private final android.graphics.Paint paint = new android.graphics.Paint();
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (!appletBars()) return;
                paint.setColor(bars.status());
                canvas.drawRect(0, 0, getWidth(), getPaddingTop(), paint);
                paint.setColor(bars.navigation());
                canvas.drawRect(0, getHeight() - getPaddingBottom(), getWidth(), getHeight(), paint);
                canvas.drawRect(0, getPaddingTop(), getPaddingLeft(), getHeight(), paint);
                canvas.drawRect(getWidth() - getPaddingRight(), getPaddingTop(), getWidth(), getHeight(), paint);
            }
        };
        root.setWillNotDraw(false);
        root.setBackgroundColor(tokens.surface);
        applyInsets(root);

        settingsApp = window == null ? new SettingsApp(activity, ui) : null;
        if (settingsApp != null) {
            // The manager window is Moksha, light whatever the system theme.
            settingsApp.hide();
            root.setBackgroundColor(Brand.PAGE);
            root.addView(settingsApp.root, new FrameLayout.LayoutParams(-1, -1));
        }

        applet = new FrameLayout(activity);
        sources = new FrameLayout(activity) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) { return true; }
        };
        sources.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        sources.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        applet.addView(sources, new FrameLayout.LayoutParams(-1, -1));
        barrier = new View(activity);
        barrier.setBackgroundColor(tokens.surface);
        barrier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        applet.addView(barrier, new FrameLayout.LayoutParams(-1, -1));
        // A finger lifted on the applet UI allows one user action. The website bar, the revealed
        // website and its popups sit above this container and keep their touches.
        foreground = new FrameLayout(activity) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) actions.tapped();
                return super.dispatchTouchEvent(event);
            }
        };
        applet.addView(foreground, new FrameLayout.LayoutParams(-1, -1));
        splash = new Splash(activity, tokens);
        applet.addView(splash, new FrameLayout.LayoutParams(-1, -1));
        // A revealed context sits below the website bar, which grows with the font size; the Moksha button stays on top of both.
        website = new LinearLayout(activity);
        website.setOrientation(LinearLayout.VERTICAL);
        bar = new WebsiteBar(activity, tokens, () -> { if (!closePopup()) owner.send(MokshaRuntime.windowEvent("websiteDone", window)); });
        bar.setOnUpdate(() -> { if (appletId != null) openSettings(MainActivity.SETTINGS_UPDATES, appletId); });
        bar.setVisibility(View.GONE);
        website.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        revealed = new Views.Revealed(activity);
        // A real touch on the shown website lets its own Share button share once.
        revealed.touched = () -> { if (revealedPage != null) revealedPage.touchedAt = SystemClock.uptimeMillis(); };
        revealed.setBackgroundColor(tokens.surface);
        revealed.setVisibility(View.GONE);
        website.addView(revealed, new LinearLayout.LayoutParams(-1, 0, 1));
        popupSheet = new Views.PopupSheet(activity);
        popupSheet.setBackgroundColor(tokens.surface);
        popupSheet.setVisibility(View.GONE);
        website.addView(popupSheet, new LinearLayout.LayoutParams(-1, 0, 1));
        applet.addView(website, new FrameLayout.LayoutParams(-1, -1));
        menu = MokshaMenu.button(tokens, this::openMenu);
        applet.addView(menu, menuLayout());
        // An applet window shows its container from the start, under the splash, until the applet starts.
        applet.setVisibility(window == null ? View.GONE : View.VISIBLE);
        root.addView(applet, new FrameLayout.LayoutParams(-1, -1));
        root.addView(ui.root(), new FrameLayout.LayoutParams(-1, -1));

        ui.pages.onChanged = this::applySystemBars;
        activity.setContentView(root);
        applySystemBars();
    }

    private record Bars(String entry, int status, int navigation, boolean darkIcons) {}
    private Bars bars, retainedBars;
    private String foregroundEntry;

    Object retainBars() { return bars; }

    void setBars(String status, String navigation, boolean dark) {
        bars = new Bars(foregroundEntry, Color.parseColor(status), Color.parseColor(navigation), dark);
        applySystemBars();
    }

    int browserToolbarColor() {
        return appletBars() ? bars.status() : tokens.surface;
    }

    private boolean appletBars() {
        return bars != null && inFront && foregroundReady && !destroyed && foregroundPage() != null
            && revealedPage == null && popup == null && customView == null && ui.pages.top() == null;
    }

    /** The manager window keeps Moksha's light bars; an applet window follows the appearance. */
    private void applySystemBars() {
        if (settingsApp != null) Brand.applySystemBars(activity);
        else if (appletBars()) tokens.applySystemBars(activity, bars.status(), bars.navigation(), bars.darkIcons());
        else tokens.applySystemBars(activity);
        root.invalidate();
    }

    private void clearForeground() {
        actions.clear();
        bars = null;
        foregroundEntry = null;
        foregroundReady = false;
        applySystemBars();
    }

    /** Replaces the content with S27; used when the WebView lacks required features. */
    static void unsupported(Activity activity) {
        Tokens tokens = new Tokens(activity);
        Ui ui = new Ui(activity, tokens, null);
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(tokens.surface);
        applyInsets(root);
        root.addView(Notices.webViewTooOld(ui, WebFeatures.providerVersion(activity)), new FrameLayout.LayoutParams(-1, -1));
        activity.setContentView(root);
        tokens.applySystemBars(activity);
    }

    /** The applet this window belongs to, or null for the manager. */
    String window() { return window; }

    Activity activity() { return activity; }

    // -----------------------------------------------------------------------------------------
    // Commands

    void showLauncher(JSONArray applets, long updatesCheckedAt) {
        destroyAll();
        deleteProfiles();
        ui.applets = applets;
        ui.updatesCheckedAt = updatesCheckedAt;
        appletId = null;
        applet.setVisibility(View.GONE);
        if (settingsApp != null) settingsApp.render();
        ui.pages.refresh();
        owner.launcherShown();
    }

    /** New launcher entries while an applet is open: the menu and open pages read them. */
    void updateApplets(JSONArray applets, long updatesCheckedAt) {
        ui.applets = applets;
        ui.updatesCheckedAt = updatesCheckedAt;
        if (settingsApp != null) settingsApp.refresh();
        ui.pages.refresh();
    }

    /** Every URL the open applet's pages have visited, for clearing cookies set on deeper paths. */
    @Override public List<String> visitedUrls() {
        List<String> urls = new ArrayList<>();
        for (Views.Page page : pages.values()) {
            urls.addAll(page.tab.history().urls());
        }
        return urls;
    }

    void showApplet(String id, String name, String accent, String icon) {
        destroyAll();
        ui.pages.clear();
        appletId = id;
        appletName = name;
        if (settingsApp != null) settingsApp.hide();
        applet.setVisibility(View.VISIBLE);
        splash.show(name, accent, icon);
        if (activity instanceof AppletActivity) ((AppletActivity) activity).describeTask(name, accent, icon);
        askWaitingFeature();
    }

    void createView(JSONObject ref, String url, JSONArray origins, String startScript) throws JSONException {
        discarded.remove(key(ref));
        openView(ref, url, origins, startScript, null);
    }

    /** The host discarded the context's page to free memory: the view goes, its history stays here. */
    void discardView(JSONObject ref) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        Object state = page.tab.saveState();
        destroyView(ref);
        if (state != null) discarded.put(key(ref), state);
    }

    /** Opens a discarded context's page again at its saved history, or at `url` when none was saved. */
    void restoreView(JSONObject ref, String url, JSONArray origins, String startScript) throws JSONException {
        openView(ref, url, origins, startScript, discarded.remove(key(ref)));
    }

    private void openView(JSONObject ref, String url, JSONArray origins, String startScript, Object state) throws JSONException {
        destroyView(ref);
        // The foreground is Moksha's own page in its own profile and renderer; only websites change sign-in.
        SiteData site = "foreground".equals(ref.optString("role")) ? uiSites() : sitesFor(ref.optString("appletId"));
        Views.Page page;
        try (Perf.Span ignored = Perf.trace() ? Perf.span("document", ref.optString("role")) : null) {
            page = views.document(ref, set(origins), startScript, site);
        }
        Perf.level(page, "awake");
        pages.put(key(ref), page);
        if (DebugLog.any) {
            DebugLog.log(ref.optString("appletId"), "view.create", "role", ref.optString("role"), "profile", site.profile,
                "engine", page.tab instanceof GeckoPage ? GeckoEngine.ID : WebViewSites.ENGINE);
        }
        if (page.isForeground()) {
            // The host's entry URL identifies both the applet and its installed revision.
            // Consume this handoff once. A later reload starts with the shell palette.
            foregroundEntry = url;
            if (retainedBars != null && url.equals(retainedBars.entry())) bars = retainedBars;
            retainedBars = null;
            foregroundReady = false;
            page.tab.view().setVisibility(View.INVISIBLE);
            foreground.addView(page.tab.view(), new FrameLayout.LayoutParams(-1, -1));
        } else {
            sources.addView(page.tab.view(), new FrameLayout.LayoutParams(-1, -1));
        }
        if (state != null) page.tab.restore(state, url);
        else page.tab.load(url);
    }

    void destroyView(JSONObject ref) {
        Views.Page page = pages.remove(key(ref));
        if (page == null) return;
        Perf.level(page, "absent");
        // A page still moving in or out lands first.
        if (motionEnd != null && page.tab.view().getParent() == revealed) finishMotion();
        if (DebugLog.any) {
            page.tab.logConsoleCounts();
            DebugLog.log(ref.optString("appletId"), "view.destroy", "role", ref.optString("role"));
        }
        closeDialogs(page);
        endGrant(page, false);
        downloads.drop(page);
        if (page == revealedPage) dropRevealed();
        else if (popup != null && popup.opener == page) closePopup();
        if (page.isForeground()) clearForeground();
        page.destroy();
    }

    /**
     * `push` first lets the page follow its own link to the URL, and loads the URL when the page
     * shows no such link or does not take the click. `replace` swaps the current history entry
     * through the page, falling back to a push when it cannot run script. `sameDocument` asks the
     * page to route to the URL itself, falling back to a load; see `WebsitePage.route`. `linkHint` is
     * the applet's `absent` or `present` for the route's link step, or null.
     */
    void loadUrl(JSONObject ref, String url, String mode, boolean sameDocument, String linkHint) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        page.tab.afterRestore(() -> {
            if (sameDocument) page.tab.route(url, "replace".equals(mode), linkHint);
            else if ("replace".equals(mode)) page.tab.replace(url);
            else page.tab.followLink(url);
        });
    }

    /**
     * Moves through the context's history in the page. When neither the page nor the engine can
     * move, the host hears `historyUnmoved` so a Back can fall through.
     */
    void historyGo(JSONObject ref, int delta) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        page.tab.afterRestore(() -> page.tab.go(delta, () -> {
            try { owner.send(Bridge.event("historyUnmoved").put("view", page.ref)); }
            catch (JSONException ignored) { /* Unreachable for these values. */ }
        }));
    }

    void probeRenderer(JSONObject ref, long token) {
        Views.Page page = pages.get(key(ref));
        if (page == null || page.probe == null) return;
        page.restartTap = actions.currentTap();
        page.probe.restart(token);
    }

    private boolean reloadOnly(Views.Page page) {
        return !(page.tab instanceof WebViewPage web) || web.reloadOnly(false);
    }

    @Override public void rendererUnresponsive(Views.Page page) {
        if (pages.get(key(page.ref)) != page || page.rendererBlocked()) return;
        try {
            owner.send(Bridge.event("rendererUnresponsive").put("view", page.ref).put("reloadOnly", reloadOnly(page)));
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    @Override public void rendererProbed(Views.Page page, long token, Boolean responsive) {
        if (pages.get(key(page.ref)) != page || page.rendererBlocked() || page.terminationPending()) responsive = null;
        // The host dispatches termination synchronously. Only a timed-out retry from a
        // foreground tap may skip automatic backoff, and it still cannot interrupt a shown page.
        boolean retry = Boolean.FALSE.equals(responsive) && page.tab instanceof WebViewPage
            && !page.isRevealed() && actions.consumeTap(page.restartTap);
        if (retry) page.reloadRequested = true;
        try {
            owner.send(Bridge.event("rendererProbed").put("view", page.ref).put("token", token)
                .put("responsive", responsive).put("reloadOnly", responsive == null || reloadOnly(page)));
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
        finally {
            if (retry && !page.terminating) page.reloadRequested = false;
        }
    }

    void terminateRenderer(JSONObject ref) {
        Views.Page page = pages.get(key(ref));
        if (page == null || !page.isContext() || page.terminationPending()) return;
        // Only WebView can report a process loss. If termination fails, recreating
        // the view would put it straight back in the blocked renderer.
        if (reloadOnly(page) || !((WebViewPage) page.tab).terminateRenderer()) showRendererReload(ref, false);
    }

    void showRendererReload(JSONObject ref, boolean recoverable) {
        Views.Page page = pages.get(key(ref));
        if (page == null || !page.isContext() || page.reloadPrompt != null || page.terminationPending()) return;
        page.reloadPrompt = show(Brand.dialog(activity).setTitle("Website not responding")
            .setMessage("Reload the website or give it more time?")
            .setPositiveButton("Reload", (d, w) -> {
                if (pages.get(key(ref)) != page || page.reloadPrompt != d || !page.reloadPrompt.isShowing()) return;
                if (page.terminationPending()) return;
                // Recheck every other view at tap time. Only this page may be visible.
                if (recoverable && page.tab instanceof WebViewPage web && !web.reloadOnly(true)) {
                    page.reloadRequested = true;
                    if (web.terminateRenderer()) return;
                    page.reloadRequested = false;
                }
                page.tab.reload();
                page.probe.recheckAfterPrompt();
            })
            .setNegativeButton("Wait", (d, w) -> {
                if (page.reloadPrompt == d) page.probe.recheckAfterPrompt();
            }));
        page.reloadPrompt.setOnDismissListener(d -> {
            if (page.reloadPrompt == d) page.reloadPrompt = null;
        });
    }

    void reload(JSONObject ref) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        page.tab.reload();
    }

    /**
     * Applies the level the host chose for a covered context. The foreground and the page the
     * user is looking at always run in full, and so does a page whose video fills the screen: the
     * level applies when the video closes.
     */
    void setActivity(JSONObject ref, String level) {
        Views.Page page = pages.get(key(ref));
        if (page == null || !page.isContext() || page == revealedPage) return;
        page.activity = level;
        if (customView != null && customView.page == page) return;
        if (DebugLog.any) {
            page.tab.logConsoleCounts();
            DebugLog.log(ref.optString("appletId"), "view.activity", "role", ref.optString("role"), "level", level);
        }
        page.applyActivity(level);
    }

    /**
     * The host makes a covered context light and lifts it before a reveal, so the page the user
     * sees always loads in full. The foreground is never light.
     */
    void setLight(JSONObject ref, boolean on) {
        Views.Page page = pages.get(key(ref));
        if (page == null || !page.isContext() || on && page == revealedPage) return;
        if (DebugLog.any) {
            page.tab.logConsoleCounts();
            DebugLog.log(ref.optString("appletId"), "view.light", "role", ref.optString("role"), "on", on);
        }
        page.tab.setLight(on);
    }

    /**
     * Runs the applet's own page and, while its window is in front but a website covers it, lets
     * it rest again after `FOREGROUND_PAUSE_MS`. Everything that gives the covered page work
     * calls this first: a message from the host, the window coming to the front, a change of
     * what covers it. WebView freezes a page paused for about a minute, and a frozen page runs no
     * timers and receives no messages, so the page must be running before its work arrives.
     */
    private void wakeForeground() {
        android.webkit.WebView web = web(foregroundPage());
        if (web == null || !inFront) return;
        bar.removeCallbacks(restSoon);
        bar.removeCallbacks(wakeAgain);
        web.onResume();
        if (foregroundCovered() && !Perf.activityOff()) bar.postDelayed(restSoon, FOREGROUND_PAUSE_MS);
    }

    /**
     * Pauses the applet's own page once it has been quiet while covered, or shortly after its
     * window leaves the front, late enough for it to save its state first. A covered page in
     * front wakes again every `FOREGROUND_WAKE_MS`, well before the freeze, so its own timers
     * keep running; a page whose window is behind runs again when the window returns.
     */
    private void restForeground() {
        Views.Page page = foregroundPage();
        android.webkit.WebView web = web(page);
        if (web == null || (inFront && !foregroundCovered())) return;
        if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "foreground.rest", "front", inFront);
        web.onPause();
        if (inFront) bar.postDelayed(wakeAgain, FOREGROUND_WAKE_MS);
    }

    private final Runnable restSoon = this::restForeground;
    private final Runnable wakeAgain = this::wakeForeground;

    /**
     * Reparents the context's WebView above the foreground and slides the website layer up over
     * the applet's page, which stays visible under it until the slide ends. Nothing reloads; the
     * page keeps running. A cover still fading lands first.
     */
    void revealContext(JSONObject ref, String title) {
        Views.Page page = pages.get(key(ref));
        if (page == null || !page.isContext()) return;
        // The host shows a live applet's revealed context again when its window resumes.
        if (revealedPage == page && motionEnd == null) { bar.setTitle(title); return; }
        endGrants();
        finishMotion();
        // A window a hidden context opened with its grant shows over the applet, not over a website.
        if (popup != null && popup.opener != revealedPage) closePopup();
        if (revealedPage != null && revealedPage != page) cover(false);
        if (revealedPage == page) { bar.setTitle(title); return; }
        if (DebugLog.any) DebugLog.log(ref.optString("appletId"), "context.reveal", "role", ref.optString("role"));
        // A hidden context's video may be full screen over the applet: its view is in the
        // full-screen frame then, so the video closes and the view is back before it moves.
        closeCustomView();
        View view = page.tab.view();
        detach(view);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        page.applyActivity("awake");
        revealed.addView(view, new FrameLayout.LayoutParams(-1, -1));
        revealed.setVisibility(View.VISIBLE);
        page.tab.setRevealed(true);
        bar.setTitle(title);
        bar.setUrl(page.tab.url());
        JSONObject entry = appletId == null ? null : ui.entry(appletId);
        bar.setReason(appletName, websiteChosen, entry != null && Ui.hasUpdate(entry));
        websiteChosen = false;
        bar.setVisibility(View.VISIBLE);
        MokshaMenu.tint(menu, tokens, true);
        revealedPage = page;
        int height = website.getHeight();
        if (animated() && height > 0) {
            int token = startMotion(this::showForeground);
            website.setTranslationY(height);
            website.animate().translationY(0f).setDuration(REVEAL_MS).setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> { if (token == motionToken) finishMotion(); });
        }
        showForeground();
    }

    /**
     * Returns the revealed WebView to the hidden contexts. The applet's page shows under the
     * website layer first; once it has drawn, or after `COVER_FENCE_MS`, the layer fades out and
     * the WebView moves back. The page counts as covered at once: the host's next level and light
     * apply to it while it fades. A reveal still sliding lands first.
     */
    void coverContext() { cover(true); }

    private void cover(boolean animate) {
        endGrants();
        finishMotion();
        Views.Page page = revealedPage;
        if (page == null) return;
        if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "context.cover", "role", page.role);
        closeCustomView();
        cancelPrompts();
        closePopup();
        revealedPage = null;
        stopCapture(page);
        View view = page.tab.view();
        view.clearFocus();
        view.setFocusable(false);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        page.tab.setRevealed(false);
        owner.cancelInvalidFiles();
        android.webkit.WebView web = web(foregroundPage());
        if (!animate || !animated() || web == null || !foregroundReady || !inFront || website.getHeight() == 0) {
            returnToSources(page);
            return;
        }
        int token = startMotion(() -> returnToSources(page));
        showForeground();
        boolean gecko = page.tab instanceof GeckoPage;
        web.postVisualStateCallback(token, new android.webkit.WebView.VisualStateCallback() {
            @Override public void onComplete(long id) { fadeCover((int) id, gecko); }
        });
        bar.postDelayed(() -> fadeCover(token, gecko), COVER_FENCE_MS);
    }

    /**
     * Fades the website layer off the applet's page. GeckoView draws to its own surface, which a
     * parent's alpha does not fade, so a Gecko page slides down instead.
     */
    private void fadeCover(int token, boolean gecko) {
        if (token != motionToken || motionEnd == null || fading) return;
        fading = true;
        android.view.ViewPropertyAnimator motion = website.animate().setDuration(COVER_MS).setInterpolator(new android.view.animation.AccelerateInterpolator());
        if (gecko) motion.translationY(website.getHeight());
        else motion.alpha(0f);
        motion.withEndAction(() -> { if (token == motionToken) finishMotion(); });
    }

    /** Hides the website layer, unless another page is revealed, and puts the page back with the hidden contexts. */
    @SuppressLint("AccessibilityFocus")
    private void returnToSources(Views.Page page) {
        if (customView != null && customView.page == page) closeCustomView();
        View view = page.tab.view();
        detach(view);
        if (revealedPage == null) {
            revealed.setVisibility(View.GONE);
            bar.setVisibility(View.GONE);
            MokshaMenu.tint(menu, tokens, false);
        }
        showForeground();
        // The page stays awake under the applet until the host sends its next level.
        if (pages.containsValue(page)) sources.addView(view, new FrameLayout.LayoutParams(-1, -1));
        menu.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    /** Takes the view out of whichever container holds it, so the next `addView` cannot find it with a parent. */
    private static void detach(View view) {
        if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
    }

    /** Whether the user's animator duration scale lets views move; at 0 every reveal and cover is instant. */
    private static boolean animated() {
        return android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    /** Starts a motion whose final state `end` sets. Returns its token. */
    private int startMotion(Runnable end) {
        motionEnd = end;
        fading = false;
        return ++motionToken;
    }

    /** Ends the running reveal or cover motion at once: the layer is reset and the motion's final state set. */
    private void finishMotion() {
        Runnable end = motionEnd;
        if (end == null) return;
        motionEnd = null;
        fading = false;
        motionToken++;
        website.animate().cancel();
        website.setAlpha(1f);
        website.setTranslationY(0f);
        end.run();
    }

    /**
     * A page the user stops seeing may not keep the camera or microphone they allowed while looking
     * at it. WebView has no call that ends a page's capture, so the page reloads.
     */
    private static void stopCapture(Views.Page page) {
        if (!page.capturing) return;
        page.capturing = false;
        page.tab.reload();
    }

    /** Hides the revealed container and forgets its page, leaving the WebView detached. */
    private void dropRevealed() {
        closePopup();
        if (revealedPage != null) revealed.removeView(revealedPage.tab.view());
        revealedPage = null;
        revealed.setVisibility(View.GONE);
        bar.setVisibility(View.GONE);
        MokshaMenu.tint(menu, tokens, false);
        showForeground();
    }

    void hapticsTick(String kind) {
        if (!inFront || !foregroundReady || foregroundCovered() || customView != null || ui.pages.top() != null) return;
        int feedback;
        switch (kind) {
            case "light": feedback = android.view.HapticFeedbackConstants.VIRTUAL_KEY; break;
            case "medium": feedback = android.view.HapticFeedbackConstants.LONG_PRESS; break;
            case "selection": feedback = android.view.HapticFeedbackConstants.CLOCK_TICK; break;
            default: return;
        }
        applet.performHapticFeedback(feedback);
    }

    /**
     * Shows the applet's own page once it is ready, and only while no website covers it. The
     * website bar with a revealed context or a popup fills the applet container. A WebView that
     * is only invisible still counts as a visible page to its engine, which keeps asking for
     * frames it never gets, so the covered page is also paused while it is quiet: its
     * `visibilityState` becomes "hidden" and its animations stop. A paused page runs scripts and
     * receives messages only until WebView freezes it, about a minute later, so the pause never
     * lasts that long (see `wakeForeground`). The page runs and is shown again in the same pass
     * that removes the website, before the next frame is drawn.
     */
    private void showForeground() {
        applySystemBars();
        Views.Page page = foregroundPage();
        android.webkit.WebView web = web(page);
        if (web == null) return;
        boolean covered = foregroundCovered();
        wakeForeground();
        int visibility = foregroundReady && !covered ? View.VISIBLE : View.INVISIBLE;
        if (web.getVisibility() == visibility) return;
        if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "foreground.shown", "shown", visibility == View.VISIBLE);
        web.setVisibility(visibility);
    }

    /** A website covers the applet's page; not while one moves in or out over it. */
    private boolean foregroundCovered() {
        if (motionEnd != null) return false;
        return revealed.getVisibility() == View.VISIBLE || popupSheet.getVisibility() == View.VISIBLE;
    }

    void postMessage(JSONObject ref, String payload) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        // The covered applet page may be paused; it runs before its message arrives.
        if (page.isForeground() && foregroundCovered()) wakeForeground();
        if (!Perf.trace()) { page.post(payload); return; }
        if (page.isForeground() && !page.emitTraced && payload.contains("\"name\":\"page.emit\"") && payload.contains("\"kind\":\"snapshot\"")) {
            page.emitTraced = true;
            Perf.mark("firstEmit");
            Perf.log("firstEmit " + ref.optString("appletId"));
        }
        android.os.Trace.beginSection("moksha.shell.postMessage");
        try { page.post(payload); }
        finally { android.os.Trace.endSection(); }
    }

    /**
     * Dispatches the page agent's trusted input to a hidden context, then reports `inputDone`.
     * A revealed context gets none, since input there would count as the user's own gesture.
     */
    void input(JSONObject ref, long token, JSONArray events) {
        Views.Page page = pages.get(key(ref));
        String refusal = null;
        if (page == null || !page.isContext()) refusal = "The page is gone";
        else if (page.isRevealed()) refusal = "Trusted input goes only to a hidden page";
        else {
            try {
                page.tab.input(events);
                page.trustedInputAt = SystemClock.uptimeMillis();
            }
            catch (Input.Refused refused) { refusal = refused.getMessage(); }
        }
        String message = refusal;
        if (DebugLog.any) DebugLog.log(ref.optString("appletId"), "input.trusted", "role", ref.optString("role"), "events", events.length(), "ok", message == null);
        // Answered after this command batch, since the host is still handling the event that sent it.
        bar.post(() -> {
            try {
                owner.send(Bridge.event("inputDone").put("view", ref).put("token", token)
                    .put("ok", message == null).put("message", message == null ? JSONObject.NULL : message));
            } catch (JSONException ignored) { /* Unreachable for these values. */ }
        });
    }

    /** Carries out a user action for the applet UI, after checking its tap. `view` is the context it concerns, or null. */
    void userAction(long token, JSONObject view, JSONObject action) {
        if (appletId == null) {
            JSONObject refusal = UserActions.done(token, "NOT_FOUND", "The applet is not open", null);
            bar.post(() -> owner.send(refusal));
            return;
        }
        actions.run(appletId, token, view, action);
    }

    @Override public void blobMessage(Views.Page page, String payload) { downloads.message(page, payload); }

    @Override public void blobBytes(Views.Page page, byte[] bytes) { downloads.bytes(page, bytes); }

    /**
     * Lets hidden context `view` use `kind` once within `GRANT_MS`, after the tap the caller used.
     * A new grant replaces an unused one. Returns the `userActionDone` answer.
     */
    JSONObject grant(long token, JSONObject view, String kind) {
        Views.Page page = view == null ? null : pages.get(key(view));
        if (page == null || !page.isContext()) return UserActions.done(token, "NOT_FOUND", "The website is gone", null);
        try {
            if (page.isRevealed()) return UserActions.done(token, null, null, new JSONObject().put("granted", true).put("expiresInMs", 0));
            endGrant(page, false);
            if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "grant.start", "role", page.role, "grant", kind);
            page.grant = kind;
            page.grantUntil = SystemClock.uptimeMillis() + SitePolicy.GRANT_MS;
            page.grantExpiry = () -> { if (page.grant != null) endGrant(page, false); };
            bar.postDelayed(page.grantExpiry, SitePolicy.GRANT_MS);
            return UserActions.done(token, null, null, new JSONObject().put("granted", true).put("expiresInMs", SitePolicy.GRANT_MS));
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    /** A page used its grant: it ends as used. A window grant leaves the page `GRANT_MS` to show the window the host may still ask for. */
    @Override public void useGrant(Views.Page page) {
        if (page.grant == null) return;
        if (SitePolicy.WINDOW.equals(page.grant)) page.windowUntil = SystemClock.uptimeMillis() + SitePolicy.GRANT_MS;
        endGrant(page, true);
    }

    /** Ends the page's grant, if any, and tells the host after the command batch under way. */
    private void endGrant(Views.Page page, boolean used) {
        String grant = page.grant;
        if (grant == null) return;
        page.grant = null;
        page.grantUntil = 0;
        if (page.grantExpiry != null) bar.removeCallbacks(page.grantExpiry);
        page.grantExpiry = null;
        if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "grant.end", "role", page.role, "grant", grant, "used", used);
        bar.post(() -> {
            try { owner.send(Bridge.event("grantEnded").put("view", page.ref).put("grant", grant).put("used", used)); }
            catch (JSONException ignored) { /* Unreachable for these values. */ }
        });
    }

    /** What the user sees changed, so no hidden page keeps the grant their tap gave. */
    private void endGrants() {
        for (Views.Page page : pages.values()) endGrant(page, false);
    }

    /** Posts picked files to the page agent of `ref`'s page, for its `attachFiles`. */
    void sendFiles(JSONObject ref, long token, JSONArray files) { actions.send(pages.get(key(ref)), token, files); }

    /** The applet let go of these picked files. */
    void releaseFiles(JSONArray ids) { actions.release(ids); }

    @Override public android.webkit.WebResourceResponse pickedFile(String id) { return actions.preview(id); }

    /** A context page's JavaScript dialog: the page waits until `result` is answered. */
    private static final class PendingDialog {
        final Views.Page page;
        final String kind, message, defaultValue;
        final Requests.DialogResult result;
        /** Moksha's dialog that shows it over the applet UI. */
        android.app.Dialog shown;

        PendingDialog(Views.Page page, String kind, String message, String defaultValue, Requests.DialogResult result) {
            this.page = page;
            this.kind = kind;
            this.message = message;
            this.defaultValue = defaultValue;
            this.result = result;
        }

        /** OK, with a prompt's `value` (its default when null), or Cancel. */
        void answer(boolean accept, String value) {
            if (!accept) result.cancel();
            else if ("prompt".equals(kind)) result.confirm(value != null ? value : defaultValue != null ? defaultValue : "");
            else result.confirm(null);
        }
    }

    /** Shows dialog `token` over the applet UI, titled with the page's origin; the website stays hidden. */
    private void showDialog(long token, PendingDialog dialog) {
        android.widget.EditText field = null;
        MaterialAlertDialogBuilder builder = computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle(Views.origin(String.valueOf(dialog.page.tab.url())))
            .setMessage(dialog.message);
        if ("prompt".equals(dialog.kind)) {
            LinearLayout form = new LinearLayout(activity);
            form.setPadding(tokens.dp(24), tokens.dp(8), tokens.dp(24), 0);
            field = authField("", android.text.InputType.TYPE_CLASS_TEXT);
            if (dialog.defaultValue != null) field.setText(dialog.defaultValue);
            form.addView(field, new LinearLayout.LayoutParams(-1, -2));
            builder.setView(form);
        }
        android.widget.EditText input = field;
        builder.setPositiveButton("OK", (d, w) -> closeDialog(token, true, input == null ? null : input.getText().toString()));
        if (!"alert".equals(dialog.kind)) builder.setNegativeButton("Cancel", (d, w) -> closeDialog(token, false, null));
        builder.setOnCancelListener(d -> closeDialog(token, false, null));
        dialog.shown = builder.show();
    }

    /** Ends dialog `token` with the user's answer, or cancels it, and tells the host its calls' deadlines run again. */
    private void closeDialog(long token, boolean accept, String value) {
        PendingDialog dialog = dialogs.remove(token);
        if (dialog == null) return;
        if (dialog.shown != null) dialog.shown.dismiss();
        dialog.page.dialog(false);
        dialog.answer(accept, value);
        // Sent after the current command batch, since a destroyView that closes it runs inside one.
        bar.post(() -> {
            try { owner.send(Bridge.event("jsDialogClosed").put("view", dialog.page.ref).put("token", token)); }
            catch (JSONException ignored) { /* Unreachable for these values. */ }
        });
    }

    /** The page navigated or is going away: its open dialogs are cancelled. */
    private void closeDialogs(Views.Page page) {
        if (page.reloadPrompt != null) page.reloadPrompt.dismiss();
        List<Long> open = new ArrayList<>();
        for (Map.Entry<Long, PendingDialog> entry : dialogs.entrySet()) if (entry.getValue().page == page) open.add(entry.getKey());
        for (long token : open) closeDialog(token, false, null);
    }

    /** Shows the foreground once its first frame with applet content is ready to draw. */
    void revealForeground() {
        Perf.mark("uiReady");
        Views.Page page = foregroundPage();
        android.webkit.WebView web = web(page);
        if (web == null) return;
        web.postVisualStateCallback(++visualState, new android.webkit.WebView.VisualStateCallback() {
            @Override public void onComplete(long requestId) {
                if (pages.get(key(page.ref)) != page) return;
                foregroundReady = true;
                showForeground();
                splash.hide();
                Perf.mark("splashHidden");
            }
        });
    }

    /** A running flow's message; null ends it. Moksha shows the add flow's own; others get a dialog. */
    void showProgress(String message) {
        if (settingsApp != null && settingsApp.progress(message) && message != null) return;
        if (message == null) {
            if (progress != null) progress.dismiss();
            progress = null;
            progressText = null;
            return;
        }
        if (progress != null) { progressText.setText(message); return; }
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(tokens.dp(24), tokens.dp(20), tokens.dp(24), tokens.dp(8));
        com.google.android.material.progressindicator.CircularProgressIndicator spinner =
            new com.google.android.material.progressindicator.CircularProgressIndicator(activity);
        spinner.setIndeterminate(true);
        spinner.setIndicatorColor(tokens.primary);
        row.addView(spinner, new LinearLayout.LayoutParams(-2, -2));
        progressText = tokens.text(message, Tokens.Type.BODY_LARGE, tokens.onSurface);
        LinearLayout.LayoutParams textLayout = new LinearLayout.LayoutParams(0, -2, 1);
        textLayout.setMarginStart(tokens.dp(16));
        row.addView(progressText, textLayout);
        progress = computer.nirvana.moksha.settings.Brand.dialog(activity).setView(row).setCancelable(false)
            .setNegativeButton("Cancel", (d, w) -> {
                progress = null;
                progressText = null;
                owner.send(Bridge.event("cancelFlow"));
            }).show();
    }

    /*
     * The add, review and install pages are Moksha pages. The Router hands them to the
     * manager window; an applet window that still gets one (no manager window exists) ends the
     * flow and opens Moksha, where the user starts it again.
     */

    void showRepositoryApplets(JSONObject command) {
        dismissProgress();
        if (settingsApp != null) settingsApp.repositoryApplets(command);
        else leaveFlow(true);
    }

    void showImportReview(JSONObject command) {
        dismissProgress();
        if (settingsApp != null) settingsApp.review(command);
        else leaveFlow(true);
    }

    void showInstalled(JSONObject command) {
        dismissProgress();
        if (settingsApp != null) settingsApp.installed(command);
        else leaveFlow(false);
    }

    /** An applet window got a flow page: it cancels the flow unless it already ended, and opens Moksha. */
    private void leaveFlow(boolean cancel) {
        if (cancel) owner.send(Bridge.event("cancelFlow"));
        goHome();
    }

    private void dismissProgress() {
        if (progress != null) progress.dismiss();
        progress = null;
        progressText = null;
    }

    void showError(String message) {
        dismissProgress();
        erasingDone();
        if (settingsApp != null && settingsApp.error(message)) return;
        show(computer.nirvana.moksha.settings.Brand.dialog(activity).setTitle("Moksha").setMessage(message).setPositiveButton("Close", null)
            .setOnDismissListener(d -> leaveIfEmpty()));
    }

    /** An applet window whose applet did not start has nothing to show after its message: Moksha opens instead. */
    private void leaveIfEmpty() {
        if (!destroyed && window != null && appletId == null && ui.pages.top() == null) goHome();
    }

    /**
     * The host answers an erase with a message ("Data cleared", or an error), and a removal with
     * new launcher entries; Moksha stops showing the applet as erasing on either.
     */
    private void erasingDone() {
        if (settingsApp == null) return;
        settingsApp.data().erasingDone();
        settingsApp.refresh();
    }

    /** "Go to Home" in an applet window opens the Moksha list; the manager already shows it. */
    @Override public void goHome() {
        if (window == null) return;
        try { activity.startActivity(new Intent(activity, MainActivity.class)); }
        catch (RuntimeException error) { activity.moveTaskToBack(true); }
    }

    /**
     * Opens a Moksha page for an applet ("info" or "report") from the Moksha menu. An
     * applet window starts the manager with the request as extras; the manager window shows its
     * launcher and goes there itself.
     */
    private void openSettings(String page, String id) {
        if (window == null) {
            if (settingsApp == null) return;
            settingsApp.openLink(page, id);
            menu("home");
            return;
        }
        Intent intent = new Intent(activity, MainActivity.class).putExtra(MainActivity.EXTRA_SETTINGS, page).putExtra(MainActivity.EXTRA_SETTINGS_APPLET, id);
        try { activity.startActivity(intent); }
        catch (RuntimeException error) { activity.moveTaskToBack(true); }
    }

    /** A deep link into Moksha the manager received; it shows once the launcher does. */
    void openSettingsLink(String page, String id) {
        if (settingsApp != null) settingsApp.openLink(page, id);
    }

    /** Update checks from the Updates page answer with a short toast; anything else gets a dialog. */
    void showInfo(String title, String message) {
        erasingDone();
        if (settingsApp != null && settingsApp.showsUpdates()) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            return;
        }
        show(computer.nirvana.moksha.settings.Brand.dialog(activity).setTitle(title).setMessage(message).setPositiveButton("Close", null));
    }

    /**
     * An applet that cannot open, an applet whose page stopped, or an import this version of Moksha cannot run.
     * `entry` is the applet's launcher entry; `details` is the host's text, used when the entry has no mismatches.
     */
    void showStatus(String kind, JSONObject entry, String details) {
        switch (kind) {
            case "rendererLost": notices.stopped(entry); break;
            case "importReceived": notices.imported(entry, details); break;
            default: notices.cantRun(entry, details); break;
        }
    }

    @Override public void openExternal(String url) {
        Intent intent = Handoff.intent(url);
        if (intent == null || !handOff(intent)) showError("No app can open " + url);
    }

    /**
     * Only the shown website downloads, since Android reports no tap for a download. The request
     * carries the site's cookies, so a signed-in file arrives instead of a sign-in page.
     */
    @Override public void download(Views.Page page, String url, String userAgent, String disposition, String mimeType) {
        if (!SitePolicy.mayUse(page, SitePolicy.DOWNLOAD)) return;
        useGrant(page);
        // A window that only started a download has nothing to show.
        if (page == popup && page.tab.history().size() == 0) bar.post(() -> { if (page == popup) closePopup(); });
        downloads.start(page, url, userAgent, disposition, mimeType);
    }

    /** The same policy as `download`, for a response the engine already holds; a refused one is closed. */
    @Override public void downloadResponse(Views.Page page, String url, java.io.InputStream body, String disposition, String mimeType, long length) {
        if (!SitePolicy.mayUse(page, SitePolicy.DOWNLOAD)) { Downloads.close(body); return; }
        useGrant(page);
        if (page == popup && page.tab.history().size() == 0) bar.post(() -> { if (page == popup) closePopup(); });
        downloads.saveResponse(page, url, body, disposition, mimeType, length);
    }

    /** Downloads `url` with the page's cookies through DownloadManager; false when it couldn't start. */
    boolean startDownload(Views.Page page, String url, String userAgent, String mimeType, String name) {
        return downloads.startDownload(page, url, userAgent, mimeType, name);
    }

    /**
     * Starts another app. Its activity, such as a browser or an app's own sign-in tab, gets a task
     * of its own instead of sitting on top of the applet's; the share chooser stays in the applet's.
     */
    @Override public boolean handOff(Intent intent) {
        if (!Intent.ACTION_CHOOSER.equals(intent.getAction())) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException error) {
            // A page names the target: no app, or an activity that is not exported or needs a permission.
            return false;
        }
    }

    /**
     * System Back: a fullscreen video, then the top Moksha page, then the popup's own history and
     * the popup itself. Returns whether the shell used it. The host does not track popup history,
     * so the popup's native goBack is enough.
     */
    boolean back() {
        if (closeCustomView()) return true;
        if (ui.pages.back()) return true;
        if (settingsApp != null && settingsApp.back()) return true;
        if (popup == null) return false;
        if (popup.tab.canGoBack()) popup.tab.goBack();
        else closePopup();
        return true;
    }

    /** Removes the popup and shows its opener again. Returns whether one was open. */
    private boolean closePopup() {
        Views.Page page = popup;
        if (page == null) return false;
        popup = null;
        closeCustomView();
        cancelPrompts();
        popupSheet.removeView(page.tab.view());
        popupSheet.setVisibility(View.GONE);
        page.destroy();
        owner.cancelInvalidFiles();
        if (revealedPage != null) {
            revealed.setVisibility(View.VISIBLE);
            revealedPage.tab.setRevealed(true);
            bar.setUrl(revealedPage.tab.url());
        } else {
            bar.setVisibility(View.GONE);
            MokshaMenu.tint(menu, tokens, false);
        }
        showForeground();
        return true;
    }

    /** Closes a fullscreen video. Returns whether one was showing, so Back stays local to the shell. */
    boolean closeCustomView() {
        if (customView == null) return false;
        Requests.FullScreen screen = customView;
        removeCustomView();
        screen.exit();
        return true;
    }

    /** The window is going away: every dialog it still shows closes with it. */
    void destroy() {
        destroyed = true;
        destroyAll();
        dismissProgress();
        for (android.app.Dialog dialog : dialogsShown) dialog.dismiss();
        dialogsShown.clear();
    }

    /** Shows `builder`'s dialog and keeps it, so `destroy` can close it. */
    private android.app.Dialog show(MaterialAlertDialogBuilder builder) {
        dialogsShown.removeIf(dialog -> !dialog.isShowing());
        android.app.Dialog dialog = builder.show();
        dialogsShown.add(dialog);
        return dialog;
    }

    /** Ends the open applet's pages and the questions about them. */
    private void destroyAll() {
        endGrants();
        finishMotion();
        downloads.destroy();
        if (featureDialog != null) {
            // Its dismiss listener runs later and asks no further question for this one.
            android.app.Dialog dialog = featureDialog;
            featureDialog = null;
            dialog.dismiss();
        }
        closeCustomView();
        cancelPrompts();
        dropRevealed();
        owner.cancelInvalidFiles();
        clearForeground();
        for (Views.Page page : pages.values()) closeDialogs(page);
        for (Views.Page page : pages.values()) page.destroy();
        pages.clear();
        discarded.clear();
    }

    // -----------------------------------------------------------------------------------------
    // View reports

    @Override public void documentStarted(Views.Page page, String url) {
        if (pages.get(key(page.ref)) != page) return;
        if (page.isForeground()) {
            bars = null;
            applySystemBars();
        }
        closeDialogs(page);
        endGrant(page, false);
        page.windowUntil = 0;
        try { owner.send(Bridge.event("documentStarted").put("view", page.ref).put("url", url)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    @Override public void documentMessage(Views.Page page, String payload) {
        if (pages.get(key(page.ref)) != page) return;
        boolean trace = Perf.trace();
        if (trace && !page.bridgeTraced) {
            page.bridgeTraced = true;
            Perf.mark(page.role + ".firstBridge");
        }
        if (trace) android.os.Trace.beginSection("moksha.shell.documentMessage");
        try { owner.send(Bridge.event("documentMessage").put("view", page.ref).put("payload", payload)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
        finally { if (trace) android.os.Trace.endSection(); }
    }

    @Override public void contextNavigated(Views.Page page, Views.Committed committed) {
        if (pages.get(key(page.ref)) != page) return;
        markOpened(activity, page.ref.optString("appletId"));
        if (page == revealedPage) bar.setUrl(committed.url);
        try {
            owner.send(Bridge.event("contextNavigated").put("view", page.ref).put("url", committed.url)
                .put("index", committed.index).put("size", committed.size)
                .put("canGoBack", committed.canGoBack()).put("canGoForward", committed.canGoForward())
                .put("sameDocument", committed.sameDocument).put("reload", committed.reload));
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    /** The dead WebView goes now; the host decides what the applet shows. A popup only closes. */
    @Override public void rendererGone(Views.Page page) {
        if (page == popup) { closePopup(); return; }
        if (pages.get(key(page.ref)) != page) return;
        pages.remove(key(page.ref));
        if (page.tab instanceof WebViewPage && customView != null && customView.page == page) removeCustomView();
        closeDialogs(page);
        endGrant(page, false);
        downloads.drop(page);
        if (page == revealedPage) dropRevealed();
        else if (popup != null && popup.opener == page) closePopup();
        if (page.isForeground()) clearForeground();
        page.destroy();
        try {
            owner.send(Bridge.event("rendererGone").put("view", page.ref)
                .put("reloadRequested", page.reloadRequested).put("sharedReload", page.sharedReload));
        }
        catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    @Override public void showFullScreen(Requests.FullScreen screen) {
        closeCustomView();
        customView = screen;
        applySystemBars();
        screen.view.setBackgroundColor(Color.BLACK);
        // The page's view leaves the revealed container, so this one records a real touch on the
        // full-screen website, which lets its own Share button share once.
        customFrame = new Views.Revealed(activity);
        customFrame.touched = () -> screen.page.touchedAt = SystemClock.uptimeMillis();
        customFrame.addView(screen.view, new FrameLayout.LayoutParams(-1, -1));
        root.addView(customFrame, new FrameLayout.LayoutParams(-1, -1));
        // A hidden context's video plays over the applet, so its page runs as a shown one.
        if (screen.page != revealedPage) screen.page.applyActivity("awake");
    }

    @Override public void hideFullScreen() {
        if (customView == null) return;
        removeCustomView();
    }

    private void removeCustomView() {
        Views.Page page = customView.page;
        customFrame.removeView(customView.view);
        root.removeView(customFrame);
        customFrame = null;
        customView = null;
        applySystemBars();
        // The page's level comes back a moment later, so a resting page still runs the exit's
        // fullscreenchange, which pauses its video and takes its full-screen styles away.
        bar.postDelayed(() -> {
            if (destroyed || (customView != null && customView.page == page) || page == revealedPage || page.activity == null || pages.get(key(page.ref)) != page) return;
            page.applyActivity(page.activity);
        }, FULL_SCREEN_EXIT_MS);
    }

    @Override public boolean chooseFiles(Views.Page page, Requests.FileRequest request) {
        if (DebugLog.any) DebugLog.log(page.ref.optString("appletId"), "files.pick", "role", page.role);
        return owner.chooseFiles(request, () -> (page == popup || pages.get(key(page.ref)) == page) && SitePolicy.mayShowUi(page));
    }

    /**
     * The opener keeps running behind the sheet, so `window.opener.postMessage` still reaches it,
     * but it is no longer shown: its prompts and fullscreen video close and its capture stops. A
     * hidden opener's sheet shows over the applet with the website bar, and Done or Back returns
     * to the applet.
     */
    @Override public Views.Page openWindow(Views.Page opener) {
        if (!mayOpenWindow(opener)) return null;
        opener.windowUntil = 0;
        endGrants();
        closePopup();
        closeCustomView();
        cancelPrompts();
        stopCapture(opener);
        popup = views.popup(opener);
        popupSheet.addView(popup.tab.view(), new FrameLayout.LayoutParams(-1, -1));
        popupSheet.setVisibility(View.VISIBLE);
        revealed.setVisibility(View.GONE);
        opener.tab.setRevealed(false);
        popup.tab.setRevealed(true);
        owner.cancelInvalidFiles();
        if (opener != revealedPage) {
            bar.setTitle(appletName);
            bar.setReason(appletName, true, false);
            bar.setVisibility(View.VISIBLE);
            MokshaMenu.tint(menu, tokens, true);
        }
        bar.setUrl(popup.tab.url());
        showForeground();
        return popup;
    }

    /** The revealed context, or a hidden one that used its window grant in the last `GRANT_MS`. */
    private boolean mayOpenWindow(Views.Page opener) {
        return opener == revealedPage || (opener.isContext() && SystemClock.uptimeMillis() < opener.windowUntil);
    }

    /** A tapped link asks for a new window; the host decides where it goes. */
    @Override public void windowRequested(Views.Page page, String url) {
        if (!mayOpenWindow(page)) return;
        try { owner.send(Bridge.event("windowRequested").put("view", page.ref).put("url", url)); }
        catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    /**
     * No applet uses the link's website: it opens in a popup sheet over the context that asked,
     * in the same sign-in. A context the user has since left gets no sheet.
     */
    void showWindow(JSONObject ref, String url) {
        Views.Page page = pages.get(key(ref));
        if (page == null) return;
        Views.Page window = openWindow(page);
        if (window != null) window.tab.load(url);
    }

    /** `window.close()` arrives inside the popup's own callback, so the view goes after it returns. */
    @Override public void closeWindow(Views.Page page) {
        bar.post(() -> { if (page == popup) closePopup(); });
    }

    @Override public void popupNavigated(Views.Page page, String url) {
        if (page == popup) bar.setUrl(url);
    }

    /** One website question: the dialog, then Android's own request. Answers once. */
    private final class Asking {
        final java.util.function.Consumer<Set<String>> result;
        android.app.Dialog dialog;
        boolean done;

        Asking(java.util.function.Consumer<Set<String>> result) { this.result = result; }

        void finish(Set<String> allowed) {
            if (done) return;
            done = true;
            if (asking == this) asking = null;
            if (dialog != null) dialog.dismiss();
            result.accept(allowed);
        }
    }

    /**
     * Moksha asks once per site and remembers the answer in `SiteGrants`; Android then asks for
     * its own permission if Moksha doesn't hold it yet. A refusal at either step refuses the site.
     * The Moksha dialog names only the permissions the site has not been answered for, and its
     * answer leaves the earlier ones as they were.
     */
    @Override public void askSite(Views.Page page, String origin, List<String> permissions, java.util.function.Consumer<Set<String>> allowed) {
        cancelPrompts();
        SiteGrants grants = page.site.grants();
        // A blocked permission stays blocked; the site still gets the others it asked for.
        List<String> open = new ArrayList<>();
        List<String> fresh = new ArrayList<>();
        for (String permission : permissions) {
            Boolean grant = grants.get(origin, permission);
            if (Boolean.FALSE.equals(grant)) continue;
            open.add(permission);
            if (grant == null) fresh.add(permission);
        }
        if (open.isEmpty()) { allowed.accept(Set.of()); return; }
        Asking ask = new Asking(allowed);
        asking = ask;
        if (fresh.isEmpty()) { askAndroid(ask, grants, origin, open); return; }
        List<String> earlier = new ArrayList<>(open);
        earlier.removeAll(fresh);
        ask.dialog = computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle(Ui.host(origin) + " wants to use your " + permissionNames(fresh))
            .setMessage("Only while you're looking at it. You can reset this in Settings, Sites & sign-ins.")
            .setPositiveButton("Allow", (d, w) -> {
                for (String permission : fresh) grants.set(origin, permission, true);
                askAndroid(ask, grants, origin, open);
            })
            .setNegativeButton("Don't allow", (d, w) -> {
                for (String permission : fresh) grants.set(origin, permission, false);
                if (earlier.isEmpty()) ask.finish(Set.of());
                else askAndroid(ask, grants, origin, earlier);
            })
            .setOnCancelListener(d -> ask.finish(Set.of()))
            .show();
    }

    /**
     * Android's own request. A permission Android refuses loses its Moksha grant too, so the
     * site asks in Moksha again instead of showing an allowed grant that has no effect. When
     * Android refuses for good, it no longer asks, so Moksha points to Android's settings. An
     * interrupted request refuses this time and keeps the grants. A question already cancelled,
     * because the user left the website, ignores Android's late answer.
     */
    private void askAndroid(Asking ask, SiteGrants grants, String origin, List<String> permissions) {
        List<String> android = new ArrayList<>();
        for (String permission : permissions) for (String name : androidPermissions(permission)) android.add(name);
        owner.requestPermissions(android.toArray(new String[0]), granted -> {
            if (ask.done) return;
            if (granted == null) { ask.finish(Set.of()); return; }
            Set<String> allowed = new LinkedHashSet<>();
            List<String> blocked = new ArrayList<>();
            for (String permission : permissions) {
                for (String name : androidPermissions(permission)) if (granted.contains(name)) { allowed.add(permission); break; }
                if (allowed.contains(permission)) continue;
                grants.forget(origin, permission);
                if (refusedForGood(permission)) blocked.add(permission);
            }
            ask.finish(allowed);
            if (!blocked.isEmpty()) showAndroidSettings(blocked);
        });
    }

    /** Android refuses without asking once the user denied a permission twice or chose "Don't ask again". */
    private boolean refusedForGood(String permission) {
        for (String name : androidPermissions(permission)) {
            if (activity.checkSelfPermission(name) == android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            if (activity.shouldShowRequestPermissionRationale(name)) return false;
        }
        return true;
    }

    private void showAndroidSettings(List<String> permissions) {
        show(computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle("Android blocks " + appName() + " from using your " + permissionNames(permissions))
            .setMessage("Allow it for " + appName() + " in Android's settings, under Permissions.")
            .setPositiveButton("Open settings", (d, w) -> openSettings(
                new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null))))
            .setNegativeButton("Not now", null));
    }

    /** The Android permissions behind a `SiteGrants` permission; any one of them is enough. */
    private static String[] androidPermissions(String permission) {
        switch (permission) {
            case SiteGrants.CAMERA: return new String[] { android.Manifest.permission.CAMERA };
            case SiteGrants.MICROPHONE: return new String[] { android.Manifest.permission.RECORD_AUDIO };
            case SiteGrants.LOCATION: return new String[] { android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION };
            default: return new String[0];
        }
    }

    private static String permissionNames(List<String> permissions) {
        if (permissions.contains(SiteGrants.CAMERA) && permissions.contains(SiteGrants.MICROPHONE)) return "camera and microphone";
        return permissions.isEmpty() ? "" : permissions.get(0);
    }

    @Override public void cancelAsk() {
        if (asking != null) asking.finish(Set.of());
    }

    /** Website prompts belong to the shown website; covering or closing it answers them with a refusal. */
    private void cancelPrompts() {
        cancelAsk();
        Runnable cancel = cancelAuth;
        cancelAuth = null;
        if (cancel != null) cancel.run();
    }

    /**
     * A context's JavaScript dialog pauses checks until the user answers.
     * The host only learns that it is open, so the page's calls stop using up their budget.
     */
    @Override public void jsDialog(Views.Page page, String kind, String message, String defaultValue, Requests.DialogResult result) {
        if (pages.get(key(page.ref)) != page) { result.cancel(); return; }
        long token = ++nextDialog;
        PendingDialog dialog = new PendingDialog(page, kind, message, defaultValue, result);
        page.dialog(true);
        dialogs.put(token, dialog);
        try { owner.send(Bridge.event("jsDialog").put("view", page.ref).put("token", token)); }
        catch (JSONException ignored) { /* Unreachable for these values. */ }
        showDialog(token, dialog);
    }

    /** A server's own sign-in prompt. Moksha passes the answer on and saves nothing. */
    @Override public void httpAuth(Views.Page page, Requests.AuthRequest handler, String host, String realm) {
        cancelPrompts();
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(tokens.dp(24), tokens.dp(8), tokens.dp(24), 0);
        android.widget.EditText user = authField("Username", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_NORMAL);
        android.widget.EditText password = authField("Password", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(user, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(-1, -2);
        below.topMargin = tokens.dp(12);
        form.addView(password, below);
        boolean[] answered = { false };
        Runnable cancel = () -> { if (!answered[0]) { answered[0] = true; handler.cancel(); } };
        android.app.Dialog dialog = computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle("Sign in to " + host)
            .setMessage(realm == null || realm.isEmpty() ? "The website asks for a username and password." : "The website says: " + realm)
            .setView(form)
            .setPositiveButton("Sign in", (d, w) -> {
                cancelAuth = null;
                if (answered[0]) return;
                answered[0] = true;
                handler.proceed(user.getText().toString(), password.getText().toString());
            })
            .setNegativeButton("Cancel", (d, w) -> { cancelAuth = null; cancel.run(); })
            .setOnCancelListener(d -> { cancelAuth = null; cancel.run(); })
            .show();
        cancelAuth = () -> { dialog.dismiss(); cancel.run(); };
    }

    private android.widget.EditText authField(String hint, int inputType) {
        android.widget.EditText field = new android.widget.EditText(activity);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        tokens.style(field, Tokens.Type.BODY_LARGE, tokens.onSurface);
        field.setHintTextColor(tokens.onSurfaceVariant);
        field.setPadding(tokens.dp(14), tokens.dp(12), tokens.dp(14), tokens.dp(12));
        field.setBackground(tokens.outlined(tokens.surface, tokens.outline, 12, false));
        return field;
    }

    /**
     * The system changed the font size or switched between light and dark. The activity keeps
     * running (the manifest handles `uiMode` and `fontScale`), so the applet and its pages survive;
     * website pages take the new text zoom and the native views the new colors.
     */
    void appearanceChanged() {
        // The font size can change without the appearance; website pages rescale either way.
        GeckoEngine.configurationChanged(activity.getResources().getConfiguration());
        for (Views.Page page : pages.values()) page.tab.configurationChanged();
        if (popup != null) popup.tab.configurationChanged();
        if (settingsApp != null) settingsApp.configurationChanged();
        followTheme();
    }

    /** Colors follow the Moksha theme, not the system: restyle when another window changed it. */
    void followTheme() {
        if (tokens.theme != Brand.theme()) restyle();
    }

    /** The person picked another Moksha theme in Settings: every native view takes its colors. */
    @Override public void themeChanged() {
        restyle();
        if (settingsApp != null) settingsApp.rebuild();
    }

    private void restyle() {
        // The activity's Material theme takes the new Moksha theme, so widgets and dialogs built from it match.
        activity.getTheme().applyStyle(Brand.style(), true);
        tokens = new Tokens(activity);
        ui.tokens = tokens;
        root.setBackgroundColor(settingsApp != null ? Brand.PAGE : tokens.surface);
        barrier.setBackgroundColor(tokens.surface);
        revealed.setBackgroundColor(tokens.surface);
        popupSheet.setBackgroundColor(tokens.surface);
        splash.restyle(tokens);
        bar.restyle(tokens);
        MokshaMenu.tint(menu, tokens, revealedPage != null);
        applySystemBars();
        ui.pages.rebuildAll();
    }

    // -----------------------------------------------------------------------------------------
    // Ui.Actions

    /** Opens an applet, or the offline notice when it can't work without a connection (see `opensNow`). */
    @Override public void openApplet(String id) {
        if (!opensNow(activity, id)) { notices.offline(id); return; }
        try { owner.send(Bridge.event("openApplet").put("appletId", id)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    /**
     * Opens a website link in the applet the user picked, or asks the host which applets use its
     * site when `appletId` is null. `external` marks a link another app shared, so a Back that
     * leaves the applet returns to that app.
     */
    void openUrl(String url, String appletId, boolean external) {
        if (appletId != null && !opensNow(activity, appletId)) { notices.offline(appletId); return; }
        try {
            owner.send(Bridge.event("openUrl").put("url", url).put("appletId", appletId == null ? JSONObject.NULL : appletId).put("external", external));
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    /**
     * Every opened link asks first: one "Open in" choice per applet that uses its website, then
     * "Create a new applet". The list has only the second choice when no applet uses the site.
     * Cancel returns to the app that shared the link.
     */
    void chooseApplet(String url, JSONArray applets, boolean external) {
        if (settingsApp != null) {
            chooseAppletSheet(url, applets, external);
            return;
        }
        int count = applets.length();
        String[] choices = new String[count + 1];
        String[] ids = new String[count];
        for (int i = 0; i < count; i++) {
            JSONObject entry = applets.optJSONObject(i);
            ids[i] = entry == null ? "" : entry.optString("appletId");
            choices[i] = "Open in " + (entry == null ? ids[i] : entry.optString("name", ids[i]));
        }
        choices[count] = "Create a new applet";
        show(computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle(linkTitle(url))
            .setItems(choices, (d, which) -> {
                if (which < count) openUrl(url, ids[which], external);
                else ui.pages.push(CreateApplet.TAG, () -> CreateApplet.page(ui, url), null, false);
            })
            .setNegativeButton("Cancel", (d, which) -> leaveFor(external))
            .setOnCancelListener(d -> leaveFor(external)));
    }

    /** The link chooser as a Moksha action sheet: the applets for its website, then "Create a new applet". */
    private void chooseAppletSheet(String url, JSONArray applets, boolean external) {
        List<Sheets.Item> items = new ArrayList<>();
        String repository = repositoryOf(url);
        if (repository != null) {
            items.add(new Sheets.Item(R.drawable.ns_download_circle, "Add applets from " + repository.replaceFirst("^gitlab:", ""), false, () -> {
                ui.pages.clear();
                settingsApp.addFromRepository(repository);
            }));
        }
        for (int i = 0; i < applets.length(); i++) {
            JSONObject entry = applets.optJSONObject(i);
            String id = entry == null ? "" : entry.optString("appletId");
            String name = entry == null ? id : entry.optString("name", id);
            items.add(new Sheets.Item(R.drawable.ns_external, "Open in " + name, false, () -> openUrl(url, id, external)));
        }
        items.add(new Sheets.Item(R.drawable.ns_plus, "Create a new applet", false,
            () -> ui.pages.push(CreateApplet.TAG, () -> CreateApplet.page(ui, url), null, false)));
        Sheets.actions(settingsApp.context(), linkTitle(url), items).setOnCancelListener(d -> leaveFor(external));
    }

    /**
     * The `owner/name` of a github.com repository link, or `gitlab:group/project` of a gitlab.com
     * project link, or null for any other link.
     */
    static String repositoryOf(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (host != null && (host.equalsIgnoreCase("gitlab.com") || host.equalsIgnoreCase("www.gitlab.com"))) return gitlabProjectOf(uri);
        if (host == null || !(host.equalsIgnoreCase("github.com") || host.equalsIgnoreCase("www.github.com"))) return null;
        List<String> path = uri.getPathSegments();
        if (path.size() < 2) return null;
        String name = path.get(1).endsWith(".git") ? path.get(1).substring(0, path.get(1).length() - 4) : path.get(1);
        return name.isEmpty() ? null : path.get(0) + "/" + name;
    }

    /** A gitlab.com link's project, everything before `/-/`, as `gitlab:group/project`; null for fewer than two parts. */
    private static String gitlabProjectOf(Uri uri) {
        List<String> project = new ArrayList<>();
        for (String part : uri.getPathSegments()) {
            if (part.equals("-")) break;
            project.add(part);
        }
        if (project.size() < 2) return null;
        String last = project.get(project.size() - 1);
        if (last.endsWith(".git")) project.set(project.size() - 1, last.substring(0, last.length() - 4));
        return "gitlab:" + String.join("/", project);
    }

    /** "Use another version" from a notice: the versions of the applet's repository, in Moksha. */
    private void changeVersion(JSONObject entry) {
        if (settingsApp == null) {
            openSettings(MainActivity.SETTINGS_VERSION, entry.optString("appletId"));
            return;
        }
        ui.pages.clear();
        settingsApp.changeVersion(entry);
    }

    /** A cancelled chooser for a link another app shared returns to that app, as Back would. */
    private void leaveFor(boolean external) {
        if (external) activity.moveTaskToBack(true);
    }

    /** The chooser's title: the link's host, or the link itself when it has none. */
    static String linkTitle(String url) {
        String host = Uri.parse(url).getHost();
        return host == null || host.isEmpty() ? url : host;
    }

    /** Sends an event that starts or continues a repository flow, whose pages come back here. */
    private void flowEvent(JSONObject event) {
        MokshaApp.runtime(activity).router.flowStarted(this);
        owner.send(event);
    }

    @Override public void addFromRepository(String input) {
        try { flowEvent(Bridge.event("addFromRepository").put("input", input)
            .put("credentials", Fetcher.credentials())); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    @Override public void pickFile() { owner.pickAppletFile(); }

    @Override public void pickFolder() { owner.pickAppletFolder(); }

    /** A zip or folder with several applets: which one to review. `cancelled` runs when the user picks none. */
    void chooseApplet(List<String> labels, java.util.function.IntConsumer chosen, Runnable cancelled) {
        android.content.Context context = settingsApp != null ? settingsApp.context() : Brand.themed(activity);
        boolean[] picked = {false};
        List<Sheets.Item> items = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            int index = i;
            items.add(new Sheets.Item(R.drawable.ns_file, labels.get(i), false, () -> {
                picked[0] = true;
                chosen.accept(index);
            }));
        }
        Sheets.actions(context, "Choose an applet", items).setOnDismissListener(d -> { if (!picked[0]) cancelled.run(); });
    }

    @Override public void chooseCandidate(String id, String version) {
        try { flowEvent(Bridge.event("chooseCandidate").put("appletId", id).put("version", version == null ? JSONObject.NULL : version)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    @Override public void cancelFlow() { owner.send(Bridge.event("cancelFlow")); }

    @Override public void reviewDecision(String reviewId, boolean accept, String replace) {
        try {
            flowEvent(Bridge.event("reviewDecision").put("reviewId", reviewId).put("accept", accept)
                .put("replace", replace == null ? JSONObject.NULL : replace));
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    @Override public void checkUpdates(String id, boolean manual) {
        try {
            JSONObject event = Bridge.event("checkUpdates").put("appletId", id == null ? JSONObject.NULL : id).put("manual", manual)
                .put("credentials", Fetcher.credentials());
            if (manual) flowEvent(event);
            else owner.send(event);
        }
        catch (JSONException ignored) { /* Unreachable for these values. */ }
    }

    @Override public void removeApplet(String id) { appletEvent("removeApplet", id); }

    @Override public void clearData(String id) {
        DebugLog.forget(activity, id);
        appletEvent("clearData", id);
    }

    @Override public void keepVersion(String id) { appletEvent("keepVersion", id); }

    @Override public void websiteDataRemoved() { owner.send(Bridge.event("websiteDataRemoved")); }

    @Override public void menu(String action) {
        try { owner.send(MokshaRuntime.windowEvent("menu", window).put("action", action)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    @Override public Connections.Store connections() { return owner.connections(); }

    @Override public SiteData sites() { return sites; }

    void preconnect(String id, String origin) {
        if (GeckoEngine.ID.equals(engine(state, id))) return;
        try {
            if (WebViewSites.canPreconnect()) {
                ((WebViewSites) sitesFor(id)).preconnect(origin);
                Perf.mark("preconnect");
            } else {
                Perf.mark("preconnectUnsupported");
            }
        } catch (RuntimeException unavailable) {
            // A failed hint must never interrupt a normal load.
            Perf.mark("preconnectFailed");
        }
    }

    private SiteData uiSites() {
        if (uiSites == null) uiSites = WebViewSites.ui(activity);
        return uiSites;
    }

    // -----------------------------------------------------------------------------------------
    // Separate sign-ins

    private static final String DELETE_PROFILES = "deleteProfiles";

    private static String profileKey(String appletId) { return "profile:" + appletId; }

    private static String profileNameKey(String appletId) { return "profileName:" + appletId; }

    private static android.content.SharedPreferences state(android.content.Context context) {
        return context.getSharedPreferences("hacklet-shell", android.content.Context.MODE_PRIVATE);
    }

    /** Each time the switch turns on the applet gets a new profile, so an old one that is still being deleted is never reused. */
    private static String profileName(android.content.SharedPreferences state, String appletId) {
        return state.getString(profileNameKey(appletId), "applet-" + appletId);
    }

    private String profileName(String appletId) { return profileName(state, appletId); }

    /**
     * The applet's own profile when it keeps a separate sign-in, otherwise the shared one, in the
     * engine the applet runs its websites in.
     */
    @Override public SiteData sitesFor(String appletId) {
        if (appletId == null) return sites;
        boolean gecko = GeckoEngine.ID.equals(engine(state, appletId));
        boolean separate = separateSignIn(appletId);
        if (!gecko && !separate) return sites;
        // Another window may have switched the applet to a new profile or engine, so the cached one must match.
        String name = separate ? profileName(appletId) : null;
        String key = (gecko ? GeckoEngine.ID : WebViewSites.ENGINE) + ":" + appletId;
        SiteData cached = profiles.get(key);
        if (cached == null || name != null && !name.equals(cached.profile) || name == null && !cached.isDefault()) {
            cached = sites(activity, gecko, name);
            profiles.put(key, cached);
        }
        return cached;
    }

    /** The same, for work outside a window, such as a cookie import. */
    static SiteData sitesFor(android.content.Context context, String appletId) {
        if (appletId == null) return WebViewSites.defaultProfile(context);
        android.content.SharedPreferences state = state(context);
        boolean gecko = GeckoEngine.ID.equals(engine(state, appletId));
        boolean separate = (gecko || WebViewSites.profilesSupported()) && state.getBoolean(profileKey(appletId), false);
        return sites(context, gecko, separate ? profileName(state, appletId) : null);
    }

    /** A profile of either engine; a null name is the engine's shared one. */
    private static SiteData sites(android.content.Context context, boolean gecko, String name) {
        if (gecko) return name == null ? GeckoSites.defaultProfile(context) : GeckoSites.profile(context, name);
        return name == null ? WebViewSites.defaultProfile(context) : WebViewSites.profile(context, name);
    }

    // -----------------------------------------------------------------------------------------
    // Website engine

    private static String engineKey(String appletId) { return "engine:" + appletId; }

    /** The engine an applet's website contexts run in: `webview` unless the applet was set to `gecko`. */
    private static String engine(android.content.SharedPreferences state, String appletId) {
        return state.getString(engineKey(appletId), WebViewSites.ENGINE);
    }

    /** Set once the applet first runs in GeckoView, so removing it also deletes its GeckoView sign-in. */
    private static String geckoUsedKey(String appletId) { return "engineUsed:" + appletId + ":gecko"; }

    @Override public String engine(String appletId) { return engine(state, appletId); }

    /** Whether the applet's websites run in GeckoView, or, with a null id, any installed applet's do. */
    static boolean usesGecko(android.content.Context context, String appletId) {
        android.content.SharedPreferences state = state(context);
        if (appletId != null) return GeckoEngine.ID.equals(engine(state, appletId));
        for (java.util.Map.Entry<String, ?> entry : state.getAll().entrySet()) {
            if (entry.getKey().startsWith("engine:") && GeckoEngine.ID.equals(entry.getValue())) return true;
        }
        return false;
    }

    /**
     * Starts GeckoView ahead of an applet that will need it: `appletId`'s, or any installed applet's
     * when null. `trigger` names the cause. Logs `engine.warm` with the time the start held the main
     * thread, and `engine.ready` with the time until the bridge extension installed, to the applet's
     * debug log, or to every log that is on when no applet is named. Main thread, posted by the caller.
     */
    static void warmEngine(android.content.Context context, String appletId, String trigger) {
        if (GeckoEngine.started() || !usesGecko(context, appletId)) return;
        long start = SystemClock.uptimeMillis();
        GeckoEngine.warm(context, () -> {
            if (DebugLog.any) DebugLog.logTo(appletId, "engine.ready", "trigger", trigger, "ms", SystemClock.uptimeMillis() - start);
        });
        if (DebugLog.any) DebugLog.logTo(appletId, "engine.warm", "trigger", trigger, "ms", SystemClock.uptimeMillis() - start);
    }

    @Override public void warmEngine(String appletId) { warmEngine(activity, appletId, "touch"); }

    /**
     * Moves the applet's websites to the other engine. Each engine keeps its own sign-ins, so the
     * applet starts signed out there and finds its old sign-ins again when it comes back. An open
     * applet reopens, as it does when its sign-in changes.
     */
    @Override public void setEngine(String appletId, String engine) {
        if (engine.equals(engine(appletId))) return;
        if (GeckoEngine.ID.equals(engine)) state.edit().putString(engineKey(appletId), engine).putBoolean(geckoUsedKey(appletId), true).apply();
        else state.edit().remove(engineKey(appletId)).apply();
        forgetProfile(appletId);
        try { owner.send(MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
        ui.pages.refresh();
    }

    // -----------------------------------------------------------------------------------------
    // Engine features

    /** Features an applet needed while it was not in front, keyed by applet id and feature; shared by every window. */
    private static final Map<String, EngineFeatures.Feature> featuresWaiting = new java.util.LinkedHashMap<>();
    /** Applet and feature pairs already asked about in this process: each is asked at most once. */
    private static final Set<String> featuresAsked = new java.util.HashSet<>();
    /** True between the window's resume and pause. */
    private boolean inFront;
    /** A paused split-screen window stays visible until onStop. */
    private boolean visible;
    /** How long the applet's page keeps running after its last work while covered or behind. */
    private static final long FOREGROUND_PAUSE_MS = 2000;
    /** How long the website layer slides up on reveal, and fades on cover. */
    private static final long REVEAL_MS = 250, COVER_MS = 180;
    /** The longest a cover waits for the applet's page to draw before the website fades anyway. */
    private static final long COVER_FENCE_MS = 400;
    /** How long a page that left full screen runs before its activity level comes back. */
    private static final long FULL_SCREEN_EXIT_MS = 500;
    /** How long a covered applet page stays paused at most: half the time WebView takes to freeze it. */
    private static final long FOREGROUND_WAKE_MS = 30_000;
    /** The open engine-switch question, or null. */
    private android.app.Dialog featureDialog;

    private static String featureKey(String appletId, EngineFeatures.Feature feature) { return appletId + "\n" + feature.key; }

    private static String engineAskKey(String appletId, EngineFeatures.Feature feature) { return "engineAsk:" + appletId + ":" + feature.key; }

    /**
     * The applet ran into a feature its engine lacks. The switch question waits until the applet is
     * in front, and is asked at most once per process; "Don't ask again" keeps it from coming back.
     */
    static void featureNeeded(android.content.Context context, String appletId, EngineFeatures.Feature feature) {
        if (appletId == null || appletId.isEmpty()) return;
        android.content.SharedPreferences state = state(context);
        if (EngineFeatures.switchTarget(feature, engine(state, appletId)) == null || state.getBoolean(engineAskKey(appletId, feature), false)) return;
        String key = featureKey(appletId, feature);
        if (featuresAsked.contains(key)) return;
        featuresWaiting.put(key, feature);
    }

    @Override public void featureNeeded(Views.Page page, EngineFeatures.Feature feature) {
        featureNeeded(activity, page.ref.optString("appletId"), feature);
        askWaitingFeature();
    }

    void visibilityChanged(boolean visible) { this.visible = visible; }

    @Override public boolean windowVisible() { return visible; }

    @Override public boolean windowInFront() { return inFront; }

    @Override public boolean presentsWebsite(Views.Page page) {
        return page == revealedPage || (customView != null && customView.page == page);
    }

    void frontChanged(boolean front) {
        inFront = front;
        // Revealed and full-screen pages skip setActivity. The host ignores hang reports
        // while suspended, so end the old check even if the page stays revealed.
        for (Views.Page page : pages.values()) {
            if (page.probe != null) page.probe.windowChanged();
        }
        applySystemBars();
        if (DebugLog.any) DebugLog.log(appletId, "window.front", "front", front);
        bar.removeCallbacks(restSoon);
        bar.removeCallbacks(wakeAgain);
        if (front) wakeForeground();
        else if (!Perf.activityOff()) bar.postDelayed(restSoon, FOREGROUND_PAUSE_MS);
        askWaitingFeature();
    }

    /** Asks about the first feature the applet in front is waiting on, one question at a time. */
    void askWaitingFeature() {
        if (!inFront || appletId == null || featureDialog != null || activity.isFinishing()) return;
        for (Map.Entry<String, EngineFeatures.Feature> waiting : featuresWaiting.entrySet()) {
            if (!waiting.getKey().equals(featureKey(appletId, waiting.getValue()))) continue;
            featuresWaiting.remove(waiting.getKey());
            String to = EngineFeatures.switchTarget(waiting.getValue(), engine(appletId));
            if (to == null) { askWaitingFeature(); return; }
            featuresAsked.add(waiting.getKey());
            askSwitch(appletId, appletName, waiting.getValue(), to, true);
            return;
        }
    }

    /** Applet info's "Needs GeckoView on this phone" row: the user asked, so it always shows. */
    @Override public void offerSeparateSignIn(String id) {
        JSONObject entry = ui.entry(id);
        String to = EngineFeatures.switchTarget(EngineFeatures.Feature.SEPARATE_SIGN_IN, engine(id));
        if (entry == null || to == null || featureDialog != null) return;
        askSwitch(id, entry.optString("name"), EngineFeatures.Feature.SEPARATE_SIGN_IN, to, false);
    }

    private void askSwitch(String id, String name, EngineFeatures.Feature feature, String to, boolean offerQuiet) {
        boolean gecko = GeckoEngine.ID.equals(to);
        String from = gecko ? "WebView" : "GeckoView", target = gecko ? "GeckoView" : "Android WebView";
        String title = feature == EngineFeatures.Feature.SEPARATE_SIGN_IN
            ? "A separate sign-in needs GeckoView on this phone" : feature.title + " doesn't work in " + from;
        MaterialAlertDialogBuilder builder = computer.nirvana.moksha.settings.Brand.dialog(activity).setTitle(title)
            .setMessage("Run " + name + " in " + target + " instead? You will need to sign in to its websites again.");
        com.google.android.material.checkbox.MaterialCheckBox quiet = null;
        if (offerQuiet) {
            quiet = new com.google.android.material.checkbox.MaterialCheckBox(activity);
            quiet.setText("Don't ask again for this applet");
            FrameLayout box = new FrameLayout(activity);
            box.setPadding(tokens.dp(20), tokens.dp(8), tokens.dp(24), 0);
            box.addView(quiet);
            builder.setView(box);
        }
        com.google.android.material.checkbox.MaterialCheckBox remember = quiet;
        featureDialog = builder
            .setNegativeButton("Not now", null)
            .setPositiveButton("Switch to " + target, (dialog, which) -> setEngine(id, to))
            .setOnDismissListener(dialog -> {
                if (remember != null && remember.isChecked()) state.edit().putBoolean(engineAskKey(id, feature), true).apply();
                // `destroyAll` already let go of it, and the next applet asks its own questions.
                if (featureDialog != dialog) return;
                featureDialog = null;
                askWaitingFeature();
            })
            .show();
    }

    @Override public void addToHomeScreen(String appletId) {
        MokshaApp.runtime(activity).shortcuts.pin(activity, ui.entry(appletId),
            () -> showInfo("Add to home screen", "Your launcher can't add icons. Open the applet from " + appName() + "."));
    }

    // -----------------------------------------------------------------------------------------
    // Notifications

    @Override public boolean notificationsOn(String appletId) { return MokshaApp.runtime(activity).notifications.on(appletId); }

    /**
     * Android 13+ asks the user first. When Android refuses for good, or notifications are off
     * for the whole app, Moksha points to Android's notification settings.
     */
    @Override public void setNotificationsOn(String appletId, boolean on, java.util.function.Consumer<Boolean> result) {
        Notifications notifications = MokshaApp.runtime(activity).notifications;
        JSONObject entry = ui.entry(appletId);
        if (!on || entry == null) { notifications.turnOff(appletId); result.accept(false); return; }
        if (Build.VERSION.SDK_INT < 33) { turnOnNotifications(entry, result); return; }
        String permission = android.Manifest.permission.POST_NOTIFICATIONS;
        owner.requestPermissions(new String[] { permission }, granted -> {
            if (granted != null && granted.contains(permission)) { turnOnNotifications(entry, result); return; }
            result.accept(false);
            if (granted != null && !activity.shouldShowRequestPermissionRationale(permission)) showNotificationSettings(entry.optString("name"));
        });
    }

    private void turnOnNotifications(JSONObject entry, java.util.function.Consumer<Boolean> result) {
        MokshaApp.runtime(activity).notifications.turnOn(entry);
        result.accept(true);
        if (!androidx.core.app.NotificationManagerCompat.from(activity).areNotificationsEnabled()) showNotificationSettings(entry.optString("name"));
    }

    /** The launcher label (Moksha, or Moksha Dev), as Android's own settings show it. */
    private String appName() { return activity.getString(R.string.app_name); }

    private void showNotificationSettings(String name) {
        show(computer.nirvana.moksha.settings.Brand.dialog(activity)
            .setTitle("Android blocks notifications from " + appName())
            .setMessage("Allow them for " + appName() + " in Android's settings, so " + name + " can notify you.")
            .setPositiveButton("Open settings", (d, w) -> openSettings(
                new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.getPackageName())))
            .setNegativeButton("Not now", null));
    }

    /** Some phones, such as restricted profiles and some vendor builds, lack a settings screen. */
    private void openSettings(Intent intent) {
        try { activity.startActivity(intent); }
        catch (RuntimeException error) { showError("This phone has no settings screen for that. Open Android's settings for " + appName() + " yourself."); }
    }

    @Override public boolean separateSignInAvailable() { return WebViewSites.profilesSupported(); }

    @Override public boolean separateSignIn(String appletId) {
        return (WebViewSites.profilesSupported() || GeckoEngine.ID.equals(engine(state, appletId))) && state.getBoolean(profileKey(appletId), false);
    }

    /**
     * Turning it on starts the applet signed out in a new profile; turning it off returns it to the
     * shared sign-in and deletes its profile once no WebView uses it. An open applet reopens.
     */
    @Override public void setSeparateSignIn(String appletId, boolean on) {
        if (on == separateSignIn(appletId)) return;
        Set<String> pending = new LinkedHashSet<>(state.getStringSet(DELETE_PROFILES, Set.of()));
        if (on) {
            String name = "applet-" + appletId + "-" + Long.toString(System.currentTimeMillis(), 36);
            state.edit().putBoolean(profileKey(appletId), true).putString(profileNameKey(appletId), name).apply();
        } else {
            queueDeletion(state, appletId, pending);
            state.edit().remove(profileKey(appletId)).remove(profileNameKey(appletId)).putStringSet(DELETE_PROFILES, pending).apply();
        }
        forgetProfile(appletId);
        // Kept page values may show the other sign-in's account.
        appletEvent("websiteDataRemoved", appletId);
        // The applet restarts in its new sign-in wherever it runs; the host ignores this for an applet that is not running.
        try { owner.send(MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
        ui.pages.refresh();
    }

    /**
     * A new applet starts in its own profile. It has not run yet, so unlike `setSeparateSignIn`
     * there are no kept page values to forget and nothing to reload.
     */
    @Override public void startSeparateSignIn(String appletId) {
        if (separateSignIn(appletId) || !WebViewSites.profilesSupported()) return;
        String name = "applet-" + appletId + "-" + Long.toString(System.currentTimeMillis(), 36);
        state.edit().putBoolean(profileKey(appletId), true).putString(profileNameKey(appletId), name).apply();
    }

    // -----------------------------------------------------------------------------------------
    // Debug log

    @Override public boolean debugLog(String appletId) { return DebugLog.on(appletId); }

    /** The applet restarts so its pages log, or stop logging, from their first event. */
    @Override public void setDebugLog(String appletId, boolean on) {
        if (on == DebugLog.on(appletId)) return;
        DebugLog.set(activity, appletId, on);
        try { owner.send(MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
        ui.pages.refresh();
    }

    @Override public boolean debugLogExists(String appletId) { return DebugLog.exists(appletId); }

    @Override public void shareDebugLog(String appletId) { appletEvent("exportLog", appletId); }

    /**
     * The host exports the log as for sharing, and the router saves its answer to Downloads.
     * Android 8 and 9 write the public folder only with the storage permission, asked here first.
     */
    @Override public void saveDebugLog(String appletId) {
        if (Build.VERSION.SDK_INT >= 29) { exportToDownloads(appletId); return; }
        String permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE;
        if (activity.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) { exportToDownloads(appletId); return; }
        owner.requestPermissions(new String[] { permission }, granted -> {
            if (granted != null && granted.contains(permission)) exportToDownloads(appletId);
            else android.widget.Toast.makeText(activity, appName() + " needs storage access to save to Downloads", android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    private void exportToDownloads(String appletId) {
        MokshaApp.runtime(activity).router.saveNextExport(appletId);
        appletEvent("exportLog", appletId);
    }

    /** The host deletes the files on its log thread and answers `logDeleted`, which refreshes the page. */
    @Override public void deleteDebugLog(String appletId) { appletEvent("deleteLog", appletId); }

    /** Rebuilds the open settings pages after something they show changed outside this window. */
    void refreshPages() { if (!destroyed) ui.pages.refresh(); }

    /** Clears WebView's in-memory cache through one of this window's WebView pages; false when it has none. */
    boolean trimWebCache() {
        if (destroyed) return false;
        for (Views.Page page : pages.values()) {
            if (page.tab instanceof WebViewPage) { ((WebViewPage) page.tab).web.clearCache(false); return true; }
        }
        return false;
    }

    // -----------------------------------------------------------------------------------------
    // Hide in recent apps

    private static String privacyKey(String appletId) { return "applet-privacy/" + appletId; }

    static boolean hiddenInRecents(android.content.Context context, String appletId) {
        return state(context).getBoolean(privacyKey(appletId), false);
    }

    @Override public boolean hiddenInRecents(String appletId) { return state.getBoolean(privacyKey(appletId), false); }

    @Override public void setHiddenInRecents(String appletId, boolean on) {
        if (on) state.edit().putBoolean(privacyKey(appletId), true).apply();
        else state.edit().remove(privacyKey(appletId)).apply();
        owner.privacyChanged(appletId);
    }

    /**
     * Android 13+ can leave the Recents card blank on its own. Earlier versions only offer
     * FLAG_SECURE, which also blocks screenshots and screen recording of the window.
     */
    static void applyPrivacy(Activity activity, String appletId) {
        boolean hidden = hiddenInRecents(activity, appletId);
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!hidden);
        else if (hidden) activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        else activity.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    /** This window lets go of a removed or erased applet's profile. */
    void forgetProfile(String appletId) {
        profiles.remove(WebViewSites.ENGINE + ":" + appletId);
        profiles.remove(GeckoEngine.ID + ":" + appletId);
    }

    /** A removed or erased applet's separate sign-in goes with it. */
    static void forgetProfile(android.content.Context context, String appletId) {
        android.content.SharedPreferences state = state(context);
        if (!state.getBoolean(profileKey(appletId), false)) return;
        Set<String> pending = new LinkedHashSet<>(state.getStringSet(DELETE_PROFILES, Set.of()));
        queueDeletion(state, appletId, pending);
        state.edit().remove(profileKey(appletId)).remove(profileNameKey(appletId)).putStringSet(DELETE_PROFILES, pending).apply();
    }

    /** A removed or erased applet's Moksha choices go with it. */
    static void forgetApplet(android.content.Context context, String appletId) {
        forgetProfile(context, appletId);
        android.content.SharedPreferences.Editor edit = state(context).edit()
            .remove(privacyKey(appletId)).remove(engineKey(appletId)).remove(geckoUsedKey(appletId)).remove(openedKey(appletId));
        OPENED.remove(appletId);
        DebugLog.forget(context, appletId);
        for (EngineFeatures.Feature feature : EngineFeatures.Feature.values()) edit.remove(engineAskKey(appletId, feature));
        edit.apply();
    }

    /**
     * Queues the applet's separate sign-in for deletion in each engine it ran in. GeckoView's is
     * queued only when the applet ever used GeckoView, so deleting it never starts GeckoView for nothing.
     */
    private static void queueDeletion(android.content.SharedPreferences state, String appletId, Set<String> pending) {
        String name = profileName(state, appletId);
        pending.add(deletionEntry(WebViewSites.ENGINE, name));
        if (state.getBoolean(geckoUsedKey(appletId), false)) pending.add(deletionEntry(GeckoEngine.ID, name));
    }

    /**
     * A profile waiting for deletion is stored as `<engine>:<name>`, so each engine deletes its
     * own. An entry without a prefix was written before engines existed and is a WebView profile.
     */
    private static String deletionEntry(String engine, String profile) { return engine + ":" + profile; }

    /** Deletes the profiles waiting for deletion; one a page still holds waits for the next launcher. */
    private void deleteProfiles() {
        Set<String> pending = new LinkedHashSet<>(state.getStringSet(DELETE_PROFILES, Set.of()));
        if (pending.isEmpty()) return;
        pending.removeIf(this::deleteProfile);
        state.edit().putStringSet(DELETE_PROFILES, pending).apply();
    }

    /** Returns whether the entry's profile is gone. An engine this build does not run keeps its entry. */
    private boolean deleteProfile(String entry) {
        String prefix = WebViewSites.ENGINE + ":";
        if (entry.startsWith(prefix)) return WebViewSites.delete(activity, entry.substring(prefix.length()));
        String gecko = GeckoEngine.ID + ":";
        if (entry.startsWith(gecko)) return GeckoSites.delete(activity, entry.substring(gecko.length()));
        if (entry.matches("[a-z]+:.*")) return false;
        return WebViewSites.delete(activity, entry);
    }

    @Override public void storageSize(java.util.function.LongConsumer result) { owner.storageSize(result); }

    @Override public boolean inAppDrawer(String appletId) { return MokshaApp.runtime(activity).drawer.has(appletId); }

    @Override public boolean pinnedToHome(String appletId) { return Shortcuts.pinned(activity, appletId); }

    @Override public void openConnections(String appletId) { connections.open(appletId); }

    @Override public void openSite(String appletId, String url) { openUrl(url, appletId, false); }

    private void appletEvent(String type, String id) {
        try { owner.send(Bridge.event(type).put("appletId", id)); }
        catch (JSONException ignored) { /* Unreachable for string values. */ }
    }

    /**
     * Whether an applet may open now: always with a connection, and without one when it opened
     * before, so its websites' data and its own data are on the phone and it can show them. An
     * applet that never opened has nothing to show offline. Every way in follows this rule: Home,
     * links, and shortcuts and drawer entries through `AppletEntryActivity`.
     */
    static boolean opensNow(android.content.Context context, String appletId) {
        return online(context) || state(context).getBoolean(openedKey(appletId), false);
    }

    private static final Set<String> OPENED = new java.util.HashSet<>();

    /** A website of the applet loaded, so it has data to open with offline. */
    private static void markOpened(android.content.Context context, String appletId) {
        if (appletId.isEmpty() || !OPENED.add(appletId)) return;
        state(context).edit().putBoolean(openedKey(appletId), true).apply();
    }

    private static String openedKey(String appletId) { return "opened:" + appletId; }

    @SuppressWarnings("deprecation")
    private static boolean online(android.content.Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return true;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    // -----------------------------------------------------------------------------------------
    // The Moksha button and menu

    /** Top end, 6 dp from the edges, inside the website bar's free end while a website shows. */
    private FrameLayout.LayoutParams menuLayout() {
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(tokens.dp(48), tokens.dp(48), Gravity.TOP | Gravity.END);
        layout.setMargins(tokens.dp(6), tokens.dp(8), tokens.dp(6), tokens.dp(6));
        return layout;
    }

    private void openMenu() {
        if (appletId == null) return;
        String url = revealedPage != null ? revealedUrl() : contextUrl();
        MokshaMenu.show(ui, appletName == null ? appletId : appletName, ui.entry(appletId), url, revealedPage != null, this::menuAction);
    }

    private void menuAction(MokshaMenu.Action action) {
        switch (action) {
            case HOME: menu("home"); return;
            case RELOAD: menu("reload"); return;
            case VIEW_WEBSITE: websiteChosen = true; menu("viewWebsite"); return;
            case INFO: if (appletId != null) openSettings(MainActivity.SETTINGS_INFO, appletId); return;
            case REPORT: if (appletId != null) openSettings(MainActivity.SETTINGS_REPORT, appletId); return;
            case SERVICES: if (appletId != null) connections.open(appletId); return;
            case OPEN_IN_BROWSER: { String url = revealedUrl(); if (url != null) openExternal(url); return; }
            case COPY_LINK: { String url = revealedUrl(); if (url != null) tokens.copy("Link", url); return; }
            default:
        }
    }

    /** The URL of the applet's first website context, shown in the menu over the applet's own screens. */
    private String contextUrl() {
        for (Views.Page page : pages.values()) if (page.isContext() && page.tab.url() != null) return page.tab.url();
        return null;
    }

    /** What the user sees: the popup while one is open, otherwise the revealed context. */
    private String revealedUrl() {
        if (popup != null) return popup.tab.url();
        return revealedPage == null ? null : revealedPage.tab.url();
    }

    private Views.Page foregroundPage() {
        for (Views.Page page : pages.values()) if (page.isForeground()) return page;
        return null;
    }

    /** The page's WebView. Null for no page and for a page of another engine, which the foreground never is. */
    private static android.webkit.WebView web(Views.Page page) {
        return page != null && page.tab instanceof WebViewPage ? ((WebViewPage) page.tab).web : null;
    }

    boolean hasForeground() { return foregroundPage() != null; }

    /** The page `ref` names, or null. */
    Views.Page page(JSONObject ref) { return pages.get(key(ref)); }

    private static String key(JSONObject ref) { return ref.optString("appletId") + "\n" + ref.optString("role"); }

    private static Set<String> set(JSONArray values) throws JSONException {
        Set<String> result = new LinkedHashSet<>();
        for (int i = 0; i < values.length(); i++) result.add(values.getString(i));
        return result;
    }

    @SuppressWarnings("deprecation")
    private static void applyInsets(View view) {
        view.setOnApplyWindowInsetsListener((target, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                target.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            }
            target.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
    }
}
