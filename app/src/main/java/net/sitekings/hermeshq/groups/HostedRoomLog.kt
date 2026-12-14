package net.sitekings.hermeshq.groups

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import java.security.MessageDigest

/**
 * [hosted] Group chats Hermes runs on its gateway (`groups.*`; iOS HermesKit/Groups/HostedRooms.swift). Hermes Desktop
 * 0.23 makes every new group chat this way, so the gateway drives the rounds: the app lists the rooms (`groups.list` per
 * bot profile, a room belongs to the profile that made it), reads each one's append-only log (`groups.log` since a
 * cursor), shows who is working (`groups.state`), and sends, stops, renames, changes the bots and disbands.
 */

/** A room's member: a bot profile under its handle; [memberId] is the gateway's own id for it. */
data class GroupMember(
    val profile: String,
    val memberId: String = profile,
    val handle: String? = null,
    /** The gateway's `display_name`, when it gave one. */
    val displayName: String? = null,
    /** Lent by another computer's gateway: shown, never driven here. */
    val peer: Boolean = false,
)

/** One line of a room's log. */
data class GroupMessage(
    val id: String?,
    /** Epoch milliseconds. */
    val at: Long,
    val author: Author,
    /** The member's profile for [Author.MEMBER]. */
    val member: String? = null,
    val text: String,
    val thread: String? = null,
) {
    enum class Author { YOU, SCHEDULED, MEMBER }
}

/** What happened in a room besides messages (iOS `GroupActivityEvent.Kind`, the hosted subset). */
data class GroupActivity(val kind: Kind, val member: String = "", val detail: String? = null, val at: Long = System.currentTimeMillis()) {
    enum class Kind { QUEUED, REPLIED, PASSED, FAILED, CANCELLED, STOPPED, SETTLED, CAPPED }
}

/** A room the gateway runs, as this device knows it. Keyed `gw:<owner>/<room id>`, as on iOS. */
data class HostedRoom(
    val owner: String,
    val roomId: String,
    val name: String,
    val members: List<GroupMember> = emptyList(),
    /** The log's last sequence number read. */
    val cursor: Int = 0,
    /** The newest sequence number the gateway reported. */
    val latest: Int = 0,
    val revision: Int = 0,
    val epoch: Int? = null,
    val log: List<GroupMessage> = emptyList(),
    /** A round is in flight (the composer shows Stop). */
    val running: Boolean = false,
    /** The member on turn (profile), when the gateway says. */
    val turn: String? = null,
    /** A member waits on your approval. */
    val waitingOnUser: Boolean = false,
    /** Your sends no member took: message id → the reason. */
    val undelivered: Map<String, String> = emptyMap(),
    val unread: Boolean = false,
    val activity: List<GroupActivity> = emptyList(),
    /** [all-gateways] When it last spoke, from another gateway's room list cache (its log isn't kept on disk). */
    val cachedLastAt: Long = 0L,
) {
    val key: String get() = key(owner, roomId)
    val lastAt: Long get() = log.lastOrNull()?.at ?: cachedLastAt

    companion object {
        fun key(owner: String, roomId: String) = "gw:$owner/$roomId"
    }
}

object HostedRoomLog {
    const val MIN_MEMBERS = 2
    const val MAX_MEMBERS = 6
    /** A send's text is cut to this before it goes on the bubble (iOS `GroupLimits.historyLineChars`). */
    const val LINE_CHARS = 8_000
    const val SLASH_NOTICE = "Slash commands are not supported in group chats. Open an individual bot chat to use them."

    /** A room object of `groups.list` / `groups.state` / `groups.create` (owner = the profile asked); null when disbanded. */
    fun room(raw: JsonElement?, owner: String): HostedRoom? {
        val o = raw.asObj() ?: return null
        val roomId = o.str("room_id")?.takeIf { it.isNotEmpty() } ?: return null
        if (o.double("disbanded_at") != null) return null
        val name = o.str("name")?.trim().orEmpty()
        return HostedRoom(
            owner = owner, roomId = roomId, name = name.ifEmpty { "Group Chat" }, members = members(o["members"]),
            latest = o.int("latest_seq") ?: 0, revision = o.int("revision") ?: 0,
        )
    }

    /** The room's roster: each member named by its profile, its gateway `member_id` kept. */
    fun members(raw: JsonElement?): List<GroupMember> = (raw as? JsonArray).orEmpty().mapNotNull { v ->
        val o = v.asObj() ?: return@mapNotNull null
        val profile = o.str("profile")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        GroupMember(
            profile = profile, memberId = o.str("member_id") ?: profile, handle = o.str("handle"),
            displayName = o.str("display_name")?.trim()?.takeIf { it.isNotEmpty() },
            peer = o.obj("target")?.str("kind") == "peer",
        )
    }

