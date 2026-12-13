package net.sitekings.hermeshq

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.notify.NotificationText
import net.sitekings.hermeshq.notify.NotificationWho
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared cases every implementation agrees on (upstream Tests/Fixtures/push/notification-preview-cases.json). */
class NotificationTextTest {
    private val cases = HermesJson.parseToJsonElement(
        javaClass.classLoader!!.getResource("notification-preview-cases.json")!!.readText(),
    ).jsonObject

    private fun run(section: String, f: (String) -> String) {
        val failures = cases[section]!!.jsonArray.mapNotNull { c ->
            val o = c.jsonObject
            val got = f(o["input"]!!.jsonPrimitive.content)
            val want = o["output"]!!.jsonPrimitive.content
            if (got == want) null else "${o["name"]!!.jsonPrimitive.content}: want <$want> got <$got>"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun redactions() = run("redactions") { NotificationText.redact(it) }
    @Test fun previews() = run("previews") { NotificationText.preview(it) }
    @Test fun commands() = run("commands") { NotificationText.commandSummary(it) }
    @Test fun errors() = run("errors") { NotificationText.errorSentence(it) }

    @Test fun copy() {
        val c = NotificationText.notification("message.complete", NotificationWho(sender = "Ivy", chat = "Bot Chat", bot = true), "**Done.** Tests pass.")
        assertEquals(NotificationText.notification("message.complete", NotificationWho("Ivy", "Bot Chat", bot = true), "**Done.** Tests pass.").title, c.title)
        assertEquals("Ivy", c.title); assertEquals("", c.subtitle); assertEquals("Done. Tests pass.", c.body)
        val a = NotificationText.notification("approval.request", NotificationWho("Otto", "Deploy", bot = true), "git push --force origin main")
        assertEquals("Wants to run: git push --force origin main", a.body)
        assertEquals("Deploy", a.subtitle)
        assertEquals("New reply from Wren", NotificationText.notification("message.complete", NotificationWho("Wren"), "hi", previews = false).body)
    }
}
