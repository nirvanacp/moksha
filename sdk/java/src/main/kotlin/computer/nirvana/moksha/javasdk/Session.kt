package computer.nirvana.moksha.javasdk

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import computer.nirvana.moksha.client.*
import computer.nirvana.moksha.contracts.*
import computer.nirvana.moksha.runtime.RuntimeProvider
import computer.nirvana.moksha.runtime.ProviderFailure
import computer.nirvana.moksha.runtime.LocalService
import computer.nirvana.moksha.runtime.Submission
import computer.nirvana.moksha.runtime.SiteOptions
import computer.nirvana.moksha.runtime.PagePlace
import computer.nirvana.moksha.runtime.FileGrant
import computer.nirvana.moksha.runtime.WebsiteSheet
import computer.nirvana.moksha.runtime.LinkPanel
import java.io.Closeable
import java.util.Collections
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer

/** APK assets load on the supplied background executor. No caller should block the UI awaiting a future. */
class Session private constructor(private val client: NativeSession, private val background: Executor) : Closeable {
    class Builder(private val configHash: String, private val moduleHash: String) {
        private var slot = "main"
        private var profile: String? = null
        private val services = mutableMapOf<String, LocalService>()
        private val restore = mutableSetOf<String>()

        /** Use a persistent random handle of 16 bytes encoded as 32 lowercase hex digits per browser profile. */
        fun profile(handle: String): Builder = apply { profile = handle }
        fun slot(name: String): Builder = apply { slot = name }
        fun restore(screen: String): Builder = apply { restore.add(screen) }
        fun service(name: String, handler: LocalService): Builder = apply { services[name] = handler }

        fun open(activity: Activity, background: Executor, terminal: Consumer<ClientFailure>): CompletableFuture<Session> {
            val result = CompletableFuture<Session>()
            val main = Handler(Looper.getMainLooper())
            val bindings = services.toMap()
            val screens = restore.toSet()
            val key = slot
            val browserProfile = profile
            try {
                background.execute {
                    if (result.isDone) return@execute
                    val assets = try {
                        RuntimeProvider.load(activity.assets, configHash, moduleHash, bindings.keys)
                    } catch (error: Exception) {
                        result.completeExceptionally(ClientFailure((error as? ProviderFailure)?.code ?: FailureCode.invalidInput))
                        return@execute
                    }
                    main.post {
                        if (result.isDone) return@post
                        val pending = NativeSession.open(activity, key, assets, bindings, screens, browserProfile) { fault ->
                            main.post { if (!result.isCancelled) terminal.accept(fault) }
                        }
                        result.whenComplete { _, _ -> if (result.isCancelled) pending.cancel(false) }
                        pending.whenComplete { client, error ->
                            if (error != null) result.completeExceptionally(error)
                            else if (!result.complete(Session(client, background))) client.close()
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                result.completeExceptionally(ClientFailure(FailureCode.overload))
            }
            return result
        }
    }

    val files: Files = Files(client)
    val initial: Destination get() = client.initial
    val closed: Boolean get() = client.closed

    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, error: Consumer<String>): Unit =
        client.mount(context, container, foreground, color, error::accept)
    /** The same with choices, such as a desktop layout. */
    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, options: SiteOptions,
              error: Consumer<String>): Unit =
        client.mount(context, container, foreground, color, options, error::accept)
    /**
     * Retires the page of a context declared `lazy`. False while it is in front or in place, or an action runs in it. Any
     * other context fails with `invalidInput`. Prove the account again after the next mount.
     */
    fun unmount(context: String): CompletableFuture<Boolean> = client.unmount(context)
    /** Requests local browser audio muting or restoration. False means unconfirmed. */
    fun setAudioMuted(context: String, muted: Boolean): CompletableFuture<Boolean> = client.setAudioMuted(context, muted)

    /**
     * Draws a mounted page inside the applet's own layout, or covers it again. The applet sizes and
     * clips the container it mounted the page in.
     */
    fun place(context: String, place: PagePlace): CompletableFuture<Boolean> = client.place(context, place)
    /** Calls one of the page module's `controls`, for playback only. It checks no account. */
    fun <A, R> control(context: String, name: String, arguments: A, codec: Codec<A>, decoder: Decoder<R>): CompletableFuture<R> =
        encode { client.control(context, name, arguments, codec, decoder) }
    fun loadPath(context: String, path: String): CompletableFuture<Boolean> = client.loadPath(context, path)
    /**
     * Moves within the document and returns true only after account proof at [path].
     * With [back], [path] must be the previous address. A newer move can end this one.
     * On false use [loadPath] only if this destination is still wanted, then verify again.
     */
    @JvmOverloads fun openPath(context: String, path: String, back: Boolean = false): CompletableFuture<Boolean> =
        client.openPath(context, path, back)
    /** Completes with true once the page has painted and is in front. Call it right after [loadPath]. */
    fun showWebsite(context: String, visible: Boolean): CompletableFuture<Boolean> = client.showWebsite(context, visible)
    /** The same, with the applet's header naming what the person was reading. */
    fun showWebsite(context: String, sheet: WebsiteSheet): CompletableFuture<Boolean> = client.showWebsite(context, sheet)
    /** Opens any web address over the applet, in a browser that shares no session with its site. */
    @JvmOverloads fun openLink(context: String, url: String, sheet: WebsiteSheet? = null): CompletableFuture<Boolean> =
        client.openLink(context, url, sheet)

