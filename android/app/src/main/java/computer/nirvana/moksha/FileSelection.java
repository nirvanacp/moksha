package computer.nirvana.moksha;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.ext.SdkExtensions;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.webkit.ValueCallback;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One system picker, tied to the requesting document. Files never enter applet storage. */
final class FileSelection {
    private final Activity activity;
    private Requests.FileRequest callback;
    private BooleanSupplier valid;
    private int requestCode = 41000;
    private boolean multiple;
    private String[] mimeTypes;
    /** The accept list's `.ext` suffixes, lowercase with the dot, which a file's name may match instead of its type. */
    private final List<String> extensions = new ArrayList<>();

    FileSelection(Activity activity) { this.activity = activity; }

    /**
     * The picker for a website's file input. It always uses the document picker: a WebView cannot read
     * the photo picker's `content:` URIs, so the page would get files whose reads fail.
     */
    void open(Requests.FileRequest result, BooleanSupplier current) {
        cancel();
        if (!result.open) { result.cancel(); return; }
        start(result.acceptTypes, result.multiple, false, result, current);
    }

    /**
     * The picker for the applet UI's `files.pick`: `accept` holds MIME types or `.ext` suffixes.
     * `result` gets the picked `content:` URIs, or null when the user cancelled. The host reads them
     * itself, so media types may use the photo picker.
     */
    void openForApplet(String[] accept, boolean multiple, ValueCallback<Uri[]> result, BooleanSupplier current) {
        cancel();
        start(accept, multiple, true, new Requests.FileRequest(accept, multiple, true, result::onReceiveValue), current);
    }

    private void start(String[] accept, boolean multiple, boolean photos, Requests.FileRequest result, BooleanSupplier current) {
        callback = result; valid = current; this.multiple = multiple;
        List<String> accepted = new ArrayList<>();
        extensions.clear();
        for (String value : accept) {
            for (String part : value.split(",")) {
                String mime = part.trim().toLowerCase(java.util.Locale.ROOT);
                if (mime.startsWith(".") && mime.length() > 1) extensions.add(mime);
                if (mime.startsWith(".")) mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(mime.substring(1));
                if (mime != null && mime.matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+*-]+")) accepted.add(mime);
            }
        }
        mimeTypes = accepted.toArray(new String[0]);
        Intent intent = photos && media() && photoPicker() ? photoPicker(mediaType()) : documentPicker();
        requestCode = requestCode == 45000 ? 41000 : requestCode + 1;
        try { activity.startActivityForResult(intent, requestCode); }
        catch (android.content.ActivityNotFoundException error) { cancel(); }
    }

    /** The system document picker, for any accepted file type. */
    private Intent documentPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mimeTypes.length == 1 ? mimeTypes[0] : "*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (mimeTypes.length > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        return intent;
    }

    /** The Android photo picker, which needs no storage permission. Its result is read like the document picker's. */
    @android.annotation.SuppressLint("NewApi")
    private Intent photoPicker(String type) {
        Intent intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
        if (type != null) intent.setType(type);
        if (multiple) intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(16, MediaStore.getPickImagesMaxLimit()));
        return intent;
    }

    /** Whether every accepted type is an image or a video. An input with no accept list takes any file. */
    private boolean media() {
        if (mimeTypes.length == 0) return false;
        for (String type : mimeTypes) if (!type.startsWith("image/") && !type.startsWith("video/")) return false;
        return true;
    }

    /** The one type the photo picker filters by, or null to show images and videos. */
    private String mediaType() {
        if (mimeTypes.length == 1) return mimeTypes[0];
        boolean images = true, videos = true;
        for (String type : mimeTypes) { images &= type.startsWith("image/"); videos &= type.startsWith("video/"); }
        return images ? "image/*" : videos ? "video/*" : null;
    }

    /** ACTION_PICK_IMAGES exists on Android 13 and on Android 11 and 12 with the R extension version 2. */
    private static boolean photoPicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2;
    }

    boolean result(int code, int status, Intent data) {
        if (code < 41000 || code > 45000) return false;
        if (code != requestCode || callback == null) return true;
        List<Uri> selected = new ArrayList<>();
        if (status == Activity.RESULT_OK && data != null && valid.getAsBoolean()) {
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < Math.min(clip.getItemCount(), 17); i++) selected.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) selected.add(data.getData());
        }
        boolean acceptable = !selected.isEmpty() && selected.size() <= (multiple ? 16 : 1);
        // A file of another type is left out, not the whole selection: providers name types differently.
        List<Uri> kept = new ArrayList<>();
        if (acceptable) for (Uri uri : selected) {
            if (uri == null || !"content".equals(uri.getScheme())) continue;
            try { if (mimeTypes.length == 0 && extensions.isEmpty() || accepts(uri)) kept.add(uri); }
            catch (RuntimeException error) { /* An unreadable file is left out. */ }
        }
        if (acceptable && kept.size() < selected.size()) {
            int left = selected.size() - kept.size();
            android.widget.Toast.makeText(activity, left == 1 ? "A file isn't of a type this page takes" : left + " files aren't of a type this page takes",
                android.widget.Toast.LENGTH_SHORT).show();
        }
        Requests.FileRequest pending = callback; callback = null; valid = null;
        pending.deliver(kept.isEmpty() ? null : kept.toArray(new Uri[0]));
        return true;
    }

    /**
     * Whether a picked file is of an accepted type: by the type its provider reports, else by its
     * name's extension, as an accepted `.ext` or as the type Android knows for that extension.
     */
    private boolean accepts(Uri uri) {
        if (matches(activity.getContentResolver().getType(uri))) return true;
        String name = null;
        try (android.database.Cursor cursor = activity.getContentResolver().query(uri, new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
        }
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot < 0) return false;
        String extension = name.substring(dot).toLowerCase(java.util.Locale.ROOT);
        return extensions.contains(extension) || matches(MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.substring(1)));
    }

    private boolean matches(String type) {
        if (type == null) return false;
        for (String accepted : mimeTypes) if (accepted.equals(type) || accepted.endsWith("/*") && type.startsWith(accepted.substring(0, accepted.length() - 1))) return true;
        return false;
    }
    /** Whether a picker is open and waits for its result. */
    boolean pending() { return callback != null; }
    void cancelIfInvalid() { if (callback != null && !valid.getAsBoolean()) cancel(); }
    void cancel() {
        Requests.FileRequest pending = callback; callback = null; valid = null;
        if (pending != null) pending.cancel();
    }
}
