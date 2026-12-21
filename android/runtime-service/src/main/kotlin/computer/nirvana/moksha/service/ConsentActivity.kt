package computer.nirvana.moksha.service

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
                val dialog = AlertDialog.Builder(this)
                    .setTitle("Allow this app to use Moksha Runtime?")
                    .setMessage("$name can process its own website data in Moksha Runtime. Other apps’ sign-ins stay separate. You can revoke access in Moksha Runtime.")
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

class AccessActivity : Activity() {
    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val grants = Grants(this)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val names = grants.packages()
        panel.addView(TextView(this).apply {
            text = if (names.isEmpty()) "No apps have access" else "Apps with runtime access"
            textSize = 20f
            setPadding(32, 32, 32, 32)
        })
        for (name in names) panel.addView(Button(this).apply {
            text = getString(R.string.revoke, name)
            filterTouchesWhenObscured = true
            setOnClickListener {
                grants.revoke(name)
                refresh()
            }
        })
        setContentView(ScrollView(this).apply { addView(panel) })
    }
}
