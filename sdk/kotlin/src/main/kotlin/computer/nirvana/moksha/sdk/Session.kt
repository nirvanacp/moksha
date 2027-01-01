package computer.nirvana.moksha.sdk

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import computer.nirvana.moksha.client.*
import computer.nirvana.moksha.contracts.*
import computer.nirvana.moksha.runtime.RuntimeProvider
import computer.nirvana.moksha.runtime.ProviderFailure
import computer.nirvana.moksha.runtime.LocalService
import computer.nirvana.moksha.runtime.Submission
import computer.nirvana.moksha.runtime.FileGrant
import computer.nirvana.moksha.runtime.WebsiteSheet
import computer.nirvana.moksha.runtime.LinkPanel
import computer.nirvana.moksha.runtime.PagePlace
import computer.nirvana.moksha.runtime.SiteOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.Closeable
import java.util.Collections
import java.util.concurrent.CompletableFuture
import org.json.JSONObject
import kotlin.coroutines.resumeWithException

private suspend fun <T> CompletableFuture<T>.awaitResult(release: (T) -> Unit = {}): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel(false) }
        whenComplete { value, fault ->
            if (fault != null) continuation.resumeWithException(fault)
            else continuation.resume(value) { _, resource, _ -> release(resource) }
        }
    }

data class Item<T>(val id: String, val value: T)
sealed interface FeedState<out T> {
    data object Loading : FeedState<Nothing>
    data object Closed : FeedState<Nothing>
    data class Failed(val failure: ClientFailure) : FeedState<Nothing>
    data class Rows<T>(val revision: String, val start: Int, val total: Int, val complete: Boolean,
                       val items: List<Item<T>>, val cached: Boolean = false, val ageMs: Long = 0) : FeedState<T>
}

class Subscription<T> internal constructor(private val handle: FeedClient.Watch,
                                           private val current: MutableStateFlow<FeedState<T>>) : Closeable {
    val states: StateFlow<FeedState<T>> = current.asStateFlow()
    init { handle.onNormalClose { current.value = FeedState.Closed } }
    suspend fun refresh(): String = handle.refresh().awaitResult()
    suspend fun setVisibleRange(start: Int, endExclusive: Int): Unit {
        handle.setVisibleRange(Bounds(start, endExclusive)).awaitResult()
    }
    override fun close(): Unit {
        handle.close()
        current.value = FeedState.Closed
    }
}

/** One Activity slot. Observe from a lifecycle-bound coroutine and close the subscription on disposal. */
class Session private constructor(private val client: NativeSession, val failure: StateFlow<ClientFailure?>) : Closeable {
    companion object {
        /**
         * Erases a browser profile that [open] used: its sign-in, its site data and the rows kept for it.
         * Returns false while a page still uses it. Call it at process start, before opening a session.
         */
        suspend fun removeProfile(context: Context, configurationHash: String, moduleHash: String,
                                  profile: String): Boolean = withContext(Dispatchers.IO) {
            try {
                // Nothing here calls a service, so it does not matter which ones the applet supplies itself.
                val declared = context.assets.open("moksha.json").use { JSONObject(it.readBytes().decodeToString()) }
                    .getJSONArray("services")
                val services = (0 until declared.length()).map(declared::getString).toSet()
                RuntimeProvider.load(context.assets, configurationHash, moduleHash, services)
                    .removeProfile(context.applicationContext, profile)
            } catch (error: ProviderFailure) { throw ClientFailure(error.code) }
        }

        suspend fun open(activity: Activity, configurationHash: String, moduleHash: String,
                         slot: String = "main", services: Map<String, LocalService> = emptyMap(),
                         restore: Set<String> = emptySet()): Session =
            open(activity, configurationHash, moduleHash, slot, services, restore, profile = null)

        /**
         * [profile] names a separate browser profile, so each person who signs in keeps their own
         * session. Make it from 16 random bytes, written as 32 lowercase hexadecimal digits, and store
         * it. Never derive it from an account. Without it the applet uses its one ordinary profile.
         */
        suspend fun open(activity: Activity, configurationHash: String, moduleHash: String,
                         slot: String = "main", services: Map<String, LocalService> = emptyMap(),
                         restore: Set<String> = emptySet(),
                         profile: String?): Session {
            val assets = withContext(Dispatchers.IO) {
                try { RuntimeProvider.load(activity.assets, configurationHash, moduleHash, services.keys) }
                catch (error: CancellationException) { throw error }
                catch (error: ProviderFailure) { throw ClientFailure(error.code) }
                catch (_: Exception) { throw ClientFailure(FailureCode.invalidInput) }
            }
            val failure = MutableStateFlow<ClientFailure?>(null)
            var acquired: NativeSession? = null
            try {
                return withContext(Dispatchers.Main.immediate) {
                    val pending = NativeSession.open(activity, slot, assets, services, restore, profile) { failure.value = it }
                    val opened = pending.awaitResult { it.close() }
                    acquired = opened
                    Session(opened, failure.asStateFlow())
                }
            } catch (cancelled: CancellationException) {
                acquired?.close()
                throw cancelled
            }
        }
    }

