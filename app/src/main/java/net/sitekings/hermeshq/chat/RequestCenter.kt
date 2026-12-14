package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.ServerRequest
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.obj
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
    ) : Ask()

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
 * Keeps the open server requests for every session and answers each exactly once (spec 01 §11.6, 1x-questions).
 * Window-owned requests are declined with 4404 only when the gateway allows it; unknown kinds get -32601.
 */
class RequestCenter(private val conn: GatewayConnection, private val scope: CoroutineScope) {
    private val _open = MutableStateFlow<List<Ask>>(emptyList())
    val open: StateFlow<List<Ask>> = _open
    private val answered = LinkedHashMap<String, Int>() // id → socket epoch it was answered on
    private val firstSeen = HashMap<String, Long>()

    private val _notices = MutableStateFlow<Pair<String, String>?>(null) // sessionId to text
    val notices: StateFlow<Pair<String, String>?> = _notices

    fun start() {
        scope.launch { conn.requests.collect { onRequest(it) } }
        scope.launch { conn.events.collect { onEvent(it) } }
    }

    internal fun onEvent(e: GatewayEvent) {
        when (e.type) {
            "request.cancel" -> {
                val id = e.payload.str("id") ?: return
                val was = _open.value.firstOrNull { it.id == id }
                remove(id)
                if (was is Ask.Approval && e.payload.str("reason") == "timeout") {
                    _notices.value = was.sessionId to "Approval timed out — the command was not run. Ask Hermes to try again."
                }
            }
            "approval.cancelled" -> {
                val sid = e.payload.str("session_id") ?: e.sessionId
                _open.value = _open.value.filterNot { it is Ask.Approval && it.sessionId == sid }
            }
            // [authority] Newer gateways ask shared questions as events, not server requests (iOS ServerRequests).
            "clarify.request" -> promptAsked(e.sessionId.ifEmpty { e.payload.str("session_id") ?: "" }, e.payload)
            "clarify.settled" -> e.payload.str("prompt_id")?.let { id ->
                _open.value = _open.value.filterNot { it.id == id && it is Ask.Clarify && it.prompt != null }
            }
            "message.complete", "tool.complete" -> {
                // The turn finished, so none of its shared questions waits any more (a missed `clarify.settled`).
                if (e.type == "message.complete") {
                    _open.value = _open.value.filterNot { it.sessionId == e.sessionId && it is Ask.Clarify && it.prompt != null }
                }
                if (_open.value.any { it.sessionId == e.sessionId }) probeSoon(e.sessionId)
            }
        }
    }

    /** [authority] One `clarify.request` event: a single question shown like a `clarify` server request. */
    private fun promptAsked(session: String, p: JsonObject) {
        val promptId = p.str("prompt_id")?.takeIf { it.isNotEmpty() } ?: return
        val generation = p["execution_generation"]?.let { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() } ?: return
        if (session.isEmpty() || promptId in answered || _open.value.any { it.id == promptId }) return
        val question = Ask.Question(promptId, p.str("question") ?: "", p.arr("choices")?.mapNotNull { it.asStr() } ?: emptyList(), p.bool("multi_select") == true)
        if (question.text.isBlank() && question.choices.isEmpty()) {
            // Nothing to ask: the empty answer the gateway records as skipped.
            scope.launch { respondShared(session, Ask.SharedPrompt(promptId, generation), "", p.str("profile")) }
            return
        }
        val seen = firstSeen.getOrPut(promptId) { System.currentTimeMillis() }
        _open.value = _open.value + Ask.Clarify(promptId, session, seen, listOf(question), p.str("profile"), Ask.SharedPrompt(promptId, generation))
    }

    private suspend fun respondShared(session: String, prompt: Ask.SharedPrompt, answer: String, profile: String?): Boolean {
        val params = buildJsonObject {
            put("session_id", session); put("prompt_id", prompt.promptId)
            put("execution_generation", prompt.generation); put("answer", answer)
            profile?.let { put("profile", it) }
        }
        return runCatching { conn.call("clarify.respond", params, 30_000) }.isSuccess
    }

    fun forSession(runtimeId: String?): List<Ask> = if (runtimeId == null) emptyList() else _open.value.filter { it.sessionId == runtimeId }

