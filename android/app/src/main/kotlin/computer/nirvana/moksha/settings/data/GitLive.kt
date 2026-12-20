package computer.nirvana.moksha.settings.data

import android.os.Handler
import android.os.Looper
import android.util.Log
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.Credential
import computer.nirvana.moksha.git.GitHttp.GitException
import computer.nirvana.moksha.git.GitProvider
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/**
 * Factory's live data: reads from the signed-in [Accounts], cached in memory for the
 * process. [.get] returns what it has at once (possibly old, or null) on the main thread
 * and, when that is missing or older than its time to live, reads again on a background thread,
 * then tells the listener so the visible screen rebuilds with the answer.
 *
 *
 * A failed read waits [.RETRY_MS] before the next screen build tries again, unless
 * [.retry] asks. A 401 asks [Accounts.retryToken] for a newer token and tries once
 * more; without one the account is marked as needing sign-in. Any account change drops the cache.
 * Everything but the background reads runs on the main thread.
 */
class GitLive private constructor() {
    /** Reads one value with an account's token, on a background thread. */
    fun interface Loader<T> {
        @Throws(IOException::class)
        fun load(git: Credential): T?
    }

    private class Entry {
        var value: Any? = null
        var at: Long = 0
        var errorAt: Long = 0
        var loading: Boolean = false
        var error: IOException? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val pool: ExecutorService =
        Executors.newFixedThreadPool(2, ThreadFactory { runnable: Runnable? ->
            val thread = Thread(runnable, "moksha-git-read")
            thread.setDaemon(true)
            thread
        })
    private val cache: MutableMap<String?, Entry> = HashMap<String?, Entry>()

    /** Bumped when accounts change so reads started before it are dropped. */
    private var generation = 0
    private var problem: Models.LiveProblem? = null
    private var problemAt: Long = 0
    private var changePosted = false
    private var listener: Runnable? = null

    init {
        Accounts.addListener(Runnable { this.forget() })
    }

    /** Called (debounced, on the main thread) when reads finish, fail or accounts change. */
    fun listen(listener: Runnable?) {
        this.listener = listener
    }

    fun stopListening(listener: Runnable?) {
        if (this.listener === listener) this.listener = null
    }

    /** Drops every cached read and pending answer, then tells the listener. */
    private fun forget() {
        generation++
        cache.clear()
        problem = null
        changed()
    }

    // -----------------------------------------------------------------------------------------
    // Reads
    /**
     * The cached value for `key` (null when there is none yet), reading it again in the
     * background when it is older than `ttlMs`. Reads only while the provider
     * [Accounts.has] an account.
    */
    fun <T> get(provider: GitProvider, key: String?, ttlMs: Long, loader: Loader<T?>): T? {
        val full = provider.name + ":" + key
        var entry = cache.get(full)
        if (entry == null) {
            entry = Entry()
            cache.put(full, entry)
        }
        val now = System.currentTimeMillis()
        val fresh = entry.value != null && now - entry.at < ttlMs
        val waiting = entry.error != null && now - entry.errorAt < RETRY_MS
        if (!fresh && !entry.loading && !waiting && Accounts.has(provider)) load<T?>(
            provider,
            entry,
            loader
        )
        return entry.value as T?
    }

    /** A read of `key` failed and there is no older value: the failure, else null. */
    fun failure(provider: GitProvider, key: String?): IOException? {
        val entry = cache.get(provider.name + ":" + key)
        return if (entry == null || entry.value != null || entry.loading) null else entry.error
    }

    /** Some read without an older value is still running. */
    fun loading(): Boolean {
        for (entry in cache.values) if (entry.loading && entry.value == null) return true
        return false
    }

    /**
     * Why live data is missing or old, or null: an account whose token stopped working first,
     * then the newest failed read of the last few minutes.
    */
    fun problem(): Models.LiveProblem? {
        for (account in Accounts.accounts()) {
            if (!account.needsSignIn()) continue
            val token = Models.LiveProblem()
            token.kind = Models.LiveProblem.Kind.TOKEN
            token.provider = account.provider.label
            token.message =
                account.provider.label + " no longer accepts your token. It expired or was revoked."
            return token
        }
        if (problem != null && System.currentTimeMillis() - problemAt > PROBLEM_MS) problem = null
        return problem
    }

