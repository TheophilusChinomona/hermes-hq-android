package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.voice.TalkLoopEffect as E
import net.sitekings.hermeshq.voice.TalkLoopInput as I
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Ported from upstream Tests/Talk/TalkLoopTests.swift (3x-talk §4.2, §14.1): input sequences against effects. */
class TalkLoopTest {
    private class Harness(speaks: Boolean = true, config: TalkConfig = TalkConfig()) {
        val state = TalkLoopState(1000.0, speaks, config)
        var now = 1000.0
        val log = ArrayList<E>()
        val file = File("/tmp/take.wav")
        val other = File("/tmp/barge.wav")

        fun send(input: I, after: Double = 0.0): List<E> {
            now += after
            return TalkLoop.reduce(state, input, now).also { log += it }
        }
        fun listening() { send(I.Start); send(I.MicReady) }
        fun say(text: String): List<E> {
            send(I.TakeEnded(file, true, false, 2000))
            val effects = send(I.Transcript(text))
            send(I.TurnRunning(true))
            return effects
        }
        fun reply(text: String, pending: Boolean, id: String = "m1") = I.Reply(SpokenReply(id, text, pending))
        val ends get() = log.filterIsInstance<E.Ended>().map { it.end }
        fun count(e: E) = log.count { it == e }
    }

    @Test fun rule1Start() {
        val loop = Harness()
        assertTrue(loop.send(I.Start).isEmpty())
        assertEquals(TalkDockView.Phase.STARTING, loop.state.view("Ivy").phase)
        assertEquals(listOf(E.BeginTake), loop.send(I.MicReady))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
        assertTrue(loop.send(I.MicReady).isEmpty())
        val failed = Harness()
        failed.send(I.Start)
        assertEquals(listOf(E.Ended(TalkEnd.Stopped("Microphone failed", "Could not start microphone recording.", "-50"))),
            failed.send(I.MicFailed("Microphone failed", "Could not start microphone recording.", "-50")))
        assertTrue(failed.send(I.MicReady).isEmpty())
    }

    @Test fun rule2Listening() {
        val loop = Harness()
        loop.listening()
        assertEquals(listOf(E.Discard(loop.file), E.BeginTake), loop.send(I.TakeEnded(loop.file, false, false, 12_000)))
        assertEquals(listOf(E.Discard(loop.file), E.BeginTake), loop.send(I.TakeEnded(loop.file, false, true, 300)))
        loop.send(I.TakeEnded(loop.file, true, false, 900))
        loop.send(I.Transcript(""))
        assertEquals(listOf(E.Discard(loop.file), E.BeginTake), loop.send(I.TakeEnded(loop.file, false, true, 300)))
        assertEquals(
            listOf(E.Discard(loop.file), E.Ended(TalkEnd.Stopped("", "The microphone isn’t giving a level, so HQ can’t tell when you stop talking.", null))),
            loop.send(I.TakeEnded(loop.file, false, true, 300)),
        )
        val long = Harness()
        long.listening()
        assertEquals(listOf(E.Transcribe(long.file)), long.send(I.TakeEnded(long.file, true, true, 5000)))
    }

    @Test fun rule3Transcribing() {
        val loop = Harness()
        loop.listening()
        assertEquals(listOf(E.Transcribe(loop.file)), loop.send(I.TakeEnded(loop.file, true, false, 2000)))
        assertEquals(TalkStatus.TRANSCRIBING, loop.state.status)
        assertEquals(listOf(E.Submit("what's on my calendar", false), E.ArmBarge), loop.send(I.Transcript("  what's on my calendar \n")))
        assertTrue(loop.state.status == TalkStatus.THINKING && loop.state.view("Ivy").centerLabel == "Stop")
        val empty = Harness()
        empty.listening()
        empty.send(I.TakeEnded(empty.file, true, false, 2000))
        assertEquals(listOf(E.BeginTake), empty.send(I.Transcript("   ")))
        val stop = Harness()
        stop.listening()
        stop.send(I.TakeEnded(stop.file, true, false, 900))
        assertEquals(listOf(E.Ended(TalkEnd.Said)), stop.send(I.Transcript("Hey Hermes, stop.")))
        val sent = Harness()
        sent.listening()
        sent.send(I.TakeEnded(sent.file, true, false, 900))
        assertEquals(E.Submit("stop the deploy", false), sent.send(I.Transcript("stop the deploy")).first())
        val off = Harness(config = TalkConfig.from(Json.parseToJsonElement("""{"voice":{"stop_phrases":[]}}""")))
        off.listening()
        off.send(I.TakeEnded(off.file, true, false, 900))
        assertEquals(E.Submit("stop", false), off.send(I.Transcript("stop")).first())
    }

