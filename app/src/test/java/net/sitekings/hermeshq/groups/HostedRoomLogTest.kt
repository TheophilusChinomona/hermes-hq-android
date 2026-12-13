package net.sitekings.hermeshq.groups

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.asObj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure half of gateway-hosted group chats, against the shapes iOS's HostedRoomsTests pin. */
class HostedRoomLogTest {
    private fun json(text: String) = HermesJson.parseToJsonElement(text)

    @Test fun yourSendsIdIsTheGatewaysOwn() {
        // Hermes v0.23.1 `user_event_id`, as iOS's test pins it.
        assertEquals(
            "user:5b145d05e5701560f4539c1bd36e5ecd034a444cc407fe320f87a4d58358bf29",
            HostedRoomLog.userEventId("5f0c2a7e-1111-4222-8333-944455556666"),
        )
    }

    @Test fun aListedRoomBecomesARecordWithItsRoster() {
        val raw = json("""{"room_id":"room-1","name":"Launch","latest_seq":7,"revision":3,"members":[
            {"member_id":"otto","profile":"otto","handle":"otto","target":{"kind":"local","profile":"otto"}},
            {"member_id":"wren-laptop","profile":"wren","handle":"wren-laptop","display_name":"Wren · Laptop",
             "target":{"kind":"peer","peer_id":"p1","installation_id":"inst-1","profile":"wren"}}]}""")
        val room = HostedRoomLog.room(raw, owner = "default")!!
        assertEquals("gw:default/room-1", room.key)
        assertEquals("Launch", room.name)
        assertEquals(7, room.latest); assertEquals(3, room.revision); assertEquals(0, room.cursor)
        assertEquals(listOf("otto", "wren"), room.members.map { it.profile })
        assertTrue(room.members[1].peer); assertEquals("wren-laptop", room.members[1].memberId)
        assertNull("a disbanded room is not listed", HostedRoomLog.room(json("""{"room_id":"r","name":"x","disbanded_at":5}"""), "default"))
        assertEquals("Group Chat", HostedRoomLog.room(json("""{"room_id":"r","name":"  "}"""), "default")!!.name)
    }

    @Test fun theLogReadsAsMessagesAndActivity() {
        val members = HostedRoomLog.members(json("""[{"member_id":"otto","profile":"otto"},{"member_id":"ivy","profile":"ivy","display_name":"Ivy"}]"""))
        val events = (json("""[
            {"seq":1,"event_id":"user:a","kind":"message.user","actor":{"kind":"user","id":"desktop"},"payload":{"text":"Plan the trip","thread_id":"t1"},"created_at":1800000000},
            {"seq":2,"event_id":"dmessage:b","kind":"message.member","actor":{"kind":"member","id":"ivy","profile":"ivy"},"payload":{"text":"On it.","thread_id":"t1"},"created_at":1800000001},
            {"seq":3,"event_id":"x","kind":"turn.settled","actor":{"kind":"gateway"},"payload":{"member_id":"ivy","thread_id":"t1"}},
            {"seq":4,"event_id":"y","kind":"turn.failed","actor":{"kind":"gateway"},"payload":{"member_id":"otto","error":"model_unavailable"}},
            {"seq":5,"event_id":"z","kind":"message.user","actor":{"kind":"user","id":"cron:job-1"},"payload":{"text":"Daily post","thread_id":"t2"}},
            {"seq":6,"event_id":"r","kind":"room.renamed","actor":{"kind":"system"},"payload":{"name":"Trip"}}]""") as JsonArray)
        val applied = HostedRoomLog.read(events, members)
        assertEquals(listOf("Plan the trip", "On it.", "Daily post"), applied.entries.map { it.text })
        assertEquals(GroupMessage.Author.YOU, applied.entries[0].author)
        assertEquals(1_800_000_000_000L, applied.entries[0].at)
        assertEquals("t1", applied.entries[0].thread)
        assertEquals(GroupMessage.Author.MEMBER, applied.entries[1].author); assertEquals("ivy", applied.entries[1].member)
        assertEquals("a scheduled post is not yours", GroupMessage.Author.SCHEDULED, applied.entries[2].author)
        assertEquals(listOf(GroupActivity.Kind.REPLIED, GroupActivity.Kind.FAILED), applied.activity.map { it.kind })
        assertEquals("otto", applied.activity[1].member); assertEquals("model unavailable", applied.activity[1].detail)
        assertEquals("Trip", applied.renamed); assertFalse(applied.disbanded)
        assertTrue(HostedRoomLog.read(listOf(buildJsonObject { put("kind", "room.disbanded") }), members).disbanded)
    }

