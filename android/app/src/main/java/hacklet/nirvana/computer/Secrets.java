package hacklet.nirvana.computer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.AtomicFile;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** One authenticated envelope per applet, account and provider. Rebinding replaces all its keys. */
final class Secrets {
    private final String id, binding;
    private final AtomicFile file;
    final JSONObject values;

    Secrets(Context context, String applet, String account, String provider) throws Exception {
        id = applet;
        binding = applet + "/" + account + "/" + provider;
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "keys/" + binding));
        if (!file.getBaseFile().exists()) { values = new JSONObject(); return; }
        byte[] data = file.readFully();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, data, 0, 12));
        cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
        values = new JSONObject(new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8));
        Arrays.fill(data, (byte) 0);
    }

    private static KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    private SecretKey key() throws Exception {
        String alias = "provider-" + id;
        KeyStore store = store();
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private void commit() throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(values.toString().getBytes(StandardCharsets.UTF_8));
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(cipher.getIV());
            stream.write(encrypted);
            file.finishWrite(stream);
        } catch (Exception failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    static synchronized void erase(Context context, String id) {
        try { store().deleteEntry("provider-" + id); } catch (Exception ignored) { }
        delete(new File(context.getNoBackupFilesDir(), "keys/" + id));
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }

    private static JSONObject failure(long token) {
        return UserActions.done(token, "STORAGE_FAILURE", "Secret storage unavailable", null);
    }

    static synchronized JSONObject info(Context context, JSONObject command) {
        long token = command.optLong("token");
        try {
            Secrets record = new Secrets(context, command.getString("appletId"), command.getString("account"), command.getString("outbound"));
            String field = "key:" + command.getString("name");
            boolean delete = command.getBoolean("delete");
            boolean present = record.values.has(field);
            if (delete && present) {
                Outbound.invalidate(command.getString("appletId"), command.getString("account"), command.getString("outbound"));
                record.values.remove(field);
                record.commit();
            } else if (!command.isNull("origin")) {
                present &= command.getString("origin").equals(record.values.optString("origin"));
            }
            return UserActions.done(token, null, null, new JSONObject().put(delete ? "deleted" : "present", present));
        } catch (Exception ignored) { return failure(token); }
    }

    private static synchronized JSONObject save(Context context, String id, JSONObject action, long token, String value) {
        try {
            Secrets record = new Secrets(context, id, action.getString("account"), action.getString("outbound"));
            Outbound.invalidate(id, action.getString("account"), action.getString("outbound"));
            String origin = action.getString("origin");
            if (!origin.equals(record.values.optString("origin"))) {
                java.util.Iterator<String> fields = record.values.keys();
                while (fields.hasNext()) { fields.next(); fields.remove(); }
                record.values.put("origin", origin);
            }
            if (value != null) record.values.put("key:" + action.getString("name"), value);
            record.commit();
            return UserActions.done(token, null, null, new JSONObject().put("status", "saved"));
        } catch (Exception ignored) { return failure(token); }
    }

    static AlertDialog prompt(Activity activity, String id, JSONObject action, long token, Consumer<JSONObject> answer) {
        boolean entry = !action.isNull("name");
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setSaveEnabled(false);
        input.setHint("Provider key");
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
            .setTitle(entry ? "Save provider key" : "Confirm destination")
            .setMessage(action.optString("applet") + " (" + id + ")\n" + action.optString("label") + "\nSend to\n" + action.optString("origin"))
            .setPositiveButton(entry ? "Save" : "Confirm", null)
            .setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());
        if (entry) builder.setView(input).setNeutralButton("Paste", null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnCancelListener(d -> {
            input.setText("");
            answer.accept(UserActions.done(token, null, null, UserActions.object("status", "cancelled")));
        });
        dialog.setOnDismissListener(d -> dialog.setOnCancelListener(null));
        dialog.show();
        if (entry) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> input.onTextContextMenuItem(android.R.id.pasteAsPlainText));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = entry ? input.getText().toString() : null;
            if (entry && (value.isEmpty() || value.getBytes(StandardCharsets.UTF_8).length > 512
                    || value.chars().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029))) {
                input.setError("Enter 1 to 512 bytes without control characters");
                return;
            }
            input.setText("");
            dialog.dismiss();
            UserActions.IO.execute(() -> answer.accept(save(activity.getApplicationContext(), id, action, token, value)));
        });
        return dialog;
    }
}
