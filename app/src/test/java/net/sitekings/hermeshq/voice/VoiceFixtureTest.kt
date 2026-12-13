package net.sitekings.hermeshq.voice

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

/**
 * End to end against upstream's voice fixture (scripts/fixtures/voice-gateway.py). Skipped unless HERMES_VOICE_FIXTURE
 * names the credentials file the fixture wrote. (1) A voice memo: staging upload, `file.attach` with exactly its four
 * keys, staging released, one transcription, one `prompt.submit` with the MEDIA reference and transcript — each once.
 * (2) A Talk turn: the conversation lease, a generated 16 kHz WAV transcribed, the words submitted, the reply spoken
 * over speak-stream (text frames in, start/end and PCM out), the lease released.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceFixtureTest {
    private val credsPath = System.getenv("HERMES_VOICE_FIXTURE")
    private val plain = OkHttpClient()

    private fun fixture(url: String, path: String, body: JsonObject? = null): JsonObject {
        val rb = Request.Builder().url(url + path)
        if (body != null) rb.post(body.toString().toRequestBody("application/json".toMediaType()))
        return plain.newCall(rb.build()).execute().use { HermesJson.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    private fun JsonObject.list(key: String) = this[key]!!.jsonArray.map { it.jsonObject }

    @Test fun memoAndTalkTurn() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = Files.createTempDirectory("voice-e2e").toFile()
        try {
            val account = SignIn.password(url, creds.str("username")!!, creds.str("password")!!)
            val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))
            val roster = parseRoster(conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }))
            val bot = roster.firstOrNull { it.profile == "default" } ?: roster.first()
            val stored = bot.canonical?.openId ?: run {
                val r = conn.call("session.list", buildJsonObject { put("profile", bot.profile); put("limit", 50); put("include_hidden", true) })
                r.asObj()!!["sessions"]!!.jsonArray.first().asObj()!!.str("id")!!
            }
            val chat = ChatSession(stored, bot.profile, bot.name, conn, TranscriptCache(File(dir, "tc")), scope)
            chat.open()
            withTimeout(20_000) { chat.state.first { !it.loading } }
            suspend fun awaitReply(before: Int) = withTimeout(60_000) {
                while (true) {
                    val s = chat.state.value
                    if (!s.busy && s.messages.count { it.role == Role.ASSISTANT } > before) break
                    s.notice?.let { throw AssertionError("send refused: $it") }
                    delay(100)
                }
                chat.messages.last { it.role == Role.ASSISTANT }.text
            }
            val start = fixture(url, "/__fixture/voice-state")
            fun grown(now: JsonObject, key: String) = now.list(key).drop(start.list(key).size)

            // ---- 1. A voice memo -------------------------------------------------------------------------------
            val files = MemoFiles.forAccount(context, "fixture-" + account.key.hashCode())
            val take = files.newTake().apply { writeBytes(TalkWave.file(tone(1.5))) }
            val sender = MemoSender(conn, files, scope, File(dir, "stage"))
            val outcome = CompletableDeferred<MemoSender.Outcome>()
            val before = chat.messages.count { it.role == Role.ASSISTANT }
            sender.send(chat, take, 1.5, "") { outcome.complete(it) }
            awaitReply(before)
            assertEquals(MemoSender.Outcome.Sent, withTimeout(10_000) { outcome.await() })
            var state = fixture(url, "/__fixture/voice-state")
            val uploads = grown(state, "uploads")
            assertEquals("one staging upload", 1, uploads.size)
            assertTrue(uploads[0].str("path")!!.contains("/.dispatch-attachments/") && uploads[0].str("path")!!.endsWith("/voice-memo.m4a"))
            val attaches = grown(state, "attaches")
            assertEquals("one attach", 1, attaches.size)
            assertEquals(setOf("session_id", "profile", "name", "path"), attaches[0].keys - setOf("result", "stored"))
            assertEquals("ok", attaches[0].str("result"))
            assertEquals(1, grown(state, "transcribes").size)
            assertEquals("staging released", 1, grown(state, "deletes").size)
            val prompts = grown(state, "prompts")
            assertEquals("one submit", 1, prompts.size)
            val text = prompts[0].str("text")!!
            assertTrue(text, text.startsWith("MEDIA:\"") && text.contains("\n\nVoice memo transcript: "))
            assertTrue(grown(state, "forbidden").isEmpty())
            // The stored bubble is the gateway path, which the memo bubble reads as a memo.
            assertTrue(VoiceMemo.parse(text) != null)

            // ---- 2. A Talk turn --------------------------------------------------------------------------------
            val installId = "fixture-install"
            VoiceGateway.lease(http, scope, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, true, installId, bot.profile)
            VoiceGateway.lease(http, scope, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, true, installId, bot.profile)
            val wav = File(dir, "take.wav").apply { writeBytes(TalkWave.file(tone(2.0))) }
            val words = VoiceGateway.transcribe(http, wav, "audio/wav", bot.profile).getOrThrow()
            assertTrue(words.isNotBlank())
            val before2 = chat.messages.count { it.role == Role.ASSISTANT }
            val done = CompletableDeferred<Throwable?>()
            chat.sendVoice(ChatSession.VoiceSend(words, spoken = true, onDone = { done.complete(it) }))
            val reply = awaitReply(before2)
            assertEquals(null, withTimeout(10_000) { done.await() })

            val frames = ArrayList<VoiceWire.ServerFrame>()
            var pcm = 0L
            val ended = CompletableDeferred<Unit>()
            val socket = VoiceGateway.speakSocket(http, bot.profile, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val f = VoiceWire.parse(text)
                    synchronized(frames) { frames += f }
                    if (f == VoiceWire.ServerFrame.End) ended.complete(Unit)
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { synchronized(frames) { pcm += bytes.size } }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ended.completeExceptionally(t) }
            })
            socket.send(VoiceWire.textFrame(reply))
            socket.send(VoiceWire.DONE_FRAME)
            withTimeout(30_000) { ended.await() }
            socket.close(1000, null)
            assertTrue(frames.first() is VoiceWire.ServerFrame.Start)
            assertTrue("pcm arrived", pcm > 0)
            VoiceGateway.lease(http, scope, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, false, installId, bot.profile)
            VoiceGateway.lease(http, scope, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, false, installId, bot.profile)

            withTimeout(10_000) {
                while (grown(fixture(url, "/__fixture/voice-state"), "leaseCalls").size < 4) delay(100)
            }
            state = fixture(url, "/__fixture/voice-state")
            val talkPrompts = grown(state, "prompts").drop(1)
            assertEquals(1, talkPrompts.size)
            assertEquals(words, talkPrompts[0].str("text"))
            val transcribes = grown(state, "transcribes")
            assertEquals(2, transcribes.size)
            assertEquals(16_000, transcribes[1]["sampleRate"]!!.jsonPrimitive.int)
            assertEquals(1, transcribes[1]["channels"]!!.jsonPrimitive.int)
            assertEquals(setOf("data_url", "mime_type"), transcribes[1]["keys"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
            val stream = grown(state, "streams").single()
            assertEquals(reply, stream["texts"]!!.jsonArray.joinToString("") { it.jsonPrimitive.content })
            assertEquals(true, stream["done"]!!.jsonPrimitive.content.toBoolean())
            val leases = grown(state, "leaseCalls")
            assertEquals(listOf("stt" to "true", "tts" to "true", "stt" to "false", "tts" to "false").toSet(),
                leases.map { it.str("kind")!! to it["active"]!!.jsonPrimitive.content }.toSet())
            assertTrue(leases.all { it.str("lease") == "hqnative:conversation:$installId" })
            assertTrue(state["leases"]!!.jsonObject.values.all { it.jsonArray.isEmpty() })
            assertTrue(grown(state, "forbidden").isEmpty())
            chat.close(); conn.stop()
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    /** A 440 Hz tone, 16 kHz mono. */
    private fun tone(seconds: Double) = ShortArray((16_000 * seconds).toInt()) { (sin(it * 2 * PI * 440 / 16_000) * 8000).toInt().toShort() }
}
