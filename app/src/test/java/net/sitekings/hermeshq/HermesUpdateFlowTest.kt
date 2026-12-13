package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.more.CommandCenterApi
import net.sitekings.hermeshq.more.HermesActiveWork
import net.sitekings.hermeshq.more.HermesUpdateChannel
import net.sitekings.hermeshq.more.HermesUpdateCheck
import net.sitekings.hermeshq.more.HermesUpdateReceipt
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.ui.more.updateBusyWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Hermes update flow (WP-3): channel, active work, receipt, and the demo gateway's answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HermesUpdateFlowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun parse(t: String) = HermesJson.parseToJsonElement(t)

    @Test fun checkReadsTheNewKeys() {
        val c = HermesUpdateCheck.from(parse("""{"behind":2,"can_apply":true,"channel_selectable":true,"channel":"canary","install_method":"git",
            "update_command":"hermes update","commits":[{"sha":"a1","summary":"Fix a thing"},{"sha":"b2"}]}"""))
        assertTrue(c.channelSelectable); assertEquals(HermesUpdateChannel.CANARY, HermesUpdateChannel.parse(c.channel))
        assertEquals(listOf("Fix a thing"), c.commits); assertEquals("hermes update", c.command)
        assertFalse(HermesUpdateCheck.from(parse("{}")).channelSelectable)
        assertNull(HermesUpdateChannel.parse("nightly"))
    }

    @Test fun activeWorkAndReceiptParse() {
        val w = HermesActiveWork.from(parse("""{"active_work":["plain",{"profile":"nova","kind":"turn"},{"label":"Scout is replying"},{}],"count":5}"""))
        assertEquals(listOf("plain", "nova", "Scout is replying"), w.labels); assertEquals(5, w.count); assertTrue(w.isBusy)
        assertTrue(updateBusyWords(w).startsWith("5 things are still running"))
        assertFalse(HermesActiveWork.EMPTY.isBusy)
        val r = HermesUpdateReceipt.from(parse("""{"outcome":"success","post_update":{"version":"v0.23.0"},"followups":[{"step":"restart","reason":"Restart the desktop app."}]}"""))!!
        assertEquals("Updated to 0.23.0. Still to do: Restart the desktop app.", r.words)
        assertEquals("The update didn’t finish. Run it again.", HermesUpdateReceipt.from(parse("""{"outcome":"failed","user_action":{"reason":"Run it again."}}"""))!!.words)
        assertNull(HermesUpdateReceipt.from(parse("[]")))
    }

    @Test fun demoGatewayAnswersTheUpdateReads() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }
        assertTrue(conn.awaitReady(10_000))
        val api = CommandCenterApi(conn.http)
        assertTrue(api.updateCheck().channelSelectable)
        assertEquals("canary", api.setUpdateChannel(HermesUpdateChannel.CANARY).channel)
        assertEquals("canary", api.updateCheck().channel)
        assertEquals(1, api.updateActiveWork().count)
        assertEquals("Updated to 0.21.5.", api.updateReceipt()?.words)
        conn.stop()
    }
}
