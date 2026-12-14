package net.sitekings.hermeshq.gateways

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.cloud.CloudAgent
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.SavedCookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS MultiGatewayPoolTests: off = no sockets, sleeping Cloud, auth park without redial, wake, background, isolation. */
class MultiGatewayPoolTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun tearDown() { scope.cancel(); CloudSleepTracker.reset() }

    private fun account(host: String, label: String, signedIn: Boolean = true) = GatewayAccount(
        "https://$host", "qa", label = label,
        cookies = if (signedIn) listOf(SavedCookie("session", "v-$host", host, "/")) else emptyList(), rejected = !signedIn,
    )

    private class FakeLink(val account: GatewayAccount, val profiles: JsonElement) : SecondaryLink {
        override val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Connecting)
        override val readyCount = MutableStateFlow(0)
        var started = 0; var paused = 0; var resumed = 0; var stopped = 0
        override fun start() { started++; link.value = GatewayConnection.Link.Ready; readyCount.value++ }
        override fun pause() { paused++; link.value = GatewayConnection.Link.Paused }
        override fun resume() { resumed++; link.value = GatewayConnection.Link.Ready }
        override fun stop() { stopped++ }
        override suspend fun profiles() = profiles
    }

    private fun roster(vararg rows: JsonObject) = buildJsonObject { put("profiles", JsonArray(rows.toList())) }

    private val studio = account("studio.example.com", "Mac Studio")
    private val home = account("home.example.com", "Home Server")
    private val cloud = account("sleepy.agents.nousresearch.com", "Cloud Agent")
    private val lab = account("lab.example.com", "Lab", signedIn = false)

    private class Harness(scope: CoroutineScope, var saved: List<GatewayAccount>, cached: Map<String, List<Bot>>) {
        val links = LinkedHashMap<String, FakeLink>()
        val savedRosters = ArrayList<Pair<String, String>>()
        val unreadAsked = ArrayList<Pair<String, List<String>>>()
        val profilesFor = HashMap<String, JsonElement>()
        val pool = MultiGatewayPool(
            scope, { saved },
            makeLink = { a, _ -> FakeLink(a, profilesFor[a.key] ?: JsonObject(emptyMap())).also { links[a.key] = it } },
            cachedBots = { cached[it.key].orEmpty() },
            saveRoster = { a, json -> savedRosters += a.key to json },
            unreadOf = { a, bots -> unreadAsked += a.key to bots.map { it.profile }; if (a.url.contains("home")) setOf("default") else emptySet() },
        )
    }

    @Test fun poolRespectsOffStateSleepingCloudAuthParkAndWake() = runBlocking {
        CloudSleepTracker.update(listOf(CloudAgent("1", "Cloud", "running", cloud.url, "active", isSleeping = true)))
        val h = Harness(scope, listOf(home, cloud, studio, lab), mapOf(cloud.key to GatewayNewsTest.bots(GatewayNewsTest.row("otto", "o", 1.0))))
        h.profilesFor[home.key] = roster(GatewayNewsTest.row("default", "shared-id", 5.0))

        // 1. Off: no contexts, no sockets.
        h.pool.reconcile(studio.key, enabled = false)
        assertTrue(h.pool.keys.isEmpty())
        assertTrue(h.links.isEmpty())

        // 2. On: the awake gateway dials; the sleeping Cloud agent and the signed-out one stay parked; the one in use isn't pooled.
        h.pool.reconcile(studio.key, enabled = true)
        assertEquals(setOf(home.key, cloud.key, lab.key), h.pool.keys)
        assertEquals(setOf(home.key), h.links.keys)
        assertEquals(SecondaryStatus.ONLINE, h.pool.context(home.key)!!.status)
        assertEquals(SecondaryStatus.SLEEPING, h.pool.context(cloud.key)!!.status)
        assertEquals(listOf("otto"), h.pool.context(cloud.key)!!.bots.map { it.profile })
        assertEquals(SecondaryStatus.SIGNED_OUT, h.pool.context(lab.key)!!.status)
        // Its roster was read over its own link and cached under its own key only.
        assertEquals(listOf(home.key), h.savedRosters.map { it.first })
        assertEquals(1, h.pool.liveUnreadCount(home.key))
        assertNull(h.pool.liveUnreadCount(cloud.key))
        assertEquals(setOf(home.key), h.pool.livePooledKeys)

        // 3. An explicit wake dials the sleeping Cloud agent.
        h.pool.wakeAndConnect(cloud.key)
        assertTrue(cloud.key in h.links)
        assertFalse(CloudSleepTracker.isSleeping(cloud.url))

        // 4. A refused sign-in parks the gateway: its socket stops and reconciling never dials it again.
        val homeLink = h.links.getValue(home.key)
        homeLink.link.value = GatewayConnection.Link.SignedOut
        assertTrue(home.key in h.pool.parkedAuthKeys)
        assertEquals(1, homeLink.stopped)
        assertEquals(SecondaryStatus.SIGNED_OUT, h.pool.context(home.key)!!.status)
        val dials = h.links.size
        repeat(3) { h.pool.reconcile(studio.key, enabled = true) }
        assertFalse(h.pool.context(home.key)!!.hasLiveLink)
        assertEquals(dials, h.links.size)
        // Signing in to it again clears the park.
        h.pool.clearAuthPark(home.key)
        assertTrue(h.pool.context(home.key)!!.hasLiveLink)

        // 5. Off again: every context goes and every socket closes.
        h.pool.reconcile(studio.key, enabled = false)
        assertTrue(h.pool.keys.isEmpty())
        assertTrue(h.links.values.all { it.stopped >= 1 })
    }

    @Test fun socketsCloseOffScreenAndReopenOnScreen() = runBlocking {
        val h = Harness(scope, listOf(studio, home), emptyMap())
        h.pool.reconcile(studio.key, enabled = true)
        val link = h.links.getValue(home.key)
        h.pool.setAppActive(false)
        assertEquals(1, link.paused)
        assertEquals(SecondaryStatus.OFFLINE, h.pool.context(home.key)!!.status)
        h.pool.setAppActive(true)
        assertEquals(1, link.resumed)
        assertEquals(SecondaryStatus.ONLINE, h.pool.context(home.key)!!.status)
        // A gateway dialled while off screen starts paused.
        val h2 = Harness(scope, listOf(studio, home), emptyMap())
        h2.pool.setAppActive(false)
        h2.pool.reconcile(studio.key, enabled = true)
        assertEquals(1, h2.links.getValue(home.key).paused)
    }

    @Test fun switchingFocusReleasesTheTargetAndPoolsTheOldGateway() = runBlocking {
        val h = Harness(scope, listOf(studio, home), emptyMap())
        h.pool.reconcile(studio.key, enabled = true)
        val homeLink = h.links.getValue(home.key)
        h.pool.release(home.key)
        assertNull(h.pool.context(home.key))
        assertEquals(1, homeLink.stopped)
        h.pool.reconcile(home.key, enabled = true)
        assertEquals(setOf(studio.key), h.pool.keys)
        assertTrue(h.pool.context(studio.key)!!.hasLiveLink)
    }

    @Test fun oneGatewayOrNoneInUseMeansNoPool() = runBlocking {
        val h = Harness(scope, listOf(studio), emptyMap())
        h.pool.reconcile(studio.key, enabled = true)
        assertTrue(h.pool.keys.isEmpty())
        h.saved = listOf(studio, home)
        h.pool.reconcile(null, enabled = true)
        assertTrue(h.pool.keys.isEmpty() && h.links.isEmpty())
    }
}
