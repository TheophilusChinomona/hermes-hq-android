package net.sitekings.hermeshq.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * One config record as Settings edits it (upstream `GatewayConfigStore`): read once with its schema and defaults,
 * edited as a local draft, autosaved [debounceMs] after the last change as a sparse patch against the record as read,
 * saves one at a time in order. A refused save puts the saved value back on the page and keeps the change for Try Again.
 */
class ConfigStore(
    private val scope: CoroutineScope,
    private val read: suspend () -> Loaded,
    private val write: suspend (JsonObject) -> Unit,
    private val debounceMs: Long = 550,
    /** [live voice] The record's gateway ElevenLabs voices (Text to Speech › ElevenLabs voice); null: not offered. */
    val elevenLabsVoices: (suspend () -> List<net.sitekings.hermeshq.voice.LiveVoiceGateway.Voice>?)? = null,
) {
    data class Loaded(val config: JsonElement, val schema: Map<String, FieldSchema>, val defaults: JsonElement?)

    sealed class Phase {
        data object Idle : Phase()
        data object Loading : Phase()
        data object Ready : Phase()
        data class Failed(val message: String) : Phase()
    }

    /** A save that didn't land: the words and the change to send again. */
    data class Failure(val text: String, val patch: JsonObject)

    data class State(
        val phase: Phase = Phase.Idle,
        val config: JsonElement? = null,
        val schema: Map<String, FieldSchema> = emptyMap(),
        val defaults: JsonElement? = null,
        val saving: Int = 0,
        val failure: Failure? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** The record as last read or saved: what a change is diffed against. */
    private var baseline: JsonElement = JsonObject(emptyMap())
    private var pending: Job? = null
    private val saveLock = Mutex()
    private var dirty = false
    private var loadedAt = 0L

    /** Reads the record, schema and defaults. Opened again, it re-reads after 30 s, never over unsaved edits. */
    fun load(force: Boolean = false) {
        val s = _state.value
        if (s.phase == Phase.Loading) return
        if (!force && s.phase == Phase.Ready && System.currentTimeMillis() - loadedAt < 30_000) return
        if (dirty || s.saving > 0) return
        if (s.config == null) _state.update { it.copy(phase = Phase.Loading) }
        scope.launch {
            try {
                val loaded = read()
                if (dirty || _state.value.saving > 0) return@launch
                baseline = loaded.config
                loadedAt = System.currentTimeMillis()
                _state.update {
                    it.copy(phase = Phase.Ready, config = loaded.config, schema = loaded.schema, defaults = loaded.defaults ?: it.defaults)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { if (it.config == null) it.copy(phase = Phase.Failed(SettingsApi.errorText(e))) else it.copy(phase = Phase.Ready) }
            }
        }
    }

    fun value(key: String): JsonElement? = ConfigPath.get(_state.value.config, key)

    fun fields(page: ConfigPage): List<ConfigField> = _state.value.let { ConfigRenderer.fields(page, it.schema, it.config, it.defaults) }

    fun field(key: String): ConfigField? = _state.value.let { ConfigRenderer.field(key, it.schema, it.config, it.defaults) }

    /** One field changed: shown at once, saved [debounceMs] after the last change. */
    fun set(key: String, value: JsonElement) {
        val current = _state.value.config ?: return
        _state.update { it.copy(config = ConfigPath.set(current, key, value), failure = null) }
        dirty = true
        pending?.cancel()
        pending = scope.launch {
            delay(debounceMs)
            pending = null
            save()
        }
    }

    /** Sends what's waiting now (a page going away). */
    fun flush() {
        val job = pending ?: return
        job.cancel()
        pending = null
        scope.launch { save() }
    }

    fun retry() {
        val failure = _state.value.failure ?: return
        val current = _state.value.config ?: return
        _state.update { it.copy(failure = null, config = ConfigPath.merge(current, failure.patch)) }
        dirty = true
        scope.launch { save() }
    }

    fun dismissFailure() = _state.update { it.copy(failure = null) }

    private suspend fun save() = saveLock.withLock {
        val draft = _state.value.config ?: return@withLock
        val patch = ConfigPath.diff(baseline, draft)
        dirty = pending != null
        if (patch.isEmpty()) return@withLock
        _state.update { it.copy(saving = it.saving + 1) }
        try {
            write(patch)
            baseline = ConfigPath.merge(baseline, patch)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail(patch, SettingsApi.errorText(e))
        } finally {
            _state.update { it.copy(saving = it.saving - 1) }
        }
    }

    private fun fail(patch: JsonObject, text: String) {
        _state.update { it.copy(failure = Failure(text, patch), config = if (!dirty) baseline else it.config) }
    }

    companion object {
        /** A store over [api]'s record (the gateway's own, or one bot's with `?profile=`). */
        fun over(api: SettingsApi, scope: CoroutineScope) = ConfigStore(
            scope,
            read = {
                kotlinx.coroutines.coroutineScope {
                    // Defaults are a nicety (Reset to Default): a gateway without them still shows the page.
                    val defaults = async { runCatching { api.defaults() }.getOrNull() }
                    val schema = async { api.schema() }
                    val config = api.config()
                    Loaded(config, schema.await(), defaults.await())
                }
            },
            write = { api.saveConfig(it) },
            elevenLabsVoices = { api.elevenLabsVoices() },
        )
    }
}
