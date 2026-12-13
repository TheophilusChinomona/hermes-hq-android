package net.sitekings.hermeshq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.AppModel
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import net.sitekings.hermeshq.ui.kit.GlassActions
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import net.sitekings.hermeshq.ui.kit.SectionHeader
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.menus.SessionRowMenu
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.model.SessionRow
import java.text.Normalizer

private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/** The search field iOS drops under the large title: a grey rounded well with a magnifier. */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit, hint: String, autoFocus: Boolean = false) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { if (autoFocus) runCatching { focus.requestFocus() } }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(40.dp).clip(RoundedCornerShape(12.dp))
            .background(HQColors.fill3).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(hint, style = HQType.body, color = HQColors.label3)
            BasicTextField(
                query, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (query.isNotEmpty()) Icon(
            Icons.Rounded.Cancel, "Clear", tint = HQColors.label3,
            modifier = Modifier.size(20.dp).clip(CircleShape).clickable { onChange("") },
        )
    }
}

/** Bots › Filter (upstream `BotsBar`): Activity, Group By and Pinned Bots, kept on this device. */
private enum class BotActivity(val wire: String, val title: String) { ALL("all", "Any Time"), ACTIVE("active", "Active Now"), RECENT("recent", "Recently Active"), OLDER("older", "Older") }
private enum class BotGroupBy(val wire: String, val title: String) { SECTIONS("sections", "Sections"), NONE("none", "None") }
private enum class PinnedLook(val wire: String, val title: String, val subtitle: String) {
    FACES("faces", "Faces", "Faces and names at the top"), ROWS("rows", "Rows", "Rows at the top, like the others")
}
private const val RECENT_WINDOW_S = 7 * 24 * 3600.0

/**
 * The Bots list (spec 02 §4, §7; upstream `BotsViewController`): the glass capsule (Filter, Search, +); pinned bots as
 * faces (or rows) on top; the rest by newest Bot Chat, in their sections; each bot's chats under its row when Chats
 * Under Bots says so; hidden bots at the bottom behind Show N Hidden Bots. A long press opens the bot's menu.
 */
