package net.sitekings.hermeshq.actions

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Settings/SettingsModelTests.swift` (PinnedSectionTests). */
class PinnedSectionTest {
    private val p = JsonPrimitive(PinnedSection.ID)
    private val names = mapOf("work" to "Work", "home" to "Home")
    private fun nameOf(id: String) = names[id]
    private fun s(v: String) = JsonPrimitive(v)
    private val t = JsonPrimitive(true)
    private val f = JsonPrimitive(false)
    private fun home(id: String, name: String) = JsonObject(mapOf("id" to s(id), "name" to s(name)))
    private fun patch(meta: Map<String, JsonElement>?) = PinnedSection.pinnedSectionPatch(meta, ::nameOf)

    @Test fun filesAPinnedBotIntoPinnedAndRemembersItsSection() {
        assertEquals(mapOf("sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to home("work", "Work")),
            patch(mapOf("pinned" to t, "sectionId" to s("work"), "sectionName" to s("Work"))))
        assertEquals(mapOf("sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to JsonNull), patch(mapOf("pinned" to t)))
    }

    @Test fun leavesAgreeingBotsAlone() {
        assertNull(patch(mapOf("pinned" to t, "sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to JsonNull)))
        assertNull(patch(mapOf("sectionId" to s("work"))))
        assertNull(patch(mapOf("pinnedFrom" to f)))
        assertNull(patch(null))
    }

    @Test fun putsAnUnpinnedBotBackWhereItWas() {
        assertEquals(mapOf("sectionId" to s("work"), "sectionName" to s("Work"), "pinnedFrom" to f),
            patch(mapOf("pinned" to f, "sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to home("work", "Work"))))
        assertEquals(mapOf("sectionId" to JsonNull, "sectionName" to JsonNull, "pinnedFrom" to f), patch(mapOf("sectionId" to p, "pinnedFrom" to JsonNull)))
        assertEquals(mapOf("sectionId" to JsonNull, "sectionName" to JsonNull, "pinnedFrom" to f), patch(mapOf("sectionId" to p, "pinnedFrom" to home("gone", "Gone"))))
    }

    @Test fun pinsABotFiledIntoPinnedByHand() {
        val want = mapOf("pinned" to t, "sectionName" to s("Pinned"), "pinnedFrom" to JsonNull)
        assertEquals(want, patch(mapOf("sectionId" to p, "sectionName" to s("Pinned"))))
        assertEquals(want, patch(mapOf("sectionId" to p, "pinnedFrom" to f)))
    }

    @Test fun keepsAPinnedBotInPinnedWhenADesktopMovesIt() {
        assertEquals(mapOf("sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to home("home", "Home")),
            patch(mapOf("pinned" to t, "sectionId" to s("home"), "sectionName" to s("Home"), "pinnedFrom" to home("work", "Work"))))
    }

    @Test fun renamesPinnedBackAndForgetsStaleHomes() {
        assertEquals(mapOf("sectionName" to s("Pinned")), patch(mapOf("pinned" to t, "sectionId" to p, "sectionName" to s("Favs"), "pinnedFrom" to JsonNull)))
        assertEquals(mapOf("pinnedFrom" to JsonNull), patch(mapOf("pinned" to t, "sectionId" to p, "sectionName" to s("Pinned"))))
        assertEquals(mapOf("pinnedFrom" to f), patch(mapOf("sectionId" to s("work"), "pinnedFrom" to home("home", "Home"))))
    }

    @Test fun settlesAfterOneWriteInEveryCase() {
        val cases = listOf(
            mapOf("pinned" to t, "sectionId" to s("work")), mapOf("pinned" to t), mapOf("sectionId" to p),
            mapOf("sectionId" to p, "pinnedFrom" to home("work", "Work")),
            mapOf("pinned" to t, "sectionId" to p, "sectionName" to s("X")), mapOf("sectionId" to s("work"), "pinnedFrom" to JsonNull),
        )
        for (meta in cases) assertNull(meta.toString(), patch(PinnedSection.apply(patch(meta), meta)))
    }

    @Test fun pinsAndUnpinsInOneWriteThatRoundTripsTheSection() {
        val start = mapOf("sectionId" to s("work"), "sectionName" to s("Work"))
        val pinned = PinnedSection.apply(PinnedSection.pinPatch(start, true, ::nameOf), start)
        assertEquals(t, pinned["pinned"]); assertEquals(p, pinned["sectionId"]); assertEquals(home("work", "Work"), pinned["pinnedFrom"])
        val unpinned = PinnedSection.apply(PinnedSection.pinPatch(pinned, false, ::nameOf), pinned)
        assertEquals(f, unpinned["pinned"]); assertEquals(s("work"), unpinned["sectionId"])
        assertEquals(s("Work"), unpinned["sectionName"]); assertEquals(f, unpinned["pinnedFrom"])
    }

    @Test fun undoesToThePreviousValues() {
        assertEquals(mapOf("pinned" to f, "sectionId" to s("work"), "sectionName" to s("Work"), "pinnedFrom" to f),
            PinnedSection.undoOf(mapOf("pinned" to f, "sectionId" to s("work"), "sectionName" to s("Work")),
                mapOf("pinned" to t, "sectionId" to p, "sectionName" to s("Pinned"), "pinnedFrom" to JsonNull)))
    }

    /** Spec 1x-settings §5.2's wire example: pin Ivy (in Work), then unpin. */
    @Test fun pinIvyWritesTheSpecExample() {
        val created = JsonPrimitive(1790000000001L)
        val fresh = mapOf("sectionId" to s("sec-work"), "sectionName" to s("Work"), "created" to created)
        val look = { id: String -> if (id == "sec-work") "Work" else null }
        val pinned = PinnedSection.apply(PinnedSection.pinPatch(fresh, true, look), fresh)
        assertEquals(mapOf("sectionId" to p, "sectionName" to s("Pinned"), "created" to created, "pinned" to t, "pinnedFrom" to home("sec-work", "Work")), pinned)
        assertEquals(mapOf("pinned" to f, "sectionId" to s("sec-work"), "sectionName" to s("Work"), "pinnedFrom" to f), PinnedSection.pinPatch(pinned, false, look))
    }

    @Test fun recordedNameAndTruthiness() {
        val meta = mapOf("pinnedFrom" to home("work", "Work"))
        assertEquals("Work", PinnedSection.recordedName(meta, "work"))
        assertNull(PinnedSection.recordedName(meta, "home"))
        assertTrue(PinnedSection.truthy(s("x"))); assertTrue(PinnedSection.truthy(JsonPrimitive(1)))
        assertFalse(PinnedSection.truthy(s(""))); assertFalse(PinnedSection.truthy(JsonPrimitive(0))); assertFalse(PinnedSection.truthy(JsonNull))
    }
}
