package net.sitekings.hermeshq.ui.heads

import androidx.compose.runtime.staticCompositionLocalOf
import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.FaceBody
import net.sitekings.hermeshq.model.FaceEyes
import net.sitekings.hermeshq.model.FaceJelly
import net.sitekings.hermeshq.model.FaceLoop
import net.sitekings.hermeshq.model.FaceSample
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.roundHalfAway
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// [moods] Playing FaceMotion on a Shapes head (upstream App/Heads/HeadView.swift `syncFace`, `playVectorEyes`): a loop's
// pose is worked out once per mood and bot (60 Hz soft samples and the jelly that follows them), then each frame only
// looks a pose up and draws it. At rest a head keeps still, looking to the right at the words beside it (owner,
// 2026-11-16); it acts while its bot works.

/**
 * False keeps every head still (static drawing): screenshot and layout tests, pictures exported to other clients.
 * Motion also stops under the system's animator duration scale 0 (Remove Animations), Power Saver (except a busy chat
 * header, as iOS keeps it in Low Power Mode) and while the app is in the background.
 */
val LocalHeadMotion = staticCompositionLocalOf { true }

/** How a C² bridge into or out of an act lasts, seconds (upstream `bridgeLength`). */
internal const val HEAD_BRIDGE = 0.32

/** The face shown on screen turns to the right, at the words beside it (upstream `MatrixHead.shownFacing`). */
internal const val SHOWN_FACING = 1

/**
 * A head's order of routines (upstream `actClock`): a bot's own, so its row and its chat's header play the same order
 * (djb2 over the profile's UTF-8, wrapping as Swift's `&*`/`&+`), else the head's seed.
 */
fun headMotionSeed(profile: String?, head: Head): Long {
    if (profile.isNullOrEmpty()) return head.seed
    var seed = 5381L
    for (b in profile.toByteArray(Charsets.UTF_8)) seed = seed * 33 + (b.toInt() and 0xFF)
    return seed
}

/** Seconds into the working rhythm, so a list of busy bots doesn't move in unison: `(name.length · 0.7) % 5`. */
fun headMotionPhase(profile: String?): Double = ((profile ?: "").let { it.codePointCount(0, it.length) } * 0.7) % 5.0

/** One mood's loop for one seed, sampled and sprung once (upstream `MotionPhysics`). */
class HeadMotionData(val mood: BotMood, val seed: Long) {
    val once: Boolean = mood.once
    val loop = FaceLoop(mood, SHOWN_FACING, seed)
    val period: Double = loop.period
    val samples: List<FaceSample> = loop.softSamples(once)
    val wobble: List<FaceJelly> = FaceJelly.follow(samples, period, once)
    private val count = samples.size
    private val unique = if (once) count else max(1, count - 1)

    /** Each eye's lids: 5-tap smoothed, the right one a frame behind (a natural blink stagger). */
    val lids: Array<DoubleArray> = Array(2) { eye ->
        val lag = eye
        val out = DoubleArray(count) { i ->
            fun lid(idx: Int): Double {
                val s = idx - lag
                val j = if (once) min(max(s, 0), count - 1) else ((s % unique) + unique) % unique
                return min(max(samples[j].eyes.lids, 0.0), 1.0)
            }
            0.12 * lid(i - 2) + 0.22 * lid(i - 1) + 0.32 * lid(i) + 0.22 * lid(i + 1) + 0.12 * lid(i + 2)
        }
        if (!once && count > 1) out[count - 1] = out[0]
        out
    }

    /** How fast the eyes swing across, for a saccade's lean (wrapped round the loop's seam). */
    val gazeVelX: DoubleArray = DoubleArray(count) { i ->
        if (!once && i == count - 1) return@DoubleArray 0.0
        val prev = if (once) max(0, i - 1) else (i - 1 + unique) % unique
        val next = if (once) min(count - 1, i + 1) else (i + 1) % unique
        var dt = samples[next].at - samples[prev].at
        if (!once && dt <= 0) dt += period
        dt = max(dt, 1.0 / 60.0)
        val dTurn = FaceBody.shortestAngleDelta(samples[prev].body.turn, samples[next].body.turn)
        ((samples[next].eyes.x - samples[prev].eyes.x) + dTurn / FaceEyes.ACROSS) / dt
    }.also { if (!once && count > 1) it[count - 1] = it[0] }