    @Test fun transcribeFailures() {
        val loop = Harness()
        loop.listening()
        repeat(2) {
            loop.send(I.TakeEnded(loop.file, true, false, 2000))
            assertEquals(listOf(E.Haptic(TalkHaptic.ERROR), E.BeginTake), loop.send(I.TranscribeFailed("No speech provider", "400")))
            assertEquals("Voice Transcription Failed. No speech provider", loop.state.problem)
        }
        loop.send(I.TakeEnded(loop.file, true, false, 2000))
        assertNull(loop.state.problem)
        assertEquals(listOf(E.Ended(TalkEnd.Stopped("Voice Transcription Failed", "No speech provider", "400"))),
            loop.send(I.TranscribeFailed("No speech provider", "400")))
        val recovers = Harness()
        recovers.listening()
        repeat(2) { recovers.send(I.TakeEnded(recovers.file, true, false, 2000)); recovers.send(I.TranscribeFailed("x", null)) }
        recovers.say("hello")
        recovers.send(I.TurnRunning(false))
        repeat(2) { recovers.send(I.TakeEnded(recovers.file, true, false, 2000)); recovers.send(I.TranscribeFailed("x", null)) }
        assertTrue(recovers.ends.isEmpty())
    }

    @Test fun rule4LostSpeech() {
        val loop = Harness()
        loop.listening()
        loop.send(I.Connection(false))
        assertEquals("Reconnecting…", loop.state.view("Ivy").title)
        loop.send(I.Connection(true))
        assertEquals(listOf(E.Discard(loop.file), E.BeginTake), loop.send(I.TakeEnded(loop.file, true, false, 3000)))
        assertEquals("Didn’t send what you said while reconnecting. Say it again.", loop.state.view("Ivy").hint)
        loop.send(I.TakeEnded(loop.file, true, false, 3000))
        assertFalse(loop.state.lostSpeech)
        assertEquals(E.Submit("say it again", false), loop.send(I.Transcript("say it again")).first())
        val late = Harness()
        late.listening()
        late.send(I.TakeEnded(late.file, true, false, 2000))
        late.send(I.Connection(false))
        assertEquals(listOf(E.BeginTake), late.send(I.Transcript("hello")))
        assertTrue(late.state.lostSpeech)
    }

    @Test fun rules5And6Speaking() {
        val loop = Harness()
        loop.listening()
        loop.say("what's on my calendar")
        assertTrue(loop.send(I.Reply(null)).isEmpty())
        assertEquals(listOf(E.OpenSpeech("m1"), E.FeedSpeech("Sure. ")), loop.send(loop.reply("Sure. ", true)))
        assertTrue(loop.send(loop.reply("Sure. ", true)).isEmpty())
        assertEquals(listOf(E.FeedSpeech("Sure. Your first meeting ")), loop.send(loop.reply("Sure. Your first meeting ", true)))
        loop.send(I.SpeechStarted)
        assertEquals("Ivy is speaking", loop.state.view("Ivy").title)
        assertEquals(listOf(E.FeedSpeech("Sure. Your first meeting is at nine."), E.FinishSpeech), loop.send(loop.reply("Sure. Your first meeting is at nine.", false)))
        assertTrue(loop.send(I.TurnRunning(false)).isEmpty())
        assertEquals(listOf(E.DisarmBarge, E.BeginTake), loop.send(I.SpeechFinished))
        assertEquals(1, loop.count(E.FinishSpeech))
    }

