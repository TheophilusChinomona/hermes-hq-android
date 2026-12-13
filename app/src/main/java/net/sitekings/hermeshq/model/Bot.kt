package net.sitekings.hermeshq.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/** The Bot Chat every bot keeps forever (spec 02 §1). Its identity is the title, never a saved id. */
const val BOT_CHAT_TITLE = "Bot Chat"

/** A session summary as the roster reports it (`canonical_session`, `last_session`). */
data class SessionPreview(
    val id: String,
    val resolvedId: String?,
    val title: String?,
    val preview: String?,
    val startedAt: Double?,
    val lastActive: Double?,
    val messageCount: Long?,
) {
    /** The id to open or look state up with. */
    val openId: String get() = resolvedId?.takeIf { it.isNotBlank() } ?: id

    /** "Holds messages": a numeric count above zero, otherwise a non-blank preview. */
    val holdsMessages: Boolean get() = messageCount?.let { it > 0 } ?: !preview.isNullOrBlank()

    companion object {
        fun from(o: JsonObject?): SessionPreview? {
            o ?: return null
            val id = o.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return SessionPreview(
                id = id,
                resolvedId = o.text("resolved_id")?.trim(),
                title = o.text("title"),
                preview = o.text("preview"),
                startedAt = o.double("started_at"),
                lastActive = o.double("last_active") ?: o.double("started_at"),
                messageCount = o.long("message_count"),
            )
        }
    }
}

/** One bot = one Hermes profile (spec 02 §1–4). */
data class Bot(
    val profile: String,
    val isDefault: Boolean,
    val displayName: String?,
    val description: String?,
    val model: String?,
    val provider: String?,
    val hasAvatar: Boolean,
    val canonical: SessionPreview?,
    val meta: BotMeta,
    val headRecord: JsonObject?,
) {
    val name: String get() = RosterRules.botName(profile, meta.title, displayName)
    val handle: String get() = if (profile == "default") "hermes" else profile.lowercase()
    val role: String? get() = (meta.description ?: description)?.trim()?.takeIf { it.isNotEmpty() }

    /** Seconds; 0 when the Bot Chat holds nothing. */
    val rosterTime: Double get() = canonical?.takeIf { it.holdsMessages }?.lastActive ?: 0.0
    val sortTime: Double get() = if (rosterTime > 0) rosterTime * 1000 else (meta.created ?: 0.0)

    companion object {
        fun from(row: JsonObject): Bot? {
            val name = row.text("name")?.takeIf { it.isNotBlank() } ?: return null
            val uiMeta = row.obj("ui_meta")
            return Bot(
                profile = name,
                isDefault = row.bool("is_default") ?: (name == "default"),
                displayName = row.text("display_name"),
                description = row.text("description"),
                model = row.text("model"),
                provider = row.text("provider"),
                hasAvatar = row.bool("has_avatar") ?: false,
                canonical = SessionPreview.from(row.obj("canonical_session")),
                meta = BotMeta.from(uiMeta?.obj("hermes-bots")),
                headRecord = uiMeta?.obj("dispatch-head"),
            )
        }
    }
}

/** `ui_meta['hermes-bots']` (spec 02 §3). Only the fields this client reads. */
data class BotMeta(
    val title: String? = null,
    val description: String? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sectionId: String? = null,
    val sectionName: String? = null,
    val created: Double? = null,
    /** [presence] "Alert When It Uses Its Computer": on unless the stored `screenAutoOpen` is exactly false. */
    val screenNotice: Boolean = true,
) {
    companion object {
        fun from(o: JsonObject?): BotMeta {
            o ?: return BotMeta()
            return BotMeta(
                title = o.text("title")?.trim()?.takeIf { it.isNotEmpty() },
                description = o.text("description")?.trim()?.takeIf { it.isNotEmpty() },
                pinned = o.bool("pinned") ?: false,
                hidden = o.bool("hidden") ?: false,
                sectionId = o.text("sectionId"),
                sectionName = o.text("sectionName"),
                created = o.double("created"),
                screenNotice = o.bool("screenAutoOpen") != false,
            )
        }
    }
}

/**
 * YAML can turn a title into a number or a boolean; read those back as text and drop objects
 * (spec 02 §0 "text hygiene").
 */
internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.let { p ->
    if (p is kotlinx.serialization.json.JsonNull) null else p.content
}

fun parseRoster(result: JsonElement): List<Bot> =
    result.asObj()?.arr("profiles")?.mapNotNull { it.asObj()?.let(Bot::from) } ?: emptyList()
