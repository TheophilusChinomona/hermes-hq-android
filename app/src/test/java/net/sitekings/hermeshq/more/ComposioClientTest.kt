package net.sitekings.hermeshq.more

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import javax.crypto.KeyGenerator

/** Connect Apps' Composio requests (upstream `Tests/Capabilities/ComposioTests.swift`'s vectors that Android ports). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposioClientTest {
    private val server = MockWebServer()
    private lateinit var keys: ComposioKeys
    private lateinit var client: ComposioClient
    private val key = "example_key_1234"

    @Before fun setUp() {
        ComposioKeys.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        keys = ComposioKeys(ApplicationProvider.getApplicationContext())
        keys.clear()
        server.start()
        client = ComposioClient(keys, server.url("/"))
    }

    @After fun tearDown() { server.shutdown(); keys.clear(); ComposioKeys.keyForTests = null }

    @Test fun keyIsKeptEncryptedAndChecked() {
        assertFalse(keys.status().first)
        assertTrue(ComposioKeys.plausible(key)); assertFalse(ComposioKeys.plausible("short")); assertFalse(ComposioKeys.plausible("has space here"))
        keys.save(key)
        assertEquals(true to "1234", keys.status())
        val file = java.io.File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "composio.key")
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(key))
        keys.clear()
        assertNull(keys.read())
    }

    @Test fun noKeyNoRequest() = runBlocking {
        val e = runCatching { client.readSession("s1") }.exceptionOrNull() as ComposioError
        assertEquals(ComposioError.Kind.NO_KEY, e.kind)
        assertEquals(0, server.requestCount)
    }

    @Test fun createsAMultiAccountSessionWithTheKeyHeader() = runBlocking {
        keys.save(key)
        server.enqueue(MockResponse().setBody("""{"session_id":"trs_1","mcp":{"url":"https://backend.composio.dev/tool_router/trs_1/mcp"},"config":{"user_id":"dispatch-0a0b0c0d0e0f"}}"""))
        val s = client.createSession("dispatch-0a0b0c0d0e0f")
        assertEquals(ComposioSession("trs_1", "https://backend.composio.dev/tool_router/trs_1/mcp", "dispatch-0a0b0c0d0e0f"), s)
        val r = server.takeRequest()
        assertEquals("POST", r.method); assertEquals("/api/v3.1/tool_router/session", r.path); assertEquals(key, r.getHeader("x-api-key"))
        val body = HermesJson.parseToJsonElement(r.body.readUtf8()).jsonObject
        assertEquals(JsonPrimitive(true), body["multi_account"]!!.jsonObject["enable"])
        assertEquals(JsonPrimitive(true), body["manage_connections"]!!.jsonObject["enable"])
    }

    @Test fun errorsAreWordedAndTheKeyNeverEchoed() = runBlocking {
        keys.save(key)
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals("Composio didn’t accept this API key.", (runCatching { client.readSession("s") }.exceptionOrNull() as ComposioError).message)
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"bad key $key here"}}"""))
        val m = (runCatching { client.readSession("s") }.exceptionOrNull() as ComposioError).message
        assertFalse(m.contains(key)); assertTrue(m.contains("••••"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.com/elsewhere"))
        assertEquals(ComposioError.Kind.SERVER, (runCatching { client.readSession("s") }.exceptionOrNull() as ComposioError).kind)
        assertEquals(3, server.requestCount)                                   // the redirect was not followed
    }

    @Test fun toolkitsLinksAndAccounts() = runBlocking {
        keys.save(key)
        server.enqueue(MockResponse().setBody("""{"items":[{"slug":"gmail","name":"Gmail","meta":{"description":"Mail"},
            "connected_account":{"id":"ca_1","status":"active","created_at":"2026-01-02T00:00:00Z"}},{"name":"nameless"}],"next_cursor":"c2"}"""))
        val page = client.toolkits("trs_1", search = "mail", connectedOnly = true)
        assertEquals(listOf("gmail"), page.items.map { it.slug }); assertTrue(page.items[0].connected); assertEquals("c2", page.next)
        val q = server.takeRequest().requestUrl!!
        assertEquals("/api/v3.1/tool_router/session/trs_1/toolkits", q.encodedPath)
        assertEquals("mail", q.queryParameter("search")); assertEquals("true", q.queryParameter("is_connected"))

        server.enqueue(MockResponse().setBody("""{"redirect_url":"https://connect.composio.dev/link/abc","connected_account_id":"ca_2"}"""))
        assertEquals(ComposioLink("https://connect.composio.dev/link/abc", "ca_2"), client.link("trs_1", "gmail"))
        assertEquals("/api/v3/tool_router/session/trs_1/link", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"items":[{"id":"b","status":"ACTIVE","created_at":"2026-02-01T00:00:00Z"},
            {"id":"a","status":"EXPIRED","created_at":"2026-01-01T00:00:00Z","alias":"work-drive"},{"id":"x","status":"INITIATED"}]}"""))
        val accounts = client.accounts("dispatch-0a0b0c0d0e0f", "googledrive")
        assertEquals(listOf("a", "b"), accounts.map { it.id }); assertEquals("Work Drive", accounts[0].title(1)); assertEquals("Account 2", accounts[1].title(2))
        assertEquals("googledrive", server.takeRequest().requestUrl!!.queryParameter("toolkit_slugs"))
    }

    @Test fun wordsAndChecks() {
        assertEquals("work-drive", ComposioAlias.normalized("  Work Drive! "))
        assertNull(ComposioAlias.normalized("—"))
        assertEquals("https://connect.composio.dev/x", ComposioClient.connectLink("https://connect.composio.dev/x").toString())
        assertNull(ComposioClient.connectLink("http://connect.composio.dev/x"))
        assertNull(ComposioClient.connectLink("https://composio.dev.example.com/x"))
        assertNull(ComposioClient.connectLink("https://user@composio.dev/x"))
        assertEquals("Hermes, Scout and 2 more", ComposioCatalog.nameList(listOf("Hermes", "Scout", "Ivy", "Quill")))
        assertTrue(Regex("^dispatch-[0-9a-f]{12}$").matches(Composio.newUserId()))
        assertEquals("\${COMPOSIO_API_KEY}", Composio.entry("https://example.com/mcp")["headers"]!!.jsonObject["x-api-key"]!!.let { (it as JsonPrimitive).content })
    }
}