    @Test fun unspeakableAndTurnEndsFirst() {
        val loop = Harness()
        loop.listening()
        loop.send(loop.reply("An older answer.", false, "old"))
        loop.say("show me the code")
        assertTrue(loop.send(loop.reply("An older answer.", false, "old")).isEmpty())
        assertTrue(loop.send(loop.reply("```swift\nlet a = 1\n```", false, "m2")).isEmpty())
        assertEquals(listOf(E.DisarmBarge, E.BeginTake), loop.send(I.TurnRunning(false)))
        val first = Harness()
        first.listening()
        first.say("hi")
        first.send(first.reply("Hello there, how are you?", true))
        assertEquals(listOf(E.FinishSpeech), first.send(I.TurnRunning(false)))
        assertTrue(first.send(first.reply("Hello there, how are you?", false)).isEmpty())
        first.send(I.SpeechStarted)
        assertEquals(listOf(E.DisarmBarge, E.BeginTake), first.send(I.SpeechFinished))
        assertEquals(1, first.count(E.FinishSpeech))
    }

    @Test fun rule7SttOnly() {
        val loop = Harness(speaks = false)
        loop.listening()
        assertEquals(listOf(E.Submit("hello", false), E.ArmBarge), loop.say("hello"))
        assertTrue(loop.send(loop.reply("Hi! How can I help?", true)).isEmpty())
        assertEquals(listOf(E.DisarmBarge, E.BeginTake), loop.send(I.TurnRunning(false)))
        loop.say("and another thing")
        assertEquals(listOf(E.StopTurn), loop.send(I.BargeSpeech))
    }

    @Test fun rule8BargeIn() {
        val loop = Harness()
        loop.listening()
        loop.say("tell me a long story")
        loop.send(loop.reply("Once upon a time there was a small robot.", true))
        loop.send(I.SpeechStarted)
        assertEquals(listOf(E.StopSpeech, E.StopTurn), loop.send(I.BargeSpeech))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
        assertTrue(loop.send(I.SpeechFinished).isEmpty())
        assertEquals(listOf(E.Transcribe(loop.other)), loop.send(I.BargeUtterance(loop.other)))
        assertTrue(loop.send(I.Transcript("no, tomorrow")).isEmpty())
        assertTrue(loop.send(loop.reply("Once upon a time there was a small robot. It", false)).isEmpty())
        assertEquals(listOf(E.Submit("no, tomorrow", true), E.ArmBarge), loop.send(I.TurnRunning(false)))
        loop.send(I.TurnRunning(true))
        assertTrue(loop.send(loop.reply("Once upon a time there was a small robot. It", false)).isEmpty())
        assertEquals(E.OpenSpeech("m2"), loop.send(loop.reply("Tomorrow then.", true, "m2")).first())
        loop.send(I.SpeechStarted)
        loop.send(loop.reply("Tomorrow then.", false, "m2"))
        loop.send(I.TurnRunning(false))
        loop.send(I.SpeechFinished)
        assertEquals(E.Submit("thanks", false), loop.say("thanks").first())
    }

    @Test fun bargeSettlesAndEcho() {
        val loop = Harness()
        loop.listening()
        loop.say("go")
        loop.send(I.BargeSpeech)
        loop.send(I.BargeUtterance(loop.other))
        loop.send(I.Transcript("wait"))
        assertTrue(loop.send(I.Tick, 4.9).isEmpty())
        assertEquals(listOf(E.Submit("wait", true), E.ArmBarge), loop.send(I.Tick, 0.2))
        val echo = Harness()
        echo.listening()
        echo.say("how did the deploy go")
        echo.send(echo.reply("The deployment finished successfully. All three services came up healthy, and the smoke tests passed without any errors.", true))
        echo.send(I.SpeechStarted)
        echo.send(I.BargeSpeech)
        echo.send(I.BargeUtterance(echo.other))
        assertEquals(listOf(E.BeginTake), echo.send(I.Transcript("the smoke tests passed without any errors")))
        echo.send(I.TurnRunning(false))
        assertEquals(E.Submit("ok thanks", false), echo.say("ok thanks").first())
    }
}
