package net.sitekings.hermeshq.more

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The More pages' REST reads against upstream's morepages fixture (windows/ci/fixtures/morepages-gateway.py, started
 * with HQN_MOREPAGES_ANY_PORT=1). Skipped unless HERMES_MOREPAGES_CREDENTIALS names the fixture's credentials file.
 */
class MorePagesFixtureTest {
    private val credsPath = System.getenv("HERMES_MOREPAGES_CREDENTIALS")

    private suspend fun signIn(): GatewayHttp {
        val c = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val http = GatewayHttp(SignIn.password(c.str("url")!!, c.str("username")!!, c.str("password")!!), onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        return http
    }

    @Test fun morePagesRead() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val http = signIn()
        val graph = withTimeout(30_000) { StarGraph.from(http.json("GET", "/api/learning/graph", timeoutS = 30)) }
        assertFalse(graph.isEmpty)
        val api = CommandCenterApi(http)
        assertTrue(api.status().version != null)
        assertTrue(!api.usage(7).isEmpty)
        assertTrue(PluginPagesMore.list(http, "default").any { it.name == "notes" })
    }
}
