package applet

import android.app.Application
import com.facebook.react.PackageList
import com.facebook.react.ReactApplication
import com.facebook.react.ReactNativeApplicationEntryPoint.loadReactNative
import com.facebook.react.defaults.DefaultReactHost.getDefaultReactHost

class MainApplication : Application(), ReactApplication {
    override val reactHost by lazy {
        getDefaultReactHost(applicationContext, PackageList(this).packages, useDevSupport = false)
    }
    override fun onCreate() {
        super.onCreate()
        // Gecko child processes do not own the applet UI.
        val process = if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
            else getSystemService(android.app.ActivityManager::class.java).runningAppProcesses
                ?.find { it.pid == android.os.Process.myPid() }?.processName
        if (process == null || process == packageName) loadReactNative(this)
    }
}
