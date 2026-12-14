package net.sitekings.hermeshq.ui.chat
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.chat.ModelNames
import net.sitekings.hermeshq.chat.PromptLibrary
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.ui.CodeBlock
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/**
 * The chat's top bar (the owner's screenshots): ‹ with the unread count, the bot capsule (head, name, and the model
 * "✳ Opus 4.5" under it) whose tap opens the title menu, the ⋯ on the right, and the status pill under it.
 */
/** The open chat's project under its title, as on the iPhone: the project's emoji, else a folder in its colour. */
data class ChatProjectBadge(val name: String, val emoji: String? = null, val color: Color? = null)

@Composable
fun ChatHeader(
    title: String, model: String, head: (@Composable () -> Unit)?, unread: Int, onBack: () -> Unit,
    titleMenu: @Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit,
    more: @Composable () -> Unit, status: String?, statusColor: Color,
    /** A project chat's project, shown before the model. */
    project: ChatProjectBadge? = null,
    /** Words before the model when there's no project (the bot's name when the title is the chat's). */
    subtitle: String? = null,
    /** [pr-status] A coding chat's pull request: its state's mark before the title (upstream ChatChrome `nameText`). */
    pullRequest: net.sitekings.hermeshq.sessions.PrStatus? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.height(44.dp).widthIn(min = 44.dp).glass(CircleShape).tap(onClick = onBack).padding(horizontal = if (unread > 0) 12.dp else 0.dp)
                    .semantics { contentDescription = if (unread > 0) "Back, $unread unread" else "Back" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(if (unread > 0) 20.dp else 44.dp), Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, tint = HQColors.label, modifier = Modifier.size(20.dp).padding(start = 4.dp))
                }
                if (unread > 0) Text(if (unread > 99) "99+" else unread.toString(), style = HQType.headline, color = HQColors.label)
            }
            Box(Modifier.weight(1f), Alignment.Center) {
                Box {
                    // The iPhone's capsule (ChatTitleView): 44 tall, at most two thirds of the screen (300 cap), the title
                    // 15 medium over a 12 line, centred; the bot's face only in its own chat, a thread or a group. The
                    // words follow the system text size up to a little larger, as the iPhone caps its bar.
                    val density = LocalDensity.current
                    val grow = minOf(density.fontScale, 1.1f) / density.fontScale
                    val titleStyle = HQType.headline.copy(fontSize = (15 * grow).sp, lineHeight = (18 * grow).sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.1).sp)
                    val lineStyle = HQType.caption1.copy(fontSize = (12 * grow).sp, lineHeight = (15 * grow).sp, color = HQColors.label2)
                    val maxWidth = minOf(LocalConfiguration.current.screenWidthDp * 0.66f, 300f).dp
                    Row(
                        Modifier.height(44.dp).widthIn(max = maxWidth).glass(CircleShape).tap(onClick = { menu = true })
                            .padding(start = if (head != null) 8.dp else 16.dp, end = 16.dp)
                            .semantics { contentDescription = listOfNotNull(title, pullRequest?.let { "Pull request ${it.label}" }, project?.let { "Project: ${it.name}" }, subtitle, model.ifEmpty { null }).joinToString(", ") },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (head != null) {
                            head()
                            Spacer(Modifier.width(9.dp))
                        }
                        Column(horizontalAlignment = if (head != null) Alignment.Start else Alignment.CenterHorizontally) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (pullRequest != null) {
                                    net.sitekings.hermeshq.ui.sessions.PrGlyph(pullRequest.state, (12 * grow).dp)
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(title, style = titleStyle, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val lead = project?.name ?: subtitle?.takeIf { it.isNotBlank() }
                            if (lead != null || model.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                                if (project != null) {
                                    if (!project.emoji.isNullOrEmpty()) Text(project.emoji + "\u2009", style = lineStyle)
                                    else {
                                        Icon(Icons.Rounded.Folder, null, tint = project.color ?: HQColors.label2, modifier = Modifier.size((11 * grow).dp))
                                        Spacer(Modifier.width(3.dp))
                                    }
                                }
                                // The project or bot gives way first; the separator and the model always show.
                                if (lead != null) Text(lead, style = lineStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                if (lead != null && model.isNotEmpty()) Text(" · ", style = lineStyle, maxLines = 1)
                                if (model.isNotEmpty()) {
                                    Icon(Icons.Rounded.AutoAwesome, null, tint = HQColors.label2, modifier = Modifier.size((10 * grow).dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text(model, style = lineStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 124.dp))
                                }
                            }
                        }
                    }
                    titleMenu(menu) { menu = false }
                }
            }
            more()
        }
        if (!status.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                status, style = HQType.footnote, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.glass(CircleShape, 2.dp).padding(horizontal = 12.dp, vertical = 3.dp),
            )
        }
    }
}

