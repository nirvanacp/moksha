package hacklet.nirvana.computer.git;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Where {@link Accounts} keeps one account per {@link GitProvider}: the details in plain JSON in
 * the private SharedPreferences file {@code moksha-git} ({@code account:<PROVIDER>}), the token
 * and any refresh token as AES-GCM ciphertext beside them ({@code secret:<PROVIDER>}), under a
 * key that never leaves AndroidKeyStore. A secret that can't be decrypted (the key is gone)
 * counts as signed out. The file is left out of backups and device transfers.
 */
final class TokenStore {
    private static final String TAG = "MokshaGit";
    private static final String PREFS = "moksha-git";
    private static final String KEY_ALIAS = "moksha-git-tokens";
    private static final String KEYSTORE = "AndroidKeyStore";

    /** The secrets of an account. */
    static final class Secret {
        String token, refreshToken;
    }

    private final SharedPreferences prefs;

    TokenStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The account without its secrets, or null. Cheap: no decryption. */
    Account account(GitProvider provider) {
        String text = prefs.getString("account:" + provider.name(), null);
        if (text == null || !prefs.contains("secret:" + provider.name())) return null;
        try {
            JSONObject json = new JSONObject(text);
            List<String> scopes = new ArrayList<>();
            JSONArray list = json.optJSONArray("scopes");
            if (list != null) for (int i = 0; i < list.length(); i++) scopes.add(list.optString(i));
            return new Account(provider, opt(json, "login"), opt(json, "name"), opt(json, "avatarUrl"),
                enumOf(Account.Kind.class, opt(json, "kind"), provider == GitProvider.GITLAB ? Account.Kind.GITLAB : Account.Kind.CLASSIC),
                scopes, json.optLong("expiresAt"),
                enumOf(Account.Status.class, opt(json, "status"), Account.Status.OK),
                enumOf(Account.Source.class, opt(json, "source"), Account.Source.TOKEN),
                json.optLong("signedInAt"));
        } catch (JSONException e) {
            return null;
        }
    }

    /** The account's secrets, decrypted; null when signed out or the key is gone. Off the main thread. */
    Secret secret(GitProvider provider) {
        String sealed = prefs.getString("secret:" + provider.name(), null);
        if (sealed == null) return null;
        try {
            JSONObject json = new JSONObject(decrypt(sealed));
            Secret secret = new Secret();
            secret.token = opt(json, "token");
            secret.refreshToken = opt(json, "refreshToken");
            return secret.token == null ? null : secret;
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException e) {
            Log.w(TAG, "Cannot read the saved " + provider.label + " token: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Saves an account and its secrets, replacing the provider's earlier account. Off the main thread (keystore). */
    void save(Account account, Secret secret) throws GeneralSecurityException {
        JSONObject json = new JSONObject();
        try {
            json.put("token", secret.token).put("refreshToken", secret.refreshToken);
        } catch (JSONException e) {
            throw new GeneralSecurityException(e);
        }
        String sealed = encrypt(json.toString());
        if (!prefs.edit().putString("account:" + account.provider.name(), details(account).toString())
                .putString("secret:" + account.provider.name(), sealed).commit()) {
            throw new GeneralSecurityException("Could not write the token");
        }
    }

    /** Replaces the account's details, keeping its secrets. */
    void update(Account account) {
        prefs.edit().putString("account:" + account.provider.name(), details(account).toString()).commit();
    }

    /** Forgets the provider's account and secrets. */
    void delete(GitProvider provider) {
        prefs.edit().remove("account:" + provider.name()).remove("secret:" + provider.name()).commit();
    }

    private static JSONObject details(Account account) {
        JSONObject json = new JSONObject();
        try {
            json.put("login", account.login).put("name", account.name).put("avatarUrl", account.avatarUrl)
                .put("kind", account.kind.name()).put("scopes", new JSONArray(account.scopes))
                .put("expiresAt", account.expiresAt).put("status", account.status.name())
                .put("source", account.source.name()).put("signedInAt", account.signedInAt);
        } catch (JSONException ignored) { /* Unreachable for these values. */ }
        return json;
    }

    private static String opt(JSONObject json, String key) {
        return json.isNull(key) ? null : json.optString(key, null);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String name, E fallback) {
        if (name == null) return fallback;
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    // -----------------------------------------------------------------------------------------
    // AndroidKeyStore AES-GCM

    private static SecretKey key() throws GeneralSecurityException {
        try {
            KeyStore store = KeyStore.getInstance(KEYSTORE);
            store.load(null);
            if (store.getKey(KEY_ALIAS, null) instanceof SecretKey) return (SecretKey) store.getKey(KEY_ALIAS, null);
        } catch (java.io.IOException e) {
            throw new GeneralSecurityException(e);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return generator.generateKey();
    }

    /** "iv:ciphertext", both Base64. The keystore picks the IV. */
    private static String encrypt(String plain) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP);
    }

    private static String decrypt(String text) throws GeneralSecurityException {
        int colon = text.indexOf(':');
        if (colon < 0) throw new GeneralSecurityException("Malformed token record");
        byte[] iv = Base64.decode(text.substring(0, colon), Base64.NO_WRAP);
        byte[] sealed = Base64.decode(text.substring(colon + 1), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(sealed), StandardCharsets.UTF_8);
    }
}
