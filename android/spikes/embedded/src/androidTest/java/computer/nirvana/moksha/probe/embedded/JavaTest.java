package computer.nirvana.moksha.probe.embedded;

import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import computer.nirvana.moksha.client.*;
import computer.nirvana.moksha.javasdk.*;
import computer.nirvana.moksha.contracts.FailureCode;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class JavaTest {
    private static String digest(ProbeActivity activity, String name) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = activity.getAssets().open(name)) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) > 0) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder();
        for (byte b : digest.digest()) result.append(String.format("%02x", b));
        return result.toString();
    }

    private static WebView browser(View root) {
        if (root instanceof WebView) return (WebView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView web = browser(group.getChildAt(i));
                if (web != null) return web;
            }
        }
        return null;
    }

    private static <T> T await(CompletableFuture<T> result) throws Exception {
        return result.get(15, TimeUnit.SECONDS);
    }

    @Test public void publicJavaSession() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (ActivityScenario<ProbeActivity> scenario = ActivityScenario.launch(ProbeActivity.class)) {
            AtomicReference<ProbeActivity> owner = new AtomicReference<>();
            scenario.onActivity(owner::set);
            ProbeActivity activity = owner.get();
            Session.Builder builder = new Session.Builder(digest(activity, "moksha.json"), digest(activity, "reader.js"));
            CompletableFuture<String> shown = new CompletableFuture<>();
            try (Session session = await(builder.slot("java").open(activity, pool, shown::completeExceptionally))) {
                assertEquals("home", session.getInitial().getName());
                assertEquals("edit", await(session.navigate(new Destination("edit"), Mode.PUSH)).getName());
                assertTrue(await(session.back()));
                String key = UUID.randomUUID().toString();
                Codec<Integer> numbers = new Codec<Integer>() {
                    public Integer decode(String raw) { return Integer.parseInt(raw); }
                    public String encode(Integer value) { return value.toString(); }
                };
                assertFalse(await(session.get("notes", key, numbers)).isPresent());
                String revision = await(session.put("notes", key, 7, null, numbers));
                TypedValue<Integer> stored = await(session.get("notes", key, numbers)).get();
                assertEquals(revision, stored.getRevision());
                assertEquals(7, stored.getValue().intValue());
                AtomicReference<TextView> label = new AtomicReference<>();
                scenario.onActivity(host -> label.set(new TextView(host)));
                Feed<String> feed = new Feed<String>("main", "rows", raw -> {
                    try { return new JSONObject(raw).getString("label"); }
                    catch (Exception error) { throw new IllegalArgumentException(error); }
                }).field("label");
                Subscription rows = await(session.observe(feed, 0, 2, activity::runOnUiThread, update -> {
                    label.get().setText(update.getItems().get(0).getValue());
                    shown.complete(label.get().getText().toString());
                }, shown::completeExceptionally));
                try (Subscription ignored = rows) {
                    scenario.onActivity(host -> {
                        FrameLayout frame = new FrameLayout(host);
                        host.addContentView(frame, new ViewGroup.LayoutParams(-1, -1));
                        session.mount("main", frame, label.get(), Color.WHITE,
                            message -> shown.completeExceptionally(new AssertionError(message)));
                        WebView web = browser(frame);
                        String url = "https://example.invalid/";
                        web.stopLoading();
                        web.loadDataWithBaseURL(url, "<main>Java</main>", "text/html", "UTF-8", url);
                    });
                    assertEquals("Java", await(shown));
                    assertTrue(await(session.showWebsite("main", true)));
                    assertTrue(await(session.showWebsite("main", false)));
                    assertTrue(await(rows.setVisibleRange(0, 3)));
                }
                assertTrue(rows.getClosed());
                ExecutionException error = assertThrows(ExecutionException.class, () -> await(rows.refresh()));
                assertEquals(FailureCode.contextReplaced, ((ClientFailure)error.getCause()).getCode());
            }
        } finally { pool.shutdownNow(); }
    }
}
