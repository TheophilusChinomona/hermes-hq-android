package net.sitekings.hermeshq.browser

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.TerminalWire
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.screen.ControlWords
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.more.GlassTextButton
import net.sitekings.hermeshq.ui.more.MorePage
import net.sitekings.hermeshq.ui.more.PageState
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** How the viewer's setup read went (the plugin's `/health`). */
sealed class BrowserViewerSetup {
    data object Checking : BrowserViewerSetup()
    data class Failed(val message: String) : BrowserViewerSetup()
    data class Plugin(val setup: BrowserSetup) : BrowserViewerSetup()
}

enum class BrowserLink { IDLE, CONNECTING, LIVE, RECONNECTING, STALLED }

/**
 * One open Watch Browser (upstream `BrowserViewerController` + `BrowserService` + `BrowserWatchSession`): reads the
 * browser plugin's `/health` (hermes-hq-browser, else dispatch-browser), listens to its `/activity` list for the bot's
 * browser, asks `/bots` for why there is none yet, and watches the one it finds over `/sessions/<id>/watch`: hello, the
 * view size, state and frames in, an ack once each frame is drawn (paced at 30 a second), and the person's input while
 * they hold it.
 */
class BrowserWatch(private val http: GatewayHttp, val profile: String, val name: String, private val scope: CoroutineScope, prefs: android.content.SharedPreferences) {
    var setup by mutableStateOf<BrowserViewerSetup>(BrowserViewerSetup.Checking)
        private set
    /** The activity list is connected (the first list arrived). */
    var listed by mutableStateOf(false)
        private set
    var row by mutableStateOf<BrowserRow?>(null)
        private set
    /** The bot's own Chrome status ("loading" until known, "older" from a plugin without `/bots`). */
    var own by mutableStateOf("loading")
        private set
    private var ownError: String? = null
    var view by mutableStateOf<BrowserViewState?>(null)
        private set
    var link by mutableStateOf(BrowserLink.IDLE)
        private set
    var ended by mutableStateOf(false)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pageWidth by mutableFloatStateOf(0f)
        private set
    var pageHeight by mutableFloatStateOf(0f)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var frames by mutableIntStateOf(0)
        private set
    /** The plugin's `/health` answer (drift words, the version, whether it relays popups). */
    var health by mutableStateOf<kotlinx.serialization.json.JsonElement?>(null)
        private set
    /** The page dialog this phone answered (it stays in the state until the plugin's next one). */
    var answeredDialog by mutableStateOf<Int?>(null)
        private set

    /** This phone holds the browser. */
    val mine: Boolean get() = view?.control?.let { it.mine && it.state == BrowserControl.PERSON } == true
    val waiting: Boolean get() = view?.control?.let { it.mine && it.state == BrowserControl.WAITING } == true
    val someoneElse: Boolean get() = view?.control?.let { it.state != BrowserControl.BOT && !it.mine } == true
    val live: Boolean get() = picture != null && view != null && link != BrowserLink.STALLED

    private val viewer = BrowserWire.viewerId(prefs)
    private var base = BrowserWire.PLUGIN
    private var activity: WebSocket? = null
    private var activityAttempt = 0
    private var watch: WebSocket? = null
    private var watchJob: Job? = null
    private var dials = 0
    private var attempt = 0
    private var stalled = false
    private var lastInbound = 0L
    private var nextAck = 0L
    private var decoding = false
    private var waitingFrame: BrowserFrame? = null
    private var wanted: Triple<Int, Int, Double>? = null
    private var ownPoll: Job? = null
    private var noticeJob: Job? = null
    private var jobs = ArrayList<Job>()
    private var closed = false

