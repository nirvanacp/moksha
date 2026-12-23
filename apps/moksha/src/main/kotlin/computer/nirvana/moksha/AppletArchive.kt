package computer.nirvana.moksha

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.regex.Pattern
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.math.max

/**
 * Finds built applets in a zip or a folder the user picked: `applet-<id>.bundle.json` with
 * its `applet-<id>.release.json`, at the top, under `published/`, or one folder down
 * (and its `published/`). Only those files are copied out, into a scratch folder; nothing
 * is unpacked anywhere else.
 *
 *
 * A zip is read as a stream under fixed limits: at most [.MAX_ENTRIES] entries,
 * [.MAX_UNCOMPRESSED] bytes unpacked, a compression ratio of at most [.MAX_RATIO] and
 * [.MAX_DEPTH] folders deep. Names with `..` or a leading `/`, nested zips,
 * `__MACOSX` and dotfiles are skipped. A folder is listed, not walked: only the places a
 * build can be. Runs on a background thread.
 */
internal object AppletArchive {
    val MAX_UNCOMPRESSED: Long = 50L * 1024 * 1024
    const val MAX_ENTRIES: Int = 2000
    const val MAX_RATIO: Int = 100
    const val MAX_DEPTH: Int = 4

    /** Ratios are only meaningful past this much data: a small JSON file may compress very well. */
    private val RATIO_FLOOR = (1024 * 1024).toLong()

    val SOURCE_ONLY: String =
        ("This is the applet's source. Build it first with `node node_modules/@moksha/cli/bin/moksha.mjs applet build .`, "
                + "then add the folder or the published files.")

    private val BUNDLE: Pattern = Pattern.compile("applet-([A-Za-z0-9._-]+)\\.bundle\\.json")
    private val RELEASE: Pattern = Pattern.compile("applet-([A-Za-z0-9._-]+)\\.release\\.json")