    /** Keep source controls beside an outside page. Older providers show [sheet] alone. */
    fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel): CompletableFuture<Boolean> =
        client.openLink(context, url, sheet, panel)

    /** Try Reader view first at 16 to 30 pixels. Other values keep the ordinary page. */
    fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int): CompletableFuture<Boolean> =
        client.openLink(context, url, sheet, panel, readerSize)
    fun navigate(destination: Destination, mode: Mode): CompletableFuture<Destination> = client.navigate(destination, mode)
    fun diagnostic(category: String, elapsedMs: Int): CompletableFuture<Void> = client.diagnostic(category, elapsedMs).thenAccept {}
    fun back(): CompletableFuture<Boolean> = client.back()
    fun actionRevision(context: String, command: String, target: String): CompletableFuture<String> =
        client.actionRevision(context, command, target)

    fun verifyAccount(context: String): CompletableFuture<Boolean> = client.verifyAccount(context)
    /** An opaque storage key for the verified account in this profile, empty while unverified. */
    fun accountScope(context: String): CompletableFuture<Optional<String>> =
        map(client.accountScope(context)) { Optional.ofNullable(it) }

    /** Ask the browser to persist the active profile after sign-in. */
    fun flushProfile(): CompletableFuture<Boolean> = client.flushProfile()

    fun <T> perform(identity: Submission, arguments: T, codec: Codec<T>): ActionHandle =
        ActionHandle(client.perform(identity, arguments, codec))
    fun lookup(identity: Submission): CompletableFuture<Optional<Receipt>> = map(client.lookup(identity)) { Optional.ofNullable(it) }
    fun markReviewed(identity: Submission): CompletableFuture<Receipt?> = client.markReviewed(identity)
    fun <T> get(collection: String, key: String, decoder: Decoder<T>): CompletableFuture<Optional<TypedValue<T>>> =
        map(client.get(collection, key, decoder)) { doc ->
            Optional.ofNullable(doc?.let { TypedValue(it.revision, it.value) })
        }
    fun <T> put(collection: String, key: String, value: T, expected: String?, codec: Codec<T>): CompletableFuture<String> =
        encode { client.put(collection, key, value, expected, codec) }
    @JvmOverloads fun <A, R> call(service: String, operation: String, arguments: A, codec: Codec<A>, decoder: Decoder<R>, timeoutMs: Int = 15000): CompletableFuture<R> =
        encode { client.service(service, operation, arguments, codec, decoder, timeoutMs) }

    private fun <T> encode(start: () -> CompletableFuture<T>): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        try {
            background.execute {
                if (result.isDone) return@execute
                val pending = try { start() } catch (_: Exception) {
                    result.completeExceptionally(ClientFailure(FailureCode.invalidInput))
                    return@execute
                }
                result.whenComplete { _, _ -> if (result.isCancelled) pending.cancel(false) }
                pending.whenComplete { value, error ->
                    if (error == null) result.complete(value) else result.completeExceptionally(error)
                }
            }
        } catch (_: RejectedExecutionException) {
            result.completeExceptionally(ClientFailure(FailureCode.overload))
        }
        return result
    }

    /** Supply a UI executor for Views. Only the newest undelivered window is retained. */
    fun <T> observe(source: Feed<T>, start: Int, endExclusive: Int, executor: Executor,
                    observer: Consumer<Rows<T>>, error: Consumer<ClientFailure>): CompletableFuture<Subscription> {
        val subscription = Subscription.create()
        val delivery = Delivery(subscription, executor, observer, error)
        val pending = client.observe(source.query(), Bounds(start, endExclusive), { snapshot ->
            val rows = snapshot.rows.map { Item(it.id, source.decoder.decode(it.json)) }
            delivery.publish(Rows(snapshot.revision, snapshot.start, snapshot.total, snapshot.complete,
                Collections.unmodifiableList(rows), snapshot.cached, snapshot.ageMs.toLong()))
        }, delivery::fail)
        val result = CompletableFuture<Subscription>()
        result.whenComplete { _, failure ->
            if (failure != null) {
                subscription.close()
                pending.cancel(false)
            }
        }
        pending.whenComplete { handle, failure ->
            if (failure != null) result.completeExceptionally(failure)
            else {
                subscription.bind(handle)
                if (!result.complete(subscription)) subscription.close()
            }
        }
        return result
    }

    /** Main-thread session changes. Close the registration to unsubscribe. */
    fun onSignal(listener: Consumer<SessionSignal>): Closeable = client.onSignal(listener::accept)

    override fun close(): Unit = client.close()
}

