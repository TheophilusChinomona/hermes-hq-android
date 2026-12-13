package net.sitekings.hermeshq.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.chat.ChatActivity
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.SideTaskRow
import net.sitekings.hermeshq.chat.SubagentStatus
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** The demo gateway answers the chat power reads (activity shelf, side tasks, usage) with invented data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoChatPowerTest {
    // A ChatSession is confined to one thread in the app (Main.immediate); here it gets one thread too, so its
    // read-modify-write state copies can't race (the side rows were lost now and then on Default's pool).
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "demo-power").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatThread.close() }

    private fun connected(): GatewayConnection =
        GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }

    private suspend fun opened(conn: GatewayConnection, id: String, profile: String): ChatSession {
        val chat = ChatSession(id, profile, profile, conn, TranscriptCache(Files.createTempDirectory("demo-power").toFile()), scope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        return chat
    }

    @Test fun theShelfHasHelpersTasksAndTeammates() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val hero = opened(conn, DemoState.HERO_CHAT, "quill")
        val shelf = ChatActivity(hero)
        shelf.readList(hero.runtimeId!!)
        val helpers = shelf.state.value.roster.items
        assertEquals(2, helpers.size)
        assertTrue(helpers.all { it.status == SubagentStatus.RUNNING })
        assertTrue(shelf.steer(helpers[0].id, "Keep it under six words"))
        assertTrue(shelf.stop(helpers[1].id))
        shelf.refreshTeammates()
        assertEquals(listOf("working", "waiting_on_you"), shelf.state.value.teammates.map { it.state.wire })

        val scout = opened(conn, DemoState.SCOUT_CHAT, "scout")
        val scoutShelf = ChatActivity(scout)
        scoutShelf.refreshProcesses()
        val proc = scoutShelf.state.value.processes.single()
        assertTrue(proc.command.contains("watch_uptime"))
        scoutShelf.kill(proc.id)
        assertTrue(scoutShelf.state.value.processes.isEmpty())
        scoutShelf.refreshTeammates()
        assertFalse(scoutShelf.state.value.pill.isNotEmpty() && scoutShelf.state.value.teammates.isNotEmpty())
        hero.close(); scout.close(); conn.stop()
    }

    @Test fun btwAndBgLandAsSideRows() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val chat = opened(conn, DemoState.ATLAS_CHAT, "default")
        withContext(chatThread) {
            chat.send("/btw where do the screenshots go?")
            chat.send("/bg check the site's links")
        }
        val rows = withTimeout(15_000) {
            // Both results in and both start rows gone: the start row leaves a moment after its result lands.
            chat.state.first { s -> s.messages.count { SideTaskRow.isSideRow(it) } == 2 && s.messages.none { it.text.contains("will show here") } }.messages.filter { SideTaskRow.isSideRow(it) }
        }
        val parsed = rows.map { SideTaskRow.parse(it.text)!! }
        assertEquals(listOf("By the way: where do the screenshots go?", "Background task finished: check the site's links"), parsed.map { it.title })
        assertTrue(parsed.all { it.result.contains("example.com") })
        // The start rows went when the results landed.
        assertFalse(chat.messages.any { it.text.contains("will show here") })
        chat.close(); conn.stop()
    }
}
