package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.settings.group
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import java.net.URLEncoder

enum class CapabilityTab(val label: String) { SKILLS("Skills"), TOOLS("Tools"), CONNECTORS("Connectors"), PLUGINS("Plugins") }

/** One installed skill (`GET /api/skills?profile=`). */
data class SkillRow(
    val name: String, val description: String, val category: String?, val enabled: Boolean, val usage: Int,
    val provenance: String? = null, val locked: Boolean = false, val supportsLock: Boolean = false,
)

/** One skill Hermes offers (`GET /api/skills/hub/official`). */
data class OfficialSkill(val identifier: String, val name: String, val description: String, val installed: Boolean)

/** One connector (`mcp.servers.list` joined with `mcp.servers.status`). */
data class Connector(val name: String, val enabled: Boolean, val plugin: String?, val status: String?, val tools: Int)

/** The wire behind Skills and Connectors (spec 3x-capabilities §9.1–9.2). Nothing here logs a value. */
class CapabilitiesApi(internal val conn: GatewayConnection, val profile: String) {
    internal val q get() = listOf("profile" to profile)

    suspend fun skills(): List<SkillRow> = rows(conn.http.json("GET", "/api/skills", q)).map {
        SkillRow(
            it.str("name") ?: "", it.str("description") ?: "", it.str("category"), it.bool("enabled") ?: true, it.int("usage") ?: 0,
            provenance = it.str("provenance"), locked = it.bool("locked") ?: false, supportsLock = it["locked"] != null,
        )
    }.filter { it.name.isNotEmpty() }

    suspend fun official(): List<OfficialSkill> {
        val answer = conn.http.request("GET", "/api/skills/hub/official", q)
        if (answer.status == 404) return emptyList()
        if (answer.status !in 200..299) throw net.sitekings.hermeshq.net.GatewayError("http-${answer.status}")
        return rows(answer.json()).mapNotNull {
            val id = it.str("identifier") ?: return@mapNotNull null
            OfficialSkill(id, it.str("name") ?: id, it.str("description") ?: "", it.bool("installed") == true)
        }
    }

    suspend fun toggle(name: String, enabled: Boolean) {
        conn.http.json("PUT", "/api/skills/toggle", q, buildJsonObject { put("name", name); put("enabled", enabled) })
    }

