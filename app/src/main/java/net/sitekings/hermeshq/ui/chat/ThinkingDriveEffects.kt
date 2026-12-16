package net.sitekings.hermeshq.ui.chat

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThinkingDrive
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal fun beatRate(drive: ThinkingDrive, fraction: Float): Float {
    val heat = fraction.coerceIn(0f, 1f)
    return when (drive) {
        ThinkingDrive.AFTERBURNER -> 1.6f + 20.4f * heat * heat
        ThinkingDrive.LIGHTSPEED -> 2.5f + 25.5f * heat * heat
        ThinkingDrive.CALM -> 0f
    }
}

/** A single beat clock for the motor, nozzle and light. Never replay missed beats after a slow frame. */
internal class DrivePulse(private val drive: ThinkingDrive) {
    var strength by mutableFloatStateOf(0f)
        private set
    var flare by mutableFloatStateOf(0f)
        private set
    var boost by mutableFloatStateOf(0f)
        private set
    var phase by mutableFloatStateOf(0f)
        private set
    private var beat = 0f
    private var atTop = false

    fun advance(dt: Float, heat: Float, held: Boolean): Boolean {
        strength = (strength + dt * if (held) 8f else -1.35f).coerceIn(0f, 1f)
        flare = (flare - dt * 6f).coerceAtLeast(0f)
        boost = (boost - dt * 1.5f).coerceAtLeast(0f)
        phase = (phase + dt * (0.4f + 2.8f * heat * heat)) % 1f
        if (!held) return false
        val hit = heat >= 0.999f && !atTop
        atTop = heat >= 0.999f
        if (hit) boost = 1f
        beat += dt * beatRate(drive, heat)
        if (!hit && beat < 1f) return false
        beat = if (hit) 0f else beat % 1f
        flare = 1f
        return true
    }
}

private val touchAudio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

/** Short, non-repeating envelopes: no motor can remain running on cancellation or sheet disposal. */
@Suppress("DEPRECATION")
private fun knock(view: View, drive: ThinkingDrive, heat: Float) {
    val ctx = view.context
    if (!view.isHapticFeedbackEnabled || !AppPrefs.get(ctx).haptics.value ||
        Settings.System.getInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
    val motor = ctx.getSystemService(Vibrator::class.java)
    if (motor == null || !motor.hasAmplitudeControl()) {
        driveHaptic(view, drive, heat)
        return
    }
    val fire = drive == ThinkingDrive.AFTERBURNER
    val punch = if (fire) 0.45f + 0.55f * heat else 0.25f + 0.60f * heat
    val hum = if (fire) 0.15f + 0.40f * heat else 0.12f + 0.63f * heat
    val durations = if (fire) longArrayOf(14, 21) else longArrayOf(7, 18)
    val amplitudes = intArrayOf((255 * punch).toInt(), (255 * hum).toInt())
    try {
        motor.vibrate(VibrationEffect.createWaveform(durations, amplitudes, -1), touchAudio)
    } catch (_: SecurityException) {
        driveHaptic(view, drive, heat)
    }
}

/** Attach to this dialog's decor, not the clipped model card. The overlay never receives input. */
@Composable
internal fun rememberDriveEffects(drive: ThinkingDrive, interaction: MutableInteractionSource, fraction: Float, still: Boolean): DriveSky {
    val view = LocalView.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val dragging by interaction.collectIsDraggedAsState()
    val held by rememberUpdatedState(dragging)
    val heat by rememberUpdatedState(fraction)
    val sky = remember(view, drive, still, focused) { DriveSky(drive, view.resources.displayMetrics.density) }
    LaunchedEffect(sky, dragging) {
        if (!focused || drive == ThinkingDrive.CALM || (!held && sky.pulse.strength == 0f)) return@LaunchedEffect
        val root = view.rootView
        val animate = !still && ValueAnimator.areAnimatorsEnabled()
        if (animate) {
            sky.setBounds(0, 0, root.width, root.height)
            root.overlay.add(sky)
        }
        try {
            var last = withFrameNanos { it }
            while (held || (animate && sky.pulse.strength > 0f)) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.08f)
                last = now
                if (!view.isAttachedToWindow || !view.hasWindowFocus()) break
                if (sky.pulse.advance(dt, heat, held)) knock(view, drive, heat)
                if (animate) sky.step(dt, heat, held)
            }
        } finally {
            if (animate) root.overlay.remove(sky)
        }
    }
    return sky
}

