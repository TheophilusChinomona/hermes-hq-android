package net.sitekings.hermeshq.onboarding

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import javax.crypto.KeyGenerator

/**
 * Ported from upstream Tests/Onboarding/OnboardingFlowTests.swift (the entry) and FirstRunArrivalTests.swift (the
 * arriving bot, the words), then the real app: a first launch opens on the welcome, the guide's pages, and Try the
 * Demo from the first run ending on "Hermes is here." once. Pictures go to build/shots/onboarding.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class FirstRunTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/onboarding"

    @Before fun clean() = FirstRun.resetForTests()
    @After fun after() = FirstRun.resetForTests()

    @Test fun aFirstRunOpensOnTheWelcomeAndAnythingToGoOnOpensTheForm() {
        assertEquals(FirstRun.Entry.WELCOME, FirstRun.entry(null, null, null, signedInBefore = false, savedGateways = 0))
        assertEquals(FirstRun.Entry.WELCOME, FirstRun.entry("  ", "\n", "", signedInBefore = false, savedGateways = 0))
        assertEquals(FirstRun.Entry.FORM, FirstRun.entry(null, null, null, signedInBefore = true, savedGateways = 0))
        assertEquals(FirstRun.Entry.FORM, FirstRun.entry("https://a.example.com", null, null, signedInBefore = false, savedGateways = 0))
        assertEquals(FirstRun.Entry.FORM, FirstRun.entry(null, "https://b.example.com", null, signedInBefore = false, savedGateways = 0))
        assertEquals(FirstRun.Entry.FORM, FirstRun.entry(null, null, "Sign in again.", signedInBefore = false, savedGateways = 0))
        assertEquals("an install that has a saved gateway is never new", FirstRun.Entry.FORM, FirstRun.entry(null, null, null, signedInBefore = false, savedGateways = 1))
    }

    @Test fun onlyASignInFromTheDrawnFirstRunArrivesAndOnce() {
        FirstRun.signedIn()
        assertFalse("an existing install signing in never sees it", FirstRun.arriving.value)
        assertTrue(FirstRun.signedInBefore)
        FirstRun.drawn = true
        FirstRun.signedIn()
        assertTrue(FirstRun.arriving.value)
        FirstRun.arrived()
        FirstRun.signedIn()
        assertFalse(FirstRun.arriving.value)
    }

    private fun roster(text: String) = parseRoster(Json.parseToJsonElement(text) as JsonElement)

    @Test fun theArrivingBotIsTheDefault() {
        val bots = roster("""{"profiles":[{"name":"ivy","is_default":false},{"name":"default","is_default":true},{"name":"wren"}]}""")
        assertEquals("default", FirstRun.arriving(bots)?.profile)
        assertEquals(listOf("ivy", "wren"), FirstRun.others(bots).map { it.profile })
        val marked = roster("""{"profiles":[{"name":"juno","is_default":false},{"name":"otto","is_default":true}]}""")
        assertEquals("otto", FirstRun.arriving(marked)?.profile)
        assertNull(FirstRun.arriving(emptyList()))
        assertTrue("no list, no count", FirstRun.others(emptyList()).isEmpty())
    }

    @Test fun theMocksWords() {
        assertEquals("Ask from anywhere. Get a ping the moment it’s done.", FirstRunCopy.HELLO_LEAD)
        assertEquals("It stays on your computer. Only you get in.", FirstRunCopy.TRUST)
        assertEquals("Step 1 of 3", FirstRunCopy.WHERE_EYEBROW); assertEquals("Step 2 of 3", FirstRunCopy.NOTE_EYEBROW)
        assertEquals("Send your Hermes this note.", FirstRunCopy.NOTE_HEADING)
        assertEquals("Sent. Hermes is on it.", FirstRunCopy.SENT_HEADING)
        assertEquals("Hermes is here.", FirstRunCopy.HERE_HEADING)
        assertEquals(3, FirstRunCopy.next.size)
        assertEquals("Tap the link", FirstRunCopy.next[2].first)
        assertEquals("and 1 more agent came with it", FirstRunCopy.others(1))
        assertEquals("and 3 more agents came with it", FirstRunCopy.others(3))
        for (title in listOf(FirstRunCopy.SEND, FirstRunCopy.COPY, FirstRunCopy.SAY_HELLO, FirstRunCopy.START, FirstRunCopy.HAVE_ADDRESS, FirstRunCopy.NOTE_HAVE_ADDRESS)) {
            val words = title.split(" ").filter { it !in setOf("a", "an", "the", "it", "to", "with", "of", "in") }
            assertTrue("Title Case: $title", words.all { it.first().isUpperCase() })
        }
    }

    @Test fun theNotesStartIsTheRealNote() {
        val excerpt = FirstRunCopy.excerpt(FirstRunCopy.note)
        assertTrue(excerpt.startsWith("“Please connect this computer to HQ"))
        assertTrue(excerpt.endsWith("…”"))
        assertFalse("cut before “and sign in”", excerpt.contains("sign in"))
        assertEquals("“One line only…”", FirstRunCopy.excerpt("One line only"))
        assertTrue(FirstRunCopy.note.contains(FirstRunCopy.CONNECT_COMMAND + " -s -- --agent"))
        assertFalse("no secret, no address of anyone's", Regex("ts\\.net|password=", RegexOption.IGNORE_CASE).containsMatchIn(FirstRunCopy.note))
    }

    // MARK: The real app

    private fun pump(seconds: Double, until: () -> Boolean = { false }): Boolean {
        repeat((seconds * 4).toInt().coerceAtLeast(1)) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(text: String) { rule.onAllNodesWithText(text)[0].performClick(); pump(1.0) }
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$dir/$name.png") }

    @Test fun aFirstLaunchWalksTheGuideAndTheDemoArrivesOnce() {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        AppPrefs.get(app).setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        rule.setContent { HermesTheme { AppHost(model) } }
        model.launch()
        assertTrue("never signed out", pump(10.0) { model.phase.value is AppModel.Phase.SignedOut })
        assertTrue(pump(3.0) { shows("wherever you are.") })
        assertFalse("the form waits behind the welcome", shows("Hermes Address"))
        shot("1-hello")
        tap("Get Started")
        assertTrue(shows("Where is your Hermes?"))
        shot("2-where")
        tap("On my computer")
        assertTrue(shows("Send your Hermes this note."))
        assertTrue(shows("“Please connect this computer to HQ"))
        shot("3-note")
        tap("Copy It Instead")
        assertTrue(shows("Sent. Hermes is on it."))
        assertTrue(shows("Hermes sets itself up"))
        shot("4-sent")
        tap("I Have the Address")
        assertTrue(shows("Hermes Address"))
        shot("5-form")
        tap("Try the Demo")
        model.onForeground()
        assertTrue("the demo arrives", pump(30.0) { model.roster.value.bots.isNotEmpty() && shows("Hermes is here.") })
        pump(2.0)
        shot("6-here")
        assertTrue(FirstRun.signedInBefore)
        rule.onAllNodesWithTag("onboarding.here.hello")[0].performClick()
        pump(2.0)
        assertFalse("once: Say Hello lets it go", shows("Hermes is here."))
        assertFalse(FirstRun.arriving.value)
    }

    @Test fun getHermesFirstOffersTwoWays() {
        rule.setContent { HermesTheme { net.sitekings.hermeshq.ui.onboarding.FirstRunFlow(form = {}, start = FirstRun.Step.GET_HERMES) } }
        pump(1.0)
        assertTrue(shows("Get Hermes first.")); assertTrue(shows("Start one on Hermes Cloud")); assertTrue(shows("Install it on a computer"))
        shot("7-get-hermes")
        tap("I’ve Installed Hermes")
        assertTrue(shows("Send your Hermes this note."))
    }
}
