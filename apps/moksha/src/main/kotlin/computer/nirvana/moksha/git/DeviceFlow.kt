package computer.nirvana.moksha.git

import android.os.Handler
import android.os.Looper
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.concurrent.Volatile
import kotlin.math.max

/**
 * Sign-in with a one-time code (OAuth 2.0 device authorization grant, RFC 8628), for builds that
 * have an OAuth application's client ID ([GitProvider.clientId]). Moksha asks the provider
 * for a code, the user enters it on the provider's website, and Moksha polls until they approve.
 * No client secret is involved, so Moksha can't revoke such a token itself; the user removes the
 * app on the provider's applications page.
 *
 *
 * GitHub: `POST github.com/login/device/code`, then `login/oauth/access_token`; it
 * answers pending and errors with HTTP 200. GitLab: `POST gitlab.com/oauth/authorize_device`,
 * then `oauth/token`; its tokens expire after two hours and are refreshed with the refresh
 * token ([Accounts.credential] does that).
 */
object DeviceFlow {
    private const val GRANT = "urn:ietf:params:oauth:grant-type:device_code"

    /** This build can sign in to the provider with a code. */
    fun available(provider: GitProvider): Boolean {
        return !provider.clientId().isEmpty()
    }

    /** Starts a device sign-in on a background thread. Cancel the session when its page detaches. */
    fun begin(provider: GitProvider, listener: Listener): Session {
        val session = Session()
        val main = Handler(Looper.getMainLooper())
        val thread = Thread(Runnable {
            val code: Code?
            try {
                code = start(provider)
            } catch (e: IOException) {
                val message =
                    if (e is GitHttp.GitException && e.kind == GitHttp.GitException.Kind.OFFLINE)
                        "Can't reach " + provider.label + ". Check your connection and try again."
                    else
                        e.message
                main.post(Runnable { if (!session.cancelled()) listener.failed(message) })
                return@Runnable
            }
            main.post(Runnable { if (!session.cancelled()) listener.code(code) })
            var interval = code.intervalMs
            while (!session.cancelled()) {
                try {
                    Thread.sleep(interval)
                } catch (e: InterruptedException) {
                    return@Runnable
                }
                if (session.cancelled()) return@Runnable
                if (System.currentTimeMillis() > code.expiresAt) {
                    main.post(Runnable { if (!session.cancelled()) listener.failed("The code expired. Get a new one and try again.") })
                    return@Runnable
                }
                try {
                    val response = GitHttp.postForm(
                        tokenUrl(provider), Accounts.form(
                            "client_id",
                            provider.clientId(),
                            "device_code",
                            code.deviceCode,
                            "grant_type",
                            GRANT
                        )
                    )
                    val json = JSONObject(response.body.orEmpty())
                    val error = Accounts.str(json, "error")
                    if ("authorization_pending" == error) continue
                    if ("slow_down" == error) {
                        interval += 5000
                        continue
                    }
                    if (error != null) {
                        val message = if ("access_denied" == error)
                            "You declined on " + provider.label + ". Moksha isn't signed in."
                        else
                            if ("expired_token" == error)
                                "The code expired. Get a new one and try again."
                            else
                                provider.label + " stopped the sign-in (" + error + "). Try again."
                        main.post(Runnable { if (!session.cancelled()) listener.failed(message) })
                        return@Runnable
                    }
                    val grant = grant(json)
                    if (grant.accessToken == null) continue
                    val result = Accounts.signInWithOAuth(provider, grant)
                    main.post(Runnable { if (!session.cancelled()) listener.done(result) })
                    return@Runnable
                } catch (e: GitHttp.GitException) {
                    if (e.kind == GitHttp.GitException.Kind.RATE_LIMITED) interval += 5000
                    // Offline for a moment: keep polling until the code expires.
                } catch (e: IOException) {
                    // An unreadable answer: poll again.
                } catch (e: JSONException) {
                }
            }
        }, "moksha-device-sign-in")
        thread.setDaemon(true)
        thread.start()
        return session
    }

