package computer.nirvana.moksha.git

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.function.Consumer
import java.util.regex.Matcher
import java.util.regex.Pattern
import kotlin.concurrent.Volatile

/**
 * The signed-in Git accounts, one per [GitProvider], and the one way the rest of the app
 * gets a token. Call [.init] once from `Application.onCreate`.
 *
 * <h3>Using a token</h3>
 * <pre>`// On a background thread: Credential credential = Accounts.credential(GitProvider.GITHUB);   // null: not signed in if (credential != null) {     String[] header = credential.header();                         // {"Authorization", "Bearer …"}     connection.setRequestProperty(header[0], header[1]);     ...     if (status == 401) {         String next = Accounts.retryToken(GitProvider.GITHUB, credential.token);         // next != null: try once more with it. null: the account now needs sign-in.     } } `</pre>
 *
 *
 * Send a provider's token only to a host it owns: check [.forUrl] (or
 * [GitProvider.ownsHost]) for every request, redirects included. For Git over HTTPS use
 * [GitProvider.gitUsername] as the username and the token as the password. Pass anything
 * that may hold a token (exceptions, URLs, headers) through [.redact] before logging or
 * showing it.
 *
 *
 * Threads: [.has], [.account], [.accounts], [.forUrl],
 * [.authHeader] and [.redact] are cheap and safe anywhere. [.token],
 * [.credential] and [.retryToken] may decrypt or call the network: background threads
 * only. Listeners run on the main thread.
 */
object Accounts {
    private const val TAG = "MokshaGit"

    /** An OAuth token is refreshed when it has less than this left. */
    private val REFRESH_EARLY_MS = (5 * 60000).toLong()

    @Volatile
    private var store: TokenStore? = null
    private val accounts: MutableMap<GitProvider?, Account?> =
        ConcurrentHashMap<GitProvider?, Account?>()
    private val secrets: MutableMap<GitProvider?, TokenStore.Secret> =
        ConcurrentHashMap<GitProvider?, TokenStore.Secret>()
    private val listeners: MutableList<Runnable> = CopyOnWriteArrayList<Runnable>()
    private val main = Handler(Looper.getMainLooper())
    private val pool: ExecutorService =
        Executors.newSingleThreadExecutor(ThreadFactory { runnable: Runnable? ->
            val thread = Thread(runnable, "moksha-accounts")
            thread.setDaemon(true)
            thread
        })

    /** Reads the saved accounts (not their tokens). Call once from `Application.onCreate`. */
    @Synchronized
    @JvmStatic
    fun init(context: Context) {
        if (store != null) return
        val opened = TokenStore(context)
        for (provider in GitProvider.entries) {
            val account = opened.account(provider)
            if (account != null) accounts.put(provider, account)
        }
        store = opened
    }

    // -----------------------------------------------------------------------------------------
    // Reading accounts
    /** True when the provider has an account whose token the server still accepts. */
    @JvmStatic
    fun has(provider: GitProvider?): Boolean {
        val account = accounts.get(provider)
        return account != null && !account.needsSignIn()
    }

    /** True when any provider [.has] an account. */
    fun any(): Boolean {
        for (provider in GitProvider.entries) if (has(provider)) return true
        return false
    }

    /** The provider's account (including one that [Account.needsSignIn]), or null when signed out. */
    fun account(provider: GitProvider?): Account? {
        return accounts.get(provider)
    }

    /** Every saved account, GitHub first. */
    fun accounts(): MutableList<Account> {
        val result = GitProvider.entries.mapNotNullTo(mutableListOf()) { accounts[it] }
        return result
    }

    /**
     * The provider whose credentials may go to `url`: an https URL on a host the provider owns
     * (github.com, api.github.com, raw.githubusercontent.com; gitlab.com), with an account that
     * [.has] a token. Null for every other URL, so callers send no token there.
    */
    fun forUrl(url: String?): GitProvider? {
        if (url == null) return null
        val uri = Uri.parse(url)
        if (!"https".equals(uri.getScheme(), ignoreCase = true)) return null
        val provider: GitProvider? = GitProvider.Companion.forHost(uri.getHost())
        return if (provider != null && has(provider)) provider else null
    }

