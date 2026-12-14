package net.sitekings.hermeshq.more

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.cloud.CloudUpdateSignal
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.more.HermesUpdateCenter
import net.sitekings.hermeshq.ui.more.HermesUpdateRun
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [update-flow] The Update sheet's other entry points (upstream HermesUpdateCenter): a saved gateway's row, which checks
 * then asks in the sheet, and a Nous agent, which Nous reinstalls. Invented gateways and agents only.
 */
class HermesUpdateEntriesTest {
    private lateinit var server: MockWebServer

    @Before fun start() {
        server = MockWebServer()
        HermesUpdateCenter.reset()
        HermesUpdateCenter.scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        HermesUpdateCenter.cloudReadPauseMs = 1
    }

    @After fun stop() { server.shutdown(); HermesUpdateCenter.reset() }

    private fun json(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun api(check: String): CommandCenterApi {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api/hermes/update/check") -> json(check)
                request.path!!.startsWith("/api/hermes/update/active-work") -> json("""{"active_work":[{"label":"Finance: a reply"}],"count":1}""")
                request.path!!.startsWith("/api/status") -> json("""{"version":"0.22.5"}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val account = GatewayAccount(url = server.url("/").toString().trimEnd('/'), username = "sam")
        return CommandCenterApi(GatewayHttp(account, onAccountChanged = {}, onRejected = {}))
    }

    @Test fun aSavedGatewayChecksThenAsks() = runBlocking {
        val api = api("""{"behind":3,"update_available":true,"can_apply":true,"current_version":"0.22.5","source_version":"0.23.0"}""")
        val run = HermesUpdateRun("Studio", null, null, place = "Saved gateway, not in use · studio.example.com", phase = HermesUpdateRun.Phase.CHECKING)
        assertEquals("Checking Studio…", run.headline)
        assertNull(run.line)
        assertFalse(run.showsSteps)
        HermesUpdateRun.check(run, api)
        assertEquals(HermesUpdateRun.Phase.ASKING, run.phase)
        assertEquals("Update Hermes on Studio", run.headline)
        assertEquals("0.22.5 → 0.23.0", run.versions)
        assertTrue(run.activeWork.isBusy)
        assertEquals("1 active task is running — Hermes will wait for them unless forced.", run.note)
        assertEquals(HermesUpdateStep.GATEWAY, run.steps.map { it.id })
        assertEquals("Bots finish the replies they’re working on first. This can take a while.", run.steps[1].detail)
        assertTrue(run.showsSteps)
    }

    @Test fun aGatewayThatIsUpToDateSaysSo() = runBlocking {
        val api = api("""{"behind":0,"update_available":false,"can_apply":true,"current_version":"0.23.0"}""")
        val run = HermesUpdateRun("Studio", null, null, phase = HermesUpdateRun.Phase.CHECKING)
        HermesUpdateRun.check(run, api)
        assertEquals("Hermes Is Up to Date", run.headline)
        assertFalse(run.showsSteps)
        assertFalse(run.isRunning)
    }

    @Test fun aFailedCheckIsNotAFailedUpdate() {
        val run = HermesUpdateRun("Studio", null, null, phase = HermesUpdateRun.Phase.CHECKING)
        run.finish(HermesUpdateEnd.Failed(HermesUpdateRun.unreachable("Studio", "The gateway didn’t answer.")))
        assertTrue(run.checkFailed)
        assertEquals("Couldn’t Check for Updates", run.headline)
        assertEquals("Couldn’t check Studio for updates. The gateway didn’t answer.", run.line)
    }

    @Test fun rowsShowTheVersionAndOfferUpdate() {
        assertNull(HermesUpdateCenter.rowUpdate("a", nous = false, signedIn = true))
        HermesUpdateCenter.versions["a"] = "v0.22.5"
        assertEquals("Hermes 0.22.5", HermesUpdateCenter.rowUpdate("a", nous = false, signedIn = true)!!.text)
        HermesUpdateCenter.note(HermesUpdateCheck(2, true, true, null, "0.22.5", "0.23.0", null), "a")
        val row = HermesUpdateCenter.rowUpdate("a", nous = false, signedIn = true)!!
        assertEquals("Hermes 0.22.5 · 0.23.0 available", row.text)
        assertTrue(row.canUpdate)
        // A Nous agent updates through Nous; a signed-out gateway can't be reached.
        assertFalse(HermesUpdateCenter.rowUpdate("a", nous = true, signedIn = true)!!.canUpdate)
        assertFalse(HermesUpdateCenter.rowUpdate("a", nous = false, signedIn = false)!!.canUpdate)
        // Each gateway's own: another key shows nothing of this one's.
        assertNull(HermesUpdateCenter.rowUpdate("b", nous = false, signedIn = true))
    }

    @Test fun aNousAgentUpdatesThroughNous() {
        var send: ((CloudUpdateSignal) -> Unit)? = null
        var version = "0.22.5"
        HermesUpdateCenter.updateCloud("ag-1", "Research Bot", read = { version }, go = { send = it })
        val key = HermesUpdateCenter.cloudKey("ag-1")
        val run = HermesUpdateCenter.run(key)!!
        assertEquals(key, HermesUpdateCenter.shown)
        assertEquals(HermesUpdateRun.Phase.ASKING, run.phase)
        assertEquals("Update Research Bot", run.headline)
        assertEquals("Update Agent", run.title)
        assertEquals(HermesUpdateCenter.CLOUD_PLACE, run.place)
        assertEquals(HermesUpdateStep.CLOUD, run.steps.map { it.id })
        assertEquals("Nous moves Research Bot to its newest Hermes and restarts it.", run.steps[1].detail)
        // A second tap brings the same run back.
        HermesUpdateCenter.updateCloud("ag-1", "Research Bot", read = { version }, go = { })
        assertTrue(HermesUpdateCenter.run(key) === run)

        HermesUpdateCenter.confirm(key, force = false)
        assertEquals(HermesUpdateStepState.ACTIVE, run.steps[0].state)
        send!!(CloudUpdateSignal.Asked)
        assertEquals(HermesUpdateStepState.ACTIVE, run.steps[1].state)
        send!!(CloudUpdateSignal.Settling("Nous is restarting it…"))
        assertEquals("Nous is restarting it…", run.steps[1].detail)
        assertEquals("Updating Research Bot… Nous Reinstalls: Nous is restarting it…", run.rowLine)
        version = "0.23.0"
        send!!(CloudUpdateSignal.Ready)
        assertEquals(HermesUpdateEnd.Updated("0.23.0"), run.end)
        assertEquals("Updated to 0.23.0", run.headline)
        assertEquals("Research Bot answers on its new Hermes.", run.line)
        assertEquals(HermesUpdateStepState.DONE, run.steps[2].state)
        // Seen and closed: the row goes back to the agent's own state.
        HermesUpdateCenter.close(key)
        assertNull(HermesUpdateCenter.run(key))
    }

    @Test fun aNousAgentOnTheSameHermesOrFailing() {
        var send: ((CloudUpdateSignal) -> Unit)? = null
        HermesUpdateCenter.updateCloud("ag-2", "Notes Bot", read = { "0.22.5" }, go = { send = it })
        val key = HermesUpdateCenter.cloudKey("ag-2")
        HermesUpdateCenter.confirm(key, force = false)
        send!!(CloudUpdateSignal.Ready)
        val run = HermesUpdateCenter.run(key)!!
        assertEquals("Still on 0.22.5", run.headline)
        assertEquals("Nous restarted Notes Bot on 0.22.5. Nous hasn’t released a newer Hermes yet.", run.line)

        HermesUpdateCenter.updateCloud("ag-3", "Mail Bot", read = { null }, go = { send = it })
        val other = HermesUpdateCenter.cloudKey("ag-3")
        HermesUpdateCenter.confirm(other, force = false)
        send!!(CloudUpdateSignal.Failed("Nous Portal refused that."))
        assertEquals("The Update Didn’t Finish", HermesUpdateCenter.run(other)!!.headline)
        assertTrue(HermesUpdateCenter.canTryAgain(other))
        // Not Now while it asks starts nothing.
        HermesUpdateCenter.updateCloud("ag-4", "Gym Bot", read = { null }, go = { error("must not run") })
        HermesUpdateCenter.close(HermesUpdateCenter.cloudKey("ag-4"))
        assertNull(HermesUpdateCenter.run(HermesUpdateCenter.cloudKey("ag-4")))
    }

    @Test fun cloudEnds() {
        assertEquals(HermesUpdateEnd.Unconfirmed, HermesUpdateEnd.cloud("0.22.5", null))
        assertEquals(HermesUpdateEnd.Unconfirmed, HermesUpdateEnd.cloud(null, "0.23.0"))
        assertEquals(HermesUpdateEnd.Unchanged("v0.22.5"), HermesUpdateEnd.cloud("0.22.5", "v0.22.5"))
        assertEquals(HermesUpdateEnd.Updated("0.23.0"), HermesUpdateEnd.cloud("0.22.5", "0.23.0"))
    }
}
