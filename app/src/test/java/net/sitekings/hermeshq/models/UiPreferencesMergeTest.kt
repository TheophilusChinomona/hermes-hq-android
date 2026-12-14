package net.sitekings.hermeshq.models

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `merge.ts` and `model-visibility.ts` rules, with vectors from `Tests/Store/UiPreferencesSyncTests.swift`. */
class UiPreferencesMergeTest {
    @Test fun rebaseListKeepsEitherSidesRemovalsAndBothSidesAdditions() {
        val base = listOf("a", "b", "c")
        // Phone unstarred b, Mac starred d: both survive.
        assertEquals(listOf("a", "c", "d"), UiPreferencesMerge.rebaseList(base, theirs = listOf("a", "b", "c", "d"), mine = listOf("a", "c")))
        // Both added different stars: mine first, then theirs.
        assertEquals(listOf("a", "b", "c", "x", "y"), UiPreferencesMerge.rebaseList(base, listOf("a", "b", "c", "y"), listOf("a", "b", "c", "x")))
        // Only theirs reordered: their order wins.
        assertEquals(listOf("c", "b", "a", "x"), UiPreferencesMerge.rebaseList(base, listOf("c", "b", "a"), listOf("a", "b", "c", "x")))
        // Mine reordered: my order wins.
        assertEquals(listOf("b", "a", "c"), UiPreferencesMerge.rebaseList(base, listOf("c", "b", "a"), listOf("b", "a", "c")))
        assertEquals(listOf("a", "b"), UiPreferencesMerge.unionList(listOf("a", "", "a"), listOf("b", "a")))
    }

    @Test fun rebaseRecordLetsMyChangesAndDeletionsWin() {
        val e = { s: String -> JsonPrimitive(s) }
        val merged = UiPreferencesMerge.rebaseRecord(
            base = mapOf("x" to e("1"), "y" to e("1")),
            theirs = mapOf("x" to e("2"), "y" to e("1"), "z" to e("3")),
            mine = mapOf("x" to e("1"), "w" to e("4")),
        )
        assertEquals(mapOf("x" to e("2"), "z" to e("3"), "w" to e("4")), merged)
    }

    @Test fun rebaseJSONStringHandlesUnchangedRemoteShapesAndNulls() {
        assertEquals("""["m"]""", UiPreferencesMerge.rebaseJSONString("""["b"]""", """["b"]""", """["m"]"""))
        assertEquals("""["a","c","d"]""", UiPreferencesMerge.rebaseJSONString("""["a","b","c"]""", """["a","b","c","d"]""", """["a","c"]"""))
        // Mine cleared the list while theirs starred b: the removal and the addition both stand.
        assertEquals("""["b"]""", UiPreferencesMerge.rebaseJSONString("""["a"]""", """["a","b"]""", null))
        assertNull(UiPreferencesMerge.rebaseJSONString("""["a"]""", """["a"]""", null))
        // A shape mismatch or unreadable JSON keeps mine.
        assertEquals("""["m"]""", UiPreferencesMerge.rebaseJSONString("""{"a":1}""", """["t"]""", """["m"]"""))
        assertEquals("""["m"]""", UiPreferencesMerge.rebaseJSONString("not json", """["t"]""", """["m"]"""))
        assertEquals("""{"a":2,"b":3}""", UiPreferencesMerge.rebaseJSONString("""{"a":1}""", """{"a":2}""", """{"a":1,"b":3}"""))
    }

    @Test fun modelFamiliesCollapseFastAndDatedSiblings() {
        val fams = DesktopModelVisibility.collapseModelFamilies(listOf("gpt-6.2-sol", "gpt-6.2-sol-fast", "claude-x-20260101", "claude-x", "solo-fast"))
        assertEquals(listOf("gpt-6.2-sol", "claude-x", "solo-fast"), fams.map { it.id })
        assertEquals("gpt-6.2-sol-fast", fams[0].fastId)
        assertEquals("claude-x", DesktopModelVisibility.familyId("claude-x-20260101", setOf("claude-x")))
    }

