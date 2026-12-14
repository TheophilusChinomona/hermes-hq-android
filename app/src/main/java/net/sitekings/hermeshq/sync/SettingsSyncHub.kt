package net.sitekings.hermeshq.sync

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.models.ModelPrefs
import net.sitekings.hermeshq.net.GatewayConnection

/**
 * [sync] The app's side of the settings that follow the owner from device to device (upstream SyncHub, its settings
 * part): for the signed-in gateway account, the "settings" and "library" documents on one [GatewaySync]. A synced
 * preference changing here is looked at once things settle (300 ms); a roster brings what another device wrote; leaving
 * the app sends what waits.
 */
class SettingsSyncHub(
    private val context: Context,
    private val accountId: String,
    transport: GatewaySyncTransport,
    private val scope: CoroutineScope,
) {
    private val bookkeeping = bookkeeping(context)
    private val store = SyncedSettingsStore({ context.applicationContext.getSharedPreferences(it, Context.MODE_PRIVATE) }, accountId)
    val sync = GatewaySync(transport, accountId, GatewaySync.DEVICE_NAME, bookkeeping, scope)
    val documents: List<SettingsSync> = listOf(false, true).map { library ->
        SettingsSync(library, accountId, store, bookkeeping).also { d ->
            d.syncChanged = { sync.changed(d.syncName) }
            d.onAdopted = { keys -> SettingsAdopted.refresh(context, accountId, keys) }
        }
    }
    private var check: Job? = null
    private var closed = false

    // Held here: SharedPreferences keeps its listeners weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> scheduleCheck() }
    private val watched = SyncedSettings.files.map { context.applicationContext.getSharedPreferences(it, Context.MODE_PRIVATE) }
    private val stopModels: () -> Unit

    init {
        documents.forEach(sync::register)
        watched.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
        // Model preference changes go into the document at once (no 300 ms window lost on a quick trip out of the app).
        stopModels = ModelPrefs.listen(accountId) { documents.first().checkNow() }
    }

    private fun scheduleCheck() {
        if (closed || check?.isActive == true) return
        check = scope.launch {
            delay(300)
            check = null
            checkNow()
        }
    }

    /** Looks at the synced preferences now (before a roster is taken in, and before leaving the app). */
    fun checkNow() {
        if (closed) return
        check?.cancel(); check = null
        documents.forEach { it.checkNow() }
    }

    /** A `profiles.list` answer arrived. */
    fun rosterArrived(profiles: JsonElement) {
        checkNow()
        sync.pulled(profiles)
    }

    /** Leaving the app: what waits goes now. */
    suspend fun flushNow() {
        checkNow()
        sync.flushNow()
    }

    fun stop() {
        closed = true
        check?.cancel(); check = null
        watched.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        stopModels()
        sync.shutdown()
    }

    companion object {
        private const val FILE = "hq_gateway_sync"

        fun bookkeeping(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        /** Sign Out and Remove Gateway: the account's per-account sync bookkeeping goes with its model preferences. */
        fun forget(context: Context, accountId: String) = SettingsSync.forgetAccountKeys(bookkeeping(context), accountId)

        /** The gateway's own calls for a signed-in connection. */
        fun transport(conn: GatewayConnection) = object : GatewaySyncTransport {
            override suspend fun profiles(): JsonElement = conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 20_000)
            override suspend fun configure(params: JsonObject): JsonElement = conn.call("profiles.configure", params, 20_000)
        }
    }
}

/**
 * After settings from another device were written underneath the screens: each preference holder that keeps a copy
 * reads again (upstream SettingsAdopted).
 */
object SettingsAdopted {
    fun refresh(context: Context, accountId: String, keys: List<String>) {
        if (keys.isEmpty()) return
        net.sitekings.hermeshq.settings.AppPrefs.get(context).reloadSynced()
        net.sitekings.hermeshq.settings.AppearancePrefs.existing?.reload()
        net.sitekings.hermeshq.settings.ChatLookPrefs.get(context).reloadSynced()
        net.sitekings.hermeshq.voice.VoicePrefs.get(context).reloadSynced()
        net.sitekings.hermeshq.voice.LiveWords.reload()
        net.sitekings.hermeshq.voice.WordFixes.reload()
        val modelKeys = listOf(ModelPrefs.FAVORITES, ModelPrefs.PRESETS, ModelPrefs.FOLDED, ModelPrefs.RECENTS).map { "$it|$accountId" }
        if (keys.any { it in modelKeys }) ModelPrefs.get(context, accountId).also { it.clearMissingStars() }.changedElsewhere()
    }
}
