package net.sitekings.hermeshq.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** The tab bar's movable tabs (upstream `HQTab`): More is never stored and always last. */
enum class HQTab(val key: String, val title: String) {
    BOTS("bots", "Bots"), SESSIONS("sessions", "Sessions"), JOBS("jobs", "Jobs"), WORKSPACE("workspace", "Kanban or Artifacts");

    companion object { fun of(key: String): HQTab? = entries.firstOrNull { it.key == key } }
}

/** Tab order rules (upstream `HermesKit/Settings/TabOrder.swift`), for the four main tabs Android has. */
object TabOrder {
    val DEFAULT = listOf(HQTab.BOTS, HQTab.SESSIONS, HQTab.JOBS, HQTab.WORKSPACE)
    const val BAR_LIMIT = 4

    /** Deduped, Bots put first when neither Bots nor Sessions is in, at most [BAR_LIMIT]. */
    fun normalized(tabs: List<HQTab>): List<HQTab> {
        var list = tabs.distinct()
        if (HQTab.BOTS !in list && HQTab.SESSIONS !in list) list = listOf(HQTab.BOTS) + list
        return list.take(BAR_LIMIT)
    }

    fun parse(keys: List<String>?): List<HQTab> = keys?.mapNotNull(HQTab::of)?.takeIf { it.isNotEmpty() }?.let(::normalized) ?: DEFAULT

    fun order(prefs: AppPrefs, account: String?): List<HQTab> = parse(account?.let { prefs.tabOrder(it) })

    /** At least one of Bots and Sessions stays, so a chat always has somewhere to open. */
    fun canHide(order: List<HQTab>, tab: HQTab): Boolean {
        val rest = order - tab
        return HQTab.BOTS in rest || HQTab.SESSIONS in rest
    }

    fun save(prefs: AppPrefs, account: String, order: List<HQTab>) {
        val clean = normalized(order)
        prefs.setTabOrder(account, if (clean == DEFAULT) null else clean.map { it.key })
    }

    /** The Tab Bar section's footer (upstream `TabOrderPage`). */
    fun footer(order: List<HQTab>): String = buildString {
        append("Use the arrows to reorder. Keep Bots or Sessions for opening chats. More stays last.")
        if (HQTab.BOTS !in order) append(" With Bots hidden, the list is in More, and a bot’s chat opens on Sessions.")
        if (HQTab.SESSIONS !in order) append(" With Sessions hidden, a chat opens on Bots.")
    }
}

/** Settings › Appearance › Tabs (upstream `TabOrderPage`): which tabs the bar holds, in which order. */
@Composable
fun TabOrderPage(model: AppModel, onBack: () -> Unit) {
    val prefs = AppPrefs.get(LocalContext.current)
    val bump by prefs.tabOrderChanged.collectAsState()
    val account = model.connection?.http?.account?.key
    val order = remember(account, bump) { TabOrder.order(prefs, account) }
    fun save(list: List<HQTab>) { account?.let { TabOrder.save(prefs, it, list) } }
    SettingsPage("Tabs", onBack) {
        group("bar", header = "Tab Bar", footer = TabOrder.footer(order)) {
            order.forEachIndexed { i, tab ->
                TabRow(
                    tab.title, on = true, canToggle = TabOrder.canHide(order, tab) && account != null,
                    up = if (i > 0) ({ save(order.toMutableList().apply { add(i - 1, removeAt(i)) }) }) else null,
                    down = if (i < order.lastIndex) ({ save(order.toMutableList().apply { add(i + 1, removeAt(i)) }) }) else null,
                ) { save(order - tab) }
            }
            TabRow("More", on = true, canToggle = false, up = null, down = null) {}
        }
        val hidden = TabOrder.DEFAULT - order.toSet()
        if (hidden.isNotEmpty()) group("add", header = "Add a Tab", footer = "Turn a page on to give it a tab of its own.") {
            hidden.forEach { tab -> TabRow(tab.title, on = false, canToggle = account != null, up = null, down = null) { save(order + tab) } }
        }
        if (order != TabOrder.DEFAULT) group("default") { ActionRow("Use Default Tabs", enabled = account != null) { account?.let { prefs.setTabOrder(it, null) } } }
    }
}

@Composable
private fun TabRow(title: String, on: Boolean, canToggle: Boolean, up: (() -> Unit)?, down: (() -> Unit)?, onToggle: () -> Unit) {
    Row(Modifier.heightIn(min = 44.dp).padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
        listOf(Icons.Rounded.KeyboardArrowUp to up, Icons.Rounded.KeyboardArrowDown to down).forEach { (icon, act) ->
            if (act != null) Icon(icon, if (icon == Icons.Rounded.KeyboardArrowUp) "Move $title up" else "Move $title down", tint = HQColors.label2,
                modifier = Modifier.padding(horizontal = 4.dp).size(28.dp).clickable(onClick = act))
        }
        androidx.compose.foundation.layout.Box(Modifier.padding(start = 6.dp)) { net.sitekings.hermeshq.ui.kit.HQSwitch(on, if (canToggle) ({ _ -> onToggle() }) else null) }
    }
}

/**
 * Reopen Last Chat on Launch (upstream `LaunchChatMemory`): the chat on show is remembered per account, and a cold
 * launch reopens it when the gateway's `display.resume_last_session` isn't false.
 */
object LaunchChat {
    data class Remembered(val id: String, val profile: String, val title: String, val botChat: Boolean)

    /** True once this process has had its one chance to reopen a chat. */
    @Volatile var consumed = false

    fun resumeFrom(config: JsonElement?): Boolean =
        ((config as? JsonObject)?.get("display") as? JsonObject)?.get("resume_last_session")?.let { (it as? JsonPrimitive)?.booleanOrNull } != false

    fun line(r: Remembered): String = buildJsonObject {
        put("id", r.id); put("profile", r.profile); put("title", r.title); put("botChat", r.botChat)
    }.toString()

    fun parse(line: String?): Remembered? = runCatching {
        val o = HermesJson.parseToJsonElement(line ?: return null).jsonObject
        Remembered(o.str("id") ?: return null, o.str("profile") ?: return null, o.str("title") ?: "", (o["botChat"] as? JsonPrimitive)?.booleanOrNull == true)
    }.getOrNull()
}
