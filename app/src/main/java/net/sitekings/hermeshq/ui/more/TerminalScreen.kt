package net.sitekings.hermeshq.ui.more

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.TerminalBuffer
import net.sitekings.hermeshq.more.TerminalTabs
import net.sitekings.hermeshq.more.TerminalWire
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.settings.GatewayNaming
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * More › Terminal (docs/spec/terminal.md): shells on the Hermes computer over the add-on's terminal socket, one per
 * tab, up to 8. The first open asks; the phone's unlock is asked each time (⋯ › Require Unlock) and again when HQ comes
 * back from the background; the add-on's status is checked before dialling; a dropped socket redials (0.5 s doubling
 * to 8 s) and resumes from the last byte shown; End Shell and closing a running tab ask first.
 */
@Composable
fun TerminalScreen(model: AppModel, onBack: () -> Unit, initialCommand: String? = null) = TerminalScreen(model.connection?.http, onBack, initialCommand)

/** [initialCommand]: Sign In in Terminal's command, typed into a new shell once it answers. */
@Composable
fun TerminalScreen(http: GatewayHttp?, onBack: () -> Unit, initialCommand: String? = null) {
    if (http == null) {
        MorePage("Terminal", onBack) { PageState("Not Connected", "Terminal opens once this gateway is connected.") }
        return
    }
    if (http.isDemo) {
        MorePage("Terminal", onBack) {
            PageState(net.sitekings.hermeshq.demo.DemoGateway.NOT_AVAILABLE_TITLE,
                "Terminal runs a shell on the computer with Hermes. Connect your own gateway to use it.", Icons.Filled.Terminal)
        }
        return
    }
    val context = LocalContext.current
    val account = http.account
    val prefs = remember { context.getSharedPreferences("more", Context.MODE_PRIVATE) }
    val allowedKey = "hq.terminal.allowed.${account.key}"
    var allowed by remember { mutableStateOf(prefs.getBoolean(allowedKey, false)) }
    /** Turned on just now (its one tab is unused, so a command runs there rather than in a new tab). */
    val allowedAtOpen = remember { !prefs.getBoolean(allowedKey, false) }
    var declined by remember { mutableStateOf(false) }
    val host = GatewayNaming.title(account)
    when {
        declined -> { MorePage("Terminal", onBack) { PageState("Terminal Is Off", "Open it again from More when you want a shell on $host.", Icons.Filled.Terminal,
            extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Turn On", tint = HQColors.tint) { declined = false } }) }; return }
        !allowed -> {
            MorePage("Terminal", onBack) {
                PageState("Open a Terminal on $host?", TerminalScreenWords.consent(TerminalTabs.requiresUnlock(prefs)),
                    Icons.Filled.Terminal, extra = {
                        Spacer(Modifier.size(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassTextButton("Not Now") { declined = true }
                            GlassTextButton("Turn On", bold = true, tint = HQColors.tint) { prefs.edit().putBoolean(allowedKey, true).apply(); allowed = true }
                        }
                    })
            }
            return
        }
    }
    TerminalSession(http, prefs, host, onBack, TerminalScreenWords.initialCommand(initialCommand), firstOpen = allowedAtOpen)
}

/** The page's words that don't come from the wire. */
internal object TerminalScreenWords {
    /** The first open's question (upstream `TerminalConsentWords.points`). */
    fun consent(unlock: Boolean): String = buildString {
        append("What you type runs on that computer, with the same access Hermes has there, including its files. ")
        append("Turn it on only for a computer you trust.")
        if (unlock) append(" ${TerminalUnlock.MEANS.replaceFirstChar { it.uppercase() }} is asked each time the Terminal opens.")
    }

    /** A command to run once a shell is live (Sign In in Terminal): one line of at most 300 visible characters. */
    fun initialCommand(command: String?): String? {
        val raw = command?.trim()?.takeIf { it.isNotEmpty() && it.length <= 300 } ?: return null
        return raw.takeIf { r -> r.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() } }
    }
}

/** What the page shows before the shells: the unlock, a refused unlock, the add-on check, or why it can't open. */
private sealed class Gate {
    data object Asking : Gate()
    data class Locked(val why: String?) : Gate()
    data object Checking : Gate()
    data class Unavailable(val words: TerminalWire.Words) : Gate()
    data object Open : Gate()
}

private sealed class TermPhase {
    data object Dialling : TermPhase()
    data object Live : TermPhase()
    data class Ended(val ending: TerminalWire.Ending, val words: TerminalWire.Words) : TermPhase()
}

/** One tab: its own screen, socket and 32-hex session (upstream `TerminalTab`). */
private class TermTab(var session: String, customName: String) {
    val buffer = TerminalBuffer(80, 24)
    var version by mutableIntStateOf(0)
    /** Null until it first dials. */
    var phase by mutableStateOf<TermPhase?>(null)
    var shell by mutableStateOf<String?>(null)
    /** What the person named it (hold › Rename Tab…), "" when it goes by what runs in it. */
    var customName by mutableStateOf(customName)
    var shown = 0L
    var socket: WebSocket? = null
    var dialJob: Job? = null
    var everLive = false
    /** End Shell was chosen here: the card says so rather than the exit code. */
    var endedHere = false
    var exitCode: Int? = null
    /** Sign In in Terminal: typed with Return once this new shell first answers. */
    var pendingCommand: String? = null
    /** Close Tab: the tab goes once its shell has ended. */
    var closing = false
    /** New Shell while one is open: the next shell starts once this one has ended. */
    var newAfterEnd = false
    var size = 80 to 24

    val live get() = phase == TermPhase.Live
    fun name(): String? = TerminalTabs.name(buffer.title, shell)
    fun send(text: String) { socket?.send(text.toByteArray(Charsets.UTF_8).toByteString()) }
    fun clearScreen() { buffer.clear(); shown = 0; version++ }
    fun stop() { dialJob?.cancel(); dialJob = null; socket?.let { val s = it; socket = null; s.close(1000, null) } }
}

/** The page's tabs and their sockets (upstream `TerminalViewController`'s tab half). */
private class TerminalShells(private val http: GatewayHttp, private val prefs: android.content.SharedPreferences, private val scope: CoroutineScope) {
    private val account = http.account.key
    val tabs = mutableStateListOf<TermTab>()
    var current by mutableIntStateOf(0)
        private set
    /** Past the question, the unlock and the add-on check: a new tab dials at once. */
    var open by mutableStateOf(false)
        private set

    init {
        val names = TerminalTabs.names(prefs, account)
        TerminalTabs.sessions(prefs, account).forEachIndexed { i, s -> tabs.add(TermTab(s, names.getOrElse(i) { "" })) }
        current = TerminalTabs.selected(prefs, account).coerceIn(0, tabs.lastIndex)
    }

    val front: TermTab get() = tabs[current.coerceIn(0, tabs.lastIndex)]

    fun titles(): List<String> = tabs.mapIndexed { i, t -> t.version; TerminalTabs.title(i, t.customName, t.name()) }

    private fun save() {
        TerminalTabs.setSessions(prefs, tabs.map { it.session }, account)
        TerminalTabs.setNames(prefs, tabs.map { it.customName }, account)
        TerminalTabs.setSelected(prefs, current, account)
    }

    fun openAll() { open = true; tabs.forEach(::connect) }

    /** Gives [command] a brand-new tab (or the unused first tab just turned on), so a running shell is never typed into. */
    fun prepare(command: String, firstOpen: Boolean) {
        if (firstOpen && tabs.size == 1) { tabs[0].pendingCommand = command; return }
        if (tabs.size >= TerminalTabs.MAX_TABS) return
        newTab()
        front.pendingCommand = command
    }

    fun hangUp() { tabs.forEach { it.stop() } }

    fun connect(tab: TermTab) {
        tab.stop()
        tab.endedHere = false; tab.exitCode = null; tab.everLive = false
        tab.phase = TermPhase.Dialling
        dial(tab, 0)
    }

    private fun dial(tab: TermTab, attempt: Int) {
        tab.dialJob?.cancel()
        tab.dialJob = scope.launch {
            var n = attempt
            while (true) {
                if (n > 0) {
                    if (!tab.everLive && n >= TerminalWire.FIRST_OPEN_DIALS) {
                        tab.phase = TermPhase.Ended(TerminalWire.Ending.RETRY, TerminalWire.words(TerminalWire.Ending.RETRY, null, false)); return@launch
                    }
                    delay(TerminalWire.backoffMs(n - 1))
                }
                if (tab.phase !is TermPhase.Live) tab.phase = TermPhase.Dialling
                try {
                    val ticket = http.wsTicket()
                    val url = TerminalWire.socketUrl(http.url(TerminalWire.PATH,
                        TerminalWire.query(tab.session, tab.size.first, tab.size.second, tab.shown.takeIf { it > 0 }) + ("ticket" to ticket)).toString())
                    val client = http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS).build()
                    tab.socket = client.newWebSocket(Request.Builder().url(url).build(), listener(tab))
                    return@launch
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Log.i(TAG, "dial failed: ${MoreWire.reason(e)}")
                    n++
                }
            }
        }
    }

    private fun listener(tab: TermTab) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { scope.launch { if (tab.socket === webSocket) { tab.phase = TermPhase.Live; tab.everLive = true } } }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val data = bytes.toByteArray()
            scope.launch {
                if (tab.socket !== webSocket) return@launch
                tab.buffer.write(data); tab.shown += data.size; tab.version++
                // The shell's first output (its prompt): the waiting command is typed once, after a beat.
                tab.pendingCommand?.let { command ->
                    tab.pendingCommand = null
                    scope.launch { delay(300); if (tab.socket === webSocket) tab.send(command + "\r") }
                }
            }
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            scope.launch {
                if (tab.socket !== webSocket) return@launch
                when (val f = TerminalWire.parse(text)) {
                    is TerminalWire.Frame.Ready -> {
                        if (f.offset != tab.shown) { tab.buffer.clear(); tab.shown = f.offset; tab.version++ }
                        tab.shell = f.shell
                        tab.phase = TermPhase.Live; tab.everLive = true
                    }
                    is TerminalWire.Frame.Exit -> tab.exitCode = f.code
                    TerminalWire.Frame.Ping -> webSocket.send(TerminalWire.ping)
                    TerminalWire.Frame.Other -> Unit
                }
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code.takeIf { it in 1000..4999 && it != 1004 && it != 1005 && it != 1006 } ?: 1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(webSocket, code, null)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(webSocket, null, response?.code)
        private fun ended(webSocket: WebSocket, code: Int?, status: Int?) {
            Log.i(TAG, TerminalWire.logLine(code, status))
            scope.launch {
                if (tab.socket !== webSocket) return@launch
                tab.socket = null
                when (val e = TerminalWire.ending(code, status)) {
                    TerminalWire.Ending.RETRY -> dial(tab, 1)
                    TerminalWire.Ending.ENDED -> shellEnded(tab)
                    else -> tab.phase = TermPhase.Ended(e, TerminalWire.words(e, tab.exitCode, tab.endedHere))
                }
            }
        }
    }

    /** The shell is gone: the next open starts a fresh one; a closing tab goes; New Shell's next shell starts. */
    private fun shellEnded(tab: TermTab) {
        tab.session = TerminalWire.newSession()
        save()
        if (tab.closing && tabs.size > 1) { remove(tab); return }
        tab.closing = false
        if (tab.newAfterEnd) {
            tab.newAfterEnd = false
            tab.clearScreen()
            connect(tab)
            return
        }
        tab.phase = TermPhase.Ended(TerminalWire.Ending.ENDED, TerminalWire.words(TerminalWire.Ending.ENDED, tab.exitCode, tab.endedHere))
    }

    fun select(index: Int) {
        if (index !in tabs.indices) return
        current = index
        save()
    }

    fun newTab() {
        if (tabs.size >= TerminalTabs.MAX_TABS) return
        val tab = TermTab(TerminalWire.newSession(), "")
        tab.size = front.size
        tabs.add(tab)
        Log.i(TAG, "new tab (${tabs.size} open)")
        if (open) connect(tab)
        select(tabs.lastIndex)
    }

    /** Close Tab on a running shell (after its question): the shell ends, and the tab goes even if the link drops first. */
    fun closeRunning(tab: TermTab) {
        if (tab.closing || tabs.count { !it.closing } <= 1) return
        tab.closing = true
        tab.socket?.send(TerminalWire.end)
        scope.launch { delay(3_000); if (tab in tabs) remove(tab) }
    }

    fun remove(tab: TermTab) {
        val index = tabs.indexOf(tab)
        if (tabs.size <= 1 || index < 0) { tab.closing = false; return }
        tab.stop()
        tabs.removeAt(index)
        current = TerminalTabs.frontAfterRemove(index, current, tabs.size)
        save()
        Log.i(TAG, "closed a tab (${tabs.size} open)")
    }

    fun move(from: Int, to: Int) {
        if (from !in tabs.indices || to !in tabs.indices || from == to) return
        val front = this.front
        tabs.add(to, tabs.removeAt(from))
        current = tabs.indexOf(front)
        save()
    }

    fun rename(index: Int, typed: String) {
        val tab = tabs.getOrNull(index) ?: return
        tab.customName = TerminalTabs.cleanName(typed)
        save()
    }

    fun newShell(tab: TermTab) {
        if (tab.live) { tab.newAfterEnd = true; tab.socket?.send(TerminalWire.end) }
        else { tab.session = TerminalWire.newSession(); save(); tab.clearScreen(); connect(tab) }
    }

    fun endShell(tab: TermTab) { tab.endedHere = true; tab.socket?.send(TerminalWire.end) }

    companion object { const val TAG = "HQTerminal" }
}

private fun Context.activity(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()

@Composable
private fun TerminalSession(
    http: GatewayHttp, prefs: android.content.SharedPreferences, host: String, onBack: () -> Unit,
    initialCommand: String? = null, firstOpen: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clip = LocalClipboardManager.current
    val shells = remember { TerminalShells(http, prefs, scope).also { s -> initialCommand?.let { s.prepare(it, firstOpen) } } }
    var gate by remember { mutableStateOf<Gate>(Gate.Asking) }
    var lockOn by remember { mutableStateOf(TerminalTabs.requiresUnlock(prefs)) }
    /** The app went away with the lock on: the shells stay connected but hidden, and take no keys, until unlocked. */
    var relocked by remember { mutableStateOf(false) }
    var relockWhy by remember { mutableStateOf<String?>(null) }
    /** HQ isn't in front: a plain panel covers the shells. */
    var covered by remember { mutableStateOf(false) }
    var askOnReturn by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    var ctrl by remember { mutableStateOf(false) }

    val pastUnlock = gate is Gate.Checking || gate is Gate.Unavailable || gate is Gate.Open
    val shellsOpen = gate is Gate.Open && !relocked

    suspend fun checkAndConnect() {
        gate = Gate.Checking
        val support = try { TerminalWire.support(withContext(kotlinx.coroutines.Dispatchers.IO) { http.json("GET", TerminalWire.STATUS, timeoutS = 20) }.asObj()) }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (MoreWire.isMissingRoute(e)) TerminalWire.Support.UPDATE_ADDON else { gate = Gate.Unavailable(TerminalWire.Words("Can’t Check the Terminal", MoreWire.reason(e))); return }
        }
        gate = when (support) {
            TerminalWire.Support.READY -> { shells.openAll(); Gate.Open }
            TerminalWire.Support.OFF -> Gate.Unavailable(TerminalWire.words(TerminalWire.Ending.OFF, null, false))
            TerminalWire.Support.UNSUPPORTED -> Gate.Unavailable(TerminalWire.words(TerminalWire.Ending.UNSUPPORTED, null, false))
            TerminalWire.Support.UPDATE_ADDON -> Gate.Unavailable(TerminalWire.Words("Update the Add-On",
                "Terminal needs the Hermes HQ add-on 0.9.25 or later on ${MoreWire.hostPhrase}. Update it from Status & Maintenance."))
        }
    }

    /** The unlock (when on), then the add-on, then the sockets. */
    suspend fun open() {
        gate = Gate.Asking
        if (lockOn) when (TerminalUnlock.ask(context, "Unlock the Terminal")) {
            TerminalUnlock.Answer.UNLOCKED -> Unit
            TerminalUnlock.Answer.REFUSED -> { gate = Gate.Locked(null); return }
            TerminalUnlock.Answer.UNAVAILABLE -> { gate = Gate.Locked(TerminalUnlock.CANT_CHECK); return }
        }
        checkAndConnect()
    }

    fun unlocked() { relocked = false; relockWhy = null; askOnReturn = false }

    suspend fun unlockAgain() {
        if (!relocked || unlocking) return
        unlocking = true
        val answer = try { TerminalUnlock.ask(context, "Unlock the Terminal") } finally { unlocking = false }
        when (answer) {
            TerminalUnlock.Answer.UNLOCKED -> unlocked()
            TerminalUnlock.Answer.REFUSED -> relockWhy = null
            TerminalUnlock.Answer.UNAVAILABLE -> relockWhy = TerminalUnlock.CANT_CHECK
        }
    }

    /** ⋯ › Require Unlock. Turning it on asks nothing; turning it off asks first (a refusal leaves it on). */
    fun toggleLock() {
        if (!lockOn) { lockOn = true; TerminalTabs.setRequiresUnlock(prefs, true); return }
        scope.launch {
            if (TerminalUnlock.ask(context, "Turn off Require Unlock for the Terminal") == TerminalUnlock.Answer.REFUSED) return@launch
            lockOn = false
            TerminalTabs.setRequiresUnlock(prefs, false)
            Log.i(TerminalShells.TAG, "lock turned off")
            if (relocked) unlocked()
        }
    }

    LaunchedEffect(Unit) { open() }
    // Leaving the page drops the sockets; the computer keeps each shell 15 minutes for the next open.
    DisposableEffect(Unit) { onDispose { shells.hangUp() } }
    // The app switcher never shows a shell (as the Screen hides its picture).
    DisposableEffect(Unit) {
        val activity = context.activity()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity?.setRecentsScreenshotEnabled(false)
        onDispose { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity?.setRecentsScreenshotEnabled(true) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> covered = true
                // Away with the lock on: the unlock again before the shells show.
                Lifecycle.Event.ON_STOP -> if (lockOn && (gate is Gate.Checking || gate is Gate.Unavailable || gate is Gate.Open)) {
                    if (!relocked) Log.i(TerminalShells.TAG, "locked again (the app went away)")
                    relocked = true; relockWhy = null; askOnReturn = true; renaming = null
                }
                Lifecycle.Event.ON_RESUME -> {
                    covered = false
                    if (relocked && askOnReturn) { askOnReturn = false; scope.launch { unlockAgain() } }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val tab = shells.front
    val phase = tab.phase
    val live = phase == TermPhase.Live && shellsOpen

    fun paste() {
        val text = clip.getText()?.text?.takeIf { it.isNotEmpty() } ?: return
        val lines = text.count { it == '\n' } + 1
        if (lines > 1) dialog = MoreDialog("Paste $lines Lines?", "Each line may run as a command as it lands.", "Paste") { tab.send(text.replace("\r\n", "\r").replace('\n', '\r')) }
        else tab.send(text)
    }
    fun closeTab(index: Int) {
        val t = shells.tabs.getOrNull(index) ?: return
        if (shells.tabs.size <= 1 || t.closing) return
        if (!t.live) { shells.remove(t); return }
        dialog = MoreDialog("Close This Tab?", "Its shell ends, with anything still running in it.", "Close Tab", destructive = true) { shells.closeRunning(t) }
    }
    fun newShell() {
        if (!tab.live) { shells.newShell(tab); return }
        dialog = MoreDialog("Start a New Shell?", "The shell open now ends, with anything still running in it.", "New Shell", destructive = true) { shells.newShell(tab) }
    }

    MorePage("Terminal", onBack, actions = {
        if (shellsOpen && shells.tabs.size < TerminalTabs.MAX_TABS) { GlassCircleButton(Icons.Filled.Add, "New Tab") { shells.newTab() }; Spacer(Modifier.width(8.dp)) }
        Box {
            GlassCircleButton(Icons.Filled.MoreHoriz, "More") { menu = true }
            HQMenu(menu, { menu = false }) {
                val lock = @Composable { HQMenuItem(TerminalUnlock.NAME, Icons.Filled.Fingerprint, checked = lockOn) { menu = false; toggleLock() } }
                if (relocked) { lock(); return@HQMenu }
                HQMenuItem("Paste", Icons.Filled.ContentPaste, enabled = live) { menu = false; paste() }
                HQMenuItem("Copy All", Icons.Filled.ContentCopy, enabled = shellsOpen) { menu = false; clip.setText(AnnotatedString(tab.buffer.allText())) }
                HQMenuDivider()
                lock()
                HQMenuDivider()
                if (shellsOpen) HQMenuItem("New Tab", Icons.Filled.Tab, enabled = shells.tabs.size < TerminalTabs.MAX_TABS) { menu = false; shells.newTab() }
                if (shells.tabs.size > 1) {
                    HQMenuItem("Rename Tab…", Icons.Filled.Edit) { menu = false; renaming = shells.current }
                    HQMenuItem("Close Tab", Icons.Filled.Close) { menu = false; closeTab(shells.current) }
                }
                if (gate is Gate.Open && phase != null && phase != TermPhase.Dialling) HQMenuItem("New Shell", Icons.Filled.Refresh) { menu = false; newShell() }
                if (live) HQMenuItem("End Shell", Icons.Filled.PowerSettingsNew, destructive = true) {
                    menu = false
                    dialog = MoreDialog("End This Shell?", "Anything still running in it stops.", "End Shell", destructive = true) { shells.endShell(tab) }
                }
            }
        }
    }) {
        when (val g = gate) {
            Gate.Asking -> if (lockOn) PageState("Unlock the Terminal", "Use ${TerminalUnlock.MEANS} to open a shell on $host.", Icons.Filled.Lock)
                else PageState("Connecting…", spinner = true)
            is Gate.Locked -> PageState("Terminal Locked", g.why ?: "Unlock with ${TerminalUnlock.MEANS} to open the shell.", Icons.Filled.Lock, extra = {
                Spacer(Modifier.size(12.dp)); GlassTextButton("Unlock", bold = true, tint = HQColors.tint) { scope.launch { open() } }
            })
            Gate.Checking -> PageState("Checking the Terminal…", spinner = true)
            is Gate.Unavailable -> PageState(g.words.title, g.words.body, Icons.Filled.Terminal, retry = { scope.launch { checkAndConnect() } })
            Gate.Open -> Column(Modifier.fillMaxSize().imePadding()) {
                if (shells.tabs.size > 1 && !relocked) TabStrip(shells.titles(), shells.current, onSelect = shells::select, onClose = ::closeTab,
                    onRename = { renaming = it }, onMove = shells::move)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    key(tab) {
                        TerminalView(tab.buffer, tab.version) { cols, rows ->
                            if (tab.size != cols to rows) { tab.size = cols to rows; tab.buffer.resize(cols, rows); tab.version++; tab.socket?.send(TerminalWire.resize(cols, rows)) }
                        }
                    }
                    if (phase is TermPhase.Ended) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) {
                        PageState(phase.words.title, phase.words.body, Icons.Filled.Terminal, extra = {
                            Spacer(Modifier.size(12.dp))
                            if (phase.ending == TerminalWire.Ending.REPLACED || phase.ending == TerminalWire.Ending.RETRY || phase.ending == TerminalWire.Ending.BLOCKED)
                                GlassTextButton(if (phase.ending == TerminalWire.Ending.REPLACED) "Open Here" else "Try Again", bold = true, tint = HQColors.tint) { shells.connect(tab) }
                            else GlassTextButton("New Shell", bold = true, tint = HQColors.tint) { shells.newShell(tab) }
                        })
                    }
                    if (phase == null || phase == TermPhase.Dialling) Text(if (tab.everLive) "Reconnecting…" else "Connecting…", style = HQType.footnote, color = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
                    if (relocked || covered) Box(Modifier.fillMaxSize().background(TermBg).pointerInput(Unit) { detectTapGestures { } }, Alignment.Center) {
                        if (relocked) PageState("Terminal Locked", relockWhy ?: "Unlock with ${TerminalUnlock.MEANS} to see the shell again.", Icons.Filled.Lock, extra = {
                            Spacer(Modifier.size(12.dp)); GlassTextButton("Unlock", bold = true, tint = HQColors.tint) { scope.launch { unlockAgain() } }
                        })
                    }
                }
                KeyBar(enabled = live && !covered, ctrl = ctrl, onCtrl = { ctrl = !ctrl }, send = { tab.send(it) }) { typed ->
                    if (ctrl && typed.length == 1) { ctrl = false; tab.send(controlOf(typed[0])) } else tab.send(typed)
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
    renaming?.let { index ->
        val t = shells.tabs.getOrNull(index)
        if (t == null) renaming = null
        else RenameTabDialog(t.customName, t.name() ?: "Shell ${index + 1}", onDismiss = { renaming = null }) { shells.rename(index, it) }
    }
}

/** Hold a tab › Rename Tab… Left empty, it goes back to being named by what runs in it. */
@Composable
private fun RenameTabDialog(current: String, placeholder: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Tab") },
        text = {
            Column {
                Text("Leave it empty to name it after what runs in it.", style = HQType.footnote, color = HQColors.label2)
                Spacer(Modifier.height(10.dp))
                HQTextField(text, { text = it.take(TerminalTabs.MAX_NAME) }, placeholder, autoFocus = true)
            }
        },
        confirmButton = { HQAlertButton(onClick = { onDismiss(); onSave(text) }) { Text("Rename") } },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The row of tabs over the screens (upstream `TerminalTabStrip`), once there are two: tap one to bring it in front, ✕ on
 * the one in front closes it, hold any tab for Rename Tab…, Move Left, Move Right and Close Tab.
 */
@Composable
private fun TabStrip(titles: List<String>, current: Int, onSelect: (Int) -> Unit, onClose: (Int) -> Unit, onRename: (Int) -> Unit, onMove: (Int, Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(TermBg).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        titles.forEachIndexed { index, title ->
            var held by remember { mutableStateOf(false) }
            val front = index == current
            Box {
                Row(
                    Modifier.heightIn(min = 32.dp).widthIn(min = 88.dp, max = 220.dp).clip(CircleShape)
                        .background(if (front) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                        .pointerInput(index) { detectTapGestures(onTap = { onSelect(index) }, onLongPress = { held = true }) }
                        .semantics { contentDescription = "$title, Tab ${index + 1} of ${titles.size}"; selected = front }
                        .padding(start = 12.dp, end = if (front) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp), color = if (front) Color.White else Color.White.copy(alpha = 0.56f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (front) Box(Modifier.size(32.dp).tap { onClose(index) }.semantics { contentDescription = "Close Tab" }, Alignment.Center) {
                        androidx.compose.material3.Icon(Icons.Filled.Close, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
                    }
                }
                HQMenu(held, { held = false }) {
                    HQMenuItem("Rename Tab…", Icons.Filled.Edit) { held = false; onRename(index) }
                    HQMenuItem("Move Left", Icons.AutoMirrored.Filled.ArrowBack, enabled = index > 0) { held = false; onMove(index, index - 1) }
                    HQMenuItem("Move Right", Icons.AutoMirrored.Filled.ArrowForward, enabled = index < titles.lastIndex) { held = false; onMove(index, index + 1) }
                    HQMenuDivider()
                    HQMenuItem("Close Tab", Icons.Filled.Close, destructive = true) { held = false; onClose(index) }
                }
            }
        }
    }
}

/** Ctrl+letter → its control byte (ctrl-c → ETX). Anything else goes through as typed. */
internal fun controlOf(c: Char): String = when (val u = c.uppercaseChar()) {
    in '@'..'_' -> (u.code - 64).toChar().toString()
    '?' -> "\u007F"
    ' ' -> "\u0000"
    else -> c.toString()
}

private val TermBg = Color(0xFF1C1C1E)
private val TermInk = Color(0xFFE5E5EA)

@Composable
private fun TerminalView(buffer: TerminalBuffer, version: Int, onSize: (Int, Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 15.sp, color = TermInk)
    val density = LocalDensity.current
    val list = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize().background(TermBg).padding(6.dp)) {
        val cell = remember(style) { measurer.measure("M", style).size }
        val cols = with(density) { (maxWidth.toPx() / cell.width.coerceAtLeast(1)).toInt() }.coerceIn(20, 300)
        val rows = with(density) { (maxHeight.toPx() / 15.sp.toPx()).toInt() }.coerceIn(5, 200)
        LaunchedEffect(cols, rows) { onSize(cols, rows) }
        val lines = remember(version) { buffer.scrollback.toList() + buffer.visibleLines() }
        val cursorLine = buffer.scrollback.size + buffer.cursorRow
        LaunchedEffect(version) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), state = list) {
            itemsIndexed(lines) { i, line ->
                val text = if (i == cursorLine) buildAnnotatedString {
                    val col = buffer.cursorCol
                    val padded = line.padEnd(col + 1)
                    append(padded.substring(0, col))
                    withStyle(SpanStyle(background = TermInk, color = TermBg)) { append(padded[col]) }
                    append(padded.substring(col + 1))
                } else AnnotatedString(line.ifEmpty { " " })
                Text(text, style = style, softWrap = false, maxLines = 1)
            }
        }
    }
}

/** The key bar (layout A): esc, ctrl (sticky for one key), tab at the left; the arrows at the right; ⌨ types. */
@Composable
private fun KeyBar(enabled: Boolean, ctrl: Boolean, onCtrl: () -> Unit, send: (String) -> Unit, typed: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // A one-space field: what is added is sent, a delete of the space is a backspace (held deletes keep repeating).
    var field by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    Column(Modifier.fillMaxWidth().background(TermBg).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Key("esc", enabled) { send("\u001B") }
            Key("ctrl", enabled, on = ctrl) { onCtrl() }
            Key("tab", enabled) { send("\t") }
            Spacer(Modifier.weight(1f))
            Key("←", enabled) { send("\u001B[D") }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Key("↑", enabled, half = true) { send("\u001B[A") }
                Key("↓", enabled, half = true) { send("\u001B[B") }
            }
            Key("→", enabled) { send("\u001B[C") }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF48484A)).tap(enabled = enabled) { focus.requestFocus(); keyboard?.show() }, Alignment.Center) {
                androidx.compose.material3.Icon(Icons.Filled.Keyboard, "Keyboard", tint = TermInk, modifier = Modifier.size(22.dp))
            }
        }
        BasicTextField(
            field, { v ->
                val now = v.text
                when {
                    now.length > 1 -> typed(now.substring(1).replace('\n', '\r'))
                    now.isEmpty() -> send("\u007F")
                }
                field = TextFieldValue(" ", TextRange(1))
            },
            enabled = enabled,
            textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Send),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send("\r") }),
            modifier = Modifier.height(1.dp).fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
private fun Key(label: String, enabled: Boolean, on: Boolean = false, half: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.width(if (half) 40.dp else 46.dp).height(if (half) 19.dp else 40.dp).clip(RoundedCornerShape(if (half) 5.dp else 8.dp))
        .background(if (on) HQColors.tint else Color(0xFF48484A)).tap(enabled = enabled, onClick = onClick), Alignment.Center) {
        Text(label, style = if (half) HQType.caption2 else HQType.subheadline, color = if (enabled) TermInk else TermInk.copy(alpha = 0.4f))
    }
}
