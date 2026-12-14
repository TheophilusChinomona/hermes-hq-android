package net.sitekings.hermeshq.sync

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException

// [sync] What the owner sets follows them from device to device (upstream HermesKit/Store/GatewaySync.swift). Each synced
// thing is one document on the gateway: `ui_meta["hermes-hq-sync.<name>"]` on the default bot's profile, so every device
// signed in to that gateway reads the same one, whatever address it was signed in with. The envelope is
//
//     {"v": 1, "at": <ms, rises with every write>, "by": "<device>", "data": <the document>}
//
// - Pull: every roster carries `ui_meta`. A document whose `at` is past the one this phone last took is adopted, unless
//   this phone has a change of its own waiting (then the write below settles it).
// - Push: 600 ms after a change, read the roster, take in what another device wrote since (`REBASE`), write with
//   compare-and-swap where the gateway has it, and try again on a conflict.
// - A phone that never synced a document and has one of its own merges the two (`FIRST_CONTACT`) and writes the result.
// - Offline: the change waits (kept across launches) and goes after the next roster.
// - Each write is capped at 64 KB by the gateway; a document past [MAX_BYTES] stays on the phone.

/** How a document coming from the gateway meets this phone's copy. */
enum class GatewaySyncMerge {
    /** Nothing is waiting here: the gateway's copy replaces this one. */
    REPLACE,
    /** This phone never synced it and holds its own: keep both where the document can. */
    FIRST_CONTACT,
    /** A change made here is about to be written over a newer copy from another device: keep this phone's change. */
    REBASE,
}

/** A store whose user choices are kept on the gateway for every device. */
interface GatewaySynced {
    /** The `ui_meta` key's tail ("settings" → `hermes-hq-sync.settings`). */
    val syncName: String
    /** Its synced part now (compared with the last one sent or taken, so only a real change writes). */
    fun syncValue(): JsonElement
    /** The gateway's copy. [base]: the copy both devices last agreed on (null before the first sync). */
    fun adoptSynced(value: JsonElement, merge: GatewaySyncMerge, base: JsonElement?)
    /** Nothing of its own on disk: what this phone remembers syncing is about a copy that is gone. */
    val syncStartedEmpty: Boolean get() = false
}

/** The gateway calls the sync makes: `profiles.list` (slim) and `profiles.configure`. */
interface GatewaySyncTransport {
    suspend fun profiles(): JsonElement
    suspend fun configure(params: JsonObject): JsonElement
}

/** The document's wrapper on the gateway. */
data class GatewaySyncEnvelope(val at: Double, val by: String, val data: JsonElement) {
    val json: JsonObject get() = buildJsonObject {
        put("v", 1); put("at", SyncedValue.num(at)); put("by", by); put("data", data)
    }