    /** Install or uninstall, then the action's status every 1.2 s until it ends. Null: it finished well. */
    suspend fun runHub(install: Boolean, id: String): String? {
        val path = if (install) "/api/skills/hub/install" else "/api/skills/hub/uninstall"
        val body = buildJsonObject { if (install) put("identifier", id) else put("name", id) }
        val s = try { runAction(path, body, ceilingMs = 180_000) } catch (e: net.sitekings.hermeshq.net.GatewayError) {
            if (e.code == "timeout") return "It’s still working on your gateway. Check again in a moment." else throw e
        }
        return if (s.ok) null else failureLine(JsonArray(s.lines.map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }

    suspend fun connectors(): List<Connector> {
        val p = buildJsonObject { put("profile", profile) }
        val list = rows(conn.call("mcp.servers.list", p).asObj()?.get("servers"))
        val status = runCatching { rows(conn.call("mcp.servers.status", p).asObj()?.get("servers")) }.getOrDefault(emptyList())
            .associateBy { it.str("name") }
        return list.mapNotNull { row ->
            val name = row.str("name") ?: return@mapNotNull null
            val s = status[name]
            Connector(
                name, enabled = row.bool("enabled") ?: (s?.bool("disabled") != true),
                plugin = (row.str("plugin") ?: s?.str("plugin")).takeIf { (row.str("source") ?: s?.str("source")) == "plugin" },
                status = s?.str("status"), tools = s?.int("tools") ?: 0,
            )
        }
    }

    /** `PUT /api/mcp/servers/<name>/enabled`, then `reload.mcp {confirm: true}` (no profile) so chats pick it up. */
    suspend fun setConnector(name: String, enabled: Boolean) {
        val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        conn.http.json("PUT", "/api/mcp/servers/$enc/enabled", q, buildJsonObject { put("enabled", enabled) })
        runCatching { conn.call("reload.mcp", buildJsonObject { put("confirm", true) }) }
    }

    companion object {
        fun rows(e: JsonElement?): List<JsonObject> =
            ((e as? JsonArray) ?: e.asObj()?.let { it["skills"] as? JsonArray ?: it["servers"] as? JsonArray } ?: JsonArray(emptyList()))
                .mapNotNull { it.asObj() }

        /** What a failed install says: the security scan's block in words, else its last line. */
        fun failureLine(lines: JsonArray?): String {
            val text = lines?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            installBlocked(text)?.let { (findings, unverified) -> return blockedMessage(findings, unverified) }
            return text.map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: "It didn’t finish on your gateway."
        }

        /** Hermes's scan refusal (upstream `CapabilitiesStore.installBlocked`): findings and whether the source is unverified. */
        fun installBlocked(lines: List<String>): Pair<Int, Boolean>? {
            val text = lines.joinToString("\n")
            Regex("Not installed:\\s+the security scan found\\s+(?:(\\d+)\\s+)?high-risk\\s+pattern", RegexOption.IGNORE_CASE).find(text)?.let { m ->
                val unverified = Regex("never installs\\s+unverified", RegexOption.IGNORE_CASE).containsMatchIn(text)
                return (m.groupValues[1].toIntOrNull() ?: 0) to unverified
            }
            val legacy = Regex("Installation blocked:.*?\\(([a-z_-]+) source \\+ ([a-z_]+) verdict, (\\d+) findings?\\)", RegexOption.IGNORE_CASE).find(text)
                ?: return null
            return (legacy.groupValues[3].toIntOrNull() ?: 0) to (legacy.groupValues[1] != "official")
        }

        fun blockedMessage(findings: Int, unverified: Boolean): String {
            val what = if (findings > 0) "$findings item${if (findings == 1) "" else "s"}" else "risky patterns"
            return "The security scan flagged $what to review${if (unverified) " and the skill comes from an unverified source" else ""}. " +
                "Read the scan before deciding whether to trust the author."
        }

        /** A connector's state in words (spec 3x-capabilities §9.2). */
        fun statusWords(c: Connector): String = when {
            !c.enabled -> "Off"
            c.status == "connected" -> "Connected · ${c.tools} ${if (c.tools == 1) "tool" else "tools"}"
            c.status == "connecting" -> "Connecting…"
            c.status == "failed" || c.status == "error" -> "Couldn’t connect"
            c.status == "configured" || c.status == "lazy" -> "Starts when needed"
            else -> "Not started"
        }
    }
}

/** A page inside Capabilities (pushed over the four lists; Back steps out of it). */
sealed class CapPage {
    data class Skill(val name: String) : CapPage()
    data class Tool(val name: String, val label: String) : CapPage()
    data class Connector(val name: String) : CapPage()
    data class ConnectorAdvanced(val name: String) : CapPage()
    data object AddConnector : CapPage()
    data class Plugin(val name: String) : CapPage()
    data object InstallPlugin : CapPage()
    data object FindPlugins : CapPage()
}

/**
 * Capabilities for one bot (default: the gateway's own), upstream `CapabilitiesHub`: Skills, Tools, Connectors and
 * Plugins as four tabs, each row opening its own page (a skill's SKILL.md, a tool's setup, a connector's tools and
 * sign-in, a plugin's settings).
 */
@Composable
fun CapabilitiesScreen(model: AppModel, profile: String, tab: CapabilityTab, onBack: () -> Unit) {
    var current by rememberSaveable { mutableStateOf(tab) }
    val stack = remember { mutableStateListOf<CapPage>() }
    val conn = model.connection
    if (conn == null) {
        SettingsPage(current.label, onBack) { item { SectionFooter("Not connected to your gateway.") } }
        return
    }
    val api = remember(conn, profile) { CapabilitiesApi(conn, profile) }
    val bot = model.botFor(profile)?.name ?: if (profile == "default") "Hermes" else ConnectorTitle.title(profile)
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    val open: (CapPage) -> Unit = { stack.add(it) }
    androidx.activity.compose.BackHandler(enabled = stack.isNotEmpty()) { pop() }
    when (val top = stack.lastOrNull()) {
        null -> {
            val title = if (profile == "default") current.label else "$bot’s ${current.label}"
            SettingsPage(title, onBack) {
                item {
                    Segmented(null, CapabilityTab.entries.map { it.name }, CapabilityTab.entries.associate { it.name to it.label }, current.name) {
                        current = CapabilityTab.valueOf(it)
                    }
                }
                item(key = current.name) {
                    when (current) {
                        CapabilityTab.SKILLS -> SkillsBody(api, open)
                        CapabilityTab.TOOLS -> ToolsBody(api, bot, open)
                        CapabilityTab.CONNECTORS -> ConnectorsBody(api, bot, open)
                        CapabilityTab.PLUGINS -> PluginsBody(api, bot, open)
                    }
                }
            }
        }
        is CapPage.Skill -> SkillPage(api, top.name, ::pop)
        is CapPage.Tool -> ToolPage(api, bot, top.name, top.label, ::pop)
        is CapPage.Connector -> ConnectorPage(api, bot, top.name, open, ::pop)
        is CapPage.ConnectorAdvanced -> ConnectorAdvancedPage(api, top.name, ::pop)
        CapPage.AddConnector -> AddConnectorPage(api, bot, onDone = { added -> pop(); if (added != null) open(CapPage.Connector(added)) }, onCancel = ::pop)
        is CapPage.Plugin -> PluginPage(api, bot, top.name, ::pop)
        CapPage.InstallPlugin -> InstallPluginPage(api, bot, ::pop)
        CapPage.FindPlugins -> net.sitekings.hermeshq.ui.more.MarketplaceScreen(model, ::pop)
    }
}

/** A row whose words open a page and whose switch changes it in place (a skill, a tool, a connector, a plugin). */
@Composable
internal fun SwitchNavRow(title: String, help: String?, checked: Boolean, enabled: Boolean = true, badge: String? = null, onOpen: () -> Unit, onToggle: ((Boolean) -> Unit)?) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                badge?.let {
                    Spacer(Modifier.width(6.dp))
                    Text(it, style = HQType.caption1, color = HQColors.tint, modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3).padding(horizontal = 6.dp, vertical = 1.dp))
                }
            }
            help?.takeIf { it.isNotBlank() }?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(12.dp))
        if (onToggle != null) {
            Box(Modifier.clickable(enabled = enabled) { Haptics.selection(context); onToggle(!checked) }) {
                net.sitekings.hermeshq.ui.kit.HQSwitch(checked, null)
            }
        } else {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
        }
    }
}

/** A plain line of words inside a group. */
@Composable
internal fun NoteLine(text: String, color: androidx.compose.ui.graphics.Color = HQColors.label2) {
    Text(text, style = HQType.footnote, color = color, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
}

/** A filled pill button ("Get", "Update", "Search"). */
@Composable
internal fun PillButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text, style = HQType.headline, color = if (enabled) HQColors.tint else HQColors.label3,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** Runs [work] with [busy] set; a failure becomes the "Couldn’t …" alert's words. */
internal suspend fun <T> guarded(onFailure: (String) -> Unit, work: suspend () -> T): T? = try { work() } catch (e: Exception) {
    if (e is CancellationException) throw e
    onFailure(SettingsApi.errorText(e)); null
}
