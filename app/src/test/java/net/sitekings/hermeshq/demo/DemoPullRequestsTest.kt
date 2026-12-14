package net.sitekings.hermeshq.demo

import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.sessions.PrMark
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.ProjectSettings
import net.sitekings.hermeshq.sessions.PullRequestCard
import net.sitekings.hermeshq.sessions.PullRequests
import net.sitekings.hermeshq.sessions.SessionSyncedProjects
import net.sitekings.hermeshq.net.asObj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Try the Demo's coding project: Website is a Coding Project and its chats have pull requests to open as cards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoPullRequestsTest {
    @Test fun websiteChatsAnswerWithCardsAndMarkAsClosedHolds() = runBlocking {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val chats = listOf("quill" to DemoState.HERO_CHAT, "quill" to "s-release", "default" to "s-api", "nova" to "nope")
        val asked = chats.map { PullRequests.key(it.first, it.second) }.toSet()
        val plain = PullRequests.answers(http.request("POST", PullRequests.PATH, body = PullRequests.body(chats, fresh = true)).json(), asked)!!
        assertEquals(3, plain.size)
        assertEquals(PrStatus.State.MERGED, plain.getValue(PullRequests.key("default", "s-api")).state)

        val hero = PullRequests.key("quill", DemoState.HERO_CHAT)
        val detail = PullRequests.answers(http.request("POST", PullRequests.PATH,
            body = PullRequests.body(listOf("quill" to DemoState.HERO_CHAT), fresh = true, detail = true)).json(), setOf(hero), detail = true)!!.getValue(hero)
        val card = PullRequestCard.of(detail, chatTitle = "Homepage hero refresh", botName = "Quill")!!
        assertEquals("1 of 3 checks failing", card.checksRow!!.words)
        assertEquals(3, card.checksRow!!.runs!!.size)
        assertTrue(card.fileRows.first().patch!!.contains("Ship your site in a day"))
        assertEquals(true, card.markClosedToggle)

        assertTrue(http.request("PUT", PrMark.PATH, body = PrMark.body("quill", DemoState.HERO_CHAT, true)).ok)
        val closed = PullRequests.answers(http.request("POST", PullRequests.PATH, body = PullRequests.body(listOf("quill" to DemoState.HERO_CHAT), fresh = true)).json(), setOf(hero))!!.getValue(hero)
        assertTrue(closed.manual)
        assertEquals("Closed, marked by you", PullRequestCard.of(closed, chatTitle = "x", botName = "Quill")!!.stateWords)
        assertTrue(http.request("PUT", PrMark.PATH, body = PrMark.body("quill", DemoState.HERO_CHAT, false)).ok)
        assertFalse(PullRequests.answers(http.request("POST", PullRequests.PATH, body = PullRequests.body(listOf("quill" to DemoState.HERO_CHAT), fresh = false)).json(), setOf(hero))!!.getValue(hero).manual)

        // Website is a Coding Project in the synced sessions document.
        val env = DemoGateway().state.bots.getValue("default").uiMeta[SessionSyncedProjects.metaKey]
        assertTrue(ProjectSettings.decode(env.asObj()?.get("data").asObj()).coding(DemoState.WEBSITE))
    }
}
