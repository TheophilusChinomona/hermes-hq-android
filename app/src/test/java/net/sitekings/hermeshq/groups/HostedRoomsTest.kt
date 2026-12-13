package net.sitekings.hermeshq.groups

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Gateway-hosted rooms against a scripted gateway (iOS HostedRoomsTests' `HostedFakeGateway`): one room "Otto & Ivy"
 * owned by `default`, seated otto and ivy. [HostedRooms] runs on one dedicated thread, as the app runs it on Main.
 */
class HostedRoomsTest {
    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "rooms").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val events = MutableSharedFlow<GatewayEvent>(extraBufferCapacity = 16)

    @After fun tearDown() { scope.cancel(); thread.close() }

    private class Fake {
        val lock = Any()
        val log = ArrayList<JsonObject>()
        var name = "Otto & Ivy"
        var gone = false
        var working = false
        var revision = 1
        val calls = ArrayList<Pair<String, JsonObject>>()
        val handlers = HashMap<String, (JsonObject) -> JsonElement>()

        fun add(kind: String, actor: JsonObject, payload: JsonObject, id: String? = null) = synchronized(lock) {
            val seq = log.size + 1
            log += buildJsonObject {
                put("seq", seq); put("event_id", id ?: "e$seq"); put("kind", kind); put("actor", actor); put("payload", payload)
                put("created_at", 1_800_000_000 + seq)
            }
        }

        val members: JsonElement = HermesJson.parseToJsonElement("""[
            {"member_id":"otto","profile":"otto","handle":"otto","target":{"kind":"local","profile":"otto"}},
            {"member_id":"ivy","profile":"ivy","handle":"ivy","display_name":"Ivy","target":{"kind":"local","profile":"ivy"}}]""")

        fun room() = buildJsonObject {
            put("room_id", "room-1"); put("name", name); put("members", members); put("revision", revision); put("latest_seq", log.size)
        }

        fun calls(method: String) = synchronized(lock) { calls.filter { it.first == method }.map { it.second } }

        init {
            handlers["groups.list"] = { p -> buildJsonObject { put("rooms", JsonArray(if (p.str("profile") == "default" && !gone) listOf(room()) else emptyList())) } }
            handlers["groups.log"] = { p ->
                val since = p.int("since_seq") ?: 0
                buildJsonObject {
                    put("events", JsonArray(log.drop(since))); put("cursor", log.size); put("latest_seq", log.size); put("has_more", false)
                    put("authority", buildJsonObject { put("gateway_id", "install:x"); put("epoch", 1) })
                }
            }
            handlers["groups.state"] = {
                buildJsonObject {
                    put("room", room())
                    put("driver_status", buildJsonObject {
                        put("working", working)
                        put("member_activity", buildJsonArray {
                            if (working) add(buildJsonObject { put("member_id", "ivy"); put("status", "running"); put("thread_id", "t") })
                        })
                        put("pending_actions", JsonArray(emptyList()))
                    })
                }
            }
            handlers["groups.send"] = { p ->
                val client = p.str("event_id") ?: ""
                val thread = p.obj("payload")?.str("thread_id") ?: ""
                add("message.user", buildJsonObject { put("kind", "user"); put("id", "desktop") },
                    buildJsonObject { put("text", p.obj("payload")?.str("text") ?: ""); put("thread_id", thread) }, HostedRoomLog.userEventId(client))
                add("message.member", buildJsonObject { put("kind", "member"); put("id", "ivy"); put("profile", "ivy") },
                    buildJsonObject { put("text", "Hi from Ivy"); put("thread_id", thread) })
                buildJsonObject { put("accepted", true); put("client_event_id", client) }
            }
            handlers["groups.rename"] = { p -> name = p.str("name") ?: name; buildJsonObject { put("room", room()) } }
            handlers["groups.disband"] = { gone = true; buildJsonObject { put("room_id", "room-1") } }
            handlers["groups.stop"] = { buildJsonObject { put("cancelled", 1) } }
            handlers["groups.members.update"] = { revision++; buildJsonObject { put("room", room()) } }
        }

        fun answer(method: String, params: JsonObject): JsonElement {
            val handler = synchronized(lock) { calls += method to params; handlers[method] } ?: throw RpcException(-32601, "unknown method $method")
            return synchronized(lock) { handler(params) }
        }
    }

    private val fake = Fake()

    private fun rooms(profiles: List<String> = listOf("default", "otto", "ivy")) = HostedRooms(
        call = { m, p, _ -> fake.answer(m, p) }, events = events, profiles = { profiles }, owner = { "default" }, scope = scope,
    ).also { it.pollEveryMs = 30 }

    private suspend fun <T> on(work: suspend () -> T): T = withContext(thread) { work() }

    private suspend fun until(what: String, timeoutMs: Long = 5_000, check: () -> Boolean) {
        try { withTimeout(timeoutMs) { while (!check()) delay(10) } } catch (_: Exception) { fail("timed out waiting for $what") }
    }

    private val key = "gw:default/room-1"

    @Test fun aRoomMadeInHermesDesktopIsListedAndRead() = runBlocking {
        fake.add("message.user", buildJsonObject { put("kind", "user"); put("id", "desktop") }, buildJsonObject { put("text", "From the desktop"); put("thread_id", "t0") })
        fake.add("message.member", buildJsonObject { put("kind", "member"); put("id", "otto"); put("profile", "otto") }, buildJsonObject { put("text", "Otto here") })
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the log") { rooms.room(key)?.log?.size == 2 }
        val room = rooms.room(key)!!
        assertEquals("Otto & Ivy", room.name); assertEquals(2, room.cursor)
        assertFalse("the first read of a room is not news", room.unread)
        assertEquals(listOf(key), rooms.roomsOf("ivy").map { it.key })
        assertEquals("each bot's gateway is asked", setOf("default", "otto", "ivy"), fake.calls("groups.list").map { it.str("profile") }.toSet())
        on { rooms.shutdown() }
    }

    @Test fun aSendGoesToTheGatewayAndTheReplyArrivesOnce() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        on { rooms.roomShown(key, true) }
        val sent = on { rooms.send("Hello both", key) } as HostedRooms.SendOutcome.Sent
        until("the reply") { rooms.room(key)?.log?.any { it.text == "Hi from Ivy" } == true }
        val log = rooms.room(key)!!.log
        assertEquals("your bubble once, the reply once", listOf("Hello both", "Hi from Ivy"), log.map { it.text })
        assertEquals(sent.entryId, log[0].id)
        val send = fake.calls("groups.send").single()
        assertEquals("default", send.str("profile")); assertEquals("room-1", send.str("room_id")); assertEquals(sent.entryId, send.str("event_id"))
        assertEquals(buildJsonObject { put("text", "Hello both"); put("thread_id", sent.entryId) }, send.obj("payload"))
        assertFalse("an open room's reply is not unread", rooms.room(key)!!.unread)
        on { rooms.roomShown(key, false); rooms.shutdown() }
    }

    @Test fun aRefusedSendIsUndeliveredAndTryAgainUsesTheSameId() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        var refuse = true
        val accept = fake.handlers.getValue("groups.send")
        fake.handlers["groups.send"] = { p -> if (refuse) throw RpcException(4001, "This host has too many active Group Chats.") else accept(p) }
        val sent = on { rooms.send("Hello", key) } as HostedRooms.SendOutcome.Sent
        until("the refusal") { rooms.room(key)?.undelivered?.get(sent.entryId) != null }
        assertEquals("This host has too many active Group Chats.", rooms.room(key)!!.undelivered[sent.entryId])
        refuse = false
        on { rooms.retry(sent.entryId, key) }
        until("the retry") { fake.calls("groups.send").size == 2 && rooms.room(key)?.undelivered?.isEmpty() == true }
        assertEquals(listOf(sent.entryId, sent.entryId), fake.calls("groups.send").map { it.str("event_id") })
        on { rooms.shutdown() }
    }

    @Test fun slashCommandsAndEmptyRoomsAreRefusedHere() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        assertEquals(HostedRooms.SendOutcome.SlashCommand, on { rooms.send("/model", key) })
        assertTrue(fake.calls("groups.send").isEmpty())
        on { rooms.shutdown() }
    }

    @Test fun renameStopMembersAndDeleteGoToTheGateway() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        on { rooms.rename(key, "Trip Planning") }
        assertEquals("Trip Planning", rooms.room(key)!!.name)
        assertEquals("Trip Planning", fake.calls("groups.rename").single().str("name"))
        assertTrue(on { rooms.stop(key) })
        assertNotNull(fake.calls("groups.stop").single().str("cancel_id"))
        on { rooms.updateMembers(key, listOf(GroupMember("otto"), GroupMember("ivy"), GroupMember("default"))) }
        val update = fake.calls("groups.members.update").single()
        assertEquals(1, update.int("expected_revision"))
        assertEquals(listOf("otto", "ivy", "default"), (update["members"] as JsonArray).map { (it as JsonObject).str("profile") })
        assertEquals("hermes", ((update["members"] as JsonArray)[2] as JsonObject).str("handle"))
        until("the new revision") { rooms.room(key)?.revision == 2 }
        on { rooms.disband(key) }
        assertNull(rooms.room(key)); assertEquals(1, fake.calls("groups.disband").size)
        // Gone elsewhere: the next listing does not bring it back.
        on { rooms.refresh(force = true) }
        delay(150)
        assertNull(rooms.room(key))
        on { rooms.shutdown() }
    }

    @Test fun aRefusedRenameSaysWhy() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        fake.handlers["groups.rename"] = { throw RpcException(4003, "permission_denied") }
        try {
            on { rooms.rename(key, "Nope") }
            fail("the rename should be refused")
        } catch (e: GroupWriteError) {
            assertEquals("Couldn’t Rename Otto & Ivy", e.title)
            assertEquals("This sign-in can’t change this group chat.", e.reason)
        }
        on { rooms.shutdown() }
    }

    @Test fun whoIsWorkingComesFromTheGatewaysState() = runBlocking {
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the room") { rooms.room(key) != null }
        fake.working = true
        on { rooms.roomShown(key, true) }
        until("working") { rooms.room(key)?.running == true && rooms.room(key)?.turn == "ivy" }
        fake.working = false
        until("idle") { rooms.room(key)?.running == false }
        on { rooms.shutdown() }
    }

    @Test fun anOlderHermesWithoutGroupMethodsIsNotAskedAgain() = runBlocking {
        fake.handlers.remove("groups.list")
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("three listings") { fake.calls("groups.list").size == 3 }
        delay(100)
        on { rooms.refresh(force = true) }
        delay(150)
        assertEquals(3, fake.calls("groups.list").size)
        assertTrue(rooms.rooms.value.isEmpty())
        on { rooms.shutdown() }
    }

    @Test fun aNewGroupChatIsMadeOnTheGatewayAndTryAgainAsksForTheSameRoom() = runBlocking {
        var lose = true
        fake.handlers["groups.capabilities"] = { buildJsonObject { put("driver", true); put("methods", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("groups.create")) }) } }
        fake.handlers["groups.create"] = { p ->
            if (lose) throw RpcTransportException("connection lost")
            buildJsonObject {
                put("room", buildJsonObject {
                    put("room_id", p.str("room_id") ?: ""); put("name", p.str("name") ?: ""); put("members", p["members"]!!); put("revision", 1); put("latest_seq", 0)
                })
            }
        }
        val rooms = rooms()
        try { on { rooms.create("Trip", listOf(GroupMember("ivy"), GroupMember("otto"))) }; fail("no answer came") } catch (e: GroupWriteError) {
            assertEquals("Couldn’t Create Trip", e.title)
        }
        lose = false
        val made = on { rooms.create("Trip", listOf(GroupMember("ivy"), GroupMember("otto"))) }
        val ids = fake.calls("groups.create").map { it.str("room_id") }
        assertEquals("the same room, not a second one", 2, ids.size); assertEquals(ids[0], ids[1])
        assertEquals("gw:default/${ids[0]}", made)
        val create = fake.calls("groups.create").last()
        assertEquals("default", create.str("profile")); assertEquals("Trip", create.str("name"))
        assertEquals(listOf("ivy", "otto"), (create["members"] as JsonArray).map { (it as JsonObject).str("profile") })
        assertEquals(listOf("ivy", "otto"), rooms.room(made)!!.members.map { it.profile })
        // A gateway without a room driver can't run one: said so, nothing made.
        fake.handlers["groups.capabilities"] = { buildJsonObject { put("driver", false) } }
        try { on { rooms.create("Other", listOf(GroupMember("ivy"), GroupMember("otto"))) }; fail("refused") } catch (e: GroupWriteError) {
            assertEquals(HostedRooms.CANT_HOST, e.reason)
        }
        assertEquals(2, fake.calls("groups.create").size)
        on { rooms.shutdown() }
    }

    @Test fun groupsChangedReadsTheRoomsItNamesOnce() = runBlocking {
        fake.add("message.user", buildJsonObject { put("kind", "user"); put("id", "desktop") }, buildJsonObject { put("text", "Morning") })
        val rooms = rooms()
        on { rooms.refresh(force = true) }
        until("the first read") { rooms.room(key)?.log?.size == 1 }
        fake.add("message.member", buildJsonObject { put("kind", "member"); put("id", "otto"); put("profile", "otto") }, buildJsonObject { put("text", "News") })
        val payload = buildJsonObject { put("broadcast_id", "b1"); put("room_ids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("room-1")) }) }
        events.emit(GatewayEvent("groups.changed", "", payload, null))
        until("the news") { rooms.room(key)?.log?.any { it.text == "News" } == true }
        assertTrue("news in a room not on screen is unread", rooms.room(key)!!.unread)
        val reads = fake.calls("groups.log").size
        events.emit(GatewayEvent("groups.changed", "", payload, null)) // the same broadcast again
        val other = buildJsonObject { put("broadcast_id", "b2"); put("room_ids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("elsewhere")) }) }
        events.emit(GatewayEvent("groups.changed", "", other, null))
        delay(150)
        assertEquals(reads, fake.calls("groups.log").size)
        on { rooms.shutdown() }
    }
}
