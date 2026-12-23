package computer.nirvana.moksha.git

import computer.nirvana.moksha.BuildConfig
import java.util.regex.Pattern

/**
 * A Git host Moksha can sign in to: github.com or gitlab.com. Each has one account at a time
 * ([Accounts]). The user signs in with a personal access token they create and paste; a
 * build with an OAuth client ID ([.clientId]) can also sign in with a device code
 * ([DeviceFlow]).
 *
 *
 * A provider's credentials go only to the hosts it owns ([.ownsHost]): never to another
 * server, a redirect target, an applet or a servelet.
 */
enum class GitProvider(
    label: String,
    webBase: String,
    apiBase: String,
    scopes: MutableList<String?>,
    newTokenUrl: String,
    tokensUrl: String,
    applicationsUrl: String,
    tokenShape: Pattern,
    gitUsername: String,
    hosts: MutableList<String?>
) {
    GITHUB(
        "GitHub", "https://github.com", "https://api.github.com",
        mutableListOf<String?>("repo", "read:org"),
        "https://github.com/settings/tokens/new?scopes=repo,read:org&description=Moksha",
        "https://github.com/settings/tokens",
        "https://github.com/settings/applications",
        Pattern.compile("^(ghp_[A-Za-z0-9]{20,}|gho_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})$"),
        "x-access-token",
        mutableListOf<String?>("github.com", "api.github.com", "raw.githubusercontent.com")
    ),
    GITLAB(
        "GitLab", "https://gitlab.com", "https://gitlab.com/api/v4",
        mutableListOf<String?>("read_api", "read_user"),
        "https://gitlab.com/-/user_settings/personal_access_tokens?name=Moksha&scopes=read_api,read_user",
        "https://gitlab.com/-/user_settings/personal_access_tokens",
        "https://gitlab.com/-/user_settings/applications",
        Pattern.compile("^glpat-[A-Za-z0-9_.-]{20,}$"),
        "oauth2",
        mutableListOf<String?>("gitlab.com")
    );

    /** "GitHub" or "GitLab". */
    val label: String

    /** The web address, such as https://github.com. */
    val webBase: String

    /** The REST API root, such as https://api.github.com. */
    val apiBase: String

    /** The scopes Moksha asks for: GitHub `repo, read:org`; GitLab `read_api, read_user`. */
    val scopes: MutableList<String?>

    /** The provider's "new token" page with Moksha's scopes and name filled in. */
    val newTokenUrl: String

    /** The page listing the user's personal access tokens, where they revoke one. */
    val tokensUrl: String

    /** The page listing authorized OAuth applications (device sign-in), where they revoke Moksha. */
    val applicationsUrl: String

    /** The username Git requests send with the token over HTTPS: `x-access-token` or `oauth2`. */
    val gitUsername: String
    private val tokenShape: Pattern
    private val hosts: MutableList<String?>

    init {
        this.label = label
        this.webBase = webBase
        this.apiBase = apiBase
        this.scopes = scopes
        this.newTokenUrl = newTokenUrl
        this.tokensUrl = tokensUrl
        this.applicationsUrl = applicationsUrl
        this.tokenShape = tokenShape
        this.gitUsername = gitUsername
        this.hosts = hosts
    }

    /**
     * The text, trimmed, looks like one of this provider's tokens: GitHub `ghp_`,
     * `gho_` or `github_pat_`; GitLab `glpat-`. Used for the clipboard check and
     * the "wrong provider" hint; a token that doesn't match is still tried.
    */
    fun looksLikeToken(text: String?): Boolean {
        return text != null && tokenShape.matcher(text.trim { it <= ' ' }).matches()
    }

    /** True when this provider's credentials may be sent to `host` (exact match, case ignored). */
    fun ownsHost(host: String?): Boolean {
        return host != null && hosts.contains(host.lowercase())
    }

    /**
     * The OAuth application's client ID for device sign-in, or "" when this build has none. Set at
     * build time from the Gradle property or `android/local.properties` key
     * `moksha.githubClientId` / `moksha.gitlabClientId`, or the environment variable
     * `MOKSHA_GITHUB_CLIENT_ID` / `MOKSHA_GITLAB_CLIENT_ID`.
    */
    fun clientId(): String {
        val id = if (this == GITHUB) BuildConfig.GITHUB_CLIENT_ID else BuildConfig.GITLAB_CLIENT_ID
        return id.trim()
    }

    companion object {
        /** The provider whose token the text looks like, or null. */
        fun ofToken(text: String?): GitProvider? {
            for (provider in entries) if (provider.looksLikeToken(text)) return provider
            return null
        }

        /** The provider that owns `host`, or null for every other host. */
        fun forHost(host: String?): GitProvider? {
            for (provider in entries) if (provider.ownsHost(host)) return provider
            return null
        }

        /** The provider a label such as "GitHub" or "GitLab" names (case ignored); GitHub otherwise. */
        fun of(label: String?): GitProvider {
            return if ("GitLab".equals(label, ignoreCase = true)) GITLAB else GITHUB
        }
    }
}
