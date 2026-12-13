package net.sitekings.hermeshq.ui.notices

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.HeaderLink
import net.sitekings.hermeshq.net.NoticeTimer
import net.sitekings.hermeshq.net.ReconnectBanner
import net.sitekings.hermeshq.net.ReconnectNotice
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/**
 * The reconnect notice on screen (upstream App/Offline/ConnectionBanner.swift): one glass capsule under the status bar,
 * in the slot the reply peek uses, saying what [ReconnectBanner] decided. A status, not a control: touches go through it
 * to the bar under it; a swipe up hides it for the rest of this outage. A sentence stays 6 s and leaves by itself; it
 * comes back only when it has something new to say. The reply peek takes the slot while it shows.
 */
@Composable
fun BoxScope.ConnectionNoticeHost(model: AppModel) {
    val phase by model.phase.collectAsState()
    val account = (phase as? AppModel.Phase.SignedIn)?.account ?: return
    val conn = remember(account.key, model.connection) { model.connection } ?: return
    val scope = rememberCoroutineScope()
    var onShow by remember(conn) { mutableStateOf<String?>(null) }
    var expired by remember(conn) { mutableStateOf<String?>(null) }
    var hiddenForOutage by remember(conn) { mutableStateOf(false) }
    var downSince by remember(conn) { mutableStateOf<Long?>(null) }
    val machine = remember(conn) {
        ReconnectBanner(
            schedule = { ms, run -> val job = scope.launch { delay(ms); run() }; NoticeTimer { job.cancel() } },
            offline = { downSince?.let { System.currentTimeMillis() - it >= HeaderLink.OFFLINE_AFTER_MS } == true },
            show = { sentence -> if (!hiddenForOutage && sentence != expired) onShow = sentence },
            clearView = { onShow = null; expired = null; hiddenForOutage = false },
        )
    }
    LaunchedEffect(conn) {
        var downs = 0
        var offlineTurn: Job? = null
        conn.link.collect { link ->
            when (link) {
                GatewayConnection.Link.Ready -> { downs = 0; downSince = null; offlineTurn?.cancel(); machine.open() }
                is GatewayConnection.Link.Down -> {
                    downs++
                    if (downSince == null) {
                        downSince = link.since
                        // Reconnecting for 120 s turns the header to "Offline": the notice reads it again then.
                        offlineTurn = launch { delay(HeaderLink.OFFLINE_AFTER_MS - (System.currentTimeMillis() - link.since) + 50); machine.refresh() }
                    }
                    // The first drop is the open socket going; from the second on, a reconnect has failed.
                    if (downs == 1) machine.socketError(0)
                    else { machine.socketError(1); machine.failure(noticeReason(link.reason)) }
                }
                GatewayConnection.Link.Paused -> machine.failure("paused")
                GatewayConnection.Link.SignedOut -> machine.stop()
                GatewayConnection.Link.Connecting -> machine.foreground()
            }
            machine.refresh()
        }
    }
    NetworkWatch { reachable -> machine.network(reachable) }
    // The sentence leaves by itself after its time; the chat's header keeps saying the link is down.
    LaunchedEffect(onShow) {
        val sentence = onShow ?: return@LaunchedEffect
        delay(ReconnectBanner.STAY_MS)
        if (onShow == sentence) { expired = sentence; onShow = null }
    }
    val peekShowing = model.peek.shown.collectAsState().value != null
    val alpha by animateFloatAsState(if (peekShowing) 0f else 1f, label = "noticeAside")
    AnimatedVisibility(
        visible = onShow != null,
        modifier = Modifier.align(Alignment.TopCenter).graphicsLayer { this.alpha = alpha },
        enter = fadeIn(), exit = fadeOut() + slideOutVertically { -it },
    ) {
        var last by remember { mutableStateOf("") }
        onShow?.let { last = it }
        NoticeCapsule(
            last, if (ReconnectNotice.networkSymbol(last)) Icons.Rounded.WifiOff else Icons.Rounded.Sync,
            onSwipeUp = { if (onShow != null) { hiddenForOutage = true; onShow = null } },
        )
    }
}

