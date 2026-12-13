package net.sitekings.hermeshq.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.attachments.MediaLoadError
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.group
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * One open Bot Screen, view only (upstream `ScreenSession` + `ScreenshotFeed`, docs/spec/3x-screen.md §4–§5): asks
 * `display.status`, then either observes the live desktop over the display socket (RFB), or, on a gateway that can't
 * share a screen, polls the bot's newest stored computer or browser screenshot. Taking control is not offered on Android.
 */
class ScreenController(private val conn: GatewayConnection, val profile: String, val name: String, private val scope: CoroutineScope, cacheDir: File) {
    var phase by mutableStateOf<ScreenPhase>(ScreenPhase.Connecting)
        private set
    var status by mutableStateOf<ScreenStatus?>(null)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pictureSize by mutableStateOf(IntSize.Zero)
        private set
    var starting by mutableStateOf(false)
        private set
    var shot by mutableStateOf<ScreenShot?>(null)
        private set
    var shotPicture by mutableStateOf<ImageBitmap?>(null)
        private set
    var shotState by mutableStateOf(ShotState.SEARCHING)
        private set
    var frames by mutableIntStateOf(0)
        private set

    private val media = MediaLoader(conn.http, File(cacheDir, "screen-shots"))
    private var socket: WebSocket? = null
    private var work: Job? = null
    private var poll: Job? = null
    private var closed = false

    /** Reads the status and attaches (or falls back). Again from Try Again, Check Again and Reconnect. */
    fun open() {
        if (closed) return
        work?.cancel()
        dropSocket()
        if (conn.http.isDemo) {
            phase = ScreenPhase.Ended(net.sitekings.hermeshq.demo.DemoGateway.NOT_AVAILABLE_TITLE,
                "View Screen shows the computer running Hermes. Connect your own gateway to see it.")
            return
        }
        phase = ScreenPhase.Connecting
        work = scope.launch {
            var unavailable = false
            val read = try {
                ScreenStatus.parse(conn.call("display.status", ScreenWire.profileParams(profile), ScreenWire.STATUS_TIMEOUT_MS))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (ScreenWire.isUnavailable(e)) { unavailable = true; null } else { phase = ScreenPhase.NoAnswer(ScreenWire.message(e)); return@launch }
            }
            status = read
            ScreenKinds.note(conn.http.account.key, ScreenWire.tone(unavailable, read))
            val next = ScreenWire.phase(unavailable, read)
            phase = next
            when (next) {
                is ScreenPhase.Fallback -> startPolling()
                ScreenPhase.Attaching -> attach()
                else -> stopPolling()
            }
        }
    }

    /** Start Screen (`display.start`), then attach. */
    fun start() {
        if (starting) return
        starting = true
        work?.cancel()
        work = scope.launch {
            try {
                conn.call("display.start", ScreenWire.profileParams(profile), ScreenWire.START_TIMEOUT_MS)
                starting = false
                open()
            } catch (e: CancellationException) { starting = false; throw e } catch (e: Exception) {
                starting = false
                phase = ScreenPhase.Ended("Couldn’t Start the Screen", ScreenWire.sentence(ScreenWire.message(e)))
            }
        }
    }

