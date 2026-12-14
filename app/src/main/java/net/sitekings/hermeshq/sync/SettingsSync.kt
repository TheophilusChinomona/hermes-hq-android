package net.sitekings.hermeshq.sync

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.models.ModelPrefs
import net.sitekings.hermeshq.models.UiPreferencesMerge
import net.sitekings.hermeshq.net.HermesJson

// [sync] The app's settings follow the owner from device to device (upstream HermesKit/Settings/SettingsSync.swift). Each
// setting carries the time it was last set, so a theme changed on the Mac and a prompt saved on this phone at the same
// moment both survive (the newer of each setting wins, not the newer of the whole list). Two documents: "settings" (the
// switches and choices, and the per-account ones) and "library" (saved Prompts and Word Fixes, the big ones). Which
// settings travel, and how this phone keeps them: [SyncedSettings].

/** One of the two settings documents. */
class SettingsSync(
    private val library: Boolean,
    private val accountId: String,
    private val settings: SyncedSettingsStore,
    private val bookkeeping: SharedPreferences,
    var now: () -> Double = { System.currentTimeMillis().toDouble() },
) : GatewaySynced {
    override val syncName: String = if (library) "library" else "settings"
    private val stampsKey = "hq.gatewaySync.stamps.$syncName|$accountId"
    private val foreignKey = "hq.gatewaySync.foreign.$syncName|$accountId"

    /** The time each synced key was last set, here or taken from another device (ms). */
    private val stamps = HashMap<String, Double>()
    /** Each synced key's value as last seen here (absent: not set). */
    private var values: Map<String, JsonElement> = emptyMap()
    private var writing = false
    /**
     * The document's settings this phone has no place for (the iPhone's Mac look, its starred commands …), as the last
     * copy taken carried them: kept and written back untouched, so this phone never drops another device's settings.
     */
    private var foreign: Map<String, JsonElement> = emptyMap()

    /** Told when a setting changed here. */
    var syncChanged: (() -> Unit)? = null
    /** Told after settings from another device were written (this phone's keys), so screens that keep a copy read again. */
    var onAdopted: ((List<String>) -> Unit)? = null

    init {
        bookkeeping.getString(stampsKey, null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?.forEach { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { stamps[k] = it } }
        foreign = bookkeeping.getString(foreignKey, null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: emptyMap()
        values = current()
        // A setting made before settings synced has no time: it gets the oldest one there is, so whichever device reaches
        // the gateway first sets the starting point and the other takes it.
        for (key in values.keys) if (stamps[key] == null) stamps[key] = UNSTAMPED
    }

    private fun current(): Map<String, JsonElement> = settings.snapshot(library)

    private fun saveStamps() {
        bookkeeping.edit().putString(stampsKey, JsonObject(stamps.mapValues { SyncedValue.num(it.value) }).toString()).apply()
    }

    /** A synced preference may have changed: the keys that differ get a time past any they had (clock skew can't lose them). */
    fun checkNow() {
        if (writing) return
        val next = current()
        if (next == values) return
        val clock = now()
        for (key in next.keys + values.keys) if (next[key] != values[key]) stamps[key] = maxOf(clock, (stamps[key] ?: 0.0) + 1)
        values = next
        saveStamps()
        syncChanged?.invoke()
    }

    override fun syncValue(): JsonElement = JsonObject(foreign + (values.keys + stamps.keys).associateWith { key ->
        JsonObject(mapOf("at" to SyncedValue.num(stamps[key] ?: 0.0), "v" to (values[key] ?: JsonNull)))
    })

    /**
     * Each setting: scalars take the newer copy (with the clock-skew guard when untouched since [base]); the model lists
     * (favourites, folded providers, presets, recents) merge three ways on first contact and rebase, so additions and
     * removals made on two devices both survive.
     */
    override fun adoptSynced(value: JsonElement, merge: GatewaySyncMerge, base: JsonElement?) {
        val written = ArrayList<String>()
        val remoteMap = value as? JsonObject ?: return
        val baseMap = base as? JsonObject ?: JsonObject(emptyMap())
        writing = true
        val unknown = LinkedHashMap<String, JsonElement>()
        try {
            for ((key, entry) in remoteMap) {
                val localKey = settings.localKey(key, library)
                if (localKey == null) { unknown[key] = entry; continue }
                val e = entry as? JsonObject
                val remoteAt = (e?.get("at") as? JsonPrimitive)?.doubleOrNull ?: 0.0
                val remoteVal = e?.get("v") ?: JsonNull
                val localAt = stamps[key] ?: 0.0
                val localVal = values[key] ?: JsonNull
                val baseVal = (baseMap[key] as? JsonObject)?.get("v") ?: JsonNull

                val kind = collectionKind(key)
                val chosen: Pair<JsonElement, Double>? = if (kind != null) {
                    mergeCollection(kind, merge, base != null, baseVal, localVal, localAt, remoteVal, remoteAt)
                } else {
                    val remoteChangedOnly = base != null && localVal == baseVal && remoteVal != baseVal
                    val take = remoteAt > localAt || (localAt <= UNSTAMPED && remoteAt >= localAt) || (merge == GatewaySyncMerge.REPLACE && remoteChangedOnly)
                    if (take) remoteVal to maxOf(remoteAt, if (remoteChangedOnly) localAt else remoteAt) else null
                }
                chosen ?: continue
                stamps[key] = chosen.second
                if (chosen.first == localVal) continue
                if (!settings.write(key, chosen.first.takeIf { it !is JsonNull }, library)) continue
                written += localKey
            }
        } finally { writing = false }
        values = current()
        saveStamps()
        if (unknown != foreign) {
            foreign = unknown
            bookkeeping.edit().apply { if (unknown.isEmpty()) remove(foreignKey) else putString(foreignKey, JsonObject(unknown).toString()) }.apply()
        }
        if (written.isNotEmpty()) onAdopted?.invoke(written)
    }

    // ---- Three-way merge for the model lists ---------------------------------------------------------------------------

    internal enum class Kind { DATA_STRINGS, ARRAY_STRINGS, DATA_OBJECT, DATA_RECENTS }

    private fun collectionKind(key: String): Kind? = when (key) {
        "${ModelPrefs.FAVORITES}|${SyncedSettings.ACCOUNT_TOKEN}" -> Kind.DATA_STRINGS
        "${ModelPrefs.FOLDED}|${SyncedSettings.ACCOUNT_TOKEN}", "hq.favorite-commands|${SyncedSettings.ACCOUNT_TOKEN}" -> Kind.ARRAY_STRINGS
        "${ModelPrefs.PRESETS}|${SyncedSettings.ACCOUNT_TOKEN}" -> Kind.DATA_OBJECT
        "${ModelPrefs.RECENTS}|${SyncedSettings.ACCOUNT_TOKEN}" -> Kind.DATA_RECENTS
        else -> null
    }

    private fun mergeCollection(kind: Kind, merge: GatewaySyncMerge, hasBase: Boolean, baseVal: JsonElement, localVal: JsonElement, localAt: Double,
                                remoteVal: JsonElement, remoteAt: Double): Pair<JsonElement, Double>? = when (merge) {
        GatewaySyncMerge.REPLACE -> {
            val remoteChangedOnly = hasBase && localVal == baseVal && remoteVal != baseVal
            if (remoteAt > localAt || (localAt <= UNSTAMPED && remoteAt >= localAt) || remoteChangedOnly)
                remoteVal to maxOf(remoteAt, if (remoteChangedOnly) localAt else remoteAt) else null
        }
        GatewaySyncMerge.FIRST_CONTACT -> when {
            localVal is JsonNull -> if (remoteVal is JsonNull) null else remoteVal to remoteAt
            // Keep this phone's and make sure its time beats the gateway's null, so this copy goes up.
            remoteVal is JsonNull -> localVal to maxOf(now(), remoteAt + 1, localAt)
            localVal == remoteVal -> remoteVal to maxOf(remoteAt, localAt)
            else -> {
                val merged = union(kind, localVal, remoteVal)
                merged to (if (merged == remoteVal) maxOf(remoteAt, localAt) else maxOf(now(), remoteAt + 1, localAt + 1))
            }
        }
        GatewaySyncMerge.REBASE -> {
            val localChanged = localVal != baseVal
            val remoteChanged = remoteVal != baseVal
            when {
                !localChanged && remoteChanged -> remoteVal to maxOf(remoteAt, localAt)
                localChanged && !remoteChanged -> localVal to maxOf(now(), remoteAt + 1, localAt)
                localChanged && remoteChanged -> rebase(kind, baseVal, remoteVal, localVal) to maxOf(now(), remoteAt + 1, localAt + 1)
                else -> null
            }
        }
    }

    private fun union(kind: Kind, local: JsonElement, remote: JsonElement): JsonElement = when (kind) {
        Kind.DATA_STRINGS -> strings(UiPreferencesMerge.unionList(strings(local, true), strings(remote, true)), true)
        Kind.ARRAY_STRINGS -> strings(UiPreferencesMerge.unionList(strings(local, false), strings(remote, false)), false)
        Kind.DATA_OBJECT -> obj(obj(remote) + obj(local))
        Kind.DATA_RECENTS -> recents(mergeRecents(recents(local), recents(remote)))
    }

    private fun rebase(kind: Kind, base: JsonElement, remote: JsonElement, local: JsonElement): JsonElement = when (kind) {
        Kind.DATA_STRINGS -> strings(UiPreferencesMerge.rebaseList(strings(base, true), strings(remote, true), strings(local, true)), true)
        Kind.ARRAY_STRINGS -> strings(UiPreferencesMerge.rebaseList(strings(base, false), strings(remote, false), strings(local, false)), false)
        Kind.DATA_OBJECT -> obj(UiPreferencesMerge.rebaseRecord(obj(base), obj(remote), obj(local)))
        Kind.DATA_RECENTS -> recents(mergeRecents(recents(local), recents(remote)))
    }

    private fun parsedData(e: JsonElement): JsonElement? =
        SyncedValue.dataOf(e)?.toString(Charsets.UTF_8)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }

    private fun strings(e: JsonElement, asData: Boolean): List<String> {
        if (e is JsonNull) return emptyList()
        if (asData) return (parsedData(e) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.ifEmpty { null } } ?: emptyList()
        val (tag, v) = SyncedValue.untag(e) ?: return emptyList()
        if (tag != "a") return emptyList()
        return (v as? JsonArray)?.mapNotNull { SyncedValue.stringOf(it)?.ifEmpty { null } } ?: emptyList()
    }

    private fun strings(items: List<String>, asData: Boolean): JsonElement {
        if (items.isEmpty()) return JsonNull
        val array = JsonArray(items.map(::JsonPrimitive))
        return if (asData) SyncedValue.data(array.toString().toByteArray(Charsets.UTF_8)) else SyncedValue.tree(array) ?: JsonNull
    }

    private fun obj(e: JsonElement): Map<String, JsonElement> = if (e is JsonNull) emptyMap() else (parsedData(e) as? JsonObject) ?: emptyMap()

    private fun obj(o: Map<String, JsonElement>): JsonElement =
        if (o.isEmpty()) JsonNull else SyncedValue.data(JsonObject(o).toString().toByteArray(Charsets.UTF_8))

    private data class Recent(val id: String, val name: String, val provider: String, val providerName: String?)

    private fun recents(e: JsonElement): List<Recent> {
        if (e is JsonNull) return emptyList()
        return (parsedData(e) as? JsonArray)?.mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            Recent(s("id") ?: return@mapNotNull null, s("name") ?: return@mapNotNull null, s("provider") ?: return@mapNotNull null, s("providerName"))
        } ?: emptyList()
    }

    private fun mergeRecents(primary: List<Recent>, secondary: List<Recent>): List<Recent> {
        val seen = HashSet<String>()
        val out = ArrayList<Recent>()
        for (m in primary + secondary) {
            if (seen.add(ModelPrefs.lowercasedKey(ModelPrefs.key(m.provider, m.id)))) { out += m; if (out.size >= ModelPrefs.RECENTS_LIMIT) break }
        }
        return out
    }

    private fun recents(models: List<Recent>): JsonElement {
        if (models.isEmpty()) return JsonNull
        val rows = JsonArray(models.take(ModelPrefs.RECENTS_LIMIT).map { m ->
            JsonObject(buildMap {
                put("id", JsonPrimitive(m.id)); put("name", JsonPrimitive(m.name)); put("provider", JsonPrimitive(m.provider))
                m.providerName?.let { put("providerName", JsonPrimitive(it)) }
            })
        })
        return SyncedValue.data(rows.toString().toByteArray(Charsets.UTF_8))
    }

    companion object {
        /** The time of a setting made before settings synced. */
        const val UNSTAMPED = 1.0

        /**
         * Sign Out / Remove Gateway deleted the account's model preferences: the per-account stamps go with them, and the
         * sync's bookkeeping for them ([GatewaySync.forgetAccountSettings]); the phone's own settings keep theirs.
         */
        fun forgetAccountKeys(bookkeeping: SharedPreferences, accountId: String) {
            val key = "hq.gatewaySync.stamps.settings|$accountId"
            bookkeeping.getString(key, null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }?.let { saved ->
                val kept = saved.filterKeys { !it.contains(SyncedSettings.ACCOUNT_TOKEN) }
                bookkeeping.edit().apply { if (kept.isEmpty()) remove(key) else putString(key, JsonObject(kept).toString()) }.apply()
            }
            GatewaySync.forgetAccountSettings(bookkeeping, accountId)
        }
    }
}