    @Test fun yourOwnSendIsNotAddedTwice() {
        val mine = GroupMessage("client-1", 1, GroupMessage.Author.YOU, text = "hi", thread = "client-1")
        val copy = GroupMessage(HostedRoomLog.userEventId("client-1"), 2, GroupMessage.Author.YOU, text = "hi", thread = "client-1")
        val reply = GroupMessage("dmessage:1", 3, GroupMessage.Author.MEMBER, "ivy", "hello", "client-1")
        val merged = HostedRoomLog.merge(listOf(mine), listOf(copy, reply, reply))
        assertEquals("the bubble keeps its id; the reply comes once", listOf("client-1", "dmessage:1"), merged.map { it.id })
    }

    @Test fun theRosterIsEachBotUnderItsOwnHandle() {
        val roster = HostedRoomLog.roster(listOf(GroupMember("default"), GroupMember("otto", handle = "otto")))!!
        assertEquals(json("""[
            {"member_id":"default","profile":"default","handle":"hermes","target":{"kind":"local","profile":"default"}},
            {"member_id":"otto","profile":"otto","handle":"otto","target":{"kind":"local","profile":"otto"}}]"""), roster)
        assertNull("one bot is not a gateway room", HostedRoomLog.roster(listOf(GroupMember("otto"))))
        assertNull("six at most", HostedRoomLog.roster((1..7).map { GroupMember("b$it") }))
        assertNull("handles are distinct", HostedRoomLog.roster(listOf(GroupMember("otto"), GroupMember("ivy", handle = "Otto"))))
        assertNull("@everyone is reserved", HostedRoomLog.roster(listOf(GroupMember("otto"), GroupMember("ivy", handle = "everyone"))))
        assertNull("not a gateway identifier", HostedRoomLog.roster(listOf(GroupMember("otto"), GroupMember("my bot"))))
        assertNull("a lent member is never driven here", HostedRoomLog.roster(listOf(GroupMember("otto"), GroupMember("wren", peer = true))))
    }

    @Test fun aGatewayHostsOnlyWithItsDriverUpAndEveryBotSeatable() {
        fun caps(text: String) = json(text).asObj()!!
        assertTrue(HostedRoomLog.canHost(caps("""{"driver":true}"""), listOf("otto", "ivy")))
        assertFalse(HostedRoomLog.canHost(caps("""{"driver":false,"persistent_process":true}"""), listOf("otto", "ivy")))
        assertFalse(HostedRoomLog.canHost(caps("""{"driver":true,"methods":["groups.list"]}"""), listOf("otto", "ivy")))
        assertTrue(HostedRoomLog.canHost(caps("""{"driver":true,"seatable_profiles":["ivy","otto","default"]}"""), listOf("otto", "ivy")))
        assertFalse(HostedRoomLog.canHost(caps("""{"driver":true,"seatable_profiles":["otto"]}"""), listOf("otto", "ivy")))
        assertFalse(HostedRoomLog.canHost(JsonObject(emptyMap()), listOf("otto", "ivy")))
    }

    @Test fun refusalsReadAsWords() {
        assertEquals("This group chat is gone from Hermes.", HostedRoomLog.words(RpcException(4004, "not_found")))
        assertEquals("too many rooms", HostedRoomLog.words(RpcException(4001, "too_many_rooms")))
        assertEquals("This host has too many active Group Chats.", HostedRoomLog.words(RpcException(4001, "This host has too many active Group Chats.")))
        assertEquals("Couldn’t reach Hermes.", HostedRoomLog.words(RpcTransportException("timeout")))
        assertTrue(HostedRoomLog.isUnsupported(RpcException(-32601, "unknown method")))
        assertFalse(HostedRoomLog.isUnsupported(RpcException(4001, "busy")))
        assertTrue(HostedRoomLog.isSlashCommand(" /model gpt"))
        assertFalse(HostedRoomLog.isSlashCommand("half/half"))
        assertNotNull(Regex("^r[0-9a-z]+-[0-9a-z]{5}$").find(HostedRoomLog.newRoomId()))
    }

    @Test fun theRowAndTitleWords() {
        val room = HostedRoom("default", "r", "Launch", listOf(GroupMember("nova"), GroupMember("quill")))
        val labels = mapOf("nova" to "Nova", "quill" to "Quill")
        assertEquals(GroupWords.Line("2 bots", GroupWords.Tone.SECONDARY), GroupWords.secondLine(room, labels))
        val said = room.copy(log = listOf(GroupMessage("1", 1, GroupMessage.Author.MEMBER, "nova", "**Ready** to\nship")))
        assertEquals("Nova: Ready to ship", GroupWords.secondLine(said, labels).text)
        val working = room.copy(running = true, turn = "quill")
        assertEquals(GroupWords.Line("Quill is replying…", GroupWords.Tone.TINT), GroupWords.secondLine(working, labels))
        assertEquals("Quill is replying…", GroupWords.typing(working, labels))
        assertEquals("Waiting for your reply", GroupWords.statusLine(working.copy(waitingOnUser = true), labels, offline = false))
        assertEquals("Nova, Quill", GroupWords.statusLine(room, labels, offline = false))
        assertEquals("Offline", GroupWords.statusLine(room, labels, offline = true))
        assertNull(GroupWords.typing(room, labels))
    }
}
