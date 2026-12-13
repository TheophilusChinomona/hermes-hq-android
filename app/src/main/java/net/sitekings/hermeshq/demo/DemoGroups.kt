package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.groups.HostedRoomLog
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/**
 * [groups] The demo gateway's group chats (`groups.*`): one invented room, "Launch crew", owned by Atlas (`default`)
 * with Nova, Quill and Scout seated. It answers the read methods, takes a send and has a bot reply a moment later, and
 * makes, renames, re-seats and disbands rooms in memory. Callers hold the gateway's lock; [later] runs off it.
 */
internal class DemoGroups(
    private val startedAt: Double,
    private val bots: () -> Set<String>,
    private val lock: Any,
    private val later: (Long, () -> Unit) -> Unit,
    /** Broadcasts `groups.changed` for a room. */
    private val changed: (roomId: String) -> Unit,
) {
    private class Room(val id: String, val owner: String, var name: String, var members: List<JsonObject>) {
        val events = ArrayList<JsonObject>()
        var revision = 1
        /** The member answering now (profile), or null when idle. */
        var working: String? = null
        /** Bumps on each send and Stop, so a stopped reply never lands. */
        var turn = 0
        var nextSpeaker = 0
    }

    private val rooms = LinkedHashMap<String, Room>()
    private var broadcasts = 0

    init {
        val room = Room(LAUNCH_ROOM, "default", "Launch crew", listOf(member("nova"), member("quill"), member("scout")))
        rooms[room.id] = room
        add(room, "message.user", user(), "Launch checklist for Friday: what’s left?", agoS = 7_200.0)
        add(room, "message.member", bot("quill"), "Release notes are drafted. I’ll post them to www.example.com/changelog once the build is tagged.", agoS = 7_140.0)
        add(room, "message.member", bot("scout"), "Status page and uptime checks are green. I’ll watch the first hour after launch.", agoS = 7_080.0)
        add(room, "message.member", bot("nova"), "The announcement post is ready for your review, with two headline options.", agoS = 7_020.0)
    }

    private fun member(profile: String) = buildJsonObject {
        put("member_id", profile); put("profile", profile); put("handle", profile)
        put("target", buildJsonObject { put("kind", "local"); put("profile", profile) })
    }

    private fun user() = buildJsonObject { put("kind", "user"); put("id", "demo") }
    private fun bot(profile: String) = buildJsonObject { put("kind", "member"); put("id", profile); put("profile", profile) }
    private fun gateway() = buildJsonObject { put("kind", "gateway") }

    private fun add(room: Room, kind: String, actor: JsonObject, text: String? = null, agoS: Double = 0.0, id: String? = null,
        extra: Map<String, JsonElement> = emptyMap()) {
        val seq = room.events.size + 1
        val at = if (agoS > 0) startedAt - agoS else System.currentTimeMillis() / 1000.0
        room.events += buildJsonObject {
            put("seq", seq); put("event_id", id ?: "${room.id}-e$seq"); put("kind", kind); put("actor", actor); put("created_at", at)
            put("payload", JsonObject(buildMap {
                text?.let { put("text", JsonPrimitive(it)) }
                putAll(extra)
            }))
        }
    }

    private fun roomJson(room: Room) = buildJsonObject {
        put("room_id", room.id); put("name", room.name); put("members", JsonArray(room.members))
        put("revision", room.revision); put("latest_seq", room.events.size)
    }

    private fun roomOf(p: JsonObject): Room {
        val id = p.str("room_id") ?: throw DemoGateway.RpcError(4000, "invalid_params")
        return rooms[id]?.takeIf { it.owner == (p.str("profile") ?: "default") } ?: throw DemoGateway.RpcError(4004, "not_found")
    }

    /** One `groups.*` call. */
    fun rpc(method: String, p: JsonObject): JsonElement = when (method) {
        "groups.capabilities" -> buildJsonObject {
            put("driver", true); put("persistent_process", true)
            put("methods", buildJsonArray {
                listOf("groups.list", "groups.create", "groups.send", "groups.log", "groups.state", "groups.stop", "groups.rename",
                    "groups.disband", "groups.members.update").forEach { add(JsonPrimitive(it)) }
            })
            put("seatable_profiles", JsonArray(bots().map { JsonPrimitive(it) }))
        }
        "groups.list" -> buildJsonObject {
            val owner = p.str("profile") ?: "default"
            put("rooms", JsonArray(rooms.values.filter { it.owner == owner }.map(::roomJson)))
        }
        "groups.log" -> {
            val room = roomOf(p)
            val since = (p.int("since_seq") ?: 0).coerceAtLeast(0)
            val limit = (p.int("limit") ?: 200).coerceIn(1, 500)
            val page = room.events.drop(since).take(limit)
            val cursor = since + page.size
            buildJsonObject {
                put("events", JsonArray(page)); put("cursor", cursor); put("latest_seq", room.events.size)
                put("has_more", cursor < room.events.size)
                put("authority", buildJsonObject { put("gateway_id", "demo"); put("epoch", 1) })
            }
        }
        "groups.state" -> {
            val room = roomOf(p)
            buildJsonObject {
                put("room", roomJson(room)); put("change_events", false)
                put("driver_status", buildJsonObject {
                    put("working", room.working != null)
                    put("member_activity", JsonArray(listOfNotNull(room.working?.let { w ->
                        buildJsonObject { put("member_id", w); put("status", "running"); put("thread_id", "t") }
                    })))
                    put("pending_actions", JsonArray(emptyList()))
                })
            }
        }
        "groups.send" -> send(roomOf(p), p)
        "groups.stop" -> {
            val room = roomOf(p)
            val cancelled = if (room.working != null) 1 else 0
            room.turn++; room.working = null
            add(room, "room.stop_requested", user())
            buildJsonObject { put("cancelled", cancelled) }
        }
        "groups.rename" -> {
            val room = roomOf(p)
            val name = p.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: throw DemoGateway.RpcError(4000, "invalid_params")
            room.name = name; room.revision++
            add(room, "room.renamed", gateway(), extra = mapOf("name" to JsonPrimitive(name)))
            buildJsonObject { put("room", roomJson(room)) }
        }
        "groups.members.update" -> {
            val room = roomOf(p)
            if (room.working != null) throw DemoGateway.RpcError(4009, "room_busy")
            if (p.int("expected_revision") != room.revision) throw DemoGateway.RpcError(4009, "revision_conflict")
            val members = p.arr("members")?.mapNotNull { it.asObj() }?.filter { it.str("profile") in bots() }.orEmpty()
            if (members.size !in HostedRoomLog.MIN_MEMBERS..HostedRoomLog.MAX_MEMBERS) throw DemoGateway.RpcError(4000, "invalid_params")
            room.members = members; room.revision++; room.nextSpeaker = 0
            buildJsonObject { put("room", roomJson(room)) }
        }
        "groups.disband" -> {
            val room = roomOf(p)
            rooms.remove(room.id)
            buildJsonObject { put("room_id", room.id) }
        }
        "groups.create" -> {
            val owner = p.str("profile") ?: "default"
            val id = p.str("room_id")?.takeIf { HostedRoomLog.isIdentifier(it) } ?: throw DemoGateway.RpcError(4000, "invalid_params")
            val members = p.arr("members")?.mapNotNull { it.asObj() }.orEmpty()
            if (members.size !in HostedRoomLog.MIN_MEMBERS..HostedRoomLog.MAX_MEMBERS || members.any { it.str("profile") !in bots() }) {
                throw DemoGateway.RpcError(4000, "invalid_params")
            }
            val room = rooms.getOrPut(id) { Room(id, owner, p.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: "Group Chat", members) }
            buildJsonObject { put("room", roomJson(room)) }
        }
        else -> throw DemoGateway.RpcError(-32601, DemoGateway.NOT_AVAILABLE)
    }

    private fun send(room: Room, p: JsonObject): JsonObject {
        val clientId = p.str("event_id") ?: throw DemoGateway.RpcError(4000, "invalid_params")
        val payload = p.obj("payload")
        val text = payload?.str("text")?.trim().orEmpty()
        if (text.isEmpty()) throw DemoGateway.RpcError(4000, "invalid_params")
        val thread = payload?.str("thread_id") ?: clientId
        val eventId = HostedRoomLog.userEventId(clientId)
        // The same event id twice (Try Again after a lost answer) is the same message.
        if (room.events.none { it.str("event_id") == eventId }) {
            add(room, "message.user", user(), text, id = eventId, extra = mapOf("thread_id" to JsonPrimitive(thread)))
            val speaker = room.members.getOrNull(room.nextSpeaker % room.members.size.coerceAtLeast(1))?.str("profile") ?: "default"
            room.nextSpeaker++
            room.working = speaker
            val turn = ++room.turn
            later(REPLY_MS) {
                synchronized(lock) {
                    if (rooms[room.id] !== room || room.turn != turn) return@later
                    val reply = REPLIES[(room.nextSpeaker - 1).mod(REPLIES.size)]
                    add(room, "message.member", bot(speaker), reply, extra = mapOf("thread_id" to JsonPrimitive(thread)))
                    add(room, "turn.settled", gateway(), extra = mapOf("member_id" to JsonPrimitive(speaker)))
                    room.working = null
                }
                changed(room.id)
            }
        }
        return buildJsonObject { put("accepted", true); put("driver_started", true); put("client_event_id", clientId) }
    }

    /** A fresh `broadcast_id` for each `groups.changed`. */
    fun nextBroadcast(): String = "demo-b${++broadcasts}"

    companion object {
        const val LAUNCH_ROOM = "launch-crew"
        private const val REPLY_MS = 1_600L
        private val REPLIES = listOf(
            "Got it. I’ll fold that into the launch post and send you the new draft.",
            "Noted. The release notes now say so, and the changelog at www.example.com/changelog matches.",
            "On it. I’ll keep an eye on the status page and tell you if anything slows down.",
        )
    }
}
