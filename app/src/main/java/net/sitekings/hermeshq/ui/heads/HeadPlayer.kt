package net.sitekings.hermeshq.ui.heads

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.FaceBody
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.AppPrefs
import kotlin.math.max

/**
 * Plays one head's act. Its frame time is the only state a frame changes, and only the head's draw reads it, so a frame
 * redraws that head and recomposes nothing. A loop's time is the shared clock plus the bot's phase, so every face of the
 * same bot (its row and its chat's header) moves together and different bots don't move in step; a once-only mood
 * plays from when it began. Going into an act, out of it, or from one mood to another is a C² bridge from where the face
 * was (upstream `bridgeLength`, 0.32 s).
 */
internal class HeadPlayer {
    /** The frame being drawn, System.nanoTime base (Choreographer frame times share it). */
    var frameNanos by mutableLongStateOf(0L)
    private var data: HeadMotionData? = null
    private var phase = 0.0
    private var began = 0.0
    private var bodyScale = 1.0
    private var timeScale = 1.0
    private var from: HeadPose = HeadPose.REST
    private var bridgeAt = 0.0
    /** The pose drawn last, which a bridge starts from. */
    private var last: HeadPose = HeadPose.REST

    /** Whether there is anything to draw but the still head: acting, or settling back to rest. */
    val busy: Boolean get() = data != null || (bridgeAt > 0 && seconds() - bridgeAt < HEAD_BRIDGE * timeScale)

    private fun seconds() = frameNanos / 1e9

    fun start(motion: HeadMotionData, phase: Double, bodyScale: Double, timeScale: Double, nowNanos: Long) {
        frameNanos = nowNanos
        val now = seconds()
        if (data?.mood == motion.mood && data?.seed == motion.seed) return
        from = last
        bridgeAt = now
        began = now
        data = motion
        this.phase = phase
        this.bodyScale = bodyScale
        this.timeScale = timeScale
    }

    fun stop(nowNanos: Long) {
        if (data == null) return
        frameNanos = nowNanos
        from = last
        bridgeAt = seconds()
        data = null
    }

    /** The pose for the frame being drawn: read only while drawing. */
    fun pose(): HeadPose {
        val now = seconds()
        val k = FaceBody.quintic((now - bridgeAt) / (HEAD_BRIDGE * timeScale))
        val motion = data
        val pose = if (motion == null) {
            HeadPose.mix(from, HeadPose.REST, k)
        } else {
            val t = if (motion.once) (now - began) / timeScale else now / timeScale + phase
            val live = motion.pose(t, bodyScale)
            if (k >= 1) live else HeadPose.mix(from, live, k)
        }
        last = pose
        return pose
    }
}

/** How heads may move here and now (see [LocalHeadMotion]). */
internal enum class HeadMotionMode { STILL, SAVING, FULL }

/** [liveWork]: a busy chat header, kept moving (at 30 Hz) under Power Saver as iOS keeps it in Low Power Mode. */
@Composable
internal fun headMotionMode(liveWork: Boolean): HeadMotionMode {
    if (!LocalHeadMotion.current) return HeadMotionMode.STILL
    val context = LocalContext.current
    if (animatorScale(context) == 0f) return HeadMotionMode.STILL
    val prefs = remember(context) { AppPrefs.get(context.applicationContext) }
    val saver by prefs.powerSaver.collectAsState()
    val saving = remember(saver) { prefs.decorativeStill(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    return when {
        !state.isAtLeast(Lifecycle.State.STARTED) -> HeadMotionMode.STILL
        !saving -> HeadMotionMode.FULL
        liveWork -> HeadMotionMode.SAVING
        else -> HeadMotionMode.STILL
    }
}

/** The system's animator duration scale (Developer options, or Remove Animations: 0). */
internal fun animatorScale(context: Context): Float =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)

/**
 * The player for a head acting out [mood] (null: at rest), or null while it is still. Frames run only while it acts or
 * settles; a head off screen leaves composition and stops, and one in a backgrounded app is held still.
 */
@Composable
internal fun rememberHeadPlayer(head: Head, profile: String?, mood: BotMood?, liveWork: Boolean): HeadPlayer? {
    val mode = headMotionMode(liveWork)
    val target = if (mode != HeadMotionMode.STILL) mood else null
    val context = LocalContext.current
    val player = remember { HeadPlayer() }
    var playing by remember { mutableStateOf(false) }
    val seed = headMotionSeed(profile, head)
    val bodyScale = if (head.tile != "none") 0.72 else 1.0
    // Upstream plays faces at 30 Hz when saving power.
    val step = if (mode == HeadMotionMode.SAVING) 33_000_000L else 0L
    LaunchedEffect(target, seed, bodyScale, step) {
        if (target != null) {
            val motion = withContext(Dispatchers.Default) { HeadMotionData.of(target, seed) }
            player.start(motion, headMotionPhase(profile), bodyScale, max(animatorScale(context), 0.01f).toDouble(), System.nanoTime())
        } else {
            player.stop(System.nanoTime())
        }
        var lastFrame = 0L
        while (player.busy) {
            // Infinite: a UI test's clock never runs it, so tests and screenshots keep the still head.
            withInfiniteAnimationFrameNanos { n ->
                if (n - lastFrame >= step) {
                    lastFrame = n
                    player.frameNanos = n
                }
            }
            playing = true
        }
        playing = false
    }
    return if (playing) player else null
}
