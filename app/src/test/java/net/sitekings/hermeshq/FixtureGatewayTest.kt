package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * End to end against upstream's questions fixture (windows/ci/fixtures/questions-gateway.py). Skipped unless
 * HERMES_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class FixtureGatewayTest {
    private val credsPath = System.getenv("HERMES_FIXTURE_CREDENTIALS")

    @Test fun signInChatAndAnswerQuestions() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val account = SignIn.password(url, creds.str("username")!!, creds.str("password")!!)
            assertTrue(account.signedIn)
            val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            val rc = RequestCenter(conn, scope).also { it.start() }
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))

            val roster = parseRoster(conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }))
            assertTrue("roster has bots", roster.isNotEmpty())

            // The fixture stubs session.create, so open a bot's existing Bot Chat (the app's own first path).
            val bot = roster.firstOrNull { it.canonical != null } ?: roster.first()
            val stored = bot.canonical?.openId ?: run {
                val r = conn.call("session.list", buildJsonObject { put("profile", bot.profile); put("limit", 50); put("include_hidden", true) })
                r.asObj()!!["sessions"]!!.jsonArray.first().asObj()!!.str("id")!!
            }
            val chat = ChatSession(stored, bot.profile, bot.name, conn, TranscriptCache(Files.createTempDirectory("tc").toFile()), scope)
            chat.open()
            withTimeout(20_000) { chat.state.first { !it.loading } }

            suspend fun turn(text: String, onAsk: suspend (Ask) -> Unit = {}) {
                val before = chat.messages.count { it.role == Role.ASSISTANT }
                chat.send(text)
                withTimeout(30_000) { chat.state.first { it.busy } }
                withTimeout(60_000) {
                    while (true) {
                        val ask = rc.forSession(chat.runtimeId).firstOrNull()
                        if (ask != null) onAsk(ask)
                        val s = chat.state.value
                        if (!s.busy && s.messages.count { it.role == Role.ASSISTANT } > before) break
                        kotlinx.coroutines.delay(100)
                    }
                }
            }

            turn("hello there")
            assertTrue(chat.messages.last().text.isNotBlank())

            var approvals = 0
            turn("approve") { a -> if (a is Ask.Approval) { approvals++; assertTrue(rc.answerApproval(a, "once")) } }
            assertEquals(1, approvals)

            var clarified = 0
            turn("ask") { a ->
                if (a is Ask.Clarify) {
                    clarified++
                    val answers = a.questions.map { q -> rc.stagedAnswer(q, q.choices.take(1).toSet(), if (q.choices.isEmpty()) "blue" else "") }
                    assertTrue(rc.answerClarify(a, answers))
                }
            }
            assertEquals(1, clarified)

            var sudo = 0
            turn("sudo") { a -> if (a is Ask.Value) { sudo++; assertTrue(rc.answerValue(a, "")) } }
            assertEquals(1, sudo)

            val ledger = OkHttpClient().newCall(Request.Builder().url("$url/__fixture/requests").build()).execute().use {
                HermesJson.parseToJsonElement(it.body!!.string()).jsonObject
            }
            assertEquals("strict-param rejections", 0, ledger["errors4000"]!!.jsonArray.size)
            assertEquals("requests left open", 0, ledger["open"]!!.jsonArray.size)
            chat.close(); conn.stop()
        } finally {
            scope.cancel()
        }
    }
}
