package net.sitekings.hermeshq

import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.FaceBody
import net.sitekings.hermeshq.model.FaceDice
import net.sitekings.hermeshq.model.FaceEase
import net.sitekings.hermeshq.model.FaceEyes
import net.sitekings.hermeshq.model.FaceJelly
import net.sitekings.hermeshq.model.FaceLoop
import net.sitekings.hermeshq.model.FaceRoutines
import net.sitekings.hermeshq.model.FaceSample
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.heads.HeadMotionData
import net.sitekings.hermeshq.ui.heads.headMotionPhase
import net.sitekings.hermeshq.ui.heads.headMotionSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The acts' vectors from upstream Tests/BotMoodTests.swift ("The acts"), less the 3D cushion's (FaceSolid isn't ported). */
class FaceMotionTest {
    private val moods = BotMood.entries

    /** Two poses alike (a whole turn is no turn). */
    private fun alike(a: FaceBody, b: FaceBody): Boolean {
        fun angle(x: Double, y: Double): Boolean {
            val d = (x - y) % 360
            return abs(d) < 0.01 || abs(abs(d) - 360) < 0.01
        }
        return abs(a.x - b.x) < 0.001 && abs(a.y - b.y) < 0.001 && abs(a.squash - b.squash) < 0.001 &&
            angle(a.roll, b.roll) && angle(a.turn, b.turn) && angle(a.tip, b.tip)
    }

    private fun alike(a: FaceEyes, b: FaceEyes) = abs(a.x - b.x) < 0.001 && abs(a.y - b.y) < 0.001 && abs(a.lids - b.lids) < 0.001 &&
        abs(a.wide - b.wide) < 0.001 && abs(a.tilt - b.tilt) < 0.001

    /** Each of a mood's routines starts and ends on the mood's own pose; a once-only mood's go from standing to standing. */
    @Test fun routinesJoinUp() {
        for (mood in moods) for (facing in listOf(-1, 1)) {
            val clips = FaceRoutines.clips(mood, facing)
            assertTrue(clips.isNotEmpty())
            val homeBody = if (mood.once) FaceBody.REST else clips[0].firstBody
            val homeEyes = if (mood.once) FaceEyes.REST else clips[0].firstEyes
            clips.forEachIndexed { index, clip ->
                val label = "$mood facing $facing, routine $index"
                assertTrue("$label is ${clip.length} s", clip.length >= 1.5)
                assertTrue("$label starts elsewhere", alike(clip.firstBody, homeBody) && alike(clip.firstEyes, homeEyes))
                assertTrue("$label ends elsewhere", alike(clip.lastBody, homeBody) && alike(clip.lastEyes, homeEyes))
                assertTrue(label, clip.body.zipWithNext().all { (a, b) -> a.at <= b.at })
                assertTrue(label, clip.marks.all { it >= 0 && it < clip.length })
                if (mood.once) assertEquals(label, mood.length, clip.length, 0.001)
            }
        }
        // Writing's lines and browsing's pointer run beside the routines, so every routine is as long as they are.
        assertTrue(FaceRoutines.clips(BotMood.WRITING, 1).all { abs(it.length - (2 * FaceRoutines.LINE_LENGTH + FaceRoutines.TYPING_PAUSE)) < 0.001 })
        assertTrue(FaceRoutines.clips(BotMood.BROWSING, 1).all { abs(it.length - FaceRoutines.STOPS.size * FaceRoutines.STOP_LENGTH) < 0.001 })
    }

    /** A face plays a mood's routines in its own order, never one twice running, the same order for the same seed. */
    @Test fun loopsShuffle() {
        for (mood in moods) {
            for (seed in listOf(1L, 7L, 4242L, 99_999L)) {
                val loop = FaceLoop(mood, 1, seed)
                val again = FaceLoop(mood, 1, seed)
                assertEquals(loop.clips.map { it.body }, again.clips.map { it.body })
                assertEquals(loop.clips.sumOf { it.length }, loop.period, 0.001)
                if (mood.once) {
                    assertEquals(1, loop.clips.size)
                } else {
                    assertEquals(2 * FaceRoutines.clips(mood, 1).size, loop.clips.size)
                    val next = loop.clips.drop(1) + loop.clips[0]
                    if (loop.clips.size > 2) {
                        assertTrue("$mood, seed $seed", loop.clips.zip(next).all { (a, b) -> a.body != b.body || a.eyes != b.eyes })
                    }
                }
                val samples = loop.samples()
                assertEquals(0.0, samples.first().at, 0.0)
                assertEquals(loop.period, samples.last().at, 0.001)
                assertTrue("$mood: a gap", samples.zipWithNext().all { (a, b) -> b.at > a.at && b.at - a.at < 0.05 })
            }
            val loop = FaceLoop(mood, 1, 3)
            assertEquals(loop.pose(loop.period - 0.5).first.x, loop.pose(-0.5).first.x, 0.001)
        }
    }

    /** Eases go where they're told and the springy one runs past it on the way. */
    @Test fun easesLandAndOvershoot() {
        for (ease in listOf(FaceEase.LINEAR, FaceEase.GLIDE, FaceEase.SPRING, FaceEase.DROP, FaceEase.RISE)) {
            assertEquals(0.0, ease(0.0), 0.001)
            assertEquals(1.0, ease(1.0), 0.001)
        }
        assertTrue((0..20).maxOf { FaceEase.SPRING(it / 20.0) } > 1.05)
        assertEquals(0.3, FaceEase.LINEAR(0.3), 0.001)
    }

    /** The body acts: replying nods, messaging turns to its side, done jumps, failed shakes, searching looks both ways. */
    @Test fun routinesMoveTheBody() {
        fun bodies(mood: BotMood, facing: Int = 1) = FaceRoutines.clips(mood, facing).flatMap { c -> c.body.map { it.value } }
        assertTrue(FaceRoutines.clips(BotMood.REPLYING, 1).any { c -> c.marks.size >= 3 && c.body.any { it.value.tip > 5 } })
        assertTrue(bodies(BotMood.MESSAGING).any { it.turn > 15 })
        assertTrue(bodies(BotMood.MESSAGING, -1).any { it.turn < -15 })
        assertTrue(FaceRoutines.clips(BotMood.DONE, 1).all { c -> c.body.any { it.value.y < -0.1 } })
        assertTrue(FaceRoutines.clips(BotMood.DONE, 1).any { c -> c.body.any { abs(it.value.roll) >= 359 } })
        assertTrue(FaceRoutines.clips(BotMood.DONE, 1).any { c -> c.body.any { abs(it.value.turn) >= 359 } })
        assertTrue(bodies(BotMood.FAILED).any { it.x < 0 } && bodies(BotMood.FAILED).any { it.x > 0 })
        assertTrue(bodies(BotMood.SEARCHING).any { it.turn > 15 } && bodies(BotMood.SEARCHING).any { it.turn < -15 })
        assertTrue("making looks up at it", FaceRoutines.clips(BotMood.MAKING, 1).all { it.firstEyes.y < -0.35 })
    }

    /** A soft body wobbles on after the body moves, within bounds; a loop's wobble runs round seamlessly. */
    @Test fun softBodiesWobbleOn() {
        for (mood in moods) {
            val loop = FaceLoop(mood, 1, 7)
            val samples = loop.softSamples(mood.once)
            val wobble = FaceJelly.follow(samples, loop.period, mood.once)
            assertEquals(samples.size, wobble.size)
            assertTrue(wobble.all { it.squash >= -0.16 && it.squash <= 0.2 && abs(it.lean) <= 0.14 })
            assertTrue("$mood barely wobbles", wobble.any { abs(it.squash) > 0.02 || abs(it.lean) > 0.02 })
            val first = wobble.first()
            val last = wobble.last()
            if (mood.once) {
                assertTrue(first == FaceJelly.REST && last == FaceJelly.REST)
            } else {
                assertTrue("$mood jumps as it loops", abs(first.squash - last.squash) < 0.01 && abs(first.lean - last.lean) < 0.01)
            }
        }
    }

    @Test fun aLandingSquashesTheJelly() {
        val loop = FaceLoop(BotMood.DONE, 1, 1)
        val samples = loop.softSamples(true)
        val wobble = FaceJelly.follow(samples, loop.period, true)
        val pairs = samples.zip(wobble)
        assertTrue((pairs.filter { it.first.at > 0.45 && it.first.at < 0.72 }.minOfOrNull { it.second.squash } ?: 0.0) < -0.03)
        assertTrue((samples.filter { it.at > 0.6 && it.at < 0.95 }.maxOfOrNull { it.body.squash } ?: 0.0) > 0.03)
        assertTrue(pairs.filter { it.first.at > 1.0 }.all { abs(it.second.squash) < 0.02 && abs(it.second.lean) < 0.05 })
    }

    private val channels: List<Pair<String, (FaceSample) -> Double>> = listOf(
        "x" to { s -> s.body.x * 100 }, "y" to { s -> s.body.y * 100 }, "roll" to { s -> s.body.roll }, "turn" to { s -> s.body.turn },
        "tip" to { s -> s.body.tip }, "squash" to { s -> s.body.squash * 100 }, "look x" to { s -> s.eyes.x * 10 }, "look y" to { s -> s.eyes.y * 10 },
    )

    /** A soft body follows its routine on springs: no move starts or stops dead, and a loop runs round without a jump. */
    @Test fun softBodiesMoveSmoothly() {
        for (mood in moods) {
            val loop = FaceLoop(mood, 1, 3)
            val raw = loop.samples(60.0)
            val soft = loop.softSamples(mood.once)
            assertTrue(raw.size == soft.size && raw.zip(soft).all { (a, b) -> a.at == b.at && a.eyes.lids == b.eyes.lids })
            for ((name, value) in channels) {
                fun jolt(s: List<FaceSample>): Double {
                    val v = s.map(value)
                    return (1 until v.size - 2).maxOf { abs(v[it + 2] - 3 * v[it + 1] + 3 * v[it] - v[it - 1]) }
                }
                val before = jolt(raw)
                val after = jolt(soft)
                if (before > 0.03) assertTrue("$mood $name: $after vs $before", after < before * 0.6)
                val first = value(soft.first())
                val last = value(soft.last())
                if (mood.once) assertEquals(value(raw[0]), first, 1e-9)
                else assertTrue("$mood $name jumps as it loops", abs(first - last) % 360 < 0.05)
            }
        }
    }

    /** The eyes lead the head: while it swings round they're further round than the routine has them. */
    @Test fun eyesLeadTheHead() {
        for (mood in listOf(BotMood.SEARCHING, BotMood.MESSAGING, BotMood.THINKING, BotMood.FAILED)) {
            val loop = FaceLoop(mood, 1, 5)
            val raw = loop.samples(60.0)
            val soft = loop.softSamples(mood.once)
            val ahead = ArrayList<Double>()
            for (i in 1 until soft.size - 1) {
                val speed = (soft[i + 1].body.turn - soft[i - 1].body.turn) / (soft[i + 1].at - soft[i - 1].at)
                if (abs(speed) > 40) ahead.add((soft[i].eyes.x - raw[i].eyes.x) * (if (speed > 0) 1 else -1))
            }
            assertTrue("$mood: ${ahead.average()}", ahead.isNotEmpty() && ahead.average() > 0.02)
            val settled = (12 until soft.size).filter { i ->
                abs(soft[i].body.turn - raw[i].body.turn) < 0.2 && abs(soft[i].body.tip - raw[i].body.tip) < 0.2 &&
                    abs(raw[i].eyes.x - raw[i - 12].eyes.x) < 1e-9 && abs(raw[i].eyes.y - raw[i - 12].eyes.y) < 1e-9
            }
            assertTrue(settled.all { abs(soft[it].eyes.x - raw[it].eyes.x) < 0.12 })
        }
    }

    /** Every looping mood closes bit-exact across its loop wrap on body, eye and jelly channels, with no worse a seam jerk. */
    @Test fun loopingMoodsWrapSmoothly() {
        val all: List<Triple<String, Boolean, (FaceSample) -> Double>> = listOf(
            Triple("x", false) { s -> s.body.x * 100 }, Triple("y", false) { s -> s.body.y * 100 },
            Triple("roll", true) { s -> s.body.roll }, Triple("turn", true) { s -> s.body.turn }, Triple("tip", true) { s -> s.body.tip },
            Triple("squash", false) { s -> s.body.squash * 100 },
            Triple("ex", false) { s -> s.eyes.x * 10 }, Triple("ey", false) { s -> s.eyes.y * 10 },
            Triple("lids", false) { s -> s.eyes.lids * 10 }, Triple("wide", false) { s -> s.eyes.wide * 10 }, Triple("tilt", false) { s -> s.eyes.tilt * 10 },
        )
        for (mood in moods.filter { !it.once }) for (seed in listOf(1L, 3L, 7L, 42L)) {
            val loop = FaceLoop(mood, 1, seed)
            val soft = loop.softSamples(false)
            val wobble = FaceJelly.follow(soft, loop.period, false)
            val n = soft.size
            assertTrue(soft[0].at == 0.0 && soft[n - 1].at == loop.period)
            for ((name, isAngle, get) in all) {
                val v = soft.map(get)
                fun diff(a: Double, b: Double) = if (isAngle) FaceBody.shortestAngleDelta(b, a) else a - b
                assertTrue("$mood seed $seed $name position seam", abs(diff(v[n - 1], v[0])) < 1e-9)
                if (name == "lids" || n < 6) continue
                val interior = (1 until n - 3).maxOf { i ->
                    val d0 = diff(v[i], v[i - 1]); val d1 = diff(v[i + 1], v[i]); val d2 = diff(v[i + 2], v[i + 1])
                    abs((d2 - d1) - (d1 - d0))
                }
                val dm1 = diff(v[n - 1], v[n - 2]); val d0 = diff(v[1], v[0]); val d1 = diff(v[2], v[1]); val dm2 = diff(v[n - 2], v[n - 3])
                val seam = max(abs((d0 - dm1) - (dm1 - dm2)), abs((d1 - d0) - (d0 - dm1)))
                val budget = max(interior * 1.35, 0.02)
                assertTrue("$mood seed $seed $name: seam jerk $seam > $budget", seam <= budget)
            }
            assertEquals("$mood seed $seed jelly wrap", wobble[0], wobble[n - 1])
            for (values in listOf(wobble.map { it.squash }, wobble.map { it.lean })) {
                var inner = 0.0
                for (i in 1 until n - 3) {
                    val a0 = values[i + 1] - 2 * values[i] + values[i - 1]
                    val a1 = values[i + 2] - 2 * values[i + 1] + values[i]
                    inner = max(inner, abs(a1 - a0))
                }
                val prev = values[0] - 2 * values[n - 2] + values[n - 3]
                val next = values[1] - 2 * values[0] + values[n - 2]
                assertTrue("$mood seed $seed jelly seam", abs(next - prev) <= max(inner * 1.5, 0.002))
            }
        }
    }

    /** Once-only moods begin and finish at rest (mod 360°) with near-zero terminal velocity on body and jelly. */
    @Test fun onceMoodsSettleToRest() {
        for (mood in listOf(BotMood.DONE, BotMood.FAILED)) for (seed in 0L until 8L) {
            val loop = FaceLoop(mood, 1, seed)
            val soft = loop.softSamples(true)
            val wobble = FaceJelly.follow(soft, loop.period, true)
            val n = soft.size
            val dt = soft[n - 1].at - soft[n - 2].at
            val start = soft[0]; val end = soft[n - 1]; val prev = soft[n - 2]
            assertTrue(start.at == 0.0 && end.at == loop.period)
            assertTrue(alike(start.body, FaceBody.REST) && alike(start.eyes, FaceEyes.REST))
            assertTrue("$mood seed $seed ended off rest: ${end.body}", alike(end.body, FaceBody.REST) && alike(end.eyes, FaceEyes.REST))
            val angular = maxOf(
                abs(FaceBody.shortestAngleDelta(prev.body.roll, end.body.roll)), abs(FaceBody.shortestAngleDelta(prev.body.turn, end.body.turn)),
                abs(FaceBody.shortestAngleDelta(prev.body.tip, end.body.tip)),
            ) / dt
            val linear = maxOf(abs(end.body.x - prev.body.x), abs(end.body.y - prev.body.y), abs(end.body.squash - prev.body.squash)) / dt
            assertTrue("$mood seed $seed terminal angular vel", angular < 0.5)
            assertTrue("$mood seed $seed terminal linear vel $linear", linear < 0.01)
            assertTrue(wobble[0] == FaceJelly.REST && wobble[n - 1] == FaceJelly.REST)
            val jelly = maxOf(abs(wobble[n - 1].squash - wobble[n - 2].squash), abs(wobble[n - 1].lean - wobble[n - 2].lean)) / dt
            assertTrue("$mood seed $seed jelly terminal vel $jelly", jelly < 0.02)
        }
    }

    /** Shortest-arc angular blending never unwinds a completed 360° cartwheel or pirouette backwards. */
    @Test fun shortestAngleBlendNeverUnwindsFullSpins() {
        assertEquals(0.0, FaceBody.shortestAngleDelta(360.0, 0.0), 1e-9)
        assertEquals(0.0, FaceBody.shortestAngleDelta(-360.0, 0.0), 1e-9)
        assertEquals(60.0, FaceBody.shortestAngleDelta(300.0, 0.0), 1e-9)
        assertEquals(-60.0, FaceBody.shortestAngleDelta(-300.0, 0.0), 1e-9)
        val mid = FaceBody(roll = 360.0, turn = 360.0).mixedShortest(FaceBody.REST, 0.5)
        assertTrue(abs(mid.roll - 360) < 1e-9 && abs(mid.turn - 360) < 1e-9)
        assertEquals(330.0, FaceBody(roll = 300.0).mixedShortest(FaceBody.REST, 0.5).roll, 1e-9)
        assertTrue(FaceBody.quintic(0.0) == 0.0 && FaceBody.quintic(1.0) == 1.0)
        assertTrue(FaceBody.quintic(0.01) < 1e-4 && 1 - FaceBody.quintic(0.99) < 1e-4)
    }

    /** The order dice are upstream's SplitMix64 (MatrixActMasks.Dice), so a bot's routines go in the iOS order. */
    @Test fun diceMatchSplitMix() {
        // SplitMix64 from state seed·γ + 0x2545F4914F6CDD1D: the first draw for seed 0 is mix(0x2545F4914F6CDD1D + γ).
        fun mix(x: Long): Long {
            var z = x
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }
        val gamma = -0x61c8864680b583ebL
        assertEquals(mix(0x2545F4914F6CDD1DL + gamma), FaceDice(0).next())
        assertEquals(mix(5 * gamma + 0x2545F4914F6CDD1DL + gamma), FaceDice(5).next())
        val dice = FaceDice(42)
        repeat(200) { val v = dice.int(0, 4); assertTrue(v in 0 until 4) }
    }

    /** Heads of different bots don't move in step; every face of the same bot plays the same loop. */
    @Test fun headsAreSeededByBot() {
        val head = Head.default("ivy")
        assertEquals(headMotionSeed("ivy", head), headMotionSeed("ivy", Head.default("otto")))
        assertNotEquals(headMotionSeed("ivy", head), headMotionSeed("otto", head))
        assertEquals(head.seed, headMotionSeed(null, head))
        // djb2, as upstream `actClock`: 5381·33 + 'a'.
        assertEquals(5381L * 33 + 'a'.code, headMotionSeed("a", head))
        assertEquals(2.1, headMotionPhase("ivy"), 1e-9)
        val a = HeadMotionData.of(BotMood.THINKING, headMotionSeed("ivy", head))
        val b = HeadMotionData.of(BotMood.THINKING, headMotionSeed("otto", head))
        assertTrue(a.loop.clips.map { it.length } != b.loop.clips.map { it.length } || a.period != b.period ||
            (0 until 50).any { t -> a.pose(t * 0.7).body != b.pose(t * 0.7).body })
        // Every looping act blinks now and then and moves the body a little.
        val pose = (0 until 600).map { a.pose(it * 0.05) }
        assertTrue(pose.any { it.lidsLeft > 0.6 } && pose.any { it.lidsRight > 0.6 })
        assertTrue(pose.maxOf { abs(it.body.turn) } > 5)
    }

    private fun max(a: Double, b: Double) = kotlin.math.max(a, b)
}
