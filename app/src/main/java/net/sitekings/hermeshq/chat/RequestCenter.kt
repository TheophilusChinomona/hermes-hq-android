package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.OpenRequests
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.ServerRequest
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.str

/** A question the agent is waiting on (spec 1x-questions). */
sealed class Ask {
    abstract val id: String
    abstract val sessionId: String
    abstract val firstSeenMs: Long

    data class Approval(
        override val id: String,
        override val sessionId: String,
        override val firstSeenMs: Long,
        val command: String,
        val description: String,
        val allowSession: Boolean,
        val allowAlways: Boolean,
        val timeoutS: Long = 300,
        /** `command` | `access` | `network`. */
        val kind: String = "command",
        /** The approval queue's `request_id` (an srq may carry one too): `approval.received` / `approval.respond` name it. */
        val queueRequestId: String? = null,
        /** False for a queue-backed approval with no server request (`queue:<request_id>`): answered with `approval.respond`. */
        val srqOpen: Boolean = true,
    ) : Ask() {
        /** What the user was shown: a re-delivery that changes it is refused (iOS `approvalDigest`). */
        internal val shown get() = listOf(kind, command, allowSession, allowAlways)
    }

    data class Question(val qid: String, val text: String, val choices: List<String>, val multi: Boolean)

    data class Clarify(
        override val id: String,
        override val sessionId: String,
        override val firstSeenMs: Long,
        val questions: List<Question>,
        val profile: String?,
        /** [authority] A gateway-hosted Hermes's shared question (`clarify.request` event): answered with `clarify.respond`. */
        val prompt: SharedPrompt? = null,
    ) : Ask()

    /** [authority] One shared question, keyed by its `prompt_id` and bound to the turn that asked it. */
    data class SharedPrompt(val promptId: String, val generation: Long)

    /** sudo, secret, vault.unlock_prompt, vault.save_login, vault.code. */
    data class Value(
        override val id: String,
        override val sessionId: String,
        override val firstSeenMs: Long,
        val method: String,
        val title: String,
        val prompt: String,
        val primary: String,
        val decline: String,
    ) : Ask() {
        val isLogin get() = method == "vault.save_login"
        val isCode get() = method == "vault.code"
    }
}

/**
 * Keeps the open server requests for every session and answers each exactly once (spec 01 §11.6, 1x-questions; iOS
 * `ServerRequestCenter`). Window-owned requests are declined with 4404 only when the gateway allows it; unknown kinds get
 * -32601. Approvals the gateway keeps only in its queue (no server request) are read from `approval.pending` and a
 * snapshot's `pending_approval`, and answered with `approval.respond`. A resume/activate/events.since answer's open set
 * ([OpenRequests]) retires what was answered on another device.
 */
class RequestCenter(private val conn: GatewayConnection, private val scope: CoroutineScope) {
    /** iOS `ServerRequestCenter.Timing`, in milliseconds. */
    internal data class Timing(
        val probeDebounce: Long = 750,
        val staleDrop: Long = 15_000,
        val undeliveredAfter: Long = 4_000,
        val approvalPollDelay: Long = 1_000,
        val approvalPollInterval: Long = 3_000,
        val approvalRespondTimeout: Long = 330_000,
    )
    internal var timing = Timing()

    private val _open = MutableStateFlow<List<Ask>>(emptyList())
    val open: StateFlow<List<Ask>> = _open
    private val lock = Any()
    private val answered = LinkedHashMap<String, Int>() // id → socket epoch it was answered on
    private val firstSeen = HashMap<String, Long>()
    /** When each open entry reached the phone (an open set read before then can't speak for it). */
    private val deliveredAt = HashMap<String, Long>()
    /** Entries a new socket's `gateway.ready` still waits to hear confirmed (rule 7): id → ready generation. */
    private val unconfirmed = HashMap<String, Int>()
    private var readyGeneration = 0
    private var staleJob: Job? = null
    private val approvalWatch = HashMap<String, Job>()
    private val clarifyWatch = HashMap<String, Job>()
    private val probes = HashMap<String, Job>()
    private val approvalsRevision = HashMap<String, Int>()
    /** `session:request_id` keys `approval.received` went out for (its timeout clock starts when the card shows). */
    private val receivedSent = HashSet<String>()

    private val _notices = MutableStateFlow<Pair<String, String>?>(null) // sessionId to text
    val notices: StateFlow<Pair<String, String>?> = _notices

