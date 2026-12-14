package net.sitekings.hermeshq.ui.chat

import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.CommandsCatalog
import net.sitekings.hermeshq.chat.ListContinuation
import net.sitekings.hermeshq.chat.SendMode
import net.sitekings.hermeshq.chat.SlashCatalog
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/** What the composer shows and sends; the chat screen owns it so sheets can write into it. */
class ComposerState(initial: String) {
    var field by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    val text: String get() = this.field.text
    var links by mutableStateOf(listOf<String>())
    /** Editing a queued message (its index): the circle is Save. */
    var editingQueued by mutableStateOf<Int?>(null)
    /** Editing one of your sent messages (Edit & Resend): its id. */
    var editingMessage by mutableStateOf<String?>(null)
    /** [cards] A card waiting for words (answering an ask, replying to an alert, editing a reply or a draft). */
    var cardStrip by mutableStateOf<net.sitekings.hermeshq.ui.chat.cards.CardStrip?>(null)
    /** [cards] The field's words from before the strip opened; they come back when it closes. */
    var beforeStrip: String = ""

    fun set(text: String) { field = TextFieldValue(text, TextRange(text.length)) }

    /** A command pick's "/cmd " replaces a field that is only a command being typed; otherwise it goes in front. */
    fun insertCommand(command: String) {
        val t = text
        set(if (t.isBlank() || SlashCatalog.drawerQuery(t) != null) SlashCatalog.commandInsert(command) else SlashCatalog.commandInsert(command) + t)
    }
}