@Composable
fun BotsScreen(
    model: AppModel, workingProfiles: Set<String>, onOpen: (Bot) -> Unit, onNewChat: (storedId: String, profile: String) -> Unit,
    onOpenChat: (SessionRow) -> Unit = {}, onTalk: (Bot) -> Unit = {}, onMemo: (Bot) -> Unit = {}, onViewSessions: (Bot) -> Unit = {},
    onOpenRoom: (String) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { context.getSharedPreferences("bots-list", android.content.Context.MODE_PRIVATE) }
    val roster by model.roster.collectAsState()
    val unread by model.unreadBots.collectAsState()
    val sessions by model.sessions.collectAsState()
    val chatsPrefs = remember { net.sitekings.hermeshq.actions.BotChatsPrefs.get(context) }
    val chatsAll by chatsPrefs.all.collectAsState()
    val chatsOwn by chatsPrefs.own.collectAsState()
    val looks = remember { net.sitekings.hermeshq.settings.AppearancePrefs.get(context) }
    val density by looks.density.collectAsState()
    val lineStyle by looks.chatsUnderStyle.collectAsState()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    var plusOpen by remember { mutableStateOf(false) }
    var newBot by remember { mutableStateOf(false) }
    // [groups] The gateway's group chats, under the bots (iOS's Group Chats block).
    val hostedRooms = model.groups?.rooms?.collectAsState()?.value.orEmpty()
    var newGroup by remember { mutableStateOf(false) }
    var roomInfo by remember { mutableStateOf<String?>(null) }
    var roomDelete by remember { mutableStateOf<net.sitekings.hermeshq.groups.HostedRoom?>(null) }
    var activity by remember { mutableStateOf(BotActivity.entries.firstOrNull { it.wire == store.getString("activity", null) } ?: BotActivity.ALL) }
    var groupBy by remember { mutableStateOf(BotGroupBy.entries.firstOrNull { it.wire == store.getString("groupBy", null) } ?: BotGroupBy.SECTIONS) }
    var pinnedLook by remember { mutableStateOf(PinnedLook.entries.firstOrNull { it.wire == store.getString("pinnedLook", null) } ?: PinnedLook.FACES) }
    val working = workingProfiles + sessions.rows.filter { it.isActive && !it.archived }.map { it.profile }
    val actions = net.sitekings.hermeshq.ui.menus.BotRowActions(onNewChat, onTalk, onMemo, onViewSessions)
    val now = System.currentTimeMillis() / 1000.0
    fun matches(b: Bot) = when (activity) {
        BotActivity.ALL -> true
        BotActivity.ACTIVE -> b.profile in working
        BotActivity.RECENT, BotActivity.OLDER -> {
            val recent = b.canonical?.lastActive?.let { now - it <= RECENT_WINDOW_S } ?: false
            if (activity == BotActivity.RECENT) recent else !recent
        }
    }

    val sorted = remember(roster.bots) { RosterRules.sorted(roster.bots) }
    val q = fold(query.trim().removePrefix("@"))
    val filtered = (if (q.isEmpty()) sorted else sorted.filter { b ->
        listOf(b.name, b.profile, b.handle, b.role ?: "", RosterRules.rowPreview(b.canonical?.preview)).any { fold(it).contains(q) }
    }).filter(::matches)
    val (hidden, visible) = filtered.partition { it.meta.hidden }
    val (pinned, rest) = if (q.isEmpty()) visible.partition { it.meta.pinned } else emptyList<Bot>() to visible
    val sections = if (groupBy == BotGroupBy.SECTIONS) rest.groupBy { it.meta.sectionName?.takeIf { n -> n.isNotBlank() } } else mapOf(null to rest)
    val hiddenCount = roster.bots.count { it.meta.hidden }
    val roomLabels = roster.bots.associate { it.profile to it.name }
    val rooms = net.sitekings.hermeshq.ui.groups.sortedRooms(hostedRooms.values).filter { r ->
        net.sitekings.hermeshq.ui.groups.roomMatches(r, roomLabels, q) && when (activity) {
            BotActivity.ALL -> true
            BotActivity.ACTIVE -> r.running
            BotActivity.RECENT, BotActivity.OLDER -> {
                val recent = r.lastAt > 0 && now - r.lastAt / 1000.0 <= RECENT_WINDOW_S
                if (activity == BotActivity.RECENT) recent else !recent
            }
        }
    }

    @Composable
    fun botBlock(bot: Bot, isHidden: Boolean = false) {
        net.sitekings.hermeshq.ui.menus.BotRowMenu(model, bot, bot.profile in unread, actions) { menu ->
            BotRow(bot, unread = !isHidden && bot.profile in unread, working = !isHidden && bot.profile in working, density = density, onClick = { onOpen(bot) }, onLongClick = menu)
        }
        if (!isHidden) {
            val (under, more) = net.sitekings.hermeshq.actions.BotChatsUnder.pick(sessions.rows, bot.profile, chatsOwn[bot.profile] ?: chatsAll)
            val tint = botLineTint(Head.forBot(bot))
            under.forEachIndexed { i, r ->
                BotChatRow(r, showPin = r.pinned && under.size > 1, density = density, style = lineStyle, tint = tint,
                    first = i == 0, last = i == under.lastIndex && more == 0) { onOpenChat(r) }
            }
            if (under.isNotEmpty() && more > 0) BotChatsMoreRow(more, density, lineStyle, tint) { onViewSessions(bot) }
        }
    }

    val botsList = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        LargeTitleHeader("Bots", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(botsList), subtitle = { GatewaySubtitle(model) }) {
            Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    CapsuleButton(Icons.AutoMirrored.Rounded.Sort, "Filter", active = activity != BotActivity.ALL) { filterOpen = true }
                    HQMenu(filterOpen, { filterOpen = false }) {
                        HQSubmenu("Activity", Icons.Rounded.History, value = activity.title) {
                            BotActivity.entries.forEach { a -> HQMenuItem(a.title, checked = a == activity) { filterOpen = false; activity = a; store.edit().putString("activity", a.wire).apply() } }
                        }
                        HQSubmenu("Group By", Icons.Outlined.Layers, value = groupBy.title) {
                            BotGroupBy.entries.forEach { g -> HQMenuItem(g.title, checked = g == groupBy) { filterOpen = false; groupBy = g; store.edit().putString("groupBy", g.wire).apply() } }
                        }
                        HQSubmenu("Pinned Bots", Icons.Outlined.PushPin, value = pinnedLook.title) {
                            PinnedLook.entries.forEach { l -> HQMenuItem(l.title, checked = l == pinnedLook, subtitle = l.subtitle) { filterOpen = false; pinnedLook = l; store.edit().putString("pinnedLook", l.wire).apply() } }
                        }
                        HQSubmenu("Chats Under Bots", Icons.Outlined.Forum, value = chatsAll.summary) {
                            listOf(net.sitekings.hermeshq.actions.BotChatsMode.OFF, net.sitekings.hermeshq.actions.BotChatsMode.ACTIVE, net.sitekings.hermeshq.actions.BotChatsMode.PINNED).forEach { m ->
                                HQMenuItem(m.title, checked = chatsAll.mode == m, subtitle = m.detail) { filterOpen = false; chatsPrefs.setAll(net.sitekings.hermeshq.actions.BotChatsChoice(m, chatsAll.count)) }
                            }
                            HQMenuDivider()
                            net.sitekings.hermeshq.actions.BotChatsChoice.COUNTS.forEach { n ->
                                HQMenuItem("Pinned + $n Recent", checked = chatsAll.mode == net.sitekings.hermeshq.actions.BotChatsMode.RECENT && chatsAll.count == n) {
                                    filterOpen = false; chatsPrefs.setAll(net.sitekings.hermeshq.actions.BotChatsChoice(net.sitekings.hermeshq.actions.BotChatsMode.RECENT, n))
                                }
                            }
                        }
                        if (hiddenCount > 0 || activity != BotActivity.ALL) HQMenuDivider()
                        if (hiddenCount > 0) HQMenuItem("Show $hiddenCount Hidden ${if (hiddenCount == 1) "Bot" else "Bots"}", Icons.Outlined.Visibility, checked = showHidden) {
                            filterOpen = false; showHidden = !showHidden
                        }
                        if (activity != BotActivity.ALL) HQMenuItem("Clear Filters", Icons.Rounded.Close) {
                            filterOpen = false; activity = BotActivity.ALL; store.edit().remove("activity").apply()
                        }
                    }
                }
                CapsuleButton(Icons.Rounded.Search, "Search") { searching = !searching; if (!searching) query = "" }
                Box {
                    CapsuleButton(Icons.Rounded.Add, "New") { plusOpen = true }
                    HQMenu(plusOpen, { plusOpen = false }) {
                        HQMenuItem("New Bot", Icons.Rounded.Add) { plusOpen = false; newBot = true }
                        // [groups] iOS `GroupActions.newGroupDisabledReason`: online, and at least two bots shown.
                        val groupBlock = when {
                            model.connection == null || model.groups == null -> "Your gateway is offline"
                            roster.bots.count { !it.meta.hidden } < 2 -> "Needs at least 2 bots"
                            else -> null
                        }
                        HQMenuItem("New Group Chat", Icons.Outlined.Forum, enabled = groupBlock == null, subtitle = groupBlock) { plusOpen = false; newGroup = true }
                    }
                }
            }
        }
        if (searching) SearchField(query, { query = it }, "Search bots", autoFocus = true)
        when {
            roster.loading && roster.bots.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
            roster.bots.isEmpty() && roster.error != null -> ErrorState(roster.error!!) { model.refreshRoster() }
            roster.bots.isEmpty() -> EmptyState("No Bots Yet", "Create a Hermes profile on your computer and it shows up here.")
            else -> LazyColumn(Modifier.fillMaxSize(), state = botsList, contentPadding = PaddingValues(bottom = TabBarClearance)) {
                if (roster.error != null) item { StaleCard(roster.error!!) { model.refreshRoster() } }
                if (pinned.isNotEmpty() && pinnedLook == PinnedLook.FACES) item("pinned") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(pinned, key = { "pin-" + it.profile }) { bot ->
                            net.sitekings.hermeshq.ui.menus.BotRowMenu(model, bot, bot.profile in unread, actions) { menu ->
                                PinnedHead(bot, bot.profile in unread, bot.profile in working, density, menu) { onOpen(bot) }
                            }
                        }
                    }
                }
                if (pinned.isNotEmpty() && pinnedLook == PinnedLook.ROWS) {
                    item("s-pinned") { SectionHeader("Pinned") }
                    pinned.forEach { bot -> item("pr-" + bot.profile) { Column { botBlock(bot) } } }
                }
                sections.forEach { (name, list) ->
                    if (name != null || sections.size > 1) item("s-$name") { SectionHeader(name ?: "Unassigned") }
                    list.forEach { bot -> item(bot.profile) { Column { botBlock(bot) } } }
                }
                if (rooms.isNotEmpty()) {
                    item("s-rooms") { SectionHeader("Group Chats", trailing = "${rooms.size}") }
                    rooms.forEach { r ->
                        item("room-" + r.key) {
                            net.sitekings.hermeshq.ui.groups.GroupRow(
                                model, r, roomLabels, compact = density == net.sitekings.hermeshq.settings.ListDensity.COMPACT,
                                onOpen = { onOpenRoom(r.key) }, onInfo = { roomInfo = r.key }, onDelete = { roomDelete = r },
                            )
                        }
                    }
                }
                if (hidden.isNotEmpty()) {
                    item("hidden") { SectionHeader("Hidden", folded = !showHidden, trailing = "${hidden.size}") { showHidden = !showHidden } }
                    if (showHidden) hidden.forEach { bot -> item("h-" + bot.profile) { Column { botBlock(bot, isHidden = true) } } }
                }
                if (filtered.isEmpty() && rooms.isEmpty()) item("none") {
                    Text(if (q.isNotEmpty()) "No Results for “${query.trim()}”" else "No bots match this filter.", style = HQType.subheadline, color = HQColors.label2,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                }
            }
        }
    }
    if (newBot) NewBotSheet(model) { newBot = false }
    if (newGroup) net.sitekings.hermeshq.ui.groups.GroupBotsSheet(model) { key -> newGroup = false; key?.let(onOpenRoom) }
    roomInfo?.let { key -> net.sitekings.hermeshq.ui.groups.GroupInfoSheet(model, key, onDismiss = { roomInfo = null }, onDeleted = { roomInfo = null }) }
    roomDelete?.let { r ->
        val ui = net.sitekings.hermeshq.ui.menus.LocalActionUi.current
        net.sitekings.hermeshq.ui.groups.DeleteGroupAlert(r.name, onDelete = { ui.run("Couldn’t Delete ${r.name}") { model.groups?.disband(r.key) } }) { roomDelete = null }
    }
}

