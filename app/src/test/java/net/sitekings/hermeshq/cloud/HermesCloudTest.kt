package net.sitekings.hermeshq.cloud

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.TimeZone
import javax.crypto.KeyGenerator

/**
 * Hermes Cloud (iOS Tests/Gateways/HermesCloudTests.swift's vectors): Portal's agent rows and tool schemas, the MCP
 * answer in either body shape, the token answer, and whole runs against a MockWebServer playing Portal's OAuth and MCP
 * endpoints (no network). Invented data only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HermesCloudTest {
    private fun json(text: String): JsonElement = HermesJson.parseToJsonElement(text)

    // Portal's own `agent` and `agents` input schemas as `tools/list` sent them on 2026-10-30 (iOS realAgentSchema).
    private val realAgentSchema = json("""{"${'$'}schema":"http://json-schema.org/draft-07/schema#","type":"object","properties":{"action":{"type":"string","enum":["start","stop","restart","create","destroy","update_env","update_image","rename","set_feature","resize","grow_disk","reassign"]},"agent_id":{"type":"string","minLength":1,"description":"The Hermes Cloud agent instance id (from agents(action='list'))."},"name":{"description":"Instance name (action='create' or action='rename').","type":"string","minLength":1,"maxLength":64},"region":{"description":"Fly region for a new instance (action='create'). Defaults to iad. Other backends choose their own placement; the response's region is where it landed.","type":"string","enum":["iad","sjc","lhr","nrt","syd","gru"]},"compute_provider":{"description":"Compute backend for a new instance (action='create'). Omit for the default a sys admin picks. Outside production, Azure, Kubernetes and Sprites require staff access and Fly needs none; production refuses any choice except DigitalOcean. DigitalOcean requires your account's OHR flag. The backend must be enabled and configured in this environment.","type":"string","enum":["fly","azure","digitalocean","kubernetes","sprites"]},"model":{"description":"LLM model id for a new instance (action='create').","type":"string"},"size":{"description":"Instance size profile key (action='create' or action='resize'), e.g. 'standard' (default, 2 GB) or 'pro' (4 GB). Resolved against the instance's own backend.","type":"string","minLength":1,"maxLength":64},"disk_gb":{"description":"Target data-volume size in GB (action='grow_disk'); one of the offered disk sizes, larger than the current one.","type":"integer","exclusiveMinimum":0,"maximum":9007199254740991},"env":{"description":"Environment variables to set (action='update_env' or action='create').","type":"object","propertyNames":{"type":"string"},"additionalProperties":{"type":"string"}},"deleted_keys":{"description":"Environment variable names to remove (action='update_env').","type":"array","items":{"type":"string"}},"feature_key":{"description":"Feature key (action='set_feature'), e.g. 'relay' (Team Gateway; the instance then also suspends while idle and wakes on inbound activity).","type":"string","minLength":1,"maxLength":64},"enabled":{"description":"Whether to enable the feature (action='set_feature').","type":"boolean"},"assign_to":{"description":"New owner (action='reassign'): 'team' (the team's own agent identity), 'group' (the group's agent identity), or 'me'. Access is unchanged.","type":"string","enum":["team","group","me"]},"group":{"description":"Group id or exact group name (action='reassign' with assign_to='group').","type":"string","minLength":1,"maxLength":200}},"required":["action"]}""")
    private val realAgentsSchema = json("""{"${'$'}schema":"http://json-schema.org/draft-07/schema#","type":"object","properties":{"action":{"type":"string","enum":["list","get","status","cost_estimate"]},"agent_id":{"type":"string","minLength":1,"description":"The Hermes Cloud agent instance id (from agents(action='list'))."}},"required":["action"]}""")

    // The shapes the real server could send: a flat schema with an action enum and per-action notes.
    private val agentSchema = json("""{"type":"object","properties":{
        "action":{"type":"string","enum":["create","start","stop","restart","destroy","update_env","update_image"]},
        "id":{"type":"string","description":"Agent id (start/stop/restart/destroy/update_env/update_image)."},
        "name":{"type":"string","description":"Name for the new agent (create)."},
        "size":{"type":"string","enum":["small","medium","large"],"default":"small","description":"Server size (create)."},
        "model":{"type":"string","description":"Model the agent uses."},
        "env":{"type":"object","description":"Environment variables (create/update_env)."},
        "image":{"type":"string","description":"Image tag (update_image)."}},"required":["action"]}""")

    // ---- Reading rows and schemas ------------------------------------------------------------------------------

    @Test fun agentRowsReadInEveryShape() {
        val ares = CloudAgent.readAll(json("""{"agents":[{"id":"a1","name":"ares","status":"running","dashboardUrl":"https://atlas-1000.agents.nousresearch.com","dashboardGatewayState":"active"}]}""")).first()
        assertEquals("atlas-1000.agents.nousresearch.com", ares.host)
        assertTrue(ares.isReady)
        val lab = CloudAgent.readAll(json("""{"agent":{"agent_id":"a2","name":"lab","state":"provisioning","dashboard_url":null}}""")).first()
        assertEquals("a2", lab.id); assertEquals("provisioning", lab.status)
        assertNull(lab.dashboardUrl); assertFalse(lab.isReady)
        val stopped = CloudAgent.readAll(json("""[{"id":"a3","status":"stopped","url":"http://insecure.example"}]""")).first()
        assertTrue(stopped.isStopped)
        assertNull(stopped.dashboardUrl)   // only https addresses are kept
        assertEquals("a3", stopped.name)
        val asleep = CloudAgent.read(json("""{"id":"a4","name":"relay","status":"suspended","isSleeping":true,"dashboardUrl":"https://relay.agents.nousresearch.com","dashboardGatewayState":"down"}"""))!!
        assertTrue(asleep.isSleeping && asleep.isReady)   // the sign-in wakes it; no start first
    }

    @Test fun portalsRealCreateFormIsSizeThenRegion() {
        val schema = CloudToolSchema.read(realAgentSchema)
        val fields = schema.fields("create")
        assertEquals(listOf("size", "region"), fields.map { it.name })
        val size = fields.first()
        assertEquals(CloudField.Kind.CHOICE, size.kind)
        assertEquals(listOf("standard", "pro", "max"), size.choices)
        assertEquals("standard", size.defaultValue)
        assertEquals("Standard · 2 GB", size.titleOf("standard"))
        assertEquals("Pro · 4 GB", size.titleOf("pro"))
        val region = fields.last()
        assertEquals(listOf("iad", "sjc", "lhr", "nrt", "syd", "gru"), region.choices)
        assertEquals("iad", region.defaultValue)
        assertEquals("São Paulo", region.titleOf("gru"))
        assertEquals("Virginia, US", region.titleOf("iad"))
        assertEquals("agent_id", schema.idKey("start"))
        assertEquals("agent_id", CloudToolSchema.read(realAgentsSchema).idKey("get"))
    }

    @Test fun choicesAndDefaultsReadFromDescriptions() {
        assertNull(CloudToolSchema.describedChoices("e.g. 'one' (only)"))   // one value isn't a list
        assertEquals(listOf("A", "B · big, 8 GB"), CloudToolSchema.describedChoices("'a' (default) or 'b' (big, 8 GB)")?.map { it.title })
        assertEquals("iad", CloudToolSchema.statedDefault("Fly region. Defaults to iad. Other backends …"))
        assertNull(CloudToolSchema.statedDefault("No default here."))
    }

    @Test fun createFormComesFromTheSchema() {
        val schema = CloudToolSchema.read(agentSchema)
        assertEquals("action", schema.actionKey)
        val fields = schema.fields("create")
        assertEquals(listOf("size"), fields.map { it.name })
        val size = fields.first()
        assertEquals(CloudField.Kind.CHOICE, size.kind)
        assertEquals(listOf("small", "medium", "large"), size.choices)
        assertEquals("small", size.defaultValue)
        assertEquals("id", schema.idKey("start"))
    }

    @Test fun oneOfBranchesGiveEachActionItsFields() {
        val schema = CloudToolSchema.read(json("""{"type":"object","oneOf":[
            {"properties":{"action":{"const":"create"},"name":{"type":"string"},"tier":{"enum":["s","m"]}},"required":["name","tier"]},
            {"properties":{"action":{"const":"stop"},"agent_id":{"type":"string"}},"required":["agent_id"]}]}"""))
        assertEquals(listOf("create", "stop"), schema.actions)
        val create = schema.fields("create")
        assertEquals(listOf("tier"), create.map { it.name })
        assertTrue(create.first().required)
        assertEquals("agent_id", schema.idKey("stop"))
    }

    @Test fun titlesReadAsWords() {
        assertEquals("Server Size", CloudToolSchema.title("server_size"))
        assertEquals("Cpu Kind", CloudToolSchema.title("cpuKind"))
        assertEquals("Medium", CloudToolSchema.title("medium"))
    }

    @Test fun everyAgentActionIsOneThePortalOffers() {
        val schema = CloudToolSchema.read(realAgentSchema)
        assertTrue(schema.actions.containsAll(CloudAction.entries.map { it.wire }))
        assertEquals("agent_id", schema.idKey("rename"))
        assertTrue(CloudAction.RESTART.restarts && !CloudAction.STOP.restarts && !CloudAction.RENAME.restarts)
    }

    @Test fun eventStreamAnswerIsTheLastResult() {
        val stream = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\nevent: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"ok\":true}}\n\n"
        assertEquals(true, HermesCloudClient.answer(stream, eventStream = true)["result"]["ok"].bool)
        assertEquals(1, HermesCloudClient.answer("""{"jsonrpc":"2.0","id":1,"result":{}}""", eventStream = false)["id"].int)
    }

    @Test fun tokenAnswerKeepsTheOldRefreshWhenNoneComes() {
        val first = PortalCredentials.read(json("""{"access_token":"a1","refresh_token":"r1","expires_in":3600}"""), "c", now = 1000.0)!!
        assertEquals(4600.0, first.expiresAt, 0.0); assertEquals("r1", first.refreshToken)
        assertTrue(!first.needsRenewal(4000.0) && first.needsRenewal(4550.0))
        val renewed = PortalCredentials.read(json("""{"access_token":"a2"}"""), "c", previous = first, now = 5000.0)!!
        assertEquals("r1", renewed.refreshToken); assertEquals(0.0, renewed.expiresAt, 0.0); assertFalse(renewed.needsRenewal(1e12))
        assertNull(PortalCredentials.read(json("""{"error":"invalid_grant"}"""), "c"))
        // Printed (a crash report, a log line), a login shows no token.
        assertFalse(first.toString().contains("a1") || first.toString().contains("r1"))
    }

    @Test fun authorizeURLCarriesPKCEScopeAndResource() {
        val url = PortalAuth().authorizeUrl("mcp:abc", "http://127.0.0.1:5000/callback", "ch", "st").toHttpUrl()
        assertEquals("portal.nousresearch.com", url.host); assertEquals("/oauth/authorize", url.encodedPath)
        assertEquals("mcp:abc", url.queryParameter("client_id"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals("mcp:manage_agents", url.queryParameter("scope"))
        assertEquals("https://portal.nousresearch.com/mcp", url.queryParameter("resource"))
        assertEquals("http://127.0.0.1:5000/callback", url.queryParameter("redirect_uri"))
        assertEquals("st", url.queryParameter("state")); assertEquals("ch", url.queryParameter("code_challenge"))
        assertEquals("code", url.queryParameter("response_type"))
    }

    @Test fun onlyAJsonPortalRefusalSignsOut() {
        assertTrue(PortalAuth.isPortalRefusal(json("""{"error":"invalid_grant"}""")))
        assertTrue(PortalAuth.isPortalRefusal(json("""{"detail":"Refresh token revoked"}""")))
        assertFalse(PortalAuth.isPortalRefusal(json("""{"error":"x","cloudflare_error":true}""")))
        assertFalse(PortalAuth.isPortalRefusal(null))
        assertTrue(HermesCloudClient.isProxyWall("<!DOCTYPE html><html>Just a moment…"))
        assertFalse(HermesCloudClient.isProxyWall("""{"error":"unauthorized"}"""))
    }

    // ---- The phone's Portal login --------------------------------------------------------------------------------

    @Test fun portalLoginIsKeptEncrypted() {
        PortalVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        try {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val vault = PortalVault(context)
            assertTrue(vault.save(PortalCredentials("mcp:c", "access-example-1", "refresh-example-1", 0.0, 0.0)))
            val raw = String(java.io.File(context.noBackupFilesDir, "portal.bin").readBytes(), Charsets.ISO_8859_1)
            assertFalse(raw.contains("access-example-1") || raw.contains("refresh-example-1"))
            assertEquals("refresh-example-1", vault.read()?.refreshToken)
            vault.clear()
            assertNull(vault.read())
        } finally { PortalVault.keyForTests = null }
    }

    private class MemoryStore(var held: PortalCredentials?) : PortalStore {
        override fun read() = held
        override fun save(credentials: PortalCredentials): Boolean { held = credentials; return true }
        override fun clear() { held = null }
    }

    // ---- Runs against a stub Portal ------------------------------------------------------------------------------

    private val server = MockWebServer()
    private val methods = Collections.synchronizedList(ArrayList<String>())
    private val authorizations = Collections.synchronizedList(ArrayList<String>())
    private val calls = Collections.synchronizedList(ArrayList<JsonObject>())

    @Before fun start() { server.start() }
    @After fun stop() { server.shutdown() }

    private fun mcp(id: JsonElement?, result: JsonElement) = buildJsonObject { put("jsonrpc", "2.0"); put("id", id ?: kotlinx.serialization.json.JsonNull); put("result", result) }.toString()
    private fun toolText(value: JsonElement) = buildJsonObject {
        put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", value.toString()) }) })
    }
    private fun jsonAnswer(body: String, vararg headers: Pair<String, String>) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body).apply { headers.forEach { (k, v) -> setHeader(k, v) } }

    /** Plays Portal: [answer] gets each request's path and JSON body; every JSON-RPC method and Authorization is noted. */
    private fun portal(answer: (String, JsonObject) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val text = request.body.readUtf8()
                val body = (runCatching { HermesJson.parseToJsonElement(text) }.getOrNull() as? JsonObject) ?: JsonObject(emptyMap())
                body["method"].string?.let { methods += it }
                if (body["method"].string == "tools/call") (body["params"] as? JsonObject)?.let { calls += it }
                authorizations += request.getHeader("Authorization").orEmpty()
                return answer(request.path.orEmpty(), body)
            }
        }
    }

    private fun handshake(body: JsonObject, tools: List<Pair<String, JsonElement>>): MockResponse? = when (body["method"].string) {
        "initialize" -> jsonAnswer(mcp(body["id"], buildJsonObject { put("protocolVersion", "2025-06-18") }), "Mcp-Session-Id" to "s1")
        "notifications/initialized" -> MockResponse().setResponseCode(202)
        "tools/list" -> jsonAnswer(mcp(body["id"], buildJsonObject {
            put("tools", buildJsonArray { tools.forEach { (n, s) -> add(buildJsonObject { put("name", n); put("inputSchema", s) }) } })
        }))
        else -> null
    }

    private fun client(store: PortalStore): Pair<HermesCloudClient, PortalLogin> {
        val login = PortalLogin(store, PortalAuth(base = server.url("/").toString().trimEnd('/')))
        return HermesCloudClient(login, endpoint = server.url("/mcp").toString()) to login
    }

    @Test fun listCreateAndPollRunAsThePortalLogin() = runBlocking {
        var polls = 0
        portal { _, body ->
            handshake(body, listOf("agents" to realAgentsSchema, "agent" to realAgentSchema))?.let { return@portal it }
            val params = body["params"] as JsonObject
            val args = params["arguments"]
            when (params["name"].string to args["action"].string) {
                "agents" to "list" -> jsonAnswer(mcp(body["id"], toolText(json("""{"agents":[]}"""))))
                "agent" to "create" -> jsonAnswer(mcp(body["id"], toolText(buildJsonObject {
                    put("agent", buildJsonObject { put("id", "ag_1"); put("name", args["name"].string); put("status", "provisioning") })
                })))
                "agents" to "get" -> {
                    polls += 1
                    val row = if (polls < 2) json("""{"id":"ag_1","name":"scratch","status":"provisioning"}""")
                    else json("""{"id":"ag_1","name":"scratch","status":"running","dashboardUrl":"https://scratch.agents.nousresearch.com","dashboardGatewayState":"active"}""")
                    // An event-stream answer, as Portal may send.
                    MockResponse().setHeader("Content-Type", "text/event-stream")
                        .setBody("data: " + mcp(body["id"], buildJsonObject { put("structuredContent", row); put("content", buildJsonArray {}) }) + "\n\n")
                }
                else -> jsonAnswer(mcp(body["id"], json("""{"isError":true,"content":[{"type":"text","text":"nope"}]}""")))
            }
        }
        val (client, _) = client(MemoryStore(PortalCredentials("mcp:c", "tok-1", "ref-1", 0.0, 0.0)))
        assertTrue(client.listAgents().isEmpty())
        assertEquals(listOf("size", "region"), client.createFields().map { it.name })
        assertEquals(64, client.nameLimit())
        val made = client.create("scratch", mapOf("size" to JsonPrimitive("pro")))!!
        assertEquals("ag_1", made.id); assertFalse(made.isReady)
        assertEquals(false, client.agent("ag_1")?.isReady)
        val ready = client.agent("ag_1")!!
        assertTrue(ready.isReady); assertEquals("scratch.agents.nousresearch.com", ready.host)
        val create = calls.first { it["name"].string == "agent" }
        assertEquals("scratch", create["arguments"]["name"].string); assertEquals("pro", create["arguments"]["size"].string)
        assertEquals("ag_1", calls.first { it["arguments"]["action"].string == "get" }["arguments"]["agent_id"].string)
        assertEquals(1, methods.count { it == "initialize" })
        assertTrue(authorizations.all { it == "Bearer tok-1" })
    }

    @Test fun aCreateWithNoAnswerIsNeverSentTwice() = runBlocking {
        portal { _, body ->
            handshake(body, listOf("agent" to realAgentSchema))
                ?: MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)   // the create's answer never comes
        }
        val (client, _) = client(MemoryStore(PortalCredentials("mcp:c", "tok", "ref", 0.0, 0.0)))
        try {
            client.create("scratch", emptyMap())
            fail("create should have failed")
        } catch (e: PortalError) {
            assertEquals(PortalError.Kind.NETWORK, e.kind); assertTrue(e.mayHaveRun)
        }
        assertEquals(1, calls.size)   // one create went out; the failure wasn't retried to read it
    }

    @Test fun a401RenewsOnceThenSignsOut() = runBlocking {
        portal { path, _ ->
            if (path == "/api/oauth/token") jsonAnswer("""{"access_token":"new","refresh_token":"ref-2","expires_in":3600}""")
            else MockResponse().setResponseCode(401)
        }
        val store = MemoryStore(PortalCredentials("mcp:c", "old", "ref-1", 0.0, 0.0))
        val (client, login) = client(store)
        val error = runCatching { client.listAgents() }.exceptionOrNull() as PortalError
        assertEquals(PortalError.Kind.SIGNED_OUT, error.kind)
        // Renewed once (old → new), then the second 401 signed the phone out of Portal.
        assertTrue(authorizations.contains("Bearer old") && authorizations.contains("Bearer new"))
        assertFalse(login.isSignedIn)
        assertNull(store.held)
    }

    @Test fun aProxyWallKeepsTheLogin() = runBlocking {
        portal { _, _ -> MockResponse().setResponseCode(401).setHeader("Content-Type", "text/html").setBody("<!DOCTYPE html><html><title>Just a moment</title></html>") }
        val (client, login) = client(MemoryStore(PortalCredentials("mcp:c", "tok", "ref", 0.0, 0.0)))
        val error = runCatching { client.listAgents() }.exceptionOrNull() as PortalError
        assertEquals(PortalError.Kind.SERVER, error.kind)
        assertTrue(login.isSignedIn)
    }

    @Test fun callsMadeAtOnceShareOnePortalSession() = runBlocking {
        portal { _, body ->
            handshake(body, listOf("agents" to realAgentsSchema, "agent" to realAgentSchema))
                ?: jsonAnswer(mcp(body["id"], toolText(json("""{"agents":[{"id":"a1","name":"Example","status":"running"}]}"""))))
        }
        val (client, _) = client(MemoryStore(PortalCredentials("mcp:c", "tok", "ref", 0.0, 0.0)))
        val lists = (1..4).map { async(Dispatchers.IO) { client.listAgents() } }.awaitAll()
        assertTrue(lists.all { it.single().name == "Example" })
        assertEquals(1, methods.count { it == "initialize" })
    }

    // ---- Prices, regions, spend, pending, words ------------------------------------------------------------------

    @Test fun pricesReadAsDollars() {
        assertEquals("$0.56", CloudPrices.dollars(0.56))
        assertEquals("$2", CloudPrices.dollars(2.0))
        assertEquals("$33", CloudPrices.dollars(32.7))
        assertEquals("$0.50", CloudPrices.dollars(0.5))
        assertEquals(1.08, CloudPrices.size("Pro")!!.perDay, 0.0)
        assertEquals(0.50, CloudPrices.size("max")!!.stoppedPerDay, 0.0)
        assertNull(CloudPrices.size("ultra"))
        assertEquals(0.60, CloudPrices.lowestPerDay!!, 0.0)
    }

    @Test fun closestRegionFollowsTheTimeZone() {
        val all = listOf("iad", "sjc", "lhr", "nrt", "syd", "gru")
        fun near(id: String) = CloudRegions.closest(all, TimeZone.getTimeZone(id))
        assertEquals("iad", near("America/Chicago"))
        assertEquals("iad", near("America/New_York"))
        assertEquals("sjc", near("America/Los_Angeles"))
        assertEquals("gru", near("America/Sao_Paulo"))
        assertEquals("lhr", near("Europe/Paris"))
        assertEquals("nrt", near("Asia/Tokyo"))
        assertEquals("syd", near("Australia/Sydney"))
        // A region Portal doesn't offer falls through to the next nearest.
        assertEquals("lhr", CloudRegions.closest(listOf("iad", "lhr"), TimeZone.getTimeZone("Asia/Tokyo")))
    }

    @Test fun spendReadsLooseShapes() {
        assertEquals(CloudSpend(3.24, 32.7), CloudSpend.read(json("""{"agent_id":"a1","cost_to_date_usd":3.24,"projected_monthly_usd":32.7,"hourly_rate":0.045}""")))
        assertEquals(CloudSpend(1204.5, 40.0), CloudSpend.read(json("""{"estimate":{"spent":"${'$'}1,204.50","per_month":"${'$'}40.00"}}""")))
        assertEquals(CloudSpend(null, 12.0), CloudSpend.read(json("""{"monthly":12}""")))
        assertNull(CloudSpend.read(json("""{"status":"running","cpus":4}""")))
    }

    @Test fun pendingAgentIsFoundByIdOrByName() {
        val agent = CloudAgent(id = "a9", name = "Hermes Cloud", status = "provisioning", dashboardUrl = null, gatewayState = "unknown")
        assertTrue(CloudPending(null, "hermes cloud", "pro", 0).matches(agent))
        assertTrue(CloudPending("a9", "Other", null, 0).matches(agent))
        assertFalse(CloudPending("a1", "Hermes Cloud", null, 0).matches(agent))
        val prefs = CloudPending.Prefs(ApplicationProvider.getApplicationContext())
        val saved = CloudPending("a9", "Hermes Cloud", "pro", 1_800_000_000_000)
        prefs.save(saved)
        assertEquals(saved, prefs.load())
        prefs.clear()
        assertNull(prefs.load())
    }

    @Test fun portalStatusReadsAsWords() {
        fun words(status: String, url: Boolean = false, gateway: String = "unknown") = CloudCopy.live(
            CloudAgent(id = "a", name = "A", status = status, dashboardUrl = if (url) "https://a.agents.nousresearch.com" else null, gatewayState = gateway),
        )
        assertEquals("Nous is getting a machine ready", words("provisioning"))
        assertEquals("Installing Hermes", words("deploying"))
        assertEquals("Starting Hermes", words("starting"))
        assertEquals("Running. Waiting for its address", words("running"))
        assertEquals("Running. Waiting for it to answer", words("running", url = true, gateway = "down"))
        assertEquals("It’s up. Opening the door…", words("running", url = true, gateway = "active"))
        assertEquals("Nous says: Migrating", words("migrating"))
    }

    @Test fun elapsedCountsHours() {
        assertEquals("0:00", CloudCopy.elapsed(0)); assertEquals("4:05", CloudCopy.elapsed(245))
        assertEquals("59:59", CloudCopy.elapsed(3599)); assertEquals("1:00:00", CloudCopy.elapsed(3600))
        assertEquals("1:15:03", CloudCopy.elapsed(4503)); assertEquals("0:00", CloudCopy.elapsed(-5))
    }

    @Test fun pricesShowWhatStoppingSaves() {
        if (CloudCopy.storeBuild) {
            // The Play build (as the iPhone's App Store build) names no dollar figure anywhere.
            assertFalse(CloudCopy.stopDetail(CloudPrices.size("pro")).contains("$"))
            assertFalse(CloudCopy.spendLine(CloudSpend(3.24, 32.7))?.contains("$") ?: false)
        } else {
            assertEquals("Saves about $0.95 a day. Everything on it is kept.", CloudCopy.stopDetail(CloudPrices.size("pro")))
            assertEquals("$3.24 so far · about $33 a month", CloudCopy.spendLine(CloudSpend(3.24, 32.7)))
        }
        assertTrue(CloudCopy.stopMessage("A", CloudPrices.size("pro"), current = true).contains("HQ is using it now"))
        assertNull(CloudCopy.spendLine(null))
        val stopped = CloudAgent(id = "a", name = "Night Shift", status = "stopped", dashboardUrl = null, gatewayState = "down")
        assertEquals("Start and Connect", CloudCopy.connectTitle(stopped, saved = false))
        assertEquals("Open Night Shift", CloudCopy.connectTitle(stopped, saved = true))
    }

    @Test fun onlyNousAddressesAreCloud() {
        assertTrue(CloudCopy.isCloud("https://atlas-1000.agents.nousresearch.com"))
        assertFalse(CloudCopy.isCloud("https://agents.nousresearch.com.example.com"))
        assertFalse(CloudCopy.isCloud("https://gateway.example.com"))
        assertFalse(CloudCopy.isCloud(null))
    }
}
