package net.sitekings.hermeshq.notify

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.BotMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The presence notice's gate and words (upstream PresenceRules NoticeGate, PresenceNotice.message). */
class PresenceRulesTest {
    private fun input(tool: String?, profile: String? = "scout", on: Boolean = true, visible: String? = null, replayed: Boolean = false,
                      watching: Boolean = false, screenOpen: Boolean = false) =
        NoticeGate.Input(replayed, tool, profile, on, visible, screenViewerOpen = screenOpen, watchingThisBrowser = watching)

    @Test fun screenToolsByPrefix() {
        assertTrue(ScreenTools.isScreenTool("browser_navigate"))
        assertTrue(ScreenTools.isScreenTool("computer_use"))
        assertFalse(ScreenTools.isScreenTool("Browser_navigate"))
        assertFalse(ScreenTools.isScreenTool("terminal"))
        assertFalse(ScreenTools.isScreenTool(""))
        assertFalse(ScreenTools.isScreenTool(null))
    }

    @Test fun theWebsChecksInTheWebsOrder() {
        val g = NoticeGate()
        assertEquals(NoticeGate.Outcome.None("replayed"), g.decide(input("browser_click", replayed = true), 0))
        assertEquals(NoticeGate.Outcome.None("not a screen tool"), g.decide(input("terminal"), 0))
        assertEquals(NoticeGate.Outcome.None("no owner"), g.decide(input("browser_click", profile = null), 0))
        assertEquals(NoticeGate.Outcome.None("off for this bot"), g.decide(input("browser_click", on = false), 0))
        assertEquals(NoticeGate.Outcome.None("its chat is on screen"), g.decide(input("browser_click", visible = "scout"), 0))
        assertEquals(NoticeGate.Outcome.None("screen viewer open"), g.decide(input("computer_use", screenOpen = true), 0))
        assertEquals(NoticeGate.Outcome.Browser, g.decide(input("browser_click"), 1_000))
        assertEquals(NoticeGate.Outcome.None("cooldown"), g.decide(input("computer_use"), 20_000))
        assertEquals(NoticeGate.Outcome.Screen, g.decide(input("computer_use"), 31_001))
        // Its own chat on screen doesn't quiet a screen tool.
        assertEquals(NoticeGate.Outcome.Screen, g.decide(input("computer_use", profile = "ivy", visible = "ivy"), 0))
        // Watching its browser: the cooldown is stamped first.
        assertEquals(NoticeGate.Outcome.None("already watching"), g.decide(input("browser_type", profile = "sage", watching = true), 0))
        assertEquals(NoticeGate.Outcome.None("cooldown"), g.decide(input("browser_type", profile = "sage"), 1_000))
    }

    @Test fun wordsAndTheSwitch() {
        val a = PresenceState.Alert("scout", "Scout", screen = false, serial = 1)
        assertEquals("Scout is using its browser", a.message)
        assertEquals("Scout is using its screen", a.copy(screen = true).message)
        assertTrue(BotMeta.from(buildJsonObject { }).screenNotice)
        assertTrue(BotMeta.from(buildJsonObject { put("screenAutoOpen", true) }).screenNotice)
        assertFalse(BotMeta.from(buildJsonObject { put("screenAutoOpen", false) }).screenNotice)
        assertTrue(BotMeta.from(buildJsonObject { put("screenAutoOpen", JsonPrimitive("no")) }).screenNotice)
    }
}
