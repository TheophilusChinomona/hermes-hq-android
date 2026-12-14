package net.sitekings.hermeshq.ui.voice

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import net.sitekings.hermeshq.voice.VoiceChatRecord

/**
 * [voice record] A live voice chat's words (upstream ChatRow's `BackgroundResultRow` with `voice`): one line,
 * "Voice Chat · 4:12", that opens on what was said. Its note for the bot is never shown, and it is never your bubble.
 */
@Composable
fun VoiceRecordRow(m: ChatMessage, found: VoiceChatRecord.Found) {
    val colors = LocalChatColors.current
    var open by rememberSaveable(m.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(colors.codeBackground).animateContentSize(),
    ) {
        Row(Modifier.fillMaxWidth().tap { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.GraphicEq, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(found.title, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
        if (open) Text(found.words, style = HQType.body, color = colors.onBotBubble,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
    }
}
