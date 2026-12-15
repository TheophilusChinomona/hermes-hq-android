package net.sitekings.hermeshq.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.LocalPageBackdrop

/** Keep keyed lazy items independent, but round only the outer edges of a directory group. */
@Composable
internal fun WorkspaceCardPart(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val top = if (first) 26.dp else 0.dp
    val bottom = if (last) 26.dp else 0.dp
    val fill = listPanelColor()
    Box(Modifier.fillMaxWidth().padding(top = if (first) 10.dp else 0.dp)
        .clip(RoundedCornerShape(top, top, bottom, bottom))
        .background(if (LocalPageBackdrop.current) fill.copy(alpha = 0.84f) else fill)
        .padding(top = if (first) 5.dp else 0.dp, bottom = if (last) 6.dp else 0.dp)) { content() }
}
