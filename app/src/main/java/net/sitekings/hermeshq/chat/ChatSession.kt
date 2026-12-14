package net.sitekings.hermeshq.chat

import net.sitekings.hermeshq.diagnostics.PerfEvents
import net.sitekings.hermeshq.diagnostics.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.chat.attachments.AttachmentSender
import net.sitekings.hermeshq.chat.attachments.DraftAttachment
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.settleTools
import net.sitekings.hermeshq.net.AuthorityWire
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import kotlin.random.Random

/**
 * One open chat (spec 03 + 04): paints from the disk cache, reads fresh history, attaches to the live session,
 * folds the turn's events into messages, sends, queues and stops.
 *
 * All mutation happens on [scope]'s dispatcher (Main), so state needs no locking.
 */
class ChatSession(
    val storedId: String,
    val profile: String,
    val title: String,
    private val conn: GatewayConnection,
    private val cache: TranscriptCache,
    private val scope: CoroutineScope,
    /** Photos and files (spec 1x-attachments); null where attachments aren't wired (tests). */
    val attachments: AttachmentCenter? = null,
) {
    data class UiState(
        val messages: List<ChatMessage> = emptyList(),
        val loading: Boolean = true,
        val loadError: String? = null,
        val busy: Boolean = false,
        val status: String? = null,
        val olderAvailable: Boolean = false,
        val loadingOlder: Boolean = false,
        val queued: List<String> = emptyList(),
        val notice: String? = null,
        val draftReturn: String? = null,
        /** The chat's model, reasoning and approval state as Hermes last reported it (`session.info`, resume `info`). */
        val model: ChatModelState = ChatModelState(),
        /** Queued sends' own words (Edit and Send Now), index for index with [queued]. */
        val queuedText: List<String> = emptyList(),
        /** Stop held the queue: it waits for Resume (spec 3x-composer §16). */
        val queuePaused: Boolean = false,
        /** A slash row's command ("/status") by its message id; the row's text is the output. */
        val slashCommands: Map<String, String> = emptyMap(),
        /** One-shot asks a slash command makes of the screen. */
        val screenAsk: ScreenAsk? = null,
        /** A model switch in flight or just finished ("Switching to Opus 4.5…"). */
        val switchNotice: String? = null,
        /** [authority] Messages the gateway holds for after this reply (its own queue), first in line. */
        val serverQueue: List<ServerQueued> = emptyList(),
        /** [authority] The gateway's queue is held (after Stop): Resume sends it on. */
        val serverQueueHeld: Boolean = false,
    )

    /** What a typed command asks the screen to open. */
    sealed class ScreenAsk {
        data class Models(val query: String?) : ScreenAsk()
        data object Commands : ScreenAsk()
        data class NewChat(val words: String) : ScreenAsk()
    }

    private val _state = MutableStateFlow(UiState(messages = cache.read(conn.http.account.key, profile, storedId).orEmpty().map { it.settleTools() }))
    val state: StateFlow<UiState> = _state

    /** A runtime on a specific socket after its resume/activate snapshot has been applied. */
    internal class Attachment(val runtimeId: String, val socketEpoch: Int)
    private val _attachment = MutableStateFlow<Attachment?>(null)
    internal val attachment: StateFlow<Attachment?> = _attachment
    private var processRecoveryEpoch: Int? = null

    @Volatile var runtimeId: String? = null
        private set(value) {
            if (field != value) _attachment.value = null
            field = value
        }

    internal fun isAttached(value: Attachment?): Boolean = value != null && value == attachment.value &&
        value.socketEpoch == conn.socketEpoch && online

    private fun markAttached(epoch: Int) {
        val rid = runtimeId ?: return
        if (epoch == conn.socketEpoch && online) _attachment.value = Attachment(rid, epoch)
    }

    // Turn state (spec 04 §4).
    private var busy = false
    private var awaitingResponse = false
    /** [perf] When the gateway took the newest prompt, until its first reply (the log's "first reply after"). */
    @Volatile private var submittedAt: Long? = null
    private var sawAssistantPayload = false
    private var turnLive = false
    private var interrupted = false
    private var stopPending = false
    private var stopRetried = false
    private var streamId: String? = null
    private var heartbeatSettledStreamId: String? = null
    private var interimBoundaryPending = false
    private var armedAt = 0L
    private var userAnchorId: String? = null
    private var generatingTool: String? = null
    private var compacting = false
    private var thinkingLabel: String? = null
    private var streamSeq = 0
    // Socket/runtime identity alone doesn't order asynchronous snapshots against live turn events.
    private var turnRevision = 0L
    private var parked = false
    /** A send waiting for the turn to end, with its attachments (spec 1x-attachments §6.4 step 1). */
    private class Outgoing(
        var text: String, val items: List<DraftAttachment> = emptyList(), val voice: VoiceSend? = null, // [voice] voice: a memo or a spoken turn
        /** [page-talk] Sent with `display_kind: "hidden"` (no bubble), upstream `QueuedMessage.hidden`. */
        val hidden: Boolean = false,
        /** [page-talk] What the bubble (or a hidden send's queue card) shows in place of [text]. */
        val display: String? = null,
    ) {
        /** The queue card's words (upstream: a hidden send shows `display ?? "Continue toward goal"`). */
        fun label(): String = when {
            voice?.label != null -> voice.label
            hidden -> display ?: HIDDEN_QUEUE_LABEL
            display != null -> display
            else -> AttachmentSender.queueLabel(text, items)
        }
    }
    private val queue = ArrayDeque<Outgoing>()
    // /btw and /bg (SideTasks.kt): tasks out by task id, and the ids whose result already landed.
    private val sideTasks = HashMap<String, SideTask>()
    private val sideDone = HashSet<String>()
    // [authority] The server queue (upstream LiveChatSession+ServerQueue): what the gateway holds for after this reply.
    private var serverAdmissions: List<PendingAdmission> = emptyList()
    private var serverQueueHeld = false
    private var queueHoldSupported = false
    private var activeAdmissionId: String? = null
    private val steeringIds = HashSet<String>()
    private var handingOver = false
    private var refusedHandOver: Outgoing? = null
    private var stopEpoch = 0
    private var nextOffset = 0
    private var watchdog: Job? = null
    private var flushJob: Job? = null
    private val pendingDelta = StringBuilder()
    private var pendingDeltaKind: String? = null
    private val jobs = ArrayList<Job>()
    private var stopHeldUntil = 0L

    val messages: List<ChatMessage> get() = _state.value.messages

    /** This chat's key for its saved draft (ChatDrafts). */
    val draftKey: String get() = ChatDrafts.key(conn.http.account.key, profile, storedId)

    /** ⋯ › More › Files and Changes for this chat's bot. */
    fun workspace() = ChatWorkspace(conn.http, profile)

    /** Whether the gateway can be reached now (writes are off while it can't). */
    val online: Boolean get() = conn.link.value == GatewayConnection.Link.Ready

    private fun setMessages(list: List<ChatMessage>) {
        _state.value = _state.value.copy(messages = list)
    }

    private fun publish() {
        _state.value = _state.value.copy(
            busy = busy, status = statusWords(), queued = queue.map { it.label() }, // [voice] a memo's label; [page-talk] a hidden send's
            queuedText = queue.map { if (it.voice != null || it.hidden) it.label() else it.display ?: it.text }, // [voice] a memo's path is never put in the field
            queuePaused = parked && queue.isNotEmpty() && !busy,
            serverQueue = serverAdmissions.map { a ->
                ServerQueued(a.id, a.text, canSteerServerQueued(a), canDiscardServerQueued(a), a.id in steeringIds || a.steering)
            },
            serverQueueHeld = serverQueueHeld && serverAdmissions.isNotEmpty(),
        )
    }

    // ---- Open ------------------------------------------------------------------------------------------------

    fun open() {
        jobs += scope.launch { conn.events.collect { onEvent(it) } }
        val firstReady = conn.readyCount.value
        jobs += scope.launch { conn.readyCount.filter { it > firstReady }.collectLatest { rebind() } }
        jobs += scope.launch {
            val openBegan = System.nanoTime()
            val beforeHistory = messages.associateBy { it.id }
            val rest = async { runCatching { readTail(OPEN_PAGE_ROWS) } }
            val resumed = async {
                val revision = turnRevision
                runCatching { Triple(resume(deferAttachment = true), conn.socketEpoch, revision) }
            }
            val page = rest.await()
            // [perf] How long the first page took (or the error's code): no text, the chat by its tag only.
            page.onSuccess { (msgs, _) -> AppLog.trace("history") { PerfEvents.historyOpened(storedId, msgs.size, PerfEvents.ms(openBegan)) } }
            page.exceptionOrNull()?.takeIf { it !is kotlinx.coroutines.CancellationException }?.let { e ->
                AppLog.note("history", PerfEvents.historyOpened(storedId, null, PerfEvents.ms(openBegan), failure = (e as? GatewayError)?.code ?: e.javaClass.simpleName))
            }
            page.onSuccess { (msgs, p) ->
                nextOffset = p.nextOffset
                setMessages(mergeFresh(msgs, beforeHistory))
                _state.value = _state.value.copy(loading = false, loadError = null, olderAvailable = p.hasMore)
                saveCache()
            }
            val r = resumed.await()
            r.onSuccess { (snapshot, epoch, revision) ->
                if (epoch == conn.socketEpoch && online && attachment.value?.socketEpoch != epoch &&
                    snapshot.str("session_id") == runtimeId) {
                    if (revision == turnRevision) applySnapshot(snapshot)
                    markAttached(epoch)
                }
            }
            if (page.isFailure && r.isFailure && messages.isEmpty()) {
                val e = page.exceptionOrNull()
                _state.value = _state.value.copy(loading = false, loadError = (e as? GatewayError)?.friendly ?: e?.message ?: "Couldn't open this chat.")
            } else {
                _state.value = _state.value.copy(loading = false)
            }
            publish()
        }
    }

    fun close() {
        jobs.forEach { it.cancel() }
        _attachment.value = null
        watchdog?.cancel()
        saveCache()
    }

    fun retryOpen() {
        _state.value = _state.value.copy(loading = true, loadError = null)
        close(); jobs.clear(); open()
    }

    private suspend fun readTail(limit: Int, offset: Int = 0): Pair<List<ChatMessage>, HistoryPage> {
        val q = buildList {
            add("profile" to profile); add("limit" to limit.toString())
            if (offset > 0) add("offset" to offset.toString())
            add("order" to "latest"); add("include_compacted" to "true")
        }
        val body = conn.http.json("GET", "/api/sessions/${java.net.URLEncoder.encode(storedId, "UTF-8").replace("+", "%20")}/messages", q)
        val page = HistoryPage.parse(body, limit, offset)
        return SentTitles.applied(HistoryFold.fold(page.rows, offset)) to page // [presence] a titled request keeps its title
    }

    /** Older history: one page above what is shown (spec 03 §5). */
    fun loadOlder() {
        val s = _state.value
        if (!s.olderAvailable || s.loadingOlder) return
        _state.value = s.copy(loadingOlder = true)
        scope.launch {
            runCatching { readTail(FULL_PAGE_ROWS, nextOffset) }
                .onSuccess { (older, page) ->
                    nextOffset = page.nextOffset
                    val ids = messages.mapNotNull { it.rowId }.toSet()
                    val fresh = older.filter { it.rowId == null || it.rowId !in ids }
                    setMessages(fresh + messages)
                    _state.value = _state.value.copy(olderAvailable = page.hasMore && page.rows.isNotEmpty(), loadingOlder = false)
                }
                .onFailure { _state.value = _state.value.copy(loadingOlder = false) }
        }
    }

    /** Fresh rows win, but an opening page can predate messages received while it was in flight. */
    private fun mergeFresh(fresh: List<ChatMessage>, beforeHistory: Map<String, ChatMessage>? = null): List<ChatMessage> {
        val shown = messages
        if (shown.isEmpty()) return fresh
        val freshIds = fresh.map { it.id }.toSet()
        val freshRows = fresh.flatMap { listOfNotNull(it.rowId, it.reactionRow) }.toSet()
        val firstFreshRow = fresh.firstNotNullOfOrNull { it.rowId }
        val olderKept = if (firstFreshRow == null) emptyList() else shown.filter { it.rowId != null && it.rowId < firstFreshRow && it.id !in freshIds }
        val liveTail = shown.filter {
            val addedOrUpdated = beforeHistory != null && beforeHistory[it.id] != it && it !in olderKept
            ((it.rowId == null && (it.pending || busy)) || addedOrUpdated) &&
                it.id !in freshIds && (it.rowId == null || it.rowId !in freshRows) &&
                !SideTaskRow.isSideRow(it) && !isLivePluginCard(it)
        }
        return withSideRows(keepLivePluginCards(shown, olderKept + fresh + liveTail))
    }

    private fun isLivePluginCard(m: ChatMessage) = m.pluginCard != null && m.id.startsWith(PLUGIN_CARD_PREFIX)

    /**
     * [plugin-card] A card that arrived live and isn't in the page yet stays, after the message it followed (upstream
     * `LiveChatSession+Sync` against `withoutStoredPluginCards`); once stored, the stored row stands for it.
     */
    private fun keepLivePluginCards(shown: List<ChatMessage>, merged: List<ChatMessage>): List<ChatMessage> {
        if (shown.none(::isLivePluginCard)) return merged
        fun key(c: net.sitekings.hermeshq.model.PluginCard) = "${c.pluginId}\u0000${c.cardId}"
        val stored = merged.mapNotNull { m -> m.pluginCard?.takeIf { !isLivePluginCard(m) }?.let(::key) }.toSet()
        val out = merged.toMutableList()
        shown.forEachIndexed { i, card ->
            if (!isLivePluginCard(card) || key(card.pluginCard!!) in stored || out.any { it.id == card.id }) return@forEachIndexed
            val anchor = shown.subList(0, i).lastOrNull { prev -> out.any { it.id == prev.id } }
            val at = anchor?.let { a -> out.indexOfFirst { it.id == a.id } + 1 } ?: out.size
            out.add(at, card)
        }
        return out
    }

    private val sideScope: String get() = "${conn.http.account.key}|$profile|$storedId"

    /** The side results that landed in this chat this app run, each where it landed (they are never stored). */
    private fun withSideRows(list: List<ChatMessage>): List<ChatMessage> {
        val kept = sideStash[sideScope]?.toList().orEmpty().filter { r -> list.none { it.id == r.id } }
        if (kept.isEmpty()) return list
        val out = list.toMutableList()
        for (m in kept) {
            val at = m.timestamp ?: 0.0
            val i = out.indexOfFirst { (it.timestamp ?: 0.0) > at }.takeIf { it >= 0 } ?: out.size
            out.add(i, m)
        }
        return out
    }

    private fun resumeParams() = buildJsonObject {
        put("session_id", storedId); put("cols", 96); put("source", "desktop")
        put("defer_history", true); put("omit_messages", true); put("profile", profile)
    }

    /**
     * [screen] This chat's runtime id for a call made beside a send (Enable Screen Control's `file.attach`), resuming
     * the chat when it has none; [fresh]: the id went stale (4001), resume again.
     */
    suspend fun runtimeForCall(fresh: Boolean = false): String {
        if (fresh) runtimeId = null
        return runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn't attach to this chat.")
    }

    private suspend fun resume(deferAttachment: Boolean = false): JsonObject {
        val revision = turnRevision
        var r: JsonElement
        try {
            r = conn.call("session.resume", resumeParams(), RESUME_TIMEOUT)
        } catch (e: RpcTransportException) {
            r = conn.call("session.resume", resumeParams(), RESUME_TIMEOUT) // one quiet retry
        } catch (e: RpcException) {
            if (e.code == 4007 && e.message.contains("retry resume")) r = conn.call("session.resume", resumeParams(), RESUME_TIMEOUT) else throw e
        }
        val o = r.asObj() ?: JsonObject(emptyMap())
        o.str("session_id")?.let { runtimeId = it; conn.noteSessionProfile(it, profile) }
        applyModelInfo(o.obj("info"))
        if (!deferAttachment && o.str("session_id") != null && !isAttached(attachment.value)) {
            if (revision == turnRevision) applySnapshot(o)
            markAttached(conn.socketEpoch)
        }
        return o
    }

    /** One quiet, same-socket recovery for a refused process.list, never a generic passive-read resume. */
    internal suspend fun recoverProcessAttachment(refused: Attachment) {
        if (!isAttached(refused) || processRecoveryEpoch == refused.socketEpoch) return
        processRecoveryEpoch = refused.socketEpoch
        val revision = turnRevision
        val snapshot = conn.call("session.resume", resumeParams(), 15_000, expectedSocketEpoch = refused.socketEpoch).asObj() ?: return
        val rid = snapshot.str("session_id")?.takeIf { it.isNotBlank() } ?: return
        if (!isAttached(refused)) return
        if (rid != refused.runtimeId) {
            sealLive()
            settleTurnTools()
        }
        runtimeId = rid
        conn.noteSessionProfile(rid, profile)
        applyModelInfo(snapshot.obj("info"))
        if (revision == turnRevision) applySnapshot(snapshot)
        markAttached(refused.socketEpoch)
    }

    /** Applies a resume/activate snapshot: running flag and the in-flight turn (spec 04 §7.3–7.4). */
    private fun applySnapshot(o: JsonObject) {
        val running = snapshotRunning(o)
        val inflight = o.obj("inflight")
        if (inflight != null && !interrupted) {
            val list = messages.toMutableList()
            val user = inflight.str("user")
            if (!user.isNullOrBlank()) {
                val lastUser = list.lastOrNull { it.role == Role.USER }?.text
                if (lastUser == null || AttachmentHydration.displayKey(lastUser) != AttachmentHydration.displayKey(user)) {
                    val id = "user-inflight-$runtimeId"
                    if (list.none { it.id == id }) list += ChatMessage(id, Role.USER, listOf(Part.Text(user)), now())
                }
                userAnchorId = list.lastOrNull { it.role == Role.USER }?.id
            }
            val assistant = inflight.str("assistant")
            val live = streamId?.let { id -> list.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
            if (live == null && !assistant.isNullOrEmpty()) {
                val id = "assistant-stream-$runtimeId"
                val idx = list.indexOfFirst { it.id == id }
                val msg = ChatMessage(id, Role.ASSISTANT, listOf(Part.Text(assistant, open = true)), now(), pending = true)
                if (idx >= 0) list[idx] = msg else list += msg
                streamId = id
                sawAssistantPayload = true
            }
            setMessages(list)
        }
        o.obj("queued")?.str("user")?.takeIf { it.isNotBlank() }?.let { q ->
            val id = "user-queued-$runtimeId"
            if (messages.none { it.id == id }) setMessages(messages + ChatMessage(id, Role.USER, listOf(Part.Text(q)), now(), pending = true))
        }
        applyServerQueue(o)
        if (running == true && !interrupted) {
            busy = true; turnLive = true; awaitingResponse = !sawAssistantPayload
            armWatchdog()
        } else if (running == false && busy && (turnLive || !awaitingResponse)) {
            // A tool-only turn can still be awaiting its first text. Respect explicit idle for a known
            // live turn without cancelling an optimistic send that hasn't started yet.
            heartbeatSettledStreamId = streamId
            settleQuietly()
            drainSoon()
        }
        publish()
    }

    private fun snapshotRunning(o: JsonObject): Boolean? = o.bool("running") ?: o.obj("info")?.bool("running")

    /** After a reconnect: re-attach (warm activate, else cold resume). Without it no live events arrive. */
    private suspend fun rebind() {
        if (isAttached(attachment.value)) return
        _attachment.value = null
        val epoch = conn.socketEpoch
        val rid = runtimeId
        val revision = turnRevision
        val snap = runCatching {
            if (rid != null) {
                try {
                    val active = conn.call("session.activate", buildJsonObject {
                        put("session_id", rid); put("cols", 96); put("omit_messages", true); put("profile", profile)
                    }, 30_000).asObj()
                    if (epoch != conn.socketEpoch || rid != runtimeId) return
                    active?.str("session_id")?.takeIf { it.isNotBlank() && it != rid }?.let {
                        runtimeId = it
                        conn.noteSessionProfile(it, profile)
                    }
                    active
                } catch (e: RpcException) {
                    if (e.code != 4001 && e.code != 4007) throw e
                    if (epoch != conn.socketEpoch || rid != runtimeId) return
                    runtimeId = null
                    resume(deferAttachment = true)
                }
            } else resume(deferAttachment = true)
        }.getOrNull() ?: return
        if (epoch != conn.socketEpoch || !online || (snap.str("session_id") ?: rid) != runtimeId) return
        if (rid != null && rid != runtimeId) {
            sealLive()
            settleTurnTools()
        }
        if (revision == turnRevision) applySnapshot(snap)
        markAttached(epoch)
        if (snapshotRunning(snap) != true) refreshTail()
    }

    /** Re-reads the newest page and merges it (turn end without a reply, replay truncated, reconnect). */
    fun refreshTail() {
        scope.launch {
            val revision = turnRevision
            runCatching { readTail(OPEN_PAGE_ROWS) }.onSuccess { (msgs, p) ->
                if (busy || revision != turnRevision) return@onSuccess
                if (wholeReloadOwed) {
                    // A rewind rewrote the stored rows: the page replaces the transcript whole.
                    wholeReloadOwed = false
                    nextOffset = p.nextOffset
                    setMessages(withSideRows(msgs + messages.filter { it.id.startsWith(SLASH_PREFIX) && (it.timestamp ?: 0.0) > (msgs.lastOrNull()?.timestamp ?: 0.0) }))
                    _state.value = _state.value.copy(olderAvailable = p.hasMore)
                    saveCache()
                    return@onSuccess
                }
                setMessages(mergeFresh(msgs))
                if (nextOffset < p.nextOffset) nextOffset = p.nextOffset
                saveCache()
            }
        }
    }

    // ---- Send ------------------------------------------------------------------------------------------------

    /** The tray key of this chat in [attachments]. */
    val attachmentScope: String get() = "$profile/$storedId"

    fun send(text: String, items: List<DraftAttachment> = emptyList(), mode: SendMode = SendMode.AUTO) {
        val t = text.trim()
        if (t.isEmpty() && items.isEmpty()) return
        // [presence] A titled request whose title came back to the field (a refused send, or its queue row taken out to
        // edit) and is sent again goes out as the request it stands for, in the main bot's chat only.
        if (items.isEmpty() && profile == "default") SentTitles.prompt(forTitle = t)?.let { send(it, display = t); return }
        // A typed "/command" runs here instead of prompt.submit (spec 1x-menus §8).
        if (items.isEmpty() && mode != SendMode.QUEUE && SlashCatalog.matches(t)) { runSlash(t); return }
        if (busy || System.currentTimeMillis() < stopHeldUntil || (mode == SendMode.QUEUE && busy)) {
            parked = false
            // Attachments never steer a running turn: they wait in the local queue and attach after it ends.
            if (mode != SendMode.QUEUE && items.isEmpty() && busy && runtimeId != null && !interrupted) { redirect(t); return }
            queue.addLast(Outgoing(t, items)); publish(); handOverQueueHead(); return
        }
        if (parked && queue.isNotEmpty()) parked = false
        submit(t, queued = false, items)
    }

    /** [presence] The words each queued send will send (not the titles the queue shows). */
    val queuedPrompts: List<String> get() = queue.map { it.text }

    /**
     * [page-talk] A message whose bubble shows [display] while the bot gets [text] (upstream `send(_:display:)`): a
     * comment on a page. Queued behind a running reply as typed words are (never steered into it).
     */
    fun send(text: String, display: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (busy || System.currentTimeMillis() < stopHeldUntil) {
            parked = false
            queue.addLast(Outgoing(t, display = display)); publish(); return
        }
        if (parked && queue.isNotEmpty()) parked = false
        submit(t, queued = false, display = display)
    }

    /**
     * [page-talk] A turn with no bubble (upstream `sendHidden`, the gateway's `prompt.submit … display_kind: "hidden"`):
     * a page's `window.hermes.send`, the first run's greeting. The reply arrives as a turn another device started; the
     * stored row is hidden from every transcript (HistoryFold drops `display_kind: "hidden"`). Queued behind a running
     * reply or a waiting queue.
     */
    fun sendHidden(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (busy || (queue.isNotEmpty() && !parked)) {
            queue.addLast(Outgoing(t, hidden = true)); publish(); return
        }
        submitHidden(t, queued = false)
    }

    private fun submitHidden(text: String, queued: Boolean) {
        // A hidden send starts a new turn even before the gateway emits a live event.
        turnRevision++
        heartbeatSettledStreamId = null
        sealLive()
        interrupted = false; stopPending = false; stopRetried = false
        busy = true; awaitingResponse = true; streamId = null; sawAssistantPayload = false; turnLive = false
        // No prompt row: the turn starts after the message that was newest when it went out.
        armedAt = System.currentTimeMillis(); userAnchorId = messages.lastOrNull()?.id
        publish()
        armWatchdog()
        val epoch = stopEpoch
        scope.launch {
            try {
                val rid = runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn't attach to this chat.")
                if (stopEpoch != epoch) { busy = false; awaitingResponse = false; watchdog?.cancel(); publish(); return@launch }
                submitWithRetry(runtimeId ?: rid, text, queued, buildJsonObject { put("display_kind", HIDDEN_KIND) })
            } catch (e: RpcTransportException) {
                // It may have gone out: Hermes runs it anyway (never resend).
            } catch (e: Exception) {
                if (!turnLive && !sawAssistantPayload && stopEpoch == epoch) { busy = false; awaitingResponse = false; watchdog?.cancel() }
                val msg = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn't send."
                _state.value = _state.value.copy(notice = "Couldn't send: $msg")
                publish()
            }
        }
    }

    // ---- [voice] Voice memos and spoken turns (voice/MemoSender.kt, voice/Talk.kt) -----------------------------------

    /**
     * A voice send. [shown] is the optimistic bubble (a memo's `MEDIA:"<local path>"`, or a spoken turn's words).
     * [prepare] runs before the prompt with a runtime-id getter (`true` = resume first) and returns the prompt text (a
     * memo's upload, attach and transcription, 1x-voice §4.2); null sends [shown] as it is. [interrupted]: the person
     * talked over the last reply (3x-talk §3.6). [onDone] gets null once the prompt went out (or is unconfirmed), else
     * the failure; a voice send is never handed back as typed text.
     */
    class VoiceSend(
        val shown: String,
        val spoken: Boolean = false,
        val interrupted: Boolean = false,
        val prepare: (suspend (runtime: suspend (Boolean) -> String) -> String)? = null,
        val onDone: (Throwable?) -> Unit = {},
        /** The queue card's words ("Voice Memo 0:12 · …"). */
        val label: String? = null,
        /**
         * [live voice] A live voice's delegation: the prompt carries `surface: voice-live` and this spoken exchange as
         * `voice_context` (model input only, docs/spec/3x-gpt-live.md §3.4). While a reply runs it is steered into it.
         */
        val voiceContext: String? = null,
    )

    /** The connection this chat talks over (voice calls: memo upload, transcription, speech). */
    val voiceConnection: GatewayConnection get() = conn

    /** A voice memo or a spoken turn: queued while a reply runs, as typed text is (a spoken turn skips the stop hold). */
    fun sendVoice(v: VoiceSend) {
        // [live voice] A request made while the reply runs goes into it, as typed words do: stopping it threw away the
        // work under way.
        if (v.voiceContext != null && busy && runtimeId != null && !interrupted) { redirect(v.shown); v.onDone(null); return }
        if (busy || (!v.spoken && System.currentTimeMillis() < stopHeldUntil)) {
            parked = false
            queue.addLast(Outgoing(v.shown, voice = v)); publish(); return
        }
        if (parked && queue.isNotEmpty()) parked = false
        submit(v.shown, queued = false, voice = v)
    }
    // ---- [/voice] ------------------------------------------------------------------------------------------------

    private fun submit(text: String, queued: Boolean, items: List<DraftAttachment> = emptyList(), rewind: Rewind? = null, voice: VoiceSend? = null, display: String? = null) { // [voice] voice; [page-talk] display
        turnRevision++
        heartbeatSettledStreamId = null
        val localId = "user-${System.currentTimeMillis()}-${Random.nextInt(0, 999_999)}"
        sealLive()
        val shown = display ?: if (items.isEmpty()) text else AttachmentSender.bubbleText(text, items)
        setMessages(messages + ChatMessage(
            localId, Role.USER, if (shown.isBlank()) emptyList() else listOf(Part.Text(shown, now())), now(),
            localAttachments = items.map { it.asMessageAttachment() },
        ))
        interrupted = false; stopPending = false; stopRetried = false
        busy = true; awaitingResponse = true; streamId = null; sawAssistantPayload = false; turnLive = false
        armedAt = System.currentTimeMillis(); userAnchorId = localId
        publish()
        if (items.isEmpty() && voice?.prepare == null) armWatchdog() // with attachments or a memo [voice], armed once they are attached (uploads can take a while)
        val epoch = stopEpoch
        val center = attachments
        var sent: AttachmentCenter.AttachedSend? = null
        scope.launch {
            try {
                val rid = runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn't attach to this chat.")
                var promptText = text
                // [voice] A memo stages, attaches and transcribes first; the bubble then shows the prompt (1x-voice §4.2).
                voice?.prepare?.let { prepare ->
                    promptText = prepare { force ->
                        if (force) runtimeId = null
                        runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn't attach to this chat.")
                    }
                    if (stopEpoch != epoch) {
                        setMessages(messages.filter { it.id != localId })
                        busy = false; awaitingResponse = false; publish()
                        voice.onDone(java.util.concurrent.CancellationException("Stopped before sending"))
                        return@launch
                    }
                    setMessages(messages.map { if (it.id == localId) it.copy(parts = listOf(Part.Text(promptText, now()))) else it })
                    armWatchdog()
                }
                if (items.isNotEmpty()) {
                    if (center == null) throw GatewayError("gateway-error", "Attachments aren't available here.")
                    val runtime: suspend (Boolean) -> String = { force ->
                        if (force) runtimeId = null
                        runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn't attach to this chat.")
                    }
                    when (val p = center.attachForSend(items, profile, runtime) { stopEpoch != epoch }) {
                        is AttachmentCenter.Prepared.Ready -> {
                            sent = p.sent
                            promptText = AttachmentSender.promptText(text, p.sent.fileRefs, p.sent.photos.isNotEmpty())
                        }
                        is AttachmentCenter.Prepared.Refused -> throw GatewayError("attach-refused", p.reason)
                        AttachmentCenter.Prepared.Stopped -> {
                            setMessages(messages.filter { it.id != localId })
                            center.restore(attachmentScope, items)
                            _state.value = _state.value.copy(notice = "Stopped before sending", draftReturn = text.ifBlank { null })
                            return@launch
                        }
                    }
                    if (stopEpoch != epoch) {
                        sent?.let { center.detach(it, runtimeId, profile) }
                        setMessages(messages.filter { it.id != localId })
                        center.restore(attachmentScope, items)
                        _state.value = _state.value.copy(notice = "Stopped before sending", draftReturn = text.ifBlank { null })
                        return@launch
                    }
                    armWatchdog()
                }
                val extra = if (voice != null && (voice.interrupted || voice.voiceContext != null)) buildJsonObject {
                    rewind?.params?.forEach { (k, v) -> put(k, v) }
                    if (voice.interrupted) put("interrupted", true) // [voice] 3x-talk §3.6
                    voice.voiceContext?.let { put("surface", "voice-live"); put("voice_context", net.sitekings.hermeshq.voice.LiveVoiceWire.voiceContext(it)) } // [live voice]
                } else rewind?.params
                val result = submitWithRetry(runtimeId ?: rid, promptText, queued, extra) { newRid ->
                    val s = sent ?: return@submitWithRetry
                    center?.reattachPhotos(s, newRid, profile)?.let { reason -> throw GatewayError("attach-refused", reason) }
                }
                if (rewind != null) rewindAccepted(result)
                result.asObj()?.long("user_row_id")?.let { row ->
                    setMessages(messages.map { if (it.id == localId) it.copy(rowId = row) else it })
                }
                sent?.let { s ->
                    center?.finish(s, items, profile)
                    setMessages(messages.map { if (it.id == localId) it.copy(attachmentRefs = s.refs, localAttachments = emptyList()) else it })
                }
                voice?.onDone?.invoke(null) // [voice]
            } catch (e: RpcTransportException) {
                // Never auto-resend: the turn may be running. Mark the bubble and let the person check.
                setMessages(messages.map { if (it.id == localId) it.copy(unconfirmed = true) else it })
                _state.value = _state.value.copy(notice = "Delivery unconfirmed. Check the chat before sending again.")
                voice?.onDone?.invoke(null) // [voice]
            } catch (e: Exception) {
                val msg = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn't send."
                if (rewind != null) {
                    // The rewind was refused: the transcript as it was, and the reason (nothing comes back to the field).
                    setMessages(rewind.snapshot)
                    busy = false; awaitingResponse = false; watchdog?.cancel()
                    _state.value = _state.value.copy(notice = "Couldn’t change the chat: $msg")
                    publish()
                    return@launch
                }
                setMessages(messages.filter { it.id != localId })
                busy = false; awaitingResponse = false; watchdog?.cancel()
                sent?.let { center?.detach(it, runtimeId, profile) }
                center?.restore(attachmentScope, items)
                // [cards] A card's answer never comes back to the field as wire words: the card is live again, so the
                // way to try again is the card.
                if (net.sitekings.hermeshq.chat.cards.CardWire.isAnswer(text)) _state.value = _state.value.copy(notice = net.sitekings.hermeshq.chat.cards.CardWire.refusedNotice(msg), draftReturn = null)
                else _state.value = _state.value.copy(notice = "Couldn't send: $msg", draftReturn = if (voice != null) null else text.ifBlank { null }) // [voice] never hand a memo path back as text
                voice?.onDone?.invoke(e) // [voice]
                publish()
            }
        }
    }

    private suspend fun submitWithRetry(
        rid0: String, text: String, queued: Boolean, extra: JsonObject? = null,
        afterResume: suspend (String) -> Unit = {},
    ): JsonElement {
        var rid = rid0
        var resumed = false
        val busyDeadline = System.currentTimeMillis() + 6_000
        val submissionId = AuthorityWire.newSubmissionId() // [authority] one per send, kept through retries; stripped on a plain sidecar
        while (true) {
            val params = buildJsonObject {
                put("session_id", rid); put("text", text); put("profile", profile); put("submission_id", submissionId)
                if (queued) put("queued", true)
                extra?.forEach { (k, v) -> put(k, v) }
            }
            val sendBegan = System.nanoTime()
            try {
                return conn.call("prompt.submit", params, 1_800_000).also {
                    submittedAt = System.nanoTime()
                    AppLog.trace("send") { PerfEvents.sendAnswered(rid, PerfEvents.ms(sendBegan), queued) }
                }
            } catch (e: RpcException) {
                AppLog.note("send", PerfEvents.sendAnswered(rid, PerfEvents.ms(sendBegan), queued, failure = "rpc-${e.code}"))
                when {
                    (e.code == 4001 || (e.code == 4007 && e.message.contains("retry resume"))) && !resumed -> {
                        resumed = true; runtimeId = null
                        rid = resume().str("session_id") ?: throw e
                        afterResume(rid)
                    }
                    e.code == 4009 && System.currentTimeMillis() < busyDeadline -> delay(150)
                    else -> throw GatewayError("rpc-${e.code}", e.message)
                }
            }
        }
    }

    /** Text typed while a reply runs steers it (spec 04 §6); a refusal falls back to the local queue. */
    private fun redirect(text: String) {
        val rid = runtimeId ?: run { queue.addLast(Outgoing(text)); publish(); return }
        val id = "user-steer-${System.currentTimeMillis()}"
        sealLive()
        setMessages(messages + ChatMessage(id, Role.USER, listOf(Part.Text(text, now())), now()))
        scope.launch {
            val status = runCatching {
                conn.call("session.redirect", buildJsonObject { put("session_id", rid); put("text", text); put("profile", profile) }).asObj()?.str("status")
            }.getOrNull()
            when (status) {
                "redirected", "queued" -> Unit
                else -> {
                    setMessages(messages.filter { it.id != id })
                    queue.addLast(Outgoing(text)); publish()
                }
            }
        }
    }

    fun removeQueued(index: Int) {
        if (index in queue.indices) {
            val o = queue.removeAt(index)
            attachments?.restore(attachmentScope, o.items)
            o.voice?.onDone?.invoke(java.util.concurrent.CancellationException("Removed")) // [voice] a removed memo returns as its draft
            publish()
        }
    }

    /** Your unconfirmed send, sent once more as a new message; its old bubble goes (hold menu › Send Again). */
    fun sendAgain(id: String) {
        val m = messages.firstOrNull { it.id == id && it.role == Role.USER && it.unconfirmed } ?: return
        setMessages(messages.filter { it.id != id })
        saveCache()
        send(m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text })
    }

    /** Drops your unconfirmed send from the screen (hold menu › Delete). */
    fun deleteUnconfirmed(id: String) {
        if (messages.none { it.id == id && it.role == Role.USER && it.unconfirmed }) return
        setMessages(messages.filter { it.id != id })
        saveCache()
    }

    private fun drainQueue() {
        if (busy || parked || queue.isEmpty()) return
        val o = queue.removeFirst()
        if (o.hidden) submitHidden(o.text, queued = true)
        else submit(o.text, queued = true, o.items, voice = o.voice, display = o.display) // [voice] o.voice
    }

    // ---- Stop ------------------------------------------------------------------------------------------------

    fun stop() {
        turnRevision++
        stopEpoch++
        parked = true
        sealLive()
        settleTurnTools(stopped = true)
        busy = false; awaitingResponse = false; streamId = null; interrupted = true; turnLive = false
        stopHeldUntil = System.currentTimeMillis() + 6_000
        watchdog?.cancel()
        publish()
        if (queueHoldSupported && serverAdmissions.isNotEmpty()) serverQueueHeld = true
        publish()
        val rid = runtimeId ?: return
        scope.launch { interrupt(rid) }
    }

    private suspend fun interrupt(rid: String) {
        try {
            // [authority] Stop holds the gateway's queue (Resume sends it on); the plain sidecar never sees the key.
            conn.call("session.interrupt", buildJsonObject { put("session_id", rid); put("profile", profile); if (queueHoldSupported) put("hold_queue", true) }, 40_000)
        } catch (e: RpcException) {
            if (e.code == 5032) stopPending = true
            else if (e.code == 4001 || e.code == 4007) {
                runtimeId = null
                val snap = runCatching { resume() }.getOrNull()
                if (snap?.bool("running") == true) snap.str("session_id")?.let { runCatching { conn.call("session.interrupt", buildJsonObject { put("session_id", it); put("profile", profile) }, 40_000) } }
            }
        } catch (e: RpcTransportException) {
            stopPending = true
        }
    }

    // ---- Events ----------------------------------------------------------------------------------------------

    /** Tests: an event as if the socket had delivered it. */
    @androidx.annotation.VisibleForTesting
    internal fun deliverForTests(e: GatewayEvent) = onEvent(e)

    private fun onEvent(e: GatewayEvent) {
        val rid = runtimeId
        if (e.type == "session.reclaimed") {
            if (e.payload.str("session_id") == rid) runtimeId = null
            return
        }
        if (e.type == "session.title") return
        if (e.type == "session.replay.truncated" && e.sessionId == rid) { refreshTail(); return }
        SideTaskKind.ofEvent(e.type)?.let { sideTaskFinished(it, e); return } // /btw, /bg: by task id, beside the turn
        if (rid == null || e.sessionId != rid) return
        when (e.type) {
            "message.start", "message.delta", "message.interim", "message.complete", "reasoning.delta", "reasoning.available",
            "thinking.delta", "tool.generating", "tool.start", "tool.complete", "error" -> turnRevision++
            "session.info" -> if (e.payload.bool("running") == true || busy || interrupted ||
                e.payload["pending"] != null || e.payload["queue_held"] != null) turnRevision++
        }
        if (conn.sessionAuthority && consumeQueueEvent(e)) return
        if (busy && turnLive) armWatchdog()
        when (e.type) {
            "message.start" -> onStart()
            "message.delta" -> onDelta("text", e.payload.str("text") ?: "")
            "reasoning.delta" -> onDelta("reasoning", e.payload.str("text") ?: "")
            "reasoning.available" -> onReasoningAvailable(e.payload.str("text") ?: "")
            "thinking.delta" -> { thinkingLabel = e.payload.str("text")?.trim()?.take(80); publish() }
            "tool.generating" -> { generatingTool = e.payload.str("name"); publish() }
            "tool.start" -> onToolStart(e.payload)
            "tool.complete" -> onToolComplete(e.payload)
            "tool.output_risk" -> onToolOutputRisk(e.payload)
            "plugin.card" -> onPluginCard(e.payload)
            "message.interim" -> onInterim(e.payload)
            "message.complete" -> onComplete(e.payload)
            "session.info" -> onInfo(e.payload)
            "status.update" -> onStatus(e.payload)
            "error" -> onError(e.payload)
            // Hydration failed and the gateway discarded this runtime: the next send resumes (03 §3.1.2, iOS).
            "session.resume_progress" -> if (e.payload.str("status") == "failed") runtimeId = null
        }
    }

    /** [output-risk] A risk notice for a running or just-finished step (`tool.output_risk {tool_id, risk, redacted}`). */
    private fun onToolOutputRisk(p: JsonObject) {
        val id = p.str("tool_id")?.takeIf { it.isNotEmpty() } ?: return
        val risk = p.str("risk")?.takeIf { it.isNotEmpty() } ?: return
        flushDeltas()
        val summary = if (p.bool("redacted") == true) "Output redacted ($risk)" else "Output risk: $risk"
        val list = messages.toMutableList()
        for (i in list.indices.reversed()) {
            val m = list[i]
            if (m.role != Role.ASSISTANT) continue
            val pi = m.parts.indexOfLast { it is Part.Tool && it.toolCallId == id }
            if (pi < 0) continue
            val t = m.parts[pi] as Part.Tool
            val note = t.outputRisk?.takeIf { it.isNotBlank() }?.let { if (summary in it) it else "$it · $summary" } ?: summary
            list[i] = m.copy(parts = m.parts.toMutableList().also { it[pi] = t.copy(outputRisk = note) })
            setMessages(list)
            publish()
            return
        }
    }

    /** [plugin-card] A display-only card a plugin posted while the reply runs (`ctx.post_card` → `plugin.card`). */
    private fun onPluginCard(p: JsonObject) {
        flushDeltas()
        val text = HistoryFold.textFromUnknown(p["text"]).trim()
        val card = net.sitekings.hermeshq.model.PluginCard.parse(p) ?: return
        if (text.isEmpty()) return
        val id = "$PLUGIN_CARD_PREFIX${card.pluginId}-${card.cardId}"
        if (messages.any { it.id == id || (it.pluginCard?.pluginId == card.pluginId && it.pluginCard.cardId == card.cardId) }) return
        setMessages(messages + ChatMessage(id, Role.SYSTEM, listOf(Part.Text(text)), now(), serverRowSpan = 0, systemNotice = true, pluginCard = card))
    }

    private fun onStart() {
        if (interrupted) {
            if (stopPending && !stopRetried) { stopRetried = true; runtimeId?.let { scope.launch { interrupt(it) } } }
            return
        }
        if (!turnLive) { pendingDelta.clear(); pendingDeltaKind = null; heartbeatSettledStreamId = null }
        busy = true; awaitingResponse = true; sawAssistantPayload = false; interimBoundaryPending = false; turnLive = true
        generatingTool = null
        if (armedAt == 0L) armedAt = System.currentTimeMillis()
        armWatchdog(); publish()
        handOverQueueHead()
    }

    private fun onDelta(kind: String, text: String) {
        if (interrupted || text.isEmpty()) return
        if (pendingDeltaKind != null && pendingDeltaKind != kind) flushDeltas()
        pendingDeltaKind = kind
        pendingDelta.append(text)
        if (flushJob?.isActive != true) flushJob = scope.launch { delay(33); flushDeltas() }
    }

    private fun flushDeltas() {
        flushJob?.cancel(); flushJob = null
        val kind = pendingDeltaKind ?: return
        val text = pendingDelta.toString()
        pendingDelta.clear(); pendingDeltaKind = null
        if (interrupted || text.isEmpty()) return
        busy = true; turnLive = true
        generatingTool = null; thinkingLabel = null
        updateLive { parts ->
            val last = parts.lastOrNull()
            when {
                kind == "text" && last is Part.Text && last.open -> parts.dropLast(1) + last.copy(text = last.text + text)
                kind == "reasoning" && last is Part.Reasoning && last.open -> parts.dropLast(1) + last.copy(text = last.text + text)
                else -> closeOpen(parts) + if (kind == "text") Part.Text(text, now(), open = true) else Part.Reasoning(text, open = true)
            }
        }
        if (!sawAssistantPayload) submittedAt?.let { at ->
            submittedAt = null
            AppLog.trace("turn") { PerfEvents.firstReply(runtimeId, PerfEvents.ms(at)) }
        }
        sawAssistantPayload = true; awaitingResponse = false
        publish()
    }

    private fun closeOpen(parts: List<Part>): List<Part> = parts.map {
        when (it) {
            is Part.Text -> if (it.open) it.copy(open = false) else it
            is Part.Reasoning -> if (it.open) it.copy(open = false) else it
            else -> it
        }
    }

    /** Applies [change] to the live bubble, creating one at the newest end if none. */
    private fun updateLive(change: (List<Part>) -> List<Part>) {
        val list = messages.toMutableList()
        var idx = streamId?.let { id -> list.indexOfFirst { it.id == id } } ?: -1
        if (idx < 0) {
            val id = "assistant-stream-${++streamSeq}-${System.currentTimeMillis()}"
            list += ChatMessage(id, Role.ASSISTANT, emptyList(), now(), pending = true)
            idx = list.lastIndex
            streamId = id
            interimBoundaryPending = false
        }
        val m = list[idx]
        list[idx] = m.copy(parts = change(m.parts))
        setMessages(list)
    }

    private fun onReasoningAvailable(text: String) {
        if (interrupted || text.isBlank()) return
        flushDeltas()
        updateLive { parts ->
            if (parts.any { it is Part.Text }) parts
            else parts.filter { it !is Part.Reasoning } + Part.Reasoning(text)
        }
        publish()
    }

    private fun onToolStart(p: JsonObject) {
        if (interrupted) return
        flushDeltas()
        val id = p.str("tool_id") ?: return
        val name = p.str("name") ?: "tool"
        val args = p["args"]
        val tool = Part.Tool(id, name, argsText = p.str("args_text") ?: args?.toString() ?: (p.str("context") ?: ""), args = args, startedAt = now())
        if (!upsertTool(id) { it?.copy(result = null, completedAt = null, unavailable = false) ?: tool }) {
            updateLive { parts -> closeOpen(parts) + tool }
        }
        generatingTool = null
        busy = true; turnLive = true
        publish()
    }

    private fun onToolComplete(p: JsonObject) {
        if (interrupted) return
        flushDeltas()
        val id = p.str("tool_id") ?: return
        val result = HistoryFold.parseResult(p["result"]) ?: JsonPrimitive("")
        val isError = p["error"].let { it != null && it.asStr() != "" && it.asStr() != "false" } || HistoryFold.failed(result)
        val done: (Part.Tool?) -> Part.Tool = { t ->
            (t ?: Part.Tool(id, p.str("name") ?: "tool", args = p["args"], argsText = p["args"]?.toString() ?: "")).copy(
                result = result, completedAt = now(), isError = isError, unavailable = false,
                durationS = p.double("duration_s"), inlineDiff = p.str("inline_diff"),
            )
        }
        if (!upsertTool(id, done)) updateLive { parts -> closeOpen(parts) + done(null) }
        publish()
    }

    /** Updates the tool part with [id] in whichever bubble owns it. */
    private fun upsertTool(id: String, change: (Part.Tool?) -> Part.Tool): Boolean {
        val list = messages.toMutableList()
        for (i in list.indices.reversed()) {
            val m = list[i]
            val pi = m.parts.indexOfFirst { it is Part.Tool && it.toolCallId == id }
            if (pi >= 0) {
                val parts = m.parts.toMutableList()
                parts[pi] = change(parts[pi] as Part.Tool)
                list[i] = m.copy(parts = parts)
                setMessages(list)
                return true
            }
        }
        return false
    }

    private fun onInterim(p: JsonObject) {
        if (interrupted) return
        flushDeltas()
        val text = p.str("text")?.trim() ?: return
        val id = streamId
        if (id != null && messages.any { it.id == id }) {
            setMessages(messages.map { m ->
                if (m.id != id) m else m.copy(parts = replaceTrailingText(m.parts, text), interim = true, pending = false)
            })
        } else if (text.isNotEmpty() && messages.lastOrNull { it.role == Role.ASSISTANT }?.text?.trim() != text) {
            setMessages(messages + ChatMessage("assistant-interim-${System.currentTimeMillis()}", Role.ASSISTANT, listOf(Part.Text(text, now())), now(), interim = true))
        }
        streamId = null; interimBoundaryPending = true
        publish()
    }

    /** Replace only the text after the last tool part; empty text never wipes what streamed. */
    private fun replaceTrailingText(parts: List<Part>, finalText: String): List<Part> {
        val closed = closeOpen(parts)
        if (finalText.isEmpty()) return closed
        val streamed = closed.filterIsInstance<Part.Text>().joinToString("") { it.text }
        if (norm(streamed) == norm(finalText)) return closed
        val lastTool = closed.indexOfLast { it is Part.Tool }
        val head = closed.subList(0, lastTool + 1).toMutableList()
        val before = head.filterIsInstance<Part.Text>().joinToString("") { it.text }
        var tail = finalText
        if (before.isNotEmpty() && tail.startsWith(before)) tail = tail.removePrefix(before).trimStart()
        val reasoningTail = closed.drop(lastTool + 1).filterIsInstance<Part.Reasoning>()
        return head + reasoningTail + if (tail.isNotEmpty()) listOf(Part.Text(tail, now())) else emptyList()
    }

    private fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun onComplete(p: JsonObject) {
        flushDeltas()
        val status = p.str("status")
        val finalText = completeText(p).trim().let { if (status == "interrupted" && it.startsWith("Operation interrupted:")) "" else it }
        if (interrupted) {
            if (stopPending && status != "interrupted" && status != "error") {
                // The stop didn't land: never drop a completed reply.
                interrupted = false
                _state.value = _state.value.copy(notice = "Couldn't stop — Hermes finished the reply.")
            } else {
                if (finalText.isNotEmpty()) extendStopped(finalText)
                settleFlags(); drainSoon(); return
            }
        }
        val list = messages.toMutableList()
        val anchor = userAnchorId?.let { id -> list.indexOfFirst { it.id == id } } ?: -1
        val rowId = p.obj("persisted_turn")?.long("final_assistant_row_id") ?: p.long("row_id")
        // An idle recovery may already have read the final row before its completion frame arrived.
        val fromHistory = rowId != null && list.any { it.role == Role.ASSISTANT && (it.rowId == rowId || it.reactionRow == rowId) }
        var target = (streamId ?: heartbeatSettledStreamId)?.let { id -> list.indexOfFirst { it.id == id } }?.takeIf { it > anchor } ?: -1
        heartbeatSettledStreamId = null
        if (target < 0 && !fromHistory) {
            val lastA = list.indexOfLast { it.role == Role.ASSISTANT }
            if (lastA > anchor && lastA >= 0 && (list[lastA].pending || (list[lastA].interim && finalText.startsWith(list[lastA].text.take(40))))) target = lastA
        }
        val error = if (status == "error") (p.str("error") ?: finalText.ifEmpty { "This turn failed." }) else null
        val partial = p.bool("partial") == true
        if (target >= 0) {
            val m = list[target]
            val parts = if (error != null && !partial) m.parts.filter { it !is Part.Text } else replaceTrailingText(m.parts, if (error != null) "" else finalText)
            list[target] = m.copy(parts = parts, pending = false, interim = false, error = error, rowId = rowId ?: m.rowId)
        } else if (!fromHistory && (finalText.isNotEmpty() || error != null)) {
            list += ChatMessage(
                "assistant-${System.currentTimeMillis()}", Role.ASSISTANT,
                if (error != null && !partial) emptyList() else listOf(Part.Text(finalText, now())),
                now(), rowId = rowId, error = error,
            )
        }
        setMessages(list.filter { !(it.role == Role.ASSISTANT && it.parts.isEmpty() && it.error == null) })
        p.str("warning")?.let { _state.value = _state.value.copy(notice = it) }
        val noPayload = !sawAssistantPayload && finalText.isEmpty() && error == null
        settleFlags(stopped = status == "interrupted")
        saveCache()
        if (noPayload || wholeReloadOwed) refreshTail()
        drainSoon()
    }

    private fun completeText(p: JsonObject): String = when (val t = p["text"]) {
        is JsonPrimitive -> t.asStr() ?: ""
        null -> ""
        else -> HistoryFold.textFromUnknown(t)
    }

    private fun extendStopped(finalText: String) {
        val idx = messages.indexOfLast { it.role == Role.ASSISTANT }
        if (idx < 0) return
        val m = messages[idx]
        if (finalText.length > m.text.length && finalText.startsWith(m.text)) {
            val list = messages.toMutableList()
            list[idx] = m.copy(parts = replaceTrailingText(m.parts, finalText))
            setMessages(list)
        }
    }

    // Steer and interim close a bubble, not its tools. End unfinished steps in every affected bubble.
    private fun settleTurnTools(stopped: Boolean = false) {
        if (messages.any { m -> m.parts.any { it is Part.Tool && it.running } }) {
            setMessages(messages.map { it.settleTools(stopped) })
        }
    }

    private fun settleFlags(stopped: Boolean = false, cancelWatchdog: Boolean = true) {
        settleTurnTools(stopped)
        busy = false; awaitingResponse = false; streamId = null; interimBoundaryPending = false; turnLive = false
        stopPending = false; generatingTool = null; thinkingLabel = null; compacting = false; armedAt = 0L
        if (cancelWatchdog) watchdog?.cancel()
        publish()
    }

    private fun drainSoon() {
        scope.launch { delay(QUEUE_DRAIN_FALLBACK); drainQueue() }
    }

    private fun onInfo(p: JsonObject) {
        applyServerQueue(p)
        applyModelInfo(p)
        when (p.bool("running")) {
            true -> if (!interrupted) {
                busy = true; turnLive = true; armWatchdog(); publish()
            } else if (stopPending && !stopRetried) {
                stopRetried = true; runtimeId?.let { scope.launch { interrupt(it) } }
            }
            false -> {
                if (awaitingResponse && !sawAssistantPayload && !turnLive && System.currentTimeMillis() - armedAt < 15_000) return
                if (!busy && !interrupted) return
                heartbeatSettledStreamId = streamId
                settleQuietly()
                // Idle isn't a final payload: the visible bubble may only be the in-flight prefix.
                refreshTail()
                drainSoon()
            }
            null -> Unit
        }
    }

    /** Seal pending bubbles (drop empty ones) and clear the busy flags. */
    private fun settleQuietly(cancelWatchdog: Boolean = true) {
        flushDeltas()
        setMessages(messages.mapNotNull { m ->
            if (!m.pending) m
            else if (m.parts.isEmpty()) null
            else m.copy(pending = false, parts = closeOpen(m.parts))
        })
        settleFlags(cancelWatchdog = cancelWatchdog)
    }

    private fun onStatus(p: JsonObject) {
        when (p.str("kind")) {
            "compacting", "compressing" -> compacting = true
            "compacted", "ready" -> compacting = false
            "fallback" -> p.str("text")?.let { t ->
                setMessages(messages + ChatMessage("system-${System.currentTimeMillis()}", Role.SYSTEM, listOf(Part.Text(t)), now(), systemNotice = true))
            }
        }
        publish()
    }

    private fun onError(p: JsonObject) {
        val message = p.str("message") ?: p.obj("message")?.str("message") ?: "Something went wrong."
        if (Regex("^(Turn cancelled|Session no longer running) before the agent was ready", RegexOption.IGNORE_CASE).containsMatchIn(message)) {
            if (!interrupted) settleQuietly()
            settleFlags(); drainSoon(); return
        }
        flushDeltas()
        if (!busy && !awaitingResponse && streamId == null) {
            _state.value = _state.value.copy(notice = message)
            return
        }
        val list = messages.toMutableList()
        val idx = streamId?.let { id -> list.indexOfFirst { it.id == id } } ?: -1
        if (idx >= 0) list[idx] = list[idx].copy(pending = false, error = message, parts = closeOpen(list[idx].parts))
        else list += ChatMessage("assistant-error-${System.currentTimeMillis()}", Role.ASSISTANT, emptyList(), now(), error = message)
        setMessages(list)
        settleFlags()
    }

    /** Seals the live bubble (before a send, a steer or a Stop). */
    private fun sealLive() {
        flushDeltas()
        val id = streamId ?: return
        setMessages(messages.mapNotNull { m ->
            if (m.id != id) m
            else if (m.parts.isEmpty()) null
            else m.copy(pending = false, parts = closeOpen(m.parts))
        })
        streamId = null
    }

    // ---- Silence watchdog (spec 04 §4) -------------------------------------------------------------------------

    private fun armWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            while (true) {
                delay(SILENCE_TIMEOUT)
                if (!busy) return@launch
                val rid = runtimeId ?: return@launch
                val epoch = conn.socketEpoch
                val revision = turnRevision
                val r = runCatching { conn.call("session.active_list", JsonObject(emptyMap()), 15_000, expectedSocketEpoch = epoch) }.getOrNull() ?: continue
                if (rid != runtimeId || epoch != conn.socketEpoch || revision != turnRevision || !online) continue
                val rows = r.asObj()?.arr("sessions") ?: continue
                val row = rows.mapNotNull { it.asObj() }.firstOrNull { it.str("id") == rid }
                val st = row?.str("status")
                if (row?.bool("running") == true || (st != null && st in ACTIVE_STATUSES)) continue
                val hadPayload = sawAssistantPayload
                heartbeatSettledStreamId = streamId
                settleQuietly(cancelWatchdog = false)
                refreshTail()
                if (!hadPayload) {
                    delay(1_500)
                    if (revision == turnRevision && !busy && messages.lastOrNull()?.role == Role.USER) {
                        setMessages(messages + ChatMessage("assistant-noreply-${System.currentTimeMillis()}", Role.ASSISTANT, emptyList(), now(), error = "Hermes ended this turn without a reply."))
                    }
                }
                drainSoon()
                return@launch
            }
        }
    }

    // ---- Model, commands, slash, rewinds, branch, export, queue (spec 1x-menus, 3x-composer) -------------------------

    private var wholeReloadOwed = false
    private var catalog: CommandsCatalog? = catalogCache["${conn.http.account.key}|$profile"]

    private fun applyModelInfo(info: JsonObject?) {
        info ?: return
        val next = if (switching) _state.value.model.merged(JsonObject(info - setOf("model", "provider"))) else _state.value.model.merged(info)
        if (next != _state.value.model) _state.value = _state.value.copy(model = next)
    }

    private var switching = false

    /** A session-scoped call on the live runtime: resumed first when needed, once more after a 4001 (the 4001 rule). */
    suspend fun sessionCall(method: String, timeoutMs: Long = 30_000, params: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement {
        var rid = runtimeId ?: resume().str("session_id") ?: throw GatewayError("gateway-error", "Couldn’t reach this chat.")
        var retried = false
        while (true) {
            try {
                return conn.call(method, buildJsonObject { put("session_id", rid); put("profile", profile); params() }, timeoutMs)
            } catch (e: RpcException) {
                if ((e.code == 4001 || (e.code == 4007 && e.message.contains("retry resume"))) && !retried) {
                    retried = true; runtimeId = null
                    rid = resume().str("session_id") ?: throw e
                } else throw GatewayError("rpc-${e.code}", e.message)
            }
        }
    }

    /** The model picker's catalog: `model.options` for this chat (providers with their models). */
    suspend fun modelOptions(): JsonElement = sessionCall("model.options", 30_000) { }

    /** A model card can read an existing runtime, but opening it must never start or resume one. */
    suspend fun activeContextPercent(): Double? {
        val runtime = runtimeId ?: return null
        if (conn.link.value !is GatewayConnection.Link.Ready) return null
        val reply = conn.call("session.usage", buildJsonObject { put("session_id", runtime); put("profile", profile) }, 5_000)
        if (runtimeId != runtime) return null
        val usage = net.sitekings.hermeshq.sessions.SessionUsage.decode(reply.asObj()?.get("usage") ?: reply) ?: return null
        return usage.contextPercent ?: usage.contextMax?.takeIf { it > 0 }?.let { max ->
            usage.contextUsed?.let { it * 100.0 / max }
        }
    }

    /** The last catalog ⋯ › Usage & Limits or Model Prices read: the ⋯ rows' subtitles come from it. */
    @Volatile var usageCatalog: List<CatalogProvider>? = null

    /** `model.options` as the usage and price pages read it. */
    suspend fun readCatalog(): List<CatalogProvider> = CatalogProvider.list(modelOptions()).also { usageCatalog = it }

    sealed class SwitchResult {
        data object Done : SwitchResult()
        data class Confirm(val message: String) : SwitchResult()
        data class Failed(val message: String) : SwitchResult()
    }

    /** [recents] Told after a switch went through: the (provider, model) left and the one picked. */
    var onModelSwitched: ((before: Pair<String, String>, after: Pair<String, String>) -> Unit)? = null

    /** [model-presets] This gateway account's saved Reasoning and Fast per model; null leaves presets alone (tests). */
    @Volatile var modelPrefs: net.sitekings.hermeshq.models.ModelPrefs? = null

    /**
     * `config.set model` on this chat's session (applies to this chat only); an expensive model asks first. Then, as
     * upstream `ModelSwitcher.performSwitch`: the model's saved Reasoning (else the bot's own default) and, where the
     * model has a Fast tier, its saved Fast are set again ([restorePreset]); a saved Fast with only a `-fast` sibling
     * switches to the sibling.
     */
    suspend fun switchModel(model: String, provider: String, confirmed: Boolean = false, restorePreset: Boolean = true): SwitchResult {
        val prefs = modelPrefs
        val catalog = net.sitekings.hermeshq.models.ModelCatalogCache.cached(accountKey, profile)
        val pickedProvider = provider.ifBlank { _state.value.model.provider }
        val preset = prefs?.preset(pickedProvider, model) ?: net.sitekings.hermeshq.models.ModelPreset()
        val target = if (prefs == null) model else net.sitekings.hermeshq.models.ModelPresets.switchTarget(catalog, pickedProvider, model, preset, restorePreset)
        val result = sendSwitch(target, provider, confirmed)
        if (result == SwitchResult.Done && restorePreset && prefs != null) {
            val caps = net.sitekings.hermeshq.models.ModelPresets.capabilities(catalog, pickedProvider, target)
            val default = if (caps?.reasoning == false || preset.effort != null) null else profileDefaultEffort()
            val restore = net.sitekings.hermeshq.models.ModelPresets.restore(caps, preset, default)
            if (restore.effort != null || restore.fast != null) {
                if (!patchOption(pickedProvider, target, restore.effort, restore.fast)) {
                    _state.value = _state.value.copy(notice = if (restore.effort != null) "Couldn’t change Thinking." else "Couldn’t change Fast.")
                }
            }
        }
        return result
    }

    private suspend fun sendSwitch(model: String, provider: String, confirmed: Boolean): SwitchResult {
        val label = ModelNames.pillLabel(model)
        val before = _state.value.model
        switching = true
        _state.value = _state.value.copy(switchNotice = "Switching to $label…")
        return try {
            val r = sessionCall("config.set", 60_000) {
                put("key", "model")
                put("value", if (provider.isBlank()) model else "$model --provider $provider")
                if (confirmed) put("confirm_expensive_model", true)
            }.asObj()
            if (r?.bool("confirm_required") == true) {
                _state.value = _state.value.copy(switchNotice = null)
                SwitchResult.Confirm(r.str("confirm_message")?.takeIf { it.isNotBlank() } ?: "This model costs more than most. Switch anyway?")
            } else {
                val deferred = r?.bool("deferred") == true
                _state.value = _state.value.copy(
                    model = before.copy(model = model, provider = provider.ifBlank { before.provider }),
                    switchNotice = if (deferred) "$label will be used for your next message." else "Model changed to $label.",
                )
                onModelSwitched?.invoke(before.provider to before.model, provider.ifBlank { before.provider } to model)
                SwitchResult.Done
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val msg = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn’t switch models."
            if (msg.contains("busy", ignoreCase = true)) {
                _state.value = _state.value.copy(
                    model = _state.value.model.copy(model = model, provider = provider.ifBlank { before.provider }),
                    switchNotice = "$label will be used for your next message.",
                )
                onModelSwitched?.invoke(before.provider to before.model, provider.ifBlank { before.provider } to model)
                SwitchResult.Done
            } else {
                _state.value = _state.value.copy(switchNotice = null)
                SwitchResult.Failed(msg)
            }
        } finally { switching = false }
    }

    /**
     * The bot's own reasoning default (`config.get reasoning` with no session: its config.yaml's effort), read once
     * per gateway account and bot; null when it couldn't be read (the session's reasoning is then left as it is).
     */
    private suspend fun profileDefaultEffort(): String? {
        net.sitekings.hermeshq.models.ModelPresets.profileEffort(accountKey, profile)?.let { return it }
        if (!online) return null
        val answer = runCatching {
            conn.call("config.get", buildJsonObject { put("key", "reasoning"); put("profile", profile) }, 10_000)
        }.getOrNull() ?: return null
        val value = net.sitekings.hermeshq.models.ModelPresets.normalizeConfigEffort(answer.asObj()?.get("value")) ?: return null
        net.sitekings.hermeshq.models.ModelPresets.storeProfileEffort(accountKey, profile, value)
        return value
    }

    /**
     * Saves the preset, paints the value, then `config.set` (upstream `patchOption`); a failure puts both back. Null
     * [effort] or [fast] leaves that one alone.
     */
    private suspend fun patchOption(provider: String, model: String, effort: String?, fast: Boolean?): Boolean {
        val prefs = modelPrefs?.takeIf { model.isNotBlank() }
        val previous = _state.value.model
        val oldPreset = prefs?.preset(provider, model)
        prefs?.setPreset(provider, model, net.sitekings.hermeshq.models.ModelPreset(effort, fast))
        _state.value = _state.value.copy(model = previous.copy(
            reasoningEffort = effort ?: previous.reasoningEffort, fast = fast ?: previous.fast,
        ))
        return try {
            if (effort != null) sessionCall("config.set", 15_000) { put("key", "reasoning"); put("value", effort) }
            if (fast != null) sessionCall("config.set", 15_000) { put("key", "fast"); put("value", if (fast) "fast" else "normal") }
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (prefs != null && oldPreset != null) {
                val now = prefs.preset(provider, model)
                prefs.replacePreset(provider, model, net.sitekings.hermeshq.models.ModelPreset(
                    if (effort != null) oldPreset.effort ?: previous.reasoningEffort.ifEmpty { null } else now.effort,
                    if (fast != null) oldPreset.fast ?: previous.fast else now.fast,
                ))
            }
            val cur = _state.value.model
            _state.value = _state.value.copy(model = cur.copy(
                reasoningEffort = if (effort != null) previous.reasoningEffort else cur.reasoningEffort,
                fast = if (fast != null) previous.fast else cur.fast,
            ))
            false
        }
    }

    /** Thinking: saved for the model in use, shown at once, then `config.set reasoning`; put back if the write fails. */
    suspend fun setReasoning(level: String): Boolean {
        val m = _state.value.model
        val ok = patchOption(m.provider, m.model, level, null)
        if (!ok) _state.value = _state.value.copy(notice = "Couldn’t change Thinking.")
        return ok
    }

    /**
     * Fast (the model panel's switch, upstream `ModelSwitcher.setFast`): the model's own tier through `config.set fast`,
     * or, where only a `-fast` sibling exists, a switch between the two ids with the choice saved on the base model.
     */
    suspend fun setFast(on: Boolean): Boolean {
        val m = _state.value.model
        val control = net.sitekings.hermeshq.models.ModelPresets.fastControl(
            net.sitekings.hermeshq.models.ModelCatalogCache.cached(accountKey, profile), m.provider, m.model, m.fast,
        )
        if (!control.supported) {
            _state.value = _state.value.copy(notice = "Fast is unavailable for this model.")
            return false
        }
        val base = control.base
        val sibling = control.sibling
        if (base != null && sibling != null) {
            val ok = switchModel(if (on) sibling else base, m.provider, confirmed = true, restorePreset = false) == SwitchResult.Done
            if (ok) modelPrefs?.setPreset(m.provider, base, net.sitekings.hermeshq.models.ModelPreset(fast = on))
            return ok
        }
        val ok = patchOption(m.provider, m.model, null, on)
        if (!ok) _state.value = _state.value.copy(notice = "Couldn’t change Fast.")
        return ok
    }

    fun consumeSwitchNotice() { _state.value = _state.value.copy(switchNotice = null) }
    fun consumeScreenAsk() { _state.value = _state.value.copy(screenAsk = null) }

    /** `commands.catalog`, cached for an hour per gateway and bot. */
    suspend fun commandsCatalog(fresh: Boolean = false): CommandsCatalog {
        val key = "${conn.http.account.key}|$profile"
        val at = catalogAt[key] ?: 0L
        if (!fresh && System.currentTimeMillis() - at < 3_600_000) catalogCache[key]?.let { return it }
        val c = CommandsCatalog.parse(sessionCall("commands.catalog", 30_000) { })
        catalogCache[key] = c; catalogAt[key] = System.currentTimeMillis(); catalog = c
        return c
    }

    val cachedCatalog: CommandsCatalog? get() = catalog

    private fun appendSlashRow(command: String?, output: String): String {
        val id = "$SLASH_PREFIX${System.currentTimeMillis()}-${Random.nextInt(0, 999_999)}"
        setMessages(messages + ChatMessage(id, Role.SYSTEM, listOf(Part.Text(output)), now()))
        if (command != null) _state.value = _state.value.copy(slashCommands = _state.value.slashCommands + (id to command))
        return id
    }

    private fun updateSlashRow(id: String, output: String) {
        setMessages(messages.map { if (it.id == id) it.copy(parts = listOf(Part.Text(output))) else it })
    }

    private fun removeSlashRow(id: String) = setMessages(messages.filter { it.id != id })

    /** The slash dispatcher (upstream `SlashRunner.performSlash`, spec 1x-menus §8.2). */
    fun runSlash(text: String) {
        val command = text.trim()
        val (name, arg) = SlashCatalog.parse(command)
        if (name.isEmpty()) { appendSlashRow(null, "empty slash command"); return }
        val shown = "/$name"
        val cat = catalog
        SlashCatalog.retiredNotice("/$name", cat)?.let { appendSlashRow(shown, it); return }
        if (name in SlashCatalog.nativeUnsupported) { appendSlashRow(shown, "/$name isn't available in HQ yet."); return }
        val spec = SlashCatalog.resolve("/$name", cat)
        when (val s = spec?.surface) {
            is SlashCatalog.Surface.Unavailable -> { appendSlashRow(shown, SlashCatalog.unavailableMessage(s.reason, SlashCatalog.canonical("/$name", cat))); return }
            SlashCatalog.Surface.Picker("model") -> { _state.value = _state.value.copy(screenAsk = ScreenAsk.Models(arg.ifEmpty { null })); return }
            SlashCatalog.Surface.Action("help") -> { _state.value = _state.value.copy(screenAsk = ScreenAsk.Commands); return }
            SlashCatalog.Surface.Action("new") -> { _state.value = _state.value.copy(screenAsk = ScreenAsk.NewChat(arg)); return }
            SlashCatalog.Surface.Action("stop") -> { stop(); appendSlashRow(shown, "Stopped."); return }
            SlashCatalog.Surface.Action("btw") -> { startSideTask(SideTaskKind.BTW, shown, name, arg, command); return }
            SlashCatalog.Surface.Action("background") -> { startSideTask(SideTaskKind.BACKGROUND, shown, name, arg, command); return }
            is SlashCatalog.Surface.Picker -> { appendSlashRow(shown, "/$name isn't available in HQ yet."); return }
            else -> Unit
        }
        if (spec?.surface == SlashCatalog.Surface.Action("compress") && busy) {
            appendSlashRow(shown, "Wait for the reply to finish, then compress."); return
        }
        val row = appendSlashRow(shown, "Running…")
        scope.launch {
            val out = try {
                when (val s = spec?.surface) {
                    SlashCatalog.Surface.Action("title") -> if (arg.isEmpty()) exec(name, arg, command, row) else
                        sessionCall("session.title", 30_000) { put("title", arg) }.asObj()?.str("title")?.let { "Title set: $it" } ?: "Title set."
                    SlashCatalog.Surface.Action("reasoning") -> if (arg.isEmpty()) {
                        "Reasoning: " + (sessionCall("config.get", 15_000) { put("key", "reasoning") }.asObj()?.str("value") ?: _state.value.model.reasoningEffort.ifEmpty { "default" })
                    } else {
                        val parts = arg.split(Regex("\\s+")).filter { it.isNotEmpty() }
                        val scopeWord = parts.firstOrNull { it.lowercase() in setOf("--global", "-g", "global") }?.let { "global" }
                        val value = parts.filter { it.lowercase() !in setOf("--global", "-g", "global", "--session", "-s", "session") }.joinToString(" ")
                        val r = sessionCall("config.set", 15_000) { put("key", "reasoning"); put("value", value); scopeWord?.let { put("scope", it) } }.asObj()
                        r?.str("value")?.let { v -> _state.value = _state.value.copy(model = _state.value.model.copy(reasoningEffort = v)); "Reasoning set to $v." } ?: "Reasoning set."
                    }
                    SlashCatalog.Surface.Action("yolo") -> {
                        val on = !_state.value.model.yolo
                        val r = sessionCall("config.set", 15_000) { put("key", "yolo"); put("value", if (on) "1" else "0") }.asObj()
                        val now = r?.str("value") == "1"
                        _state.value = _state.value.copy(model = _state.value.model.copy(yolo = now))
                        if (now) "YOLO on: commands run without asking." else "YOLO off: dangerous commands ask first."
                    }
                    SlashCatalog.Surface.Action("compress") -> {
                        updateSlashRow(row, if (arg.isEmpty()) "Compressing…" else "Compressing around “$arg”…")
                        val r = sessionCall("session.compress", 300_000) { if (arg.isNotEmpty()) put("focus_topic", arg) }
                        SlashResults.render(r).ifEmpty { "Compressed." }
                    }
                    is SlashCatalog.Surface.Rpc -> SlashResults.render(sessionCall(s.method, 60_000) { }).ifEmpty { "/$name: done" }
                    else -> exec(name, arg, command, row)
                }
            } catch (e: Exception) {
                "error: " + ((e as? GatewayError)?.friendly ?: e.message ?: "Couldn’t run /$name.")
            }
            if (out == null) removeSlashRow(row) else updateSlashRow(row, out)
        }
    }

    /** `slash.exec`, falling back to `command.dispatch` and its directives. Null: the row goes (a send or a prefill). */
    private suspend fun exec(name: String, arg: String, command: String, row: String): String? {
        val execError: Exception
        try {
            val r = sessionCall("slash.exec", 60_000) { put("command", command.trimStart('/')) }
            SlashResults.directive(r)?.let { return directive(it, name, arg) }
            val output = r.asObj()?.str("output")?.takeIf { it.isNotEmpty() } ?: "/$name: no output"
            val warning = r.asObj()?.str("warning")?.takeIf { it.isNotEmpty() }
            return if (warning != null) "warning: $warning\n$output" else output
        } catch (e: Exception) { execError = e }
        return try {
            val raw = sessionCall("command.dispatch", 60_000) { put("name", name); put("arg", arg) }
            SlashResults.directive(raw)?.let { directive(it, name, arg) } ?: "error: invalid response: command.dispatch"
        } catch (e: Exception) {
            val m = (e as? GatewayError)?.friendly ?: e.message ?: ""
            if (m.contains("not a", true) || m.contains("unknown", true)) "error: /$name failed: ${(execError as? GatewayError)?.friendly ?: execError.message}"
            else "error: $m"
        }
    }

    private suspend fun directive(d: JsonObject, name: String, arg: String): String? {
        val type = d.str("type") ?: ""
        when (type) {
            "exec", "plugin" -> return d.str("output") ?: "(no output)"
            "alias" -> { runSlash("/${d.str("target") ?: name}${if (arg.isEmpty()) "" else " $arg"}"); return null }
        }
        val notice = d.str("notice")?.trim()?.takeIf { it.isNotEmpty() }
        val message = d.str("message")?.trim() ?: ""
        if (type == "prefill") {
            if (message.isNotEmpty()) _state.value = _state.value.copy(draftReturn = message)
            return notice
        }
        if (message.isEmpty()) return "/$name: ${if (type == "skill") "skill payload missing message" else "empty message"}"
        val queues = busy
        // A command's message waits behind a running reply; it is never steered into it.
        send(message, mode = SendMode.QUEUE)
        return notice ?: if (queues) "Queued for after this reply." else null
    }

    // ---- Rewinds: Regenerate, Edit, Rewind to Here (prompt.submit truncating before a stored user row) ----

    fun canRewind(id: String): Boolean {
        val m = messages.firstOrNull { it.id == id } ?: return false
        if (m.role != Role.USER || m.pending || m.error != null || (m.rowId ?: 0) <= 0) return false
        if (m.attachmentRefs.isNotEmpty() || m.localAttachments.isNotEmpty()) return false
        return m.text.isNotBlank()
    }

    /** The newest reply's prompt, sent again in place of the reply. */
    fun regenerate(): Boolean {
        if (busy) return false
        val reply = messages.indexOfLast { it.role == Role.ASSISTANT }
        if (reply < 0) return false
        val prompt = messages.subList(0, reply).indexOfLast { it.role == Role.USER }
        if (prompt < 0 || !canRewind(messages[prompt].id)) return false
        return rewindSubmit(prompt, messages[prompt].text)
    }

    fun edit(id: String, text: String): Boolean {
        val i = messages.indexOfFirst { it.id == id }
        if (i < 0 || !canRewind(id)) return false
        val typed = text.trim()
        if (typed.isEmpty()) return false
        if (typed == messages[i].text.trim()) return true
        return rewindSubmit(i, typed)
    }

    fun rewindTo(id: String): Boolean {
        val i = messages.indexOfFirst { it.id == id }
        if (i < 0 || !canRewind(id)) return false
        return rewindSubmit(i, messages[i].text)
    }

    private fun rewindSubmit(index: Int, text: String): Boolean {
        val row = messages[index].rowId ?: return false
        if (busy) stop()
        val snapshot = messages
        val params = RewindParams.make(row, messages.mapNotNull { it.rowId })
        setMessages(messages.take(index))
        stopHeldUntil = 0L; parked = false
        submit(text, queued = false, rewind = Rewind(params, snapshot))
        return true
    }

    private fun rewindAccepted(result: JsonElement) {
        val map = RewindParams.survivorMap(result)
        if (map.isNotEmpty()) setMessages(messages.map { m -> m.rowId?.let { old -> if (map.containsKey(old)) m.copy(rowId = map[old]) else m } ?: m })
        wholeReloadOwed = true
    }

    // ---- Branch and Export ----

    /** A new chat from the whole chat (null) or from the start through a message; its stored id to open. */
    suspend fun branch(fromMessageId: String?): String {
        val r = if (fromMessageId != null) {
            if (busy) throw GatewayError("busy", "Stop the current reply before branching from it.")
            val count = RewindParams.branchCount(fromMessageId, messages) ?: throw GatewayError("gone", "This message isn't in the chat anymore.")
            sessionCall("session.branch", 60_000) { put("count", count) }
        } else {
            conn.call("session.branch_stored", buildJsonObject {
                put("cols", 96); put("source", "desktop"); put("parent_session_id", storedId); put("profile", profile)
                _state.value.model.cwd?.let { put("cwd", it) }
            }, 60_000)
        }
        val o = r.asObj()
        return o?.str("stored_session_id")?.takeIf { it.isNotBlank() } ?: o?.str("session_id")?.takeIf { it.isNotBlank() }
            ?: throw GatewayError("shape", "Hermes answered the branch in a shape this app doesn't read.")
    }

    /** Every stored row, oldest first, as JSON (Export Chat). */
    suspend fun allRows(): List<JsonElement> {
        val rows = ArrayList<JsonElement>()
        var offset = 0
        while (true) {
            val q = buildList {
                add("profile" to profile); add("limit" to "500"); add("offset" to offset.toString()); add("order" to "latest"); add("include_compacted" to "true")
            }
            val body = conn.http.json("GET", "/api/sessions/${java.net.URLEncoder.encode(storedId, "UTF-8").replace("+", "%20")}/messages", q)
            val page = HistoryPage.parse(body, 500, offset)
            rows.addAll(0, page.rows)
            if (!page.hasMore || page.rows.isEmpty() || rows.size > 50_000) break
            offset = page.nextOffset
        }
        return rows
    }

    /** The export's file name and text. */
    suspend fun exportJson(): Pair<String, String> = ChatExport.fileName(storedId, title) to ChatExport.payload(storedId, title, allRows())

    // ---- The queue: Edit, Send Now, Resume ----

    fun editQueued(index: Int, text: String) {
        if (index !in queue.indices || text.isBlank() || queue[index].voice != null) return // [voice] a memo is not edited as text
        queue[index].text = text.trim(); publish()
    }

    /** Send Now: steers the running reply when it can, else goes first. */
    fun sendQueuedNow(index: Int) {
        if (index !in queue.indices) return
        val o = queue.removeAt(index)
        parked = false
        if (busy && o.items.isEmpty() && o.voice == null && runtimeId != null && !interrupted) { publish(); redirect(o.text); return } // [voice] o.voice == null
        queue.addFirst(o); publish()
        if (!busy) drainQueue()
    }

    fun resumeQueue() {
        parked = false; stopHeldUntil = 0L; publish()
        if (serverQueueHeld) resumeServerQueue() else drainQueue()
    }

    // ---- Words -----------------------------------------------------------------------------------------------

    private fun statusWords(): String? {
        if (!busy) return null
        if (compacting) return "Summarizing…"
        if (!turnLive && awaitingResponse) return thinkingLabel ?: "Thinking…"
        val live = streamId?.let { id -> messages.firstOrNull { it.id == id } }
        val runningTool = messages.asReversed().firstNotNullOfOrNull { m ->
            m.parts.lastOrNull { it is Part.Tool && it.running } as? Part.Tool
        }
        if (runningTool != null) return ToolWords.title(runningTool, live = true) + "…"
        generatingTool?.let { return ToolWords.verbFor(it) + "…" }
        val last = live?.parts?.lastOrNull() ?: return thinkingLabel ?: "Thinking…"
        return if (last is Part.Text) "Writing…" else "Thinking…"
    }

    fun consumeNotice() { _state.value = _state.value.copy(notice = null) }
    fun consumeDraftReturn() { _state.value = _state.value.copy(draftReturn = null) }

    private fun saveCache() {
        val settled = messages.filter { !it.pending && !it.id.startsWith("user-queued") && !it.id.startsWith(SLASH_PREFIX) && !SideTaskRow.isSideRow(it) }
        cache.write(conn.http.account.key, profile, storedId, settled.takeLast(40).map { it.settleTools() })
    }

    private fun now() = System.currentTimeMillis() / 1000.0

    // ---- Reactions (upstream LiveChatSession+Extras: Tapbacks) and threads ----------------------------------------

    /** This chat's gateway account key (per-account phone settings: a bot's message colour, threads). */
    val accountKey: String get() = conn.http.account.key

    /** The gateway this chat talks to (threads read their rows and start their sessions through it). */
    val gateway: GatewayConnection get() = conn

    /** `message.react` is unknown to this Hermes (-32601): the React menu hides for this chat. */
    @Volatile var reactionsMissing = false
        private set
    private var reactionsMirrored: Boolean? = null

    /**
     * The message can take a Tapback from you now: the switch is on, the gateway has `message.react`, the link is up,
     * and the message is stored (or the newest of its role, which the gateway resolves itself).
     */
    fun canReact(messageId: String, switchOn: Boolean): Boolean {
        if (!switchOn || reactionsMissing || !online) return false
        val m = messages.lastOrNull { it.id == messageId } ?: return false
        if (m.role == Role.SYSTEM || m.systemNotice || m.pending || m.error != null || m.parts.any { it is Part.Text && it.open }) return false
        return m.reactionTarget != null || messages.lastOrNull { it.role == m.role && !it.systemNotice }?.id == messageId
    }

    /**
     * Your Tapback on a message: [emoji] replaces your previous one; your current one removes it. Drawn at once; the
     * gateway's list wins when it answers, and a refusal puts the old list back. Throws [GatewayError] with code
     * "unsupported" on an older Hermes.
     */
    suspend fun react(messageId: String, emoji: String) {
        val m = messages.lastOrNull { it.id == messageId } ?: return
        val before = m.reactions
        val mine = before.firstOrNull { it.isMine }?.emoji
        val sent = if (emoji == mine) null else emoji
        val target = m.reactionTarget
        val role = if (m.role == Role.USER) "user" else "assistant"
        fun update(change: (ChatMessage) -> ChatMessage) = setMessages(messages.map { if (it.id == messageId) change(it) else it })
        update { it.copy(reactions = MessageReactions.applying(before, sent)) }
        try {
            val answer = sessionCall("message.react", 10_000) { MessageReactions.reactParams(sent, target, role).forEach { (k, v) -> put(k, v) } }
            val (reactions, row) = MessageReactions.answer(answer)
            update { it.copy(reactions = reactions, reactionRow = if (row != null && row != it.rowId) row else it.reactionRow) }
            saveCache()
        } catch (e: Exception) {
            update { it.copy(reactions = before) }
            if (e is GatewayError && e.code == "rpc--32601") { reactionsMissing = true; throw GatewayError("unsupported", "This Hermes doesn’t support reactions yet.") }
            throw e
        }
    }

    /**
     * Writes the Message Reactions switch to this chat's bot (`display.message_reactions`, which lets the bot react to
     * yours) once per bot and value, and only after the person has used the switch ([touched]). [written] is what
     * this phone last wrote to the bot; [noteWritten] records a write. Errors are left for the next time.
     */
    fun mirrorReactionsSwitch(on: Boolean, touched: Boolean, written: Boolean?, noteWritten: (Boolean) -> Unit) {
        if (!touched || reactionsMirrored == on || written == on) return
        reactionsMirrored = on
        scope.launch {
            runCatching {
                sessionCall("config.set", 10_000) { put("key", MessageReactions.CONFIG_KEY); put("value", if (on) "true" else "false") }
            }.onSuccess { noteWritten(on) }.onFailure { if (reactionsMirrored == on) reactionsMirrored = null }
        }
    }

    companion object {
        const val OPEN_PAGE_ROWS = 24
        const val FULL_PAGE_ROWS = 120
        const val RESUME_TIMEOUT = 120_000L
        const val SILENCE_TIMEOUT = 45_000L
        const val QUEUE_DRAIN_FALLBACK = 1_500L
        const val SLASH_PREFIX = "slash-"
        /** [plugin-card] A card that arrived live (`plugin.card`) until its stored row replaces it. */
        const val PLUGIN_CARD_PREFIX = "plugin-card-"
        /** [page-talk] `prompt.submit`'s `display_kind` for a turn with no bubble. */
        const val HIDDEN_KIND = "hidden"
        /** [page-talk] A hidden send's queue card with no words of its own (upstream). */
        const val HIDDEN_QUEUE_LABEL = "Continue toward goal"
        private val ACTIVE_STATUSES = setOf("starting", "waiting", "working", "streaming", "running")
        private val catalogCache = java.util.concurrent.ConcurrentHashMap<String, CommandsCatalog>()
        private val catalogAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** Side results by chat (`account|profile|stored id`), newest 50 each, for the app run (upstream SideResultStash). */
        private val sideStash = java.util.concurrent.ConcurrentHashMap<String, MutableList<ChatMessage>>()
    }

    // ---- /btw and /bg (SideTasks.kt) ------------------------------------------------------------------------------

    private fun startSideTask(kind: SideTaskKind, shown: String, name: String, arg: String, command: String) {
        expireSideTasks()
        if (arg.isBlank()) { appendSlashRow(shown, kind.usage); return }
        val row = appendSlashRow(shown, "Running…")
        scope.launch {
            try {
                val taskId = sessionCall(kind.method, 30_000) { put("text", arg) }.asObj()?.str("task_id")?.takeIf { it.isNotBlank() }
                when {
                    taskId == null -> updateSlashRow(row, kind.started) // no id: its result can't be matched to this row
                    taskId in sideDone -> removeSlashRow(row) // the result beat the answer: it is already on screen
                    else -> { updateSlashRow(row, kind.started); sideTasks[taskId] = SideTask(kind, arg, row, System.currentTimeMillis()) }
                }
            } catch (e: Exception) {
                if (e is GatewayError && e.code == "rpc--32601") {
                    // An older Hermes without the side-task methods: its own /btw or /bg runs as any command does.
                    val out = runCatching { exec(name, arg, command, row) }.getOrElse { "error: " + ((it as? GatewayError)?.friendly ?: it.message ?: "Couldn’t run /$name.") }
                    if (out == null) removeSlashRow(row) else updateSlashRow(row, out)
                } else {
                    updateSlashRow(row, kind.couldNotStart((e as? GatewayError)?.friendly ?: e.message ?: "unknown error"))
                }
            }
        }
    }

    /** A `btw.complete` / `background.complete`: this chat's own task, or one asked on its runtime by an earlier screen. */
    private fun sideTaskFinished(kind: SideTaskKind, e: GatewayEvent) {
        val taskId = e.payload.str("task_id")?.takeIf { it.isNotBlank() } ?: return
        if (taskId in sideDone) return
        val pending = sideTasks.remove(taskId)
        if (pending == null && (e.sessionId.isEmpty() || e.sessionId != runtimeId)) return
        sideDone += taskId
        val id = SideTaskRow.id(kind, taskId)
        if (messages.any { it.id == id }) return
        pending?.startRowId?.let(::removeSlashRow)
        val asked = pending?.asked ?: e.payload.str("question")?.takeIf { it.isNotBlank() }
        val m = SideTaskRow.message(kind, taskId, asked, SideTaskRow.coerceText(e.payload["text"]), now())
        flushDeltas()
        setMessages(messages + m)
        sideStash.getOrPut(sideScope) { java.util.Collections.synchronizedList(ArrayList()) }.let { list ->
            list += m
            while (list.size > 50) list.removeAt(0)
        }
    }

    /** Tasks out over an hour stop being waited for; their start rows say so. */
    private fun expireSideTasks() {
        val late = sideTasks.filter { System.currentTimeMillis() - it.value.startedAtMs >= SideTaskRow.LISTEN_LIMIT_MS }
        late.forEach { (id, t) -> sideTasks.remove(id); t.startRowId?.let { updateSlashRow(it, t.kind.overdue) } }
    }

    // ---- [authority] The server queue ----------------------------------------------------------------------------

    /** A resume / activate / `session.info` snapshot's `pending` and `queue_held` (session-authority gateways only). */
    private fun applyServerQueue(o: JsonObject) {
        if (!conn.sessionAuthority) return
        o.bool("queue_held")?.let { held ->
            queueHoldSupported = true
            if (held != serverQueueHeld) { serverQueueHeld = held; if (!held) { interrupted = false; drainSoon() } }
        }
        val pending = o["pending"] as? kotlinx.serialization.json.JsonArray
        if (pending != null) {
            val rows = PendingAdmission.parse(pending)
            if (o.bool("running") == true) rows.firstOrNull { it.status == "started" && !it.steering }?.let { activeAdmissionId = it.id }
            serverAdmissions = rows.filter { !it.isHidden && (it.isQueued || it.steering) && it.isComposerMessage }
        }
        publish()
    }

    /** A queue-only frame (a queued prompt steered or cancelled) must not end the running reply; true when consumed. */
    private fun consumeQueueEvent(e: GatewayEvent): Boolean {
        val id = e.admissionId ?: e.payload.str("admission_id")
        when (e.type) {
            "message.start" -> {
                activeAdmissionId = id
                val item = id?.let { i -> serverAdmissions.firstOrNull { it.id == i } } ?: return false
                serverAdmissions = serverAdmissions.filter { it.id != item.id }
                if (!busy || !turnLive) {
                    // A queued message's own turn begins: its words show as yours, above the reply.
                    interrupted = false
                    sealLive()
                    val bubble = ChatMessage("user-q-${item.id}", Role.USER, listOf(Part.Text(item.text, now())), now())
                    if (messages.none { it.id == bubble.id }) setMessages(messages + bubble)
                    userAnchorId = bubble.id
                    streamId = null
                }
                publish()
            }
            "message.complete" -> {
                if (id == null) return false
                val outcome = e.payload.str("outcome")
                val queueOnly = outcome == "steered" || (outcome == "cancelled" && e.payload["execution_generation"] == null && activeAdmissionId != id)
                if (serverAdmissions.any { it.id == id }) { serverAdmissions = serverAdmissions.filter { it.id != id }; publish() }
                if (queueOnly || (activeAdmissionId != null && id != activeAdmissionId)) return true
                activeAdmissionId = null
            }
        }
        return false
    }

    /**
     * Once the reply is live, a typed queued message goes to a gateway that holds the queue itself (`prompt.submit`
     * with `queued`), where Stop can hold it and Steer can join it to the reply. Attachments and memos stay on the phone.
     */
    private fun handOverQueueHead() {
        val o = queue.firstOrNull() ?: return
        if (!conn.sessionAuthority || !queueHoldSupported || serverQueueHeld || !busy || !turnLive || interrupted || parked || handingOver) return
        if (o.items.isNotEmpty() || o.voice != null || o.hidden || o.display != null || refusedHandOver === o || SlashCatalog.matches(o.text)) return
        val rid = runtimeId ?: return
        handingOver = true
        val input = PendingAdmission.LOCAL_INPUT + "queued-${System.currentTimeMillis()}-${Random.nextInt(0, 999_999)}"
        val epoch = stopEpoch
        scope.launch {
            var advance = false
            try {
                val r = conn.call("prompt.submit", buildJsonObject {
                    put("session_id", rid); put("text", o.text); put("profile", profile); put("queued", true); put("submission_id", input)
                }, 20_000).asObj()
                advance = true
                queue.indexOfFirst { it === o }.takeIf { it >= 0 }?.let { queue.removeAt(it) }
                val id = r?.str("admission_id")
                when (r?.str("status")) {
                    "queued", "started" -> if (id != null && serverAdmissions.none { it.id == id } && epoch == stopEpoch)
                        serverAdmissions = serverAdmissions + PendingAdmission(id, inputId = input, text = o.text, controls = listOf("steer"))
                    "terminal" -> refreshTail()
                    else -> unconfirmedHandOver(o.text)
                }
            } catch (e: RpcTransportException) {
                // It may have reached the gateway: never sent twice, shown for the person to check.
                queue.indexOfFirst { it === o }.takeIf { it >= 0 }?.let { queue.removeAt(it) }
                unconfirmedHandOver(o.text)
                advance = true
            } catch (e: Exception) {
                refusedHandOver = o // a definite refusal (a full queue): it stays here and goes after the reply
            } finally {
                handingOver = false
                publish()
                if (advance) handOverQueueHead()
            }
        }
    }

    private fun unconfirmedHandOver(text: String) {
        setMessages(messages + ChatMessage("user-q-${System.currentTimeMillis()}", Role.USER, listOf(Part.Text(text, now())), now(), unconfirmed = true))
        _state.value = _state.value.copy(notice = "Delivery unconfirmed. Check the chat before sending again.")
    }

    private fun canSteerServerQueued(a: PendingAdmission) = busy && turnLive && !interrupted && !serverQueueHeld && !parked &&
        a.id !in steeringIds && a.canSteer && a.isQueued && !a.steering

    private fun canDiscardServerQueued(a: PendingAdmission) = a.id !in steeringIds && a.isQueued && !a.steering && a.inputId.startsWith(PendingAdmission.LOCAL_INPUT)

    /** Send Now on the gateway's queued message: it joins the running reply (`prompt.steer_queued`). */
    fun steerServerQueued(id: String) = controlServerQueue(id, steer = true)

    /** Delete on the gateway's queued message (`prompt.cancel` naming its admission). */
    fun deleteServerQueued(id: String) = controlServerQueue(id, steer = false)

    private fun controlServerQueue(id: String, steer: Boolean) {
        val rid = runtimeId ?: return
        val row = serverAdmissions.firstOrNull { it.id == id } ?: return
        if (!conn.sessionAuthority || !(if (steer) canSteerServerQueued(row) else canDiscardServerQueued(row))) return
        steeringIds += id; publish()
        scope.launch {
            try {
                val r = conn.call(if (steer) "prompt.steer_queued" else "prompt.cancel", buildJsonObject {
                    put("session_id", rid); put("admission_id", id); put("profile", profile)
                }, 15_000).asObj()
                when {
                    r?.str("admission_id") != id -> _state.value = _state.value.copy(notice = "Couldn’t confirm this change. Check the queue.")
                    r.str("status") == "terminal" -> serverAdmissions = serverAdmissions.filter { it.id != id }
                    steer && r.str("status") == "started" -> serverAdmissions = serverAdmissions.map { if (it.id == id) it.copy(steering = true) else it }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(notice = if (steer) "Couldn’t confirm the change to this reply. Check the queue." else "Couldn’t confirm deletion. Check the queue.")
            } finally {
                steeringIds -= id; publish()
            }
        }
    }

    /** Resume on a held queue (`prompt.resume_queue`): the gateway sends its queued messages on. */
    private fun resumeServerQueue() {
        val rid = runtimeId ?: return
        val epoch = stopEpoch
        scope.launch {
            try {
                conn.call("prompt.resume_queue", buildJsonObject { put("session_id", rid); put("profile", profile) }, 15_000)
                if (runtimeId == rid && epoch == stopEpoch) {
                    serverQueueHeld = false; interrupted = false
                    publish(); drainQueue()
                }
            } catch (e: Exception) {
                if (serverQueueHeld) _state.value = _state.value.copy(notice = "Couldn’t resume the queue. Try again.")
            }
        }
    }
}
