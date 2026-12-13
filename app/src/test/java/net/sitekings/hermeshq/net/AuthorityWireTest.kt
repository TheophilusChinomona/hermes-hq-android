package net.sitekings.hermeshq.net

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorityWireTest {
    private val submit = buildJsonObject { put("session_id", "rt1"); put("text", "hi"); put("submission_id", "hq-1") }

    @Test fun plainSidecarDropsSubmissionId() {
        val (verb, wire) = AuthorityWire.adapt("prompt.submit", submit, authority = false)
        assertEquals("prompt.submit", verb)
        assertFalse(wire.containsKey("submission_id"))
        assertEquals("hi", wire.str("text"))
    }

    @Test fun authorityKeepsOrAddsSubmissionId() {
        assertEquals("hq-1", AuthorityWire.adapt("prompt.submit", submit, authority = true).second.str("submission_id"))
        val bare = buildJsonObject { put("session_id", "rt1"); put("text", "hi") }
        assertTrue(AuthorityWire.adapt("prompt.submit", bare, authority = true).second.str("submission_id")!!.startsWith("hq-"))
    }

    @Test fun authorityTurnControlsNameTheGeneration() {
        val redirect = buildJsonObject { put("session_id", "rt1"); put("text", "stop") }
        assertEquals(7, AuthorityWire.adapt("session.redirect", redirect, true, generation = 7).second.int("execution_generation"))
        assertNull(AuthorityWire.adapt("session.redirect", redirect, false, generation = 7).second["execution_generation"])
    }

    @Test fun authorityRenamesAndReshapes() {
        assertEquals("session.resume", AuthorityWire.adapt("session.activate", submit, true).first)
        val approval = buildJsonObject { put("request_id", "p9"); put("all", true); put("choice", "once") }
        val a = AuthorityWire.adapt("approval.respond", approval, true).second
        assertEquals("p9", a.str("prompt_id")); assertNull(a["request_id"]); assertNull(a["all"])
        val create = buildJsonObject { put("idempotency_key", "k"); put("room_plumbing", true); put("cols", 80); put("source", "desktop") }
        val c = AuthorityWire.adapt("session.create", create, true).second
        assertEquals("k", c.str("request_id")); assertEquals(JsonPrimitive(true), c["follow_profile_config"])
        assertEquals("gui", c.str("source")); assertNull(c["cols"]); assertNull(c["room_plumbing"])
    }

    @Test fun plainSidecarDropsHoldQueue() {
        val p = buildJsonObject { put("session_id", "rt1"); put("hold_queue", true) }
        assertFalse(AuthorityWire.adapt("session.interrupt", p, false).second.containsKey("hold_queue"))
    }

    /** [groups] iOS AuthorityWire leaves the `groups.*` verbs as they are on both sockets: their keys go out unchanged. */
    @Test fun groupVerbsPassThroughBothSockets() {
        val send = buildJsonObject {
            put("profile", "default"); put("room_id", "room-1"); put("event_id", "e1")
            put("payload", buildJsonObject { put("text", "hi"); put("thread_id", "t1") })
        }
        val verbs = listOf("groups.list", "groups.create", "groups.send", "groups.log", "groups.state", "groups.stop", "groups.rename",
            "groups.disband", "groups.members.update", "groups.capabilities")
        for (verb in verbs) for (authority in listOf(true, false)) {
            assertEquals(verb to send, AuthorityWire.adapt(verb, send, authority, generation = 3))
        }
    }
}
