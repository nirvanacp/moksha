package hacklet.nirvana.computer.git;

import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Sign-in with a one-time code (OAuth 2.0 device authorization grant, RFC 8628), for builds that
 * have an OAuth application's client ID ({@link GitProvider#clientId}). Moksha asks the provider
 * for a code, the user enters it on the provider's website, and Moksha polls until they approve.
 * No client secret is involved, so Moksha can't revoke such a token itself; the user removes the
 * app on the provider's applications page.
 *
 * <p>GitHub: {@code POST github.com/login/device/code}, then {@code login/oauth/access_token}; it
 * answers pending and errors with HTTP 200. GitLab: {@code POST gitlab.com/oauth/authorize_device},
 * then {@code oauth/token}; its tokens expire after two hours and are refreshed with the refresh
 * token ({@link Accounts#credential} does that).
 */
public final class DeviceFlow {
    private DeviceFlow() {}

    private static final String GRANT = "urn:ietf:params:oauth:grant-type:device_code";

    /** This build can sign in to the provider with a code. */
    public static boolean available(GitProvider provider) { return !provider.clientId().isEmpty(); }

    /** A code the user enters on the provider's website. */
    public static final class Code {
        public final GitProvider provider;
        /** The code to show, such as "WDJB-MJHT". */
        public String userCode;
        /** The page where the user enters the code. */
        public String verificationUri;
        /** GitLab: the same page with the code filled in; null when the provider doesn't give one. */
        public String verificationUriComplete;
        /** When the code stops working, ms since the epoch. */
        public long expiresAt;
        String deviceCode;
        long intervalMs;

        Code(GitProvider provider) { this.provider = provider; }

        /** The page to open: with the code filled in when the provider allows it. */
        public String openUrl() { return verificationUriComplete != null ? verificationUriComplete : verificationUri; }
    }

    /** What the provider granted. */
    static final class Grant {
        String accessToken, refreshToken;
        /** Seconds the access token lives; 0 when it doesn't expire. */
        long expiresIn;
        /** The granted scopes, or null when the provider didn't say. */
        List<String> scopes;
    }

    /** What a device sign-in tells its page, always on the main thread. */
    public interface Listener {
        /** The code to show. */
        void code(Code code);
        /** The user approved and the account is saved ({@code result.ok()}), or saving it failed. */
        void done(Accounts.SignInResult result);
        /** The sign-in stopped: the code expired, the user declined, or a request failed. Ready to show. */
        void failed(String message);
    }

    /** A running device sign-in. */
    public static final class Session {
        private volatile boolean cancelled;

        /** Stops polling; the listener hears nothing more. Call when the page goes away. */
        public void cancel() { cancelled = true; }

        public boolean cancelled() { return cancelled; }
    }

    /** Starts a device sign-in on a background thread. Cancel the session when its page detaches. */
    public static Session begin(GitProvider provider, Listener listener) {
        Session session = new Session();
        Handler main = new Handler(Looper.getMainLooper());
        Thread thread = new Thread(() -> {
            Code code;
            try {
                code = start(provider);
            } catch (IOException e) {
                String message = e instanceof GitHttp.GitException && ((GitHttp.GitException) e).kind == GitHttp.GitException.Kind.OFFLINE
                    ? "Can't reach " + provider.label + ". Check your connection and try again."
                    : e.getMessage();
                main.post(() -> { if (!session.cancelled) listener.failed(message); });
                return;
            }
            main.post(() -> { if (!session.cancelled) listener.code(code); });
            long interval = code.intervalMs;
            while (!session.cancelled) {
                try {
                    Thread.sleep(interval);
                } catch (InterruptedException e) {
                    return;
                }
                if (session.cancelled) return;
                if (System.currentTimeMillis() > code.expiresAt) {
                    main.post(() -> { if (!session.cancelled) listener.failed("The code expired. Get a new one and try again."); });
                    return;
                }
                try {
                    GitHttp.Response response = GitHttp.postForm(tokenUrl(provider), Accounts.form(
                        "client_id", provider.clientId(), "device_code", code.deviceCode, "grant_type", GRANT));
                    JSONObject json = new JSONObject(response.body);
                    String error = Accounts.str(json, "error");
                    if ("authorization_pending".equals(error)) continue;
                    if ("slow_down".equals(error)) {
                        interval += 5000;
                        continue;
                    }
                    if (error != null) {
                        String message = "access_denied".equals(error) ? "You declined on " + provider.label + ". Moksha isn't signed in."
                            : "expired_token".equals(error) ? "The code expired. Get a new one and try again."
                            : provider.label + " stopped the sign-in (" + error + "). Try again.";
                        main.post(() -> { if (!session.cancelled) listener.failed(message); });
                        return;
                    }
                    Grant grant = grant(json);
                    if (grant.accessToken == null) continue;
                    Accounts.SignInResult result = Accounts.signInWithOAuth(provider, grant);
                    main.post(() -> { if (!session.cancelled) listener.done(result); });
                    return;
                } catch (GitHttp.GitException e) {
                    if (e.kind == GitHttp.GitException.Kind.RATE_LIMITED) interval += 5000;
                    // Offline for a moment: keep polling until the code expires.
                } catch (IOException | JSONException e) {
                    // An unreadable answer: poll again.
                }
            }
        }, "moksha-device-sign-in");
        thread.setDaemon(true);
        thread.start();
        return session;
    }

    /** Asks the provider for a code. Background thread. */
    static Code start(GitProvider provider) throws IOException {
        if (!available(provider)) throw new IOException("This build can't sign in to " + provider.label + " with a code.");
        String url = provider == GitProvider.GITHUB ? "https://github.com/login/device/code" : "https://gitlab.com/oauth/authorize_device";
        GitHttp.Response response = GitHttp.postForm(url, Accounts.form(
            "client_id", provider.clientId(), "scope", String.join(" ", provider.scopes)));
        try {
            JSONObject json = new JSONObject(response.body);
            Code code = new Code(provider);
            code.deviceCode = Accounts.str(json, "device_code");
            code.userCode = Accounts.str(json, "user_code");
            code.verificationUri = Accounts.str(json, "verification_uri");
            code.verificationUriComplete = Accounts.str(json, "verification_uri_complete");
            code.expiresAt = System.currentTimeMillis() + Math.max(60, json.optLong("expires_in", 900)) * 1000;
            code.intervalMs = Math.max(1, json.optLong("interval", 5)) * 1000;
            if (response.status >= 300 || code.deviceCode == null || code.userCode == null || code.verificationUri == null) {
                throw new IOException(provider.label + " didn't give a code. This build's sign-in app may be set up wrong; use a token instead.");
            }
            return code;
        } catch (JSONException e) {
            throw new IOException(provider.label + " didn't give a code. Use a token instead.");
        }
    }

    /** Exchanges a refresh token for a new access token. Background thread. */
    static Grant refresh(GitProvider provider, String refreshToken) throws IOException {
        Map<String, String> form = Accounts.form("client_id", provider.clientId(), "grant_type", "refresh_token",
            "refresh_token", refreshToken);
        GitHttp.Response response = GitHttp.postForm(tokenUrl(provider), form);
        try {
            JSONObject json = new JSONObject(response.body);
            Grant grant = grant(json);
            if (response.status >= 300 || grant.accessToken == null) {
                throw new GitHttp.GitException(GitHttp.GitException.Kind.UNAUTHORIZED, response.status, "Refresh refused");
            }
            return grant;
        } catch (JSONException e) {
            throw new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, response.status, "Unreadable answer");
        }
    }

    private static String tokenUrl(GitProvider provider) {
        return provider == GitProvider.GITHUB ? "https://github.com/login/oauth/access_token" : "https://gitlab.com/oauth/token";
    }

    private static Grant grant(JSONObject json) {
        Grant grant = new Grant();
        grant.accessToken = Accounts.str(json, "access_token");
        grant.refreshToken = Accounts.str(json, "refresh_token");
        grant.expiresIn = json.optLong("expires_in", 0);
        String scope = Accounts.str(json, "scope");
        grant.scopes = scope == null ? null : Accounts.split(scope);
        return grant;
    }
}
