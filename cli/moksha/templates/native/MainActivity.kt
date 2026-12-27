package applet

import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.nirvana.moksha.client.Codec
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.Destination
import computer.nirvana.moksha.client.Mode
import computer.nirvana.moksha.client.PageMove
import computer.nirvana.moksha.client.Pages
import computer.nirvana.moksha.contracts.*
import computer.nirvana.moksha.runtime.*
import computer.nirvana.moksha.sdk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

private object Text : Codec<String> {
    override fun encode(value: String) = JSONObject.quote(value)
    override fun decode(json: String) = JSONTokener(json).nextValue() as String
}
private object Empty : Codec<Unit> {
    override fun encode(value: Unit) = "{}"
    override fun decode(json: String) = Unit
}

class MainActivity : ComponentActivity() {
    private lateinit var pages: Pages
    private lateinit var screen: ComposeView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var client: Session? = null
    private var note by mutableStateOf("")
    private var status by mutableStateOf("Opening page…")
    /** Null until the website has answered. The screen shows placeholders meanwhile. */
    private var lines by mutableStateOf<List<String>?>(null)
    private var thumbnail by mutableStateOf<android.graphics.Bitmap?>(null)
    private var revision: String? = null
    private var notes by mutableStateOf(false)
    private var busy by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        computer.nirvana.moksha.runtime.DebugControls.install(this)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val palette = if (dark) Dark else Light
        val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bars, bars)
        pages = Pages(this, 0x1f000000).apply { setBackgroundColor(palette.paper.toArgb()) }
        // The website and the screen share one frame, and that frame moves as a page.
        val root = FrameLayout(this)
        pages.addView(root)
        setContentView(pages)
        screen = ComposeView(this).apply { setContent { Themed(palette) { Reader() } } }
        root.addView(screen)
        fun recover() {
            if (isDestroyed || isFinishing) return
            client = null
            lines = null
            thumbnail = null
            root.removeAllViews()
            root.addView(ComposeView(this).apply {
                setContent {
                    Themed(palette) {
                        Box(Modifier.fillMaxSize().background(paper).safeContentPadding(), Alignment.Center) {
                            Blank("Reader disconnected") {
                                Action("Reconnect", tone = Tone.MAIN) { recreate() }
                                SettingsGear { MokshaSettings.show(this@MainActivity) }
                            }
                        }
                    }
                }
            })
        }
        val leave = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = runAction { returnHome() }
        }
        onBackPressedDispatcher.addCallback(this, leave)
        scope.launch { snapshotFlow { notes }.collectLatest { leave.isEnabled = it } }
        scope.launch {
            try {
                val service = LocalService { operation, value ->
                    require(operation == "count")
                    value.toString().length.toString() + " characters saved"
                }
                val session = Session.open(this@MainActivity, Bindings.CONFIG, Bindings.MODULE,
                    services = mapOf("summary" to service), restore = setOf("notes"))
                notes = session.initial.name == "notes"
                client = session
                scope.launch {
                    session.failure.collectLatest { if (it != null && client === session) recover() }
                }
                root.removeView(screen)
                session.mount("main", root, screen, palette.paper.toArgb()) {
                    status = "Unable to open the website"
                }
                session.get("notes", "draft", Text)?.let { note = it.value; revision = it.revision }
                val query = Query("main", "entries", emptyMap(), "memory", listOf("title"), "memory")
                session.observe(query, Bounds(0, 12)) { Bindings.Row_entries(it).field_title }.use { feed ->
                    feed.states.collectLatest { result ->
                        when (result) {
                            is FeedState.Rows -> {
                                lines = result.items.map { it.value }
                                if (status == "Opening page…") status = "Ready"
                            }
                            is FeedState.Failed -> { lines = emptyList(); status = "Reader unavailable" }
                            else -> lines = null
                        }
                    }
                }
            } catch (failure: CancellationException) { throw failure }
            catch (_: Exception) {
                client?.close()
                recover()
            }
        }
    }

    private fun runAction(work: suspend Session.() -> Unit) {
        val session = client ?: return
        if (busy) return
        busy = true
        scope.launch {
            try { session.work() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "Could not complete that request" }
            finally { busy = false }
        }
    }

    private suspend fun Session.returnHome() {
        if (!back()) navigate(Destination("home"), Mode.REPLACE)
        pages.turn(PageMove.BACK, screen)
        status = "Ready"
        notes = false
    }

    @Composable private fun Button(label: String, tone: Tone = Tone.SOFT, work: suspend Session.() -> Unit) =
        Action(label, Modifier.fillMaxWidth(), tone, !busy) { runAction(work) }

    @Composable private fun Reader() {
        Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(if (notes) "Notebook" else "Reading room", Modifier.semantics { heading() }, 28, weight = FontWeight.Bold)
                    Label(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, 14, muted)
                }
                SettingsGear { MokshaSettings.show(this@MainActivity) }
            }
            Working(busy)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (notes) Editor() else Entries()
            }
        }
    }

    @Composable private fun Entries() {
        val rows = lines
        when {
            rows == null -> Loading { Group { repeat(4) { place -> Line(place) { Bone(if (place % 2 == 0) .8f else .55f, size = 17) } } } }
            rows.isEmpty() -> if (status != "Reader unavailable") Blank("Nothing here yet")
            else -> Group { rows.forEachIndexed { place, line -> Line(place) { Label(line, size = 17) } } }
        }
        Button("Open notebook", Tone.MAIN) {
            val next = navigate(Destination("notes")).name == "notes"
            pages.turn(PageMove.FORWARD, screen)
            status = "Ready"
            notes = next
        }
        Button("View website") { showWebsite("main", sheet = WebsiteSheet("Reading room", "Close to return to the applet")) }
        Button("Toggle bookmark") {
            check(verifyAccount("main"))
            val id = UUID.randomUUID().toString()
            val submission = Submission("main", "select", "page", id, id, actionRevision("main", "select", "page"))
            val receipt = perform(submission, Unit, Empty).await()
            status = "Bookmark: " + receipt.status
            if (receipt.status == "confirmed") markReviewed(submission)
        }
    }

    /** The placeholder and the real row share this layout, so loading moves nothing. */
    @Composable private fun Line(place: Int, content: @Composable () -> Unit) {
        if (place > 0) Divider(Modifier.padding(start = Gutter))
        Box(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 14.dp)) { content() }
    }

    @Composable private fun Editor() {
        val shape = RoundedCornerShape(14.dp)
        BasicTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth().heightIn(min = 120.dp)
            .semantics { contentDescription = "My note" }.background(card, shape).border(1.dp, line, shape).padding(14.dp),
            textStyle = TextStyle(ink, 17.sp, lineHeight = 24.sp), cursorBrush = SolidColor(accent),
            decorationBox = { edit ->
                Box {
                    if (note.isEmpty()) Label("My note", size = 17, color = muted)
                    edit()
                }
            })
        Button("Save note", Tone.MAIN) {
            val text = note
            try {
                revision = put("notes", "draft", text, revision, Text)
            } catch (failure: ClientFailure) {
                if (failure.code != FailureCode.conflict) throw failure
                val latest = get("notes", "draft", Text)
                revision = latest?.revision
                status = "Note changed elsewhere. Save again to replace the newer note."
                return@Button
            }
            status = call("summary", "count", text, Text, Text)
        }
        Button("Choose image") {
            val image = pickFiles(listOf("image/*")).firstOrNull() ?: return@Button
            try { thumbnail = preview(image, 512, 256) } finally { release(image) }
        }
        thumbnail?.let { Image(it.asImageBitmap(), "Selected image", Modifier.height(128.dp)) }
        Button("Back to reader") { returnHome() }
    }

    override fun onDestroy() {
        scope.cancel()
        client?.close()
        super.onDestroy()
    }
}
