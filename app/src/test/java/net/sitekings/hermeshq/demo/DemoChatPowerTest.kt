package net.sitekings.hermeshq.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import net.sitekings.hermeshq.chat.ChatActivity
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.SideTaskRow
import net.sitekings.hermeshq.chat.SubagentStatus
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.str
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
        withTimeout(10_000) {
            chat.state.first { !it.loading && chat.runtimeId != null }
            chat.attachment.first { chat.isAttached(it) }
        }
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

    @Test fun aShelfMountedBeforeSessionResumeFindsAnExistingTaskInAnIdleChat() = runBlocking {
        val conn = connected()
        try {
            assertTrue(conn.awaitReady(10_000))
            val seed = opened(conn, DemoState.SCOUT_CHAT, "scout")
            withContext(chatThread) {
                // Scout's seeded reply is independent of its background command. End only the reply.
                try { seed.sessionCall("session.interrupt") {} } finally { seed.close() }
                val chat = ChatSession(DemoState.SCOUT_CHAT, "scout", "scout", conn,
                    TranscriptCache(Files.createTempDirectory("demo-activity").toFile()), scope)
                val activity = ChatActivity(chat)
                val shelf = launch { activity.run() }
                try {
                    yield() // Start the shelf and its pollers before attaching the new chat.
                    yield()
                    chat.open()
                    val state = withTimeout(12_000) { activity.state.first { it.processes.isNotEmpty() } }
                    assertEquals(DemoActivity.UPTIME, state.processes.single().id)
                    assertFalse(chat.state.value.busy)
                } finally {
                    shelf.cancel()
                    chat.close()
                }
            }
        } finally {
            conn.stop()
        }
    }

    @Test fun seededHeroFinishesItsReplyAndBothHelpersWithoutReopening() = runBlocking {
        lateinit var finishHero: () -> Unit
        val demo = DemoGateway { _, finish -> finishHero = finish }
        val http = GatewayHttp(DemoGateway.account(), {}, {}, demo)
        val conn = GatewayConnection(http, scope, defaultProfile = { "quill" }).also { it.start() }
        try {
            assertTrue(conn.awaitReady(10_000))
            val chat = opened(conn, DemoState.HERO_CHAT, "quill")
            val activity = ChatActivity(chat)
            val shelf = scope.launch { activity.run() }
            try {
                val rid = chat.runtimeId!!
                val running = withTimeout(10_000) { activity.state.first { it.roster.liveCount == 2 } }
                val ids = running.roster.items.map { it.id }
                assertEquals(listOf("sa-demo-copy", "sa-demo-shots"), ids)
                assertTrue(running.roster.items.all { it.status == SubagentStatus.RUNNING })
                assertTrue(chat.state.value.busy)
                val draft = chat.messages.single { it.pending }
                assertEquals("Drafting three headline options…", draft.text)
                val activeRows = conn.call("session.active_list").asObj()!!.arr("sessions")!!
                val activeHero = activeRows.mapNotNull { it.asObj() }.single { it.str("id") == rid }
                assertEquals("rt-${DemoState.HERO_CHAT}", rid)
                assertEquals(DemoState.HERO_CHAT, activeHero.str("session_key"))
                assertEquals("quill", activeHero.str("profile"))
                assertTrue(activeHero.bool("running") == true)

                val delivered = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(10_000) {
                        conn.events.filter { it.sessionId == rid && it.type in setOf("subagent.complete", "message.complete", "session.info") }
                            .take(4).toList()
                    }
                }
                finishHero()
                val frames = delivered.await()
                assertEquals(listOf("subagent.complete", "subagent.complete", "message.complete", "session.info"), frames.map { it.type })
                assertEquals(ids, frames.take(2).map { it.payload.str("subagent_id") })
                assertEquals(DemoState.HERO_REPLY, frames[2].payload.str("text"))
                assertEquals(false, frames[3].payload.bool("running"))
                // An idle heartbeat must not reapply the bot's default model/provider over a chat-level pick.
                assertEquals(setOf("running"), frames[3].payload.keys)

                val settled = withTimeout(10_000) { chat.state.first { s -> !s.busy && s.messages.any { it.text == DemoState.HERO_REPLY } } }
                val reply = settled.messages.single { it.text == DemoState.HERO_REPLY }
                assertEquals(draft.id, reply.id)
                assertEquals(frames[2].payload.long("row_id"), reply.rowId)
                assertTrue(reply.rowId != null)
                assertFalse(settled.messages.any { it.pending || it.text == draft.text })
                val finished = withTimeout(10_000) { activity.state.first { it.roster.items.size == 2 && it.roster.liveCount == 0 } }
                assertEquals(ids, finished.roster.items.map { it.id })
                assertTrue(finished.roster.items.all { it.status == SubagentStatus.COMPLETED && !it.summary.isNullOrBlank() })
                val listed = chat.sessionCall("subagent.list") {}.asObj()!!.arr("subagents")!!.map { it.asObj()!! }
                assertEquals(ids, listed.map { it.str("subagent_id") })
                assertEquals(listOf("completed", "completed"), listed.map { it.str("status") })
            } finally {
                shelf.cancel()
                withContext(chatThread) { chat.close() }
            }
        } finally {
            withContext(chatThread) { conn.stop() }
        }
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
