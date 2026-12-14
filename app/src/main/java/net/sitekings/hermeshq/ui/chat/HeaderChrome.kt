package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.LocalHQSkinned
import net.sitekings.hermeshq.ui.kit.glass

/** Static highlights over the HQ glass plate, not backdrop blur or animated shine. */
@Composable
internal fun Modifier.chatChromePlate(): Modifier {
    val dark = LocalHQDark.current
    val base = glass(CircleShape, 3.dp)
    val plate = if (LocalHQSkinned.current) base.background(MaterialTheme.colorScheme.surface) else base
    return plate.background(Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) 0.13f else 0.70f),
        0.34f to Color.Transparent,
        0.80f to Color.Transparent,
        1f to Color.White.copy(alpha = if (dark) 0.07f else 0.46f),
    ))
}

/** Reserve the same width on both sides, even when only the back button has a count. */
@Composable
internal fun ChatHeaderSlots(back: @Composable () -> Unit, identity: @Composable () -> Unit, more: @Composable () -> Unit) {
    Layout(
        modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
        content = {
            Box(Modifier.semantics { isTraversalGroup = true; traversalIndex = 0f }) { back() }
            Box(Modifier.semantics { isTraversalGroup = true; traversalIndex = 1f }) { identity() }
            Box(Modifier.semantics { isTraversalGroup = true; traversalIndex = 2f }) { more() }
        },
    ) { children, constraints ->
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else 480.dp.roundToPx()
        val gap = 6.dp.roundToPx()
        val sideLimit = ((width - 48.dp.roundToPx() - 2 * gap) / 2).coerceIn(0, 88.dp.roundToPx())
        val side = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = sideLimit)
        val start = children[0].measure(side)
        val end = children[2].measure(side)
        val identityWidth = (width - 2 * (maxOf(start.width, end.width) + gap)).coerceAtLeast(0)
        val center = children[1].measure(side.copy(maxWidth = minOf(identityWidth, width * 2 / 3, 300.dp.roundToPx())))
        val height = maxOf(start.height, center.height, end.height)
        layout(width, height) {
            start.placeRelative(0, (height - start.height) / 2)
            center.placeRelative((width - center.width) / 2, (height - center.height) / 2)
            end.placeRelative(width - end.width, (height - end.height) / 2)
        }
    }
}
