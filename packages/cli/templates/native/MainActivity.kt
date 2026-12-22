package applet

import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.nirvana.moksha.client.Codec
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.Destination
import computer.nirvana.moksha.client.Mode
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
private val ink = Color(0xff242625)
private val accent = Color(0xff29534a)
private val paper = Color(0xfff8f6ef)

class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var client: Session? = null
    private var note by mutableStateOf("")
    private var status by mutableStateOf("Opening page…")
    private var lines by mutableStateOf(emptyList<String>())
    private var thumbnail by mutableStateOf<android.graphics.Bitmap?>(null)
    private var revision: String? = null
    private var notes by mutableStateOf(false)
    private var busy by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        computer.nirvana.moksha.runtime.DebugControls.install(this)
        val root = FrameLayout(this)
        setContentView(root)
        val screen = ComposeView(this).apply { setContent { Reader() } }
        fun recover() {
            if (isDestroyed || isFinishing) return
            client = null
            lines = emptyList()
            thumbnail = null
            root.removeAllViews()
            root.addView(ComposeView(this).apply {
                setContent {
                    Column(Modifier.fillMaxSize().background(paper).safeContentPadding().padding(24.dp),
                        verticalArrangement = Arrangement.Center) {
                        BasicText("Reader disconnected", style = TextStyle(ink, 24.sp, FontWeight.Bold))
                        Spacer(Modifier.height(16.dp))
                        BasicText("Reconnect", Modifier.fillMaxWidth().background(accent, RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { recreate() }.padding(16.dp),
                            style = TextStyle(Color.White, 16.sp))
                    }
                }
            })
        }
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
                session.mount("main", root, screen, 0xfff8f6ef.toInt()) {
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
                            else -> lines = emptyList()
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

    @Composable private fun Button(label: String, work: suspend Session.() -> Unit) {
        BasicText(label, Modifier.fillMaxWidth().background(accent, RoundedCornerShape(12.dp))
            .clickable(enabled = !busy, role = Role.Button) { runAction(work) }
            .padding(16.dp), style = TextStyle(Color.White, 16.sp, FontWeight.Medium))
    }

    @Composable private fun Reader() {
        Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (notes) {
                BasicText("Notebook", style = TextStyle(ink, 32.sp, FontWeight.Bold))
                BasicText(status, style = TextStyle(accent, 15.sp))
                Button("Back to reader") {
                    if (!back()) navigate(Destination("home"), Mode.REPLACE)
                    notes = false
                }
                Editor()
                return@Column
            }
            BasicText("Reading room", style = TextStyle(ink, 32.sp, FontWeight.Bold))
            for (line in lines) BasicText(line, style = TextStyle(ink, 18.sp))
            BasicText(status, style = TextStyle(accent, 15.sp))
            Button("View website") { showWebsite("main") }
            Button("Toggle bookmark") {
                check(verifyAccount("main"))
                val id = UUID.randomUUID().toString()
                val submission = Submission("main", "select", "page", id, id, actionRevision("main", "select", "page"))
                val receipt = perform(submission, Unit, Empty).await()
                status = "Bookmark: " + receipt.status
                if (receipt.status == "confirmed") markReviewed(submission)
            }
            Button("Open notebook") {
                notes = navigate(Destination("notes")).name == "notes"
            }
        }
    }

    @Composable private fun Editor() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText("My note", style = TextStyle(ink, 19.sp, FontWeight.Bold))
            BasicTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth().heightIn(min = 72.dp)
                .semantics { contentDescription = "My note" }
                .background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp), textStyle = TextStyle(ink, 17.sp))
            Button("Save note") {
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
        }
    }

    override fun onDestroy() {
        scope.cancel()
        client?.close()
        super.onDestroy()
    }
}
