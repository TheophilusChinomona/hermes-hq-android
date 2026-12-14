package net.sitekings.hermeshq.actions

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A scripted gateway: each REST or RPC call takes the next answer for its route, and every call is recorded. */
class FakeTransport(override val accountKey: String = "acct-" + System.nanoTime()) : SessionTransport {
    data class Rest(val method: String, val path: String, val query: List<Pair<String, String>>, val body: JsonElement?)
    data class Call(val method: String, val params: JsonObject)

    val rests = ArrayList<Rest>()
    val calls = ArrayList<Call>()
    private val restAnswers = HashMap<String, ArrayDeque<() -> RestAnswer>>()
    private val callAnswers = HashMap<String, ArrayDeque<() -> JsonElement>>()

    fun onRest(method: String, pathEnd: String, vararg answers: () -> RestAnswer) {
        restAnswers.getOrPut("$method $pathEnd") { ArrayDeque() }.addAll(answers)
    }
    fun onCall(method: String, vararg answers: () -> JsonElement) { callAnswers.getOrPut(method) { ArrayDeque() }.addAll(answers) }

    override suspend fun rest(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement?): RestAnswer {
        rests += Rest(method, path, query, body)
        val key = restAnswers.keys.firstOrNull { k -> k.substringBefore(' ') == method && path.endsWith(k.substringAfter(' ')) }
            ?: error("unexpected $method $path")
        val queue = restAnswers.getValue(key)
        return (if (queue.size > 1) queue.removeFirst() else queue.first())()
    }

    override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement {
        calls += Call(method, params)
        val queue = callAnswers[method] ?: throw RpcException(-32601, "Method not found")
        return (if (queue.size > 1) queue.removeFirst() else queue.first())()
    }

    fun writes(method: String) = rests.filter { it.method == method }
}

class SessionWriteTest {
    private val snapshot = """{"exists":true,"runtime_revision":7,"runtime_generation":2}"""
    private fun ok(body: String = """{"ok":true}""") = { RestAnswer(200, body) }
    private fun status(code: Int, body: String) = { RestAnswer(code, body) }
    private val pinned = buildJsonObject { put("pinned", true) }