    companion object {
        fun of(raw: JsonElement?): GatewaySyncEnvelope? {
            val o = raw as? JsonObject ?: return null
            if ((o["v"] as? JsonPrimitive)?.intOrNull != 1) return null
            val at = (o["at"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return null
            val data = o["data"]?.takeIf { it !is JsonNull } ?: return null
            return GatewaySyncEnvelope(at, (o["by"] as? JsonPrimitive)?.contentOrNull ?: "", SyncedValue.canon(data))
        }
    }
}

class GatewaySync(
    private val transport: GatewaySyncTransport,
    private val accountId: String,
    private val deviceName: String,
    private val store: SharedPreferences,
    private val scope: CoroutineScope,
    private val now: () -> Double = { System.currentTimeMillis().toDouble() },
) {
    private val documents = LinkedHashMap<String, GatewaySynced>()
    /** What each document was when last written or adopted (only a value that differs is a change; a rebase's base). */
    private val known = HashMap<String, JsonElement>()
    private val stateCache = HashMap<String, State>()
    private val lastRaw = HashMap<String, JsonElement?>()
    private val adopting = HashSet<String>()
    private var debounce: Job? = null
    private var flushing = false
    private var failures = 0
    /** The gateway answered that it can't take the write: nothing is tried again until the next change. */
    private var cantWrite = false
    /** What each document was when the gateway couldn't take it: the same value again is no change. */
    private val heldBack = HashMap<String, JsonElement>()
    private var closed = false
    private var lastRow: JsonObject? = null

    var debounceMs = 600L
    var backoffUnitMs = 1_000L
    var writes = 0; private set

    init {
        store.getString(knownKey(accountId), null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?.forEach { (k, v) -> known[k] = v }
    }

    private fun saveKnown() { store.edit().putString(knownKey(accountId), JsonObject(known).toString()).apply() }

    fun shutdown() {
        closed = true
        debounce?.cancel(); debounce = null
    }

    // ---- Documents ----------------------------------------------------------------------------------------------------

    /** Adds a document. A change made before (offline, then the app quit) is remembered as waiting and goes after the next roster. */
    fun register(document: GatewaySynced) {
        val name = document.syncName
        documents[name] = document
        if (document.syncStartedEmpty && (known[name] != null || store.contains(stateKey(name, accountId)))) {
            known.remove(name); stateCache.remove(name); store.edit().remove(stateKey(name, accountId)).apply(); saveKnown()
        }
        val value = document.syncValue()
        if (known[name] == null) { known[name] = value; saveKnown() }
        else if (known[name] != value && !state(name).pending) save(state(name).copy(pending = true), name)
        lastRow?.let { pulledRow(it) }
    }

    /** The document says it may have changed. Nothing is written unless its value differs from the last one known. */
    fun changed(name: String) {
        if (closed || name in adopting) return
        val document = documents[name] ?: return
        val value = document.syncValue()
        if (value == known[name] || value == heldBack[name]) return
        val s = state(name)
        if (!s.pending) save(s.copy(pending = true), name)
        failures = 0
        cantWrite = false
        arm(debounceMs)
    }

    val hasPending: Boolean get() = documents.keys.any { state(it).pending }

    // ---- Pull ---------------------------------------------------------------------------------------------------------

    /** A fresh `profiles.list` answer is in: adopt what another device wrote, then send what waits here. */
    fun pulled(profiles: JsonElement) { defaultRow(profiles)?.let(::pulledRow) }

    private fun pulledRow(row: JsonObject) {
        if (closed) return
        lastRow = row
        val meta = row["ui_meta"] as? JsonObject
        for ((name, document) in documents) {
            val raw = meta?.get(KEY_PREFIX + name)
            if (lastRaw.containsKey(name) && lastRaw[name] == raw) continue
            lastRaw[name] = raw
            var s = state(name)
            val envelope = GatewaySyncEnvelope.of(raw)
            if (envelope == null) {
                // None on the gateway yet (or it was cleared): this phone's copy goes up.
                if (!s.pending) save(s.copy(pending = true), name)
                continue
            }
            if (envelope.at <= s.base) continue
            if (s.pending) continue                       // the write settles it (rebase)
            adopt(document, envelope, if (s.base == 0.0) GatewaySyncMerge.FIRST_CONTACT else GatewaySyncMerge.REPLACE)
            s = s.copy(base = envelope.at, pending = document.syncValue() != envelope.data)
            save(s, name)
        }
        if (!hasPending || debounce?.isActive == true || flushing || cantWrite || failures >= MAX_TRIES) return
        arm(debounceMs)
    }

    private fun adopt(document: GatewaySynced, envelope: GatewaySyncEnvelope, merge: GatewaySyncMerge) {
        val name = document.syncName
        adopting += name
        val base = if (state(name).base == 0.0) null else known[name]
        try { document.adoptSynced(envelope.data, merge, base) } finally { adopting -= name }
        known[name] = if (merge == GatewaySyncMerge.REPLACE) document.syncValue() else envelope.data
        saveKnown()
        AppLog.trace("sync") { "$name: took the copy from ${envelope.by.ifEmpty { "another device" }} (${merge.name.lowercase()})" }
    }

    // ---- Push ---------------------------------------------------------------------------------------------------------

    private fun arm(afterMs: Long) {
        debounce?.cancel()
        debounce = scope.launch {
            delay(afterMs)
            debounce = null
            flush()
        }
    }

    /** Sends what waits now (leaving the app; tests). */
    suspend fun flushNow() {
        debounce?.cancel(); debounce = null
        flush()
    }

    private suspend fun flush() {
        if (closed || flushing || !hasPending || cantWrite) return
        flushing = true
        var offline = false
        var ok: Boolean
        try {
            ok = publish()
        } catch (e: CancellationException) {
            flushing = false; throw e
        } catch (e: RpcTransportException) {
            offline = true; ok = false
        } catch (e: CantKeep) {
            flushing = false; cantWrite = true; holdBack()
            AppLog.note("sync", "the gateway answered without keeping the synced documents; the next change tries again")
            return
        } catch (e: RpcException) {
            if (e.code == -32601 || e.code == 4000) {
                flushing = false; cantWrite = true; holdBack()
                AppLog.note("sync", "the gateway can't keep synced documents (${e.code}); the next change tries again")
                return
            }
            ok = false
        } catch (e: Exception) {
            ok = false
        }
        flushing = false
        if (closed) return
        if (ok) {
            failures = 0
            if (hasPending) arm(debounceMs)               // changed while the write was out
        } else if (!offline) {
            failures++
            if (failures >= MAX_TRIES) { holdBack(); AppLog.note("sync", "gave up after $failures tries; the next change tries again"); return }
            arm(minOf(30_000L, backoffUnitMs * (1L shl (failures - 1))))
        }
    }

    private fun holdBack() { for ((name, d) in documents) if (state(name).pending) heldBack[name] = d.syncValue() }

    private class CantKeep : Exception("ui_meta not kept")

    /** Read, merge, write the waiting documents in one compare-and-swap write (as many as fit). False: a conflict or refusal. */
    private suspend fun publish(): Boolean {
        val names = documents.keys.filter { state(it).pending }.sorted()
        if (names.isEmpty()) return true
        val row = defaultRow(transport.profiles()) ?: return false
        if (closed) return false
        val profileName = (row["name"] as? JsonPrimitive)?.contentOrNull ?: "default"
        val revisions = row["ui_meta_revisions"] as? JsonObject
        val meta = row["ui_meta"] as? JsonObject
        val out = LinkedHashMap<String, JsonElement>()
        val expected = LinkedHashMap<String, JsonElement>()
        val written = HashMap<String, Pair<Double, JsonElement>>()
        var total = 0
        for (name in names) {
            val document = documents[name] ?: continue
            val key = KEY_PREFIX + name
            var s = state(name)
            val remote = GatewaySyncEnvelope.of(meta?.get(key))
            if (remote != null && remote.at > s.base) {
                // Another device wrote since this one last took it: its copy comes in under this phone's change.
                adopt(document, remote, if (s.base == 0.0) GatewaySyncMerge.FIRST_CONTACT else GatewaySyncMerge.REBASE)
                s = s.copy(base = remote.at); save(s, name)
            }
            val value = document.syncValue()
            if (remote != null && remote.data == value) {        // already there
                save(s.copy(pending = false, base = remote.at), name)
                known[name] = value; saveKnown()
                continue
            }
            val at = maxOf(now(), (remote?.at ?: 0.0) + 1, s.base + 1)
            val json = GatewaySyncEnvelope(at, deviceName, value).json
            val size = json.toString().toByteArray(Charsets.UTF_8).size
            if (size > MAX_BYTES) {
                AppLog.note("sync", "$name: $size bytes is past the gateway's limit; kept on this phone")
                save(s.copy(pending = false), name)
                known[name] = value; saveKnown()
                continue
            }
            if (total + size > MAX_BYTES) continue             // the rest goes in the next write
            total += size
            out[key] = json
            expected[key] = JsonPrimitive((revisions?.get(key) as? JsonPrimitive)?.intOrNull ?: 0)
            written[name] = at to value
        }
        if (out.isEmpty()) return true
        val params = buildJsonObject {
            put("name", profileName)
            put("ui_meta", JsonObject(out))
            if (revisions != null) put("ui_meta_expected_revisions", JsonObject(expected))
        }
        val answer = transport.configure(params)
        writes++
        if (closed) return true
        // Hermes says whether it took `ui_meta`; an answer that doesn't say never keeps it.
        val applied = ((answer as? JsonObject)?.get("applied") as? JsonObject)
        val took = (applied?.get("ui_meta") as? JsonPrimitive)?.booleanOrNull ?: throw CantKeep()
        if (!took) return false
        for ((name, w) in written) {
            val document = documents[name]
            save(State(base = w.first, pending = document?.let { it.syncValue() != w.second } ?: false), name)
            known[name] = w.second
            heldBack.remove(name)
            lastRaw.remove(name)
        }
        saveKnown()
        return true
    }

    // ---- Per-document state on this phone -----------------------------------------------------------------------------

    private data class State(val base: Double = 0.0, val pending: Boolean = false)

    private fun state(name: String): State = stateCache.getOrPut(name) {
        val o = store.getString(stateKey(name, accountId), null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        State((o?.get("base") as? JsonPrimitive)?.doubleOrNull ?: 0.0, (o?.get("pending") as? JsonPrimitive)?.booleanOrNull ?: false)
    }

    private fun save(s: State, name: String) {
        stateCache[name] = s
        store.edit().putString(stateKey(name, accountId), buildJsonObject { put("base", SyncedValue.num(s.base)); put("pending", s.pending) }.toString()).apply()
    }

    companion object {
        const val KEY_PREFIX = "hermes-hq-sync."
        /** Under the gateway's 64 KB cap per write, with room for the envelope. */
        const val MAX_BYTES = 60_000
        const val MAX_TRIES = 6
        const val DEVICE_NAME = "Android"

        fun stateKey(name: String, accountId: String) = "hq.gatewaySync.$name|$accountId"
        private fun knownKey(accountId: String) = "hq.gatewaySync.known|$accountId"

        /** The default bot's row in a `profiles.list` answer. */
        fun defaultRow(answer: JsonElement?): JsonObject? {
            val rows = ((answer as? JsonObject)?.get("profiles") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
            return rows.firstOrNull { (it["name"] as? JsonPrimitive)?.contentOrNull == "default" }
                ?: rows.firstOrNull { (it["is_default"] as? JsonPrimitive)?.booleanOrNull == true }
        }

        /**
         * Sign Out / Remove Gateway deleted the account's model preferences: this phone forgets the per-account part of
         * the "settings" document's bookkeeping, so the next sign-in takes the gateway's favourites, recents and presets.
         */
        fun forgetAccountSettings(store: SharedPreferences, accountId: String) {
            val e = store.edit().remove(stateKey("settings", accountId))
            store.getString(knownKey(accountId), null)?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }?.let { saved ->
                val settings = (saved["settings"] as? JsonObject)?.filterKeys { !it.contains(SyncedSettings.ACCOUNT_TOKEN) }
                val next = LinkedHashMap(saved)
                if (settings.isNullOrEmpty()) next.remove("settings") else next["settings"] = JsonObject(settings)
                if (next.isEmpty()) e.remove(knownKey(accountId)) else e.putString(knownKey(accountId), JsonObject(next).toString())
            }
            e.apply()
        }
    }
}
