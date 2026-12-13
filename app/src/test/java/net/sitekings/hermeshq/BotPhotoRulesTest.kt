package net.sitekings.hermeshq

import net.sitekings.hermeshq.model.Head
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Upstream docs/spec/3x-photoheads.md §4.1 classification (Tests/PhotoHeads/BotPictureTests.swift). */
class BotPhotoRulesTest {
    private fun png(w: Int, h: Int): ByteArray {
        val b = ByteArray(33)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b)
        b[11] = 13
        "IHDR".toByteArray().copyInto(b, 12)
        fun put(at: Int, v: Int) { b[at] = (v ushr 24).toByte(); b[at + 1] = (v ushr 16).toByte(); b[at + 2] = (v ushr 8).toByte(); b[at + 3] = v.toByte() }
        put(16, w); put(20, h)
        return b
    }

    @Test fun classify() {
        val yes: (ByteArray) -> Boolean = { true }
        assertEquals(BotPhotoRules.Verdict.NONE, BotPhotoRules.classify(false, png(10, 10), yes))
        assertEquals(BotPhotoRules.Verdict.NONE, BotPhotoRules.classify(true, null, yes))
        assertEquals(BotPhotoRules.Verdict.MIRROR, BotPhotoRules.classify(true, png(288, 288), yes))
        assertEquals(BotPhotoRules.Verdict.BACKFILL, BotPhotoRules.classify(true, png(160, 160), yes))
        assertEquals(BotPhotoRules.Verdict.PHOTO, BotPhotoRules.classify(true, png(512, 512), yes))
        assertEquals(BotPhotoRules.Verdict.UNREADABLE, BotPhotoRules.classify(true, png(512, 512)) { false })
        assertEquals(288 to 160, BotPhotoRules.pngSize(png(288, 160)))
        assertNull(BotPhotoRules.pngSize(byteArrayOf(1, 2, 3)))
    }

    @Test fun onlyABotsHeadWearsItsPhoto() {
        assertNull(Head.default("default").photo)
    }
}
