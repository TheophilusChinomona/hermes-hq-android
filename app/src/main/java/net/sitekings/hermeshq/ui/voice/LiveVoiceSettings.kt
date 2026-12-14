package net.sitekings.hermeshq.ui.voice

import android.content.Context
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.DividedGroup
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.RadioRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SectionHeader
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.configText
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.voice.BotLiveVoice
import net.sitekings.hermeshq.voice.LiveVoice
import net.sitekings.hermeshq.voice.LiveVoiceGateway
import net.sitekings.hermeshq.voice.LiveVoices
import net.sitekings.hermeshq.voice.TalkEngine
import net.sitekings.hermeshq.voice.VoiceAudio
import net.sitekings.hermeshq.voice.VoiceEvents

// [live voice] Settings › Voice's Voice Model and the live voices under it (upstream VoiceSettingsPages.swift and
// LiveVoicePicker.swift), and the ElevenLabs voice list the Text to Speech pages open.

/** The words of Settings › Voice's live-voice rows, as upstream `VoiceSettingsCatalog` has them. */
object VoiceSettingsCopy {
    fun engineHint(engine: TalkEngine): String = when (engine) {
        TalkEngine.GPT_LIVE -> "OpenAI’s GPT-Live model talks with you, answers at once and can be talked over, while Hermes does the work. About 5¢ a minute."
        TalkEngine.GROK_LIVE -> "Grok talks with you and can be talked over, while your bot does the work. Uses your SuperGrok or X Premium+ login on the computer, never an API key."
        TalkEngine.STANDARD -> "Your speech to text, the bot’s reply, then text to speech."
    }
    const val ENGINE_NOTE = "GPT-Live needs an OpenAI key on the bot’s gateway; Grok Live needs the HQ add-on and your Grok login on the " +
        "computer. If either can’t start, or the connection drops, Talk carries on with Standard. Set on this phone only."
    const val STANDARD_NOTE = "Standard speaks with your Text to Speech voice."
    /** The order the Voice Model list shows. */
    val engines = listOf(TalkEngine.STANDARD, TalkEngine.GPT_LIVE, TalkEngine.GROK_LIVE)

    fun failedFooter(failed: List<String>): String {
        if (failed.isEmpty()) return LiveVoices.SHARED_FOOTER
        val list = when (failed.size) {
            1 -> failed[0]
            2 -> "${failed[0]} and ${failed[1]}"
            else -> failed.dropLast(1).joinToString(", ") + ", and " + failed.last()
        }
        return LiveVoices.SHARED_FOOTER + " Couldn’t save it for $list."
    }
}

/** The recorded samples: one at a time, stopped when the page goes. */
object LiveVoiceSamples {
    private val _playing = MutableStateFlow<String?>(null)
    /** `engine/voice` of the sample playing. */
    val playing: StateFlow<String?> = _playing
    private var player: MediaPlayer? = null

    fun tag(engine: TalkEngine, id: String) = "${engine.raw}/$id"

    fun toggle(context: Context, engine: TalkEngine, id: String) {
        if (_playing.value == tag(engine, id)) stop() else play(context, engine, id)
    }

    fun play(context: Context, engine: TalkEngine, id: String) {
        stop()
        val name = LiveVoices.sampleName(engine, id)
        @Suppress("DiscouragedApi") // the samples are named by engine and voice, as upstream's bundle has them
        val res = context.resources.getIdentifier(name, "raw", context.packageName)
        if (res == 0) { VoiceEvents.note("voice sample missing: $name"); return }
        val made = runCatching { MediaPlayer.create(context, res) }.getOrNull() ?: run { VoiceEvents.note("voice sample failed: $name"); return }
        VoiceAudio.init(context)
        VoiceAudio.acquire(VoiceAudio.Owner.SPEECH) { if (it) stop() }
        player = made
        _playing.value = tag(engine, id)
        made.setOnCompletionListener { if (player === it) stop() }
        made.start()
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        if (player != null) VoiceAudio.release(VoiceAudio.Owner.SPEECH)
        player = null
        _playing.value = null
    }
}

