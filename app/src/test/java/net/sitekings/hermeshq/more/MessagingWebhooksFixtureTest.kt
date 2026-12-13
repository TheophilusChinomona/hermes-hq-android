package net.sitekings.hermeshq.more

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Messaging and Webhooks against upstream's morepages fixture (windows/ci/fixtures/morepages/messaging.py and
 * webhooks.py). Skipped unless HERMES_MOREPAGES_CREDENTIALS names the fixture's credentials file.
 */
class MessagingWebhooksFixtureTest {
    private val credsPath = System.getenv("HERMES_MOREPAGES_CREDENTIALS")

    private suspend fun signIn(): GatewayHttp {
        val c = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val http = GatewayHttp(SignIn.password(c.str("url")!!, c.str("username")!!, c.str("password")!!), onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        return http
    }

    @Test fun messagingReads() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val api = MessagingApi(signIn())
        val platforms = api.platforms("default")
        assertTrue(platforms.isNotEmpty())
        assertTrue(platforms.any { it.status.tone == MessagingStatus.Tone.GOOD })
        assertTrue(platforms.any { !it.configured && it.status.text == "Needs setup" })
        val pairing = api.pairing("default")
        assertTrue(pairing.pending.isNotEmpty() && pairing.pending.all { it.requestId != null })
        assertTrue(pairing.approved.isNotEmpty())
    }

    @Test fun webhooksReadAndToggle() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val api = WebhooksApi(signIn())
        val before = api.list()
        val route = before.subscriptions.first { it.enabled }
        api.setEnabled(route.name, false)
        assertFalse(api.list().subscriptions.first { it.name == route.name }.enabled)
        api.setEnabled(route.name, true)
        assertTrue(api.list().subscriptions.first { it.name == route.name }.enabled)
        assertEquals(before.subscriptions.map { it.name }, api.list().subscriptions.map { it.name })
    }
}
