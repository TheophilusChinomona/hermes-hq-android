package net.sitekings.hermeshq.cloud

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.GatewayAccount
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Hermes Cloud's flow (iOS CloudGatewayModel) against a scripted Portal: nothing is sent anywhere. Invented data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudModelTest {
    private val sizeField = CloudField("size", "Size", "", listOf("standard", "pro", "max"), defaultValue = "standard", required = false, kind = CloudField.Kind.CHOICE)
    private val regionField = CloudField("region", "Region", "", listOf("iad", "lhr"), defaultValue = "iad", required = false, kind = CloudField.Kind.CHOICE)

    private class FakePortal : CloudPortal {
        var rows = mutableListOf<CloudAgent>()
        var creates = 0
        var createError: Throwable? = null
        var polls = 0
        val actions = mutableListOf<CloudAction>()
        var fields: List<CloudField> = emptyList()
        override suspend fun listAgents() = rows.toList()
        override suspend fun agent(id: String, live: Boolean): CloudAgent? {
            polls++
            val row = rows.firstOrNull { it.id == id } ?: return null
            // Up on the second look.
            if (polls >= 2 && row.isChanging) rows[rows.indexOf(row)] = row.copy(status = "running", dashboardUrl = "https://example-1.agents.nousresearch.com", gatewayState = "active")
            return rows.firstOrNull { it.id == id }
        }
        override suspend fun spend(id: String): CloudSpend? = null
        override suspend fun createFields() = fields
        override suspend fun nameLimit() = 64
        override suspend fun create(name: String, values: Map<String, JsonElement>): CloudAgent? {
            creates++
            val made = CloudAgent(id = "ag_1", name = name, status = "provisioning", dashboardUrl = null, gatewayState = "unknown", size = "pro")
            rows += made
            createError?.let { throw it }
            return made
        }
        override suspend fun act(action: CloudAction, id: String, extra: Map<String, JsonElement>): CloudAgent? {
            actions += action
            val i = rows.indexOfFirst { it.id == id }
            if (action == CloudAction.STOP) rows[i] = rows[i].copy(status = "stopped", gatewayState = "down")
            return null
        }
        override suspend fun offered() = CloudAction.entries.toSet()
    }

    private class MemoryPending : CloudPending.Store {
        var held: CloudPending? = null
        override fun load() = held
        override fun save(pending: CloudPending) { held = pending }
        override fun clear() { held = null }
    }

    private class Gateways : CloudGateways {
        override val accounts = mutableListOf<GatewayAccount>()
        override val currentKey: String? = null
        override fun rename(key: String, label: String) = Unit
        override fun remove(key: String) { accounts.removeAll { it.key == key } }
    }

    /**
     * The flow's own scope on the test's clock. Not [TestScope.backgroundScope]: `advanceUntilIdle` leaves background
     * work waiting. Cancelled by [done] at the end of each test.
     */
    private val scopes = mutableListOf<CoroutineScope>()
    private fun TestScope.flowScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
    @After fun done() {
        scopes.forEach { it.cancel() }
        // CloudModel writes Compose state; deliver its queued snapshot notifications before Robolectric resets the looper.
        ShadowLooper.idleMainLooper()
    }

    private fun TestScope.model(portal: FakePortal, pending: MemoryPending = MemoryPending(), signedIn: Boolean = true): CloudModel {
        portal.fields = listOf(sizeField, regionField)
        val login = object : CloudLogin {
            override var isSignedIn = signedIn
            override suspend fun signIn() { isSignedIn = true }
            override fun signOut() { isSignedIn = false }
        }
        val connector = CloudConnector { agent -> GatewayAccount(url = agent.dashboardUrl!!, username = "nous:user-1") }
        return CloudModel(portal, login, connector, Gateways(), pending, flowScope(), clock = { testScheduler.currentTime })
    }

    @Test fun firstAgentIsMadeWatchedAndSignedIn() = runTest(StandardTestDispatcher()) {
        val portal = FakePortal()
        val pending = MemoryPending()
        val m = model(portal, pending)
        m.appear()
        advanceUntilIdle()
        assertEquals(CloudModel.Phase.HOME, m.phase)
        assertEquals("standard", m.values["size"])
        m.name = "Example Agent"
        m.values["size"] = "pro"
        m.create()
        advanceUntilIdle()
        assertEquals(CloudModel.Phase.SUCCESS, m.phase)
        assertEquals(1, portal.creates)
        assertEquals("example-1.agents.nousresearch.com", m.connectedAgent?.host)
        assertTrue(m.steps.all { it.state == CloudModel.Step.State.DONE })
        assertNull(pending.held)   // done: nothing left to pick up
    }

    @Test fun aCreateWhoseAnswerNeverCameIsFoundByName() = runTest(StandardTestDispatcher()) {
        val portal = FakePortal().apply { createError = PortalError(PortalError.Kind.NETWORK, "Nous Portal took too long to answer.", mayHaveRun = true) }
        val m = model(portal)
        m.appear(); advanceUntilIdle()
        m.name = "Example Agent"
        m.create(); advanceUntilIdle()
        assertEquals(CloudModel.Phase.SUCCESS, m.phase)
        assertEquals(1, portal.creates)   // never sent again
    }

    @Test fun takenNamesCantBeMade() = runTest(StandardTestDispatcher()) {
        val portal = FakePortal().apply { rows += CloudAgent(id = "a", name = "Night Shift", status = "running", dashboardUrl = null, gatewayState = "down") }
        val m = model(portal)
        m.appear(); advanceUntilIdle()
        m.name = " night shift "
        assertTrue(m.nameTaken && !m.canCreate)
    }

    @Test fun stopWaitsUntilItIsStopped() = runTest(StandardTestDispatcher()) {
        val portal = FakePortal().apply { rows += CloudAgent(id = "a", name = "Night Shift", status = "running", dashboardUrl = "https://night.agents.nousresearch.com", gatewayState = "active", size = "pro") }
        val m = model(portal)
        m.appear(); advanceUntilIdle()
        m.stop(m.agents.single())
        assertTrue(m.busy["a"] != null)
        advanceUntilIdle()
        assertNull(m.busy["a"])
        assertTrue(m.agents.single().isStopped)
        assertEquals(listOf(CloudAction.STOP), portal.actions)
    }

    @Test fun aSignedOutPortalGoesBackToTheStart() = runTest(StandardTestDispatcher()) {
        val portal = object : CloudPortal by FakePortal() {
            override suspend fun listAgents(): List<CloudAgent> = throw PortalError.signedOut()
            override suspend fun createFields(): List<CloudField> = emptyList()
        }
        val login = object : CloudLogin {
            override val isSignedIn = true
            override suspend fun signIn() = Unit
            override fun signOut() = Unit
        }
        val m = CloudModel(portal, login, { error("not used") }, Gateways(), MemoryPending(), flowScope(), clock = { testScheduler.currentTime })
        m.appear(); advanceUntilIdle()
        assertEquals(CloudModel.Phase.START, m.phase)
        assertEquals("Sign in to Nous Portal again.", m.failure)
    }
}
