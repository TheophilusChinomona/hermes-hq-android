package net.sitekings.hermeshq.screen

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson

/** One hold saved by an earlier run: the viewer id, its hash, and when (seconds since 1970). */
data class SavedHold(val id: String, val hash: String, val at: Double)

/**
 * Who held control, remembered (upstream `ScreenHolds`, docs/spec/3x-screen.md §5.8, §3.3). Hermes honours a viewer id
 * only on the `/api/ws` connection that minted it and names a lease's holder by hash, so the phone keeps this run's
 * holds (to take the lease again with a new id after a reconnect) and one saved hold per gateway and bot (to offer
 * "You were in control" after a relaunch). The preferences hold ids only, never content; a viewer id can do nothing
 * but release its own hold.
 */
class ScreenHolds(private val prefs: SharedPreferences, private val now: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    sealed class Leave {
        /** Holding with the stream open: its close 1000 hands back. */
        data object CloseHandsBack : Leave()
        /** Release this id with force (holding with the stream down, or a hold saved by an earlier run). */
        data class Release(val id: String) : Leave()
        data object Nothing : Leave()
    }

    fun own(account: String, profile: String): String? = session[key(account, profile)]
    fun clearOwn(account: String, profile: String) { session.remove(key(account, profile)) }

    /** Call whenever the lease or the viewer changes. */
    fun note(lease: ScreenLease?, viewerId: String?, account: String, profile: String) {
        lease ?: return
        if (viewerId != null && ScreenWire.holds(lease, viewerId)) {
            session[key(account, profile)] = viewerId
            if (saved(account, profile)?.hash != ScreenWire.viewerHash(viewerId)) save(viewerId, account, profile)
        } else if (lease.holder == ScreenHolder.AGENT || (lease.viewerHash != null && lease.viewerHash != saved(account, profile)?.hash)) {
            // Known to be someone else's (or the bot's): the saved hold is over.
            forget(account, profile)
            if (lease.holder == ScreenHolder.AGENT) session.remove(key(account, profile))
        }
    }

    /** The saved hold, or null when there is none, it can't be read, its hash is wrong or it is 24 hours old. */
    fun saved(account: String, profile: String): SavedHold? {
        val k = heldKey(account, profile)
        val text = try { prefs.getString(k, null) } catch (e: ClassCastException) { null }
        if (text == null) { if (prefs.contains(k)) prefs.edit().remove(k).apply(); return null }
        val hold = try {
            val o = HermesJson.parseToJsonElement(text).jsonObject
            SavedHold(
                (o["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                (o["hash"] as? JsonPrimitive)?.contentOrNull ?: "",
                (o["at"] as? JsonPrimitive)?.double ?: -1.0,
            )
        } catch (e: Exception) { null }
        if (hold == null || hold.id.isEmpty() || hold.hash != ScreenWire.viewerHash(hold.id)) { prefs.edit().remove(k).apply(); return null }
        val age = now() - hold.at
        if (age < 0 || age >= MAX_AGE_S) { prefs.edit().remove(k).apply(); return null }
        return hold
    }

    fun save(viewerId: String, account: String, profile: String) {
        val o = buildJsonObject { put("id", viewerId); put("hash", ScreenWire.viewerHash(viewerId)); put("at", now()) }
        prefs.edit().putString(heldKey(account, profile), o.toString()).apply()
    }

    fun forget(account: String, profile: String) { prefs.edit().remove(heldKey(account, profile)).apply() }

    companion object {
        const val MAX_AGE_S = 24 * 60 * 60.0
        const val PREFS = "hq.screen.holds"

        /** This run's newest hold per `account|profile`. Empty after a relaunch, so nothing is reclaimed silently. */
        private val session = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun key(account: String, profile: String) = "$account|$profile"
        fun heldKey(account: String, profile: String) = "hq.screen.held.$account.$profile"

        internal fun clearSession() = session.clear()

        /** After a re-observe minted a new id: the lease is a person's, not the new id's, and names an id this app held. */
        fun shouldReclaim(prior: String?, minted: String, lease: ScreenLease?, own: String?): Boolean {
            if (lease == null || lease.holder != ScreenHolder.HUMAN) return false
            val hash = lease.viewerHash ?: return false
            if (hash == ScreenWire.viewerHash(minted)) return false
            return (prior != null && hash == ScreenWire.viewerHash(prior)) || (own != null && hash == ScreenWire.viewerHash(own))
        }

        /** The lease still names a hold saved by an earlier run and this attach does not hold it. */
        fun heldBefore(saved: SavedHold?, lease: ScreenLease?, viewerId: String?): SavedHold? {
            if (saved == null || lease?.holder != ScreenHolder.HUMAN || lease.viewerHash != saved.hash) return null
            return if (viewerId != null && ScreenWire.viewerHash(viewerId) == saved.hash) null else saved
        }

        fun leave(holding: Boolean, streamOpen: Boolean, viewerId: String?, saved: SavedHold?): Leave = when {
            holding && streamOpen -> Leave.CloseHandsBack
            holding && viewerId != null -> Leave.Release(viewerId)
            saved != null -> Leave.Release(saved.id)
            else -> Leave.Nothing
        }
    }
}

/** What a live Mac screen needs to know about control (upstream `MacScreen`). */
data class MacScreen(val control: Boolean = false, val inputReady: Boolean = false, val locked: Boolean = false, val secureInput: Boolean = false) {
    companion object {
        /** Null unless the plugin is installed (`installed === true`). */
        fun parse(health: JsonElement?): MacScreen? {
            val o = health as? JsonObject ?: return null
            if (o.flag("installed") != true) return null
            val helper = o["helper"] as? JsonObject
            val control = o.flag("control") == true
            val events = (helper?.get("tcc") as? JsonObject)?.flag("events") == true
            return MacScreen(control, control && events, helper?.flag("locked") == true, helper?.flag("secure_input") == true)
        }

        private fun JsonObject.flag(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

        /** The Mac screen notes under the picture, in iOS's order. */
        fun notes(mac: MacScreen?): List<String> {
            mac ?: return emptyList()
            return listOfNotNull(
                "Control needs setup on this Mac before taps and typing can work.".takeIf { !mac.control },
                "The Mac is locked: taps and typing are ignored until it is unlocked at the Mac.".takeIf { mac.locked },
                "A password field has focus on the Mac, so macOS blocks typed text.".takeIf { mac.secureInput },
            )
        }
    }
}

/**
 * Reads the Mac screen plugin's health route (upstream `MacScreenHealthReader`): its current name, then the one from
 * before the rename (an older install still answers there), remembering which answered. Null when neither exists (404);
 * any other failure throws, and the caller keeps its last value.
 */
class MacScreenHealthReader(private val get: suspend (String) -> JsonElement) {
    var remembered: String? = null
        private set

    suspend fun read(): JsonElement? {
        val order = if (remembered == LEGACY) listOf(LEGACY, CURRENT) else listOf(CURRENT, LEGACY)
        for (route in order) {
            try {
                val answer = get(route)
                remembered = route
                return answer
            } catch (e: GatewayError) {
                if (e.status == 404) continue
                throw e
            }
        }
        remembered = null
        return null
    }

    companion object {
        const val CURRENT = "/api/plugins/hermes-hq-screen/health"
        const val LEGACY = "/api/plugins/dispatch-screen/health"
        const val EVERY_MS = 15_000L
    }
}
