package net.sitekings.hermeshq.ui.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.groups.GroupWords
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap

/** Display names by profile: the roster's bot names (iOS `GroupStore.labels`). */
fun groupLabels(model: AppModel): Map<String, String> = model.roster.value.bots.associate { it.profile to it.name }

/** A member's face: its bot's head, else the default head for the profile. */
fun memberHead(model: AppModel, profile: String): Head = model.botFor(profile)?.let { Head.forBot(it) } ?: Head.default(profile)

/**
 * A room's picture (iOS `GroupAvatarView`): up to three member faces overlapped in a circle the row's face size.
 * [heads]: [all-gateways] another gateway's room draws its members from that gateway's own roster (no photo looked up
 * by profile here).
 */
@Composable
fun GroupAvatar(model: AppModel, room: HostedRoom, size: Dp, heads: ((String) -> Head)? = null) {
    @Composable
    fun face(profile: String, side: Dp) =
        if (heads != null) HeadView(heads(profile), side) else HeadView(memberHead(model, profile), side, profile = profile)
    val faces = room.members.take(3)
    Box(Modifier.size(size).semantics { contentDescription = "${room.name} group" }) {
        when (faces.size) {
            0 -> Box(Modifier.size(size).clip(CircleShape).background(HQColors.fill3))
            1 -> face(faces[0].profile, size)
            else -> {
                val small = size * 0.62f
                faces.forEachIndexed { i, m ->
                    val at = when (i) {
                        0 -> Modifier.align(Alignment.TopStart)
                        1 -> Modifier.align(Alignment.BottomEnd)
                        else -> Modifier.align(Alignment.BottomStart).offset(y = (-2).dp)
                    }
                    Box(at.size(small).clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(1.5.dp)) {
                        face(m.profile, small - 3.dp)
                    }
                }
            }
        }
    }
}

/**
 * A room's row in the Bots list (iOS `GroupRowView`): the members' faces, the name and time, and the second line
 * (who is replying, waiting on you, or the newest message). A long press opens its menu.
 */
@Composable
fun GroupRow(
    model: AppModel, room: HostedRoom, labels: Map<String, String>, compact: Boolean,
    onOpen: () -> Unit, onInfo: () -> Unit, onDelete: () -> Unit,
    /** [all-gateways] Another gateway's room: its own members' heads, its name with the gateway, and no menu (a tap switches first). */
    heads: ((String) -> Head)? = null, name: String = room.name,
) {
    var menu by remember { mutableStateOf(false) }
    val line = GroupWords.secondLine(room, labels)
    val face = if (compact) 34.dp else 46.dp
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).combinedTap(onOpen) { if (heads == null) menu = true else onOpen() }
                .heightIn(min = if (compact) 46.dp else 66.dp).padding(horizontal = 18.dp, vertical = if (compact) 5.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                GroupAvatar(model, room, face, heads)
                if (room.unread) Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).size(13.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background).padding(2.dp).clip(CircleShape).background(HQColors.tint),
                )
            }
            Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = if (compact) HQType.callout.copy(fontWeight = FontWeight.SemiBold) else HQType.headline, color = HQColors.label,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    val time = RosterRules.listTime(room.lastAt)
                    if (time.isNotEmpty()) Text(time, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 6.dp))
                }
                Text(
                    line.text, style = if (compact) HQType.footnote else HQType.subheadline,
                    color = when (line.tone) { GroupWords.Tone.TINT -> HQColors.tint; GroupWords.Tone.ORANGE -> HQColors.orange; else -> HQColors.label2 },
                    maxLines = if (compact || line.tone != GroupWords.Tone.SECONDARY) 1 else 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HQMenu(menu, { menu = false }, title = room.name) {
            HQMenuItem("Group Info", Icons.Outlined.Info) { menu = false; onInfo() }
            HQMenuItem(if (room.unread) "Mark as Read" else "Mark as Unread", if (room.unread) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread) {
                menu = false; model.groups?.setUnread(room.key, !room.unread)
            }
            HQMenuDivider()
            HQMenuItem("Delete Group Chat", Icons.Outlined.Delete, destructive = true, enabled = model.connection != null) { menu = false; onDelete() }
        }
    }
}

/** The rooms in list order: newest message first, names breaking ties (iOS `GroupList.sorted` without a user order). */
fun sortedRooms(rooms: Collection<HostedRoom>): List<HostedRoom> =
    rooms.sortedWith(compareByDescending<HostedRoom> { it.lastAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/** Search: the room's name and its members' names. */
fun roomMatches(room: HostedRoom, labels: Map<String, String>, query: String): Boolean {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val hay = (listOf(room.name) + GroupWords.names(room, labels)).joinToString(" ").lowercase()
    return words.all { hay.contains(it) }
}
