package computer.nirvana.moksha.git

import computer.nirvana.moksha.Fetcher
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.UnsupportedEncodingException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * HTTPS requests to GitHub's and GitLab's APIs, on the calling (background) thread. A
 * [Credential] is sent only to a host its provider owns ([GitProvider.ownsHost]), over
 * HTTPS, and redirects are followed only within those hosts, so a token never reaches another
 * server. Requests to api.github.com carry GitHub's media type and API version headers, and
 * GitHub's rate limit is recorded where Diagnostics reads it (`Fetcher.lastRateRemaining`).
 */
object GitHttp {
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 30000
    private val MAX_BYTES = 4L * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    /** A GET with the credential (null for none). Throws for anything but 2xx. */
    @Throws(IOException::class)
    fun get(url: String?, credential: Credential?): String {
        return fetch(url, credential).body.orEmpty()
    }

    /** A GET with its headers kept. Throws for anything but 2xx. */
    @Throws(IOException::class)
    fun fetch(url: String?, credential: Credential?): Response {
        val response = request("GET", url, credential, null, null)
        checked(response)
        return response
    }

    /** A POST of a JSON body (GitHub GraphQL, which only reads here). Throws for anything but 2xx. */
    @Throws(IOException::class)
    fun postJson(url: String?, credential: Credential?, json: String?): String {
        return checked(request("POST", url, credential, "application/json", json))
    }

    /**
     * A form POST without a credential (OAuth device flow), answered as JSON. Returns any status;
     * OAuth servers put errors in the body (`{"error": "authorization_pending"}`).
    */
    @Throws(IOException::class)
    fun postForm(url: String?, form: MutableMap<String?, String?>): Response {
        val body = StringBuilder()
        for (field in form.entries) {
            if (body.length > 0) body.append('&')
            body.append(encode(field.key)).append('=').append(encode(field.value))
        }
        return request("POST", url, null, "application/x-www-form-urlencoded", body.toString())
    }

    /** URL-encodes a query or path value. */
    fun encode(value: String?): String? {
        try {
            return URLEncoder.encode(value, "UTF-8")
        } catch (e: UnsupportedEncodingException) {
            throw IllegalStateException(e)
        }
    }

    @Throws(GitException::class)
    private fun checked(response: Response): String {
        if (response.status >= 200 && response.status < 300) return response.body.orEmpty()
        when (response.status) {
            401 -> throw GitException(
                GitException.Kind.UNAUTHORIZED,
                401,
                "The server didn't accept the token"
            )

            404 -> throw GitException(
                GitException.Kind.NOT_FOUND,
                404,
                "Not found, or your account can't see it"
            )

            else -> throw GitException(
                GitException.Kind.HTTP,
                response.status,
                "The server answered HTTP " + response.status
            )
        }
    }

    @Throws(IOException::class)
    private fun request(
        method: String?,
        url: String?,
        credential: Credential?,
        contentType: String?,
        body: String?
    ): Response {
        var target = url
        var hop = 0
        while (true) {
            val parsed: URL?
            try {
                parsed = URL(target)
            } catch (e: IOException) {
                throw GitException(GitException.Kind.HTTP, 0, "Bad address")
            }
            if (credential != null && ("https" != parsed.getProtocol() || !credential.provider.ownsHost(
                    parsed.getHost()
                ))
            ) {
                throw GitException(
                    GitException.Kind.HTTP, 0, ("Moksha sends a " + credential.provider.label
                            + " token only to " + credential.provider.label + ".")
                )
            }
            val response = once(method, parsed, credential, contentType, body)
            if (response.status < 300 || response.status >= 400 || response.body == null || hop == MAX_REDIRECTS) return response
            // once() put the Location header in body for redirects.
            target = URL(parsed, response.body).toString()
            hop++
        }
    }