    // -----------------------------------------------------------------------------------------
    // Zip
    /** Reads a zip, copying out the bundles and release records it holds. Throws [Problem] for the user. */
    @Throws(IOException::class)
    fun zip(raw: InputStream?, scratchParent: File?): Scan {
        val scan = Scan(scratch(scratchParent))
        val files: MutableMap<String, File> = LinkedHashMap<String, File>()
        val counted = Counting(raw)
        var unpacked: Long = 0
        var entries = 0
        try {
            ZipInputStream(counted).use { zip ->
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) throw Problem("This zip has too many files. Moksha opens zips with up to " + MAX_ENTRIES + ".")
                    val name = entry.name.replace('\\', '/')
                    val parts =
                        name.split('/').toTypedArray()
                    val usable =
                        !entry.isDirectory() && safe(name, parts) && parts.size - 1 <= MAX_DEPTH
                    val place = if (usable) place(parts) else null
                    val file = parts[parts.size - 1]
                    if (usable && place != null && file == "applet.json" && !place.endsWith("published")) scan.source =
                        true
                    val wanted = usable && place != null && (BUNDLE.matcher(file)
                        .matches() || RELEASE.matcher(file).matches())
                    val target =
                        if (wanted) File(scan.scratch, UUID.randomUUID().toString()) else null
                    // Count every entry against the expansion limit, including files we skip.
                    target?.let { FileOutputStream(it) }.use { output ->
                        var count: Int
                        while ((zip.read(buffer).also { count = it }) != -1) {
                            unpacked += count.toLong()
                            if (unpacked > MAX_UNCOMPRESSED) throw Problem("This zip is too large. Moksha opens zips up to 50 MB unpacked.")
                            if (unpacked > RATIO_FLOOR && unpacked > MAX_RATIO.toLong() * max(
                                    1,
                                    counted.count
                                )
                            ) {
                                throw Problem("This zip is packed too tightly to open safely.")
                            }
                            output?.write(buffer, 0, count)
                        }
                    }
                    if (target != null) files.put(
                        if (place.isNullOrEmpty()) file else place + "/" + file,
                        target
                    )
                }
            }
        } catch (problem: Problem) {
            scan.delete()
            throw problem
        } catch (error: ZipException) {
            // Corrupt, password-protected (encrypted entries) or not a zip at all.
            scan.delete()
            throw Problem("Moksha can't open this zip. It may be damaged or protected with a password.")
        } catch (error: IllegalArgumentException) {
            scan.delete()
            throw Problem("Moksha can't open this zip. It may be damaged or protected with a password.")
        } catch (error: IOException) {
            scan.delete()
            throw error
        }
        if (entries == 0) {
            scan.delete()
            throw Problem("Moksha can't open this zip. It may be damaged or protected with a password.")
        }
        pair(scan, files)
        return scan
    }

    /** No `..`, no absolute path, no `__MACOSX`, no dotfile or dot folder, no nested zip. */
    private fun safe(name: String, parts: Array<String>): Boolean {
        if (name.startsWith("/") || name.contains("\u0000")) return false
        for (part in parts) {
            if (part.isEmpty() || part == ".." || part.startsWith(".") || part == "__MACOSX") return false
        }
        return !name.lowercase().endsWith(".zip")
    }

    /**
     * The folder a file at `parts` sits in when it is one of the places a build can be:
     * "" (top), "published", "x" or "x/published". Null for anywhere else.
    */
    private fun place(parts: Array<String>): String? {
        if (parts.size == 1) return ""
        if (parts.size == 2) return parts[0]
        if (parts.size == 3 && parts[1] == "published") return parts[0] + "/published"
        return null
    }

    // -----------------------------------------------------------------------------------------
    // Folder
    /** Lists a picked folder (a document tree), copying out the bundles and release records. */
    @Throws(IOException::class)
    fun folder(
        resolver: ContentResolver,
        tree: Uri?,
        scratchParent: File?,
        maxBundleBytes: Long
    ): Scan {
        val scan = Scan(scratch(scratchParent))
        val files: MutableMap<String, File> = LinkedHashMap<String, File>()
        val copied = longArrayOf(0)
        val listed = intArrayOf(0)
        try {
            val root = DocumentsContract.getTreeDocumentId(tree)
            for (child in children(resolver, tree, root, listed)) {
                if (child.directory) {
                    collect(
                        resolver,
                        tree,
                        child.id,
                        child.name,
                        scan,
                        files,
                        copied,
                        listed,
                        maxBundleBytes,
                        true
                    )
                } else {
                    take(resolver, tree, child, "", scan, files, copied, maxBundleBytes)
                }
            }
        } catch (error: IOException) {
            scan.delete()
            throw error
        } catch (error: SecurityException) {
            scan.delete()
            throw Problem("Moksha can't read this folder. Choose it again.")
        } catch (error: RuntimeException) {
            scan.delete()
            throw IOException(error.message, error)
        }
        pair(scan, files)
        return scan
    }

    /** Takes the build files in one folder ("published", "x" or "x/published") and, one level down, its published folder. */
    @Throws(IOException::class)
    private fun collect(
        resolver: ContentResolver,
        tree: Uri?,
        id: String?,
        place: String,
        scan: Scan,
        files: MutableMap<String, File>,
        copied: LongArray,
        listed: IntArray,
        maxBundleBytes: Long,
        descend: Boolean
    ) {
        for (child in children(resolver, tree, id, listed)) {
            if (child.directory) {
                if (descend && child.name == "published" && (place != "published")) {
                    collect(
                        resolver,
                        tree,
                        child.id,
                        place + "/published",
                        scan,
                        files,
                        copied,
                        listed,
                        maxBundleBytes,
                        false
                    )
                }
            } else {
                take(resolver, tree, child, place, scan, files, copied, maxBundleBytes)
            }
        }
    }

    @Throws(IOException::class)
    private fun take(
        resolver: ContentResolver,
        tree: Uri?,
        child: Child,
        place: String,
        scan: Scan,
        files: MutableMap<String, File>,
        copied: LongArray,
        maxBundleBytes: Long
    ) {
        if (child.name == "applet.json" && !place.endsWith("published")) scan.source = true
        if (!BUNDLE.matcher(child.name).matches() && !RELEASE.matcher(child.name).matches()) return
        val target = File(scan.scratch, UUID.randomUUID().toString())
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id)
        resolver.openInputStream(uri).use { input ->
            FileOutputStream(target).use { output ->
                if (input == null) throw IOException("Cannot open " + child.name)
                val buffer = ByteArray(65536)
                var size: Long = 0
                var count: Int
                while ((input.read(buffer).also { count = it }) != -1) {
                    size += count.toLong()
                    copied[0] += count.toLong()
                    if (size > maxBundleBytes || copied[0] > MAX_UNCOMPRESSED) {
                        throw Problem("The applet files in this folder are too large. Moksha opens up to 50 MB.")
                    }
                    output.write(buffer, 0, count)
                }
            }
        }
        files.put(if (place.isEmpty()) child.name else place + "/" + child.name, target)
    }

    /** A folder's children, without dotfiles, `__MACOSX` and zips. Counts toward [.MAX_ENTRIES]. */
    @Throws(IOException::class)
    private fun children(
        resolver: ContentResolver,
        tree: Uri?,
        parent: String?,
        listed: IntArray
    ): MutableList<Child> {
        val result: MutableList<Child> = ArrayList<Child>()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf<String?>(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        resolver.query(uri, columns, null, null, null).use { cursor ->
            if (cursor == null) throw Problem("Moksha can't read this folder. Choose it again.")
            while (cursor.moveToNext()) {
                if (++listed[0] > MAX_ENTRIES) throw Problem("This folder has too many files. Choose the applet's folder or its published folder.")
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val mime = cursor.getString(2)
                if (id == null || name == null || name.startsWith(".") || name == "__MACOSX") continue
                if (name.lowercase().endsWith(".zip")) continue
                result.add(Child(id, name, DocumentsContract.Document.MIME_TYPE_DIR == mime))
            }
        }
        return result
    }

    // -----------------------------------------------------------------------------------------
    // Pairing
    /**
     * Pairs each bundle with the release record of the same id in its folder. An id found in more
     * than one place keeps the first by preference: published, the top, then one folder down.
    */
    private fun pair(scan: Scan, files: MutableMap<String, File>) {
        val byId: MutableMap<String, Found> = LinkedHashMap<String, Found>()
        for (entry in files.entries) {
            val path: String = entry.key
            val slash = path.lastIndexOf('/')
            val place = if (slash < 0) "" else path.substring(0, slash)
            val name = path.substring(slash + 1)
            val bundle = BUNDLE.matcher(name)
            if (!bundle.matches()) continue
            val id = bundle.group(1) ?: continue
            val release =
                files.get((if (place.isEmpty()) "" else place + "/") + "applet-" + id + ".release.json")
            val found = AppletArchive.Found(id, place, entry.value, release)
            val before = byId.get(id)
            if (before == null || rank(place) < rank(before.place)) byId.put(id, found)
        }
        scan.applets.addAll(byId.values)
    }

    private fun rank(place: String): Int {
        if (place == "published") return 0
        if (place.isEmpty()) return 1
        if (place.endsWith("/published")) return 2
        return 3
    }

    // -----------------------------------------------------------------------------------------
    // Files
    @Throws(IOException::class)
    private fun scratch(parent: File?): File {
        val folder = File(parent, "applet-scan-" + UUID.randomUUID())
        if (!folder.mkdirs()) throw IOException("Cannot create " + folder)
        return folder
    }

    fun deleteTree(file: File?) {
        if (file == null) return
        val children = file.listFiles()
        if (children != null) for (child in children) deleteTree(child)
        if (!file.delete() && file.exists()) file.deleteOnExit()
    }

    /** A problem the user reads as it is. */
    internal class Problem(message: String?) : IOException(message)

    /** One applet found: its id, where it was ("published", "my-applet/published", "" for the top) and its files. */
    internal class Found(
        val id: String, val place: String, val bundle: File,
        /** Null when the build has no release record next to it. */
        val release: File?
    ) {
        /** "hn-bookmarks" or "hn-bookmarks in my-applet/published". */
        fun label(): String? {
            return if (place.isEmpty()) id else id + " in " + place
        }
    }

    /** What a scan copied out: the applets, and the scratch folder to delete once done. */
    internal class Scan(val scratch: File) {
        val applets: MutableList<Found> = ArrayList<Found>()
        var source: Boolean = false

        fun delete() {
            deleteTree(scratch)
        }
    }

    private class Child(val id: String, val name: String, val directory: Boolean)

    /** Counts the compressed bytes read, for the compression ratio. */
    private class Counting(input: InputStream?) : FilterInputStream(input) {
        var count: Long = 0

        @Throws(IOException::class)
        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count++
            return value
        }

        @Throws(IOException::class)
        override fun read(buffer: ByteArray?, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) count += read.toLong()
            return read
        }

        @Throws(IOException::class)
        override fun skip(n: Long): Long {
            val skipped = super.skip(n)
            if (skipped > 0) count += skipped
            return skipped
        }
    }
}
