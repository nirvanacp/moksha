package computer.nirvana.moksha

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.content.pm.ShortcutManagerCompat
import org.json.JSONObject

/** Manager window. Shared files always enter the host's review flow. */
internal class MainActivity : WindowActivity() {
    companion object {
        private const val PICK_FILE = 46000
        private const val PICK_FOLDER = 46001
        const val EXTRA_OFFLINE = "offlineApplet"
        const val EXTRA_SETTINGS = "settingsPage"
        const val EXTRA_SETTINGS_APPLET = "settingsApplet"
        const val SETTINGS_INFO = "info"
        const val SETTINGS_REPORT = "report"
        const val SETTINGS_UPDATES = "updates"
        const val SETTINGS_VERSION = "version"
        private val website = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

        /** Remove sentence punctuation but keep balanced URL brackets. */
        @JvmStatic fun trimLink(link: String): String {
            var end = link.length
            while (end > 0) {
                val last = link[end - 1]
                val bracket = ")]}".indexOf(last)
                if (bracket >= 0) {
                    val head = link.substring(0, end - 1)
                    if (head.count { it == "([{"[bracket] } > head.count { it == last }) break
                } else if (last !in ".,;:!?>'\\\"") break
                end--
            }
            return link.substring(0, end)
        }
    }

    override fun window(): String? = null

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!createWindow()) return
        send(Bridge.event("managerAttached"))
        // Warm the optional browser only after the launcher's first traversal.
        window.decorView.post {
            runtime?.main?.post { if (!isDestroyed) Shell.warmEngine(this, null, "start") }
        }
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            runtime?.main?.post { openedFile(intent) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runtime?.main?.post { openedFile(this.intent) }
    }

    override fun pickAppletFile() {
        pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK_FILE)
    }

    override fun pickAppletFolder() = pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER)

    private fun pick(intent: Intent, code: Int) {
        try {
            startActivityForResult(intent, code)
        } catch (_: ActivityNotFoundException) {
            val kind = if (code == PICK_FILE) "files" else "folders"
            shell?.showError("No app can pick $kind on this phone.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PICK_FILE && requestCode != PICK_FOLDER) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        if (resultCode != RESULT_OK || data == null || shell == null) return
        if (requestCode == PICK_FOLDER) {
            data.data?.let { review(listOf(it), true) }
            return
        }
        val clip = data.clipData
        if (clip != null && clip.itemCount > 2) {
            shell?.showError("Pick an applet bundle, and its release record if you have one, or one zip.")
            return
        }
        val files = if (clip == null) listOfNotNull(data.data)
            else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        if (files.isNotEmpty()) review(files)
    }

    @Suppress("DEPRECATION")
    private fun openedFile(incoming: Intent) {
        val current = shell ?: return
        if (runtime?.attached() != true) return
        fun consume() = setIntent(Intent(this, MainActivity::class.java))
        incoming.getStringExtra(EXTRA_OFFLINE)?.let {
            consume()
            if (!Shell.opensNow(this, it)) current.openApplet(it)
            return
        }
        val page = incoming.getStringExtra(EXTRA_SETTINGS)
        val id = incoming.getStringExtra(EXTRA_SETTINGS_APPLET)
        if (page != null && id != null) {
            consume()
            current.openSettingsLink(page, id)
            return
        }
        val uri: Uri? = when (incoming.action) {
            Intent.ACTION_VIEW -> incoming.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33)
                incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else incoming.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> return
        }
        if (uri != null) {
            consume()
            review(listOf(uri))
        } else if (incoming.action == Intent.ACTION_SEND && incoming.hasExtra(Intent.EXTRA_TEXT)) {
            consume()
            val link = website.find(incoming.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: "")?.value
            val target = Shortcuts.appletId(incoming.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
            if (link == null) current.showInfo("Moksha", "This doesn't contain a website link")
            else current.openUrl(trimLink(link), target, true)
        }
    }

    private fun review(files: List<Uri>, folder: Boolean = false) {
        val process = runtime ?: return
        process.router.flowStarted(shell ?: return)
        val imports = AppletImports(process)
        prepare(process, imports) { imports.read(files, folder) }
    }

    private fun prepare(process: MokshaRuntime, imports: AppletImports, read: () -> AppletImports.Result) {
        process.fetcher.background {
            val result = try {
                read()
            } catch (error: Exception) {
                val message = if (error is AppletArchive.Problem) error.message.orEmpty()
                    else "Moksha could not read the file: ${error.message}"
                process.fetcher.post {
                    process.router.flowRefused()
                    if (isDestroyed) process.router.showError(null, message) else shell?.showError(message)
                }
                return@background
            }
            process.fetcher.post {
                val current = shell
                if (current == null || isDestroyed || isFinishing) {
                    process.fetcher.background {
                        when (result) {
                            is AppletImports.Pick -> result.scan.delete()
                            is AppletImports.Ready -> result.file.delete()
                        }
                    }
                    return@post
                }
                when (result) {
                    is AppletImports.Ready -> send(Bridge.event("reviewFile")
                        .put("path", result.file.absolutePath).put("release", result.release ?: JSONObject.NULL))
                    is AppletImports.Pick -> current.chooseApplet(result.scan.applets.map { it.label() },
                        { index -> prepare(process, imports) { imports.select(result.scan, index) } },
                        {
                            process.fetcher.background { result.scan.delete() }
                            process.router.flowRefused()
                        })
                }
            }
        }
    }
}
