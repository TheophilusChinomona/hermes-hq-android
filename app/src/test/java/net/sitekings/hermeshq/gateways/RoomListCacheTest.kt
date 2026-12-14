package net.sitekings.hermeshq.gateways

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.row
import net.sitekings.hermeshq.groups.GroupMember
import net.sitekings.hermeshq.groups.GroupMessage
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.groups.HostedRooms
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.SavedCookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [all-gateways] Another gateway's room list on disk: one file per gateway named by its full account key's SHA-256, no
 * message text kept, and a gateway not connected yet this run shows its cached rooms in the merged list. Invented data.
 */
class RoomListCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun tearDown() { scope.cancel(); CloudSleepTracker.reset() }

    private fun account(host: String, label: String, signedIn: Boolean = true) = GatewayAccount(
        "https://$host", "qa", label = label, cookies = if (signedIn) listOf(SavedCookie("session", "v-$host", host, "/")) else emptyList(),
    )

    private val studio = account("studio.example.com", "Mac Studio")
    private val home = account("home.example.com", "Home Server")

    private fun room(owner: String, id: String, name: String, at: Long, text: String = "Lunch at noon?") = HostedRoom(
        owner = owner, roomId = id, name = name,
        members = listOf(GroupMember(owner), GroupMember("ivy", displayName = "Ivy"), GroupMember("rex", peer = true)),
        cursor = 4, latest = 7, revision = 2, unread = true,
        log = listOf(GroupMessage(id = "m1", at = at, author = GroupMessage.Author.MEMBER, member = owner, text = text)),
    )

    @Test fun eachGatewayHasItsOwnFileNamedByItsWholeKey() {
        val cache = RoomListCache(tmp.root)
        assertEquals("rooms-${AccountScope.id(home.key)}.json", cache.file(home.key).name)
        assertEquals("lists", cache.file(home.key).parentFile!!.name)
        // Two sign-ins to one computer (different users) never share a file.
        val other = GatewayAccount(home.url, "sam", label = "Home Server")
        assertFalse(cache.file(home.key).name == cache.file(other.key).name)
        assertFalse(cache.file(home.key).name.contains("home.example.com"))

        cache.write(home.key, listOf(room("default", "r1", "Home Crew", 1_700_000_000_000)))
        cache.write(other.key, listOf(room("default", "r9", "Sam's Crew", 1_700_000_100_000)))
        assertEquals(listOf("Home Crew"), cache.read(home.key).map { it.name })
        assertEquals(listOf("Sam's Crew"), cache.read(other.key).map { it.name })
        cache.remove(home.key)
        assertTrue(cache.read(home.key).isEmpty())
        assertEquals(1, cache.read(other.key).size)
    }

    @Test fun onlyWhatTheRowNeedsIsKept() {
        val cache = RoomListCache(tmp.root)
        cache.write(home.key, listOf(room("default", "r1", "Home Crew", 1_700_000_000_000, text = "The garage code is 4821")))
        val raw = cache.file(home.key).readText()
        assertFalse(raw.contains("garage")) // never a message's text
        val back = cache.read(home.key).single()
        assertEquals(HostedRoom.key("default", "r1"), back.key)
        assertEquals("Home Crew", back.name)
        assertEquals(listOf("default", "ivy", "rex"), back.members.map { it.profile })
        assertEquals("Ivy", back.members[1].displayName)
        assertTrue(back.members[2].peer)
        assertEquals(7, back.latest); assertEquals(2, back.revision); assertEquals(0, back.cursor)
        assertTrue(back.unread)
        assertTrue(back.log.isEmpty())
        assertEquals(1_700_000_000_000, back.lastAt) // still sorts by when it last spoke
    }

    @Test fun aDamagedOrNewerFileIsNoRooms() {
        val cache = RoomListCache(tmp.root)
        cache.file(home.key).apply { parentFile!!.mkdirs(); writeText("{not json") }
        assertTrue(cache.read(home.key).isEmpty())
        cache.file(home.key).writeText("""{"v":99,"rooms":[{"owner":"default","room_id":"r1","name":"X"}]}""")
        assertTrue(cache.read(home.key).isEmpty())
        cache.file(home.key).writeText("""{"v":1,"rooms":[{"owner":"","room_id":"r1"},{"owner":"default","room_id":"r2","name":" "}]}""")
        assertEquals(listOf("Group Chat"), cache.read(home.key).map { it.name })
    }

    private class Link(val rooms: () -> JsonElement) : SecondaryLink {
        override val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Connecting)
        override val readyCount = MutableStateFlow(0)
        override fun start() { link.value = GatewayConnection.Link.Ready; readyCount.value++ }
        override fun pause() {}
        override fun resume() {}
        override fun stop() {}
        override suspend fun profiles(): JsonElement = buildJsonObject { put("profiles", JsonArray(listOf(row("default", "d", 5.0)))) }
        override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement =
            if (method == "groups.list") rooms() else JsonObject(emptyMap())
    }

    private fun listing(vararg names: Pair<String, String>) = buildJsonObject {
        put("rooms", buildJsonArray {
            for ((id, name) in names) add(buildJsonObject {
                put("room_id", id); put("name", name)
                put("members", buildJsonArray { add(buildJsonObject { put("profile", "default") }); add(buildJsonObject { put("profile", "ivy") }) })
            })
        })
    }

    private fun pool(saved: List<GatewayAccount>, cache: RoomListCache, rooms: () -> JsonElement) = MultiGatewayPool(
        scope, { saved },
        makeLink = { _, _ -> Link(rooms) },
        cachedBots = { emptyList() }, saveRoster = { _, _ -> }, unreadOf = { _, _ -> emptySet() },
        makeRooms = { link, s, profiles -> HostedRooms({ m, p, t -> link.call(m, p, t) }, emptyFlow(), profiles, owner = { null }, s) },
        cachedRooms = { cache.read(it.key) }, saveRooms = { a, r -> cache.write(a.key, r) },
    )

    private fun <T> emptyFlow() = kotlinx.coroutines.flow.emptyFlow<T>()

    @Test fun aGatewayNotConnectedYetShowsItsCachedRooms() {
        val cache = RoomListCache(tmp.root)
        val signedOut = account("home.example.com", "Home Server", signedIn = false)
        cache.write(signedOut.key, listOf(room("default", "r1", "Home Crew", 1_700_000_000_000)))
        val p = pool(listOf(studio, signedOut), cache) { error("never dialled") }
        p.reconcile(studio.key, enabled = true)
        val ctx = p.context(signedOut.key)!!
        assertFalse(ctx.hasLiveLink)
        assertEquals(listOf("Home Crew"), ctx.rooms.map { it.name })
        assertEquals(1, ctx.unreadCount) // its cached unread dot counts too
    }

    @Test fun aListingReplacesTheCacheAndIsWrittenBack() {
        val cache = RoomListCache(tmp.root)
        cache.write(home.key, listOf(room("default", "old", "Old Crew", 1_700_000_000_000)))
        val p = pool(listOf(studio, home), cache) { listing("r1" to "Home Crew", "r2" to "Garden Club") }
        p.reconcile(studio.key, enabled = true)
        val ctx = p.context(home.key)!!
        assertTrue(ctx.hasLiveLink)
        assertEquals(setOf("Home Crew", "Garden Club"), ctx.rooms.map { it.name }.toSet())
        assertEquals(setOf("Home Crew", "Garden Club"), cache.read(home.key).map { it.name }.toSet())
        // The gateway in use is never cached here (its rooms are its own model's).
        assertTrue(cache.read(studio.key).isEmpty())
    }
}
