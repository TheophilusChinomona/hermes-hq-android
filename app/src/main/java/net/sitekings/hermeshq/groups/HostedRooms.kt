package net.sitekings.hermeshq.groups

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A change the gateway refused (or never answered): the alert's title and its reason. */
class GroupWriteError(val title: String, val reason: String) : Exception(reason)

/**
 * The working half of [HostedRoomLog]: one account's gateway rooms (iOS `HostedRooms`). Hermes Desktop polls an open
 * room every 2 s; so does this, backing off to 15 s / 60 s when the gateway broadcasts `groups.changed`. All RPC goes
 * through [call] (the account's [GatewayConnection.call]).
 */
class HostedRooms(
    private val call: suspend (method: String, params: JsonObject, timeoutMs: Long) -> JsonElement,
    events: Flow<GatewayEvent>,
    /** The account's bot profiles (each may own rooms). */
    private val profiles: () -> List<String>,
    /** The profile a new room is made under: `default`, else the gateway's default bot. */
    private val owner: () -> String?,
    private val scope: CoroutineScope,
) {
    private val _listed = MutableStateFlow(false)
    /** [all-gateways] A listing has answered for at least one bot: [rooms] is the gateway's word, not just a start. */
    val listed: kotlinx.coroutines.flow.StateFlow<Boolean> = _listed

    private val _rooms = MutableStateFlow<Map<String, HostedRoom>>(emptyMap())
    /** Every room by key, in the order they were first seen. */
    val rooms: StateFlow<Map<String, HostedRoom>> = _rooms

    /** How often an open (or working) room is read. */
    var pollEveryMs = 2_000L
    /** The shortest gap between two full listings (each is one call per bot). */
    var listEveryMs = 60_000L
    /** The room is on screen (no unread mark for its replies). */
    var isFocused: (String) -> Boolean = { it in shown }

    private val unsupported = ConcurrentHashMap.newKeySet<String>()
    private val shown = ConcurrentHashMap.newKeySet<String>()
    private val sending = ConcurrentHashMap.newKeySet<String>()
    private val retrying = ConcurrentHashMap.newKeySet<String>()
    private val pulls = ConcurrentHashMap<String, Job>()
    private val watchers = ConcurrentHashMap<String, Job>()
    /** Rooms that answered `groups.state` with `change_events: true`. */
    private val pushed = ConcurrentHashMap.newKeySet<String>()
    private val seenBroadcasts = ArrayDeque<String>()
    /** A New Group Chat whose answer was lost keeps its room id, so Try Again asks for the same room. */
    private val pendingCreates = ConcurrentHashMap<String, String>()
    /** When each room made here was made: a listing asked before then does not remove it. */
    private val made = ConcurrentHashMap<String, Long>()
    @Volatile private var listing: Job? = null
    @Volatile private var lastListed = 0L
    @Volatile private var closed = false
    private val eventsJob: Job = scope.launch { events.collect { if (it.type == "groups.changed") handleGroupsChanged(it.payload) } }

    fun room(key: String): HostedRoom? = _rooms.value[key]

    /** The rooms a bot sits in (not lent from another computer). */
    fun roomsOf(profile: String): List<HostedRoom> = _rooms.value.values.filter { r -> r.members.any { it.profile == profile && !it.peer } }

    fun shutdown() {
        closed = true
        eventsJob.cancel()
        listing?.cancel()
        pulls.values.forEach { it.cancel() }
        watchers.values.forEach { it.cancel() }
        pulls.clear(); watchers.clear(); shown.clear()
    }

    /** A new socket: a gateway that said "no such method" may have been updated since. */
    fun connectionReady() {
        unsupported.clear()
        refresh(force = true)
        shown.forEach { watch(it) }
    }

    // ---- The list ------------------------------------------------------------------------------------------------

    /** Lists every bot profile's rooms (at most once per [listEveryMs] unless forced). A room its owner no longer lists is gone. */
    fun refresh(force: Boolean = false) {
        if (closed || listing?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force && lastListed > 0 && now - lastListed < listEveryMs) return
        val owners = profiles().filter { it !in unsupported }
        if (owners.isEmpty()) return
        lastListed = now
        listing = scope.launch { list(owners) }
    }

    private suspend fun list(owners: List<String>) {
        val started = System.currentTimeMillis()
        val listed = LinkedHashMap<String, List<HostedRoom>>()
        for (owner in owners) {
            if (closed) return
            try {
                val result = call("groups.list", buildJsonObject { put("profile", owner); put("limit", 100) }, 15_000).asObj()
                listed[owner] = result?.arr("rooms").orEmpty().mapNotNull { HostedRoomLog.room(it, owner) }
            } catch (e: RpcException) {
                if (HostedRoomLog.isUnsupported(e)) unsupported += owner // an older Hermes: no gateway rooms there
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // No answer from this profile's gateway now: its rooms stay as they were until the next listing.
            }
        }
        if (closed) return
        if (listed.isNotEmpty()) _listed.value = true
        for ((owner, found) in listed) {
            val keys = found.map { it.key }.toSet()
            _rooms.value.values.filter { it.owner == owner && it.key !in keys && (made[it.key] ?: 0L) < started }.forEach { remove(it.key) }
            for (room in found) {
                upsert(room)
                val saved = this.room(room.key) ?: continue
                if (saved.latest > saved.cursor || (saved.log.isEmpty() && saved.latest > 0)) pull(room.key)
            }
        }
    }

    /** A listed (or state-read) room: its name, roster and counters; what this device keeps of it stays. */
    private fun upsert(fresh: HostedRoom) = _rooms.update { all ->
        val old = all[fresh.key]
        val next = old?.copy(name = fresh.name, members = fresh.members, revision = fresh.revision, latest = maxOf(old.latest, fresh.latest)) ?: fresh
        LinkedHashMap(all).apply { put(fresh.key, next) }
    }

    private fun remove(key: String) {
        watchers.remove(key)?.cancel()
        pulls.remove(key)?.cancel()
        _rooms.update { all -> if (key in all) LinkedHashMap(all).apply { remove(key) } else all }
    }

    private fun edit(key: String, change: (HostedRoom) -> HostedRoom) = _rooms.update { all ->
        val old = all[key] ?: return@update all
        LinkedHashMap(all).apply { put(key, change(old)) }
    }

    private fun record(key: String, activity: GroupActivity) = edit(key) { it.copy(activity = (it.activity + activity).takeLast(ACTIVITY_KEPT)) }

    // ---- Making a room -------------------------------------------------------------------------------------------

    /**
     * New Group Chat on the gateway (`groups.capabilities`, then `groups.create`): the room shows on every device and
     * its rounds run with the app closed. Returns the new room's key. Throws [GroupWriteError] when this gateway can't
     * run it or no answer came (the room may exist: Try Again asks for the same one).
     */
    suspend fun create(name: String, members: List<GroupMember>): String {
        val title = "Couldn’t Create $name"
        val owner = owner() ?: throw GroupWriteError(title, "Your bots haven’t loaded yet.")
        val roster = HostedRoomLog.roster(members)
            ?: throw GroupWriteError(title, "Pick ${HostedRoomLog.MIN_MEMBERS}–${HostedRoomLog.MAX_MEMBERS} bots this gateway runs.")
        val capabilities = try {
            call("groups.capabilities", buildJsonObject { put("profile", owner) }, 15_000).asObj() ?: JsonObject(emptyMap())
        } catch (e: RpcException) {
            throw GroupWriteError(title, CANT_HOST)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GroupWriteError(title, HostedRoomLog.words(e))
        }
        if (!HostedRoomLog.canHost(capabilities, members.map { it.profile })) throw GroupWriteError(title, CANT_HOST)
        val intent = name + "\n" + members.joinToString(",") { it.profile }
        val roomId = pendingCreates.getOrPut(intent) { HostedRoomLog.newRoomId() }
        val result = try {
            call("groups.create", buildJsonObject {
                put("profile", owner); put("room_id", roomId); put("name", name); put("members", roster)
            }, 30_000).asObj()
        } catch (e: RpcException) {
            pendingCreates.remove(intent) // the gateway said no: nothing was made under this id
            throw GroupWriteError(title, HostedRoomLog.words(e))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GroupWriteError(title, HostedRoomLog.words(e))
        }
        pendingCreates.remove(intent)
        val room = HostedRoomLog.room(result?.get("room"), owner) ?: run {
            refresh(force = true)
            throw GroupWriteError("Couldn’t Open $name", "Hermes made the group chat, but the app couldn’t read its answer. It will show in your list shortly.")
        }
        made[room.key] = System.currentTimeMillis()
        upsert(room)
        return room.key
    }

    // ---- Reading a room ------------------------------------------------------------------------------------------

    /** Reads what is new in the room's log (nothing when a read is already going). */
    fun pull(key: String) {
        if (closed || pulls[key]?.isActive == true) return
        pulls[key] = scope.launch { readLog(key) }
    }

    private suspend fun readLog(key: String) {
        repeat(MAX_PAGES) {
            if (closed) return
            val room = room(key) ?: return
            val first = room.cursor == 0 && room.log.none { it.author != GroupMessage.Author.YOU || it.id?.startsWith("user:") == true }
            val result = try {
                call("groups.log", buildJsonObject {
                    put("profile", room.owner); put("room_id", room.roomId); put("since_seq", room.cursor); put("limit", 200)
                }, 20_000).asObj() ?: return
            } catch (e: RpcException) {
                if (e.message.contains("ahead of the hosted room log")) { // the gateway's log restarted: read it again from the start
                    edit(key) { it.copy(cursor = 0, epoch = null, log = it.log.filter { m -> m.author == GroupMessage.Author.YOU && m.id?.startsWith("user:") != true }) }
                    return@repeat
                }
                if (HostedRoomLog.isNotFound(e)) remove(key)
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return // no answer now: the next read picks up from the same cursor
            }
            val epoch = result.obj("authority")?.int("epoch")
            if (room.epoch != null && epoch != null && room.epoch != epoch && room.cursor > 0) {
                edit(key) { it.copy(cursor = 0, epoch = epoch, log = emptyList()) }
                return@repeat
            }
            val applied = HostedRoomLog.read(result.arr("events").orEmpty(), room.members)
            if (applied.disbanded) { remove(key); return }
            val cursor = result.int("cursor") ?: room.cursor
            var arrived = 0
            edit(key) { r ->
                val before = r.log.mapNotNull { it.id }.toSet()
                val log = HostedRoomLog.merge(r.log, applied.entries)
                arrived = log.count { it.author == GroupMessage.Author.MEMBER && it.id !in before }
                r.copy(
                    log = log, name = applied.renamed ?: r.name, cursor = maxOf(cursor, r.cursor),
                    latest = maxOf(result.int("latest_seq") ?: cursor, r.latest), epoch = epoch ?: r.epoch,
                    activity = (r.activity + applied.activity).takeLast(ACTIVITY_KEPT),
                    unread = r.unread || (!first && arrived > 0 && !isFocused(key)),
                )
            }
            if (result.bool("has_more") != true || cursor <= room.cursor) return
        }
    }

    /** Who is working right now (`groups.state`): the room's running state and the member on turn. */
    private suspend fun readState(key: String): Boolean {
        val room = room(key) ?: return false
        val result = try {
            call("groups.state", buildJsonObject { put("profile", room.owner); put("room_id", room.roomId) }, 15_000).asObj() ?: return room.running
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return room.running
        }
        val driver = result.obj("driver_status")
        val activity = driver?.arr("member_activity").orEmpty().mapNotNull { it.asObj() }
        val working = driver?.bool("working") == true || activity.isNotEmpty()
        val busy = activity.firstOrNull { (it.str("status") ?: "running") in setOf("running", "queued", "waiting") } ?: activity.firstOrNull()
        val member = busy?.str("member_id")?.let { id -> room.members.firstOrNull { it.memberId == id } }
        val waiting = driver?.arr("pending_actions").orEmpty().isNotEmpty()
        if (result.bool("change_events") == true) pushed += key else pushed -= key
        edit(key) { it.copy(running = working, turn = if (working) member?.profile else null, waitingOnUser = working && waiting) }
        HostedRoomLog.room(result["room"], room.owner)?.let { fresh ->
            upsert(fresh)
            if (fresh.latest > (this.room(key)?.cursor ?: 0)) readLog(key)
        }
        return working
    }

    /** The room came on screen or left it: an open room is read every [pollEveryMs]. */
    fun roomShown(key: String, on: Boolean) {
        if (on) { shown += key; edit(key) { it.copy(unread = false) }; watch(key) } else shown -= key
    }

    /** Reads the room while it is on screen or working; ends one read after both are over. */
    private fun watch(key: String) {
        if (closed || watchers[key]?.isActive == true || room(key) == null) return
        watchers[key] = scope.launch {
            var quiet = 0
            while (isActive && !closed) {
                val working = readState(key)
                readLog(key)
                quiet = if (working || key in shown) 0 else quiet + 1
                if (quiet >= 2 || room(key) == null) break
                val wait = if (key in pushed) maxOf(pollEveryMs, if (working) 15_000L else 60_000L) else pollEveryMs
                delay(wait)
            }
            watchers.remove(key)
        }
    }

    /** `groups.changed` (Hermes 0.23.4+), deduped by `broadcast_id`: the rooms it names are read again. */
    internal fun handleGroupsChanged(payload: JsonObject) {
        if (closed) return
        payload.str("broadcast_id")?.takeIf { it.isNotEmpty() }?.let { id ->
            synchronized(seenBroadcasts) {
                if (id in seenBroadcasts) return
                seenBroadcasts.addLast(id)
                while (seenBroadcasts.size > 128) seenBroadcasts.removeFirst()
            }
        }
        val ids = payload.arr("room_ids")?.mapNotNull { it.asStr() }.orEmpty()
        if (ids.isNotEmpty()) {
            // Rooms this device doesn't hold are left alone (no forced listing for each broadcast).
            _rooms.value.values.filter { it.roomId in ids }.forEach { r ->
                pull(r.key)
                if (r.key in shown || r.running) scope.launch { readState(r.key) }
            }
        } else {
            shown.forEach { key -> pull(key); scope.launch { readState(key) } }
            refresh(force = false)
        }
    }

    // ---- Your send, Stop, rename, members, disband ---------------------------------------------------------------

    sealed class SendOutcome {
        data class Sent(val entryId: String) : SendOutcome()
        /** [HostedRoomLog.SLASH_NOTICE]. */
        data object SlashCommand : SendOutcome()
        /** The "Can’t Send" alert: no member to take it. */
        data class NoMembers(val room: String) : SendOutcome()
        data object Ignored : SendOutcome()
    }

    /** Your send into a room: the bubble at once (under its client id), then `groups.send`. */
    fun send(text: String, key: String, thread: String? = null): SendOutcome {
        val room = room(key) ?: return SendOutcome.Ignored
        if (closed || text.isBlank()) return SendOutcome.Ignored
        if (HostedRoomLog.isSlashCommand(text)) return SendOutcome.SlashCommand
        if (room.members.isEmpty()) return SendOutcome.NoMembers(room.name)
        val clientId = UUID.randomUUID().toString().lowercase()
        val threadId = thread?.takeIf { it.isNotEmpty() } ?: clientId
        val entry = GroupMessage(clientId, System.currentTimeMillis(), GroupMessage.Author.YOU, text = text.trim().take(HostedRoomLog.LINE_CHARS), thread = threadId)
        edit(key) { it.copy(log = it.log + entry) }
        record(key, GroupActivity(GroupActivity.Kind.QUEUED))
        deliver(clientId, text, threadId, key)
        return SendOutcome.Sent(clientId)
    }

    /** Try Again under an undelivered send: the same event id, so a send that did reach the room is not posted twice. */
    fun retry(entryId: String, key: String) {
        val entry = room(key)?.log?.firstOrNull { it.id == entryId } ?: return
        if (!retrying.add(entryId)) return
        edit(key) { it.copy(undelivered = it.undelivered - entryId) }
        deliver(entryId, entry.text, entry.thread ?: entryId, key)
    }

    private fun deliver(clientId: String, text: String, thread: String, key: String) {
        val room = room(key) ?: return
        if (!sending.add(clientId)) return
        edit(key) { it.copy(running = true) }
        scope.launch {
            val reason = try {
                val result = call("groups.send", buildJsonObject {
                    put("profile", room.owner); put("room_id", room.roomId); put("event_id", clientId)
                    put("payload", HostedRoomLog.sendPayload(text, thread))
                }, 30_000).asObj()
                if (result?.bool("accepted") == false) "Hermes didn’t take the message." else null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                HostedRoomLog.words(e)
            }
            sending -= clientId
            retrying -= clientId
            if (reason != null) {
                edit(key) { it.copy(undelivered = it.undelivered + (clientId to reason), running = false) }
                record(key, GroupActivity(GroupActivity.Kind.FAILED, detail = reason))
            }
            watch(key)
        }
    }

    /** Delete on an undelivered send: it leaves this device's log (the gateway never took it). */
    fun deleteEntry(entryId: String, key: String) = edit(key) { r -> r.copy(log = r.log.filter { it.id != entryId }, undelivered = r.undelivered - entryId) }

    fun retrying(entryId: String): Boolean = entryId in retrying || entryId in sending

    /** Stop: the gateway cancels the room's work in flight. false: stopped here, the gateway did not confirm. */
    suspend fun stop(key: String): Boolean {
        val room = room(key) ?: return true
        edit(key) { it.copy(running = false, turn = null, waitingOnUser = false) }
        record(key, GroupActivity(GroupActivity.Kind.STOPPED))
        return try {
            call("groups.stop", buildJsonObject { put("profile", room.owner); put("room_id", room.roomId); put("cancel_id", newId()) }, 20_000)
            watch(key)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun rename(key: String, name: String) {
        val room = room(key) ?: return
        val result = try {
            call("groups.rename", buildJsonObject {
                put("profile", room.owner); put("room_id", room.roomId); put("event_id", newId()); put("name", name)
            }, 20_000).asObj()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GroupWriteError("Couldn’t Rename ${room.name}", HostedRoomLog.words(e))
        }
        edit(key) { it.copy(name = result?.obj("room")?.str("name") ?: name) }
    }

    /**
     * Replaces the roster of an idle room, keeping the room and its history
     * (`groups.members.update { profile, room_id, event_id, expected_revision, members }`).
     */
    suspend fun updateMembers(key: String, members: List<GroupMember>) {
        val room = room(key) ?: return
        val title = "Couldn’t Change ${room.name}’s Bots"
        if (room.running) throw GroupWriteError(title, "Wait for the bots to finish, or stop them, then try again.")
        val roster: JsonArray = HostedRoomLog.roster(members)
            ?: throw GroupWriteError(title, "Pick ${HostedRoomLog.MIN_MEMBERS}–${HostedRoomLog.MAX_MEMBERS} bots this gateway runs.")
        try {
            call("groups.members.update", buildJsonObject {
                put("profile", room.owner); put("room_id", room.roomId); put("event_id", newId())
                put("expected_revision", room.revision); put("members", roster)
            }, 20_000)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GroupWriteError(title, HostedRoomLog.words(e))
        }
        readState(key)
    }

    suspend fun disband(key: String) {
        val room = room(key) ?: return
        try {
            call("groups.disband", buildJsonObject { put("profile", room.owner); put("room_id", room.roomId); put("cancel_id", newId()) }, 30_000)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!(e is RpcException && (e.message == "not_found" || e.data.asObj()?.str("reason") == "not_found"))) {
                throw GroupWriteError("Couldn’t Delete ${room.name}", HostedRoomLog.words(e))
            }
        }
        remove(key)
    }

    fun setUnread(key: String, unread: Boolean) = edit(key) { it.copy(unread = unread) }

    companion object {
        private const val MAX_PAGES = 20
        private const val ACTIVITY_KEPT = 100
        const val CANT_HOST = "Hermes on this gateway can’t run this group chat. Update Hermes, or pick bots it can seat."
        private fun newId() = UUID.randomUUID().toString().lowercase()

        /** The rooms of a signed-in account, read through its socket. */
        fun forConnection(connection: GatewayConnection, scope: CoroutineScope, profiles: () -> List<String>, owner: () -> String?) =
            HostedRooms({ m, p, t -> connection.call(m, p, t) }, connection.events, profiles, owner, scope)
    }
}
