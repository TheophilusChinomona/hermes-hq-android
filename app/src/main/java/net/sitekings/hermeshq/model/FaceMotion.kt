package net.sitekings.hermeshq.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

// [moods] How every face moves while its bot is at something (port of upstream App/Heads/FaceMotion.swift): the body
// turns, tips, tilts, hops and squashes, and the eyes look about, blink and narrow. Each mood has a few routines a few
// seconds long, played in a shuffled order so a face never reads as a loop; each starts and ends on the mood's own
// pose, so any one can follow any other. Only the body and the eyes move (owner, 2026-10-28: "i don't want mouths. just
// the body and eyes moving"), and the eyes stay the head's own normal ones: no stars, arcs or crosses, just where they
// look and how open they are. Pure values, worked out here; `ui.heads.HeadMotion` plays them on a Shapes head.

/** What a bot is up to right now, as its face acts it out (upstream HermesKit/Activity/BotMood.swift). */
enum class BotMood(val raw: String) {
    THINKING("thinking"), READING("reading"), SEARCHING("searching"), RUNNING("running"), WRITING("writing"),
    BROWSING("browsing"), MESSAGING("messaging"), MAKING("making"), REPLYING("replying"), ASKING("asking"),
    DONE("done"), FAILED("failed");

    /** Shown once and then gone (the others last while the bot is at it). */
    val once: Boolean get() = this == DONE || this == FAILED

    /** How long a once-only mood plays. */
    val length: Double get() = when (this) { FAILED -> 1.9; DONE -> 2.4; else -> 0.0 }
}

/** Swift's `rounded()`: halves away from zero (Kotlin's `round` goes to even). */
internal fun roundHalfAway(v: Double): Double = if (v >= 0) kotlin.math.floor(v + 0.5) else -kotlin.math.floor(-v + 0.5)

/**
 * Where the body is: moved (shares of the head's side, + right and down), tilted (`roll`, degrees, + clockwise), turned
 * (`turn`, degrees about the upright, + toward the viewer's right), tipped (`tip`, degrees, + face down) and squashed
 * (+ wider and shorter, − taller and thinner). Mutable for scripting: always work on a [copy].
 */
data class FaceBody(
    var x: Double = 0.0, var y: Double = 0.0, var roll: Double = 0.0, var turn: Double = 0.0, var tip: Double = 0.0,
    var squash: Double = 0.0,
) {
    fun mixed(o: FaceBody, k: Double): FaceBody = FaceBody(
        x + (o.x - x) * k, y + (o.y - y) * k, roll + (o.roll - roll) * k, turn + (o.turn - turn) * k,
        tip + (o.tip - tip) * k, squash + (o.squash - squash) * k,
    )

    /** Smooth blend between poses using shortest angular arcs (never unwinds a full 360° spin backwards). */
    fun mixedShortest(o: FaceBody, k: Double): FaceBody = FaceBody(
        x + (o.x - x) * k, y + (o.y - y) * k,
        roll + shortestAngleDelta(roll, o.roll) * k, turn + shortestAngleDelta(turn, o.turn) * k,
        tip + shortestAngleDelta(tip, o.tip) * k, squash + (o.squash - squash) * k,
    )

    fun scaled(s: Double): FaceBody = if (s == 1.0) this else FaceBody(x * s, y * s, roll * s, turn * s, tip * s, squash * s)

    companion object {
        val REST: FaceBody get() = FaceBody()

        /** Shortest signed angular difference from [a] to [b], in (−180°, 180°]. */
        fun shortestAngleDelta(a: Double, b: Double): Double {
            var d = (b - a) % 360.0
            if (d > 180) d -= 360 else if (d <= -180) d += 360
            return d
        }

        /** C² quintic S-curve (0→1 with zero velocity and acceleration at both ends). */
        fun quintic(u: Double): Double {
            val v = min(max(u, 0.0), 1.0)
            return v * v * v * (10 + v * (-15 + 6 * v))
        }
    }
}

/**
 * Where the eyes look (−1…1 each way, + right and down), how far shut they are (0 open … 1 shut), how wide they open
 * (0 normal … 1 wide, still normal slits), and inquisitive asymmetry (−1…1: + right eye slightly wider).
 */
data class FaceEyes(var x: Double = 0.0, var y: Double = 0.0, var lids: Double = 0.0, var wide: Double = 0.0, var tilt: Double = 0.0) {
    fun mixed(o: FaceEyes, k: Double): FaceEyes = FaceEyes(
        x + (o.x - x) * k, y + (o.y - y) * k, lids + (o.lids - lids) * k, wide + (o.wide - wide) * k, tilt + (o.tilt - tilt) * k,
    )

    companion object {
        val REST: FaceEyes get() = FaceEyes()
        /** How far a look all the way across (1) or down turns the eyes round a round body, degrees. */
        const val ACROSS = 34.0
        const val DOWN = 26.0
    }
}

/** How a move goes, as CSS's `cubic-bezier`: its middle points may run past 1, for a move that overshoots and settles. */
data class FaceEase(val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    /** How far along the move is at [t] (0…1 of its time). */
    operator fun invoke(t: Double): Double {
        val tt = min(max(t, 0.0), 1.0)
        fun curve(s: Double, a: Double, b: Double): Double { val u = 1 - s; return 3 * u * u * s * a + 3 * u * s * s * b + s * s * s }
        fun slope(s: Double): Double { val u = 1 - s; return 3 * u * u * x1 + 6 * u * s * (x2 - x1) + 3 * s * s * (1 - x2) }
        var s = tt
        for (i in 0 until 8) {
            val d = slope(s)
            if (abs(d) <= 1e-6) break
            s = min(max(s - (curve(s, x1, x2) - tt) / d, 0.0), 1.0)
        }
        if (abs(curve(s, x1, x2) - tt) > 1e-4) {
            var low = 0.0
            var high = 1.0
            for (i in 0 until 40) {
                s = (low + high) / 2
                if (curve(s, x1, x2) < tt) low = s else high = s
            }
        }
        return curve(s, y1, y2)
    }

    companion object {
        val LINEAR = FaceEase(0.0, 0.0, 1.0, 1.0)
        /** Soft at both ends: most moves. */
        val GLIDE = FaceEase(0.42, 0.0, 0.22, 1.0)
        /** Quick off, running about 15 % past and settling back. */
        val SPRING = FaceEase(0.3, 1.6, 0.45, 1.1)
        /** Livelier overshoot for playful hops and joyful settles. */
        val BOUNCY = FaceEase(0.26, 1.75, 0.42, 1.08)
        /** Crisp off, soft landing: quick eye saccades and alert snaps. */
        val SNAPPY = FaceEase(0.18, 0.0, 0.12, 1.0)
        /** Faster and faster: a fall, a push. */
        val DROP = FaceEase(0.55, 0.0, 0.9, 0.55)
        /** Fast off, slowing to the top: a jump. */
        val RISE = FaceEase(0.1, 0.55, 0.35, 1.0)
    }
}

/** A value at a moment of a routine, reached from the one before by [ease]. */
data class FaceKey<V>(val at: Double, val value: V, val ease: FaceEase)

/** One routine: how the body and the eyes go, each on its own timeline. */
class FaceClip(val length: Double, val body: List<FaceKey<FaceBody>>, val eyes: List<FaceKey<FaceEyes>>, val marks: List<Double> = emptyList()) {
    fun body(t: Double): FaceBody = value(body, t) { a, b, k -> a.mixed(b, k) }
    fun eyes(t: Double): FaceEyes = value(eyes, t) { a, b, k -> a.mixed(b, k) }

    val firstBody: FaceBody get() = body[0].value
    val firstEyes: FaceEyes get() = eyes[0].value
    val lastBody: FaceBody get() = body[body.size - 1].value
    val lastEyes: FaceEyes get() = eyes[eyes.size - 1].value

    /** Times to sample it at, evenly about [rate] a second, both ends included. */
    fun times(rate: Double): List<Double> {
        val steps = max(1, ceil(length * rate).toInt())
        return (0..steps).map { length * it / steps }
    }

