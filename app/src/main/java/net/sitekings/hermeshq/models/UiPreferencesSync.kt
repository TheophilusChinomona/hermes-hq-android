package net.sitekings.hermeshq.models

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.ProviderPrefs

// [ui-prefs-sync] Bidirectional sync of model favorites, model lists (visibility), collapsed providers and model presets
// between HQ and the native Hermes apps (Hermes Desktop & Webapp), over `GET`/`PATCH /api/ui-preferences` (Hermes Cloud
// and gateways with `webapp.enabled: true`). A port of upstream `UiPreferencesSync` (HermesKit/Store/UiPreferencesSync.swift)
// without its Mac-only local-file channel. One per signed-in gateway account; its bookkeeping is kept per account.

class UiPreferencesChannelError(val kind: Kind, message: String = kind.name) : Exception(message) {
    enum class Kind { UNSUPPORTED, UNAUTHORIZED, BUSY, FAILED }
}

interface UiPreferencesChannel {
    val channelId: String
    suspend fun read(): UiPreferencesSnapshot
    suspend fun patch(values: Map<String, String?>, seed: Boolean): UiPreferencesSnapshot
}

/** `/api/ui-preferences` on the gateway. */
class GatewayUiPreferencesChannel(private val http: GatewayHttp) : UiPreferencesChannel {
    override val channelId = HTTP_CHANNEL

    override suspend fun read(): UiPreferencesSnapshot = answer(http.request("GET", PATH))

    override suspend fun patch(values: Map<String, String?>, seed: Boolean): UiPreferencesSnapshot =
        answer(http.request("PATCH", PATH, body = body(values, seed)))

    private fun answer(a: net.sitekings.hermeshq.net.HttpAnswer): UiPreferencesSnapshot {
        if (!a.ok) throw UiPreferencesChannelError(mapStatus(a.status), "HTTP ${a.status}")
        return UiPreferencesSnapshot.from(a.json()) ?: throw UiPreferencesChannelError(UiPreferencesChannelError.Kind.FAILED, "invalid snapshot")
    }

    companion object {
        const val PATH = "/api/ui-preferences"
        const val HTTP_CHANNEL = "gateway-http"

        fun mapStatus(status: Int) = when (status) {
            404, 405, 501 -> UiPreferencesChannelError.Kind.UNSUPPORTED
            401, 403 -> UiPreferencesChannelError.Kind.UNAUTHORIZED
            503 -> UiPreferencesChannelError.Kind.BUSY
            else -> UiPreferencesChannelError.Kind.FAILED
        }

        /** `{"values": {key: string | null}, "seed": bool}`. */
        fun body(values: Map<String, String?>, seed: Boolean): JsonObject = buildJsonObject {
            put("values", JsonObject(values.mapValues { (_, v) -> v?.let(::JsonPrimitive) ?: JsonNull }))
            put("seed", seed)
        }
    }
}