/** The number on ‹: unread chats other than this one (Sessions rows and bots' own chats). */
@Composable
fun unreadElsewhere(model: AppModel, storedId: String, profile: String): Int {
    val sessions by model.sessions.collectAsState()
    val bots by model.unreadBots.collectAsState()
    return sessions.rows.count { it.unread && !(it.id == storedId && it.profile == profile) } + bots.count { it != profile }
}

// ---- Find in chat --------------------------------------------------------------------------------------------

/** Find in chat (spec 1x §11): a bar over the transcript; ↑ ↓ step through the messages that hold the words. */
@Composable
fun FindBar(query: String, onQuery: (String) -> Unit, countText: String, count: Int, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit, placeholder: String = "Find in Chat") {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).glass(CircleShape, 4.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 12.dp)) {
            if (query.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3)
            BasicTextField(query, onQuery, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = placeholder })
        }
        if (countText.isNotEmpty()) Text(countText, style = HQType.footnote, color = HQColors.label2)
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = count > 0, onClick = onPrev).semantics { contentDescription = "Previous Match" }, Alignment.Center) { Icon(Icons.Rounded.KeyboardArrowUp, null, tint = HQColors.label) }
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = count > 0, onClick = onNext).semantics { contentDescription = "Next Match" }, Alignment.Center) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = HQColors.label) }
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClose).semantics { contentDescription = "Done" }, Alignment.Center) { Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(18.dp)) }
    }
}

// ---- Sheets: Prompts, Chats with <bot>, Bot Info, Files / Changes ----------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlainSheet(title: String, onDismiss: () -> Unit, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).clickable(onClick = onDismiss).semantics { contentDescription = "Close" }.align(Alignment.CenterStart), Alignment.Center) {
                    Icon(Icons.Rounded.Close, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
                }
                Text(title, style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.Center))
                if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
            }
            content()
        }
    }
}

