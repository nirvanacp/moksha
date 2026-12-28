package computer.nirvana.moksha.engine

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.res.Configuration
import computer.nirvana.moksha.GeckoEngine
import computer.nirvana.moksha.GeckoSites
import java.util.function.BiFunction

/**
 * What an installed applet loads from Moksha to run GeckoView in its own processes. Applets find this
 * class by name and outlive many versions of Moksha, so its name, its calls and what they accept stay.
 * Only framework types cross, because the applet has its own copy of every library. To change a call,
 * add a new one and raise [CONTRACT].
 *
 * Contract 1 also fixes what crosses outside these calls: the applet's service places and the
 * `moksha.service` extra that names the service to run in one, its `.clipboard` provider, the page
 * events that [GeckoDocument] sends, and the names that the applet's page script and `bridge.js` share.
 */
class Entry : BiFunction<String, Array<Any?>, Any?> {
    private companion object {
        const val CONTRACT = 1
        val APPLET_CONTRACTS = 1..CONTRACT
    }

    @Suppress("UNCHECKED_CAST")
    override fun apply(name: String, args: Array<Any?>): Any? = when (name) {
        "supports" -> args[0] as Int in APPLET_CONTRACTS
        "start" -> {
            Host.start(args[0] as Application, args[1] as Context, args[2] as Array<String>,
                args[3] as String, args[4] as Int, args[5] as Int)
            null
        }
        "service" -> Host.service(args[0] as Service, args[1] as Context, args[2] as String)
        "clipboard" -> Host.clipboard
        "configuration" -> {
            GeckoEngine.configurationChanged(args[0] as Configuration)
            null
        }
        "remove" -> GeckoSites.delete(Host.application, args[0] as String)
        "page" -> GeckoDocument(EngineContext(args[0] as Context, Host.provider), args[1] as String,
            args[2] as String, args[3] as String, args[4] as Boolean, args[5] as BiFunction<String, Array<Any?>, Any?>)
        else -> (args[0] as GeckoDocument).command(name, args.getOrNull(1))
    }
}
