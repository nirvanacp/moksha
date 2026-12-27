package applet

import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import applet.android.R
import computer.nirvana.moksha.runtime.*
import computer.nirvana.moksha.sdk.*
import kotlinx.coroutines.*

private const val SITE = "__HOST__"
private const val MOKSHA = "@nirvanacp/moksha"

// Change these colours to give the app its own look: background, card, button, text, quiet text, lines and accent.
private val day = Palette(false, 0xfffbf7ef, 0xffffffff, 0xfff0ebe4, 0xff1e1419, 0xff5e5157, 0xffe7e2e4, 0xff5e1a14)
private val night = Palette(true, 0xff15181d, 0xff1e2228, 0xff262b33, 0xffe9eaed, 0xff9da3ae, 0xff2d323a, 0xffefa37f)

/**
 * The app's one screen. onCreate draws it and opens a session, and mount loads the website behind it.
 *
 * page.ts already reads the website's title and text. README.md shows how to put them on this screen.
 */
class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session by mutableStateOf<Session?>(null)
    private var disconnected by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugControls.install(this)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val palette = if (dark) night else day
        val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bars, bars)
        val root = FrameLayout(this)
        setContentView(root)
        fun compose() = ComposeView(this).apply { setContent { Themed(palette) { Screen() } } }
        val screen = compose()
        root.addView(screen)
        scope.launch {
            try {
                val client = Session.open(this@MainActivity, Bindings.CONFIG, Bindings.MODULE)
                session = client
                root.removeAllViews()
                // Moksha shows its own "Try again" bar when the website does not load, so the error needs no handling here.
                client.mount("main", root, screen, palette.paper.toArgb()) { }
                client.failure.collect { if (it != null) disconnect(root, ::compose) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { disconnect(root, ::compose) }
        }
    }

    /** The session ended and cannot be used again. Reconnect starts a new Activity, which opens a new one. */
    private fun disconnect(root: FrameLayout, compose: () -> ComposeView) {
        if (disconnected || isDestroyed || isFinishing) return
        disconnected = true
        session?.close()
        session = null
        root.removeAllViews()
        root.addView(compose())
    }

    /** Runs one request, such as opening the website. A failed one leaves the screen as it is. */
    private fun request(work: suspend Session.() -> Unit) {
        val client = session ?: return
        scope.launch {
            try { client.work() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }

    @Composable private fun Screen() {
        Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding()) {
            SettingsGear(Modifier.align(Alignment.End).padding(horizontal = 12.dp)) { MokshaSettings.show(this@MainActivity) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Logo()
                Label("Build Yourself\nSomething Personal", Modifier.padding(top = 32.dp).semantics { heading() }, 28,
                    weight = FontWeight.Bold, align = TextAlign.Center)
                // GitHub is another website, so it opens in a browser over the app without this site's session.
                Credit { request { openLink("main", "https://github.com/nirvanacp/moksha", WebsiteSheet(MOKSHA)) } }
                Spacer(Modifier.height(12.dp))
                if (disconnected) Action("Reconnect", tone = Tone.MAIN) { recreate() }
                else Action("Visit $SITE", tone = Tone.MAIN, enabled = session != null) {
                    request { showWebsite("main", sheet = WebsiteSheet(SITE)) }
                }
            }
        }
    }

    /** The Moksha logo, turning once every 12 seconds. Put your own drawable here. */
    @Composable private fun Logo() {
        val turn by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(12_000, easing = LinearEasing)))
        Image(painterResource(R.drawable.moksha_logo), null, Modifier.size(200.dp).graphicsLayer { rotationZ = turn },
            colorFilter = ColorFilter.tint(accent))
    }

    @Composable private fun Credit(open: () -> Unit) {
        val line = buildAnnotatedString {
            append("Built with ")
            withStyle(SpanStyle(accent)) { append(MOKSHA) }
        }
        Box(Modifier.padding(top = 4.dp).heightIn(min = 48.dp).clickable(session != null, onClick = open), Alignment.Center) {
            BasicText(line, style = TextStyle(muted, 16.sp, textAlign = TextAlign.Center))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.close()
        super.onDestroy()
    }
}
