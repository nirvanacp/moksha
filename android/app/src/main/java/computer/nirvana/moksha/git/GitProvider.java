package computer.nirvana.moksha.git;

import computer.nirvana.moksha.BuildConfig;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A Git host Moksha can sign in to: github.com or gitlab.com. Each has one account at a time
 * ({@link Accounts}). The user signs in with a personal access token they create and paste; a
 * build with an OAuth client ID ({@link #clientId}) can also sign in with a device code
 * ({@link DeviceFlow}).
 *
 * <p>A provider's credentials go only to the hosts it owns ({@link #ownsHost}): never to another
 * server, a redirect target, an applet or a servelet.
 */
public enum GitProvider {
    GITHUB("GitHub", "https://github.com", "https://api.github.com",
        Arrays.asList("repo", "read:org"),
        "https://github.com/settings/tokens/new?scopes=repo,read:org&description=Moksha",
        "https://github.com/settings/tokens",
        "https://github.com/settings/applications",
        Pattern.compile("^(ghp_[A-Za-z0-9]{20,}|gho_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})$"),
        "x-access-token",
        Arrays.asList("github.com", "api.github.com", "raw.githubusercontent.com")),
    GITLAB("GitLab", "https://gitlab.com", "https://gitlab.com/api/v4",
        Arrays.asList("read_api", "read_user"),
        "https://gitlab.com/-/user_settings/personal_access_tokens?name=Moksha&scopes=read_api,read_user",
        "https://gitlab.com/-/user_settings/personal_access_tokens",
        "https://gitlab.com/-/user_settings/applications",
        Pattern.compile("^glpat-[A-Za-z0-9_.-]{20,}$"),
        "oauth2",
        Arrays.asList("gitlab.com"));

    /** "GitHub" or "GitLab". */
    public final String label;
    /** The web address, such as https://github.com. */
    public final String webBase;
    /** The REST API root, such as https://api.github.com. */
    public final String apiBase;
    /** The scopes Moksha asks for: GitHub {@code repo, read:org}; GitLab {@code read_api, read_user}. */
    public final List<String> scopes;
    /** The provider's "new token" page with Moksha's scopes and name filled in. */
    public final String newTokenUrl;
    /** The page listing the user's personal access tokens, where they revoke one. */
    public final String tokensUrl;
    /** The page listing authorized OAuth applications (device sign-in), where they revoke Moksha. */
    public final String applicationsUrl;
    /** The username Git requests send with the token over HTTPS: {@code x-access-token} or {@code oauth2}. */
    public final String gitUsername;
    private final Pattern tokenShape;
    private final List<String> hosts;

    GitProvider(String label, String webBase, String apiBase, List<String> scopes, String newTokenUrl, String tokensUrl,
            String applicationsUrl, Pattern tokenShape, String gitUsername, List<String> hosts) {
        this.label = label; this.webBase = webBase; this.apiBase = apiBase; this.scopes = scopes;
        this.newTokenUrl = newTokenUrl; this.tokensUrl = tokensUrl; this.applicationsUrl = applicationsUrl;
        this.tokenShape = tokenShape; this.gitUsername = gitUsername; this.hosts = hosts;
    }

    /**
     * The text, trimmed, looks like one of this provider's tokens: GitHub {@code ghp_},
     * {@code gho_} or {@code github_pat_}; GitLab {@code glpat-}. Used for the clipboard check and
     * the "wrong provider" hint; a token that doesn't match is still tried.
     */
    public boolean looksLikeToken(String text) { return text != null && tokenShape.matcher(text.trim()).matches(); }

    /** The provider whose token the text looks like, or null. */
    public static GitProvider ofToken(String text) {
        for (GitProvider provider : values()) if (provider.looksLikeToken(text)) return provider;
        return null;
    }

    /** True when this provider's credentials may be sent to {@code host} (exact match, case ignored). */
    public boolean ownsHost(String host) {
        return host != null && hosts.contains(host.toLowerCase(Locale.ROOT));
    }

    /** The provider that owns {@code host}, or null for every other host. */
    public static GitProvider forHost(String host) {
        for (GitProvider provider : values()) if (provider.ownsHost(host)) return provider;
        return null;
    }

    /**
     * The OAuth application's client ID for device sign-in, or "" when this build has none. Set at
     * build time from the Gradle property or {@code android/local.properties} key
     * {@code moksha.githubClientId} / {@code moksha.gitlabClientId}, or the environment variable
     * {@code MOKSHA_GITHUB_CLIENT_ID} / {@code MOKSHA_GITLAB_CLIENT_ID}.
     */
    public String clientId() {
        String id = this == GITHUB ? BuildConfig.GITHUB_CLIENT_ID : BuildConfig.GITLAB_CLIENT_ID;
        return id == null ? "" : id.trim();
    }

    /** The provider a label such as "GitHub" or "GitLab" names (case ignored); GitHub otherwise. */
    public static GitProvider of(String label) { return "GitLab".equalsIgnoreCase(label) ? GITLAB : GITHUB; }
}
