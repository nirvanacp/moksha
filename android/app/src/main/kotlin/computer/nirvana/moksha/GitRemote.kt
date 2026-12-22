package computer.nirvana.moksha

import android.content.Context
import android.util.Log
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.GitProvider
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.TreeMap
import java.util.function.Consumer
import java.util.regex.Pattern

/**
 * Read GitHub and GitLab refs without a checkout or a system Git executable: the ref advertisement
 * of Git's smart HTTP protocol, as `git ls-remote` reads it. Public repositories need no
 * account; with `credential` the signed-in account's token goes, as the password over HTTPS,
 * to the provider's own host only.
 */
object GitRemote {
    private val NAME: Pattern = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    private val GITLAB_NAME: Pattern = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+")

    /** A GitHub owner/name. */
    fun valid(name: String?): Boolean {
        return valid(GitProvider.GITHUB, name)
    }

    /** A GitHub owner/name, or a GitLab group/…/project path. */
    fun valid(provider: GitProvider?, name: String?): Boolean {
        if (name == null) return false
        val pattern = if (provider == GitProvider.GITLAB) GITLAB_NAME else NAME
        if (!pattern.matcher(name).matches()) return false
        for (part in name.split("/".toRegex()).dropLastWhile { it.isEmpty() }
            .toTypedArray()) if (part == "." || part == "..") return false
        return true
    }

    /** The repository's refs; with `credential`, read with the provider's token. Background thread only. */
    @Throws(IOException::class)
    @JvmStatic
    fun read(provider: GitProvider, name: String?, credential: Boolean): Refs {
        if (!valid(provider, name)) throw IOException("Invalid repository name")
        val token = if (credential) Accounts.token(provider) else null
        try {
            return list(provider, name, token)
        } catch (error: Unauthorized) {
            if (token == null) throw IOException("Sign in to " + provider.label + " to read this repository.")
            val retry = Accounts.retryToken(provider, token)
            if (retry == null) throw NotAuthorized(provider.label + " no longer gives access. Sign in again.")
            try {
                return list(provider, name, retry)
            } catch (again: Unauthorized) {
                Accounts.markNeedsSignIn(provider)
                throw NotAuthorized(provider.label + " no longer gives access. Sign in again.")
            } catch (again: IOException) {
                throw failed(again)
            } catch (again: RuntimeException) {
                throw failed(again)
            }
        } catch (error: IOException) {
            throw failed(error)
        } catch (error: RuntimeException) {
            throw failed(error)
        }
    }

    private const val TIMEOUT_MS = 20000
    private const val MAX_REDIRECTS = 3

    /** An advertisement larger than this is not read: refs of even very large repositories fit. */
    private val MAX_BYTES = 16 shl 20
    private const val HEADS = "refs/heads/"
    private const val TAGS = "refs/tags/"

