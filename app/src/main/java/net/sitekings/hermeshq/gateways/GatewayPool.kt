package net.sitekings.hermeshq.gateways

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.cloud.CloudAgent
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import java.net.URI

// [all-gateways] Pure status, dial policy and display rules for saved gateways that aren't in use (iOS
// GatewayPoolState.swift, AppPreferences' AllGatewaysMode / GatewayGroupPrefs, ScopedIdentity's GatewayDisambiguation).

/** Three-tone gateway status (iOS GatewayConnectionTone). */
enum class GatewayTone { ONLINE, PENDING, OFFLINE }

/** Live or parked state of a non-primary saved gateway (iOS SecondaryGatewayStatus). */
enum class SecondaryStatus(val shortLabel: String?) {
    ONLINE(null), CONNECTING("Connecting…"), OFFLINE("Offline"),
    /** Refused authentication or has no saved session: parked until the person signs in again. */
    SIGNED_OUT(GatewayNews.SIGNED_OUT),
    /** A Hermes Cloud agent known to be asleep: never dialled in the background until the person wakes it. */
    SLEEPING("Sleeping");

    val tone: GatewayTone get() = when (this) {
        ONLINE -> GatewayTone.ONLINE
        CONNECTING -> GatewayTone.PENDING
        else -> GatewayTone.OFFLINE
    }
}

object GatewayPoolPolicy {
    /** Never dials signed-out or auth-parked gateways; never wakes a sleeping Hermes Cloud agent unless asked to. */
    fun shouldDial(hasSession: Boolean, isSleepingCloud: Boolean, isParkedAuth: Boolean, allowWake: Boolean = false): Boolean {
        if (!hasSession || isParkedAuth) return false
        if (isSleepingCloud && !allowWake) return false
        return true
    }

    fun resolveStatus(hasSession: Boolean, isSleepingCloud: Boolean, isParkedAuth: Boolean, link: GatewayConnection.Link?): SecondaryStatus {
        if (!hasSession || isParkedAuth) return SecondaryStatus.SIGNED_OUT
        if (isSleepingCloud && link !is GatewayConnection.Link.Ready) return SecondaryStatus.SLEEPING
        return when (link) {
            null -> SecondaryStatus.OFFLINE
            is GatewayConnection.Link.Ready -> SecondaryStatus.ONLINE
            is GatewayConnection.Link.Connecting -> SecondaryStatus.CONNECTING
            is GatewayConnection.Link.Down, is GatewayConnection.Link.Paused -> SecondaryStatus.OFFLINE
            is GatewayConnection.Link.SignedOut -> SecondaryStatus.SIGNED_OUT
        }
    }

    /** A gateway dropping offline or still loading keeps its last roster painted instead of flashing empty. */
    fun settledBots(live: List<Bot>, cached: List<Bot>): List<Bot> = live.ifEmpty { cached }
}

/**
 * Hermes Cloud hosts known to be stopped or asleep, so the pool never dials (and wakes) them in the background. Fed by
 * Hermes Cloud's agent list (iOS CloudSleepTracker).
 */
object CloudSleepTracker {
    private val _sleeping = MutableStateFlow<Set<String>>(emptySet())
    val sleeping: StateFlow<Set<String>> = _sleeping

    fun isSleeping(url: String): Boolean = host(url)?.let { it in _sleeping.value } == true

    fun update(agents: List<CloudAgent>) {
        var next = _sleeping.value
        for (agent in agents) {
            val h = host(agent.dashboardUrl) ?: continue
            if (agent.isSleeping || agent.isStopped) next = next + h else if (agent.isRunning) next = next - h
        }
        _sleeping.value = next
    }

    fun markAwake(url: String) { host(url)?.let { h -> _sleeping.value = _sleeping.value - h } }

    fun reset() { _sleeping.value = emptySet() }

    private fun host(url: String?): String? =
        url?.let { runCatching { URI(it.trim()).host?.trim()?.lowercase() }.getOrNull() }?.takeIf { it.isNotEmpty() }
}

/** All Gateways Together (iOS AllGatewaysMode): off by default, and in effect only with two or more saved gateways. */
object AllGatewaysMode {
    /** Every saved Hermes gateway (Android has no OpenClaw gateways, which iOS leaves out). */
    fun eligible(accounts: List<GatewayAccount>): List<GatewayAccount> = accounts

    fun canEnable(accounts: List<GatewayAccount>): Boolean = eligible(accounts).size > 1

