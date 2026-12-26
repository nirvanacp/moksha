package applet;

import android.animation.ObjectAnimator;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import computer.nirvana.moksha.javasdk.Session;
import computer.nirvana.moksha.runtime.WebsiteSheet;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The app's one screen. onCreate draws it and opens a session, and mount loads the website behind it.
 *
 * page.ts already reads the website's title and text. README.md shows how to put them on this screen.
 */
public final class MainActivity extends ComponentActivity {
    private static final String SITE = "__HOST__";
    private static final String MOKSHA = "@nirvanacp/moksha";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Executor main = this::runOnUiThread;
    private Kit kit;
    private Session session;
    private FrameLayout root;
    private ObjectAnimator spin;
    private TextView credit;
    private TextView button;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        computer.nirvana.moksha.runtime.DebugControls.install(this);
        kit = new Kit(this);
        root = new FrameLayout(this);
        setContentView(root);
        View screen = screen("Visit " + SITE);
        root.addView(screen);
        new Session.Builder(Bindings.CONFIG, Bindings.MODULE)
            .open(this, worker, failure -> main.execute(this::disconnected))
            .whenCompleteAsync((client, failure) -> {
                if (isDestroyed()) {
                    if (client != null) client.close();
                } else if (failure != null) {
                    disconnected();
                } else {
                    session = client;
                    connect(client, screen);
                }
            }, main);
    }

    private void connect(Session client, View screen) {
        root.removeAllViews();
        // Moksha shows its own "Try again" bar when the website does not load, so the error needs no handling here.
        client.mount("main", root, screen, kit.paper, error -> { });
        // GitHub is another website, so it opens in a browser over the app without this site's session.
        kit.enable(credit, () -> client.openLink("main", "https://github.com/nirvanacp/moksha", new WebsiteSheet(MOKSHA)));
        kit.enable(button, () -> client.showWebsite("main", new WebsiteSheet(SITE)));
    }

    private View screen(String action) {
        LinearLayout body = kit.column();
        spin = kit.logo(body, 200);
        kit.heading(body, "Build Yourself\nSomething Personal", 28);
        credit = kit.link(body, "Built with ", MOKSHA);
        button = kit.button(body, action);
        kit.enable(kit.button(body, "Accessibility settings"),
                () -> computer.nirvana.moksha.runtime.DebugControls.showSettings(this));
        return kit.scroll(body);
    }

    /** The session ended and cannot be used again. A new Activity opens a new one. */
    private void disconnected() {
        if (isDestroyed() || isFinishing()) return;
        spin.cancel();
        root.removeAllViews();
        root.addView(screen("Reconnect"));
        spin.start();
        kit.enable(button, this::recreate);
    }

    @Override protected void onStart() {
        super.onStart();
        spin.start();
    }

    @Override protected void onStop() {
        spin.cancel();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (session != null) session.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