    /** Marks every value stale and forgets failures, so the next screen build reads again. */
    fun retry() {
        for (entry in cache.values) {
            entry.error = null
            entry.at = 0
        }
        problem = null
        changed()
    }

    private fun <T> load(provider: GitProvider, entry: Entry, loader: Loader<T?>) {
        entry.loading = true
        val started = generation
        pool.execute(Runnable {
            var value: T? = null
            var error: IOException? = null
            try {
                value = read<T?>(provider, loader)
            } catch (e: IOException) {
                error = e
            } catch (e: RuntimeException) {
                Log.w(TAG, "A " + provider.label + " read failed: " + e.javaClass.getSimpleName())
                error = GitException(GitException.Kind.HTTP, 0, "Moksha couldn't read the answer")
            }
            val loaded = value
            val failed = error
            main.post(Runnable deliver@{
                if (started != generation) return@deliver
                entry.loading = false
                if (failed == null) {
                    entry.value = loaded
                    entry.at = System.currentTimeMillis()
                    entry.error = null
                } else {
                    entry.error = failed
                    entry.errorAt = System.currentTimeMillis()
                    report(provider, failed)
                }
                changed()
            })
        })
    }

    private fun report(provider: GitProvider, error: IOException) {
        val next = Models.LiveProblem()
        next.provider = provider.label
        val git = if (error is GitException) error else null
        val kind = if (git == null) GitException.Kind.OFFLINE else git.kind
        when (kind) {
            GitException.Kind.NOT_FOUND, GitException.Kind.UNAUTHORIZED ->                 // A missing page is the screen's business; a rejected token shows through the account.
                return

            GitException.Kind.OFFLINE -> {
                next.kind = Models.LiveProblem.Kind.OFFLINE
                next.message = "Can't reach " + provider.label + "."
            }

            GitException.Kind.RATE_LIMITED -> {
                next.kind = Models.LiveProblem.Kind.RATE_LIMITED
                next.resetAt = git?.resetAt ?: 0L
                next.message = provider.label + " limit reached."
            }

            else -> {
                next.kind = Models.LiveProblem.Kind.ERROR
                next.message = String.format(
                    Locale.US, "%s answered with an error: %s.", provider.label,
                    Accounts.redact(error.message.orEmpty())
                )
            }
        }
        problem = next
        problemAt = System.currentTimeMillis()
    }

    private fun changed() {
        if (changePosted) return
        changePosted = true
        main.postDelayed(Runnable {
            changePosted = false
            listener?.run()
        }, CHANGE_DELAY_MS)
    }

    companion object {
        private const val TAG = "MokshaGit"

        /** How long a value stays fresh. */
        const val TTL_MS: Long = 60000

        /** How long a failed read waits before the next screen build reads again. */
        private const val RETRY_MS: Long = 30000

        /** How long a problem stays on screen after it happened. */
        private val PROBLEM_MS = (5 * 60000).toLong()
        private const val CHANGE_DELAY_MS: Long = 150

        private var instance: GitLive? = null

        /** The process's one cache. Main thread. */
        fun get(): GitLive {
            return instance ?: GitLive().also { instance = it }
        }

        /** Runs the loader with the provider's token; after a 401 once more with a newer token, if there is one. */
        @Throws(IOException::class)
        private fun <T> read(provider: GitProvider, loader: Loader<T?>): T? {
            val git = Accounts.credential(provider)
            if (git == null) {
                // Signed out meanwhile, or the saved token can't be decrypted any more.
                if (Accounts.has(provider)) Accounts.markNeedsSignIn(provider)
                throw GitException(GitException.Kind.UNAUTHORIZED, 401, "No token")
            }
            try {
                return loader.load(git)
            } catch (e: GitException) {
                if (e.kind != GitException.Kind.UNAUTHORIZED) throw e
                val next = Accounts.retryToken(provider, git.token)
                if (next == null) throw e
                val account = Accounts.account(provider)
                return loader.load(Credential(if (account != null) account else git.account, next))
            }
        }
    }
}
