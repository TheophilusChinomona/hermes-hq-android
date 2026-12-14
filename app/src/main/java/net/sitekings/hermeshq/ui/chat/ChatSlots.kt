package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.ChatMessage

/** One extra row a feature outside the chat adds to a chat menu (the voice feature's Read Aloud, Read Replies Aloud). */
data class ChatMenuExtra(val title: String, val icon: ImageVector?, val disabled: Boolean = false, val onClick: () -> Unit)

/**
 * Where the voice feature plugs into the chat (owned elsewhere): the composer's mic and Talk buttons, between the field
 * and Send; the ⋯ menu's Read Replies Aloud; the hold menu's Read Aloud on a reply. Provide with [LocalChatSlots].
 */
@Stable
class ChatSlots(
    /** Drawn in the composer's row after the field, before Send/Stop. `hasText`: the field holds words. */
    val composerButtons: @Composable RowScope.(chat: ChatSession, hasText: Boolean) -> Unit = { _, _ -> },
    /** True when [composerButtons] draws a Talk button that stands in for an idle, empty Send (iOS hides Send then). */
    val talkReplacesIdleSend: (ChatSession) -> Boolean = { false },
    /** Rows after Prompts in the chat's ⋯ ("Read Replies Aloud"). */
    val moreMenuItems: @Composable (chat: ChatSession) -> List<ChatMenuExtra> = { emptyList() },
    /** Tiles after Copy on a reply's hold menu ("Read Aloud" / "Stop Reading"). */
    val holdMenuItems: @Composable (chat: ChatSession, message: ChatMessage) -> List<ChatMenuExtra> = { _, _ -> emptyList() },
)

val LocalChatSlots = staticCompositionLocalOf { ChatSlots() }

/** The chat's sheets and modes, shared by the top bar (title menu, ⋯) and the chat screen. */
@Stable
class ChatSheets {
    var models by mutableStateOf(false)
    var modelsQuery by mutableStateOf<String?>(null)
    var thinking by mutableStateOf(false)
    var commands by mutableStateOf(false)
    var add by mutableStateOf(false)
    var info by mutableStateOf(false)
    /** [coding-pr-review] The PR card, opened from Info's pull request rows on the focus it names. */
    var pullRequest by mutableStateOf<net.sitekings.hermeshq.sessions.PullRequestCard.Focus?>(null)
    var finding by mutableStateOf(false)
    var link by mutableStateOf(false)
    var prompts by mutableStateOf(false)
    var botChats by mutableStateOf(false)
    var botInfo by mutableStateOf(false)
    /** ⋯ › More › Files or Changes. */
    var workspace by mutableStateOf<WorkspaceKind?>(null)
    /** Words a pick puts in the composer ("/cmd ", a prompt); the composer takes them. */
    var insert by mutableStateOf<String?>(null)
    /** Edit (a hold menu's): your message back in the composer, its next send the edit. */
    var editing by mutableStateOf<ChatMessage?>(null)
    /** Show Steps (a reply's hold menu): its steps in the activity sheet. */
    var steps by mutableStateOf<List<net.sitekings.hermeshq.model.Part.Tool>?>(null)
    /** Reply in Thread (a hold menu's): the next send starts a thread under this message. */
    var threadFrom by mutableStateOf<ChatMessage?>(null)
    /** Swipe Left › Threads: this chat's threads. */
    var threads by mutableStateOf(false)
    /** The activity shelf opened (its pill above the composer). */
    var shelf by mutableStateOf(false)
    /** ⋯ › Usage & Limits and ⋯ › Model Prices. */
    var usage by mutableStateOf(false)
    var prices by mutableStateOf(false)
}

enum class WorkspaceKind { FILES, CHANGES }

/** The open chat's sheets, for the menus drawn in the top bar and the transcript. */
val LocalChatSheets = staticCompositionLocalOf<ChatSheets?> { null }

/** Settings › Chat Text Size's scale on the chat's text. */
val LocalChatTextScale = staticCompositionLocalOf { 1f }
