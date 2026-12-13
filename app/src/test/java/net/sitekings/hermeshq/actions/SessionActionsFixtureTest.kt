package net.sitekings.hermeshq.actions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The list and chat actions end to end against upstream's sessions fixture (windows/ci/fixtures/sessions-gateway.py,
 * revision fence on). Skipped unless HERMES_SESSIONS_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class SessionActionsFixtureTest {
    private val credsPath = System.getenv("HERMES_SESSIONS_FIXTURE_CREDENTIALS")
    private val client = OkHttpClient()

    private fun hook(url: String, path: String, body: String? = null): JsonObject {
        val req = Request.Builder().url(url + path)
        if (body != null) req.post(body.toRequestBody("application/json".toMediaType()))
        return client.newCall(req.build()).execute().use { HermesJson.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    @Test fun rowAndBotActionsReachTheGateway() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        hook(url, "/__fixture/reset", "{}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val http = GatewayHttp(SignIn.password(url, creds.str("username")!!, creds.str("password")!!), onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))
            val t = ConnectionTransport(conn)
            suspend fun row(id: String, profile: String) = t.rest("GET", SessionWrite.path(id), listOf("profile" to profile), null)

            // Pin, Mark Unread, Rename and Archive: fenced PATCHes the fixture accepts.
            SessionWrite.patch(t, "s-garden", "default", buildJsonObject { put("pinned", true) })
            SessionWrite.patch(t, "s-garden", "default", buildJsonObject { put("unread", true) })
            val renamed = SessionWrite.patch(t, "s-garden", "default", buildJsonObject { put("title", "Spring beds") })
            assertEquals("Spring beds", renamed!!.jsonObject["title"]!!.jsonPrimitive.content)
            val garden = row("s-garden", "default").json()!!.jsonObject
            assertEquals(JsonPrimitive(true), garden["pinned"])
            assertEquals("Spring beds", garden["title"]!!.jsonPrimitive.content)
            SessionWrite.patch(t, "s-trip", "research", buildJsonObject { put("archived", true) })
            assertEquals(JsonPrimitive(true), row("s-trip", "research").json()!!.jsonObject["archived"])

            val writes = hook(url, "/__fixture/state")["rest"]!!.jsonArray.map { it.jsonObject }.filter { it.str("method") == "PATCH" }
            assertEquals(4, writes.size)
            assertTrue("every PATCH carried the fence", writes.all { it["body"]!!.jsonObject["request_id"] != null })

            // A conflict reads the revision again and goes through.
            hook(url, "/__fixture/fail", """{"method":"PATCH","path":"/api/sessions/s-trip","status":409,"detail":"revision_conflict","count":1}""")
            SessionWrite.patch(t, "s-trip", "research", buildJsonObject { put("archived", false) })
            assertEquals(JsonPrimitive(false), row("s-trip", "research").json()!!.jsonObject["archived"])

            // Share reads every page.
            val transcript = TranscriptText.text("Trip to Lisbon", "Research", TranscriptText.fetchAll(t, "s-trip", "research"))
            assertTrue(transcript, transcript.startsWith("Trip to Lisbon\n\nYou:\nFind three quiet hotels"))

            // Rename in an open chat: session.title on its runtime id.
            val resumed = t.call("session.resume", buildJsonObject { put("session_id", "s-release"); put("profile", "deploys"); put("omit_messages", true) }, 20_000)
            val runtime = resumed.jsonObject.str("session_id")!!
            t.call("session.title", buildJsonObject { put("session_id", runtime); put("profile", "deploys"); put("title", "Release notes") }, 20_000)
            assertEquals("Release notes", row("s-release", "deploys").json()!!.jsonObject["title"]!!.jsonPrimitive.content)

            // Delete: gone afterwards.
            SessionWrite.delete(t, "s-release", "deploys")
            assertEquals(404, row("s-release", "deploys").status)

            // Bot Pin and Hide: profiles.configure with the whole merged meta, read back by profiles.list.
            val pinned = BotMetaWrite.write(t, "research", scope) { meta -> PinnedSection.pinPatch(meta, true) { null } }
            assertEquals(JsonPrimitive(PinnedSection.ID), pinned["sectionId"])
            BotMetaWrite.write(t, "deploys", scope) { mapOf("hidden" to JsonPrimitive(true)) }
            val profiles = t.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 20_000).jsonObject["profiles"]!!.jsonArray
            fun meta(name: String) = profiles.map { it.jsonObject }.first { it.str("name") == name }["ui_meta"]!!.jsonObject["hermes-bots"]!!.jsonObject
            assertEquals(JsonPrimitive(true), meta("research")["pinned"])
            assertEquals("Reading and summaries", meta("research")["description"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(true), meta("deploys")["hidden"])
        } finally {
            scope.cancel()
        }
    }
}