    private companion object {
        fun <V> value(keys: List<FaceKey<V>>, t: Double, mix: (V, V, Double) -> V): V {
            var previous = keys[0]
            for (i in 1 until keys.size) {
                val key = keys[i]
                if (t < key.at) {
                    val span = key.at - previous.at
                    return mix(previous.value, key.value, if (span > 0) key.ease((t - previous.at) / span) else 1.0)
                }
                previous = key
            }
            return previous.value
        }
    }
}

/** Writes a routine as moves from where the face is: hold, then go somewhere over a while. */
class FaceScript(body: FaceBody = FaceBody.REST, eyes: FaceEyes = FaceEyes.REST) {
    val body = mutableListOf(FaceKey(0.0, body.copy(), FaceEase.LINEAR))
    val eyes = mutableListOf(FaceKey(0.0, eyes.copy(), FaceEase.LINEAR))
    val marks = mutableListOf<Double>()

    /** Where the body is after the last move. */
    val now: FaceBody get() = body.last().value
    /** How the eyes are after the last look. */
    val looking: FaceEyes get() = eyes.last().value

    /** At [at], the body moves over [over] seconds to where [change] takes it. */
    fun move(at: Double, over: Double, ease: FaceEase = FaceEase.GLIDE, change: FaceBody.() -> Unit) {
        val to = now.copy().apply(change)
        add(body, at, over, ease, to)
    }

    fun moveTo(at: Double, over: Double, ease: FaceEase = FaceEase.GLIDE, to: FaceBody) = add(body, at, over, ease, to.copy())

    /** At [at], the eyes go over [over] seconds to where [change] takes them. */
    fun look(at: Double, over: Double = 0.16, ease: FaceEase = FaceEase.GLIDE, change: FaceEyes.() -> Unit) {
        val to = looking.copy().apply(change)
        add(eyes, at, over, ease, to)
    }

    fun lookTo(at: Double, over: Double = 0.16, ease: FaceEase = FaceEase.GLIDE, to: FaceEyes) = add(eyes, at, over, ease, to.copy())

    /** The lids drop smoothly, pause briefly shut, and lift again softly (0.28 s). */
    fun blink(at: Double) {
        val open = looking.copy()
        look(at, 0.09, FaceEase.GLIDE) { lids = 1.0; wide = 0.0 }
        lookTo(at + 0.12, 0.16, FaceEase.GLIDE, open)
    }

    /** Two quick natural blinks (0.58 s). */
    fun doubleBlink(at: Double) {
        blink(at)
        blink(at + 0.3)
    }

    fun mark(at: Double) { marks.add(at) }

    /** The routine, [length] seconds long: the last pose held to the end. */
    fun clip(length: Double): FaceClip {
        val b = body.toMutableList()
        val e = eyes.toMutableList()
        b.last().let { if (it.at < length) b.add(FaceKey(length, it.value, FaceEase.LINEAR)) }
        e.last().let { if (it.at < length) e.add(FaceKey(length, it.value, FaceEase.LINEAR)) }
        return FaceClip(length, b, e, marks.toList())
    }

    private fun <V> add(keys: MutableList<FaceKey<V>>, at: Double, over: Double, ease: FaceEase, value: V) {
        val last = keys.last()
        if (at > last.at + 1e-9) keys.add(FaceKey(at, last.value, FaceEase.LINEAR))
        keys.add(FaceKey(max(at, last.at) + over, value, ease))
    }
}

/** The routines' order dice (upstream `MatrixActMasks.Dice`, a SplitMix64). */
class FaceDice(seed: Long) {
    private var state: Long = seed * -0x61c8864680b583ebL + 0x2545F4914F6CDD1DL

    fun next(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** A number in `from until until`. */
    fun int(from: Int, until: Int): Int = from + java.lang.Long.remainderUnsigned(next(), (until - from).toLong()).toInt()
}

/** Each mood's routines: the body in degrees and shares of the head, the eyes −1…1. */
object FaceRoutines {
    /** Browsing: where the pointer stops (fractions of the head), each stop a second. */
    val STOPS = listOf(0.3 to 0.68, 0.72 to 0.4, 0.6 to 0.74, 0.34 to 0.36)
    const val STOP_LENGTH = 1.0
    /** Writing: how long a line takes to type, and the pause before the next two. */
    const val LINE_LENGTH = 1.4
    const val TYPING_PAUSE = 0.4

    private val G = FaceEase.GLIDE
    private val SPRING = FaceEase.SPRING
    private val BOUNCY = FaceEase.BOUNCY
    private val SNAPPY = FaceEase.SNAPPY
    private val DROP = FaceEase.DROP
    private val RISE = FaceEase.RISE
    private val LINEAR = FaceEase.LINEAR

    /** [mood]'s routines for a face turned to [facing] (−1 left, +1 right). */
    fun clips(mood: BotMood, facing: Int): List<FaceClip> {
        val f = if (facing < 0) -1.0 else 1.0
        return when (mood) {
            BotMood.THINKING -> thinking(f)
            BotMood.READING -> reading()
            BotMood.SEARCHING -> searching(f)
            BotMood.RUNNING -> running(f)
            BotMood.WRITING -> writing(f)
            BotMood.BROWSING -> browsing()
            BotMood.MESSAGING -> messaging(f)
            BotMood.MAKING -> making(f)
            BotMood.REPLYING -> replying(f)
            BotMood.ASKING -> asking(f)
            BotMood.DONE -> done(f)
            BotMood.FAILED -> failed(f)
        }
    }

    /** The eyes kept still under Reduce Motion: the mood's own look (up for done, down and half shut for failed). */
    fun still(mood: BotMood, facing: Int): FaceEyes = when (mood) {
        BotMood.DONE -> FaceEyes(y = -0.6)
        BotMood.FAILED -> FaceEyes(y = 0.5, lids = 0.45)
        else -> clips(mood, facing)[0].firstEyes
    }

    /** A hop on the spot from [at] (0.62 s). Returns when it lands. */
    private fun hop(script: FaceScript, at: Double, height: Double, roll: Double = 0.0): Double {
        val from = script.now.copy()
        script.move(at, 0.1) { squash = from.squash + 0.08; y = from.y + 0.012 }
        script.move(at + 0.1, 0.16, RISE) { y = from.y - height; squash = from.squash - 0.07; this.roll = from.roll + roll }
        script.move(at + 0.26, 0.14, DROP) { y = from.y + 0.008; squash = from.squash + 0.075; this.roll = from.roll }
        script.moveTo(at + 0.4, 0.22, SPRING, from)
        return at + 0.4
    }

    /** A nod from [at] (0.5 s): the face dips and comes back up. Marks the dip. */
    private fun nod(script: FaceScript, at: Double, depth: Double = 11.0) {
        val from = script.now.copy()
        script.move(at, 0.15, SNAPPY) { tip = from.tip + depth; y = from.y + 0.016; squash = from.squash + 0.03 }
        script.moveTo(at + 0.15, 0.35, SPRING, from)
        script.mark(at + 0.15)
    }

