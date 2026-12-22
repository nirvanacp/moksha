package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.res.AssetManager
import computer.nirvana.moksha.ipc.RuntimeTarget
import java.util.concurrent.CompletableFuture

/** Only the Lite artifact includes this entry point. The build owns the trust file. */
class SharedProvider : RuntimeProvider {
    override fun prepare(assets: AssetManager, configurationHash: String, moduleHash: String,
                         services: Set<String>): AppletAssets {
        val packaged = EmbeddedAssets.load(assets, configurationHash, moduleHash, services)
        val policy = assets.open("moksha-runtime.txt").bufferedReader().use { it.readLines() }
        require(policy.size == 2 && policy[0] in setOf("developer", "release"))
        val target = RuntimeTarget(policy[0] == "developer", policy[1])
        return object : WindowAssets(packaged) {
            override fun attach(activity: Activity, slot: String, restore: Set<String>,
                                services: Map<String, LocalService>): CompletableFuture<RuntimeWindow> {
                return SharedOpening(activity, target, configurationHash, slot, { remote ->
                    val runtime = EmbeddedRuntime(packaged.configuration, restore,
                        packaged.bindServices(activity, services))
                    runtime.attach(activity, slot, remote)
                }, packaged).start()
            }
        }
    }
}
