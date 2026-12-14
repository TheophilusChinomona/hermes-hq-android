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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import net.sitekings.hermeshq.chat.attachments.MediaLoadError
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.NavRow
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
 * One open Bot Screen (upstream `ScreenSession` + `ScreenshotFeed`, docs/spec/3x-screen.md §4–§5): asks
 * `display.status`, then either observes the live desktop over the display socket (RFB), or, on a gateway that can't
 * share a screen, polls the bot's newest stored computer or browser screenshot. Take Control takes the lease
 * (`display.lease.acquire`); while this phone holds it, pointer and key events go to the screen.
 */
class ScreenController(
    private val conn: GatewayConnection, val profile: String, val name: String, private val scope: CoroutineScope, cacheDir: File,
    private val holds: ScreenHolds,
) {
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
    /** The id `display.observe` minted for this viewer (its lease is held by this id's hash). */
    var viewerId by mutableStateOf<String?>(null)
        private set
    /** A lease call is running: both buttons wait. */
    var leaseBusy by mutableStateOf(false)
        private set
    /** The failed call's words, with Dismiss. */
    var error by mutableStateOf<String?>(null)
    /** A short pill over the bar (control taken away, the gesture line, nothing to paste). */
    var notice by mutableStateOf<String?>(null)
    /** Where the pointer is on the desktop while in control. */
    val pointer = ScreenPointer()
    var pointerMoves by mutableIntStateOf(0)
        private set
    /** The local view: zoom (1 to 5) and pan of the drawn desktop. */
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set

    fun zoomBy(change: Float, by: Offset) {
        zoom = (zoom * change).coerceIn(1f, 5f)
        pan = if (zoom == 1f) Offset.Zero else pan + by
    }

    fun fit() { zoom = 1f; pan = Offset.Zero }
    /** The left button is held (a drag): moves carry it. */
    var buttonMask = 0
        private set

    /** This phone holds the screen's control. */
    val mine: Boolean get() = ScreenWire.holds(status?.lease, viewerId)
    private val account: String get() = conn.http.account.key
    /** A hold saved by an earlier run that the lease still names (§5.8): "You were in control". */
    val held: SavedHold? get() = ScreenHolds.heldBefore(holds.saved(account, profile), status?.lease, viewerId)
    /** Another viewer (not an earlier run of this phone) holds the screen. */
    val otherHolds: Boolean get() = status?.lease?.holder == ScreenHolder.HUMAN && !mine && held == null
    /** The Mac screen plugin's word on control (read every 15 s while a Mac screen is live). */
    var mac by mutableStateOf<MacScreen?>(null)
        private set
    /** On a Mac, control needs the plugin's word that input is ready. */
    val canTake: Boolean get() = status?.isMac != true || mac?.inputReady == true
    private val health = MacScreenHealthReader { route -> withContext(Dispatchers.IO) { conn.http.json("GET", route, timeoutS = 8) } }
    private var healthJob: Job? = null
    private var evictions = ArrayDeque<Long>()
    private var noticeJob: Job? = null
    private var events: Job? = null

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
        if (events == null) events = scope.launch {
            conn.events.collect { e ->
                val lease = ScreenWire.eventLease(e.type, e.payload, status?.profileKey) ?: return@collect
                val now = status ?: return@collect
                if (!lease.isOlder(now.lease)) setLease(lease)
            }
        }
        work = scope.launch {
            var unavailable = false
            val read = try {
                ScreenStatus.parse(conn.call("display.status", ScreenWire.profileParams(profile), ScreenWire.STATUS_TIMEOUT_MS))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (ScreenWire.isUnavailable(e)) { unavailable = true; null } else { phase = ScreenPhase.NoAnswer(ScreenWire.message(e)); return@launch }
            }
            status = read
            noteHolds()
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

    /**
     * "Check Setup" (upstream `ScreenService.checkSetup`): the Mac screen plugin's health and this bot's status, read
     * together, as one line. Throws when the gateway can't be reached (a missing plugin route is not a failure).
     */
    suspend fun checkSetup(): String {
        val plugin = health.read()
        val read = try { ScreenStatus.parse(conn.call("display.status", ScreenWire.profileParams(profile), ScreenWire.STATUS_TIMEOUT_MS)) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { if (ScreenWire.isUnavailable(e)) null else throw e }
        MacScreen.parse(plugin)?.let { mac = it }
        return ScreenWire.plain(MacScreenReadiness.message(plugin, read))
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
        val prior = viewerId
        val observed = try {
            ScreenObserved.parse(conn.call("display.observe", ScreenWire.observeParams(profile, prior), ScreenWire.OBSERVE_TIMEOUT_MS))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            phase = ScreenPhase.Ended("Couldn’t Connect", ScreenWire.sentence(ScreenWire.message(e))); return
        }
        if (observed == null) { phase = ScreenPhase.Ended("Couldn’t Connect", "The gateway’s answer could not be read."); return }
        status = observed.status
        viewerId = observed.viewerId
        noteHolds()
        reclaim(prior, observed.viewerId)
        val url = ScreenWire.socketUrl(conn.http.baseUrl, observed.path, observed.ticket)
        if (url == null) { phase = ScreenPhase.Ended("Couldn’t Connect", "This gateway’s address can’t carry a screen."); return }
        val client = conn.http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(url).build(), Listener())
    }

    /**
     * §5.8: the lease still names an id this app held on the old connection. Look again, then take it with the new id.
     * Hermes honours an id only on the `/api/ws` connection that minted it, so a reconnect would otherwise lose control.
     */
    private suspend fun reclaim(prior: String?, minted: String) {
        if (!ScreenHolds.shouldReclaim(prior, minted, status?.lease, holds.own(account, profile))) return
        val fresh = try { ScreenStatus.parse(conn.call("display.status", ScreenWire.profileParams(profile), ScreenWire.STATUS_TIMEOUT_MS)) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: return
        status = fresh
        noteHolds()
        if (!ScreenHolds.shouldReclaim(prior, minted, status?.lease, holds.own(account, profile))) return
        val got = try { ScreenWire.leaseAnswer(conn.call("display.lease.acquire", ScreenWire.acquireParams(profile, minted), ScreenWire.LEASE_TIMEOUT_MS)) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (closed) { if (got != null) release(minted); return }
        if (got != null) { Log.i(TAG, "lease reclaimed"); setLease(got) }
    }

    private fun noteHolds() { holds.note(status?.lease, viewerId, account, profile) }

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
            if (out.ready) scope.launch { phase = ScreenPhase.Live; syncHealth() }
            if (out.updates > 0) {
                publish(buffer)
                webSocket.send(ByteString.of(*RfbMessage.updateRequest(!out.resized, buffer.width, buffer.height)))
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) = Unit

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (code == ScreenWire.Close.CONTROL_TAKEN) {
                ended = true
                parser.close()
                webSocket.cancel()
                if (!closed) scope.launch { if (socket === webSocket) { socket = null; evicted() } }
                return
            }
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
            parser.close()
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

    // ---- Control (docs/spec/3x-screen.md §5.5–§5.8) ------------------------------------------------------

    private fun setLease(lease: ScreenLease?) {
        val was = mine
        status = status?.copy(lease = lease)
        noteHolds()
        if (was && !mine) { buttonMask = 0 }
        if (!was && mine) say(ControlWords.SCREEN_GESTURES, 8_000)
    }

    fun say(text: String, ms: Long = 3_000) {
        noticeJob?.cancel()
        notice = text
        noticeJob = scope.launch { delay(ms); notice = null }
    }

    /** Take Control and Resume Control (or another viewer's: the lease is last writer wins). On a Mac, only once input is ready. */
    fun take() { if (canTake) leaseCall("display.lease.acquire") { ScreenWire.acquireParams(profile, it ?: return@leaseCall null) } }

    /** Give Back: this attach's hold, or a hold this phone lost track of (released by its saved id). */
    fun give() {
        if (mine) { leaseCall("display.lease.release") { ScreenWire.releaseParams(profile, it, force = false) }; return }
        val saved = held ?: return
        leaseCall("display.lease.release", then = { holds.forget(account, profile) }) { ScreenWire.releaseParams(profile, saved.id, force = true) }
    }

    /** End Their Control: another viewer's control ends and the bot has it again. */
    fun endTheirs() = leaseCall("display.lease.release") { ScreenWire.releaseParams(profile, null, force = true) }

    private fun leaseCall(method: String, then: (() -> Unit)? = null, params: (String?) -> kotlinx.serialization.json.JsonObject?) {
        if (leaseBusy) return
        val body = params(viewerId) ?: return
        leaseBusy = true
        scope.launch {
            try {
                val lease = ScreenWire.leaseAnswer(conn.call(method, body, ScreenWire.LEASE_TIMEOUT_MS))
                error = null
                then?.invoke()
                if (lease != null) setLease(lease)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = ScreenWire.sentence(ScreenWire.message(e))
            } finally { leaseBusy = false }
        }
    }

    /** Close 4000: another viewer took control. Watching again; a fourth time inside 10 s stops. */
    private fun evicted() {
        val now = System.currentTimeMillis()
        evictions.addLast(now)
        while (evictions.isNotEmpty() && now - evictions.first() > 10_000) evictions.removeFirst()
        buttonMask = 0
        status = status?.copy(lease = status?.lease?.copy(viewerHash = null))
        if (evictions.size > 3) { phase = ScreenPhase.Ended("Disconnected", ControlWords.TAKEN); return }
        say(ControlWords.TAKEN)
        open()
    }

    /** Sends input only while this phone holds the screen and the stream is live (the gateway would drop it anyway). */
    private fun input(messages: List<ByteArray>) {
        val s = socket ?: return
        if (!mine || phase != ScreenPhase.Live) return
        messages.forEach { s.send(ByteString.of(*it)) }
    }

    private fun at(): Pair<Int, Int> = pointer.wire(pictureSize.width, pictureSize.height)

    /** One finger moved the pointer by [dx], [dy] over a drawn desktop of [drawnW] × [drawnH]. */
    fun moveBy(dx: Float, dy: Float, drawnW: Float, drawnH: Float) {
        if (!mine) return
        pointer.moveBy(dx, dy, drawnW, drawnH, pictureSize.width, pictureSize.height)
        pointerMoves++
        val (x, y) = at()
        input(listOf(RfbMessage.pointer(buttonMask, x, y)))
    }

    fun gesture(outs: List<ScreenGesture.Out>) {
        val (x, y) = at()
        outs.forEach { out ->
            when (out) {
                ScreenGesture.Out.PRESS -> buttonMask = 1
                ScreenGesture.Out.RELEASE -> buttonMask = 0
                else -> Unit
            }
            input(ScreenPointerWire.messages(out, x, y))
        }
    }

    fun wheel(down: Boolean) { val (x, y) = at(); input(ScreenPointerWire.wheel(down, buttonMask, x, y)) }

    fun key(keysym: Int, mods: Set<ScreenKeys.Mod>) = input(ScreenKeys.chord(keysym, mods))

    /** Typed text, a slice at a time so a long paste never stalls; losing control drops the rest. */
    fun type(text: String, mods: Set<ScreenKeys.Mod> = emptySet()) {
        if (text.length <= ScreenKeys.TYPING_SLICE) { input(ScreenKeys.text(text, mods)); return }
        scope.launch {
            text.chunked(ScreenKeys.TYPING_SLICE).forEach { slice -> if (!mine || closed) return@launch; input(ScreenKeys.text(slice, mods)); yield() }
        }
    }

    fun paste(text: String?) {
        when (val p = ScreenKeys.paste(text, status?.isMac == true)) {
            ScreenKeys.Paste.Empty -> say(ControlWords.NOTHING_TO_PASTE)
            is ScreenKeys.Paste.Clipboard -> input(p.messages)
            is ScreenKeys.Paste.Typed -> type(p.text)
        }
    }

    /** The Mac plugin's health every 15 s while a Mac screen is live; a failed read keeps the last value. */
    private fun syncHealth() {
        if (status?.isMac != true || closed) { healthJob?.cancel(); healthJob = null; return }
        if (healthJob?.isActive == true) return
        healthJob = scope.launch {
            while (isActive) {
                try { mac = MacScreen.parse(health.read()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Unit }
                delay(MacScreenHealthReader.EVERY_MS)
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

    /**
     * The viewer closed. Holding with the stream open: its close 1000 hands the screen back. Holding with the stream
     * down: a release by id with `force`, in a task that outlives the viewer (bounded 10 s). Otherwise the socket drops
     * without a close frame, which keeps any lease where it is.
     */
    fun close() {
        if (closed) return
        closed = true
        work?.cancel()
        events?.cancel()
        noticeJob?.cancel()
        healthJob?.cancel()
        stopPolling()
        val open = socket
        socket = null
        when (val action = ScreenHolds.leave(mine, open != null && phase == ScreenPhase.Live, viewerId, holds.saved(account, profile))) {
            ScreenHolds.Leave.CloseHandsBack -> {
                // The close frame 1000 hands back. Nothing says it arrived, so the saved hold is kept: the next visit's
                // status forgets it, or offers "You were in control".
                holds.clearOwn(account, profile)
                open?.close(1000, null)
            }
            is ScreenHolds.Leave.Release -> { open?.cancel(); release(action.id) }
            ScreenHolds.Leave.Nothing -> open?.cancel()
        }
    }

    /**
     * `display.lease.release {viewer_id, force}` in a task that outlives the viewer (bounded 10 s). Only its answer
     * forgets the hold; offline, nothing is forgotten and the next launch offers the hold again.
     */
    private fun release(id: String) {
        val params = ScreenWire.releaseParams(profile, id, force = true)
        val account = account
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(ScreenWire.LEASE_TIMEOUT_MS) { conn.call("display.lease.release", params, ScreenWire.LEASE_TIMEOUT_MS) }
                if (holds.saved(account, profile)?.id == id) holds.forget(account, profile)
                if (holds.own(account, profile) == id) holds.clearOwn(account, profile)
            } catch (e: Exception) { Log.i(TAG, "hand back on leave failed: ${e.javaClass.simpleName}") }
        }
    }

    companion object {
        private const val TAG = "HQScreen"
        const val POLL_MS = 3_000L
    }
}

/** "<bot>’s Screen" (upstream `ScreenViewerController`, view only). Back closes it. */
@Composable
fun BotScreenPage(conn: GatewayConnection?, profile: String, name: String, model: net.sitekings.hermeshq.AppModel? = null, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val title = "${name.ifBlank { "This bot" }}’s Screen"
    if (conn == null) {
        SettingsPage(title, onClose) { item { SectionFooter("Not connected to your gateway.") } }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val screen = remember(conn, profile) {
        ScreenController(conn, profile, name, scope, context.cacheDir, ScreenHolds(context.getSharedPreferences(ScreenHolds.PREFS, Context.MODE_PRIVATE)))
    }
    var typing by remember { mutableStateOf(false) }
    // [screen] Enable Screen Control: the control-only setup card, as a sheet over the live Mac Screen (§5.9).
    var controlSetup by remember { mutableStateOf(false) }
    val setup = model?.let { m -> remember(m, profile) { ScreenSetupState(m, profile, context, screen) } }
    if (!screen.mine || screen.phase != ScreenPhase.Live) typing = false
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
                item(key = "control") { ControlBar(screen, typing) { typing = it } }
                val notes = listOfNotNull(
                    ControlWords.HELD_NOTE.takeIf { screen.held != null && !screen.mine },
                    ControlWords.OTHER_NOTE.takeIf { screen.otherHolds },
                    "This is the Mac’s own screen, shared by all bots on this Mac.".takeIf { screen.status?.isMac == true },
                ) + MacScreen.notes(screen.mac)
                group("about", footer = notes.joinToString(" ").ifEmpty { null }) {
                    ScreenWire.screenLabel(screen.status).takeIf { it.isNotEmpty() }?.let { InfoRow("Screen", it) }
                    // The Mac's input is not ready: a row that opens the control-only setup card.
                    if (setup != null && ScreenSetupState.offersControl(screen.status, screen.mac)) {
                        NavRow(ScreenSetupCopy.ENABLE_ROW) { controlSetup = true }
                    }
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
                // The Mac setup card, under the latest screenshot (not on Hermes Cloud, where Nous runs the computer).
                if (setup != null && !net.sitekings.hermeshq.cloud.CloudCopy.isCloud(conn.http.account.url)) item(key = "setup") {
                    ScreenSetupCard(setup, controlOnly = false, needsUpdate = p.reason == ScreenFallback.UNAVAILABLE,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
        }
    }
    if (controlSetup && setup != null) ScreenControlSetupSheet(setup) { controlSetup = false }
}

@Composable
private fun Waiting(text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        net.sitekings.hermeshq.ui.kit.ActivitySpinner()
        Text(text, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 12.dp))
    }
}

/**
 * The live desktop, fitted to the width. Watching: pinch to zoom and drag to pan. In control (spec §5.5) the picture is
 * a relative trackpad: one finger moves the pointer, a tap clicks, a hold right-clicks, a hold then move drags, two
 * fingers scroll (pinch still zooms). A small ring marks the pointer.
 */
@Composable
private fun LivePicture(screen: ScreenController) {
    val image = screen.picture
    val size = screen.pictureSize
    val control = screen.mine
    var box by remember { mutableStateOf(IntSize.Zero) }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val zoom = rememberTransformableState { change, pan, _ -> screen.zoomBy(change, pan) }
    val ratio = if (size.width > 0 && size.height > 0) size.width.toFloat() / size.height else 16f / 10f
    val described = "${screen.name}’s screen" + if (control) ". ${ControlWords.SCREEN_GESTURES}" else ""
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black)
            .aspectRatio(ratio).onSizeChanged { box = it }.semantics { contentDescription = described }
            .then(
                if (control) Modifier.pointerInput(Unit) {
                    trackpad(screen, slop = with(density) { ScreenGesture.TAP_SLOP_DP.dp.toPx() }, wheelStep = with(density) { ScreenGesture.WHEEL_TRAVEL_DP.dp.toPx() },
                        drawn = { box.width * screen.zoom to box.height * screen.zoom }) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                } else Modifier.transformable(zoom)
            ),
        Alignment.Center,
    ) {
        if (image == null) net.sitekings.hermeshq.ui.kit.ActivitySpinner()
        else Canvas(Modifier.matchParentSize().graphicsLayer(scaleX = screen.zoom, scaleY = screen.zoom, translationX = screen.pan.x, translationY = screen.pan.y)) {
            screen.frames // redraw on every finished frame
            screen.pointerMoves
            drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(this.size.width.toInt(), this.size.height.toInt()), dstOffset = IntOffset.Zero)
            if (control) {
                val at = Offset((screen.pointer.fx * this.size.width).toFloat(), (screen.pointer.fy * this.size.height).toFloat())
                val r = 7.dp.toPx() / screen.zoom
                drawCircle(Color.Black.copy(alpha = 0.6f), r + 1.dp.toPx() / screen.zoom, at, style = Stroke(1.dp.toPx() / screen.zoom))
                drawCircle(Color.White, r, at, style = Stroke(2.dp.toPx() / screen.zoom))
            }
        }
    }
}

/** The controlled picture's touches (see [LivePicture]), a port of the web's handlers with the spec's constants. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.trackpad(
    screen: ScreenController, slop: Float, wheelStep: Float, drawn: () -> Pair<Float, Float>, haptic: () -> Unit,
) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false)
    first.consume()
    val gesture = ScreenGesture()
    val started = android.os.SystemClock.uptimeMillis()
    var travel = Offset.Zero
    var two = false
    var pinch = false
    var zoomed = 1f
    var wheel = 0f
    while (true) {
        val wait = if (!gesture.moved && !gesture.armed && !two) ScreenGesture.LONG_PRESS_MS - (android.os.SystemClock.uptimeMillis() - started) else Long.MAX_VALUE
        val event = if (wait == Long.MAX_VALUE) awaitPointerEvent() else if (wait > 0) withTimeoutOrNull(wait) { awaitPointerEvent() } else null
        if (event == null) { if (ScreenGesture.Out.HAPTIC in gesture.held()) haptic(); continue }
        val pressed = event.changes.filter { it.pressed }
        event.changes.forEach { it.consume() }
        if (pressed.isEmpty()) { if (!two) screen.gesture(gesture.lifted()); break }
        if (pressed.size >= 2) {
            if (!two) { two = true; screen.gesture(gesture.cancelled()) }
            val z = event.calculateZoom()
            val pan = event.calculatePan()
            zoomed *= z
            when {
                pinch || ScreenGesture.isPinch(zoomed) -> { pinch = true; screen.zoomBy(z, pan) }
                screen.zoom > 1f -> screen.zoomBy(1f, pan)
                else -> {
                    wheel += pan.y
                    val steps = ScreenGesture.wheelSteps(wheel, wheelStep)
                    if (steps != 0) { repeat(kotlin.math.abs(steps)) { screen.wheel(steps > 0) }; wheel += steps * wheelStep }
                }
            }
            continue
        }
        if (two) continue
        val change = pressed.first()
        val delta = change.position - change.previousPosition
        travel += delta
        val (w, h) = drawn()
        if (!gesture.moved) {
            if (travel.getDistance() > slop) {
                screen.gesture(gesture.travelled())
                screen.moveBy(travel.x, travel.y, w, h)
            }
        } else screen.moveBy(delta.x, delta.y, w, h)
    }
}

/**
 * Who is in control and the buttons for it (spec §5.5 control row), then the tools: Fit while zoomed, the keyboard while
 * in control, and with it Esc, Tab, the arrows, Ctrl (⌥ and ⌘ on a Mac) and Paste (§5.6).
 */
@Composable
private fun ControlBar(screen: ScreenController, typing: Boolean, onTyping: (Boolean) -> Unit) {
    val lease = screen.status?.lease
    val mine = screen.mine
    val other = screen.otherHolds
    val held = screen.held != null && !mine
    val clip = LocalClipboardManager.current
    var mods by remember { mutableStateOf(emptySet<ScreenKeys.Mod>()) }
    fun key(keysym: Int) { screen.key(keysym, mods); mods = emptySet() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        screen.notice?.let { Text(it, style = HQType.footnote, color = HQColors.label, modifier = Modifier.clip(RoundedCornerShape(50)).background(SettingsColors.card).padding(horizontal = 14.dp, vertical = 8.dp)) }
        screen.error?.let { why ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(why, style = HQType.footnote, color = HQColors.red, modifier = Modifier.weight(1f))
                ControlButton("Dismiss") { screen.error = null }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ControlWords.screenCaption(lease, mine, screen.name, held), style = HQType.subheadline,
                color = if (held) HQColors.orange else HQColors.label2, modifier = Modifier.weight(1f))
            if (screen.leaseBusy) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
            if (mine) ControlButton(ControlWords.GIVE, enabled = !screen.leaseBusy) { onTyping(false); screen.give() }
            else {
                ControlButton(ControlWords.take(held), prominent = true, enabled = !screen.leaseBusy && screen.canTake) { screen.take() }
                if (held) ControlButton(ControlWords.GIVE, enabled = !screen.leaseBusy) { screen.give() }
                if (other) ControlButton(ControlWords.END_OTHER, enabled = !screen.leaseBusy) { screen.endTheirs() }
            }
        }
        if (screen.zoom > 1f || mine) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (screen.zoom > 1f) ControlButton("Fit", description = "Fit screen") { screen.fit() }
            if (mine) ControlButton(if (typing) ControlWords.HIDE_KEYBOARD else ControlWords.SHOW_KEYBOARD, on = typing) { onTyping(!typing) }
        }
        if (mine && typing) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ControlKey("Esc", "Escape") { key(ScreenKeys.ESCAPE) }
                ControlKey("Tab", "Tab") { key(ScreenKeys.TAB) }
                ControlKey("←", "Left arrow") { key(ScreenKeys.LEFT) }
                ControlKey("↑", "Up arrow") { key(ScreenKeys.UP) }
                ControlKey("↓", "Down arrow") { key(ScreenKeys.DOWN) }
                ControlKey("→", "Right arrow") { key(ScreenKeys.RIGHT) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                fun toggle(m: ScreenKeys.Mod) { mods = if (m in mods) mods - m else mods + m }
                ControlKey("Ctrl", "Control", on = ScreenKeys.Mod.CTRL in mods) { toggle(ScreenKeys.Mod.CTRL) }
                if (screen.status?.isMac == true) {
                    ControlKey("⌥", "Option", on = ScreenKeys.Mod.ALT in mods) { toggle(ScreenKeys.Mod.ALT) }
                    ControlKey("⌘", "Command", on = ScreenKeys.Mod.META in mods) { toggle(ScreenKeys.Mod.META) }
                }
                ControlKey("Paste", "Paste") { screen.paste(clip.getText()?.text); mods = emptySet() }
            }
            ScreenKeyField(
                onText = { screen.type(it, mods); mods = emptySet() },
                onKey = { key(it) },
            )
        }
    }
}

