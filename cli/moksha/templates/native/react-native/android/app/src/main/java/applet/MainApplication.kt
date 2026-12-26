package applet

import android.app.Application
import com.facebook.react.BaseReactPackage
import com.facebook.react.PackageList
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider
import computer.nirvana.moksha.runtime.DebugControls
import com.facebook.react.ReactApplication
import com.facebook.react.ReactNativeApplicationEntryPoint.loadReactNative
import com.facebook.react.defaults.DefaultReactHost.getDefaultReactHost

class MainApplication : Application(), ReactApplication {
    override val reactHost by lazy {
        getDefaultReactHost(applicationContext, PackageList(this).packages + SettingsPackage(), useDevSupport = false)
    }
    override fun onCreate() {
        super.onCreate()
        loadReactNative(this)
    }
}

private class SettingsPackage : BaseReactPackage() {
    override fun getModule(name: String, context: ReactApplicationContext) =
        if (name == "AppletSettings") SettingsModule(context) else null

    override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
        mapOf("AppletSettings" to ReactModuleInfo("AppletSettings", SettingsModule::class.java.name,
            false, false, false, false))
    }
}

private class SettingsModule(private val context: ReactApplicationContext) : ReactContextBaseJavaModule(context) {
    override fun getName() = "AppletSettings"

    @ReactMethod fun open() {
        context.runOnUiQueueThread { context.currentActivity?.let { DebugControls.showSettings(it) } }
    }
}