    private fun thinking(f: Double): List<FaceClip> {
        // Chin up, turned thoughtfully to one side, eyes up there: turning something over.
        val body = FaceBody(roll = 5 * f, turn = 14 * f, tip = -8.0)
        val eyes = FaceEyes(x = 0.65 * f, y = -0.85)
        val over = FaceScript(body, eyes)       // slowly drifts round to the other side, and back
        over.look(0.85, 0.22, SNAPPY) { x = -0.75 * f; y = -0.95; tilt = -0.25 * f }
        over.move(0.95, 1.25) { turn = -18 * f; roll = -6 * f; tip = -10.0; x = -0.015 * f }
        over.blink(2.55)
        over.lookTo(3.25, 0.25, SNAPPY, eyes)
        over.moveTo(3.35, 1.3, to = body)

        val hmm = FaceScript(body, eyes)        // leans in, squints in concentration, then lightbulb perk-up
        hmm.move(0.45, 0.48) { tip = 6.0; squash = 0.055; y = 0.018; turn = 6 * f; roll = -2 * f }
        hmm.look(0.45, 0.26) { lids = 0.55; y = 0.18; x = 0.25 * f; tilt = 0.45 * f }
        hmm.move(1.75, 0.24, RISE) { tip = -13.0; squash = -0.08; y = -0.048; turn = 0.0; roll = 3 * f }
        hmm.look(1.72, 0.12, SNAPPY) { lids = 0.0; wide = 0.85; y = -0.45; x = 0.0; tilt = 0.0 }
        hmm.mark(1.95)
        hmm.moveTo(2.05, 0.55, BOUNCY, body)
        hmm.lookTo(2.55, 0.22, to = eyes)
        hmm.doubleBlink(3.35)

        val about = FaceScript(body, eyes)      // eyes darting up connecting ideas
        about.look(0.4, 0.12, SNAPPY) { x = -0.65 * f; y = -1.0; wide = 0.2 }
        about.move(0.45, 0.52, SPRING) { turn = -10 * f; roll = -3 * f; tip = -11.0 }
        about.look(1.3, 0.12, SNAPPY) { x = 1 * f; y = -0.55; wide = 0.3 }
        about.move(1.35, 0.52, SPRING) { turn = 22 * f; roll = 7 * f; tip = -6.0 }
        about.blink(2.15)
        about.lookTo(2.65, 0.2, to = eyes)
        about.moveTo(2.7, 0.9, to = body)

        val weigh = FaceScript(body, eyes)      // weighs option A vs option B
        weigh.look(0.35, 0.16, SNAPPY) { x = -0.8 * f; y = -0.35; tilt = -0.35 * f }
        weigh.move(0.4, 0.65, SPRING) { roll = -10 * f; turn = -15 * f; tip = -3.0; y = 0.01 }
        weigh.look(1.5, 0.16, SNAPPY) { x = 0.85 * f; y = -0.45; tilt = 0.35 * f }
        weigh.move(1.55, 0.65, SPRING) { roll = 10 * f; turn = 18 * f; tip = -5.0; y = -0.01 }
        weigh.blink(2.5)
        weigh.lookTo(2.95, 0.22, to = eyes)
        weigh.moveTo(3.0, 0.85, to = body)
        return listOf(over.clip(5.2), hmm.clip(4.4), about.clip(4.0), weigh.clip(4.2))
    }

    private fun reading(): List<FaceClip> {
        // Head down to the page, focused narrowed eyes at the start of a line.
        val body = FaceBody(turn = -8.0, tip = 10.0, squash = 0.025)
        val eyes = FaceEyes(x = -0.85, y = 0.32, lids = 0.32)
        val lines = FaceScript(body, eyes)      // three lines down the page, saccadic rhythm & crisp carriage returns
        for (line in 0 until 3) {
            val t = line * 1.15
            val rowY = 0.32 + 0.23 * line
            lines.look(t + 0.04, 0.4, G) { x = 0.05; y = rowY }
            lines.look(t + 0.48, 0.4, G) { x = 0.88; y = rowY }
            lines.move(t + 0.04, 0.84) { turn = 8.0; tip = 10 + 2.5 * line; roll = 2.0 }
            lines.mark(t + 0.92)
            lines.look(t + 0.92, 0.12, SNAPPY) { x = -0.85; y = if (line < 2) 0.32 + 0.23 * (line + 1) else 0.32 }
            lines.move(t + 0.92, 0.18, SNAPPY) { turn = -8.0; tip = if (line < 2) 10 + 2.5 * (line + 1) else 10.0; roll = 0.0 }
        }

        val close = FaceScript(body, eyes)      // leans in to a dense bit, reads, slow understanding nod
        close.move(0.18, 0.46) { tip = 16.0; y = 0.025; squash = -0.025; roll = -3.0 }
        close.look(0.18, 0.24) { lids = 0.52; y = 0.5 }
        close.look(0.75, 0.92, LINEAR) { x = 0.88 }
        close.move(0.75, 0.92) { turn = 9.0; roll = 2.0 }
        close.look(1.72, 0.12, SNAPPY) { x = -0.85; y = 0.65 }
        close.move(1.72, 0.26) { turn = -8.0; roll = 0.0 }
        nod(close, 2.05, depth = 8.0)
        close.blink(2.6)
        close.moveTo(2.95, 0.6, to = body)
        close.lookTo(2.95, 0.25, to = eyes)

        val skim = FaceScript(body, eyes)       // fast vertical skim, catches an interesting detail
        skim.move(0.2, 0.55) { turn = 0.0; tip = 6.0; y = -0.008 }
        skim.look(0.2, 0.16, SNAPPY) { x = -0.2; y = 0.1; lids = 0.15 }
        skim.look(0.65, 0.65, G) { x = 0.25; y = 0.82 }
        skim.move(0.75, 0.65) { tip = 15.0; y = 0.02 }
        skim.look(1.45, 0.12, SNAPPY) { lids = 0.0; wide = 0.55; x = 0.4; y = 0.6 }
        skim.move(1.45, 0.28, SPRING) { roll = 6.0; squash = -0.04; tip = 11.0 }
        skim.mark(1.55)
        skim.blink(2.1)
        skim.moveTo(2.55, 0.65, to = body)
        skim.lookTo(2.55, 0.22, to = eyes)
        return listOf(lines.clip(3.6), close.clip(3.8), skim.clip(3.4))
    }

    private fun searching(f: Double): List<FaceClip> {
        val body = FaceBody(tip = -3.0)
        val eyes = FaceEyes(y = -0.2)
        val sides = FaceScript(body, eyes)      // crisp eyes-first look each way
        sides.look(0.18, 0.09, SNAPPY) { x = -1.0; wide = 0.25 }
        sides.move(0.22, 0.34, SPRING) { turn = -28.0; x = -0.036; roll = -6.0 }
        sides.look(1.05, 0.09, SNAPPY) { x = 1.0; wide = 0.25 }
        sides.move(1.09, 0.42, SPRING) { turn = 28.0; x = 0.036; roll = 6.0 }
        sides.blink(1.85)
        sides.lookTo(2.25, 0.12, SNAPPY, eyes)
        sides.moveTo(2.3, 0.48, to = body)

        val peer = FaceScript(body, eyes)       // leans in and scans along closely
        peer.move(0.25, 0.42) { tip = 13.0; y = 0.028; squash = 0.045 }
        peer.look(0.25, 0.18) { y = 0.48; lids = 0.35 }
        peer.look(1.05, 0.12, SNAPPY) { x = -0.9 * f }
        peer.move(1.1, 0.36, SPRING) { turn = -16 * f; roll = -3 * f }
        peer.look(1.85, 0.12, SNAPPY) { x = 0.9 * f }
        peer.move(1.9, 0.38, SPRING) { turn = 16 * f; roll = 3 * f }
        peer.lookTo(2.75, 0.18, to = eyes)
        peer.moveTo(2.8, 0.52, to = body)

        val up = FaceScript(body, eyes)         // scans along the top
        up.look(0.2, 0.12, SNAPPY) { x = 0.8 * f; y = -1.0; wide = 0.3 }
        up.move(0.24, 0.45, SPRING) { turn = 18 * f; tip = -16.0; roll = 4 * f }
        up.look(1.1, 0.18, G) { x = -0.8 * f; y = -0.95 }
        up.move(1.15, 0.62) { turn = -18 * f; tip = -14.0; roll = -4 * f }
        up.lookTo(2.15, 0.15, to = eyes)
        up.moveTo(2.2, 0.5, to = body)

        val doubleTake = FaceScript(body, eyes) // looks left, starts right, snaps back left
        doubleTake.look(0.18, 0.1, SNAPPY) { x = -0.9 * f }
        doubleTake.move(0.22, 0.34, SPRING) { turn = -20 * f; roll = -4 * f }
        doubleTake.look(0.85, 0.12, SNAPPY) { x = 0.6 * f }
        doubleTake.move(0.88, 0.28) { turn = 10 * f; roll = 2 * f }
        doubleTake.look(1.24, 0.08, SNAPPY) { x = -1 * f; y = -0.05; wide = 0.75; tilt = -0.4 * f }
        doubleTake.move(1.26, 0.3, BOUNCY) { turn = -26 * f; roll = -8 * f; y = -0.022; squash = -0.04; tip = 4.0 }
        doubleTake.mark(1.42)
        doubleTake.blink(2.2)
        doubleTake.lookTo(2.7, 0.16, to = eyes)
        doubleTake.moveTo(2.75, 0.55, to = body)
        return listOf(sides.clip(3.1), peer.clip(3.6), up.clip(3.0), doubleTake.clip(3.6))
    }

