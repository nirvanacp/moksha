package computer.nirvana.moksha.git

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where [Accounts] keeps one account per [GitProvider]: the details in plain JSON in
 * the private SharedPreferences file `moksha-git` (`account:<PROVIDER>`), the token
 * and any refresh token as AES-GCM ciphertext beside them (`secret:<PROVIDER>`), under a
 * key that never leaves AndroidKeyStore. A secret that can't be decrypted (the key is gone)
 * counts as signed out. The file is left out of backups and device transfers.
 */
internal class TokenStore(context: Context) {
    /** The secrets of an account. */
    internal class Secret {
        var token: String? = null
        var refreshToken: String? = null
    }

    private val prefs: SharedPreferences

    init {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** The account without its secrets, or null. Cheap: no decryption. */
    fun account(provider: GitProvider): Account? {
        val text = prefs.getString("account:" + provider.name, null)
        if (text == null || !prefs.contains("secret:" + provider.name)) return null
        try {
            val json = JSONObject(text)
            val scopes: MutableList<String?> = ArrayList<String?>()
            val list = json.optJSONArray("scopes")
            if (list != null) for (i in 0..<list.length()) scopes.add(list.optString(i))
            return Account(
                provider, opt(json, "login") ?: return null, opt(json, "name"), opt(json, "avatarUrl"),
                enumOf(
                    Account.Kind::class.java,
                    opt(json, "kind"),
                    if (provider == GitProvider.GITLAB) Account.Kind.GITLAB else Account.Kind.CLASSIC
                ),
                scopes, json.optLong("expiresAt"),
                enumOf(
                    Account.Status::class.java,
                    opt(json, "status"),
                    Account.Status.OK
                ),
                enumOf(
                    Account.Source::class.java,
                    opt(json, "source"),
                    Account.Source.TOKEN
                ),
                json.optLong("signedInAt")
            )
        } catch (e: JSONException) {
            return null
        }
    }

    /** The account's secrets, decrypted; null when signed out or the key is gone. Off the main thread. */
    fun secret(provider: GitProvider): Secret? {
        val sealed = prefs.getString("secret:" + provider.name, null)
        if (sealed == null) return null
        try {
            val json: JSONObject = JSONObject(decrypt(sealed))
            val secret = Secret()
            secret.token = opt(json, "token")
            secret.refreshToken = opt(json, "refreshToken")
            return if (secret.token == null) null else secret
        } catch (e: GeneralSecurityException) {
            Log.w(
                TAG,
                "Cannot read the saved " + provider.label + " token: " + e.javaClass.getSimpleName()
            )
            return null
        } catch (e: JSONException) {
            Log.w(
                TAG,
                "Cannot read the saved " + provider.label + " token: " + e.javaClass.getSimpleName()
            )
            return null
        } catch (e: IllegalArgumentException) {
            Log.w(
                TAG,
                "Cannot read the saved " + provider.label + " token: " + e.javaClass.getSimpleName()
            )
            return null
        }
    }

    /** Saves an account and its secrets, replacing the provider's earlier account. Off the main thread (keystore). */
    @Throws(GeneralSecurityException::class)
    fun save(account: Account, secret: Secret) {
        val json = JSONObject()
        try {
            json.put("token", secret.token).put("refreshToken", secret.refreshToken)
        } catch (e: JSONException) {
            throw GeneralSecurityException(e)
        }
        val sealed: String = encrypt(json.toString())
        if (!prefs.edit().putString("account:" + account.provider.name, details(account).toString())
                .putString("secret:" + account.provider.name, sealed).commit()
        ) {
            throw GeneralSecurityException("Could not write the token")
        }
    }

    /** Replaces the account's details, keeping its secrets. */
    fun update(account: Account) {
        prefs.edit().putString("account:" + account.provider.name, details(account).toString())
            .commit()
    }

    /** Forgets the provider's account and secrets. */
    fun delete(provider: GitProvider) {
        prefs.edit().remove("account:" + provider.name).remove("secret:" + provider.name).commit()
    }

    companion object {
        private const val TAG = "MokshaGit"
        private const val PREFS = "moksha-git"
        private const val KEY_ALIAS = "moksha-git-tokens"
        private const val KEYSTORE = "AndroidKeyStore"

        private fun details(account: Account): JSONObject {
            val json = JSONObject()
            try {
                json.put("login", account.login).put("name", account.name)
                    .put("avatarUrl", account.avatarUrl)
                    .put("kind", account.kind.name).put("scopes", JSONArray(account.scopes))
                    .put("expiresAt", account.expiresAt).put("status", account.status.name)
                    .put("source", account.source.name).put("signedInAt", account.signedInAt)
            } catch (ignored: JSONException) { /* Unreachable for these values. */
            }
            return json
        }

        private fun opt(json: JSONObject, key: String?): String? {
            return if (json.isNull(key)) null else json.optString(key)
        }

        private fun <E : Enum<E>> enumOf(type: Class<E>, name: String?, fallback: E): E {
            if (name == null) return fallback
            try {
                return java.lang.Enum.valueOf(type, name)
            } catch (e: IllegalArgumentException) {
                return fallback
            }
        }

        // -----------------------------------------------------------------------------------------
        // AndroidKeyStore AES-GCM
        @Throws(GeneralSecurityException::class)
        private fun key(): SecretKey? {
            try {
                val store = KeyStore.getInstance(KEYSTORE)
                store.load(null)
                if (store.getKey(KEY_ALIAS, null) is SecretKey) return store.getKey(
                    KEY_ALIAS,
                    null
                ) as SecretKey?
            } catch (e: IOException) {
                throw GeneralSecurityException(e)
            }
            val generator: KeyGenerator =
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return generator.generateKey()
        }

        /** "iv:ciphertext", both Base64. The keystore picks the IV. */
        @Throws(GeneralSecurityException::class)
        private fun encrypt(plain: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val sealed = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            return Base64.encodeToString(
                cipher.getIV(),
                Base64.NO_WRAP
            ) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
        }

        @Throws(GeneralSecurityException::class)
        private fun decrypt(text: String): String {
            val colon = text.indexOf(':')
            if (colon < 0) throw GeneralSecurityException("Malformed token record")
            val iv = Base64.decode(text.substring(0, colon), Base64.NO_WRAP)
            val sealed = Base64.decode(text.substring(colon + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(sealed), StandardCharsets.UTF_8)
        }
    }
}
