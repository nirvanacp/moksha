package hacklet.nirvana.computer.git;

/**
 * An account with its token, for one background request or a short run of them. Don't keep it
 * past that, log it or put it in a view; get a fresh one from {@link Accounts#credential} (the
 * token may have been refreshed or revoked since).
 */
public final class Credential {
    public final Account account;
    public final GitProvider provider;
    /** The account's login, such as "octocat". */
    public final String login;
    /** The secret. Never log or show it; {@link Accounts#redact} masks it in text. */
    public final String token;

    public Credential(Account account, String token) {
        this.account = account;
        this.provider = account.provider;
        this.login = account.login;
        this.token = token;
    }

    /** The REST API root, such as https://api.github.com. */
    public String api() { return provider.apiBase; }

    /** GitHub's GraphQL endpoint. */
    public String graphql() { return GitProvider.GITHUB.apiBase + "/graphql"; }

    /** The authentication header for this token: {name, value}. See {@link Accounts#authHeader}. */
    public String[] header() { return Accounts.authHeader(account.kind, token); }
}
