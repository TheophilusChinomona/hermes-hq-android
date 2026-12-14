package net.sitekings.hermeshq.ui.sessions
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQTextField

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.HighlightOff
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.sessions.SessionFilterNode
import net.sitekings.hermeshq.sessions.SessionInfoRow
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** The SF Symbol names the menu model carries, drawn with their Material look-alikes. */
private fun symbol(name: String?): ImageVector? = when (name) {
    "arrow.up.arrow.down" -> Icons.Rounded.SwapVert
    "rectangle.grid.1x2" -> Icons.Rounded.ViewAgenda
    "text.alignleft" -> Icons.AutoMirrored.Rounded.Notes
    "circle.dashed" -> Icons.Rounded.DonutLarge
    "folder" -> Icons.Rounded.Folder
    "folder.badge.plus" -> Icons.Rounded.CreateNewFolder
    "person.2" -> Icons.Rounded.People
    "eye" -> Icons.Rounded.Visibility
    "face.smiling" -> Icons.Rounded.Face
    "bubble.left.and.bubble.right" -> Icons.Rounded.Forum
    "gearshape.2" -> Icons.Rounded.SettingsSuggest
    "archivebox" -> Icons.Rounded.Archive
    "xmark.circle" -> Icons.Rounded.HighlightOff
    "envelope.open" -> Icons.Rounded.Drafts
    else -> null
}

/**
 * Filter & Sort (upstream `SessionFilterMenuModel`): three sections — Sort By / Group By / Row Detail; Filter (Status,
 * Project, All Bots, Show ›); and Clear Filters or Mark All as Read. A submenu opens in place over the menu, as iOS
 * does; a multiple-choice row keeps the menu open.
 */
@Composable
internal fun FilterSortMenu(expanded: Boolean, nodes: List<SessionFilterNode>, onDismiss: () -> Unit, onPick: (SessionFilterNode) -> Unit) {
    HQMenu(expanded, onDismiss, modifier = Modifier.testTag("sessions.filter.menu")) {
        nodes.forEachIndexed { i, section ->
            if (i > 0) HQMenuDivider()
            if (section.title.isNotEmpty()) HQMenuHeader(section.title)
            section.children.forEach { n -> FilterLine(n, onDismiss, onPick) }
        }
    }
}

@Composable
private fun FilterLine(n: SessionFilterNode, onDismiss: () -> Unit, onPick: (SessionFilterNode) -> Unit) {
    if (n.submenu) {
        HQSubmenu(n.title, symbol(n.symbol), enabled = !n.disabled, subtitle = n.subtitle, modifier = Modifier.testTag(n.id)) {
            n.children.forEach { c ->
                if (c.children.isNotEmpty() && !c.submenu) {
                    HQMenuDivider()
                    c.children.forEach { FilterLine(it, onDismiss, onPick) }
                } else FilterLine(c, onDismiss, onPick)
            }
        }
    } else {
        HQMenuItem(
            n.title, symbol(n.symbol), modifier = Modifier.testTag(n.id), enabled = !n.disabled, checked = n.checked, subtitle = n.subtitle,
        ) { onPick(n); if (!n.keepsOpen) onDismiss() }
    }
}

