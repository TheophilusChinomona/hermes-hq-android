package net.sitekings.hermeshq

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.settings.MixtureRecord
import net.sitekings.hermeshq.settings.ProviderLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixtureLogicTest {
    private fun rec(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    private val two = rec(
        """{"default_preset":"b","presets":{
          "b":{"reference_models":[{"provider":"p","model":"m1"}],"aggregator":{"provider":"p","model":"a"},"enabled":false},
          "a":{"reference_models":[{"provider":"p","model":"m2"},{"provider":"q","model":"m3","enabled":false}],"aggregator":{"provider":"q","model":"z"}}}}""",
    )

    @Test fun completeness() {
        assertTrue(MixtureRecord.complete(two))
        assertFalse(MixtureRecord.complete(rec("""{"presets":{}}""")))
        assertFalse(MixtureRecord.complete(rec("""{"presets":{"a":{"reference_models":[],"aggregator":{"provider":"p","model":"m"}}}}""")))
        assertFalse(MixtureRecord.complete(rec("""{"presets":{"a":{"reference_models":[{"provider":"p","model":" "}],"aggregator":{"provider":"p","model":"m"}}}}""")))
    }

    @Test fun slugRules() {
        assertEquals("deep_research", MixtureRecord.slug("Deep Research"))
        assertEquals("a-b_c", MixtureRecord.slug("  A-B !! C  "))
        assertEquals("", MixtureRecord.slug("!!!"))
        assertEquals(40, MixtureRecord.slug("x".repeat(60)).length)
        assertEquals("Use letters or numbers in the name.", MixtureRecord.nameProblem("!!!", two))
        assertEquals("There is already a preset with that name.", MixtureRecord.nameProblem("A", two))
        assertNull(MixtureRecord.nameProblem("fresh", two))
    }

    @Test fun defaultPresetRules() {
        assertEquals("b", MixtureRecord.defaultPreset(two))
        assertEquals("a", MixtureRecord.defaultPreset(rec("""{"default_preset":"gone","presets":{"b":{},"a":{}}}""")))
        val deleted = MixtureRecord.deleting("b", two)!!
        assertEquals("a", deleted.get("default_preset")!!.toString().trim('"'))
        assertNull(MixtureRecord.deleting("a", MixtureRecord.deleting("b", two)!!))
        val made = MixtureRecord.settingDefault("a", two)!!
        assertEquals("a", MixtureRecord.defaultPreset(made))
        assertNull(MixtureRecord.settingDefault("a", made))
    }

    @Test fun enablingAndMirroring() {
        assertNull(MixtureRecord.enabling(two)) // preset a has no `enabled`, so it is enabled
        val off = rec("""{"default_preset":"b","presets":{"b":{"reference_models":[{"provider":"p","model":"m"}],"aggregator":{"provider":"p","model":"a"},"enabled":false}}}""")
        val on = MixtureRecord.enabling(off)!!
        assertTrue(MixtureRecord.anyEnabled(on))
        assertNotNull(on["aggregator"]) // mirrored onto the top level
    }

    @Test fun addingCopiesAndEnables() {
        val (next, name) = MixtureRecord.adding("My Mix", "b", two)!!
        assertEquals("my_mix", name)
        assertTrue(MixtureRecord.isEnabled(MixtureRecord.presets(next)["my_mix"]))
        assertNull(MixtureRecord.adding("a", "b", two))
    }

    @Test fun adviceAndShown() {
        assertTrue(MixtureRecord.adviceLine(rec("""{"fanout":"every_n:3"}""")).endsWith("every 3 steps."))
        assertTrue(MixtureRecord.adviceLine(rec("""{"fanout":"per_iteration"}""")).endsWith("at every step."))
        assertTrue(MixtureRecord.adviceLine(rec("""{"fanout":"every_n:1"}""")).endsWith("once per message."))
        assertFalse(MixtureRecord.shown(true, true, true, two))
        assertTrue(MixtureRecord.shown(false, true, false, two))
        assertFalse(MixtureRecord.shown(false, false, false, two))
        assertTrue(MixtureRecord.shown(false, false, null, two))
    }

    @Test fun providerRules() {
        assertEquals("https://x.example/a?b=1", ProviderLogic.safeAuthUrl("https://x.example/a?b=1"))
        assertNull(ProviderLogic.safeAuthUrl("http://x.example"))
        assertNull(ProviderLogic.safeAuthUrl("https://user@x.example"))
        assertNull(ProviderLogic.safeAuthUrl("https:///nohost"))
        assertNull(ProviderLogic.safeAuthUrl("https://x.example/\u0007"))
        assertEquals("anthropic", ProviderLogic.poolKey("Claude-Code"))
        assertFalse(ProviderLogic.supportsApiKeyAdd("nous"))
        assertEquals("hermes auth add anthropic --type oauth --label 'Work Acct'", ProviderLogic.oauthAddCommand("claude-code", "Work; Acct"))
    }
}