    /** Sessions whose clarify tool runs with no question here after a probe: "This question didn’t reach the app". */
    private val _undelivered = MutableStateFlow<Set<String>>(emptySet())
    val undelivered: StateFlow<Set<String>> = _undelivered

    fun start() {
        scope.launch { conn.requests.collect { onRequest(it) } }
        scope.launch { conn.events.collect { onEvent(it) } }
    }

    private fun now() = System.currentTimeMillis()

    internal fun onEvent(e: GatewayEvent) {
        val session = e.sessionId
        when (e.type) {
            OpenRequests.TYPE -> authoritative(e)
            "gateway.ready" -> socketReady()
            "request.cancel" -> {
                val id = e.payload.str("id") ?: return
                val was = _open.value.firstOrNull { it.id == id }
                remove(id)
                if (was is Ask.Approval) bumpApprovals(was.sessionId)
                if (was is Ask.Approval && e.payload.str("reason") == "timeout") {
                    _notices.value = was.sessionId to "Approval timed out — the command was not run. Ask Hermes to try again."
                }
            }
            // Rule 5: the queue dropped these requests (by `request_id`; an srq for one goes with it).
            "approval.cancelled" -> {
                val requests = e.payload.arr("request_ids")?.mapNotNull { it.asStr() }?.toSet().orEmpty()
                if (requests.isEmpty()) return
                val gone = _open.value.filter { it is Ask.Approval && it.queueRequestId in requests }
                if (gone.isEmpty()) return
                drop(gone.map { it.id }.toSet())
                gone.map { it.sessionId }.toSet().forEach(::bumpApprovals)
            }
            // Rule 3: an approval waits in the queue (it may have no server request to announce it).
            "approval.request" -> replayApprovals(session)
            // [authority] Newer gateways ask shared questions as events, not server requests (iOS ServerRequests).
            "clarify.request" -> promptAsked(session.ifEmpty { e.payload.str("session_id") ?: "" }, e.payload)
            "clarify.settled" -> e.payload.str("prompt_id")?.let { id ->
                _open.update { list -> list.filterNot { it.id == id && it is Ask.Clarify && it.prompt != null } }
            }
            "tool.start" -> if (e.payload.str("name") == "clarify") watchClarify(session) else watchApproval(session)
            "tool.complete" -> {
                synchronized(lock) { approvalWatch.remove(session) }?.cancel()
                if (e.payload.str("name") == "clarify") clarifySettled(session)
                agentMovedOn(session)
            }
            "message.complete", "error" -> {
                if (session.isEmpty()) return
                synchronized(lock) { approvalWatch.remove(session) }?.cancel()
                // The turn finished, so none of its shared questions waits any more (a missed `clarify.settled`).
                if (e.type == "message.complete") {
                    _open.update { list -> list.filterNot { it.sessionId == session && it is Ask.Clarify && it.prompt != null } }
                }
                turnEnded(session)
                clarifySettled(session)
            }
            "session.info" -> {
                if (e.payload.bool("running") == false) turnEnded(session)
                if (_open.value.any { it.sessionId == session && it is Ask.Approval }) replayApprovals(session)
            }
        }
    }

    /** [authority] One `clarify.request` event: a single question shown like a `clarify` server request. */
    private fun promptAsked(session: String, p: JsonObject) {
        val promptId = p.str("prompt_id")?.takeIf { it.isNotEmpty() } ?: return
        val generation = p["execution_generation"]?.let { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() } ?: return
        if (session.isEmpty() || isAnswered(promptId)) return
        if (_open.value.any { it.id == promptId }) { confirm(promptId); return }
        val question = Ask.Question(promptId, p.str("question") ?: "", p.arr("choices")?.mapNotNull { it.asStr() } ?: emptyList(), p.bool("multi_select") == true)
        if (question.text.isBlank() && question.choices.isEmpty()) {
            // Nothing to ask: the empty answer the gateway records as skipped.
            scope.launch { respondShared(session, Ask.SharedPrompt(promptId, generation), "", p.str("profile")) }
            return
        }
        val seen = synchronized(lock) { firstSeen.getOrPut(promptId) { now() } }
        clarifySettled(session)
        add(Ask.Clarify(promptId, session, seen, listOf(question), p.str("profile"), Ask.SharedPrompt(promptId, generation)))
    }

