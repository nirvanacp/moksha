package hacklet.nirvana.computer.git;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A signed-in Git account without its token: who it is, what kind of token it holds, what that
 * token may do and whether the server still accepts it. Safe to show and to keep on the main
 * thread. The token itself comes from {@link Accounts#token} or {@link Accounts#credential}.
 */
public final class Account {
    /** What kind of token the account holds. */
    public enum Kind {
        /** A GitHub classic personal access token ({@code ghp_}); its scopes are known. */
        CLASSIC,
        /** A GitHub fine-grained token ({@code github_pat_}); it sees only the repositories the user chose, and has no scopes list. */
        FINE_GRAINED,
        /** A GitLab personal access token ({@code glpat-}). */
        GITLAB,
        /** An OAuth token from device sign-in ({@link DeviceFlow}). */
        OAUTH
    }

    /** Whether the server still accepts the token. */
    public enum Status {
        OK,
        /** The server answered 401: the token expired or was revoked. The user signs in again. */
        NEEDS_SIGN_IN
    }

    /** How the user signed in. */
    public enum Source { TOKEN, DEVICE }

    public final GitProvider provider;
    public final String login, name, avatarUrl;
    public final Kind kind;
    /** The token's scopes as the server reported them; empty when it doesn't say (fine-grained tokens). */
    public final List<String> scopes;
    /** When the token expires, ms since the epoch; 0 when it doesn't, or the server doesn't say. */
    public final long expiresAt;
    public final Status status;
    public final Source source;
    /** When the account was signed in, ms since the epoch. */
    public final long signedInAt;

    public Account(GitProvider provider, String login, String name, String avatarUrl, Kind kind, List<String> scopes,
            long expiresAt, Status status, Source source, long signedInAt) {
        this.provider = provider; this.login = login; this.name = name; this.avatarUrl = avatarUrl; this.kind = kind;
        this.scopes = Collections.unmodifiableList(new ArrayList<>(scopes == null ? Collections.<String>emptyList() : scopes));
        this.expiresAt = expiresAt; this.status = status; this.source = source; this.signedInAt = signedInAt;
    }

    /** The same account with another status. */
    public Account with(Status next) {
        return new Account(provider, login, name, avatarUrl, kind, scopes, expiresAt, next, source, signedInAt);
    }

    /** The server stopped accepting the token. */
    public boolean needsSignIn() { return status == Status.NEEDS_SIGN_IN; }

    /** The token has a scopes list and it includes {@code scope}. */
    public boolean hasScope(String scope) { return scopes.contains(scope); }

    /** "@login". */
    public String handle() { return "@" + login; }

    /** The token expires within seven days (or has expired). Device-flow tokens renew themselves and never warn. */
    public boolean expiresSoon() {
        return source == Source.TOKEN && expiresAt > 0 && expiresAt - System.currentTimeMillis() < 7L * 24 * 3600_000;
    }

    /** "Classic token", "Fine-grained token", "Personal access token" or "Signed in with a code". */
    public String kindLabel() {
        switch (kind) {
            case CLASSIC: return "Classic token";
            case FINE_GRAINED: return "Fine-grained token";
            case GITLAB: return "Personal access token";
            default: return source == Source.DEVICE ? "Signed in with a code" : "OAuth token";
        }
    }

    /** The page where the user revokes this account's access on the provider. */
    public String revokeUrl() { return kind == Kind.OAUTH ? provider.applicationsUrl : provider.tokensUrl; }
}
