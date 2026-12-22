package computer.nirvana.moksha

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager.NameNotFoundException
import android.os.Handler
import android.os.Looper
import android.util.Log
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.GitProvider
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.concurrent.Volatile

/**
 * HTTPS GETs for the host's applet flows. The host builds every URL; this class fetches only
 * HTTPS URLs on hosts that both the command and [.FETCH_HOSTS] allow, follows redirects
 * itself under the same rule, and reports one `fetchCompleted` per command on the UI thread.
 *
 *
 * A command with a `credential` gets that provider's token, through [Accounts], on the
 * provider's own hosts only. The token goes with the first request and with redirects that stay
 * on the same host; once a redirect leaves that host, no later request carries it.
 */
class Fetcher internal constructor(context: Context, private val events: Consumer<JSONObject>) {
    /** A finished request, as the fields of `fetchCompleted`. */
    private class Result {
        var status: Int = 0
        var error: String? = null
        var etag: String? = null
        var finalUrl: String? = null
        var body: String? = null
        var path: String? = null
        var sso: String? = null
        var rateRemaining: Int? = null
        var rateReset: Long? = null
    }

    private val directory: File
    private val userAgent: String
    private val debuggable: Boolean
    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private var closed = false

    init {
        directory = File(context.getFilesDir(), FETCH_DIRECTORY)
        debuggable = (context.getApplicationInfo().flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        var version: String
        try {
            version = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionName!!
        } catch (error: NameNotFoundException) {
            version = "unknown"
        }
        userAgent = "Moksha/" + version
    }

    /** The folder for downloads and for files the user picks, which the host reads from. */
    fun directory(): File {
        return directory
    }

    @Throws(JSONException::class)
    fun gitBranch(command: JSONObject) {
        val requestId = command.getString("requestId")
        val repository = command.getString("repository")
        val branch = command.getString("branch")
        val provider = if ("gitlab" == command.optString(
                "provider",
                "github"
            )
        ) GitProvider.GITLAB else GitProvider.GITHUB
        val credential = command.optBoolean("credential", false)
        worker.execute(Runnable {
            val result = Result()
            try {
                result.body = GitRemote.read(provider, repository, credential).branches.get(branch)
                if (result.body == null) {
                    result.status = 404
                    result.error = "Branch " + branch + " was not found in " + repository
                } else {
                    result.status = 200
                }
            } catch (error: GitRemote.NotAuthorized) {
                result.status = 401
                result.error = error.message
            } catch (error: IOException) {
                result.error = Accounts.redact(error.message)
            }
            main.post(Runnable { deliver(requestId, result) })
        })
    }

    /** Runs a host `fetch` command in the background, in order with the earlier ones. */
    @Throws(JSONException::class)
    fun fetch(command: JSONObject) {
        val requestId = command.getString("requestId")
        val url = command.getString("url")
        val maxBytes = command.getLong("maxBytes")
        val etag = if (command.isNull("etag")) null else command.optString("etag")
        val toFile = if (command.isNull("toFile")) null else command.optString("toFile")
        val accept = if (command.isNull("accept")) null else command.optString("accept")
        val credential =
            if (command.isNull("credential")) null else command.optString("credential")
        val provider = if ("github" == credential)
            GitProvider.GITHUB
        else
            if ("gitlab" == credential) GitProvider.GITLAB else null
        val hosts: MutableSet<String?> = HashSet<String?>()
        val allowed = command.getJSONArray("hosts")
        for (i in 0..<allowed.length()) if (FETCH_HOSTS.contains(allowed.getString(i))) hosts.add(
            allowed.getString(i)
        )
        val target = if (toFile == null) null else File(toFile)
        val inside = target == null || directory == target.getParentFile()
        worker.execute(Runnable {
            val result = if (inside)
                run(url, maxBytes, etag, accept, provider, target, hosts)
            else
                refused("Moksha writes downloads only to its own folder")
            if (debuggable) Log.d(
                TAG,
                requestId + " " + result.status + (if (result.error == null) "" else " " + Accounts.redact(
                    result.error
                ))
            )
            main.post(Runnable { deliver(requestId, result) })
        })
    }

    /** Runs `task` on the fetch thread, for file copies that must not block the UI. */
    fun background(task: Runnable?) {
        worker.execute(task)
    }

    fun post(task: Runnable) {
        main.post(Runnable { if (!closed) task.run() })
    }

    private fun deliver(requestId: String?, result: Result) {
        if (closed) return
        try {
            val event: JSONObject =
                Bridge.event("fetchCompleted").put("requestId", requestId)
                    .put("status", result.status)
                    .put("error", nullable(result.error)).put("etag", nullable(result.etag))
                    .put("finalUrl", nullable(result.finalUrl))
                    .put("rateRemaining", nullable(result.rateRemaining))
                    .put("rateReset", nullable(result.rateReset))
                    .put("body", nullable(result.body)).put("path", nullable(result.path))
            if (result.sso != null) event.put("sso", result.sso)
            events.accept(event)
        } catch (error: JSONException) {
            throw IllegalStateException(error)
        }
    }

    private fun run(
        url: String?,
        maxBytes: Long,
        etag: String?,
        accept: String?,
        provider: GitProvider?,
        target: File?,
        hosts: MutableSet<String?>
    ): Result {
        val result = Result()
        var current = url
        var tokenHost: String? = null
        var token: String? = null
        var retried = false
        try {
            if (provider != null) {
                val host = URI(url).getHost()
                if (provider.ownsHost(host)) {
                    token = Accounts.token(provider)
                    if (token != null) tokenHost = host
                }
            }
            var hop = 0
            while (true) {
                val uri = URI(current)
                if (("https" != uri.getScheme()) || uri.getHost() == null || !hosts.contains(uri.getHost())) {
                    return refused("Moksha does not fetch from " + (if (uri.getHost() == null) current else uri.getHost()))
                }
                // The token stays with its first host: a redirect anywhere else drops it for good.
                if (tokenHost != null && !tokenHost.equals(uri.getHost(), ignoreCase = true)) {
                    tokenHost = null
                    token = null
                }
                val authorized = token != null && provider != null && provider.ownsHost(uri.getHost())
                val connection = uri.toURL().openConnection() as HttpURLConnection
                try {
                    connection.setInstanceFollowRedirects(false)
                    connection.setUseCaches(false)
                    connection.setConnectTimeout(CONNECT_TIMEOUT_MS)
                    connection.setReadTimeout(READ_TIMEOUT_MS)
                    connection.setRequestProperty("User-Agent", userAgent)
                    val githubApi = "api.github.com" == uri.getHost()
                    val gitlabApi =
                        "gitlab.com" == uri.getHost() && uri.getPath() != null && uri.getPath()
                            .startsWith("/api/v4/")
                    if (githubApi) {
                        connection.setRequestProperty("Accept", "application/vnd.github+json")
                        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    }
                    if ((githubApi || gitlabApi) && etag != null) connection.setRequestProperty(
                        "If-None-Match",
                        etag
                    )
                    if (accept != null) connection.setRequestProperty("Accept", accept)
                    if (authorized) {
                        val header = Accounts.authHeader(provider, token)
                        connection.setRequestProperty(header[0], header[1])
                    }
                    val status = connection.getResponseCode()
                    if (status == 401 && authorized && !retried) {
                        retried = true
                        val rejected: String? = token
                        token = Accounts.retryToken(provider, rejected)
                        if (token != null) {
                            // Retry the same host without using a redirect hop.
                            continue
                        }
                        tokenHost = null
                    }
                    if (status >= 300 && status < 400 && status != 304) {
                        val location = connection.getHeaderField("Location")
                        if (location == null) return refused("The server sent a redirect without a location")
                        if (hop >= MAX_REDIRECTS) return refused("Too many redirects")
                        current = uri.resolve(location).toString()
                        hop++
                        continue
                    }
                    result.status = status
                    result.finalUrl = current
                    result.etag = connection.getHeaderField("ETag")
                    result.sso = connection.getHeaderField("X-GitHub-SSO")
                    var remaining: Long? = header(connection, "X-RateLimit-Remaining")
                    var reset: Long? = header(connection, "X-RateLimit-Reset")
                    if (remaining == null) {
                        remaining = header(connection, "RateLimit-Remaining")
                        reset = header(connection, "RateLimit-Reset")
                    }
                    result.rateRemaining = if (remaining == null) null else remaining.toInt()
                    result.rateReset = reset
                    if (result.rateRemaining != null && githubApi) {
                        lastRateRemaining = result.rateRemaining
                        lastRateReset = result.rateReset
                    }
                    val length = connection.getContentLengthLong()
                    if (length > maxBytes) return refused("The file is larger than Moksha accepts")
                    val input =
                        if (status >= 400) connection.getErrorStream() else connection.getInputStream()
                    if (input == null || status == 304) return result
                    input.use { body ->
                        if (target != null && status == 200) {
                            write(body, target, maxBytes)
                            result.path = target.getAbsolutePath()
                        } else {
                            val bytes = ByteArrayOutputStream()
                            copy(body, bytes, maxBytes)
                            result.body = String(bytes.toByteArray(), StandardCharsets.UTF_8)
                        }
                    }
                    return result
                } finally {
                    connection.disconnect()
                }
            }
        } catch (error: IOException) {
            val message =
                if (error.message == null) error.javaClass.getSimpleName() else error.message
            return refused(Accounts.redact(message))
        } catch (error: URISyntaxException) {
            val message =
                if (error.message == null) error.javaClass.getSimpleName() else error.message
            return refused(Accounts.redact(message))
        } catch (error: IllegalArgumentException) {
            val message =
                if (error.message == null) error.javaClass.getSimpleName() else error.message
            return refused(Accounts.redact(message))
        }
    }

    fun close() {
        closed = true
        worker.shutdownNow()
    }

    companion object {
        /** The last GitHub rate limit any fetch saw, for Diagnostics: requests left, and the reset in epoch seconds; null before the first. */
        @Volatile
        var lastRateRemaining: Int? = null

        @Volatile
        var lastRateReset: Long? = null

        /** Equal to `FETCH_HOSTS` in `crates/contracts`; the shell never fetches a host the host did not allow. */
        val FETCH_HOSTS: MutableList<String?> = mutableListOf<String?>(
            "api.github.com",
            "github.com",
            "raw.githubusercontent.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "gitlab.com"
        )
        const val FETCH_DIRECTORY: String = "hacklet-fetch"
        private const val MAX_REDIRECTS = 5
        private const val CONNECT_TIMEOUT_MS = 15000
        private const val READ_TIMEOUT_MS = 30000
        private const val TAG = "MokshaFetch"

        /** The `credentials` of `addFromRepository` and `checkUpdates`: which providers Moksha holds a token for. */
        @Throws(JSONException::class)
        @JvmStatic fun credentials(): JSONObject {
            return JSONObject().put("github", Accounts.has(GitProvider.GITHUB)).put(
                "gitlab", Accounts.has(
                    GitProvider.GITLAB
                )
            )
        }

        private fun nullable(value: Any?): Any {
            return if (value == null) JSONObject.NULL else value
        }

        private fun refused(error: String?): Result {
            val result = Result()
            result.error = error
            return result
        }

        private fun header(connection: HttpURLConnection, name: String?): Long? {
            val value = connection.getHeaderField(name)
            if (value == null) return null
            try {
                return value.trim { it <= ' ' }.toLong()
            } catch (error: NumberFormatException) {
                return null
            }
        }

        /** Writes through `<target>.part` and renames, so the host never reads half a file. </target> */
        @Throws(IOException::class)
        private fun write(input: InputStream, target: File, maxBytes: Long) {
            val directory = target.getParentFile()
            if (directory != null && !directory.isDirectory() && !directory.mkdirs()) throw IOException(
                "Cannot create " + directory
            )
            val part = File(directory, target.getName() + ".part")
            try {
                FileOutputStream(part).use { output -> copy(input, output, maxBytes) }
                if (!part.renameTo(target)) throw IOException("Cannot save " + target.getName())
            } finally {
                if (part.exists() && !part.delete()) part.deleteOnExit()
            }
        }

        /** Copies at most `maxBytes`, failing on more. */
        @Throws(IOException::class)
        @JvmStatic fun copy(input: InputStream, output: OutputStream, maxBytes: Long) {
            val buffer = ByteArray(65536)
            var total: Long = 0
            var count: Int
            while ((input.read(buffer).also { count = it }) != -1) {
                total += count.toLong()
                if (total > maxBytes) throw IOException("The file is larger than Moksha accepts")
                output.write(buffer, 0, count)
            }
        }
    }
}