    private fun socketClient() = http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS)
        .build()

    private suspend fun dial(path: String, listener: WebSocketListener): WebSocket {
        val ticket = http.wsTicket()
        val url = TerminalWire.socketUrl(http.url(path, listOf("ticket" to ticket)).toString())
        return socketClient().newWebSocket(Request.Builder().url(url).build(), listener)
    }

    fun say(text: String, ms: Long = 4_000) {
        noticeJob?.cancel()
        notice = text
        noticeJob = scope.launch { delay(ms); notice = null }
    }

    // ---- Setup -------------------------------------------------------------------------------------------------

    fun start() {
        if (closed) return
        setup = BrowserViewerSetup.Checking
        jobs += scope.launch {
            var found: BrowserSetup? = null
            for (candidate in listOf(BrowserWire.PLUGIN, BrowserWire.LEGACY_PLUGIN)) {
                try {
                    val answer = withContext(Dispatchers.IO) { http.json("GET", "$candidate/health", timeoutS = 8) }
                    base = candidate
                    health = answer
                    found = BrowserHealth.setup(answer)
                    break
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if ((e as? GatewayError)?.status == 404) continue
                    setup = BrowserViewerSetup.Failed(MoreWire.reason(e))
                    Log.i(TAG, "viewer setup failed")
                    return@launch
                }
            }
            val result = found ?: BrowserSetup.MISSING
            Log.i(TAG, "viewer setup ${result.name.lowercase()}${if (base == BrowserWire.LEGACY_PLUGIN) " (old plugin name)" else ""}")
            setup = BrowserViewerSetup.Plugin(result)
            if (result == BrowserSetup.READY) { openActivity(); pollOwn() }
        }
    }

    /** The old plugin name answered: only the main bot's careful swap replaces it. */
    val legacy: Boolean get() = base == BrowserWire.LEGACY_PLUGIN

    /** Plugin `/health` again (after the add-on went in), then everything as on open. */
    fun restart() {
        pause()
        start()
    }

    /** Stops watching (a held browser is handed back first) without closing the viewer: the add-on is being updated. */
    fun pause() {
        val socket = watch
        if ((mine || waiting) && socket != null) socket.send(BrowserClientMessage.give)
        jobs.forEach { it.cancel() }; jobs.clear()
        ownPoll?.cancel(); ownPoll = null
        stopWatch()
        activity?.close(1000, null); activity = null
        row = null; view = null; picture = null; listed = false; ended = false; own = "loading"
        base = BrowserWire.PLUGIN
    }

    // ---- The activity list ------------------------------------------------------------------------------------

    private fun openActivity() {
        if (closed) return
        jobs += scope.launch {
            try {
                activity = dial("$base/activity", object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.length > 256_000) return
                        val rows = BrowserRow.parseList(runCatching { net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(text) }.getOrNull()) ?: return
                        scope.launch { if (activity === webSocket) { activityAttempt = 0; listed = true; rowsChanged(rows) } }
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
                })
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.i(TAG, "activity socket: ${e.javaClass.simpleName}")
                lostLater()
            }
        }
    }

    private fun lost(webSocket: WebSocket) { scope.launch { if (activity === webSocket) { activity = null; listed = false; lostLater() } } }

    private fun lostLater() {
        if (closed) return
        val wait = minOf(300_000L, 1000L shl minOf(activityAttempt, 9))
        activityAttempt++
        jobs += scope.launch { delay(wait); if (activity == null) openActivity() }
    }

    private fun rowsChanged(rows: List<BrowserRow>) {
        val found = BrowserRow.forBot(rows, profile)
        val reopened = ended && found != null && found.agentAt > (row?.agentAt ?: Double.MAX_VALUE)
        if (found != null && (found.id != row?.id || reopened)) {
            row = found
            stopWatch()
            ended = false; view = null; picture = null
            Log.i(TAG, "viewer watching a browser")
            attempt = 0
            connectWatch()
        } else if (found != null) row = found
        pollOwn()
    }

    /** Why there is no browser yet (`/bots`), asked every 4, 8, 15 then 30 s while none is listed. */
    private fun pollOwn() {
        if (closed || row != null || setup != BrowserViewerSetup.Plugin(BrowserSetup.READY)) { ownPoll?.cancel(); ownPoll = null; return }
        if (ownPoll != null) return
        ownPoll = scope.launch {
            var step = 0
            while (row == null) {
                val before = own
                try {
                    val found = OwnBrowser.parse(withContext(Dispatchers.IO) { http.json("GET", "$base/bots", timeoutS = 8) }, profile)
                    if (found != null) { own = found.status; ownError = found.error } else if (own == "loading") own = "older"
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if ((e as? GatewayError)?.status == 404 && own == "loading") own = "older"
                }
                step = if (own != before) 0 else minOf(step + 1, 3)
                delay(longArrayOf(4_000, 8_000, 15_000, 30_000)[step])
            }
            ownPoll = null
        }
    }

    /** The words while there is no browser to show. */
    fun emptyCopy(): BrowserEmptyCopy = BrowserEmptyCopy.noBrowser(own, ownError, name)

    // ---- The watch socket -------------------------------------------------------------------------------------

    private fun connectWatch() {
        val id = row?.id ?: return
        if (closed || ended) return
        val path = BrowserWire.watchPath(id, base) ?: run { finish(); return }
        dials++
        val dial = dials
        link = if (stalled) BrowserLink.STALLED else if (attempt > 0 || picture != null) BrowserLink.RECONNECTING else BrowserLink.CONNECTING
        watchJob = scope.launch {
            try {
                val socket = dial(path, WatchListener(dial))
                if (dial != dials) { socket.cancel(); return@launch }
                watch = socket
                lastInbound = System.currentTimeMillis()
                nextAck = 0
                socket.send(BrowserClientMessage.hello(viewer))
                wanted?.let { socket.send(BrowserClientMessage.view(it.first, it.second, it.third)) }
                while (dial == dials && watch === socket) {
                    delay(1_000)
                    if (System.currentTimeMillis() - lastInbound > BrowserWire.WATCH_SILENCE_MS) { Log.i(TAG, "watch socket silent; reconnecting"); socket.cancel(); closedWatch(dial, 1006); break }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (dial != dials) return@launch
                if ((e as? GatewayError)?.status == 404) { finish(); return@launch }
                say(MoreWire.reason(e))
                retryWatch(dial)
            }
        }
    }

    private inner class WatchListener(private val dial: Int) : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = BrowserServerMessage.parse(text) ?: return
            scope.launch {
                if (dial != dials) return@launch
                lastInbound = System.currentTimeMillis()
                handle(message, webSocket, dial)
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); scope.launch { closedWatch(dial, code) } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            scope.launch { if (response?.code == 404) { if (dial == dials) finish() } else closedWatch(dial, 1006) }
        }
    }

    private fun handle(message: BrowserServerMessage, socket: WebSocket, dial: Int) {
        when (message) {
            is BrowserServerMessage.State -> {
                attempt = 0; stalled = false
                val wasMine = mine
                view = message.state
                if (!wasMine && mine) tookControl?.invoke()
                link = BrowserLink.LIVE
            }
            is BrowserServerMessage.Frame -> push(message.frame, socket, dial)
            BrowserServerMessage.Ping -> socket.send(BrowserClientMessage.pong)
            is BrowserServerMessage.Error -> say(message.text)
            is BrowserServerMessage.Copied -> copied?.invoke(message.text)
            is BrowserServerMessage.Ended -> when (message.reason) {
                // A browser that doesn't answer may be busy or restarting, and a stream error is the gateway's: connect again.
                "unresponsive" -> { stalled = true; link = BrowserLink.STALLED; socket.cancel(); closedWatch(dial, 1006) }
                "error" -> { socket.cancel(); closedWatch(dial, 1006) }
                else -> finish()
            }
        }
    }

    /** The page's selected text, answering Copy. */
    var copied: ((String) -> Unit)? = null
    /** This phone just took the browser (the popups update is offered then, once per add-on version). */
    var tookControl: (() -> Unit)? = null

    /** The page's open dialog this phone should answer now: held, not answered yet. */
    val dialogToAnswer: BrowserPageDialog? get() = view?.dialog?.takeIf { mine && it.id != answeredDialog }

    /** The answer to the page's dialog (OK, Cancel, a prompt's text, the account picked). */
    fun answer(dialog: BrowserPageDialog, choice: BrowserPageDialog.Choice, text: String? = null) {
        answeredDialog = dialog.id
        input(dialog.answer(choice, text))
    }

    /** The typed address: a URL, a bare host as https, or a web search (only while in control). */
    fun go(typed: String) {
        val url = BrowserAddress.url(typed) ?: return
        input(BrowserInput.Go(url))
    }

    /** One decoding frame and one waiting: a newer frame replaces the one waiting (acknowledged unseen). */
    private fun push(frame: BrowserFrame, socket: WebSocket, dial: Int) {
        if (decoding) {
            waitingFrame?.let { socket.send(BrowserClientMessage.ack(it.seq)) }
            waitingFrame = frame
            return
        }
        decoding = true
        scope.launch {
            var next: BrowserFrame? = frame
            while (next != null && dial == dials) {
                val current = next
                val image = withContext(Dispatchers.Default) { decode(current.jpeg) }
                if (dial != dials) break
                if (image == null) { socket.close(4000, null); break }
                picture = image
                pageWidth = current.width.toFloat(); pageHeight = current.height.toFloat()
                frames++
                val now = System.currentTimeMillis()
                val at = maxOf(now, nextAck)
                nextAck = at + BrowserWire.FRAME_INTERVAL_MS
                if (at > now) delay(at - now)
                if (dial == dials) socket.send(BrowserClientMessage.ack(current.seq))
                next = waitingFrame
                waitingFrame = null
            }
            decoding = false
        }
    }

    private fun decode(jpeg: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val w = bounds.outWidth; val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || w.toLong() * h > 33_554_432L) return null
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()
    }

    private fun closedWatch(dial: Int, code: Int) {
        if (dial != dials || closed) return
        watch = null
        if (code == 4404 || code == 4000) { finish(); return }
        retryWatch(dial)
    }

    private fun retryWatch(dial: Int) {
        if (dial != dials || closed) return
        dials++
        val mine = dials
        attempt++
        link = if (stalled) BrowserLink.STALLED else BrowserLink.RECONNECTING
        val wait = BrowserWire.reconnectDelayMs(attempt)
        watchJob?.cancel()
        watchJob = scope.launch { delay(wait); if (mine == dials) connectWatch() }
    }

    /** The browser closed (the bot's turn ended it, or it is gone): no reconnect. */
    private fun finish() {
        ended = true
        view = null
        stopWatch()
        Log.i(TAG, "watch ended")
    }

    private fun stopWatch() {
        dials++
        watchJob?.cancel(); watchJob = null
        watch?.close(1000, null); watch = null
        waitingFrame = null
        link = BrowserLink.IDLE
    }

    // ---- The person's side ------------------------------------------------------------------------------------

    /** The stage changed size or zoom: frames are sized to match. */
    fun setViewSize(width: Double, height: Double, scale: Double) {
        val size = BrowserWire.viewSize(width, height, scale)
        if (size == wanted) return
        wanted = size
        watch?.send(BrowserClientMessage.view(size.first, size.second, size.third))
    }

    private fun send(text: String, always: Boolean = false): Boolean {
        val socket = watch ?: return false
        if (link != BrowserLink.LIVE && !always) return false
        return socket.send(text)
    }

    fun take() { notice = null; send(BrowserClientMessage.take, always = true) }
    fun give() { send(BrowserClientMessage.give, always = true) }
    fun follow() { send(BrowserClientMessage.follow) }
    fun showTab(id: String) { send(BrowserClientMessage.tab(id)) }

    fun input(input: BrowserInput) {
        val epoch = view?.control?.epoch ?: return
        if (!mine) return
        send(BrowserClientMessage.input(input, epoch))
    }

    fun paste(text: String?) {
        if (text.isNullOrEmpty()) { say(ControlWords.NOTHING_TO_PASTE, 3_000); return }
        BrowserWire.pasteChunks(text).forEach { input(BrowserInput.Text(it)) }
    }

    /** The viewer closed: a held browser is handed back (the give goes out before the close), then everything stops. */
    fun close() {
        closed = true
        val socket = watch
        if ((mine || waiting) && socket != null) socket.send(BrowserClientMessage.give)
        jobs.forEach { it.cancel() }
        ownPoll?.cancel()
        noticeJob?.cancel()
        stopWatch()
        activity?.close(1000, null); activity = null
    }

    companion object { private const val TAG = "HQBrowser" }
}

