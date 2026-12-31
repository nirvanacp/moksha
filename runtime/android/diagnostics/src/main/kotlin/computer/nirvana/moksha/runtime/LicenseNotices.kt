package computer.nirvana.moksha.runtime

import java.io.InputStream
import java.io.IOException

internal fun licenseFiles(names: Array<String>): List<String> = names.filter { name ->
    name.endsWith(".txt", ignoreCase = true) && name.dropLast(4).isNotBlank() &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }
}.sortedWith(String.CASE_INSENSITIVE_ORDER)

// Show the entire notice or an error. Never present a shortened license as complete.
internal fun readNotice(open: () -> InputStream): String? = try {
    open().bufferedReader(Charsets.UTF_8).use { reader ->
        val text = StringBuilder()
        val buffer = CharArray(4096)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            if (text.length + count > 131072) return null
            text.append(buffer, 0, count)
        }
        text.toString().takeIf { it.isNotBlank() }
    }
} catch (_: IOException) {
    null
}
