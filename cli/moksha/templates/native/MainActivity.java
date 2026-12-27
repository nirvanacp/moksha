package applet;

import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.*;
import androidx.activity.ComponentActivity;
import computer.nirvana.moksha.client.Codec;
import computer.nirvana.moksha.client.ClientFailure;
import computer.nirvana.moksha.client.Destination;
import computer.nirvana.moksha.client.Mode;
import computer.nirvana.moksha.contracts.FailureCode;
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

    private void recover(FrameLayout root) {
        if (isDestroyed() || isFinishing()) return;
        root.removeAllViews();
        LinearLayout panel = new LinearLayout(this);
        panel.setPadding(dp(22), dp(22), dp(22), dp(22));
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams gear = new LinearLayout.LayoutParams(-2, -2);
        gear.gravity = android.view.Gravity.END;
        panel.addView(computer.nirvana.moksha.runtime.MokshaSettings.gear(this), gear);
        label(panel, "Reader disconnected", 24);
        Button retry = new Button(this);
        retry.setText("Reconnect");
        retry.setAllCaps(false);
        retry.setOnClickListener(view -> recreate());
        append(panel, retry);
        root.addView(panel);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        computer.nirvana.moksha.runtime.DebugControls.install(this);
        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        setContentView(root);
        ScrollView screen = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(22), dp(22), dp(22));
        screen.addView(body, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams gear = new LinearLayout.LayoutParams(-2, -2);
        gear.gravity = android.view.Gravity.END;
        body.addView(computer.nirvana.moksha.runtime.MokshaSettings.gear(this), gear);
        label(body, "Reading room", 32).setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView page = label(body, "", 18);
        status = label(body, "Opening page…", 15);
        root.addView(screen);
        new Session.Builder(Bindings.CONFIG, Bindings.MODULE)
            .restore("notes")
            .service("summary", (operation, arguments) -> {
                if (!"count".equals(operation)) throw new IllegalArgumentException();
                return arguments.toString().length() + " characters saved";
            })
            .open(this, worker, error -> main.execute(() -> recover(root)))
            .whenCompleteAsync((client, error) -> {
                if (isDestroyed()) { if (client != null) client.close(); return; }
                if (error != null) {
                    recover(root);
                    return;
                }
                session = client;
                root.removeView(screen);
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
                LinearLayout editor = new LinearLayout(this);
                editor.setOrientation(LinearLayout.VERTICAL);
                editor.setPadding(dp(22), dp(22), dp(22), dp(22));
                label(editor, "Notebook", 32);
                TextView message = label(editor, "", 15);
                java.util.function.Consumer<Boolean> display = notes -> {
                    screen.removeAllViews();
                    screen.addView(notes ? editor : body, new ViewGroup.LayoutParams(-1, -2));
                    screen.scrollTo(0, 0);
                };
                button(body, "Open notebook", () -> client.navigate(new Destination("notes"), Mode.PUSH)
                    .thenAcceptAsync(route -> display.accept("notes".equals(route.getName())), main));
                button(editor, "Back to reader", () -> client.back().thenCompose(handled -> handled
                    ? CompletableFuture.completedFuture(null)
                    : client.navigate(new Destination("home"), Mode.REPLACE))
                    .thenRunAsync(() -> display.accept(false), main));
                display.accept("notes".equals(client.getInitial().getName()));
                EditText note = new EditText(this);
                note.setHint("My note");
                note.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(500) });
                note.setEnabled(false);
                append(editor, note);
                client.get("notes", "draft", text).whenCompleteAsync((saved, failure) -> {
                    if (isDestroyed()) return;
                    if (failure != null) message.setText("Could not read the saved note. You can still edit a draft.");
                    else saved.ifPresent(value -> { revision = value.getRevision(); note.setText(value.getValue()); });
                    note.setEnabled(true);
                }, main);
                button(editor, "Save note", () -> {
                    if (!note.isEnabled()) return CompletableFuture.completedFuture(null);
                    String content = note.getText().toString();
                    return client.put("notes", "draft", content, revision, text).thenComposeAsync(next -> {
                        revision = next;
                        return client.call("summary", "count", content, text, text);
                    }, main).handleAsync((value, failure) -> {
                        if (failure == null) {
                            message.setText(value);
                            return CompletableFuture.<Void>completedFuture(null);
                        }
                        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                        if (cause instanceof ClientFailure fault && fault.getCode() == FailureCode.conflict) {
                            return client.get("notes", "draft", text).thenAcceptAsync(latest -> {
                                revision = latest.map(TypedValue::getRevision).orElse(null);
                                message.setText("Note changed elsewhere. Save again to replace the newer note.");
                            }, main);
                        }
                        message.setText("Could not save note");
                        return CompletableFuture.<Void>completedFuture(null);
                    }, main).thenCompose(result -> result);
                });
                ImageView preview = new ImageView(this);
                preview.setContentDescription("Selected image");
                preview.setAdjustViewBounds(true);
                button(editor, "Choose image", () -> client.getFiles().pick(Collections.singletonList("image/*"), false)
                    .thenCompose(files -> {
                        if (files.isEmpty()) return CompletableFuture.completedFuture(null);
                        return client.getFiles().preview(files.get(0), 512, 256)
                            .whenComplete((image, failure) -> client.getFiles().release(files.get(0)))
                            .thenAcceptAsync(preview::setImageBitmap, main);
                    }));
                append(editor, preview);
            }, main);
    }

    @Override protected void onDestroy() {
        if (rows != null) rows.close();
        if (session != null) session.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
