package computer.nirvana.moksha

import android.content.Context
import android.content.pm.PackageManager.NameNotFoundException
import computer.nirvana.moksha.legacy.LegacyNames
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files as NioFiles
import java.util.function.Predicate
import kotlin.math.min

/**
 * The shell's file IO. The host owns `files/applets/`; the shell only reads manifests from it
 * and moves files into `LegacyNames.IMPORT_DIRECTORY`, where the retired CLI also writes, and
 * `files/moksha-bundled/`, where it stages the APK's applets.
 */
internal class Files(private val context: Context) {
    private val imports: File
    private val bundled: File

    init {
        imports = File(context.getFilesDir(), LegacyNames.IMPORT_DIRECTORY)
        bundled = File(context.getFilesDir(), BUNDLED_DIRECTORY)
    }

    fun importDirectory(): File {
        return imports
    }

    /** Bundle files to hand to the host, oldest first. */
    fun bundleImports(): MutableList<File> {
        return Companion.list(
            imports,
            Predicate { name: String -> Companion.isBundle(name) })
    }

    /** Staged APK applets to hand to the host, oldest first. */
    fun bundledImports(): MutableList<File> {
        return Companion.list(
            bundled,
            Predicate { name: String -> Companion.isBundle(name) })
    }

    /** Service credential records, handled by [ServiceClient]. */
    fun serviceImports(): MutableList<File> {
        return list(
            imports,
            Predicate { name: String ->
                name.startsWith("service-") && name.endsWith(".json") && !name.endsWith(".receipt.json")
            })
    }

    /** `moksha applet dev cookies` imports, which debug builds take. */
    fun cookieImports(): MutableList<File> {
        return list(
            imports,
            Predicate { name: String ->
                name.startsWith("cookies-") && name.endsWith(".json") && !name.endsWith(".receipt.json")
            })
    }

    @Throws(IOException::class)
    fun read(file: File, maxBytes: Long): String {
        if (file.length() > min(
                maxBytes,
                IMPORT_MAX_BYTES
            )
        ) throw IOException(file.getName() + " is too large")
        return String(NioFiles.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
    }

    /** Writes `<name>.receipt.json` next to an import the shell handled itself. </name> */
    fun receipt(source: File, receipt: JSONObject) {
        val name = source.getName().replaceFirst("\\.json$".toRegex(), "") + ".receipt.json"
        try {
            writeAtomic(File(imports, name), receipt.toString().toByteArray(StandardCharsets.UTF_8))
        } catch (ignored: IOException) { /* The CLI times out instead. */
        }
    }

    /**
     * Copies the APK's bundled applets, with their release records, into the bundled directory once
     * per APK install or update. The host installs them like an import.
    */
    @Throws(IOException::class)
    fun stageBundledApplets() {
        val installed: Long
        try {
            installed = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).lastUpdateTime
        } catch (error: NameNotFoundException) {
            throw IOException(error)
        }
        val state = context.getSharedPreferences("moksha-shell", Context.MODE_PRIVATE)
        if (state.getLong("bundledInstall", 0) == installed) return
        val names = context.getAssets().list(BUNDLED_ASSETS)
        for (name in names.orEmpty()) {
            if (!Companion.isBundle(name) && !(name.startsWith("applet-") && name.endsWith(".release.json"))) continue
            context.getAssets().open(BUNDLED_ASSETS + "/" + name).use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(65536)
                var count: Int
                while ((input.read(buffer).also { count = it }) != -1) {
                    bytes.write(buffer, 0, count)
                }
                writeAtomic(File(bundled, name), bytes.toByteArray())
            }
        }
        if (!state.edit().putLong("bundledInstall", installed)
                .commit()
        ) throw IOException("Could not record bundled install")
    }

    /** Service ids the installed applet declares in `capabilities.services`, read from the host's copy of its bundle. */
    fun declaredServices(appletId: String): MutableList<String?> {
        val ids: MutableList<String?> = ArrayList<String?>()
        try {
            val root = File(context.getFilesDir(), "applets")
            val index = JSONArray(read(File(root, "index.json"), (1024 * 1024).toLong()))
            for (i in 0..<index.length()) {
                val entry = index.getJSONObject(i)
                if (appletId != entry.getString("appletId")) continue
                val bundle = File(root, appletId + "/" + entry.getLong("revision") + "/bundle.json")
                val manifest =
                    JSONObject(read(bundle, (1024 * 1024).toLong())).getJSONObject("manifest")
                val services = manifest.getJSONObject("capabilities").optJSONArray("services")
                var j = 0
                while (services != null && j < services.length()) {
                    ids.add(services.getJSONObject(j).getString("id"))
                    j++
                }
            }
        } catch (ignored: IOException) { /* Not installed or unreadable: nothing declared. */
        } catch (ignored: JSONException) {
        }
        return ids
    }

    companion object {
        const val BUNDLED_ASSETS: String = "bundles"
        const val BUNDLED_DIRECTORY: String = "moksha-bundled"
        private val IMPORT_MAX_BYTES = 64L * 1024 * 1024

        /** `applet-<id>.release.json` beside a bundle, or null. </id> */
        @JvmStatic
        fun releaseRecord(bundle: File): File {
            return File(
                bundle.getParentFile(),
                bundle.getName().replaceFirst("\\.bundle\\.json$".toRegex(), ".release.json")
            )
        }

        private fun isBundle(name: String): Boolean {
            return name.startsWith("applet-") && name.endsWith(".bundle.json")
        }

        private fun list(directory: File, accept: Predicate<String>): MutableList<File> {
            return directory.listFiles { file -> file.isFile && accept.test(file.name) }
                .orEmpty().sortedBy { it.lastModified() }.toMutableList()
        }

        /** Bytes in the files under `file`, following no links. */
        @JvmStatic
        fun size(file: File): Long {
            if (NioFiles.isSymbolicLink(file.toPath())) return 0
            if (!file.isDirectory()) return file.length()
            var total: Long = 0
            for (child in file.listFiles().orEmpty()) total += size(child)
            return total
        }

        @Throws(IOException::class)
        @JvmStatic
        fun writeAtomic(target: File, bytes: ByteArray?) {
            val directory = target.getParentFile()
            if (directory != null && !directory.isDirectory() && !directory.mkdirs()) throw IOException(
                "Cannot create " + directory
            )
            val temporary = File(directory, "." + target.getName() + ".tmp")
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.getFD().sync()
            }
            if (!temporary.renameTo(target)) throw IOException("Cannot replace " + target)
        }
    }
}