/**
 * "Ask <helper> to Install It" (upstream `BrowserViewerController.install`): [problem] says why the main bot can't be
 * asked now (null: it can), [send] closes nothing itself; the viewer closes first, then the request goes to the main
 * bot's chat. [cloud]: Hermes Cloud, where a bot's browser can't be shown live.
 */
class BrowserAsk(val helper: String, val cloud: Boolean, val problem: () -> String?, val send: (String) -> Unit)

/** "<Bot>’s Browser" (Bots › a bot's menu › More › Watch Browser). Back closes it, handing a held browser back. */
@Composable
fun BrowserViewerPage(conn: GatewayConnection?, profile: String, name: String, ask: BrowserAsk? = null, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val shown = name.ifBlank { "This bot" }
    val title = "$shown’s Browser"
    val http = conn?.http
    if (conn == null || http == null) { MorePage(title, onClose) { PageState("Not Connected", "Watch Browser opens once this gateway is connected.") }; return }
    if (http.isDemo) {
        MorePage(title, onClose) {
            PageState(net.sitekings.hermeshq.demo.DemoGateway.NOT_AVAILABLE_TITLE,
                "Watch Browser shows the browser a bot uses on the computer running Hermes. Connect your own gateway to see it.", Icons.Filled.Language)
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val prefs = remember { context.getSharedPreferences("more", Context.MODE_PRIVATE) }
    val watch = remember(http, profile) { BrowserWatch(http, profile, shown, scope, prefs) }
    var addOnPhase by remember { mutableStateOf<BrowserAddOnSetup.Phase>(BrowserAddOnSetup.Phase.Idle) }
    var addOnUpdate by remember { mutableStateOf(false) }
    val addOn = remember(conn) {
        BrowserAddOnSetup(scope, call = { m, p, t -> conn.call(m, p, t) },
            health = { withContext(Dispatchers.IO) { http.json("GET", "${BrowserWire.PLUGIN}/health", timeoutS = 8) } })
            .also { it.onChange = { phase -> addOnPhase = phase } }
    }
    fun startAddOn(update: Boolean) { addOnUpdate = update; watch.pause(); addOn.start(update) }
    var popupsOffer by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var tabsMenu by remember { mutableStateOf(false) }
    var clipMenu by remember { mutableStateOf(false) }
    var askProblem by remember { mutableStateOf<String?>(null) }
    fun askMain(prompt: String) {
        val a = ask ?: return
        a.problem()?.let { askProblem = it; return }
        askProblem = null
        watch.close()
        onClose()
        a.send(prompt)
    }
    LaunchedEffect(watch) {
        watch.copied = { text -> if (text.isEmpty()) watch.say("Nothing is selected. Double-tap a word, or hold then drag across text, then Copy.") else { clip.setText(AnnotatedString(text)); watch.say("Copied", 2_000) } }
        watch.tookControl = {
            val offered = prefs.getString(BrowserHealth.POPUPS_OFFER_KEY, null)
            val version = BrowserHealth.popupsUpdate(watch.health, offered)
            if (version != null && BrowserAddOn.need(watch.health) != null) {
                prefs.edit().putString(BrowserHealth.POPUPS_OFFER_KEY, version).apply()
                popupsOffer = true
            }
        }
        watch.start()
    }
    DisposableEffect(watch) { onDispose { watch.close(); addOn.reset() } }
    // On at last: the viewer looks again and opens.
    LaunchedEffect(addOnPhase) { if (addOnPhase is BrowserAddOnSetup.Phase.Done) { delay(1_500); addOn.reset(); watch.restart() } }
    if (!watch.mine) typing = false
    val state = watch.view

    MorePage(title, onClose, actions = {
        val tabs = state?.tabs.orEmpty()
        if (tabs.size > 1) Box {
            GlassCircleButton(Icons.Filled.Tab, "${tabs.size} tabs") { tabsMenu = true }
            HQMenu(tabsMenu, { tabsMenu = false }) {
                HQMenuItem("Follow $shown", checked = state?.follow == true) { tabsMenu = false; watch.follow() }
                HQMenuDivider()
                tabs.forEach { tab ->
                    val host = BrowserAddress.of(tab.url).host
                    val raw = tab.title.ifEmpty { host.ifEmpty { "New Tab" } }
                    HQMenuItem(if (raw.length > 34) raw.take(33) + "…" else raw, checked = state?.follow == false && tab.id == state.tab) { tabsMenu = false; watch.showTab(tab.id) }
                }
            }
        }
    }) {
        if (addOnPhase != BrowserAddOnSetup.Phase.Idle) {
            AddOnProgress(addOnPhase, addOnUpdate, onCopy = { clip.setText(AnnotatedString(BrowserAddOn.request(addOnUpdate))); watch.say("Copied", 2_000) },
                onDone = { addOn.reset(); watch.restart() },
                // [main-bot] Refused: the main bot installs it; installed: the main bot restarts Hermes.
                ask = ask?.takeIf { !it.cloud }?.let { a -> { prompt: String -> askMain(prompt) } }, helper = ask?.helper.orEmpty(), problem = askProblem)
            return@MorePage
        }
        val setup = watch.setup
        val empty: BrowserEmptyCopy? = when {
            setup == BrowserViewerSetup.Checking -> BrowserEmptyCopy("", "", waiting = true)
            setup is BrowserViewerSetup.Failed -> BrowserEmptyCopy("Couldn’t Reach $shown", setup.message)
            setup == BrowserViewerSetup.Plugin(BrowserSetup.MISSING) && ask?.cloud == true -> BrowserEmptyCopy("Bots Browse in the Cloud Here",
                "On Hermes Cloud, a bot uses a cloud browser that can’t be shown live. To watch your bots and take over, switch them to your own Browser Use account in Settings › Browser Use Cloud. You can still follow each page a bot visits in its steps.")
            setup == BrowserViewerSetup.Plugin(BrowserSetup.MISSING) -> BrowserEmptyCopy("Watch Your Bots Browse",
                "See the browser a bot is using, live, and take over when it needs you to sign in or enter a code. It needs a small add\u2011on on ${MoreWire.hostPhrase}.",
                action = BrowserEmptyCopy.Action.INSTALL)
            setup == BrowserViewerSetup.Plugin(BrowserSetup.UPDATE) -> BrowserEmptyCopy("Update Browser Watching",
                "${MoreWire.hostPhrase.replaceFirstChar { it.uppercase() }} has an older browser add\u2011on from a test build. The new one leaves your bots’ own browser tools alone and needs no Chrome extension.",
                action = BrowserEmptyCopy.Action.INSTALL)
            setup == BrowserViewerSetup.Plugin(BrowserSetup.DRIFT) -> BrowserAddOn.offCopy(watch.health)
            watch.row == null && !watch.listed -> BrowserEmptyCopy("Connecting…", "", waiting = true)
            watch.row == null -> watch.emptyCopy().let { if (watch.legacy) it.copy(action = BrowserEmptyCopy.Action.UPDATE) else it }
            watch.ended -> BrowserEmptyCopy("Browser Closed", "When $shown opens a web page, you’ll see it here live.")
            !watch.live -> if (watch.link == BrowserLink.STALLED) BrowserEmptyCopy("$shown’s Browser Isn’t Responding", "It may be busy or restarting. HQ keeps trying.", waiting = true)
                else BrowserEmptyCopy("", if (watch.link == BrowserLink.RECONNECTING) "Reconnecting…" else "Connecting…", waiting = true)
            else -> null
        }
        if (empty != null) {
            val retry: (() -> Unit)? = if (setup is BrowserViewerSetup.Failed) ({ watch.start() }) else null
            val action = empty.action
            // The main bot's request, under the add-on's own install: what upstream offers, for a Hermes that won't
            // take the add-on from the app. Not for an add-on that switched itself off (reinstalling keeps it off).
            val askUpdate = action == BrowserEmptyCopy.Action.UPDATE
            val canAsk = ask != null && !ask.cloud && action != null && setup != BrowserViewerSetup.Plugin(BrowserSetup.DRIFT)
            PageState(empty.title.ifEmpty { empty.body.ifEmpty { "Loading…" } }, empty.body.takeIf { empty.title.isNotEmpty() && it.isNotEmpty() },
                if (empty.waiting) null else Icons.Filled.Language, spinner = empty.waiting, retry = retry,
                extra = action?.let { a -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(16.dp))
                        GlassTextButton(BrowserAddOnSetup.button(a == BrowserEmptyCopy.Action.UPDATE), tint = HQColors.tint) {
                            startAddOn(a == BrowserEmptyCopy.Action.UPDATE || setup == BrowserViewerSetup.Plugin(BrowserSetup.UPDATE))
                        }
                        if (canAsk) {
                            Spacer(Modifier.height(10.dp))
                            GlassTextButton("Ask ${ask!!.helper} to ${if (askUpdate) "Update" else "Install"} It") { askMain(BrowserAddOn.request(askUpdate)) }
                        }
                        askProblem?.let { Spacer(Modifier.height(8.dp)); Text(it, style = HQType.footnote, color = HQColors.red, textAlign = TextAlign.Center) }
                    }
                } })
            return@MorePage
        }
        watch.dialogToAnswer?.let { d -> PageDialogAlert(d) { choice, text -> watch.answer(d, choice, text) } }
        if (popupsOffer) PopupsUpdateAlert(onNotNow = { popupsOffer = false }, onUpdate = { popupsOffer = false; startAddOn(true) })
        Column(Modifier.fillMaxSize().imePadding()) {
            // The address: the site's host with a lock for https; the whole address while the person edits it.
            val tab = state?.currentTab
            AddressBar(watch, tab?.url ?: watch.row?.url, onEdit = { typing = false })
            // A box the page opened, while someone else answers it.
            state?.dialog?.takeIf { !watch.mine }?.let { d ->
                Text(d.watchingNotice, style = HQType.footnote, color = HQColors.label, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            // The bot's question (browser_ask_user), while it still drives.
            val ask = state?.ask ?: watch.row?.ask
            if (ask != null && (state?.control?.state ?: BrowserControl.BOT) == BrowserControl.BOT) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(HQColors.fill3).padding(12.dp)) {
                    Text("$shown needs you", style = HQType.headline, color = HQColors.label)
                    Text(ask, style = HQType.subheadline, color = HQColors.label2)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                BrowserStage(watch)
                if (tab != null && BrowserAddress.isBlank(tab.url)) Text(if (watch.mine) "Type an address above to open a page." else "$shown hasn’t opened a page in its browser.",
                    style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
            }
            watch.notice?.let { Text(it, style = HQType.footnote, color = HQColors.label, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) }
            // The bar: what this phone can do with the browser now.
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    watch.mine -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassCircleButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { watch.input(BrowserInput.Nav("back")) }
                            GlassCircleButton(Icons.AutoMirrored.Filled.ArrowForward, "Forward") { watch.input(BrowserInput.Nav("forward")) }
                            GlassCircleButton(Icons.Filled.Refresh, "Reload") { watch.input(BrowserInput.Nav("reload")) }
                            GlassCircleButton(Icons.Filled.Keyboard, if (typing) ControlWords.HIDE_KEYBOARD else ControlWords.SHOW_KEYBOARD,
                                tint = if (typing) HQColors.tint else HQColors.label) { typing = !typing }
                            Box {
                                GlassCircleButton(Icons.Filled.ContentPaste, "Copy and Paste") { clipMenu = true }
                                HQMenu(clipMenu, { clipMenu = false }) {
                                    HQMenuItem("Paste", Icons.Filled.ContentPaste) { clipMenu = false; watch.paste(clip.getText()?.text) }
                                    HQMenuItem("Copy", Icons.Filled.ContentCopy) { clipMenu = false; watch.input(BrowserInput.Copy) }
                                    HQMenuItem("Select All", Icons.Filled.SelectAll) { clipMenu = false; watch.input(BrowserInput.SelectAll) }
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            GlassTextButton(ControlWords.GIVE) { typing = false; watch.give() }
                        }
                        if (typing) BrowserKeyField(onText = { watch.input(BrowserInput.Text(it)) }, onKey = { watch.input(BrowserInput.Key(it)) })
                    }
                    watch.waiting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("$shown is finishing a step…", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.weight(1f, fill = false))
                        GlassTextButton("Cancel") { watch.give() }
                    }
                    watch.someoneElse -> Text(ControlWords.BROWSER_OTHER, style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center)
                    else -> {
                        val ready = watch.live && watch.link == BrowserLink.LIVE
                        Box(Modifier.heightIn(min = 48.dp).width(220.dp).clip(RoundedCornerShape(50)).background(HQColors.tint)
                            .clickable(enabled = ready, role = Role.Button) { watch.take() }.alpha(if (ready) 1f else 0.5f), Alignment.Center) {
                            Text(ControlWords.TAKE, style = HQType.headline, color = Color.White)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("$shown pauses its browser while you use it.", style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/**
 * The page, drawn to fit. Watching: two fingers pinch to zoom and pan. Holding the browser it is a trackpad (upstream
 * `BrowserTrackpadMath` + `BrowserOneFinger`): one finger moves a drawn pointer, a tap clicks where it is, a still hold
 * presses and drags, two fingers scroll the page.
 */
@Composable
private fun BrowserStage(watch: BrowserWatch) {
    val image = watch.picture ?: return
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var pointer by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    var pressed by remember { mutableStateOf(false) }
    val transform = rememberTransformableState { change, by, _ ->
        zoom = (zoom * change).coerceIn(1f, BrowserTrackpad.MAX_ZOOM)
        pan = if (zoom == 1f) Offset.Zero else pan + by
    }
    val ratio = if (watch.pageWidth > 0 && watch.pageHeight > 0) watch.pageWidth / watch.pageHeight else image.width.toFloat() / image.height.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp), Alignment.Center) {
        LaunchedEffect(maxWidth, maxHeight, zoom) {
            watch.setViewSize(maxWidth.value * zoom.toDouble(), maxHeight.value * zoom.toDouble(), density.density.toDouble())
        }
        val mine = watch.mine
        Box(
            Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = maxWidth / maxHeight > ratio).clip(RoundedCornerShape(10.dp)).background(Color.White)
                .onSizeChanged { box = it }
                .semantics { contentDescription = "${watch.name}’s browser" + if (mine) ". ${ControlWords.BROWSER_GESTURES}" else "" }
                .then(if (mine) Modifier.pointerInput(Unit) {
                    browserTrackpad(
                        slop = with(density) { BrowserTrackpad.TAP_SLOP_DP.dp.toPx() },
                        drawn = { box.width * zoom to box.height * zoom },
                        page = { watch.pageWidth to watch.pageHeight },
                        pointer = { pointer },
                        onPointer = { pointer = it; watch.input(BrowserInput.Move(it.x.toDouble(), it.y.toDouble())) },
                        onOut = { out ->
                            val x = pointer.x.toDouble(); val y = pointer.y.toDouble()
                            when (out) {
                                BrowserTrackpad.Out.DOWN -> { pressed = true; haptics.performHapticFeedback(HapticFeedbackType.LongPress); watch.input(BrowserInput.Down(x, y)) }
                                BrowserTrackpad.Out.UP -> { pressed = false; watch.input(BrowserInput.Up(x, y)) }
                                BrowserTrackpad.Out.TAP -> watch.input(BrowserInput.Tap(x, y))
                            }
                        },
                        onScroll = { dx, dy -> watch.input(BrowserInput.Scroll(pointer.x.toDouble(), pointer.y.toDouble(), dx, dy)) },
                        onZoom = { change, by -> zoom = (zoom * change).coerceIn(1f, BrowserTrackpad.MAX_ZOOM); pan = if (zoom == 1f) Offset.Zero else pan + by },
                    )
                } else Modifier.transformable(transform)),
        ) {
            Canvas(Modifier.matchParentSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y)) {
                watch.frames
                drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
                if (mine) {
                    val at = Offset(pointer.x * size.width, pointer.y * size.height)
                    val r = (if (pressed) 6.dp else 8.dp).toPx() / zoom
                    drawCircle(Color.Black.copy(alpha = 0.6f), r + 1.dp.toPx() / zoom, at, style = Stroke(1.dp.toPx() / zoom))
                    drawCircle(Color.White, r, at, style = Stroke(2.dp.toPx() / zoom))
                }
            }
        }
    }
}

/** The trackpad's rules, pure (upstream `BrowserTrackpadMath` and `BrowserOneFinger`, trackpad kind). */
object BrowserTrackpad {
    const val TAP_SLOP_DP = 8f
    const val HOLD_MS = 450L
    const val MAX_ZOOM = 4f
    const val PINCH_START = 0.06f

    enum class Out { DOWN, UP, TAP }

    /** Moves a pointer (fractions of the page) by finger travel, 1:1 with the drawn page. */
    fun move(pointer: Offset, dx: Float, dy: Float, drawnW: Float, drawnH: Float): Offset {
        if (drawnW <= 0f || drawnH <= 0f) return pointer
        return Offset((pointer.x + dx / drawnW).coerceIn(0f, 1f), (pointer.y + dy / drawnH).coerceIn(0f, 1f))
    }

    /** Two-finger travel as page scroll in page pixels (fingers up scroll the page down). */
    fun scroll(dx: Float, dy: Float, drawnW: Float, drawnH: Float, pageW: Float, pageH: Float): Pair<Int, Int> {
        val sx = if (drawnW > 0 && pageW > 0) pageW / drawnW else 1f
        val sy = if (drawnH > 0 && pageH > 0) pageH / drawnH else 1f
        return Math.round(-dx * sx) to Math.round(-dy * sy)
    }

    /** One finger: a still hold presses at once; travel then drags; lifting a press lets go; a still lift clicks. */
    class Finger {
        var moved = false; private set
        var down = false; private set
        fun held(): List<Out> { if (moved || down) return emptyList(); down = true; return listOf(Out.DOWN) }
        fun travelled() { moved = true }
        fun lifted(): List<Out> = when { down -> { down = false; listOf(Out.UP) }; moved -> emptyList(); else -> listOf(Out.TAP) }
        fun cancelled(): List<Out> { moved = true; return if (down) { down = false; listOf(Out.UP) } else emptyList() }
    }
}

private suspend fun PointerInputScope.browserTrackpad(
    slop: Float, drawn: () -> Pair<Float, Float>, page: () -> Pair<Float, Float>, pointer: () -> Offset,
    onPointer: (Offset) -> Unit, onOut: (BrowserTrackpad.Out) -> Unit, onScroll: (Int, Int) -> Unit, onZoom: (Float, Offset) -> Unit,
) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false).consume()
    val finger = BrowserTrackpad.Finger()
    val started = android.os.SystemClock.uptimeMillis()
    var travel = Offset.Zero
    var two = false
    var pinch = false
    var zoomed = 1f
    while (true) {
        val wait = if (!finger.moved && !finger.down && !two) BrowserTrackpad.HOLD_MS - (android.os.SystemClock.uptimeMillis() - started) else Long.MAX_VALUE
        val event = if (wait == Long.MAX_VALUE) awaitPointerEvent() else if (wait > 0) withTimeoutOrNull(wait) { awaitPointerEvent() } else null
        if (event == null) { finger.held().forEach(onOut); continue }
        val pressed = event.changes.filter { it.pressed }
        event.changes.forEach { it.consume() }
        if (pressed.isEmpty()) { if (!two) finger.lifted().forEach(onOut); break }
        if (pressed.size >= 2) {
            if (!two) { two = true; finger.cancelled().forEach(onOut) }
            val z = event.calculateZoom()
            val by = event.calculatePan()
            zoomed *= z
            if (pinch || kotlin.math.abs(zoomed - 1f) > BrowserTrackpad.PINCH_START) { pinch = true; onZoom(z, by) }
            else {
                val (w, h) = drawn(); val (pw, ph) = page()
                val (dx, dy) = BrowserTrackpad.scroll(by.x, by.y, w, h, pw, ph)
                if (dx != 0 || dy != 0) onScroll(dx, dy)
            }
            continue
        }
        if (two) continue
        val change = pressed.first()
        val delta = change.position - change.previousPosition
        travel += delta
        val (w, h) = drawn()
        if (!finger.moved && !finger.down && travel.getDistance() <= slop) continue
        val step = if (!finger.moved && !finger.down) travel else delta
        finger.travelled()
        onPointer(BrowserTrackpad.move(pointer(), step.x, step.y, w, h))
    }
}