/** One 44 pt button inside the header's glass capsule; `active` tints it (a filter is on). */
@Composable
private fun CapsuleButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, active: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).tap(onClick = onClick), Alignment.Center) {
        Icon(icon, description, tint = if (active) HQColors.tint else HQColors.label, modifier = Modifier.size(23.dp))
    }
}

/** Bots › + › New Bot: the gateway's New Profile sheet, as More › Bot Profiles offers it. */
@Composable
private fun NewBotSheet(model: AppModel, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val controller = remember(model.connection) {
        net.sitekings.hermeshq.profiles.ProfilesController.forModel(model, scope, java.io.File(context.cacheDir, "profile-upload"))
    }
    if (controller == null) { LaunchedEffect(Unit) { onDismiss() }; return }
    val state by controller.state.collectAsState()
    LaunchedEffect(controller) { controller.load() }
    net.sitekings.hermeshq.ui.profiles.NewProfileSheet(
        state.profiles, state.list.takenNames, onCreate = { controller.create(it) },
        onCreated = { onDismiss(); model.refreshRoster() }, onDismiss = onDismiss, title = "New Bot",
    )
}

/** [chats-under] One of a bot's chats under its row (upstream `BotChatRowView`): beside the bot's line, its title and time. */
@Composable
internal fun BotChatRow(
    r: SessionRow, showPin: Boolean, density: net.sitekings.hermeshq.settings.ListDensity, style: net.sitekings.hermeshq.settings.BotChatsStyle,
    tint: androidx.compose.ui.graphics.Color, first: Boolean, last: Boolean, onClick: () -> Unit,
) {
    val m = BotRowMetrics(density)
    val status = when {
        r.isActive -> ChatNodeStatus.WORKING
        r.unread -> ChatNodeStatus.UNREAD
        else -> ChatNodeStatus.QUIET
    }
    Box(Modifier.fillMaxWidth().tap(onClick = onClick)) {
        BotChatsLine(style, tint, m.lineX, first, last, Modifier.matchParentSize(), status = status, orange = HQColors.orange)
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = m.chatRow).padding(start = m.lineX + BotChatsMetrics.TEXT_GAP, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showPin) { Icon(Icons.Outlined.PushPin, "Pinned", tint = HQColors.label2, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                val type = if (density == net.sitekings.hermeshq.settings.ListDensity.COMPACT) HQType.subheadline else HQType.callout
                Text(r.displayTitle, style = type.copy(fontWeight = if (r.unread) FontWeight.SemiBold else FontWeight.Normal), color = HQColors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (r.unread) { Spacer(Modifier.width(6.dp)); Box(Modifier.size(8.dp).clip(CircleShape).background(HQColors.tint)) }
                Text(RosterRules.listTime((r.sortTime * 1000).toLong()), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 8.dp))
            }
            if (style == net.sitekings.hermeshq.settings.BotChatsStyle.DIVIDERS && !last) androidx.compose.material3.HorizontalDivider(
                Modifier.padding(start = m.lineX + BotChatsMetrics.TEXT_GAP), thickness = 0.5.dp, color = HQColors.separator,
            )
            if (last) Spacer(Modifier.height(BotChatsMetrics.TAIL))
        }
    }
}