    @Test fun patchCarriesTheRevisionFenceAndProfile() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok(snapshot))
        t.onRest("PATCH", "/api/sessions/s-garden", ok())
        SessionWrite.patch(t, "s-garden", "default", pinned)
        val sent = t.writes("PATCH").single()
        assertEquals(listOf("profile" to "default"), sent.query)
        val body = sent.body!!.jsonObject
        assertEquals(JsonPrimitive(true), body["pinned"])
        assertEquals("default", body["profile"]!!.jsonPrimitive.content)
        assertEquals(7L, body["expected_revision"]!!.jsonPrimitive.content.toLong())
        assertEquals(2L, body["expected_generation"]!!.jsonPrimitive.content.toLong())
        assertTrue(body["request_id"]!!.jsonPrimitive.content.isNotEmpty())
    }

    @Test fun pinReadAddressesTheExactProfileAndStoredChatEvenWhenHidden() = runTest {
        val t = FakeTransport()
        val ref = ChatRef("example-profile", "a/b c")
        val path = "/api/sessions/a%2Fb%20c"
        t.onRest("GET", path, ok("""{"id":"a/b c","hidden":true,"pinned":true}"""), status(404, "{}"))
        assertEquals(true, SessionWrite.readPinned(t, ref))
        assertNull(SessionWrite.readPinned(t, ref))
        assertEquals(List(2) { FakeTransport.Rest("GET", path, listOf("profile" to "example-profile"), null) }, t.rests)
        assertTrue(t.calls.isEmpty())
    }

    @Test fun anIdIsPathEncoded() = runTest {
        assertEquals("/api/sessions/a%2Fb%20c", SessionWrite.path("a/b c"))
    }

    @Test fun deleteCarriesTheFenceInItsQuery() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok("""{"exists":true,"runtime_revision":3}"""))
        t.onRest("DELETE", "/api/sessions/s-trip", ok())
        SessionWrite.delete(t, "s-trip", "research")
        val q = t.writes("DELETE").single().query.toMap()
        assertEquals("research", q["profile"])
        assertEquals("3", q["expected_revision"])
        assertFalse("expected_generation" in q)
        assertTrue(q["request_id"]!!.isNotEmpty())
    }

    @Test fun anOlderGatewayWithoutSnapshotsIsUnfenced() = runTest {
        for (missing in listOf(404, 405)) {
            val t = FakeTransport()
            t.onRest("GET", "/mutation-snapshot", status(missing, "Not Found"))
            t.onRest("PATCH", "/api/sessions/s-garden", ok())
            SessionWrite.patch(t, "s-garden", "default", pinned)
            val body = t.writes("PATCH").single().body!!.jsonObject
            assertEquals(setOf("pinned", "profile"), body.keys)
        }
        assertEquals(SessionWrite.Snapshot.Unfenced, SessionWrite.read("""{"ok":true}"""))
        assertEquals(SessionWrite.Snapshot.Unfenced, SessionWrite.read("""{"exists":true,"runtime_revision":"7"}"""))
    }

    @Test fun anAbsentChatIsDeletedAlreadyButCannotBeEdited() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok("""{"exists":false,"runtime_revision":0}"""))
        val gone = SessionWrite.delete(t, "s-gone", "default")
        assertEquals(JsonPrimitive(true), gone!!.jsonObject["already_absent"])
        assertTrue(t.writes("DELETE").isEmpty())
        try {
            SessionWrite.patch(t, "s-gone", "default", pinned)
            fail("expected not found")
        } catch (e: SessionHttpError) {
            assertEquals(404, e.status)
        }
    }

    @Test fun aRevisionConflictRetriesOnceWithAFreshSnapshot() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok(snapshot), ok("""{"exists":true,"runtime_revision":8,"runtime_generation":2}"""))
        t.onRest("PATCH", "/api/sessions/s-garden", status(409, """{"detail":"revision_conflict"}"""), ok())
        SessionWrite.patch(t, "s-garden", "default", pinned)
        val sent = t.writes("PATCH")
        assertEquals(2, sent.size)
        assertEquals("8", sent[1].body!!.jsonObject["expected_revision"]!!.jsonPrimitive.content)
        assertTrue(sent[0].body!!.jsonObject["request_id"] != sent[1].body!!.jsonObject["request_id"])
    }

    @Test fun aSecondConflictIsReported() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok(snapshot))
        t.onRest("PATCH", "/api/sessions/s-garden", status(409, """{"detail":"stale_generation"}"""))
        try {
            SessionWrite.patch(t, "s-garden", "default", pinned)
            fail("expected a conflict")
        } catch (e: SessionHttpError) {
            assertEquals("stale_generation", e.detail)
        }
        assertEquals(2, t.writes("PATCH").size)
    }

    @Test fun aLostAnswerReplaysTheSameIdentity() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", ok(snapshot), ok("""{"exists":true,"runtime_revision":99}"""))
        t.onRest("PATCH", "/api/sessions/s-garden", { throw RpcTransportException("timeout") }, ok())
        try {
            SessionWrite.patch(t, "s-garden", "default", pinned)
            fail("expected the transport failure")
        } catch (_: RpcTransportException) {
        }
        SessionWrite.patch(t, "s-garden", "default", pinned)
        val (first, second) = t.writes("PATCH")
        assertEquals(first.body, second.body)
        assertEquals(1, t.rests.count { it.path.endsWith("/mutation-snapshot") })
    }

    @Test fun aBusyChatIsStoppedThenDeleted() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        t.onRest("DELETE", "/api/sessions/s-release", status(409, """{"detail":"session_busy"}"""), ok())
        t.onCall("session.resume", {
            buildJsonObject {
                put("session_id", "rt-1"); put("running", true)
                put("pending", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("admission_id", "adm-1") })))
            }
        })
        t.onCall("prompt.cancel", { JsonObject(emptyMap()) })
        t.onCall("session.interrupt", { JsonObject(emptyMap()) })
        SessionWrite.delete(t, "s-release", "deploys", busyWaits = listOf(1))
        assertEquals(listOf("session.resume", "prompt.cancel", "session.interrupt"), t.calls.map { it.method })
        assertEquals(JsonPrimitive(true), t.calls[0].params["omit_messages"])
        assertEquals("s-release", t.calls[0].params["session_id"]!!.jsonPrimitive.content)
        assertEquals("rt-1", t.calls[2].params["session_id"]!!.jsonPrimitive.content)
        assertEquals("adm-1", t.calls[1].params["admission_id"]!!.jsonPrimitive.content)
        assertEquals(2, t.writes("DELETE").size)
    }

    @Test fun busyWordsAreFriendly() {
        val e = SessionHttpError(409, """{"detail":"session_busy"}""")
        assertTrue(SessionWrite.isBusy(e))
        assertEquals(SessionWrite.BUSY_WORDS, ActionText.reason(e))
    }

    private val refusal = status(409, """{"detail":"Exclusive maintenance refused: profile is owned by a running gateway"}""")

    @Test fun aMaintenanceRefusalArchivesOverTheSocket() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        t.onRest("PATCH", "/api/sessions/s-trip", refusal)
        t.onCall("session.archive", { buildJsonObject { put("ok", true) } })
        SessionWrite.patch(t, "s-trip", "research", buildJsonObject { put("archived", true) })
        val call = t.calls.single()
        assertEquals("session.archive", call.method)
        assertEquals(JsonPrimitive(true), call.params["archived"])
        assertEquals("research", call.params["profile"]!!.jsonPrimitive.content)
    }

    @Test fun aMaintenanceRefusalRenamesThroughAResumedRuntime() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        t.onRest("PATCH", "/api/sessions/s-trip", refusal)
        t.onCall("session.resume", { buildJsonObject { put("session_id", "rt-9") } })
        t.onCall("session.title", { buildJsonObject { put("title", "Lisbon") } })
        SessionWrite.patch(t, "s-trip", "research", buildJsonObject { put("title", "Lisbon") })
        assertEquals(listOf("session.resume", "session.title"), t.calls.map { it.method })
        assertEquals("rt-9", t.calls[1].params["session_id"]!!.jsonPrimitive.content)
    }

    @Test fun aPinKeepsTheRefusalAndAGatewayWithoutTheCallDoesToo() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        t.onRest("PATCH", "/api/sessions/s-trip", refusal)
        for (fields in listOf(pinned, buildJsonObject { put("hidden", true) })) {
            try {
                SessionWrite.patch(t, "s-trip", "research", fields)
                fail("expected the refusal")
            } catch (e: SessionHttpError) {
                assertTrue(SessionWrite.isMaintenanceRefusal(e))
            }
        }
        assertEquals(listOf("session.set_hidden"), t.calls.map { it.method })
    }

    @Test fun aMaintenanceDeleteOfAnAbsentChatCountsAsDeleted() = runTest {
        val t = FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        t.onRest("DELETE", "/api/sessions/s-trip", refusal)
        t.onCall("session.delete", { throw RpcException(4007, "not found") })
        val out = SessionWrite.delete(t, "s-trip", "research")
        assertEquals(JsonPrimitive(true), out!!.jsonObject["already_absent"])
    }

    @Test fun aFailureIsExplained() {
        assertEquals(ActionText.NOT_FOUND, ActionText.reason(SessionHttpError(404, """{"detail":"not_found"}""")))
        assertEquals(ActionText.NO_ANSWER, ActionText.reason(RpcTransportException("timeout")))
        assertEquals(ActionText.CONNECTION_LOST, ActionText.reason(RpcTransportException("socket closed")))
        assertEquals(ActionText.REFUSED, ActionText.reason(SessionHttpError(403, """{"detail":"permission_denied"}""")))
        assertEquals(ActionText.REFUSED_PASSWORD_CHAT, ActionText.reason(RpcException(4003, "permission_denied"), "basic:otto"))
        assertEquals("Your gateway refused the change (HTTP 500).", ActionText.reason(SessionHttpError(500, "")))
        assertNull(SessionHttpError(500, "").detail)
        assertEquals(ActionText.UNSUPPORTED, ActionText.botReason(RpcException(-32602, "invalid params: ui_meta")))
    }
}
