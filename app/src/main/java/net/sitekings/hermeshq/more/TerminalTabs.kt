package net.sitekings.hermeshq.more

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson

/**
 * What More › Terminal keeps on this device (upstream `TerminalSettings`, docs/spec/terminal.md "Tabs" and "Opening"):
 * the shells this device has open on a computer, one per tab, in tab order (32-hex names; a device from before tabs
 * had one under `hq.terminal.session.<account>`, which becomes the first tab), the names given to the tabs (kept by
 * position, so a name stays with its tab through New Shell), the tab in front, and whether opening asks for the
 * device's unlock (on at first).
 */
object TerminalTabs {
    /** The add-on holds 8 shells per computer, across every device. */
    const val MAX_TABS = 8
    /** Rename Tab… keeps at most this many characters. */
    const val MAX_NAME = 40
    const val LOCK_KEY = "hq.terminal.lock"

    private fun sessionKey(account: String) = "hq.terminal.session.$account"
    private fun sessionsKey(account: String) = "hq.terminal.sessions.$account"
    private fun namesKey(account: String) = "hq.terminal.names.$account"
    private fun tabKey(account: String) = "hq.terminal.tab.$account"

    private fun readList(prefs: SharedPreferences, key: String): List<String> = runCatching {
        HermesJson.parseToJsonElement(prefs.getString(key, null) ?: return emptyList()).jsonArray.map { it.jsonPrimitive.content }
    }.getOrDefault(emptyList())

    private fun list(values: List<String>) = JsonArray(values.map(::JsonPrimitive)).toString()

    /** The shells, one per tab (the first made on first use). */
    fun sessions(prefs: SharedPreferences, account: String): List<String> {
        val saved = readList(prefs, sessionsKey(account)).filter(TerminalWire::isSession)
        if (saved.isNotEmpty()) return saved.take(MAX_TABS)
        val first = prefs.getString(sessionKey(account), null)?.takeIf(TerminalWire::isSession) ?: TerminalWire.newSession()
        setSessions(prefs, listOf(first), account)
        return listOf(first)
    }

    fun setSessions(prefs: SharedPreferences, sessions: List<String>, account: String) {
        prefs.edit().putString(sessionsKey(account), list(sessions.take(MAX_TABS))).remove(sessionKey(account)).apply()
    }

    /** What the person named each tab, beside `sessions`: "" for one named by what runs in it. */
    fun names(prefs: SharedPreferences, account: String): List<String> = readList(prefs, namesKey(account)).take(MAX_TABS)

    fun setNames(prefs: SharedPreferences, names: List<String>, account: String) {
        val kept = names.take(MAX_TABS)
        prefs.edit().apply { if (kept.all { it.isEmpty() }) remove(namesKey(account)) else putString(namesKey(account), list(kept)) }.apply()
    }

    fun selected(prefs: SharedPreferences, account: String): Int = prefs.getInt(tabKey(account), 0)
    fun setSelected(prefs: SharedPreferences, index: Int, account: String) { prefs.edit().putInt(tabKey(account), index).apply() }

    /** Unlock each time the page opens. On at first. */
    fun requiresUnlock(prefs: SharedPreferences): Boolean = prefs.getBoolean(LOCK_KEY, true)
    fun setRequiresUnlock(prefs: SharedPreferences, on: Boolean) { prefs.edit().putBoolean(LOCK_KEY, on).apply() }

    /** The name its program or shell gives a tab: the program's window title, else the shell's ("zsh"), else null. */
    fun name(title: String, shell: String?): String? {
        title.trim().takeIf { it.isNotEmpty() }?.let { return it }
        return shell?.takeIf { it.isNotEmpty() }?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotEmpty() }
    }

    /** What the strip calls a tab: the name it was given, else its number and what runs in it ("2 vim"), else "Shell 2". */
    fun title(index: Int, customName: String, name: String?): String = when {
        customName.isNotEmpty() -> customName
        name != null -> "${index + 1} $name"
        else -> "Shell ${index + 1}"
    }

    /** A typed name as kept: trimmed and cut to [MAX_NAME]; empty goes back to the program's name. */
    fun cleanName(typed: String): String = typed.trim().take(MAX_NAME)

    /** [list] with the item at [from] moved to [to] (its place once moved); unchanged for a bad index. */
    fun <T> moved(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** The tab in front once the tab at [removed] goes: the same tab when it stays, the one before when it was it. */
    fun frontAfterRemove(removed: Int, current: Int, countAfter: Int): Int =
        (if (removed < current || current >= countAfter) current - 1 else current).coerceIn(0, maxOf(0, countAfter - 1))
}