    private suspend fun respondShared(session: String, prompt: Ask.SharedPrompt, answer: String, profile: String?): Boolean {
        val params = buildJsonObject {
            put("session_id", session); put("prompt_id", prompt.promptId)
            put("execution_generation", prompt.generation); put("answer", answer)
            (profile ?: conn.sessionProfile(session))?.let { put("profile", it) }
        }
        return runCatching { conn.call("clarify.respond", params, 30_000) }.isSuccess
    }

    fun forSession(runtimeId: String?): List<Ask> = if (runtimeId == null) emptyList() else _open.value.filter { it.sessionId == runtimeId }

    private fun isAnswered(id: String): Boolean = synchronized(lock) {
        val epoch = answered[id] ?: return false
        if (epoch == conn.socketEpoch || id.startsWith(QUEUE)) true else { answered.remove(id); false }
    }

    internal fun onRequest(r: ServerRequest) {
        if (isAnswered(r.id)) return
        val p = r.params
        val session = r.sessionId
        val existing = _open.value.firstOrNull { it.id == r.id }
        if (existing != null) {
            // The same request again (a resume's replay): it is still open.
            confirm(r.id)
            if (existing is Ask.Approval && r.replayed) existing.queueRequestId?.let { synchronized(lock) { receivedSent.remove("$session:$it") } }
            return
        }
        val seen = synchronized(lock) { firstSeen.getOrPut(r.id) { now() } }
        val ask: Ask? = when (r.method) {
            "approval" -> {
                val a = approvalFrom(r.id, session, seen, p, p.str("request_id")?.takeIf { it.isNotEmpty() }, srqOpen = true)
                if (a == null) { conn.answerError(r.id, -32602, "approval is missing its target"); null }
                else {
                    // The live request replaces a queue-only copy of the same approval (never the other way round), if what
                    // was shown is unchanged.
                    val queued = a.queueRequestId?.let { q -> _open.value.firstOrNull { it is Ask.Approval && !it.srqOpen && it.queueRequestId == q } as Ask.Approval? }
                    if (queued != null) {
                        if (queued.shown != a.shown) return
                        drop(setOf(queued.id))
                        a.copy(firstSeenMs = queued.firstSeenMs)
                    } else a
                }
            }
            "clarify" -> {
                val qs = p.arr("questions")?.mapNotNull { q ->
                    val o = q.asObj() ?: return@mapNotNull null
                    val qid = o.str("qid") ?: return@mapNotNull null
                    Ask.Question(qid, o.str("question") ?: "", o.arr("choices")?.mapNotNull { it.asStr() } ?: emptyList(), o.bool("multi_select") == true)
                } ?: emptyList()
                if (qs.isEmpty()) { conn.answer(r.id, JsonObject(emptyMap())); null }
                else { clarifySettled(session); Ask.Clarify(r.id, session, seen, qs, p.str("profile")) }
            }
            "sudo" -> Ask.Value(r.id, session, seen, r.method, "Password requested",
                p.str("command")?.takeIf { it.isNotBlank() }?.let { "Your computer's password is needed to run:\n$it" } ?: "Your computer's password is needed.", "Send", "Don't Send")
            "secret" -> Ask.Value(r.id, session, seen, r.method, "Secret requested",
                (p.str("prompt") ?: "A secret is needed.") + (p.str("env_var")?.let { "\n($it)" } ?: ""), "Send", "Don't Send")
            "vault.unlock_prompt" -> Ask.Value(r.id, session, seen, r.method, "Unlock ${p.str("display_name") ?: "vault"}",
                "Enter the master password.", "Unlock", "Keep Locked")
            "vault.save_login" -> Ask.Value(r.id, session, seen, r.method, "Save login",
                "Save a login for ${p.str("site") ?: p.str("origin") ?: "this site"}.", "Save and Sign In", "Don't Save")
            "vault.code" -> Ask.Value(r.id, session, seen, r.method, "Code requested",
                listOfNotNull(p.str("site"), p.str("hint")).joinToString("\n").ifEmpty { "Enter the one-time code." }, "Enter Code", "Skip")
            "terminal.read", "preview.read", "window.read", "preview.act", "tour" -> {
                if (conn.declinesNotShown) conn.answerError(r.id, 4404, "This window is not showing the session.")
                null
            }
            else -> { conn.answerError(r.id, -32601, "no handler for server request: ${r.method}"); null }
        }
        if (ask != null) {
            add(ask)
            if (ask is Ask.Approval) bumpApprovals(session)
        }
    }