    /** `@hermes` for the default profile, else the saved handle or the profile (iOS `GroupMentions.handle`). */
    fun handle(profile: String, saved: String?): String {
        if (profile == "default") return "hermes"
        val s = saved?.trim().orEmpty()
        return if (s.isEmpty() || s == "default") profile else s
    }

    /**
     * The members `groups.create` / `groups.members.update` take for these bots of this gateway (each its own profile
     * under its handle), or null when the gateway would refuse them: 2 to 6, each profile and handle a gateway
     * identifier, handles distinct, `all` and `everyone` reserved.
     */
    fun roster(members: List<GroupMember>): JsonArray? {
        if (members.size !in MIN_MEMBERS..MAX_MEMBERS) return null
        val profiles = HashSet<String>()
        val handles = hashSetOf("all", "everyone")
        val out = ArrayList<JsonElement>()
        for (m in members) {
            val profile = m.profile.trim()
            val handle = handle(profile, m.handle)
            if (m.peer || !isIdentifier(profile) || !isIdentifier(handle) || !profiles.add(profile.lowercase()) || !handles.add(handle.lowercase())) return null
            out += buildJsonObject {
                put("member_id", profile); put("profile", profile); put("handle", handle)
                put("target", buildJsonObject { put("kind", "local"); put("profile", profile) })
            }
        }
        return JsonArray(out)
    }