    /** Asks the provider for a code. Background thread. */
    @Throws(IOException::class)
    fun start(provider: GitProvider): Code {
        if (!available(provider)) throw IOException("This build can't sign in to " + provider.label + " with a code.")
        val url =
            if (provider == GitProvider.GITHUB) "https://github.com/login/device/code" else "https://gitlab.com/oauth/authorize_device"
        val response = GitHttp.postForm(
            url, Accounts.form(
                "client_id",
                provider.clientId(),
                "scope",
                java.lang.String.join(" ", provider.scopes)
            )
        )
        try {
            val json = JSONObject(response.body.orEmpty())
            val code = Code(provider)
            code.deviceCode = Accounts.str(json, "device_code")
            code.userCode = Accounts.str(json, "user_code")
            code.verificationUri = Accounts.str(json, "verification_uri")
            code.verificationUriComplete = Accounts.str(json, "verification_uri_complete")
            code.expiresAt =
                System.currentTimeMillis() + max(60, json.optLong("expires_in", 900)) * 1000
            code.intervalMs = max(1, json.optLong("interval", 5)) * 1000
            if (response.status >= 300 || code.deviceCode == null || code.userCode == null || code.verificationUri == null) {
                throw IOException(provider.label + " didn't give a code. This build's sign-in app may be set up wrong; use a token instead.")
            }
            return code
        } catch (e: JSONException) {
            throw IOException(provider.label + " didn't give a code. Use a token instead.")
        }
    }

    /** Exchanges a refresh token for a new access token. Background thread. */
    @Throws(IOException::class)
    internal fun refresh(provider: GitProvider, refreshToken: String?): Grant {
        val form = Accounts.form(
            "client_id", provider.clientId(), "grant_type", "refresh_token",
            "refresh_token", refreshToken
        )
        val response = GitHttp.postForm(tokenUrl(provider), form)
        try {
            val json = JSONObject(response.body.orEmpty())
            val grant = grant(json)
            if (response.status >= 300 || grant.accessToken == null) {
                throw GitHttp.GitException(
                    GitHttp.GitException.Kind.UNAUTHORIZED,
                    response.status,
                    "Refresh refused"
                )
            }
            return grant
        } catch (e: JSONException) {
            throw GitHttp.GitException(
                GitHttp.GitException.Kind.HTTP,
                response.status,
                "Unreadable answer"
            )
        }
    }

    private fun tokenUrl(provider: GitProvider?): String {
        return if (provider == GitProvider.GITHUB) "https://github.com/login/oauth/access_token" else "https://gitlab.com/oauth/token"
    }

    private fun grant(json: JSONObject): Grant {
        val grant = Grant()
        grant.accessToken = Accounts.str(json, "access_token")
        grant.refreshToken = Accounts.str(json, "refresh_token")
        grant.expiresIn = json.optLong("expires_in", 0)
        val scope = Accounts.str(json, "scope")
        grant.scopes = if (scope == null) null else Accounts.split(scope)
        return grant
    }

    /** A code the user enters on the provider's website. */
    class Code internal constructor(val provider: GitProvider?) {
        /** The code to show, such as "WDJB-MJHT". */
        var userCode: String? = null

        /** The page where the user enters the code. */
        var verificationUri: String? = null

        /** GitLab: the same page with the code filled in; null when the provider doesn't give one. */
        var verificationUriComplete: String? = null

        /** When the code stops working, ms since the epoch. */
        var expiresAt: Long = 0
        var deviceCode: String? = null
        var intervalMs: Long = 0

        /** The page to open: with the code filled in when the provider allows it. */
        fun openUrl(): String? {
            return if (verificationUriComplete != null) verificationUriComplete else verificationUri
        }
    }

    /** What the provider granted. */
    internal class Grant {
        var accessToken: String? = null
        var refreshToken: String? = null

        /** Seconds the access token lives; 0 when it doesn't expire. */
        var expiresIn: Long = 0

        /** The granted scopes, or null when the provider didn't say. */
        var scopes: MutableList<String?>? = null
    }

    /** What a device sign-in tells its page, always on the main thread. */
    interface Listener {
        /** The code to show. */
        fun code(given: Code)

        /** The user approved and the account is saved (`result.ok()`), or saving it failed. */
        fun done(result: Accounts.SignInResult)

        /** The sign-in stopped: the code expired, the user declined, or a request failed. Ready to show. */
        fun failed(message: String?)
    }

    /** A running device sign-in. */
    class Session {
        @Volatile
        private var cancelled = false

        /** Stops polling; the listener hears nothing more. Call when the page goes away. */
        fun cancel() {
            cancelled = true
        }

        fun cancelled(): Boolean {
            return cancelled
        }
    }
}