    fun effective(isOn: Boolean, accounts: List<GatewayAccount>, active: GatewayAccount?): Boolean =
        isOn && active != null && canEnable(accounts)

    const val LABEL = "All Gateways"
    const val TOGGLE = "Show All Gateways Together"
    const val FOOTER = "Show bots from every signed-in gateway grouped together in one list. Gateway tools, settings and alerts follow the active gateway."
}

/** Qualifying names and keeping the gateways' order (iOS GatewayDisambiguation). */
object GatewayDisambiguation {
    /** "Name · Gateway" when several gateways are shown. */
    fun label(name: String, gateway: String?, multipleGateways: Boolean): String {
        val g = gateway?.trim()
        return if (!multipleGateways || g.isNullOrEmpty()) name else "$name · $g"
    }

    /** The saved order first, then gateways not yet ordered in the order given. */
    fun mergedOrder(saved: List<String>, current: List<String>): List<String> {
        val left = LinkedHashSet(current)
        val out = ArrayList<String>(current.size)
        for (id in saved) if (left.remove(id)) out += id
        for (id in current) if (left.remove(id)) out += id
        return out
    }

    /** Moves [id] up (negative) or down among [visible], keeping the stored places of gateways not shown. */
    fun reordered(saved: List<String>, visible: List<String>, id: String, delta: Int): List<String> {
        if (delta == 0) return saved
        val shown = mergedOrder(saved, visible).toMutableList()
        val from = shown.indexOf(id).takeIf { it >= 0 } ?: return saved
        val to = (from + delta).coerceIn(0, shown.size - 1)
        if (to == from) return saved
        shown.removeAt(from); shown.add(to, id)
        val visibleSet = shown.toSet()
        val base = LinkedHashSet<String>().apply { addAll(saved); addAll(shown) }.toList()
        var next = 0
        return base.map { if (it in visibleSet && next < shown.size) shown[next++] else it }
    }
}

/**
 * [all-gateways] This phone's All Gateways Together switch and the gateway groups' order and folds (iOS AllGatewaysMode,
 * GatewayGroupPrefs). Device-wide, keyed by account key; nothing from a gateway is kept here.
 */
class GatewayPrefs private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gateway_groups", Context.MODE_PRIVATE)

    private val _allGateways = MutableStateFlow(prefs.getBoolean(KEY_ALL, false))
    val allGateways: StateFlow<Boolean> = _allGateways

    private val _order = MutableStateFlow(read(KEY_ORDER))
    val order: StateFlow<List<String>> = _order

    private val _collapsed = MutableStateFlow(read(KEY_COLLAPSED).toSet())
    val collapsed: StateFlow<Set<String>> = _collapsed

    fun setAllGateways(on: Boolean) {
        if (on == _allGateways.value) return
        prefs.edit().putBoolean(KEY_ALL, on).apply()
        _allGateways.value = on
    }

    fun toggleCollapsed(key: String) {
        val next = if (key in _collapsed.value) _collapsed.value - key else _collapsed.value + key
        write(KEY_COLLAPSED, next.sorted()); _collapsed.value = next
    }

    fun move(key: String, delta: Int, among: List<String>) {
        val next = GatewayDisambiguation.reordered(_order.value, among, key, delta)
        if (next == _order.value) return
        write(KEY_ORDER, next); _order.value = next
    }

    /** Removed gateways leave the order and the folds. */
    fun prune(keeping: Set<String>) {
        val order = _order.value.filter { it in keeping }
        if (order != _order.value) { write(KEY_ORDER, order); _order.value = order }
        val folded = _collapsed.value.filter { it in keeping }.toSet()
        if (folded != _collapsed.value) { write(KEY_COLLAPSED, folded.sorted()); _collapsed.value = folded }
    }

    private fun read(key: String): List<String> =
        prefs.getString(key, null)?.split('\u0000')?.filter { it.isNotEmpty() }.orEmpty()

    private fun write(key: String, values: List<String>) { prefs.edit().putString(key, values.joinToString("\u0000")).apply() }

    companion object {
        private const val KEY_ALL = "all_gateways"
        private const val KEY_ORDER = "order"
        private const val KEY_COLLAPSED = "collapsed"
        @Volatile private var instance: GatewayPrefs? = null
        fun get(context: Context): GatewayPrefs = instance ?: synchronized(this) { instance ?: GatewayPrefs(context).also { instance = it } }
    }
}
