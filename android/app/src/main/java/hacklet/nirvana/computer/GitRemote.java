package hacklet.nirvana.computer;

import android.content.Context;
import android.util.Log;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Ref;

/** Read public GitHub refs without a checkout, a system Git executable or an account. */
public final class GitRemote {
    private GitRemote() {}

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");

    public static boolean valid(String name) {
        if (!NAME.matcher(name).matches()) return false;
        for (String part : name.split("/")) if (part.equals(".") || part.equals("..")) return false;
        return true;
    }

    public static final class Refs {
        public final Map<String, String> branches = new TreeMap<>();
        public final Map<String, String> tags = new TreeMap<>();
        public String defaultBranch;
    }

    static Refs read(String name) throws IOException {
        if (!valid(name)) throw new IOException("Invalid repository name");
        Refs refs = new Refs();
        try {
            for (Ref ref : Git.lsRemoteRepository().setRemote("https://github.com/" + name + ".git")
                    .setTimeout(20).call()) {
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
        } catch (GitAPIException | RuntimeException | LinkageError error) {
            Log.w("MokshaGit", "Cannot read remote refs", error);
            throw new IOException("Could not read Git branches and tags. Check the repository name and connection.", error);
        }
        return refs;
    }

    public static void load(Context context, String name, Consumer<Refs> success, Consumer<String> failure) {
        Fetcher fetcher = HackletApp.runtime(context).fetcher;
        fetcher.background(() -> {
            try {
                Refs result = read(name);
                fetcher.post(() -> success.accept(result));
            } catch (IOException error) {
                fetcher.post(() -> failure.accept(error.getMessage()));
            }
        });
    }
}
