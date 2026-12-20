package computer.nirvana.moksha.settings.screens

import android.content.Intent
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.View.OnAttachStateChangeListener
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.HostData
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.settings.data.Models.CheckState
import computer.nirvana.moksha.settings.data.Models.DiagnosticCheck
import computer.nirvana.moksha.settings.data.Models.LogLine
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.function.Consumer
import java.util.function.IntConsumer
import kotlin.math.abs

/**
 * Logs, a log entry, Export logs and Diagnostics, plan 7.3. The lines are the applets' detailed
 * logs, read from their files and followed live while the page shows; recent problems, the
 * export's redaction options and the servelet checks are preview.
 */
object LogScreens {
    /** The LogDetail route's filter for a sample line, which has no file behind it. */
    const val PREVIEW: String = "preview"
    private const val LIMIT = 500

    fun levelColor(level: Models.Level): Int {
        when (level) {
            Models.Level.ERROR -> return Brand.DOT_RED
            Models.Level.WARNING -> return Brand.DOT_AMBER
            Models.Level.DEBUG -> return Brand.DOT_GRAY
            else -> return Brand.DOT_BLUE
        }
    }

    fun levelName(level: Models.Level): String {
        when (level) {
            Models.Level.ERROR -> return "Error"
            Models.Level.WARNING -> return "Warning"
            Models.Level.DEBUG -> return "Debug"
            else -> return "Info"
        }
    }

    /** The dot of a log row: the level for problems, else the kind of line. */
    private fun dotColor(line: LogLine): Int {
        if (line.level != Models.Level.INFO) return levelColor(line.level)
        if ("SERVELET" == line.type) return Brand.DOT_GREEN
        if ("SNAPSHOT" == line.type) return Brand.DOT_BLUE
        return Brand.DOT_GRAY
    }

