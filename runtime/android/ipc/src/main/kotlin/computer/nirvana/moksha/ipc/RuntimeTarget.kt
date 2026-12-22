package computer.nirvana.moksha.ipc

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/** Moksha hosts the shared renderer: Moksha (Dev) for developer builds, Moksha for releases.
 * The build specifies a public signing certificate digest. Never trust an
 * installed package merely because it occupies the expected package name. */
class RuntimeTarget(private val developer: Boolean, private val signer: String) {
    val name = "computer.nirvana.moksha" + if (developer) ".dev" else ""
    val label = if (developer) "Moksha (Dev)" else "Moksha"

    init { require(signer.matches(Regex("[a-f0-9]{64}"))) }

    @Suppress("DEPRECATION")
    fun verify(pm: PackageManager): Int {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val info = pm.getPackageInfo(name, flags)
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else info.signatures
        val certificate = signatures?.singleOrNull() ?: throw SecurityException("Ambiguous runtime signer")
        val actual = MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).hex()
        if (signer != actual || info.sharedUserId != null) throw SecurityException("Untrusted runtime")
        return requireNotNull(info.applicationInfo).uid
    }

    fun service() = component("RendererService")

    fun consent(context: Context, manifest: String): Intent {
        verify(context.packageManager)
        return component("ConsentActivity").putExtra("nonce", nonce(context)).putExtra("manifest", manifest)
    }

    private fun component(type: String) = Intent().setClassName(name, "computer.nirvana.moksha.service.$type")

    companion object {
        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        @Synchronized fun nonce(context: Context): String {
            val file = File(context.noBackupFilesDir, "moksha-installation")
            if (!file.exists()) {
                val temporary = File.createTempFile("installation", ".tmp", context.noBackupFilesDir)
                try {
                    temporary.writeBytes(ByteArray(16).also { SecureRandom().nextBytes(it) })
                    android.system.Os.rename(temporary.path, file.path)
                } finally { temporary.delete() }
            }
            require(file.length() == 16L)
            return file.readBytes().hex()
        }
    }
}