/** "N more": the rest of the bot's chats, the line's tail beside it. */
@Composable
internal fun BotChatsMoreRow(
    count: Int, density: net.sitekings.hermeshq.settings.ListDensity, style: net.sitekings.hermeshq.settings.BotChatsStyle,
    tint: androidx.compose.ui.graphics.Color, onClick: () -> Unit,
) {
    val m = BotRowMetrics(density)
    Box(Modifier.fillMaxWidth().tap(onClick = onClick)) {
        BotChatsLine(style, tint, m.lineX, first = false, last = true, modifier = Modifier.matchParentSize(), more = true)
        Column {
            Box(Modifier.fillMaxWidth().heightIn(min = m.chatRow).padding(start = m.lineX + BotChatsMetrics.TEXT_GAP), Alignment.CenterStart) {
                Text("$count more", style = HQType.subheadline, color = HQColors.tintText)
            }
            Spacer(Modifier.height(BotChatsMetrics.TAIL))
        }
    }
}

/** A bot's line in its face's colour (ink and paper as the label's grey). */
@Composable
internal fun botLineTint(head: Head): androidx.compose.ui.graphics.Color =
    Head.FILL[head.color]?.takeIf { head.color != "paper" }?.let { androidx.compose.ui.graphics.Color(it) } ?: HQColors.label2

