package net.sitekings.hermeshq.gateways

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.bots
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.row
import net.sitekings.hermeshq.groups.GroupMember
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.groups.HostedRooms
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.SavedCookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A pooled gateway's turn ends reach AppModel tagged with that gateway (and only while its socket lives), and its group
 * chats come over its own socket into the merged list, where a room key shared by two gateways stays two rows.
 */
class SecondaryTurnsAndRoomsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun tearDown() { scope.cancel(); CloudSleepTracker.reset() }

    private fun account(host: String, label: String) = GatewayAccount(
        "https://$host", "qa", label = label, cookies = listOf(SavedCookie("session", "v-$host", host, "/")),
    )

    private val studio = account("studio.example.com", "Mac Studio")
    private val home = account("home.example.com", "Home Server")
    private val lab = account("lab.example.com", "Lab")

    private class Link(val profiles: JsonElement, val rooms: (String) -> JsonElement) : SecondaryLink {
        override val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Connecting)
        override val readyCount = MutableStateFlow(0)
        val frames = MutableSharedFlow<GatewayEvent>(extraBufferCapacity = 16)
        override val events get() = frames
        val calls = ArrayList<String>()
        override fun start() { link.value = GatewayConnection.Link.Ready; readyCount.value++ }
        override fun pause() { link.value = GatewayConnection.Link.Paused }
        override fun resume() { link.value = GatewayConnection.Link.Ready }
        override fun stop() {}
        override suspend fun profiles() = profiles
        override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement {
            calls += method
            return if (method == "groups.list") rooms(params["profile"]!!.toString().trim('"')) else JsonObject(emptyMap())
        }
    }

    private fun roster(vararg rows: JsonObject) = buildJsonObject { put("profiles", JsonArray(rows.toList())) }
    private fun roomList(id: String, name: String, vararg members: String) = buildJsonObject {
        put("rooms", buildJsonArray {
            add(buildJsonObject {
                put("room_id", id); put("name", name)
                put("members", buildJsonArray { members.forEach { m -> add(buildJsonObject { put("profile", m) }) } })
            })
        })
    }

    private class Turn(val account: String, val event: GatewayEvent, val profile: String, val bot: Bot?)

    private fun pool(links: MutableMap<String, Link>, make: (GatewayAccount) -> Link) = MultiGatewayPool(
        scope, { listOf(studio, home, lab) },
        makeLink = { a, _ -> make(a).also { links[a.key] = it } },
        cachedBots = { emptyList() }, saveRoster = { _, _ -> }, unreadOf = { _, _ -> emptySet() },
        makeRooms = { link, s, profiles -> HostedRooms({ m, p, t -> link.call(m, p, t) }, link.events, profiles, owner = { null }, s) },
    )

    @Test fun turnEndsArriveTaggedWithTheirOwnGateway() = runBlocking {
        val links = LinkedHashMap<String, Link>()
        // Home and Lab both have a "default" bot with the same Bot Chat id.
        val p = pool(links) { Link(roster(row("default", "same-id", 5.0)), { JsonObject(emptyMap()) }) }
        val turns = ArrayList<Turn>()
        p.onTurnEnd = { a, e, profile, bot -> turns += Turn(a.key, e, profile, bot) }
        p.reconcile(studio.key, enabled = true)
        assertEquals(setOf(home.key, lab.key), links.keys) // the gateway in use is never pooled, so never alerts here

        val done = GatewayEvent("message.complete", "rt-1", buildJsonObject { put("text", "Done."); put("profile", "default") }, 3)
        links.getValue(home.key).frames.emit(done)
        links.getValue(lab.key).frames.emit(done)
        links.getValue(home.key).frames.emit(GatewayEvent("message.delta", "rt-1", JsonObject(emptyMap()), 4))
        assertEquals(listOf(home.key, lab.key), turns.map { it.account })
        assertTrue(turns.all { it.bot?.profile == "default" && it.profile == "default" })

        val alerts = turns.map { SecondaryAlerts.from(it.account, it.account, it.event, it.profile, it.bot)!! }
        assertEquals(listOf("same-id", "same-id"), alerts.map { it.target.storedId })
        assertNotEquals(alerts[0].target, alerts[1].target)
        assertNotEquals(alerts[0].dedupKey, alerts[1].dedupKey)

        // A released gateway (about to become the one in use) no longer reports.
        p.release(home.key)
        links.getValue(home.key).frames.emit(done.copy(seq = 9))
        assertEquals(2, turns.size)
    }

    @Test fun roomsComeOverEachGatewaysOwnSocketAndStayApart() = runBlocking {
        val links = LinkedHashMap<String, Link>()
        val p = pool(links) { a ->
            val name = if (a.key == home.key) "Home Crew" else "Lab Crew"
            Link(roster(row("default", "d", 5.0), row("ivy", "i", 4.0)), { owner -> if (owner == "default") roomList("r1", name, "default", "ivy") else JsonObject(emptyMap()) })
        }
        p.reconcile(studio.key, enabled = true)
        assertTrue(links.getValue(home.key).calls.contains("groups.list"))
        val homeRooms = p.context(home.key)!!.rooms
        val labRooms = p.context(lab.key)!!.rooms
        assertEquals(listOf("Home Crew"), homeRooms.map { it.name })
        assertEquals(listOf("Lab Crew"), labRooms.map { it.name })
        assertEquals(homeRooms.single().key, labRooms.single().key) // the same room key on two gateways

        // A dropped socket keeps the last rooms it listed.
        p.context(home.key)!!.stopLive()
        assertEquals(listOf("Home Crew"), p.context(home.key)!!.rooms.map { it.name })

        fun src(a: GatewayAccount, primary: Boolean, rooms: List<HostedRoom>, vararg profiles: String) = GatewayRosterBuilder.Source(
            a.key, a.label!!, a.url.removePrefix("https://"), false, GatewayTone.ONLINE, null, primary, false,
            bots(*profiles.map { row(it, "$it-chat", 1.0) }.toTypedArray()), emptySet(), rooms,
        )
        val roster = GatewayRosterBuilder.build(
            listOf(src(home, false, homeRooms, "default", "ivy"), src(lab, false, labRooms, "default", "ivy")),
            savedOrder = emptyList(),
        )
        val rows = roster.roomsByWireKey.values.toList()
        assertEquals(2, rows.size)
        assertNotEquals(rows[0].wireKey, rows[1].wireKey)
        assertEquals(setOf(home.key, lab.key), rows.map { it.accountKey }.toSet())
        assertEquals(listOf(3, 3), roster.gateways.map { it.meta.itemCount }) // two bots and one group chat each
        // Search finds a room by its gateway's name and names it with that gateway.
        val found = GatewayRosterBuilder.build(
            listOf(src(home, false, homeRooms, "default"), src(lab, false, labRooms, "default")), emptyList(), query = "lab",
        )
        assertEquals(listOf("Lab Crew · Lab"), found.searchRooms.map { it.displayName })
    }

    @Test fun mergedRowsInterleaveBotsAndRoomsByActivity() {
        val group = GatewayRosterGroup(
            GatewaySectionMeta("k", "Home", "", false, GatewayTone.ONLINE, null, false, false, 3),
            bots = bots(row("default", "d", 300.0), row("ivy", "i", 100.0)).map { ScopedBot("k", "Home", it, false, false) },
            rooms = listOf(ScopedRoom("k", "Home", HostedRoom("default", "r", "Crew", listOf(GroupMember("ivy")),
                log = listOf(net.sitekings.hermeshq.groups.GroupMessage("m", 200_000L, net.sitekings.hermeshq.groups.GroupMessage.Author.MEMBER, "ivy", "hi"))), emptyMap(), false)),
        )
        assertEquals(listOf("default", "Crew", "ivy"), group.mergedRows().map {
            when (it) { is ScopedRow.BotRow -> it.item.bot.profile; is ScopedRow.RoomRow -> it.item.room.name }
        })
    }
}
