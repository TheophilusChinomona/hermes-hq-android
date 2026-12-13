package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Ported from upstream Tests/Talk/TalkEngineMathTests.swift and TalkWordingTests.swift (3x-talk §14.1). Android wording
 * differs on purpose in one place: an interruption reads "A call or another app took the microphone." (no Siri).
 */
class TalkEngineTest {
    private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

    // ---- VAD -------------------------------------------------------------------------------------------------

    @Test fun level() {
        assertEquals(0.0, TalkLevel.level(FloatArray(1024)), 0.0)
        val sine = FloatArray(1600) { sin(it * 2 * PI * 220 / 16_000).toFloat() }
        assertEquals(1.0, TalkLevel.level(sine), 0.0)
        val quiet = FloatArray(sine.size) { sine[it] * 0.0348f }
        assertTrue(abs(TalkLevel.level(quiet) - 0.075) < 0.003)
        assertEquals(0.0, TalkLevel.level(Double.NaN), 0.0)
        assertEquals(0.0, TalkLevel.level(-1.0), 0.0)
        val ints = ShortArray(sine.size) { (sine[it] * 32767).toInt().toShort() }
        assertEquals(1.0, TalkLevel.level(TalkLevel.rms(ints)), 0.0)
        assertEquals(0.0, TalkLevel.level(FloatArray(0)), 0.0)
    }

