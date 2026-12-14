package net.sitekings.hermeshq.actions

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayAddress
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A REST answer as SessionWrite reads it. */
data class RestAnswer(val status: Int, val body: String) {
    val ok: Boolean get() = status in 200..299
    fun json(): JsonElement? = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull()
}

/** What the session writes need from the gateway: REST and the socket. */
interface SessionTransport {
    /** The signed-in account (kept identities are per account). */
    val accountKey: String
    suspend fun rest(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement?): RestAnswer
    suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement
}

/** The live connection as a [SessionTransport]. */
class ConnectionTransport(private val conn: GatewayConnection) : SessionTransport {
    override val accountKey: String get() = conn.http.account.key
    override suspend fun rest(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement?): RestAnswer =
        conn.http.request(method, path, query, body).let { RestAnswer(it.status, it.body) }
    override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement = conn.call(method, params, timeoutMs)
}

/** The gateway answered a session write with a non-2xx status. */
class SessionHttpError(val status: Int, val body: String?) : Exception("Gateway HTTP $status") {
    /** `{"detail": "…"}` when the body has one. */
    val detail: String? get() = body?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }.asObj()?.str("detail")
}

/**
 * Session edits behind Hermes's revision fence (upstream `HermesKit/Store/SessionWrite.swift`, Hermes 0.22.3+). Every
 * rename, pin, archive, unread and delete reads `GET /api/sessions/{id}/mutation-snapshot?profile=p` and sends that
 * identity back with a fresh request id: in the body of `PATCH /api/sessions/{id}`, in the query of `DELETE`.
 *
 * - A write whose answer never came keeps its identity, so Try Again replays the same request id.
 * - `revision_conflict` / `stale_generation` reads again and sends once more.
 * - A gateway older than the fence (no snapshot route) gets the plain write.
 * - `409 Exclusive maintenance refused`: archive, hide, rename and delete go again over the socket
 *   (`session.archive`, `session.set_hidden`, `session.title`, `session.delete`); pin and unread keep the refusal.
 * - `409 session_busy` on a delete: the chat is stopped (queued messages cancelled, the turn interrupted) and the
 *   delete goes again a few times while the stop lands.
 */
object SessionWrite {
    data class Identity(val requestId: String, val revision: Long, val generation: Long?)

    sealed class Snapshot {
        data object Unfenced : Snapshot()
        data object Absent : Snapshot()
        data class Fenced(val identity: Identity) : Snapshot()
    }

    const val BUSY_WORDS = "This chat is still working. Stop it, wait a moment, then try again."
    val defaultBusyWaits = listOf(300L, 700L, 1_000L, 2_000L, 3_000L)

    /** Identities whose write never got an answer, by account, owner, chat, method and payload. */
    private val pending = ConcurrentHashMap<String, Identity>()

    fun path(id: String) = "/api/sessions/" + GatewayAddress.encode(id)
    private fun query(profile: String?) = profile?.let { listOf("profile" to it) } ?: emptyList()

    /** Read pin state even if the gateway excluded this chat from the sidebar. */
    internal suspend fun readPinned(t: SessionTransport, ref: ChatRef): Boolean? {
        val answer = t.rest("GET", path(ref.id), query(ref.profile), null)
        return if (answer.ok) answer.json().asObj()?.bool("pinned") else null
    }