    private fun running(f: Double): List<FaceClip> {
        // Head down into the work, focused narrowed eyes.
        val body = FaceBody(tip = 6.0)
        val eyes = FaceEyes(y = 0.42, lids = 0.28)
        val busy = FaceScript(body, eyes)       // working away to an energetic alternating groove
        for (beat in 0 until 4) {
            val t = 0.04 + beat * 0.56
            val side = if (beat % 2 == 0) f else -f
            busy.move(t, 0.24, DROP) { y = 0.038; squash = 0.07; roll = 4.5 * side; tip = 10.0 }
            busy.moveTo(t + 0.24, 0.30, SPRING, body)
            busy.mark(t + 0.24)
            if (beat == 0 || beat == 2) busy.look(t + 0.04, 0.14, SNAPPY) { x = 0.45 * side }
        }
        busy.lookTo(1.75, 0.16, to = eyes)
        busy.blink(1.96)

        val check = FaceScript(body, eyes)      // snaps up to check output, satisfied mini-nod, back to work
        check.look(0.32, 0.1, SNAPPY) { x = 0.95 * f; y = -0.2; lids = 0.0; wide = 0.5 }
        check.move(0.35, 0.38, SPRING) { turn = 22 * f; roll = 5 * f; tip = -2.0; y = -0.015 }
        check.blink(1.0)
        nod(check, 1.25, depth = 7.0)
        check.lookTo(1.78, 0.12, SNAPPY, eyes)
        check.moveTo(1.8, 0.32, to = body)
        listOf(2.14, 2.62).forEachIndexed { i, t ->
            val side = if (i == 0) f else -f
            check.move(t, 0.22, DROP) { y = 0.036; squash = 0.068; roll = 4 * side; tip = 10.0 }
            check.moveTo(t + 0.22, 0.26, SPRING, body)
            check.mark(t + 0.22)
        }

        val rev = FaceScript(body, eyes)        // leans in watching rapid logs, then quick perk breath
        rev.move(0.2, 0.38) { tip = 12.0; squash = 0.05; y = 0.022 }
        rev.look(0.2, 0.18) { lids = 0.45; y = 0.55; x = -0.65 * f }
        rev.look(0.7, 0.22, SNAPPY) { x = 0.7 * f; y = 0.35 }
        rev.move(0.72, 0.34) { turn = 10 * f; roll = 3 * f }
        rev.look(1.18, 0.22, SNAPPY) { x = -0.55 * f; y = 0.65 }
        rev.move(1.2, 0.34) { turn = -10 * f; roll = -3 * f }
        rev.move(1.75, 0.26, RISE) { tip = -1.0; squash = -0.055; y = -0.028; turn = 0.0; roll = 0.0 }
        rev.look(1.75, 0.14, SNAPPY) { lids = 0.0; wide = 0.45; x = 0.0; y = 0.1 }
        rev.mark(1.9)
        rev.moveTo(2.15, 0.52, SPRING, body)
        rev.lookTo(2.2, 0.22, to = eyes)
        return listOf(busy.clip(2.4), check.clip(3.2), rev.clip(2.8))
    }

    private fun writing(f: Double): List<FaceClip> {
        // Eyes on the start of a line, the head with them: two lines typed, then a beat in the pause.
        val body = FaceBody(roll = -3.0, turn = -8.0, tip = 8.0)
        val eyes = FaceEyes(x = -0.85, y = 0.32, lids = 0.28)
        fun typed(tilt: Double): FaceScript {
            val script = FaceScript(body, eyes)
            for (line in 0 until 2) {
                val t = line * LINE_LENGTH
                val rowY = if (line == 0) 0.32 else 0.65
                script.look(t + 0.05, LINE_LENGTH - 0.16, LINEAR) { x = 0.88; y = rowY }
                // Mid-line keystroke micro-dip for lively typing rhythm.
                script.move(t + 0.05, (LINE_LENGTH - 0.16) * 0.5) { turn = 0.0; roll = tilt * 0.3; y = 0.014; squash = 0.025 }
                script.move(t + 0.05 + (LINE_LENGTH - 0.16) * 0.5, (LINE_LENGTH - 0.16) * 0.5) {
                    turn = 9.0; roll = tilt; y = 0.0; squash = 0.0; tip = 8 + line * 3.0
                }
                if (line != 0) continue
                // Crisp carriage return to the start of line 2.
                script.move(t + LINE_LENGTH - 0.11, 0.11, SNAPPY) { turn = -8.0; roll = -tilt * 0.7; tip = 11.0 }
                script.look(t + LINE_LENGTH - 0.09, 0.09, SNAPPY) { x = -0.85; y = 0.65 }
            }
            return script
        }
        val end = 2 * LINE_LENGTH
        val length = end + TYPING_PAUSE

        val plain = typed(3.0)
        plain.lookTo(end, 0.16, SNAPPY, eyes)
        plain.moveTo(end, 0.32, SPRING, body)

        val pleased = typed(6 * f)              // head on one side, widens & nods pleased at the end
        pleased.look(end - 0.08, 0.1, SNAPPY) { lids = 0.0; wide = 0.45 }
        pleased.move(end - 0.06, 0.1, SNAPPY) { tip = 15.0; y = 0.018; squash = 0.035 }
        pleased.mark(end + 0.04)
        pleased.lookTo(end + 0.06, 0.18, to = eyes)
        pleased.moveTo(end + 0.04, 0.28, SPRING, body)

        val revise = FaceScript(body, eyes)     // starts line 1, brief squint-tilt rethink, brisk finish + line 2
        revise.look(0.05, 0.42, LINEAR) { x = 0.05; y = 0.32 }
        revise.move(0.05, 0.42) { turn = 0.0; roll = -7 * f }
        revise.look(0.5, 0.14) { lids = 0.52; tilt = 0.35 * f }
        revise.look(0.78, 0.5, SNAPPY) { x = 0.88; lids = 0.28; tilt = 0.0 }
        revise.move(0.78, 0.5, SNAPPY) { turn = 9.0; roll = 4 * f }
        revise.move(LINE_LENGTH - 0.11, 0.11, SNAPPY) { turn = -8.0; roll = -3.0; tip = 11.0 }
        revise.look(LINE_LENGTH - 0.09, 0.09, SNAPPY) { x = -0.85; y = 0.65 }
        revise.look(LINE_LENGTH + 0.05, LINE_LENGTH - 0.16, LINEAR) { x = 0.88; y = 0.65 }
        revise.move(LINE_LENGTH + 0.05, LINE_LENGTH - 0.16) { turn = 9.0; roll = 3.0; tip = 11.0 }
        revise.lookTo(end, 0.16, to = eyes)
        revise.moveTo(end, 0.32, SPRING, body)
        return listOf(plain.clip(length), pleased.clip(length), revise.clip(length))
    }