/** Saving a pick for every bot, and reading the voices the other bots were given. */
object LiveVoiceSaver {
    /** The default bot through [store] (the page shows it at once), the rest on their own profiles. Answers the names it missed. */
    suspend fun saveForEveryBot(engine: TalkEngine, voice: String, keeping: Set<String>, store: ConfigStore, conn: GatewayConnection, bots: List<Bot>): List<String> {
        val key = LiveVoices.key(engine) ?: return emptyList()
        val patch = LiveVoices.patch(engine, voice) ?: return emptyList()
        store.set(key, JsonPrimitive(voice))
        store.flush()
        val others = bots.filter { !it.isDefault && it.profile !in keeping }
        val failed = coroutineScope {
            others.map { bot ->
                async {
                    try { SettingsApi(conn, bot.profile).saveConfig(patch); null } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        VoiceEvents.note("voice save failed for a bot: ${e.javaClass.simpleName}")
                        bot.name
                    }
                }
            }.awaitAll().filterNotNull()
        }
        VoiceEvents.note("${engine.raw} voice set to $voice for ${others.size + 1 - failed.size} of ${others.size + 1} bots, ${keeping.size} kept their own")
        return failed
    }

    /** Every other bot's voice as its own config has it written, read fresh. An unreadable bot counts as having none. */
    suspend fun otherBots(engine: TalkEngine, conn: GatewayConnection, bots: List<Bot>): List<BotLiveVoice> = coroutineScope {
        bots.filter { !it.isDefault }.map { bot ->
            async {
                val config = try { SettingsApi(conn, bot.profile).config() } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    null
                }
                BotLiveVoice(bot.profile, bot.name, LiveVoices.written(engine, config))
            }
        }.awaitAll()
    }
}

/** Voice Model: Standard, GPT-Live, Grok Live, each with its hint; the choice is this phone's. */
@Composable
fun VoiceModelSection(shown: TalkEngine, onPick: (TalkEngine) -> Unit) {
    DividedGroup("Voice Model", VoiceSettingsCopy.ENGINE_NOTE) {
        VoiceSettingsCopy.engines.forEach { engine ->
            RadioRow(engine.title, shown == engine, help = VoiceSettingsCopy.engineHint(engine)) { onPick(engine) }
        }
    }
}

/**
 * The section under Voice Model: the live engine's voices with their samples (a pick is saved for every bot, after
 * asking when a bot has a voice of its own), or, for Standard, the way to the Text to Speech voice.
 */
