package computer.nirvana.moksha.runtime

import computer.nirvana.moksha.browser.BrowserControls
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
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

    @JvmStatic fun install(activity: Activity) {
        val owner = activity.packageName
        val prompt = plain(activity)
        DebugRuns.initialize(activity)
        attach(activity, activity, owner, true) {
            menu(activity, owner, prompt) {
                val version = activity.packageManager.getPackageInfo(activity.packageName, 0)
                @Suppress("DEPRECATION")
                val code = if (Build.VERSION.SDK_INT >= 28) version.longVersionCode.toInt() else version.versionCode
                val run = DebugRuns.start(activity, owner, DebugEngine.NATIVE, code)
                run.started.thenAccept { ready ->
                    if (ready) main.post {
                        if (alive(activity) && DebugRuns.current(owner) === run) activity.recreate()
                    }
                }
            }
        }
    }

    /** A fixed hit area keeps recording status from expanding over applet navigation. */
    private class Launcher(context: Context) : Button(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var recording = false
            set(value) {
                field = value
                invalidate()
            }
        init {
            background = null
            foreground = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
                .let { attributes -> try { attributes.getDrawable(0) } finally { attributes.recycle() } }
            tooltipText = "Debug"
        }
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(width / 48f, height / 48f)
            // Match a 30 dp toolbar mark while keeping the recording timer legible.
            if (!recording) canvas.scale(30f / 44f, 30f / 44f)
            paint.style = Paint.Style.FILL
            paint.color = 0xff5e1a14.toInt()
            canvas.drawCircle(0f, 0f, 22f, paint)
            paint.color = android.graphics.Color.WHITE
            if (recording) {
                canvas.drawCircle(0f, -9f, 5f, paint)
                paint.textSize = 11f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(contentDescription.toString().substringAfterLast(' '), 0f, 10f, paint)
            } else {
                // The solid chakra logo. The numbers come from brand/chakra/, where the canvas reaches 512 from the center.
                canvas.scale(22f / 512f, 22f / 512f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 64f
                canvas.drawCircle(0f, 0f, 240f, paint)
                paint.strokeWidth = 48f
                repeat(8) {
                    canvas.drawLine(0f, -56f, 0f, -232f, paint)
                    canvas.rotate(45f)
                }
                paint.style = Paint.Style.FILL
                canvas.drawCircle(0f, 0f, 80f, paint)
                repeat(8) {
                    canvas.drawCircle(0f, -320f, 48f, paint)
                    canvas.rotate(45f)
                }
            }
            canvas.restore()
        }
    }

    /** The shell passes a themed context. Each APK owns its own activity and consent. */
    fun attach(activity: Activity, themed: Context, owner: String, launcher: Boolean, click: () -> Unit) {
        val lifecycle = (activity as LifecycleOwner).lifecycle
        val decor = activity.window.decorView as FrameLayout
        val button = (if (launcher) Launcher(themed) else Button(themed)).apply {
            tag = BrowserControls.diagnosticTag
            isAllCaps = false
            setOnClickListener { click() }
            visibility = View.GONE
        }
        val size = if (launcher) (48 * activity.resources.displayMetrics.density).toInt()
            else ViewGroup.LayoutParams.WRAP_CONTENT
        val layout = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END)
        val density = activity.resources.displayMetrics.density
        // Center the 48 dp target in a 56 dp toolbar.
        val margin = ((if (launcher) 4 else 8) * density).toInt()
        layout.marginEnd = ((if (launcher) 12 else 8) * density).toInt()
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
                button.visibility = if (launcher || run != null) View.VISIBLE else View.GONE
                val status = if (run == null) "Debug" else {
                    val seconds = run.elapsed / 1000
                    String.format(Locale.ROOT, "Recording %02d:%02d", seconds / 60, seconds % 60)
                }
                if (button is Launcher) {
                    button.contentDescription = status
                    button.recording = run != null
                } else button.text = status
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
            "Records timing, action outcomes and error codes for up to 30 minutes. " +
                "Page contents, addresses and credentials are excluded. Reports stay on this device for 24 hours unless you share them." +
                if (current == null) " Starting reloads this applet. The app process stays open." else "", choices)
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

    fun report(activity: Activity, owner: String, prompt: Prompt) {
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
            prompt.show("Preview debug report", message, listOf(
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
                Choice("Delete") { delete(activity, owner, prompt) }
            ))
        } }
    }
}