    // -----------------------------------------------------------------------------------------
    // Tokens (background threads)
    /**
     * The provider's token, or null when signed out, when the account [Account.needsSignIn]
     * or when the saved token can't be decrypted. Refreshes an expiring device-flow token first.
     * Background thread only.
    */
    @JvmStatic
    fun token(provider: GitProvider): String? {
        val credential = credential(provider)
        return if (credential == null) null else credential.token
    }

    /** The account with its token, as [.token] gives it, or null. Background thread only. */
    fun credential(provider: GitProvider): Credential? {
        val account = accounts.get(provider)
        if (account == null || account.needsSignIn() || store == null) return null
        val secret = secret(provider)
        if (secret == null) return null
        if (account.source == Account.Source.DEVICE && account.expiresAt > 0 && account.expiresAt - System.currentTimeMillis() < REFRESH_EARLY_MS && secret.refreshToken != null) {
            val fresh = refresh(provider, secret.token)
            if (fresh == null) return null
            return Credential(accounts[provider] ?: return null, fresh)
        }
        return Credential(account, secret.token)
    }

    /**
     * Call after the server answered 401 to `rejected`. Returns a token to try once more: a
     * newer one when the account changed meanwhile or a device-flow token could be refreshed.
     * Otherwise marks the account [needing sign-in][.markNeedsSignIn] and returns null.
     * Background thread only.
    */
    @JvmStatic
    fun retryToken(provider: GitProvider, rejected: String?): String? {
        synchronized(provider) {
            val secret = secret(provider)
            if (secret != null && rejected != null && (rejected != secret.token) && has(provider)) return secret.token
            if (secret != null && secret.refreshToken != null) {
                val fresh = refresh(provider, rejected)
                if (fresh != null) return fresh
            }
        }
        markNeedsSignIn(provider)
        return null
    }

    /**
     * Records that the server no longer accepts the provider's token (expired or revoked). The
     * account stays, showing "Sign in again", until the user signs in again or signs out. Any thread.
    */
    @JvmStatic
    fun markNeedsSignIn(provider: GitProvider?) {
        val account = accounts.get(provider)
        if (account == null || account.needsSignIn()) return
        val next = account.with(Account.Status.NEEDS_SIGN_IN)
        accounts.put(provider, next)
        secrets.remove(provider)
        store?.update(next)
        changed()
    }

    /**
     * The authentication header for a provider's current account and a token: {name, value}.
     * GitHub tokens and every OAuth token use `Authorization: Bearer <token>`; GitLab personal
     * access tokens use `PRIVATE-TOKEN: <token>`.
    */
    @JvmStatic
    fun authHeader(provider: GitProvider?, token: String?): Array<String?> {
        val account = accounts.get(provider)
        val kind = if (account != null)
            account.kind
        else
            if (provider == GitProvider.GITLAB) Account.Kind.GITLAB else Account.Kind.CLASSIC
        return authHeader(kind, token)
    }

    /** The authentication header for a kind of token: {name, value}. See [.authHeader]. */
    @JvmStatic
    fun authHeader(kind: Account.Kind?, token: String?): Array<String?> {
        if (kind == Account.Kind.GITLAB) return arrayOf<String?>("PRIVATE-TOKEN", token)
        return arrayOf<String?>("Authorization", "Bearer " + token)
    }

