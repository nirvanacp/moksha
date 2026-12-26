package computer.nirvana.moksha.runtime

import computer.nirvana.moksha.browser.BrowserControls
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

/** Native controls stay outside the applet document. Only a user action starts or shares a run. */
object DebugControls {
    class Choice(val title: String, val perform: () -> Unit)
    fun interface Prompt {
        fun show(title: String, message: String, choices: List<Choice>)
    }

    private val main = Handler(Looper.getMainLooper())
    private fun alive(activity: Activity) = !activity.isFinishing && !activity.isDestroyed
    private fun plain(activity: Activity) = Prompt { title, message, choices ->
        if (alive(activity)) {
            val builder = AlertDialog.Builder(activity).setTitle(title).setMessage(message)
            choices.getOrNull(0)?.let { choice -> builder.setPositiveButton(choice.title) { _, _ -> choice.perform() } }
            choices.getOrNull(1)?.let { choice -> builder.setNeutralButton(choice.title) { _, _ -> choice.perform() } }
            choices.getOrNull(2)?.let { choice -> builder.setNegativeButton(choice.title) { _, _ -> choice.perform() } }
            if (choices.size < 3) builder.setNegativeButton("Cancel", null)
            builder.show()
        }
    }

    private fun feedback(activity: Activity, text: String) {
        if (alive(activity)) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    }

    enum class Option { DEBUG, REPORT, DELETE }

    /** Omit install entirely for an app without diagnostics or app-specific actions. */
    @JvmStatic @JvmOverloads fun install(
        activity: Activity,
        options: Set<Option> = Option.entries.toSet(),
        extra: List<Choice> = emptyList()
    ) {
        val enabled = options.toSet()
        val actions = extra.toList()
        if (enabled.isEmpty() && actions.isEmpty()) return
        if (enabled.isNotEmpty()) DebugRuns.initialize(activity)
        attach(activity, activity, activity.packageName, false) {
            settings(activity, enabled, actions)
        }
    }

    /** Call from a labelled Settings row. The menu belongs to this activity only. */
    @JvmStatic fun showSettings(activity: Activity) {
        if (!alive(activity)) return
        val status = activity.window.decorView.findViewWithTag<View>(BrowserControls.diagnosticTag)
        (status as? Status)?.open?.invoke()
    }

    private class Status(context: Context, val open: () -> Unit) : Button(context)

    private fun settings(activity: Activity, enabled: Set<Option>, extra: List<Choice>) {
        val owner = activity.packageName
        val prompt = plain(activity)
        val current = DebugRuns.current(owner)
        val items = mutableListOf<Choice>()
        if (current != null) items.add(Choice("Stop recording") { current.close() })
        else if (Option.DEBUG in enabled) items.add(Choice("Run in debug mode") {
            prompt.show("Run in debug mode?", description + reload, listOf(Choice("Start recording") start@{
                if (!alive(activity) || DebugRuns.current(owner) != null) return@start
                val version = activity.packageManager.getPackageInfo(owner, 0)
                @Suppress("DEPRECATION")
                val code = if (Build.VERSION.SDK_INT >= 28) version.longVersionCode.toInt() else version.versionCode
                val run = DebugRuns.start(activity, owner, DebugEngine.NATIVE, code)
                run.started.thenAccept { ready ->
                    if (ready) main.post {
                        if (alive(activity) && DebugRuns.current(owner) === run) activity.recreate()
                    }
                }
            }))
        })
        if (DebugRuns.exists(owner)) {
            if (Option.REPORT in enabled) items.add(Choice(if (current == null) "Report" else "Stop and report") {
                report(activity, owner, prompt, Option.DELETE in enabled)
            })
            if (Option.DELETE in enabled) items.add(Choice("Delete reports") { delete(activity, owner, prompt) })
        }
        items.addAll(extra)
        val builder = AlertDialog.Builder(activity).setNegativeButton("Cancel", null)
        val heading = android.widget.TextView(builder.context).apply {
            text = "Accessibility"
            setTextAppearance(android.R.style.TextAppearance_Material_Title)
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset / 2)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        builder.setCustomTitle(heading)
        if (items.isEmpty()) builder.setMessage("No reports available.")
        else builder.setItems(items.map { it.title }.toTypedArray()) { _, index -> items[index].perform() }
        val dialog = builder.create()
        for (item in items) ViewCompat.addAccessibilityAction(heading, item.title) { _, _ ->
            if (!dialog.isShowing) false else {
                dialog.dismiss()
                item.perform()
                true
            }
        }
        dialog.show()
    }

