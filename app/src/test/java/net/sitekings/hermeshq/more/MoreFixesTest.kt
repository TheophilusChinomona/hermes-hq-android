package net.sitekings.hermeshq.more

import net.sitekings.hermeshq.net.GatewayError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream vectors that needed the Kotlin brought in line (QuickTilesTests, NotAvailableWordsTests / PagesREST.reason). */
class MoreFixesTest {
    @Test fun addingTheSameIdTwiceKeepsOne() {
        val t = QuickTile.make(TileKind.MEMO, "same")
        assertEquals(1, QuickTileList(emptyList(), true).add(t).add(t).tiles.size)
    }

    @Test fun unreadableStoreIsEmptyAndNeverReseeded() {
        val l = QuickTileList.decode("not json")!!
        assertTrue(l.tiles.isEmpty()); assertTrue(l.seeded)
        assertTrue(QuickTileList.listToShow(l, "default" to "Demo").tiles.isEmpty())
    }

    @Test fun anActionCannotGrowPastWide() {
        val memo = QuickTile.make(TileKind.MEMO, "m")
        assertEquals(TileSize.SMALL, QuickTileList.setSize(memo, TileSize.LARGE).effectiveSize)
        assertEquals(TileSize.WIDE, QuickTileList.setSize(memo, TileSize.WIDE).effectiveSize)
    }

    @Test fun hermesWritten404KeepsItsWords() {
        val e = GatewayError("http-404", "Gateway HTTP 404", 404, """{"detail":"Session not found"}""")
        assertEquals("Session not found", MoreWire.reason(e))
        assertEquals(MoreWire.olderHermes, MoreWire.reason(GatewayError("http-404", "Gateway HTTP 404", 404, """{"detail":"Not Found"}""")))
    }
}
