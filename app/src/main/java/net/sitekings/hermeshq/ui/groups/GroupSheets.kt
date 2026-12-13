@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package net.sitekings.hermeshq.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.groups.GroupMember
import net.sitekings.hermeshq.groups.GroupWords
import net.sitekings.hermeshq.groups.GroupWriteError
import net.sitekings.hermeshq.groups.HostedRoomLog
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.BarButton
import net.sitekings.hermeshq.settings.DividedGroup
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQCheckCircle
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** The sheet's bar: Cancel · Title · the prominent action, as iOS draws a sheet's navigation bar. */
@Composable
private fun SheetBar(title: String, leading: String, onLeading: () -> Unit, trailing: String?, trailingEnabled: Boolean, onTrailing: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).heightIn(min = 48.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { BarButton(leading, onClick = onLeading) }
        Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp))
        if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { BarButton(trailing, enabled = trailingEnabled, prominent = true, onClick = onTrailing) }
    }
}

/**
 * New Group Chat, or a room's Change Bots (iOS `GroupBotsPicker`): a name (new rooms only) and 2–6 of your bots.
 * A new room is made on the gateway (`groups.create`); a room's bots are replaced with `groups.members.update`.
 */
@Composable
fun GroupBotsSheet(model: AppModel, editingKey: String? = null, onDone: (key: String?) -> Unit) {
    val roster by model.roster.collectAsState()
    val rooms = model.groups?.rooms?.collectAsState()?.value.orEmpty()
    val editing = editingKey?.let { rooms[it] }
    val bots = roster.bots.filter { !it.meta.hidden || editing?.members?.any { m -> m.profile == it.profile } == true }
    val picked = remember { mutableStateListOf<String>().apply { editing?.members?.filter { !it.peer }?.forEach { add(it.profile) } } }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<GroupWriteError?>(null) }
    val scope = rememberCoroutineScope()
    val pickedNames = picked.map { p -> bots.firstOrNull { it.profile == p }?.name ?: p }
    val placeholder = if (pickedNames.isEmpty()) "Group name" else pickedNames.joinToString(", ")
    val valid = picked.size in HostedRoomLog.MIN_MEMBERS..HostedRoomLog.MAX_MEMBERS && model.connection != null

    fun save() {
        val groups = model.groups ?: return
        val members = picked.map { GroupMember(it) }
        busy = true
        scope.launch {
            try {
                if (editing != null) { groups.updateMembers(editing.key, members); onDone(editing.key) }
                else onDone(groups.create(name.trim().ifEmpty { placeholder }, members))
            } catch (e: GroupWriteError) {
                failure = e
            } finally { busy = false }
        }
    }

    HQSheet(onDismissRequest = { if (!busy) onDone(null) }) {
        Column(Modifier.fillMaxWidth().fillMaxSize().imePadding()) {
            SheetBar(
                if (editing == null) "New Group Chat" else editing.name, "Cancel", { if (!busy) onDone(null) },
                if (busy) (if (editing == null) "Creating…" else "Saving…") else (if (editing == null) "Create" else "Save"), !busy && valid, ::save,
            )
            LazyColumn(Modifier.fillMaxSize()) {
                if (editing == null) item("name") {
                    DividedGroup(null, null) { FieldRow(name, { name = it }, placeholder) }
                }
                item("bots") {
                    val footer = when {
                        picked.size >= HostedRoomLog.MAX_MEMBERS -> "A group chat can have up to ${HostedRoomLog.MAX_MEMBERS} bots."
                        editing != null -> "Pick 2–6 bots for “${editing.name}”. The group chat and its history stay as they are."
                        else -> "Pick 2–6 bots to talk together."
                    }
                    DividedGroup("Bots", footer, dividerStart = 70.dp) {
                        if (bots.isEmpty()) Text("No bots yet.", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
                        bots.forEach { bot ->
                            val on = bot.profile in picked
                            val canAdd = on || picked.size < HostedRoomLog.MAX_MEMBERS
                            Row(
                                Modifier.fillMaxWidth().tap(enabled = canAdd && !busy) { if (on) picked.remove(bot.profile) else picked.add(bot.profile) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HeadView(Head.forBot(bot), 38.dp, profile = bot.profile)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(bot.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    bot.role?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                                HQCheckCircle(on, enabled = canAdd)
                            }
                        }
                    }
                }
            }
        }
    }
    failure?.let { f -> FailureAlert(f.title, f.reason, onRetry = { save() }) { failure = null } }
}

/** Delete Group Chat's confirmation (iOS `GroupActions.confirmDelete`). */
@Composable
fun DeleteGroupAlert(name: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete “$name”?") },
        text = { Text(DELETE_MESSAGE) },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { HQAlertButton(onClick = { onDismiss(); onDelete() }) { Text("Delete", color = HQColors.red) } },
    )
}

const val DELETE_MESSAGE = "The group chat and its messages are removed. The bots and their own chats are kept. This can’t be undone."

/**
 * Group Info (iOS `GroupInfoSheet`, the hosted subset): the room's name (renamed on the gateway), its bots, Change
 * Bots…, Activity, and Delete Group Chat.
 */
@Composable
fun GroupInfoSheet(model: AppModel, key: String, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val rooms = model.groups?.rooms?.collectAsState()?.value.orEmpty()
    val room = rooms[key]
    if (room == null) { androidx.compose.runtime.LaunchedEffect(Unit) { onDismiss() }; return }
    val labels = groupLabels(model)
    var name by remember(key) { mutableStateOf(room.name) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<GroupWriteError?>(null) }
    var changeBots by remember { mutableStateOf(false) }
    var activity by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val online = model.connection != null
    val renamed = name.trim().isNotEmpty() && name.trim() != room.name

    fun rename() {
        val groups = model.groups ?: return
        busy = true
        scope.launch {
            try { groups.rename(key, name.trim()); onDismiss() } catch (e: GroupWriteError) { failure = e } finally { busy = false }
        }
    }

    fun delete() {
        val groups = model.groups ?: return
        busy = true
        scope.launch {
            try { groups.disband(key); onDeleted() } catch (e: GroupWriteError) { failure = e } finally { busy = false }
        }
    }

    HQSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth().fillMaxSize().imePadding()) {
            SheetBar("Group Info", "Close", { if (!busy) onDismiss() }, if (renamed) "Save" else null, renamed && !busy && online, ::rename)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
                item("head") {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        GroupAvatar(model, room, 72.dp)
                        Spacer(Modifier.heightIn(min = 6.dp))
                        Text(GroupWords.bots(room.members.size), style = HQType.subheadline, color = HQColors.label2)
                    }
                }
                item("name") { DividedGroup("Name", null) { FieldRow(name, { name = it }, "Group name", enabled = online && !busy) } }
                item("members") {
                    DividedGroup("Bots", if (room.running) "Bots can be changed once this round finishes." else null, dividerStart = 70.dp) {
                        room.members.forEach { m ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                HeadView(memberHead(model, m.profile), 38.dp, profile = m.profile)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(labels[m.profile] ?: m.displayName ?: m.profile, style = HQType.body, color = HQColors.label, maxLines = 1)
                                    Text("@" + HostedRoomLog.handle(m.profile, m.handle) + if (m.peer) " · another computer" else "",
                                        style = HQType.footnote, color = HQColors.label2, maxLines = 1)
                                }
                                if (room.running && room.turn == m.profile) Text("Replying…", style = HQType.footnote, color = HQColors.tint)
                            }
                        }
                        ActionRow("Change Bots…", Icons.Outlined.GroupAdd, enabled = online && !room.running && !busy) { changeBots = true }
                    }
                }
                item("activity") { DividedGroup(null, null) { ActionRow("Activity", Icons.Outlined.History) { activity = true } } }
                item("delete") {
                    DividedGroup(null, null) {
                        Text(
                            "Delete Group Chat", style = HQType.body, color = if (online && !busy) HQColors.red else HQColors.label3,
                            modifier = Modifier.fillMaxWidth().tap(enabled = online && !busy) { confirmDelete = true }.padding(16.dp),
                        )
                    }
                }
            }
        }
    }
    if (changeBots) GroupBotsSheet(model, editingKey = key) { changeBots = false }
    if (activity) GroupActivitySheet(model, key) { activity = false }
    if (confirmDelete) DeleteGroupAlert(room.name, ::delete) { confirmDelete = false }
    failure?.let { f -> FailureAlert(f.title, f.reason, onRetry = null) { failure = null } }
}