    @Test fun endOfSpeech() {
        val take = TakeEndpoint()
        repeat(20) { assertNull(take.feed(0.3, 50.0)) }
        repeat(24) { assertNull(take.feed(0.01, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.END_OF_SPEECH, take.feed(0.01, 50.0))
        assertTrue(take.heardSpeech)
        val resumed = TakeEndpoint()
        resumed.feed(0.3, 100.0)
        repeat(20) { resumed.feed(0.0, 50.0) }
        assertNull(resumed.feed(0.2, 50.0))
        repeat(24) { assertNull(resumed.feed(0.0, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.END_OF_SPEECH, resumed.feed(0.0, 50.0))
        val custom = TakeEndpoint(2000.0)
        custom.feed(0.3, 100.0)
        repeat(39) { assertNull(custom.feed(0.0, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.END_OF_SPEECH, custom.feed(0.0, 50.0))
    }

    @Test fun idleAndCap() {
        val idle = TakeEndpoint()
        repeat(239) { assertNull(idle.feed(0.05, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.IDLE, idle.feed(0.05, 50.0))
        assertFalse(idle.heardSpeech)
        val cap = TakeEndpoint()
        repeat(1199) { assertNull(cap.feed(0.4, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.CAP, cap.feed(0.4, 50.0))
        val scaled = TakeEndpoint(clock = TalkClock(20.0))
        repeat(11) { assertNull(scaled.feed(0.0, 50.0)) }
        assertEquals(TakeEndpoint.Verdict.IDLE, scaled.feed(0.0, 50.0))
    }

    private fun run(m: BargeMonitor, start: Double, ms: Double, level: Double, playing: Boolean): Pair<BargeMonitor.Event?, Double> {
        var now = start
        while (now < start + ms) {
            m.feed(level, now, playing)?.let { return it to now }
            now += 20
        }
        return null to now
    }

    @Test fun bargeTrigger() {
        assertNull(run(BargeMonitor(), 0.0, 380.0, 0.5, false).first)
        val quiet = BargeMonitor()
        assertNull(run(quiet, 0.0, 600.0, 0.01, false).first)
        val (event, at) = run(quiet, 600.0, 1000.0, 0.3, false)
        assertEquals(BargeMonitor.Event.SPEECH, event)
        assertTrue(at - 600 in 240.0..320.0)
        assertTrue(quiet.tripped)
        val blip = BargeMonitor()
        run(blip, 0.0, 600.0, 0.01, false)
        assertNull(run(blip, 600.0, 120.0, 0.3, false).first)
        assertNull(run(blip, 720.0, 600.0, 0.01, false).first)
    }

    @Test fun bargeWhilePlaying() {
        val m = BargeMonitor()
        run(m, 0.0, 600.0, 0.01, false)
        assertEquals(0.075, m.trigger(false), 1e-12)
        assertEquals(0.14, m.trigger(true), 1e-12)
        assertNull(run(m, 600.0, 480.0, 0.5, true).first)
        val loud = BargeMonitor()
        run(loud, 0.0, 600.0, 0.01, false)
        assertNull(run(loud, 600.0, 2000.0, 0.12, true).first)
        val (event, at) = run(loud, 2600.0, 1000.0, 0.2, true)
        assertTrue(event == BargeMonitor.Event.SPEECH && at - 2600 <= 320)
        val noisy = BargeMonitor()
        run(noisy, 0.0, 600.0, 0.2, false)
        assertTrue(noisy.trigger(false) > 0.69)
        assertEquals(0.37, noisy.trigger(true), 1e-12)
    }

    @Test fun bargeMultiplierAndUtterance() {
        val sensitive = BargeMonitor(1.5)
        run(sensitive, 0.0, 600.0, 0.04, false)
        assertEquals(0.075, sensitive.trigger(false), 1e-9)
        assertEquals(0.075, sensitive.trigger(true), 1e-9)
        val dull = BargeMonitor(6.0)
        run(dull, 0.0, 600.0, 0.02, false)
        assertEquals(0.14, dull.trigger(false), 1e-9)
        assertEquals(0.28, dull.trigger(true), 1e-9)
        assertEquals(0.14, BargeMonitor(0.0).playbackMin, 0.0)
        assertEquals(0.14, BargeMonitor(Double.NaN).playbackMin, 0.0)
        val m = BargeMonitor(silenceMs = 1250.0)
        run(m, 0.0, 600.0, 0.01, false)
        assertEquals(BargeMonitor.Event.SPEECH, run(m, 600.0, 1000.0, 0.3, false).first)
        assertNull(run(m, 1000.0, 2000.0, 0.3, false).first)
        val (event, at) = run(m, 3000.0, 3000.0, 0.01, false)
        assertTrue(event == BargeMonitor.Event.UTTERANCE_ENDED && at - 3000 >= 1250 && at - 3000 <= 1300)
        val endless = BargeMonitor()
        run(endless, 0.0, 600.0, 0.01, false)
        val tripped = run(endless, 600.0, 1000.0, 0.3, false).second
        val (cap, whenAt) = run(endless, tripped + 20, 40_000.0, 0.3, false)
        assertTrue(cap == BargeMonitor.Event.UTTERANCE_ENDED && abs(whenAt - tripped - 30_000) <= 40)
    }

    @Test fun preRollAndWave() {
        val roll = PreRoll()
        roll.append(ShortArray(10_000) { 1 })
        roll.append(ShortArray(10_000) { 2 })
        assertEquals(16_000, roll.count)
        val frames = roll.take()
        assertTrue(frames.first() == 1.toShort() && frames.last() == 2.toShort() && frames.count { it == 2.toShort() } == 10_000 && roll.count == 0)
        val wave = TalkWave.file(shortArrayOf(1, -2, 300))
        assertEquals(50, wave.size)
        assertEquals("RIFF", String(wave, 0, 4))
        assertEquals("WAVEfmt ", String(wave, 8, 8))
        assertTrue(wave[22] == 1.toByte() && wave[23] == 0.toByte())
        assertTrue(wave[24] == 0x80.toByte() && wave[25] == 0x3E.toByte())
        assertEquals(16, wave[34].toInt())
        assertTrue(wave[44] == 1.toByte() && wave[45] == 0.toByte() && wave[46] == 0xFE.toByte() && wave[47] == 0xFF.toByte())
    }

    // ---- Keep awake ------------------------------------------------------------------------------------------

    @Test fun keepAwakeCounts() {
        val writes = ArrayList<Boolean>()
        var t = 0L
        val k = KeepAwakeHolds({ t }) { writes += it }
        k.hold("conversation"); k.hold("memo:a"); k.hold("memo:a"); k.hold("turn:a", 600_000)
        assertEquals(3, k.count); assertEquals(listOf(true), writes)
        k.release("memo:a"); k.release("memo:b")
        assertEquals(2, k.count); assertEquals(listOf(true), writes)
        k.release("conversation"); k.release("turn:a")
        assertEquals(0, k.count); assertEquals(listOf(true, false), writes)
        k.release("conversation")
        assertEquals(listOf(true, false), writes)
        // Leaving the screen ends capped holds only; a cap ends by itself, and holding again gives a fresh cap.
        k.hold("turn:a", 600_000); k.hold("conversation"); k.appLeftScreen()
        assertEquals(1, k.count)
        k.release("conversation")
        k.hold("turn:a", 150); t = 80; k.hold("turn:a", 1_500); t = 280
        assertEquals(1, k.count)
        t = 2_000
        assertEquals(0, k.count)
        assertEquals(listOf(true, false, true, false, true, false), writes)
    }

    // ---- Report ----------------------------------------------------------------------------------------------

    @Test fun reportShape() {
        val zone = TimeZone.getTimeZone("UTC")
        val now = 1_791_688_365_000L
        val text = VoiceEvents.report(
            "HQ", "1.0", "251", "Pixel 9", "Android 16", now,
            listOf("Microphone permission" to "allowed", "Audio session" to "not active"),
            "Recorded 94 KB (audio/wav) from “Phone Microphone”.",
            listOf(VoiceEvent(now - 1_000, "take ended 3000 ms"), VoiceEvent(now - 4_000, "session taken by diagnostics")), zone,
        )
        assertEquals(
            """
            HQ voice diagnostics
            Time: 2026-10-11T03:12:45Z
            App: HQ 1.0 (251) · Pixel 9 · Android 16
            Microphone permission: allowed
            Audio session: not active
            Test: Recorded 94 KB (audio/wav) from “Phone Microphone”.
            Recent audio events:
              03:12:44 take ended 3000 ms
              03:12:41 session taken by diagnostics
            """.trimIndent(), text,
        )
        val empty = VoiceEvents.report("HQ", "1", "2", "d", "s", now, emptyList(), null, emptyList(), zone)
        assertTrue(empty.startsWith("HQ voice diagnostics\n") && empty.endsWith("Recent audio events:\n  None yet."))
        assertEquals("03:12:45  x", VoiceEvents.line(VoiceEvent(now, "x"), zone))
    }

    @Test fun scrubAndEvents() {
        assertEquals("lease failed (address) now", VoiceReport.scrub("lease failed http://127.0.0.1:9900/api/audio/tts-lease now"))
        assertEquals("token (hidden) end", VoiceReport.scrub("token abcdefghijklmnopqrstuvwxyz0123456789ABCD end"))
        assertEquals(160, VoiceReport.scrub("word ".repeat(80)).length)
        VoiceEvents.clearForTests()
        for (i in 0 until 40) VoiceEvents.note("event $i")
        val all = VoiceEvents.recent()
        assertEquals(30, all.size)
        assertEquals("event 39", all.first().text)
        assertEquals("event 10", all.last().text)
        VoiceEvents.clearForTests()
        assertTrue(VoiceEvents.recent().isEmpty())
    }

    // ---- Dock wording ----------------------------------------------------------------------------------------

    private fun view(status: TalkStatus, muted: Boolean = false, reconnecting: Boolean = false, lost: Boolean = false,
                     silence: TalkSilence = TalkSilence.OK, listened: Boolean = true, bargeIn: Boolean = true) =
        TalkDockState.view(status, muted, reconnecting, lost, silence, listened, "Ivy", bargeIn)

    @Test fun tenRows() {
        var v = view(TalkStatus.SPEAKING, muted = true, reconnecting = true)
        assertTrue(v.title == "Muted" && v.hint == "Ivy can’t hear you. Tap Mute to talk again." && v.center == TalkDockView.Center.SEND_NOW && !v.centerEnabled && v.visual == TalkDockView.Visual.MUTED)
        v = view(TalkStatus.LISTENING, reconnecting = true)
        assertTrue(v.title == "Reconnecting…" && v.hint == "Waiting for your gateway." && !v.centerEnabled && v.visual == TalkDockView.Visual.WAIT)
        v = view(TalkStatus.TRANSCRIBING)
        assertTrue(v.title == "Transcribing…" && v.hint == "Turning your words into text." && v.center == TalkDockView.Center.SPINNER && v.centerLabel == "Transcribing" && !v.centerEnabled)
        v = view(TalkStatus.THINKING)
        assertTrue(v.title == "Thinking…" && v.hint == "Ivy is working on it. Talking now interrupts." && v.centerLabel == "Stop" && v.centerEnabled)
        v = view(TalkStatus.SPEAKING)
        assertTrue(v.title == "Ivy is speaking" && v.hint == "Start talking or tap Interrupt to cut in." && v.centerLabel == "Interrupt" && v.visual == TalkDockView.Visual.SPEAK)
        v = view(TalkStatus.LISTENING, lost = true, silence = TalkSilence.STILL)
        assertTrue(v.phase == TalkDockView.Phase.LOST_SPEECH && v.title == "Listening" && v.hint == "Didn’t send what you said while reconnecting. Say it again.")
        v = view(TalkStatus.LISTENING, silence = TalkSilence.STILL)
        assertTrue(v.title == "Still Listening" && v.hint == "Talk when you’re ready, or tap End." && v.centerLabel == "Send Now" && v.centerEnabled)
        v = view(TalkStatus.LISTENING)
        assertTrue(v.title == "Listening" && v.hint == "Go ahead. It sends when you pause." && v.center == TalkDockView.Center.SEND_NOW && v.visual == TalkDockView.Visual.LISTEN)
        v = view(TalkStatus.IDLE, listened = true)
        assertTrue(v.title == "Listening" && !v.centerEnabled)
        v = view(TalkStatus.IDLE, listened = false)
        assertTrue(v.phase == TalkDockView.Phase.STARTING && v.title == "Starting…" && v.hint == "Getting the microphone ready." && v.visual == TalkDockView.Visual.WAIT)
        assertEquals("Ivy is working on it.", view(TalkStatus.THINKING, bargeIn = false).hint)
        assertEquals("Tap Interrupt to cut in.", view(TalkStatus.SPEAKING, bargeIn = false).hint)
    }

    @Test fun elapsedAndSilence() {
        assertEquals("0:07", TalkDockState.formatElapsed(7.9))
        assertEquals("2:14", TalkDockState.formatElapsed(134.0))
        assertEquals("1:02:03", TalkDockState.formatElapsed(3723.0))
        assertEquals("0:00", TalkDockState.formatElapsed(-4.0))
        assertEquals("0:00", TalkDockState.formatElapsed(Double.NaN))
        assertEquals("10:00", TalkDockState.formatElapsed(600.0))
        val clock = SilenceClock(0.0)
        assertEquals(TalkSilence.OK, clock.state(TalkStatus.LISTENING, false, 29.9))
        assertEquals(TalkSilence.STILL, clock.state(TalkStatus.LISTENING, false, 30.0))
        assertEquals(TalkSilence.PAUSE, clock.state(TalkStatus.TRANSCRIBING, false, 120.0))
        assertEquals(TalkSilence.OK, clock.state(TalkStatus.LISTENING, true, 500.0))
        assertEquals(TalkSilence.OK, clock.state(TalkStatus.SPEAKING, false, 500.0))
        clock.observe(TalkStatus.LISTENING, 0.074, false, 100.0)
        assertEquals(TalkSilence.STILL, clock.state(TalkStatus.LISTENING, false, 100.0))
        clock.observe(TalkStatus.LISTENING, 0.075, false, 100.0)
        assertEquals(TalkSilence.OK, clock.state(TalkStatus.LISTENING, false, 129.0))
        val fast = SilenceClock(0.0, TalkClock(20.0))
        assertEquals(TalkSilence.STILL, fast.state(TalkStatus.LISTENING, false, 1.5))
        assertEquals(TalkSilence.PAUSE, fast.state(TalkStatus.LISTENING, false, 6.0))
    }

    @Test fun noticesPillAndRoute() {
        val cases = listOf(
            TalkPauseCause.INTERRUPTED to "A call or another app took the microphone. Your chat with Ivy is saved.",
            TalkPauseCause.BACKGROUND to "Voice stops when HQ leaves the screen. Your chat with Ivy is saved.",
            TalkPauseCause.SILENCE to "Paused after 2 minutes of silence. Your chat with Ivy is saved.",
            TalkPauseCause.ROUTE_LOST to "The headset or microphone disconnected. Your chat with Ivy is saved.",
        )
        for ((cause, message) in cases) {
            val n = TalkDockState.pausedNotice(cause, "Ivy")
            assertTrue(n.kind == TalkNotice.Kind.PAUSED && n.title == "Voice Paused" && n.message == message && n.action == TalkNotice.Action.RESUME && n.cause == cause)
        }
        var n = TalkDockState.stoppedNotice("Voice Transcription Failed", "No speech provider", "400")
        assertTrue(n.title == "Voice Transcription Failed" && n.message == "No speech provider" && n.action == TalkNotice.Action.TRY_AGAIN && n.detail == "400")
        n = TalkDockState.stoppedNotice("Microphone failed", "Microphone failed. Could not start microphone recording.")
        assertEquals("Could not start microphone recording.", n.message)
        assertEquals("Microphone failed.", TalkDockState.stoppedNotice("Microphone failed", "Microphone failed.").message)
        n = TalkDockState.stoppedNotice("", "HQ can’t use the microphone. Allow Microphone for HQ in Android Settings.")
        assertTrue(n.title == "Voice Stopped" && n.action == TalkNotice.Action.OPEN_SETTINGS && n.action.title == "Open Settings")
        assertEquals(TalkNotice.Action.OPEN_SETTINGS, TalkDockState.stoppedNotice("Voice Stopped", "Something", "Microphone access is off").action)
        assertEquals("Voice Paused\nPaused after 2 minutes of silence. Your chat with Ivy is saved.\ndetail line",
            TalkDockState.noticeText(TalkDockState.pausedNotice(TalkPauseCause.SILENCE, "Ivy", "detail line")))
        assertEquals("Ivy · Listening · 2:14", TalkDockState.pillLabel("Ivy", TalkStatus.LISTENING, false, 134.0))
        assertEquals("Ivy · Muted · 0:05", TalkDockState.pillLabel("Ivy", TalkStatus.SPEAKING, true, 5.0))
        assertEquals("Ivy · Problem · 0:01", TalkDockState.pillLabel("Ivy", TalkStatus.THINKING, false, 1.0, problem = true))
        assertEquals("Ivy · Voice Paused · Tap for details", TalkDockState.pillLabel(TalkDockState.pausedNotice(TalkPauseCause.SILENCE, "Ivy"), "Ivy"))
        assertEquals("Ada · Voice Stopped · Tap for details", TalkDockState.pillLabel(TalkDockState.stoppedNotice("Voice Transcription Failed", "x"), "Ada"))
        assertEquals("Voice chat ended · 2:14", TalkDockState.endedCaption(134.0))
        assertEquals("Phone", TalkDockState.routeName(TalkRouteKind.RECEIVER, "Receiver", "Phone"))
        assertEquals("Speaker", TalkDockState.routeName(TalkRouteKind.SPEAKER, "Speaker", "Phone"))
        assertEquals("Headphones", TalkDockState.routeName(TalkRouteKind.HEADPHONES, "Headphones", "Phone"))
        assertEquals("Alex’s Buds", TalkDockState.routeName(TalkRouteKind.OTHER, "Alex’s Buds", "Phone"))
        assertEquals("Phone", TalkDockState.routeName(TalkRouteKind.OTHER, "  ", "Phone"))
        assertEquals("Phone", TalkDockState.routeName(TalkRouteKind.NONE, null, "Phone"))
    }

    // ---- Stop words, config, echo, speech text -----------------------------------------------------------------

    @Test fun stopWords() {
        for (said in listOf("stop", "Stop.", "STOP!", "hey hermes, stop", "Hermes stop", "ok stop", "okay, stop listening", "please stop",
            "That's all.", "never mind", "Goodbye!", "hey, cancel", "  stop  ", "Stop… ")) assertTrue(said, TalkStopWord.isStop(said))
        for (said in listOf("stop the deploy", "how do I stop a running process", "hermes", "hey hermes", "", "   ", "stopwatch", "don't stop",
            "ok", "bye for now")) assertFalse(said, TalkStopWord.isStop(said))
        val custom = TalkStopWord.Config.Custom(listOf("отбой", "fin"))
        assertTrue(TalkStopWord.isStop("Отбой!", custom) && TalkStopWord.isStop("«отбой»", custom) && TalkStopWord.isStop("hermes, fin", custom))
        assertFalse(TalkStopWord.isStop("stop", custom))
        assertFalse(TalkStopWord.isStop("stop", TalkStopWord.Config.Disabled))
        assertFalse(TalkStopWord.isStop("stop", TalkStopWord.Config.Custom(listOf("  "))))
        assertEquals(TalkStopWord.Config.Standard, TalkStopWord.config(null))
        assertEquals(TalkStopWord.Config.Standard, TalkStopWord.config(j("""["STOP"]""")))
        assertEquals(TalkStopWord.Config.Disabled, TalkStopWord.config(j("[]")))
        assertEquals(TalkStopWord.Config.Custom(listOf("fin", "7")), TalkStopWord.config(j("""["fin", 7, true, " "]""")))
        assertEquals(TalkStopWord.Config.Custom(listOf("halt")), TalkStopWord.config(j("\"halt\"")))
        assertEquals(TalkStopWord.Config.Standard, TalkStopWord.config(j("{}")))
        assertEquals(TalkStopWord.Config.Standard, TalkStopWord.config(j("""["fin"]"""), j("""["fin"]""")))
        assertTrue(TalkStopWord.interceptsTyped(true, "stop"))
        assertFalse(TalkStopWord.interceptsTyped(false, "stop"))
        assertFalse(TalkStopWord.interceptsTyped(true, "stop", 1))
        assertFalse(TalkStopWord.interceptsTyped(true, "stop the deploy"))
    }

    @Test fun talkConfig() {
        val usual = TalkConfig.from(j("""{"stt":{"enabled":true},"voice":{"silence_duration":3.0,"barge_in":true,"barge_in_threshold_multiplier":3,"stop_phrases":["stop"],"max_recording_seconds":120}}"""))
        assertTrue(usual.sttEnabled && usual.silenceMs == 1250 && usual.bargeIn && usual.bargeMultiplier == 3.0)
        assertTrue(usual.stopPhrases == TalkStopWord.Config.Standard && usual.maxRecordingSeconds == 120)
        val changed = TalkConfig.from(j("""{"stt":{"enabled":false},"voice":{"silence_duration":2,"barge_in":false,"barge_in_threshold_multiplier":6,"stop_phrases":[],"max_recording_seconds":99999}}"""))
        assertTrue(!changed.sttEnabled && changed.silenceMs == 2000 && !changed.bargeIn && changed.bargeMultiplier == 6.0)
        assertTrue(changed.stopPhrases == TalkStopWord.Config.Disabled && changed.maxRecordingSeconds == 600)
        val wrong = TalkConfig.from(j("""{"voice":{"max_recording_seconds":"abc","stop_phrases":{},"silence_duration":0,"barge_in":"no","barge_in_threshold_multiplier":0}}"""))
        assertTrue(wrong.sttEnabled && wrong.silenceMs == 1250 && wrong.bargeIn && wrong.bargeMultiplier == null)
        assertTrue(wrong.stopPhrases == TalkStopWord.Config.Standard && wrong.maxRecordingSeconds == 120)
        assertEquals(TalkStopWord.Config.Standard, TalkConfig.from(j("""{"voice":{"stop_phrases":"stop"}}""")).stopPhrases)
        assertEquals(1, TalkConfig.from(j("""{"voice":{"silence_duration":3,"max_recording_seconds":0}}""")).maxRecordingSeconds)
        assertEquals(1, TalkConfig.from(j("""{"voice":{"max_recording_seconds":-5}}""")).maxRecordingSeconds)
        assertEquals(TalkConfig(), TalkConfig.from(null))
        assertEquals(60_000, TalkConfig.from(j("""{"voice":{"silence_duration":600}}""")).silenceMs)
    }

    @Test fun echoRatio() {
        assertEquals(0.75, TalkEcho.ratio("abcd", "bcde"), 1e-12)
        assertEquals(0.693069306930693, TalkEcho.ratio("This is a rather different sentence about coding.", "This is a moderately similar sentence about testing."), 1e-12)
        assertEquals(1.0, TalkEcho.ratio("", ""), 0.0)
        assertEquals(0.02973977695167286, TalkEcho.ratio("the smoke tests passed without any errors", "The deployment finished successfully. ".repeat(6).lowercase()), 1e-12)
    }

    @Test fun echoVectors() {
        val reply = "Sure, I can help with that right away."
        assertTrue(TalkEcho.isEcho(reply, reply))
        assertTrue(TalkEcho.isEcho("네 방금 네 방금도 제 답변이 그대로 다시 입력됐어요.", "네, 방금도 제 답변이 그대로 다시 입력됐어요."))
        assertFalse(TalkEcho.isEcho("actually can you also check my calendar for tomorrow", "The weather today is sunny with a light breeze from the west."))
        assertFalse(TalkEcho.isEcho("stop", "I've finished summarizing the document you shared earlier."))
        val long = "Sure, here's a summary of what we found. The build failed because of a missing dependency in the " +
            "lockfile. I've already gone ahead and regenerated it, and the tests are passing again locally. Let " +
            "me know if you'd like me to open a PR for this or if you want to review the diff first before I do anything else."
        assertTrue(TalkEcho.isEcho("Sure, here's a summary of what we found.", long))
        assertTrue(TalkEcho.isEcho("the smoke tests passed without any errors",
            "The deployment finished successfully. All three services came up healthy, and the smoke tests passed without any errors."))
        assertFalse(TalkEcho.isEcho("yes", "Yes, I can help with that -- let me pull up the details for you."))
        assertFalse(TalkEcho.isEcho("", "hello")); assertFalse(TalkEcho.isEcho("hello", "")); assertFalse(TalkEcho.isEcho("", ""))
        assertTrue(TalkEcho.isEcho("  SURE,   I can help with that   right away.  ", reply))
        val spoken = "This is a moderately similar sentence about testing."
        val transcript = "This is a rather different sentence about coding."
        assertTrue(TalkEcho.isEcho(transcript, spoken, 0.5)); assertFalse(TalkEcho.isEcho(transcript, spoken, 0.95))
        val filler = (0 until 400).joinToString(" ") { "Sentence number $it talks about item ${it * 7} in the list." }
        val big = "$filler The smoke tests passed without any errors at all today. $filler"
        val started = System.currentTimeMillis()
        assertTrue(TalkEcho.isEcho("the smoke tests passed without any errors at all today", big))
        assertFalse(TalkEcho.isEcho("please book a table for four at eight tonight", big))
        assertTrue(System.currentTimeMillis() - started < 3_000)
    }

    @Test fun speechText() {
        val cases = listOf(
            "Here is code:\n```ts\nconst x = 1\n```\nDone." to "Here is code. Done.",
            "Use `git status` after the change." to "Use git status after the change.",
            "Here is the quick takeaway: the totals remain unchanged.\n\n| Item | Value | Notes |\n| --- | ---: | --- |\n| Example A | 10 | first row |\n| Example B | 20 | second row |\n\nFull detail stays visible on screen." to
                "Here is the quick takeaway: the totals remain unchanged. Item, Value, Notes. Full detail stays visible on screen.",
            "Before the table.\n\n|   |   |\n| --- | --- |\n| a | b |\n\nAfter the table." to "Before the table. After the table.",
            "Use the summary first | keep the table on screen when it matters." to "Use the summary first | keep the table on screen when it matters.",
            "First sentence.\n\nSecond sentence." to "First sentence. Second sentence.",
            "The files are below.\nMEDIA:/Users/ivy/Documents/inference-server-shopping-list.xlsx\nBye." to "The files are below. Bye.",
            "See MEDIA:/tmp/report-2026-q3.xlsx. Then reply." to "See. Then reply.",
            "See https://example.com/a-huge-page for details" to "See for details",
            "This ~~is~~ old." to "This is old.",
            "The file is below: MEDIA:/tmp/x.py" to "The file is below.",
            "The regex list:" to "The regex list.",
            "**First sentence.**\n\nSecond sentence." to "First sentence. Second sentence.",
            "“First sentence.”\n\nSecond sentence." to "“First sentence.” Second sentence.",
            "(First sentence.)\n\nSecond sentence." to "(First sentence.) Second sentence.",
            "Main takeaway: total is unchanged.\n\nItem | Value\n--- | ---:\nExample A | 10\nExample B | 20\n\nDone." to "Main takeaway: total is unchanged. Item, Value. Done.",
            "Before the table.\n\n> | Item | Value |\n> | --- | ---: |\n> | Example A | 10 |\n> | Example B | 20 |\n\nAfter the table." to "Before the table. Item, Value. After the table.",
            "Before the table.\n\n| Item |\n| --- |\n| A |\n\nAfter the table." to "Before the table. Item. After the table.",
            "Before the table.\n\n| Item \\| detail | Value |\n| --- | --- |\n| A | 1 |\n\nAfter the table." to "Before the table. Item detail, Value. After the table.",
            "# Heading\n\n- one\n- two" to "Heading. - one - two",
            "- one thing" to "one thing",
            "[the docs](https://example.com/docs) say so" to "the docs say so",
            "Done 🎉 and 👍🏽 ok" to "Done and ok",
        )
        for ((text, spoken) in cases) assertEquals(text, spoken, SpeechText.sanitizeForSpeech(text))
        for (text in listOf("```swift\nlet a = 1\n```", "🎉🎉", "https://example.com/page", "MEDIA:/tmp/a.png", "", "   \n ", "***", "> #"))
            assertTrue(text, SpeechText.sanitizeForSpeech(text).isEmpty())
        assertTrue(SpeechText.sanitizeForSpeech("Heading | Detail\n--- | --- | ---\nA | B").contains("Heading | Detail"))
        assertTrue(SpeechText.sanitizeForSpeech("    Item | Value\n    --- | ---").contains("Item | Value"))
    }

    @Test fun sentences() {
        var cut = SpeechText.cutSentences("This is the first full sentence. And then it keeps goi", false)
        assertEquals(listOf("This is the first full sentence.") to "And then it keeps goi", cut)
        cut = SpeechText.cutSentences("e.g. it continues", false)
        assertEquals(emptyList<String>() to "e.g. it continues", cut)
        cut = SpeechText.cutSentences("First complete sentence right here. tail bit", true)
        assertEquals(listOf("First complete sentence right here.", "tail bit") to "", cut)
        cut = SpeechText.cutSentences("这是一个完整的中文句子，它的长度足够超过最小句子门槛，所以会被切分出来。 下一句", true)
        assertTrue(cut.first.size == 2 && cut.first[0].contains("。"))
        val text = "记得，叫团团。 然后我们再说第二句话，这一句要长一些才行。 "
        assertEquals(listOf("记得，叫团团。 然后我们再说第二句话，这一句要长一些才行。"), SpeechText.cutSentences(text, false).first)
        assertEquals(listOf("记得，叫团团。", "然后我们再说第二句话，这一句要长一些才行。"), SpeechText.cutSentences(text, false, 6).first)
        val buffer = SentenceBuffer()
        assertEquals(listOf("Wrap the plan in a <thinking> tag first."), buffer.append("Wrap the plan in a <thinking> tag first. "))
        assertEquals(listOf("Then the answer follows here in prose."), buffer.append("Then the answer follows here in prose. And a tail"))
        assertEquals(listOf("And a tail"), buffer.flush())
        assertTrue(buffer.flush().isEmpty())
    }

    // ---- Wire ------------------------------------------------------------------------------------------------

    @Test fun wire() {
        assertEquals("hqnative:conversation:abc", VoiceWire.leaseName(VoiceWire.Lease.CONVERSATION, "abc"))
        assertEquals("""{"active":true,"lease":"n"}""", VoiceWire.leaseBody(true, "n").toString())
        assertEquals("""{"text":"Hi \"you\""}""", VoiceWire.textFrame("Hi \"you\""))
        assertEquals("wss://h:1/api/audio/speak-stream", VoiceWire.socketUrl("https://h:1/api/audio/speak-stream"))
        assertEquals("ws://h/x", VoiceWire.socketUrl("http://h/x"))
        val start = VoiceWire.parse("""{"type":"start","sample_rate":22050,"channels":1}""")
        assertTrue(start is VoiceWire.ServerFrame.Start && start.sampleRate == 22050 && start.channels == 1)
        assertEquals(VoiceWire.ServerFrame.End, VoiceWire.parse("""{"type":"end"}"""))
        assertTrue(VoiceWire.parse("""{"type":"fallback"}""") is VoiceWire.ServerFrame.Fallback)
        assertEquals(VoiceWire.ServerFrame.Unknown, VoiceWire.parse("not json"))
        val (bytes, mime) = VoiceWire.decodeDataUrl("data:audio/mpeg;base64,AAEC")!!
        assertTrue(bytes.contentEquals(byteArrayOf(0, 1, 2)) && mime == "audio/mpeg")
        assertNull(VoiceWire.decodeDataUrl("data:audio/mpeg,plain"))
        assertTrue(VoiceWire.canPlay("audio/mpeg; codecs=x") && !VoiceWire.canPlay("audio/x-unknown"))
        assertEquals("""{"data_url":"data:audio/wav;base64,AAEC","mime_type":"audio/wav"}""", VoiceWire.transcribeBody(byteArrayOf(0, 1, 2), "audio/wav").toString())
    }
}
