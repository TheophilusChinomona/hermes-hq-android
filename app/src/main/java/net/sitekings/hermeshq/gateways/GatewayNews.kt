package net.sitekings.hermeshq.gateways

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.long

// News on the gateways that aren't in use (iOS GatewayNews, spec 1x-settings §4.7): the bots a parked gateway's Bots list
// last saw (its roster cache and this phone's unread state for that gateway), and how many of them answered since. Pure;
// `GatewaySwitcherModel` reads the files and the chats.

/** One bot's chat on a gateway that isn't in use, as this phone last saw it there. */
data class ParkedChat(
    /** The bot's profile (the unread state is kept per profile). */
    val owner: String,
    /** The id to read (`resolved_id || id`). */
    val id: String,
    /** The routing profile (`null` for `default`). */
    val profile: String?,
    /** What this phone last saw of the chat, in epoch ms (null: never seen, so never news). */
    val baselineMs: Long?,
    /** Still unread on this phone (marked, or unread when the gateway was last in use). */
    val marked: Boolean,
)

/** What `GET /api/sessions/<id>` answered for one parked chat, keyed by the id asked for. */
data class ParkedChatLive(val id: String, val lastActive: Double?, val messageCount: Long?) {
    companion object {
        fun from(json: JsonElement, id: String): ParkedChatLive? {
            val o = json as? JsonObject ?: return null
            return ParkedChatLive(id, o.double("last_active"), o.long("message_count"))
        }
    }
}

object GatewayNews {
    const val MAX_CHATS = 40
    const val CANT_REACH = "Can’t Reach"
    const val SIGNED_OUT = "Signed Out"

    /** A stored session id the REST route accepts (spec 01 §7.4). */
    val SESSION_ID = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,159}$")

    /**
     * The last full roster's bots with a chat, without hidden bots or empty chats, each with this phone's baseline and
     * marker for it. At most 40.
     */
    fun parkedChats(bots: List<Bot>, baselineMs: (String) -> Long?, marked: (String) -> Boolean): List<ParkedChat> {
        val out = ArrayList<ParkedChat>()
        val seen = HashSet<String>()
        for (bot in bots) {
            if (bot.meta.hidden || !seen.add(bot.profile)) continue
            val c = bot.canonical ?: continue
            if (c.messageCount == 0L) continue
            val id = c.openId
            if (id.isEmpty()) continue
            out += ParkedChat(bot.profile, id, bot.profile.takeIf { it != "default" }, baselineMs(bot.profile), marked(bot.profile))
            if (out.size >= MAX_CHATS) break
        }
        return out
    }

    /** Chats still marked unread, or answered since this phone last saw them (no baseline: not news). */
    fun unreadCount(chats: List<ParkedChat>, live: List<ParkedChatLive>): Int {
        val now = live.associateBy { it.id }
        return chats.count { chat ->
            if (chat.marked) return@count true
            val answer = now[chat.id] ?: return@count false
            val last = answer.lastActive ?: return@count false
            val baseline = chat.baselineMs ?: return@count false
            (last * 1000).toLong() > baseline && answer.messageCount != 0L
        }
    }

    /** "1 New" … "9 New", "9+ New" above nine. */
    fun newsLabel(count: Int): String? = when {
        count <= 0 -> null
        count > 9 -> "9+ New"
        else -> "$count New"
    }
}
