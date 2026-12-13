package net.sitekings.hermeshq.ui.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatTime
import net.sitekings.hermeshq.groups.GroupMessage
import net.sitekings.hermeshq.groups.GroupWords
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.groups.HostedRoomLog
import net.sitekings.hermeshq.groups.HostedRooms
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.chat.ChatHeader
import net.sitekings.hermeshq.ui.chat.MessageRow
import net.sitekings.hermeshq.ui.chat.RowActions
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** A room's log line as the transcript draws it: yours on the right, a member's (or a scheduled post) on the left. */
internal fun transcriptMessage(entry: GroupMessage, index: Int, undelivered: String?): ChatMessage = ChatMessage(
    id = entry.id ?: "room-$index",
    role = if (entry.author == GroupMessage.Author.YOU) ChatMessage.Role.USER else ChatMessage.Role.ASSISTANT,
    parts = listOf(Part.Text(entry.text, entry.at / 1000.0)),
    timestamp = entry.at / 1000.0,
    error = undelivered,
)

/** Who a log line is from, shown over the first bubble of each member's run. */
internal fun senderOf(entry: GroupMessage): String? = when (entry.author) {
    GroupMessage.Author.YOU -> null
    GroupMessage.Author.SCHEDULED -> "Scheduled"
    GroupMessage.Author.MEMBER -> entry.member
}

/**
 * A group chat Hermes runs on the gateway (iOS's room on `ChatViewController` + `GroupRoomChrome`): its own screen.
 * The log as bubbles with each member's face and name, who is replying, a composer that sends to the whole room (Stop
 * while a round runs), and ⋯ for Group Info, Change Bots…, Activity, Stop All and Delete Group Chat. Polled every 2 s
 * while on screen.
 */
@Composable
fun GroupRoomScreen(model: AppModel, key: String, onBack: () -> Unit) {
    val groups = model.groups ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val rooms by groups.rooms.collectAsState()
    val room = rooms[key]
    var gone by remember { mutableStateOf(false) }
    LaunchedEffect(room == null) { if (room == null) { if (!gone) onBack() } }
    if (room == null) return
    DisposableEffect(key) {
        groups.roomShown(key, true)
        onDispose { groups.roomShown(key, false) }
    }
    val link = model.connection?.link?.collectAsState()?.value
    val offline = link !is GatewayConnection.Link.Ready
    val labels = groupLabels(model)
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf(false) }
    var changeBots by remember { mutableStateOf(false) }
    var activity by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var alert by remember { mutableStateOf<Pair<String, String>?>(null) }
    var draft by remember(key) { mutableStateOf("") }
    var stopping by remember { mutableStateOf(false) }

    fun stop() {
        if (stopping) return
        stopping = true
        scope.launch {
            val confirmed = groups.stop(key)
            stopping = false
            if (!confirmed) alert = "Couldn’t Confirm Stop" to "The group chat is paused, but Hermes couldn’t confirm that the current reply stopped."
        }
    }

    fun send() {
        when (val r = groups.send(draft, key)) {
            is HostedRooms.SendOutcome.Sent -> { draft = ""; notice = null }
            HostedRooms.SendOutcome.SlashCommand -> notice = HostedRoomLog.SLASH_NOTICE
            is HostedRooms.SendOutcome.NoMembers -> alert = "Can’t Send" to
                "${r.room} has no members to send to — add a bot, or reopen the group chat if members are still loading."
            HostedRooms.SendOutcome.Ignored -> Unit
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        ChatHeader(
            title = room.name, model = "",
            head = { GroupAvatar(model, room, 34.dp) },
            unread = 0, onBack = onBack,
            titleMenu = { expanded, dismiss -> if (expanded) LaunchedEffect(Unit) { dismiss(); info = true } },
            more = {
                Box {
                    var open by remember { mutableStateOf(false) }
                    GlassCircleButton(Icons.Rounded.MoreHoriz, "More") { open = true }
                    HQMenu(open, { open = false }) {
                        HQMenuItem("Group Info", Icons.Outlined.Info) { open = false; info = true }
                        if (!offline) HQMenuItem("Change Bots…", Icons.Outlined.GroupAdd, enabled = !room.running) { open = false; changeBots = true }
                        HQMenuItem("Activity", Icons.Outlined.History) { open = false; activity = true }
                        if (room.running) { HQMenuDivider(); HQMenuItem("Stop All", Icons.Outlined.StopCircle) { open = false; stop() } }
                        HQMenuDivider()
                        HQMenuItem("Delete Group Chat", Icons.Outlined.Delete, destructive = true, enabled = !offline) { open = false; confirmDelete = true }
                    }
                }
            },
            status = GroupWords.statusLine(room, labels, offline),
            statusColor = if (room.running && room.waitingOnUser) HQColors.orange else if (room.running) HQColors.tint else HQColors.label2,
        )
        RoomLog(model, room, labels, Modifier.weight(1f).fillMaxWidth(), notice) { id -> groups.retry(id, key) }
        RoomComposer(draft, { draft = it }, running = room.running, stopping = stopping, enabled = !offline, onSend = ::send, onStop = ::stop)
    }

    if (info) GroupInfoSheet(model, key, onDismiss = { info = false }, onDeleted = { info = false; gone = true; onBack() })
    if (changeBots) GroupBotsSheet(model, editingKey = key) { changeBots = false }
    if (activity) GroupActivitySheet(model, key) { activity = false }
    if (confirmDelete) DeleteGroupAlert(room.name, onDelete = {
        scope.launch {
            try { groups.disband(key); gone = true; onBack() }
            catch (e: net.sitekings.hermeshq.groups.GroupWriteError) { alert = e.title to e.reason }
        }
    }) { confirmDelete = false }
    alert?.let { (title, message) ->
        HQAlertDialog(onDismissRequest = { alert = null }, title = { Text(title) }, text = { Text(message) },
            confirmButton = { HQAlertButton(onClick = { alert = null }) { Text("OK") } })
    }
}