    suspend fun pickFiles(types: List<String>, multiple: Boolean = false): List<FileGrant> =
        client.files.pick(types, multiple).awaitResult { grants -> grants.forEach { client.files.release(it) } }
    suspend fun preview(file: FileGrant, width: Int, height: Int): android.graphics.Bitmap =
        client.files.preview(file, width, height).awaitResult()
    /**
     * Lends files this app made itself, such as an edited video, to `attachFiles` in [context]. Each must
     * be a file below the app's `filesDir` or `cacheDir`; another folder answers `permissionDenied`.
     *
     * The page receives the bytes as they are, with any location or other metadata in them, under a
     * neutral name that keeps the extension. A step takes at most 20 files and 256 MiB of offered ones.
     * At most 20 are offered at once, and a window holds 40 grants.
     *
     * Leave a file as it is until its grant ends: one that changed is not sent. A grant ends when it is
     * [release]d, after five minutes, or with the account it was made for. That also stops a transfer
     * under way. The file itself is never deleted.
     */
    suspend fun offerFiles(context: String, files: List<java.io.File>): List<FileGrant> =
        client.files.offer(context, files).awaitResult { grants -> grants.forEach { client.files.release(it) } }
    suspend fun release(file: FileGrant): Boolean = client.files.release(file).awaitResult()

    val initial: Destination get() = client.initial
    val closed: Boolean get() = client.closed

    suspend fun mount(context: String, container: FrameLayout, foreground: View, color: Int,
                      error: (String) -> Unit): Unit = mount(context, container, foreground, color, SiteOptions(), error)
    suspend fun mount(context: String, container: FrameLayout, foreground: View, color: Int, options: SiteOptions,
                      error: (String) -> Unit): Unit = withContext(Dispatchers.Main.immediate) {
        client.mount(context, container, foreground, color, options, error)
    }
    internal fun mountPreview(context: String, host: FrameLayout, failure: (String) -> Unit) =
        client.mountPreview(context, host, failure)

    /** Requests local browser audio muting or restoration. False means unconfirmed. */
    suspend fun setAudioMuted(context: String, muted: Boolean): Boolean = client.setAudioMuted(context, muted).awaitResult()

    /**
     * Draws a mounted page inside the applet's own layout, or covers it again. The applet sizes and
     * clips the container it mounted the page in.
     */
    suspend fun place(context: String, place: PagePlace): Boolean = client.place(context, place).awaitResult()
    /** Calls one of the page module's `controls`, for playback only. It checks no account. */
    suspend fun <A, R> control(context: String, name: String, arguments: A, codec: Codec<A>, decoder: Decoder<R>): R =
        client.control(context, name, arguments, codec, decoder).awaitResult()

    /**
     * Retires the page of a context declared `lazy` and frees its memory. Mount it again when it is next
     * needed, and prove its account again before reading from it. False while its page is in front or
     * in place, or an action runs in it. Any other context fails with `invalidInput`: its page stays for the session.
     */
    suspend fun unmount(context: String): Boolean = client.unmount(context).awaitResult()

    suspend fun <T> observe(query: Query, range: Bounds, decode: Decoder<T>): Subscription<T> =
        observeValues(query, range) { decode.decode(it.json()) }

    /** Delivers fresh objects without a JSON round trip. A non-object row fails the subscription. */
    suspend fun observeObjects(query: Query, range: Bounds): Subscription<JSONObject> =
        observeValues(query, range) { it.value as? JSONObject ?: throw ClientFailure(FailureCode.invalidInput) }

    private suspend fun <T> observeValues(query: Query, range: Bounds, decode: (ValueRow) -> T): Subscription<T> {
        val current = MutableStateFlow<FeedState<T>>(FeedState.Loading)
        val handle = client.observeValues(query, range, { snapshot ->
            val rows = snapshot.rows.map { Item(it.id, decode(it)) }
            val state = FeedState.Rows(snapshot.revision, snapshot.start, snapshot.total, snapshot.complete,
                Collections.unmodifiableList(rows), snapshot.cached, snapshot.ageMs.toLong())
            current.update { if (it is FeedState.Closed) it else state }
        }, { fault -> current.update { if (it is FeedState.Closed) it else FeedState.Failed(fault) } })
            .awaitResult { it.close() }
        return Subscription(handle, current)
    }

