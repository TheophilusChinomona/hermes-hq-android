package net.sitekings.hermeshq.settings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.LazyListScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** A gateway config page (Approvals, Chat Behavior, …): its fields drawn from the schema, autosaved. */
@Composable
fun ConfigPageScreen(
    title: String, store: ConfigStore, page: ConfigPage, footer: String? = null,
    scopePicker: @Composable () -> Unit = {}, onBack: () -> Unit,
) {
    val state by store.state.collectAsState()
    LaunchedEffect(store) { store.load() }
    DisposableEffect(store) { onDispose { store.flush() } }
    var editing by remember { mutableStateOf<ConfigField?>(null) }
    var clearToolsets by remember { mutableStateOf<JsonElement?>(null) }
    // [live voice] The ElevenLabs voice is picked from the account's voices, not typed blind.
    val voices = store.elevenLabsVoices
    if (editing?.key == net.sitekings.hermeshq.ui.voice.KEY_ELEVENLABS_VOICE && voices != null) {
        net.sitekings.hermeshq.ui.voice.ElevenLabsVoicePage(store, voices) { editing = null }
        return
    }

    // The row names the chosen voice: the account's list is read once for the names when the page shows the field.
    val showsElevenLabs = net.sitekings.hermeshq.ui.voice.KEY_ELEVENLABS_VOICE in page.keys
    LaunchedEffect(showsElevenLabs, voices) {
        if (showsElevenLabs && voices != null && !net.sitekings.hermeshq.ui.voice.ElevenLabsVoiceNames.known) {
            voices()?.let { net.sitekings.hermeshq.ui.voice.ElevenLabsVoiceNames.remember(it) }
        }
    }

    SettingsPage(title, onBack) {
        item(key = "scope") { scopePicker() }
        configStatus(state, store)
        if (state.config != null) {
            val fields = ConfigRenderer.fields(page, state.schema, state.config, state.defaults)
            if (fields.isNotEmpty()) group("fields") { fields.forEach { f -> ConfigFieldRow(f, store) { editing = f } } }
            if (fields.isEmpty()) item { SectionFooter("Your gateway doesn’t offer these settings.") }
            footer?.let { item { SectionFooter(it) } }
        }
    }
    editing?.let { f ->
        ConfigFieldEditor(f, onDone = { editing = null }) { value ->
            if (f.key == "toolsets" && ConfigPath.clearsToolsets(f.value, value)) clearToolsets = value else store.set(f.key, value)
        }
    }
    clearToolsets?.let { value ->
        ConfirmDialog(
            title = "Remove All Tool Groups?",
            message = "This turns off memory, terminal, web search, subagents and most other tools until you turn them on again.",
            action = "Remove All", destructive = true,
            onConfirm = { store.set("toolsets", value); clearToolsets = null },
            onDismiss = { clearToolsets = null },
        )
    }
}

/** The page's load state and save failure, above its fields. */
fun LazyListScope.configStatus(state: ConfigStore.State, store: ConfigStore) {
    when (val p = state.phase) {
        ConfigStore.Phase.Loading, ConfigStore.Phase.Idle -> if (state.config == null) item { LoadingRow() }
        is ConfigStore.Phase.Failed -> if (state.config == null) item { FailureCard("Couldn’t load these settings. ${p.message}", onRetry = { store.load(force = true) }) }
        ConfigStore.Phase.Ready -> Unit
    }
    state.failure?.let { f -> item { FailureCard("Couldn’t save. ${f.text}", onRetry = { store.retry() }, onDismiss = { store.dismissFailure() }) } }
    if (state.saving > 0) item { SectionFooter("Saving…") }
}

/** One field as a row: switches change in place, everything else opens [onEdit]. */
@Composable
fun ConfigFieldRow(field: ConfigField, store: ConfigStore, onEdit: () -> Unit) {
    when (field.control) {
        FieldControl.Toggle -> SwitchRow(field.label, field.value.asBoolOrNull() == true, help = field.description) {
            store.set(field.key, JsonPrimitive(it))
        }
        else -> {
            val value = if (field.key == net.sitekings.hermeshq.ui.voice.KEY_ELEVENLABS_VOICE && store.elevenLabsVoices != null) {
                net.sitekings.hermeshq.ui.voice.ElevenLabsVoiceNames.label(configText(field.value))
            } else ConfigRenderer.summary(field)
            NavRow(field.label, value, help = field.description, onClick = onEdit)
        }
    }
}

/** The editor a field opens: a choice list, a number, text, or a comma-separated list. */
@Composable
fun ConfigFieldEditor(field: ConfigField, onDone: () -> Unit, onSet: (JsonElement) -> Unit) {
    val reset: (@Composable () -> Unit)? = if (field.canReset) {
        { TextButton(onClick = { field.defaultValue?.let(onSet); onDone() }) { Text("Reset to Default") } }
    } else null
    when (val c = field.control) {
        is FieldControl.Choice -> {
            val current = if (field.key == "agent.reasoning_effort") ConfigCopy.reasoningEffort(field.value) else configText(field.value)
            ChoiceDialog(
                title = field.label,
                options = c.options.map { it to ConfigRenderer.optionLabel(field.key, it) },
                selected = current,
                lines = ConfigCopy.optionLines[field.key] ?: emptyMap(),
                onPick = { onSet(ConfigRenderer.choiceValue(field.key, it, field.value)); onDone() },
                onDismiss = onDone,
                extra = reset,
            )
        }
        FieldControl.Number -> TextEditDialog(
            title = field.label, initial = configText(field.value), help = field.description, numeric = true,
            validate = { if (ConfigRenderer.numberValue(it) == null) "Type a number." else null },
            onSave = { t -> ConfigRenderer.numberValue(t)?.let(onSet); onDone() }, onDismiss = onDone, extra = reset,
        )
        FieldControl.ListField -> TextEditDialog(
            title = field.label, initial = (field.value as? JsonArray)?.joinToString(", ") { configText(it) } ?: "",
            help = listOfNotNull(field.description, "Separate items with commas.").joinToString(" "),
            onSave = { onSet(ConfigRenderer.listValue(it)); onDone() }, onDismiss = onDone, extra = reset,
        )
        FieldControl.Text, FieldControl.LongText -> TextEditDialog(
            title = field.label, initial = configText(field.value), help = field.description, multiline = field.control == FieldControl.LongText,
            onSave = { onSet(JsonPrimitive(it)); onDone() }, onDismiss = onDone, extra = reset,
        )
        FieldControl.Toggle -> onDone()
    }
}
