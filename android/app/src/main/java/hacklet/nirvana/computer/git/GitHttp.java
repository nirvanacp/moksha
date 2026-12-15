package hacklet.nirvana.computer.git;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.Map;

/**
 * HTTPS requests to GitHub's and GitLab's APIs, on the calling (background) thread. A
 * {@link Credential} is sent only to a host its provider owns ({@link GitProvider#ownsHost}), over
 * HTTPS, and redirects are followed only within those hosts, so a token never reaches another
 * server. Requests to api.github.com carry GitHub's media type and API version headers, and
 * GitHub's rate limit is recorded where Diagnostics reads it ({@code Fetcher.lastRateRemaining}).
 */
public final class GitHttp {
    private GitHttp() {}

    private static final int CONNECT_TIMEOUT_MS = 15000, READ_TIMEOUT_MS = 30000;
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;

    /** A failed request, with what kind of failure it was. Its message is safe to show (no token). */
    public static final class GitException extends IOException {
        public enum Kind { OFFLINE, UNAUTHORIZED, RATE_LIMITED, NOT_FOUND, HTTP }

        public final Kind kind;
        /** The HTTP status, 0 when there was no answer. */
        public final int status;
        /** RATE_LIMITED: when the limit resets, ms since the epoch, 0 when unknown. */
        public long resetAt;

        public GitException(Kind kind, int status, String message) {
            super(message);
            this.kind = kind;
            this.status = status;
        }
    }

    /** An answer with the headers Moksha reads. */
    public static final class Response {
        public int status;
        public String body;
        /** GitHub's {@code X-OAuth-Scopes}: a classic token's scopes; null for fine-grained tokens and GitLab. */
        public String scopes;
        /** GitHub's {@code github-authentication-token-expiration} in ms since the epoch, 0 when absent. */
        public long tokenExpiresAt;
    }

    /** A GET with the credential (null for none). Throws for anything but 2xx. */
    public static String get(String url, Credential credential) throws IOException {
        return fetch(url, credential).body;
    }

    /** A GET with its headers kept. Throws for anything but 2xx. */
    public static Response fetch(String url, Credential credential) throws IOException {
        Response response = request("GET", url, credential, null, null);
        checked(response);
        return response;
    }

    /** A POST of a JSON body (GitHub GraphQL, which only reads here). Throws for anything but 2xx. */
    public static String postJson(String url, Credential credential, String json) throws IOException {
        return checked(request("POST", url, credential, "application/json", json));
    }

    /**
     * A form POST without a credential (OAuth device flow), answered as JSON. Returns any status;
     * OAuth servers put errors in the body ({@code {"error": "authorization_pending"}}).
     */
    public static Response postForm(String url, Map<String, String> form) throws IOException {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> field : form.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(encode(field.getKey())).append('=').append(encode(field.getValue()));
        }
        return request("POST", url, null, "application/x-www-form-urlencoded", body.toString());
    }

    /** URL-encodes a query or path value. */
    public static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String checked(Response response) throws GitException {
        if (response.status >= 200 && response.status < 300) return response.body;
        switch (response.status) {
            case 401: throw new GitException(GitException.Kind.UNAUTHORIZED, 401, "The server didn't accept the token");
            case 404: throw new GitException(GitException.Kind.NOT_FOUND, 404, "Not found, or your account can't see it");
            default: throw new GitException(GitException.Kind.HTTP, response.status, "The server answered HTTP " + response.status);
        }
    }

    private static Response request(String method, String url, Credential credential, String contentType, String body) throws IOException {
        String target = url;
        for (int hop = 0; ; hop++) {
            URL parsed;
            try {
                parsed = new URL(target);
            } catch (IOException e) {
                throw new GitException(GitException.Kind.HTTP, 0, "Bad address");
            }
            if (credential != null && (!"https".equals(parsed.getProtocol()) || !credential.provider.ownsHost(parsed.getHost()))) {
                throw new GitException(GitException.Kind.HTTP, 0, "Moksha sends a " + credential.provider.label
                    + " token only to " + credential.provider.label + ".");
            }
            Response response = once(method, parsed, credential, contentType, body);
            if (response.status < 300 || response.status >= 400 || response.body == null || hop == MAX_REDIRECTS) return response;
            // once() put the Location header in body for redirects.
            target = new URL(parsed, response.body).toString();
        }
    }

    private static Response once(String method, URL url, Credential credential, String contentType, String body) throws IOException {
        HttpURLConnection connection;
        try {
            connection = (HttpURLConnection) url.openConnection();
        } catch (IOException e) {
            throw new GitException(GitException.Kind.OFFLINE, 0, "Can't connect. Check your connection.");
        }
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "Moksha");
            boolean githubApi = "api.github.com".equals(url.getHost());
            connection.setRequestProperty("Accept", githubApi ? "application/vnd.github+json" : "application/json");
            if (githubApi) connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            if (credential != null) {
                String[] header = credential.header();
                connection.setRequestProperty(header[0], header[1]);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType);
                try (OutputStream output = connection.getOutputStream()) { output.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            Response response = new Response();
            response.status = connection.getResponseCode();
            if (response.status >= 300 && response.status < 400) {
                response.body = connection.getHeaderField("Location");
                return response;
            }
            response.scopes = connection.getHeaderField("X-OAuth-Scopes");
            response.tokenExpiresAt = githubTime(connection.getHeaderField("github-authentication-token-expiration"));
            String remaining = connection.getHeaderField("X-RateLimit-Remaining");
            if (remaining == null) remaining = connection.getHeaderField("RateLimit-Remaining");
            String reset = connection.getHeaderField("X-RateLimit-Reset");
            if (reset == null) reset = connection.getHeaderField("RateLimit-Reset");
            if (githubApi && remaining != null) {
                try {
                    hacklet.nirvana.computer.Fetcher.lastRateRemaining = Integer.parseInt(remaining);
                    if (reset != null) hacklet.nirvana.computer.Fetcher.lastRateReset = Long.parseLong(reset);
                } catch (NumberFormatException ignored) { /* Keep the last values. */ }
            }
            InputStream input = response.status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            response.body = input == null ? "" : read(input);
            String retryAfter = connection.getHeaderField("Retry-After");
            if (response.status == 429 || (response.status == 403 && ("0".equals(remaining) || retryAfter != null))) {
                GitException limited = new GitException(GitException.Kind.RATE_LIMITED, response.status, "Rate limit reached");
                try {
                    if (reset != null) limited.resetAt = Long.parseLong(reset) * 1000;
                    else if (retryAfter != null) limited.resetAt = System.currentTimeMillis() + Long.parseLong(retryAfter) * 1000;
                } catch (NumberFormatException ignored) { /* Unknown reset. */ }
                throw limited;
            }
            return response;
        } catch (GitException e) {
            throw e;
        } catch (IOException e) {
            throw new GitException(GitException.Kind.OFFLINE, 0, "Can't connect. Check your connection.");
        } finally {
            connection.disconnect();
        }
    }

    /** "2026-03-01 00:00:00 UTC" in ms since the epoch, 0 when missing or unreadable. */
    private static long githubTime(String text) {
        if (text == null) return 0;
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US);
            return format.parse(text.trim()).getTime();
        } catch (ParseException | RuntimeException e) {
            return 0;
        }
    }

    private static String read(InputStream input) throws IOException {
        try (InputStream stream = input) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int count;
            while ((count = stream.read(buffer)) > 0) {
                total += count;
                if (total > MAX_BYTES) throw new IOException("Response too large");
                bytes.write(buffer, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
