package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.sitekings.hermeshq.settings.BubbleStyle
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.BubbleShape
import net.sitekings.hermeshq.ui.kit.HQColors

/** Paint and measure the bubble only: the row still owns its content, alignment, gestures and run boundaries. */
@Composable
internal fun ParityBubble(mine: Boolean, tail: Boolean, content: @Composable (BubbleInks) -> Unit) {
    val look = LocalChatLook.current
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val preferred = BubbleInks(scheme.primary, colors.secondaryText)
    if (!mine && look.plainReplies) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) { content(preferred) }
        return
    }

    val corners = look.corners
    val tailOnRight = mine != (LocalLayoutDirection.current == LayoutDirection.Rtl)
    val shape = remember(mine, tail, corners, tailOnRight) {
        if (tail) BubbleShape(tailOnRight, radius = corners)
        else RoundedCornerShape(
            topStart = corners, topEnd = corners,
            bottomStart = if (mine) corners else corners * 0.65f,
            bottomEnd = if (mine) corners * 0.65f else corners,
        )
    }
    val style = look.appliedStyle
    val ink = if (mine) colors.onUserBubble else colors.onBotBubble
    val base = when {
        mine -> colors.userBubble
        style == BubbleStyle.CARD -> scheme.surfaceContainerLowest
        else -> colors.botBubble
    }
    val backdrop = if (look.hasBackground) null else scheme.background
    val opacity = when (style) {
        BubbleStyle.SOLID -> 1f
        BubbleStyle.GLASS -> if (mine) 0.82f else 0.70f
        BubbleStyle.TINTED -> if (mine) 0.78f else 0.62f
        BubbleStyle.CARD -> if (!mine) 0.94f else if (look.hasBackground) 0.78f else 1f
    }
    val fill = remember(base, opacity, ink, backdrop) { readableBubbleFill(base, opacity, ink, backdrop) }
    val inks = remember(preferred, fill, ink, backdrop) { readableBubbleInks(preferred, fill, ink, backdrop) }
    val edge = HQColors.glassEdge
    // Static painted highlights, not a backdrop blur. Keep the centre of the plate clear for text.
    val rim = remember(edge, style) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (style == BubbleStyle.GLASS) 0.23f else 0.15f),
            0.45f to edge,
            1f to edge.copy(alpha = edge.alpha * 1.35f),
        )
    }
    val lift = when {
        style == BubbleStyle.GLASS -> 2.dp
        style == BubbleStyle.CARD && !mine -> 1.dp
        else -> 0.dp
    }
    Box(
        Modifier.padding(vertical = 1.dp)
            .transcriptBubbleWidth(mine)
            .then(if (lift > 0.dp) Modifier.shadow(lift, shape, clip = false) else Modifier)
            .clip(shape).background(fill).border(0.5.dp, rim, shape)
            .padding(start = if (!mine && tail) 20.dp else 14.dp, end = if (mine && tail) 20.dp else 14.dp, top = 8.dp, bottom = 8.dp),
    ) { content(inks) }
}

// Fit the actual transcript pane, not the device screen. Let short messages wrap to their own width.
private fun Modifier.transcriptBubbleWidth(mine: Boolean): Modifier = layout { measurable, constraints ->
    val cap = (if (mine) 420.dp else 560.dp).roundToPx()
    val max = if (constraints.hasBoundedWidth) {
        val fraction = if (mine) 0.82f else 0.94f
        // Under 220 dp use the available line length instead of taking away space from enlarged text.
        minOf(cap, constraints.maxWidth, maxOf(220.dp.roundToPx(), (constraints.maxWidth * fraction).roundToInt()))
    } else cap
    val child = measurable.measure(constraints.copy(maxWidth = max.coerceAtLeast(constraints.minWidth)))
    layout(child.width, child.height) { child.placeRelative(0, 0) }
}

/** Keep the existing message ink and preferred tint. Increase opacity first; shift the tint only if necessary. */
internal fun readableBubbleFill(base: Color, opacity: Float, ink: Color, backdrop: Color?): Color {
    val darkPlate = bubbleContrast(ink, Color.Black) >= bubbleContrast(ink, Color.White)
    val target = if (darkPlate) Color.Black else Color.White
    // Wallpaper pixels can be any colour. The opposite extreme is worst for the chosen contrast direction.
    val behind = backdrop ?: if (darkPlate) Color.White else Color.Black
    val preferred = base.copy(alpha = opacity)
    if (backdrop != null) {
        val surface = preferred.compositeOver(backdrop)
        if (bubbleContrast(ink.compositeOver(surface), surface) >= 4.5f) return preferred
    }
    fun readable(fill: Color): Boolean {
        val surface = fill.compositeOver(behind)
        val onSurface = ink.compositeOver(surface)
        return (if (darkPlate) surface.luminance() <= onSurface.luminance() else surface.luminance() >= onSurface.luminance()) &&
            bubbleContrast(onSurface, surface) >= 4.5f
    }

    if (readable(preferred)) return preferred
    val solid = base.copy(alpha = 1f)
    if (readable(solid)) return firstReadable(opacity, ::readable) { solid.copy(alpha = it) }
    return firstReadable(0f, ::readable) { target.copy(alpha = it).compositeOver(solid) }
}

private fun bubbleContrast(a: Color, b: Color): Float {
    val l = a.luminance()
    val r = b.luminance()
    return (maxOf(l, r) + 0.05f) / (minOf(l, r) + 0.05f)
}

internal data class BubbleInks(val link: Color, val secondary: Color)

/** Preserve the link tint where possible. Check the fill composited over both wallpaper extremes
 * when the actual backdrop pixels are unknown. */
internal fun readableBubbleInks(preferred: BubbleInks, fill: Color, body: Color, backdrop: Color?): BubbleInks {
    val surfaces = if (backdrop != null) listOf(fill.compositeOver(backdrop))
        else listOf(fill.compositeOver(Color.Black), fill.compositeOver(Color.White))
    val lighter = if (backdrop == null) bubbleContrast(body, Color.Black) >= bubbleContrast(body, Color.White)
        else bubbleContrast(Color.White, surfaces.single()) >= bubbleContrast(Color.Black, surfaces.single())
    val target = if (lighter) Color.White else Color.Black
    fun ink(preferred: Color): Color {
        fun readable(candidate: Color) = surfaces.all { surface ->
            val drawn = candidate.compositeOver(surface)
            (if (lighter) drawn.luminance() >= surface.luminance() else drawn.luminance() <= surface.luminance()) &&
                bubbleContrast(drawn, surface) >= 4.5f
        }
        if (readable(preferred)) return preferred
        return firstReadable(0f, ::readable) { target.copy(alpha = it).compositeOver(preferred) }
    }
    return BubbleInks(ink(preferred.link), ink(preferred.secondary))
}

private inline fun firstReadable(start: Float, readable: (Color) -> Boolean, candidate: (Float) -> Color): Color {
    var low = start
    var high = 1f
    var result = candidate(high)
    repeat(10) {
        val mid = (low + high) / 2f
        val fill = candidate(mid)
        if (readable(fill)) {
            high = mid
            result = fill
        } else low = mid
    }
    return result
}
