package net.sitekings.hermeshq.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.str

/**
 * One emoji reaction on a message (upstream `MessageReaction`): one per author (Tapback rules). `author` is "user"
 * (you) or "agent" (the bot); any other author is kept and drawn, never treated as yours.
 */
@Serializable
data class MessageReaction(val emoji: String, val author: String, val at: Double? = null) {
    val isMine: Boolean get() = author == "user"
}

/** One badge on a bubble: an emoji, how many reacted with it, and whether one of them is yours. */
data class ReactionChip(val emoji: String, val count: Int, val mine: Boolean)

/** Message reactions (upstream `MessageReactions` in `ChatGatewayExtras.swift`): `message.react` and the rows' lists. */
object MessageReactions {
    /** The six iOS Tapbacks, in Apple's order (the desktop's QUICK_REACTIONS). */
    val quick = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")

    /** The Tapback's name for the menu and TalkBack. */
    fun name(emoji: String): String = when (emoji) {
        "❤️" -> "Heart"
        "👍" -> "Thumbs Up"
        "👎" -> "Thumbs Down"
        "😂" -> "Ha Ha"
        "‼️" -> "Exclamation Marks"
        "❓" -> "Question Mark"
        else -> emoji
    }

    /**
     * A reactions list, leniently: an array of `{emoji, author, at}`; anything malformed is skipped, and an author that
     * appears twice keeps its newest. At most 64.
     */
    fun decode(json: JsonElement?): List<MessageReaction> {
        val items = json as? JsonArray ?: return emptyList()
        var out = emptyList<MessageReaction>()
        for (item in items.take(500)) {
            val o = item.asObj() ?: continue
            val emoji = o.str("emoji")?.trim()?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= 16 } ?: continue
            val author = o.str("author")?.trim()?.lowercase().orEmpty()
            val at = (o["at"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
            out = merge(out, listOf(MessageReaction(emoji, author.ifEmpty { "user" }, at)))
        }
        return out.take(64)
    }

    /**
     * The reactions a transcript row carries: `reactions` on the row, else inside `display_metadata` (an object, or a
     * JSON string from an older backend).
     */
    fun fromRow(row: JsonObject): List<MessageReaction> {
        (row["reactions"] as? JsonArray)?.let { return decode(it) }
        val meta = when (val m = row["display_metadata"]) {
            is JsonObject -> m
            is JsonPrimitive -> m.asStr()?.let { runCatching { HermesJson.parseToJsonElement(it).asObj() }.getOrNull() }
            else -> null
        } ?: return emptyList()
        return decode(meta["reactions"])
    }

    /** Two lists as one: per author the later one wins (by `at`; `b` wins a tie or a missing time). */
    fun merge(a: List<MessageReaction>, b: List<MessageReaction>): List<MessageReaction> {
        val out = a.toMutableList()
        for (r in b) {
            val i = out.indexOfFirst { it.author == r.author }
            if (i >= 0) {
                if ((out[i].at ?: Double.NEGATIVE_INFINITY) <= (r.at ?: Double.POSITIVE_INFINITY)) out[i] = r
            } else out += r
        }
        return out
    }

    /** The local half of a Tapback (the gateway's own rule): one per author; the same emoji again, or null, removes it. */
    fun applying(reactions: List<MessageReaction>, emoji: String?, author: String = "user", at: Double? = null): List<MessageReaction> {
        val previous = reactions.firstOrNull { it.author == author }
        val without = reactions.filter { it.author != author }
        if (emoji == null || previous?.emoji == emoji) return without
        return without + MessageReaction(emoji, author, at ?: (System.currentTimeMillis() / 1000.0))
    }

    /** Badges in the order their emoji first appear. */
    fun chips(reactions: List<MessageReaction>): List<ReactionChip> {
        val out = ArrayList<ReactionChip>()
        for (r in reactions) {
            val i = out.indexOfFirst { it.emoji == r.emoji }
            if (i >= 0) out[i] = out[i].copy(count = out[i].count + 1, mine = out[i].mine || r.isMine)
            else out += ReactionChip(r.emoji, 1, r.isMine)
        }
        return out
    }

    /** TalkBack's words for a message's badges: "Reactions: Heart from you, Thumbs Up from Ivy". */
    fun spoken(reactions: List<MessageReaction>, bot: String): String =
        "Reactions: " + reactions.joinToString(", ") { "${name(it.emoji)} from ${if (it.isMine) "you" else bot}" }

    /** `message.react`'s params: retract with null, never by sending the same one again. */
    fun reactParams(sent: String?, target: Long?, role: String): Map<String, JsonElement> = buildMap {
        put("emoji", sent?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        put("author", JsonPrimitive("user"))
        if (target != null) put("row_id", JsonPrimitive(target)) else put("newest_role", JsonPrimitive(role))
    }

    /** `message.react`'s answer: the gateway's list and the row it settled on. */
    fun answer(result: JsonElement?): Pair<List<MessageReaction>, Long?> {
        val o = result.asObj()
        val row = (o?.get("row_id") as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 }
        return decode(o?.get("reactions")) to row
    }

    /** The Settings switch's key on each bot (lets the bot react to yours). */
    const val CONFIG_KEY = "display.message_reactions"
}
