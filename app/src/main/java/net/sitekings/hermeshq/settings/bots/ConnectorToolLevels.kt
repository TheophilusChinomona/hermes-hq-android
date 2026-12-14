package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType

/*
 * A connector's tools with their levels (upstream ConnectorPageController's tool rows): a search field past eight
 * tools, filter chips by level, All Tools with Set All, and each tool with its level badge (a menu) and its switch.
 * Without [levels] (an add-on that doesn't enforce them) a tool is only on or off, as before.
 */

internal val McpToolPermission.symbol: ImageVector get() = when (this) {
    McpToolPermission.ALWAYS_ALLOW -> Icons.Rounded.VerifiedUser
    McpToolPermission.AUTO_REVIEW -> Icons.Rounded.AutoAwesome
    McpToolPermission.NEEDS_APPROVAL -> Icons.Rounded.PanTool
    McpToolPermission.BLOCKED -> Icons.Rounded.Block
}

@Composable
private fun McpToolPermission.tint(): Color = when (this) {
    McpToolPermission.ALWAYS_ALLOW -> HQColors.label2
    McpToolPermission.AUTO_REVIEW -> HQColors.tint
    McpToolPermission.NEEDS_APPROVAL -> HQColors.orange
    McpToolPermission.BLOCKED -> HQColors.red
}

/** The tools a search and a level filter leave. */
internal fun shownTools(tools: List<McpTool>, draft: ToolDraft, filter: McpToolPermission?, search: String): List<McpTool> {
    val q = search.trim()
    return tools.filter { t ->
        (filter == null || draft.permission(t.name) == filter) &&
            (q.isEmpty() || t.name.contains(q, ignoreCase = true) || t.description.contains(q, ignoreCase = true))
    }
}

@Composable
internal fun ConnectorToolRows(
    tools: List<McpTool>, draft: ToolDraft, levels: Boolean, filter: McpToolPermission?, enabled: Boolean,
    onFilter: (McpToolPermission?) -> Unit, onChange: (ToolDraft) -> Unit,
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    if (tools.size > 8) FieldRow(search, { search = it }, "Search ${tools.size} tools")
    if (levels && (tools.size > 3 || tools.any { draft.permission(it.name) != McpToolPermission.ALWAYS_ALLOW })) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip("All (${tools.size})", filter == null, "mcp-filter-all") { Haptics.selection(context); onFilter(null) }
            McpToolPermission.entries.forEach { level ->
                FilterChip("${level.shortTitle} (${draft.count(level)})", filter == level, "mcp-filter-${level.wire}") {
                    Haptics.selection(context); onFilter(if (filter == level) null else level)
                }
            }
        }
    }
    if (search.isEmpty() && filter == null && tools.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("All Tools", style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, modifier = Modifier.weight(1f))
            if (levels) {
                Box {
                    var open by remember { mutableStateOf(false) }
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(HQColors.tint.copy(alpha = 0.12f)).clickable(enabled = enabled) { open = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp).semantics { contentDescription = "Set permission for all tools" }.testTag("mcp-tools-policy-all"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Set All", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint)
                        Icon(Icons.Rounded.UnfoldMore, null, tint = HQColors.tint, modifier = Modifier.size(14.dp))
                    }
                    HQMenu(open, { open = false }) {
                        McpToolPermission.entries.forEach { level ->
                            HQMenuItem(level.title, icon = level.symbol) { open = false; Haptics.selection(context); onChange(draft.setAll(level)) }
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
            }
            Box(Modifier.clickable(enabled = enabled) { Haptics.selection(context); onChange(draft.setAllOn(draft.off.isNotEmpty())) }.testTag("mcp-tool-switch-all")) {
                HQSwitch(draft.off.isEmpty(), null)
            }
        }
    }
    val shown = shownTools(tools, draft, filter, search)
    if (shown.isEmpty()) {
        Text(if (tools.isEmpty()) "This connector brings no tools." else "No tool matches these filters.", style = HQType.body, color = HQColors.label2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
    }
    shown.forEach { t ->
        val current = draft.permission(t.name)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.name, style = HQType.body.copy(fontFamily = FontFamily.Monospace), color = if (current == McpToolPermission.BLOCKED) HQColors.label2 else HQColors.label)
                if (t.description.isNotBlank()) Text(t.description.take(200), style = HQType.subheadline, color = HQColors.label2, maxLines = 2)
                if (levels) {
                    Spacer(Modifier.size(4.dp))
                    Box {
                        var open by remember { mutableStateOf(false) }
                        LevelBadge(current, interactive = enabled, modifier = Modifier.clickable(enabled = enabled) { open = true }
                            .semantics { contentDescription = "${t.name}, ${current.title}" }.testTag("mcp-tool-permission-${t.name}"))
                        HQMenu(open, { open = false }) {
                            McpToolPermission.entries.forEach { level ->
                                HQMenuItem(level.title, icon = level.symbol, checked = level == current, subtitle = level.subtitle) {
                                    open = false; Haptics.selection(context); onChange(draft.set(level, t.name))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.clickable(enabled = enabled) { Haptics.selection(context); onChange(draft.setOn(t.name, current == McpToolPermission.BLOCKED)) }.testTag("mcp-tool-switch-${t.name}")) {
                HQSwitch(current != McpToolPermission.BLOCKED, null)
            }
        }
    }
}

@Composable
private fun FilterChip(title: String, active: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        title, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = if (active) Color.White else HQColors.label2,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (active) HQColors.tint else HQColors.fill3).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp).testTag(tag),
    )
}

@Composable
private fun LevelBadge(level: McpToolPermission, interactive: Boolean, modifier: Modifier = Modifier) {
    val tint = level.tint()
    Row(modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(level.symbol, null, tint = tint, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(level.title, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = tint)
        if (interactive) Icon(Icons.Rounded.UnfoldMore, null, tint = tint, modifier = Modifier.size(13.dp))
    }
}
