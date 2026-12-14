package net.sitekings.hermeshq.cloud

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.ui.GatewaySwitcherMenu
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of Hermes Cloud's pages and the gateway title menu, to compare with iOS. Invented agents and gateways
 * (example.com); nothing is sent. Pictures go to HERMES_SHOTS_DIR (default build/shots/cloud).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class CloudShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/cloud"

    private object Idle : CloudPortal {
        override suspend fun listAgents() = emptyList<CloudAgent>()
        override suspend fun agent(id: String, live: Boolean): CloudAgent? = null
        override suspend fun spend(id: String): CloudSpend? = null
        override suspend fun createFields() = emptyList<CloudField>()
        override suspend fun nameLimit() = 64
        override suspend fun create(name: String, values: Map<String, JsonElement>): CloudAgent? = null
        override suspend fun act(action: CloudAction, id: String, extra: Map<String, JsonElement>): CloudAgent? = null
        override suspend fun offered() = CloudAction.entries.toSet()
    }

    private val atlas = CloudAgent(id = "a1", name = "Atlas", status = "running", dashboardUrl = "https://atlas-example.agents.nousresearch.com",
        gatewayState = "active", size = "pro", region = "lhr", version = "v0.23.1", memoryMb = 4096, diskGb = 25,
        envNames = listOf("OPENAI_API_KEY", "TZ"), relay = false, updateAvailable = true)
    private val agents = listOf(
        atlas,
        CloudAgent(id = "a2", name = "Night Shift", status = "stopped", dashboardUrl = null, gatewayState = "down", size = "standard", region = "iad"),
        CloudAgent(id = "a3", name = "Scratch", status = "provisioning", dashboardUrl = null, gatewayState = "unknown", size = "standard", region = "sjc"),
    )
    private val fields = listOf(
        CloudField("size", "Size", "", listOf("standard", "pro", "max"), defaultValue = "standard", required = false, kind = CloudField.Kind.CHOICE),
        CloudField("region", "Region", "", listOf("iad", "sjc", "lhr", "nrt", "syd", "gru"), choiceTitles = CloudToolSchema.REGION_NAMES,
            defaultValue = "iad", required = false, kind = CloudField.Kind.CHOICE),
    )

    private fun model(): CloudModel {
        val login = object : CloudLogin {
            override val isSignedIn = true
            override suspend fun signIn() = Unit
            override fun signOut() = Unit
        }
        val gateways = object : CloudGateways {
            override val accounts = listOf(GatewayAccount(url = "https://atlas-example.agents.nousresearch.com", username = "nous:user-1", label = "Atlas"))
            override val currentKey: String? = null
            override fun rename(key: String, label: String) = Unit
            override fun remove(key: String) = Unit
        }
        val pending = object : CloudPending.Store {
            override fun load(): CloudPending? = null
            override fun save(pending: CloudPending) = Unit
            override fun clear() = Unit
        }
        return CloudModel(Idle, login, { error("not used") }, gateways, pending, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { 1_800_000_000_000 })
    }

    private var content by mutableStateOf<@Composable () -> Unit>({})

    private fun shot(name: String, demo: Boolean = false, setUp: (CloudModel) -> Unit) {
        val m = model()
        setUp(m)
        content = { CloudPage(m, demo = demo, onClose = {}, openUrl = {}) }
        shoot(name)
    }

    private fun shoot(name: String) {
        // The clock is held (the faces and "so far" clocks never stop): step it until the new page has drawn.
        repeat(3) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.mainClock.advanceTimeBy(400)
        captureScreenRoboImage("$dir/$name.png")
    }

    @Test fun cloudPages() {
        rule.mainClock.autoAdvance = false
        rule.setContent { HermesTheme { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() } } }
        shot("welcome") { it.show(CloudModel.Phase.START) }
        shot("demo", demo = true) { it.show(CloudModel.Phase.START) }
        shot("home") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.spend["a1"] = CloudSpend(3.24, 32.7)
        }
        shot("new-agent") { m ->
            m.show(CloudModel.Phase.HOME, emptyList(), fields)
            m.values["size"] = "pro"; m.values["region"] = "lhr"; m.name = "Example Agent"
        }
        shot("progress") { m ->
            m.showWork(CloudCopy.settingUp("Example Agent"), listOf(
                CloudModel.Step("create", CloudCopy.STEP_CREATE, CloudModel.Step.State.DONE, 1_799_999_990_000, 1_799_999_994_000),
                CloudModel.Step("start", CloudCopy.stepBuild("Example Agent"), CloudModel.Step.State.ACTIVE, detail = "Installing Hermes"),
                CloudModel.Step("signin", CloudCopy.STEP_SIGN_IN),
            ), startedMs = System.currentTimeMillis() - 245_000, building = true, agentName = "Example Agent")
        }
        shot("ready") { it.showSuccess(atlas, "pro") }
        shot("failed") { it.showFailure("Nous Portal is busy. Try again in a minute.") }
        shot("agent") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.spend["a1"] = CloudSpend(3.24, 32.7)
            m.routes += CloudModel.Route.Agent("a1")
        }
        shot("resize") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.routes += CloudModel.Route.Resize("a1")
        }
        shot("variables") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.routes += CloudModel.Route.Variables("a1")
        }
        shot("delete") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.routes += CloudModel.Route.Delete("a2")
        }
    }

    /** The whole agent page at once: Power, Settings (size, disk, variables, Team Gateway) and Details. */
    @Config(qualifiers = "w412dp-h1700dp-xxhdpi")
    @Test fun agentPageWhole() {
        rule.mainClock.autoAdvance = false
        rule.setContent { HermesTheme { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() } } }
        shot("agent-whole") { m ->
            m.show(CloudModel.Phase.HOME, agents, fields)
            m.teamGateways["a1"] = CloudTeamGateway(true, listOf("discord", "telegram"))
            m.routes += CloudModel.Route.Agent("a1")
        }
    }

    @Test fun gatewayTitleMenu() {
        rule.mainClock.autoAdvance = false
        val accounts = listOf(
            GatewayAccount(url = "https://studio.example.com", username = "owner", label = "Mac Studio"),
            GatewayAccount(url = "https://atlas-example.agents.nousresearch.com", username = "nous:user-1", label = "Atlas"),
            GatewayAccount(url = "https://lab.example.com", username = "owner", label = "Lab", rejected = true),
        )
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LargeTitleHeader("Bots", subtitle = {
                        GatewaySwitcherMenu(accounts, accounts[1].key, "Atlas", onSwitch = {}, onAdd = {}, startOpen = true)
                    })
                }
            }
        }
        shoot("title-menu")
    }
}
