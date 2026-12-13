package net.sitekings.hermeshq.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.net.GatewayHttp
import java.io.File

/**
 * The one memo player (1x-voice §6.4): one at a time, starting a memo pauses the one playing; ended resets to 0;
 * pausing or finishing gives the audio focus back. Progress ticks only while playing. Main thread only.
 */
object MemoPlayer {
    data class State(
        val path: String? = null,
        val playing: Boolean = false,
        val loading: Boolean = false,
        /** Seconds played (also while paused part way). */
        val position: Double = 0.0,
        val duration: Double = 0.0,
        val speed: Float = 1f,
        /** Paths whose file couldn't be fetched this launch ("Couldn’t load audio · Retry"). */
        val failed: Set<String> = emptySet(),
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val main = Handler(Looper.getMainLooper())
    private val scope: CoroutineScope = MainScope()
    private var player: MediaPlayer? = null
    private var loading: Job? = null
    /** Runs when playback starts (a live conversation mutes itself, §6.8). */
    var onPlaybackStarted: (() -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (!_state.value.playing) return
            _state.value = _state.value.copy(position = runCatching { p.currentPosition / 1000.0 }.getOrDefault(_state.value.position))
            main.postDelayed(this, 50)
        }
    }

    fun isPlaying(path: String) = _state.value.path == path && _state.value.playing

    /** Play/Pause for one memo. [at] seeks to a fraction first (a tap or a drag on the waveform). */
    fun toggle(path: String, files: MemoFiles, http: GatewayHttp?, profile: String, speed: Float, at: Double? = null) {
        val s = _state.value
        if (s.path == path && player != null && at == null) {
            if (s.playing) pause() else resume(speed)
            return
        }
        if (s.path == path && player != null && at != null) { seek(at); if (!s.playing) resume(speed); return }
        stop()
        _state.value = State(path = path, loading = true, speed = speed, failed = s.failed - path)
        loading = scope.launch {
            val file = try { files.resolve(path, http, profile) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.value = State(failed = _state.value.failed + path, error = "Couldn’t load audio")
                return@launch
            }
            start(path, file, speed, at)
        }
    }

    /** Review: play a local take. */
    fun toggleLocal(file: File, speed: Float = 1f) {
        val s = _state.value
        if (s.path == file.absolutePath && player != null) { if (s.playing) pause() else resume(speed); return }
        stop()
        start(file.absolutePath, file, speed, null)
    }

    private fun start(path: String, file: File, speed: Float, at: Double?) {
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.absolutePath)
            p.prepare()
        } catch (e: Exception) {
            p.release()
            _state.value = State(failed = _state.value.failed + path, error = "This phone couldn’t play the recording.")
            VoiceEvents.note("memo playback failed: ${e.javaClass.simpleName}")
            return
        }
        if (!VoiceAudio.acquire(VoiceAudio.Owner.MEMO_PLAYBACK) { forGood -> if (forGood) pause() }) {
            p.release()
            _state.value = State(error = "Voice is in use.")
            return
        }
        player = p
        val duration = p.duration / 1000.0
        p.setOnCompletionListener { ended() }
        at?.let { p.seekTo((it.coerceIn(0.0, 1.0) * p.duration).toInt()) }
        applySpeed(p, speed)
        p.start()
        _state.value = State(path = path, playing = true, position = p.currentPosition / 1000.0, duration = duration, speed = speed, failed = _state.value.failed)
        onPlaybackStarted?.invoke()
        main.post(tick)
    }

    private fun applySpeed(p: MediaPlayer, speed: Float) {
        runCatching { p.playbackParams = (p.playbackParams ?: PlaybackParams()).setSpeed(speed) }
    }

    fun setSpeed(speed: Float) {
        _state.value = _state.value.copy(speed = speed)
        val p = player ?: return
        if (_state.value.playing) applySpeed(p, speed)
    }

    fun seek(fraction: Double) {
        val p = player ?: return
        val ms = (fraction.coerceIn(0.0, 1.0) * p.duration).toInt()
        p.seekTo(ms)
        _state.value = _state.value.copy(position = ms / 1000.0)
    }

    private fun resume(speed: Float) {
        val p = player ?: return
        if (!VoiceAudio.acquire(VoiceAudio.Owner.MEMO_PLAYBACK) { forGood -> if (forGood) pause() }) return
        applySpeed(p, speed)
        p.start()
        _state.value = _state.value.copy(playing = true, speed = speed)
        onPlaybackStarted?.invoke()
        main.post(tick)
    }

    fun pause() {
        val p = player ?: return
        runCatching { p.pause() }
        _state.value = _state.value.copy(playing = false, position = runCatching { p.currentPosition / 1000.0 }.getOrDefault(_state.value.position))
        VoiceAudio.release(VoiceAudio.Owner.MEMO_PLAYBACK)
    }

    private fun ended() {
        player?.release()
        player = null
        _state.value = State(failed = _state.value.failed)
        VoiceAudio.release(VoiceAudio.Owner.MEMO_PLAYBACK)
    }

    /** Recording starting, the chat screen leaving, the app leaving the screen, sign-out. */
    fun stop() {
        loading?.cancel()
        loading = null
        main.removeCallbacks(tick)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        if (_state.value.path != null) _state.value = State(failed = _state.value.failed)
        VoiceAudio.release(VoiceAudio.Owner.MEMO_PLAYBACK)
    }
}
