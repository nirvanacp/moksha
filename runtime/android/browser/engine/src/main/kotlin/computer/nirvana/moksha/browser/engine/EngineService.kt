package computer.nirvana.moksha.browser.engine

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * One helper process of the engine. Android starts only services that the applet itself declares, so
 * the applet declares plain places and Moksha says in the Intent which of its services runs in one.
 */
abstract class EngineService : Service() {
    private var real: Service? = null

    override fun onBind(intent: Intent): IBinder? {
        val service = real ?: try {
            val name = checkNotNull(intent.getStringExtra("moksha.service"))
            MokshaEngine.service(this, name).also { it.onCreate(); real = it }
        } catch (error: Exception) {
            Log.e("Moksha", "A GeckoView helper did not start", error)
            return null
        } catch (error: LinkageError) {
            Log.e("Moksha", "A GeckoView helper did not start", error)
            return null
        }
        return service.onBind(intent)
    }

    override fun onUnbind(intent: Intent) = real?.onUnbind(intent) ?: false
    override fun onRebind(intent: Intent) { real?.onRebind(intent) }
    override fun onTrimMemory(level: Int) { real?.onTrimMemory(level) }
    override fun onTaskRemoved(intent: Intent?) { real?.onTaskRemoved(intent) }
    override fun onDestroy() {
        real?.onDestroy()
        super.onDestroy()
    }
}

/**
 * The declared places. An installed applet cannot gain one later, so there are more than GeckoView uses
 * now. Each is a process of its own, because a used GeckoView process cannot serve twice.
 */
class Slots private constructor() {
    companion object {
        private const val COUNT = 64
        internal val names = Array(COUNT) { "${Slots::class.java.name}\$S$it" }
        internal val ISOLATED: String = Isolated::class.java.name
    }

    class Isolated : EngineService()
    class S0 : EngineService(); class S1 : EngineService(); class S2 : EngineService(); class S3 : EngineService()
    class S4 : EngineService(); class S5 : EngineService(); class S6 : EngineService(); class S7 : EngineService()
    class S8 : EngineService(); class S9 : EngineService(); class S10 : EngineService(); class S11 : EngineService()
    class S12 : EngineService(); class S13 : EngineService(); class S14 : EngineService(); class S15 : EngineService()
    class S16 : EngineService(); class S17 : EngineService(); class S18 : EngineService(); class S19 : EngineService()
    class S20 : EngineService(); class S21 : EngineService(); class S22 : EngineService(); class S23 : EngineService()
    class S24 : EngineService(); class S25 : EngineService(); class S26 : EngineService(); class S27 : EngineService()
    class S28 : EngineService(); class S29 : EngineService(); class S30 : EngineService(); class S31 : EngineService()
    class S32 : EngineService(); class S33 : EngineService(); class S34 : EngineService(); class S35 : EngineService()
    class S36 : EngineService(); class S37 : EngineService(); class S38 : EngineService(); class S39 : EngineService()
    class S40 : EngineService(); class S41 : EngineService(); class S42 : EngineService(); class S43 : EngineService()
    class S44 : EngineService(); class S45 : EngineService(); class S46 : EngineService(); class S47 : EngineService()
    class S48 : EngineService(); class S49 : EngineService(); class S50 : EngineService(); class S51 : EngineService()
    class S52 : EngineService(); class S53 : EngineService(); class S54 : EngineService(); class S55 : EngineService()
    class S56 : EngineService(); class S57 : EngineService(); class S58 : EngineService(); class S59 : EngineService()
    class S60 : EngineService(); class S61 : EngineService(); class S62 : EngineService(); class S63 : EngineService()
}
