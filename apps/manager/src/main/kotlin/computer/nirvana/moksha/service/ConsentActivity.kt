package computer.nirvana.moksha.service

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import computer.nirvana.moksha.settings.Brand
import java.util.concurrent.Executors

/** Only a result launch identifies the calling package. No caller-provided display names. */
class ConsentActivity : Activity() {
    private var prompt: AlertDialog? = null
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        val name = callingPackage ?: return finish()
        val nonce = runCatching { intent.getStringExtra("nonce") }.getOrNull() ?: return finish()
        val manifest = runCatching { intent.getStringExtra("manifest") }.getOrNull() ?: return finish()
        worker.execute {
            val grant = runCatching {
                val owner = Installation.resolve(packageManager, packageManager.getPackageUid(name, 0))
                require(owner.name == name)
                Grant(owner, nonce, manifest).also { it.configuration(this) }
            }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (grant == null) return@runOnUiThread finish()
                val dialog = Brand.dialog(this)
                    .setTitle("Allow this app to use Moksha?")
                    .setMessage("$name will use Moksha on this phone to process its own website data. Other apps’ sign-ins stay separate. You can revoke access in Moksha under Settings › Runtime.")
                    .setNegativeButton("Deny") { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .setPositiveButton("Allow") { _, _ ->
                        worker.execute {
                            val accepted = runCatching {
                                Installation.resolve(packageManager, grant.owner.uid) == grant.owner &&
                                    Grants(this).approve(grant)
                            }.getOrDefault(false)
                            runOnUiThread {
                                if (accepted) setResult(RESULT_OK)
                                finish()
                            }
                        }
                    }.show()
                prompt = dialog
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
            }
        }
    }

    override fun onDestroy() {
        prompt?.dismiss()
        worker.shutdown()
        super.onDestroy()
    }
}
