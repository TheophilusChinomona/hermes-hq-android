package net.sitekings.hermeshq.ui.notices

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.notify.NoticeGate
import net.sitekings.hermeshq.notify.PresenceState
import net.sitekings.hermeshq.notify.ScreenTools
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/**
 * [presence] "<bot> is using its browser / screen" with Watch (upstream App/Presence/PresenceNotice.swift and
 * PresenceCenter): raised by a screen tool's `tool.start` in a chat this app has open, while HQ is on screen and the
 * bot's "Alert When It Uses Its Computer" is on. The whole capsule is Watch; a swipe up sends it away; it leaves after 8 s.
 * It shares the banner spot with the reply peek: the newer one wins.
 */
@Composable
fun BoxScope.PresenceNoticeHost(model: AppModel) {
    val phase by model.phase.collectAsState()
    val account = (phase as? AppModel.Phase.SignedIn)?.account ?: return
    val conn = remember(account.key, model.connection) { model.connection } ?: return
    val state = remember(conn) { PresenceState() }
    val gate = remember(conn) { NoticeGate() }
    LaunchedEffect(conn) {
        conn.events.collect { e ->
            if (e.type != "tool.start") return@collect
            val name = (e.payload["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            if (!ScreenTools.isScreenTool(name) || !model.foreground) return@collect
            // The bot whose chat it is (never the event's own profile): a chat this app has open.
            val profile = model.chatForRuntime(e.sessionId)?.profile
            val bot = profile?.let { model.botFor(it) }
            val watching = state.watching.value
            val outcome = gate.decide(NoticeGate.Input(
                replayed = e.replayed, toolName = name, profile = profile, noticeOn = bot?.meta?.screenNotice ?: false,
                visibleChatProfile = model.openChatKey?.substringBefore('/'),
                screenViewerOpen = watching?.screen == true,
                watchingThisBrowser = watching != null && !watching.screen && watching.profile == profile,
            ), System.currentTimeMillis())
            if (bot == null || outcome is NoticeGate.Outcome.None) return@collect
            model.peek.dismiss() // one banner at the banner spot: the newer one wins
            state.show(bot.profile, bot.name, screen = outcome == NoticeGate.Outcome.Screen)
        }
    }
    val notice by state.notice.collectAsState()
    val peek by model.peek.shown.collectAsState()
    LaunchedEffect(peek?.serial) { if (peek != null) state.dismiss() }
    LaunchedEffect(notice?.serial) {
        val n = notice ?: return@LaunchedEffect
        delay(ScreenTools.NOTICE_MS)
        state.dismiss(n.serial)
    }
    var last by remember { mutableStateOf<PresenceState.Alert?>(null) }
    notice?.let { last = it }
    AnimatedVisibility(
        visible = notice != null, modifier = Modifier.align(Alignment.TopCenter),
        enter = slideInVertically { -it / 3 } + fadeIn(), exit = slideOutVertically { -it * 2 } + fadeOut(),
    ) {
        val a = last ?: return@AnimatedVisibility
        PresenceCard(a, model, onWatch = { state.dismiss(); state.watching.value = a }, onDismiss = { state.dismiss() })
    }
    // Watch: the bot's screen or browser over the app; Back closes it.
    val askScope = androidx.compose.runtime.rememberCoroutineScope() // [main-bot] outlives the viewer: the request goes once it has closed
    state.watching.collectAsState().value?.let { a ->
        Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.background)) {
            if (a.screen) net.sitekings.hermeshq.screen.BotScreenPage(model.connection, a.profile, a.name, model) { state.watching.value = null }
            else net.sitekings.hermeshq.browser.BrowserViewerPage(model.connection, a.profile, a.name, net.sitekings.hermeshq.settings.MainBotRequest.browserAsk(model, askScope)) { state.watching.value = null }
        }
    }
}

@Composable
internal fun PresenceCard(alert: PresenceState.Alert, model: AppModel?, onWatch: () -> Unit, onDismiss: () -> Unit) {
    val swipe = with(LocalDensity.current) { 18.dp.toPx() }
    Box(
        Modifier.statusBarsPadding().padding(top = 2.dp, start = 12.dp, end = 12.dp).widthIn(max = 440.dp).fillMaxWidth()
            .heightIn(min = 64.dp).glass(RoundedCornerShape(50), elevation = 10.dp)
            .pointerInput(alert) {
                var moved = 0f
                detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved < -swipe) onDismiss() }) { change, amount ->
                    change.consume(); moved += amount
                }
            }
            .pointerInput(alert) { detectTapGestures(onTap = { onWatch() }) }
            .clearAndSetSemantics {
                contentDescription = alert.message
                role = Role.Button
                liveRegion = LiveRegionMode.Polite
                testTag = "presence-notice"
                onClick(label = alert.hint) { onWatch(); true }
                customActions = listOf(CustomAccessibilityAction("Dismiss") { onDismiss(); true })
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 20.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val bot = model?.botFor(alert.profile)
            HeadView(bot?.let { Head.forBot(it) } ?: Head.default(alert.profile), 38.dp, profile = alert.profile)
            Text(alert.message, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 2,
                modifier = Modifier.weight(1f))
            Text(PresenceState.WATCH, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText)
        }
    }
}
