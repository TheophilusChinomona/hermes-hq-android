package net.sitekings.hermeshq.ui.notices

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.notify.PeekAlert
import net.sitekings.hermeshq.notify.ReplyPeekState
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/**
 * The reply peek (upstream ReplyPeek.swift, the iPhone's size): a glass capsule just under the status bar with the
 * bot's face, its name and the chat's title over two lines of the reply. The whole card opens the chat; a swipe up
 * sends it away; a finger resting on it holds it; it leaves by itself after 4.5 s.
 */
@Composable
fun BoxScope.ReplyPeekHost(model: AppModel) {
    val state = model.peek
    val shown by state.shown.collectAsState()
    var last by remember { mutableStateOf<ReplyPeekState.Shown?>(null) }
    shown?.let { last = it }
    var holding by remember { mutableStateOf(false) }
    val talkBack = rememberTalkBack()
    LaunchedEffect(shown?.serial, holding) {
        val s = shown ?: return@LaunchedEffect
        if (holding) return@LaunchedEffect
        delay(if (talkBack) ReplyPeekState.SHOWN_FOR_MS * 2 else ReplyPeekState.SHOWN_FOR_MS)
        state.dismiss(s.serial)
    }
    AnimatedVisibility(
        visible = shown != null,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = slideInVertically { -it / 3 } + fadeIn() + scaleIn(initialScale = 0.9f),
        exit = slideOutVertically { -it * 2 } + fadeOut(),
    ) {
        val s = last ?: return@AnimatedVisibility
        PeekCard(
            s.alert, s.others, model,
            onOpen = { holding = false; state.dismiss(); model.pendingOpen.value = s.alert.target },
            onDismiss = { holding = false; state.dismiss() },
            onHold = { holding = it },
        )
    }
}

@Composable
internal fun PeekCard(alert: PeekAlert, others: Int, model: AppModel?, onOpen: () -> Unit, onDismiss: () -> Unit, onHold: (Boolean) -> Unit) {
    var lines by remember(alert) { mutableIntStateOf(1) }
    val shape = if (lines <= 1) RoundedCornerShape(50) else RoundedCornerShape(28.dp)
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val swipe = with(LocalDensity.current) { 18.dp.toPx() }
    val spoken = ReplyPeekState.spoken(alert, others)
    Box(
        Modifier.statusBarsPadding().padding(top = 2.dp, start = 12.dp, end = 12.dp).widthIn(max = 440.dp).fillMaxWidth()
            .graphicsLayer { translationY = drag.value }
            .heightIn(min = 64.dp).glass(shape, elevation = 10.dp)
            .pointerInput(alert) {
                detectVerticalDragGestures(
                    onDragStart = { onHold(true) },
                    onDragEnd = {
                        if (drag.value < -swipe) onDismiss() else { onHold(false); scope.launch { drag.animateTo(0f) } }
                    },
                    onDragCancel = { onHold(false); scope.launch { drag.animateTo(0f) } },
                ) { change, amount ->
                    change.consume()
                    // Up sends it away; down only gives a little, as a banner does, and springs back.
                    scope.launch { drag.snapTo(drag.value + if (drag.value + amount > 0) amount * 0.2f else amount) }
                }
            }
            .pointerInput(alert) {
                detectTapGestures(onPress = { onHold(true); tryAwaitRelease(); onHold(false) }, onTap = { onOpen() })
            }
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                liveRegion = LiveRegionMode.Assertive
                testTag = "reply-peek"
                onClick(label = "Opens the chat") { onOpen(); true }
                customActions = listOf(CustomAccessibilityAction("Dismiss") { onDismiss(); true })
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 18.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // [all-gateways] Another gateway's reply wears that gateway's own bot head, never a face found by profile here.
            val scoped = model?.scopedBotFor(alert.target)
            if (scoped != null) HeadView(scoped, 38.dp)
            else {
                val bot = model?.botFor(alert.target.profile)
                HeadView(bot?.let { Head.forBot(it) } ?: Head.default(alert.target.profile), 38.dp, profile = alert.target.profile)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(alert.name, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (alert.chat.isNotEmpty() && alert.chat != alert.name) {
                        Text(alert.chat, style = HQType.subheadline, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                    }
                }
                if (alert.body.isNotEmpty()) {
                    Text(alert.body, style = HQType.subheadline, color = HQColors.label.copy(alpha = 0.8f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, onTextLayout = { lines = it.lineCount })
                }
            }
            if (others > 0) Text("+$others", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
        }
    }
}

/** Whether TalkBack (or another touch-exploration service) is on: notices stay twice as long. */
@Composable
internal fun rememberTalkBack(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember {
        (context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)
            ?.isTouchExplorationEnabled == true
    }
}