/** ⋯ › Prompts: tap puts a prompt in the message box; + writes one; hold deletes; the current words can be saved. */
@Composable
fun PromptsSheet(draft: String, onInsert: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val library = remember { PromptLibrary.get(ctx) }
    val prompts = remember { mutableStateListOf<PromptLibrary.Prompt>().apply { addAll(library.all()) } }
    var editing by remember { mutableStateOf<PromptLibrary.Prompt?>(null) }
    var deleting by remember { mutableStateOf<PromptLibrary.Prompt?>(null) }
    fun reload() { prompts.clear(); prompts.addAll(library.all()) }
    PlainSheet("Prompts", onDismiss, trailing = {
        Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).clickable { editing = PromptLibrary.Prompt(text = "") }.semantics { contentDescription = "New Prompt" }, Alignment.Center) {
            Icon(Icons.Rounded.Add, null, tint = HQColors.label)
        }
    }) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 560.dp)) {
            if (draft.isNotBlank()) item {
                Text("Save Current Message", style = HQType.body, color = HQColors.tintText, modifier = Modifier.fillMaxWidth().clickable {
                    library.upsert(PromptLibrary.Prompt(text = draft.trim())); reload()
                }.padding(horizontal = 20.dp, vertical = 12.dp))
            }
            if (prompts.isEmpty()) item {
                Text("No Prompts Yet\nSave text you send often, and put it in the message box with a tap.", style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp))
            }
            items(prompts, key = { it.id }) { p ->
                Column(Modifier.fillMaxWidth().clickable { onInsert(p.text); onDismiss() }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.displayTitle, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("Edit", style = HQType.footnote, color = HQColors.tintText, modifier = Modifier.clip(CircleShape).clickable { editing = p }.padding(horizontal = 8.dp, vertical = 4.dp))
                        Text("Delete", style = HQType.footnote, color = HQColors.red, modifier = Modifier.clip(CircleShape).clickable { deleting = p }.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    if (p.title.isNotBlank()) Text(p.text, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    editing?.let { e ->
        var title by remember(e.id) { mutableStateOf(e.title) }
        var text by remember(e.id) { mutableStateOf(e.text) }
        HQAlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (e.text.isEmpty()) "New Prompt" else "Edit Prompt") },
            text = { Column {
                HQTextField(title, { title = it }, "Title (optional)", autoFocus = true,
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words)
                HQTextField(text, { text = it }, "Prompt", Modifier.padding(top = 8.dp).heightIn(min = 120.dp), singleLine = false, minLines = 5,
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences)
            } },
            confirmButton = { HQAlertButton(enabled = text.isNotBlank(), onClick = { library.upsert(e.copy(title = title.trim(), text = text.trim())); reload(); editing = null }) { Text("Save") } },
            dismissButton = { HQAlertButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { d ->
        HQAlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Delete “${d.displayTitle}”?") },
            confirmButton = { HQAlertButton(onClick = { library.delete(d.id); reload(); deleting = null }) { Text("Delete", color = HQColors.red) } },
            dismissButton = { HQAlertButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Chats with <bot>: the bot's chats from the Sessions list, newest first; a tap opens one. */
@Composable
fun BotChatsSheet(model: AppModel, profile: String, botName: String, currentId: String, onOpen: (id: String, title: String) -> Unit, onDismiss: () -> Unit) {
    val sessions by model.sessions.collectAsState()
    val rows = sessions.rows.filter { it.profile == profile && !it.archived && !it.isBackgroundRun }.sortedByDescending { it.sortTime }
    PlainSheet("Chats with $botName", onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 600.dp)) {
            if (rows.isEmpty()) item { Text(if (sessions.loading) "Loading…" else "No other chats yet.", style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
            items(rows, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable(enabled = r.id != currentId) { onDismiss(); onOpen(r.id, r.displayTitle) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.displayTitle, style = if (r.unread) HQType.headline else HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        r.preview?.takeIf { it.isNotBlank() }?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (r.id == currentId) Text("Open", style = HQType.footnote, color = HQColors.label2)
                }
            }
        }
    }
}

/** ⋯ › More › Files and Changes: the chat's folder, read-only. A folder opens its list; a file its text; a change its diff. */
@Composable
fun WorkspaceSheet(chat: ChatSession, workspace: ChatWorkspace, kind: WorkspaceKind, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val root = state.model.cwd
    val stack = remember { mutableStateListOf<String>() }
    var opened by remember { mutableStateOf<Pair<String, String>?>(null) }
    var entries by remember { mutableStateOf<List<ChatWorkspace.Entry>?>(null) }
    var changes by remember { mutableStateOf<List<ChatWorkspace.Change>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val dir = stack.lastOrNull() ?: root
    LaunchedEffect(dir, attempt, kind) {
        error = null; entries = null; changes = null
        if (dir == null) return@LaunchedEffect
        try {
            if (kind == WorkspaceKind.FILES) entries = workspace.list(dir) else changes = workspace.changes(dir)
        } catch (e: Exception) {
            error = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn’t load."
        }
    }
    PlainSheet(opened?.first?.substringAfterLast('/') ?: if (kind == WorkspaceKind.FILES) (stack.lastOrNull()?.substringAfterLast('/') ?: "Files") else "Changes", onDismiss = {
        when {
            opened != null -> opened = null
            stack.isNotEmpty() -> stack.removeAt(stack.lastIndex)
            else -> onDismiss()
        }
    }) {
        Box(Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 640.dp)) {
            val o = opened
            when {
                o != null -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    CodeBlock(if (kind == WorkspaceKind.CHANGES) "diff" else o.first.substringAfterLast('.', ""), o.second.ifEmpty { "(empty)" })
                }
                root == null -> Text("This chat has no folder yet.", style = HQType.body, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                error != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error!!, style = HQType.body, color = HQColors.label2, textAlign = TextAlign.Center)
                    TextButton(onClick = { attempt++ }) { Text("Try Again") }
                }
                kind == WorkspaceKind.FILES && entries == null || kind == WorkspaceKind.CHANGES && changes == null -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.align(Alignment.Center))
                kind == WorkspaceKind.FILES -> LazyColumn {
                    if (entries!!.isEmpty()) item { Text("This folder is empty.", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(24.dp)) }
                    items(entries!!, key = { it.path }) { e ->
                        var loading by remember { mutableStateOf(false) }
                        LaunchedEffect(loading) {
                            if (!loading) return@LaunchedEffect
                            runCatching { workspace.readText(e.path) }.onSuccess { t ->
                                opened = e.path to if (t.binary) "This file isn’t text." else t.text + if (t.truncated) "\n…" else ""
                            }.onFailure { error = (it as? GatewayError)?.friendly ?: it.message }
                            loading = false
                        }
                        Row(Modifier.fillMaxWidth().clickable { if (e.isDirectory) stack.add(e.path) else loading = true }.padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (e.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description, null, tint = if (e.isDirectory) HQColors.tint else HQColors.label2, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(e.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (loading) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(16.dp), strokeWidth = 1.5.dp)
                        }
                    }
                }
                else -> LazyColumn {
                    if (changes!!.isEmpty()) item { Text("No uncommitted changes.", style = HQType.body, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
                    items(changes!!, key = { it.path + it.staged }) { c ->
                        var loading by remember { mutableStateOf(false) }
                        LaunchedEffect(loading) {
                            if (!loading) return@LaunchedEffect
                            runCatching { workspace.diff(root, c) }.onSuccess { opened = c.path to it }.onFailure { error = (it as? GatewayError)?.friendly ?: it.message }
                            loading = false
                        }
                        Row(Modifier.fillMaxWidth().clickable { loading = true }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.path.substringAfterLast('/'), style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c.statusName + " · " + c.path, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("+${c.added}", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Color(0xFF34C759), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            Text("−${c.removed}", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = HQColors.red, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