    fun clock(time: Long): String {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(time))
    }

    private fun seconds(time: Long): String {
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(time))
    }

    fun logs(ctx: Screen, route: Route): View {
        ctx.title("Logs")
        val selected = if (route.appletId == null) null else ctx.data.applet(route.appletId)
        val appletId = if (selected == null) null else selected.id
        val page = Kit.Page(
            ctx.context, Kit.bar(
                ctx.context, ctx.backLabel(), Runnable { ctx.back() }, "Logs & diagnostics",
                Kit.iconButton(ctx.context, R.drawable.ns_upload, "Export logs", 0, Runnable {
                    ctx.push(
                        of(
                            Route.Name.ExportLogs
                        ).applet(appletId)
                    )
                }),
                Kit.iconButton(
                    ctx.context,
                    R.drawable.ns_pulse,
                    "Diagnostics",
                    0,
                    Runnable { ctx.push(Route.Name.Diagnostics) })
            )
        )
        val filter = Filter()
        val applets = ctx.data.applets()

        val filters = FrameLayout(ctx.context)
        page.inset(filters, 8)
        if (selected != null) {
            val state = ctx.data.logState(selected.id)
            val card = page.card()
            card.add(
                Controls.switchRow(
                    ctx.context, R.drawable.ns_bug, Brand.TILE_LOGS, "Detailed log",
                    if (state.on)
                        "On · turns off in " + Copy.count(
                            state.daysLeft,
                            "day",
                            "days"
                        ) + (if (state.bytes > 0) " · " + Copy.size(state.bytes) else "")
                    else
                        "Off · record activity for 7 days",
                    state.on, null, Consumer { on: Boolean ->
                        ctx.actions.setDebugLog(selected.id, on)
                        ctx.refresh()
                    })
            )
        }
        val search = Controls.search(ctx.context, "Search messages, codes or events", null)
        page.inset(search, 12)
        val chips = FrameLayout(ctx.context)
        page.inset(chips, 8)
        val jump = Kit.vertical(ctx.context)
        page.inset(jump, 0)
        val list = Kit.vertical(ctx.context)
        page.add(list)
        val footer = Kit.footer(ctx.context, "")
        page.add(footer)

        val main = Handler(Looper.getMainLooper())
        lateinit var render: Runnable
        lateinit var load: Runnable
        val drawFilters = Runnable {
            filters.removeAllViews()
            val row: MutableList<Controls.Chip?> = ArrayList<Controls.Chip?>()
            row.add(
                Controls.Chip(
                    if (selected == null) "All applets" else selected.name, 0, true,
                    if (selected == null) null else Visuals.appletTile(
                        ctx.context,
                        selected.name,
                        selected.accent,
                        selected.icon,
                        20,
                        false,
                        false
                    ),
                    Runnable {
                        pickApplet(
                            ctx,
                            applets,
                            Consumer { id: String? -> ctx.nav.replace(of(Route.Name.Logs).applet(id)) })
                    })
            )
            row.add(
                Controls.Chip(
                    if (filter.paused) "Paused" else "Live", 0, false,
                    Status.dot(
                        ctx.context,
                        if (filter.paused) Brand.DOT_GRAY else Brand.DOT_GREEN,
                        8,
                        null
                    ), Runnable {
                        filter.paused = !filter.paused
                        if (!filter.paused && filter.behind) load.run()
                        filter.behind = false
                        render.run()
                    })
            )
            filters.addView(Controls.chips(ctx.context, row, -1))
        }
        render = Runnable {
            drawFilters.run()
            val present: MutableList<Models.Category> = ArrayList()
            var errors = 0
            for (line in filter.lines) {
                if (line.level == Models.Level.ERROR) errors++
                if (!present.contains(line.category)) present.add(line.category)
            }
            present.sortBy { it.ordinal }
            val kinds: MutableList<Controls.Chip?> = ArrayList<Controls.Chip?>()
            kinds.add(Controls.Chip("All", Runnable {
                filter.chip = 0
                render.run()
            }))
            kinds.add(Controls.Chip("Errors", errors, false, null, Runnable {
                filter.chip = 1
                render.run()
            }))
            for (i in present.indices) {
                val index = i + 2
                kinds.add(Controls.Chip(present[i].label, Runnable {
                    filter.chip = index
                    render.run()
                }))
            }
            if (filter.chip >= kinds.size) filter.chip = 0
            chips.removeAllViews()
            chips.addView(Controls.chips(ctx.context, kinds, filter.chip))

            jump.removeAllViews()
            if (filter.paused && filter.behind) {
                jump.addView(
                    Controls.block(
                        ctx.context,
                        Controls.small(ctx.context, "Jump to latest", Runnable {
                            filter.paused = false
                            filter.behind = false
                            load.run()
                            page.scroll.smoothScrollTo(0, 0)
                        }),
                        8
                    )
                )
            }

            val shown: MutableList<LogLine> = ArrayList<LogLine>()
            val query = filter.query.lowercase()
            for (line in filter.lines) {
                if (filter.chip == 1 && line.level != Models.Level.ERROR) continue
                if (filter.chip >= 2 && line.category != present.get(filter.chip - 2)) continue
                if (!query.isEmpty() && !matches(line, query)) continue
                shown.add(line)
            }
            list.removeAllViews()
            if (filter.lines.isEmpty()) {
                list.addView(emptyLogs(ctx, selected, applets))
            } else if (shown.isEmpty()) {
                list.addView(
                    Kit.empty(
                        ctx.context,
                        R.drawable.ns_search,
                        "Nothing matches",
                        "Try another search or remove a filter.",
                        "Show all",
                        Runnable {
                            filter.chip = 0
                            filter.query = ""
                            search.input.setText("")
                            render.run()
                        })
                )
            }
            var card: Card? = null
            var currentGroup: String? = null
            for (line in shown) {
                val label = group(line.time)
                if (card == null || label != currentGroup) {
                    currentGroup = label
                    list.addView(Kit.section(ctx.context, label))
                    card = Card(ctx.context)
                    list.addView(card, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
                }
                val message =
                    (if (selected == null && line.appletName != null) line.appletName + " · " else "") + line.message
                card.add(
                    Kit.logRow(
                        ctx.context,
                        dotColor(line),
                        levelName(line.level),
                        seconds(line.time),
                        line.type,
                        message,
                        Runnable {
                            ctx.push(
                                of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json)
                            )
                        })
                )
            }
            val who = if (selected == null) "All applets" else selected.name
            footer.setText(
                if (filter.lines.isEmpty()) "" else (who + " · " + Copy.count(
                    filter.lines.size,
                    "line",
                    "lines"
                )
                        + (if (filter.lines.size >= LIMIT) " (the newest " + LIMIT + ")" else "") + (if (filter.paused) " · paused" else " · live"))
            )
        }
        load = Runnable {
            ctx.data.logs(appletId, LIMIT, Consumer { lines: MutableList<LogLine> ->
                if (!page.root.isAttachedToWindow) return@Consumer
                filter.lines = lines
                render.run()
            })
        }
        search.input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                filter.query = s.toString().trim { it <= ' ' }
                render.run()
            }
        })
        list.addView(Kit.loading(ctx.context, 6))
        drawFilters.run()

        // Follow the files while the page is on screen: a change reloads, at most twice a second.
        val changed = Runnable {
            if (filter.paused) {
                if (!filter.behind) {
                    filter.behind = true
                    render.run()
                }
                return@Runnable
            }
            load.run()
        }
        val debounced = Runnable {
            if (!page.root.isAttachedToWindow) return@Runnable
            main.removeCallbacks(changed)
            main.postDelayed(changed, 500)
        }
        val ids: MutableList<String?> = ArrayList<String?>()
        if (selected != null) ids.add(selected.id)
        else for (applet in applets) ids.add(applet.id)
        val observers: MutableList<FileObserver> = ArrayList<FileObserver>()
        page.root.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                var root: File? = null
                for (id in ids) {
                    val folder = ctx.data.logFolder(id)
                    root = folder.getParentFile()
                    observers.add(observe(folder, debounced))
                }
                // A first log creates its folder: watch the parent for that too.
                if (root != null) observers.add(observe(root, debounced))
                for (observer in observers) observer.startWatching()
                load.run()
            }

            override fun onViewDetachedFromWindow(view: View) {
                for (observer in observers) observer.stopWatching()
                observers.clear()
                main.removeCallbacks(debounced)
                main.removeCallbacks(changed)
            }
        })

        val problems: MutableList<LogLine> = ArrayList<LogLine>()
        if (ctx.previews.on()) {
            for (line in ctx.data.recentProblems()) if (appletId == null || appletId == line.appletId) problems.add(
                line
            )
        }
        if (!problems.isEmpty()) {
            page.add(Kit.sectionPreview(ctx.context, "Recent problems · always on"))
            val card = page.card()
            for (line in problems) {
                card.add(
                    Kit.logRow(
                        ctx.context,
                        dotColor(line),
                        levelName(line.level),
                        clock(line.time),
                        line.type,
                        line.appletName + " · " + line.message,
                        Runnable {
                            ctx.push(
                                of(Route.Name.LogDetail).applet(line.appletId).logLine(line.json)
                                    .filter(
                                        PREVIEW
                                    )
                            )
                        })
                )
            }
            page.add(Kit.previewFooter(ctx.context))
        }
        return page.root
    }

    @Suppress("deprecation") // FileObserver(File) needs API 29.
    private fun observe(folder: File, changed: Runnable): FileObserver {
        val events =
            FileObserver.MODIFY or FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.MOVED_TO or FileObserver.DELETE
        return object : FileObserver(folder.getPath(), events) {
            override fun onEvent(event: Int, path: String?) {
                Handler(Looper.getMainLooper()).post(changed)
            }
        }
    }

    private fun matches(line: LogLine, query: String): Boolean {
        for (field in arrayOf<String?>(
            line.message,
            line.code,
            line.event,
            line.type,
            line.src,
            line.appletName
        )) {
            if (field != null && field.lowercase().contains(query)) return true
        }
        return false
    }

    /** "Today · 14:00", "Yesterday · 09:00" or "Dec 8 · 18:00". */
    private fun group(time: Long): String {
        val line = Calendar.getInstance()
        line.setTimeInMillis(time)
        val now = Calendar.getInstance()
        val hour = String.format(Locale.US, "%02d:00", line.get(Calendar.HOUR_OF_DAY))
        if (line.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            val days = now.get(Calendar.DAY_OF_YEAR) - line.get(Calendar.DAY_OF_YEAR)
            if (days == 0) return "Today · " + hour
            if (days == 1) return "Yesterday · " + hour
        }
        return SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(time)) + " · " + hour
    }

    /** "Logs are off for {applet}" with the switch, or the reason there is nothing to show. */
    private fun emptyLogs(
        ctx: Screen,
        selected: Models.Applet?,
        applets: MutableList<Models.Applet>
    ): View {
        if (selected != null) {
            if (!ctx.actions.debugLog(selected.id)) {
                return Kit.empty(
                    ctx.context,
                    R.drawable.ns_list,
                    "Logs are off for " + selected.name,
                    "Turn on logging and use " + selected.name + " to see its activity here.",
                    "Turn on detailed log",
                    Runnable {
                        ctx.actions.setDebugLog(selected.id, true)
                        ctx.refresh()
                    })
            }
            return Kit.empty(
                ctx.context,
                R.drawable.ns_list,
                "Nothing logged yet",
                "Open " + selected.name + " to start recording activity.",
                "Open " + selected.name,
                Runnable { ctx.actions.openApplet(selected.id) })
        }
        return Kit.empty(
            ctx.context,
            R.drawable.ns_list,
            "No detailed logs",
            "Choose an applet and turn on logging to see its activity.",
            if (applets.isEmpty()) null else "Pick an applet",
            if (applets.isEmpty()) null else Runnable {
                pickApplet(ctx, applets, Consumer { id: String? ->
                    ctx.nav.replace(
                        of(Route.Name.Logs).applet(id)
                    )
                })
            })
    }

    /** A sheet of "All applets" and every installed applet; `null` is All. */
    private fun pickApplet(
        ctx: Screen,
        applets: MutableList<Models.Applet>,
        picked: Consumer<String?>
    ) {
        val items: MutableList<Sheets.Item?> = ArrayList<Sheets.Item?>()
        items.add(
            Sheets.Item(
                R.drawable.ns_grid,
                "All applets",
                false,
                Runnable { picked.accept(null) })
        )
        for (applet in applets) {
            val on = if (ctx.actions.debugLog(applet.id)) " · logging" else ""
            items.add(
                Sheets.Item(
                    R.drawable.ns_list,
                    applet.name + on,
                    false,
                    Runnable { picked.accept(applet.id) })
            )
        }
        Sheets.actions(ctx.context, "Show logs for", items)
    }

    // -----------------------------------------------------------------------------------------
    // LogDetail
    fun logDetail(ctx: Screen, route: Route): View {
        ctx.title("Log entry")
        val preview = PREVIEW == route.filter
        val applet = if (route.appletId == null) null else ctx.data.applet(route.appletId)
        val line: LogLine?
        val json: JSONObject?
        try {
            json = JSONObject(if (route.logLine == null) "{}" else route.logLine)
            line = HostData.line(
                json,
                route.logLine,
                route.appletId,
                if (applet == null) route.appletId else applet.name
            )
        } catch (e: JSONException) {
            val page = Kit.Page(
                ctx.context,
                Kit.bar(ctx.context, ctx.backLabel(), Runnable { ctx.back() }, "")
            )
            page.inset(Kit.error(ctx.context, "This log line can't be read.", null), 24)
            return page.root
        }
        val page = Kit.Page(
            ctx.context,
            Kit.bar(ctx.context, ctx.backLabel(), Runnable { ctx.back() }, "")
        )

        val pills = Kit.horizontal(ctx.context)
        val tone =
            if (line.level == Models.Level.ERROR) Tone.RED else if (line.level == Models.Level.WARNING) Tone.AMBER else Tone.GRAY
        pills.addView(
            Status.pill(
                ctx.context,
                line.type + " · " + levelName(line.level).uppercase(),
                tone
            )
        )
        if (preview) {
            val layout = LinearLayout.LayoutParams(-2, -2)
            layout.setMarginStart(Brand.dp(ctx.context, 6f))
            pills.addView(Status.preview(ctx.context), layout)
        }
        page.inset(pills, 8)
        val title = line.event + (if (line.code != null) ": " + line.code else "")
        page.inset(Brand.heading(ctx.context, title, Brand.Style.HEADLINE), 8)

        val card = page.card()
        (card.getLayoutParams() as LinearLayout.LayoutParams).topMargin = Brand.dp(ctx.context, 16f)
        if (applet != null) card.add(
            Kit.keyValue(
                ctx.context,
                "Applet",
                applet.name + (if (applet.version != null) " " + applet.version else ""),
                false
            )
        )
        card.add(Kit.keyValue(ctx.context, "Area", line.category.label, false))
        card.add(Kit.keyValue(ctx.context, "Source", line.src, true))
        card.add(Kit.keyValue(ctx.context, "Event", line.event, true))
        if (line.time > 0) {
            card.add(
                Kit.keyValue(
                    ctx.context,
                    "Time",
                    SimpleDateFormat("MMM d, HH:mm:ss.SSS", Locale.getDefault()).format(
                        Date(line.time)
                    ),
                    true
                )
            )
        }
        if (line.code != null) card.add(Kit.keyValue(ctx.context, "Code", line.code, true))
        if (line.documentId != null) card.add(
            Kit.keyValue(
                ctx.context,
                "Document",
                line.documentId,
                true
            )
        )
        if (line.requestId != null) card.add(
            Kit.keyValue(
                ctx.context,
                "Request",
                line.requestId,
                true
            )
        )

        if (line.code != null) {
            page.inset(
                Status.note(
                    ctx.context,
                    if (line.level == Models.Level.ERROR) Status.Note.ERROR else Status.Note.WARN,
                    R.drawable.ns_info,
                    "What this means",
                    Copy.error(line.code)
                ), 16
            )
        }

        page.add(Kit.section(ctx.context, "Entry"))
        var pretty: String?
        try {
            pretty = json.toString(2)
        } catch (e: JSONException) {
            pretty = route.logLine
        }
        page.inset(Visuals.codeBlock(ctx.context, pretty, "Copy entry"), 0)

        if (!preview && route.appletId != null) {
            page.add(Kit.section(ctx.context, "Related"))
            val related = FrameLayout(ctx.context)
            related.addView(Kit.loading(ctx.context, 3))
            page.add(related)
            ctx.data.logs(route.appletId, LIMIT, Consumer { lines: MutableList<LogLine> ->
                related.removeAllViews()
                val around = Card(ctx.context)
                for (other in lines) {
                    if (abs(other.time - line.time) > 30000 || other.json == route.logLine || around.getChildCount() >= 6) continue
                    around.add(
                        Kit.logRow(
                            ctx.context,
                            dotColor(other),
                            levelName(other.level),
                            seconds(other.time),
                            other.type,
                            other.message,
                            Runnable {
                                ctx.push(
                                    of(Route.Name.LogDetail).applet(other.appletId)
                                        .logLine(other.json)
                                )
                            })
                    )
                }
                if (around.getChildCount() == 0) related.addView(
                    Kit.footer(
                        ctx.context,
                        "Nothing else happened within 30 seconds."
                    )
                )
                else related.addView(around, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            })
        }

        val entry = route.logLine
        page.inset(
            Controls.primary(
                ctx.context, "Report this to the developer", R.drawable.ns_bug,
                Runnable {
                    ctx.open(
                        Nav.Tab.ASSISTANT,
                        of(Route.Name.AssistantDraft).applet(route.appletId).logLine(entry)
                    )
                }), 24
        )
        page.inset(
            Controls.pair(
                ctx.context,
                Controls.secondary(
                    ctx.context,
                    "Copy as JSON",
                    R.drawable.ns_copy,
                    Runnable { Kit.copy(ctx.context, "Log entry", entry) }),
                Controls.secondary(ctx.context, "Share", R.drawable.ns_share, Runnable {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, entry)
                    ctx.activity.startActivity(Intent.createChooser(send, "Share log entry"))
                })
            ), 8
        )
        page.add(Kit.space(ctx.context, 24))
        return page.root
    }

    // -----------------------------------------------------------------------------------------
    // ExportLogs (modal)
    fun exportLogs(ctx: Screen, route: Route): View {
        ctx.title("Export logs")
        val applets = ctx.data.applets()
        var applet = if (route.appletId == null) null else ctx.data.applet(route.appletId)
        if (applet == null) {
            for (each in applets) if (ctx.actions.debugLogExists(each.id)) {
                applet = each
                break
            }
        }
        val page = Kit.Page(
            ctx.context,
            Kit.flowBar(ctx.context, "Cancel", Runnable { ctx.back() }, null, null)
        )
        page.inset(Brand.heading(ctx.context, "Export logs", Brand.Style.LARGE_TITLE), 8)
        page.add(
            Kit.footer(
                ctx.context,
                "Save a detailed log as a JSONL file you can attach to a bug report."
            )
        )

        val picker = page.card()
        (picker.getLayoutParams() as LinearLayout.LayoutParams).topMargin =
            Brand.dp(ctx.context, 16f)
        picker.add(
            Kit.Row(ctx.context).title("Applet")
                .value(if (applet == null) "Choose" else applet.name).chevron()
                .click(Runnable {
                    val items: MutableList<Sheets.Item?> = ArrayList<Sheets.Item?>()
                    for (each in applets) {
                        val has = if (ctx.actions.debugLogExists(each.id)) "" else " · no log"
                        items.add(
                            Sheets.Item(
                                R.drawable.ns_list, each.name + has, false,
                                Runnable { ctx.nav.replace(of(Route.Name.ExportLogs).applet(each.id)) })
                        )
                    }
                    Sheets.actions(ctx.context, "Export logs for", items)
                }).build()
        )
        val exists = applet != null && ctx.actions.debugLogExists(applet.id)
        if (applet != null) {
            val state = ctx.data.logState(applet.id)
            val size = Kit.footer(ctx.context, if (exists) "≈ " + Copy.size(state.bytes) else "")
            page.add(size)
            if (exists) {
                val id = applet.id
                ctx.data.logs(
                    id,
                    Int.MAX_VALUE,
                    Consumer { lines: MutableList<LogLine> ->
                        size.setText(
                            "≈ " + Copy.size(state.bytes) + " · " + Copy.count(
                                lines.size,
                                "entry",
                                "entries"
                            )
                        )
                    })
            } else {
                size.setText(applet.name + " has no detailed log. Turn it on in Logs, then use the applet.")
            }
        }

        if (ctx.previews.on()) {
            val later = "Not available yet"
            page.add(Kit.sectionPreview(ctx.context, "Time range"))
            val range: View = Controls.segmented(
                ctx.context,
                arrayOf<String>("1 h", "24 h", "7 days"),
                1,
                IntConsumer { index: Int -> })
            setEnabled(range, false)
            range.setAlpha(0.5f)
            page.inset(range, 0)
            page.add(Kit.sectionPreview(ctx.context, "Include"))
            val include = page.card()
            val parts = arrayOf<Array<String?>>(
                arrayOf<String?>("Moksha host & shell logs", null, "1"),
                arrayOf<String?>("Page agent inputs & snapshots", null, "1"),
                arrayOf<String?>("Servelet logs", null, "1"),
                arrayOf<String?>("Console messages", null, "1"),
                arrayOf<String?>("Snapshot contents", "The records read from pages", "0")
            )
            for (part in parts) include.add(
                disabledSwitch(
                    ctx,
                    part[0],
                    part[1],
                    "1" == part[2],
                    later
                )
            )
            page.add(Kit.sectionPreview(ctx.context, "Privacy"))
            val privacy = page.card()
            privacy.add(disabledSwitch(ctx, "Redact cookies & tokens", "Always on", true, later))
            privacy.add(disabledSwitch(ctx, "Remove URL query strings", null, true, later))
            privacy.add(disabledSwitch(ctx, "Hide record contents", null, true, later))
            page.add(Kit.previewFooter(ctx.context))
        }
        page.inset(
            Status.note(
                ctx.context, Status.Note.INFO, R.drawable.ns_shield, null,
                "Logs hide URL paths. The other privacy options are previews."
            ), 16
        )

        if (ctx.previews.on()) {
            val attach: View = Controls.primary(
                ctx.context,
                "Attach to a new issue",
                R.drawable.ns_issue,
                Runnable {})
            attach.setEnabled(false)
            page.inset(attach, 24)
            page.add(Kit.footer(ctx.context, Copy.COMING_LATER))
        }
        val id = if (applet == null) null else applet.id
        val share: View = Controls.secondary(
            ctx.context,
            "Share…",
            R.drawable.ns_share,
            Runnable { ctx.actions.shareDebugLog(id) })
        share.setEnabled(exists)
        page.inset(share, 16)
        val save: View = Controls.text(
            ctx.context,
            "Save to Downloads",
            Runnable { ctx.actions.saveDebugLog(id) })
        save.setEnabled(exists)
        page.inset(save, 8)
        page.add(Kit.space(ctx.context, 24))
        return page.root
    }

    private fun disabledSwitch(
        ctx: Screen,
        title: String?,
        subtitle: String?,
        on: Boolean,
        reason: String?
    ): View {
        val row = Controls.switchRow(
            ctx.context,
            0,
            0,
            title,
            subtitle,
            on,
            null,
            Consumer { value: Boolean? -> })
        setEnabled(row, false)
        row.setAlpha(0.5f)
        row.setContentDescription(
            Kit.join(
                title,
                subtitle,
                if (on) "On" else "Off",
                mutableListOf<String?>(reason)
            )
        )
        return row
    }

    private fun setEnabled(view: View, on: Boolean) {
        view.setEnabled(on)
        if (view is ViewGroup) {
            val group = view
            for (i in 0..<group.getChildCount()) setEnabled(group.getChildAt(i), on)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Diagnostics
    fun diagnostics(ctx: Screen, route: Route?): View {
        ctx.title("Diagnostics")
        val page = Kit.Page(ctx.context, null)
        val intro = Brand.text(ctx.context, "Running checks…", Brand.Style.SUBTITLE, Brand.MUTED)
        page.add(
            Kit.backTitle(
                ctx.context,
                ctx.backLabel(),
                Runnable { ctx.back() },
                "Diagnostics",
                null
            )
        )
        page.inset(intro, 0)
        page.add(Kit.section(ctx.context, "Checks"))
        val checks = FrameLayout(ctx.context)
        checks.addView(Kit.loading(ctx.context, 8))
        page.add(checks)
        val previews = FrameLayout(ctx.context)
        page.add(previews)
        val buttons = Kit.vertical(ctx.context)
        page.add(buttons)
        val info = ctx.data.runtimeInfo()

        ctx.data.diagnostics(Consumer { results: MutableList<DiagnosticCheck> ->
            checks.removeAllViews()
            val wired = Card(ctx.context)
            val sample = Card(ctx.context)
            var count = 0
            var attention = 0
            val summary = StringBuilder(
                "Moksha diagnostics · " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(
                    Date()
                ) + "\n"
            )
            summary.append("Moksha ").append(info.versionName).append(" (").append(info.buildType)
                .append(") · Android ")
                .append(Build.VERSION.RELEASE).append(" · ").append(Build.MODEL).append("\n")
            for (check in results) {
                if (check.preview) {
                    if (ctx.previews.on()) sample.add(checkRow(ctx, check))
                    continue
                }
                count++
                if (check.state == CheckState.WARNING || check.state == CheckState.FAILED) attention++
                wired.add(checkRow(ctx, check))
                summary.append(stateMark(check.state)).append(' ').append(check.title).append(": ")
                    .append(if (check.value == null) "" else check.value + " · ")
                    .append(if (check.detail == null) "" else check.detail).append("\n")
            }
            checks.addView(wired, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            if (sample.getChildCount() > 0) {
                val column = Kit.vertical(ctx.context)
                column.addView(Kit.sectionPreview(ctx.context, "Not reported yet"))
                column.addView(sample, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
                column.addView(Kit.previewFooter(ctx.context))
                previews.addView(column)
            }
            intro.setText(
                ("Checked just now · " + Copy.count(count, "check", "checks") + " · "
                        + (if (attention == 0) "all passed" else Copy.count(
                    attention,
                    "needs",
                    "need"
                ) + " attention"))
            )
            val text = summary.toString()
            buttons.addView(
                Controls.block(
                    ctx.context,
                    Controls.primary(
                        ctx.context,
                        "Run all checks again",
                        R.drawable.ns_refresh,
                        Runnable { ctx.refresh() }),
                    24
                )
            )
            buttons.addView(
                Controls.block(
                    ctx.context, Controls.secondary(
                        ctx.context, "Copy diagnostics summary", R.drawable.ns_copy,
                        Runnable { Kit.copy(ctx.context, "Diagnostics", text) }), 8
                )
            )
            if (ctx.previews.on()) {
                buttons.addView(Kit.sectionPreview(ctx.context, "Report"))
                val report = Card(ctx.context)
                report.add(
                    Kit.Row(ctx.context).tile(R.drawable.ns_file, Brand.TILE_ASSISTANT)
                        .title("Generate bug report")
                        .subtitle(Copy.COMING_LATER).enabled(false, "Not available yet").build()
                )
                buttons.addView(report, Kit.margins(ctx.context, Brand.CARD_MARGIN, 0, 0))
            }
            val footer =
                "Moksha " + info.versionName + (if (ctx.previews.on()) " · Hacklet SDK " + info.sdkVersion + " · manifest schema " + info.manifestSchema else "")
            buttons.addView(Kit.footer(ctx.context, footer))
        })
        return page.root
    }

    private fun stateMark(state: CheckState): String {
        when (state) {
            CheckState.OK -> return "[ok]"
            CheckState.WARNING -> return "[warn]"
            CheckState.FAILED -> return "[fail]"
            else -> return "[info]"
        }
    }

    private fun checkRow(ctx: Screen, check: DiagnosticCheck): View {
        var icon = R.drawable.ns_check_circle
        var tile = Brand.TILE_RUNTIME
        val id = if (check.id == null) "" else check.id
        if (id == "webview") {
            icon = R.drawable.ns_globe
            tile = Brand.TILE_UPDATES
        } else if (id == "gecko") {
            icon = R.drawable.ns_compass
            tile = Brand.TILE_LOGS
        } else if (id == "bundles") {
            icon = R.drawable.ns_shield
            tile = Brand.TILE_SITES
        } else if (id.startsWith("applet:")) {
            icon = R.drawable.ns_grid
            tile = Brand.TILE_APPLETS
        } else if (id == "storage") {
            icon = R.drawable.ns_database
            tile = Brand.TILE_STORAGE
        } else if (id == "network") {
            icon = R.drawable.ns_wifi
            tile = Brand.TILE_UPDATES
        } else if (id == "clock") {
            icon = R.drawable.ns_clock
            tile = Brand.TILE_RUNTIME
        } else if (id == "updates") {
            icon = R.drawable.ns_arrow_up
            tile = Brand.TILE_UPDATES
        } else if (id == "rate") {
            icon = R.drawable.ns_pulse
            tile = Brand.TILE_FACTORY
        } else if (id == "servelets") {
            icon = R.drawable.ns_server
            tile = Brand.TILE_SERVELETS
        } else if (id == "pending") {
            icon = R.drawable.ns_inbox
            tile = Brand.TILE_FACTORY
        } else if (id == "crash") {
            icon = R.drawable.ns_bolt
            tile = Brand.TILE_NOTIFICATIONS
        }
        var value = if (check.value == null) "" else check.value
        val color: Int
        when (check.state) {
            CheckState.OK -> {
                color = Brand.PILL_GREEN_FG
                value = "✓ " + value
            }

            CheckState.WARNING -> {
                color = Brand.PILL_AMBER_FG
                value = "! " + value
            }

            CheckState.FAILED -> {
                color = Brand.DANGER
                value = "✕ " + value
            }

            else -> color = Brand.MUTED
        }
        val row = Kit.Row(ctx.context).tile(icon, tile).title(check.title).subtitle(check.detail)
            .value(value.trim { it <= ' ' }).valueColor(color)
            .state(check.state.name.lowercase())
        if (id == "storage") row.chevron().click(Runnable { ctx.push(Route.Name.StorageOverview) })
        else if (id == "servelets") row.chevron().click(Runnable { ctx.push(Route.Name.Servelets) })
        else if (id.startsWith("applet:")) row.chevron().click(Runnable {
            ctx.open(
                Nav.Tab.APPLETS, of(
                    Route.Name.AppletDetail
                ).applet(id.substring(7))
            )
        })
        return row.build()
    }
    // -----------------------------------------------------------------------------------------
    // Logs
    /** What the Logs page filters by; it lives as long as the page's views. */
    private class Filter {
        var chip: Int = 0
        var query: String = ""
        var paused: Boolean = false
        var behind: Boolean = false
        var lines: MutableList<LogLine> = ArrayList<LogLine>()
    }
}