    /** `PATCH /api/sessions/{id}` with `fields` and the owner in the body and the query. Returns the parsed answer. */
    suspend fun patch(t: SessionTransport, id: String, profile: String?, fields: JsonObject): JsonElement? {
        val body = JsonObject(fields + (profile?.let { mapOf("profile" to JsonPrimitive(it)) } ?: emptyMap()))
        try {
            return fencedPatch(t, id, profile, body)
        } catch (e: SessionHttpError) {
            if (!isMaintenanceRefusal(e)) throw e
            val title = (fields["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (fields.size == 1 && !title.isNullOrEmpty()) return socketTitle(t, id, profile, title, e)
            val (method, flag) = socketVerb(fields) ?: throw e
            return socket(t, method, id, profile, mapOf(flag), e)
        }
    }

    /** `DELETE /api/sessions/{id}?profile=p`. A chat already gone counts as deleted; a busy chat is stopped first. */
    suspend fun delete(t: SessionTransport, id: String, profile: String?, busyWaits: List<Long> = defaultBusyWaits): JsonElement? {
        val waits = ArrayDeque(busyWaits)
        while (true) {
            try {
                return deleteOnce(t, id, profile)
            } catch (e: Exception) {
                if (!isBusy(e) || waits.isEmpty()) throw e
                stopWork(t, id, profile)
                delay(waits.removeFirst())
            }
        }
    }

    private suspend fun deleteOnce(t: SessionTransport, id: String, profile: String?): JsonElement? = try {
        fencedDelete(t, id, profile)
    } catch (e: SessionHttpError) {
        if (!isMaintenanceRefusal(e)) throw e
        try {
            socket(t, "session.delete", id, profile, emptyMap(), e)
        } catch (r: RpcException) {
            if (r.code == 4007) alreadyAbsent else throw r
        }
    }

    private val alreadyAbsent get() = buildJsonObject { put("ok", true); put("already_absent", true) }

    private suspend fun fencedPatch(t: SessionTransport, id: String, profile: String?, body: JsonObject): JsonElement? =
        fenced(t, id, profile, "PATCH", body) { identity ->
            val sent = if (identity == null) body else JsonObject(body + buildMap {
                put("request_id", JsonPrimitive(identity.requestId))
                put("expected_revision", JsonPrimitive(identity.revision))
                identity.generation?.let { put("expected_generation", JsonPrimitive(it)) }
            })
            t.rest("PATCH", path(id), query(profile), sent)
        }

    private suspend fun fencedDelete(t: SessionTransport, id: String, profile: String?): JsonElement? =
        fenced(t, id, profile, "DELETE", JsonNull) { identity ->
            val q = query(profile) + (identity?.let { i ->
                listOfNotNull("request_id" to i.requestId, "expected_revision" to i.revision.toString(),
                    i.generation?.let { "expected_generation" to it.toString() })
            } ?: emptyList())
            t.rest("DELETE", path(id), q, null)
        }

    private suspend fun fenced(
        t: SessionTransport, id: String, profile: String?, method: String, payload: JsonElement,
        send: suspend (Identity?) -> RestAnswer,
    ): JsonElement? {
        val owner = listOf(t.accountKey, profile ?: "", id).joinToString("\u001F")
        val key = owner + "\u001F" + method + "\u001F" + canonical(payload).toString()
        repeat(2) { attempt ->
            val identity = pending[key] ?: when (val s = snapshot(t, id, profile)) {
                Snapshot.Unfenced -> return answered(send(null))
                Snapshot.Absent -> if (method == "DELETE") return alreadyAbsent else throw SessionHttpError(404, """{"detail":"not_found"}""")
                is Snapshot.Fenced -> s.identity.also { pending[key] = it }
            }
            // A transport failure (no answer) leaves the identity kept, so Try Again replays it.
            val answer = send(identity)
            pending.remove(key)
            if (answer.ok) {
                // Acknowledged: every other kept identity for this chat is built on a revision now superseded.
                pending.keys.removeIf { it.startsWith(owner + "\u001F") }
                return answer.json()
            }
            val error = SessionHttpError(answer.status, answer.body)
            if (attempt == 0 && answer.status == 409 && error.detail in setOf("revision_conflict", "stale_generation")) return@repeat
            throw error
        }
        throw SessionHttpError(409, """{"detail":"revision_conflict"}""")
    }

    private fun answered(a: RestAnswer): JsonElement? = if (a.ok) a.json() else throw SessionHttpError(a.status, a.body)

    /** The chat's revision now. A gateway without the route (404/405, or an answer that isn't the snapshot) is unfenced. */
    suspend fun snapshot(t: SessionTransport, id: String, profile: String?): Snapshot {
        val a = t.rest("GET", path(id) + "/mutation-snapshot", query(profile), null)
        if (a.status == 404 || a.status == 405) return Snapshot.Unfenced
        if (!a.ok) throw SessionHttpError(a.status, a.body)
        return read(a.body)
    }

    fun read(body: String): Snapshot {
        val o = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull().asObj() ?: return Snapshot.Unfenced
        val exists = (o["exists"] as? JsonPrimitive)?.booleanOrNull ?: return Snapshot.Unfenced
        val revision = whole(o["runtime_revision"]) ?: return Snapshot.Unfenced
        if (!exists) return Snapshot.Absent
        return Snapshot.Fenced(Identity(UUID.randomUUID().toString(), revision, whole(o["runtime_generation"])))
    }

    private fun whole(e: JsonElement?): Long? {
        val p = e as? JsonPrimitive ?: return null
        if (p.isString) return null
        val n = p.doubleOrNull ?: return null
        return if (n >= 0 && n == Math.floor(n) && n < 9.007e15) n.toLong() else null
    }

    /** Objects with sorted keys, so the same edit always makes the same key. */
    private fun canonical(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.toSortedMap().mapValues { canonical(it.value) })
        is JsonArray -> JsonArray(e.map(::canonical))
        else -> e
    }

    // ---- A chat still working --------------------------------------------------------------------------------

    /** The gateway's "this chat is working" refusal, from the dashboard (`409 session_busy`) or the socket. */
    fun isBusy(e: Throwable): Boolean = when (e) {
        is SessionHttpError -> e.status == 409 && e.detail == "session_busy"
        is RpcException -> ((e.data.asObj()?.str("reason")) ?: e.message) == "session_busy"
        else -> false
    }

    /**
     * Stops what keeps the stored chat busy: its snapshot (`session.resume`, no transcript) names the queued messages
     * (each cancelled with `prompt.cancel`) and whether a reply runs (`session.interrupt`). Best effort.
     */
    suspend fun stopWork(t: SessionTransport, id: String, profile: String?) {
        val snap = runCatching {
            t.call("session.resume", buildJsonObject {
                put("session_id", id); put("omit_messages", true); profile?.let { put("profile", it) }
            }, 20_000).asObj()
        }.getOrNull() ?: return
        val runtime = snap.str("session_id")?.takeIf { it.isNotEmpty() } ?: return
        fun scoped(extra: Map<String, JsonElement> = emptyMap()) = JsonObject(buildMap {
            put("session_id", JsonPrimitive(runtime)); profile?.let { put("profile", JsonPrimitive(it)) }; putAll(extra)
        })
        snap.arr("pending")?.mapNotNull { it.asObj()?.str("admission_id") }?.forEach { admission ->
            runCatching { t.call("prompt.cancel", scoped(mapOf("admission_id" to JsonPrimitive(admission))), 15_000) }
        }
        if (snap.bool("running") != false) runCatching { t.call("session.interrupt", scoped(), 15_000) }
    }

    // ---- A gateway that owns the profile ---------------------------------------------------------------------

    fun isMaintenanceRefusal(e: SessionHttpError): Boolean =
        e.status == 409 && (e.detail ?: e.body ?: "").contains("Exclusive maintenance refused")

    /** The socket call for an edit that has one: a lone `archived` or `hidden`. */
    private fun socketVerb(fields: JsonObject): Pair<String, Pair<String, JsonElement>>? {
        val flag = fields.entries.singleOrNull() ?: return null
        if ((flag.value as? JsonPrimitive)?.booleanOrNull == null) return null
        return when (flag.key) {
            "archived" -> "session.archive" to (flag.key to flag.value)
            "hidden" -> "session.set_hidden" to (flag.key to flag.value)
            else -> null
        }
    }

    /** `method` for the stored chat `id`. A gateway without the call keeps the original refusal. */
    private suspend fun socket(
        t: SessionTransport, method: String, id: String, profile: String?, extra: Map<String, JsonElement>, refused: SessionHttpError,
    ): JsonElement {
        val params = JsonObject(extra + buildMap {
            put("session_id", JsonPrimitive(id)); profile?.let { put("profile", JsonPrimitive(it)) }
        })
        try {
            return t.call(method, params, 20_000)
        } catch (e: RpcException) {
            if (e.code == -32601) throw refused
            throw e
        }
    }

    /** Rename over the socket: `session.title` takes a live runtime, so the chat is resumed first. */
    private suspend fun socketTitle(t: SessionTransport, id: String, profile: String?, title: String, refused: SessionHttpError): JsonElement {
        val resumed = socket(t, "session.resume", id, profile, mapOf("omit_messages" to JsonPrimitive(true)), refused)
        val runtime = resumed.asObj()?.str("session_id")?.takeIf { it.isNotEmpty() } ?: throw refused
        val params = buildJsonObject { put("session_id", runtime); put("title", title); profile?.let { put("profile", it) } }
        try {
            return t.call("session.title", params, 20_000)
        } catch (e: RpcException) {
            if (e.code == -32601) throw refused
            throw e
        }
    }
}
