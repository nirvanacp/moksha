package hacklet.nirvana.computer;

import android.app.Application;
import android.content.Context;

/** The process: it holds the one runtime every Moksha window shares. */
public final class HackletApp extends Application {
    private HackletRuntime runtime;

    /** The process runtime, created on first use. Main thread only. */
    static HackletRuntime runtime(Context context) {
        HackletApp app = (HackletApp) context.getApplicationContext();
        if (app.runtime == null) app.runtime = new HackletRuntime(app);
        return app.runtime;
    }

    @Override public void onCreate() {
        super.onCreate();
        hacklet.nirvana.computer.settings.Brand.init(this);
        hacklet.nirvana.computer.git.Accounts.init(this);
    }

    /** The host frees memory in steps when Android asks for it; the shell's caches go with `trimCaches`. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (runtime != null) runtime.trimMemory(level);
    }
}
