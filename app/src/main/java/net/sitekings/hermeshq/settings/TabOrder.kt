package net.sitekings.hermeshq.settings

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.ViewKanban
import androidx.compose.material.icons.rounded.Pending
import androidx.compose.material3.Icon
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
        append("Drag the handles to reorder. Keep Bots or Sessions for opening chats. More stays last.")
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
    DirectoryPage("Tabs", onBack) {
        group("bar", header = "Tab Bar", footer = TabOrder.footer(order), dividerStart = ICON_DIVIDER) {
            order.forEachIndexed { index, tab ->
                TabRow(tab, true, TabOrder.canHide(order, tab) && account != null, index, order.size,
                    onMove = { target -> save(order.toMutableList().apply { add(target, removeAt(index)) }) },
                    onToggle = { save(order - tab) })
            }
            TabRow(null, true, false) {}
        }
        val hidden = TabOrder.DEFAULT - order.toSet()
        if (hidden.isNotEmpty()) group("add", header = "Add a Tab", footer = "Turn a page on to give it a tab of its own.") {
            hidden.forEach { tab -> TabRow(tab, on = false, canToggle = account != null) { save(order + tab) } }
        }
        if (order != TabOrder.DEFAULT) group("default") { ActionRow("Use Default Tabs", enabled = account != null) { account?.let { prefs.setTabOrder(it, null) } } }
    }
}

@Composable
private fun TabRow(tab: HQTab?, on: Boolean, canToggle: Boolean, index: Int = 0, count: Int = 0,
    onMove: ((Int) -> Unit)? = null, onToggle: () -> Unit) {
    val title = tab?.title ?: "More"
    val icon = when (tab) {
        HQTab.BOTS -> Icons.Rounded.SmartToy
        HQTab.SESSIONS -> Icons.Rounded.Forum
        HQTab.JOBS -> Icons.Rounded.EventRepeat
        HQTab.WORKSPACE -> Icons.Rounded.ViewKanban
        null -> Icons.Rounded.Pending
    }
    var offset by remember(tab) { mutableFloatStateOf(0f) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).zIndex(if (offset == 0f) 0f else 1f)
        .graphicsLayer { translationY = offset }.padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        RowIconView(RowIcon(icon))
        Text(title, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(1f))
        net.sitekings.hermeshq.ui.kit.HQSwitch(on, if (canToggle) ({ _ -> onToggle() }) else null)
        if (onMove != null) Icon(Icons.Rounded.DragHandle, "Move $title", tint = HQColors.label2,
            modifier = Modifier.size(48.dp).semantics {
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction("Move up") { onMove(index - 1); true })
                    if (index < count - 1) add(CustomAccessibilityAction("Move down") { onMove(index + 1); true })
                }
            }.pointerInput(tab, index, count) {
                val step = 56.dp.toPx()
                detectDragGestures(onDragCancel = { offset = 0f }, onDragEnd = {
                    val target = (index + (offset / step).roundToInt()).coerceIn(0, count - 1)
                    offset = 0f
                    if (target != index) onMove(target)
                }) { change, delta ->
                    change.consume()
                    offset = (offset + delta.y).coerceIn(-index * step, (count - index - 1) * step)
                }
            }.padding(11.dp))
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
