package net.sitekings.hermeshq.ui.more

import android.content.Context
import android.util.Log
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.TerminalBuffer
import net.sitekings.hermeshq.more.TerminalWire
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.settings.GatewayNaming
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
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
 * More › Terminal (docs/spec/terminal.md): one shell on the Hermes computer over the add-on's terminal socket. The
 * first open asks; the add-on's status is checked before dialling; a dropped socket redials (0.5 s doubling to 8 s)
 * and resumes from the last byte shown; End Shell asks first.
 */
@Composable
fun TerminalScreen(model: AppModel, onBack: () -> Unit) {
    val http = model.connection?.http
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
    var declined by remember { mutableStateOf(false) }
    val host = GatewayNaming.title(account)
    when {
        declined -> { MorePage("Terminal", onBack) { PageState("Terminal Is Off", "Open it again from More when you want a shell on $host.", Icons.Filled.Terminal,
            extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open a Terminal", tint = HQColors.tint) { declined = false } }) }; return }
        !allowed -> {
            MorePage("Terminal", onBack) {
                PageState("Open a Terminal on $host?", "A shell on this computer runs as the Hermes user. Anyone holding this phone unlocked can type into it.",
                    Icons.Filled.Terminal, extra = {
                        Spacer(Modifier.size(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassTextButton("Not Now") { declined = true }
                            GlassTextButton("Open", bold = true, tint = HQColors.tint) { prefs.edit().putBoolean(allowedKey, true).apply(); allowed = true }
                        }
                    })
            }
            return
        }
    }
    TerminalSession(http, prefs, onBack)
}

private sealed class TermPhase {
    data object Checking : TermPhase()
    data class Unavailable(val words: TerminalWire.Words) : TermPhase()
    data object Dialling : TermPhase()
    data object Live : TermPhase()
    data class Ended(val ending: TerminalWire.Ending, val words: TerminalWire.Words) : TermPhase()
}

@Composable
private fun TerminalSession(http: GatewayHttp, prefs: android.content.SharedPreferences, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val sessionKey = "hq.terminal.session.${http.account.key}"
    var session by remember { mutableStateOf(prefs.getString(sessionKey, null)?.takeIf(TerminalWire::isSession) ?: TerminalWire.newSession().also { prefs.edit().putString(sessionKey, it).apply() }) }
    var phase by remember { mutableStateOf<TermPhase>(TermPhase.Checking) }
    val buffer = remember { TerminalBuffer(80, 24) }
    var version by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(0L) }
    var socket by remember { mutableStateOf<WebSocket?>(null) }
    var dialJob by remember { mutableStateOf<Job?>(null) }
    var everLive by remember { mutableStateOf(false) }
    var endedHere by remember { mutableStateOf(false) }
    var exitCode by remember { mutableStateOf<Int?>(null) }
    var size by remember { mutableStateOf(80 to 24) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var menu by remember { mutableStateOf(false) }
    var ctrl by remember { mutableStateOf(false) }
    var check by remember { mutableIntStateOf(0) }

    fun send(text: String) { socket?.send(text.toByteArray(Charsets.UTF_8).toByteString()) }

    lateinit var dial: (Int) -> Unit
    fun listener() = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { scope.launch { if (socket === webSocket) { phase = TermPhase.Live; everLive = true } } }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val data = bytes.toByteArray()
            scope.launch { if (socket === webSocket) { buffer.write(data); shown += data.size; version++ } }
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            scope.launch {
                if (socket !== webSocket) return@launch
                when (val f = TerminalWire.parse(text)) {
                    is TerminalWire.Frame.Ready -> { if (f.offset != shown) { buffer.clear(); shown = f.offset; version++ }; phase = TermPhase.Live; everLive = true }
                    is TerminalWire.Frame.Exit -> exitCode = f.code
                    TerminalWire.Frame.Ping -> webSocket.send(TerminalWire.ping)
                    TerminalWire.Frame.Other -> Unit
                }
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code.takeIf { it in 1000..4999 && it != 1004 && it != 1005 && it != 1006 } ?: 1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(webSocket, code, null)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(webSocket, null, response?.code)
        private fun ended(webSocket: WebSocket, code: Int?, status: Int?) {
            Log.i("HQTerminal", TerminalWire.logLine(code, status))
            scope.launch {
                if (socket !== webSocket) return@launch
                socket = null
                when (val e = TerminalWire.ending(code, status)) {
                    TerminalWire.Ending.RETRY -> dial(1)
                    else -> phase = TermPhase.Ended(e, TerminalWire.words(e, exitCode, endedHere))
                }
            }
        }
    }

    dial = { attempt ->
        dialJob?.cancel()
        dialJob = scope.launch {
            var n = attempt
            while (true) {
                if (n > 0) {
                    if (!everLive && n >= TerminalWire.FIRST_OPEN_DIALS) { phase = TermPhase.Ended(TerminalWire.Ending.RETRY, TerminalWire.words(TerminalWire.Ending.RETRY, null, false)); return@launch }
                    delay(TerminalWire.backoffMs(n - 1))
                }
                if (phase !is TermPhase.Live) phase = TermPhase.Dialling
                try {
                    val ticket = http.wsTicket()
                    val url = TerminalWire.socketUrl(http.url(TerminalWire.PATH, TerminalWire.query(session, size.first, size.second, shown.takeIf { it > 0 }) + ("ticket" to ticket)).toString())
                    val client = http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS).build()
                    socket = client.newWebSocket(Request.Builder().url(url).build(), listener())
                    return@launch
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Log.i("HQTerminal", "dial failed: ${MoreWire.reason(e)}")
                    n++
                }
            }
        }
    }

    LaunchedEffect(check) {
        phase = TermPhase.Checking
        val support = try { TerminalWire.support(withContext(kotlinx.coroutines.Dispatchers.IO) { http.json("GET", TerminalWire.STATUS, timeoutS = 20) }.asObj()) }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (MoreWire.isMissingRoute(e)) TerminalWire.Support.UPDATE_ADDON else { phase = TermPhase.Unavailable(TerminalWire.Words("Can’t Check the Terminal", MoreWire.reason(e))); return@LaunchedEffect }
        }
        when (support) {
            TerminalWire.Support.READY -> dial(0)
            TerminalWire.Support.OFF -> phase = TermPhase.Unavailable(TerminalWire.words(TerminalWire.Ending.OFF, null, false))
            TerminalWire.Support.UNSUPPORTED -> phase = TermPhase.Unavailable(TerminalWire.words(TerminalWire.Ending.UNSUPPORTED, null, false))
            TerminalWire.Support.UPDATE_ADDON -> phase = TermPhase.Unavailable(TerminalWire.Words("Update the Add-On",
                "Terminal needs the Hermes HQ add-on 0.9.25 or later on ${MoreWire.hostPhrase}. Update it from Status & Maintenance."))
        }
    }
    // Leaving the page drops the socket; the computer keeps the shell 15 minutes for the next open.
    DisposableEffect(Unit) { onDispose { dialJob?.cancel(); socket?.close(1000, null); socket = null } }

    fun newShell() {
        socket?.let { val s = it; socket = null; s.close(1000, null) }
        session = TerminalWire.newSession().also { prefs.edit().putString(sessionKey, it).apply() }
        buffer.clear(); shown = 0; version++; endedHere = false; exitCode = null; everLive = false
        dial(0)
    }
    fun paste() {
        val text = clip.getText()?.text?.takeIf { it.isNotEmpty() } ?: return
        val lines = text.count { it == '\n' } + 1
        if (lines > 1) dialog = MoreDialog("Paste $lines Lines?", "Each line may run as a command as it lands.", "Paste") { send(text.replace("\r\n", "\r").replace('\n', '\r')) }
        else send(text)
    }

    MorePage("Terminal", onBack, actions = {
        Box {
            GlassCircleButton(Icons.Filled.MoreHoriz, "More") { menu = true }
            HQMenu(menu, { menu = false }) {
                HQMenuItem("Copy All", Icons.Filled.ContentCopy) { menu = false; clip.setText(AnnotatedString(buffer.allText())) }
                HQMenuItem("Paste", Icons.Filled.ContentPaste, enabled = !(phase !is TermPhase.Live)) { menu = false; paste() }
                HQMenuDivider()
                HQMenuItem("New Shell", Icons.Filled.Refresh) { menu = false; newShell() }
                HQMenuItem("End Shell", Icons.Filled.PowerSettingsNew, enabled = !(phase !is TermPhase.Live), destructive = true) {
                    menu = false
                    dialog = MoreDialog("End This Shell?", "Anything running in it stops.", "End Shell", destructive = true) { endedHere = true; socket?.send(TerminalWire.end) }
                }
            }
        }
    }) {
        when (val p = phase) {
            TermPhase.Checking -> PageState("Checking the Terminal…", spinner = true)
            is TermPhase.Unavailable -> PageState(p.words.title, p.words.body, Icons.Filled.Terminal, retry = { check++ })
            else -> Column(Modifier.fillMaxSize().imePadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    TerminalView(buffer, version) { cols, rows ->
                        if (size != cols to rows) { size = cols to rows; buffer.resize(cols, rows); version++; socket?.send(TerminalWire.resize(cols, rows)) }
                    }
                    if (p is TermPhase.Ended) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) {
                        PageState(p.words.title, p.words.body, Icons.Filled.Terminal, extra = {
                            Spacer(Modifier.size(12.dp))
                            if (p.ending == TerminalWire.Ending.REPLACED || p.ending == TerminalWire.Ending.RETRY || p.ending == TerminalWire.Ending.BLOCKED)
                                GlassTextButton(if (p.ending == TerminalWire.Ending.REPLACED) "Open Here" else "Try Again", bold = true, tint = HQColors.tint) { everLive = false; dial(0) }
                            else GlassTextButton("New Shell", bold = true, tint = HQColors.tint) { newShell() }
                        })
                    }
                    if (p == TermPhase.Dialling) Text(if (everLive) "Reconnecting…" else "Connecting…", style = HQType.footnote, color = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
                }
                KeyBar(enabled = p == TermPhase.Live, ctrl = ctrl, onCtrl = { ctrl = !ctrl }, send = { send(it) }) { typed ->
                    if (ctrl && typed.length == 1) { ctrl = false; send(controlOf(typed[0])) } else send(typed)
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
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