/**
 * The phone's keyboard for the page: a one-space field. What is added goes as `text` (a line break as Enter), a delete of
 * the space is Backspace (held deletes keep repeating), the keyboard's action key is Enter.
 */
@Composable
private fun BrowserKeyField(onText: (String) -> Unit, onKey: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        field, { v ->
            if (v.composition != null) { field = v; return@BasicTextField }
            val now = v.text
            when {
                now.length > 1 -> {
                    val added = now.substring(1)
                    val lines = added.split('\n')
                    lines.forEachIndexed { i, line -> if (line.isNotEmpty()) onText(line); if (i < lines.lastIndex) onKey("Enter") }
                }
                now.isEmpty() -> onKey("Backspace")
            }
            field = TextFieldValue(" ", TextRange(1))
        },
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onKey("Enter") }),
        modifier = Modifier.height(1.dp).fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Type in the page" },
    )
}

/**
 * The address (upstream `BrowserAddressField`): the site's name centred, a secure site's lock beside it; while in
 * control a tap edits the whole address, and Go opens what was typed (a URL, a bare host as https, else a web search).
 * Watching, a tap says how to get control, as a tap on the page does.
 */
@Composable
private fun AddressBar(watch: BrowserWatch, url: String?, onEdit: () -> Unit) {
    val site = BrowserAddress.of(url)
    var editing by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    if (!watch.mine && editing) editing = false
    val shape = RoundedCornerShape(12.dp)
    val box = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 38.dp).clip(shape).background(HQColors.fill3)
    if (editing) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Row(box.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                field, { field = it },
                singleLine = true,
                textStyle = HQType.subheadline.copy(color = HQColors.label),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { watch.go(field.text); editing = false }),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                        if (field.text.isEmpty()) Text("Search or enter address", style = HQType.subheadline, color = HQColors.label3)
                        inner()
                    }
                },
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .onFocusChanged { if (focused && !it.isFocused) editing = false; focused = it.isFocused }
                    .semantics { contentDescription = "Address" },
            )
            Text("Cancel", style = HQType.subheadline, color = HQColors.tintText,
                modifier = Modifier.clickable(role = Role.Button) { editing = false }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    } else {
        Row(
            box.clickable(role = Role.Button) {
                if (watch.mine) {
                    val all = watch.view?.currentTab?.url ?: ""
                    field = TextFieldValue(all, TextRange(0, all.length))
                    onEdit()
                    editing = true
                } else if (!watch.someoneElse && !watch.waiting) watch.say("Tap Take Control to click, scroll and type on this page. Pinch to zoom.")
            }.semantics { contentDescription = "Address, ${site.host.ifEmpty { "empty" }}" }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            if (site.secure) Icon(Icons.Filled.Lock, null, tint = HQColors.label2, modifier = Modifier.size(12.dp).padding(end = 2.dp))
            Text(site.host.ifEmpty { if (watch.live) "" else "Loading…" }, style = HQType.subheadline, color = HQColors.label, maxLines = 1)
        }
    }
}

