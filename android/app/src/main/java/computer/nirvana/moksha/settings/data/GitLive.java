package computer.nirvana.moksha.settings.data;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import computer.nirvana.moksha.git.Account;
import computer.nirvana.moksha.git.Accounts;
import computer.nirvana.moksha.git.Credential;
import computer.nirvana.moksha.git.GitHttp;
import computer.nirvana.moksha.git.GitProvider;
import computer.nirvana.moksha.settings.data.Models.LiveProblem;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Factory's live data: reads from the signed-in {@link Accounts}, cached in memory for the
 * process. {@link #get} returns what it has at once (possibly old, or null) on the main thread
 * and, when that is missing or older than its time to live, reads again on a background thread,
 * then tells the listener so the visible screen rebuilds with the answer.
 *
 * <p>A failed read waits {@link #RETRY_MS} before the next screen build tries again, unless
 * {@link #retry()} asks. A 401 asks {@link Accounts#retryToken} for a newer token and tries once
 * more; without one the account is marked as needing sign-in. Any account change drops the cache.
 * Everything but the background reads runs on the main thread.
 */
public final class GitLive {
    private static final String TAG = "MokshaGit";
    /** How long a value stays fresh. */
    static final long TTL_MS = 60_000;
    /** How long a failed read waits before the next screen build reads again. */
    private static final long RETRY_MS = 30_000;
    /** How long a problem stays on screen after it happened. */
    private static final long PROBLEM_MS = 5 * 60_000;
    private static final long CHANGE_DELAY_MS = 150;

    /** Reads one value with an account's token, on a background thread. */
    interface Loader<T> {
        T load(Credential git) throws IOException;
    }

    private static final class Entry {
        Object value;
        long at, errorAt;
        boolean loading;
        IOException error;
    }

    private static GitLive instance;

    /** The process's one cache. Main thread. */
    public static GitLive get() {
        if (instance == null) instance = new GitLive();
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "moksha-git-read");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, Entry> cache = new HashMap<>();
    /** Bumped when accounts change so reads started before it are dropped. */
    private int generation;
    private LiveProblem problem;
    private long problemAt;
    private boolean changePosted;
    private Runnable listener;

    private GitLive() {
        Accounts.addListener(this::forget);
    }

    /** Called (debounced, on the main thread) when reads finish, fail or accounts change. */
    public void listen(Runnable listener) { this.listener = listener; }

    public void stopListening(Runnable listener) {
        if (this.listener == listener) this.listener = null;
    }

    /** Drops every cached read and pending answer, then tells the listener. */
    private void forget() {
        generation++;
        cache.clear();
        problem = null;
        changed();
    }

    // -----------------------------------------------------------------------------------------
    // Reads

    /**
     * The cached value for {@code key} (null when there is none yet), reading it again in the
     * background when it is older than {@code ttlMs}. Reads only while the provider
     * {@link Accounts#has} an account.
     */
    @SuppressWarnings("unchecked")
    <T> T get(GitProvider provider, String key, long ttlMs, Loader<T> loader) {
        String full = provider.name() + ":" + key;
        Entry entry = cache.get(full);
        if (entry == null) {
            entry = new Entry();
            cache.put(full, entry);
        }
        long now = System.currentTimeMillis();
        boolean fresh = entry.value != null && now - entry.at < ttlMs;
        boolean waiting = entry.error != null && now - entry.errorAt < RETRY_MS;
        if (!fresh && !entry.loading && !waiting && Accounts.has(provider)) load(provider, entry, loader);
        return (T) entry.value;
    }

    /** A read of {@code key} failed and there is no older value: the failure, else null. */
    IOException failure(GitProvider provider, String key) {
        Entry entry = cache.get(provider.name() + ":" + key);
        return entry == null || entry.value != null || entry.loading ? null : entry.error;
    }

    /** Some read without an older value is still running. */
    public boolean loading() {
        for (Entry entry : cache.values()) if (entry.loading && entry.value == null) return true;
        return false;
    }

    /**
     * Why live data is missing or old, or null: an account whose token stopped working first,
     * then the newest failed read of the last few minutes.
     */
    public LiveProblem problem() {
        for (Account account : Accounts.accounts()) {
            if (!account.needsSignIn()) continue;
            LiveProblem token = new LiveProblem();
            token.kind = LiveProblem.Kind.TOKEN;
            token.provider = account.provider.label;
            token.message = account.provider.label + " no longer accepts your token. It expired or was revoked.";
            return token;
        }
        if (problem != null && System.currentTimeMillis() - problemAt > PROBLEM_MS) problem = null;
        return problem;
    }

    /** Marks every value stale and forgets failures, so the next screen build reads again. */
    public void retry() {
        for (Entry entry : cache.values()) {
            entry.error = null;
            entry.at = 0;
        }
        problem = null;
        changed();
    }

    private <T> void load(GitProvider provider, Entry entry, Loader<T> loader) {
        entry.loading = true;
        int started = generation;
        pool.execute(() -> {
            T value = null;
            IOException error = null;
            try {
                value = read(provider, loader);
            } catch (IOException e) {
                error = e;
            } catch (RuntimeException e) {
                Log.w(TAG, "A " + provider.label + " read failed: " + e.getClass().getSimpleName());
                error = new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, 0, "Moksha couldn't read the answer");
            }
            T loaded = value;
            IOException failed = error;
            main.post(() -> {
                if (started != generation) return;
                entry.loading = false;
                if (failed == null) {
                    entry.value = loaded;
                    entry.at = System.currentTimeMillis();
                    entry.error = null;
                } else {
                    entry.error = failed;
                    entry.errorAt = System.currentTimeMillis();
                    report(provider, failed);
                }
                changed();
            });
        });
    }

    /** Runs the loader with the provider's token; after a 401 once more with a newer token, if there is one. */
    private static <T> T read(GitProvider provider, Loader<T> loader) throws IOException {
        Credential git = Accounts.credential(provider);
        if (git == null) {
            // Signed out meanwhile, or the saved token can't be decrypted any more.
            if (Accounts.has(provider)) Accounts.markNeedsSignIn(provider);
            throw new GitHttp.GitException(GitHttp.GitException.Kind.UNAUTHORIZED, 401, "No token");
        }
        try {
            return loader.load(git);
        } catch (GitHttp.GitException e) {
            if (e.kind != GitHttp.GitException.Kind.UNAUTHORIZED) throw e;
            String next = Accounts.retryToken(provider, git.token);
            if (next == null) throw e;
            Account account = Accounts.account(provider);
            return loader.load(new Credential(account != null ? account : git.account, next));
        }
    }

    private void report(GitProvider provider, IOException error) {
        LiveProblem next = new LiveProblem();
        next.provider = provider.label;
        GitHttp.GitException git = error instanceof GitHttp.GitException ? (GitHttp.GitException) error : null;
        GitHttp.GitException.Kind kind = git == null ? GitHttp.GitException.Kind.OFFLINE : git.kind;
        switch (kind) {
            case NOT_FOUND:
            case UNAUTHORIZED:
                // A missing page is the screen's business; a rejected token shows through the account.
                return;
            case OFFLINE:
                next.kind = LiveProblem.Kind.OFFLINE;
                next.message = "Can't reach " + provider.label + ".";
                break;
            case RATE_LIMITED:
                next.kind = LiveProblem.Kind.RATE_LIMITED;
                next.resetAt = git.resetAt;
                next.message = provider.label + " limit reached.";
                break;
            default:
                next.kind = LiveProblem.Kind.ERROR;
                next.message = String.format(Locale.US, "%s answered with an error: %s.", provider.label,
                    Accounts.redact(String.valueOf(error.getMessage())));
        }
        problem = next;
        problemAt = System.currentTimeMillis();
    }

    private void changed() {
        if (changePosted) return;
        changePosted = true;
        main.postDelayed(() -> {
            changePosted = false;
            if (listener != null) listener.run();
        }, CHANGE_DELAY_MS);
    }
}
