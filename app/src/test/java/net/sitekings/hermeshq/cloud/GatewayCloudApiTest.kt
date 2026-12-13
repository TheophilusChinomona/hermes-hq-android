package net.sitekings.hermeshq.cloud

import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayHttp
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections

/** The gateway's own Hermes Cloud routes (iOS GatewayCloudAPI; vectors from Hermes100ParityTests). Invented data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GatewayCloudApiTest {
    private lateinit var server: MockWebServer
    private val seen = Collections.synchronizedList(ArrayList<String>())
    private val bodies = Collections.synchronizedList(ArrayList<String>())

    @Before fun start() { server = MockWebServer() }
    @After fun stop() { server.shutdown() }

    private fun api(route: (RecordedRequest) -> MockResponse): GatewayCloudApi {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen.add("${request.method} ${request.path}")
                bodies.add(request.body.readUtf8())
                return route(request)
            }
        }
        server.start()
        val account = GatewayAccount(url = server.url("/").toString().trimEnd('/'), username = "demo")
        return GatewayCloudApi(GatewayHttp(account, onAccountChanged = {}, onRejected = {}))
    }

    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun machinesAndRefreshRead() = runBlocking {
        val api = api { r ->
            when (r.path) {
                "/api/cloud/machines", "/api/cloud/machines/refresh" ->
                    json("""{"accountId":"acc-1","loggedIn":true,"machines":[{"id":"ag-1","name":"Cloud Demo","status":"running","url":"https://cloud.example.com"}]}""")
                else -> json("{}", 404)
            }
        }
        val snap = api.machines()
        assertEquals("acc-1", snap.accountId); assertTrue(snap.loggedIn)
        assertEquals("ag-1", snap.machines.single().id); assertEquals("https://cloud.example.com", snap.machines.single().url)
        api.refreshMachines("acc-1")
        assertEquals(listOf("GET /api/cloud/machines", "POST /api/cloud/machines/refresh"), seen.toList())
        assertTrue(bodies.last().contains("\"accountId\":\"acc-1\""))
    }

    @Test fun agentTokenAsksAgainAfterARefusal() = runBlocking {
        val api = api { r -> if (r.path == "/api/cloud/agents/ag-1/token") json("""{"token":"fresh-tok","expiresAt":1800000000}""") else json("{}", 404) }
        val token = api.mintAgentToken("ag-1", rejectedToken = "old-tok")!!
        assertEquals("fresh-tok", token.token)
        assertEquals(1_800_000_000.0, token.expiresAt!!, 0.0)
        assertTrue(bodies.single().contains("\"rejectedToken\":\"old-tok\""))
        assertFalse(token.toString().contains("fresh-tok"))   // never printed
    }

    @Test fun anAgentIdIsOnePathSegment() = runBlocking {
        val api = api { json("""{"status":"starting","ready":false}""") }
        api.startAgent("a/b?c")
        assertEquals("POST /api/cloud/agents/a%2Fb%3Fc/start", seen.single())
    }

    @Test fun refusalsReadTheirCode() = runBlocking {
        val api = api { json("""{"detail":{"code":"not_logged_in","message":"Sign in to Nous Portal on the gateway."}}""", 409) }
        val error = runCatching { api.machines() }.exceptionOrNull() as GatewayCloudError
        assertEquals("not_logged_in", error.code)
    }
}
