package net.sitekings.hermeshq.gateways

import net.sitekings.hermeshq.cloud.CloudAgent
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS MultiGatewayPoolTests (pure policy, CloudSleepTracker) and AllGatewaysFoundationTests (mode, order, labels). */
class GatewayPoolPolicyTest {
    @After fun reset() = CloudSleepTracker.reset()

    @Test fun policyRespectsSessionSleepAndAuthPark() {
        assertTrue(GatewayPoolPolicy.shouldDial(hasSession = true, isSleepingCloud = false, isParkedAuth = false))
        assertFalse(GatewayPoolPolicy.shouldDial(hasSession = false, isSleepingCloud = false, isParkedAuth = false))
        assertFalse(GatewayPoolPolicy.shouldDial(hasSession = true, isSleepingCloud = false, isParkedAuth = true))
        assertFalse(GatewayPoolPolicy.shouldDial(hasSession = true, isSleepingCloud = true, isParkedAuth = false))
        assertTrue(GatewayPoolPolicy.shouldDial(hasSession = true, isSleepingCloud = true, isParkedAuth = false, allowWake = true))

        assertEquals(GatewayTone.ONLINE, GatewayPoolPolicy.resolveStatus(true, false, false, GatewayConnection.Link.Ready).tone)
        assertEquals(GatewayTone.PENDING, GatewayPoolPolicy.resolveStatus(true, false, false, GatewayConnection.Link.Connecting).tone)
        assertEquals(SecondaryStatus.SLEEPING, GatewayPoolPolicy.resolveStatus(true, true, false, null))
        assertEquals(SecondaryStatus.SIGNED_OUT, GatewayPoolPolicy.resolveStatus(true, false, true, GatewayConnection.Link.Ready))
        assertEquals(SecondaryStatus.SIGNED_OUT, GatewayPoolPolicy.resolveStatus(true, false, false, GatewayConnection.Link.SignedOut))
        assertEquals(SecondaryStatus.OFFLINE, GatewayPoolPolicy.resolveStatus(true, false, false, GatewayConnection.Link.Paused))
        assertEquals("Signed Out", SecondaryStatus.SIGNED_OUT.shortLabel)
    }

    @Test fun settledBotsCarryForwardCachedRosterWhenLiveIsEmpty() {
        val cached = GatewayNewsTest.bots(GatewayNewsTest.row("default", "a", 1.0))
        val fresh = GatewayNewsTest.bots(GatewayNewsTest.row("otto", "b", 1.0))
        assertEquals(cached, GatewayPoolPolicy.settledBots(emptyList(), cached))
        assertEquals(fresh, GatewayPoolPolicy.settledBots(fresh, cached))
    }

    @Test fun cloudSleepTrackerTracksSleepingAndAwakeHosts() {
        CloudSleepTracker.update(listOf(
            CloudAgent("1", "Sleepy", "running", "https://sleepy.example.com", "active", isSleeping = true),
            CloudAgent("2", "Awake", "running", "https://awake.example.com", "active"),
            CloudAgent("3", "Stopped", "stopped", "https://stopped.example.com/", "down"),
        ))
        assertTrue(CloudSleepTracker.isSleeping("https://SLEEPY.example.com"))
        assertTrue(CloudSleepTracker.isSleeping("https://stopped.example.com"))
        assertFalse(CloudSleepTracker.isSleeping("https://awake.example.com"))
        CloudSleepTracker.markAwake("https://sleepy.example.com")
        assertFalse(CloudSleepTracker.isSleeping("https://sleepy.example.com"))
    }

    @Test fun allGatewaysModeDefaultsOffAndRequiresMultipleGateways() {
        val a = GatewayAccount("https://a.example.com", "qa")
        val b = GatewayAccount("https://b.example.com", "qa")
        assertFalse(AllGatewaysMode.canEnable(listOf(a)))
        assertTrue(AllGatewaysMode.canEnable(listOf(a, b)))
        assertFalse(AllGatewaysMode.effective(false, listOf(a, b), a))
        assertFalse(AllGatewaysMode.effective(true, listOf(a), a))
        assertFalse(AllGatewaysMode.effective(true, listOf(a, b), null))
        assertTrue(AllGatewaysMode.effective(true, listOf(a, b), a))
    }

    @Test fun disambiguationLabelQualifiesOnlyWithMultipleGateways() {
        assertEquals("Atlas", GatewayDisambiguation.label("Atlas", "Studio", false))
        assertEquals("Atlas · Studio", GatewayDisambiguation.label("Atlas", " Studio ", true))
        assertEquals("Atlas", GatewayDisambiguation.label("Atlas", "  ", true))
    }

    @Test fun gatewayOrderPreservesSavedOrderAndHiddenSlots() {
        assertEquals(listOf("b", "a", "c"), GatewayDisambiguation.mergedOrder(listOf("b", "gone", "a"), listOf("a", "b", "c")))
        // "x" isn't shown: it keeps its stored place while "c" moves up past "a".
        assertEquals(listOf("b", "x", "c", "a"), GatewayDisambiguation.reordered(listOf("b", "x", "a", "c"), listOf("a", "b", "c"), "c", -1))
        assertEquals(listOf("a", "b"), GatewayDisambiguation.reordered(listOf("a", "b"), listOf("a", "b"), "a", -1))
    }
}
