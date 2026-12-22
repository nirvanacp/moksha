package computer.nirvana.moksha.probe.client

import android.app.Service
import android.content.*
import android.os.*

/** Forward fixture messages from the second installation using its own UID and return binder. */
class PeerProbe : Service(), ServiceConnection {
    private var target: Messenger? = null
    private var pending: Message? = null
    private var caller: Messenger? = null
    private val back = Messenger(Handler(Looper.getMainLooper()) {
        caller?.send(Message.obtain(it))
        true
    })
    private val inbox = Messenger(Handler(Looper.getMainLooper()) {
        if (it.what == 9) android.os.Process.killProcess(android.os.Process.myPid())
        caller = it.replyTo
        check(pending == null && it.what in 1..3)
        pending = Message.obtain(it).apply { replyTo = back }
        forward()
        true
    })
    private fun forward() {
        val remote = target ?: return
        val request = pending ?: return
        pending = null
        remote.send(request)
    }
    override fun onBind(intent: Intent): IBinder {
        check(bindService(Intent().setClassName("computer.nirvana.moksha.probe.service.dev",
            "computer.nirvana.moksha.probe.service.CoreProbe"), this, Context.BIND_AUTO_CREATE))
        return inbox.binder
    }
    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        target = Messenger(binder)
        forward()
    }
    override fun onServiceDisconnected(name: ComponentName) { target = null }
    override fun onDestroy() {
        unbindService(this)
        super.onDestroy()
    }
}
