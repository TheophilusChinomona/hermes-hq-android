package net.sitekings.hermeshq.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.SideTaskKind
import net.sitekings.hermeshq.chat.SideTaskRow
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.MarkdownText
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * A /btw or /bg result (upstream `SideTaskRow`): one line ("By the way: …", "Background task finished: …") that opens
 * on the answer. A /btw answer opens by itself as it lands; a background report stays folded.
 */
@Composable
fun SideResultRow(m: ChatMessage, side: SideTaskRow.Parsed) {
    val colors = LocalChatColors.current
    var open by rememberSaveable(m.id) { mutableStateOf(SideTaskRow.opensByItself(m)) }
    val failed = side.title.startsWith("Couldn’t") || side.title.startsWith("Background task failed")
    val expansion = if (activityMotionEnabled()) Modifier.animateContentSize(tween(220)) else Modifier
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .then(expansion).activityPlate(RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Hide result" else "Show result") { open = !open }
                .defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when {
                failed -> Icons.Rounded.ErrorOutline
                side.kind == SideTaskKind.BTW -> Icons.Outlined.Lightbulb
                else -> Icons.Rounded.Layers
            }
            Icon(icon, null, tint = if (failed) colors.danger else HQColors.label2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                side.title, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label,
                maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Icon(if (open) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            MarkdownText(side.result, HQColors.label, streaming = false)
        }
    }
}
