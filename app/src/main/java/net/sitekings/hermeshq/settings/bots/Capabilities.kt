package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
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

enum class CapabilityTab(val label: String) { SKILLS("Skills"), CONNECTORS("Connectors") }

/** One installed skill (`GET /api/skills?profile=`). */
data class SkillRow(val name: String, val description: String, val category: String?, val enabled: Boolean, val usage: Int)

/** One skill Hermes offers (`GET /api/skills/hub/official`). */
data class OfficialSkill(val identifier: String, val name: String, val description: String, val installed: Boolean)

/** One connector (`mcp.servers.list` joined with `mcp.servers.status`). */
data class Connector(val name: String, val enabled: Boolean, val plugin: String?, val status: String?, val tools: Int)

/** The wire behind Skills and Connectors (spec 3x-capabilities §9.1–9.2). Nothing here logs a value. */
class CapabilitiesApi(private val conn: GatewayConnection, val profile: String) {
    private val q get() = listOf("profile" to profile)

    suspend fun skills(): List<SkillRow> = rows(conn.http.json("GET", "/api/skills", q)).map {
        SkillRow(it.str("name") ?: "", it.str("description") ?: "", it.str("category"), it.bool("enabled") ?: true, it.int("usage") ?: 0)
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
        val action = conn.http.json("POST", path, q, body).asObj()?.str("name") ?: return null
        val enc = URLEncoder.encode(action, "UTF-8").replace("+", "%20")
        repeat(150) {
            delay(1_200)
            val s = conn.http.json("GET", "/api/actions/$enc/status", listOf("lines" to "200")).asObj() ?: return@repeat
            if (s.bool("running") == true) return@repeat
            val code = s.int("exit_code") ?: 0
            return if (code == 0) null else failureLine(s.arr("lines"))
        }
        return "It’s still working on your gateway. Check again in a moment."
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

/** Skills and Connectors for one bot (default: the gateway's own), as two tabs. */
@Composable
fun CapabilitiesScreen(model: AppModel, profile: String, tab: CapabilityTab, onBack: () -> Unit) {
    var current by remember { mutableStateOf(tab) }
    val conn = model.connection
    val title = model.botFor(profile)?.name?.let { "$it’s ${current.label}" } ?: current.label
    if (conn == null) {
        SettingsPage(current.label, onBack) { item { SectionFooter("Not connected to your gateway.") } }
        return
    }
    val api = remember(conn, profile) { CapabilitiesApi(conn, profile) }
    SettingsPage(if (profile == "default") current.label else title, onBack) {
        item {
            Segmented(null, CapabilityTab.entries.map { it.name }, CapabilityTab.entries.associate { it.name to it.label }, current.name) {
                current = CapabilityTab.valueOf(it)
            }
        }
        when (current) {
            CapabilityTab.SKILLS -> skillsContent(api)
            CapabilityTab.CONNECTORS -> connectorsContent(api)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.skillsContent(api: CapabilitiesApi) {
    item(key = "skills") { SkillsBody(api) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.connectorsContent(api: CapabilitiesApi) {
    item(key = "connectors") { ConnectorsBody(api) }
}

@Composable
private fun SkillsBody(api: CapabilitiesApi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<SkillRow>?>(null) }
    var offered by remember { mutableStateOf<List<OfficialSkill>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(api, reload) {
        try {
            installed = api.skills(); offered = api.official(); error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }
    val list = installed
    Column {
        when {
            list == null && error != null -> FailureCard("Skills failed to load. $error", onRetry = { error = null; reload++ })
            list == null -> LoadingRow()
            else -> {
                net.sitekings.hermeshq.settings.SettingsGroup(header = "Installed") {
                    list.sortedWith(compareByDescending<SkillRow> { it.usage }.thenBy { it.name }).forEach { s ->
                        val caption = listOfNotNull(s.category, if (s.usage > 0) "used ${s.usage}×" else null).joinToString(" · ")
                        SwitchRow(s.name, s.enabled, help = listOf(s.description, caption).filter { it.isNotBlank() }.joinToString("\n"), enabled = busy == null) { on ->
                            Haptics.selection(context)
                            installed = list.map { if (it.name == s.name) it.copy(enabled = on) else it }
                            scope.launch {
                                try { api.toggle(s.name, on) } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    installed = list
                                    failure = "Couldn’t Change ${s.name}" to SettingsApi.errorText(e)
                                }
                            }
                        }
                    }
                }
                val available = offered.filter { !it.installed && list.none { s -> s.name == it.name } }
                if (available.isNotEmpty()) net.sitekings.hermeshq.settings.SettingsGroup(header = "Available from Hermes") {
                    available.forEach { o ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(o.name, style = HQType.body, color = HQColors.label)
                                if (o.description.isNotBlank()) Text(o.description, style = HQType.footnote, color = HQColors.label2)
                            }
                            Spacer(Modifier.width(10.dp))
                            val working = busy == o.identifier
                            Text(
                                if (working) "Getting…" else "Get", style = HQType.headline, color = HQColors.tint,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3)
                                    .clickable(enabled = busy == null) {
                                        busy = o.identifier
                                        scope.launch {
                                            val why = try { api.runHub(true, o.identifier) } catch (e: Exception) {
                                                if (e is CancellationException) throw e
                                                SettingsApi.errorText(e)
                                            }
                                            busy = null
                                            if (why == null) { Haptics.success(context); reload++ } else { Haptics.error(context); failure = "Couldn’t Get ${o.name}" to why }
                                        }
                                    }.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                SectionFooter("Changes apply to new chats.")
            }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

@Composable
private fun ConnectorsBody(api: CapabilitiesApi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Connector>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(api, reload) {
        while (true) {
            try { list = api.connectors(); error = null } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (list == null) error = SettingsApi.errorText(e)
            }
            delay(10_000)
        }
    }
    val rows = list
    Column {
        when {
            rows == null && error != null -> FailureCard("Connectors failed to load. $error", onRetry = { error = null; reload++ })
            rows == null -> LoadingRow()
            rows.isEmpty() -> SectionFooter("No connectors yet. Add them in Hermes on your computer.")
            else -> net.sitekings.hermeshq.settings.SettingsGroup(header = "Connectors") {
                rows.forEach { c ->
                    val words = listOfNotNull(CapabilitiesApi.statusWords(c), c.plugin?.let { "From plugin $it" }).joinToString("\n")
                    SwitchRow(c.name, c.enabled, help = words, enabled = c.plugin == null) { on ->
                        Haptics.selection(context)
                        list = rows.map { if (it.name == c.name) it.copy(enabled = on) else it }
                        scope.launch {
                            try { api.setConnector(c.name, on); reload++ } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                list = rows
                                failure = "Couldn’t Change ${c.name}" to SettingsApi.errorText(e)
                            }
                        }
                    }
                }
            }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}
