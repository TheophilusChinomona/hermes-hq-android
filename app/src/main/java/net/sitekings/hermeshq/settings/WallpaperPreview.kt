package net.sitekings.hermeshq.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.chat.ChatBackdropView
import net.sitekings.hermeshq.ui.chat.ChatLook
import net.sitekings.hermeshq.ui.chat.LocalChatLook
import net.sitekings.hermeshq.ui.chat.ParityBubble
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.wallpaperPanel

@Composable
internal fun WallpaperRow(label: String, backdrop: Backdrop?, summary: String, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp, 40.dp).clip(RoundedCornerShape(6.dp)).background(HQColors.fill3)) {
            backdrop?.let { ChatBackdropView(it.copy(dim = 0, blur = false), LocalHQDark.current, LocalContext.current, Modifier.matchParentSize()) }
        }
        Spacer(Modifier.width(12.dp))
        Text(label, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(1f))
        Text(summary, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.widthIn(max = 104.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3)
    }
}

@Composable
internal fun WallpaperPreview(backdrop: Backdrop?, app: Boolean, radius: Int? = null) {
    val context = LocalContext.current
    val prefs = ChatLookPrefs.get(context)
    val cards by prefs.cards.collectAsState()
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.background).border(1.dp, HQColors.separator, shape),
        contentAlignment = Alignment.Center) {
        if (backdrop?.source != null) {
            ChatBackdropView(backdrop, LocalHQDark.current, context, Modifier.matchParentSize())
            if (app) Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.62f)))
        }
        if (app) {
            Column(Modifier.fillMaxWidth().padding(10.dp).wallpaperPanel(if (backdrop?.source == null) WallpaperCards.SOLID else cards).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((name, note, time) in listOf(Triple("Otto", "Drafted release notes.", "9:41"), Triple("Ivy", "Weekly metrics are in Files.", "9:12"), Triple("Wren", "Here’s the revised copy.", "8:05"))) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HeadView(Head.default(name.lowercase()), 32.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(name, style = HQType.headline, color = HQColors.label)
                            Text(note, style = HQType.footnote, color = HQColors.label2)
                        }
                        Text(time, style = HQType.caption1, color = HQColors.label2)
                    }
                }
            }
        } else {
            val corners by prefs.bubbleCorners.collectAsState()
            val style by prefs.bubbleStyle.collectAsState()
            val plain by prefs.plainReplies.collectAsState()
            val colour by prefs.messageColour.collectAsState()
            val base = LocalChatColors.current
            val face = Head.default("ivy")
            val paint = if (colour == MessageColour.BotFace) Head.FILL[face.color] else colour.argb(LocalHQDark.current)
            val colors = paint?.let { base.copy(userBubble = Color(it), onUserBubble = Color.White) } ?: base
            CompositionLocalProvider(LocalChatColors provides colors, LocalChatLook provides ChatLook((radius ?: corners).dp, style, plain, backdrop?.source != null)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Today", style = HQType.footnote, color = HQColors.label, modifier = Modifier.align(Alignment.CenterHorizontally)
                        .background(SettingsColors.card, RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
                    ParityBubble(false, true) {
                        Text("Your report is ready. It’s in Files.", style = HQType.subheadline, color = if (plain) HQColors.label else colors.onBotBubble)
                    }
                    Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        if (colour == MessageColour.BotFace) HeadView(face, 26.dp)
                        ParityBubble(true, true) { Text("Thanks!", style = HQType.subheadline, color = colors.onUserBubble) }
                    }
                }
            }
        }
    }
}
