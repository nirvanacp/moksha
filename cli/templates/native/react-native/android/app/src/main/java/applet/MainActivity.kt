package applet

import com.facebook.react.ReactActivity
import com.facebook.react.defaults.DefaultReactActivityDelegate
import computer.nirvana.moksha.client.ToolkitHost
import computer.nirvana.moksha.runtime.LocalService

class MainActivity : ReactActivity(), ToolkitHost {
    override fun onPostCreate(savedInstanceState: android.os.Bundle?) {
        super.onPostCreate(savedInstanceState)
        computer.nirvana.moksha.runtime.DebugControls.install(this)
    }
    override val configurationHash = Bindings.CONFIG
    override val moduleHash = Bindings.MODULE
    override val restorableScreens = setOf("notes")
    override val services = mapOf("summary" to LocalService { operation, value ->
        require(operation == "count")
        value.toString().length.toString() + " characters saved"
    })
    override fun getMainComponentName() = "Reader"
    override fun createReactActivityDelegate() = DefaultReactActivityDelegate(this, mainComponentName)
}