/** A short notice in the same slot (a link the app has no screen for, a connect link for the gateway in use). */
@Composable
fun BoxScope.LinkNoticeHost(model: AppModel) {
    val notice by model.linkNotice.collectAsState()
    var serial by remember { mutableLongStateOf(0L) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        serial++
        delay(LINK_NOTICE_MS)
        model.linkNotice.value = null
    }
    AnimatedVisibility(visible = notice != null, modifier = Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
        var last by remember { mutableStateOf("") }
        notice?.let { last = it }
        NoticeCapsule(last, Icons.Rounded.Info, onSwipeUp = { model.linkNotice.value = null })
    }
}

private const val LINK_NOTICE_MS = 3_000L

/** The reason words the notice knows; a socket that just closed reads as out of reach. */
internal fun noticeReason(reason: String): String? = when (reason) {
    "closed", "unavailable" -> "unreachable"
    else -> reason
}

@Composable
internal fun NoticeCapsule(text: String, icon: ImageVector, onSwipeUp: () -> Unit) {
    val threshold = with(LocalDensity.current) { 18.dp.toPx() }
    Box(
        Modifier.statusBarsPadding().padding(top = 2.dp, start = 12.dp, end = 12.dp).widthIn(max = 440.dp).wrapContentWidth()
            .heightIn(min = 44.dp).glass(RoundedCornerShape(26.dp), elevation = 8.dp)
            .then(SwipeUpWatch(threshold, onSwipeUp))
            .semantics { liveRegion = LiveRegionMode.Polite; testTag = "connection-notice" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
            Text(text, style = HQType.subheadline, color = HQColors.label)
        }
    }
}

/**
 * The swipe up: watched without holding any touch back, so the buttons under the capsule (Back in a chat, the bar's
 * actions) work through it.
 */
private data class SwipeUpWatch(val threshold: Float, val onSwipeUp: () -> Unit) : ModifierNodeElement<SwipeUpNode>() {
    override fun create() = SwipeUpNode(threshold, onSwipeUp)
    override fun update(node: SwipeUpNode) { node.threshold = threshold; node.onSwipeUp = onSwipeUp }
}

private class SwipeUpNode(var threshold: Float, var onSwipeUp: () -> Unit) : Modifier.Node(), PointerInputModifierNode {
    private var startY: Float? = null

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Main) return
        val change = pointerEvent.changes.firstOrNull() ?: return
        when {
            change.changedToDownIgnoreConsumed() -> startY = change.position.y
            !change.pressed -> startY = null
            else -> startY?.let { if (it - change.position.y > threshold) { startY = null; onSwipeUp() } }
        }
    }

    override fun onCancelPointerInput() { startY = null }
    override fun sharePointerInputWithSiblings(): Boolean = true
    override fun interceptOutOfBoundsChildEvents(): Boolean = false
}

/** The phone's own network: lost and found again (no permission beyond ACCESS_NETWORK_STATE, which HQ holds). */
@Composable
private fun NetworkWatch(onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var down = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { if (down) { down = false; onChange(true) } } }
            override fun onLost(network: Network) {
                scope.launch { if (cm?.activeNetwork == null && !down) { down = true; onChange(false) } }
            }
        }
        val registered = cm != null && runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        onDispose { if (registered) runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
}

/**
 * [offline] The chat header's words for the link (upstream HeaderLink + ReconnectWordsGate): nothing for a reconnect
 * that finishes inside 2 s, then "Reconnecting…", and "Offline" after 120 s of it.
 */
@Composable
fun rememberLinkWords(model: AppModel): String? {
    val conn = model.connection ?: return null
    val link by conn.link.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val down = link as? GatewayConnection.Link.Down
    LaunchedEffect(down?.since) {
        if (down == null) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            if (now - down.since >= HeaderLink.OFFLINE_AFTER_MS) break
            delay(1_000)
        }
    }
    return HeaderLink.words(link, down?.since, now)
}