    /** An approval card from a server request's params or a queue entry; null when an access/network one has no target. */
    private fun approvalFrom(id: String, session: String, seen: Long, p: JsonObject, queueRequestId: String?, srqOpen: Boolean): Ask.Approval? {
        val kind = p.str("kind")?.trim()?.takeIf { it == "access" || it == "network" } ?: "command"
        val path = p.str("path")?.trim()?.takeIf { it.isNotEmpty() }
        val host = p.str("host")?.trim()?.takeIf { it.isNotEmpty() }
        if (kind == "access" && path == null || kind == "network" && host == null) return null
        val choices = p.arr("choices")?.mapNotNull { it.asStr() } ?: if (p.bool("smart_denied") == true) listOf("once", "deny") else null
        return Ask.Approval(
            id = id, sessionId = session, firstSeenMs = seen,
            command = when (kind) {
                "access" -> "${if (p.str("access") == "read_write") "Read and write" else "Read"} $path"
                "network" -> "Connect to $host"
                else -> p.str("command") ?: ""
            },
            description = p.str("description") ?: p.str("label") ?: "",
            // Sandbox folder/website approvals never offer Allow for This Chat; with no `choices`, only an explicit true.
            allowSession = kind == "command" && (choices?.contains("session") ?: (p.bool("allow_session") == true)),
            allowAlways = choices?.contains("always") ?: (p.bool("allow_permanent") == true),
            kind = kind, queueRequestId = queueRequestId, srqOpen = srqOpen,
        )
    }

    // ---- The open set (rules 2 and 7) ------------------------------------------------------------------------------

    /** Rule 2: one session's open requests as a resume/activate/events.since answer names them. */
    private fun authoritative(e: GatewayEvent) {
        val p = e.payload
        val session = p.str("session_id") ?: e.sessionId
        if (session.isEmpty()) return
        val ids = p.arr("ids")?.mapNotNull { it.asStr() }?.toSet().orEmpty()
        val method = p.str("method") ?: ""
        val sentAt = p.long("sent_at") ?: Long.MAX_VALUE
        val pending = p["pending_approval"] as? JsonObject
        val promptIds = p.arr("prompt_ids")?.mapNotNull { it.asStr() }?.toSet()
        val gone = HashSet<String>()
        for (a in _open.value) {
            if (a.sessionId != session) continue
            when {
                a is Ask.Clarify && a.prompt != null -> if (promptIds != null) { if (a.id in promptIds) confirm(a.id) else gone += a.id }
                a is Ask.Approval && !a.srqOpen -> if (method != "session.events.since") {
                    // A queue-only approval: confirmed by `pending_approval`, else gone (resume/activate only).
                    if (pending?.str("request_id") == a.queueRequestId) confirm(a.id) else gone += a.id
                }
                // Answered or withdrawn elsewhere: no event reaches us when another device answers first (§2.5).
                a.id in ids -> confirm(a.id)
                (synchronized(lock) { deliveredAt[a.id] } ?: 0L) < sentAt -> gone += a.id
            }
        }
        if (gone.isNotEmpty()) { drop(gone); bumpApprovals(session) }
        val request = pending?.str("request_id")?.takeIf { it.isNotEmpty() }
        if (pending != null && request != null && _open.value.none { it is Ask.Approval && it.queueRequestId == request }) addQueueOnly(session, pending)
    }

    /** Rule 7: a new socket. What no resume/activate/replay names within 15 s goes (it comes back on its chat's next resume). */
    private fun socketReady() {
        val generation = synchronized(lock) {
            readyGeneration++
            _open.value.forEach { a -> if (a.id !in unconfirmed) unconfirmed[a.id] = readyGeneration }
            readyGeneration
        }
        staleJob?.cancel()
        staleJob = scope.launch {
            delay(timing.staleDrop)
            val stale = synchronized(lock) { unconfirmed.filterValues { it <= generation }.keys.toSet() }
            if (stale.isEmpty()) return@launch
            val sessions = _open.value.filter { it.id in stale }.map { it.sessionId }.toSet()
            drop(stale)
            sessions.forEach(::bumpApprovals)
        }
    }

