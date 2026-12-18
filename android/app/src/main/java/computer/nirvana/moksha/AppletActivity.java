package computer.nirvana.moksha;

import android.content.Intent;
import android.os.Bundle;
import org.json.JSONException;

/**
 * One applet's window, in its own document task, so the applet has its own Recents card. The
 * intent's data names the applet (`hacklet-applet:<id>`). The host decides when to start the applet
 * and what it shows.
 */
public final class AppletActivity extends WindowActivity {
    /** A link the window opens in its applet, for intents from outside the host, such as shortcuts. */
    static final String EXTRA_URL = "url";

    private String appletId;
    private boolean awaitingResume;

    @Override String window() { return appletId; }

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appletId = Router.appletId(getIntent());
        if (appletId == null) { finishAndRemoveTask(); return; }
        Shell.applyPrivacy(this, appletId);
        // GeckoView starts while the host prepares the applet, not when its first page needs it.
        String warming = appletId;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (!isDestroyed()) Shell.warmEngine(this, warming, "window");
        });
        if (!createWindow()) return;
        awaitingResume = savedInstanceState == null && Perf.activateEarly();
        // Only early activation and preconnect need the shortcut before window creation.
        // Android retains the original intent when restoring a Recents card.
        boolean preconnect = Perf.preconnect();
        boolean earlyLink = awaitingResume || preconnect;
        if (savedInstanceState == null && earlyLink) openLink(getIntent());
        try {
            send(Bridge.event("appletWindowCreated").put("appletId", appletId).put("restored", savedInstanceState != null)
                .put("preconnect", preconnect).put("activateEarly", awaitingResume));
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
        if (savedInstanceState == null && !earlyLink) openLink(getIntent());
    }

    // Only the immediate replacement activity receives this. Nothing is saved to disk.
    @Override public Object onRetainNonConfigurationInstance() {
        return shell == null ? null : shell.retainBars();
    }

    @Override protected void onResume() {
        awaitingResume = false;
        super.onResume();
    }

    @Override protected void onStop() {
        // A window stopped before its first resume never reported onPause.
        if (awaitingResume) {
            awaitingResume = false;
            send(MokshaRuntime.windowEvent("suspended", appletId));
        }
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openLink(intent);
    }

    /** Intents the host starts carry no link: the host already holds the opening it wants. */
    private void openLink(Intent intent) {
        String url = intent == null ? null : intent.getStringExtra(EXTRA_URL);
        if (url == null || shell == null) return;
        intent.removeExtra(EXTRA_URL);
        shell.openUrl(url, appletId, false);
    }

    /** Shows the applet's name, icon and color on its Recents card. */
    void describeTask(String name, String accent, String icon) {
        setTaskDescription(taskDescription(name, accent, icon));
    }

    @SuppressWarnings("deprecation")
    private static android.app.ActivityManager.TaskDescription taskDescription(String name, String accent, String icon) {
        return new android.app.ActivityManager.TaskDescription(name, AppletIcons.taskIcon(name, accent, icon), AppletIcons.accentColor(accent));
    }

    @Override void windowClosing() {
        try {
            send(Bridge.event("appletWindowClosed").put("appletId", appletId).put("finished", isFinishing()));
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }
}
