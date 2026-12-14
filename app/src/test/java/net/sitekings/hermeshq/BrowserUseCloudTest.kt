package net.sitekings.hermeshq

import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.browser.BrowserCloud
import net.sitekings.hermeshq.browser.BrowserCloudApi
import net.sitekings.hermeshq.browser.BrowserCloudHealth
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.settings.MainBotRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings › Browser Use Cloud's wire and the main-bot requests (upstream BrowserService, BrowserCloudSettings, MainBotRequest). */
class BrowserUseCloudTest {
    private fun json(s: String) = Json.parseToJsonElement(s)

    @Test fun parsesTheCloudAnswerWithoutTheKey() {
        val c = BrowserCloud.parse(json("""{"schema":"hermes-hq-browser.cloud.v1","key_set":true,"key_hint":"…abcd-extra","all":true,"skipped":["otto","ivy"]}"""))!!
        assertTrue(c.keySet)
        assertEquals("…abcd-ex", c.keyHint)
        assertTrue(c.all)
        assertEquals(listOf("otto", "ivy"), c.skipped)
        assertNull(BrowserCloud.parse(json("""{"schema":"other","key_set":true}""")))
        assertFalse(BrowserCloud.parse(json("""{"schema":"hermes-hq-browser.cloud.v1"}"""))!!.keySet)
        val many = BrowserCloud.parse(json("""{"schema":"hermes-hq-browser.cloud.v1","skipped":[${(1..80).joinToString(",") { "\"bot$it\"" }}]}"""))!!
        assertEquals(50, many.skipped.size)
    }

    @Test fun healthSaysWhatTheAddOnOffers() {
        val h = json("""{"features":{"cloud":true,"cloud_all":true},"hosted":true}""")
        assertTrue(BrowserCloudHealth.offersCloud(h) && BrowserCloudHealth.offersCloudForAll(h) && BrowserCloudHealth.hosted(h))
        assertFalse(BrowserCloudHealth.offersCloudForAll(json("""{"features":{"cloud_all":true}}""")))
        assertFalse(BrowserCloudHealth.offersCloud(json("""{"features":{}}""")))
    }

    @Test fun skippedLineNamesTheBotsLeftAsTheyWere() {
        assertNull(BrowserCloud.skippedLine(emptyList()))
        assertEquals("otto was left as it was: its browser tools or the browser add‑on are turned off.", BrowserCloud.skippedLine(listOf("otto")))
        assertEquals("otto and ivy were left as they were: their browser tools or the browser add‑on are turned off.", BrowserCloud.skippedLine(listOf("otto", "ivy")))
        assertTrue(BrowserCloud.skippedLine(listOf("otto", "ivy", "a", "b"))!!.startsWith("otto, ivy and 2 more were"))
    }

    @Test fun aRefusalShowsTheAddOnsOwnWords() {
        assertEquals("Browser Use rejected the key.", BrowserCloudApi.detail(GatewayError("http-400", "x", 400, """{"detail":"Browser Use rejected the key."}""")))
        assertNull(BrowserCloudApi.detail(GatewayError("http-500", "x", 500, "not json")))
        assertNull(BrowserCloudApi.detail(IllegalStateException("x")))
    }

    @Test fun mainBotRequestsAreSentOnce() {
        assertEquals(MainBotRequest.Step.ALREADY_QUEUED, MainBotRequest.step(listOf(" Please restart "), "Please restart"))
        assertEquals(MainBotRequest.Step.SEND, MainBotRequest.step(emptyList(), "Please restart"))
        val prompt = MainBotRequest.restartPrompt("Proactivity (Beta)", "hermes-hq-push", "Main")
        assertTrue(prompt.contains("Proactivity (Beta)") && prompt.contains("hermes-hq-push"))
        assertTrue(MainBotRequest.browserInstall.contains("hermes plugins install ${net.sitekings.hermeshq.browser.BrowserAddOn.SOURCE} --enable"))
        assertFalse(MainBotRequest.browserInstall.contains("iPhone"))
    }
}
