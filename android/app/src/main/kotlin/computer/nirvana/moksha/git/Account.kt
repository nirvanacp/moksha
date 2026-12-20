package computer.nirvana.moksha.git

import java.util.Collections

/**
 * A signed-in Git account without its token: who it is, what kind of token it holds, what that
 * token may do and whether the server still accepts it. Safe to show and to keep on the main
 * thread. The token itself comes from [Accounts.token] or [Accounts.credential].
 */
class Account(
    val provider: GitProvider,
    val login: String,
    val name: String?,
    val avatarUrl: String?,
    val kind: Kind,
    scopes: MutableList<String?>?,
    /** When the token expires, ms since the epoch; 0 when it doesn't, or the server doesn't say. */
    val expiresAt: Long,
    val status: Status,
    val source: Source,
    /** When the account was signed in, ms since the epoch. */
    val signedInAt: Long
) {
    /** What kind of token the account holds. */
    enum class Kind {
        /** A GitHub classic personal access token (`ghp_`); its scopes are known. */
        CLASSIC,

        /** A GitHub fine-grained token (`github_pat_`); it sees only the repositories the user chose, and has no scopes list. */
        FINE_GRAINED,

        /** A GitLab personal access token (`glpat-`). */
        GITLAB,

        /** An OAuth token from device sign-in ([DeviceFlow]). */
        OAUTH
    }

    /** Whether the server still accepts the token. */
    enum class Status {
        OK,

        /** The server answered 401: the token expired or was revoked. The user signs in again. */
        NEEDS_SIGN_IN
    }

    /** How the user signed in. */
    enum class Source {
        TOKEN, DEVICE
    }

    /** The token's scopes as the server reported them; empty when it doesn't say (fine-grained tokens). */
    val scopes: MutableList<String?>

    init {
        this.scopes =
            Collections.unmodifiableList<String?>(ArrayList<String?>(if (scopes == null) mutableListOf<String?>() else scopes))
    }

    /** The same account with another status. */
    fun with(next: Status): Account {
        return Account(
            provider,
            login,
            name,
            avatarUrl,
            kind,
            scopes,
            expiresAt,
            next,
            source,
            signedInAt
        )
    }

    /** The server stopped accepting the token. */
    fun needsSignIn(): Boolean {
        return status == Status.NEEDS_SIGN_IN
    }

    /** The token has a scopes list and it includes `scope`. */
    fun hasScope(scope: String?): Boolean {
        return scopes.contains(scope)
    }

    /** "@login". */
    fun handle(): String {
        return "@" + login
    }

    /** The token expires within seven days (or has expired). Device-flow tokens renew themselves and never warn. */
    fun expiresSoon(): Boolean {
        return source == Source.TOKEN && expiresAt > 0 && expiresAt - System.currentTimeMillis() < 7L * 24 * 3600000
    }

    /** "Classic token", "Fine-grained token", "Personal access token" or "Signed in with a code". */
    fun kindLabel(): String {
        when (kind) {
            Kind.CLASSIC -> return "Classic token"
            Kind.FINE_GRAINED -> return "Fine-grained token"
            Kind.GITLAB -> return "Personal access token"
            else -> return if (source == Source.DEVICE) "Signed in with a code" else "OAuth token"
        }
    }

    /** The page where the user revokes this account's access on the provider. */
    fun revokeUrl(): String? {
        return if (kind == Kind.OAUTH) provider.applicationsUrl else provider.tokensUrl
    }
}