    private suspend fun attach() {
        stopPolling()
        val observed = try {
            ScreenObserved.parse(conn.call("display.observe", ScreenWire.observeParams(profile, null), ScreenWire.OBSERVE_TIMEOUT_MS))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            phase = ScreenPhase.Ended("Couldn’t Connect", ScreenWire.sentence(ScreenWire.message(e))); return
        }
        if (observed == null) { phase = ScreenPhase.Ended("Couldn’t Connect", "The gateway’s answer could not be read."); return }
        status = observed.status
        val url = ScreenWire.socketUrl(conn.http.baseUrl, observed.path, observed.ticket)
        if (url == null) { phase = ScreenPhase.Ended("Couldn’t Connect", "This gateway’s address can’t carry a screen."); return }
        val client = conn.http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(url).build(), Listener())
    }

    private inner class Listener : WebSocketListener() {
        private val parser = RfbParser()
        private var shown: Bitmap? = null
        private var spare: Bitmap? = null
        private var ended = false

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (ended) return
            val out = try { parser.feed(bytes.toByteArray()) } catch (e: RfbException) {
                Log.i(TAG, "stream ended: ${e.reason.substringBefore(':')}")
                end(webSocket, "Disconnected", "The screen sent something HQ can’t show.")
                return
            }
            out.send.forEach { webSocket.send(ByteString.of(*it)) }
            val buffer = parser.framebuffer ?: return
            if (out.ready) scope.launch { phase = ScreenPhase.Live }
            if (out.updates > 0) {
                publish(buffer)
                webSocket.send(ByteString.of(*RfbMessage.updateRequest(!out.resized, buffer.width, buffer.height)))
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) = Unit

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            val (title, detail) = ScreenWire.ending(code, name)
            end(webSocket, title, detail)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (ended || closed) return
            val (title, detail) = ScreenWire.ending(null, name)
            end(webSocket, title, detail)
        }

        private fun end(webSocket: WebSocket, title: String, detail: String?) {
            if (ended) return
            ended = true
            webSocket.cancel() // never a 1000/1001 close: that would hand the screen back to the bot
            if (!closed) scope.launch { if (socket === webSocket) { socket = null; phase = ScreenPhase.Ended(title, detail) } }
        }

        /** The finished frame into the spare bitmap, then swapped in on the main thread (no tearing). */
        private fun publish(buffer: RfbFramebuffer) {
            val target = spare?.takeIf { it.width == buffer.width && it.height == buffer.height }
                ?: Bitmap.createBitmap(buffer.width, buffer.height, Bitmap.Config.ARGB_8888)
            target.setPixels(buffer.pixels, 0, buffer.width, 0, 0, buffer.width, buffer.height)
            spare = shown?.takeIf { it.width == buffer.width && it.height == buffer.height }
            shown = target
            val image = target.asImageBitmap()
            scope.launch {
                picture = image
                pictureSize = IntSize(buffer.width, buffer.height)
                frames++
            }
        }
    }

    // ---- Latest screenshots ---------------------------------------------------------------------------------

    private var seen: String? = null
    private var failures = 0

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (isActive) {
                pollOnce()
                delay(POLL_MS)
            }
        }
    }

    private fun stopPolling() { poll?.cancel(); poll = null }

    private suspend fun pollOnce() {
        try {
            val sessions = ScreenshotRules.sessions(withContext(Dispatchers.IO) {
                conn.http.json("GET", "/api/profiles/sessions", listOf(
                    "limit" to "3", "offset" to "0", "min_messages" to "1", "archived" to "exclude", "order" to "recent", "profile" to profile,
                ))
            })
            failures = 0
            val latest = sessions.firstOrNull()
            if (latest == null) { seen = null; if (shot == null) shotState = ShotState.NONE; return }
            val mark = "${latest.first}:${latest.second}"
            if (mark == seen && shotState != ShotState.UNLOADABLE) return
            val rows = ScreenshotRules.rows(withContext(Dispatchers.IO) {
                conn.http.json("GET", "/api/sessions/${java.net.URLEncoder.encode(latest.first, "UTF-8").replace("+", "%20")}/messages",
                    listOf("limit" to (if (shot != null) "8" else "40"), "order" to "latest", "profile" to profile))
            })
            seen = mark
            val next = ScreenshotRules.latestShot(rows)
            if (next == null) { if (shot == null) shotState = ShotState.NONE; return }
            val current = shot
            if (current != null && shotState != ShotState.UNLOADABLE && (current.id == next.id || (next.at ?: 0.0) < (current.at ?: 0.0))) return
            shot = next
            if (shotPicture == null) shotState = ShotState.LOADING
            load(next)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            failures++
            if (failures >= 2 && shot == null) shotState = ShotState.UNREACHABLE
        }
    }

    private suspend fun load(next: ScreenShot) {
        try {
            val bitmap = if (ToolScreenshots.isInline(next.src)) withContext(Dispatchers.Default) {
                val bytes = Base64.decode(next.src.substringAfter(','), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw MediaLoadError(MediaLoadError.Kind.UNDECODABLE)
            } else media.image(profile, next.src, null, 1600)
            if (shot?.id == next.id) { shotPicture = bitmap.asImageBitmap(); shotState = ShotState.SHOWN }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val gone = (e as? MediaLoadError)?.kind == MediaLoadError.Kind.NOT_FOUND || (e as? GatewayError)?.status in setOf(404, 410)
            if (shot?.id == next.id) shotState = if (gone) ShotState.EXPIRED else ShotState.UNLOADABLE
        }
    }

    /** "<caption> · <age>". */
    fun caption(now: Double = System.currentTimeMillis() / 1000.0): String {
        val s = shot ?: return ""
        return listOf(s.caption, ScreenshotRules.shotAge(s.at, now)).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    private fun dropSocket() { socket?.cancel(); socket = null }

    /** The viewer closed: the socket drops without handing the screen back, the poll stops. */
    fun close() {
        closed = true
        work?.cancel()
        stopPolling()
        dropSocket()
    }

    companion object {
        private const val TAG = "HQScreen"
        const val POLL_MS = 3_000L
    }
}

/** "<bot>’s Screen" (upstream `ScreenViewerController`, view only). Back closes it. */
@Composable
fun BotScreenPage(conn: GatewayConnection?, profile: String, name: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val title = "${name.ifBlank { "This bot" }}’s Screen"
    if (conn == null) {
        SettingsPage(title, onClose) { item { SectionFooter("Not connected to your gateway.") } }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val screen = remember(conn, profile) { ScreenController(conn, profile, name, scope, context.cacheDir) }
    LaunchedEffect(screen) { screen.open() }
    DisposableEffect(screen) { onDispose { screen.close() } }

    SettingsPage(title, onClose) {
        when (val p = screen.phase) {
            ScreenPhase.Connecting, ScreenPhase.Attaching -> item(key = "connecting") { Waiting("Connecting to the screen…") }
            is ScreenPhase.NoAnswer -> {
                val lead = p.reason?.let { ScreenWire.sentence(ScreenWire.plain(it)) } ?: "The screen’s status never arrived."
                group("no-answer", header = "Couldn’t Reach $name’s Screen", footer = lead) { ActionRow("Try Again") { screen.open() } }
            }
            ScreenPhase.Missing -> {
                val command = screen.status?.installCommand
                group(
                    "missing", header = "Screen Add-on Missing",
                    footer = "Your gateway needs a desktop add-on before $name can have a screen." + if (command != null) " Whoever looks after it can run this there:" else "",
                ) {
                    command?.let { Text(it, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, modifier = Modifier.padding(16.dp)) }
                    ActionRow("Check Again") { screen.open() }
                    if (command != null) ActionRow("Copy") { copy(context, command) }
                }
            }
            ScreenPhase.Off -> {
                val note = screen.status?.placement?.takeIf { it.startsWith("terminal:") }?.let { "Screen runs inside the ${it.removePrefix("terminal:")} sandbox, with the terminal." }
                group("off", header = "Screen Is Off", footer = listOfNotNull("Start this bot’s desktop to watch what it does.", note).joinToString(" ")) {
                    ActionRow(if (screen.starting) "Starting…" else "Start Screen", enabled = !screen.starting) { screen.start() }
                }
            }
            is ScreenPhase.Ended -> group("ended", header = ScreenWire.plain(p.title), footer = p.detail?.let(ScreenWire::plain)) {
                ActionRow("Reconnect") { screen.open() }
            }
            ScreenPhase.Live -> {
                item(key = "live") { LivePicture(screen) }
                group("about", footer = if (screen.status?.isMac == true) "This is the Mac’s own screen, shared by all bots on this Mac." else "View only. Pinch to zoom.") {
                    ScreenWire.screenLabel(screen.status).takeIf { it.isNotEmpty() }?.let { InfoRow("Screen", it) }
                    InfoRow("Status", if (screen.status?.lease?.holder == ScreenHolder.HUMAN) "Someone has control" else "$name has control")
                }
            }
            is ScreenPhase.Fallback -> {
                val (heading, detail) = ScreenshotRules.heading(p.reason, name, screen.status?.blocker)
                item(key = "heading") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp)) {
                        Text(heading, style = HQType.headline, color = HQColors.label)
                        Text(detail, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                item(key = "shot") { ShotPicture(screen) }
            }
        }
    }
}

@Composable
private fun Waiting(text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Text(text, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 12.dp))
    }
}

