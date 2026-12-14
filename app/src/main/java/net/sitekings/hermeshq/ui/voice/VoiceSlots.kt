package net.sitekings.hermeshq.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.chat.ChatMenuExtra
import net.sitekings.hermeshq.ui.chat.ChatSlots
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.ReadAloud
import net.sitekings.hermeshq.voice.TalkDockState
import net.sitekings.hermeshq.voice.VoiceGateway
import net.sitekings.hermeshq.voice.VoicePrefs

/**
 * The voice feature in the chat's slots (ui/chat/ChatSlots.kt), provided once in AppHost: the composer's mic and Talk
 * (3x-talk §5.1, 1x-voice §3), the hold menu's Read Aloud on a reply (§7.1) and the ⋯ menu's Read Replies Aloud.
 */
@Composable
fun rememberVoiceChatSlots(): ChatSlots {
    val context = LocalContext.current
    val prefs = remember { VoicePrefs.get(context) }
    return remember {
        ChatSlots(
            composerButtons = { chat, hasText -> VoiceComposerButtons(chat, hasText) },
            talkReplacesIdleSend = { chat -> !chat.state.value.busy && trayEmpty(chat) },
            moreMenuItems = { chat -> listOf(readRepliesItem(chat, prefs)) },
            holdMenuItems = { chat, m -> readAloudItems(chat, m) },
        )
    }
}

private fun trayEmpty(chat: ChatSession): Boolean = chat.attachments?.tray(chat.attachmentScope)?.value?.isEmpty() ?: true

/** Between the field and Send: the memo mic while the field is empty, then Talk in Send's place when idle. */
@Composable
private fun RowScope.VoiceComposerButtons(chat: ChatSession, hasText: Boolean) {
    val voice = LocalChatVoice.current ?: return
    if (voice.chat !== chat) return
    val state by chat.state.collectAsState()
    val tray by (chat.attachments?.tray(chat.attachmentScope) ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<String>()) }).collectAsState()
    if (hasText || tray.isNotEmpty()) return
    MemoMicButton(voice)
    if (!state.busy) {
        Spacer(Modifier.width(6.dp))
        TalkCircleButton(voice)
    }
}

@Composable
private fun readRepliesItem(chat: ChatSession, prefs: VoicePrefs): ChatMenuExtra {
    val chosen by prefs.readRepliesChosen.collectAsState()
    val known = VoiceGateway.knownConfig(chat.voiceConnection.http, chat.profile)
    val on = TalkDockState.readsRepliesAloud(chosen, known?.autoTTS ?: prefs.gatewayAutoTTS)
    return ChatMenuExtra("Read Replies Aloud", if (on) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.VolumeUp) { prefs.setReadReplies(!on) }
}

@Composable
private fun readAloudItems(chat: ChatSession, m: ChatMessage): List<ChatMenuExtra> {
    val voice = LocalChatVoice.current ?: return emptyList()
    if (m.role != ChatMessage.Role.ASSISTANT || m.text.isBlank()) return emptyList()
    val read by ReadAloud.ui.collectAsState()
    val idle = read.messageId != m.id || read.phase == ReadAloud.Phase.IDLE
    val streaming = m.pending || m.parts.any { it is Part.Text && it.open }
    return listOf(
        if (streaming) ChatMenuExtra("Still Replying", Icons.AutoMirrored.Rounded.VolumeUp, disabled = true) {}
        else ChatMenuExtra(if (idle) "Read Aloud" else "Stop Reading", if (idle) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.Stop) {
            ReadAloud.toggle(voice.context, chat, chat.voiceConnection, m)
        },
    )
}

/**
 * The composer's place (the one [voice] hook around ChatScreen's composer): the Talk bar or its notice while this chat
 * has a conversation; a locked or reviewed memo, or a dictation, in the composer's pill; otherwise the composer, with
 * the held memo's "● 0:03  ‹ Slide to cancel" over it.
 */
@Composable
fun VoiceComposerFrame(voice: ChatVoice, composer: @Composable () -> Unit) {
    if (TalkDockInPlace(voice)) return
    val ui by MemoController.ui.collectAsState()
    val dictation by net.sitekings.hermeshq.voice.Dictation.ui.collectAsState()
    val takes = (dictation.phase != net.sitekings.hermeshq.voice.Dictation.Phase.IDLE && dictation.scope == voice.scope) ||
        (ui.scope == voice.scope && when (ui.gesture.phase) {
            MemoPhase.LOCKED, MemoPhase.REVIEW -> true
            MemoPhase.ENDING -> ui.gesture.ending == net.sitekings.hermeshq.voice.MemoEndAction.REVIEW || ui.review != null
            else -> false
        })
    if (takes) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
            Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), 8.dp).padding(6.dp)) { VoiceTakesComposer(voice) }
        }
        return
    }
    Column {
        // [live words] A held memo's words grow above the bar, so nothing moves under the finger on the mic.
        if (ui.scope == voice.scope && ui.gesture.phase == MemoPhase.HOLDING) ui.words?.let { words ->
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().padding(start = 12.dp, end = 76.dp, top = 4.dp)) {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), 8.dp).padding(bottom = 6.dp)) { LiveWordsView(words) }
            }
        }
        Box {
            composer()
            if (ui.scope == voice.scope && ui.gesture.phase == MemoPhase.HOLDING) {
                HoldingCover(
                    ui,
                    Modifier.matchParentSize().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
                        .clip(RoundedCornerShape(26.dp)).background(net.sitekings.hermeshq.ui.kit.HQColors.glass).padding(start = 18.dp),
                )
            }
        }
    }
}
