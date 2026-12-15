package hacklet.nirvana.computer.git;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The signed-in Git accounts, one per {@link GitProvider}, and the one way the rest of the app
 * gets a token. Call {@link #init} once from {@code Application.onCreate}.
 *
 * <h3>Using a token</h3>
 * <pre>{@code
 * // On a background thread:
 * Credential credential = Accounts.credential(GitProvider.GITHUB);   // null: not signed in
 * if (credential != null) {
 *     String[] header = credential.header();                         // {"Authorization", "Bearer …"}
 *     connection.setRequestProperty(header[0], header[1]);
 *     ...
 *     if (status == 401) {
 *         String next = Accounts.retryToken(GitProvider.GITHUB, credential.token);
 *         // next != null: try once more with it. null: the account now needs sign-in.
 *     }
 * }
 * }</pre>
 *
 * <p>Send a provider's token only to a host it owns: check {@link #forUrl} (or
 * {@link GitProvider#ownsHost}) for every request, redirects included. For JGit over HTTPS use
 * {@link GitProvider#gitUsername} as the username and the token as the password. Pass anything
 * that may hold a token (exceptions, URLs, headers) through {@link #redact} before logging or
 * showing it.
 *
 * <p>Threads: {@link #has}, {@link #account}, {@link #accounts}, {@link #forUrl},
 * {@link #authHeader} and {@link #redact} are cheap and safe anywhere. {@link #token},
 * {@link #credential} and {@link #retryToken} may decrypt or call the network: background threads
 * only. Listeners run on the main thread.
 */
public final class Accounts {
    private Accounts() {}

    private static final String TAG = "MokshaGit";
    /** An OAuth token is refreshed when it has less than this left. */
    private static final long REFRESH_EARLY_MS = 5 * 60_000;

    private static volatile TokenStore store;
    private static final Map<GitProvider, Account> accounts = new ConcurrentHashMap<>();
    private static final Map<GitProvider, TokenStore.Secret> secrets = new ConcurrentHashMap<>();
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService pool = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "moksha-accounts");
        thread.setDaemon(true);
        return thread;
    });

    /** Reads the saved accounts (not their tokens). Call once from {@code Application.onCreate}. */
    public static synchronized void init(Context context) {
        if (store != null) return;
        TokenStore opened = new TokenStore(context);
        for (GitProvider provider : GitProvider.values()) {
            Account account = opened.account(provider);
            if (account != null) accounts.put(provider, account);
        }
        store = opened;
    }

    // -----------------------------------------------------------------------------------------
    // Reading accounts

    /** True when the provider has an account whose token the server still accepts. */
    public static boolean has(GitProvider provider) {
        Account account = accounts.get(provider);
        return account != null && !account.needsSignIn();
    }

    /** True when any provider {@link #has} an account. */
    public static boolean any() {
        for (GitProvider provider : GitProvider.values()) if (has(provider)) return true;
        return false;
    }

    /** The provider's account (including one that {@link Account#needsSignIn}), or null when signed out. */
    public static Account account(GitProvider provider) { return accounts.get(provider); }

    /** Every saved account, GitHub first. */
    public static List<Account> accounts() {
        List<Account> result = new ArrayList<>();
        for (GitProvider provider : GitProvider.values()) if (accounts.get(provider) != null) result.add(accounts.get(provider));
        return result;
    }

    /**
     * The provider whose credentials may go to {@code url}: an https URL on a host the provider owns
     * (github.com, api.github.com, raw.githubusercontent.com; gitlab.com), with an account that
     * {@link #has} a token. Null for every other URL, so callers send no token there.
     */
    public static GitProvider forUrl(String url) {
        if (url == null) return null;
        android.net.Uri uri = android.net.Uri.parse(url);
        if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
        GitProvider provider = GitProvider.forHost(uri.getHost());
        return provider != null && has(provider) ? provider : null;
    }

    // -----------------------------------------------------------------------------------------
    // Tokens (background threads)

    /**
     * The provider's token, or null when signed out, when the account {@link Account#needsSignIn}
     * or when the saved token can't be decrypted. Refreshes an expiring device-flow token first.
     * Background thread only.
     */
    public static String token(GitProvider provider) {
        Credential credential = credential(provider);
        return credential == null ? null : credential.token;
    }

    /** The account with its token, as {@link #token} gives it, or null. Background thread only. */
    public static Credential credential(GitProvider provider) {
        Account account = accounts.get(provider);
        if (account == null || account.needsSignIn() || store == null) return null;
        TokenStore.Secret secret = secret(provider);
        if (secret == null) return null;
        if (account.source == Account.Source.DEVICE && account.expiresAt > 0
                && account.expiresAt - System.currentTimeMillis() < REFRESH_EARLY_MS && secret.refreshToken != null) {
            String fresh = refresh(provider, secret.token);
            if (fresh == null) return null;
            return new Credential(accounts.get(provider), fresh);
        }
        return new Credential(account, secret.token);
    }

    /**
     * Call after the server answered 401 to {@code rejected}. Returns a token to try once more: a
     * newer one when the account changed meanwhile or a device-flow token could be refreshed.
     * Otherwise marks the account {@link #markNeedsSignIn needing sign-in} and returns null.
     * Background thread only.
     */
    public static String retryToken(GitProvider provider, String rejected) {
        synchronized (provider) {
            TokenStore.Secret secret = secret(provider);
            if (secret != null && rejected != null && !rejected.equals(secret.token) && has(provider)) return secret.token;
            if (secret != null && secret.refreshToken != null) {
                String fresh = refresh(provider, rejected);
                if (fresh != null) return fresh;
            }
        }
        markNeedsSignIn(provider);
        return null;
    }

    /**
     * Records that the server no longer accepts the provider's token (expired or revoked). The
     * account stays, showing "Sign in again", until the user signs in again or signs out. Any thread.
     */
    public static void markNeedsSignIn(GitProvider provider) {
        Account account = accounts.get(provider);
        if (account == null || account.needsSignIn()) return;
        Account next = account.with(Account.Status.NEEDS_SIGN_IN);
        accounts.put(provider, next);
        secrets.remove(provider);
        if (store != null) store.update(next);
        changed();
    }

    /**
     * The authentication header for a provider's current account and a token: {name, value}.
     * GitHub tokens and every OAuth token use {@code Authorization: Bearer <token>}; GitLab personal
     * access tokens use {@code PRIVATE-TOKEN: <token>}.
     */
    public static String[] authHeader(GitProvider provider, String token) {
        Account account = accounts.get(provider);
        Account.Kind kind = account != null ? account.kind
            : provider == GitProvider.GITLAB ? Account.Kind.GITLAB : Account.Kind.CLASSIC;
        return authHeader(kind, token);
    }

    /** The authentication header for a kind of token: {name, value}. See {@link #authHeader(GitProvider, String)}. */
    public static String[] authHeader(Account.Kind kind, String token) {
        if (kind == Account.Kind.GITLAB) return new String[] {"PRIVATE-TOKEN", token};
        return new String[] {"Authorization", "Bearer " + token};
    }

    private static final Pattern[] SECRETS = {
        Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{16,}|github_pat_[A-Za-z0-9_]{16,}|gl[a-z]{2,8}-[A-Za-z0-9_.-]{16,})"),
    };
    private static final Pattern HEADER = Pattern.compile("(?i)\\b(authorization|private-token|proxy-authorization)(\\s*[:=]\\s*)(?:(bearer|token|basic)\\s+)?[^\\s,;\"']+");
    private static final Pattern QUERY = Pattern.compile("(?i)([?&#](?:access_token|private_token|refresh_token|token|device_code)=)[^&\\s\"']+");
    private static final Pattern USERINFO = Pattern.compile("(?i)\\b(https?://)[^/\\s@\"']+@");

    /**
     * The text with secrets masked: token-shaped strings ({@code ghp_…}, {@code github_pat_…},
     * {@code glpat-…}), values of Authorization and PRIVATE-TOKEN headers, {@code access_token}
     * and similar query parameters, credentials in URLs ({@code https://user:token@host}) and the
     * saved tokens themselves. Use it on anything logged or shown that a token could reach.
     */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) return text;
        String result = text;
        for (TokenStore.Secret secret : secrets.values()) {
            if (secret.token != null && secret.token.length() >= 8) result = result.replace(secret.token, "[token]");
            if (secret.refreshToken != null && secret.refreshToken.length() >= 8) result = result.replace(secret.refreshToken, "[token]");
        }
        for (Pattern pattern : SECRETS) result = pattern.matcher(result).replaceAll("[token]");
        Matcher header = HEADER.matcher(result);
        StringBuffer masked = new StringBuffer();
        while (header.find()) {
            String scheme = header.group(3) == null ? "" : header.group(3) + " ";
            header.appendReplacement(masked, Matcher.quoteReplacement(header.group(1) + header.group(2) + scheme + "[token]"));
        }
        header.appendTail(masked);
        result = QUERY.matcher(masked.toString()).replaceAll("$1[token]");
        return USERINFO.matcher(result).replaceAll("$1[token]@");
    }

    // -----------------------------------------------------------------------------------------
    // Signing in and out

    /** What a sign-in ended with. */
    public static final class SignInResult {
        /** The saved account, or null when sign-in failed. */
        public Account account;
        /** Signed in, but something the user should know: a missing scope or an expiry soon. */
        public String warning;
        /** Signed in with a fine-grained token: it sees only the repositories the user chose. */
        public String notice;
        /** Why sign-in failed, ready to show; null on success. */
        public String error;
        /** The failure's kind, null on success or when it wasn't a request failure. */
        public GitHttp.GitException.Kind errorKind;
        /** The token belongs to the other provider. */
        public boolean wrongProvider;
        public boolean ok() { return account != null; }
    }

    /**
     * Checks a pasted personal access token with the provider's {@code /user} (and, for GitLab, the
     * token's own scopes and expiry) and saves it when the server accepts it. The token is trimmed
     * first. Runs in the background; {@code done} runs on the main thread.
     */
    public static void signIn(GitProvider provider, String token, Consumer<SignInResult> done) {
        String trimmed = token == null ? "" : token.replaceAll("\\s+", "");
        pool.execute(() -> {
            SignInResult result = signInNow(provider, trimmed, Account.Source.TOKEN, null, 0, null);
            main.post(() -> done.accept(result));
        });
    }

    /**
     * Saves a token from device sign-in ({@link DeviceFlow}) after checking it the same way.
     * Background thread only; returns the result.
     */
    static SignInResult signInWithOAuth(GitProvider provider, DeviceFlow.Grant grant) {
        long expiresAt = grant.expiresIn > 0 ? System.currentTimeMillis() + grant.expiresIn * 1000 : 0;
        return signInNow(provider, grant.accessToken, Account.Source.DEVICE, grant.refreshToken, expiresAt, grant.scopes);
    }

    private static SignInResult signInNow(GitProvider provider, String token, Account.Source source, String refreshToken,
            long oauthExpiresAt, List<String> oauthScopes) {
        SignInResult result = new SignInResult();
        GitProvider other = GitProvider.ofToken(token);
        if (token.isEmpty()) {
            result.error = "Paste your " + provider.label + " token first.";
            return result;
        }
        if (other != null && other != provider) {
            result.wrongProvider = true;
            result.error = "This looks like a " + other.label + " token. Sign in to " + other.label + " with it instead.";
            return result;
        }
        Account.Kind kind = source == Account.Source.DEVICE || token.startsWith("gho_") ? Account.Kind.OAUTH
            : provider == GitProvider.GITLAB ? Account.Kind.GITLAB
            : token.startsWith("github_pat_") ? Account.Kind.FINE_GRAINED : Account.Kind.CLASSIC;
        Account probe = new Account(provider, "", null, null, kind, null, 0, Account.Status.OK, source, 0);
        Credential credential = new Credential(probe, token);
        try {
            GitHttp.Response response = GitHttp.fetch(provider.apiBase + "/user", credential);
            JSONObject user = new JSONObject(response.body);
            String login = str(user, provider == GitProvider.GITLAB ? "username" : "login");
            if (login == null) throw new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, response.status, "The server didn't say who you are");
            List<String> scopes = new ArrayList<>();
            long expiresAt = oauthExpiresAt;
            if (oauthScopes != null) scopes.addAll(oauthScopes);
            if (provider == GitProvider.GITHUB) {
                if (response.scopes != null && oauthScopes == null) scopes.addAll(split(response.scopes));
                if (response.tokenExpiresAt > 0) expiresAt = response.tokenExpiresAt;
                if (kind == Account.Kind.FINE_GRAINED) {
                    result.notice = "Fine-grained token: Moksha sees only the repositories you chose for it.";
                } else if (!scopes.isEmpty() && !scopes.contains("repo")) {
                    result.warning = "This token can't read private repositories, so Moksha shows only public ones. "
                        + "Create a token with the repo scope to see them all.";
                }
            } else {
                if (source == Account.Source.TOKEN) {
                    JSONObject self = gitlabSelf(credential);
                    if (self != null) {
                        JSONArray list = self.optJSONArray("scopes");
                        if (list != null) for (int i = 0; i < list.length(); i++) scopes.add(list.optString(i));
                        String expires = str(self, "expires_at");
                        if (expires != null) expiresAt = endOfDay(expires);
                    }
                }
                List<String> missing = new ArrayList<>();
                if (!scopes.isEmpty() && !scopes.contains("read_api") && !scopes.contains("api")) missing.add("read_api");
                if (!scopes.isEmpty() && !scopes.contains("read_user") && !scopes.contains("api")) missing.add("read_user");
                if (!missing.isEmpty()) {
                    result.warning = "This token is missing " + String.join(" and ", missing)
                        + ", so some of Factory stays empty. Create a token with read_api and read_user to see everything.";
                }
            }
            Account account = new Account(provider, login, str(user, "name"), str(user, "avatar_url"), kind, scopes,
                expiresAt, Account.Status.OK, source, System.currentTimeMillis());
            if (result.warning == null && account.expiresSoon()) {
                result.warning = "This token expires on " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(expiresAt))
                    + ". Create a new one before then.";
            }
            TokenStore.Secret secret = new TokenStore.Secret();
            secret.token = token;
            secret.refreshToken = refreshToken;
            if (store == null) throw new GeneralSecurityException("Accounts not initialized");
            store.save(account, secret);
            secrets.put(provider, secret);
            accounts.put(provider, account);
            result.account = account;
            changed();
        } catch (GitHttp.GitException e) {
            result.errorKind = e.kind;
            result.error = signInError(provider, e);
        } catch (JSONException | IOException e) {
            result.errorKind = GitHttp.GitException.Kind.HTTP;
            result.error = provider.label + " sent an answer Moksha can't read. Try again.";
        } catch (GeneralSecurityException e) {
            Log.w(TAG, "Cannot save the " + provider.label + " token: " + e.getClass().getSimpleName());
            result.error = "Moksha couldn't lock the token away on this phone, so it didn't keep it.";
        }
        return result;
    }

    private static String signInError(GitProvider provider, GitHttp.GitException e) {
        switch (e.kind) {
            case UNAUTHORIZED: return provider.label + " didn't accept this token. Check that you copied all of it and that it hasn't expired or been deleted.";
            case OFFLINE: return "Can't reach " + provider.label + ". Check your connection and try again.";
            case RATE_LIMITED: return provider.label + " is limiting requests right now. Try again in a few minutes.";
            case NOT_FOUND: return provider.label + " didn't find your account with this token.";
            default: return provider.label + " answered with an error (HTTP " + e.status + "). Try again.";
        }
    }

    /** GitLab's {@code /personal_access_tokens/self}: the token's scopes and expiry, or null when it can't be read. */
    private static JSONObject gitlabSelf(Credential credential) {
        try {
            return new JSONObject(GitHttp.get(credential.api() + "/personal_access_tokens/self", credential));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    /**
     * Forgets the provider's account and deletes its token from this phone. Moksha can't revoke a
     * personal access token itself; the token works on the provider until the user deletes it
     * there ({@link Account#revokeUrl}) or it expires. Null signs out of every provider.
     */
    public static void signOut(GitProvider provider) {
        for (GitProvider each : GitProvider.values()) {
            if (provider != null && each != provider) continue;
            if (store != null) store.delete(each);
            accounts.remove(each);
            secrets.remove(each);
        }
        changed();
    }

    // -----------------------------------------------------------------------------------------
    // Listeners

    /** Runs {@code listener} on the main thread after any account signs in, signs out or needs sign-in. */
    public static void addListener(Runnable listener) { listeners.add(listener); }

    public static void removeListener(Runnable listener) { listeners.remove(listener); }

    private static void changed() {
        main.post(() -> { for (Runnable listener : listeners) listener.run(); });
    }

    // -----------------------------------------------------------------------------------------
    // Helpers

    private static TokenStore.Secret secret(GitProvider provider) {
        TokenStore.Secret secret = secrets.get(provider);
        if (secret != null || store == null) return secret;
        secret = store.secret(provider);
        if (secret != null) secrets.put(provider, secret);
        return secret;
    }

    /** Refreshes a device-flow token; the new token, or null (and the account then needs sign-in). */
    private static String refresh(GitProvider provider, String rejected) {
        synchronized (provider) {
            TokenStore.Secret secret = secret(provider);
            Account account = accounts.get(provider);
            if (secret == null || account == null || secret.refreshToken == null) return null;
            if (rejected != null && !rejected.equals(secret.token) && account.expiresAt - System.currentTimeMillis() > REFRESH_EARLY_MS) {
                return secret.token;
            }
            try {
                DeviceFlow.Grant grant = DeviceFlow.refresh(provider, secret.refreshToken);
                TokenStore.Secret next = new TokenStore.Secret();
                next.token = grant.accessToken;
                next.refreshToken = grant.refreshToken != null ? grant.refreshToken : secret.refreshToken;
                long expiresAt = grant.expiresIn > 0 ? System.currentTimeMillis() + grant.expiresIn * 1000 : 0;
                Account updated = new Account(provider, account.login, account.name, account.avatarUrl, account.kind,
                    grant.scopes != null ? grant.scopes : account.scopes, expiresAt, Account.Status.OK, account.source, account.signedInAt);
                store.save(updated, next);
                secrets.put(provider, next);
                accounts.put(provider, updated);
                return next.token;
            } catch (IOException | GeneralSecurityException e) {
                Log.w(TAG, "Cannot refresh the " + provider.label + " sign-in: " + redact(String.valueOf(e.getMessage())));
                if (e instanceof GitHttp.GitException && ((GitHttp.GitException) e).kind == GitHttp.GitException.Kind.OFFLINE) return null;
                markNeedsSignIn(provider);
                return null;
            }
        }
    }

    static List<String> split(String scopes) {
        List<String> result = new ArrayList<>();
        if (scopes == null) return result;
        for (String scope : scopes.split("[,\\s]+")) if (!scope.isEmpty()) result.add(scope);
        return result;
    }

    private static long endOfDay(String date) {
        try {
            return LocalDate.parse(date.length() > 10 ? date.substring(0, 10) : date).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() - 1;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    static String str(JSONObject json, String key) {
        if (json == null || json.isNull(key)) return null;
        String value = json.optString(key, null);
        return value == null || value.isEmpty() ? null : value;
    }

    /** For {@link DeviceFlow}: the form fields of a request, in order. */
    static Map<String, String> form(String... pairs) {
        Map<String, String> form = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) form.put(pairs[i], pairs[i + 1]);
        return form;
    }
}
