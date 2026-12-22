package computer.nirvana.moksha

import computer.nirvana.moksha.runtime.DebugRuns
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugStage

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebResourceResponse
import android.widget.Toast
import computer.nirvana.moksha.SitePolicy.touchedRecently
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import kotlin.math.min

/**
 * Picking files, saving, sharing, opening another app, enabling notifications or granting a
 * feature to a hidden page consumes one foreground touch or activation key.
 * Picked files stay `content:` URIs in the shell, under random ids; the applet holds
 * only the ids, and nothing is copied into applet storage.
  */
internal class UserActions(
    private val activity: Activity,
    private val shell: Shell,
    private val owner: Shell.Owner
) {
    /** One picked file. */
    internal class PickedFile(val uri: Uri, val name: String, val mime: String, val size: Long) {
        val expiresAt: Long

        init {
            this.expiresAt = SystemClock.uptimeMillis() + FILE_LIFETIME_MS
        }
    }

    private val generated: GeneratedFiles
    private val main = Handler(Looper.getMainLooper())

    /** Read from WebView's request threads for previews, so it is concurrent. */
    private val files: MutableMap<String?, PickedFile?> = ConcurrentHashMap<String?, PickedFile?>()
    private var lastTapAt: Long = 0
    private var tapUsed = true

    // -----------------------------------------------------------------------------------------
    // The tap gate
    // A DOM click handler may request a system action before evaluateJavascript returns.
    // Hold at most one request. Never transfer it to another gesture or document.
    private class PendingActivation {
        var resume: (() -> Unit)? = null
    }
    private var pending: PendingActivation? = null

    // The completion reports whether this attempt was still current. An expired
    // or superseded click must not delegate to a native control either.
    fun beginActivation(): (Boolean) -> Boolean {
        cancelActivation()
        val start = SystemClock.uptimeMillis()
        val attempt = PendingActivation()
        pending = attempt
        val timeout = Runnable { if (pending === attempt) cancelActivation() }
        main.postDelayed(timeout, 750)
        return { confirmed ->
            val active = pending === attempt && SystemClock.uptimeMillis() - start < 750
            if (pending === attempt) {
                main.removeCallbacks(timeout)
                pending = null
                if (confirmed && active) {
                    lastTapAt = start
                    tapUsed = false
                }
                attempt.resume?.invoke()
            }
            active
        }
    }

    fun cancelActivation() {
        tapUsed = true
        val previous = pending
        pending = null
        previous?.resume?.invoke()
    }

    /** A touch or activation key reached the foreground applet. */
    fun tapped() {
        cancelActivation()
        lastTapAt = SystemClock.uptimeMillis()
        tapUsed = false
    }

    /** Capture the foreground tap before a renderer probe can outlast the tap window. */
    fun currentTap(): Long {
        return if (tapUsed || !shell.acceptsUserAction() || SystemClock.uptimeMillis() - lastTapAt > SitePolicy.USER_ACTION_MS) 0 else lastTapAt
    }

    /** A delayed action can use only its original tap, once. Trusted website input never counts. */
    fun consumeTap(tap: Long): Boolean {
        if (tap == 0L || tapUsed || tap != lastTapAt || !shell.acceptsUserAction()) return false
        tapUsed = true
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Actions
    /** Carries out `action` for the applet and answers `userActionDone` after the command batch. */
    fun run(appletId: String, token: Long, view: JSONObject?, action: JSONObject) {
        val kind = action.optString("kind")
        if (kind == "share" && view != null) {
            // The website's own Share button: the user sees that website and interacted
            // with it. The page's own claim of user activation is not trusted; one interaction shares once.
            val page = shell.page(view)
            if (page == null || !page.isRevealed()) {
                answer(
                    done(
                        token,
                        "USER_ACTION_REQUIRED",
                        "The website shares only while it is shown",
                        null
                    )
                )
                return
            }
            if (!touchedRecently(page)) {
                answer(
                    done(
                        token,
                        "USER_ACTION_REQUIRED",
                        "The website needs a fresh user interaction to share",
                        null
                    )
                )
                return
            }
            page.touchedAt = 0
            share(token, text(action, "title"), text(action, "text"), text(action, "url"))
            return
        }
        val attempt = pending
        if (attempt != null && attempt.resume == null) {
            attempt.resume = { run(appletId, token, view, action) }
            return
        }
        if (!consumeTap(currentTap())) {
            answer(
                done(
                    token,
                    "USER_ACTION_REQUIRED",
                    "The action needs a fresh user interaction with the applet",
                    null
                )
            )
            return
        }
        if (DebugLog.any) DebugLog.log(
            appletId,
            "user.action",
            "kind",
            kind,
            "context",
            if (view == null) null else view.optString("role")
        )
        when (kind) {
            "setSecret" -> {
                if (prompt != null && prompt!!.isShowing()) prompt!!.cancel()
                prompt = Secrets.prompt(
                    activity,
                    appletId,
                    action,
                    token,
                    Consumer { event: JSONObject? -> this.answer(event) })
            }

            "deliverFile" -> generated.deliver(action, token)
            "saveMedia" -> if (Build.VERSION.SDK_INT < 29) {
                val unavailable: JSONObject = `object`("ok", false)
                try {
                    unavailable.put("reason", "unavailable")
                } catch (ignored: JSONException) {
                }
                answer(done(token, null, null, unavailable))
            } else {
                answer(done(token, null, null, `object`("saveId", token)))
                Gallery.start(
                    activity.getContentResolver(),
                    token,
                    action,
                    Consumer { event: JSONObject? -> this.answer(event) })
            }

            "pickFiles" -> pick(
                appletId, token,
                strings(action.optJSONArray("accept")),
                action.optBoolean("multiple")
            )

            "save" -> save(
                token,
                view,
                action.optString("url"),
                if (action.isNull("filename")) null else action.optString("filename")
            )

            "share" -> share(
                token,
                text(action, "title"),
                text(action, "text"),
                text(action, "url")
            )

            "browserOpen" -> {
                val opened = browser(action.optString("url"))
                val result: JSONObject =
                    if (opened) `object`("opened", true) else `object`("ok", false)
                if (!opened) try {
                    result.put("reason", "unavailable")
                } catch (ignored: JSONException) {
                }
                answer(done(token, null, null, result))
            }

            "openExternal" -> openExternal(token, action.optString("url"))
            "grant" -> answer(shell.grant(token, view, action.optString("grant")))
            "enableNotifications" -> shell.setNotificationsOn(
                appletId,
                true,
                Consumer { on: Boolean? ->
                    answer(
                        done(token, null, null, `object`("enabled", on))
                    )
                })

            else -> answer(done(token, "INVALID_ARGUMENT", "Unknown action " + kind, null))
        }
    }

    private fun pick(appletId: String, token: Long, accept: Array<String>, multiple: Boolean) {
        val run = DebugRuns.current(appletId)
        val op = run?.operation() ?: 0
        run?.event(DebugLayer.SHELL, DebugStage.PICKER, op)
        owner.chooseAppletFiles(accept, multiple, ValueCallback { uris: Array<Uri>? ->
            run?.event(DebugLayer.SHELL, if (uris.isNullOrEmpty()) DebugStage.CANCELLED else DebugStage.GRANTED,
                op, count = uris?.size)
            IO.execute(
                Runnable {
                    val picked = JSONArray()
                    if (uris != null) {
                        for (uri in uris) {
                            val file = describe(uri)
                            if (file == null) continue
                            val id: String = newId()
                            files.put(id, file)
                            try {
                                picked.put(
                                    JSONObject().put("id", id).put("name", file.name)
                                        .put("type", file.mime).put("size", file.size)
                                )
                            } catch (ignored: JSONException) { /* Unreachable for these values. */
                            }
                        }
                    }
                    answer(done(token, null, null, `object`("files", picked)))
                })
        }, BooleanSupplier { shell.hasForeground() })
    }

    /** The file's name, type and size, or null when it cannot be read or is too large. */
    private fun describe(uri: Uri): PickedFile? {
        val resolver = activity.getContentResolver()
        var name: String? = null
        var size: Long = -1
        try {
            resolver.query(
                uri,
                arrayOf<String>(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            ).use { cursor ->
                if (cursor != null && cursor.moveToFirst()) {
                    if (!cursor.isNull(0)) name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
                if (size < 0) {
                    resolver.openAssetFileDescriptor(uri, "r").use { descriptor ->
                        if (descriptor != null) size = descriptor.getLength()
                    }
                }
            }
        } catch (error: IOException) {
            return null
        } catch (error: RuntimeException) {
            return null
        }
        if (size < 0 || size > FILE_BYTES_MAX) return null
        val mime = resolver.getType(uri)
        return PickedFile(
            uri,
            if (name == null || name.isEmpty()) "file" else name,
            if (mime == null) "application/octet-stream" else mime,
            size
        )
    }

    /** An `https` URL downloads with the context's cookies; a `data:` URL is written here. */
    private fun save(token: Long, view: JSONObject?, url: String, filename: String?) {
        if (url.regionMatches(0, "data:", 0, 5, ignoreCase = true)) {
            IO.execute(Runnable { saveData(token, url, filename) })
            return
        }
        val page = if (view == null) null else shell.page(view)
        if (page == null) {
            answer(done(token, "NOT_FOUND", "The website is gone", null))
            return
        }
        val name = if (filename != null) filename else URLUtil.guessFileName(url, null, null)
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(name))
        if (!shell.startDownload(page, url, page.tab.userAgent(), mime, name)) {
            answer(done(token, "NOT_FOUND", "The download couldn't start", null))
            return
        }
        answer(done(token, null, null, `object`("started", true)))
    }

    private fun saveData(token: Long, url: String, filename: String?) {
        val data: Data?
        try {
            data = decode(url)
        } catch (error: IllegalArgumentException) {
            answer(done(token, "INVALID_ARGUMENT", error.message, null))
            return
        }
        val name = if (filename != null) filename else data.name()
        try {
            Downloads.write(
                activity,
                name,
                data.mime,
                ByteArrayInputStream(data.bytes),
                data.bytes.size.toLong()
            )
        } catch (error: IOException) {
            answer(
                done(
                    token,
                    "STORAGE_FAILURE",
                    "The file couldn't be saved: " + error.message,
                    null
                )
            )
            return
        } catch (error: RuntimeException) {
            answer(
                done(
                    token,
                    "STORAGE_FAILURE",
                    "The file couldn't be saved: " + error.message,
                    null
                )
            )
            return
        }
        main.post(Runnable {
            Toast.makeText(
                activity,
                "Saved " + name + " to Downloads",
                Toast.LENGTH_SHORT
            ).show()
        })
        answer(done(token, null, null, `object`("started", true)))
    }

    /** A decoded `data:` URL. */
    internal class Data(val mime: String, val bytes: ByteArray) {
        /** `download`, with the extension of the type when Android knows one. */
        fun name(): String {
            return Downloads.defaultName(mime)
        }
    }

    private fun share(token: Long, title: String?, text: String?, url: String?) {
        val body = if (text == null) url else if (url == null) text else text + "\n" + url
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, if (body == null) title else body)
        if (title != null) send.putExtra(Intent.EXTRA_TITLE, title)
            .putExtra(Intent.EXTRA_SUBJECT, title)
        // Moksha takes shared text itself; it is no target for its own applets' shares.
        val chooser = Intent.createChooser(send, null)
            .putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                arrayOf<ComponentName>(ComponentName(activity, MainActivity::class.java))
            )
        if (!shell.handOff(chooser)) {
            answer(done(token, "NOT_FOUND", "No app can share this", null))
            return
        }
        answer(done(token, null, null, `object`("shown", true)))
    }

    /** Restrict the handoff to generic browsers, even for a verified app link. */
    private fun browser(url: String?): Boolean {
        try {
            val pm = activity.getPackageManager()
            val uri = Uri.parse(url)
            val neutral =
                Intent(Intent.ACTION_VIEW, Uri.parse(uri.getScheme() + "://example.invalid/"))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
            val flags = PackageManager.MATCH_DEFAULT_ONLY
            val preferred = pm.resolveActivity(neutral, flags)
            val browsers: MutableList<String?> = ArrayList<String?>()
            for (candidate in pm.queryIntentActivities(
                neutral,
                flags or PackageManager.GET_RESOLVED_FILTER
            )) {
                if (candidate.activityInfo == null || candidate.filter == null || candidate.filter.countDataAuthorities() != 0 || candidate.filter.countDataPaths() != 0) continue
                val pkg = candidate.activityInfo.packageName
                if (browsers.contains(pkg)) continue
                if (preferred != null && preferred.activityInfo != null && pkg == preferred.activityInfo.packageName) browsers.add(
                    0,
                    pkg
                )
                else browsers.add(pkg)
            }
            val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            for (pkg in browsers) {
                val service =
                    Intent("android.support.customtabs.action.CustomTabsService").setPackage(pkg)
                if (pm.resolveService(service, 0) == null) continue
                val extras = Bundle()
                extras.putBinder("android.support.customtabs.extra.SESSION", null)
                extras.putInt(
                    "android.support.customtabs.extra.TOOLBAR_COLOR",
                    shell.browserToolbarColor()
                )
                if (shell.handOff(Intent(view).setPackage(pkg).putExtras(extras))) return true
            }
            for (pkg in browsers) {
                if (shell.handOff(Intent(view).setPackage(pkg))) return true
            }
        } catch (ignored: RuntimeException) {
            return false
        }
        return false
    }

    private fun openExternal(token: Long, url: String?) {
        val intent: Intent?
        if ("https".equals(Uri.parse(url).getScheme(), ignoreCase = true)) {
            intent = if (Build.VERSION.SDK_INT >= 30)
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            else
                null
        } else {
            intent = Handoff.intent(url)
        }
        if (intent == null || !shell.handOff(intent)) {
            answer(done(token, "NOT_FOUND", "No app can open " + url, null))
            return
        }
        answer(done(token, null, null, `object`("opened", true)))
    }

    // -----------------------------------------------------------------------------------------
    // Picked files
    /** A picked file that is still usable, or null. Safe on any thread. */
    fun file(id: String?): PickedFile? {
        val file = files.get(id)
        if (file == null) return null
        if (SystemClock.uptimeMillis() < file.expiresAt) return file
        files.remove(id)
        return null
    }

    fun release(ids: JSONArray) {
        for (i in 0..<ids.length()) files.remove(ids.optString(i))
    }

    /** The applet UI is gone: its picked files go with it. */
    private var prompt: AlertDialog? = null

    init {
        generated = GeneratedFiles(
            activity as WindowActivity,
            Consumer { event: JSONObject? -> this.answer(event) })
    }

    fun clear() {
        cancelActivation()
        generated.clear()
        files.clear()
        if (prompt != null && prompt!!.isShowing()) prompt!!.cancel()
        prompt = null
    }

    /** Streams a picked file to the applet UI for `<img></img>` or `<video>`; unknown ids answer 404. Runs on WebView's request thread. </video> */
    fun preview(id: String?): WebResourceResponse {
        val file = file(id)
        var `in`: InputStream? = null
        if (file != null) {
            try {
                `in` = activity.getContentResolver().openInputStream(file.uri)
            } catch (error: IOException) {
                `in` = null
            } catch (error: RuntimeException) {
                `in` = null
            }
        }
        if (`in` == null) return WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Not Found",
            mutableMapOf<String?, String?>(),
            ByteArrayInputStream(
                ByteArray(0)
            )
        )
        return WebResourceResponse(
            file!!.mime,
            null,
            200,
            "OK",
            Collections.singletonMap<String?, String?>("Cache-Control", "no-store"),
            `in`
        )
    }

    // -----------------------------------------------------------------------------------------
    // Sending files to a page
    /** Thrown when a transfer stops; `code` is the error code `filesSent` reports. */
    private class Stopped(val code: String?, message: String?) : Exception(message)

    /**
     * Posts picked files to the page agent through the page's bridge channel, then answers `filesSent`.
     * The bytes never pass the host. Each file is a header, then one ArrayBuffer message, or base64
     * chunks where the engine cannot post one, and the transfer ends with `hacklet.filesEnd`.
     * Files are read on `IO`, one piece at a time; only posting runs on the UI thread.
      */
    fun send(page: Views.Page?, token: Long, refs: JSONArray) {
        val reply = if (page == null) null else page.tab.channel()
        if (reply == null) {
            answer(sent(token, "CONTEXT_REPLACED", "The page is gone"))
            return
        }
        val picked: MutableList<PickedFile?> = ArrayList<PickedFile?>()
        for (i in 0..<refs.length()) {
            val file = file(
                if (refs.optJSONObject(i) == null) "" else refs.optJSONObject(i).optString("id")
            )
            if (file == null) {
                answer(sent(token, "FILE_UNAVAILABLE", "A picked file expired or was released"))
                return
            }
            picked.add(file)
        }
        val buffers = page!!.tab.postsBytes()
        IO.execute(Runnable {
            try {
                for (index in picked.indices) sendFile(
                    page,
                    reply,
                    token,
                    index,
                    picked.get(index)!!,
                    buffers
                )
                post(page, reply, message("hacklet.filesEnd", token))
                answer(sent(token, null, null))
            } catch (stopped: Stopped) {
                answer(sent(token, stopped.code, stopped.message))
            }
        })
    }

    @Throws(Stopped::class)
    private fun sendFile(
        page: Views.Page,
        reply: Any?,
        token: Long,
        index: Int,
        file: PickedFile,
        buffers: Boolean
    ) {
        try {
            activity.getContentResolver().openInputStream(file.uri).use { `in` ->
                if (`in` == null) throw Stopped(
                    "FILE_UNAVAILABLE",
                    file.name + " can no longer be read"
                )
                val header: JSONObject =
                    message("hacklet.file", token).put("index", index).put("name", file.name)
                        .put("mime", file.mime).put("size", file.size)
                if (buffers) {
                    val bytes: ByteArray = read(`in`, file.size)
                    post(page, reply, header.toString())
                    post(page, reply, bytes)
                    return
                }
                val chunks = ((file.size + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()
                post(page, reply, header.put("chunks", chunks).toString())
                var left = file.size
                for (seq in 0..<chunks) {
                    val piece: ByteArray = read(`in`, min(CHUNK_BYTES.toLong(), left))
                    left -= piece.size.toLong()
                    val data = Base64.encodeToString(piece, Base64.NO_WRAP)
                    post(
                        page,
                        reply,
                        message("hacklet.fileChunk", token).put("index", index).put("seq", seq)
                            .put("data", data).toString()
                    )
                }
                if (`in`.read() != -1) throw Stopped(
                    "FILE_UNAVAILABLE",
                    file.name + " changed after it was picked"
                )
            }
        } catch (error: IOException) {
            throw Stopped("FILE_UNAVAILABLE", file.name + " can no longer be read")
        } catch (error: SecurityException) {
            throw Stopped("FILE_UNAVAILABLE", file.name + " can no longer be read")
        } catch (error: JSONException) {
            throw Stopped("FILE_UNAVAILABLE", file.name + " can no longer be read")
        }
    }

    /** Posts on the UI thread and waits, so pieces go out in order and one at a time. */
    @Throws(Stopped::class)
    private fun post(page: Views.Page, reply: Any?, payload: Any?) {
        val posted = booleanArrayOf(false)
        val latch = CountDownLatch(1)
        main.post(Runnable {
            // A new document has a new channel: the files were meant for the old one.
            if (page.tab.channel() === reply) {
                if (payload is ByteArray) page.tab.postBytes(payload)
                else page.tab.post(payload as String)
                posted[0] = true
            }
            latch.countDown()
        })
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw Stopped(
                "DEADLINE",
                "The page did not take the files in time"
            )
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw Stopped("DEADLINE", "The transfer was interrupted")
        }
        if (!posted[0]) throw Stopped(
            "CONTEXT_REPLACED",
            "The page changed while the files were sent"
        )
    }

    @Throws(Stopped::class)
    private fun post(page: Views.Page, reply: Any?, message: JSONObject) {
        post(page, reply, message.toString())
    }

    /** Sent after the command batch under way, since the host is still handling the event that sent it. */
    private fun answer(event: JSONObject?) {
        main.post(Runnable { owner.send(requireNotNull(event)) })
    }

    companion object {
        /** How long a picked file stays usable, in ms. */
        private val FILE_LIFETIME_MS = (30 * 60 * 1000).toLong()

        /** The largest picked file, in bytes; larger files are left out of a pick. */
        private val FILE_BYTES_MAX = 64L * 1024 * 1024

        /** Reads picked files off the UI thread. */
        val IO: ExecutorService = Executors.newSingleThreadExecutor()
        private val RANDOM = SecureRandom()

        /** Bytes per base64 chunk when the WebView cannot post an ArrayBuffer. */
        private val CHUNK_BYTES = 128 * 1024

        /** Throws IllegalArgumentException with the reason when the URL has no data or bad base64. */
        fun decode(url: String): Data {
            val comma = url.indexOf(',')
            require(comma >= 0) { "The data: URL has no data" }
            val meta = url.substring(5, comma)
            val base64 = meta.lowercase().endsWith(";base64")
            var mime = meta.split(";".toRegex(), limit = 2).toTypedArray()[0].trim { it <= ' ' }
                .lowercase()
            if (mime.isEmpty()) mime = "text/plain"
            try {
                val data = url.substring(comma + 1)
                return Data(
                    mime,
                    if (base64) Base64.decode(data, Base64.DEFAULT) else Uri.decode(data)
                        .toByteArray(StandardCharsets.UTF_8)
                )
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("The data: URL is not valid base64")
            }
        }

        /** Exactly `length` bytes, or FILE_UNAVAILABLE when the file is shorter than when it was picked. */
        @Throws(IOException::class, Stopped::class)
        private fun read(`in`: InputStream, length: Long): ByteArray {
            val bytes = ByteArray(length.toInt())
            var done = 0
            while (done < bytes.size) {
                val count = `in`.read(bytes, done, bytes.size - done)
                if (count < 0) throw Stopped(
                    "FILE_UNAVAILABLE",
                    "A picked file changed after it was picked"
                )
                done += count
            }
            return bytes
        }

        /** A transfer message; `type` comes first so the page tells it from the host's messages without parsing. */
        @Throws(Stopped::class)
        private fun message(type: String?, token: Long): JSONObject {
            try {
                return JSONObject().put("type", type).put("token", token)
            } catch (error: JSONException) {
                throw Stopped("FILE_UNAVAILABLE", "The transfer could not start")
            }
        }

        /** A `filesSent` event: ok when `code` is null. */
        fun sent(token: Long, code: String?, message: String?): JSONObject {
            try {
                val event =
                    Bridge.event("filesSent").put("token", token).put("ok", code == null)
                if (code != null) event.put("code", code).put("message", message)
                return event
            } catch (error: JSONException) {
                throw IllegalStateException(error)
            }
        }

        // -----------------------------------------------------------------------------------------
        // Answers
        /** A `userActionDone` event: `result` when `code` is null, otherwise the error. */
        fun done(token: Long, code: String?, message: String?, result: JSONObject?): JSONObject {
            try {
                val event = Bridge.event("userActionDone").put("token", token)
                    .put("ok", code == null)
                if (code != null) event.put("code", code).put("message", message)
                else event.put("result", if (result == null) JSONObject() else result)
                return event
            } catch (error: JSONException) {
                throw IllegalStateException(error)
            }
        }

        fun `object`(key: String, value: Any?): JSONObject {
            try {
                return JSONObject().put(key, value)
            } catch (error: JSONException) {
                throw IllegalStateException(error)
            }
        }

        private fun newId(): String {
            val bytes = ByteArray(16)
            RANDOM.nextBytes(bytes)
            val id = StringBuilder(32)
            for (b in bytes) id.append(String.format(Locale.ROOT, "%02x", b))
            return id.toString()
        }

        private fun strings(values: JSONArray?): Array<String> =
            if (values == null) emptyArray() else Array(values.length()) { values.optString(it) }

        private fun text(`object`: JSONObject, key: String?): String? {
            return if (`object`.isNull(key)) null else `object`.optString(key)
        }
    }
}