    /** The shell passes a themed context. Show status only while a run is active. */
    @Suppress("UNUSED_PARAMETER")
    fun attach(activity: Activity, themed: Context, owner: String, launcher: Boolean, click: () -> Unit) {
        val lifecycle = (activity as LifecycleOwner).lifecycle
        val decor = activity.window.decorView as FrameLayout
        val button = Status(themed, click).apply {
            tag = BrowserControls.diagnosticTag
            isAllCaps = false
            setOnClickListener { click() }
            visibility = View.GONE
        }
        val size = FrameLayout.LayoutParams.WRAP_CONTENT
        val layout = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END)
        val margin = (8 * activity.resources.displayMetrics.density).toInt()
        layout.marginEnd = margin
        decor.addView(button, layout)
        lifecycle.addObserver(object : DefaultLifecycleObserver, Runnable {
            private var metrics: android.view.Window.OnFrameMetricsAvailableListener? = null
            private fun frames(run: DebugRuns.Run?) {
                if (run == null) {
                    metrics?.let { activity.window.removeOnFrameMetricsAvailableListener(it) }
                    metrics = null
                } else if (metrics == null && activity.window.isActive) {
                    val listener = android.view.Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
                        val duration = frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
                        val budget = if (Build.VERSION.SDK_INT >= 31)
                            frame.getMetric(android.view.FrameMetrics.DEADLINE) else 16_666_667L
                        if (duration > budget && budget > 0) DebugRuns.current(owner)?.event(
                            DebugLayer.UI, DebugStage.FRAME, duration = duration / 1_000_000, count = dropped)
                    }
                    activity.window.addOnFrameMetricsAvailableListener(listener, main)
                    metrics = listener
                }
            }
            override fun run() {
                val run = DebugRuns.current(owner)
                frames(run)
                @Suppress("DEPRECATION")
                val top = (decor.rootWindowInsets?.systemWindowInsetTop ?: 0) + margin
                if (top != layout.topMargin) {
                    layout.topMargin = top
                    button.layoutParams = layout
                }
                button.visibility = if (run != null) View.VISIBLE else View.GONE
                val status = if (run == null) "Debug" else {
                    val seconds = run.elapsed / 1000
                    String.format(Locale.ROOT, "Recording %02d:%02d", seconds / 60, seconds % 60)
                }
                button.text = status
                button.contentDescription = "$status. Recording controls"
                button.removeCallbacks(this)
                if (run != null) button.postDelayed(this, 1000)
            }
            override fun onStart(ownerLifecycle: LifecycleOwner) {
                DebugRuns.current(owner)?.event(DebugLayer.SYSTEM, DebugStage.FOREGROUND)
                watch(owner, this)
                button.post(this)
            }
            override fun onStop(ownerLifecycle: LifecycleOwner) {
                frames(null)
                unwatch(owner, this)
                button.removeCallbacks(this)
                DebugRuns.current(owner)?.event(DebugLayer.SYSTEM, DebugStage.BACKGROUND)
            }
            override fun onDestroy(ownerLifecycle: LifecycleOwner) {
                frames(null)
                unwatch(owner, this)
                button.removeCallbacks(this)
                decor.removeView(button)
                if (!activity.isChangingConfigurations && activity.isFinishing) DebugRuns.current(owner)?.close()
            }
        })
    }

    private val watchers = mutableMapOf<String, MutableSet<Runnable>>()
    private fun watch(owner: String, observer: Runnable) {
        watchers.getOrPut(owner) { mutableSetOf() }.add(observer)
    }
    private fun unwatch(owner: String, observer: Runnable) {
        watchers[owner]?.let { it.remove(observer); if (it.isEmpty()) watchers.remove(owner) }
    }
    internal fun changed(owner: String) {
        main.post { watchers[owner]?.toList()?.forEach { it.run() } }
    }

    private const val description = "Records timing, action outcomes and error codes for up to 30 minutes. " +
        "Page contents, addresses and credentials are excluded. Reports stay on this device for 24 hours unless you share them."
    private const val reload = " Starting reloads this applet. The app process stays open."

    fun menu(activity: Activity, owner: String, prompt: Prompt, begin: () -> Unit) {
        val current = DebugRuns.current(owner)
        val choices = mutableListOf<Choice>()
        if (current == null) choices.add(Choice("Run in debug mode", begin))
        else choices.add(Choice("Stop") { current.close() })
        if (DebugRuns.exists(owner)) {
            choices.add(Choice(if (current == null) "Report" else "Stop and report") {
                report(activity, owner, prompt)
            })
            choices.add(Choice("Delete") { delete(activity, owner, prompt) })
        }
        prompt.show(if (current == null) "Run in debug mode?" else "Recording diagnostics",
            description + if (current == null) reload else "", choices)
    }

    fun delete(activity: Activity, owner: String, prompt: Prompt, done: () -> Unit = {}) {
        prompt.show("Delete debug reports?", "This stops recording and removes local reports and sharing permissions.",
            listOf(Choice("Delete") {
                DebugRuns.delete(activity, owner).whenComplete { _, error -> main.post {
                    if (alive(activity)) {
                        feedback(activity, if (error == null) "Reports deleted" else "Could not delete all reports")
                        done()
                    }
                } }
            }))
    }

    fun report(activity: Activity, owner: String, prompt: Prompt) = report(activity, owner, prompt, true)

    private fun report(activity: Activity, owner: String, prompt: Prompt, allowDelete: Boolean) {
        DebugRuns.current(owner)?.close()
        DebugRuns.preview(activity, owner).whenComplete { summary, error -> main.post {
            if (!alive(activity)) return@post
            if (error != null) {
                feedback(activity, "No valid report available")
                return@post
            }
            val message = buildString {
                if (summary.interrupted) append("Recording interrupted\n")
                append("${summary.lines} events · ${summary.dropped} dropped\n")
                append("Files: ${summary.files.joinToString()}\n\n")
                append(summary.timeline.joinToString("\n").ifEmpty { "No errors recorded" })
                append("\n\nThe receiving app can keep its own copy.")
            }
            prompt.show("Preview debug report", message, listOfNotNull(
                Choice("Share ZIP") {
                    DebugRuns.archive(activity, owner, summary).whenComplete { uri, fault -> main.post share@{
                        if (!alive(activity)) return@share
                        if (fault != null) {
                            feedback(activity, "Report unavailable. Check storage or stop another run.")
                            return@share
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri("Debug report", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        try { activity.startActivity(Intent.createChooser(send, "Share debug report")) }
                        catch (_: android.content.ActivityNotFoundException) { feedback(activity, "No sharing app available") }
                    } }
                },
                if (allowDelete) Choice("Delete") { delete(activity, owner, prompt) } else null
            ))
        } }
    }
}
