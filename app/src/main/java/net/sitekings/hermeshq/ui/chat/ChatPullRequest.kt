package net.sitekings.hermeshq.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.PullRequests
import net.sitekings.hermeshq.sessions.SessionsCenter
import net.sitekings.hermeshq.sessions.PullRequestCard
import net.sitekings.hermeshq.ui.sessions.PrCardChat
import net.sitekings.hermeshq.ui.sessions.PullRequestCardSheet

/**
 * [coding-pr-review] A coding chat's pull request, as the chat on show gives it to its sheets: Info lists it and opens
 * the PR card, whose confirmed asks go through this chat's own send.
 */
class ChatPullRequest(
    val status: PrStatus,
    val chat: PrCardChat,
    val fetch: suspend (manual: Boolean) -> PrStatus,
    val markClosed: (suspend (Boolean) -> PrStatus?)?,
    val repository: (() -> Unit)?,
    val send: (String) -> Unit,
)

/** The chat on show's pull request; null outside a coding chat. */
val LocalChatPullRequest = staticCompositionLocalOf<ChatPullRequest?> { null }

/** The chat on show's pull request for its sheets; null outside a coding chat. Confirmed asks go through [chat]'s send. */
@Composable
fun rememberChatPullRequest(
    center: SessionsCenter, chat: ChatSession, coding: Boolean, statuses: Map<String, PrStatus>, title: String, botName: String, working: Boolean,
): ChatPullRequest? {
    if (!coding) return null
    val repos by center.repos.collectAsState()
    val status = statuses[PullRequests.key(chat.profile, chat.storedId)] ?: PrStatus(PrStatus.State.UNKNOWN)
    return ChatPullRequest(
        status, PrCardChat(chat.profile, chat.storedId, title, botName, working),
        fetch = { manual -> center.pullRequestDetail(chat.profile, chat.storedId, manual) },
        markClosed = if (repos.list != null) ({ closed -> center.setPrClosed(chat.profile, chat.storedId, closed) }) else null,
        repository = null,
        send = { words -> chat.send(words) },
    )
}

/** The PR card over the chat (opened from Info's pull request rows). */
@Composable
fun ChatPullRequestCard(pr: ChatPullRequest?, focus: PullRequestCard.Focus, onDismiss: () -> Unit) {
    if (pr == null) return
    key(focus) {
        PullRequestCardSheet(
            pr.status, pr.chat, onDismiss = onDismiss, send = pr.send, fetch = pr.fetch, onMarkClosed = pr.markClosed,
            onRepository = pr.repository, focus = focus,
        )
    }
}
