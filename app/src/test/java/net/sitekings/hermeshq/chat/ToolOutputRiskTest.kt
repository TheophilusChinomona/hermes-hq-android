package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** `tool.output_risk` notes the step; a failed `session.resume_progress` retires the runtime (iOS LiveChatSession+Events). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToolOutputRiskTest {
    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "risk").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    @After fun tearDown() { scope.cancel(); thread.close() }

    private fun obj(s: String) = HermesJson.parseToJsonElement(s) as JsonObject

    @Test fun riskNoteStaysOnTheStepAndAFailedHydrationRetiresTheRuntime() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("risk").toFile()), scope)
        withContext(thread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        val rid = chat.runtimeId!!
        fun step() = chat.state.value.messages.flatMap { it.parts }.filterIsInstance<Part.Tool>().single { it.toolCallId == "t-risk" }
        withContext(thread) {
            chat.deliverForTests(GatewayEvent("tool.start", rid, obj("""{"tool_id":"t-risk","name":"terminal","args":{"command":"cat notes.txt"}}"""), null))
            chat.deliverForTests(GatewayEvent("tool.output_risk", rid, obj("""{"tool_id":"t-risk","risk":"high","redacted":true}"""), null))
            chat.deliverForTests(GatewayEvent("tool.output_risk", rid, obj("""{"tool_id":"t-risk","risk":"high","redacted":true}"""), null))
        }
        assertEquals("Output redacted (high)", step().outputRisk) // said once
        withContext(thread) { chat.deliverForTests(GatewayEvent("tool.complete", rid, obj("""{"tool_id":"t-risk","name":"terminal","result":"[redacted]"}"""), null)) }
        assertEquals("Output redacted (high)", step().outputRisk) // the result doesn't wipe it
        withContext(thread) { chat.deliverForTests(GatewayEvent("session.resume_progress", rid, obj("""{"status":"failed"}"""), null)) }
        assertNull(chat.runtimeId)
        chat.close(); conn.stop()
    }
}
