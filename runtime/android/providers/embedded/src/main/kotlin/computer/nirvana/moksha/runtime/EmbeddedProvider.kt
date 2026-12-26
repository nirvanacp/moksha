package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.res.AssetManager
import java.util.concurrent.CompletableFuture

class EmbeddedProvider : RuntimeProvider {
    override fun prepare(assets: AssetManager, configurationHash: String, moduleHash: String, services: Set<String>): AppletAssets =
        Prepared(EmbeddedAssets.load(assets, configurationHash, moduleHash, services))

    private class Prepared(assets: EmbeddedAssets) : WindowAssets(assets) {
        override fun attach(activity: Activity, slot: String, restore: Set<String>,
                            services: Map<String, LocalService>) = attach(activity, slot, restore, services, null)

        override fun attach(activity: Activity, slot: String, restore: Set<String>,
                            services: Map<String, LocalService>,
                            profile: String?): CompletableFuture<RuntimeWindow> {
            val runtime = EmbeddedRuntime(assets.configuration, restore, assets.bindServices(activity, services))
            return CompletableFuture.completedFuture(Attached(assets, runtime.attach(activity, slot, profile = profile)))
        }
    }
}