    /** Loop-locked whole harmonics for the eyes' living drift and breath (no seam where the loop wraps). */
    private val driftK1 = if (once) 0.0 else max(1.0, roundHalfAway(period / 2.9))
    private val driftK2 = if (once) 0.0 else max(1.0, roundHalfAway(period / 4.7))
    private val breathK = if (once) 0.0 else max(1.0, roundHalfAway(period / 3.4))

    /** The pose [t] seconds into the loop (wrapping, or held at its end when [once]), acting in full. */
    fun pose(t: Double, bodyScale: Double = 1.0): HeadPose {
        val (body, eyes) = FaceLoop.interpolated(samples, t, period, once)
        val jelly = FaceJelly.interpolated(wobble, samples, t, period, once)
        val u = FaceLoop.wrapTime(t, period, once)
        val at = FaceLoop.locate(samples, t, period, once)
        fun track(a: DoubleArray): Double = when {
            at != null -> a[at.first] + (a[at.first + 1] - a[at.first]) * at.second
            u <= samples[0].at -> a[0]
            else -> a[a.size - 1]
        }
        val phase = if (period > 0) u / period else 0.0
        val drift = if (once) DoubleArray(4) else doubleArrayOf(
            0.005 * sin(2 * PI * driftK1 * phase - 0.35),
            0.005 * sin(2 * PI * driftK1 * phase + 0.35),
            0.004 * cos(2 * PI * driftK2 * phase),
            0.025 * sin(2 * PI * breathK * phase),
        )
        return HeadPose(body.scaled(bodyScale), eyes, jelly, track(lids[0]), track(lids[1]), track(gazeVelX), drift, 1.0)
    }

    companion object {
        private const val LIMIT = 32
        private val cache = object : LinkedHashMap<String, HeadMotionData>(LIMIT, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HeadMotionData>?) = size > LIMIT
        }

        /** The loop for [mood] and [seed], worked out the first time and then shared (every row of the same bot). */
        fun of(mood: BotMood, seed: Long): HeadMotionData = synchronized(cache) {
            cache.getOrPut("${mood.raw}|$seed") { HeadMotionData(mood, seed) }
        }
    }
}

/**
 * A head's pose for one frame: the body, the eyes (where they look, how wide), the soft body's wobble, each eye's lids
 * (left, right), how fast the eyes swing across, the eyes' living drift (left x, right x, y as shares of the side;
 * breath as a share of their height), and [act]: 0 the still head at rest (eyes over to the right), 1 acting.
 */
class HeadPose(
    val body: FaceBody,
    val eyes: FaceEyes,
    val jelly: FaceJelly,
    val lidsLeft: Double,
    val lidsRight: Double,
    val gazeVelX: Double,
    val drift: DoubleArray,
    val act: Double,
) {
    /** This pose blended toward rest by [k] (0 this, 1 rest), along the shortest arcs: leaving an act. */
    fun towardRest(k: Double): HeadPose = mix(this, REST, k)

    companion object {
        /** The still head at rest: eyes over to the right, nothing moving. */
        val REST = HeadPose(FaceBody(), FaceEyes(), FaceJelly.REST, 0.0, 0.0, 0.0, DoubleArray(4), 0.0)

        /** [a] blended into [b] by [k] (C² when [k] is a quintic of time): a bridge from one act, or rest, to another. */
        fun mix(a: HeadPose, b: HeadPose, k: Double): HeadPose {
            fun m(x: Double, y: Double) = x + (y - x) * k
            return HeadPose(
                a.body.mixedShortest(b.body, k), a.eyes.mixed(b.eyes, k),
                FaceJelly(m(a.jelly.squash, b.jelly.squash), m(a.jelly.lean, b.jelly.lean)),
                m(a.lidsLeft, b.lidsLeft), m(a.lidsRight, b.lidsRight), m(a.gazeVelX, b.gazeVelX),
                DoubleArray(a.drift.size) { m(a.drift[it], b.drift[it]) }, m(a.act, b.act),
            )
        }
    }
}