    private fun confirm(id: String) { synchronized(lock) { unconfirmed.remove(id) } }

    // ---- Turn and tool ends (rule 6) -----------------------------------------------------------------------------

    private fun turnEnded(session: String) {
        if (session.isEmpty()) return
        // Sandbox folder (`access`) and site (`network`) cards outlive their turn; only command queue-only cards clear.
        val queueOnly = _open.value.filter { it is Ask.Approval && it.sessionId == session && !it.srqOpen && it.kind == "command" }
        if (queueOnly.isNotEmpty()) {
            drop(queueOnly.map { it.id }.toSet())
            bumpApprovals(session)
            replayApprovals(session)
        } else if (_open.value.any { it is Ask.Approval && it.sessionId == session && !it.srqOpen }) replayApprovals(session)
        if (_open.value.any { it.sessionId == session && it.srqOpen() }) probeSoon(session)
    }

    /** The tool or the reply moved on after a request came: maybe it was answered elsewhere (§3.5). */
    private fun agentMovedOn(session: String) {
        if (_open.value.none { it.sessionId == session && it.srqOpen() }) return
        probeSoon(session)
        if (_open.value.any { it.sessionId == session && it is Ask.Approval }) replayApprovals(session)
    }

    private fun Ask.srqOpen() = when (this) {
        is Ask.Approval -> srqOpen
        is Ask.Clarify -> prompt == null
        is Ask.Value -> true
    }

    // ---- Undelivered questions (§3.5) ----------------------------------------------------------------------------

    private fun hasTurnClarify(session: String) = _open.value.any { it.sessionId == session && it is Ask.Clarify }

    /** A clarify tool started: no question within 4 s → probe; still none → "This question didn’t reach the app". */
    private fun watchClarify(session: String) {
        if (session.isEmpty() || hasTurnClarify(session)) return
        val job = scope.launch {
            delay(timing.undeliveredAfter)
            if (hasTurnClarify(session)) return@launch
            probe(session)
            delay(timing.probeDebounce) // the answer's open set and replayed requests land first
            if (hasTurnClarify(session) || synchronized(lock) { clarifyWatch[session] } !== coroutineContext[Job]) return@launch
            synchronized(lock) { clarifyWatch.remove(session) }
            _undelivered.update { it + session }
        }
        synchronized(lock) { clarifyWatch.put(session, job) }?.cancel()
    }

    private fun clarifySettled(session: String) {
        synchronized(lock) { clarifyWatch.remove(session) }?.cancel()
        if (session in _undelivered.value) _undelivered.update { it - session }
    }

    // ---- approval.pending (rule 3) --------------------------------------------------------------------------------

    /** Polls `approval.pending` while a tool runs, so a queue-only approval shows without leaving the chat (#530). */
    private fun watchApproval(session: String) {
        if (session.isEmpty()) return
        val job = scope.launch {
            delay(timing.approvalPollDelay)
            repeat(8) {
                if (_open.value.any { it.sessionId == session && it is Ask.Approval }) return@launch
                replayApprovals(session)
                delay(timing.approvalPollInterval)
            }
        }
        synchronized(lock) { approvalWatch.put(session, job) }?.cancel()
    }

    /** Reads the session's approval queue and shows what waits there. */
    fun replayApprovals(session: String) {
        if (session.isEmpty()) return
        val revision = synchronized(lock) { approvalsRevision[session] ?: 0 }
        scope.launch {
            val params = buildJsonObject { put("session_id", session); conn.sessionProfile(session)?.let { put("profile", it) } }
            val r = runCatching { conn.call("approval.pending", params, 30_000) }.getOrNull()?.asObj() ?: return@launch
            if (synchronized(lock) { approvalsRevision[session] ?: 0 } != revision) return@launch
            reconcileApprovals(session, r.arr("approvals")?.mapNotNull { it.asObj() } ?: emptyList())
        }
    }