    @Throws(IOException::class)
    private fun list(provider: GitProvider, name: String?, token: String?): Refs {
        var address = provider.webBase + "/" + name + ".git/info/refs?service=git-upload-pack"
        var hop = 0
        while (true) {
            val url = URL(address)
            if ("https" != url.getProtocol() || !provider.ownsHost(url.getHost())) {
                throw IOException("Refusing a Git request outside " + provider.label)
            }
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.setInstanceFollowRedirects(false)
                connection.setConnectTimeout(TIMEOUT_MS)
                connection.setReadTimeout(TIMEOUT_MS)
                connection.setRequestProperty("User-Agent", "git/2.0 (Moksha)")
                connection.setRequestProperty(
                    "Accept",
                    "application/x-git-upload-pack-advertisement"
                )
                if (token != null) {
                    val pair = provider.gitUsername + ":" + token
                    connection.setRequestProperty(
                        "Authorization",
                        "Basic " + Base64.getEncoder()
                            .encodeToString(pair.toByteArray(StandardCharsets.UTF_8))
                    )
                }
                val status = connection.getResponseCode()
                if (status == 401 || status == 403) throw Unauthorized(status)
                if (status >= 300 && status < 400) {
                    val location = connection.getHeaderField("Location")
                    if (location == null || hop >= MAX_REDIRECTS) throw IOException("HTTP " + status)
                    address = URL(url, location).toString()
                    hop++
                    continue
                }
                if (status != 200) throw IOException("HTTP " + status)
                val type = connection.getContentType()
                if (type == null || !type.startsWith("application/x-git-upload-pack-advertisement")) {
                    throw IOException("Not a Git smart HTTP answer: " + type)
                }
                connection.getInputStream().use { body ->
                    return parse(body)
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Parse a protocol v0 ref advertisement: pkt-lines of `<id> <ref>`, capabilities after a NUL on the first. */
    @Throws(IOException::class)
    @JvmStatic
    fun parse(body: InputStream): Refs {
        val `in` = DataInputStream(body)
        val refs = Refs()
        var line = packet(`in`)
        if (line != null && line.startsWith("# service=")) {
            while (packet(`in`) != null) {
            } // the rest of the service section, up to its flush

            line = packet(`in`)
        }
        var read = 0
        var first = true
        while (line != null) {
            read += line.length
            if (read > MAX_BYTES) throw IOException("Ref advertisement too large")
            if (line.endsWith("\n")) line = line.substring(0, line.length - 1)
            if (first) {
                first = false
                val nul = line.indexOf('\u0000')
                if (nul >= 0) {
                    for (capability in line.substring(nul + 1).split(" ".toRegex())
                        .dropLastWhile { it.isEmpty() }.toTypedArray()) {
                        if (capability.startsWith("symref=HEAD:" + HEADS)) {
                            refs.defaultBranch =
                                capability.substring(("symref=HEAD:" + HEADS).length)
                        }
                    }
                    line = line.substring(0, nul)
                }
            }
            val space = line.indexOf(' ')
            if (space != 40 && space != 64) throw IOException("Malformed ref line")
            val id = line.substring(0, space).lowercase()
            val ref = line.substring(space + 1)
            if (ref.endsWith("^{}")) {
                line = packet(`in`)
                continue  // a peeled tag, or the stand-in line of an empty repository
            }
            if (ref.startsWith(HEADS)) refs.branches.put(ref.substring(HEADS.length), id)
            else if (ref.startsWith(TAGS)) refs.tags.put(ref.substring(TAGS.length), id)
            line = packet(`in`)
        }
        return refs
    }

    /** One pkt-line's text, or null for a flush packet. */
    @Throws(IOException::class)
    private fun packet(`in`: DataInputStream): String? {
        val head = ByteArray(4)
        `in`.readFully(head)
        val length: Int
        try {
            length = String(head, StandardCharsets.US_ASCII).toInt(16)
        } catch (error: NumberFormatException) {
            throw IOException("Malformed pkt-line")
        }
        if (length == 0) return null
        if (length < 4 || length > 65520) throw IOException("Malformed pkt-line")
        val data = ByteArray(length - 4)
        `in`.readFully(data)
        return String(data, StandardCharsets.UTF_8)
    }

    private fun failed(error: Throwable): IOException {
        Log.w("MokshaGit", "Cannot read remote refs: " + Accounts.redact(error.message.toString()))
        return IOException("Could not read Git branches and tags. Check the repository name and connection.")
    }

    /** The repository's refs on `provider`, read with the account's token when one is signed in. */
    fun load(
        context: Context,
        provider: GitProvider,
        name: String?,
        success: Consumer<Refs?>,
        failure: Consumer<String?>
    ) {
        val fetcher = MokshaApp.Companion.runtime(context).fetcher
        fetcher.background(Runnable {
            try {
                val result = read(provider, name, Accounts.has(provider))
                fetcher.post(Runnable { success.accept(result) })
            } catch (error: IOException) {
                fetcher.post(Runnable { failure.accept(error.message) })
            }
        })
    }

    /** The provider no longer accepts the token, or the repository needs one Moksha doesn't have. */
    class NotAuthorized internal constructor(message: String?) : IOException(message)

    class Refs {
        @JvmField val branches: MutableMap<String?, String?> = TreeMap<String?, String?>()
        @JvmField val tags: MutableMap<String?, String?> = TreeMap<String?, String?>()
        @JvmField var defaultBranch: String? = null
    }

    /** The provider answered 401 or 403: the repository needs a token, or refused the one sent. */
    private class Unauthorized(status: Int) : IOException("HTTP " + status)
}
