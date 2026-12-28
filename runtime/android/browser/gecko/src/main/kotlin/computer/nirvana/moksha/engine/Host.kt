package computer.nirvana.moksha.engine

import android.app.Application
import android.app.Service
import android.content.ContentProvider
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ServiceInfo
import computer.nirvana.moksha.GeckoEngine
import org.mozilla.gecko.GeckoClipboardContentProvider

/** The applet process that this code was loaded into. */
internal object Host {
    lateinit var provider: Context
        private set
    lateinit var application: Context
        private set
    private lateinit var slots: Array<String>
    private lateinit var isolated: String

    /** GeckoView's helper services as Moksha declares them, each with a fixed place in the applet. */
    @Suppress("DEPRECATION")
    private val places: Map<String, String> by lazy {
        val declared = provider.packageManager.getPackageInfo(provider.packageName, PackageManager.GET_SERVICES)
            .services.orEmpty().filter { it.name.startsWith("org.mozilla.") }.sortedBy { it.name }
        val (apart, plain) = declared.partition { it.flags and ServiceInfo.FLAG_ISOLATED_PROCESS != 0 }
        check(plain.size <= slots.size) { "GeckoView declares ${plain.size} services. The applet has ${slots.size} places." }
        plain.mapIndexed { index, service -> service.name to slots[index] }.toMap() +
            apart.associate { it.name to isolated }
    }

    fun start(app: Application, provider: Context, slots: Array<String>, isolated: String, started: Int, resumed: Int) {
        this.provider = provider
        this.slots = slots
        this.isolated = isolated
        application = EngineContext(app, provider).applicationContext
        places
        ScreenCount(app, started, resumed)
        // Fails now rather than with a page on screen, while the applet can still choose WebView.
        GeckoEngine.runtime(application)
    }

    /** The applet's own service that stands in for one of GeckoView's, told which one to run. */
    fun translate(applet: Context, intent: Intent): Intent {
        val name = intent.component?.className ?: return intent
        val place = places[name] ?: return intent
        return Intent(intent).setClassName(applet.packageName, place).putExtra("moksha.service", name)
    }

    /** Runs in a helper process, which has no pages and never calls [start]. */
    fun service(stub: Service, provider: Context, name: String): Service {
        require(name.startsWith("org.mozilla."))
        val service = provider.classLoader.loadClass(name).getDeclaredConstructor().newInstance() as Service
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(service, EngineContext(stub, provider))
        return service
    }

    val clipboard: ContentProvider by lazy {
        GeckoClipboardContentProvider().apply {
            attachInfo(application, ProviderInfo().apply {
                authority = application.packageName + ".clipboard"
                grantUriPermissions = true
            })
        }
    }
}
