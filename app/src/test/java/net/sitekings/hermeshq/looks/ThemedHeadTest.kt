package net.sitekings.hermeshq.looks

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.bots.EditHeadState
import net.sitekings.hermeshq.settings.bots.HeadLabels
import net.sitekings.hermeshq.settings.bots.HeadRecord
import net.sitekings.hermeshq.ui.heads.SvgMini
import net.sitekings.hermeshq.ui.heads.ThemeHeadSvg
import net.sitekings.hermeshq.ui.heads.ThemedPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Robot, Dots, Orb, Pixel and Emoji heads: their markup, its drawing, and Edit Head's theme rules. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ThemedHeadTest {
    private fun record(json: String) = HeadRecord.parse(Json.parseToJsonElement(json))!!

    @Test fun javaScriptNumbers() {
        assertEquals("3", ThemeHeadSvg.js(3.0))
        assertEquals("-0.5", ThemeHeadSvg.js(-0.5))
        assertEquals("12.3", ThemeHeadSvg.js(12.3))
        assertEquals("-2", ThemeHeadSvg.n(-2.5))
        assertEquals("3", ThemeHeadSvg.n(2.5))
        assertEquals(1.3, ThemeHeadSvg.n1(1.26), 1e-9)
    }

    @Test fun transformListsComposeInOrder() {
        val m = SvgMini.transform("translate(10 20) scale(2)")
        val p = floatArrayOf(1f, 1f)
        m.mapPoints(p)
        assertEquals(12f, p[0], 1e-4f)
        assertEquals(22f, p[1], 1e-4f)
        assertEquals(listOf(-1.0, 2.5, -3.0), SvgMini.numbers("-1,2.5-3"))
        assertEquals(0xFF0A0A0A.toInt(), SvgMini.color("#0A0A0A"))
        assertEquals(0xFFFFFFFF.toInt(), SvgMini.color("#FFF"))
        assertNull(SvgMini.color("url(#x)"))
    }

    @Test fun everyThemeMarkupParsesAndDraws() {
        for (theme in ThemeHeadSvg.DRAWN_THEMES) {
            val head = HeadRecord.roll({ 0.37 }, theme).copy(theme = theme, tile = "dark", glyph = "OT")
            val svg = ThemeHeadSvg.svg(head, plain = true)
            assertTrue(svg, svg.contains("data-theme=\"$theme\""))
            val root = SvgMini.parse(svg)
            assertNotNull("$theme parses", root)
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            SvgMini.draw(root!!, Canvas(bitmap), 64f)
            assertTrue("$theme draws its frame", (bitmap.getPixel(32, 2) ushr 24) > 0)
        }
    }

    @Test fun robotPartsSplitIntoGroundBodyAndFace() {
        val pictures = ThemedPictures.of(HeadRecord(theme = "robot", color = "teal", seed = 7), 96, compact = false)!!
        assertNotNull(pictures.face)
        assertTrue(pictures.faceBox.width() > 0)
        assertTrue(pictures.restLook > 0)
        assertEquals(96, pictures.moving.width)
    }

    @Test fun parsedThemesDrawThemselves() {
        val robot = Head.parse(Json.parseToJsonElement("""{"theme":"robot","shape":"cat","color":"sky","seed":42,"v":6}""") as JsonObject, "otto")!!
        assertEquals("robot", robot.themed?.theme)
        assertEquals("dark", robot.tile)
        val matrix = Head.parse(Json.parseToJsonElement("""{"theme":"matrix","form":"round","color":"mint","v":6}""") as JsonObject, "otto")!!
        assertEquals("matrix", matrix.themed?.theme)
        assertEquals("none", matrix.tile)
        assertNotNull(matrix.matrix)
        assertNull(record("""{"theme":"shape","form":"star","v":6}""").head.themed)
    }

    @Test fun plainKeepsOnlyNormalEyes() {
        val dots = record("""{"theme":"dots","face":"happy","mouth":"smile","blush":true,"v":6}""").plain
        assertEquals("pill", dots.face)
        assertEquals("none", dots.mouth)
        assertFalse(dots.blush)
        assertEquals("visor", record("""{"theme":"robot","face":"wink","v":6}""").plain.face)
    }

    @Test fun editHeadThemeRules() {
        val shape = HeadRecord.defaultShapeRecord("ivy")
        val robot = EditHeadState.themed(shape, "robot")
        assertEquals("robot", robot.theme)
        assertEquals("dark", robot.tile)
        assertEquals("none", EditHeadState.themed(robot.copy(tile = "light"), "shape").tile)
        assertEquals("light", EditHeadState.themed(robot.copy(tile = "light"), "orb").tile)

        val opened = record("""{"theme":"orb","color":"lilac","seed":9,"v":6}""")
        assertEquals("orb", EditHeadState.startOf(opened, "ivy").theme)
        assertEquals("matrix", EditHeadState.startOf(record("""{"theme":"matrix","v":6}"""), "ivy").theme)
        assertEquals("shape", EditHeadState.startOf(record("""{"theme":"persona","v":6}"""), "ivy").theme)

        assertEquals(HeadRecord.PICKER_SHAPE_COLORS, EditHeadState.palette(shape))
        assertEquals(HeadRecord.PICKER_THEME_COLORS + "slate", EditHeadState.palette(robot.copy(color = "slate")))
        assertEquals("Robot, Sky, Cat", HeadLabels.summary(HeadRecord(theme = "robot", color = "sky", shape = "cat")))
        assertEquals("Dots, Mint, Voice", HeadLabels.summary(HeadRecord(theme = "dots", color = "mint", pattern = "wave")))
    }

    @Test fun matrixHeadsDrawTheirLEDs() {
        val head = record("""{"theme":"matrix","form":"heart","color":"pink","v":6}""").head
        val design = head.matrix!!
        for (dark in listOf(false, true)) {
            val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            net.sitekings.hermeshq.ui.heads.MatrixDraw.draw(Canvas(bitmap), design, 120f, 60f, dark)
            // The middle of the heart is lit; its top corner between the lobes is not (beyond the glow).
            assertTrue((bitmap.getPixel(63, 63) ushr 24) == 0xFF || (bitmap.getPixel(57, 63) ushr 24) == 0xFF)
            assertEquals(0, bitmap.getPixel(1, 118) ushr 24)
            val acting = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            val effect = net.sitekings.hermeshq.ui.heads.MatrixDraw.effect(net.sitekings.hermeshq.model.BotMood.THINKING, design, 0.4)
            net.sitekings.hermeshq.ui.heads.MatrixDraw.draw(Canvas(acting), design, 120f, 60f, dark, effect = effect)
            assertFalse(acting.sameAs(bitmap))
        }
    }

    @Test fun glyphTextIsEscaped() {
        assertEquals("A&#38;B&#60;", ThemeHeadSvg.escapeText("A&B<"))
        val svg = ThemeHeadSvg.svg(HeadRecord(theme = "glyph", glyph = "W", tile = "light"))
        assertTrue(svg.contains(">W</text>"))
        assertNotNull(SvgMini.parse(svg))
    }
}
