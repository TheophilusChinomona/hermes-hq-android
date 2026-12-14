package net.sitekings.hermeshq.chat

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.chat.ActivityPresentation
import net.sitekings.hermeshq.ui.chat.activityConnectionNotice
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercise the real session reducer and reattach path with a scripted loopback gateway. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatActivityLifecycleTest {
    private val chatThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)
    private val gateway = Fixture()
    private lateinit var conn: GatewayConnection
    private lateinit var chat: ChatSession

    @After fun close() {
        runBlocking {
            withContext(chatThread) {
                if (::chat.isInitialized) chat.close()
                if (::conn.isInitialized) conn.stop()
                scope.cancel()
            }
        }
        chatThread.close()
        gateway.server.shutdown()
    }

    private suspend fun open(waitForHistory: Boolean = true) {
        gateway.server.start()
        val http = GatewayHttp(GatewayAccount(gateway.server.url("/").toString().trimEnd('/'), "fixture"), {}, {})
        conn = GatewayConnection(http, scope, defaultProfile = { PROFILE })
        conn.start()
        assertTrue(conn.awaitReady(TIMEOUT))
        chat = ChatSession("stored", PROFILE, "Fixture chat", conn,
            TranscriptCache(Files.createTempDirectory("activity-lifecycle").toFile()), scope)
        withContext(chatThread) { chat.open() }
        if (!waitForHistory) return
        state { !it.loading }
        withTimeout(TIMEOUT) { chat.attachment.first { chat.isAttached(it) } }
        assertEquals(OLD_RUNTIME, chat.runtimeId)
        assertTrue(chat.isAttached(chat.attachment.value))
    }

    private suspend fun state(predicate: (ChatSession.UiState) -> Boolean) = withTimeout(TIMEOUT) { chat.state.first(predicate) }

    private fun ChatSession.UiState.tool(id: String) = messages.flatMap { it.parts }.filterIsInstance<Part.Tool>().single { it.toolCallId == id }

    private suspend fun started() {
        gateway.event("message.start")
        gateway.event("tool.start", """{"tool_id":"call","name":"terminal"}""")
        val live = state { it.messages.any { m -> m.hasTools } }
        assertTrue(live.busy)
        assertTrue(live.tool("call").running)
    }

    @Test fun delayedHistoryCannotApplyAnIdleSnapshotOverALaterLiveTool() = runBlocking {
        val holdHistory = CountDownLatch(1)
        gateway.historyGate = holdHistory
        gateway.history = """{"messages":[{"role":"user","row_id":11,"content":"Earlier prompt"}]}"""
        try {
            open(waitForHistory = false)
            state { it.model.model == "fixture-ready" }
            assertEquals(OLD_RUNTIME, chat.runtimeId)
            assertTrue(chat.state.value.loading)
            started()
            withContext(chatThread) { chat.send("After this turn", mode = SendMode.QUEUE) }
        } finally {
            holdHistory.countDown()
        }
        withTimeout(TIMEOUT) { chat.attachment.first { chat.isAttached(it) } }
        val live = chat.state.value
        assertFalse(live.loading)
        assertEquals("Earlier prompt", live.messages.first().text)
        assertTrue(live.busy)
        assertTrue(live.tool("call").running)
        assertEquals(listOf("After this turn"), live.queuedText)
        assertEquals(0, gateway.submitCount.get())
        withContext(chatThread) { chat.removeQueued(0) }
        gateway.event("tool.complete", """{"tool_id":"call","result":"ok"}""")
        gateway.event("message.complete", """{"text":"Live turn completed."}""")
        val done = state { !it.busy }
        assertEquals("Live turn completed.", done.messages.last().text)
        assertEquals(ActivityPresentation.Status.DONE, ActivityPresentation.status(done.tool("call")))
    }

    @Test fun delayedOpeningSnapshotCannotOverwriteAHiddenSendBeforeItsFirstEvent() = runBlocking {
        val holdHistory = CountDownLatch(1)
        gateway.historyGate = holdHistory
        gateway.history = """{"messages":[{"role":"user","row_id":11,"content":"Earlier prompt"}]}"""
        gateway.resumeInflight = """{"user":"Old prompt","assistant":"Old reply prefix"}"""
        try {
            open(waitForHistory = false)
            state { it.model.model == "fixture-ready" }
            assertTrue(chat.state.value.loading)
            withContext(chatThread) { chat.sendHidden("Check the draft") }
            val sent = withTimeout(TIMEOUT) { gateway.hiddenSubmit.await() }
            assertEquals("Check the draft", sent.str("text"))
        } finally {
            holdHistory.countDown()
        }
        withTimeout(TIMEOUT) { chat.attachment.first { chat.isAttached(it) } }
        assertTrue(chat.state.value.busy)
        assertEquals(listOf("Earlier prompt"), chat.messages.map { it.text })

        gateway.event("message.start")
        gateway.event("message.complete", """{"text":"Draft checked.","row_id":12}""")
        val done = state { !it.busy }
        assertEquals(listOf("Earlier prompt", "Draft checked."), done.messages.map { it.text })
    }

    @Test fun delayedOpeningPageDoesNotDropAReplyThatCompletedDuringOpen() = runBlocking {
        val holdHistory = CountDownLatch(1)
        gateway.historyGate = holdHistory
        gateway.history = """{"messages":[{"role":"user","row_id":11,"content":"Earlier prompt"}]}"""
        try {
            open(waitForHistory = false)
            state { it.model.model == "fixture-ready" }
            started()
            gateway.event("message.complete", """{"text":"Already finished.","row_id":12}""")
            assertTrue(state { !it.busy && it.messages.any { m -> m.rowId == 12L } }.loading)
        } finally {
            holdHistory.countDown()
        }
        withTimeout(TIMEOUT) { chat.attachment.first { chat.isAttached(it) } }
        assertEquals(listOf("Earlier prompt", "Already finished."), chat.messages.map { it.text })
        assertFalse(chat.state.value.busy)
        assertFalse(chat.messages.last().pending)
    }

    @Test fun idleEventRecoversTheStoredFinalReplyWhenOnlyAPrefixWasDelivered() = runBlocking {
        open()
        gateway.event("message.start")
        gateway.event("message.delta", """{"text":"Drafting…"}""")
        assertTrue(state { it.messages.any { m -> m.text == "Drafting…" } }.busy)
        gateway.history = """{"messages":[{"role":"assistant","row_id":11,"content":"Here are the three drafts."}]}"""
        gateway.event("session.info", """{"running":false}""")
        val done = state { s -> !s.busy && s.messages.any { it.rowId == 11L } }
        assertEquals(listOf("Here are the three drafts."), done.messages.map { it.text })
        assertFalse(done.messages.single().pending)
        assertNull(done.status)
        gateway.event("message.complete", """{"text":"Here are the three drafts.","row_id":11}""")
        gateway.event("error", """{"message":"Fixture event barrier"}""")
        val afterCompletion = state { it.notice == "Fixture event barrier" }
        assertEquals(listOf("Here are the three drafts."), afterCompletion.messages.map { it.text })
    }

    @Test fun steerKeepsTheOriginalToolLiveAndItsResultUpdatesThatBubble() = runBlocking {
        open()
        started()
        val original = chat.messages.single { it.hasTools }.id
        withContext(chatThread) { chat.send("Also check the second page") }
        val steer = withTimeout(TIMEOUT) { gateway.redirect.await() }
        assertEquals("Also check the second page", steer.str("text"))
        val steered = state { s -> s.messages.any { it.text == "Also check the second page" } }
        assertFalse(steered.messages.single { it.id == original }.pending)
        assertEquals(ActivityPresentation.Status.RUNNING, ActivityPresentation.status(steered.tool("call")))
        assertEquals(steered.tool("call"), ActivityPresentation.current(ActivityPresentation.replySteps(steered.messages)))
        assertEquals(ToolWords.title(steered.tool("call"), live = true) + "…", steered.status)

        gateway.event("tool.complete", """{"tool_id":"call","result":"finished the check","duration_s":2.0}""")
        gateway.event("message.complete", """{"text":"Both pages checked."}""")
        val settled = state { !it.busy }
        assertEquals(ActivityPresentation.Status.DONE, ActivityPresentation.status(settled.tool("call")))
        assertEquals(original, settled.messages.single { it.hasTools }.id)
        assertEquals("Both pages checked.", settled.messages.last().text)
        assertNull(settled.status)
    }

    @Test fun anInterimReplyKeepsRunningStepsUntilTheirResultOrTurnEnd() = runBlocking {
        open()
        started()
        gateway.event("tool.start", """{"tool_id":"other","name":"read_file"}""")
        gateway.event("message.interim", """{"text":"I am checking the files."}""")
        val interim = state { s -> s.messages.any { it.interim } }
        val original = interim.messages.single { it.interim }
        assertFalse(original.pending)
        assertTrue(interim.tool("call").running)
        assertTrue(interim.tool("other").running)
        assertEquals(listOf("call", "other"), ActivityPresentation.replySteps(interim.messages).map { it.toolCallId })

        gateway.event("tool.complete", """{"tool_id":"call","result":"finished the check"}""")
        val oneDone = state { it.tool("call").result != null }
        assertEquals(ActivityPresentation.Status.DONE, ActivityPresentation.status(oneDone.tool("call")))
        assertTrue(oneDone.tool("other").running)
        gateway.event("message.complete", """{"text":"Here is the final report."}""")
        val settled = state { !it.busy }
        assertEquals(ActivityPresentation.Status.DONE, ActivityPresentation.status(settled.tool("call")))
        assertEquals(ActivityPresentation.Status.UNAVAILABLE, ActivityPresentation.status(settled.tool("other")))
        assertEquals(original.id, settled.messages.single { it.hasTools }.id)
        assertEquals("Here is the final report.", settled.messages.last().text)
    }

    @Test fun stopMarksStepsInAnAlreadyClosedInterimBubbleStopped() = runBlocking {
        open()
        started()
        gateway.event("message.interim", """{"text":"Checking the first page."}""")
        val interim = state { s -> s.messages.any { it.interim } }
        assertTrue(interim.tool("call").running)
        withContext(chatThread) { chat.stop() }
        val stopped = state { !it.busy }
        assertEquals(ActivityPresentation.Status.STOPPED, ActivityPresentation.status(stopped.tool("call")))
        assertNull(stopped.status)
    }

    @Test fun socketReadyDoesNotReviveToolOnlyTurnBeforeIdleSnapshotAndHistory() = runBlocking {
        open()
        started()
        val originalTool = chat.state.value.tool("call")
        val originalAttachment = chat.attachment.value
        val holdHistory = CountDownLatch(1)
        gateway.historyGate = holdHistory
        gateway.history = """{"messages":[{"role":"assistant","row_id":11,"content":"Recovered finished reply."}]}"""
        try {
            gateway.disconnect()
            val activate = withTimeout(TIMEOUT) { gateway.activation.await() }
            assertEquals(OLD_RUNTIME, activate.params.str("session_id"))
            assertEquals(GatewayConnection.Link.Ready, conn.link.value)
            assertFalse(chat.isAttached(originalAttachment))
            assertEquals("Reconnecting…", activityConnectionNotice(conn.link.value, chat.isAttached(chat.attachment.value)))
            assertEquals(originalTool, chat.state.value.tool("call"))
            assertTrue(chat.state.value.busy)

            activate.result("""{"session_id":"$OLD_RUNTIME","running":false}""")
            val idle = state { !it.busy }
            assertEquals(ActivityPresentation.Status.UNAVAILABLE, ActivityPresentation.status(idle.tool("call")))
            assertNull(idle.status)
        } finally {
            holdHistory.countDown()
        }
        val refreshed = state { s -> !s.busy && s.messages.any { it.text == "Recovered finished reply." } }
        assertNull(refreshed.status)
        assertFalse(refreshed.messages.any { it.pending })
        assertFalse(refreshed.messages.flatMap { it.parts }.filterIsInstance<Part.Tool>().any { it.running })
        assertTrue(chat.isAttached(chat.attachment.value))
    }

    @Test fun idleShelfRetriesBothFailedReadsOnWarmReattachWithoutSendingATurn() = runBlocking {
        idleShelfAfterReconnect(replaced = false)
    }

    @Test fun idleShelfRetriesBothFailedReadsOnColdReattachWithoutSendingATurn() = runBlocking {
        idleShelfAfterReconnect(replaced = true)
    }

    @Test fun processList4001RecoversOnTheSameSocketWithAReplacementRuntime() = runBlocking {
        idleProcessRefusal(NEW_RUNTIME)
    }

    @Test fun processList4001AlsoRetriesWhenResumeReturnsTheSameRuntime() = runBlocking {
        idleProcessRefusal(OLD_RUNTIME)
    }

    @Test fun aSecondProcessList4001DoesNotResumeOrRetryAgainOnThatSocket() = runBlocking {
        open()
        val epoch = conn.socketEpoch
        val shelf = ChatActivity(chat)
        gateway.refuseLaterProcesses = true
        withTimeout(TIMEOUT) {
            val first = scope.async { shelf.refreshProcesses() }
            gateway.firstProcesses.await().error(4001)
            first.await()
            // Drive the retry directly; the previous tests exercise this read via the mounted shelf.
            withContext(chatThread) {
                shelf.refreshProcesses()
                shelf.refreshProcesses()
            }
        }
        assertEquals(2, gateway.resumeCount.get())
        assertEquals(2, gateway.processCount.get())
        assertEquals(epoch, conn.socketEpoch)
        assertTrue(shelf.state.value.processes.isEmpty())
        assertFalse(chat.state.value.busy)
    }

    private suspend fun idleProcessRefusal(recoveredRuntime: String) {
        open()
        val epoch = conn.socketEpoch
        val originalAttachment = chat.attachment.value
        val shelf = ChatActivity(chat)
        val watching = scope.launch { shelf.run() }
        try {
            val first = withTimeout(TIMEOUT) { gateway.firstProcesses.await() }
            assertEquals(OLD_RUNTIME, first.params.str("session_id"))
            assertEquals(PROFILE, first.params.str("profile"))
            assertFalse(chat.state.value.busy)
            gateway.runtime = recoveredRuntime
            first.error(4001)

            val refreshed = withTimeout(TIMEOUT) { shelf.state.first { it.processes.isNotEmpty() } }
            assertEquals("job-after-reconnect", refreshed.processes.single().id)
            assertEquals(recoveredRuntime, gateway.nextProcesses.await().params.str("session_id"))
            assertEquals(PROFILE, gateway.nextProcesses.await().params.str("profile"))
            assertEquals(epoch, conn.socketEpoch)
            assertEquals(GatewayConnection.Link.Ready, conn.link.value)
            assertFalse(chat.isAttached(originalAttachment))
            assertTrue(chat.isAttached(chat.attachment.value))
            assertFalse(chat.state.value.busy)
            assertEquals(2, gateway.resumeCount.get())
            assertEquals(2, gateway.processCount.get())
            assertEquals(0, gateway.submitCount.get())
        } finally {
            watching.cancel()
        }
    }

    private suspend fun idleShelfAfterReconnect(replaced: Boolean) {
        open()
        val shelf = ChatActivity(chat)
        val watching = scope.launch { shelf.run() }
        try {
            val helperRead = withTimeout(TIMEOUT) { gateway.firstHelpers.await() }
            val processRead = withTimeout(TIMEOUT) { gateway.firstProcesses.await() }
            assertEquals(OLD_RUNTIME, helperRead.params.str("session_id"))
            assertEquals(OLD_RUNTIME, processRead.params.str("session_id"))
            assertTrue(shelf.state.value.isEmpty)
            assertFalse(chat.state.value.busy)
            // Neither initial read gets an answer: the transport drops them mid-flight.
            gateway.disconnect()
            val activate = withTimeout(TIMEOUT) { gateway.activation.await() }
            assertTrue(shelf.state.value.isEmpty)
            assertFalse(gateway.nextHelpers.isCompleted)
            assertFalse(gateway.nextProcesses.isCompleted)
            val runtime = if (replaced) NEW_RUNTIME else OLD_RUNTIME
            if (replaced) {
                gateway.runtime = runtime
                activate.error(4001)
            } else {
                activate.result("""{"session_id":"$runtime","running":false}""")
            }

            val refreshed = withTimeout(TIMEOUT) { shelf.state.first { it.roster.items.isNotEmpty() && it.processes.isNotEmpty() } }
            assertEquals("helper-after-reconnect", refreshed.roster.items.single().id)
            assertEquals("job-after-reconnect", refreshed.processes.single().id)
            assertEquals(runtime, gateway.nextHelpers.await().params.str("session_id"))
            assertEquals(runtime, gateway.nextProcesses.await().params.str("session_id"))
            assertEquals(runtime, chat.runtimeId)
            assertFalse(chat.state.value.busy)
        } finally {
            watching.cancel()
        }
    }

    @Test fun warmReattachCanConfirmTheSameToolIsStillLive() = runBlocking {
        open()
        started()
        val original = chat.state.value.tool("call")
        gateway.disconnect()
        val activate = withTimeout(TIMEOUT) { gateway.activation.await() }
        assertFalse(chat.isAttached(chat.attachment.value))
        activate.result("""{"session_id":"$OLD_RUNTIME","running":true}""")
        withTimeout(TIMEOUT) { chat.attachment.first { chat.isAttached(it) } }
        assertNull(activityConnectionNotice(conn.link.value, chat.isAttached(chat.attachment.value)))
        assertEquals(original, chat.state.value.tool("call"))
        assertTrue(chat.state.value.busy)
        gateway.event("tool.complete", """{"tool_id":"call","result":"finished the check"}""")
        gateway.event("message.complete", """{"text":"The check is complete."}""")
        val completed = state { !it.busy }
        assertEquals(ActivityPresentation.Status.DONE, ActivityPresentation.status(completed.tool("call")))
    }

    private class Fixture : WebSocketListener() {
        val server = MockWebServer()
        @Volatile private lateinit var socket: WebSocket
        @Volatile var history = """{"messages":[]}"""
        @Volatile var historyGate: CountDownLatch? = null
        @Volatile var resumeInflight: String? = null
        @Volatile var runtime = OLD_RUNTIME
        @Volatile var refuseLaterProcesses = false
        val resumeCount = AtomicInteger()
        val processCount = AtomicInteger()
        val submitCount = AtomicInteger()
        val hiddenSubmit = CompletableDeferred<JsonObject>()
        val redirect = CompletableDeferred<JsonObject>()
        val activation = CompletableDeferred<Rpc>()
        val firstHelpers = CompletableDeferred<Rpc>()
        val firstProcesses = CompletableDeferred<Rpc>()
        val nextHelpers = CompletableDeferred<Rpc>()
        val nextProcesses = CompletableDeferred<Rpc>()

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                    "/api/auth/ws-ticket" -> MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ticket":"fixture"}""")
                    "/api/ws" -> MockResponse().withWebSocketUpgrade(this@Fixture)
                    "/api/sessions/stored/messages" -> {
                        if (historyGate?.await(TIMEOUT, TimeUnit.MILLISECONDS) == false) {
                            MockResponse().setResponseCode(503)
                        } else MockResponse().setHeader("Content-Type", "application/json").setBody(history)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            event("gateway.ready", "{}", "")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = HermesJson.parseToJsonElement(text).asObj()!!
            val rpc = Rpc(webSocket, frame)
            when (frame.str("method")) {
                "session.resume" -> {
                    resumeCount.incrementAndGet()
                    val inflight = resumeInflight
                    val turn = if (inflight == null) """"running":false""" else """"running":true,"inflight":$inflight"""
                    rpc.result("""{"session_id":"$runtime",$turn,"info":{"model":"fixture-ready"}}""")
                }
                "session.activate" -> activation.complete(rpc)
                "session.redirect" -> {
                    redirect.complete(rpc.params)
                    rpc.result("""{"status":"redirected"}""")
                }
                "subagent.list" -> if (firstHelpers.isCompleted) {
                    nextHelpers.complete(rpc)
                    rpc.result("""{"subagents":[{"subagent_id":"helper-after-reconnect","status":"running","goal":"Check example.com"}]}""")
                } else firstHelpers.complete(rpc)
                "process.list" -> {
                    processCount.incrementAndGet()
                    if (firstProcesses.isCompleted) {
                        nextProcesses.complete(rpc)
                        if (refuseLaterProcesses) rpc.error(4001)
                        else rpc.result("""{"processes":[{"id":"job-after-reconnect","command":"check uptime","status":"running"}]}""")
                    } else firstProcesses.complete(rpc)
                }
                "prompt.submit" -> {
                    submitCount.incrementAndGet()
                    if (rpc.params.str("display_kind") == "hidden") {
                        hiddenSubmit.complete(rpc.params)
                        rpc.result("""{"status":"streaming"}""")
                    } else rpc.error(4009)
                }
                "bot_delivery.list" -> rpc.result("""{"deliveries":[]}""")
                else -> rpc.error(-32601)
            }
        }

        fun disconnect() { assertTrue(socket.close(1012, "Fixture restart")) }

        fun event(type: String, payload: String = "{}", rid: String = runtime) {
            assertTrue(socket.send(buildJsonObject {
                put("jsonrpc", "2.0"); put("method", "event")
                put("params", buildJsonObject {
                    put("type", type); put("session_id", rid); put("payload", HermesJson.parseToJsonElement(payload))
                })
            }.toString()))
        }
    }

    private class Rpc(private val ws: WebSocket, private val frame: JsonObject) {
        val params = frame.obj("params")!!
        fun result(body: String) = reply("result", body)
        fun error(code: Int) = reply("error", """{"code":$code,"message":"Fixture refusal"}""")
        private fun reply(kind: String, body: String) {
            assertTrue(ws.send(buildJsonObject {
                put("jsonrpc", "2.0"); put("id", frame.getValue("id")); put(kind, HermesJson.parseToJsonElement(body))
            }.toString()))
        }
    }

    private companion object {
        const val TIMEOUT = 8_000L
        const val OLD_RUNTIME = "runtime-a"
        const val NEW_RUNTIME = "runtime-b"
        const val PROFILE = "default"
    }
}
