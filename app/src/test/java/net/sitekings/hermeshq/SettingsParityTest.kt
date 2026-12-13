package net.sitekings.hermeshq

import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.settings.DiagnosticsReport
import net.sitekings.hermeshq.settings.HQTab
import net.sitekings.hermeshq.settings.LaunchChat
import net.sitekings.hermeshq.settings.ModelChoice
import net.sitekings.hermeshq.settings.TabOrder
import net.sitekings.hermeshq.settings.bots.BotInfoWords
import net.sitekings.hermeshq.settings.bots.BotModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 2 parity pieces: Tabs, Reopen Last Chat, Diagnostics' redaction and Bot Info's model. */
class SettingsParityTest {
    @Test fun tabOrderNormalizes() {
        assertEquals(TabOrder.DEFAULT, TabOrder.parse(null))
        assertEquals(TabOrder.DEFAULT, TabOrder.parse(listOf("nonsense")))
        // Neither Bots nor Sessions: Bots goes first.
        assertEquals(listOf(HQTab.BOTS, HQTab.JOBS), TabOrder.parse(listOf("jobs")))
        assertEquals(listOf(HQTab.SESSIONS, HQTab.BOTS), TabOrder.parse(listOf("sessions", "bots", "sessions")))
        assertFalse(TabOrder.canHide(listOf(HQTab.SESSIONS, HQTab.JOBS), HQTab.SESSIONS))
        assertTrue(TabOrder.canHide(listOf(HQTab.SESSIONS, HQTab.BOTS), HQTab.SESSIONS))
        assertTrue(TabOrder.footer(listOf(HQTab.SESSIONS)).contains("With Bots hidden"))
    }

    @Test fun reopenLastChat() {
        assertTrue(LaunchChat.resumeFrom(null))
        assertTrue(LaunchChat.resumeFrom(Json.parseToJsonElement("""{"display":{}}""")))
        assertFalse(LaunchChat.resumeFrom(Json.parseToJsonElement("""{"display":{"resume_last_session":false}}""")))
        val r = LaunchChat.Remembered("s1", "work", "Plans", botChat = true)
        assertEquals(r, LaunchChat.parse(LaunchChat.line(r)))
        assertNull(LaunchChat.parse("not json"))
        assertNull(LaunchChat.parse(null))
    }

    @Test fun diagnosticsRedacts() {
        val text = DiagnosticsReport.redact("failed https://host.example:8642/api/x?token=1 Bearer abc person@example.com")
        assertFalse(text.contains("host.example"))
        assertFalse(text.contains("abc"))
        assertFalse(text.contains("person@"))
        val report = DiagnosticsReport.text(
            listOf(DiagnosticsReport.Section("Gateway", listOf(DiagnosticsReport.Row("Address", "https://host.example:8642", private = true))),
                DiagnosticsReport.Section("Recent errors", emptyList())), 0L,
        )
        assertFalse(report.contains("host.example"))
        assertTrue(report.contains("Address: gw-"))
        assertTrue(report.contains("Recent errors (0)"))
    }

    @Test fun botInfoModelInheritsTheGatewayDefault() {
        val gateway = ModelChoice("anthropic", "claude-x")
        val inherited = BotModel.resolve(own = null, roster = null, gateway = gateway)
        assertEquals(gateway, inherited.choice)
        assertTrue(inherited.inherited)
        val own = BotModel.resolve(ModelChoice("openai", "gpt-y"), null, gateway)
        assertEquals("gpt-y", own.choice?.model)
        assertFalse(own.inherited)
        assertNull(BotModel.resolve(null, null, null).choice)
        assertEquals("Applies to Ada only. A chat can still switch its own model.", BotInfoWords.modelScope("Ada", false))
        assertNull(BotInfoWords.headerRole("Ada", "Ada", null))
    }
}