    internal fun reconcileApprovals(session: String, listed: List<JsonObject>) {
        val requests = listed.mapNotNull { it.str("request_id") }.toSet()
        val absent = _open.value.filterIsInstance<Ask.Approval>().filter { it.sessionId == session && it.queueRequestId != null && it.queueRequestId !in requests }
        // A messaging gateway's report turn keeps its approval in its own queue: an srq still open there is asked about.
        if (absent.any { it.srqOpen }) probeSoon(session)
        val gone = absent.filter { !it.srqOpen }.map { it.id }.toSet()
        var any = gone.isNotEmpty()
        drop(gone)
        for (approval in listed) {
            val request = approval.str("request_id")?.takeIf { it.isNotEmpty() } ?: continue
            if (_open.value.any { it is Ask.Approval && it.queueRequestId == request }) continue
            if (addQueueOnly(session, approval)) any = true
        }
        _open.value.forEach { if (it is Ask.Approval && it.sessionId == session && it.queueRequestId in requests) confirm(it.id) }
        if (any) bumpApprovals(session)
    }

    private fun addQueueOnly(session: String, approval: JsonObject): Boolean {
        val request = approval.str("request_id")?.takeIf { it.isNotEmpty() } ?: return false
        val id = QUEUE + request
        if (isAnswered(id)) return false
        val seen = synchronized(lock) { firstSeen.getOrPut(id) { now() } }
        val a = approvalFrom(id, session, seen, approval, request, srqOpen = false) ?: return false
        add(a)
        bumpApprovals(session)
        return true
    }

    private fun bumpApprovals(session: String) { synchronized(lock) { approvalsRevision[session] = (approvalsRevision[session] ?: 0) + 1 } }

    /** Tells the gateway the approval card is on screen (`approval.received`), once, so its timeout clock starts. */
    fun markApprovalDisplayed(a: Ask.Approval) {
        val request = a.queueRequestId ?: return
        if (a.sessionId.isEmpty() || _open.value.none { it.id == a.id }) return
        val key = "${a.sessionId}:$request"
        if (!synchronized(lock) { if (receivedSent.size > 256) receivedSent.clear(); receivedSent.add(key) }) return
        val params = buildJsonObject {
            put("session_id", a.sessionId); put("request_id", request)
            conn.sessionProfile(a.sessionId)?.let { put("profile", it) }
        }
        scope.launch { runCatching { conn.call("approval.received", params, 10_000) } }
    }

    /** Screenshot tests: an ask as if the gateway had sent it. */
    @androidx.annotation.VisibleForTesting
    internal fun showForTests(ask: Ask) { add(ask) }

    private fun add(ask: Ask) {
        synchronized(lock) { deliveredAt[ask.id] = now() }
        _open.update { list -> if (list.any { it.id == ask.id }) list else list + ask }
    }

    private fun remove(id: String) = drop(setOf(id))

