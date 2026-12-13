package net.sitekings.hermeshq.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reconnect notice's machine (upstream ReconnectBanner): the 4 s hold, the named cause, the network, paused. */
class ReconnectBannerTest {
    private class Harness(offline: Boolean = false) {
        val shown = ArrayList<String>()
        var cleared = 0
        val timers = ArrayList<Pair<() -> Unit, BooleanArray>>()
        var offline = offline
        val banner = ReconnectBanner(
            schedule = { _, run -> val cancelled = booleanArrayOf(false); timers += run to cancelled; NoticeTimer { cancelled[0] = true } },
            offline = { this.offline },
            show = { shown += it },
            clearView = { cleared++ },
        )
        fun fire() { val due = timers.toList(); timers.clear(); due.forEach { (run, c) -> if (!c[0]) run() } }
    }

    @Test fun aDropThatComesStraightBackShowsNothing() {
        val h = Harness()
        h.banner.socketError(0)
        assertTrue(h.shown.isEmpty())
        h.banner.open()
        h.fire()
        assertTrue(h.shown.isEmpty())
    }

    @Test fun afterTheHoldItSaysReconnectingThenWhy() {
        val h = Harness()
        h.banner.socketError(0)
        h.fire()
        assertEquals(listOf(ReconnectNotice.RECONNECTING), h.shown)
        h.banner.socketError(1)
        h.banner.failure("tailscale-off")
        assertEquals("Turn on Tailscale to reach the computer running Hermes. Reconnecting…", h.shown.last())
        h.banner.open()
        assertEquals("", h.banner.shown)
        assertEquals(1, h.cleared)
    }

    @Test fun aLostNetworkShowsAtOnceAndItsReturnClears() {
        val h = Harness()
        h.banner.network(reachable = false)
        assertEquals(listOf(ReconnectNotice.NETWORK_DOWN), h.shown)
        assertTrue(ReconnectNotice.networkSymbol(h.shown.last()))
        h.banner.network(reachable = true)
        assertEquals("", h.banner.shown)
    }

    @Test fun pausedSaysNothingAndSignedOutStops() {
        val h = Harness()
        h.banner.failure("paused")
        h.banner.socketError(0)
        h.fire()
        assertTrue(h.shown.isEmpty())
        h.banner.foreground()
        h.banner.socketError(1)
        h.fire()
        assertEquals(1, h.shown.size)
        h.banner.stop()
        assertTrue(h.banner.isStopped)
        h.banner.network(reachable = false)
        assertEquals(1, h.shown.size)
    }

    @Test fun theWordsMatchTheIPhone() {
        assertEquals("Reconnecting to the computer running Hermes…", ReconnectNotice.text(false, failed = false))
        assertEquals("The computer running Hermes is slow to answer — still trying…", ReconnectNotice.text(false, "timeout", true))
        assertEquals("The computer running Hermes is busy — still trying…", ReconnectNotice.text(false, "rate-limited", true))
        assertEquals("Can’t reach the computer running Hermes. Check your network or VPN connection. Reconnecting…", ReconnectNotice.text(false, "unreachable", true))
        assertEquals("Can’t connect to the computer running Hermes right now. Reconnecting…", ReconnectNotice.text(false, "tls", true))
        assertEquals("The computer running Hermes is out of reach. HQ keeps trying.", ReconnectNotice.text(false, failed = false, offline = true))
        assertEquals("Can’t reach the computer running Hermes. Check your network or VPN connection. HQ keeps trying.", ReconnectNotice.text(false, null, true, offline = true))
    }

    @Test fun theHeaderReadsReconnectingThenOffline() {
        val down = GatewayConnection.Link.Down("unreachable", 1_000)
        assertEquals(null, HeaderLink.words(down, 1_000, 2_500))
        assertEquals("Reconnecting…", HeaderLink.words(down, 1_000, 3_000))
        assertEquals("Offline", HeaderLink.words(down, 1_000, 121_000))
        assertEquals(null, HeaderLink.words(GatewayConnection.Link.Ready, null, 121_000))
    }

    @Test fun turningOfflineIsSaidByARefresh() {
        val h = Harness()
        h.banner.socketError(0); h.fire()
        h.offline = true
        h.banner.refresh()
        assertEquals("The computer running Hermes is out of reach. HQ keeps trying.", h.shown.last())
    }
}
