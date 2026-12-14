package net.sitekings.hermeshq.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Installing and updating the browser add-on from Watch Browser (upstream PushSetupOffer.installBrowser / updateBrowser). */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserAddOnSetupTest {
    private fun json(text: String) = HermesJson.parseToJsonElement(text)

    private class Fake(var listed: String, var installAnswer: String = """{"ok":true,"name":"hermes-hq-browser"}""") {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var after: String? = null
        var rpcError: RpcException? = null
        suspend fun call(method: String, params: JsonObject, timeout: Long): JsonElement {
            calls += method to params
            rpcError?.let { throw it }
            return when (params.str("action")) {
                "list" -> HermesJson.parseToJsonElement(listed)
                "install" -> { after?.let { listed = it }; HermesJson.parseToJsonElement(installAnswer) }
                else -> error("unexpected")
            }
        }
    }

    private fun setup(scope: TestScope, fake: Fake, healths: MutableList<JsonElement?>): Pair<BrowserAddOnSetup, MutableList<BrowserAddOnSetup.Phase>> {
        val seen = mutableListOf<BrowserAddOnSetup.Phase>()
        var t = 0L
        val s = BrowserAddOnSetup(scope, { m, p, ms -> fake.call(m, p, ms) }, { healths.removeFirstOrNull() }, sleep = { t += it }, clock = { t })
        s.onChange = { seen += it }
        return s to seen
    }

    @Test fun installsOnTheMainProfileThenWaitsForTheRestart() = runTest(StandardTestDispatcher()) {
        val fake = Fake("""{"plugins":[]}""").apply { after = """{"plugins":[{"name":"hermes-hq-browser","version":"3.13.1"}]}""" }
        val down = json("""{"installed":true,"protocol":3,"version":"3.6.0"}""")
        val on = json("""{"installed":true,"protocol":3,"version":"3.13.1","features":{"control":true,"dialogs":true}}""")
        val (s, seen) = setup(this, fake, mutableListOf(null, down, on))
        s.start(update = false)
        advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.Done("3.13.1"), s.phase)
        assertTrue(seen.contains(BrowserAddOnSetup.Phase.Restart("3.13.1")))
        val install = fake.calls.first { it.second.str("action") == "install" }.second
        assertEquals("default", install.str("profile"))
        assertEquals(BrowserAddOn.SOURCE, install.str("identifier"))
        assertEquals("true", install["force"].toString())
        assertEquals("true", install["enable"].toString())
    }

    @Test fun theNewestOutIsStillTooOld() = runTest(StandardTestDispatcher()) {
        val fake = Fake("""{"plugins":[{"name":"hermes-hq-browser","version":"3.6.0"}]}""").apply { after = """{"plugins":[{"name":"hermes-hq-browser","version":"3.12.0"}]}""" }
        val (s, _) = setup(this, fake, mutableListOf())
        s.start(update = true)
        advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.NotOut("3.12.0", BrowserAddOn.WANTED_VERSION), s.phase)
    }

    @Test fun refusalsOfferTheRequestInstead() = runTest(StandardTestDispatcher()) {
        // A scan Hermes wants consent for.
        val consent = Fake("""{"plugins":[]}""", installAnswer = """{"ok":true,"consent_required":true}""")
        val (a, _) = setup(this, consent, mutableListOf())
        a.start(update = false); advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.Refused(false, BrowserAddOnSetup.REFUSED), a.phase)
        // The old name is still there: the main bot's careful swap, never a blind install.
        val legacy = Fake("""{"plugins":[{"name":"dispatch-browser","version":"3.3.0"}]}""")
        val (b, _) = setup(this, legacy, mutableListOf())
        b.start(update = true); advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.Refused(true, BrowserAddOnSetup.OLD_COPY), b.phase)
        assertTrue(legacy.calls.none { it.second.str("action") == "install" })
        // A Hermes without the plugin manager.
        val old = Fake("{}").apply { rpcError = RpcException(-32601, "Unknown method plugins.manage") }
        val (c, _) = setup(this, old, mutableListOf())
        c.start(update = false); advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.Refused(false, BrowserAddOnSetup.TOO_OLD), c.phase)
    }

    @Test fun aRestartThatNeverComesEndsAfterFifteenMinutes() = runTest(StandardTestDispatcher()) {
        val fake = Fake("""{"plugins":[]}""")
        val (s, _) = setup(this, fake, MutableList(400) { null })
        s.start(update = false); advanceUntilIdle()
        assertEquals(BrowserAddOnSetup.Phase.TimedOut(false), s.phase)
    }
}