/**
 * A box or "Sign in with…" chooser the page opened (upstream `dialogAlert`). Chrome draws these outside the page, so the
 * frames never show them: the person holding the browser answers here. Two buttons side by side, more stacked.
 */
@Composable
private fun PageDialogAlert(dialog: BrowserPageDialog, onAnswer: (BrowserPageDialog.Choice, String?) -> Unit) {
    val choices = dialog.choices
    var text by remember(dialog.id) { mutableStateOf(dialog.defaultText ?: "") }
    val cancel = choices.firstOrNull { it.cancel }
    androidx.compose.ui.window.Dialog(onDismissRequest = { cancel?.let { onAnswer(it, null) } }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(32.dp)
        Column(
            Modifier.padding(horizontal = 36.dp).width(300.dp).clip(shape).background(net.sitekings.hermeshq.ui.kit.HQMenuColors.plate)
                .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp).semantics { contentDescription = "Page dialog" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(dialog.heading, style = HQType.headline, color = HQColors.label, textAlign = TextAlign.Center)
            dialog.body?.let { Spacer(Modifier.height(6.dp)); Text(it, style = HQType.subheadline, color = HQColors.label, textAlign = TextAlign.Center) }
            if (dialog.kind == BrowserPageDialog.Kind.PROMPT) {
                Spacer(Modifier.height(12.dp))
                BasicTextField(text, { text = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { choices.firstOrNull { it.withText }?.let { onAnswer(it, text) } }),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(HQColors.fill3).padding(horizontal = 10.dp, vertical = 8.dp)
                        .semantics { contentDescription = "Answer" })
            }
            Spacer(Modifier.height(18.dp))
            @Composable fun button(c: BrowserPageDialog.Choice, modifier: Modifier) {
                Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(HQColors.fill3)
                    .clickable(role = Role.Button) { onAnswer(c, if (c.withText) text else null) }.padding(horizontal = 12.dp, vertical = 8.dp), Alignment.Center) {
                    Text(c.title, style = if (c.cancel) HQType.body else HQType.headline, textAlign = TextAlign.Center,
                        color = if (c.destructive) HQColors.red else if (c.cancel) HQColors.label else HQColors.tintText)
                }
            }
            if (choices.size <= 2) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.forEach { button(it, Modifier.weight(1f)) }
            } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { button(it, Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** An add-on older than 3.7 can't send the page's popups: said once per add-on version when control is taken. */
@Composable
private fun PopupsUpdateAlert(onNotNow: () -> Unit, onUpdate: () -> Unit) {
    net.sitekings.hermeshq.ui.kit.HQAlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Update the Browser Add-on?") },
        text = { Text("Sign-in windows and boxes a page pops up, like “Sign in with Google” or “Leave this page?”, can show here once the browser add\u2011on on ${MoreWire.hostPhrase} is updated. Until then they stay out of sight. Hermes can update it; this closes the browser and Hermes restarts for a moment.") },
        dismissButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onNotNow) { Text("Not Now") } },
        confirmButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onUpdate) { Text("Update") } },
    )
}

