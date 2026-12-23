package computer.nirvana.moksha

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Reads untrusted document providers on the fetch worker. The host still reviews each build. */
internal class AppletImports(private val runtime: MokshaRuntime) {
    private val resolver: ContentResolver = runtime.app.contentResolver
    private val directory = runtime.fetcher.directory()

    sealed interface Result
    class Pick(val scan: AppletArchive.Scan) : Result
    class Ready(val file: File, val release: String?) : Result

    fun read(uris: List<Uri>, folder: Boolean): Result {
        require(uris.all { it.scheme == "content" }) { "Moksha opens only files shared by another app" }
        val single = uris.singleOrNull()
        if (single != null && (folder || isZip(single))) {
            val scan = if (folder) AppletArchive.folder(resolver, single, runtime.app.cacheDir, BUNDLE_LIMIT)
                else open(single).use { AppletArchive.zip(it, runtime.app.cacheDir) }
            if (scan.applets.isEmpty()) {
                scan.delete()
                val kind = if (folder) "folder" else "zip"
                throw IOException(if (scan.source) AppletArchive.SOURCE_ONLY else "No applet found in this $kind.")
            }
            return if (scan.applets.size == 1) select(scan, 0) else Pick(scan)
        }
        val (records, bundles) = uris.partition { name(it)?.endsWith(".release.json") == true }
        require(records.size <= 1) { "Pick one release record" }
        require(bundles.isNotEmpty()) { "Pick the applet's .bundle.json file" }
        require(bundles.size == 1) { "Pick one applet bundle at a time" }
        val release = records.firstOrNull()?.let { open(it).use(::readRecord) }
        return open(bundles.single()).use { stage(it, release) }
    }

    fun select(scan: AppletArchive.Scan, index: Int): Ready = try {
        val choice = scan.applets[index]
        val release = choice.release?.inputStream()?.use(::readRecord)
        choice.bundle.inputStream().use { stage(it, release) }
    } finally {
        scan.delete()
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("Cannot open the file")

    private fun readRecord(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        Fetcher.copy(input, bytes, 1024L * 1024)
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun stage(input: InputStream, release: String?): Ready {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create the import folder")
        val bundle = File(directory, "file-${UUID.randomUUID()}.bundle.json")
        val part = File(directory, "${bundle.name}.part")
        try {
            part.outputStream().use { Fetcher.copy(input, it, BUNDLE_LIMIT) }
            if (!part.renameTo(bundle)) throw IOException("Cannot save the file")
            return Ready(bundle, release)
        } finally {
            if (part.exists() && !part.delete()) part.deleteOnExit()
        }
    }

    private fun isZip(uri: Uri): Boolean {
        if (name(uri)?.endsWith(".zip", ignoreCase = true) == true) return true
        val type = try { resolver.getType(uri) } catch (_: RuntimeException) { null }
        return type == "application/zip" || type == "application/x-zip-compressed"
    }

    private fun name(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment
    } catch (_: RuntimeException) {
        uri.lastPathSegment
    }

    private companion object { const val BUNDLE_LIMIT = 64L * 1024 * 1024 }
}
