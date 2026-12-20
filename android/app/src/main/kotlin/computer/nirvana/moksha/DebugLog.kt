package computer.nirvana.moksha

import android.content.Context
import computer.nirvana.moksha.runtime.DebugEngine
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugRuns
import computer.nirvana.moksha.runtime.DebugStage
import java.util.concurrent.ConcurrentHashMap

/** Consent expires with the run. Never restore a previous recording preference. */
internal object DebugLog {
    private val applets = ConcurrentHashMap.newKeySet<String>()
    private var runtime: MokshaRuntime? = null
    val any get() = applets.isNotEmpty()

    fun start(runtime: MokshaRuntime) {
        this.runtime = runtime
        DebugRuns.initialize(runtime.app)
        UserActions.IO.execute { retireLegacy(runtime.app) }
    }

    /** Retry on startup if an interrupted upgrade left old diagnostics behind. */
    internal fun retireLegacy(context: Context) {
        for (dir in listOf(java.io.File(context.filesDir, "logs"), java.io.File(context.cacheDir, "shared-logs"))) {
            runCatching {
                if (dir.exists()) java.nio.file.Files.walkFileTree(dir.toPath(),
                    object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                        override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes):
                            java.nio.file.FileVisitResult {
                            java.nio.file.Files.deleteIfExists(file)
                            return java.nio.file.FileVisitResult.CONTINUE
                        }
                        override fun postVisitDirectory(path: java.nio.file.Path, error: java.io.IOException?):
                            java.nio.file.FileVisitResult {
                            if (error == null) java.nio.file.Files.deleteIfExists(path)
                            return java.nio.file.FileVisitResult.CONTINUE
                        }
                    })
            }
        }
        val state = context.getSharedPreferences("hacklet-shell", Context.MODE_PRIVATE)
        val obsolete = state.all.keys.filter { it.startsWith("debugLog:") }
        if (obsolete.isNotEmpty()) state.edit().apply { obsolete.forEach { remove(it) } }.apply()
    }

    fun opened(appletId: String?) {
        appletId?.let { DebugRuns.current(it)?.event(DebugLayer.SHELL, DebugStage.READY) }
    }

    fun on(id: String?) = id != null && DebugRuns.current(id) != null
    fun exists(id: String?) = id != null && DebugRuns.exists(id)

    fun set(context: Context, id: String, enabled: Boolean) {
        if (!enabled) {
            DebugRuns.current(id)?.close()
            return
        }
        if (on(id)) return
        val host = runtime ?: return
        val engine = if (Shell.usesGecko(context, id)) DebugEngine.GECKO else DebugEngine.WEBVIEW
        @Suppress("DEPRECATION")
        val build = context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        DebugRuns.start(context, id, engine, build) {
            if (!on(id) && applets.remove(id)) {
                host.send(Bridge.event("debugLog").put("appletId", id).put("on", false))
                host.router.refreshDiagnostics()
            }
        }
        applets.add(id)
        host.send(Bridge.event("debugLog").put("appletId", id).put("on", true))
    }

    fun forget(context: Context, id: String?) {
        if (id != null) DebugRuns.delete(context, id)
    }

    fun log(id: String?, event: String?, vararg fields: Any?) {
        val run = DebugRuns.current(id ?: return) ?: return
        fun field(key: String) = fields.indices.step(2).firstOrNull { fields[it] == key }?.let { fields.getOrNull(it + 1) }
        val stage = when (event) {
            "view.create", "view.revive" -> DebugStage.OPEN
            "view.destroy" -> DebugStage.CLOSE
            "window.front", "view.activity", "foreground.shown" -> DebugStage.FOREGROUND
            "foreground.rest" -> DebugStage.BACKGROUND
            "context.reveal" -> DebugStage.REVEAL
            "context.cover" -> DebugStage.COVER
            "context.route" -> DebugStage.NAVIGATE
            "input.trusted" -> if (field("ok") == true) DebugStage.INPUT else DebugStage.DENIED
            "user.action" -> DebugStage.INPUT
            "grant.start", "files.pick" -> DebugStage.PICKER
            "grant.end" -> if (field("used") == true) DebugStage.GRANTED else DebugStage.CANCELLED
            "view.reloadRequested" -> DebugStage.RETRY
            "view.killed" -> DebugStage.CRASH
            "website.block" -> DebugStage.DENIED
            "download.start" -> DebugStage.REQUEST
            else -> return
        }
        run.event(DebugLayer.SHELL, stage, duration = (field("ms") as? Number)?.toLong(),
            count = field("events") as? Int)
    }

    fun logTo(id: String?, event: String?, vararg fields: Any?) {
        if (id != null) log(id, event, *fields)
        else for (applet in applets) log(applet, event, *fields)
    }
}
