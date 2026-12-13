package net.sitekings.hermeshq.demo

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.groups.GroupMember
import net.sitekings.hermeshq.groups.HostedRoomLog
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The demo gateway's group chat: "Launch crew" is listed, reads, answers a send and takes the room's writes. */
class DemoGroupsTest {
    private val demo = DemoGateway()
    private fun rpc(method: String, params: JsonObject = JsonObject(emptyMap())) = demo.rpc(method, params).asObj()!!
    private fun params(vararg pairs: Pair<String, Any>) = buildJsonObject {
        put("profile", "default"); put("room_id", DemoGroups.LAUNCH_ROOM)
        pairs.forEach { (k, v) -> when (v) { is String -> put(k, v); is Int -> put(k, v); is JsonObject -> put(k, v); is JsonArray -> put(k, v) } }
    }

    @Test fun launchCrewIsListedUnderAtlasAndReadsAsMessages() {
        val listed = rpc("groups.list", buildJsonObject { put("profile", "default") }).arr("rooms")!!
        val launch = HostedRoomLog.room(listed.single(), "default")!!
        assertEquals("Launch crew", launch.name)
        assertEquals(listOf("nova", "quill", "scout"), launch.members.map { it.profile })
        assertTrue("other bots own no rooms", rpc("groups.list", buildJsonObject { put("profile", "nova") }).arr("rooms")!!.isEmpty())
        val log = rpc("groups.log", params("since_seq" to 0))
        val applied = HostedRoomLog.read(log.arr("events")!!, launch.members)
        assertEquals(4, applied.entries.size)
        assertEquals(listOf("quill", "scout", "nova"), applied.entries.drop(1).map { it.member })
        assertFalse(rpc("groups.state", params()).obj("driver_status")!!.bool("working")!!)
        assertTrue(HostedRoomLog.canHost(rpc("groups.capabilities", buildJsonObject { put("profile", "default") }), listOf("nova", "sage")))
    }

    @Test fun aSendIsAnsweredByABotAMomentLater() = runBlocking {
        val sent = rpc("groups.send", params("event_id" to "client-1", "payload" to buildJsonObject { put("text", "Ship it?"); put("thread_id", "client-1") }))
        assertEquals(true, sent.bool("accepted"))
        assertEquals("nova", rpc("groups.state", params()).obj("driver_status")!!.arr("member_activity")!!.single().asObj()!!.str("member_id"))
        withTimeout(5_000) {
            while (rpc("groups.state", params()).obj("driver_status")!!.bool("working") == true) delay(50)
        }
        val events = rpc("groups.log", params("since_seq" to 4)).arr("events")!!
        val applied = HostedRoomLog.read(events, HostedRoomLog.members(rpc("groups.state", params()).obj("room")!!["members"]))
        assertEquals(HostedRoomLog.userEventId("client-1"), applied.entries[0].id)
        assertEquals("nova", applied.entries[1].member)
        // The same event id again is the same message.
        rpc("groups.send", params("event_id" to "client-1", "payload" to buildJsonObject { put("text", "Ship it?") }))
        assertEquals(events.size, rpc("groups.log", params("since_seq" to 4)).arr("events")!!.size)
    }

    @Test fun renameMembersAndDisband() {
        assertEquals("Launch Day", rpc("groups.rename", params("event_id" to "e", "name" to "Launch Day")).obj("room")!!.str("name"))
        val roster = HostedRoomLog.roster(listOf(GroupMember("nova"), GroupMember("sage")))!!
        try {
            rpc("groups.members.update", params("event_id" to "e2", "expected_revision" to 1, "members" to roster))
            fail("a stale revision is refused")
        } catch (e: DemoGateway.RpcError) { assertEquals("revision_conflict", e.message) }
        val updated = rpc("groups.members.update", params("event_id" to "e3", "expected_revision" to 2, "members" to roster)).obj("room")!!
        assertEquals(listOf("nova", "sage"), HostedRoomLog.members(updated["members"]).map { it.profile })
        rpc("groups.disband", params("cancel_id" to "c"))
        assertTrue(rpc("groups.list", buildJsonObject { put("profile", "default") }).arr("rooms")!!.isEmpty())
        try { rpc("groups.log", params("since_seq" to 0)); fail("gone") } catch (e: DemoGateway.RpcError) { assertEquals("not_found", e.message) }
    }

    @Test fun aNewRoomIsMadeOnceForItsId() {
        val members = HostedRoomLog.roster(listOf(GroupMember("juniper"), GroupMember("ledger")))!!
        val make = buildJsonObject { put("profile", "default"); put("room_id", "r-new"); put("name", "Budget"); put("members", members) }
        rpc("groups.create", make); rpc("groups.create", make)
        val names = rpc("groups.list", buildJsonObject { put("profile", "default") }).arr("rooms")!!.map { it.asObj()!!.str("name") }
        assertEquals(listOf("Launch crew", "Budget"), names)
    }
}
