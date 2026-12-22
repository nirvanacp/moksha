package computer.nirvana.moksha.git

/**
 * An account with its token, for one background request or a short run of them. Don't keep it
 * past that, log it or put it in a view; get a fresh one from [Accounts.credential] (the
 * token may have been refreshed or revoked since).
 */
class Credential(account: Account, token: String?) {
    val account: Account
    val provider: GitProvider

    /** The account's login, such as "octocat". */
    val login: String?

    /** The secret. Never log or show it; [Accounts.redact] masks it in text. */
    val token: String?

    init {
        this.account = account
        this.provider = account.provider
        this.login = account.login
        this.token = token
    }

    /** The REST API root, such as https://api.github.com. */
    fun api(): String {
        return provider.apiBase
    }

    /** GitHub's GraphQL endpoint. */
    fun graphql(): String {
        return GitProvider.GITHUB.apiBase + "/graphql"
    }

    /** The authentication header for this token: {name, value}. See [Accounts.authHeader]. */
    fun header(): Array<String?> {
        return Accounts.authHeader(account.kind, token)
    }
}
