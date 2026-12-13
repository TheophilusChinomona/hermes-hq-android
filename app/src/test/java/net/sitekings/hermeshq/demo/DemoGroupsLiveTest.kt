package net.sitekings.hermeshq.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.groups.GroupMessage
import net.sitekings.hermeshq.groups.HostedRooms
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Demo mode end to end: the rooms read through the demo socket list "Launch crew", read its log and get a reply. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoGroupsLiveTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** HostedRooms is confined to one thread in the app (Main); here it gets its own. */
    private val roomsThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "demo-rooms").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val roomsScope = CoroutineScope(SupervisorJob() + roomsThread)

    @After fun tearDown() { scope.cancel(); roomsScope.cancel(); roomsThread.close() }

    @Test fun launchCrewIsAliveInDemoMode() = runBlocking {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" }).also { it.start() }
        assertTrue(conn.awaitReady(10_000))
        val rooms = HostedRooms.forConnection(conn, roomsScope, profiles = { listOf("default", "nova", "quill", "scout") }, owner = { "default" })
        rooms.pollEveryMs = 100
        withContext(roomsThread) { rooms.refresh(force = true) }
        val key = "gw:default/${DemoGroups.LAUNCH_ROOM}"
        withTimeout(10_000) { while (rooms.room(key)?.log?.size != 4) delay(20) }
        assertEquals("Launch crew", rooms.room(key)!!.name)
        withContext(roomsThread) { rooms.roomShown(key, true) }
        val sent = withContext(roomsThread) { rooms.send("Ready for Friday?", key) } as HostedRooms.SendOutcome.Sent
        withTimeout(10_000) { while (rooms.room(key)?.log?.count { it.author == GroupMessage.Author.MEMBER } != 4) delay(50) }
        val log = rooms.room(key)!!.log
        assertEquals("your bubble once", 1, log.count { it.text == "Ready for Friday?" })
        assertEquals(sent.entryId, log[4].id)
        assertEquals("nova", log.last().member)
        withTimeout(10_000) { while (rooms.room(key)?.running != false) delay(50) }
        withContext(roomsThread) { rooms.roomShown(key, false); rooms.shutdown() }
        conn.stop()
    }
}