    private fun browsing(): List<FaceClip> {
        // The eyes on the pointer, the head turning after them.
        fun at(stop: Pair<Double, Double>, turn: Double, rollScale: Double = 4.5): Pair<FaceBody, FaceEyes> {
            val x = (stop.first - 0.5) * 2.6
            val y = (stop.second - 0.5) * 2.6
            return FaceBody(roll = x * rollScale, turn = x * turn, tip = y * 13) to FaceEyes(x = x, y = y)
        }
        val home = at(STOPS.last(), 18.0)
        val clicks = FaceScript(home.first, home.second)     // crisp tactile click-peck at each stop
        val follows = FaceScript(home.first, home.second)    // expressive sweeping head following the eyes
        val inspect = FaceScript(home.first, home.second)    // curious tilt + focused squint before clicking
        STOPS.forEachIndexed { index, stop ->
            val t = index * STOP_LENGTH
            val (body, eyes) = at(stop, 18.0)
            clicks.lookTo(t, 0.24, SNAPPY, eyes)
            clicks.moveTo(t + 0.02, 0.32, SPRING, body)
            clicks.move(t + 0.35, 0.07, DROP) { squash = 0.065; tip = body.tip + 7; y = 0.02 }
            clicks.mark(t + 0.36)
            clicks.moveTo(t + 0.42, 0.28, BOUNCY, body)

            val (swung, looked) = at(stop, if (index == STOPS.size - 1) 18.0 else 26.0)
            follows.lookTo(t, 0.2, SNAPPY, looked)
            follows.moveTo(t + 0.06, 0.46, SPRING, swung)
            if (index == 1) follows.blink(t + 0.6)

            val (tilted, gazed) = at(stop, 18.0, if (index == STOPS.size - 1) 4.5 else 8.5)
            inspect.look(t, 0.22, SNAPPY) {
                x = gazed.x; y = gazed.y; lids = gazed.lids; wide = gazed.wide; tilt = gazed.tilt
                if (index == 1 || index == 2) { lids = 0.32; tilt = 0.35 * (if (gazed.x >= 0) 1 else -1) }
            }
            inspect.moveTo(t + 0.04, 0.34, SPRING, tilted)
            if (index < STOPS.size - 1) {
                inspect.look(t + 0.42, 0.1, SNAPPY) { lids = 0.0; wide = 0.4; tilt = 0.0 }
                inspect.move(t + 0.42, 0.07, DROP) { squash = 0.055; y = 0.015 }
                inspect.mark(t + 0.43)
                inspect.moveTo(t + 0.49, 0.28, SPRING, tilted)
            }
        }
        val length = STOPS.size * STOP_LENGTH
        return listOf(clicks.clip(length), follows.clip(length), inspect.clip(length))
    }

    private fun messaging(f: Double): List<FaceClip> {
        // Turned eagerly to the side it's sending to.
        val body = FaceBody(x = 0.025 * f, roll = 4 * f, turn = 24 * f)
        val eyes = FaceEyes(x = f)
        val send = FaceScript(body, eyes)       // anticipation wind-up and energetic fling, twice
        for (t in listOf(0.3, 1.55)) {
            send.move(t, 0.22, G) { x = -0.02 * f; turn = 10 * f; squash = -0.06; tip = -7.0; roll = -3 * f }
            send.look(t, 0.16) { wide = 0.35 }
            send.move(t + 0.22, 0.13, DROP) { x = 0.068 * f; turn = 32 * f; squash = 0.065; tip = 8.0; roll = 7 * f }
            send.look(t + 0.22, 0.12) { wide = 0.0; lids = 0.2 }
            send.mark(t + 0.35)
            send.moveTo(t + 0.35, 0.5, BOUNCY, body)
            send.lookTo(t + 0.38, 0.18, to = eyes)
            if (t < 1.0) send.blink(1.08)
        }

        val back = FaceScript(body, eyes)       // warm glance back at you, friendly blink, and away again
        back.look(0.62, 0.14, SNAPPY) { x = 0.0; wide = 0.4 }
        back.move(0.66, 0.46, SPRING) { turn = 0.0; x = 0.0; roll = -3 * f; tip = -2.0 }
        back.doubleBlink(1.25)
        back.lookTo(1.98, 0.14, SNAPPY, eyes)
        back.moveTo(2.02, 0.52, SPRING, body)

        val listen = FaceScript(body, eyes)     // leans attentively as if receiving a reply, nods twice, sends back
        listen.move(0.2, 0.4, SPRING) { turn = 28 * f; roll = 9 * f; tip = -4.0 }
        listen.look(0.2, 0.18) { wide = 0.35; tilt = 0.25 * f }
        nod(listen, 0.7, depth = 8.0)
        nod(listen, 1.32, depth = 7.0)
        listen.move(1.95, 0.16, DROP) { x = 0.06 * f; squash = 0.055; tip = 6.0 }
        listen.mark(2.1)
        listen.moveTo(2.12, 0.52, SPRING, body)
        listen.lookTo(2.12, 0.2, to = eyes)
        return listOf(send.clip(2.8), back.clip(3.0), listen.clip(3.0))
    }

    private fun making(f: Double): List<FaceClip> {
        // Chin up, eyes up at what it's creating.
        val body = FaceBody(tip = -5.0)
        val eyes = FaceEyes(y = -0.55)
        val wiggle = FaceScript(body, eyes)     // joyful rhythmic side-to-side dance
        wiggle.move(0.22, 0.28, SPRING) { roll = -13 * f; y = 0.02; squash = 0.045; turn = -8 * f }
        wiggle.look(0.22, 0.12, SNAPPY) { x = -0.6 * f; wide = 0.4 }
        wiggle.move(0.55, 0.34, SPRING) { roll = 13 * f; y = -0.022; squash = -0.045; turn = 8 * f }
        wiggle.look(0.58, 0.12, SNAPPY) { x = 0.6 * f; wide = 0.45 }
        wiggle.move(0.95, 0.32, SPRING) { roll = -10 * f; y = 0.015; squash = 0.035; turn = -6 * f }
        wiggle.look(0.98, 0.12, SNAPPY) { x = -0.4 * f }
        wiggle.moveTo(1.32, 0.48, BOUNCY, body)
        wiggle.lookTo(1.36, 0.18, to = eyes)

        val bounce = FaceScript(body, eyes)     // two lively hops with playful mid-air tilts
        bounce.look(0.25, 0.14) { wide = 0.6; y = -0.7 }
        hop(bounce, 0.18, height = 0.095, roll = 7 * f)
        bounce.lookTo(0.85, 0.16, to = eyes)
        bounce.look(1.22, 0.14) { wide = 0.65; y = -0.7 }
        hop(bounce, 1.15, height = 0.095, roll = -7 * f)
        bounce.lookTo(1.85, 0.18, to = eyes)

        val admire = FaceScript(body, eyes)     // steps back and admires from both angles, then bright proud perk
        admire.move(0.24, 0.5, SPRING) { turn = 24 * f; roll = 7 * f; x = 0.02 * f }
        admire.look(0.24, 0.15, SNAPPY) { x = 0.75 * f; lids = 0.22; tilt = 0.3 * f }
        admire.move(1.12, 0.6, SPRING) { turn = -24 * f; roll = -7 * f; x = -0.02 * f }
        admire.look(1.15, 0.15, SNAPPY) { x = -0.75 * f; lids = 0.22; tilt = -0.3 * f }
        admire.move(1.98, 0.24, RISE) { turn = 0.0; roll = 0.0; x = 0.0; tip = -11.0; squash = -0.065; y = -0.028 }
        admire.look(1.96, 0.14, SNAPPY) { x = 0.0; lids = 0.0; wide = 0.7; tilt = 0.0 }
        admire.moveTo(2.28, 0.48, SPRING, body)
        admire.lookTo(2.35, 0.2, to = eyes)

        val flourish = FaceScript(body, eyes)   // smooth conducting figure-8 sway
        flourish.move(0.2, 0.55) { turn = 16 * f; tip = -12.0; roll = 8 * f; y = -0.02 }
        flourish.look(0.2, 0.2) { x = 0.6 * f; y = -0.85; wide = 0.35 }
        flourish.move(0.85, 0.6) { turn = -16 * f; tip = 2.0; roll = -8 * f; y = 0.015 }
        flourish.look(0.85, 0.2) { x = -0.6 * f; y = -0.25 }
        flourish.move(1.55, 0.5) { turn = 10 * f; tip = -10.0; roll = 5 * f; y = -0.015 }
        flourish.look(1.55, 0.2) { x = 0.4 * f; y = -0.75 }
        flourish.moveTo(2.15, 0.5, SPRING, body)
        flourish.lookTo(2.15, 0.2, to = eyes)
        return listOf(wiggle.clip(2.3), bounce.clip(2.4), admire.clip(3.0), flourish.clip(2.8))
    }

