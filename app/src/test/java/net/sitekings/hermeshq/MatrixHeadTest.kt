package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import net.sitekings.hermeshq.model.FaceBody
import net.sitekings.hermeshq.model.FaceEyes
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.MatrixHead
import net.sitekings.hermeshq.model.MatrixPose
import net.sitekings.hermeshq.model.MatrixSilhouette
import net.sitekings.hermeshq.settings.bots.EditHeadState
import net.sitekings.hermeshq.settings.bots.HeadRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dot-matrix head (upstream Tests/MatrixHeadTests.swift's checks for slit eyes). */
class MatrixHeadTest {
    private val grid = MatrixHead.GRID
    private fun cells() = (0 until grid).flatMap { r -> (0 until grid).map { MatrixHead.Cell(it, r) } }

    private fun pieces(set: Set<MatrixHead.Cell>): List<Set<MatrixHead.Cell>> {
        val left = set.toMutableSet()
        val out = mutableListOf<Set<MatrixHead.Cell>>()
        while (left.isNotEmpty()) {
            val start = left.first()
            val piece = mutableSetOf(start)
            val queue = ArrayDeque(listOf(start))
            left.remove(start)
            while (queue.isNotEmpty()) {
                val c = queue.removeFirst()
                for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                    val n = MatrixHead.Cell(c.col + dx, c.row + dy)
                    if (left.remove(n)) { piece += n; queue += n }
                }
            }
            out += piece
        }
        return out
    }

    @Test fun drawingsMatchTheirCounts() {
        val counts = mapOf(MatrixSilhouette.ROUND to 177, MatrixSilhouette.SQUARE to 157, MatrixSilhouette.TALL to 133,
            MatrixSilhouette.WIDE to 133, MatrixSilhouette.SHIELD to 179, MatrixSilhouette.HEART to 142)
        for ((s, n) in counts) assertEquals(s.raw, n, MatrixHead.drawing(s).sumOf { line -> line.count { it != '.' } })
        for (s in MatrixSilhouette.entries) {
            val d = MatrixHead.drawing(s)
            assertEquals(MatrixHead.DRAWN, d.size)
            assertTrue(d.all { it.length == MatrixHead.DRAWN })
            assertEquals(2, d.sumOf { line -> line.count { it == 'o' } })
        }
    }

    @Test fun ledsFollowTheDrawing() {
        val leaning = setOf(MatrixSilhouette.PEBBLE, MatrixSilhouette.CLOUD, MatrixSilhouette.LEAF)
        for (s in MatrixSilhouette.entries) {
            val body = MatrixHead.leds(s)
            fun lit(c: MatrixHead.Cell) = c.row in 0 until grid && c.col in 0 until grid && body[c.row][c.col]
            val leds = cells().filter(::lit)
            assertTrue("${s.raw} has LEDs", leds.size > 150)
            for (led in leds) {
                val around = (-1..1).flatMap { dy -> (-1..1).map { dx -> MatrixHead.Cell(led.col + dx, led.row + dy) } }.count { it != led && lit(it) }
                assertTrue("${s.raw}: lone LED at $led", around >= 2)
            }
            assertEquals("${s.raw} in pieces", 1, pieces(leds.toSet()).size)
            for (hole in pieces(cells().filterNot(::lit).toSet())) {
                assertTrue("${s.raw} has a hole", hole.any { it.col == 0 || it.row == 0 || it.col == grid - 1 || it.row == grid - 1 })
            }
            if (s !in leaning) assertTrue("${s.raw} symmetric", body.all { it.contentEquals(it.reversedArray()) })
        }
    }

    @Test fun everyFaceFitsTheLEDs() {
        val poses = (-1..0).flatMap { lift -> (-2..2).flatMap { gaze -> (0..2).map { MatrixPose(gaze, lift, it) } } } +
            listOf(MatrixPose(1, 1), MatrixPose(0, -2), MatrixPose(1, 0, wide = true))
        for (s in MatrixSilhouette.entries) {
            val body = MatrixHead.leds(s)
            fun lit(c: Int, r: Int) = r in 0 until grid && c in 0 until grid && body[r][c]
            for (pose in poses) {
                val face = MatrixHead.faceLEDs(s, pose)
                assertTrue("${s.raw} $pose has eyes", face.isNotEmpty())
                for (c in face) assertTrue("${s.raw} $pose: $c at the edge", (-1..1).all { dy -> (-1..1).all { dx -> lit(c.col + dx, c.row + dy) } })
                // Both eyes alike: two pieces of the same shape.
                val eyes = face.groupBy { it.col }.values.toList().let { cols -> if (cols.size == 2) cols else face.groupBy { it.col < 10 }.values.toList() }
                assertEquals("${s.raw} $pose eyes", 2, eyes.size)
                fun shape(p: List<MatrixHead.Cell>) = p.map { (it.col - p.minOf { c -> c.col }) to (it.row - p.minOf { c -> c.row }) }.toSet()
                assertEquals("${s.raw} $pose eyes alike", shape(eyes[0]), shape(eyes[1]))
            }
        }
    }

    @Test fun shutEyesAreShorterThanOpenOnes() {
        val open = MatrixHead.faceLEDs(MatrixSilhouette.ROUND, MatrixPose.REST).size
        val half = MatrixHead.faceLEDs(MatrixSilhouette.ROUND, MatrixPose(lids = 1)).size
        val shut = MatrixHead.faceLEDs(MatrixSilhouette.ROUND, MatrixPose(lids = 2)).size
        assertTrue("$open > $half > $shut", open > half && half > shut)
    }

    @Test fun lookingMovesTheEyesWholeLEDs() {
        val rest = MatrixHead.faceLEDs(MatrixSilhouette.SQUARE, MatrixPose.REST)
        val right = MatrixHead.faceLEDs(MatrixSilhouette.SQUARE, MatrixPose(gaze = 2))
        assertEquals(rest.map { it.copy(col = it.col + 2) }.toSet(), right)
    }

    @Test fun poseFromMotion() {
        assertEquals(MatrixPose.REST, MatrixPose.of(FaceBody(), FaceEyes()))
        assertEquals(MatrixPose(gaze = 2, lift = -1, lids = 1), MatrixPose.of(FaceBody(), FaceEyes(x = 1.2, y = -0.5, lids = 0.3)))
        assertEquals(1, MatrixPose.of(FaceBody(turn = 10.0), FaceEyes()).gaze)
        assertTrue(MatrixPose.of(FaceBody(), FaceEyes(wide = 0.5)).wide)
    }

    @Test fun storedFormsMapToOutlines() {
        assertEquals(MatrixSilhouette.TALL, MatrixSilhouette.stored("pill"))
        assertEquals(MatrixSilhouette.OCTAGON, MatrixSilhouette.stored("star"))
        assertEquals(MatrixSilhouette.LEAF, MatrixSilhouette.stored("leaf"))
        assertEquals(MatrixSilhouette.ROUND, MatrixSilhouette.stored("nonsense"))
        assertEquals("pill", MatrixSilhouette.WIDE.shapesForm)
    }

    @Test fun erfIsClose() {
        assertEquals(0.0, MatrixHead.erf(0.0), 1e-7)
        assertEquals(0.8427007929, MatrixHead.erf(1.0), 1e-6)
        assertEquals(-0.5204998778, MatrixHead.erf(-0.5), 1e-6)
    }

    @Test fun aSavedMatrixHeadIsDrawnAsOne() {
        val record = buildJsonObject {
            put("v", JsonPrimitive(6)); put("theme", JsonPrimitive("matrix")); put("color", JsonPrimitive("sky"))
            put("seed", JsonPrimitive(42)); put("form", JsonPrimitive("leaf"))
        }
        val head = Head.parse(record, "scout")!!
        val design = assertNotNullAndGet(head.matrix)
        assertEquals(MatrixSilhouette.LEAF, design.silhouette)
        assertEquals(0x2770D9L, design.color)
        assertEquals("none", head.tile)
        assertNull(Head.default("scout").matrix)
        assertTrue(MatrixHead.dots(design).any { it.hole })
    }

    private fun <T> assertNotNullAndGet(v: T?): T { assertNotNull(v); return v!! }

    @Test fun editorThemesAndRolls() {
        assertTrue("matrix" in HeadRecord.OFFERED_THEMES)
        assertTrue(EditHeadState.edits("matrix"))
        val shape = HeadRecord.defaultShapeRecord("scout").copy(form = "pill")
        val matrix = EditHeadState.themed(shape, "matrix")
        assertEquals("tall", matrix.form)
        assertEquals("none", matrix.tile)
        assertEquals("pill", EditHeadState.themed(matrix, "shape").form)
        assertEquals("dark", EditHeadState.themed(matrix, "robot").tile)
        assertEquals(HeadRecord.PICKER_SHAPE_COLORS, EditHeadState.palette(matrix))
        val rolled = HeadRecord.ideas("scout", "Scout watches the firewall", 0, "matrix")
        assertTrue(rolled.all { it.theme == "matrix" && it.form in HeadRecord.OUTLINES && it.tile == "none" && it.antenna == "none" && it.mouth == "none" })
        assertEquals("shield", rolled[0].form)
        val saved = matrix.copy(form = "pill", antenna = "bulb").forSaving
        assertEquals("tall", saved.form)
        assertEquals("none", saved.antenna)
        assertEquals("Matrix, Sky, Leaf", net.sitekings.hermeshq.settings.bots.HeadLabels.summary(matrix.copy(color = "sky", form = "leaf")))
    }
}
