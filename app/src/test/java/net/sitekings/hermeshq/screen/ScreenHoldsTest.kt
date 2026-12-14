package net.sitekings.hermeshq.screen

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Keeping a hold across relaunch (upstream ScreenHoldsTests) and the Mac helper's input check (MacScreenHealthTests). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenHoldsTest {
    private var clock = 1_000_000.0
    private lateinit var holds: ScreenHolds
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test.holds", Context.MODE_PRIVATE)

    private fun mine(id: String, epoch: Int = 1) = ScreenLease(ScreenHolder.HUMAN, ScreenWire.viewerHash(id), epoch)

    @Before fun setUp() {
        prefs.edit().clear().commit()
        ScreenHolds.clearSession()
        holds = ScreenHolds(prefs) { clock }
    }

    @After fun tearDown() = ScreenHolds.clearSession()

    @Test fun holdingSavesTheHoldPerGatewayAndBot() {
        holds.note(mine("v_1"), "v_1", "gw-a", "ivy")
        assertEquals("v_1", holds.saved("gw-a", "ivy")?.id)
        assertEquals("v_1", holds.own("gw-a", "ivy"))
        assertNull(holds.saved("gw-b", "ivy"))
        assertNull(holds.saved("gw-a", "oak"))

        // A relaunch: a new run's holds, the same preferences.
        ScreenHolds.clearSession()
        val next = ScreenHolds(prefs) { clock + 60 }
        assertNull(next.own("gw-a", "ivy"))
        val saved = next.saved("gw-a", "ivy")!!
        // The lease still names it and the new attach does not: "You were in control".
        assertEquals(saved, ScreenHolds.heldBefore(saved, mine("v_1"), "v_2"))
        assertNull(ScreenHolds.heldBefore(saved, mine("v_1"), "v_1"))
        assertNull(ScreenHolds.heldBefore(saved, ScreenLease(), "v_2"))
        assertNull(ScreenHolds.heldBefore(saved, mine("v_9"), "v_2"))
    }

    @Test fun theBotOrSomeoneElseEndsTheSavedHold() {
        holds.note(mine("v_1"), "v_1", "gw", "ivy")
        holds.note(mine("v_9"), "v_2", "gw", "ivy")
        assertNull(holds.saved("gw", "ivy"))
        assertEquals("v_1", holds.own("gw", "ivy"))
        holds.note(mine("v_1"), "v_1", "gw", "ivy")
        holds.note(ScreenLease(ScreenHolder.AGENT), "v_1", "gw", "ivy")
        assertNull(holds.saved("gw", "ivy"))
        assertNull(holds.own("gw", "ivy"))
        // No lease known: nothing changes.
        holds.note(mine("v_3"), "v_3", "gw", "ivy")
        holds.note(null, null, "gw", "ivy")
        assertEquals("v_3", holds.saved("gw", "ivy")?.id)
    }

    @Test fun oldOrDamagedHoldsAreDropped() {
        holds.note(mine("v_1"), "v_1", "gw", "ivy")
        clock += ScreenHolds.MAX_AGE_S
        assertNull(holds.saved("gw", "ivy"))
        assertFalse(prefs.contains(ScreenHolds.heldKey("gw", "ivy")))

        prefs.edit().putString(ScreenHolds.heldKey("gw", "ivy"), """{"id":"v_1","hash":"wrong","at":$clock}""").commit()
        assertNull(holds.saved("gw", "ivy"))
        prefs.edit().putString(ScreenHolds.heldKey("gw", "ivy"), "not json").commit()
        assertNull(holds.saved("gw", "ivy"))
        prefs.edit().putInt(ScreenHolds.heldKey("gw", "ivy"), 3).commit()
        assertNull(holds.saved("gw", "ivy"))
        assertFalse(prefs.contains(ScreenHolds.heldKey("gw", "ivy")))
    }

    @Test fun reclaimOnlyAnIdThisAppHeld() {
        assertTrue(ScreenHolds.shouldReclaim("v_1", "v_2", mine("v_1"), null))
        assertTrue(ScreenHolds.shouldReclaim(null, "v_2", mine("v_1"), "v_1"))
        assertFalse(ScreenHolds.shouldReclaim("v_1", "v_2", mine("v_2"), null))
        assertFalse(ScreenHolds.shouldReclaim("v_1", "v_2", mine("v_9"), null))
        assertFalse(ScreenHolds.shouldReclaim("v_1", "v_2", ScreenLease(), null))
        assertFalse(ScreenHolds.shouldReclaim("v_1", "v_2", null, "v_1"))
    }

    @Test fun leavingHandsBackOrReleasesBySavedId() {
        val saved = SavedHold("v_0", ScreenWire.viewerHash("v_0"), clock)
        assertEquals(ScreenHolds.Leave.CloseHandsBack, ScreenHolds.leave(true, true, "v_1", saved))
        assertEquals(ScreenHolds.Leave.Release("v_1"), ScreenHolds.leave(true, false, "v_1", saved))
        assertEquals(ScreenHolds.Leave.Release("v_0"), ScreenHolds.leave(false, true, "v_1", saved))
        assertEquals(ScreenHolds.Leave.Nothing, ScreenHolds.leave(false, false, "v_1", null))
    }

    @Test fun macInputIsReadyOnlyWithControlAndAccessibility() {
        fun parse(text: String) = MacScreen.parse(HermesJson.parseToJsonElement(text))
        assertNull(parse("""{"installed":false}"""))
        assertNull(parse("""{"installed":"true"}"""))
        assertEquals(MacScreen(control = true, inputReady = true), parse("""{"installed":true,"control":true,"helper":{"tcc":{"events":true}}}"""))
        assertEquals(MacScreen(control = true, inputReady = false), parse("""{"installed":true,"control":true,"helper":{"tcc":{"events":false}}}"""))
        assertEquals(MacScreen(control = false, inputReady = false), parse("""{"installed":true,"control":false,"helper":{"tcc":{"events":true}}}"""))
        val locked = parse("""{"installed":true,"control":true,"helper":{"locked":true,"secure_input":true,"tcc":{"events":true}}}""")!!
        assertTrue(locked.locked && locked.secureInput)
        assertEquals(
            listOf(
                "Control needs setup on this Mac before taps and typing can work.",
                "The Mac is locked: taps and typing are ignored until it is unlocked at the Mac.",
                "A password field has focus on the Mac, so macOS blocks typed text.",
            ),
            MacScreen.notes(MacScreen(control = false, locked = true, secureInput = true)),
        )
        assertTrue(MacScreen.notes(null).isEmpty())
    }

    @Test fun healthTriesTheCurrentRouteThenTheOldOne() = runBlocking {
        val asked = mutableListOf<String>()
        var legacyOnly = true
        val reader = MacScreenHealthReader { route ->
            asked += route
            if (legacyOnly && route == MacScreenHealthReader.CURRENT) throw GatewayError("http-404", status = 404)
            JsonObject(emptyMap())
        }
        reader.read()
        assertEquals(listOf(MacScreenHealthReader.CURRENT, MacScreenHealthReader.LEGACY), asked)
        assertEquals(MacScreenHealthReader.LEGACY, reader.remembered)
        asked.clear()
        reader.read()
        assertEquals(listOf(MacScreenHealthReader.LEGACY), asked)

        val none = MacScreenHealthReader { throw GatewayError("http-404", status = 404) }
        assertNull(none.read())
        assertNull(none.remembered)

        val failing = MacScreenHealthReader { throw GatewayError("http-500", status = 500) }
        try { failing.read(); throw AssertionError("expected a throw") } catch (e: GatewayError) { assertEquals(500, e.status) }
        legacyOnly = false
    }

    @Test fun captionAndTakeWordsForAHeldScreen() {
        assertEquals("You were in control", ControlWords.screenCaption(mine("v_1"), false, "Ivy", held = true))
        assertEquals("You are in control", ControlWords.screenCaption(mine("v_1"), true, "Ivy", held = true))
        assertEquals("Resume Control", ControlWords.take(true))
        assertEquals("Take Control", ControlWords.take(false))
    }
}
