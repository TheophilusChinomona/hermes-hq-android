package net.sitekings.hermeshq.gateways

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.security.MessageDigest

/**
 * [all-gateways] The name a gateway account's caches go by on this phone: the SHA-256 of its whole account key, in hex.
 * Caches were once named by the key's 32-bit `hashCode()`, which two accounts can share; a full digest can't collide.
 */
object AccountScope {
    fun id(accountKey: String): String =
        MessageDigest.getInstance("SHA-256").digest(accountKey.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** The old 32-bit name (only [CacheKeyMigration] reads it). */
    internal fun legacy(accountKey: String): String = accountKey.hashCode().toString()
}

/**
 * The one-time move of the caches named by a 32-bit `hashCode()` to [AccountScope.id] names: the Bots list cache
 * (`lists/roster-*.json`), the newest messages (`lists/latest-*.json`), the bots' photos (`botphotos-*`), the Sessions
 * read state (`session_unread`) and the bots' unread dots (`unread`). An old name only one saved gateway could have
 * written moves to that gateway; one that two saved gateways share, or that no saved gateway owns, is deleted, so one
 * gateway's cache never shows under another. Re-runnable: a target that already exists wins, and the old copy goes.
 */
class CacheKeyMigration(private val filesDir: File, private val prefs: (String) -> SharedPreferences) {
    constructor(context: Context) : this(context.filesDir, { name -> context.getSharedPreferences(name, Context.MODE_PRIVATE) })

    data class Report(val moved: Int, val dropped: Int)

    /** Runs once (per install) when [accountKeys] is known; a phone with no saved gateway waits for one. */
    fun runIfNeeded(accountKeys: Collection<String>): Report? {
        val marker = prefs(MARKER_PREFS)
        if (marker.getBoolean(DONE, false)) return null
        if (accountKeys.isEmpty()) return null
        val report = migrate(accountKeys)
        marker.edit().putBoolean(DONE, true).commit()
        if (report.moved + report.dropped > 0) Log.i(TAG, "cache names: ${report.moved} moved, ${report.dropped} dropped")
        return report
    }

    /** Old name → the one saved account that could have written it (null: shared by several, so ambiguous). */
    private fun owners(accountKeys: Collection<String>): Map<String, String?> {
        val out = HashMap<String, String?>()
        for (key in accountKeys.toSet()) {
            val old = AccountScope.legacy(key)
            out[old] = if (out.containsKey(old)) null else key
        }
        return out
    }

    fun migrate(accountKeys: Collection<String>): Report {
        val owners = owners(accountKeys)
        var moved = 0; var dropped = 0
        fun owner(old: String): String? = owners[old]

        // Files and folders: roster-<old>.json, latest-<old>.json, botphotos-<old>.
        val lists = File(filesDir, "lists")
        for ((dir, prefix, suffix) in listOf(Triple(lists, "roster-", ".json"), Triple(lists, "latest-", ".json"), Triple(filesDir, "botphotos-", ""))) {
            val entries = dir.listFiles() ?: continue
            for (f in entries) {
                val old = f.name.removePrefix(prefix).removeSuffix(suffix)
                if (!f.name.startsWith(prefix) || !f.name.endsWith(suffix) || !LEGACY.matches(old)) continue
                val key = owner(old)
                val target = key?.let { File(dir, prefix + AccountScope.id(it) + suffix) }
                if (target != null && !target.exists() && f.renameTo(target)) moved++
                else { f.deleteRecursively(); dropped++ }
            }
        }

        // Sessions read state: one entry per account, named by the old hash.
        prefs("session_unread").let { p ->
            val e = p.edit()
            for ((name, value) in p.all) {
                if (!LEGACY.matches(name)) continue
                val key = owner(name)
                val target = key?.let { AccountScope.id(it) }
                if (target != null && !p.contains(target) && value is String) { e.putString(target, value); moved++ } else dropped++
                e.remove(name)
            }
            e.commit()
        }

        // Bot unread dots: "u|<old>|profile" (marker) and "b|<old>|profile" (baseline).
        prefs("unread").let { p ->
            val e = p.edit()
            for ((name, value) in p.all) {
                val m = DOT.matchEntire(name) ?: continue
                val (kind, old, profile) = m.destructured
                val key = owner(old)
                val target = key?.let { "$kind|${AccountScope.id(it)}|$profile" }
                when {
                    target == null || p.contains(target) -> dropped++
                    value is Boolean -> { e.putBoolean(target, value); moved++ }
                    value is Long -> { e.putLong(target, value); moved++ }
                    else -> dropped++
                }
                e.remove(name)
            }
            e.commit()
        }
        return Report(moved, dropped)
    }

    companion object {
        private const val TAG = "HQ"
        const val MARKER_PREFS = "cache_keys"
        const val DONE = "sha256_v1"
        /** A 32-bit `hashCode()` as text (a full digest is 64 hex characters, never this). */
        private val LEGACY = Regex("^-?\\d{1,10}$")
        private val DOT = Regex("^([ub])\\|(-?\\d{1,10})\\|(.*)$")
    }
}