internal class DriveSky(private val drive: ThinkingDrive, private val dp: Float) : Drawable() {
    val pulse = DrivePulse(drive)
    var knob = Offset.Zero
    var direction = 1f
    private val fire = drive == ThinkingDrive.AFTERBURNER
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val random = Random(82)
    private var heat = 0f
    private var budget = 0f
    private var next = 0
    private val glow = RadialGradient(0f, 0f, 1f,
        if (fire) intArrayOf(0xffff8c18.toInt(), 0xffe53615.toInt(), 0x00d32212)
        else intArrayOf(0xff6faaff.toInt(), 0xff5135df.toInt(), 0x00153090),
        floatArrayOf(0f, 0.43f, 1f), Shader.TileMode.CLAMP)
    private class Spark {
        var x = 0f; var y = 0f; var vx = 0f; var vy = 0f; var life = 0f; var size = 0f
        var exhaust = false
    }
    private val sparks = Array(320) { Spark() }

    fun step(dt: Float, level: Float, held: Boolean) {
        heat = level
        if (held) budget += dt * (10f + 145f * level * level + 250f * pulse.boost)
        while (budget >= 1f) {
            budget--
            val p = sparks[next++ % sparks.size]
            p.exhaust = fire && random.nextFloat() < 0.42f
            p.life = 1f
            p.size = dp * (0.6f + random.nextFloat() * 1.8f)
            p.x = knob.x; p.y = knob.y
            val speed = dp * (0.45f + level + pulse.boost) * (0.5f + random.nextFloat())
            if (!fire) {
                val angle = random.nextFloat() * 6.2832f
                p.vx = cos(angle) * speed * 230f; p.vy = sin(angle) * speed * 230f
            } else if (p.exhaust) {
                p.vx = -direction * speed * 210f; p.vy = (random.nextFloat() - 0.65f) * 132f * dp
            } else {
                p.x = bounds.width() * random.nextFloat()
                p.y -= (40f + random.nextFloat() * 105f) * dp
                p.vx = (random.nextFloat() - 0.5f) * 52f * dp; p.vy = -speed * 124f
            }
        }
        for (p in sparks) if (p.life > 0f) {
            p.life -= dt * if (p.exhaust) 2.6f else 0.52f
            p.x += p.vx * dt; p.y += p.vy * dt
            if (fire) p.vy += dt * dp * if (p.exhaust) 330f else -40f
            else { p.vx *= 1f + dt * 2f; p.vy *= 1f + dt * 2f }
        }
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val h = heat * pulse.strength
        if (pulse.strength <= 0f) return
        paint.color = 0xff060212.toInt(); paint.alpha = (h * if (fire) 40 else 85).toInt()
        canvas.drawRect(bounds, paint)
        val radius = dp * (120f + 310f * heat + 50f * pulse.flare)
        canvas.save()
        canvas.translate(knob.x, knob.y); canvas.scale(radius, radius)
        paint.shader = glow
        paint.alpha = ((if (fire) 112f else 75f) * h * (0.85f + 0.15f * pulse.flare)).toInt()
        canvas.drawCircle(0f, 0f, 1f, paint)
        paint.shader = null
        canvas.restore()
        if (pulse.boost > 0f) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * dp
            paint.color = if (fire) 0xffffe39b.toInt() else 0xffd5efff.toInt()
            paint.alpha = (185 * pulse.boost * pulse.strength).toInt()
            canvas.drawCircle(knob.x, knob.y, dp * (18 + 112 * (1 - pulse.boost)), paint)
            paint.style = Paint.Style.FILL
        }
        for (p in sparks) if (p.life > 0f) {
            val intensity = p.life * pulse.strength
            paint.color = if (fire) 0xffff7820.toInt() else 0xff76adff.toInt()
            paint.alpha = (50 * intensity).toInt()
            canvas.drawCircle(p.x, p.y, p.size * 2.4f, paint)
            paint.color = if (fire) 0xffffdc82.toInt() else 0xffe3f7ff.toInt()
            paint.alpha = (245 * intensity).toInt()
            if (!fire || p.exhaust) {
                val trail = if (fire) 0.026f else 0.007f + heat * heat * 0.095f
                paint.strokeWidth = p.size * 0.72f
                canvas.drawLine(p.x, p.y, p.x - p.vx * trail, p.y - p.vy * trail, paint)
            } else canvas.drawCircle(p.x, p.y, p.size, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
