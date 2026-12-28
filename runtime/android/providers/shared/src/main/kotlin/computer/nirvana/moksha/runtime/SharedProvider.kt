package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.res.AssetManager
import computer.nirvana.moksha.browser.engine.MokshaEngine
import computer.nirvana.moksha.ipc.RuntimeTarget
import java.util.concurrent.CompletableFuture

/** Only the Lite artifact includes this entry point. The build owns the trust file. */
class SharedProvider : RuntimeProvider {
    override fun prepare(assets: AssetManager, configurationHash: String, moduleHash: String,
                         services: Set<String>): AppletAssets {
        val packaged = EmbeddedAssets.load(assets, configurationHash, moduleHash, services)
        val target = trusted(assets)
        return object : WindowAssets(packaged) {
            override fun attach(activity: Activity, slot: String, restore: Set<String>,
                                services: Map<String, LocalService>) = attach(activity, slot, restore, services, null)

            override fun attach(activity: Activity, slot: String, restore: Set<String>,
                                services: Map<String, LocalService>,
                                profile: String?): CompletableFuture<RuntimeWindow> {
                return SharedOpening(activity, target, configurationHash, slot, { remote ->
                    val runtime = EmbeddedRuntime(packaged.configuration, restore,
                        packaged.bindServices(activity, services))
                    runtime.attach(activity, slot, remote, profile)
                }, packaged).start()
            }
        }
    }

    companion object {
        /** The one Moksha this build trusts, by package and signing certificate. */
        internal fun trusted(assets: AssetManager): RuntimeTarget =
            checkNotNull(MokshaEngine.trusted(assets)) { "A Lite build names the Moksha it trusts" }
    }
}
