package net.sitekings.hermeshq.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import kotlinx.serialization.json.JsonElement

/** One bubble or notice in a chat (spec 03 §6). Immutable; the chat session replaces messages it changes. */
@Serializable
data class ChatMessage(
    val id: String,
    val role: Role,
    val parts: List<Part>,
    val timestamp: Double? = null,
    val rowId: Long? = null,
    val serverRowSpan: Int = 1,
    val systemNotice: Boolean = false,
    val attachmentRefs: List<String> = emptyList(),
    val pending: Boolean = false,
    val interim: Boolean = false,
    val error: String? = null,
    val deliveryFrom: String? = null,
    /** A send whose delivery the app could not confirm. */
    val unconfirmed: Boolean = false,
    /** Your photos and files from this phone until the stored row replaces them. Never cached (no local paths on disk). */
    @Transient val localAttachments: List<MessageAttachment> = emptyList(),
    /** Tapbacks on this message (`message.react`, a row's `display_metadata.reactions`). */
    val reactions: List<net.sitekings.hermeshq.chat.MessageReaction> = emptyList(),
    /** A reply folded from several stored rows: the row its words are on, which a reaction targets. */
    val reactionRow: Long? = null,
    /** [alerts] The plugin card a `plugin_card` notice carries (its directive can draw an alert card). */
    val pluginCard: PluginCard? = null,
) {
    @Serializable
    enum class Role { USER, ASSISTANT, SYSTEM }

    val text: String get() = parts.filterIsInstance<Part.Text>().joinToString("\n\n") { it.text }
    val hasTools: Boolean get() = parts.any { it is Part.Tool }
    /** The stored row `message.react` names (upstream `reactionTarget`). */
    val reactionTarget: Long? get() = reactionRow ?: rowId
}

@Serializable
sealed class Part {
    @Serializable
    data class Text(val text: String, val timestamp: Double? = null, val open: Boolean = false) : Part()

    @Serializable
    data class Reasoning(val text: String, val open: Boolean = false) : Part()

    @Serializable
    data class Tool(
        val toolCallId: String,
        val toolName: String,
        val argsText: String = "",
        val args: JsonElement? = null,
        val result: JsonElement? = null,
        val isError: Boolean = false,
        val completedAt: Double? = null,
        val startedAt: Double? = null,
        val durationS: Double? = null,
        val inlineDiff: String? = null,
        /** No result was received before settlement, or none is available in stored history. */
        val unavailable: Boolean = false,
        val interrupted: Boolean = false,
        /** [output-risk] "Output risk: high" / "Output redacted (high)" from `tool.output_risk` (iOS the row's note). */
        val outputRisk: String? = null,
    ) : Part() {
        val running: Boolean get() = result == null && completedAt == null && !unavailable && !interrupted && !isError
    }
}

/** Close unfinished tool calls without inventing a result. Preserve explicit failures and results. */
internal fun ChatMessage.settleTools(stopped: Boolean = false): ChatMessage {
    if (parts.none { it is Part.Tool && it.running }) return this
    return copy(parts = parts.map {
        if (it is Part.Tool && it.running) {
            if (stopped) it.copy(interrupted = true) else it.copy(unavailable = true)
        } else it
    })
}
