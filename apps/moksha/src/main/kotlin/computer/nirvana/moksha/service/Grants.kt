package computer.nirvana.moksha.service

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserHandle
import java.security.MessageDigest

internal fun digest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Package names supplied by clients never identify a caller. Android assigns the UID. */
internal data class Installation(
    val uid: Int,
    val name: String,
    val certificate: String,
    val installed: Long,
) {
    companion object {
        @Suppress("DEPRECATION")
        fun resolve(pm: PackageManager, uid: Int): Installation {
            require(UserHandle.getUserHandleForUid(uid) == android.os.Process.myUserHandle())
            val name = requireNotNull(pm.getPackagesForUid(uid)?.singleOrNull())
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                else PackageManager.GET_SIGNATURES
            val info = pm.getPackageInfo(name, flags)
            require(info.applicationInfo?.uid == uid && info.sharedUserId == null)
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
                else info.signatures
            val signer = requireNotNull(signatures?.singleOrNull())
            return Installation(uid, name, digest(signer.toByteArray()), info.firstInstallTime)
        }
    }
}

/** Exact manifest binding also invalidates a grant when origins or capabilities expand. */
internal data class Grant(val owner: Installation, val nonce: String, val manifest: String) {
    init {
        require(nonce.matches(Regex("[a-f0-9]{32}")))
        require(manifest.matches(Regex("[a-f0-9]{64}")))
    }

    val key: String get() = with(owner) {
        digest(listOf(uid, name, installed, certificate, nonce, manifest).joinToString("\n").toByteArray())
    }
}

internal class Grants(context: Context) {
    private val prefs = context.getSharedPreferences("enrolled", Context.MODE_PRIVATE)
    fun allowed(grant: Grant) = prefs.getString(grant.owner.name, null) == grant.key
    fun approve(grant: Grant) = prefs.edit().putString(grant.owner.name, grant.key).commit()
    fun revoke(name: String) = prefs.edit().remove(name).commit()
    fun packages() = prefs.all.keys.sorted()
}

internal fun Grant.configuration(context: Context): ByteArray {
    val assets = context.packageManager.getResourcesForApplication(owner.name).assets
    return assets.open("moksha.json").use { input ->
        val size = input.available()
        require(size in 1..computer.nirvana.moksha.contracts.Versions.MAX_BYTES)
        val bytes = ByteArray(size)
        java.io.DataInputStream(input).readFully(bytes)
        require(input.read() == -1 && digest(bytes) == manifest)
        bytes
    }
}

class RemovalReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != android.content.Intent.ACTION_PACKAGE_FULLY_REMOVED) return
        val name = intent.data?.schemeSpecificPart ?: return
        Grants(context).revoke(name)
    }
}
