package computer.nirvana.moksha.probe.client

import android.content.*
import android.os.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.ipc.RuntimeTarget
import computer.nirvana.moksha.ipc.RuntimeChannel
import computer.nirvana.moksha.ipc.ChannelFailure
import computer.nirvana.moksha.ipc.Wire
import java.security.MessageDigest
import java.util.concurrent.*
import org.json.JSONObject
import org.junit.Test

class EnrollmentTest {
    private val runtime = "computer.nirvana.moksha.runtime.dev"
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val replies = LinkedBlockingQueue<Wire.Frame>()
    private val connected = CompletableFuture<IBinder>()
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { connected.complete(binder) }
        override fun onServiceDisconnected(name: ComponentName) { error("Disconnected") }
    }
    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            check(code == Wire.RESULT)
            check(getCallingUid() == context.packageManager.getPackageUid(runtime, 0))
            val (owner, frame) = Wire.decode(data)
            check(owner == connected.get())
            return replies.offer(frame)
        }
    }

    private fun screen(name: String) = Intent().setClassName(runtime, "computer.nirvana.moksha.service.$name")

    private fun click(label: String) {
        val end = SystemClock.elapsedRealtime() + 8000
        while (SystemClock.elapsedRealtime() < end) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root?.packageName == runtime) {
                val node = root.findAccessibilityNodeInfosByText(label).singleOrNull {
                    it.text.toString().equals(label, ignoreCase = true) && it.isClickable
                }
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            SystemClock.sleep(100)
        }
        error("Runtime control not found: $label")
    }

    @Test fun consentAndRevocation() {
        val nonce = RuntimeTarget.nonce(context)
        @Suppress("DEPRECATION")
        val signature = context.packageManager.getPackageInfo(runtime,
            android.content.pm.PackageManager.GET_SIGNATURES).signatures!!.single()
        val pin = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        val target = RuntimeTarget(true, pin)
        val manifest = context.assets.open("moksha.json").use { it.readBytes() }
        val hash = MessageDigest.getInstance("SHA-256").digest(manifest).joinToString("") { "%02x".format(it) }
        val hello = "${Wire.VERSION}|$nonce|$hash"
        check(context.packageManager.checkSignatures(context.packageName, runtime) ==
            android.content.pm.PackageManager.SIGNATURE_NO_MATCH)
        fun rejected(destination: RuntimeTarget, reason: String) {
            val open = RuntimeChannel.open(context, destination, hash, "denied") {}
            val failure = runCatching { open.get(8, TimeUnit.SECONDS) }.exceptionOrNull()
            check((failure?.cause as? ChannelFailure)?.reason == reason)
        }
        rejected(RuntimeTarget(true, "0".repeat(64)), "untrusted")
        rejected(target, "permissionDenied")
        ActivityScenario.launch(SurfaceActivity::class.java).use { scenario ->
            check(context.bindService(screen("RendererService"), connection, Context.BIND_AUTO_CREATE))
            try {
                val remote = connected.get(8, TimeUnit.SECONDS)
                var sequence = 0L
                var generation = ""
                fun call(action: Wire.Action, body: String): Wire.Frame {
                    Wire.send(remote, Wire.CALL, Wire.Frame(action, ++sequence,
                        SystemClock.elapsedRealtime() + 8000, generation, body = body), callback)
                    return checkNotNull(replies.poll(8, TimeUnit.SECONDS)).also { check(it.sequence == sequence) }
                }
                fun enroll(label: String) {
                    scenario.onActivity {
                        it.startActivityForResult(target.consent(context, hash), 23)
                    }
                    click(label)
                    val result = SurfaceActivity.results.poll(8, TimeUnit.SECONDS)
                    check(result == if (label == "Allow") android.app.Activity.RESULT_OK else android.app.Activity.RESULT_CANCELED)
                }
                check(call(Wire.Action.HELLO, hello).status == Wire.Status.permissionDenied)
                enroll("Deny")
                check(call(Wire.Action.HELLO, hello).status == Wire.Status.permissionDenied)
                enroll("Allow")
                generation = call(Wire.Action.HELLO, hello).generation
                check(generation.isNotEmpty())
                check(call(Wire.Action.OPEN, "primary").body == "ready")
                val response = call(Wire.Action.REQUEST, CoreTest.OPEN.padEnd(64000))
                check(JSONObject(response.body).getJSONObject("body").getString("session").isNotEmpty())
                val retired = CompletableFuture<String>()
                val channel = RuntimeChannel.open(context, target, hash, "second") { retired.complete(it) }
                    .get(8, TimeUnit.SECONDS)
                try {
                    val other = JSONObject(channel.request(CoreTest.OPEN).get(8, TimeUnit.SECONDS))
                    check(other.getJSONObject("body").getString("session") !=
                        JSONObject(response.body).getJSONObject("body").getString("session"))
                    check(!JSONObject(channel.browser("main", """{"kind":"binding"}""")
                        .get(8, TimeUnit.SECONDS)).has("transportError"))
                    scenario.onActivity { it.startActivity(screen("AccessActivity")) }
                    click("Revoke access for " + context.packageName)
                    check(retired.get(8, TimeUnit.SECONDS) == "permissionDenied")
                    check(channel.request(CoreTest.OPEN).isCompletedExceptionally)
                } finally { channel.close() }
                val revoked = checkNotNull(replies.poll(8, TimeUnit.SECONDS))
                check(revoked.action == Wire.Action.CLOSE && revoked.status == Wire.Status.permissionDenied)
                check(call(Wire.Action.REQUEST, CoreTest.OPEN).status == Wire.Status.contextReplaced)
                generation = ""
                check(call(Wire.Action.HELLO, hello).status == Wire.Status.permissionDenied)
            } finally {
                context.unbindService(connection)
            }
        }
    }
}