@Composable
private fun RoomLog(model: AppModel, room: HostedRoom, labels: Map<String, String>, modifier: Modifier, notice: String?, onRetry: (String) -> Unit) {
    val messages = remember(room.log, room.undelivered) { room.log.mapIndexed { i, e -> transcriptMessage(e, i, e.id?.let { room.undelivered[it] }) } }
    val layout = remember(messages) { ChatTime.layout(messages, System.currentTimeMillis() / 1000.0) }
    val typing = GroupWords.typing(room, labels)
    val list = rememberLazyListState()
    val count = messages.size + (if (typing != null) 1 else 0) + (if (notice != null) 1 else 0)
    LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(count - 1) }
    val actions = remember(room.key) { RowActions(onTool = {}, onActivity = {}, onRetry = { m -> onRetry(m.id) }, onRegenerate = {}) }
    if (messages.isEmpty() && typing == null) {
        Box(modifier.padding(32.dp), Alignment.Center) {
            Text("Everyone here sees what you send. Type @ to ask one bot.", style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
        }
        return
    }
    LazyColumn(modifier, state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
        room.log.forEachIndexed { i, entry ->
            val m = messages[i]
            item(m.id) {
                val sender = senderOf(entry)
                val previous = room.log.getOrNull(i - 1)
                val l = layout[m.id]
                if (sender != null && (previous == null || senderOf(previous) != sender || l?.separator != null)) {
                    l?.separator?.let { net.sitekings.hermeshq.ui.chat.DaySeparator(it) }
                    SenderLine(model, entry, labels)
                    MessageRow(m, l?.copy(separator = null), null, highlight = false, current = false, latestReply = false, actions = actions, onHold = null)
                } else {
                    MessageRow(m, l, null, highlight = false, current = false, latestReply = false, actions = actions, onHold = null)
                }
            }
        }
        if (typing != null) item("typing") { TypingRow(model, room, typing) }
        if (notice != null) item("notice") {
            Text(notice, style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp))
        }
    }
}

/** A member's face and name over the first bubble of its run. */
@Composable
private fun SenderLine(model: AppModel, entry: GroupMessage, labels: Map<String, String>) {
    Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        val profile = entry.member
        if (profile != null && entry.author == GroupMessage.Author.MEMBER) {
            HeadView(memberHead(model, profile), 20.dp, profile = profile)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            if (entry.author == GroupMessage.Author.SCHEDULED) "Scheduled" else labels[profile] ?: profile ?: "Bot",
            style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2,
        )
    }
}

/** `Ivy is replying…` with Ivy's face (or `Waiting for your answer`). */
@Composable
private fun TypingRow(model: AppModel, room: HostedRoom, label: String) {
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        room.turn?.let { HeadView(memberHead(model, it), 22.dp, working = true, profile = it); Spacer(Modifier.width(8.dp)) }
        Text(label, style = HQType.footnote, color = if (room.waitingOnUser) HQColors.orange else HQColors.tint)
    }
}

/** The room's message bar: a grey well and the send circle, or Stop while a round runs. */
@Composable
private fun RoomComposer(text: String, onText: (String) -> Unit, running: Boolean, stopping: Boolean, enabled: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.weight(1f).heightIn(min = 40.dp).glass(RoundedCornerShape(20.dp), 2.dp).padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) Text(if (enabled) "Message" else "Offline", style = HQType.body, color = HQColors.label3)
            BasicTextField(
                text, onText, enabled = enabled, maxLines = 6, textStyle = HQType.body.copy(color = HQColors.label),
                cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth(),
            )
        }
        val sendable = enabled && text.isNotBlank()
        if (running && text.isBlank()) CircleAction(Icons.Rounded.Stop, "Stop", if (stopping) HQColors.fill else HQColors.label,
            MaterialTheme.colorScheme.background, enabled = !stopping, onClick = onStop)
        else CircleAction(Icons.Rounded.ArrowUpward, "Send", if (sendable) HQColors.tint else HQColors.fill, Color.White, enabled = sendable, onClick = onSend)
    }
}

@Composable
private fun CircleAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, fill: Color, ink: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(fill).tap(enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Icon(icon, null, tint = ink, modifier = Modifier.size(22.dp)) }
}
