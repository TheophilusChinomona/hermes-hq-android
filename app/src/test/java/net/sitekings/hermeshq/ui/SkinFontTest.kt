package net.sitekings.hermeshq.ui

import androidx.compose.ui.text.font.FontFamily
import net.sitekings.hermeshq.ui.kit.HQType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A skin that names a typeface draws the app's text in it (upstream `Skin.sansFamily` / `usesMonospacedUI`). */
class SkinFontTest {
    @After fun reset() { HQFace.monospaced = false }

    @Test fun onlyCyberpunkNamesAFace() {
        assertEquals(listOf("cyberpunk"), SkinCatalog.all.filter { it.sansFamily != null }.map { it.id })
        assertTrue(SkinCatalog.resolved("cyberpunk").usesMonospacedUI)
        assertFalse(SkinCatalog.resolved("nous").usesMonospacedUI)
        assertFalse(SkinCatalog.resolved("no-such-skin").usesMonospacedUI)
    }

    @Test fun typeStylesFollowTheSkinsFace() {
        assertSame(HQFont, HQType.body.fontFamily)
        HQFace.monospaced = true
        for (style in listOf(HQType.largeTitle, HQType.headline, HQType.body, HQType.footnote, HQType.caption2)) {
            assertSame(FontFamily.Monospace, style.fontFamily)
        }
        HQFace.monospaced = false
        assertSame(HQFont, HQType.largeTitle.fontFamily)
    }
}
