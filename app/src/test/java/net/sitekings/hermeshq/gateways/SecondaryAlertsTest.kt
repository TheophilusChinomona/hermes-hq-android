package net.sitekings.hermeshq.gateways

import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.bots
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.row
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.notify.AlertPrefs
import net.sitekings.hermeshq.notify.ChatTarget
import net.sitekings.hermeshq.notify.ReplyReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Alerts for turns that finish on gateways that aren't in use: each is tagged with its own gateway, two gateways whose
 * bots and chats share ids never share an alert, a tap, a mute or a dedup slot, and the gateway in use never gets one twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecondaryAlertsTest {
    private val studio = "https://studio.example.com\nqa"
    private val home = "https://home.example.com\nqa"

    private fun done(session: String = "rt-1", seq: Long? = 7, payload: JsonObject = buildJsonObject { put("text", "All set."); put("profile", "default") }, type: String = "message.complete") =
        GatewayEvent(type, session, payload, seq)

    @Test fun collidingChatIdsOnTwoGatewaysStayTwoAlerts() {
        // Both gateways have a "default" bot whose Bot Chat is "same-id".
        val bot = bots(row("default", "same-id", 10.0)).single()
        val a = SecondaryAlerts.from(studio, "Mac Studio", done(), "default", bot)!!
        val b = SecondaryAlerts.from(home, "Home Server", done(), "default", bot)!!
        assertEquals("same-id", a.target.storedId)
        assertEquals(a.target.key, b.target.key) // the same chat within its gateway…
        assertEquals(studio, a.target.accountKey)
        assertEquals(home, b.target.accountKey)   // …but never the same alert
        assertNotEquals(a.target, b.target)
        assertNotEquals(a.target.notificationId, b.target.notificationId)
        assertNotEquals(a.dedupKey, b.dedupKey)
        val seen = SeenTurnEnds()
        assertTrue(seen.remember(a.dedupKey))
        assertTrue(seen.remember(b.dedupKey))
        assertFalse(seen.remember(a.dedupKey))
        assertEquals("Mac Studio", a.gatewayTitle)
        assertEquals("All set.", a.text)
    }

    @Test fun picksTheStoredChatThenTheBotChatThenAValidSessionId() {
        val bot = bots(row("ivy", "ivy-chat", 10.0)).single()
        val stored = done(payload = buildJsonObject { put("text", "x"); put("stored_session_id", "stored-9") })
        assertEquals("stored-9", SecondaryAlerts.from(home, "Home", stored, "ivy", bot)!!.target.storedId)
        assertEquals("ivy-chat", SecondaryAlerts.from(home, "Home", done(), "ivy", bot)!!.target.storedId)
        assertEquals("rt-1", SecondaryAlerts.from(home, "Home", done(), "ivy", null)!!.target.storedId)
        assertNull(SecondaryAlerts.from(home, "Home", done(session = "../etc"), "ivy", null))
        assertNull(SecondaryAlerts.from(home, "Home", done().copy(replayed = true), "ivy", bot))
        assertNull(SecondaryAlerts.from(home, "Home", done(type = "message.delta"), "ivy", bot))
        val failed = SecondaryAlerts.from(home, "Home", done(type = "error", payload = buildJsonObject {
            put("error", "boom"); putJsonObject("error_surface") { put("code", "timeout") }
        }), "ivy", bot)!!
        assertTrue(failed.failed)
        assertEquals("turnError", failed.kind)
        assertEquals("the reply timed out", failed.text)
    }

    @Test fun neverForTheGatewayInUseNeverWhenOffMutedOrSeen() {
        val alert = SecondaryAlerts.from(home, "Home", done(), "default", null)!!
        fun decide(on: Boolean = true, current: String? = studio, muted: Boolean = false, fg: Boolean = true, first: Boolean = true) =
            SecondaryAlerts.decide(alert, on, current, muted, fg, first)
        assertEquals(SecondaryAlerts.Decision.PEEK, decide())
        assertEquals(SecondaryAlerts.Decision.POST, decide(fg = false))
        assertEquals(SecondaryAlerts.Decision.SKIP, decide(current = home))      // no duplicate for the gateway in use
        assertEquals(SecondaryAlerts.Decision.SKIP, decide(on = false))
        assertEquals(SecondaryAlerts.Decision.SKIP, decide(muted = true))
        assertEquals(SecondaryAlerts.Decision.SKIP, decide(first = false))
        val untagged = alert.copy(target = alert.target.copy(accountKey = null))
        assertEquals(SecondaryAlerts.Decision.SKIP, SecondaryAlerts.decide(untagged, true, studio, false, true, true))
    }

    @Test fun aTapSwitchesToItsGatewayAndNeverOpensUnderAnother() {
        val saved = setOf(studio, home)
        val t = ChatTarget("same-id", "default", "Hermes", home)
        assertEquals(AlertRoute.Step.Switch(home, t), AlertRoute.route(t, studio, saved))
        assertEquals(AlertRoute.Step.Open(t), AlertRoute.route(t, home, saved))
        assertEquals(AlertRoute.Step.Gone, AlertRoute.route(t, studio, setOf(studio)))
        val untagged = t.copy(accountKey = null)
        assertEquals(AlertRoute.Step.Open(untagged), AlertRoute.route(untagged, studio, saved))
    }

    @Test fun theGatewayRidesInTheAlertsIntents() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val t = ChatTarget("same-id", "default", "Hermes", home)
        assertEquals(t, ChatTarget.from(t.toIntent(app)))
        assertEquals(t, ReplyReceiver.target(ReplyReceiver.intent(app, t)))
        val untagged = t.copy(accountKey = null)
        assertEquals(untagged, ChatTarget.from(untagged.toIntent(app)))
        // A blank or oversized gateway is refused rather than read as the gateway in use.
        assertNull(ChatTarget.from(t.toIntent(app).putExtra("account", "")))
        assertNull(ChatTarget.from(t.toIntent(app).putExtra("account", "x".repeat(4000))))
    }

    @Test fun mutesAreKeptPerGateway() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = AlertPrefs(app)
        prefs.setMuted(studio, "default", AlertPrefs.FOREVER)
        assertTrue(prefs.isMuted(studio, "default"))
        assertFalse(prefs.isMuted(home, "default"))
        assertFalse(prefs.isMuted(null, "default"))
        prefs.setMuted(studio, "default", null)
        assertFalse(prefs.isMuted(studio, "default"))

        // A mute saved before gateways were kept apart stays on every saved gateway once adopted.
        app.getSharedPreferences("alerts", android.content.Context.MODE_PRIVATE).edit().putLong("mute|ivy", AlertPrefs.FOREVER).commit()
        val old = AlertPrefs(app)
        assertTrue(old.isMuted(home, "ivy"))
        old.adoptUnscopedMutes(listOf(studio, home))
        assertTrue(old.isMuted(studio, "ivy") && old.isMuted(home, "ivy"))
        assertFalse(app.getSharedPreferences("alerts", android.content.Context.MODE_PRIVATE).contains("mute|ivy"))
        old.setMuted(home, "ivy", null)
        assertTrue(old.isMuted(studio, "ivy"))
        assertFalse(old.isMuted(home, "ivy"))
    }
}
