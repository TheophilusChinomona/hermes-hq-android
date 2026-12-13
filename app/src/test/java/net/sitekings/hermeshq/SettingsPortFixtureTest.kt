package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.actions.ConnectionTransport
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.bots.BotOps
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi
import net.sitekings.hermeshq.settings.bots.HeadRecord
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Bot Info's wire against upstream's settings fixture (settings-gateway.py --hermes-cookies --own-profile-configs):
 * skills and connectors, a hub install, the head's compare-and-swap and a section move. Skipped unless
 * HERMES_SETTINGS_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class SettingsPortFixtureTest {
    private val credsPath = System.getenv("HERMES_SETTINGS_FIXTURE_CREDENTIALS")

    @Test fun botInfoWire() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun state(): JsonObject = OkHttpClient().newCall(Request.Builder().url("$url/__settings/state").build()).execute().use {
            HermesJson.parseToJsonElement(it.body!!.string()).jsonObject
        }
        OkHttpClient().newCall(Request.Builder().url("$url/__settings/reset").post(ByteArray(0).toRequestBody()).build()).execute().close()
        try {
            val http = GatewayHttp(SignIn.password(url, creds.str("username")!!, creds.str("password")!!), onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))
            val t = ConnectionTransport(conn)

            // Skills: list, switch one off, and the gateway holds it off.
            val caps = CapabilitiesApi(conn, "ivy")
            val skills = caps.skills()
            assertTrue("skills listed", skills.isNotEmpty())
            val first = skills.first { it.enabled }
            caps.toggle(first.name, false)
            assertTrue(caps.skills().first { it.name == first.name }.enabled.not())

            // Hub: an official skill installs through an action and then shows as installed.
            caps.official().firstOrNull { !it.installed }?.let { hub ->
                assertEquals(null, caps.runHub(install = true, id = hub.identifier))
                assertTrue("installed", caps.skills().any { it.name == hub.name })
            }

            // Connectors: list with status, switch one, and Hermes is told to reload.
            val connectors = caps.connectors()
            assertTrue("connectors listed", connectors.isNotEmpty())
            val c = connectors.first { it.plugin == null }
            val reloads = (state()["reloads"] as JsonPrimitive).content.toInt()
            caps.setConnector(c.name, !c.enabled)
            assertEquals(!c.enabled, caps.connectors().first { it.name == c.name }.enabled)
            assertTrue("reload asked", (state()["reloads"] as JsonPrimitive).content.toInt() > reloads)

            // Head: save at the read revision, then a stale save is a conflict that names the new revision.
            val stored = BotOps.readHead(t, "ivy")
            val record = HeadRecord.roll({ 0.42 })
            val saved = BotOps.saveHead(t, "ivy", record, stored.revision)
            assertTrue("saved: $saved", saved is BotOps.HeadOutcome.Saved)
            val next = (saved as BotOps.HeadOutcome.Saved).revision
            assertEquals(next, BotOps.readHead(t, "ivy").revision)
            assertNotNull(BotOps.readHead(t, "ivy").record)
            assertEquals(BotOps.HeadOutcome.Conflict(next), BotOps.saveHead(t, "ivy", null, stored.revision))
            assertEquals(BotOps.HeadOutcome.Saved(next + 1), BotOps.saveHead(t, "ivy", null, next))

            // Section move: the patch merged over the bot's hermes-bots record (a pinned bot only records where it goes home).
            val row = BotOps.listedRow(t, "notes")!!
            val meta = row["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject
            val patch = BotOps.sectionMovePatch(meta, "sec-work", "Work")
            val result = t.call("profiles.configure", kotlinx.serialization.json.buildJsonObject {
                put("name", JsonPrimitive("notes"))
                put("ui_meta", JsonObject(mapOf("hermes-bots" to JsonObject(meta.orEmpty() + patch))))
            }, 30_000)
            assertNotNull(result)
            val inbox = BotOps.listedRow(t, "inbox")!!["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject
            assertEquals(setOf("pinnedFrom"), BotOps.sectionMovePatch(inbox, "sec-work", "Work").keys)
            val after = state()["profiles"]!!.jsonObject["notes"]!!.jsonObject["ui_meta"]!!.jsonObject["hermes-bots"]!!.jsonObject
            assertEquals("sec-work", after.str("sectionId"))
            assertEquals("Work", after.str("sectionName"))

            // Billing is read only and answers.
            assertNotNull(conn.call("billing.state", JsonObject(emptyMap()), 30_000))
            assertTrue(state()["writes"]!!.jsonArray.isNotEmpty())
        } finally {
            scope.cancel()
        }
    }
}
