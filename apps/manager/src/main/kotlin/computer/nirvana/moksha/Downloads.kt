package computer.nirvana.moksha

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.Toast
import computer.nirvana.moksha.settings.Brand
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * One window's website downloads: `https` files through DownloadManager, `data:` URLs decoded in
 * the shell, and `blob:` URLs that the page agent reads and hands over in pieces. A blob's bytes
 * go to a file in the cache as they arrive, never into one buffer of the size the page claims,
 * and are copied to Downloads from there. A second download from one page asks first.
  */
internal class Downloads(private val activity: Activity, private val shell: Shell) {
    /**
     * A `blob:` download the page agent is reading: its header, then its bytes. For a `data:`
     * download, which the shell reads itself, the agent only names the file. The UI thread owns
     * every field except `out` and `broken`, which only `UserActions.IO` touches, in order.
      */
    private class PendingBlob(
        val token: Long,
        /** From the Content-Disposition, or null. */
        val name: String?, var mime: String?
    ) {
        /** The link's `download` name from the agent, which wins over `name`, or null. */
        var named: String? = null

        /** The `data:` URL whose name the agent was asked for, or null for a blob. */
        var dataUrl: String? = null

        /** The page address the download came from, for the repeat-download question. */
        var from: String? = null
        var size: Long = -1

        /** Base64 chunks the header announced; -1 for one ArrayBuffer. */
        var chunks: Int = -1
        var received: Int = 0

        /** The header arrived and the bytes go to the cache file. */
        var receiving: Boolean = false

        /** Bytes handed to the cache file so far. */
        var written: Long = 0
        var timeout: Runnable? = null

        /** The cache file and its stream; `UserActions.IO` only. */
        var file: File? = null
        var out: OutputStream? = null

        /** Creating or writing the cache file failed; `UserActions.IO` only. */
        var broken: Boolean = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val folder: File

    /** The `blob:` download each page's agent is reading for the shell. */
    private val blobs: MutableMap<Views.Page?, PendingBlob> = HashMap<Views.Page?, PendingBlob>()
    private var blobTokens: Long = 0

    /** The open "Download another file?" question, or null. */
    private var question: Dialog? = null

    init {
        folder = File(activity.getCacheDir(), FOLDER)
        if (!cleared) {
            cleared = true
            // Runs before any blob of this process can create a file there.
            UserActions.IO.execute(Runnable {
                val left = folder.listFiles()
                if (left != null) for (file in left) if (!file.delete()) file.deleteOnExit()
            })
        }
    }

    // -----------------------------------------------------------------------------------------
    // Starting a download
    /**
     * The page started a download, which `SitePolicy` already allowed. An `https` file goes to
     * DownloadManager with the page's cookies; a `data:` URL is decoded here; a `blob:` URL is read
     * by the page agent, which runs on declared origins only.
      */
    fun start(
        page: Views.Page,
        url: String,
        userAgent: String?,
        disposition: String?,
        mimeType: String?
    ) {
        val scheme = Uri.parse(url).getScheme()
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "download.start",
            "role",
            page.role,
            "scheme",
            scheme,
            "mime",
            mimeType
        )
        val web =
            "https".equals(scheme, ignoreCase = true) || "http".equals(scheme, ignoreCase = true)
        val blob = "blob".equals(scheme, ignoreCase = true)
        if ((!web && !blob && !"data".equals(
                scheme,
                ignoreCase = true
            )) || (blob && page.tab.channel() == null)
        ) {
            Toast.makeText(activity, "This download isn't supported in Moksha", Toast.LENGTH_SHORT)
                .show()
            return
        }
        // A data: or blob: URL names no file: a Content-Disposition with a file name can, and so can
        // the clicked link's `download` attribute, which only the page agent knows.
        val name = initialName(url, web, disposition, mimeType)
        val from: String? = if (web) url else page.tab.url().toString()
        if (!web && !blob && page.tab.channel() != null) {
            requestDataName(page, url, name, from)
            return
        }
        confirm(
            page, from, name, if (web)
                Runnable { startDownload(page, url, userAgent, mimeType, name ?: "download") }
            else
                if (blob)
                    Runnable { requestBlob(page, url, name, mimeType) }
                else
                    Runnable { saveData(url, name) }, null
        )
    }

