package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.OpenRequests
import net.sitekings.hermeshq.net.ServerRequest
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Approvals the gateway keeps only in its queue, and requests answered on another device (iOS `ServerRequestCenter` rules
 * 2, 3, 5, 6 and 7): a phone that ignored them showed nothing while the bot waited.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ApprovalQueueTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    private fun conn() = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
    private fun obj(s: String) = HermesJson.parseToJsonElement(s) as JsonObject
    private fun event(type: String, session: String, payload: String) = GatewayEvent(type, session, obj(payload), null)
    private fun openSet(session: String, ids: List<String>, pending: String = "null", method: String = "session.resume", prompts: String? = null) =
        event(OpenRequests.TYPE, session, """{"session_id":"$session","ids":${ids.joinToString(",", "[", "]") { "\"$it\"" }},
            "pending_approval":$pending,"method":"$method","sent_at":${System.currentTimeMillis() + 1}${prompts?.let { ",\"prompt_ids\":$it" } ?: ""}}""")
    private val queued = """{"request_id":"r1","command":"rm -rf build","description":"Clean the build folder","choices":["once","session","deny"]}"""
    private fun srq(id: String, params: String, replayed: Boolean = false) = ServerRequest(id, "approval", obj(params), replayed)
    private fun center(c: GatewayConnection = conn()) = RequestCenter(c, scope).also { it.timing = RequestCenter.Timing(approvalPollDelay = 60_000) }

    @Test fun resumeAnswerBuildsTheOpenSet() {
        val result = obj("""{"session_id":"s1","open_requests":[{"id":"srq-1","method":"approval","params":{}}],"pending_approval":$queued,
            "prompts":[{"kind":"clarify","prompt_id":"p1"},{"kind":"other","prompt_id":"x"}]}""")
        val e = OpenRequests.event("session.resume", null, result, 5)!!
        assertEquals(OpenRequests.TYPE, e.type)
        assertEquals("s1", e.sessionId)
        assertEquals(listOf("srq-1"), e.payload.arr("ids")!!.map { (it as JsonPrimitive).content })
        assertEquals("r1", (e.payload["pending_approval"] as JsonObject).str("request_id"))
        assertEquals(listOf("p1"), e.payload.arr("prompt_ids")!!.map { (it as JsonPrimitive).content })
        assertNull(OpenRequests.event("session.list", null, result, 5)) // only resume / activate / events.since speak for it
        assertNull(OpenRequests.event("session.events.since", null, obj("""{"events":[]}"""), 5)) // no session: nothing
    }

    @Test fun pendingApprovalInASnapshotShowsAndGoesWhenTheQueueNoLongerHasIt() {
        val rc = center()
        rc.onEvent(openSet("s1", emptyList(), queued))
        val a = rc.forSession("s1").single() as Ask.Approval
        assertEquals("queue:r1", a.id)
        assertEquals("r1", a.queueRequestId)
        assertFalse(a.srqOpen)
        assertEquals("rm -rf build", a.command)
        assertTrue(a.allowSession)
        rc.onEvent(openSet("s1", emptyList(), method = "session.events.since")) // a probe doesn't speak for the queue
        assertEquals(1, rc.forSession("s1").size)
        rc.onEvent(openSet("s1", emptyList()))
        assertTrue(rc.forSession("s1").isEmpty())
    }

    @Test fun approvalPendingListAddsAndRetiresQueueOnlyApprovals() {
        val rc = center()
        rc.reconcileApprovals("s1", listOf(obj(queued), obj("""{"request_id":"r2","kind":"network","host":"api.example.com"}""")))
        val shown = rc.forSession("s1").map { it as Ask.Approval }
        assertEquals(listOf("queue:r1", "queue:r2"), shown.map { it.id })
        assertEquals("Connect to api.example.com", shown[1].command)
        assertFalse(shown[1].allowSession) // a website approval never offers Allow for This Chat
        rc.reconcileApprovals("s1", listOf(obj(queued)))
        assertEquals(listOf("queue:r1"), rc.forSession("s1").map { it.id })
    }

    @Test fun anSrqAnsweredElsewhereGoesWhenTheOpenSetLeavesItOut() {
        val rc = center()
        rc.onRequest(srq("srq-1", """{"session_id":"s1","command":"ls"}"""))
        rc.onRequest(srq("srq-2", """{"session_id":"s1","command":"pwd"}"""))
        rc.onEvent(openSet("s1", listOf("srq-2")))
        assertEquals(listOf("srq-2"), rc.forSession("s1").map { it.id })
    }

    @Test fun aLiveRequestReplacesItsQueueCopyUnlessWhatWasShownChanged() {
        val rc = center()
        rc.onEvent(openSet("s1", emptyList(), queued))
        val first = rc.forSession("s1").single()
        rc.onRequest(srq("srq-9", """{"session_id":"s1","request_id":"r1","command":"rm -rf /"}""")) // changed command: refused
        assertEquals(listOf("queue:r1"), rc.forSession("s1").map { it.id })
        rc.onRequest(srq("srq-9", """{"session_id":"s1","request_id":"r1","command":"rm -rf build","choices":["once","session","deny"]}"""))
        val live = rc.forSession("s1").single() as Ask.Approval
        assertEquals("srq-9", live.id)
        assertTrue(live.srqOpen)
        assertEquals(first.firstSeenMs, live.firstSeenMs) // its countdown carries on
    }

    @Test fun approvalCancelledDropsOnlyTheNamedRequests() {
        val rc = center()
        rc.reconcileApprovals("s1", listOf(obj(queued), obj(queued.replace("r1", "r3"))))
        rc.onRequest(srq("srq-1", """{"session_id":"s1","command":"ls"}"""))
        rc.onEvent(event("approval.cancelled", "s1", """{"request_ids":["r1"]}"""))
        assertEquals(listOf("queue:r3", "srq-1"), rc.forSession("s1").map { it.id })
        rc.onEvent(event("approval.cancelled", "s1", """{}""")) // names nothing: nothing goes
        assertEquals(2, rc.forSession("s1").size)
    }

    @Test fun aFinishedTurnDropsCommandQueueCardsButKeepsSandboxOnes() {
        val rc = center()
        rc.reconcileApprovals("s1", listOf(obj(queued), obj("""{"request_id":"r2","kind":"access","path":"/srv/data","access":"read_write"}""")))
        rc.onEvent(event("message.complete", "s1", "{}"))
        val left = rc.forSession("s1").single() as Ask.Approval
        assertEquals("Read and write /srv/data", left.command)
    }

    @Test fun snapshotPromptsRetireSharedQuestionsAnsweredElsewhere() {
        val rc = center()
        rc.onEvent(event("clarify.request", "s1", """{"prompt_id":"p1","execution_generation":2,"question":"Ship it?"}"""))
        rc.onEvent(event("clarify.request", "s1", """{"prompt_id":"p2","execution_generation":2,"question":"Which branch?"}"""))
        rc.onEvent(openSet("s1", emptyList(), prompts = """["p2"]"""))
        assertEquals(listOf("p2"), rc.forSession("s1").map { it.id })
    }

    @Test fun requestsNoResumeConfirmsAfterAReconnectGo() = runBlocking {
        val rc = center().also { it.timing = RequestCenter.Timing(staleDrop = 100, approvalPollDelay = 60_000) }
        rc.onRequest(srq("srq-1", """{"session_id":"s1","command":"ls"}"""))
        rc.onRequest(srq("srq-2", """{"session_id":"s2","command":"pwd"}"""))
        rc.onEvent(event("gateway.ready", "", "{}"))
        rc.onRequest(srq("srq-1", """{"session_id":"s1","command":"ls"}""", replayed = true)) // s1's chat resumed: still open
        delay(400)
        assertEquals(listOf("srq-1"), rc.open.value.map { it.id })
    }

    @Test fun aQueueApprovalIsAnsweredWithApprovalRespond() = runBlocking {
        val c = conn().also { it.start() }
        assertTrue(c.awaitReady(10_000))
        val rc = center(c)
        rc.onEvent(openSet("s1", emptyList(), queued))
        val a = rc.forSession("s1").single() as Ask.Approval
        rc.markApprovalDisplayed(a)
        assertTrue(rc.answerApproval(a, "once"))
        assertTrue(rc.forSession("s1").isEmpty())
        delay(300)
        assertNull(rc.notices.value) // sent: no failure notice, and the card stays gone
        rc.reconcileApprovals("s1", listOf(obj(queued))) // a queue read from before the answer doesn't bring it back
        assertTrue(rc.forSession("s1").isEmpty())
        c.stop()
    }

    @Test fun approvalRequestEventReadsTheQueue() = runBlocking {
        val c = conn().also { it.start() }
        assertTrue(c.awaitReady(10_000))
        val rc = center(c)
        rc.onEvent(openSet("s1", emptyList(), queued))
        // The demo's queue is empty now: reading it on `approval.request` retires the card.
        rc.onEvent(event("approval.request", "s1", "{}"))
        withTimeout(5_000) { rc.open.first { it.isEmpty() } }
        c.stop()
    }

    @Test fun aClarifyToolWithNoQuestionSaysItDidNotReachTheApp() = runBlocking {
        val c = conn().also { it.start() }
        assertTrue(c.awaitReady(10_000))
        val rc = RequestCenter(c, scope).also { it.timing = RequestCenter.Timing(undeliveredAfter = 50, probeDebounce = 50) }
        rc.onEvent(event("tool.start", "s1", """{"name":"clarify","tool_id":"t1"}"""))
        withTimeout(10_000) { rc.undelivered.first { "s1" in it } }
        rc.onEvent(event("tool.complete", "s1", """{"name":"clarify","tool_id":"t1"}"""))
        assertFalse("s1" in rc.undelivered.value)
        c.stop()
    }
}