    private val SECRETS = arrayOf<Pattern>(
        Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{16,}|github_pat_[A-Za-z0-9_]{16,}|gl[a-z]{2,8}-[A-Za-z0-9_.-]{16,})"),
    )
    private val HEADER: Pattern =
        Pattern.compile("(?i)\\b(authorization|private-token|proxy-authorization)(\\s*[:=]\\s*)(?:(bearer|token|basic)\\s+)?[^\\s,;\"']+")
    private val QUERY: Pattern =
        Pattern.compile("(?i)([?&#](?:access_token|private_token|refresh_token|token|device_code)=)[^&\\s\"']+")
    private val USERINFO: Pattern = Pattern.compile("(?i)\\b(https?://)[^/\\s@\"']+@")

    /**
     * The text with secrets masked: token-shaped strings (`ghp_…`, `github_pat_…`,
     * `glpat-…`), values of Authorization and PRIVATE-TOKEN headers, `access_token`
     * and similar query parameters, credentials in URLs (`https://user:token@host`) and the
     * saved tokens themselves. Use it on anything logged or shown that a token could reach.
    */
    @JvmStatic
    fun redact(text: String?): String? {
        if (text == null || text.isEmpty()) return text
        var result: String = text
        for (secret in secrets.values) {
            val token = secret.token
            val refresh = secret.refreshToken
            if (token != null && token.length >= 8) result = result.replace(token, "[token]")
            if (refresh != null && refresh.length >= 8) result = result.replace(refresh, "[token]")
        }
        for (pattern in SECRETS) result = pattern.matcher(result).replaceAll("[token]")
        val header = HEADER.matcher(result)
        val masked = StringBuffer()
        while (header.find()) {
            val scheme = header.group(3)?.let { "$it " }.orEmpty()
            header.appendReplacement(
                masked,
                Matcher.quoteReplacement(header.group(1).orEmpty() + header.group(2).orEmpty() + scheme + "[token]")
            )
        }
        header.appendTail(masked)
        result = QUERY.matcher(masked.toString()).replaceAll("$1[token]")
        return USERINFO.matcher(result).replaceAll("$1[token]@")
    }

    /**
     * Checks a pasted personal access token with the provider's `/user` (and, for GitLab, the
     * token's own scopes and expiry) and saves it when the server accepts it. The token is trimmed
     * first. Runs in the background; `done` runs on the main thread.
    */
    fun signIn(provider: GitProvider, token: String?, done: Consumer<SignInResult>) {
        val trimmed = if (token == null) "" else token.replace("\\s+".toRegex(), "")
        pool.execute(Runnable {
            val result = signInNow(provider, trimmed, Account.Source.TOKEN, null, 0, null)
            main.post(Runnable { done.accept(result) })
        })
    }

    /**
     * Saves a token from device sign-in ([DeviceFlow]) after checking it the same way.
     * Background thread only; returns the result.
    */
    internal fun signInWithOAuth(provider: GitProvider, grant: DeviceFlow.Grant): SignInResult {
        val expiresAt =
            if (grant.expiresIn > 0) System.currentTimeMillis() + grant.expiresIn * 1000 else 0
        return signInNow(
            provider,
            grant.accessToken.orEmpty(),
            Account.Source.DEVICE,
            grant.refreshToken,
            expiresAt,
            grant.scopes
        )
    }

    private fun signInNow(
        provider: GitProvider, token: String, source: Account.Source, refreshToken: String?,
        oauthExpiresAt: Long, oauthScopes: MutableList<String?>?
    ): SignInResult {
        val result = SignInResult()
        val other: GitProvider? = GitProvider.Companion.ofToken(token)
        if (token.isEmpty()) {
            result.error = "Paste your " + provider.label + " token first."
            return result
        }
        if (other != null && other != provider) {
            result.wrongProvider = true
            result.error =
                "This looks like a " + other.label + " token. Sign in to " + other.label + " with it instead."
            return result
        }
        val kind = if (source == Account.Source.DEVICE || token.startsWith("gho_"))
            Account.Kind.OAUTH
        else
            if (provider == GitProvider.GITLAB)
                Account.Kind.GITLAB
            else
                if (token.startsWith("github_pat_")) Account.Kind.FINE_GRAINED else Account.Kind.CLASSIC
        val probe = Account(provider, "", null, null, kind, null, 0, Account.Status.OK, source, 0)
        val credential = Credential(probe, token)
        try {
            val response = GitHttp.fetch(provider.apiBase + "/user", credential)
            val user = JSONObject(response.body.orEmpty())
            val login = str(user, if (provider == GitProvider.GITLAB) "username" else "login")
            if (login == null) throw GitHttp.GitException(
                GitHttp.GitException.Kind.HTTP,
                response.status,
                "The server didn't say who you are"
            )
            val scopes: MutableList<String?> = ArrayList<String?>()
            var expiresAt = oauthExpiresAt
            if (oauthScopes != null) scopes.addAll(oauthScopes)
            if (provider == GitProvider.GITHUB) {
                if (response.scopes != null && oauthScopes == null) scopes.addAll(split(response.scopes))
                if (response.tokenExpiresAt > 0) expiresAt = response.tokenExpiresAt
                if (kind == Account.Kind.FINE_GRAINED) {
                    result.notice =
                        "Fine-grained token: Moksha sees only the repositories you chose for it."
                } else if (!scopes.isEmpty() && !scopes.contains("repo")) {
                    result.warning =
                        ("This token can't read private repositories, so Moksha shows only public ones. "
                                + "Create a token with the repo scope to see them all.")
                }
            } else {
                if (source == Account.Source.TOKEN) {
                    val self = gitlabSelf(credential)
                    if (self != null) {
                        val list = self.optJSONArray("scopes")
                        if (list != null) for (i in 0..<list.length()) scopes.add(list.optString(i))
                        val expires = str(self, "expires_at")
                        if (expires != null) expiresAt = endOfDay(expires)
                    }
                }
                val missing: MutableList<String?> = ArrayList<String?>()
                if (!scopes.isEmpty() && !scopes.contains("read_api") && !scopes.contains("api")) missing.add(
                    "read_api"
                )
                if (!scopes.isEmpty() && !scopes.contains("read_user") && !scopes.contains("api")) missing.add(
                    "read_user"
                )
                if (!missing.isEmpty()) {
                    result.warning =
                        ("This token is missing " + java.lang.String.join(" and ", missing)
                                + ", so some of Projects stays empty. Create a token with read_api and read_user to see everything.")
                }
            }
            val account = Account(
                provider, login, str(user, "name"), str(user, "avatar_url"), kind, scopes,
                expiresAt, Account.Status.OK, source, System.currentTimeMillis()
            )
            if (result.warning == null && account.expiresSoon()) {
                result.warning =
                    ("This token expires on " + DateFormat.getDateInstance(DateFormat.MEDIUM)
                        .format(
                            Date(expiresAt)
                        )
                            + ". Create a new one before then.")
            }
            val secret = TokenStore.Secret()
            secret.token = token
            secret.refreshToken = refreshToken
            val storage = store ?: throw GeneralSecurityException("Accounts not initialized")
            storage.save(account, secret)
            secrets.put(provider, secret)
            accounts.put(provider, account)
            result.account = account
            changed()
        } catch (e: GitHttp.GitException) {
            result.errorKind = e.kind
            result.error = signInError(provider, e)
        } catch (e: JSONException) {
            result.errorKind = GitHttp.GitException.Kind.HTTP
            result.error = provider.label + " sent an answer Moksha can't read. Try again."
        } catch (e: IOException) {
            result.errorKind = GitHttp.GitException.Kind.HTTP
            result.error = provider.label + " sent an answer Moksha can't read. Try again."
        } catch (e: GeneralSecurityException) {
            Log.w(
                TAG,
                "Cannot save the " + provider.label + " token: " + e.javaClass.getSimpleName()
            )
            result.error =
                "Moksha couldn't lock the token away on this phone, so it didn't keep it."
        }
        return result
    }

    private fun signInError(provider: GitProvider, e: GitHttp.GitException): String {
        when (e.kind) {
            GitHttp.GitException.Kind.UNAUTHORIZED -> return provider.label + " didn't accept this token. Check that you copied all of it and that it hasn't expired or been deleted."
            GitHttp.GitException.Kind.OFFLINE -> return "Can't reach " + provider.label + ". Check your connection and try again."
            GitHttp.GitException.Kind.RATE_LIMITED -> return provider.label + " is limiting requests right now. Try again in a few minutes."
            GitHttp.GitException.Kind.NOT_FOUND -> return provider.label + " didn't find your account with this token."
            else -> return provider.label + " answered with an error (HTTP " + e.status + "). Try again."
        }
    }

    /** GitLab's `/personal_access_tokens/self`: the token's scopes and expiry, or null when it can't be read. */
    private fun gitlabSelf(credential: Credential): JSONObject? {
        try {
            return JSONObject(
                GitHttp.get(
                    credential.api() + "/personal_access_tokens/self",
                    credential
                )
            )
        } catch (e: IOException) {
            return null
        } catch (e: JSONException) {
            return null
        }
    }

    /**
     * Forgets the provider's account and deletes its token from this phone. Moksha can't revoke a
     * personal access token itself; the token works on the provider until the user deletes it
     * there ([Account.revokeUrl]) or it expires. Null signs out of every provider.
    */
    fun signOut(provider: GitProvider?) {
        for (each in GitProvider.entries) {
            if (provider != null && each != provider) continue
            store?.delete(each)
            accounts.remove(each)
            secrets.remove(each)
        }
        changed()
    }

    // -----------------------------------------------------------------------------------------
    // Listeners
    /** Runs `listener` on the main thread after any account signs in, signs out or needs sign-in. */
    fun addListener(listener: Runnable) {
        listeners.add(listener)
    }

    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    private fun changed() {
        main.post(Runnable { for (listener in listeners) listener.run() })
    }

    // -----------------------------------------------------------------------------------------
    // Helpers
    private fun secret(provider: GitProvider): TokenStore.Secret? {
        var secret = secrets.get(provider)
        if (secret != null || store == null) return secret
        secret = store?.secret(provider)
        if (secret != null) secrets.put(provider, secret)
        return secret
    }

    /** Refreshes a device-flow token; the new token, or null (and the account then needs sign-in). */
    private fun refresh(provider: GitProvider, rejected: String?): String? {
        synchronized(provider) {
            val secret = secret(provider)
            val account = accounts.get(provider)
            if (secret == null || account == null || secret.refreshToken == null) return null
            if (rejected != null && (rejected != secret.token) && account.expiresAt - System.currentTimeMillis() > REFRESH_EARLY_MS) {
                return secret.token
            }
            try {
                val grant = DeviceFlow.refresh(provider, secret.refreshToken)
                val next = TokenStore.Secret()
                next.token = grant.accessToken
                next.refreshToken =
                    if (grant.refreshToken != null) grant.refreshToken else secret.refreshToken
                val expiresAt =
                    if (grant.expiresIn > 0) System.currentTimeMillis() + grant.expiresIn * 1000 else 0
                val updated = Account(
                    provider,
                    account.login,
                    account.name,
                    account.avatarUrl,
                    account.kind,
                    if (grant.scopes != null) grant.scopes else account.scopes,
                    expiresAt,
                    Account.Status.OK,
                    account.source,
                    account.signedInAt
                )
                (store ?: return null).save(updated, next)
                secrets.put(provider, next)
                accounts.put(provider, updated)
                return next.token
            } catch (e: IOException) {
                Log.w(
                    TAG,
                    "Cannot refresh the " + provider.label + " sign-in: " + redact(e.message.toString())
                )
                if (e is GitHttp.GitException && e.kind == GitHttp.GitException.Kind.OFFLINE) return null
                markNeedsSignIn(provider)
                return null
            } catch (e: GeneralSecurityException) {
                Log.w(
                    TAG,
                    "Cannot refresh the " + provider.label + " sign-in: " + redact(e.message.toString())
                )
                markNeedsSignIn(provider)
                return null
            }
        }
    }

    fun split(scopes: String?): MutableList<String?> {
        val result: MutableList<String?> = ArrayList<String?>()
        if (scopes == null) return result
        for (scope in scopes.split("[,\\s]+".toRegex()).dropLastWhile { it.isEmpty() }
            .toTypedArray()) if (!scope.isEmpty()) result.add(scope)
        return result
    }

    private fun endOfDay(date: String): Long {
        try {
            return LocalDate.parse(if (date.length > 10) date.substring(0, 10) else date)
                .plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() - 1
        } catch (e: RuntimeException) {
            return 0
        }
    }

    fun str(json: JSONObject?, key: String?): String? {
        if (json == null || json.isNull(key)) return null
        return json.optString(key).takeIf { it.isNotEmpty() }
    }

    /** For [DeviceFlow]: the form fields of a request, in order. */
    fun form(vararg pairs: String?): MutableMap<String?, String?> {
        val form: MutableMap<String?, String?> = LinkedHashMap<String?, String?>()
        var i = 0
        while (i + 1 < pairs.size) {
            form.put(pairs[i], pairs[i + 1])
            i += 2
        }
        return form
    }
    // -----------------------------------------------------------------------------------------
    // Signing in and out
    /** What a sign-in ended with. */
    class SignInResult {
        /** The saved account, or null when sign-in failed. */
        var account: Account? = null

        /** Signed in, but something the user should know: a missing scope or an expiry soon. */
        var warning: String? = null

        /** Signed in with a fine-grained token: it sees only the repositories the user chose. */
        var notice: String? = null

        /** Why sign-in failed, ready to show; null on success. */
        var error: String? = null

        /** The failure's kind, null on success or when it wasn't a request failure. */
        var errorKind: GitHttp.GitException.Kind? = null

        /** The token belongs to the other provider. */
        var wrongProvider: Boolean = false
        fun ok(): Boolean {
            return account != null
        }
    }
}
