package net.sitekings.hermeshq.profiles

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import net.sitekings.hermeshq.AppModel
import java.io.File

/**
 * The Bot Profiles page's state: one `GET /api/profiles` (+ the sticky active profile) and every write. Writes go out
 * one at a time (a second tap while one is out is ignored, never queued twice), and each is followed by a fresh list
 * read and [onChanged] (the app's roster read), so the page never shows a guess the gateway didn't confirm.
 */
class ProfilesController(
    val api: ProfilesApi,
    private val scope: CoroutineScope,
    private val onChanged: () -> Unit = {},
) {
    data class State(
        val list: ProfileList = ProfileList(emptyList(), emptyList()),
        val active: String? = null,
        val loading: Boolean = true,
        /** Nothing to show: the reason. */
        val error: String? = null,
        /** A refresh failed while rows were showing. */
        val stale: String? = null,
        /** The write that is out, in words ("Renaming…"). */
        val busy: String? = null,
    ) {
        val profiles: List<ProfileInfo> get() = list.profiles
        fun profile(name: String): ProfileInfo? = list.profiles.firstOrNull { it.name == name }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var loadJob: Job? = null
    private val writes = Mutex()

    fun load() {
        loadJob?.cancel()
        loadJob = scope.launch { read() }
    }

    suspend fun read() {
        try {
            val list = api.list()
            val active = try { api.active().active } catch (e: CancellationException) { throw e } catch (_: Exception) { _state.value.active }
            _state.value = _state.value.copy(list = list, active = active, loading = false, error = null, stale = null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = ProfilesApi.reason(e)
            _state.value = if (_state.value.list.profiles.isEmpty()) _state.value.copy(loading = false, error = reason)
            else _state.value.copy(loading = false, stale = reason)
        }
    }

    /** Runs one write; null when another is already out. Re-reads and tells the app afterwards, even on failure. */
    suspend fun <T> write(label: String, block: suspend ProfilesApi.() -> T): Result<T>? {
        if (!writes.tryLock()) return null
        try {
            _state.value = _state.value.copy(busy = label)
            val r = try { Result.success(api.block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            read()
            onChanged()
            return r
        } finally {
            _state.value = _state.value.copy(busy = null)
            writes.unlock()
        }
    }

    suspend fun create(request: CreateRequest) = write("Creating…") { create(request) }
    suspend fun rename(name: String, newName: String) = write("Renaming…") { rename(name, newName) }
    suspend fun delete(name: String) = write("Deleting…") { delete(name) }
    suspend fun setActive(name: String) = write("Switching…") { setActive(name) }
    suspend fun saveDescription(name: String, text: String) = write("Saving…") { setDescription(name, text) }
    suspend fun describeAuto(name: String, overwrite: Boolean) = write("Writing a description…") { describeAuto(name, overwrite) }
    suspend fun importArchive(file: File, fileName: String, name: String?) = write("Importing…") { importArchive(file, fileName, name) }

    companion object {
        /** The controller for the signed-in gateway, or null when signed out. */
        fun forModel(model: AppModel, scope: CoroutineScope, tempDirectory: File): ProfilesController? {
            val http = model.connection?.http ?: return null
            return ProfilesController(ProfilesApi(GatewayProfilesTransport(http, tempDirectory)), scope) { model.refreshRoster() }
        }
    }
}
