package net.sitekings.hermeshq.looks

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import net.sitekings.hermeshq.settings.AppearancePrefs
import net.sitekings.hermeshq.settings.BotChatsStyle
import net.sitekings.hermeshq.settings.ListDensity
import net.sitekings.hermeshq.ui.SkinCatalog
import net.sitekings.hermeshq.ui.WorkingArc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Appearance: skins, UI Scale, density, Chats Under Bots, Working Ring and Reset Appearance. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppearanceLookTest {
    @Test fun scaleSnapsToPresets() {
        assertEquals(100, AppearancePrefs.cleanScale(100))
        assertEquals(90, AppearancePrefs.cleanScale(50))
        assertEquals(125, AppearancePrefs.cleanScale(124))
        assertEquals(150, AppearancePrefs.cleanScale(400))
    }

    @Test fun storedWordsParseWithDefaults() {
        assertEquals(ListDensity.COMPACT, ListDensity.from("compact"))
        assertEquals(ListDensity.STANDARD, ListDensity.from("bogus"))
        assertEquals(34f, ListDensity.COMPACT.pick(50f, 34f))
        assertEquals(BotChatsStyle.BRANCH, BotChatsStyle.from(null))
        BotChatsStyle.entries.forEach { assertEquals(it, BotChatsStyle.from(it.raw)) }
        assertFalse(BotChatsStyle.NONE.marksRows)
        assertTrue(BotChatsStyle.RAIL.marksRows)
    }

    @Test fun prefsPersistAndResetKeepsChatsUnderStyle() {
        val looks = AppearancePrefs.get(ApplicationProvider.getApplicationContext())
        val other = SkinCatalog.all.first { it.id != SkinCatalog.DEFAULT_ID }.id
        looks.setSkin(other)
        looks.setUiScale(126)
        looks.setDensity(ListDensity.COMPACT)
        looks.setWorkingRing(true)
        looks.setChatsUnderStyle(BotChatsStyle.QUILL)
        assertEquals(other, looks.skin.value)
        assertEquals(125, looks.uiScale.value)
        looks.reload()
        assertEquals(ListDensity.COMPACT, looks.density.value)
        assertTrue(looks.workingRing.value)

        looks.resetAppearance()
        assertEquals(SkinCatalog.DEFAULT_ID, looks.skin.value)
        assertEquals(100, looks.uiScale.value)
        assertEquals(ListDensity.STANDARD, looks.density.value)
        assertFalse(looks.workingRing.value)
        assertEquals(BotChatsStyle.QUILL, looks.chatsUnderStyle.value)
        looks.setSkin("no-such-skin")
        assertEquals(SkinCatalog.DEFAULT_ID, looks.skin.value)
    }

    @Test fun skinsResolveAndMapToSchemes() {
        assertEquals(SkinCatalog.DEFAULT_ID, SkinCatalog.resolved(null).id)
        assertEquals(SkinCatalog.all.size, SkinCatalog.all.map { it.id }.toSet().size)
        val nous = lightColorScheme()
        assertEquals(nous, SkinCatalog.scheme(SkinCatalog.resolved(SkinCatalog.DEFAULT_ID), false, nous))
        val skin = SkinCatalog.all.first { it.id != SkinCatalog.DEFAULT_ID }
        val scheme = SkinCatalog.scheme(skin, false, nous)
        assertEquals(Color(skin.light.background), scheme.background)
        SkinCatalog.all.filter { it.hasOneLook }.forEach { s ->
            assertEquals(s.light.rendersDark, s.drawsDark(false))
            assertEquals(s.light.rendersDark, s.drawsDark(true))
            assertTrue(s.onlyModeTag == "Dark Only" || s.onlyModeTag == "Light Only")
        }
    }

    @Test fun workingArcGeometry() {
        val (a, b) = WorkingArc.ends(Offset.Zero, Size(100f, 40f))
        assertEquals(50f, (a.x + b.x) / 2, 0.01f)
        assertEquals(20f, (a.y + b.y) / 2, 0.01f)
        assertTrue(b.x > a.x)
        assertEquals(Offset(-30f, -12f), WorkingArc.travelOrigin(Size(100f, 40f), 0f))
        assertEquals(Offset(-150f, -60f), WorkingArc.travelOrigin(Size(100f, 40f), 1f))
        val stops = WorkingArc.stops(Color.White)
        assertEquals(0f, stops.first().first)
        assertEquals(1f, stops.last().first)
        assertNotEquals(0f, stops[2].second.alpha)
    }
}