    private fun onRequest(r: ServerRequest) {
        answered[r.id]?.let { epoch -> if (epoch == conn.socketEpoch) return else answered.remove(r.id) }
        if (_open.value.any { it.id == r.id }) return
        val seen = firstSeen.getOrPut(r.id) { System.currentTimeMillis() }
        val p = r.params
        val ask: Ask? = when (r.method) {
            "approval" -> {
                val kind = p.str("kind") ?: "command"
                if (kind == "access" && p.str("path") == null || kind == "network" && p.str("host") == null) {
                    conn.answerError(r.id, -32602, "approval is missing its target"); null
                } else {
                    val choices = p.arr("choices")?.mapNotNull { it.asStr() } ?: if (p.bool("smart_denied") == true) listOf("once", "deny") else null
                    Ask.Approval(
                        id = r.id, sessionId = r.sessionId, firstSeenMs = seen,
                        command = when (kind) {
                            "access" -> "${if (p.str("access") == "read_write") "Read and write" else "Read"} ${p.str("path")}"
                            "network" -> "Connect to ${p.str("host")}"
                            else -> p.str("command") ?: ""
                        },
                        description = p.str("description") ?: p.str("label") ?: "",
                        allowSession = kind == "command" && (choices?.contains("session") ?: (p.bool("allow_session") == true)),
                        allowAlways = choices?.contains("always") ?: (p.bool("allow_permanent") == true),
                    )
                }
            }
            "clarify" -> {
                val qs = p.arr("questions")?.mapNotNull { q ->
                    val o = q.asObj() ?: return@mapNotNull null
                    val qid = o.str("qid") ?: return@mapNotNull null
                    Ask.Question(qid, o.str("question") ?: "", o.arr("choices")?.mapNotNull { it.asStr() } ?: emptyList(), o.bool("multi_select") == true)
                } ?: emptyList()
                if (qs.isEmpty()) { conn.answer(r.id, JsonObject(emptyMap())); null }
                else Ask.Clarify(r.id, r.sessionId, seen, qs, p.str("profile"))
            }
            "sudo" -> Ask.Value(r.id, r.sessionId, seen, r.method, "Password requested",
                p.str("command")?.takeIf { it.isNotBlank() }?.let { "Your computer's password is needed to run:\n$it" } ?: "Your computer's password is needed.", "Send", "Don't Send")
            "secret" -> Ask.Value(r.id, r.sessionId, seen, r.method, "Secret requested",
                (p.str("prompt") ?: "A secret is needed.") + (p.str("env_var")?.let { "\n($it)" } ?: ""), "Send", "Don't Send")
            "vault.unlock_prompt" -> Ask.Value(r.id, r.sessionId, seen, r.method, "Unlock ${p.str("display_name") ?: "vault"}",
                "Enter the master password.", "Unlock", "Keep Locked")
            "vault.save_login" -> Ask.Value(r.id, r.sessionId, seen, r.method, "Save login",
                "Save a login for ${p.str("site") ?: p.str("origin") ?: "this site"}.", "Save and Sign In", "Don't Save")
            "vault.code" -> Ask.Value(r.id, r.sessionId, seen, r.method, "Code requested",
                listOfNotNull(p.str("site"), p.str("hint")).joinToString("\n").ifEmpty { "Enter the one-time code." }, "Enter Code", "Skip")
            "terminal.read", "preview.read", "window.read", "preview.act", "tour" -> {
                if (conn.declinesNotShown) conn.answerError(r.id, 4404, "This window is not showing the session.")
                null
            }
            else -> { conn.answerError(r.id, -32601, "no handler for server request: ${r.method}"); null }
        }
        if (ask != null) _open.value = _open.value + ask
    }

    /** Screenshot tests: an ask as if the gateway had sent it. */
    @androidx.annotation.VisibleForTesting
    internal fun showForTests(ask: Ask) { _open.value = _open.value + ask }

    private fun remove(id: String) { _open.value = _open.value.filterNot { it.id == id } }

    private fun markAnswered(id: String) {
        answered[id] = conn.socketEpoch
        if (answered.size > 128) answered.remove(answered.keys.first())
        remove(id)
    }

    /** `once` | `session` | `always` | `deny`. Returns false when nothing could be sent. */
    fun answerApproval(a: Ask.Approval, choice: String): Boolean {
        val ok = conn.answer(a.id, buildJsonObject { put("choice", choice) })
        if (ok) markAnswered(a.id)
        return ok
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
                c.profile?.let { put("profile", it) }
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

    /** Answered on another device emits nothing; ask the gateway which requests are still open. */
    private fun probeSoon(sessionId: String) {
        scope.launch {
            delay(750)
            val r = runCatching {
                conn.call("session.events.since", buildJsonObject { put("session_id", sessionId); put("last_seen", 2147483647) }, 10_000)
            }.getOrNull()?.asObj() ?: return@launch
            val stillOpen = r.arr("open_requests")?.mapNotNull { it.asObj()?.str("id") }?.toSet() ?: return@launch
            // Shared questions aren't server requests: `clarify.settled` and the turn's end retire those.
            _open.value = _open.value.filterNot { it.sessionId == sessionId && it.id !in stillOpen && !(it is Ask.Clarify && it.prompt != null) }
        }
    }

    fun consumeNotice() { _notices.value = null }

    fun clear() { _open.value = emptyList(); answered.clear() }

    @Suppress("unused") private fun JsonObject.has(k: String) = obj(k) != null
}
