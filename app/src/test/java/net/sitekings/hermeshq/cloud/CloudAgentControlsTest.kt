package net.sitekings.hermeshq.cloud

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayAccount
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Managing a Hermes Cloud agent that exists (iOS CloudAgentControls, HermesCloudTests): resize, update Hermes,
 * environment variables, disk and Team Gateway, against a scripted Portal. Invented data; nothing is sent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudAgentControlsTest {
    private class Portal : CloudPortal {
        var row = CloudAgent(id = "ag_1", name = "Hermes", status = "running", dashboardUrl = "https://hermes-example.agents.nousresearch.com",
            gatewayState = "active", size = "pro", diskGb = 25)
        val sent = mutableListOf<Pair<CloudAction, Map<String, JsonElement>>>()
        var polls = 0
        var refusal: String? = null
        var team: CloudTeamGateway? = null
        var updateFields: List<CloudField> = emptyList()
        override suspend fun listAgents() = listOf(row)
        override suspend fun agent(id: String, live: Boolean): CloudAgent {
            polls++
            // Nous takes it down on the first look, and it's back on the next.
            if (polls == 1 && sent.isNotEmpty()) return row.copy(status = "restarting", gatewayState = "down")
            return row
        }
        override suspend fun spend(id: String): CloudSpend? = null
        override suspend fun createFields() = emptyList<CloudField>()
        override suspend fun nameLimit() = 64
        override suspend fun create(name: String, values: Map<String, JsonElement>): CloudAgent? = null
        override suspend fun act(action: CloudAction, id: String, extra: Map<String, JsonElement>): CloudAgent? {
            refusal?.let { throw CloudToolError(it) }
            sent += action to extra
            when (action) {
                CloudAction.RESIZE -> row = row.copy(size = (extra["size"] as JsonPrimitive).content)
                CloudAction.GROW_DISK -> row = row.copy(diskGb = (extra["disk_gb"] as JsonPrimitive).content.toInt())
                CloudAction.SET_FEATURE -> team = CloudTeamGateway((extra["enabled"] as JsonPrimitive).content.toBoolean(), listOf("discord"))
                else -> Unit
            }
            return null
        }
        override suspend fun offered() = CloudAction.entries.toSet()
        override suspend fun teamGateway(id: String) = team
        override suspend fun fields(action: CloudAction) = if (action == CloudAction.UPDATE_IMAGE) updateFields else emptyList()
    }

    private class Gateways : CloudGateways {
        override val accounts = mutableListOf<GatewayAccount>()
        override val currentKey: String? = null
        override fun rename(key: String, label: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class Pending : CloudPending.Store {
        override fun load(): CloudPending? = null
        override fun save(pending: CloudPending) = Unit
        override fun clear() = Unit
    }

    private val scopes = mutableListOf<CoroutineScope>()
    @After fun done() {
        scopes.forEach { it.cancel() }
        // CloudModel writes Compose state; deliver its queued snapshot notifications before Robolectric resets the looper.
        ShadowLooper.idleMainLooper()
    }

    private fun TestScope.model(portal: Portal, env: CloudEnvNames.Store = CloudEnvNames.Memory()): CloudModel {
        val login = object : CloudLogin {
            override val isSignedIn = true
            override suspend fun signIn() = Unit
            override fun signOut() = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        return CloudModel(portal, login, { error("not used") }, Gateways(), Pending(), scope, clock = { testScheduler.currentTime }, envStore = env)
            .also { it.show(CloudModel.Phase.HOME, listOf(portal.row)) }
    }

    @Test fun resizeIsWatchedUntilItIsBackWithTheNewSize() = runTest(StandardTestDispatcher()) {
        val portal = Portal()
        val m = model(portal)
        var feedback: Boolean? = null
        m.onFeedback = { feedback = it }
        m.resize(m.agents.single(), "max")
        assertEquals("Changing size…", m.busy["ag_1"]?.words)
        advanceUntilIdle()
        assertNull(m.busy["ag_1"])
        assertNull(m.actionFailure["ag_1"])
        assertEquals("max", m.agent("ag_1")?.size)
        assertEquals(CloudAction.RESIZE to mapOf<String, JsonElement>("size" to JsonPrimitive("max")), portal.sent.single())
        assertEquals(true, feedback)
        // The size it has is never asked for again.
        m.resize(m.agents.single(), "MAX")
        assertEquals(1, portal.sent.size)
    }

    @Test fun variablesKeepOnlyTheirNamesOnThePhone() = runTest(StandardTestDispatcher()) {
        val portal = Portal()
        val env = CloudEnvNames.Memory()
        val m = model(portal, env)
        m.setVariable(m.agents.single(), "OPENAI_API_KEY", "sk-example-not-real")
        advanceUntilIdle()
        val (action, extra) = portal.sent.single()
        assertEquals(CloudAction.UPDATE_ENV, action)
        assertEquals("sk-example-not-real", ((extra["env"] as JsonObject)["OPENAI_API_KEY"] as JsonPrimitive).content)
        assertEquals(listOf("OPENAI_API_KEY"), m.envNames(m.agents.single()))
        // Only the name is kept.
        assertFalse(env.held.toString().contains("sk-example"))
        m.removeVariable(m.agents.single(), "OPENAI_API_KEY")
        advanceUntilIdle()
        assertEquals(JsonArray(listOf(JsonPrimitive("OPENAI_API_KEY"))), portal.sent.last().second["deleted_keys"])
        assertTrue(m.envNames(m.agents.single()).isEmpty())
        assertTrue(env.held.isEmpty())
    }

    @Test fun teamGatewayTurnsOnAndReadsItsLinks() = runTest(StandardTestDispatcher()) {
        val portal = Portal()
        val m = model(portal)
        m.setTeamGateway(m.agents.single(), true)
        assertEquals("Turning on Team Gateway…", m.busy["ag_1"]?.words)
        advanceUntilIdle()
        assertEquals(CloudTeamGateway(true, listOf("discord")), m.teamGateways["ag_1"])
        val extra = portal.sent.single().second
        assertEquals("relay", (extra["feature_key"] as JsonPrimitive).content)
        assertEquals("Turning off Team Gateway…", CloudCopy.doing(CloudAction.SET_FEATURE, enabling = false))
    }

    @Test fun aRefusedDiskRemembersTheSizesNousNamed() = runTest(StandardTestDispatcher()) {
        val portal = Portal().apply { refusal = "disk_gb must be one of the offered disk sizes: 10, 20, 50 GB" }
        val m = model(portal)
        var feedback: Boolean? = null
        m.onFeedback = { feedback = it }
        m.growDisk(m.agents.single(), 40)
        advanceUntilIdle()
        assertEquals(listOf(10, 20, 50), m.diskChoices)
        assertEquals(listOf(50), m.diskOffers(m.agents.single()))   // only ones larger than the 25 GB it has
        assertEquals(false, feedback)
        assertTrue(m.actionFailure["ag_1"]!!.contains("disk_gb"))
    }

    @Test fun updateHermesAsksForLatestOnlyWhenTheSchemaOffersIt() = runTest(StandardTestDispatcher()) {
        val portal = Portal().apply {
            updateFields = listOf(CloudField("image_version", "Image Version", "", listOf("v0.23.1", "latest"), defaultValue = null, required = false, kind = CloudField.Kind.CHOICE))
        }
        val m = model(portal)
        m.updateHermes(m.agents.single())
        advanceUntilIdle()
        assertEquals(CloudAction.UPDATE_IMAGE to mapOf<String, JsonElement>("image_version" to JsonPrimitive("latest")), portal.sent.single())
        assertTrue(CloudUpdateImage.latest(listOf(CloudField("region", "Region", "", listOf("latest"), defaultValue = null, required = false, kind = CloudField.Kind.CHOICE))).isEmpty())
    }

    @Test fun agentRowExtrasReadLoosely() {
        val camel = CloudAgent.read(buildJsonObject {
            put("id", "a"); put("name", "A"); put("status", "running"); put("diskGb", 10)
            put("diskOptions", buildJsonArray { add(JsonPrimitive(10)); add(JsonPrimitive(20)); add(JsonPrimitive(50)) })
            put("envKeys", buildJsonArray { add(JsonPrimitive("TZ")); add(JsonPrimitive("OPENAI_API_KEY")) })
            put("features", buildJsonArray { add(JsonPrimitive("relay")) })
            put("imageVersion", "v0.22.5"); put("updateAvailable", true)
        })!!
        assertEquals(10, camel.diskGb)
        assertEquals(listOf(10, 20, 50), camel.diskChoices)
        assertEquals(listOf("TZ", "OPENAI_API_KEY"), camel.envNames)
        assertEquals(true, camel.relay)
        assertEquals("v0.22.5", camel.version)
        assertEquals(true, camel.updateAvailable)
        val snake = CloudAgent.read(buildJsonObject {
            put("id", "b"); put("status", "stopped"); put("disk_gb", 20)
            put("env", buildJsonObject { put("B", "x"); put("A", "y") })
            put("features", buildJsonObject { put("relay", false) })
        })!!
        assertEquals(listOf("A", "B"), snake.envNames)
        assertEquals(false, snake.relay)
        assertNull(snake.updateAvailable)
        val bare = CloudAgent.read(buildJsonObject { put("id", "c"); put("status", "restarting") })!!
        assertTrue(bare.envNames.isEmpty() && bare.relay == null && bare.isChanging)
    }

    @Test fun teamGatewayReadsOnOffAndLinks() {
        assertEquals(CloudTeamGateway(true, listOf("discord", "telegram")), CloudTeamGateway.read(buildJsonObject {
            put("enabled", true)
            put("platforms", buildJsonArray { add(JsonPrimitive("Discord")); add(buildJsonObject { put("platform", "telegram") }) })
        }))
        assertEquals(CloudTeamGateway(false), CloudTeamGateway.read(buildJsonObject { put("teamGateway", buildJsonObject { put("relay", false) }) }))
        assertNull(CloudTeamGateway.read(buildJsonObject { put("agent_id", "a") }))
    }

    @Test fun diskSizesReadFromARefusal() {
        assertEquals(listOf(10, 20, 50), CloudModel.diskSizes("disk_gb must be one of the offered disk sizes: 10, 20, 50 GB"))
        assertNull(CloudModel.diskSizes("Nous Portal refused that."))
        assertNull(CloudModel.diskSizes("Disk must be larger than 10 GB"))
    }

    @Test fun variableNamesAreShellNames() {
        assertTrue(CloudEnvNames.isValid("OPENAI_API_KEY") && CloudEnvNames.isValid("_x1"))
        assertFalse(CloudEnvNames.isValid("1ABC") || CloudEnvNames.isValid("A-B") || CloudEnvNames.isValid("") || CloudEnvNames.isValid("ÄB"))
        val store = CloudEnvNames.Memory()
        store.save(listOf("TZ", "A", "TZ"), "ag_1")
        assertEquals(listOf("A", "TZ"), store.load("ag_1"))
        store.save(emptyList(), "ag_1")
        assertTrue(store.held.isEmpty())
    }

    @Test fun resizeWordsNameNoDollarsInThePlayBuild() {
        val message = CloudCopy.resizeMessage("standard", "pro", running = true)
        if (CloudCopy.storeBuild) {
            assertFalse(message.contains("$"))
            assertNull(CloudCopy.priceChange(CloudPrices.size("standard"), CloudPrices.size("pro")))
            assertFalse(CloudCopy.diskMessage.contains("Prices"))
        } else {
            assertEquals("About $0.48 more a day: $1.08 instead of $0.60.", CloudCopy.priceChange(CloudPrices.size("standard"), CloudPrices.size("pro")))
            assertEquals("Saves about $0.48 a day: $0.60 instead of $1.08.", CloudCopy.priceChange(CloudPrices.size("pro"), CloudPrices.size("standard")))
            assertTrue(message.startsWith("About $0.48 more a day"))
        }
        assertNull(CloudCopy.priceChange(null, CloudPrices.size("pro")))
        assertTrue(message.endsWith("It restarts to change, which takes a minute or two. Everything on it is kept."))
        assertEquals("Change Hermes to Max?", CloudCopy.resizeTitle("Hermes", "max"))
    }
}