@Composable
fun LiveVoiceSection(engine: TalkEngine, store: ConfigStore?, conn: GatewayConnection?, bots: () -> List<Bot>, onStandardVoice: () -> Unit) {
    if (!engine.isLive) {
        DividedGroup("Voice", VoiceSettingsCopy.STANDARD_NOTE) {
            NavRow("Standard Voice", enabled = store != null, onClick = onStandardVoice)
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = store?.state?.collectAsState()?.value
    val saved = LiveVoices.current(engine, state?.config)
    var chosen by remember(engine) { mutableStateOf<String?>(null) }
    var failed by remember(engine) { mutableStateOf(emptyList<String>()) }
    var asking by remember(engine) { mutableStateOf<Pair<String, List<BotLiveVoice>>?>(null) }
    val playing by LiveVoiceSamples.playing.collectAsState()
    val current = chosen ?: saved
    DisposableEffect(engine) { onDispose { LiveVoiceSamples.stop() } }

    fun save(voice: String, keeping: Set<String>) {
        asking = null
        chosen = voice
        val s = store ?: return
        val c = conn ?: return
        scope.launch {
            val missed = LiveVoiceSaver.saveForEveryBot(engine, voice, keeping, s, c, bots())
            if (chosen == voice) failed = missed
        }
    }

    fun pick(voice: LiveVoice) {
        LiveVoiceSamples.play(context, engine, voice.id)
        if (current == voice.id || asking != null || store == null || conn == null) return
        val before = saved
        chosen = voice.id
        failed = emptyList()
        scope.launch {
            val others = LiveVoiceSaver.otherBots(engine, conn, bots())
            if (chosen != voice.id || asking != null) return@launch
            val own = LiveVoices.ownVoices(before, voice.id, others)
            if (own.isEmpty()) save(voice.id, emptySet()) else asking = voice.id to own
        }
    }

    DividedGroup("${engine.title} Voice", VoiceSettingsCopy.failedFooter(failed)) {
        LiveVoices.voices(engine).forEach { voice ->
            LiveVoiceRow(voice, selected = current == voice.id, playing = playing == LiveVoiceSamples.tag(engine, voice.id), enabled = store != null,
                onPick = { pick(voice) }, onHear = { LiveVoiceSamples.toggle(context, engine, voice.id) })
        }
        if (LiveVoices.voices(engine).none { it.id == current }) {
            // A voice written by hand in config.yaml.
            RadioRow(LiveVoices.name(current, engine), selected = true, help = "Custom voice") {}
        }
    }

    asking?.let { (voice, own) ->
        HQAlertDialog(
            onDismissRequest = { asking = null; chosen = null },
            title = { Text("Change Every Bot’s Voice?") },
            text = { Text(LiveVoices.ownVoicesMessage(own, engine)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { save(voice, emptySet()) }) { Text("Change All Bots") }
                    TextButton(onClick = { save(voice, own.map { it.id }.toSet()) }) { Text(LiveVoices.keepOwnTitle(own.size)) }
                    TextButton(onClick = { asking = null; chosen = null }) { Text("Cancel") }
                }
            },
        )
    }
}

/**
 * [bot voices] Bot Info › Settings › Voice with a live engine (upstream BotVoicePage): the engine's voices for this bot
 * only, written to its own config at once, so the next conversation may start with it.
 */
@Composable
fun BotLiveVoicePage(botName: String, engine: TalkEngine, store: ConfigStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by store.state.collectAsState()
    val playing by LiveVoiceSamples.playing.collectAsState()
    val current = LiveVoices.current(engine, state.config)
    LaunchedEffect(store) { store.load() }
    DisposableEffect(store) { onDispose { LiveVoiceSamples.stop(); store.flush() } }
    fun pick(voice: LiveVoice) {
        LiveVoiceSamples.play(context, engine, voice.id)
        val key = LiveVoices.key(engine) ?: return
        if (current == voice.id) return
        store.set(key, JsonPrimitive(voice.id))
        store.flush() // now, not after the autosave's wait
        VoiceEvents.note("${engine.raw} voice set to ${voice.id} for one bot (bot info)")
    }
    SettingsPage("Voice", onBack) {
        val failed = state.phase as? ConfigStore.Phase.Failed
        if (failed != null && state.config == null) item { FailureCard("Couldn’t load these settings. ${failed.message}", onRetry = { store.load(force = true) }) }
        else if (state.config == null) item { LoadingRow() }
        else item {
            DividedGroup("${engine.title} Voice", LiveVoices.botFooter(botName)) {
                LiveVoices.voices(engine).forEach { voice ->
                    LiveVoiceRow(voice, selected = current == voice.id, playing = playing == LiveVoiceSamples.tag(engine, voice.id), enabled = true,
                        onPick = { pick(voice) }, onHear = { LiveVoiceSamples.toggle(context, engine, voice.id) })
                }
                if (LiveVoices.voices(engine).none { it.id == current }) {
                    RadioRow(LiveVoices.name(current, engine), selected = true, help = "Custom voice") {}
                }
            }
        }
    }
}

/** A voice: its name and feel (a tap picks it and plays its sample), and ▶ to hear it without picking. */
@Composable
private fun LiveVoiceRow(voice: LiveVoice, selected: Boolean, playing: Boolean, enabled: Boolean, onPick: () -> Unit, onHear: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(voice.name, style = HQType.body, color = HQColors.label)
                Text(voice.feel, style = HQType.footnote, color = HQColors.label2)
            }
            if (selected) Icon(Icons.Rounded.Check, null, tint = HQColors.tint, modifier = Modifier.padding(start = 8.dp).size(22.dp))
        }
        IconButton(onClick = onHear, modifier = Modifier.semantics { contentDescription = if (playing) "Stop ${voice.name}" else "Hear ${voice.name}" }) {
            Icon(if (playing) Icons.Rounded.StopCircle else Icons.Rounded.PlayCircle, null, tint = HQColors.tint, modifier = Modifier.size(26.dp))
        }
    }
}

