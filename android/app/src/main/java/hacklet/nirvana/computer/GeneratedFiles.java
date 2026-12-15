package hacklet.nirvana.computer;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONObject;

final class GeneratedFiles {
    private final WindowActivity activity;
    private final Consumer<JSONObject> answer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<File> grants = new HashSet<>();
    private int code = 47000;
    private File pending;
    private long token;

    GeneratedFiles(WindowActivity activity, Consumer<JSONObject> answer) {
        this.activity = activity;
        this.answer = answer;
        activity.export = this;
    }

    void deliver(JSONObject action, long token) {
        File file = new File(action.optString("path"));
        String mime = action.optString("mime");
        try {
            if (action.optBoolean("share")) {
                // The chooser reads after the RPC returns. Lease a read-only link until expiry.
                File dir = new File(activity.getCacheDir(), "shared-exports/" + java.util.UUID.randomUUID());
                if (!dir.mkdirs()) throw new java.io.IOException();
                File link = new File(dir, file.getName());
                try {
                    Files.createLink(link.toPath(), file.toPath());
                    Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".logs", link);
                    Intent send = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    send.setClipData(ClipData.newRawUri(file.getName(), uri));
                    activity.startActivity(Intent.createChooser(send, null));
                } catch (Exception failure) {
                    release(link);
                    throw failure;
                }
                grants.add(link);
                main.postDelayed(() -> release(link), action.optLong("remainingMs"));
                answer.accept(UserActions.done(token, null, null, UserActions.object("opened", true)));
            } else {
                this.token = token;
                pending = file;
                code = code == 49999 ? 47000 : code + 1;
                activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, file.getName()), code);
                main.postDelayed(() -> {
                    if (pending == file) { pending = null; fail(token); }
                }, action.optLong("remainingMs"));
            }
        } catch (Exception ignored) {
            pending = null;
            fail(token);
        }
    }

    boolean result(int requestCode, int resultCode, Intent data) {
        if (requestCode != code || pending == null) return false;
        File file = pending;
        long current = token;
        pending = null;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            answer.accept(UserActions.done(current, null, null, UserActions.object("saved", false)));
            return true;
        }
        Uri uri = data.getData();
        UserActions.IO.execute(() -> {
            if (!"content".equals(uri.getScheme())) { fail(current); return; }
            try (FileInputStream input = new FileInputStream(file);
                    OutputStream output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new java.io.IOException();
                byte[] bytes = new byte[65536];
                int n;
                while ((n = input.read(bytes)) >= 0) {
                    if (!file.exists()) throw new java.io.IOException();
                    output.write(bytes, 0, n);
                }
            } catch (Exception ignored) { fail(current); return; }
            answer.accept(UserActions.done(current, null, null, UserActions.object("saved", true)));
        });
        return true;
    }

    private void fail(long token) {
        answer.accept(UserActions.done(token, "FILE_UNAVAILABLE", "File delivery failed", null));
    }

    private void release(File link) {
        grants.remove(link);
        link.delete();
        link.getParentFile().delete();
    }

    void clear() {
        pending = null;
        for (File link : new HashSet<>(grants)) release(link);
    }
}
