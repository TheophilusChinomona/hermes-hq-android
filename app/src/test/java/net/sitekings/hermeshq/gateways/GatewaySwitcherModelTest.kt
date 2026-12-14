package net.sitekings.hermeshq.gateways

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.SavedCookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The news check (iOS GatewaySwitcherModel): per-gateway counts, refusals, can't-reach back-off, pooled gateways skipped. */
class GatewaySwitcherModelTest {
    private fun account(host: String, cookie: String) =
        GatewayAccount("https://$host.example.com", "qa", label = host, cookies = listOf(SavedCookie("session", cookie, "$host.example.com", "/")))

    private val current = account("studio", "c")
    private val a = account("home", "a")
    private val b = account("lab", "b")

    /** A gateway's fake reader: what it was asked, and its own answers. */
    private class Fake(val answer: (String) -> ParkedAnswer) : ParkedReader {
        val asked = ArrayList<String>()
        var finished = 0
        override suspend fun read(id: String, profile: String?): ParkedAnswer { asked += id; return answer(id) }
        override fun finish() { finished++ }
    }

    private fun session(last: Double, count: Int = 4) = ParkedAnswer.Session(buildJsonObject { put("last_active", last); put("message_count", count) })

    private fun model(
        accounts: () -> List<GatewayAccount>, readers: Map<String, Fake>,
        chats: (GatewayAccount) -> List<ParkedChat> = { listOf(ParkedChat("default", "chat-1", null, 10_000L, false)) },
    ) = GatewaySwitcherModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), accounts, chats) { readers.getValue(it.key) }
        .also { it.currentKey = { current.key } }

    @Test fun eachGatewayIsReadWithItsOwnClientEvenWithCollidingChatIds() = runBlocking {
        val readers = mapOf(a.key to Fake { session(20.0) }, b.key to Fake { session(5.0) }, current.key to Fake { error("the gateway in use is never read") })
        val m = model({ listOf(current, a, b) }, readers)
        m.check()
        assertEquals(mapOf(a.key to 1, b.key to 0), m.state.value.counts)
        assertEquals(listOf("chat-1"), readers.getValue(a.key).asked)
        assertEquals(listOf("chat-1"), readers.getValue(b.key).asked)
        assertTrue(readers.getValue(current.key).asked.isEmpty())
        assertEquals(1, m.otherNews)
        assertEquals("1 New", m.status(a))
        assertNull(m.status(b))
        assertNull(m.status(current))
        assertEquals(1, readers.getValue(a.key).finished)
    }

    @Test fun aRefusalShowsSignedOutAndAnUnreachableGatewayBacksOff() = runBlocking {
        var clock = 1_000_000L
        val lab = Fake { throw GatewayError("unreachable") }
        val home = Fake { ParkedAnswer.Refused }
        val m = model({ listOf(current, a, b) }, mapOf(a.key to home, b.key to lab))
        m.now = { clock }
        m.check(force = false)
        assertTrue(a.key in m.state.value.expired)
        assertFalse(m.hasUsableSession(a))
        assertEquals("Signed Out", m.status(a))
        assertEquals(0, m.state.value.counts[a.key])
        assertEquals("Can’t Reach", m.status(b))
        assertNull("a gateway that can't be reached keeps its last count", m.state.value.counts[b.key])
        // Not asked again until its back-off (6 min) has passed; the menu opening (force) asks at once.
        clock += 60_000
        m.check(force = false)
        assertEquals(1, lab.asked.size)
        m.check(force = true)
        assertEquals(2, lab.asked.size)
        clock += GatewaySwitcherModel.backoffMs(2) + 1
        m.check(force = false)
        assertEquals(3, lab.asked.size)
        assertEquals(360_000L, GatewaySwitcherModel.backoffMs(1))
        assertEquals(1_800_000L, GatewaySwitcherModel.backoffMs(9))
    }

    @Test fun aSignedOutGatewayIsNeverRead() = runBlocking {
        val gone = a.copy(cookies = emptyList(), rejected = true)
        val reader = Fake { session(99.0) }
        val m = model({ listOf(current, gone) }, mapOf(gone.key to reader))
        repeat(3) { m.check() }
        assertTrue(reader.asked.isEmpty())
        assertEquals("Signed Out", m.status(gone))
    }

    @Test fun switcherSkipsRestProbesForLivePooledGatewaysAndReadsLiveUnread() = runBlocking {
        val reader = Fake { session(99.0) }
        val m = model({ listOf(current, a) }, mapOf(a.key to reader))
        m.skipAccounts = { setOf(a.key) }
        m.liveUnreadCount = { if (it == a.key) 3 else null }
        m.check()
        assertTrue(reader.asked.isEmpty())
        assertEquals(3, m.otherNews)
        assertEquals("3 New", m.status(a))
    }

    @Test fun aSwitchDuringTheReadDropsItsStaleOutcome() = runBlocking {
        lateinit var m: GatewaySwitcherModel
        val reader = Fake { m.switched(a.key); session(99.0) }
        m = model({ listOf(current, a) }, mapOf(a.key to reader))
        m.check()
        assertNull(m.state.value.counts[a.key])
    }

    @Test fun removedGatewaysLoseTheirCounts() = runBlocking {
        var saved = listOf(current, a, b)
        val m = model({ saved }, mapOf(a.key to Fake { session(20.0) }, b.key to Fake { session(20.0) }))
        m.check()
        assertEquals(2, m.otherNews)
        saved = listOf(current, a)
        m.accountsChanged()
        m.stop()
        assertEquals(setOf(a.key), m.state.value.counts.keys)
    }
}