class UiPreferencesSync(
    private val accountId: String,
    private val modelPrefs: ModelPrefs,
    private val providerPrefs: ProviderPrefs,
    private var httpChannel: UiPreferencesChannel?,
    private val store: SharedPreferences,
    private val scope: CoroutineScope,
    private val rawProviders: () -> List<CatalogRow> = { ModelCatalogCache.rawProviders(accountId) },
    private val readOnly: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class ChannelState(val generation: String = "", val revision: Int = 0, val baseValues: Map<String, String> = emptyMap(), val hasContacted: Boolean = false)

    private var httpUnsupported = false
    private var httpUnauthorized = false
    private var lastHttpPull = Long.MIN_VALUE / 2

    private data class PendingVisibility(val visible: Set<String>?, val known: Set<String>?, val previousVisible: Set<String>?)
    private var pendingRemoteVisibility: PendingVisibility? = null
    private var lastAppliedRemoteVisible: Set<String>? = null
    private var lastAppliedRemoteKnown: Set<String>? = null

    private var adopting = false
    @Volatile private var pendingPush = false
    private var debounceJob: Job? = null
    private var inFlight = false
    @Volatile private var closed = false
    private val stops = ArrayList<() -> Unit>()

    /** For status and tests. */
    var gatewaySupported: Boolean? = null; private set
    var lastSyncedAt: Long? = null; private set
    var lastError: String? = null; private set

    var debounceMs = 500L
    var httpPullCooldownMs = 15_000L

    init {
        stops += ModelPrefs.listen(accountId) { localChanged() }
        stops += providerPrefs.listen { localChanged() }
        stops += ModelCatalogCache.listen(accountId) { catalogUpdated() }
    }

    fun start() {
        if (closed) return
        scope.launch { pullNow(force = true) }
    }

    fun stop() {
        closed = true
        debounceJob?.cancel(); debounceJob = null
        stops.forEach { it() }; stops.clear()
    }

    /** Back in front (force) or a roster arrived (throttled). */
    fun pullSoon(force: Boolean = false) {
        if (closed) return
        scope.launch { pullNow(force) }
    }

    fun localChanged() {
        if (closed || adopting) return
        pendingPush = true
        armDebounce()
    }

    /** Pushes what waits now (leaving the app, tests). */
    suspend fun flushNow() {
        debounceJob?.cancel(); debounceJob = null
        if (closed || !pendingPush) return
        syncChannels(pushLocal = true, forceHTTP = true)
    }

    suspend fun pullNow(force: Boolean = false) {
        if (closed) return
        syncChannels(pushLocal = pendingPush, forceHTTP = force)
    }

    private fun catalogUpdated() {
        if (closed) return
        val providers = rawProviders()
        if (providers.isEmpty()) return
        pendingRemoteVisibility?.let { pending ->
            pendingRemoteVisibility = null
            adopt { writeVisibility(DesktopModelVisibility.applyToProviderPrefs(pending.visible, pending.known, pending.previousVisible, providers, visibility())) }
            modelPrefs.clearMissingStars()
        }
        // Visibility edited before any catalog loaded is pushed once one does.
        if (visibility().hidden.isNotEmpty() && lastAppliedRemoteVisible == null) {
            pendingPush = true
            armDebounce()
        }
    }

    private fun armDebounce() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMs)
            if (closed) return@launch
            debounceJob = null
            syncChannels(pushLocal = true, forceHTTP = true)
        }
    }

    // ---- Reconciliation -------------------------------------------------------------------------------------------

    private suspend fun syncChannels(pushLocal: Boolean, forceHTTP: Boolean) {
        if (closed || inFlight) return
        inFlight = true
        try {
            val shouldPush = pushLocal || pendingPush
            pendingPush = false
            val http = httpChannel ?: return
            if (httpUnsupported || httpUnauthorized) return
            if (!(shouldPush || forceHTTP || now() - lastHttpPull >= httpPullCooldownMs)) return
            reconcile(http, shouldPush)
        } finally { inFlight = false }
    }

    /** Reconciles HQ against one channel; true when HQ's own state changed. */
    internal suspend fun reconcile(channel: UiPreferencesChannel, pushLocal: Boolean): Boolean {
        val isHTTP = channel.channelId == GatewayUiPreferencesChannel.HTTP_CHANNEL
        val state = loadState(channel.channelId)
        val snapshot = try {
            channel.read().also {
                if (isHTTP) { gatewaySupported = true; lastHttpPull = now() }
                lastError = null
            }
        } catch (e: CancellationException) { throw e } catch (e: UiPreferencesChannelError) {
            when (e.kind) {
                UiPreferencesChannelError.Kind.UNSUPPORTED -> if (isHTTP) { httpUnsupported = true; gatewaySupported = false }
                UiPreferencesChannelError.Kind.UNAUTHORIZED -> if (isHTTP) httpUnauthorized = true
                else -> { lastError = e.message; if (pushLocal) pendingPush = true }
            }
            return false
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            if (pushLocal) pendingPush = true
            return false
        }

        val providers = rawProviders()
        val remoteManaged = extractManaged(snapshot.values)
        val currentLocal = encodeLocalState(providers, remoteManaged)

        val generationChanged = !state.hasContacted || (snapshot.exists && snapshot.generation != state.generation)
        val remoteAdvanced = snapshot.exists && (generationChanged || snapshot.revision > state.revision)

        var localDidChange = false
        var toWrite: Map<String, String?> = emptyMap()
        var useSeed = false

        if (!snapshot.exists) {
            // No store yet on this channel: seed it with what HQ has.
            if (!readOnly()) {
                toWrite = UiPreferencesKeys.managed.mapNotNull { k -> currentLocal[k]?.let { k to it } }.toMap()
                useSeed = true
            }
        } else if (generationChanged) {
            val (adopted, push) = mergeFirstContact(currentLocal, remoteManaged, providers)
            if (adopted) localDidChange = true
            toWrite = push
            useSeed = push.keys.all { remoteManaged[it] == null }
        } else if (remoteAdvanced) {
            val (adopted, push) = mergeRemoteAdvance(state.baseValues, currentLocal, remoteManaged, pushLocal, providers)
            if (adopted) localDidChange = true
            toWrite = push
        } else if (pushLocal) {
            toWrite = diffForPush(state.baseValues, currentLocal, remoteManaged)
        }

        var finalSnapshot = snapshot
        if (toWrite.isNotEmpty() && !readOnly()) {
            try {
                finalSnapshot = channel.patch(toWrite, useSeed)
                lastError = null
            } catch (e: CancellationException) { throw e } catch (e: UiPreferencesChannelError) {
                when (e.kind) {
                    UiPreferencesChannelError.Kind.UNSUPPORTED -> if (isHTTP) { httpUnsupported = true; gatewaySupported = false }
                    UiPreferencesChannelError.Kind.UNAUTHORIZED -> if (isHTTP) httpUnauthorized = true
                    else -> { lastError = e.message; pendingPush = true }
                }
                return localDidChange
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                pendingPush = true
                return localDidChange
            }
        }

        if (finalSnapshot.exists) {
            saveState(ChannelState(finalSnapshot.generation, finalSnapshot.revision, extractManaged(finalSnapshot.values), true), channel.channelId)
            lastSyncedAt = now()
        } else {
            saveState(state.copy(baseValues = currentLocal, hasContacted = true), channel.channelId)
        }
        return localDidChange
    }

    // ---- Local <-> Desktop values ----------------------------------------------------------------------------------

    private fun extractManaged(values: Map<String, String>): Map<String, String> =
        UiPreferencesKeys.managed.mapNotNull { k -> values[k]?.let { k to it } }.toMap()

    private fun visibility(): VisibilityPrefs = providerPrefs.state.value.let { VisibilityPrefs.of(it.off, it.hidden) }

    private fun writeVisibility(v: VisibilityPrefs) = providerPrefs.setVisibility(v.offProviders, v.hiddenModels)

    private fun encodeLocalState(providers: List<CatalogRow>, existingRemote: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        modelPrefs.favorites.takeIf { it.isNotEmpty() }?.let { out[UiPreferencesKeys.FAVORITE_MODELS] = UiPreferencesMerge.encodeStringArray(it) }
        modelPrefs.foldedProviders.sorted().takeIf { it.isNotEmpty() }?.let { out[UiPreferencesKeys.COLLAPSED_PROVIDERS] = UiPreferencesMerge.encodeStringArray(it) }
        encodeLocalPresets(existingRemote[UiPreferencesKeys.MODEL_PRESETS])?.let { out[UiPreferencesKeys.MODEL_PRESETS] = it }
        val existingVisible = UiPreferencesMerge.decodeVisibilitySet(existingRemote[UiPreferencesKeys.VISIBLE_MODELS]) ?: lastAppliedRemoteVisible
        val existingKnown = UiPreferencesMerge.decodeVisibilitySet(existingRemote[UiPreferencesKeys.KNOWN_MODELS]) ?: lastAppliedRemoteKnown
        val (vis, known) = DesktopModelVisibility.exportFromProviderPrefs(visibility(), providers, existingVisible, existingKnown)
        vis?.let { out[UiPreferencesKeys.VISIBLE_MODELS] = UiPreferencesMerge.encodeStringArray(it.sorted()) }
        known?.let { out[UiPreferencesKeys.KNOWN_MODELS] = UiPreferencesMerge.encodeStringArray(it.sorted()) }
        return out
    }

    /** HQ's presets onto Desktop's entries, keeping the fields HQ doesn't know (and `serviceTier` beside `fast`). */
    private fun encodeLocalPresets(existingRaw: String?): String? {
        val local = modelPrefs.allPresets
        if (local.isEmpty()) return null
        val existing = UiPreferencesMerge.decodeObject(existingRaw)
        val out = LinkedHashMap<String, JsonElement>()
        for ((key, preset) in local) {
            val entry = LinkedHashMap((existing[key] as? JsonObject) ?: emptyMap())
            if (preset.effort != null) entry["effort"] = JsonPrimitive(preset.effort) else entry.remove("effort")
            if (preset.fast != null) {
                entry["fast"] = JsonPrimitive(preset.fast)
                entry["serviceTier"] = JsonPrimitive(if (preset.fast) "priority" else "normal")
            } else { entry.remove("fast"); entry.remove("serviceTier") }
            if (entry.isNotEmpty()) out[key] = JsonObject(entry)
        }
        return if (out.isEmpty()) null else UiPreferencesMerge.encodeJSONObject(out)
    }

    private fun decodePresets(raw: String?): Map<String, ModelPreset> =
        UiPreferencesMerge.decodeObject(raw).mapNotNull { (k, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val effort = (o["effort"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val fast = (o["fast"] as? JsonPrimitive)?.booleanOrNull ?: (o["serviceTier"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { it != "normal" }
            if (effort != null || fast != null) k to ModelPreset(effort, fast) else null
        }.toMap()

    private fun mergeFirstContact(local: Map<String, String>, remote: Map<String, String>, providers: List<CatalogRow>): Pair<Boolean, Map<String, String?>> {
        var adopted = false
        val toPush = LinkedHashMap<String, String?>()

        // 1. Favorites: local first, then the remote's additions (the remote's when local has none).
        val localFavs = UiPreferencesMerge.decodeStringArray(local[UiPreferencesKeys.FAVORITE_MODELS]) ?: emptyList()
        val remoteFavs = UiPreferencesMerge.decodeStringArray(remote[UiPreferencesKeys.FAVORITE_MODELS]) ?: emptyList()
        val mergedFavs = if (localFavs.isEmpty()) remoteFavs else UiPreferencesMerge.unionList(localFavs, remoteFavs)
        if (mergedFavs != localFavs) { adopt { modelPrefs.setFavorites(mergedFavs) }; adopted = true }
        if (mergedFavs != remoteFavs) toPush[UiPreferencesKeys.FAVORITE_MODELS] = if (mergedFavs.isEmpty()) null else UiPreferencesMerge.encodeStringArray(mergedFavs)

        // 2. Collapsed providers: the union.
        val localFolded = UiPreferencesMerge.decodeStringArray(local[UiPreferencesKeys.COLLAPSED_PROVIDERS]) ?: emptyList()
        val remoteFolded = UiPreferencesMerge.decodeStringArray(remote[UiPreferencesKeys.COLLAPSED_PROVIDERS]) ?: emptyList()
        val mergedFolded = (localFolded.toSet() + remoteFolded).sorted()
        if (mergedFolded.toSet() != localFolded.toSet()) { adopt { modelPrefs.setFoldedProviders(mergedFolded.toSet()) }; adopted = true }
        if (mergedFolded.toSet() != remoteFolded.toSet()) toPush[UiPreferencesKeys.COLLAPSED_PROVIDERS] = if (mergedFolded.isEmpty()) null else UiPreferencesMerge.encodeStringArray(mergedFolded)

        // 3. Presets per model: the remote fills what's missing, local wins on conflict.
        val localPresets = UiPreferencesMerge.decodeObject(local[UiPreferencesKeys.MODEL_PRESETS])
        val remotePresets = UiPreferencesMerge.decodeObject(remote[UiPreferencesKeys.MODEL_PRESETS])
        val mergedPresets = LinkedHashMap(remotePresets).apply { putAll(localPresets) }
        val mergedPresetsRaw = if (mergedPresets.isEmpty()) null else UiPreferencesMerge.encodeJSONObject(mergedPresets)
        if (decodePresets(mergedPresetsRaw) != modelPrefs.allPresets) { adopt { modelPrefs.setAllPresets(decodePresets(mergedPresetsRaw)) }; adopted = true }
        if (mergedPresets != remotePresets) toPush[UiPreferencesKeys.MODEL_PRESETS] = mergedPresetsRaw

        // 4. Model lists.
        val remoteVisible = UiPreferencesMerge.decodeVisibilitySet(remote[UiPreferencesKeys.VISIBLE_MODELS])
        val remoteKnown = UiPreferencesMerge.decodeVisibilitySet(remote[UiPreferencesKeys.KNOWN_MODELS])
        if (remoteVisible != null) {
            if (applyVisibility(remoteVisible, remoteKnown, null, providers)) adopted = true
            // HQ's own off providers or hidden models outside Desktop's lists go back too.
            val updated = encodeLocalState(providers, remote)
            val v = updated[UiPreferencesKeys.VISIBLE_MODELS]
            if (v != null && v != remote[UiPreferencesKeys.VISIBLE_MODELS]) {
                toPush[UiPreferencesKeys.VISIBLE_MODELS] = v
                updated[UiPreferencesKeys.KNOWN_MODELS]?.let { toPush[UiPreferencesKeys.KNOWN_MODELS] = it }
            }
        } else if (visibility().hidden.isNotEmpty()) {
            local[UiPreferencesKeys.VISIBLE_MODELS]?.let { v ->
                toPush[UiPreferencesKeys.VISIBLE_MODELS] = v
                local[UiPreferencesKeys.KNOWN_MODELS]?.let { toPush[UiPreferencesKeys.KNOWN_MODELS] = it }
            }
        }
        return adopted to toPush
    }

    private fun mergeRemoteAdvance(base: Map<String, String>, local: Map<String, String>, remote: Map<String, String>, pushLocal: Boolean, providers: List<CatalogRow>): Pair<Boolean, Map<String, String?>> {
        var adopted = false
        val toPush = LinkedHashMap<String, String?>()

        data class Resolved(val effective: String?, val changedLocal: Boolean, val needsPush: Boolean)
        fun resolveKey(key: String): Resolved {
            val b = base[key]; val t = remote[key]; val m = local[key]
            if (!pushLocal || m == b) return Resolved(t, t != m, false)
            if (t == b) return Resolved(m, false, m != t)
            val rebased = UiPreferencesMerge.rebaseJSONString(b, t, m)
            return Resolved(rebased, rebased != m, rebased != t)
        }

        val fav = resolveKey(UiPreferencesKeys.FAVORITE_MODELS)
        if (fav.changedLocal) { adopt { modelPrefs.setFavorites(UiPreferencesMerge.decodeStringArray(fav.effective) ?: emptyList()) }; adopted = true }
        if (fav.needsPush) toPush[UiPreferencesKeys.FAVORITE_MODELS] = fav.effective

        val fold = resolveKey(UiPreferencesKeys.COLLAPSED_PROVIDERS)
        if (fold.changedLocal) { adopt { modelPrefs.setFoldedProviders((UiPreferencesMerge.decodeStringArray(fold.effective) ?: emptyList()).toSet()) }; adopted = true }
        if (fold.needsPush) toPush[UiPreferencesKeys.COLLAPSED_PROVIDERS] = fold.effective

        val preset = resolveKey(UiPreferencesKeys.MODEL_PRESETS)
        if (preset.changedLocal) { adopt { modelPrefs.setAllPresets(decodePresets(preset.effective)) }; adopted = true }
        if (preset.needsPush) toPush[UiPreferencesKeys.MODEL_PRESETS] = preset.effective

        val vis = UiPreferencesKeys.VISIBLE_MODELS
        val kn = UiPreferencesKeys.KNOWN_MODELS
        val visChangedRemote = remote[vis] != base[vis] || remote[kn] != base[kn]
        val visChangedLocal = pushLocal && local[vis] != base[vis]
        when {
            visChangedRemote && !visChangedLocal -> {
                val remoteVis = UiPreferencesMerge.decodeVisibilitySet(remote[vis])
                val remoteKnown = UiPreferencesMerge.decodeVisibilitySet(remote[kn])
                val prevVis = UiPreferencesMerge.decodeVisibilitySet(base[vis])
                if (remoteVis == null) {
                    // Desktop went back to its default lists: HQ shows the catalog's models again.
                    if (clearCatalogHidden(providers, prevVis)) adopted = true
                } else if (applyVisibility(remoteVis, remoteKnown, prevVis, providers)) adopted = true
            }
            visChangedRemote && visChangedLocal -> {
                val mergedVisRaw = UiPreferencesMerge.rebaseJSONString(base[vis], remote[vis], local[vis])
                val mergedKnown = (UiPreferencesMerge.decodeVisibilitySet(remote[kn]) ?: emptySet()) + (UiPreferencesMerge.decodeVisibilitySet(local[kn]) ?: emptySet())
                val mergedVis = UiPreferencesMerge.decodeVisibilitySet(mergedVisRaw)
                if (applyVisibility(mergedVis, mergedKnown.ifEmpty { null }, UiPreferencesMerge.decodeVisibilitySet(base[vis]), providers)) adopted = true
                if (mergedVisRaw != remote[vis]) {
                    toPush[vis] = mergedVisRaw
                    toPush[kn] = if (mergedKnown.isEmpty()) null else UiPreferencesMerge.encodeStringArray(mergedKnown.sorted())
                }
            }
            visChangedLocal -> if (local[vis] != remote[vis]) {
                toPush[vis] = local[vis]
                local[kn]?.let { toPush[kn] = it }
            }
        }
        return adopted to toPush
    }

    private fun diffForPush(base: Map<String, String>, local: Map<String, String>, remote: Map<String, String>): Map<String, String?> {
        val changes = LinkedHashMap<String, String?>()
        for (key in UiPreferencesKeys.managed) {
            val m = local[key]
            if (m != base[key] && m != remote[key]) changes[key] = m
        }
        return changes
    }

    // ---- Applying remote state (without echoing it back) ------------------------------------------------------------

    private inline fun adopt(block: () -> Unit) {
        adopting = true
        try { block() } finally { adopting = false }
    }

    private fun applyVisibility(visible: Set<String>?, known: Set<String>?, previousVisible: Set<String>?, providers: List<CatalogRow>): Boolean {
        lastAppliedRemoteVisible = visible
        lastAppliedRemoteKnown = known
        pendingRemoteVisibility = if (providers.isEmpty()) PendingVisibility(visible, known, previousVisible) else null
        val before = visibility()
        val after = DesktopModelVisibility.applyToProviderPrefs(visible, known, previousVisible, providers, before)
        adopt { writeVisibility(after) }
        val changed = after != before
        if (changed) modelPrefs.clearMissingStars()
        return changed
    }

    private fun clearCatalogHidden(providers: List<CatalogRow>, previousVisible: Set<String>?): Boolean {
        lastAppliedRemoteVisible = null
        lastAppliedRemoteKnown = null
        pendingRemoteVisibility = null
        val before = visibility()
        var p = before
        for (provider in providers) {
            p = p.settingOff(false, provider.slug)
            provider.models.forEach { p = p.settingHidden(false, provider.slug, it) }
        }
        for (entry in previousVisible ?: emptySet()) if (DesktopModelVisibility.isProviderSentinel(entry)) {
            DesktopModelVisibility.split(entry)?.let { p = p.settingOff(false, it.first) }
        }
        adopt { writeVisibility(p) }
        return p != before
    }

    // ---- Bookkeeping ----------------------------------------------------------------------------------------------

    private fun stateKey(channelId: String) = "hq.uiPrefsSync.$channelId|$accountId"

    internal fun loadState(channelId: String): ChannelState {
        val o = store.getString(stateKey(channelId), null)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
            ?: return ChannelState()
        return ChannelState(
            generation = (o["generation"] as? JsonPrimitive)?.content ?: "",
            revision = (o["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
            baseValues = (o["baseValues"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.let { k to it.content } }?.toMap() ?: emptyMap(),
            hasContacted = (o["hasContacted"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
    }

    private fun saveState(state: ChannelState, channelId: String) {
        val o = buildJsonObject {
            put("generation", state.generation); put("revision", state.revision); put("hasContacted", state.hasContacted)
            put("baseValues", JsonObject(state.baseValues.mapValues { JsonPrimitive(it.value) }))
        }
        store.edit().putString(stateKey(channelId), o.toString()).apply()
    }

    companion object {
        private const val FILE = "ui_prefs_sync"

        fun bookkeeping(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        /** Sign Out and Remove Gateway: what this device remembers syncing goes, so the next sign-in takes the gateway's copy. */
        fun forget(context: Context, accountId: String) {
            bookkeeping(context).edit().remove("hq.uiPrefsSync.${GatewayUiPreferencesChannel.HTTP_CHANNEL}|$accountId")
                .remove("hq.uiPrefsSync.local-file|$accountId").apply()
        }
    }
}
