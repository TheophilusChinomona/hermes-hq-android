package net.sitekings.hermeshq.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from upstream Tests/Voice/MemoPolicyTextTests.swift (A-U2 MemoPolicy, A-U3 MemoText). */
class MemoPolicyTextTest {
    @Test fun finishTable() {
        assertEquals(MemoPolicy.Finish.AWAIT, MemoPolicy.finish(MemoStopReason.LIMIT, 0.2))
        assertEquals(MemoPolicy.Finish.AWAIT, MemoPolicy.finish(MemoStopReason.LIMIT, 600.0))
        assertEquals(MemoPolicy.Finish.DISCARD, MemoPolicy.finish(MemoStopReason.CANCEL, 30.0))
        for (r in listOf(MemoStopReason.INTERRUPTED, MemoStopReason.ROUTE_LOST, MemoStopReason.RESET, MemoStopReason.BACKGROUND, MemoStopReason.ERROR)) {
            assertEquals(MemoPolicy.Finish.DRAFT, MemoPolicy.finish(r, 1.0))
            assertEquals(MemoPolicy.Finish.DRAFT, MemoPolicy.finish(r, 12.0))
            assertEquals(MemoPolicy.Finish.DISCARD, MemoPolicy.finish(r, 0.99))
        }
    }

    @Test fun retryOnlyForTheSameLiveTake() {
        assertTrue(MemoPolicy.mayRetry(true, false, true, false))
        assertFalse(MemoPolicy.mayRetry(false, false, true, false))
        assertFalse(MemoPolicy.mayRetry(true, true, true, false))
        assertFalse(MemoPolicy.mayRetry(true, false, false, false))
        assertFalse(MemoPolicy.mayRetry(true, false, true, true))
    }

    @Test fun levels() {
        assertEquals(0.0, MemoPolicy.level(-50.0), 0.0)
        assertEquals(0.0, MemoPolicy.level(-160.0), 0.0)
        assertEquals(1.0, MemoPolicy.level(0.0), 0.0)
        assertEquals(1.0, MemoPolicy.level(3.0), 0.0)
        assertEquals(0.5, MemoPolicy.level(-25.0), 0.0)
    }

    @Test fun peaksStretchAndKeepEachStretchsLoudest() {
        val three = MemoPolicy.peaks(listOf(0.1, 0.5, 0.25), 48)
        assertEquals(48, three.size)
        assertEquals(0.1, three.first(), 0.0)
        assertEquals(0.5, three[16], 0.0)
        assertEquals(0.25, three.last(), 0.0)
        assertEquals(setOf(0.1, 0.5, 0.25), three.toSet())
        val many = (0 until 480).map { (it % 10) / 9.0 }
        val bars = MemoPolicy.peaks(many)
        assertEquals(48, bars.size)
        assertTrue(bars.all { it == 1.0 })
        assertEquals(0.123, MemoPolicy.peaks(listOf(0.12345)).first(), 0.0)
        assertEquals(List(48) { 0.0 }, MemoPolicy.peaks(emptyList()))
    }

    @Test fun limitSeconds() {
        assertEquals(600.0, MemoPolicy.limitSeconds(32 * 1024 * 1024), 0.0)
        assertEquals(600.0, MemoPolicy.limitSeconds(), 0.0)
        assertEquals(83.0, MemoPolicy.limitSeconds(512 * 1024), 0.0)
        assertTrue(MemoPolicy.limitSeconds(60_000) < MemoPolicy.MINIMUM_LIMIT)
    }

    @Test fun lengthsRoundDownTotalsRound() {
        assertEquals("0:04", MemoPolicy.length(4.69))
        assertEquals("1:30", MemoPolicy.length(90.0))
        assertEquals("10:00", MemoPolicy.length(600.0))
        assertEquals("0:00", MemoPolicy.length(-3.0))
        assertEquals("0:00", MemoPolicy.length(Double.NaN))
        assertEquals("0:02", MemoPolicy.total(1.9))
        assertEquals("0:01", MemoPolicy.total(1.49))
        assertEquals("1:00", MemoPolicy.total(59.6))
        assertEquals("0:00", MemoPolicy.total(Double.NaN))
        assertEquals("0:01", MemoPolicy.length(1.9))
    }

    private val gateway = "/Users/owner/.hermes/profiles/ivy/attachments/voice-memo-2.m4a"

    @Test fun storedRoundTrip() {
        val text = MemoText.reference(gateway, MemoText.Said.Text("Pick up milk on the way home."))
        assertEquals("MEDIA:\"$gateway\"\n\nVoice memo transcript: Pick up milk on the way home.", text)
        val memo = VoiceMemo.parse(text)!!
        assertEquals(gateway, memo.path)
        assertEquals(VoiceMemo.Transcript.Text("Pick up milk on the way home."), memo.transcript)
        assertTrue(memo.rest.isEmpty())
        assertEquals("Voice Memo", memo.title)
    }

