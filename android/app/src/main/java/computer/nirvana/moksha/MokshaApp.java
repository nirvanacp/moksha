package computer.nirvana.moksha;

import android.app.Application;
import android.content.Context;

/** The process: it holds the one runtime every Moksha window shares. */
public final class MokshaApp extends Application {
    private MokshaRuntime runtime;

    /** The process runtime, created on first use. Main thread only. */
    static MokshaRuntime runtime(Context context) {
        MokshaApp app = (MokshaApp) context.getApplicationContext();
        if (app.runtime == null) app.runtime = new MokshaRuntime(app);
        return app.runtime;
    }

    @Override public void onCreate() {
        try (Perf.Span ignored = Perf.span("application")) {
            super.onCreate();
            // Gecko contributes child processes in the merged manifest. Never open the WebView
            // data directory there. Older Android versions keep the first-window startup path.
            if (Perf.earlyStart() && android.os.Build.VERSION.SDK_INT >= 28 && getPackageName().equals(getProcessName())) {
                WebFeatures.startUp(this);
                new Thread(() -> {
                    try { NativeBridge.load(); }
                    catch (LinkageError error) { /* ensureStarted reports the failure in the window. */ }
                }, "moksha-native-load").start();
            }
            computer.nirvana.moksha.settings.Brand.init(this);
            computer.nirvana.moksha.git.Accounts.init(this);
        }
    }

    /** The host frees memory in steps when Android asks for it; the shell's caches go with `trimCaches`. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (runtime != null) runtime.trimMemory(level);
    }
}