    suspend fun navigate(target: Destination, mode: Mode = Mode.PUSH): Destination = client.navigate(target, mode).awaitResult()
    suspend fun diagnostic(category: String, elapsedMs: Int): Unit = client.diagnostic(category, elapsedMs).awaitResult()
    suspend fun back(): Boolean = client.back().awaitResult()
    suspend fun loadPath(context: String, path: String): Boolean = client.loadPath(context, path).awaitResult()
    /**
     * Moves within the document and returns true only after account proof at [path].
     * With [back], [path] must be the previous address. A newer move can end this one.
     * On false use [loadPath] only if this destination is still wanted, then verify again.
     */
    suspend fun openPath(context: String, path: String, back: Boolean = false): Boolean =
        client.openPath(context, path, back).awaitResult()
    /** Returns true once the page has painted and is in front. Call it right after [loadPath]. */
    suspend fun showWebsite(context: String, visible: Boolean = true): Boolean =
        client.showWebsite(context, visible).awaitResult()
    /** The same, with the applet's header naming what the person was reading. */
    suspend fun showWebsite(context: String, sheet: WebsiteSheet): Boolean = client.showWebsite(context, sheet).awaitResult()
    /** Opens any web address over the applet, in a browser that shares no session with its site. */
    suspend fun openLink(context: String, url: String, sheet: WebsiteSheet? = null): Boolean =
        client.openLink(context, url, sheet).awaitResult()

    /** Keep source controls beside an outside page. Older providers show [sheet] alone. */
    suspend fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel): Boolean =
        client.openLink(context, url, sheet, panel).awaitResult()

    /** Try Reader view first at 16 to 30 pixels. Other values keep the ordinary page. */
    suspend fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int): Boolean =
        client.openLink(context, url, sheet, panel, readerSize).awaitResult()

    suspend fun <T> get(collection: String, key: String, decoder: Decoder<T>): Document<T>? =
        client.get(collection, key, decoder).awaitResult()
    suspend fun <T> put(collection: String, key: String, value: T, expected: String?, codec: Codec<T>): String =
        withContext(Dispatchers.Default) { client.put(collection, key, value, expected, codec).awaitResult() }
    suspend fun <A, R> call(service: String, operation: String, arguments: A, codec: Codec<A>, decoder: Decoder<R>, timeoutMs: Int = 15000): R =
        withContext(Dispatchers.Default) { client.service(service, operation, arguments, codec, decoder, timeoutMs).awaitResult() }

    suspend fun actionRevision(context: String, command: String, target: String): String =
        client.actionRevision(context, command, target).awaitResult()

    suspend fun verifyAccount(context: String): Boolean = client.verifyAccount(context).awaitResult()
    /**
     * The same check. Returns an opaque name for the account, or null. Key the applet's own stored
     * data by it. It stays the same for that account and profile and says nothing about the person.
     */
    suspend fun accountScope(context: String): String? = client.accountScope(context).awaitResult()
    /** Call this after sign-in. Until the browser writes the session, a killed process can lose it. */
    suspend fun flushProfile(): Boolean = client.flushProfile().awaitResult()
    suspend fun lookup(identity: Submission): Receipt? = client.lookup(identity).awaitResult()
    suspend fun markReviewed(identity: Submission): Receipt? = client.markReviewed(identity).awaitResult()
    fun <T> perform(identity: Submission, arguments: T, codec: Codec<T>): ActionHandle =
        ActionHandle(client.perform(identity, arguments, codec))

    /** Main-thread session changes. Close the registration to unsubscribe. */
    fun onSignal(listener: (SessionSignal) -> Unit): Closeable = client.onSignal(listener)

    override fun close(): Unit = client.close()
}

sealed interface ActionState {
    data object Pending : ActionState
    data class Completed(val receipt: Receipt) : ActionState
    data class Failed(val failure: ClientFailure) : ActionState
}

class ActionHandle internal constructor(private val action: Action) {
    val identity: Submission = action.identity
    private val current = MutableStateFlow<ActionState>(ActionState.Pending)
    val states: StateFlow<ActionState> = current.asStateFlow()
    private val completed = CompletableFuture<Receipt>()
    init {
        action.outcome.whenComplete { result, fault ->
            if (result != null) {
                current.value = ActionState.Completed(result)
                completed.complete(result)
            } else {
                val failure = fault as? ClientFailure ?: ClientFailure(FailureCode.uncertainExecution)
                current.value = ActionState.Failed(failure)
                completed.completeExceptionally(failure)
            }
        }
    }
    suspend fun await(): Receipt = suspendCancellableCoroutine { waiter ->
        completed.whenComplete { receipt, failure ->
            if (failure != null) waiter.resumeWithException(failure)
            else waiter.resumeWith(Result.success(receipt))
        }
    }
    suspend fun cancel(): Boolean = action.cancel().awaitResult()
}