    /**
     * A response the engine already holds, which `SitePolicy` already allowed: it is saved as it
     * streams in, with the same question as other downloads. A declined one is closed.
      */
    fun saveResponse(
        page: Views.Page,
        url: String?,
        body: InputStream,
        disposition: String?,
        mimeType: String?,
        length: Long
    ) {
        val scheme = Uri.parse(url).getScheme()
        val web =
            "https".equals(scheme, ignoreCase = true) || "http".equals(scheme, ignoreCase = true)
        val name = URLUtil.guessFileName(if (web) url else "", disposition, mimeType)
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "download.start",
            "role",
            page.role,
            "scheme",
            scheme,
            "mime",
            mimeType
        )
        confirm(
            page,
            if (web) url else page.tab.url().toString(),
            name,
            Runnable { save(body, name, mimeType, length) },
            Runnable { close(body) })
    }

    /**
     * Runs `start`, asking first when `page` already downloaded a file. `declined`, which may be
     * null, runs instead when the user cancels the question or the window closes it. Main thread.
      */
    fun confirm(
        page: Views.Page,
        from: String?,
        name: String?,
        start: Runnable,
        declined: Runnable?
    ) {
        // A popup counts against the page that opened it, since each download can open a new one.
        val counted = if (page.opener != null) page.opener else page
        if (counted.downloads++ == 0) {
            start.run()
            return
        }
        if (question != null) question!!.dismiss()
        val started = booleanArrayOf(false)
        val dialog: Dialog = Brand.dialog(activity)
            .setTitle("Download another file?")
            .setMessage(Shell.linkTitle(from) + " wants to download " + (if (name == null) "a file" else name) + ".")
            .setPositiveButton(
                "Download",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    started[0] = true
                    start.run()
                })
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? ->
            if (question === dialog) question = null
            if (!started[0] && declined != null) declined.run()
        })
        question = dialog
        dialog.show()
    }

    /**
     * DownloadManager sends the Cookie header to every host a redirect reaches. Fetching the file in
     * the shell would scope cookies per host; until then this is a known limit. API 26 to 28 would
     * need a storage permission for the public Downloads folder, so there the file goes to
     * Moksha's own Downloads folder.
      */
    fun startDownload(
        page: Views.Page,
        url: String,
        userAgent: String?,
        mimeType: String?,
        name: String
    ): Boolean {
        val request = DownloadManager.Request(Uri.parse(url))
            .setMimeType(mimeType)
            .setTitle(name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val cookie = page.site.cookies(url)
        if (cookie != null) request.addRequestHeader("Cookie", cookie)
        if (userAgent != null) request.addRequestHeader("User-Agent", userAgent)
        if (Build.VERSION.SDK_INT >= 29) request.setDestinationInExternalPublicDir(
            Environment.DIRECTORY_DOWNLOADS,
            name
        )
        else {
            val downloads = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val free: String? = if (downloads == null) name else freeFile(downloads, name).getName()
            request.setDestinationInExternalFilesDir(
                activity,
                Environment.DIRECTORY_DOWNLOADS,
                free
            )
        }
        try {
            (activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(activity, "Downloading " + name, Toast.LENGTH_SHORT).show()
            return true
        } catch (error: RuntimeException) {
            shell.showError("The download couldn't start: " + error.message)
            return false
        }
    }

    /**
     * Saves a response body the engine already holds open to Downloads and tells the user how it
     * went. Callable from any thread: the copy runs on a background thread, in 64 KiB pieces, and
     * `body` is always closed. `length` is the expected size, or -1 when unknown; a body that ends
     * short of it counts as broken.
      */
    fun save(body: InputStream, name: String, mime: String?, length: Long) {
        STREAMS.execute(Runnable {
            var message: String?
            try {
                body.use { `in` ->
                    write(activity, name, mime, `in`, length)
                    message = "Saved " + name + " to Downloads"
                }
            } catch (error: IOException) {
                message = "The file couldn't be saved"
            } catch (error: RuntimeException) {
                message = "The file couldn't be saved"
            }
            toast(message)
        })
    }

    /** A website's own `data:` download, which the shell already allowed. `filename` may be null. */
    private fun saveData(url: String, filename: String?) {
        UserActions.IO.execute(Runnable {
            val data: UserActions.Data?
            try {
                data = UserActions.decode(url)
            } catch (error: IllegalArgumentException) {
                toast("The download couldn't be read")
                return@Runnable
            }
            val name = if (filename != null) filename else data!!.name()
            var message: String?
            try {
                write(
                    activity,
                    name,
                    data!!.mime,
                    ByteArrayInputStream(data.bytes),
                    data.bytes.size.toLong()
                )
                message = "Saved " + name + " to Downloads"
            } catch (error: IOException) {
                message = "The file couldn't be saved"
            } catch (error: RuntimeException) {
                message = "The file couldn't be saved"
            }
            toast(message)
        })
    }

    // -----------------------------------------------------------------------------------------
    // Blob downloads
    /** Asks the page agent for the bytes of `url`; a new download replaces one still under way. */
    private fun requestBlob(page: Views.Page, url: String?, name: String?, mime: String?) {
        val blob = newBlob(page, name, mime, BLOB_TIMEOUT_MS)
        try {
            page.post(
                JSONObject().put("type", "hacklet.blob").put("token", blob.token).put("url", url)
                    .put("buffers", page.tab.postsBytes()).toString()
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /**
     * Asks the page agent for the `download` name of the `data:` link the user clicked, then saves
     * `url`. The name comes first, since the agent remembers the click only briefly.
      */
    private fun requestDataName(page: Views.Page, url: String?, name: String?, from: String?) {
        val blob = newBlob(page, name, null, DATA_NAME_TIMEOUT_MS)
        blob.dataUrl = url
        blob.from = from
        try {
            page.post(
                JSONObject().put("type", "hacklet.blob").put("token", blob.token)
                    .put("url", "data:").put("nameOnly", true).toString()
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /** Starts waiting for the agent's answer, in place of a download still under way. */
    private fun newBlob(
        page: Views.Page,
        name: String?,
        mime: String?,
        timeoutMs: Long
    ): PendingBlob {
        drop(page)
        val blob = PendingBlob(++blobTokens, name, mime)
        blobs.put(page, blob)
        blob.timeout = Runnable { if (blobs.get(page) == blob) fail(page) }
        main.postDelayed(blob.timeout!!, timeoutMs)
        return blob
    }

    /** A `hacklet.blob` header or `hacklet.blobChunk` from the page agent. Main thread. */
    fun message(page: Views.Page, payload: String) {
        val blob = blobs.get(page)
        if (blob == null) return
        val message: JSONObject?
        try {
            message = JSONObject(payload)
        } catch (error: JSONException) {
            fail(page)
            return
        }
        if (message.optLong("token", -1) != blob.token) return
        if ("hacklet.blob" == message.optString("type")) {
            val named: String? = downloadName(message.optString("name", ""))
            if (blob.dataUrl != null) {
                blobs.remove(page)
                main.removeCallbacks(blob.timeout!!)
                confirmData(page, blob, if (named != null) named else blob.name)
                return
            }
            if (named != null) blob.named = named
            val size = message.optLong("size", -1)
            if (message.has("error") || blob.receiving || size < 0 || size > BLOB_LIMIT) {
                fail(page)
                return
            }
            val mime = message.optString("mime", "").split(";".toRegex(), limit = 2)
                .toTypedArray()[0].trim { it <= ' ' }
            if (!mime.isEmpty()) blob.mime = mime
            blob.size = size
            blob.chunks = message.optInt("chunks", -1)
            blob.receiving = true
            UserActions.IO.execute(Runnable { open(blob) })
            if (blob.chunks == 0) finish(page, blob)
        } else if ("hacklet.blobChunk" == message.optString("type")) {
            if (!blob.receiving || blob.chunks < 0 || message.optInt("seq", -1) != blob.received) {
                fail(page)
                return
            }
            val piece: ByteArray
            try {
                piece = Base64.decode(message.optString("data"), Base64.DEFAULT)
            } catch (error: IllegalArgumentException) {
                fail(page)
                return
            }
            if (!append(blob, piece)) {
                fail(page)
                return
            }
            if (++blob.received == blob.chunks) finish(page, blob)
        }
    }

    /** The one `ArrayBuffer` of a blob download whose header announced no chunks. Main thread. */
    fun bytes(page: Views.Page, bytes: ByteArray) {
        val blob = blobs.get(page)
        if (blob == null || !blob.receiving || blob.chunks != -1 || blob.written > 0) return
        if (!append(blob, bytes)) {
            fail(page)
            return
        }
        finish(page, blob)
    }

    /** Hands `piece` to the cache file; false when the page sent more than it announced. */
    private fun append(blob: PendingBlob, piece: ByteArray): Boolean {
        blob.written += piece.size.toLong()
        if (blob.written > blob.size) return false
        UserActions.IO.execute(Runnable {
            if (blob.broken) return@Runnable
            try {
                blob.out!!.write(piece)
            } catch (error: IOException) {
                blob.broken = true
            }
        })
        return true
    }

    private fun finish(page: Views.Page, blob: PendingBlob) {
        if (blob.written != blob.size) {
            fail(page)
            return
        }
        blobs.remove(page)
        main.removeCallbacks(blob.timeout!!)
        val mime =
            (if (blob.mime.isNullOrEmpty()) "application/octet-stream" else blob.mime)!!
        val name =
            (if (blob.named != null) blob.named else if (blob.name != null) blob.name else computer.nirvana.moksha.Downloads.defaultName(
                mime
            ))!!
        UserActions.IO.execute(Runnable {
            var message = "The file couldn't be saved"
            close(blob)
            if (!blob.broken) {
                try {
                    FileInputStream(blob.file).use { `in` ->
                        write(activity, name, mime, `in`, blob.size)
                        message = "Saved " + name + " to Downloads"
                    }
                } catch (error: IOException) {
                    message = "The file couldn't be saved"
                } catch (error: RuntimeException) {
                    message = "The file couldn't be saved"
                }
            }
            delete(blob)
            toast(message)
        })
    }

    /** Ends the agent's pending download of `page`: a blob fails, and a `data:` URL saves under its own name. */
    private fun fail(page: Views.Page) {
        val blob = blobs.get(page)
        if (blob == null) return
        drop(page)
        if (blob.dataUrl == null) Toast.makeText(
            activity,
            "The download couldn't be read",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Stops waiting for the agent: a blob download is dropped with its file, and a `data:` URL saves under its own name. */
    fun drop(page: Views.Page) {
        val blob = blobs.remove(page)
        if (blob == null) return
        main.removeCallbacks(blob.timeout!!)
        if (blob.receiving) UserActions.IO.execute(Runnable {
            close(blob)
            delete(blob)
        })
        if (blob.dataUrl != null) confirmData(page, blob, blob.name)
    }

    private fun confirmData(page: Views.Page, blob: PendingBlob, name: String?) {
        confirm(page, blob.from, name, Runnable { saveData(blob.dataUrl!!, name) }, null)
    }

    /** The window closes or changes applet: pending downloads end with their files, and the question closes. */
    fun destroy() {
        for (blob in blobs.values) {
            main.removeCallbacks(blob.timeout!!)
            if (blob.receiving) UserActions.IO.execute(Runnable {
                close(blob)
                delete(blob)
            })
        }
        blobs.clear()
        if (question != null) question!!.dismiss()
        question = null
    }

    // The cache file, on `UserActions.IO` only.
    private fun open(blob: PendingBlob) {
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) throw IOException("No cache folder")
            blob.file = File.createTempFile("blob", ".part", folder)
            blob.out = FileOutputStream(blob.file)
        } catch (error: IOException) {
            blob.broken = true
        }
    }

    private fun toast(message: String?) {
        main.post(Runnable { Toast.makeText(activity, message, Toast.LENGTH_SHORT).show() })
    }

    companion object {
        internal fun initialName(url: String, web: Boolean, disposition: String?, mimeType: String?): String? {
            if (!web && disposition?.contains("filename", ignoreCase = true) != true) return null
            return URLUtil.guessFileName(if (web) url else "", disposition, mimeType)
        }

        /** The most bytes a page agent may hand over for one download (the SDK's `BLOB_DOWNLOAD_LIMIT`). */
        private val BLOB_LIMIT = 128L * 1024 * 1024

        /** How long the agent has to hand over a blob download. */
        private const val BLOB_TIMEOUT_MS: Long = 60000

        /** How long the agent has to name a `data:` download before it is saved under its own name. */
        private const val DATA_NAME_TIMEOUT_MS: Long = 1000

        /** Bytes per read and write when copying to Downloads. */
        private val COPY_BYTES = 64 * 1024

        /** The cache folder that holds blob downloads while they arrive. */
        private const val FOLDER = "downloads"

        /** Copies network streams to Downloads, so a slow server never holds up `UserActions.IO`. */
        private val STREAMS: ExecutorService = Executors.newCachedThreadPool()

        /** Set once a process cleared the files an earlier process left behind. */
        private var cleared = false

        /** Closes a response body that won't be read. */
        fun close(body: InputStream) {
            STREAMS.execute(Runnable {
                try {
                    body.close()
                } catch (ignored: IOException) { /* Nothing more to release. */
                }
            })
        }

        private fun close(blob: PendingBlob) {
            if (blob.out == null) return
            try {
                blob.out!!.close()
            } catch (error: IOException) {
                blob.broken = true
            }
            blob.out = null
        }

        private fun delete(blob: PendingBlob) {
            if (blob.file != null && !blob.file!!.delete()) blob.file!!.deleteOnExit()
            blob.file = null
        }

        // -----------------------------------------------------------------------------------------
        // Writing to Downloads
        /**
         * Android 10+ writes to the public Downloads folder; 8 and 9 to Moksha's own, as
         * `startDownload` does. Copies `in` in 64 KiB pieces; `length` is the expected size, or -1.
         * Runs off the UI thread.
          */
        @Throws(IOException::class)
        fun write(context: Context, name: String, mime: String?, `in`: InputStream, length: Long) {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.getContentResolver()
                val values = ContentValues()
                values.put(MediaStore.Downloads.DISPLAY_NAME, name)
                values.put(MediaStore.Downloads.MIME_TYPE, mime)
                values.put(MediaStore.Downloads.IS_PENDING, 1)
                val item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (item == null) throw IOException("Downloads is not available")
                try {
                    resolver.openOutputStream(item).use { out ->
                        if (out == null) throw IOException("Downloads is not available")
                        copy(`in`, out, length)
                    }
                } catch (error: IOException) {
                    resolver.delete(item, null, null)
                    throw error
                } catch (error: RuntimeException) {
                    resolver.delete(item, null, null)
                    throw error
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(item, values, null, null)
                return
            }
            val downloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            if (downloads == null || (!downloads.isDirectory() && !downloads.mkdirs())) throw IOException(
                "Downloads is not available"
            )
            val file: File = freeFile(downloads, name)
            try {
                FileOutputStream(file).use { out ->
                    copy(`in`, out, length)
                }
            } catch (error: IOException) {
                if (!file.delete()) file.deleteOnExit()
                throw error
            } catch (error: RuntimeException) {
                if (!file.delete()) file.deleteOnExit()
                throw error
            }
        }

        /**
         * Before Android 10 the file goes to Moksha's own folder, where nothing renames a repeated
         * name: `name (1).ext`, `name (2).ext` and so on keep an earlier file of the same name.
          */
        private fun freeFile(folder: File?, name: String): File {
            var file = File(folder, name)
            val dot = name.lastIndexOf('.')
            val stem = if (dot > 0) name.substring(0, dot) else name
            val extension = if (dot > 0) name.substring(dot) else ""
            var n = 1
            while (file.exists()) {
                file = File(folder, stem + " (" + n + ")" + extension)
                n++
            }
            return file
        }

        @Throws(IOException::class)
        private fun copy(`in`: InputStream, out: OutputStream, length: Long) {
            val buffer = ByteArray(COPY_BYTES)
            var total: Long = 0
            var count: Int
            while ((`in`.read(buffer).also { count = it }) != -1) {
                out.write(buffer, 0, count)
                total += count.toLong()
            }
            if (length >= 0 && total < length) throw IOException("The download ended early")
        }

        /** `download`, with the extension of `mime` when Android knows one. */
        fun defaultName(mime: String?): String {
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            return "download" + (if (extension == null) "" else "." + extension)
        }

        /** A file name the page gave, without any folder, or null when it gave none. */
        private fun downloadName(name: String): String? {
            val base = name.substring(max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                .trim { it <= ' ' }
            return if (base.isEmpty() || base == "." || base == "..") null else base
        }
    }
}
