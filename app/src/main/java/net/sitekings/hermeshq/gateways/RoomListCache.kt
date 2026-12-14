package net.sitekings.hermeshq.gateways

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.groups.GroupMember
import net.sitekings.hermeshq.groups.HostedRoom
import java.io.File

/**
 * [all-gateways] Another gateway's room list on this phone (`lists/rooms-<SHA-256 of its account key>.json`, beside its
 * Bots list cache), so a gateway not yet connected this run still shows its group chats in All Gateways Together. Each
 * gateway's file is its own. Only what the list row needs is kept: the room's name, its members, its counters, when it
 * last spoke and whether it's unread. Never a message's text: the room's log is read again over the gateway's own
 * socket once it connects.
 */
class RoomListCache(private val filesDir: File) {
    fun file(accountKey: String) = File(filesDir, "lists/" + name(accountKey))

    fun read(accountKey: String): List<HostedRoom> =
        runCatching { decode(net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(file(accountKey).readText())) }.getOrDefault(emptyList())

    fun write(accountKey: String, rooms: List<HostedRoom>) {
        runCatching {
            val f = file(accountKey)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(encode(rooms).toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    fun remove(accountKey: String) { runCatching { file(accountKey).delete() } }

    companion object {
        const val VERSION = 1

        fun name(accountKey: String) = "rooms-${AccountScope.id(accountKey)}.json"

        /** What a row needs of a room, in the list's order; a change here is what's worth writing again. */
        fun summary(rooms: List<HostedRoom>): List<HostedRoom> = rooms.map {
            HostedRoom(owner = it.owner, roomId = it.roomId, name = it.name, members = it.members, latest = it.latest, revision = it.revision,
                unread = it.unread, cachedLastAt = it.lastAt)
        }

        fun encode(rooms: List<HostedRoom>): JsonObject = buildJsonObject {
            put("v", VERSION)
            put("rooms", buildJsonArray {
                for (r in summary(rooms)) add(buildJsonObject {
                    put("owner", r.owner); put("room_id", r.roomId); put("name", r.name)
                    put("latest", r.latest); put("revision", r.revision); put("last_at", r.cachedLastAt); put("unread", r.unread)
                    put("members", buildJsonArray {
                        for (m in r.members) add(buildJsonObject {
                            put("profile", m.profile); put("member_id", m.memberId)
                            m.displayName?.let { put("display_name", it) }
                            if (m.peer) put("peer", true)
                        })
                    })
                })
            })
        }

        /** A file this version can't read (or a damaged one) is no rooms, never an error. */
        fun decode(e: JsonElement?): List<HostedRoom> {
            val o = e as? JsonObject ?: return emptyList()
            if ((o["v"] as? JsonPrimitive)?.intOrNull != VERSION) return emptyList()
            fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            return (o["rooms"] as? JsonArray).orEmpty().mapNotNull { v ->
                val r = v as? JsonObject ?: return@mapNotNull null
                val owner = r.text("owner")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val roomId = r.text("room_id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                HostedRoom(
                    owner = owner, roomId = roomId, name = r.text("name")?.takeIf { it.isNotBlank() } ?: "Group Chat",
                    members = (r["members"] as? JsonArray).orEmpty().mapNotNull { mv ->
                        val m = mv as? JsonObject ?: return@mapNotNull null
                        val profile = m.text("profile")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        GroupMember(profile, m.text("member_id") ?: profile, displayName = m.text("display_name"),
                            peer = (m["peer"] as? JsonPrimitive)?.booleanOrNull == true)
                    },
                    latest = (r["latest"] as? JsonPrimitive)?.intOrNull ?: 0,
                    revision = (r["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
                    unread = (r["unread"] as? JsonPrimitive)?.booleanOrNull == true,
                    cachedLastAt = (r["last_at"] as? JsonPrimitive)?.longOrNull ?: 0L,
                )
            }
        }
    }
}
