package net.sitekings.hermeshq.gateways

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.NousTokens
import net.sitekings.hermeshq.net.SavedCookie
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import javax.crypto.KeyGenerator

/**
 * Tenant isolation across saved gateways: two stub gateways whose chats and bots share ids are each read only with
 * their own sign-in, a refusal ends only that gateway's session, a renewal is saved only to its own account (and never
 * over a newer sign-in), and two clients for one Nous account never spend one refresh token twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GatewayIsolationTest {
    private val servers = ArrayList<MockWebServer>()
    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    /** A stub gateway: answers by path, records every request. */
    private class Stub(val answer: (RecordedRequest) -> MockResponse) {
        val seen: MutableList<RecordedRequest> = Collections.synchronizedList(ArrayList())
    }

    private fun serve(stub: Stub): MockWebServer = MockWebServer().also { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { stub.seen += request; return stub.answer(request) }
        }
        s.start(); servers += s
    }

    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun passwordAccount(s: MockWebServer, cookie: String) =
        GatewayAccount(s.url("/").toString().trimEnd('/'), "owner", cookies = listOf(SavedCookie("hermes_session", cookie, s.hostName, "/")))

    private fun chats(account: GatewayAccount): List<ParkedChat> =
        // Both gateways keep a "default" bot whose Bot Chat has the same id: the collision the keys must survive.
        listOf(ParkedChat("default", "chat-1", null, 10_000L, false), ParkedChat("scout", "chat-2", "scout", 10_000L, false))

    @Test fun twoGatewaysWithCollidingChatIdsAreEachReadWithTheirOwnSignInOnly() = runBlocking {
        val a = Stub { r -> if (r.path!!.startsWith("/api/sessions/")) json(200, """{"last_active": 50, "message_count": 3}""") else json(404, "{}") }
        val b = Stub { r -> if (r.path!!.startsWith("/api/sessions/")) json(200, """{"last_active": 5, "message_count": 3}""") else json(404, "{}") }
        val inUse = Stub { json(500, "{}") }
        val sa = serve(a); val sb = serve(b); val sc = serve(inUse)
        val accA = passwordAccount(sa, "cookie-A"); val accB = passwordAccount(sb, "cookie-B"); val accC = passwordAccount(sc, "cookie-C")

        val m = GatewaySwitcherModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf(accC, accA, accB) }, ::chats) {
            HttpParkedReader(GatewayHttp(it, onAccountChanged = {}, onRejected = {}))
        }
        m.currentKey = { accC.key }
        m.check()

        assertEquals(mapOf(accA.key to 2, accB.key to 0), m.state.value.counts)
        assertTrue("the gateway in use is never read by the news check", inUse.seen.isEmpty())
        for ((stub, cookie, other) in listOf(Triple(a, "cookie-A", "cookie-B"), Triple(b, "cookie-B", "cookie-A"))) {
            assertEquals(listOf("/api/sessions/chat-1", "/api/sessions/chat-2?profile=scout"), stub.seen.map { it.path })
            stub.seen.forEach { r ->
                val sent = r.getHeader("Cookie").orEmpty()
                assertTrue(sent, sent.contains(cookie))
                assertFalse(sent, sent.contains(other) || sent.contains("cookie-C"))
                assertNull(r.getHeader("Authorization"))
            }
        }
    }

    @Test fun nousGatewaysSendOnlyTheirOwnBearer() = runBlocking {
        val a = Stub { json(200, """{"last_active": 1}""") }
        val b = Stub { json(200, """{"last_active": 1}""") }
        val sa = serve(a); val sb = serve(b)
        fun nous(s: MockWebServer, token: String) = GatewayAccount(s.url("/").toString().trimEnd('/'), "nous:u-$token", nous = NousTokens("access-$token", "refresh-$token", 0, "u-$token"))
        val accA = nous(sa, "A"); val accB = nous(sb, "B")
        listOf(accA, accB).forEach { acc -> HttpParkedReader(GatewayHttp(acc, {}, {})).read("chat-1", null) }
        assertEquals("Bearer access-A", a.seen.single().getHeader("Authorization"))
        assertEquals("Bearer access-B", b.seen.single().getHeader("Authorization"))
        assertNull(a.seen.single().getHeader("Cookie"))
    }

    @Test fun aRefusalEndsOnlyThatGatewaysSessionAndIsNeverRetried() = runBlocking {
        // Hermes refuses the saved session, and the one renewal (`/api/auth/me`) too: that session has ended.
        val refusing = Stub { json(401, """{"detail": "Not authenticated"}""") }
        val fine = Stub { json(200, """{"last_active": 50, "message_count": 3}""") }
        val sr = serve(refusing); val sf = serve(fine); val sc = serve(Stub { json(500, "{}") })
        var saved = listOf(passwordAccount(sc, "cookie-C"), passwordAccount(sr, "cookie-R"), passwordAccount(sf, "cookie-F"))
        val m = GatewaySwitcherModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { saved }, ::chats) { acc ->
            HttpParkedReader(GatewayHttp(acc, onAccountChanged = { changed -> saved = saved.map { if (it.key == changed.key) changed else it } }, onRejected = {}))
        }
        m.currentKey = { saved[0].key }
        m.check()
        val r = saved[1]
        assertTrue("its own saved session ended, as for the gateway in use", r.rejected && r.cookies.isEmpty() && !r.signedIn)
        assertTrue(saved[2].signedIn && saved[2].cookies.single().value == "cookie-F")
        assertEquals("Signed Out", m.status(r))
        assertEquals(2, m.state.value.counts[saved[2].key])
        // One read, one renewal, then nothing: later checks never ask that gateway again.
        val asked = refusing.seen.size
        assertEquals(2, asked)
        repeat(3) { m.check() }
        assertEquals(asked, refusing.seen.size)
    }

    @Test fun aProxysRefusalIsCantReachNotSignedOut() = runBlocking {
        val proxy = Stub { MockResponse().setResponseCode(403).setBody("<html>blocked</html>") }
        val sp = serve(proxy); val sc = serve(Stub { json(500, "{}") })
        var saved = listOf(passwordAccount(sc, "c"), passwordAccount(sp, "p"))
        val m = GatewaySwitcherModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { saved }, ::chats) { acc ->
            HttpParkedReader(GatewayHttp(acc, onAccountChanged = { changed -> saved = saved.map { if (it.key == changed.key) changed else it } }, onRejected = {}))
        }
        m.currentKey = { saved[0].key }
        m.check()
        assertTrue(saved[1].signedIn)
        assertEquals("Can’t Reach", m.status(saved[1]))
    }

    @Test fun twoClientsForOneNousAccountNeverSpendOneRefreshTokenTwice() = runBlocking {
        val refreshes = Collections.synchronizedList(ArrayList<String>())
        val gw = Stub { r ->
            if (r.path == "/auth/native/refresh") {
                refreshes += r.body.readUtf8()
                json(200, """{"access_token": "access-2", "refresh_token": "refresh-2", "user_id": "u-1", "expires_at": 0}""")
            } else json(404, "{}")
        }
        val s = serve(gw)
        val acc = GatewayAccount(s.url("/").toString().trimEnd('/'), "nous:u-1", nous = NousTokens("access-1", "refresh-1", 0, "u-1"))
        val saves = ArrayList<GatewayAccount>()
        val inUse = GatewayHttp(acc, { saves += it }, {})
        val parked = GatewayHttp(acc, { saves += it }, {})
        inUse.refresh()
        parked.refresh()
        assertEquals("one rotation on the wire", 1, refreshes.size)
        assertTrue(refreshes.single().contains("refresh-1"))
        assertEquals("refresh-2", parked.account.nous!!.refreshToken)
        assertEquals("access-2", parked.account.nous!!.accessToken)
        assertEquals(listOf("refresh-2", "refresh-2"), saves.map { it.nous!!.refreshToken })
    }

    // ---- AppModel: a parked gateway's renewal is saved to its own account, never over a newer sign-in -------------

    @Before fun key() { AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }

    @Test fun aParkedGatewaysRenewalIsSavedOnlyToItsOwnAccountAndNeverOverANewerSignIn() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val renewing = Stub { r ->
            if (r.path == "/api/auth/me") json(200, """{"user": "owner"}""").addHeader("Set-Cookie", "hermes_session=renewed-B; Path=/") else json(404, "{}")
        }
        val sb = serve(renewing); val sa = serve(Stub { json(500, "{}") })
        val accA = passwordAccount(sa, "cookie-A"); val accB = passwordAccount(sb, "cookie-B")
        val vault = AccountVault(app)
        vault.update { net.sitekings.hermeshq.net.SavedAccounts(accA.key, listOf(accA, accB)) }
        val model = AppModel(app)

        val parked = model.secondaryHttp(accB)
        runBlocking { parked.refresh() }
        waitFor { vault.load().accounts.first { it.key == accB.key }.cookies.any { it.value == "renewed-B" } }
        assertEquals(listOf("cookie-A"), vault.load().accounts.first { it.key == accA.key }.cookies.map { it.value })

        // Someone signs in to B again; a late renewal from the old client must not overwrite it.
        val newer = accB.copy(cookies = listOf(SavedCookie("hermes_session", "fresh-sign-in", sb.hostName, "/")))
        vault.replace(newer)
        val stale = model.secondaryHttp(accB)
        runBlocking { stale.refresh() }
        Thread.sleep(500)
        assertEquals(listOf("fresh-sign-in"), vault.load().accounts.first { it.key == accB.key }.cookies.map { it.value })
        assertEquals(listOf("cookie-A"), vault.load().accounts.first { it.key == accA.key }.cookies.map { it.value })
    }

    private fun waitFor(done: () -> Boolean) {
        repeat(100) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (done()) return
            Thread.sleep(50)
        }
        throw AssertionError("never happened")
    }
}