@Composable
private fun ControlButton(title: String, prominent: Boolean = false, enabled: Boolean = true, on: Boolean = false, description: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50)).background(if (prominent || on) HQColors.tint else SettingsColors.card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.5f)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Alignment.Center,
    ) { Text(title, style = HQType.subheadline, color = if (prominent || on) Color.White else HQColors.label) }
}

@Composable
private fun ControlKey(face: String, spoken: String, on: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 46.dp, height = 40.dp).clip(RoundedCornerShape(8.dp)).background(if (on) HQColors.tint else SettingsColors.card)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = spoken; if (on) selected = true },
        Alignment.Center,
    ) { Text(face, style = HQType.subheadline, color = if (on) Color.White else HQColors.label) }
}

/**
 * "Type on the bot’s screen": a one-space field that brings up the keyboard. What is added is sent as key presses, a
 * delete of the space is BackSpace (held deletes keep repeating), the keyboard's action key is Return.
 */
@Composable
private fun ScreenKeyField(onText: (String) -> Unit, onKey: (Int) -> Unit) {
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        field, { v ->
            if (v.composition != null) { field = v; return@BasicTextField }
            val now = v.text
            when {
                now.length > 1 -> onText(now.substring(1))
                now.isEmpty() -> onKey(ScreenKeys.BACKSPACE)
            }
            field = TextFieldValue(" ", TextRange(1))
        },
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onKey(ScreenKeys.ENTER) }),
        modifier = Modifier.height(1.dp).fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Type on the bot’s screen" },
    )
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