@Composable
private fun ActionRow(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = if (enabled) HQColors.tint else HQColors.label3, modifier = Modifier.width(24.dp))
        Text(title, style = HQType.body, color = if (enabled) HQColors.tintText else HQColors.label3)
    }
}

/** The room's Activity page (iOS's Activity): who replied, passed, failed, and your stops, newest first. */
@Composable
fun GroupActivitySheet(model: AppModel, key: String, onDismiss: () -> Unit) {
    val room = model.groups?.rooms?.collectAsState()?.value?.get(key)
    val labels = groupLabels(model)
    HQSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().fillMaxSize()) {
            SheetBar("Activity", "Done", onDismiss, null, false) {}
            val lines = room?.activity.orEmpty().asReversed()
            if (lines.isEmpty()) Text("Nothing yet.", style = HQType.body, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(32.dp))
            else LazyColumn(Modifier.fillMaxSize()) {
                items(lines) { e ->
                    val (text, red) = GroupWords.activity(e, labels[e.member] ?: e.member)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(text, style = HQType.subheadline, color = if (red) HQColors.red else HQColors.label, modifier = Modifier.weight(1f))
                        Text(net.sitekings.hermeshq.model.RosterRules.listTime(e.at), style = HQType.footnote, color = HQColors.label2,
                            modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}
