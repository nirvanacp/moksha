package computer.nirvana.moksha.runtime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.ipc.ChannelFailure
import computer.nirvana.moksha.ipc.RuntimeChannel
import computer.nirvana.moksha.ipc.RuntimeTarget
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Only startup is retried. A window with an in-flight operation is never replayed. */
internal class SharedOpening(
    private val activity: Activity,
    private val target: RuntimeTarget,
    private val hash: String,
    private val slot: String,
    private val create: (RemoteRenderer) -> EmbeddedRuntime.Window,
    private val assets: EmbeddedAssets,
) : CompletableFuture<RuntimeWindow>(), InteractiveOpening {
    private val main = Handler(Looper.getMainLooper())
    private var opening: CompletableFuture<RuntimeChannel>? = null
    private var launcher: ActivityResultLauncher<Intent>? = null
    private var dialog: AlertDialog? = null
    private var requested = false
    override var lastResumeUptime = android.os.SystemClock.uptimeMillis()
        private set
    override var waitingForUser = false
        private set

    fun start(): SharedOpening {
        whenComplete { _, failure ->
            main.post {
                dialog?.dismiss()
                launcher?.unregister()
                if (failure != null) opening?.cancel(false)
                opening = null
            }
        }
        connect()
        return this
    }

    private fun active() = !isDone && !activity.isDestroyed && !activity.isFinishing

    private fun connect() {
        lastResumeUptime = android.os.SystemClock.uptimeMillis()
        waitingForUser = false
        if (!active()) return fail(FailureCode.contextReplaced)
        var window: EmbeddedRuntime.Window? = null
        var retired = false
        val future = RuntimeChannel.open(activity, target, hash, slot) {
            main.post {
                retired = true
                window?.close()
                window = null
            }
        }
        opening = future
        future.whenComplete { channel, cause ->
            main.post {
                if (!active() || opening !== future) {
                    channel?.close()
                    fail(FailureCode.contextReplaced)
                } else if (cause != null) {
                    when ((cause as? ChannelFailure)?.reason) {
                        "permissionDenied" -> consent()
                        "incompatible" -> recover("Check for updates to this app and Moksha Runtime.", FailureCode.incompatible)
                        "untrusted" -> recover("The installed runtime has an unexpected signature. Access is blocked.", FailureCode.permissionDenied)
                        "unavailable" -> recover("Install Moksha Runtime to use this Lite app.", FailureCode.unavailable)
                        else -> recover("Could not connect to Moksha Runtime.", FailureCode.serviceFailure)
                    }
                } else if (retired) {
                    channel.close()
                    fail(FailureCode.contextReplaced)
                } else try {
                    val remote = object : RemoteRenderer {
                        private fun translate(result: CompletableFuture<String>) = result.exceptionally { error ->
                            val reason = (error as? ChannelFailure)?.reason
                            val code = FailureCode.entries.firstOrNull { it.name == reason } ?: FailureCode.serviceFailure
                            throw ProviderFailure(code, error)
                        }
                        override fun request(frame: String, timeout: Long) = translate(channel.request(frame, timeout))
                        override fun browser(context: String, message: String) = translate(channel.browser(context, message))
                        override fun invalidate(context: String, message: String) = channel.invalidate(context, message)
                        override fun abort(error: Throwable) = channel.abort(
                            (error as? ChannelFailure)?.reason ?: "disconnected")
                        override fun close() = channel.close()
                    }
                    val attached = create(remote)
                    window = attached
                    if (!complete(Attached(assets, attached))) attached.close()
                } catch (error: Throwable) {
                    channel.close()
                    completeExceptionally(error)
                }
            }
        }
    }

    private fun consent() {
        val owner = activity as? ActivityResultRegistryOwner ?: return fail(FailureCode.permissionDenied)
        if (requested) return fail(FailureCode.permissionDenied)
        requested = true
        waitingForUser = true
        CompletableFuture.supplyAsync { target.consent(activity.applicationContext, hash) }.whenComplete { intent, error ->
            main.post {
                if (!active() || error != null) return@post fail(FailureCode.permissionDenied)
                try {
                    launcher = owner.activityResultRegistry.register("moksha-" + UUID.randomUUID(),
                        ActivityResultContracts.StartActivityForResult()) { reply ->
                        launcher?.unregister()
                        launcher = null
                        if (reply.resultCode == Activity.RESULT_OK) connect() else fail(FailureCode.permissionDenied)
                    }
                    launcher!!.launch(intent)
                } catch (_: Exception) { fail(FailureCode.permissionDenied) }
            }
        }
    }

    private fun recover(message: String, code: FailureCode) {
        waitingForUser = true
        val prompt = AlertDialog.Builder(activity)
            .setTitle("Moksha Runtime").setMessage(message)
            .setNegativeButton("Cancel") { _, _ -> fail(code) }
            .setOnCancelListener { fail(code) }
            .setPositiveButton("Retry") { _, _ -> connect() }
            .setNeutralButton("Downloads", null).show()
        dialog = prompt
        prompt.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val link = Uri.parse("https://github.com/nirvanacp/moksha/releases")
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, link)) }
                .onFailure { prompt.setMessage("$message\n$link") }
        }
    }

    private fun fail(code: FailureCode) { completeExceptionally(ProviderFailure(code)) }
}
