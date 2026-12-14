package net.sitekings.hermeshq.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.ui.voice.LiveWordsCopy
import net.sitekings.hermeshq.ui.voice.LiveWordsShown
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** Ported from upstream Tests/Voice/GatewayWordsTests.swift and LiveWordsTests.swift (docs/spec/3x-live-words.md). */
class LiveWordsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun clean() = GatewayWordsMemory.reset()
    @After fun stop() { scope.cancel(); GatewayWordsMemory.reset() }

    private fun json(text: String): JsonElement = HermesJson.parseToJsonElement(text)

    @Test fun theAppsFramesAreTheProtocols() {
        assertEquals("/api/audio/transcribe-stream", GatewayWordsWire.PATH)
        assertEquals("""{"sample_rate":16000}""", GatewayWordsWire.startFrame())
        assertEquals("""{"sample_rate":48000}""", GatewayWordsWire.startFrame(48_000))
        assertEquals("""{"eos":true}""", GatewayWordsWire.END_FRAME)
        assertEquals(3200, GatewayWordsWire.CHUNK_BYTES)
    }

    @Test fun hermesFramesAreRead() {
        assertEquals(GatewayWordsWire.ServerFrame.Partial("dzień dobry"), GatewayWordsWire.parse("""{"type":"partial","text":"dzień dobry"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Final("Dzień dobry.", "elevenlabs"), GatewayWordsWire.parse("""{"type":"final","transcript":" Dzień dobry. ","provider":"elevenlabs"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Final("", ""), GatewayWordsWire.parse("""{"type":"final"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Error("no live STT for the configured provider"), GatewayWordsWire.parse("""{"type":"error","message":"no live STT for the configured provider"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Unknown, GatewayWordsWire.parse("""{"type":"partial"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Unknown, GatewayWordsWire.parse("""{"type":"session_started"}"""))
        assertEquals(GatewayWordsWire.ServerFrame.Unknown, GatewayWordsWire.parse("not json"))
        assertEquals(GatewayWordsStop.NoLiveProvider, GatewayWordsStop.from("no live STT for the configured provider"))
        assertEquals(GatewayWordsStop.Refused("provider timed out"), GatewayWordsStop.from("provider timed out"))
    }

    @Test fun wordsThatStoodStillAreSettled() {
        assertEquals(LiveWordsText("", "one"), GatewayWordsWire.text("one", ""))
        assertEquals(LiveWordsText("one two", "three"), GatewayWordsWire.text("one two three", "one two"))
        assertEquals(LiveWordsText("one", "too three"), GatewayWordsWire.text("one too three", "one two"))
        assertEquals(LiveWordsText("one", "two"), GatewayWordsWire.text("one two", "one two"))
        assertTrue(GatewayWordsWire.text("", "one two").isEmpty)
    }

    @Test fun theSettingsSayWhetherHermesCanWriteLive() {
        assertNull(GatewayWordsWire.offered(null))
        assertNull(GatewayWordsWire.offered(json("""{"voice":{}}""")))
        assertEquals(false, GatewayWordsWire.offered(json("""{"stt":{"enabled":true,"provider":"elevenlabs"}}""")))
        assertEquals(true, GatewayWordsWire.offered(json("""{"stt":{"streaming":true,"provider":"elevenlabs"}}""")))
        assertEquals(true, GatewayWordsWire.offered(json("""{"stt":{"streaming":"yes","provider":"OpenAI"}}""")))
        assertEquals(true, GatewayWordsWire.offered(json("""{"stt":{"streaming":true}}""")))
        assertEquals(false, GatewayWordsWire.offered(json("""{"stt":{"streaming":true,"provider":"local"}}""")))
        assertEquals(false, GatewayWordsWire.offered(json("""{"stt":{"streaming":true,"provider":"local_command"}}""")))
        assertEquals(false, GatewayWordsWire.offered(json("""{"stt":{"enabled":false,"streaming":true,"provider":"xai"}}""")))
        assertEquals(true, TalkConfig.from(json("""{"stt":{"streaming":true,"provider":"xai"}}""")).liveWordsOffered)
        assertNull(TalkConfig().liveWordsOffered)
    }

    @Test fun theSettingsWordsSayWhatHappens() {
        assertEquals("Words as You Speak", LiveWordsCopy.TITLE)
        assertEquals("Words From", LiveWordsCopy.WORDS_FROM)
        assertEquals("This Phone", LiveWordsSource.DEVICE.title)
        assertEquals("Hermes", LiveWordsSource.HERMES.title)
        val on = LiveWordsCopy.hermesNote(true)
        assertTrue(on.startsWith("Hermes writes your words as you record a memo or dictate") && on.endsWith("Set on this phone only."))
        assertEquals(on, LiveWordsCopy.hermesNote(null))
        assertTrue(on.contains("If it can’t, or in Talk, your speech is transcribed when you stop."))
        val off = LiveWordsCopy.hermesNote(false)
        assertTrue(off.startsWith("Live Transcription is off on Hermes") && off.contains("Turn it on in Speech to Text."))
        assertTrue(LiveWordsCopy.note(false, LiveWords.Readiness.READY).startsWith("Off: Hermes turns your speech into text after you stop."))
        assertTrue(LiveWordsCopy.note(true, LiveWords.Readiness.UNAVAILABLE).startsWith("This phone can’t show your words as you speak"))
        assertEquals(LiveWordsSource.DEVICE, LiveWordsSource.of(null))
        assertEquals(LiveWordsSource.HERMES, LiveWordsSource.of("hermes"))
    }

    @Test fun theNewestTwoWordsAreLighterAndTheOldestGiveWay() {
        assertEquals("" to "", LiveWords.split(LiveWordsText()))
        assertEquals("" to "hello there", LiveWords.split(LiveWordsText("hello", "there")))
        assertEquals("one two" to "three four", LiveWords.split(LiveWordsText("one two three", "four")))
        assertEquals("short", LiveWordsShown.tail("short", "end"))
        val long = (1..80).joinToString(" ") { "word$it" }
        val cut = LiveWordsShown.tail(long, "last two", limit = 60)
        assertTrue(cut.startsWith("… word") && cut.endsWith("word80") && cut.length <= 62)
    }

    // MARK: The socket

    private class Script : GatewayWordsSocket {
        val texts: MutableList<String> = Collections.synchronizedList(ArrayList())
        val audio: MutableList<Byte> = Collections.synchronizedList(ArrayList())
        val order: MutableList<String> = Collections.synchronizedList(ArrayList())
        @Volatile var closed = false
        override fun send(text: String): Boolean { texts += text; order += "text"; return !closed }
        override fun send(bytes: ByteArray): Boolean { bytes.forEach { audio += it }; order += "audio"; return !closed }
        override fun close() { closed = true }
    }

    private fun link(socket: Script, openAfterMs: Long = 0, fails: Boolean = false, events: (GatewayWordsEvents) -> Unit = {}) =
        GatewayWordsLink("acct|default", true) { ev ->
            if (openAfterMs > 0) delay(openAfterMs)
            if (fails) throw VoiceFailure("The connection to Hermes didn’t open.")
            events(ev)
            socket
        }

    private suspend fun waitUntil(ms: Long = 2_000, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; delay(10) }
        return ok()
    }

    @Test fun partialsShowAndTheFinalTextSettles() = runBlocking {
        val socket = Script()
        var events: GatewayWordsEvents? = null
        val shown = Collections.synchronizedList(ArrayList<LiveWordsText>())
        val listener = GatewayLiveWords(link(socket) { events = it }, scope, post = { it() }) { shown += it }
        val samples = ShortArray(8_000) { 7 }
        listener.feed(samples, samples.size) // said before the socket opened: it waits, in order
        assertTrue(waitUntil { socket.audio.size == 16_000 })
        events!!.onText("""{"type":"partial","text":"Dzień"}""")
        events!!.onText("""{"type":"partial","text":"Dzień dobry sprawdź"}""")
        assertTrue(waitUntil { shown.size == 2 })
        assertEquals(LiveWordsText("Dzień", "dobry sprawdź"), shown.last())
        listener.feed(ShortArray(1_000) { 7 }, 1_000)
        scope.launch { delay(50); events!!.onText("""{"type":"final","transcript":"Dzień dobry, sprawdź deployment.","provider":"elevenlabs"}""") }
        val words = listener.finish()
        assertEquals("Dzień dobry, sprawdź deployment.", words)
        assertEquals(listOf(GatewayWordsWire.startFrame(), GatewayWordsWire.END_FRAME), socket.texts.toList())
        assertEquals("text", socket.order.first()); assertEquals("text", socket.order.last())
        assertEquals(18_000, socket.audio.size)
        assertTrue(socket.audio.all { it == 7.toByte() || it == 0.toByte() })
        assertEquals(GatewayWordsOutcome.Hermes("elevenlabs"), GatewayWordsMemory.last)
        assertTrue(waitUntil { socket.closed })
        assertEquals(words, listener.finish())
    }

    @Test fun noLiveSpeechToTextLeavesTheTakeToBeTranscribedAfterStop() = runBlocking {
        val socket = Script()
        var events: GatewayWordsEvents? = null
        val listener = GatewayLiveWords(link(socket) { events = it }, scope, post = { it() }) {}
        assertTrue(waitUntil { events != null && socket.texts.isNotEmpty() })
        events!!.onText("""{"type":"error","message":"no live STT for the configured provider"}""")
        assertTrue("that gateway isn't dialled again for a while", waitUntil { GatewayWordsMemory.refused("acct|default") })
        assertEquals("", listener.finish())
        assertEquals(GatewayWordsOutcome.AfterStop(GatewayWordsStop.NoLiveProvider), GatewayWordsMemory.last)
        assertFalse(GatewayWordsMemory.refused("acct|default", System.currentTimeMillis() + GatewayWordsWire.REFUSAL_LIFETIME_MS + 1))
        LiveWords.setSource(LiveWordsSource.HERMES)
        assertFalse("its settings changed: it is asked again", GatewayWordsMemory.refused("acct|default"))
        LiveWords.resetForTests()
        assertFalse(socket.texts.contains(GatewayWordsWire.END_FRAME))
    }

    @Test fun aDropMidRecordingLeavesTheRecordingToBeTranscribed() = runBlocking {
        val socket = Script()
        var events: GatewayWordsEvents? = null
        val shown = Collections.synchronizedList(ArrayList<LiveWordsText>())
        val listener = GatewayLiveWords(link(socket) { events = it }, scope, post = { it() }) { shown += it }
        assertTrue(waitUntil { events != null && socket.texts.isNotEmpty() })
        events!!.onText("""{"type":"partial","text":"half a"}""")
        assertTrue(waitUntil { shown.lastOrNull()?.all == "half a" })
        events!!.onGone()
        assertTrue("the words row clears: nothing more will come", waitUntil { shown.last().isEmpty })
        val sent = socket.audio.size
        listener.feed(ShortArray(4_000) { 1 }, 4_000)
        assertEquals("", listener.finish())
        assertEquals(sent, socket.audio.size)
        assertFalse(socket.texts.contains(GatewayWordsWire.END_FRAME))
        assertEquals(GatewayWordsOutcome.AfterStop(GatewayWordsStop.Dropped), GatewayWordsMemory.last)
    }

    @Test fun aSocketThatWontOpenLeavesNoWords() = runBlocking {
        val listener = GatewayLiveWords(link(Script(), fails = true), scope, post = { it() }) {}
        assertEquals("", listener.finish())
        assertEquals(GatewayWordsOutcome.AfterStop(GatewayWordsStop.DidNotOpen), GatewayWordsMemory.last)
    }

    @Test fun aSocketSlowToOpenLeavesNoWords() = runBlocking {
        val socket = Script()
        val listener = GatewayLiveWords(link(socket, openAfterMs = 2_000), scope, openLimitMs = 100, post = { it() }) {}
        val started = System.currentTimeMillis()
        assertEquals("", listener.finish())
        assertTrue(System.currentTimeMillis() - started < 1_500)
        assertEquals(GatewayWordsOutcome.AfterStop(GatewayWordsStop.DidNotOpen), GatewayWordsMemory.last)
        assertTrue(socket.texts.isEmpty())
    }

    @Test fun noFinalInTimeSettlesOnNoWords() = runBlocking {
        val socket = Script()
        val listener = GatewayLiveWords(link(socket), scope, settleLimitMs = 200, post = { it() }) {}
        assertTrue(waitUntil { socket.texts.isNotEmpty() })
        val started = System.currentTimeMillis()
        assertEquals("", listener.finish())
        assertTrue(System.currentTimeMillis() - started < 2_000)
        assertEquals(GatewayWordsOutcome.AfterStop(GatewayWordsStop.Slow), GatewayWordsMemory.last)
        assertTrue(socket.closed)
    }

    @Test fun aCancelledTakeClosesTheSocketAndKeepsNothing() = runBlocking {
        val socket = Script()
        val listener = GatewayLiveWords(link(socket), scope, post = { it() }) {}
        assertTrue(waitUntil { socket.texts.isNotEmpty() })
        listener.cancel()
        assertTrue(socket.closed)
        assertEquals("", listener.finish())
        assertFalse(socket.texts.contains(GatewayWordsWire.END_FRAME))
    }

    @Test fun theOutcomesReadAsDiagnosticsLines() {
        assertEquals("from Hermes (elevenlabs)", GatewayWordsOutcome.Hermes("elevenlabs").line)
        assertEquals("from Hermes after Stop, not as you speak: the connection to Hermes dropped", GatewayWordsOutcome.AfterStop(GatewayWordsStop.Dropped).line)
        assertEquals("Hermes said: provider timed out", GatewayWordsStop.Refused("provider timed out").words)
    }

}
