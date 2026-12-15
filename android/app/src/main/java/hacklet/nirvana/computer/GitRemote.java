package hacklet.nirvana.computer;

import android.content.Context;
import android.util.Log;
import hacklet.nirvana.computer.git.Accounts;
import hacklet.nirvana.computer.git.GitProvider;
import java.io.IOException;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.LsRemoteCommand;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;

/**
 * Read GitHub and GitLab refs without a checkout or a system Git executable. Public repositories
 * need no account; with {@code credential} the signed-in account's token goes, as the password
 * over HTTPS, to the provider's own host only.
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
        } catch (TransportException error) {
            if (!unauthorized(error)) throw failed(error);
            if (token == null) throw new IOException("Sign in to " + provider.label + " to read this repository.");
            String retry = Accounts.retryToken(provider, token);
            if (retry == null) throw new NotAuthorized(provider.label + " no longer gives access. Sign in again.");
            try {
                return list(provider, name, retry);
            } catch (TransportException again) {
                if (unauthorized(again)) {
                    Accounts.markNeedsSignIn(provider);
                    throw new NotAuthorized(provider.label + " no longer gives access. Sign in again.");
                }
                throw failed(again);
            } catch (GitAPIException | RuntimeException | LinkageError again) {
                throw failed(again);
            }
        } catch (GitAPIException | RuntimeException | LinkageError error) {
            throw failed(error);
        }
    }

    private static Refs list(GitProvider provider, String name, String token) throws GitAPIException {
        LsRemoteCommand command = Git.lsRemoteRepository().setRemote(provider.webBase + "/" + name + ".git").setTimeout(20);
        if (token != null) command.setCredentialsProvider(new UsernamePasswordCredentialsProvider(provider.gitUsername, token));
        Collection<Ref> found = command.call();
        Refs refs = new Refs();
        for (Ref ref : found) {
            if (ref.getObjectId() == null) continue;
            String key = ref.getName();
            if (key.equals(Constants.HEAD) && ref.isSymbolic() && ref.getTarget().getName().startsWith(Constants.R_HEADS)) {
                refs.defaultBranch = ref.getTarget().getName().substring(Constants.R_HEADS.length());
            } else if (key.startsWith(Constants.R_HEADS)) {
                refs.branches.put(key.substring(Constants.R_HEADS.length()), ref.getObjectId().name());
            } else if (key.startsWith(Constants.R_TAGS)) {
                refs.tags.put(key.substring(Constants.R_TAGS.length()), ref.getObjectId().name());
            }
        }
        return refs;
    }

    /** JGit reports a refused token as "not authorized" or "Authentication is required". */
    private static boolean unauthorized(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message == null) continue;
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("not authorized") || lower.contains("authentication is required") || lower.contains("401")) return true;
        }
        return false;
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