/** Chat Info (upstream `SessionInfoSheet`, §10): the rows, then Copy Chat Info. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatInfoSheet(
    title: String, rows: List<SessionInfoRow>, loading: Boolean, onCopy: (String) -> Unit, onDismiss: () -> Unit,
    pullRequests: List<net.sitekings.hermeshq.sessions.PullRequestCard.Companion.InfoRow> = emptyList(),
    onPullRequest: (net.sitekings.hermeshq.sessions.PullRequestCard.Focus) -> Unit = {},
) {
    HQSheet(onDismissRequest = onDismiss, containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
        ChatInfoContent(title, rows, loading, onCopy, pullRequests, onPullRequest)
    }
}

@Composable
internal fun ChatInfoContent(
    title: String, rows: List<SessionInfoRow>, loading: Boolean, onCopy: (String) -> Unit,
    pullRequests: List<net.sitekings.hermeshq.sessions.PullRequestCard.Companion.InfoRow> = emptyList(),
    onPullRequest: (net.sitekings.hermeshq.sessions.PullRequestCard.Focus) -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("sessions.info")) {
        Text("Chat Info", style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 2.dp))
        Text(title, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 24.dp, vertical = 2.dp))
        Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(14.dp)).background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer)) {
            rows.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = HQColors.separator)
                Row(
                    Modifier.fillMaxWidth().let { if (r.copiesValue) it.tap { onCopy(r.value) } else it }.padding(horizontal = 16.dp, vertical = 11.dp).testTag(r.identifier),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(r.label, style = HQType.body, color = HQColors.label, modifier = Modifier.width(118.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(
                            r.value, style = if (r.mono) HQType.subheadline.copy(fontFamily = FontFamily.Monospace) else HQType.body,
                            color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        r.note?.let { Text(it, style = HQType.footnote, color = HQColors.label3, maxLines = 2) }
                        r.bar?.let { f ->
                            Box(Modifier.padding(top = 4.dp).width(120.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(HQColors.fill3)) {
                                Box(Modifier.fillMaxWidth(f.toFloat().coerceIn(0f, 1f)).height(4.dp).background(UnreadBlue))
                            }
                        }
                    }
                }
            }
            // [coding-pr-review] The chat's pull requests under the info: each opens the PR card.
            pullRequests.forEachIndexed { i, pr ->
                HorizontalDivider(Modifier.padding(start = 16.dp), color = HQColors.separator)
                Row(
                    Modifier.fillMaxWidth().tap { onPullRequest(pr.focus) }.padding(horizontal = 16.dp, vertical = 11.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${pr.title}, ${pr.label}" }
                        .testTag(if (i == 0) "info.pull-request" else "info.pull-request.$i"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrGlyph(pr.state, 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(pr.title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                    Text(pr.label, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                    Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
                }
            }
            if (loading) Text("Loading usage…", style = HQType.footnote, color = HQColors.label3, modifier = Modifier.padding(16.dp))
        }
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).glass(RoundedCornerShape(14.dp), 0.dp)
                .tap { onCopy(net.sitekings.hermeshq.sessions.SessionInfoRows.copyText(rows)) },
            Alignment.Center,
        ) { Text("Copy Chat Info", style = HQType.body, color = HQColors.tintText) }
    }
}

/** New Project: a name and an optional folder (the gateway's `~/Projects/<name>` when empty). */
@Composable
internal fun NewProjectDialog(botName: String?, onDismiss: () -> Unit, onCreate: (name: String, folder: String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Project") },
        text = {
            Column {
                botName?.let { Text("For $it", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(bottom = 8.dp)) }
                HQTextField(name, { name = it }, "Name", Modifier.testTag("sessions.project.name"), autoFocus = true,
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words)
                Spacer(Modifier.height(8.dp))
                HQTextField(folder, { folder = it }, if (name.isBlank()) "Folder (optional)" else net.sitekings.hermeshq.sessions.SessionProject.autoFolder(name))
            }
        },
        confirmButton = { HQAlertButton(enabled = name.isNotBlank(), onClick = { onCreate(name.trim(), folder.trim().ifEmpty { null }) }) { Text("Create") } },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Move to Project: the bot's projects (the one it is in checked), then New Project…; a pick asks to confirm. */
@Composable
internal fun MoveToProjectDialog(
    chatTitle: String,
    from: String,
    projects: List<Pair<String, String>>,
    currentKey: String,
    colors: Map<String, Int> = emptyMap(),
    onNewProject: () -> Unit,
    onDismiss: () -> Unit,
    onMove: (key: String) -> Unit,
) {
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    val choice = picked
    if (choice == null) HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to Project") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                projects.forEach { (key, label) ->
                    Row(Modifier.fillMaxWidth().tap(enabled = key != currentKey) { picked = key to label }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProjectTile(key, false, 26.dp, colors[key])
                        Spacer(Modifier.width(10.dp))
                        Text(label, style = HQType.body, color = if (key == currentKey) HQColors.label3 else HQColors.label, modifier = Modifier.weight(1f))
                        if (key == currentKey) Icon(Icons.Rounded.Check, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().tap(onClick = onNewProject).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CreateNewFolder, null, tint = HQColors.tintText, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("New Project…", style = HQType.body, color = HQColors.tintText)
                }
            }
        },
        confirmButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    ) else HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to ${choice.second}?") },
        text = { Text("“$chatTitle”\nFrom: $from\nTo: ${choice.second}") },
        confirmButton = { HQAlertButton(onClick = { onMove(choice.first) }) { Text("Move Chat") } },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
