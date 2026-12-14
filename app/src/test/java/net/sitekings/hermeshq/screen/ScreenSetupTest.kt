package net.sitekings.hermeshq.screen

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** [screen] Enable Screen Control and "Set up with Hermes" (upstream ScreenSetup.swift, its tests and §5.13). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenSetupTest {
    @get:Rule val rule = createComposeRule()

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    @Test fun thePromptIsTheIphonesWordForWord() {
        val bytes = ScreenSetupPrompt.text.toByteArray(Charsets.UTF_8)
        assertEquals(3953, bytes.size)
        assertEquals(ScreenSetupPrompt.SHA256, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
        val message = ScreenSetupPrompt.message("[file: hermes-hq-screen-setup.zip]", "abc", ScreenSetupBundle.HELPER_APP_PATH)
        assertTrue(message.startsWith(ScreenSetupPrompt.text + "\n\nInstaller source: [file: hermes-hq-screen-setup.zip]\nSHA-256: abc"))
        assertTrue(message.endsWith("\nSigned helper inside the bundle: hermes-hq-screen-setup/Hermes HQ Screen.app"))
        assertFalse(ScreenSetupPrompt.message("ref", "abc", null).contains("Signed helper"))
    }

    @Test fun theInstallerIsOnlySentWhenItsTheReviewedBytes() {
        val asset = File("src/main/assets/" + ScreenSetupBundle.ASSET)
        val bundle = ScreenSetupBundle.verified(asset.readBytes())
        assertEquals(ScreenSetupBundle.EXPECTED_SHA256, bundle.sha256)
        assertEquals("hermes-hq-screen-setup.zip", bundle.filename)
        assertTrue(bundle.dataUrl.startsWith("data:application/zip;base64,UEsD"))
        for (bad in listOf(null, ByteArray(10), ByteArray(ScreenSetupBundle.BYTE_COUNT))) {
            try { ScreenSetupBundle.verified(bad); fail("accepted unreviewed bytes") } catch (e: ScreenSetupError.Thrown) {
                assertEquals("Hermes could not receive the Mac screen installer. Try again.", e.error.message)
            }
        }
    }

    @Test fun theGatewaysAttachAnswer() {
        assertEquals("[file: setup.zip]", ScreenSetupAttach.refText(json("""{"attached":true,"ref_text":"[file: setup.zip]"}""")))
        try { ScreenSetupAttach.refText(json("""{"attached":false,"message":"Files are off on this gateway."}""")); fail() } catch (e: ScreenSetupError.Thrown) {
            assertEquals("Files are off on this gateway.", e.error.message)
        }
        try { ScreenSetupAttach.refText(json("""{"attached":true,"ref_text":"  "}""")); fail() } catch (e: ScreenSetupError.Thrown) {
            assertEquals(ScreenSetupError.Installer(null), e.error)
        }
        val p = ScreenSetupAttach.params("rt-1", "finance", ScreenSetupBundle("a.zip", "data:x", "h", "p"))
        assertEquals(setOf("session_id", "profile", "name", "data_url"), p.keys)
    }

    @Test fun checkSetupSaysWhatIsLeft() {
        val ready = """{"installed":true,"platform":"darwin","ok":true,"drift":[],"enabled":true,"control":true,
            "helper":{"ok":true,"tcc":{"screen":true,"events":true}}}"""
        val status = ScreenStatus(supported = true, installed = true, running = true, display = "This Mac")
        assertEquals(MacScreenReadiness.READY, MacScreenReadiness.message(json(ready), status))
        assertEquals("The Mac screen plugin is not loaded in this gateway yet.", MacScreenReadiness.message(null, status))
        assertEquals("Viewing is ready. Finish setup with Hermes to enable pointer, clicks, and typing.",
            MacScreenReadiness.message(json(ready.replace("\"control\":true", "\"control\":false")), status))
        assertEquals("Allow Accessibility for Hermes HQ Screen on the Mac to use control.",
            MacScreenReadiness.message(json(ready.replace("\"events\":true", "\"events\":false")), status))
        assertEquals("This gateway has not finished loading the Mac screen setup.",
            MacScreenReadiness.message(json(ready), status.copy(missing = listOf("xdotool"))))
        assertEquals("The Mac screen helper is ready. Open Screen to start sharing.", MacScreenReadiness.message(json(ready), status.copy(running = false)))
        assertEquals(listOf("xdotool"), ScreenStatus.parse(json("""{"missing":["xdotool"]}"""))!!.missing)
    }

    @Test fun theRowShowsOnlyWhileTheMacsInputIsNotReady() {
        val mac = ScreenStatus(display = "This Mac")
        assertTrue(ScreenSetupState.offersControl(mac, null))
        assertTrue(ScreenSetupState.offersControl(mac, MacScreen(control = true, inputReady = false)))
        assertFalse(ScreenSetupState.offersControl(mac, MacScreen(control = true, inputReady = true)))
        assertFalse(ScreenSetupState.offersControl(ScreenStatus(display = ":1"), null))
    }

    @Test fun enableControlAsksOnceThenSaysItWasRequested() {
        val asked = ArrayList<Boolean>()
        val state = ScreenSetupState("demo|finance", request = { resume -> asked += resume; null }, check = { "Allow Accessibility for Hermes HQ Screen on the Mac to use control." },
            scope = CoroutineScope(Dispatchers.Main.immediate))
        rule.setContent { ScreenSetupCard(state, controlOnly = true) }
        rule.onNodeWithText("Enable Screen Control").assertExists()
        rule.onNodeWithText("Enable Control with Hermes").assertExists()
        rule.onNodeWithTag("screen.setup.primary", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf(true), asked)
        rule.onNodeWithTag("screen.setup.message", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(ScreenSetupCopy.REQUESTED).assertExists()
        rule.onNodeWithText("Continue with Hermes").assertExists()
        rule.onNodeWithTag("screen.setup.check", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Allow Accessibility for Hermes HQ Screen on the Mac to use control.").assertExists()
    }

    @Test fun aFailedRequestShowsWhy() {
        val state = ScreenSetupState("demo|finance", request = { ScreenSetupError.ChatDidNotOpen }, check = { error("offline") },
            scope = CoroutineScope(Dispatchers.Main.immediate))
        rule.setContent { ScreenSetupCard(state, controlOnly = false, needsUpdate = true) }
        rule.onNodeWithText("Set Up Viewing and Control").assertExists()
        rule.onNodeWithText(ScreenSetupCopy.UPDATE).assertExists()
        rule.onNodeWithTag("screen.setup.primary", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Hermes could not open this bot’s chat. Try again.").assertExists()
        rule.onNodeWithText("Set Up with Hermes").assertExists()
    }
}
