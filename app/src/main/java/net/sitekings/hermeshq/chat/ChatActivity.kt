package net.sitekings.hermeshq.chat

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import org.json.JSONObject

/**
 * The open chat's activity shelf (upstream `ActivityStore` + `ChatActivityController`, spec 1x-activity): its helpers
 * from the `subagent.*` events and `subagent.list`, a helper's live output (`subagent.tail`), Steer and Stop
 * (`subagent.steer`, `subagent.interrupt`); its background commands (`process.list`, `process.kill`); the teammates
 * its bot is waiting on (`bot_delivery.list`). Reads run only while the chat is on screen ([run]); a gateway without a
 * method (-32601) is never asked for it again in this chat.
 */
class ChatActivity(private val chat: ChatSession, private val dismissals: TeammateDismissals? = null) {
    data class State(
        val roster: SubagentRoster = SubagentRoster(),
        val processes: List<BackgroundProcess> = emptyList(),
        val stopping: Set<String> = emptySet(),
        val teammates: List<BotDeliveryRow> = emptyList(),
        val tails: Map<String, SubagentTail> = emptyMap(),
        /** Per helper: the line under Steer ("Sent to the helper", "Stop requested", a refusal). */
        val feedback: Map<String, Pair<String, Boolean>> = emptyMap(),
    ) {
        val pill: List<ActivityPillWords.Entry> get() = ActivityPillWords.entries(roster, processes, teammates)
        val isEmpty: Boolean get() = roster.items.isEmpty() && processes.isEmpty() && teammates.isEmpty()
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var listUnsupported = false
    private var listStopped = false
    private var processesMissing = false
    private var processesStoppedOn: ChatSession.Attachment? = null
    private var teammatesUnsupported = false
    /** The helper whose page is open (its output is read while it shows). */
    private val openHelper = MutableStateFlow<String?>(null)

    private val conn get() = chat.gateway
    private fun now() = System.currentTimeMillis() / 1000.0

    private fun params(rid: String, vararg extra: Pair<String, String>) = buildJsonObject {
        put("session_id", rid)
        if (chat.profile.isNotEmpty()) put("profile", chat.profile)
        extra.forEach { (k, v) -> put(k, v) }
    }

    private fun update(change: (State) -> State) { _state.value = change(_state.value) }

    /** Listens and polls while the chat shows; returns when the calling coroutine is cancelled. */
    suspend fun run() = coroutineScope {
        launch { conn.events.collect { e -> if (e.sessionId.isNotEmpty() && e.sessionId == chat.runtimeId) onEvent(e.type, e.payload) } }
        launch {
            var lastRuntime: String? = null
            combine(chat.attachment, conn.link) { attached, _ -> attached?.takeIf { chat.isAttached(it) } }
                .distinctUntilChanged().collectLatest { attached ->
                    if (attached == null) return@collectLatest
                    if (lastRuntime != null && lastRuntime != attached.runtimeId) {
                        openHelper.value = null
                        update { it.copy(roster = SubagentRoster(), processes = emptyList(), stopping = emptySet(), tails = emptyMap(), feedback = emptyMap()) }
                    }
                    lastRuntime = attached.runtimeId
                    listStopped = false
                    listFailures = 0
                    // Refresh once per attachment even if both idle pollers have nothing to wait on.
                    coroutineScope {
                        launch { pollHelpers(attached.runtimeId) }
                        launch { pollProcesses(attached) }
                    }
                }
        }
        launch { pollTeammates() }
        launch { pollTail() }
    }

    // ---- Events ------------------------------------------------------------------------------------------------

    internal fun onEvent(type: String, payload: JsonObject) {
        when (type) {
            "message.start" -> _state.value.roster.pruneFinished()?.let { r -> update { it.copy(roster = r) } }
            in SUBAGENT_EVENTS -> {
                val create = type == "subagent.spawn_requested" || type == "subagent.start"
                _state.value.roster.upsert(payload, create, type, now())?.let { r -> update { it.copy(roster = r) } }
            }
        }
    }

    // ---- Helpers -----------------------------------------------------------------------------------------------

    /** Once at open, then while a helper is live: 5 s, doubled while nothing changes (at most 30 s). */
    private suspend fun pollHelpers(rid: String) {
        var delayS = LIST_BASE
        var first = true
        while (true) {
            if (!first) {
                if (_state.value.roster.liveCount == 0) { _state.first { it.roster.liveCount > 0 }; delayS = LIST_BASE }
                delay((delayS * 1000).toLong())
            }
            first = false
            if (listUnsupported || listStopped) return
            val before = _state.value.roster
            readList(rid)
            delayS = if (_state.value.roster != before) LIST_BASE else minOf(delayS * 2, LIST_MAX)
        }
    }

    private var listFailures = 0

    internal suspend fun readList(rid: String) {
        val attached = chat.attachment.value?.takeIf { it.runtimeId == rid && chat.isAttached(it) } ?: return
        try {
            val r = conn.call("subagent.list", params(rid), READ_TIMEOUT).asObj() ?: return
            if (!chat.isAttached(attached)) return
            listFailures = 0
            val rows = r.arr("subagents")?.mapNotNull { it.asObj() } ?: return
            _state.value.roster.reconcile(rows, now())?.let { roster -> update { it.copy(roster = roster) } }
        } catch (e: RpcException) {
            if (!chat.isAttached(attached)) return
            when {
                e.code == -32601 || e.message.contains("method not found", true) -> listUnsupported = true
                e.code == 4001 -> listStopped = true
                else -> if (++listFailures >= 3) listStopped = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline or a timeout: the next pass asks again.
        }
    }

    /** The helper page opened ([id]) or closed (null): its output is read while it shows. */
    fun openHelper(id: String?) { openHelper.value = id }

    /** While a helper's page is open: at once, then 2 s, doubled while its words stand (at most 16 s). */
    private suspend fun pollTail() {
        while (true) {
            val child = openHelper.value ?: openHelper.first { it != null }!!
            var delayS = TAIL_BASE
            var last: String? = null
            while (openHelper.value == child) {
                val rid = chat.runtimeId
                if (rid != null) {
                    val tail = runCatching { SubagentTail.decode(conn.call("subagent.tail", params(rid, "subagent_id" to child), READ_TIMEOUT)) }.getOrNull()
                    if (tail != null) {
                        if (_state.value.tails[child] != tail) update { it.copy(tails = it.tails + (child to tail)) }
                        delayS = if (tail.text == last) minOf(delayS * 2, TAIL_MAX) else TAIL_BASE
                        last = tail.text
                    }
                }
                kotlinx.coroutines.withTimeoutOrNull((delayS * 1000).toLong()) { openHelper.first { it != child } }
            }
        }
    }

    /** Words for a running helper (`subagent.steer`): true when it took them ("queued"). */
    suspend fun steer(id: String, text: String): Boolean {
        val words = text.trim()
        val rid = chat.runtimeId
        if (words.isEmpty() || rid == null) return false
        val ok = runCatching { conn.call("subagent.steer", params(rid, "subagent_id" to id, "text" to words), READ_TIMEOUT).asObj()?.str("status") == "queued" }.getOrDefault(false)
        update { it.copy(feedback = it.feedback + (id to if (ok) ("Sent to the helper" to false) else (REFUSED to true))) }
        return ok
    }

    /** Stop one helper (`subagent.interrupt`): true when the stop reached it; its row ends with its `subagent.complete`. */
    suspend fun stop(id: String): Boolean {
        val rid = chat.runtimeId ?: return false
        val found = runCatching { conn.call("subagent.interrupt", params(rid, "subagent_id" to id), READ_TIMEOUT).asObj()?.bool("found") == true }.getOrDefault(false)
        update { it.copy(feedback = it.feedback + (id to if (found) ("Stop requested" to false) else ("This helper already finished." to true))) }
        return found
    }

    // ---- Background commands -----------------------------------------------------------------------------------

    /** Now, then every 5 s while a command runs or the bot works. */
    private suspend fun pollProcesses(attached: ChatSession.Attachment) {
        var first = true
        while (!processesMissing && processesStoppedOn !== attached) {
            if (!first) {
                if (_state.value.processes.isEmpty() && !chat.state.value.busy) chat.state.first { it.busy }
                delay(BACKGROUND_POLL_MS)
            }
            first = false
            refreshProcesses()
        }
    }

    /** The chat's running commands; the list keeps what it showed when the gateway can't say. */
    suspend fun refreshProcesses() {
        if (processesMissing) return
        val attached = chat.attachment.value?.takeIf { chat.isAttached(it) } ?: return
        if (processesStoppedOn === attached) return
        try {
            val list = BackgroundProcess.list(conn.call("process.list", params(attached.runtimeId), 5_000, expectedSocketEpoch = attached.socketEpoch))
                .filter { it.isRunning }
            if (!chat.isAttached(attached)) return
            val ids = list.map { it.id }.toSet()
            update { it.copy(processes = list, stopping = it.stopping intersect ids) }
        } catch (e: RpcException) {
            if (!chat.isAttached(attached)) return
            when (e.code) {
                -32601 -> { processesMissing = true; update { it.copy(processes = emptyList()) } }
                4001 -> {
                    processesStoppedOn = attached
                    // A successful resume publishes a new attachment even if the runtime ID is
                    // unchanged. The mounted shelf's first read on it is the one retry.
                    try {
                        chat.recoverProcessAttachment(attached)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // No further resume on this socket; a real reattach can read again.
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Stop Task: `process.kill` for that one command; the turn and the others keep running. Throws on a refusal. */
    suspend fun kill(id: String) {
        update { it.copy(stopping = it.stopping + id) }
        try {
            chat.sessionCall("process.kill", 10_000) { put("process_id", id) }
        } catch (e: Exception) {
            update { it.copy(stopping = it.stopping - id) }
            throw e
        } finally {
            refreshProcesses()
        }
    }

    // ---- Teammates ---------------------------------------------------------------------------------------------

    /** `bot_delivery.list` for this chat's bot: every 5 s while something waits, else every 30 s. */
    private suspend fun pollTeammates() {
        var first = true
        while (!teammatesUnsupported) {
            if (!first) delay(if (_state.value.teammates.isEmpty()) TEAMMATES_IDLE_MS else BACKGROUND_POLL_MS)
            first = false
            refreshTeammates()
        }
    }

    suspend fun refreshTeammates() {
        val p = buildJsonObject { put("profile", chat.profile.ifEmpty { "default" }) }
        try {
            val rows = BotDeliveryRow.list(conn.call("bot_delivery.list", p, 10_000))
            update { it.copy(teammates = visible(rows)) }
        } catch (e: RpcException) {
            if (e.code == -32601) { teammatesUnsupported = true; update { it.copy(teammates = emptyList()) } }
        } catch (_: Exception) {
            // Keep the last known deliveries on a passing failure.
        }
    }

    private var lastTeammates: List<BotDeliveryRow> = emptyList()

    private fun visible(rows: List<BotDeliveryRow>): List<BotDeliveryRow> {
        lastTeammates = rows
        val t = now()
        return rows.filter { !it.isStale(t) && dismissals?.isDismissed(it) != true }
    }

    /** Hides a delivery until its state changes (a dismissed working row comes back if it later fails or asks). */
    fun dismiss(row: BotDeliveryRow) {
        dismissals?.dismiss(row)
        update { it.copy(teammates = visible(lastTeammates)) }
    }

    companion object {
        val SUBAGENT_EVENTS = setOf("subagent.spawn_requested", "subagent.start", "subagent.progress", "subagent.thinking", "subagent.tool", "subagent.complete")
        const val LIST_BASE = 5.0
        const val LIST_MAX = 30.0
        const val TAIL_BASE = 2.0
        const val TAIL_MAX = 16.0
        const val READ_TIMEOUT = 15_000L
        const val BACKGROUND_POLL_MS = 5_000L
        const val TEAMMATES_IDLE_MS = 30_000L
        const val REFUSED = "The helper didn’t accept your message."
    }
}

/** Dismissed teammate deliveries by id and the state they were dismissed in (the newest 256 kept). */
class TeammateDismissals(context: Context) {
    private val prefs = context.getSharedPreferences("hq.teammate-waits", Context.MODE_PRIVATE)
    private val records: MutableMap<String, Pair<String, Double>> = runCatching {
        val o = JSONObject(prefs.getString(KEY, "{}") ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { it.optString("state") to it.optDouble("at", 0.0) } }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    @Synchronized fun isDismissed(row: BotDeliveryRow): Boolean = records[row.deliveryId]?.first == row.state.wire

    @Synchronized fun dismiss(row: BotDeliveryRow) {
        if (row.deliveryId.isEmpty() || records[row.deliveryId]?.first == row.state.wire) return
        records[row.deliveryId] = row.state.wire to System.currentTimeMillis() / 1000.0
        if (records.size > 256) records.entries.sortedBy { it.value.second }.take(records.size - 256).forEach { records.remove(it.key) }
        val o = JSONObject()
        records.forEach { (k, v) -> o.put(k, JSONObject().put("state", v.first).put("at", v.second)) }
        prefs.edit().putString(KEY, o.toString()).apply()
    }

    private companion object { const val KEY = "dismissed.v2" }
}