/** The voices of the gateway's ElevenLabs account, read once a visit: null until read, then the list or unavailable. */
private sealed class ElevenLabsPhase {
    data object Loading : ElevenLabsPhase()
    data class Loaded(val voices: List<LiveVoiceGateway.Voice>) : ElevenLabsPhase()
    data object Unavailable : ElevenLabsPhase()
}

/** Text to Speech › ElevenLabs voice: your named voices first, a custom voice's ID below them. Labels shown, ids stored. */
@Composable
fun ElevenLabsVoicePage(store: ConfigStore, list: suspend () -> List<LiveVoiceGateway.Voice>?, onBack: () -> Unit) {
    val state by store.state.collectAsState()
    val current = configText(net.sitekings.hermeshq.settings.ConfigPath.get(state.config, KEY_ELEVENLABS_VOICE))
    var text by remember { mutableStateOf(current) }
    var phase by remember { mutableStateOf<ElevenLabsPhase>(ElevenLabsPhase.Loading) }
    LaunchedEffect(Unit) {
        phase = list()?.let { ElevenLabsPhase.Loaded(it) } ?: ElevenLabsPhase.Unavailable
        (phase as? ElevenLabsPhase.Loaded)?.let { ElevenLabsVoiceNames.remember(it.voices) }
        VoiceEvents.note(if (phase is ElevenLabsPhase.Loaded) "ElevenLabs voices loaded" else "ElevenLabs voices unavailable")
    }
    fun commit() {
        val typed = text.trim()
        if (typed != current) store.set(KEY_ELEVENLABS_VOICE, JsonPrimitive(typed))
    }
    DisposableEffect(Unit) { onDispose { commit(); store.flush() } }
    SettingsPage("Voice", { commit(); onBack() }) {
        state.failure?.let { f -> item { FailureCard("Couldn’t save. ${f.text}", onRetry = { store.retry() }, onDismiss = { store.dismissFailure() }) } }
        when (val p = phase) {
            ElevenLabsPhase.Loading -> item { Column { LoadingRow(); SectionFooter("Loading your voices…") } }
            is ElevenLabsPhase.Loaded -> if (p.voices.isNotEmpty()) item {
                DividedGroup(null, null) {
                    p.voices.forEach { v -> RadioRow(v.label, v.id == current) { store.set(KEY_ELEVENLABS_VOICE, JsonPrimitive(v.id)); text = v.id } }
                }
            }
            ElevenLabsPhase.Unavailable -> Unit
        }
        item {
            Column {
                SectionHeader("Custom Voice ID")
                OutlinedTextField(
                    text, { text = it }, singleLine = true, placeholder = { Text("Voice ID") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commit() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                SectionFooter(when (val p = phase) {
                    ElevenLabsPhase.Unavailable -> "Your gateway couldn’t list your ElevenLabs voices. Type a voice ID."
                    is ElevenLabsPhase.Loaded -> if (p.voices.isEmpty()) "Your ElevenLabs account has no voices yet. Type a voice ID."
                        else "Pick one of your voices above, or type the ID of another ElevenLabs voice."
                    else -> "Pick one of your voices above, or type the ID of another ElevenLabs voice."
                })
            }
        }
    }
}

const val KEY_ELEVENLABS_VOICE = "tts.elevenlabs.voice_id"

/**
 * The ElevenLabs voices' names, kept for the process once the account's list was read (upstream
 * `ElevenLabsVoices.shared.label(for:)`): Text to Speech's row shows the voice's name, not its id.
 */
object ElevenLabsVoiceNames {
    private val names = androidx.compose.runtime.mutableStateMapOf<String, String>()
    val known: Boolean get() = names.isNotEmpty()

    fun remember(voices: List<LiveVoiceGateway.Voice>) { voices.forEach { names[it.id] = it.label } }

    /** "Not Set" when empty, else the voice's name, else its id (a custom voice). */
    fun label(id: String): String = if (id.isEmpty()) "Not Set" else names[id] ?: id
}
