package net.sitekings.hermeshq.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The audio session owners of docs/spec/3x-talk.md §10.1, on Android: audio focus per owner, who holds it, and the
 * screen kept awake (§10.2). Every acquire, release and loss is a [VoiceEvents] line.
 */
object VoiceAudio {
    enum class Owner(val words: String, val recording: Boolean) {
        MEMO_RECORDING("voice memo", true),
        MEMO_PLAYBACK("memo playback", false),
        CONVERSATION("conversation", true),
        DICTATION("dictation", true),
        SPEECH("read aloud", false),
        DIAGNOSTICS("diagnostics", true),
    }

    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val requests = HashMap<Owner, AudioFocusRequest>()
    private val losers = HashMap<Owner, (Boolean) -> Unit>()

    private val _holders = MutableStateFlow<Set<Owner>>(emptySet())
    val holders: StateFlow<Set<Owner>> = _holders

    /** Written by the activity on screen: keeps its window awake. */
    @Volatile var screenAwakeWriter: ((Boolean) -> Unit)? = null
    private val _awake = MutableStateFlow(false)
    val awake: StateFlow<Boolean> = _awake
    val keepAwake = KeepAwakeHolds { on ->
        _awake.value = on
        main.post { screenAwakeWriter?.invoke(on) }
    }

    fun init(context: Context) { if (app == null) app = context.applicationContext }

    fun audioManager(context: Context? = app): AudioManager? = context?.getSystemService(AudioManager::class.java)

    fun micAllowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Takes audio focus for [owner]. [onLost] runs (on the main thread) when another app takes it: `true` when the
     * loss is for good (a call, another player), `false` for a transient duck-able loss.
     */
    fun acquire(owner: Owner, onLost: (Boolean) -> Unit = {}): Boolean {
        val am = audioManager() ?: run { mark(owner, true); return true }
        // A conversation pre-empts every other owner; players borrow a conversation's session without changing it.
        if (owner == Owner.CONVERSATION) {
            (_holders.value - Owner.CONVERSATION).forEach { other -> losers[other]?.invoke(true); release(other) }
        } else if (Owner.CONVERSATION in _holders.value && !owner.recording) {
            mark(owner, true)
            VoiceEvents.note("session borrowed by ${owner.words}")
            return true
        }
        val usage = if (owner.recording && owner != Owner.CONVERSATION) AudioAttributes.USAGE_VOICE_COMMUNICATION
            else if (owner == Owner.CONVERSATION) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        val attributes = AudioAttributes.Builder().setUsage(usage)
            .setContentType(if (owner.recording) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val gain = if (owner.recording) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val request = AudioFocusRequest.Builder(gain).setAudioAttributes(attributes).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> { VoiceEvents.note("audio focus lost by ${owner.words}"); losers[owner]?.invoke(true) }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { VoiceEvents.note("interruption began (${owner.words})"); losers[owner]?.invoke(true) }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> losers[owner]?.invoke(false)
                    AudioManager.AUDIOFOCUS_GAIN -> VoiceEvents.note("interruption ended (${owner.words})")
                }
            }, main).build()
        val granted = am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) { VoiceEvents.note("session refused for ${owner.words}"); return false }
        requests[owner] = request
        losers[owner] = onLost
        mark(owner, true)
        VoiceEvents.note("session taken by ${owner.words}")
        return true
    }

    fun release(owner: Owner) {
        losers.remove(owner)
        val had = owner in _holders.value
        requests.remove(owner)?.let { audioManager()?.abandonAudioFocusRequest(it) }
        mark(owner, false)
        if (had) VoiceEvents.note("session released by ${owner.words}")
    }

    private fun mark(owner: Owner, on: Boolean) { _holders.value = if (on) _holders.value + owner else _holders.value - owner }

    /** "nothing", or who holds the audio now (Voice Diagnostics). */
    fun inUseBy(): String = _holders.value.joinToString(", ") { it.words }.ifEmpty { "nothing" }

    // ---- Routes (§6.5) ----

    data class Route(val kind: TalkRouteKind, val name: String?)

    fun outputRoute(context: Context? = app): Route {
        val am = audioManager(context) ?: return Route(TalkRouteKind.NONE, null)
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val external = outputs.firstOrNull {
            it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET) ||
                (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        return when {
            external == null -> Route(if (speakerOn(am)) TalkRouteKind.SPEAKER else TalkRouteKind.RECEIVER, null)
            external.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || external.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> Route(TalkRouteKind.HEADPHONES, external.productName?.toString())
            else -> Route(TalkRouteKind.OTHER, external.productName?.toString())
        }
    }

    fun inputName(context: Context? = app): String {
        val am = audioManager(context) ?: return "none"
        val input = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type != AudioDeviceInfo.TYPE_TELEPHONY }
        return input?.productName?.toString()?.ifBlank { null } ?: if (input == null) "none" else "Phone Microphone"
    }

    @Suppress("DEPRECATION")
    private fun speakerOn(am: AudioManager): Boolean =
        if (Build.VERSION.SDK_INT >= 31) am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else am.isSpeakerphoneOn

    /**
     * The conversation plays on the loudspeaker unless something is plugged in or paired (§6.1); a Bluetooth headset
     * becomes the communication device so its microphone is used.
     */
    @Suppress("DEPRECATION")
    fun routeConversation(loudspeaker: Boolean, context: Context? = app) {
        val am = audioManager(context) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = am.availableCommunicationDevices
                val headset = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val target = headset ?: devices.firstOrNull { it.type == if (loudspeaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                if (target != null) am.setCommunicationDevice(target)
            } else {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                am.isSpeakerphoneOn = loudspeaker && outputRoute(context).kind in setOf(TalkRouteKind.SPEAKER, TalkRouteKind.RECEIVER)
            }
        }.onFailure { VoiceEvents.note("route change failed: ${it.javaClass.simpleName}") }
        VoiceEvents.note("route: ${TalkDockState.routeName(outputRoute(context).kind, outputRoute(context).name, "Phone")}")
    }

    @Suppress("DEPRECATION")
    fun clearConversationRoute(context: Context? = app) {
        val am = audioManager(context) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else { am.isSpeakerphoneOn = false; am.mode = AudioManager.MODE_NORMAL }
        }
    }
}
