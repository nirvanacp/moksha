package computer.nirvana.moksha;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.ValueCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import computer.nirvana.moksha.settings.Brand;
import computer.nirvana.moksha.ui.Connections;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.json.JSONObject;

/**
 * What the manager and every applet window share: their shell, Back, the file chooser, Android
 * permission requests and the lifecycle events they report to the runtime.
 */
abstract class WindowActivity extends Activity implements Shell.Owner {
    private static final int REQUEST_PERMISSIONS = 46100;
    /** Request codes 46100 to 46199 tell one permission request from the one before it. */
    private static final int PERMISSION_REQUESTS = 100;

    MokshaRuntime runtime;
    Shell shell;
    GeneratedFiles export;
    private FileSelection selection;
    /** The window paused for the file picker and stays resumed for the host. */
    private boolean picking;
    private OnBackInvokedCallback backCallback;
    private boolean registered;
    /** The pending Android permission request: its callback and the permissions already held. */
    private Consumer<Set<String>> permissionsWanted;
    private int permissionsRequest;
    private Set<String> permissionsHeld;

    /** The applet this window shows, or null for the manager. */
    abstract String window();

    /**
     * The window takes the saved Moksha theme before any view exists, so its background, Material
     * widgets and dialogs follow the chosen theme from the first frame, not the system's dark mode.
     */
    @Override protected void onCreate(Bundle savedInstanceState) {
        Brand.init(this);
        setTheme(Brand.style());
        super.onCreate(savedInstanceState);
        followSplash();
    }

    /** Android 13+ draws the next cold start's system splash in the chosen theme too. */
    private void followSplash() {
        if (Build.VERSION.SDK_INT >= 33) getSplashScreen().setSplashScreenTheme(Brand.splashStyle(this instanceof AppletActivity));
    }

    /**
     * Starts the runtime and builds this window's shell. Returns false when the window cannot
     * run Moksha; it then shows why and reports nothing.
     */
    boolean createWindow() {
        Perf.mark("createWindow");
        WebFeatures.startUp(this);
        boolean supported;
        try (Perf.Span ignored = Perf.span("engineWait")) {
            supported = WebFeatures.supported();
        }
        if (!supported) {
            Shell.unsupported(this);
            return false;
        }
        runtime = MokshaApp.runtime(this);
        String error;
        try (Perf.Span ignored = Perf.span("ensureStarted")) {
            error = runtime.ensureStarted();
        }
        selection = new FileSelection(this);
        try (Perf.Span ignored = Perf.span("shell")) {
            shell = new Shell(this, this, window());
        }
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = this::back;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
        if (error != null) shell.showError(error);
        if (!runtime.attached()) return false;
        runtime.router.attach(shell);
        registered = true;
        return true;
    }

    @Override public void send(JSONObject event) {
        if (registered) runtime.send(event);
    }

    private void back() {
        if (shell.back()) return;
        if (!registered) { moveTaskToBack(true); return; }
        // A revealed context's Back goes to the host too; the WebView never handles Back itself.
        send(MokshaRuntime.windowEvent("back", window()));
    }

    @Override public void launcherShown() { runtime.launcherShown(); }

    @Override public void pickAppletFile() {}

    @Override public void pickAppletFolder() {}

    @Override public void privacyChanged(String appletId) { if (registered) runtime.router.privacyChanged(appletId); }

    @Override public Connections.Store connections() { return runtime.services; }

    @Override public void storageSize(LongConsumer result) { runtime.storageSize(result); }

    @Override public boolean chooseFiles(Requests.FileRequest request, BooleanSupplier valid) {
        selection.open(request, valid);
        return true;
    }

    @Override public void chooseAppletFiles(String[] accept, boolean multiple, ValueCallback<Uri[]> callback, BooleanSupplier valid) {
        selection.openForApplet(accept, multiple, callback, valid);
    }

    @Override public void cancelInvalidFiles() { if (selection != null) selection.cancelIfInvalid(); }

    /**
     * One Android request at a time; a newer one interrupts the older one. Each request has its
     * own code, so a late result of the older one is ignored. Android answers an interrupted
     * request with empty results, which is reported as null rather than as a refusal.
     */
    @Override public void requestPermissions(String[] permissions, Consumer<Set<String>> granted) {
        if (permissionsWanted != null) finishPermissions(new String[0], new int[0]);
        Set<String> held = new LinkedHashSet<>();
        List<String> needed = new ArrayList<>();
        for (String permission : permissions) {
            if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) held.add(permission);
            else needed.add(permission);
        }
        if (needed.isEmpty()) { granted.accept(held); return; }
        permissionsHeld = held;
        permissionsWanted = granted;
        permissionsRequest = (permissionsRequest + 1) % PERMISSION_REQUESTS;
        requestPermissions(needed.toArray(new String[0]), REQUEST_PERMISSIONS + permissionsRequest);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        int request = requestCode - REQUEST_PERMISSIONS;
        if (request < 0 || request >= PERMISSION_REQUESTS) super.onRequestPermissionsResult(requestCode, permissions, results);
        else if (request == permissionsRequest) finishPermissions(permissions, results);
    }

    private void finishPermissions(String[] permissions, int[] results) {
        Consumer<Set<String>> granted = permissionsWanted;
        Set<String> held = permissionsHeld;
        permissionsWanted = null;
        permissionsHeld = null;
        if (granted == null) return;
        if (results.length == 0) { granted.accept(null); return; }
        for (int i = 0; i < Math.min(permissions.length, results.length); i++) {
            if (results[i] == android.content.pm.PackageManager.PERMISSION_GRANTED) held.add(permissions[i]);
        }
        granted.accept(held);
    }

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (export != null && export.result(requestCode, resultCode, data)) return;
        if (selection == null || !selection.result(requestCode, resultCode, data)) super.onActivityResult(requestCode, resultCode, data);
    }

    @SuppressWarnings("deprecation")
    @SuppressLint("GestureBackNavigation") // API 33+ uses the callback registered in createWindow.
    @Override public void onBackPressed() {
        if (shell == null) super.onBackPressed();
        else back();
    }

    @Override protected void onStart() {
        super.onStart();
        if (shell != null) shell.visibilityChanged(true);
    }

    @Override protected void onStop() {
        if (shell != null) shell.visibilityChanged(false);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        // The theme may have changed in another window while this one was away.
        if (shell != null) shell.followTheme();
        followSplash();
        if (registered && !picking) runtime.windowResumed(shell);
        picking = false;
    }

    /**
     * The system file picker covers the window while the applet waits for the user's files, so the
     * applet stays resumed: a long pick must not retire it and lose the call.
     */
    @Override protected void onPause() {
        picking = selection != null && selection.pending();
        if (registered && !picking) runtime.windowSuspended(shell);
        super.onPause();
    }

    /** The manifest keeps the activity through rotation and appearance changes, so the applet keeps running. */
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (shell != null) shell.appearanceChanged();
    }

    /** Called from `onDestroy` before the window leaves the router, so the host can still reach it. */
    void windowClosing() {}

    @Override protected void onDestroy() {
        if (registered) {
            // A window closed while the file picker covered it never reported its pause.
            if (picking) runtime.windowSuspended(shell);
            picking = false;
            windowClosing();
            runtime.router.detach(shell);
            registered = false;
        }
        if (backCallback != null && Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        if (selection != null) selection.cancel();
        if (shell != null) shell.destroy();
        super.onDestroy();
    }
}
