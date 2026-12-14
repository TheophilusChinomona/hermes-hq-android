package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Newer gateways ask questions as `clarify.request` events (iOS ServerRequests `promptAsked`), not server requests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedQuestionsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    private fun conn() = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
    private fun obj(s: String) = HermesJson.parseToJsonElement(s) as JsonObject
    private fun event(type: String, session: String, payload: String) = GatewayEvent(type, session, obj(payload), null)
    private val asked = """{"prompt_id":"p1","execution_generation":3,"question":"Which color?","choices":["Red","Blue"],"multi_select":false}"""

    @Test fun eventQuestionIsShownWithItsChoices() {
        val rc = RequestCenter(conn(), scope)
        rc.onEvent(event("clarify.request", "s1", asked))
        val c = rc.forSession("s1").single() as Ask.Clarify
        assertEquals("p1", c.id)
        assertEquals(Ask.SharedPrompt("p1", 3), c.prompt)
        assertEquals(listOf("Red", "Blue"), c.questions.single().choices)
        assertEquals("Which color?", c.questions.single().text)
        rc.onEvent(event("clarify.request", "s1", asked)) // a replay doesn't add a second card
        assertEquals(1, rc.forSession("s1").size)
    }

    @Test fun settledOrFinishedTurnRemovesIt() {
        val rc = RequestCenter(conn(), scope)
        rc.onEvent(event("clarify.request", "s1", asked))
        rc.onEvent(event("clarify.settled", "s1", """{"prompt_id":"p1"}"""))
        assertTrue(rc.forSession("s1").isEmpty())
        rc.onEvent(event("clarify.request", "s1", asked.replace("p1", "p2")))
        rc.onEvent(event("message.complete", "s1", "{}"))
        assertTrue(rc.forSession("s1").isEmpty())
    }

    @Test fun eventWithoutTurnIsIgnored() {
        val rc = RequestCenter(conn(), scope)
        rc.onEvent(event("clarify.request", "s1", """{"prompt_id":"p1","question":"Q?"}"""))
        assertTrue(rc.forSession("s1").isEmpty())
    }

    @Test fun answerGoesThroughClarifyRespond() = runBlocking {
        val c = conn().also { it.start() }
        assertTrue(c.awaitReady(10_000))
        val rc = RequestCenter(c, scope)
        rc.onEvent(event("clarify.request", "s1", asked))
        val ask = rc.forSession("s1").single() as Ask.Clarify
        assertTrue(rc.answerClarify(ask, listOf("Blue")))
        assertTrue(rc.forSession("s1").isEmpty())
        rc.onEvent(event("clarify.request", "s1", asked)) // answered: a late replay stays hidden
        assertTrue(rc.forSession("s1").isEmpty())
        c.stop()
    }
}