    private val IDENTIFIER = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]*$")

    /** The gateway's `IDENTIFIER_RE`, 128 characters at most. */
    fun isIdentifier(value: String): Boolean = value.length <= 128 && IDENTIFIER.matches(value)

    /**
     * Whether a `groups.capabilities` answer says this gateway runs a new room with these bots: its room driver is up,
     * it lists `groups.create` when it lists methods, and it can seat every bot when it says whom it seats.
     */
    fun canHost(capabilities: JsonObject, profiles: List<String>): Boolean {
        if (capabilities.bool("driver") != true) return false
        capabilities.arr("methods")?.let { methods -> if (methods.none { it.asStr() == "groups.create" }) return false }
        capabilities.arr("seatable_profiles")?.let { seatable ->
            val names = seatable.mapNotNull { it.asStr() }.toSet()
            if (!profiles.all { it in names }) return false
        }
        return true
    }

    /** The id the gateway gives your send: `user:` + sha256 of the client's event id. */
    fun userEventId(clientEventId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(clientEventId.trim().toByteArray(Charsets.UTF_8))
        return "user:" + digest.joinToString("") { "%02x".format(it) }
    }

    /** What one page of the log adds. */
    data class Applied(
        val entries: List<GroupMessage> = emptyList(),
        val activity: List<GroupActivity> = emptyList(),
        val renamed: String? = null,
        val disbanded: Boolean = false,
    )

    /** One page of `groups.log` events (in seq order) read against the room's roster. */
    fun read(events: List<JsonElement>, members: List<GroupMember>, now: Long = System.currentTimeMillis()): Applied {
        val byId = members.associateBy { it.memberId }
        fun member(id: String?, profile: String?): GroupMember? =
            id?.let { byId[it] } ?: profile?.let { p -> members.firstOrNull { it.profile == p && !it.peer } }
        val entries = ArrayList<GroupMessage>()
        val activity = ArrayList<GroupActivity>()
        var renamed: String? = null
        var disbanded = false
        for (raw in events) {
            val e = raw.asObj() ?: continue
            val kind = e.str("kind") ?: continue
            val payload = e.obj("payload")
            val actor = e.obj("actor")
            val thread = payload?.str("thread_id")
            val at = e.double("created_at")?.let { Math.round(it * 1000) } ?: now
            val id = e.str("event_id")
            fun key(m: GroupMember?) = m?.profile ?: ""
            when (kind) {
                "message.user" -> {
                    var text = (payload?.str("text") ?: payload?.str("content") ?: "").trim()
                    val files = payload?.arr("attachments")?.size ?: 0
                    if (files > 0) text += (if (text.isEmpty()) "" else "\n\n") + if (files == 1) "(1 attachment)" else "($files attachments)"
                    // A post the gateway's scheduler made (`cron:` actor) is not yours.
                    val scheduled = actor?.str("id")?.startsWith("cron") == true
                    entries += GroupMessage(id, at, if (scheduled) GroupMessage.Author.SCHEDULED else GroupMessage.Author.YOU, text = text, thread = thread)
                }
                "message.member" -> {
                    val speaker = member(actor?.str("id") ?: payload?.str("member_id"), actor?.str("profile"))
                    val name = speaker?.profile ?: actor?.str("profile") ?: actor?.str("id") ?: "bot"
                    val text = (payload?.str("text") ?: payload?.str("content") ?: "").trim()
                    if (text.isEmpty()) continue
                    entries += GroupMessage(id, at, GroupMessage.Author.MEMBER, name, text, thread)
                }
                "turn.settled" -> activity += GroupActivity(
                    if (payload?.bool("passed") == true) GroupActivity.Kind.PASSED else GroupActivity.Kind.REPLIED,
                    key(member(payload?.str("member_id"), null)), at = at,
                )
                "turn.failed", "member.unavailable" -> {
                    val reason = payload?.str("error") ?: payload?.str("reason") ?: payload?.str("reason_code")
                    activity += GroupActivity(GroupActivity.Kind.FAILED, key(member(payload?.str("member_id"), null)), reason?.let(::plainReason), at)
                }
                "turn.cancelled" -> activity += GroupActivity(GroupActivity.Kind.CANCELLED, key(member(payload?.str("member_id"), null)), at = at)
                "room.stop_requested" -> activity += GroupActivity(GroupActivity.Kind.STOPPED, at = at)
                "room.activity" -> when (payload?.str("status")) {
                    "bounded" -> activity += GroupActivity(GroupActivity.Kind.CAPPED, at = at)
                    "settled" -> activity += GroupActivity(GroupActivity.Kind.SETTLED, at = at)
                }
                "room.renamed" -> payload?.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.let { renamed = it }
                "room.disbanded" -> disbanded = true
            }
        }
        return Applied(entries, activity, renamed, disbanded)
    }

    /** A gateway reason code as words (`snake_case` → "snake case"). */
    fun plainReason(code: String): String = if (code.contains(' ')) code else code.replace('_', ' ')

    /**
     * The log with a page merged in, by id. Your own send keeps the id its bubble was drawn with: the gateway's copy
     * of it (`user:` + sha256 of that id) is the same message, so it is not added again.
     */
    fun merge(log: List<GroupMessage>, adding: List<GroupMessage>): List<GroupMessage> {
        val out = log.toMutableList()
        val known = out.mapNotNull { it.id }.toHashSet()
        for (m in out) if (m.author == GroupMessage.Author.YOU) m.id?.takeIf { !it.startsWith("user:") }?.let { known += userEventId(it) }
        for (m in adding) {
            val id = m.id
            if (id == null) { out += m; continue }
            if (!known.add(id)) continue
            out += m
        }
        return out
    }

    /** `/command …` at the start: not for a group chat. */
    fun isSlashCommand(text: String): Boolean = Regex("^/[a-zA-Z][\\w-]*(\\s|$)").containsMatchIn(text.trim())

    /** A refusal in plain words: the gateway's own sentence when it has one, else what the code means. */
    fun words(error: Throwable): String {
        val message = (error as? RpcException)?.message ?: return "Couldn’t reach Hermes."
        return when (message) {
            "invalid_params" -> "Hermes didn’t accept that."
            "permission_denied" -> "This sign-in can’t change this group chat."
            "not_found" -> "This group chat is gone from Hermes."
            "runtime_draining" -> "Hermes is restarting. Try again in a moment."
            "" -> "Couldn’t reach Hermes."
            else -> if (message.contains('_') && !message.contains(' ')) plainReason(message) else message
        }
    }

    /** The gateway no longer has the room (`not_found`). */
    fun isNotFound(error: Throwable): Boolean {
        val e = error as? RpcException ?: return false
        return e.message == "not_found" || e.data.asObj()?.str("reason") == "not_found" || e.message.contains("not found")
    }

    /** An older Hermes: no such method (or it refuses the params outright). */
    fun isUnsupported(error: Throwable): Boolean = (error as? RpcException)?.code.let { it == -32601 || it == -32602 }

    /** A fresh room id (`r<base36 ms>-<5 chars>`, iOS `GroupKeys.newRoomId`). */
    fun newRoomId(now: Long = System.currentTimeMillis()): String {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
        return "r" + now.toString(36) + "-" + (1..5).map { alphabet.random() }.joinToString("")
    }

    /** `{"text": …, "thread_id": …}` as `groups.send` takes it. */
    internal fun sendPayload(text: String, thread: String) = buildJsonObject { put("text", text); put("thread_id", thread) }
}