    @Throws(IOException::class)
    private fun once(
        method: String?,
        url: URL,
        credential: Credential?,
        contentType: String?,
        body: String?
    ): Response {
        val connection: HttpURLConnection
        try {
            connection = url.openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw GitException(
                GitException.Kind.OFFLINE,
                0,
                "Can't connect. Check your connection."
            )
        }
        try {
            connection.setInstanceFollowRedirects(false)
            connection.setRequestMethod(method)
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS)
            connection.setReadTimeout(READ_TIMEOUT_MS)
            connection.setUseCaches(false)
            connection.setRequestProperty("User-Agent", "Moksha")
            val githubApi = "api.github.com" == url.getHost()
            connection.setRequestProperty(
                "Accept",
                if (githubApi) "application/vnd.github+json" else "application/json"
            )
            if (githubApi) connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (credential != null) {
                val header = credential.header()
                connection.setRequestProperty(header[0], header[1])
            }
            if (body != null) {
                connection.setDoOutput(true)
                connection.setRequestProperty("Content-Type", contentType)
                connection.getOutputStream()
                    .use { output -> output.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val response = Response()
            response.status = connection.getResponseCode()
            if (response.status >= 300 && response.status < 400) {
                response.body = connection.getHeaderField("Location")
                return response
            }
            response.scopes = connection.getHeaderField("X-OAuth-Scopes")
            response.tokenExpiresAt =
                githubTime(connection.getHeaderField("github-authentication-token-expiration"))
            var remaining = connection.getHeaderField("X-RateLimit-Remaining")
            if (remaining == null) remaining = connection.getHeaderField("RateLimit-Remaining")
            var reset = connection.getHeaderField("X-RateLimit-Reset")
            if (reset == null) reset = connection.getHeaderField("RateLimit-Reset")
            if (githubApi && remaining != null) {
                try {
                    Fetcher.lastRateRemaining = remaining.toInt()
                    if (reset != null) Fetcher.lastRateReset = reset.toLong()
                } catch (ignored: NumberFormatException) { /* Keep the last values. */
                }
            }
            val input =
                if (response.status >= 400) connection.getErrorStream() else connection.getInputStream()
            response.body = if (input == null) "" else read(input)
            val retryAfter = connection.getHeaderField("Retry-After")
            if (response.status == 429 || (response.status == 403 && ("0" == remaining || retryAfter != null))) {
                val limited = GitException(
                    GitException.Kind.RATE_LIMITED,
                    response.status,
                    "Rate limit reached"
                )
                try {
                    if (reset != null) limited.resetAt = reset.toLong() * 1000
                    else if (retryAfter != null) limited.resetAt =
                        System.currentTimeMillis() + retryAfter.toLong() * 1000
                } catch (ignored: NumberFormatException) { /* Unknown reset. */
                }
                throw limited
            }
            return response
        } catch (e: GitException) {
            throw e
        } catch (e: IOException) {
            throw GitException(
                GitException.Kind.OFFLINE,
                0,
                "Can't connect. Check your connection."
            )
        } finally {
            connection.disconnect()
        }
    }

    /** "2026-03-01 00:00:00 UTC" in ms since the epoch, 0 when missing or unreadable. */
    private fun githubTime(text: String?): Long {
        if (text == null) return 0
        try {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
            return format.parse(text.trim())?.time ?: 0L
        } catch (e: ParseException) {
            return 0
        } catch (e: RuntimeException) {
            return 0
        }
    }

    @Throws(IOException::class)
    private fun read(input: InputStream): String {
        input.use { stream ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total: Long = 0
            var count: Int
            while ((stream.read(buffer).also { count = it }) > 0) {
                total += count.toLong()
                if (total > MAX_BYTES) throw IOException("Response too large")
                bytes.write(buffer, 0, count)
            }
            return String(bytes.toByteArray(), StandardCharsets.UTF_8)
        }
    }

    /** A failed request, with what kind of failure it was. Its message is safe to show (no token). */
    class GitException(
        val kind: Kind?,
        /** The HTTP status, 0 when there was no answer. */
        val status: Int, message: String?
    ) : IOException(message) {
        enum class Kind {
            OFFLINE, UNAUTHORIZED, RATE_LIMITED, NOT_FOUND, HTTP
        }

        /** RATE_LIMITED: when the limit resets, ms since the epoch, 0 when unknown. */
        var resetAt: Long = 0
    }

    /** An answer with the headers Moksha reads. */
    class Response {
        var status: Int = 0
        var body: String? = null

        /** GitHub's `X-OAuth-Scopes`: a classic token's scopes; null for fine-grained tokens and GitLab. */
        var scopes: String? = null

        /** GitHub's `github-authentication-token-expiration` in ms since the epoch, 0 when absent. */
        var tokenExpiresAt: Long = 0
    }
}
