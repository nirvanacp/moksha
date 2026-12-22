package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.widget.Toast
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import kotlin.math.min

/** One system picker, tied to the requesting document. Files never enter applet storage.  */
internal class FileSelection(private val activity: Activity) {
    private var callback: Requests.FileRequest? = null
    private var valid: BooleanSupplier? = null
    private var requestCode = 41000
    private var multiple = false
    private var mimeTypes: Array<String> = emptyArray()

    /** The accept list's `.ext` suffixes, lowercase with the dot, which a file's name may match instead of its type. */
    private val extensions: MutableList<String> = mutableListOf()

    /**
     * The picker for a website's file input. It always uses the document picker: a WebView cannot read
     * the photo picker's `content:` URIs, so the page would get files whose reads fail.
      */
    fun open(result: Requests.FileRequest, current: BooleanSupplier) {
        cancel()
        if (!result.open) {
            result.cancel()
            return
        }
        start(result.acceptTypes, result.multiple, false, result, current)
    }

    /**
     * The picker for the applet UI's `files.pick`: `accept` holds MIME types or `.ext` suffixes.
     * `result` gets the picked `content:` URIs, or null when the user cancelled. The host reads them
     * itself, so media types may use the photo picker.
      */
    fun openForApplet(
        accept: Array<String>,
        multiple: Boolean,
        result: ValueCallback<Array<Uri>>,
        current: BooleanSupplier
    ) {
        cancel()
        start(
            accept,
            multiple,
            true,
            Requests.FileRequest(
                accept,
                multiple,
                true,
                Consumer { t: Array<Uri>? -> result.onReceiveValue(t) }),
            current
        )
    }

    private fun start(
        accept: Array<String>,
        multiple: Boolean,
        photos: Boolean,
        result: Requests.FileRequest?,
        current: BooleanSupplier
    ) {
        callback = result
        valid = current
        this.multiple = multiple
        val accepted: MutableList<String> = mutableListOf()
        extensions.clear()
        for (value in accept) {
            for (part in value.split(",".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()) {
                var mime: String? = part.trim { it <= ' ' }.lowercase()
                if (mime!!.startsWith(".") && mime.length > 1) extensions.add(mime)
                if (mime.startsWith(".")) mime =
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(mime.substring(1))
                if (mime != null && mime.matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+*-]+".toRegex())) accepted.add(
                    mime
                )
            }
        }
        mimeTypes = accepted.toTypedArray()
        val intent =
            if (photos && media() && photoPicker()) photoPicker(mediaType()) else documentPicker()
        requestCode = if (requestCode == 45000) 41000 else requestCode + 1
        try {
            activity.startActivityForResult(intent, requestCode)
        } catch (error: ActivityNotFoundException) {
            cancel()
        }
    }

    /** The system document picker, for any accepted file type. */
    private fun documentPicker(): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (mimeTypes.size == 1) mimeTypes[0] else "*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (mimeTypes.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
        return intent
    }

    /** The Android photo picker, which needs no storage permission. Its result is read like the document picker's. */
    @SuppressLint("NewApi")
    private fun photoPicker(type: String?): Intent {
        val intent = Intent(MediaStore.ACTION_PICK_IMAGES)
        if (type != null) intent.setType(type)
        if (multiple) intent.putExtra(
            MediaStore.EXTRA_PICK_IMAGES_MAX,
            min(16, MediaStore.getPickImagesMaxLimit())
        )
        return intent
    }

    /** Whether every accepted type is an image or a video. An input with no accept list takes any file. */
    private fun media(): Boolean {
        if (mimeTypes.size == 0) return false
        for (type in mimeTypes) if (!type.startsWith("image/") && !type.startsWith("video/")) return false
        return true
    }

    /** The one type the photo picker filters by, or null to show images and videos. */
    private fun mediaType(): String? {
        if (mimeTypes.size == 1) return mimeTypes[0]
        var images = true
        var videos = true
        for (type in mimeTypes) {
            images = images and type.startsWith("image/")
            videos = videos and type.startsWith("video/")
        }
        return if (images) "image/*" else if (videos) "video/*" else null
    }

    fun result(code: Int, status: Int, data: Intent?): Boolean {
        if (code < 41000 || code > 45000) return false
        if (code != requestCode || callback == null) return true
        val selected: MutableList<Uri?> = ArrayList<Uri?>()
        if (status == Activity.RESULT_OK && data != null && (valid?.asBoolean == true)) {
            val clip = data.getClipData()
            if (clip != null) for (i in 0..<min(
                clip.getItemCount(),
                17
            )) selected.add(clip.getItemAt(i).getUri())
            else if (data.getData() != null) selected.add(data.getData())
        }
        val acceptable = !selected.isEmpty() && selected.size <= (if (multiple) 16 else 1)
        // A file of another type is left out, not the whole selection: providers name types differently.
        val kept = mutableListOf<Uri>()
        if (acceptable) for (uri in selected) {
            if (uri == null || "content" != uri.getScheme()) continue
            try {
                if (mimeTypes.size == 0 && extensions.isEmpty() || accepts(uri)) kept.add(uri)
            } catch (error: RuntimeException) { /* An unreadable file is left out. */
            }
        }
        if (acceptable && kept.size < selected.size) {
            val left = selected.size - kept.size
            Toast.makeText(
                activity,
                if (left == 1) "A file isn't of a type this page takes" else left.toString() + " files aren't of a type this page takes",
                Toast.LENGTH_SHORT
            ).show()
        }
        val pending = callback
        callback = null
        valid = null
        pending!!.deliver(if (kept.isEmpty()) null else kept.toTypedArray<Uri>())
        return true
    }

    /**
     * Whether a picked file is of an accepted type: by the type its provider reports, else by its
     * name's extension, as an accepted `.ext` or as the type Android knows for that extension.
      */
    private fun accepts(uri: Uri): Boolean {
        if (matches(activity.getContentResolver().getType(uri))) return true
        var name: String? = null
        activity.getContentResolver()
            .query(uri, arrayOf<String>(OpenableColumns.DISPLAY_NAME), null, null, null)
            .use { cursor ->
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name =
                    cursor.getString(0)
            }
        val dot = if (name == null) -1 else name.lastIndexOf('.')
        if (dot < 0) return false
        val extension = name!!.substring(dot).lowercase()
        return extensions.contains(extension) || matches(
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.substring(1))
        )
    }

    private fun matches(type: String?): Boolean {
        if (type == null) return false
        for (accepted in mimeTypes) if (accepted == type || accepted.endsWith("/*") && type.startsWith(
                accepted.substring(0, accepted.length - 1)
            )
        ) return true
        return false
    }

    /** Whether a picker is open and waits for its result. */
    fun pending(): Boolean {
        return callback != null
    }

    fun cancelIfInvalid() {
        if (callback != null && !(valid?.asBoolean == true)) cancel()
    }

    fun cancel() {
        val pending = callback
        callback = null
        valid = null
        if (pending != null) pending.cancel()
    }

    companion object {
        /** ACTION_PICK_IMAGES exists on Android 13 and on Android 11 and 12 with the R extension version 2. */
        private fun photoPicker(): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && SdkExtensions.getExtensionVersion(
                Build.VERSION_CODES.R
            ) >= 2
        }
    }
}