/**
 * The iOS composer (spec 3x-composer, the owner's screenshots): one glass pill with + on the left, the field
 * ("Message <bot>"), the voice slot (mic, Talk) and the circle — Send (blue, ↑) with words, Stop (■) while a reply runs.
 * Holding Send while a reply runs offers Steer or Queue. The slash drawer opens above it while a command is typed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatComposer(
    chat: ChatSession, state: ComposerState, botName: String, busy: Boolean, sendOnEnter: Boolean,
    hasAttachments: Boolean, attachmentsReady: Boolean,
    onPlus: () -> Unit, onSend: (SendMode) -> Unit, onStop: () -> Unit, onSaveEdit: () -> Unit, onCancelEdit: () -> Unit,
    onPickCommand: (SlashCatalog.Row, CommandsCatalog?) -> Unit,
    /** Settings › Chat › Send While Replying: what a normal send does while a reply runs. */
    defaultMode: SendMode = SendMode.AUTO,
    /** Settings › Chat › Message Bar: Classic adds a second row with Commands and the model. */
    style: net.sitekings.hermeshq.settings.ComposerStyle = net.sitekings.hermeshq.settings.ComposerStyle.COMPACT,
    /** Reply in Thread: the next send starts a thread under this message. */
    threadFrom: net.sitekings.hermeshq.model.ChatMessage? = null,
    onCancelThread: () -> Unit = {},
    onCommands: () -> Unit = {},
    modelPill: String = "",
    onModel: () -> Unit = {},
) {
    val slots = LocalChatSlots.current
    val scope = rememberCoroutineScope()
    val dark = LocalHQDark.current
    val query = SlashCatalog.drawerQuery(state.text, state.field.selection.end)
    var catalog by remember { mutableStateOf(chat.cachedCatalog) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query != null) {
        if (query != null && catalog == null) {
            catalogError = null
            runCatching { chat.commandsCatalog() }.onSuccess { catalog = it }.onFailure { catalogError = "Couldn’t load commands. Type / again to retry." }
        }
    }
    val hasWords = state.text.isNotBlank() || state.links.isNotEmpty()
    val canSend = (hasWords || hasAttachments) && attachmentsReady
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        if (query != null && state.editingQueued == null && state.cardStrip == null) SlashDrawer(query, catalog, catalogError, chat) { row -> onPickCommand(row, catalog) }
        val banner = when {
            state.cardStrip != null -> state.cardStrip!!.title
            state.editingQueued != null -> "Editing Queued Message"
            state.editingMessage != null -> "Editing Message"
            else -> null
        }
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), 8.dp).padding(6.dp)) {
            if (threadFrom != null && banner == null) ThreadBanner(threadFrom, onCancelThread)
            if (banner != null) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(banner, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onCancelEdit).semantics { contentDescription = "Cancel Editing" }, Alignment.Center) {
                    Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
                }
            }
            if (state.links.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.links.forEach { url ->
                    Row(Modifier.clip(CircleShape).background(HQColors.fill3).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Link, null, tint = HQColors.label2, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(net.sitekings.hermeshq.chat.LinkText.display(url), style = HQType.footnote, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
                        Box(Modifier.size(24.dp).clip(CircleShape).clickable { state.links = state.links - url }.semantics { contentDescription = "Remove link" }, Alignment.Center) {
                            Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
            val plus: @Composable () -> Unit = {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(HQColors.fill3).clickable(onClick = onPlus).semantics { contentDescription = "Add" },
                    Alignment.Center,
                ) { Icon(Icons.Rounded.Add, null, tint = HQColors.label, modifier = Modifier.size(24.dp)) }
            }
            val field: @Composable (Modifier) -> Unit = { mod ->
                Box(mod.heightIn(min = 40.dp, max = 180.dp).padding(horizontal = 10.dp, vertical = 9.dp)) {
                    if (state.text.isEmpty()) Text(
                        if (busy) "Steer or queue a message" else "Message $botName", style = HQType.body, color = HQColors.label3,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    BasicTextField(
                        state.field, { state.field = it },
                        textStyle = HQType.body.copy(color = HQColors.label),
                        cursorBrush = SolidColor(HQColors.tint),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = if (sendOnEnter) ImeAction.Send else ImeAction.Default,
                        ),
                        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend(defaultMode) }),
                        // The field scrolls itself (capped to the box), so it keeps the caret in view as you type; an outer scroll did not.
                        modifier = Modifier.fillMaxWidth().heightIn(max = 162.dp).semantics { contentDescription = "Message" }
                            .onPreviewKeyEvent { e ->
                                // A hardware Enter sends when the setting is on (Shift+Enter is a new line); Ctrl+Enter queues.
                                if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isShiftPressed && (sendOnEnter || e.isCtrlPressed)) {
                                    if (canSend) onSend(if (e.isCtrlPressed && busy) (if (defaultMode == SendMode.QUEUE) SendMode.STEER else SendMode.QUEUE) else defaultMode)
                                    true
                                } else if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isCtrlPressed && state.field.composition == null) {
                                    // A new line inside a list carries the list on ("- ", "2. ", "- [ ] "); an empty item ends it.
                                    val f = state.field
                                    val edit = ListContinuation.newline(f.text, f.selection.start, f.selection.end)
                                    if (edit != null) {
                                        val text = f.text.substring(0, edit.start) + edit.text + f.text.substring(edit.end)
                                        state.field = TextFieldValue(text, TextRange(edit.start + edit.text.length))
                                        true
                                    } else false
                                } else false
                            },
                    )
                }
            }
            val trailing: @Composable RowScope.() -> Unit = {
                slots.composerButtons(this, chat, hasWords)
                if (state.cardStrip?.saves == true || state.editingQueued != null || state.editingMessage != null) {
                    SendCircle(enabled = state.text.isNotBlank(), label = "Save", onClick = onSaveEdit, onLong = null)
                } else if (busy && !hasWords && !hasAttachments) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(if (dark) Color(0xFF3A3B40) else Color(0xFF1F2328))
                            .clickable(onClick = onStop).semantics { contentDescription = "Stop" },
                        Alignment.Center,
                    ) { Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Color.White)) }
                } else if (canSend || !slots.talkReplacesIdleSend(chat)) {
                    var options by remember { mutableStateOf(false) }
                    Box {
                        SendCircle(enabled = canSend, label = "Send", onClick = { onSend(defaultMode) }, onLong = if (busy && canSend) ({ options = true }) else null)
                        HQMenu(expanded = options, onDismissRequest = { options = false }) {
                            listOf(SendMode.STEER, SendMode.QUEUE).forEach { m ->
                                HQMenuItem(
                                    m.title, if (m == SendMode.STEER) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Schedule,
                                    subtitle = m.detail, enabled = !(m == SendMode.STEER && hasAttachments),
                                ) { options = false; onSend(m) }
                            }
                        }
                    }
                }
            }
            if (style == net.sitekings.hermeshq.settings.ComposerStyle.CLASSIC) {
                // Classic (upstream ComposerStyle.classic): the field, then +, Commands and the model under it.
                field(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    plus()
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(HQColors.fill3).clickable(onClick = onCommands).semantics { contentDescription = "Commands" },
                        Alignment.Center,
                    ) { Icon(Icons.Rounded.Menu, null, tint = HQColors.label, modifier = Modifier.size(20.dp)) }
                    if (modelPill.isNotBlank()) Text(
                        modelPill, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp).widthIn(max = 150.dp).clip(CircleShape).background(HQColors.fill3).clickable(onClick = onModel)
                            .padding(horizontal = 12.dp, vertical = 9.dp).semantics { contentDescription = "Model" },
                    )
                    Spacer(Modifier.weight(1f))
                    trailing()
                }
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                plus()
                field(Modifier.weight(1f))
                trailing()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SendCircle(enabled: Boolean, label: String, onClick: () -> Unit, onLong: (() -> Unit)?) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (enabled) HQColors.tint else HQColors.fill)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLong).semantics { contentDescription = label },
        Alignment.Center,
    ) { Icon(Icons.Rounded.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
}

private val androidx.compose.ui.input.key.KeyEvent.isCtrlPressed: Boolean
    get() = nativeKeyEvent.isCtrlPressed || nativeKeyEvent.isMetaPressed

/** The slash drawer (spec 3x-composer §9): the commands that match what is typed, by section, above the composer. */
@Composable
private fun SlashDrawer(query: String, catalog: CommandsCatalog?, error: String?, chat: ChatSession, onPick: (SlashCatalog.Row) -> Unit) {
    val sections = remember(query, catalog) {
        catalog?.let { SlashCatalog.ranked(SlashCatalog.filter(SlashCatalog.sections(it, isBotChat = false, forDrawer = true), query), query) }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).glass(RoundedCornerShape(20.dp), 6.dp).heightIn(max = 280.dp)) {
        when {
            sections == null -> Text(error ?: "Loading commands…", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(16.dp))
            sections.isEmpty() -> Text("No matches.", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(16.dp))
            else -> LazyColumn {
                sections.forEach { s ->
                    item(key = "h" + s.title) {
                        Text(s.title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
                    }
                    s.rows.forEach { r ->
                        item(key = s.title + r.command) { CommandRow(r) { onPick(r) } }
                    }
                }
            }
        }
    }
}

@Composable
fun CommandRow(r: SlashCatalog.Row, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(r.command, style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
        if (r.description.isNotEmpty()) Text(r.description, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Queued messages above the composer (spec 3x-composer §15–16): each with Send Now and ⋯ (Edit, Delete); Resume when paused. */
@Composable
fun QueueCard(
    texts: List<String>, labels: List<String>, paused: Boolean, onSendNow: (Int) -> Unit, onEdit: (Int) -> Unit, onDelete: (Int) -> Unit, onResume: () -> Unit,
    server: List<net.sitekings.hermeshq.chat.ServerQueued> = emptyList(), serverHeld: Boolean = false, running: Boolean = false,
    onSteerServer: (String) -> Unit = {}, onDeleteServer: (String) -> Unit = {},
) {
    if (labels.isEmpty() && server.isEmpty()) return
    val held = paused || serverHeld
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).glass(RoundedCornerShape(18.dp), 4.dp).padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(net.sitekings.hermeshq.chat.QueueWords.header(labels.size + server.size, held, running), style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.weight(1f))
            if (held) Text("Resume", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint, modifier = Modifier.clip(CircleShape).clickable(onClick = onResume).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        // The gateway's own queue first: those are ahead of anything still on the phone.
        server.forEach { item ->
            var menu by remember(item.id) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(net.sitekings.hermeshq.chat.cards.CardWire.bubbleWords(item.text) ?: item.text, style = HQType.subheadline, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (item.sending) Text("Sending…", style = HQType.caption1, color = HQColors.label2)
                }
                if (item.canSteer) Text("Send Now", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint, modifier = Modifier.clip(CircleShape).clickable { onSteerServer(item.id) }.padding(horizontal = 10.dp, vertical = 8.dp))
                if (item.canDelete) Box {
                    Box(Modifier.size(36.dp).clip(CircleShape).clickable { menu = true }.semantics { contentDescription = "Queued Message Actions" }, Alignment.Center) {
                        Icon(Icons.Rounded.MoreHoriz, null, tint = HQColors.label2)
                    }
                    HQMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        HQMenuItem("Delete", Icons.Outlined.Delete, destructive = true) { menu = false; onDeleteServer(item.id) }
                    }
                } else Spacer(Modifier.size(36.dp))
            }
        }
        labels.forEachIndexed { i, label ->
            var menu by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // [cards] A card's answer reads as its bubble does ("Send it") and is never edited as wire words.
                val card = texts.getOrNull(i)?.let(net.sitekings.hermeshq.chat.cards.CardWire::isAnswer) == true
                Text(net.sitekings.hermeshq.chat.cards.CardWire.bubbleWords(label) ?: label, style = HQType.subheadline, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("Send Now", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint, modifier = Modifier.clip(CircleShape).clickable { onSendNow(i) }.padding(horizontal = 10.dp, vertical = 8.dp))
                Box {
                    Box(Modifier.size(36.dp).clip(CircleShape).clickable { menu = true }.semantics { contentDescription = "Queued Message Actions" }, Alignment.Center) {
                        Icon(Icons.Rounded.MoreHoriz, null, tint = HQColors.label2)
                    }
                    HQMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        HQMenuItem("Edit", Icons.Outlined.Edit, enabled = texts.getOrNull(i) != null && !card) { menu = false; onEdit(i) }
                        HQMenuItem("Delete", Icons.Outlined.Delete, destructive = true) { menu = false; onDelete(i) }
                    }
                }
            }
        }
    }
}