/** The live desktop, fitted to the width; pinch to zoom and drag to pan. */
@Composable
private fun LivePicture(screen: ScreenController) {
    val image = screen.picture
    val size = screen.pictureSize
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoom = rememberTransformableState { change, pan, _ ->
        scale = (scale * change).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    val ratio = if (size.width > 0 && size.height > 0) size.width.toFloat() / size.height else 16f / 10f
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black)
            .aspectRatio(ratio).transformable(zoom).semantics { contentDescription = "${screen.name}’s screen" },
        Alignment.Center,
    ) {
        if (image == null) CircularProgressIndicator()
        else Canvas(Modifier.matchParentSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)) {
            screen.frames // redraw on every finished frame
            drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(this.size.width.toInt(), this.size.height.toInt()), dstOffset = IntOffset.Zero)
        }
    }
}

/** The newest screenshot and its caption, or the line that says why there is none. */
@Composable
private fun ShotPicture(screen: ScreenController) {
    val image = screen.shotPicture
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SettingsColors.card).heightIn(min = 180.dp)
                .then(if (image != null) Modifier.aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1)) else Modifier),
            Alignment.Center,
        ) {
            if (image != null && screen.shotState != ShotState.EXPIRED) {
                Canvas(Modifier.matchParentSize().semantics { contentDescription = screen.shot?.caption ?: "Screenshot" }) {
                    drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
                }
            } else {
                Text(ScreenshotRules.emptyLine(screen.shotState, screen.name), style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(24.dp))
            }
        }
        screen.caption().takeIf { it.isNotEmpty() }?.let {
            Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 6.dp))
        }
    }
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Command", text))
}