    @Test fun optimisticFailedOffEmptyAndTyped() {
        val local = "/data/user/0/app/files/memos/abc/1/voice-memo.m4a"
        val optimistic = VoiceMemo.parse(MemoText.optimistic(local, typed = ""))!!
        assertEquals(local, optimistic.path)
        assertEquals(VoiceMemo.Transcript.Pending, optimistic.transcript)
        assertEquals("and this", VoiceMemo.parse(MemoText.optimistic(local, typed = "  and this  "))!!.rest)
        val withWords = VoiceMemo.parse(MemoText.optimistic(local, "  Check the build logs  ", "please"))!!
        assertEquals(VoiceMemo.Transcript.Text("Check the build logs"), withWords.transcript)
        assertEquals("please", withWords.rest)
        assertEquals("Check the build logs", MemoBubbleWords.make(withWords, pending = true, failed = false).text)
        val blank = VoiceMemo.parse(MemoText.optimistic(local, "   \n ", ""))!!
        assertEquals(VoiceMemo.Transcript.Pending, blank.transcript)
        assertEquals("Transcribing…", MemoBubbleWords.make(blank, pending = true, failed = false).text)
        assertEquals(VoiceMemo.Transcript.Failed, VoiceMemo.parse(MemoText.reference(gateway, MemoText.Said.Failed))!!.transcript)
        assertEquals(VoiceMemo.Transcript.Off, VoiceMemo.parse(MemoText.reference(gateway, MemoText.Said.Off))!!.transcript)
        val empty = MemoText.reference(gateway, MemoText.Said.Empty)
        assertTrue(empty.endsWith("Voice memo transcript: (No speech detected)"))
        assertEquals(VoiceMemo.Transcript.Text("(No speech detected)"), VoiceMemo.parse(empty)!!.transcript)
        assertTrue(MemoText.reference(gateway, MemoText.Said.Text("   ")).endsWith("(No speech detected)"))
        val both = VoiceMemo.parse(MemoText.prompt(MemoText.reference(gateway, MemoText.Said.Text("Hello.")), "See you at six"))!!
        assertEquals(VoiceMemo.Transcript.Text("Hello."), both.transcript)
        assertEquals("See you at six", both.rest)
        assertEquals("R", MemoText.prompt("R", ""))
    }

    @Test fun missingTranscriptsAreNotReused() {
        assertTrue(MemoText.transcriptMissing(MemoText.reference(gateway, MemoText.Said.Off)))
        assertTrue(MemoText.transcriptMissing(MemoText.reference(gateway, MemoText.Said.Failed)))
        assertFalse(MemoText.transcriptMissing(MemoText.reference(gateway, MemoText.Said.Text("Hi"))))
        assertFalse(MemoText.transcriptMissing(MemoText.reference(gateway, MemoText.Said.Empty)))
    }

    @Test fun gatewayMemoPath() {
        assertEquals("/a/voice-memo.m4a", MemoText.gatewayMemoPath("/a/voice-memo.m4a"))
        assertEquals("C:\\x\\voice-memo.wav", MemoText.gatewayMemoPath("C:\\x\\voice-memo.wav"))
        assertEquals("C:/x/voice-memo.wav", MemoText.gatewayMemoPath("C:/x/voice-memo.wav"))
        assertNull(MemoText.gatewayMemoPath("/a/voi\"ce.m4a"))
        assertNull(MemoText.gatewayMemoPath("/a/voice\nmemo.m4a"))
        assertNull(MemoText.gatewayMemoPath("a/voice-memo.m4a"))
        assertNull(MemoText.gatewayMemoPath("/a\\b/voice-memo.m4a"))
        assertNull(MemoText.gatewayMemoPath("/a/notes.txt"))
        assertNull(MemoText.gatewayMemoPath(null))
    }

    @Test fun bubbleWords() {
        val stored = VoiceMemo.parse(MemoText.reference(gateway, MemoText.Said.Off))!!
        assertEquals("No transcript: speech-to-text is off on your gateway.", MemoBubbleWords.make(stored, false, false).text)
        val pending = VoiceMemo.parse("MEDIA:\"$gateway\"")
        assertNotNull(pending)
        assertEquals("Transcribing…", MemoBubbleWords.make(pending!!, true, false).text)
        assertEquals("No transcript", MemoBubbleWords.make(pending, false, false).text)
        assertEquals("Transcription unavailable. Check the memo’s delivery status.", MemoBubbleWords.make(pending, true, true).text)
        assertEquals("No transcript", MemoBubbleWords.make(VoiceMemo.parse(MemoText.reference(gateway, MemoText.Said.Failed))!!, false, false).text)
    }
}
