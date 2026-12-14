package net.sitekings.hermeshq.ui.chat

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.heads.animatorScale
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** Supplied by the owning chat, including around its detail sheets. Previews and other hosts need no gateway. */
internal val LocalActivityLink = staticCompositionLocalOf<StateFlow<GatewayConnection.Link>?> { null }
internal val LocalActivityChat = staticCompositionLocalOf<ChatSession?> { null }

@Composable
internal fun activityLinkNotice(chat: ChatSession? = LocalActivityChat.current): String? {
    val source = chat?.gateway?.link ?: LocalActivityLink.current ?: return null
    val link by source.collectAsState()
    val attached = chat?.attachment?.collectAsState()?.value
    return activityConnectionNotice(link, chat == null || chat.isAttached(attached))
}

internal fun activityConnectionNotice(link: GatewayConnection.Link, attached: Boolean): String? {
    return when (link) {
        GatewayConnection.Link.Ready -> if (attached) null else "Reconnecting…"
        GatewayConnection.Link.SignedOut -> "Signed out"
        GatewayConnection.Link.Paused -> "Connection paused"
        GatewayConnection.Link.Connecting, is GatewayConnection.Link.Down -> "Reconnecting…"
    }
}

@Composable
internal fun Modifier.activityPlate(shape: Shape): Modifier {
    val highlight = Color.White.copy(alpha = if (LocalHQDark.current) 0.07f else 0.27f)
    val rim = Color.Black.copy(alpha = if (LocalHQDark.current) 0.05f else 0.035f)
    return clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .background(Brush.verticalGradient(0f to highlight, 0.45f to Color.Transparent, 1f to rim))
        .border(0.5.dp, HQColors.glassEdge, shape)
}

@Composable
internal fun activityMotionEnabled(): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) return false
    val context = LocalContext.current
    val scale = remember(context) { mutableStateOf(animatorScale(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { scale.value = animatorScale(context) }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        scale.value = animatorScale(context)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return scale.value > 0f
}

/** Decorative only. No transition is created while offline, reduced motion is enabled, or the UI is stopped. */
@Composable
internal fun ActivityDots(ink: Color = HQColors.label2, animate: Boolean = true) {
    val phase = if (animate) activityDotPhase() else null
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { dot ->
            Box(Modifier.size(4.dp).graphicsLayer {
                alpha = phase?.value?.let { activityDotAlpha(it, dot) } ?: 1f
            }.background(ink, CircleShape))
        }
    }
}

@Composable
internal fun activityDotPhase(): State<Float>? {
    if (activityLinkNotice() != null || !activityMotionEnabled()) return null
    return rememberInfiniteTransition(label = "Active steps").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "Dot phase",
    )
}

internal fun activityDotAlpha(phase: Float, dot: Int): Float {
    val offset = (phase + 1f - dot / 3f) % 1f
    return 0.4f + 0.6f * (1f - abs(2f * offset - 1f))
}

@Composable
internal fun ActivityDuration(text: String, modifier: Modifier = Modifier) {
    Text(text, style = HQType.footnote.copy(fontFeatureSettings = "tnum"), color = HQColors.label,
        modifier = modifier, maxLines = 1, softWrap = false)
}

/** Anchor to the model's start once, then use a monotonic clock so recomposition and wall-clock changes don't reset it. */
@Composable
internal fun LiveStepDuration(tool: Part.Tool, connected: Boolean, modifier: Modifier = Modifier) {
    val clock = remember(tool.toolCallId, tool.startedAt) {
        ActivityPresentation.clock(tool.startedAt, System.currentTimeMillis(), SystemClock.elapsedRealtime())
    } ?: return
    if (!connected) return // Still remember the original anchor for reconnect, but don't present stale work as live.
    key(clock) {
        val elapsed by produceState(clock.elapsedMillis(SystemClock.elapsedRealtime()) / 1000) {
            while (true) {
                val millis = clock.elapsedMillis(SystemClock.elapsedRealtime())
                value = millis / 1000
                delay(1000 - millis % 1000)
            }
        }
        ActivityDuration(ActivityPresentation.formatTime(elapsed), modifier)
    }
}
