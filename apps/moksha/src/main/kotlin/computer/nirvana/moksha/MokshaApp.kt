package computer.nirvana.moksha

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.Process
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.legacy.LegacyStorage
import computer.nirvana.moksha.settings.Brand

internal class MokshaApp : Application() {
    private var processRuntime: MokshaRuntime? = null

    companion object {
        @JvmStatic fun runtime(context: Context): MokshaRuntime {
            check(Looper.myLooper() == Looper.getMainLooper())
            val app = context.applicationContext as MokshaApp
            return app.processRuntime ?: MokshaRuntime(app).also { app.processRuntime = it }
        }
    }

    override fun onCreate() {
        Perf.span("application").use {
            super.onCreate()
            // Gecko child processes must never open the main WebView data directory or move saved data.
            val main = packageName == processName()
            if (main) LegacyStorage.migrate(this, ServiceClient::decrypt, ServiceClient::encrypt)
            if (Perf.earlyStart() && Build.VERSION.SDK_INT >= 28 && main) {
                Thread({
                    try {
                        NativeBridge.load()
                    } catch (_: LinkageError) {
                        // ensureStarted reports the failure to the window.
                    }
                }, "moksha-native-load").start()
            }
            Brand.init(this)
            Accounts.init(this)
        }
    }

    private fun processName(): String? = if (Build.VERSION.SDK_INT >= 28) getProcessName() else
        getSystemService(ActivityManager::class.java).runningAppProcesses?.find { it.pid == Process.myPid() }?.processName

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        processRuntime?.trimMemory(level)
    }
}