    private fun replying(f: Double): List<FaceClip> {
        // Facing you warmly as it talks.
        val along = FaceScript()                // conversational nods of varied depth
        nod(along, 0.15, depth = 12.0)
        nod(along, 0.72, depth = 8.0)
        nod(along, 1.3, depth = 11.0)
        along.blink(1.98)

        val sway = FaceScript()                 // warm conversational sway, nods, glance aside
        sway.move(0.12, 0.72) { turn = 14 * f; roll = 6 * f; tip = -2.0 }
        sway.look(0.18, 0.24) { x = 0.45 * f; wide = 0.2 }
        nod(sway, 1.02, depth = 10.0)
        sway.look(1.56, 0.14, SNAPPY) { x = 0.8 * f }
        sway.moveTo(1.88, 0.78, SPRING, FaceBody.REST)
        sway.lookTo(1.94, 0.26, to = FaceEyes.REST)
        sway.blink(2.5)

        val bright = FaceScript()               // perks up brightly on an exciting point, then emphasis nod
        bright.look(0.22, 0.12, SNAPPY) { y = -0.55; wide = 0.75 }
        bright.move(0.24, 0.32, BOUNCY) { squash = -0.075; tip = -9.0; y = -0.036 }
        bright.moveTo(0.86, 0.34, to = FaceBody.REST)
        bright.lookTo(0.9, 0.18, to = FaceEyes.REST)
        nod(bright, 1.32, depth = 12.0)
        bright.blink(1.92)

        val explain = FaceScript()              // gestures gently left then right, keeping eye contact
        explain.move(0.18, 0.55, SPRING) { turn = -14 * f; roll = -5 * f; tip = 4.0 }
        explain.look(0.2, 0.18) { x = -0.35 * f; wide = 0.2 }
        explain.mark(0.55)
        explain.move(1.05, 0.6, SPRING) { turn = 14 * f; roll = 5 * f; tip = 3.0 }
        explain.look(1.08, 0.18) { x = 0.35 * f; wide = 0.25 }
        explain.mark(1.45)
        explain.moveTo(1.86, 0.5, SPRING, FaceBody.REST)
        explain.lookTo(1.9, 0.22, to = FaceEyes.REST)
        nod(explain, 2.38, depth = 8.0)
        return listOf(along.clip(2.4), sway.clip(3.0), bright.clip(2.3), explain.clip(3.0))
    }

    private fun asking(f: Double): List<FaceClip> {
        // Head cocked to one side, wide expectant look at you.
        val body = FaceBody(roll = -11 * f, tip = -4.0)
        val eyes = FaceEyes(y = -0.15, wide = 0.25, tilt = 0.25 * f)
        val hops = FaceScript(body, eyes)       // two springy hops: well?
        hops.blink(0.28)
        hops.look(0.82, 0.14) { wide = 0.75; y = -0.25 }
        hops.mark(hop(hops, 0.75, height = 0.085))
        hops.look(1.48, 0.14) { wide = 0.8; y = -0.28 }
        hops.mark(hop(hops, 1.42, height = 0.085))
        hops.lookTo(2.05, 0.16, to = eyes)
        hops.blink(2.22)

        val tilt = FaceScript(body, eyes)       // curiosity tilt all the way to the other side and back
        tilt.move(0.55, 0.52, BOUNCY) { roll = 12 * f; turn = 10 * f; tip = -6.0 }
        tilt.look(0.55, 0.18, SNAPPY) { x = 0.38 * f; wide = 0.6; this.tilt = -0.45 * f }
        tilt.blink(1.45)
        tilt.moveTo(2.05, 0.55, BOUNCY, body)
        tilt.lookTo(2.05, 0.2, to = eyes)

        val curious = FaceScript(body, eyes)    // leans closer expectantly with wide eyes and a gentle double-blink
        curious.move(0.35, 0.5, SPRING) { roll = -15 * f; tip = -9.0; squash = -0.06; y = -0.028 }
        curious.look(0.35, 0.18) { wide = 0.85; y = -0.22; this.tilt = 0.45 * f }
        curious.doubleBlink(1.15)
        curious.moveTo(2.05, 0.52, SPRING, body)
        curious.lookTo(2.05, 0.22, to = eyes)
        return listOf(hops.clip(2.6), tilt.clip(3.2), curious.clip(2.8))
    }

    private enum class Trick { PLAIN, CARTWHEEL, PIROUETTE }

    private fun done(f: Double): List<FaceClip> {
        // Celebratory jump (plain, cartwheel, or pirouette), eyes bright and up; landing at 0.66 s, leans back pleased
        // and blinks twice warmly at you.
        fun jump(trick: Trick): FaceClip {
            val spinRoll = if (trick == Trick.CARTWHEEL) 360 * f else 0.0
            val spinTurn = if (trick == Trick.PIROUETTE) 360 * f else 0.0
            val script = FaceScript()
            script.look(0.04, 0.14, SNAPPY) { y = -0.65; wide = 0.85 }
            script.move(0.0, 0.16, G) { squash = 0.11; y = 0.02 }
            script.move(0.16, 0.26, RISE) { y = -0.19; squash = -0.095; tip = -10.0; roll = spinRoll * 0.55; turn = spinTurn * 0.55 }
            script.move(0.42, 0.24, DROP) { y = 0.0; squash = 0.11; tip = 2.0; roll = spinRoll; turn = spinTurn }
            script.mark(0.66)
            script.move(0.66, 0.3, SPRING) { squash = 0.0; tip = 0.0 }
            script.move(1.0, 0.34) { tip = -9.0; roll = spinRoll + 7 * f }
            // Settles cleanly back to rest well before `length`.
            script.move(1.58, 0.42, G) { tip = 0.0; roll = spinRoll; turn = spinTurn }
            script.look(0.78, 0.2, G) { y = 0.0; wide = 0.3 }
            script.doubleBlink(1.10)
            script.lookTo(1.70, 0.22, G, FaceEyes.REST)
            return script.clip(BotMood.DONE.length)
        }
        return listOf(jump(Trick.PLAIN), jump(Trick.CARTWHEEL), jump(Trick.PIROUETTE))
    }

