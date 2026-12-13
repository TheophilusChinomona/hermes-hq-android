package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.model.SessionRow

/**
 * Device-local unread state for listed chats (upstream `SessionUnreadState`, HermesKit/Model/RosterSessions.swift §9.3):
 * "seen" watermarks (each chat's `message_count` this device has seen, seeded on first sight so a fresh install shows
 * nothing), explicit markers (Mark as Unread), and chats cleared locally on a read-only gateway.
 *
 * [read-sync] The gateway's read watermark (`last_read_at`) is the truth every device shares: a device that reads a chat
 * writes it ([AppModel.markChatRead]), and a device whose list says the chat was read at or after its newest activity
 * drops its own dot ([absorbGatewayReads]).
 */
data class SessionUnreadState(
    /** Profile → session id → the `message_count` this device has seen. */
    val seen: Map<String, Map<String, Long>> = emptyMap(),
    /** Profile → explicitly unread ids. */
    val markers: Map<String, List<String>> = emptyMap(),
    /** Session id → `last_active` when the dot was cleared on this device only; the server's flag is ignored until then. */
    val localReads: Map<String, Double> = emptyMap(),
) {
    fun marked(row: SessionRow): Boolean = markers[row.profile]?.contains(row.id) == true

    /** Seed watermarks for rows seen for the first time. */
    fun observe(rows: List<SessionRow>): SessionUnreadState {
        var next = seen
        for (row in rows) {
            if (next[row.profile]?.containsKey(row.id) == true) continue
            next = next + (row.profile to ((next[row.profile] ?: emptyMap()) + (row.id to row.messageCount)))
        }
        next = next.mapValues { (profile, map) ->
            if (map.size <= MAX_SEEN_PER_PROFILE) map
            else { val live = rows.filter { it.profile == profile }.map { it.id }.toSet(); map.filterKeys { it in live } }
        }
        return if (next == seen) this else copy(seen = next)
    }

    /**
     * Unread when the server says so (not overridden), an explicit marker exists, or the stored count passed the seen
     * watermark. The selected chat skips the local half (markers and watermark); the server's flag still counts.
     * [unread-working] `running`: a turn (or its background work) still at work has stored steps, not a reply to read,
     * so neither the count nor the server's flag makes the chat unread until it ends. A marker set by hand shows anyway.
     * [read-sync] `onScreen`: the chat in front of the person has nothing unread, unless marked unread (watermark 0).
     */
    fun isUnread(row: SessionRow, serverUnread: Boolean, messaging: Boolean = false, selected: Boolean = false,
                 running: Boolean = false, onScreen: Boolean = false): Boolean {
        if (onScreen && row.lastReadAt != 0.0 && !marked(row)) return false
        if (!selected && marked(row)) return true
        if (messaging || running) return false
        var server = serverUnread
        if (server) localReads[row.id]?.let { cleared -> if (row.lastActive <= cleared) server = false }
        if (server) return true
        if (selected) return false
        val watermark = seen[row.profile]?.get(row.id) ?: return false
        return row.messageCount > watermark
    }

    /** Opening (or reading) a row clears its local state. */
    fun opened(row: SessionRow, clearServerLocally: Boolean): SessionUnreadState {
        val seenNext = seen + (row.profile to ((seen[row.profile] ?: emptyMap()) + (row.id to row.messageCount)))
        val bucket = markers[row.profile]?.filter { it != row.id }
        val markersNext = if (bucket == null) markers else if (bucket.isEmpty()) markers - row.profile else markers + (row.profile to bucket)
        val reads = if (clearServerLocally) localReads + (row.id to row.lastActive) else localReads
        return copy(seen = seenNext, markers = markersNext, localReads = reads)
    }

    /** Mark as Unread on this device. */
    fun mark(row: SessionRow): SessionUnreadState {
        val bucket = markers[row.profile] ?: emptyList()
        return if (row.id in bucket) this else copy(markers = markers + (row.profile to (bucket + row.id)))
    }

    /**
     * [read-sync] A list page: every chat the gateway says was read at or after its newest activity is read here too. Its
     * stored count is seen; a marker goes when the watermark moved since the last page (`previous`, by "profile/id"), so
     * a mark set on a gateway that refused the write isn't undone by a watermark older than the mark.
     */
    fun absorbGatewayReads(rows: List<SessionRow>, previous: Map<String, SessionRow>): SessionUnreadState {
        var next = this
        for (row in rows) {
            if (!row.readOnGateway) continue
            val had = next.seen[row.profile]?.get(row.id)
            if (had != null && had < row.messageCount) {
                next = next.copy(seen = next.seen + (row.profile to (next.seen[row.profile]!! + (row.id to row.messageCount))))
            }
            val bucket = next.markers[row.profile] ?: continue
            if (row.id !in bucket) continue
            val before = previous[row.profile + "/" + row.id] ?: continue
            if (before.lastReadAt == row.lastReadAt) continue
            val left = bucket - row.id
            next = next.copy(markers = if (left.isEmpty()) next.markers - row.profile else next.markers + (row.profile to left))
        }
        return next
    }

    fun toJson(): JsonObject = buildJsonObject {
        putJsonObject("seen") { seen.forEach { (p, m) -> putJsonObject(p) { m.forEach { (id, n) -> put(id, n) } } } }
        putJsonObject("markers") { markers.forEach { (p, ids) -> putJsonArray(p) { ids.forEach { add(JsonPrimitive(it)) } } } }
        putJsonObject("localReads") { localReads.forEach { (id, at) -> put(id, at) } }
    }

    companion object {
        const val MAX_SEEN_PER_PROFILE = 2000

        /** Unreadable or missing state reads as none (the next list seeds the watermarks again). */
        fun fromJson(e: JsonElement?): SessionUnreadState {
            val o = e as? JsonObject ?: return SessionUnreadState()
            fun num(v: JsonElement?) = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            val seen = (o["seen"] as? JsonObject)?.mapNotNull { (p, m) ->
                (m as? JsonObject)?.let { p to it.mapNotNull { (id, n) -> num(n)?.let { id to it.toLong() } }.toMap() }
            }?.toMap() ?: emptyMap()
            val markers = (o["markers"] as? JsonObject)?.mapNotNull { (p, ids) ->
                (ids as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { x -> x.isString }?.content }?.takeIf { it.isNotEmpty() }?.let { p to it }
            }?.toMap() ?: emptyMap()
            val reads = (o["localReads"] as? JsonObject)?.mapNotNull { (id, at) -> num(at)?.let { id to it } }?.toMap() ?: emptyMap()
            return SessionUnreadState(seen, markers, reads)
        }

        /**
         * A read of `row` through `through` (server seconds; the row's own activity when null) would tell another device
         * something: the gateway keeps read state and its watermark doesn't yet cover that activity (`sharesRead`).
         */
        fun sharesRead(row: SessionRow, through: Double? = null): Boolean {
            if (!row.sharesReads) return false
            val read = row.lastReadAt ?: return true
            if (read <= 0) return true
            return read < maxOf(row.recency, through ?: 0.0)
        }

        /** Mark as Unread, here (the marker) or on any device (the watermark at 0). */
        fun markedUnread(row: SessionRow, state: SessionUnreadState): Boolean = row.lastReadAt == 0.0 || state.marked(row)
    }
}