class Files internal constructor(private val client: NativeSession) {
    fun pick(types: List<String>, multiple: Boolean): CompletableFuture<List<FileGrant>> = client.files.pick(types, multiple)
    fun preview(file: FileGrant, width: Int, height: Int): CompletableFuture<android.graphics.Bitmap> = client.files.preview(file, width, height)
    /**
     * Lends files this app made itself to `attachFiles` in [context]. Each must be a file below the app's
     * `filesDir` or `cacheDir`; another folder answers `permissionDenied`.
     *
     * The page receives the bytes as they are, with any location or other metadata in them, under a neutral
     * name that keeps the extension. A step takes at most 20 files and 256 MiB of offered ones. At most 20
     * are offered at once, and a window holds 40 grants.
     *
     * Leave a file as it is until its grant ends: one that changed is not sent. A grant ends when it is
     * released, after five minutes, or with the account it was made for. That also stops a transfer under
     * way. The file itself is never deleted.
     */
    fun offer(context: String, files: List<java.io.File>): CompletableFuture<List<FileGrant>> = client.files.offer(context, files)
    fun release(file: FileGrant): CompletableFuture<Boolean> = client.files.release(file)
}

class ActionHandle internal constructor(private val action: Action) {
    val identity: Submission get() = action.identity
    val outcome: CompletableFuture<Receipt> = CompletableFuture()
    init {
        action.outcome.whenComplete { receipt, failure ->
            if (receipt != null) outcome.complete(receipt)
            else outcome.completeExceptionally(failure as? ClientFailure ?: ClientFailure(FailureCode.uncertainExecution))
        }
    }
    fun cancel(): CompletableFuture<Boolean> = action.cancel()
}

private fun <T, R> map(input: CompletableFuture<T>, transform: (T) -> R): CompletableFuture<R> {
    val result = CompletableFuture<R>()
    result.whenComplete { _, _ -> if (result.isCancelled) input.cancel(false) }
    input.whenComplete { value, failure ->
        if (failure != null) result.completeExceptionally(failure)
        else result.complete(transform(value))
    }
    return result
}

data class TypedValue<T>(val revision: String, val value: T)
data class Item<T>(val id: String, val value: T)
class Rows<T> internal constructor(val revision: String, val start: Int, val total: Int, val complete: Boolean,
                                   val items: List<Item<T>>, val cached: Boolean, val ageMs: Long)

class Feed<T>(private val context: String, private val name: String, internal val decoder: Decoder<T>) {
    private val args = mutableMapOf<String, Any?>()
    private val fields = mutableSetOf<String>()
    private var cache = "memory"
    fun argument(key: String, value: Any?): Feed<T> = apply { args[key] = value }
    fun field(name: String): Feed<T> = apply { fields.add(name) }
    fun publicCache(): Feed<T> = apply { cache = "public" }
    fun privateCache(): Feed<T> = apply { cache = "private" }
    internal fun query() = Query(context, name, args.toMap(), if (cache == "private") "account" else cache,
        fields.toList(), cache)
}

class Subscription private constructor() : Closeable {
    companion object {
        @JvmSynthetic internal fun create() = Subscription()
    }
    private val stopped = AtomicBoolean()
    @Volatile private var watch: FeedClient.Watch? = null
    val closed: Boolean get() = stopped.get()
    @JvmSynthetic internal fun bind(handle: FeedClient.Watch) {
        watch = handle
        handle.onNormalClose { stopped.set(true) }
        if (closed) handle.close()
    }
    fun refresh(): CompletableFuture<String> = checkNotNull(watch).refresh()
    fun setVisibleRange(start: Int, endExclusive: Int): CompletableFuture<Boolean> =
        map(checkNotNull(watch).setVisibleRange(Bounds(start, endExclusive))) { true }
    override fun close(): Unit {
        if (stopped.compareAndSet(false, true)) watch?.close()
    }
}

private class Delivery<T>(
    private val subscription: Subscription, private val executor: Executor,
    private val observer: Consumer<Rows<T>>, private val error: Consumer<ClientFailure>
) {
    private val pending = AtomicReference<Rows<T>?>()
    private val scheduled = AtomicBoolean()
    private val failed = AtomicBoolean()
    fun publish(rows: Rows<T>) {
        if (subscription.closed || failed.get()) return
        pending.set(rows)
        schedule()
    }
    private fun schedule() {
        if (!scheduled.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    val value = pending.getAndSet(null)
                    if (value != null && !subscription.closed && !failed.get()) observer.accept(value)
                } finally {
                    scheduled.set(false)
                    if (pending.get() != null && !subscription.closed) schedule()
                }
            }
        } catch (_: RejectedExecutionException) {
            pending.set(null)
            subscription.close()
        }
    }
    fun fail(fault: ClientFailure) {
        if (!failed.compareAndSet(false, true)) return
        pending.set(null)
        try {
            executor.execute {
                try { if (!subscription.closed) error.accept(fault) }
                finally { subscription.close() }
            }
        } catch (_: RejectedExecutionException) { subscription.close() }
    }
}