    private fun failed(f: Double): List<FaceClip> {
        // Routine 0: sharp flinch and "no!" head-shake with eyes screwed shut, then a defeated droop that settles.
        val shake = FaceScript()
        shake.look(0.0, 0.1, DROP) { lids = 0.95 }
        shake.move(0.02, 0.15, SNAPPY) { x = -0.036 * f; turn = -22 * f; roll = -6 * f }
        shake.move(0.17, 0.19, SNAPPY) { x = 0.036 * f; turn = 20 * f; roll = 6 * f }
        shake.move(0.36, 0.17, SNAPPY) { x = -0.018 * f; turn = -10 * f; roll = -3 * f }
        shake.move(0.53, 0.16) { x = 0.0; turn = 0.0; roll = 0.0 }
        shake.move(0.7, 0.36) { tip = 17.0; y = 0.045; squash = 0.065 }
        shake.look(0.72, 0.26) { y = 0.65; lids = 0.52 }
        shake.moveTo(1.18, 0.36, G, FaceBody.REST)
        shake.lookTo(1.22, 0.26, G, FaceEyes.REST)

        // Routine 1: startled recoil hop-back, quick shudder, then weary tilted slump that settles.
        val recoil = FaceScript()
        recoil.look(0.0, 0.09, DROP) { lids = 0.95 }
        recoil.move(0.02, 0.14, RISE) { y = -0.04; tip = -10.0; squash = -0.05; x = -0.024 * f; turn = -14 * f }
        recoil.move(0.16, 0.16, SNAPPY) { y = 0.0; tip = 0.0; squash = 0.03; x = 0.028 * f; turn = 16 * f; roll = 4 * f }
        recoil.move(0.32, 0.16, SNAPPY) { x = -0.016 * f; turn = -9 * f; roll = -2 * f; squash = 0.0 }
        recoil.move(0.48, 0.16) { x = 0.0; turn = 0.0; roll = 0.0 }
        recoil.move(0.68, 0.36) { tip = 16.0; roll = 9 * f; y = 0.042; squash = 0.06 }
        recoil.look(0.7, 0.26) { y = 0.6; lids = 0.5; tilt = -0.3 * f }
        recoil.moveTo(1.18, 0.36, G, FaceBody.REST)
        recoil.lookTo(1.22, 0.26, G, FaceEyes.REST)
        return listOf(shake.clip(BotMood.FAILED.length), recoil.clip(BotMood.FAILED.length))
    }
}

/** A pose at a moment of a loop. */
data class FaceSample(var at: Double, val body: FaceBody, val eyes: FaceEyes)

/**
 * The routines one face plays for a mood, in its own shuffled order: twice through, never the same one twice running,
 * or the one routine of a once-only mood. Faces of the same bot given the same seed play the same order.
 */
class FaceLoop(mood: BotMood, facing: Int, seed: Long) {
    val clips: List<FaceClip>
    /** When each routine starts. */
    val starts: List<Double>
    val period: Double

    init {
        val all = FaceRoutines.clips(mood, facing)
        val dice = FaceDice(seed)
        val order: List<Int> = if (mood.once || all.size == 1) {
            listOf(dice.int(0, all.size))
        } else {
            fun shuffled(): List<Int> {
                val picks = all.indices.toMutableList()
                for (i in picks.indices.reversed()) {
                    val j = dice.int(0, i + 1)
                    val t = picks[i]; picks[i] = picks[j]; picks[j] = t
                }
                return picks
            }
            val first = shuffled()
            var second = shuffled()
            for (i in 0 until 12) {
                if (second.first() == first.last() || second.last() == first.first()) second = shuffled()
            }
            first + second
        }
        clips = order.map { all[it] }
        var clock = 0.0
        val s = ArrayList<Double>()
        for (clip in clips) { s.add(clock); clock += clip.length }
        starts = s
        period = clock
    }

    /** Every beat a light may flash on, in loop time. */
    val marks: List<Double> get() = clips.indices.flatMap { i -> clips[i].marks.map { it + starts[i] } }

    /** The pose [t] seconds in (wrapping round). */
    fun pose(t: Double): Pair<FaceBody, FaceEyes> {
        var u = t % period
        if (u < 0) u += period
        val index = starts.indexOfLast { it <= u }.coerceAtLeast(0)
        return clips[index].body(u - starts[index]) to clips[index].eyes(u - starts[index])
    }

    /** The loop sampled about [rate] times a second, each routine on its own even steps. */
    fun samples(rate: Double = 30.0): List<FaceSample> {
        val out = ArrayList<FaceSample>()
        for (i in clips.indices) {
            val clip = clips[i]
            val start = starts[i]
            for (t in clip.times(rate)) {
                if (out.isEmpty() || start + t > out.last().at + 1e-9) out.add(FaceSample(start + t, clip.body(t), clip.eyes(t)))
            }
        }
        if (out.isNotEmpty()) {
            out[0].at = 0.0
            out[out.size - 1].at = period
        }
        return out
    }

    /**
     * The loop as a soft body plays it (a Shapes head's), [rate] times a second: the body follows the routine on a
     * spring that never runs past and back, the eyes lead it (where they look is kept in the world: a look plus the
     * body's own turn and tip), and it breathes slowly under it all. Blinks keep their own timing. A loop's runs on from
     * its end into its start; one played [once] starts where the routine does.
     */
    fun softSamples(once: Boolean, rate: Double = 60.0): List<FaceSample> {
        val raw = samples(rate)
        if (raw.size <= 1) return raw
        val targets = raw.map {
            doubleArrayOf(it.body.x, it.body.y, it.body.roll, it.body.turn, it.body.tip, it.body.squash, it.eyes.x, it.eyes.y, it.eyes.wide, it.eyes.tilt)
        }
        for (i in 1 until targets.size) {
            for (c in 2..4) {
                while (targets[i][c] - targets[i - 1][c] > 180) targets[i][c] -= 360
                while (targets[i][c] - targets[i - 1][c] < -180) targets[i][c] += 360
            }
        }
        for (t in targets) {
            t[6] += t[3] / FaceEyes.ACROSS
            t[7] += t[4] / FaceEyes.DOWN
        }
        val targetWrap = DoubleArray(10) { targets.last()[it] - targets[0][it] }
        val omega = doubleArrayOf(4.4, 4.4, 2.8, 2.8, 2.8, 4.4, 6.2, 6.2, 5.2, 4.6).map { 2 * PI * it }
        val omega2 = doubleArrayOf(6.8, 6.8, 4.8, 4.8, 4.8, 6.8, 9.5, 9.5, 8.0, 7.2).map { 2 * PI * it }
        val angles = intArrayOf(2, 3, 4, 6, 7)

        fun filter(input: List<DoubleArray>, freq: List<Double>): List<DoubleArray> {
            val wrap = DoubleArray(10) { input.last()[it] - input[0][it] }
            var at = input[0].copyOf()
            val speed = DoubleArray(10)
            val res = ArrayList<DoubleArray>(raw.size)
            fun step(i: Int) {
                val dt = raw[i + 1].at - raw[i].at
                if (dt <= 0) return
                val t0 = input[i]
                val t1 = input[i + 1]
                for (c in 0 until 10) {
                    val w = freq[c]
                    val e = exp(-w * dt)
                    val m = 0.5 * (t0[c] + t1[c])
                    val dx = at[c] - m
                    val c2 = speed[c] + w * dx
                    at[c] = m + (dx + c2 * dt) * e
                    speed[c] = (speed[c] - w * c2 * dt) * e
                }
            }
            if (!once) {
                // Warming up the final 3.2 s of the loop converges the periodic state.
                val warmup = min(period, 3.2)
                val warmStart = raw.indexOfFirst { it.at >= period - warmup }.let { if (it < 0) 0 else it }
                at = input[warmStart].copyOf()
                for (i in warmStart until raw.size - 1) step(i)
                for (c in angles) at[c] -= wrap[c]
                if (period < 3.2) {
                    for (i in 0 until raw.size - 1) step(i)
                    for (c in angles) at[c] -= wrap[c]
                }
            }
            for (i in 0 until raw.size - 1) {
                res.add(at.copyOf())
                step(i)
            }
            if (!once) {
                val closed = res[0].copyOf()
                for (c in angles) closed[c] += wrap[c]
                res.add(closed)
            } else {
                res.add(at.copyOf())
            }
            return res
        }
        val stage1 = filter(targets, omega)
        val out = filter(stage1, omega2)
        // A once-only routine settles cleanly to its exact resting end pose with zero velocity and acceleration.
        if (once) {
            val finalTarget = targets.last()
            val settleWindow = min(0.32, period * 0.25)
            val settleStart = period - settleWindow
            for (i in raw.indices) {
                if (raw[i].at <= settleStart) continue
                val w = FaceBody.quintic((raw[i].at - settleStart) / max(settleWindow, 1e-6))
                for (c in 0 until 10) out[i][c] += (finalTarget[c] - out[i][c]) * w
            }
            for (c in 0 until 10) out[out.size - 1][c] = finalTarget[c]
        }
        // A gentle breath about every 3.4 s (a whole number a loop, so it joins up).
        val breaths = if (once) 0.0 else max(1.0, roundHalfAway(period / 3.4))
        val lastIndex = raw.size - 1
        val baseSway = if (once) 0.0 else sin(0.65)
        val result = ArrayList<FaceSample>(raw.size)
        for (i in raw.indices) {
            val sample = raw[i]
            val c = out[i]
            val seam = !once && (i == 0 || i == lastIndex)
            val phase = 2 * PI * breaths * sample.at / period
            val breath = if (seam) 0.0 else sin(phase)
            val sway = if (once) 0.0 else if (seam) baseSway else sin(phase + 0.65)
            result.add(
                FaceSample(
                    sample.at,
                    FaceBody(c[0], c[1] - 0.004 * breath, c[2] + 0.8 * sway, c[3], c[4] - 0.5 * breath, c[5] - 0.015 * breath),
                    FaceEyes(c[6] - c[3] / FaceEyes.ACROSS, c[7] - c[4] / FaceEyes.DOWN, sample.eyes.lids, c[8], c[9]),
                ),
            )
        }
        if (!once) {
            val first = result[0]
            val end = first.body.copy()
            end.roll += targetWrap[2]; end.turn += targetWrap[3]; end.tip += targetWrap[4]
            result[lastIndex] = FaceSample(period, end, first.eyes.copy())
        }
        return result
    }