    private fun drop(ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) { ids.forEach { deliveredAt.remove(it); unconfirmed.remove(it) } }
        _open.update { list -> list.filterNot { it.id in ids } }
    }

    private fun markAnswered(id: String) {
        synchronized(lock) {
            answered[id] = conn.socketEpoch
            if (answered.size > 128) answered.remove(answered.keys.first())
        }
        remove(id)
    }

    /** `once` | `session` | `always` | `deny`. Returns false when nothing could be sent. */
    fun answerApproval(a: Ask.Approval, choice: String): Boolean {
        if (!a.srqOpen) {
            markAnswered(a.id)
            bumpApprovals(a.sessionId)
            scope.launch {
                val sent = approvalRespond(a, choice)
                if (sent == null) replayApprovals(a.sessionId)
                else {
                    // Not sent: the card comes back with the reason.
                    synchronized(lock) { answered.remove(a.id) }
                    add(a)
                    _notices.value = a.sessionId to sent
                }
            }
            return true
        }
        val ok = conn.answer(a.id, buildJsonObject { put("choice", choice) })
        if (ok) {
            markAnswered(a.id)
            a.queueRequestId?.let { synchronized(lock) { answered[QUEUE + it] = conn.socketEpoch } }
            bumpApprovals(a.sessionId)
            replayApprovals(a.sessionId)
        }
        return ok
    }

    /** A queue-backed approval: `approval.respond` (330 s, tried again once on a timeout only). Null when sent, else why not. */
    private suspend fun approvalRespond(a: Ask.Approval, choice: String): String? {
        val params = buildJsonObject {
            put("session_id", a.sessionId); put("choice", choice); put("all", false)
            a.queueRequestId?.let { put("request_id", it) }
            conn.sessionProfile(a.sessionId)?.let { put("profile", it) }
        }
        repeat(2) { attempt ->
            try {
                conn.call("approval.respond", params, timing.approvalRespondTimeout)
                return null
            } catch (e: RpcTransportException) {
                if (attempt == 0 && e.message?.contains("timed out") == true) return@repeat
                return APPROVAL_OFFLINE
            } catch (e: RpcException) {
                return APPROVAL_FAILED
            }
        }
        return APPROVAL_FAILED
    }

    fun answerValue(v: Ask.Value, value: String): Boolean {
        val ok = conn.answer(v.id, buildJsonObject { put("value", value) })
        if (ok) markAnswered(v.id)
        return ok
    }

    fun skipClarify(c: Ask.Clarify): Boolean {
        c.prompt?.let { prompt ->
            markAnswered(c.id)
            scope.launch { respondShared(c.sessionId, prompt, "", c.profile) }
            return true
        }
        val ok = conn.answer(c.id, JsonObject(emptyMap()))
        if (ok) markAnswered(c.id)
        return ok
    }

    /** One `clarify.lock` per question, in order, nulls included (the last lock resolves the request). */
    suspend fun answerClarify(c: Ask.Clarify, answers: List<String?>): Boolean {
        c.prompt?.let { prompt ->
            val ok = respondShared(c.sessionId, prompt, answers.firstOrNull() ?: "", c.profile)
            if (ok) markAnswered(c.id)
            return ok
        }
        for ((i, q) in c.questions.withIndex()) {
            val params = buildJsonObject {
                put("request_id", c.id); put("question_id", q.qid)
                put("answer", answers.getOrNull(i)?.let { JsonPrimitive(it) } ?: JsonNull)
                (c.profile ?: conn.sessionProfile(c.sessionId))?.let { put("profile", it) }
            }
            val r = runCatching { conn.call("clarify.lock", params, 30_000) }.getOrElse { return false }
            if (r.asObj()?.str("status") == "expired") break
        }
        markAnswered(c.id)
        return true
    }

    /** Multi-select answers go as a JSON array string of the bare picks plus any typed text. */
    fun stagedAnswer(q: Ask.Question, picks: Set<String>, typed: String): String? {
        val bare = picks.map { it.removeSuffix(" (Recommended)") }
        val t = typed.trim()
        return if (q.multi) {
            val all = bare + listOfNotNull(t.takeIf { it.isNotEmpty() })
            if (all.isEmpty()) null else JsonArray(all.map { JsonPrimitive(it) }).toString()
        } else bare.firstOrNull() ?: t.ifEmpty { null }
    }

    // ---- Probe (§2.4, §3.5) ----------------------------------------------------------------------------------------

    /** Answered on another device emits nothing; ask the gateway which requests are still open (debounced, one per session). */
    private fun probeSoon(session: String) {
        if (session.isEmpty()) return
        synchronized(lock) {
            if (probes[session]?.isActive == true) return
            probes[session] = scope.launch {
                delay(timing.probeDebounce)
                synchronized(lock) { probes.remove(session) }
                probe(session)
            }
        }
    }

    /** `session.events.since` with the highest `last_seen`: no events, just the open set ([OpenRequests] prunes with it). */
    private suspend fun probe(session: String) {
        val params = buildJsonObject {
            put("session_id", session); put("last_seen", 2147483647)
            conn.sessionProfile(session)?.let { put("profile", it) }
        }
        runCatching { conn.call("session.events.since", params, 10_000) }
    }

    fun consumeNotice() { _notices.value = null }

    fun clear() {
        synchronized(lock) {
            (approvalWatch.values + clarifyWatch.values + probes.values).forEach { it.cancel() }
            approvalWatch.clear(); clarifyWatch.clear(); probes.clear()
            answered.clear(); deliveredAt.clear(); unconfirmed.clear(); receivedSent.clear()
        }
        staleJob?.cancel()
        _open.value = emptyList()
        _undelivered.value = emptySet()
    }

    companion object {
        /** A queue-backed approval's id: `queue:<request_id>` (iOS). */
        const val QUEUE = "queue:"
        const val APPROVAL_OFFLINE = "Hermes is offline right now. The command is still waiting for your answer (until the approval timeout). Reconnect, then send it again."
        const val APPROVAL_FAILED = "Couldn’t send your answer."
        const val UNDELIVERED_TITLE = "A question for you"
        const val UNDELIVERED = "This question didn’t reach the app, so it can’t be answered here. Press Stop to end the turn, then reply in chat."
    }
}
