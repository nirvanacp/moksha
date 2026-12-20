package applet;

import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.*;
import androidx.activity.ComponentActivity;
import computer.nirvana.moksha.client.Codec;
import computer.nirvana.moksha.javasdk.*;
import computer.nirvana.moksha.runtime.Submission;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.*;
import org.json.JSONObject;
import org.json.JSONTokener;

public final class MainActivity extends ComponentActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Executor main = this::runOnUiThread;
    private Session session;
    private Subscription rows;
    private String revision;
    private TextView status;
    private final Codec<String> text = new Codec<>() {
        public String encode(String value) { return JSONObject.quote(value); }
        public String decode(String json) {
            try { return (String)new JSONTokener(json).nextValue(); }
            catch (Exception error) { throw new IllegalArgumentException(error); }
        }
    };
    private final Codec<Boolean> empty = new Codec<>() {
        public String encode(Boolean value) { return "{}"; }
        public Boolean decode(String json) { return true; }
    };

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void append(LinearLayout body, android.view.View view) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(12);
        body.addView(view, layout);
    }

    private TextView label(LinearLayout body, String title, int size) {
        TextView view = new TextView(this);
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(0xff242625);
        append(body, view);
        return view;
    }

    private void button(LinearLayout body, String title, java.util.function.Supplier<CompletableFuture<?>> action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff29534a));
        button.setOnClickListener(view -> {
            view.setEnabled(false);
            action.get().whenCompleteAsync((value, failure) -> {
                if (isDestroyed()) return;
                view.setEnabled(true);
                if (failure != null) status.setText("Could not complete that request");
            }, main);
        });
        append(body, button);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        setContentView(root);
        ScrollView screen = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(22), dp(22), dp(22));
        screen.addView(body, new ViewGroup.LayoutParams(-1, -2));
        label(body, "Reading room", 32).setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView page = label(body, "", 18);
        status = label(body, "Opening page…", 15);
        new Session.Builder(Bindings.CONFIG, Bindings.MODULE)
            .service("summary", (operation, arguments) -> {
                if (!"count".equals(operation)) throw new IllegalArgumentException();
                return arguments.toString().length() + " characters saved";
            })
            .open(this, worker, error -> status.setText("Reader closed"))
            .whenCompleteAsync((client, error) -> {
                if (isDestroyed()) { if (client != null) client.close(); return; }
                if (error != null) {
                    root.addView(screen);
                    status.setText("Reader unavailable");
                    return;
                }
                session = client;
                client.mount("main", root, screen, 0xfff8f6ef, message -> status.setText("Website unavailable"));
                Feed<String> source = new Feed<String>("main", "entries",
                    json -> new Bindings.Row_entries(json).field_title).field("title");
                client.observe(source, 0, 12, main, update -> {
                    StringBuilder lines = new StringBuilder();
                    for (Item<String> item : update.getItems()) lines.append(item.getValue()).append('\n');
                    page.setText(lines.toString().trim());
                    status.setText("Ready");
                }, fault -> { page.setText(""); status.setText("Reader unavailable"); })
                .whenCompleteAsync((sub, failure) -> {
                    if (failure != null) status.setText("Reader unavailable");
                    else if (isDestroyed()) sub.close();
                    else rows = sub;
                }, main);
                button(body, "View website", () -> client.showWebsite("main", true));
                button(body, "Toggle bookmark", () -> client.verifyAccount("main").thenCompose(verified -> {
                    if (!verified) throw new IllegalStateException();
                    return client.actionRevision("main", "select", "page");
                }).thenCompose(before -> {
                    String id = UUID.randomUUID().toString();
                    Submission submission = new Submission("main", "select", "page", id, id, before);
                    return client.perform(submission, true, empty).getOutcome().thenComposeAsync(receipt -> {
                        status.setText("Bookmark: " + receipt.getStatus());
                        if ("confirmed".equals(receipt.getStatus())) return client.markReviewed(submission);
                        return CompletableFuture.completedFuture(receipt);
                    }, main);
                }));
                EditText note = new EditText(this);
                note.setHint("My note");
                note.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(500) });
                note.setEnabled(false);
                append(body, note);
                client.get("notes", "draft", text).thenAcceptAsync(saved -> {
                    saved.ifPresent(value -> { revision = value.getRevision(); note.setText(value.getValue()); });
                    note.setEnabled(true);
                }, main);
                button(body, "Save note", () -> {
                    String content = note.getText().toString();
                    return client.put("notes", "draft", content, revision, text).thenComposeAsync(next -> {
                        revision = next;
                        return client.call("summary", "count", content, text, text);
                    }, main).thenAcceptAsync(status::setText, main);
                });
                ImageView preview = new ImageView(this);
                preview.setContentDescription("Selected image");
                preview.setAdjustViewBounds(true);
                button(body, "Choose image", () -> client.getFiles().pick(Collections.singletonList("image/*"), false)
                    .thenCompose(files -> {
                        if (files.isEmpty()) return CompletableFuture.completedFuture(null);
                        return client.getFiles().preview(files.get(0), 512, 256)
                            .whenComplete((image, failure) -> client.getFiles().release(files.get(0)))
                            .thenAcceptAsync(preview::setImageBitmap, main);
                    }));
                append(body, preview);
            }, main);
    }

    @Override protected void onDestroy() {
        if (rows != null) rows.close();
        if (session != null) session.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