    companion object {
        /** Linearly interpolated pose at [t] in [samples] ([period] long), wrapping unless [once], clamping when [once]. */
        fun interpolated(samples: List<FaceSample>, t: Double, period: Double, once: Boolean): Pair<FaceBody, FaceEyes> {
            if (samples.isEmpty()) return FaceBody.REST to FaceEyes.REST
            if (samples.size == 1 || period <= 0) return samples[0].body to samples[0].eyes
            val (low, k) = locate(samples, t, period, once) ?: return edge(samples, t, period, once)
            val a = samples[low]
            val b = samples[low + 1]
            return a.body.mixed(b.body, k) to a.eyes.mixed(b.eyes, k)
        }

        private fun edge(samples: List<FaceSample>, t: Double, period: Double, once: Boolean): Pair<FaceBody, FaceEyes> {
            val u = wrapTime(t, period, once)
            val s = if (u <= samples[0].at) samples[0] else samples.last()
            return s.body to s.eyes
        }

        internal fun wrapTime(t: Double, period: Double, once: Boolean): Double {
            var u = if (once) min(max(t, 0.0), period) else t % period
            if (u < 0) u += period
            return u
        }

        /** The sample before [t] and how far on to the next, or null at either end. */
        internal fun locate(samples: List<FaceSample>, t: Double, period: Double, once: Boolean): Pair<Int, Double>? {
            val u = wrapTime(t, period, once)
            if (u <= samples[0].at) return null
            val last = samples.size - 1
            if (u >= samples[last].at) return null
            var low = 0
            var high = last
            while (low + 1 < high) {
                val mid = (low + high) ushr 1
                if (samples[mid].at <= u) low = mid else high = mid
            }
            val span = samples[high].at - samples[low].at
            return low to (if (span > 1e-12) (u - samples[low].at) / span else 0.0)
        }
    }
}

/**
 * How a Shapes head's soft body goes on moving after the body does: it squashes as it takes off and lands, stretches in
 * the air, leans on past the end of each swing and settles, once, softly. [squash] as FaceBody's; [lean] how far its top
 * runs on sideways, as a share of how high it is (+ right).
 */
data class FaceJelly(val squash: Double = 0.0, val lean: Double = 0.0) {
    companion object {
        val REST = FaceJelly()

        /** Its wobble at each of [samples] (a loop [period] long): a damped spring each way. */
        fun follow(samples: List<FaceSample>, period: Double, once: Boolean): List<FaceJelly> {
            if (samples.size <= 1) return samples.map { REST }
            val degree = PI / 180
            val omega = 2 * PI * 2.0
            val damping = 0.82
            val n = samples.size - 1
            val raw = Array(n) { i ->
                val a = samples[i]
                val b = samples[i + 1]
                val span = max(b.at - a.at, 1e-6)
                val vy = (b.body.y - a.body.y) / span
                doubleArrayOf(
                    -0.075 * (sqrt(vy * vy + 0.01) - 0.1),
                    ((b.body.squash - a.body.squash) * 1.45 + (b.body.tip - a.body.tip) * degree * 0.55) / span,
                    (b.body.x - a.body.x) * 4.5 / span,
                    ((b.body.roll - a.body.roll) * 2.2 + (b.body.turn - a.body.turn) * 1.05) * degree / span,
                )
            }
            // Light 3-tap smoothing on velocities.
            val speeds = Array(n) { i ->
                val p = raw[if (once) max(0, i - 1) else (i - 1 + n) % n]
                val c = raw[i]
                val q = raw[if (once) min(n - 1, i + 1) else (i + 1) % n]
                DoubleArray(4) { 0.25 * p[it] + 0.5 * c[it] + 0.25 * q[it] }
            }
            var sqAt = 0.0
            var sqSpeed = 0.0
            var leanAt = 0.0
            var leanSpeed = 0.0
            var before = if (once) DoubleArray(4) else speeds[n - 1]
            fun advance(i: Int) {
                val speed = speeds[i]
                // A change in speed pushes the soft body the other way.
                sqSpeed -= speed[1] - before[1]
                leanSpeed -= speed[2] - before[2] + speed[3] - before[3]
                before = speed
                val span = samples[i + 1].at - samples[i].at
                val steps = max(1, ceil(span * 120).toInt())
                val dt = span / steps
                repeat(steps) {
                    sqSpeed += (-omega * omega * (sqAt - speed[0]) - 2 * damping * omega * sqSpeed) * dt
                    sqAt += sqSpeed * dt
                    leanSpeed += (-omega * omega * leanAt - 2 * damping * omega * leanSpeed) * dt
                    leanAt += leanSpeed * dt
                }
            }
            if (!once) {
                val warmup = min(period, 4.2)
                val warmStart = samples.indexOfFirst { it.at >= period - warmup }.let { if (it < 0) 0 else it }
                before = speeds[(warmStart - 1 + n) % n]
                for (i in warmStart until n) advance(i)
                if (period < 4.2) for (i in 0 until n) advance(i)
            }
            val out = ArrayList<FaceJelly>(samples.size)
            for (i in 0 until n) {
                out.add(FaceJelly(sqAt, leanAt))
                advance(i)
            }
            out.add(if (!once) out[0] else FaceJelly(sqAt, leanAt))
            // Eased to a limit, not cut off at it; a once-only wobble eased out by its end.
            fun limit(v: Double, most: Double) = most * tanh(v / most)
            val result = samples.indices.map { i ->
                val j = out[i]
                val fade = if (once) FaceBody.quintic((period - samples[i].at) / 0.4) else 1.0
                // `+ 0.0` keeps a faded-out −0.0 equal to rest (Kotlin's data-class equality tells them apart; Swift's doesn't).
                FaceJelly(limit(j.squash, if (j.squash < 0) 0.16 else 0.2) * fade + 0.0, limit(j.lean, 0.14) * fade + 0.0)
            }.toMutableList()
            if (!once) result[result.size - 1] = result[0]
            return result
        }

        /** Linearly interpolated wobble at [t] in [wobble] ([samples] timestamps, [period] long). */
        fun interpolated(wobble: List<FaceJelly>, samples: List<FaceSample>, t: Double, period: Double, once: Boolean): FaceJelly {
            if (wobble.size != samples.size || wobble.isEmpty()) return REST
            if (wobble.size == 1 || period <= 0) return wobble[0]
            val (low, k) = FaceLoop.locate(samples, t, period, once)
                ?: return if (FaceLoop.wrapTime(t, period, once) <= samples[0].at) wobble[0] else wobble.last()
            val a = wobble[low]
            val b = wobble[low + 1]
            return FaceJelly(a.squash + (b.squash - a.squash) * k, a.lean + (b.lean - a.lean) * k)
        }
    }
}
