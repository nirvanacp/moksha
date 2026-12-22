package computer.nirvana.moksha.runtime

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.FileNotFoundException

/** Enforce expiry even if Android killed the process that scheduled cleanup. */
class DiagnosticProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        val file = java.io.File(DebugRuns.shares(checkNotNull(context)), name)
        if (mode != "r" || !name.matches(Regex("[0-9a-f-]{73}\\.zip")) ||
            System.currentTimeMillis() - file.lastModified() !in 0 until DebugRuns.SHARE_MS)
            throw FileNotFoundException()
        return super.openFile(uri, mode) ?: throw FileNotFoundException()
    }
}