    private val providers = listOf(
        CatalogRow("openai-codex", listOf("gpt-6.1-terra", "gpt-6.2-sol", "gpt-6.2-sol-fast", "gpt-6.2-astra", "gpt-6-luna")),
        CatalogRow("openrouter", listOf("deepseek/deepseek-v4", "qwen/qwen3-coder")),
        CatalogRow("cursor", listOf("composer-2.5", "opus-5.5", "sonnet-5.5")),
    )

    @Test fun desktopVisibilityRoundTripsCleanly() {
        val visible = setOf("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol", "openrouter::", "cursor::composer-2.5", "cursor::opus-5.5", "cursor::sonnet-5.5")
        val known = setOf("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol", "openai-codex::gpt-6-luna", "openrouter::deepseek/deepseek-v4",
            "openrouter::qwen/qwen3-coder", "cursor::composer-2.5", "cursor::opus-5.5", "cursor::sonnet-5.5")
        val prefs = DesktopModelVisibility.applyToProviderPrefs(visible, known, null, providers, VisibilityPrefs())
        assertTrue(prefs.isOff("openrouter"))
        assertFalse(prefs.isOff("openai-codex"))
        assertFalse(prefs.isHidden("openai-codex", "gpt-6.1-terra"))
        assertFalse("fast sibling follows its family", prefs.isHidden("openai-codex", "gpt-6.2-sol-fast"))
        assertFalse("an unseen model stays visible", prefs.isHidden("openai-codex", "gpt-6.2-astra"))
        assertTrue(prefs.isHidden("openai-codex", "gpt-6-luna"))
        assertEquals(setOf("openrouter"), prefs.offProviders)

        val (vis, kn) = DesktopModelVisibility.exportFromProviderPrefs(prefs, providers, visible, known)
        assertEquals(visible + "openai-codex::gpt-6.2-astra", vis)
        assertTrue(kn!!.contains("openai-codex::gpt-6.2-astra"))
        // Nothing customized on either side: no visible list is written.
        assertNull(DesktopModelVisibility.exportFromProviderPrefs(VisibilityPrefs(), providers, null, null).first)
    }

    @Test fun androidOffAndHiddenMapToUpstreamHiddenSet() {
        val v = VisibilityPrefs.of(setOf("openrouter"), setOf("cursor::opus-5.5"))
        assertEquals(setOf("openrouter::*", "cursor::opus-5.5"), v.hidden)
        assertEquals(setOf("openrouter"), v.offProviders)
        assertEquals(setOf("cursor::opus-5.5"), v.hiddenModels)
        assertEquals(VisibilityPrefs(setOf("cursor::opus-5.5")), v.settingOff(false, "OpenRouter"))
    }

    @Test fun snapshotReadsTheWireShape() {
        val snap = UiPreferencesSnapshot.from(net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(
            """{"exists":true,"generation":"g1","revision":4,"values":{"hermes.desktop.favorite-models":"[\"a::b\"]","n":3}}"""))!!
        assertEquals(UiPreferencesSnapshot(true, "g1", 4, mapOf("hermes.desktop.favorite-models" to """["a::b"]""")), snap)
        assertEquals(UiPreferencesSnapshot(true), UiPreferencesSnapshot.from(net.sitekings.hermeshq.net.HermesJson.parseToJsonElement("{}")))
        val body = GatewayUiPreferencesChannel.body(mapOf("k" to "v", "gone" to null), seed = true).toString()
        assertEquals("""{"values":{"k":"v","gone":null},"seed":true}""", body)
        assertEquals(UiPreferencesChannelError.Kind.UNSUPPORTED, GatewayUiPreferencesChannel.mapStatus(404))
        assertEquals(UiPreferencesChannelError.Kind.UNAUTHORIZED, GatewayUiPreferencesChannel.mapStatus(403))
        assertEquals(UiPreferencesChannelError.Kind.BUSY, GatewayUiPreferencesChannel.mapStatus(503))
    }
}
