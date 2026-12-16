package computer.nirvana.moksha;

import android.content.Context;
import android.util.Log;
import computer.nirvana.moksha.git.Accounts;
import computer.nirvana.moksha.git.GitProvider;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Read GitHub and GitLab refs without a checkout or a system Git executable: the ref advertisement
 * of Git's smart HTTP protocol, as {@code git ls-remote} reads it. Public repositories need no
 * account; with {@code credential} the signed-in account's token goes, as the password over HTTPS,
 * to the provider's own host only.
 */
public final class GitRemote {
    private GitRemote() {}

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern GITLAB_NAME = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+");

    /** A GitHub owner/name. */
    public static boolean valid(String name) { return valid(GitProvider.GITHUB, name); }

    /** A GitHub owner/name, or a GitLab group/…/project path. */
    public static boolean valid(GitProvider provider, String name) {
        if (name == null) return false;
        Pattern pattern = provider == GitProvider.GITLAB ? GITLAB_NAME : NAME;
        if (!pattern.matcher(name).matches()) return false;
        for (String part : name.split("/")) if (part.equals(".") || part.equals("..")) return false;
        return true;
    }

    /** The provider no longer accepts the token, or the repository needs one Moksha doesn't have. */
    public static final class NotAuthorized extends IOException {
        NotAuthorized(String message) { super(message); }
    }

    public static final class Refs {
        public final Map<String, String> branches = new TreeMap<>();
        public final Map<String, String> tags = new TreeMap<>();
        public String defaultBranch;
    }

    /** The repository's refs; with {@code credential}, read with the provider's token. Background thread only. */
    static Refs read(GitProvider provider, String name, boolean credential) throws IOException {
        if (!valid(provider, name)) throw new IOException("Invalid repository name");
        String token = credential ? Accounts.token(provider) : null;
        try {
            return list(provider, name, token);
        } catch (Unauthorized error) {
            if (token == null) throw new IOException("Sign in to " + provider.label + " to read this repository.");
            String retry = Accounts.retryToken(provider, token);
            if (retry == null) throw new NotAuthorized(provider.label + " no longer gives access. Sign in again.");
            try {
                return list(provider, name, retry);
            } catch (Unauthorized again) {
                Accounts.markNeedsSignIn(provider);
                throw new NotAuthorized(provider.label + " no longer gives access. Sign in again.");
            } catch (IOException | RuntimeException again) {
                throw failed(again);
            }
        } catch (IOException | RuntimeException error) {
            throw failed(error);
        }
    }

    /** The provider answered 401 or 403: the repository needs a token, or refused the one sent. */
    private static final class Unauthorized extends IOException {
        Unauthorized(int status) { super("HTTP " + status); }
    }

    private static final int TIMEOUT_MS = 20_000;
    private static final int MAX_REDIRECTS = 3;
    /** An advertisement larger than this is not read: refs of even very large repositories fit. */
    private static final int MAX_BYTES = 16 << 20;
    private static final String HEADS = "refs/heads/";
    private static final String TAGS = "refs/tags/";

    private static Refs list(GitProvider provider, String name, String token) throws IOException {
        String address = provider.webBase + "/" + name + ".git/info/refs?service=git-upload-pack";
        for (int hop = 0; ; hop++) {
            URL url = new URL(address);
            if (!"https".equals(url.getProtocol()) || !provider.ownsHost(url.getHost())) {
                throw new IOException("Refusing a Git request outside " + provider.label);
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "git/2.0 (Moksha)");
                connection.setRequestProperty("Accept", "application/x-git-upload-pack-advertisement");
                if (token != null) {
                    String pair = provider.gitUsername + ":" + token;
                    connection.setRequestProperty("Authorization",
                            "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8)));
                }
                int status = connection.getResponseCode();
                if (status == 401 || status == 403) throw new Unauthorized(status);
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || hop >= MAX_REDIRECTS) throw new IOException("HTTP " + status);
                    address = new URL(url, location).toString();
                    continue;
                }
                if (status != 200) throw new IOException("HTTP " + status);
                String type = connection.getContentType();
                if (type == null || !type.startsWith("application/x-git-upload-pack-advertisement")) {
                    throw new IOException("Not a Git smart HTTP answer: " + type);
                }
                try (InputStream body = connection.getInputStream()) {
                    return parse(body);
                }
            } finally {
                connection.disconnect();
            }
        }
    }

    /** Parse a protocol v0 ref advertisement: pkt-lines of {@code <id> <ref>}, capabilities after a NUL on the first. */
    static Refs parse(InputStream body) throws IOException {
        DataInputStream in = new DataInputStream(body);
        Refs refs = new Refs();
        String line = packet(in);
        if (line != null && line.startsWith("# service=")) {
            while (packet(in) != null) {} // the rest of the service section, up to its flush
            line = packet(in);
        }
        int read = 0;
        boolean first = true;
        for (; line != null; line = packet(in)) {
            read += line.length();
            if (read > MAX_BYTES) throw new IOException("Ref advertisement too large");
            if (line.endsWith("\n")) line = line.substring(0, line.length() - 1);
            if (first) {
                first = false;
                int nul = line.indexOf('\0');
                if (nul >= 0) {
                    for (String capability : line.substring(nul + 1).split(" ")) {
                        if (capability.startsWith("symref=HEAD:" + HEADS)) {
                            refs.defaultBranch = capability.substring(("symref=HEAD:" + HEADS).length());
                        }
                    }
                    line = line.substring(0, nul);
                }
            }
            int space = line.indexOf(' ');
            if (space != 40 && space != 64) throw new IOException("Malformed ref line");
            String id = line.substring(0, space).toLowerCase(Locale.ROOT);
            String ref = line.substring(space + 1);
            if (ref.endsWith("^{}")) continue; // a peeled tag, or the stand-in line of an empty repository
            if (ref.startsWith(HEADS)) refs.branches.put(ref.substring(HEADS.length()), id);
            else if (ref.startsWith(TAGS)) refs.tags.put(ref.substring(TAGS.length()), id);
        }
        return refs;
    }

    /** One pkt-line's text, or null for a flush packet. */
    private static String packet(DataInputStream in) throws IOException {
        byte[] head = new byte[4];
        in.readFully(head);
        int length;
        try {
            length = Integer.parseInt(new String(head, StandardCharsets.US_ASCII), 16);
        } catch (NumberFormatException error) {
            throw new IOException("Malformed pkt-line");
        }
        if (length == 0) return null;
        if (length < 4 || length > 65520) throw new IOException("Malformed pkt-line");
        byte[] data = new byte[length - 4];
        in.readFully(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    private static IOException failed(Throwable error) {
        Log.w("MokshaGit", "Cannot read remote refs: " + Accounts.redact(String.valueOf(error.getMessage())));
        return new IOException("Could not read Git branches and tags. Check the repository name and connection.");
    }

    /** The repository's refs on {@code provider}, read with the account's token when one is signed in. */
    public static void load(Context context, GitProvider provider, String name, Consumer<Refs> success, Consumer<String> failure) {
        Fetcher fetcher = HackletApp.runtime(context).fetcher;
        fetcher.background(() -> {
            try {
                Refs result = read(provider, name, Accounts.has(provider));
                fetcher.post(() -> success.accept(result));
            } catch (IOException error) {
                fetcher.post(() -> failure.accept(error.getMessage()));
            }
        });
    }
}
