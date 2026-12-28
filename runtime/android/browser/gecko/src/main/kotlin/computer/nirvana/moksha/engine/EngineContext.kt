package computer.nirvana.moksha.engine

import android.content.ComponentCallbacks
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.view.LayoutInflater
import java.util.concurrent.Executor

/** Code, resources and native libraries come from Moksha. Identity, data and services stay the applet's. */
internal class EngineContext(private val applet: Context, private val provider: Context) : ContextWrapper(applet) {
    private val info = ApplicationInfo(applet.applicationInfo).apply {
        val moksha = provider.applicationInfo
        sourceDir = moksha.sourceDir
        publicSourceDir = moksha.publicSourceDir
        splitSourceDirs = moksha.splitSourceDirs
        splitPublicSourceDirs = moksha.splitPublicSourceDirs
        nativeLibraryDir = moksha.nativeLibraryDir
    }
    /** Absent only while a helper process creates its application. */
    private val real = applet.applicationContext ?: applet
    private val application by lazy { if (real === applet) this else EngineContext(real, provider) }
    private val look by lazy {
        val night = provider.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        provider.resources.newTheme().apply {
            applyStyle(if (night) android.R.style.Theme_Material_NoActionBar
                else android.R.style.Theme_Material_Light_NoActionBar, true)
        }
    }

    override fun getApplicationContext(): Context = application
    override fun getApplicationInfo() = info
    override fun getPackageResourcePath(): String = provider.packageResourcePath
    override fun getPackageCodePath(): String = provider.packageCodePath
    override fun getClassLoader(): ClassLoader = provider.classLoader
    override fun getResources(): Resources = provider.resources
    override fun getAssets() = provider.assets
    override fun getTheme(): Resources.Theme = look
    override fun getSystemService(name: String): Any? {
        val service = super.getSystemService(name)
        return if (service is LayoutInflater) service.cloneInContext(this) else service
    }

    // A wrapper passes these to getApplicationContext, which is a wrapper itself on newer Android.
    override fun registerComponentCallbacks(callback: ComponentCallbacks) = real.registerComponentCallbacks(callback)
    override fun unregisterComponentCallbacks(callback: ComponentCallbacks) = real.unregisterComponentCallbacks(callback)

    /**
     * GeckoView counts its helper services in the manifest of its own package, which is Moksha's. Only
     * that class asks for it. Everything else needs the applet's name, which Android checks against the
     * process that uses it.
     */
    override fun getPackageName(): String {
        val asked = applet === real && Throwable().stackTrace.let { trace ->
            (1..minOf(3, trace.lastIndex)).any { trace[it].className == SERVICE_UTILS }
        }
        return if (asked) provider.packageName else super.getPackageName()
    }

    override fun bindService(service: Intent, connection: ServiceConnection, flags: Int) =
        super.bindService(Host.translate(applet, service), connection, flags)
    override fun bindService(service: Intent, flags: Int, executor: Executor, connection: ServiceConnection) =
        super.bindService(Host.translate(applet, service), flags, executor, connection)
    override fun bindIsolatedService(service: Intent, flags: Int, instance: String, executor: Executor,
                                     connection: ServiceConnection) =
        super.bindIsolatedService(Host.translate(applet, service), flags, instance, executor, connection)

    private companion object {
        /** The class is not public. Its services go missing at once when a GeckoView update renames it. */
        const val SERVICE_UTILS = "org.mozilla.gecko.process.ServiceUtils"
    }
}