/** The add-on's install or update, step by step, and the request to copy when Hermes won't take it from the app. */
@Composable
private fun AddOnProgress(
    phase: BrowserAddOnSetup.Phase, update: Boolean, onCopy: () -> Unit, onDone: () -> Unit,
    ask: ((String) -> Unit)? = null, helper: String = "", problem: String? = null,
) {
    val (title, line) = BrowserAddOnSetup.words(phase)
    val working = phase == BrowserAddOnSetup.Phase.Checking || phase == BrowserAddOnSetup.Phase.Installing || phase is BrowserAddOnSetup.Phase.Done
    PageState(title, line, if (working || phase is BrowserAddOnSetup.Phase.Restart) null else Icons.Filled.Language,
        spinner = working || phase is BrowserAddOnSetup.Phase.Restart,
        extra = {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when (phase) {
                    is BrowserAddOnSetup.Phase.Refused -> {
                        if (ask != null) GlassTextButton("Ask $helper to ${if (update) "Update" else "Install"} It", tint = HQColors.tint) { ask(BrowserAddOn.request(update)) }
                        GlassTextButton("Copy Request", tint = if (ask == null) HQColors.tint else HQColors.label, onClick = onCopy)
                        GlassTextButton("Done", onClick = onDone)
                    }
                    is BrowserAddOnSetup.Phase.Restart, is BrowserAddOnSetup.Phase.TimedOut -> {
                        if (ask != null) GlassTextButton("Ask $helper to Restart Hermes", tint = HQColors.tint) {
                            ask(net.sitekings.hermeshq.settings.MainBotRequest.restartPrompt("Watch Browser", BrowserAddOn.NAME, helper))
                        }
                        if (phase is BrowserAddOnSetup.Phase.TimedOut) GlassTextButton("Done", onClick = onDone)
                    }
                    is BrowserAddOnSetup.Phase.NotOut -> GlassTextButton("Done", onClick = onDone)
                    else -> Unit
                }
            }
            problem?.let { Spacer(Modifier.height(8.dp)); Text(it, style = HQType.footnote, color = HQColors.red, textAlign = TextAlign.Center) }
            if (phase is BrowserAddOnSetup.Phase.Refused) {
                Spacer(Modifier.height(12.dp))
                Text(if (update) "Or on that computer: hermes plugins update ${BrowserAddOn.NAME}, then restart Hermes."
                    else "Or on that computer: hermes plugins install ${BrowserAddOn.SOURCE} --enable, then restart Hermes.",
                    style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center)
            }
        })
}