/**
 * [density] A bot row's measures at a density (upstream `BotRowMetrics`, `Density.ios`): the face, the row's padding and
 * height, and the chat rows under it, whose line runs down the face column's middle.
 */
internal class BotRowMetrics(val density: net.sitekings.hermeshq.settings.ListDensity) {
    private fun d(standard: Float, compact: Float) = density.pick(standard, compact).dp
    val leading = 18.dp
    val face = d(46f, 34f)
    val gap = d(12f, 10f)
    val padV = d(8f, 5f)
    val minHeight = d(66f, 46f)
    val pinnedFace = d(56f, 44f)
    val chatRow = d(34f, 28f)
    val lineX get() = leading + face / 2
}

@Composable
private fun PinnedHead(bot: Bot, unread: Boolean, working: Boolean, density: net.sitekings.hermeshq.settings.ListDensity, onLongClick: () -> Unit, onClick: () -> Unit) {
    val m = BotRowMetrics(density)
    val head = Head.forBot(bot)
    Column(
        Modifier.width(m.pinnedFace + 18.dp).clip(RoundedCornerShape(16.dp)).combinedTap(onClick, onLongClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Box(Modifier.workingArc(working, workingFaceShape(HeadGeometry.isRound(head), m.pinnedFace)).padding(WorkingArc.FACE_OUTSET)) {
                HeadView(head, m.pinnedFace, working = working, profile = bot.profile)
            }
            if (unread || working) Box(
                Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(2.dp)
                    .clip(CircleShape).background(HQColors.tint),
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(bot.name, style = HQType.caption1.copy(fontWeight = FontWeight.Medium), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A bot's row (iOS `BotRowViews`): 46 pt face, the name and time, two lines of the Bot Chat's newest message. */
@Composable
private fun BotRow(bot: Bot, unread: Boolean, working: Boolean, density: net.sitekings.hermeshq.settings.ListDensity, onClick: () -> Unit, onLongClick: () -> Unit) {
    val m = BotRowMetrics(density)
    val compact = density == net.sitekings.hermeshq.settings.ListDensity.COMPACT
    val c = bot.canonical?.takeIf { it.holdsMessages }
    val preview = RosterRules.rowPreview(c?.preview).ifEmpty { bot.role?.takeIf { it.isNotBlank() } ?: "No messages yet" }
    val time = if (c != null) RosterRules.listTime(((c.lastActive ?: 0.0) * 1000).toLong()) else ""
    Row(
        Modifier.fillMaxWidth().workingArc(working, RoundedCornerShape(WorkingArc.ROW_CORNER), WorkingArc.ROW_INSET_H, WorkingArc.ROW_INSET_V)
            .clip(RoundedCornerShape(22.dp)).combinedTap(onClick, onLongClick).heightIn(min = m.minHeight).padding(horizontal = m.leading, vertical = m.padV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            HeadView(Head.forBot(bot), m.face, working = working, profile = bot.profile)
            if (unread) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).size(13.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background).padding(2.dp).clip(CircleShape).background(HQColors.tint),
            )
        }
        Spacer(Modifier.width(m.gap))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(bot.name, style = if (compact) HQType.callout.copy(fontWeight = FontWeight.SemiBold) else HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (time.isNotEmpty()) Text(time, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 6.dp))
            }
            Text(
                if (working) "Working…" else preview, style = if (compact) HQType.footnote else HQType.subheadline,
                color = if (working) HQColors.tint else HQColors.label2, maxLines = if (compact || working) 1 else 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The Sessions tab (docs/spec/3x-sessions.md): Filter & Sort, projects, search and Chat Info, in ui/sessions/SessionsTab.kt. */
@Composable
fun SessionsScreen(model: AppModel, onOpen: (SessionRow) -> Unit) {
    net.sitekings.hermeshq.ui.sessions.SessionsTab(model, onOpen)
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(message, style = HQType.body, color = HQColors.label2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        Button(onClick = onRetry, shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) { Text("Try Again", style = HQType.body) }
    }
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body.isNotEmpty()) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun StaleCard(message: String, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onRetry).padding(12.dp),
    ) {
        Text("Can’t refresh bots. $message Tap to try again.", fontSize = 14.sp)
    }
}
