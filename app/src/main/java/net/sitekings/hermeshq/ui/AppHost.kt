package net.sitekings.hermeshq.ui
import net.sitekings.hermeshq.sessions.sessionsCenter
import net.sitekings.hermeshq.ui.notices.SystemNotices
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import net.sitekings.hermeshq.ui.kit.LocalAwayPillHeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import net.sitekings.hermeshq.actions.ChatRef
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.ui.menus.ActionHost
import net.sitekings.hermeshq.ui.menus.ChatMoreMenu
import net.sitekings.hermeshq.ui.menus.LocalBotName
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.ui.kit.FloatingTabBar
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.TabItem
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ViewKanban
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Pending
import androidx.compose.material.icons.filled.SmartToy

private data class ChatRoute(val storedId: String, val profile: String, val title: String, val botChat: Boolean = false)

/** Phase switch, three tabs, and a chat pushed on top. */
@Composable
fun AppHost(model: AppModel) {
    // [live words] The signed-in gateway's bot names are written as spelled when they're heard.
    remember(model) { net.sitekings.hermeshq.voice.LiveWordsVocabulary.botNames = { model.roster.value.bots.map { it.name } } }
    val phase by model.phase.collectAsState()
    when (val p = phase) {
        AppModel.Phase.Launching -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
        is AppModel.Phase.SignedOut -> {
            val accounts by model.accounts.collectAsState()
            val other = accounts.firstOrNull { it.signedIn && it.key != p.prefill?.key }
            Box(Modifier.fillMaxSize()) {
                // [onboarding] A first run opens on the welcome; anyone else on the form, as before.
                net.sitekings.hermeshq.ui.onboarding.FirstRunRoot(model, p.prefill?.url, p.reason) { back ->
                    Box(Modifier.fillMaxSize()) {
                        SignInScreen(model, p.prefill, p.reason, onCancel = other?.let { { model.switchTo(it) } })
                        back?.let { net.sitekings.hermeshq.ui.onboarding.BackCircle(it, Modifier.statusBarsPadding().padding(16.dp)) }
                    }
                }
                net.sitekings.hermeshq.cloud.GatewaySheetHost(model) // [cloud]
            }
        }
        is AppModel.Phase.Offline -> ErrorState(p.reason) { model.retryLaunch() }
        is AppModel.Phase.SignedIn -> ActionHost {
            Box(Modifier.fillMaxSize()) {
                SignedIn(model); SystemNotices(model); net.sitekings.hermeshq.cloud.GatewaySheetHost(model) // [system] [cloud]
                LaunchedEffect(Unit) { net.sitekings.hermeshq.onboarding.FirstRun.signedIn() } // [onboarding]
                net.sitekings.hermeshq.ui.onboarding.FirstRunArrival(model)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignedIn(model: AppModel) {
    net.sitekings.hermeshq.ui.voice.VoiceAppHooks(model) // [voice]
    val voiceSlots = net.sitekings.hermeshq.ui.voice.rememberVoiceChatSlots() // [voice]
    val context = androidx.compose.ui.platform.LocalContext.current
    // [settings] Settings › Appearance › Tabs: the bar's order for this account, and Reopen Last Chat on Launch.
    val hqPrefs = net.sitekings.hermeshq.settings.AppPrefs.get(androidx.compose.ui.platform.LocalContext.current)
    val accountKey = (model.phase.collectAsState().value as? AppModel.Phase.SignedIn)?.account?.key
    val tabBump by hqPrefs.tabOrderChanged.collectAsState()
    val tabOrder = remember(accountKey, tabBump) { net.sitekings.hermeshq.settings.TabOrder.order(hqPrefs, accountKey) }
    var tab by remember { mutableStateOf(tabOrder.first().ordinal) }
    val stack = remember {
        mutableStateListOf<ChatRoute>().also { list ->
            val launch = net.sitekings.hermeshq.settings.LaunchChat
            if (!launch.consumed && accountKey != null) {
                launch.consumed = true
                // [restore] The run before ended with this chat on screen: the lists show instead (it may crash again).
                if (hqPrefs.takeLaunchCrash(accountKey)) net.sitekings.hermeshq.diagnostics.AppLog.note("restore", "the last run ended with a chat on screen: it is not reopened")
                else if (hqPrefs.resumeLastChat(accountKey)) launch.parse(hqPrefs.lastChat(accountKey))?.let { list.add(ChatRoute(it.id, it.profile, it.title, it.botChat)) }
            }
        }
    }
    LaunchedEffect(stack.lastOrNull(), accountKey) {
        val key = accountKey ?: return@LaunchedEffect
        val last = stack.lastOrNull()
        hqPrefs.setLastChat(key, last?.let { net.sitekings.hermeshq.settings.LaunchChat.line(net.sitekings.hermeshq.settings.LaunchChat.Remembered(it.storedId, it.profile, it.title, it.botChat)) }, model.foreground)
    }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    var openError by remember { mutableStateOf<String?>(null) }
    // Titles renamed from the chat's ⋯, by "profile/storedId", until the route is opened again.
    val titles = remember { mutableStateMapOf<String, String>() }

    fun openBot(bot: Bot, voice: net.sitekings.hermeshq.ui.voice.VoiceLaunch.Kind? = null) {
        if (opening) return
        opening = true
        model.markRead(bot)
        scope.launch {
            try {
                val id = model.botChatId(bot)
                // Bots › Talk / Memo: the chat's voice starts once the chat is on screen.
                voice?.let { net.sitekings.hermeshq.ui.voice.VoiceLaunch.request(bot.profile, id, it) }
                stack.add(ChatRoute(id, bot.profile, bot.name, botChat = true))
            } catch (e: Exception) {
                openError = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn't open this chat."
            } finally { opening = false }
        }
    }

    // A tapped alert opens its chat on top of whatever is showing.
    var alertSwitchAsk by remember { mutableStateOf<net.sitekings.hermeshq.notify.ChatTarget?>(null) }
    alertSwitchAsk?.let { t ->
        val work = remember(t) { GatewaySwitchGuard.liveWork() }
        val name = model.accounts.value.firstOrNull { it.key == t.accountKey }?.let { net.sitekings.hermeshq.settings.GatewayNaming.title(it) } ?: "This Gateway"
        if (work == null) LaunchedEffect(t) { alertSwitchAsk = null; model.switchForAlert(t) }
        else net.sitekings.hermeshq.settings.ConfirmDialog(
            "Switch to $name?", work.message, work.action, destructive = true,
            onConfirm = { alertSwitchAsk = null; work.end(); model.switchForAlert(t) }, onDismiss = { alertSwitchAsk = null },
        )
    }
    val pending by model.pendingOpen.collectAsState()
    LaunchedEffect(pending) {
        val t = pending ?: return@LaunchedEffect
        model.pendingOpen.value = null
        // [all-gateways] Another gateway's alert switches to that gateway first; its chat opens once the switch lands.
        when (val step = model.alertRoute(t)) {
            is net.sitekings.hermeshq.gateways.AlertRoute.Step.Open -> {}
            is net.sitekings.hermeshq.gateways.AlertRoute.Step.Switch -> {
                if (GatewaySwitchGuard.liveWork() == null) model.switchForAlert(step.target) else alertSwitchAsk = step.target
                return@LaunchedEffect
            }
            net.sitekings.hermeshq.gateways.AlertRoute.Step.Gone -> { model.linkNotice.value = net.sitekings.hermeshq.gateways.AlertRoute.GONE; return@LaunchedEffect }
        }
        if (stack.lastOrNull()?.let { it.storedId == t.storedId && it.profile == t.profile } != true) {
            stack.add(ChatRoute(t.storedId, t.profile, t.title.ifEmpty { model.ownerName(t.profile) }))
        }
    }

    // [all-gateways] A bot picked on another gateway in the merged list opens once the switch to that gateway has landed
    // (its Bot Chat is looked up on that gateway's own connection, never on the one before).
    val pendingBot by model.pendingBot.collectAsState()
    LaunchedEffect(pendingBot, accountKey) {
        val p = pendingBot ?: return@LaunchedEffect
        if (p.accountKey != accountKey || model.connection?.http?.account?.key != p.accountKey) return@LaunchedEffect
        model.pendingBot.value = null
        val bot = model.botFor(p.profile) ?: kotlinx.coroutines.withTimeoutOrNull(20_000) {
            model.roster.first { r -> r.bots.any { it.profile == p.profile } }
        }?.let { model.botFor(p.profile) }
        if (bot != null && model.connection?.http?.account?.key == p.accountKey) openBot(bot)
    }

    // [groups] A gateway-hosted group chat open over the tabs (its own screen, not a ChatRoute).
    var openRoom by remember { mutableStateOf<String?>(null) }

    // [all-gateways] A group chat picked on another gateway in the merged list opens once the switch has landed and that
    // gateway's own listing names it (never a room with the same key on the gateway before).
    val pendingRoom by model.pendingRoom.collectAsState()
    LaunchedEffect(pendingRoom, accountKey) {
        val p = pendingRoom ?: return@LaunchedEffect
        if (p.accountKey != accountKey || model.connection?.http?.account?.key != p.accountKey) return@LaunchedEffect
        model.pendingRoom.value = null
        val rooms = model.groups ?: return@LaunchedEffect
        val found = rooms.room(p.roomKey) != null || kotlinx.coroutines.withTimeoutOrNull(20_000) { rooms.rooms.first { p.roomKey in it } } != null
        if (found && model.connection?.http?.account?.key == p.accountKey && model.groups === rooms) { stack.clear(); openRoom = p.roomKey }
    }

    val top = stack.lastOrNull()
    BackHandler(enabled = top != null) { stack.removeAt(stack.lastIndex) }
    if (top == null) openRoom?.let { key ->
        BackHandler { openRoom = null }
        net.sitekings.hermeshq.ui.groups.GroupRoomScreen(model, key) { openRoom = null }
        return
    }

    if (top != null) {
        val chat = remember(top) { model.chat(top.storedId, top.profile, top.title) }
        DisposableEffect(top) {
            model.openChatKey = "${top.profile}/${top.storedId}"
            model.markChatRead(top.storedId, top.profile) // [read-sync] every way in reads the chat, not a row's tap alone
            model.notifier.cancel(net.sitekings.hermeshq.notify.ChatTarget(top.storedId, top.profile, top.title, model.connection?.http?.account?.key))
            onDispose {
                model.openChatKey = null
                model.markChatRead(top.storedId, top.profile, leaving = true)
                // [voice] a chat with a conversation running stays open; Talk lets it go when the conversation ends
                if (!net.sitekings.hermeshq.voice.Talk.isLiveFor("${top.profile}/${top.storedId}")) model.leaveChat(top.storedId, top.profile)
            }
        }
        val state by chat.state.collectAsState()
        val center = model.requests
        val requests by (center?.open ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
        val waiting = requests.any { it.sessionId == chat.runtimeId }
        val bot = model.botFor(top.profile)
        val colors = LocalChatColors.current
        val ref = ChatRef(top.profile, top.storedId)
        val shownTitle = titles[ref.key] ?: top.title
        val sheets = remember(top) { net.sitekings.hermeshq.ui.chat.ChatSheets() }
        val head = bot?.let { Head.forBot(it) } ?: Head.default(top.profile)
        val botChat = top.botChat || top.title == BOT_CHAT_TITLE
        val botName = bot?.name ?: "Hermes"
        // [new-chat-project] A project chat names its project under the title, before the model (iPhone's header);
        // other chats name their bot there when the title is the chat's own.
        val sessionsCenter = remember(model) { model.sessionsCenter(context) }
        val projectsByProfile by sessionsCenter.projects.collectAsState()
        val projectSettings by sessionsCenter.settings.collectAsState()
        val sessionRows by model.sessions.collectAsState()
        val chatCwd = state.model.cwd ?: sessionRows.rows.firstOrNull { it.id == top.storedId && it.profile == top.profile }?.cwd
        val projectBadge = if (botChat) null else net.sitekings.hermeshq.sessions.SessionProjects.holder(chatCwd, top.profile, projectsByProfile)
            ?.let { (key, project) ->
                val look = projectSettings.projectLooks[key]
                net.sitekings.hermeshq.ui.chat.ChatProjectBadge(
                    project.label.trim(), emoji = look?.emoji,
                    color = look?.color?.let { net.sitekings.hermeshq.ui.sessions.projectColor(key, it) },
                )
            }
        // [pr-status] A coding chat's pull request: its mark before the title, asked fresh when the chat opens and after each turn.
        val pullRequests by sessionsCenter.pullRequests.collectAsState()
        val chatCoding = !botChat && sessionsCenter.isCoding(chatCwd, top.profile)
        LaunchedEffect(top.storedId, top.profile, chatCoding, state.busy) {
            if (chatCoding && !state.busy) sessionsCenter.refreshPullRequests(listOf(top.profile to top.storedId), force = true)
        }
        val chatPr = if (chatCoding) pullRequests[net.sitekings.hermeshq.sessions.PullRequests.key(top.profile, top.storedId)]?.takeIf { it.drawsMark } else null
        val chatPrCard = net.sitekings.hermeshq.ui.chat.rememberChatPullRequest(sessionsCenter, chat, chatCoding, pullRequests, shownTitle, botName, state.busy)
        val headerTitle = if (botChat) bot?.name ?: shownTitle else shownTitle
        val headerSubtitle = if (projectBadge != null) null else bot?.name?.trim()?.takeIf { it.isNotEmpty() && it != headerTitle.trim() }
        val linkWords = net.sitekings.hermeshq.ui.notices.rememberLinkWords(model) // [offline] "Reconnecting…", then "Offline"
        val activityNotice = if (state.busy) net.sitekings.hermeshq.ui.chat.activityLinkNotice(chat) else null
        val openHere: (String, String) -> Unit = { id, title -> stack.indexOf(top).takeIf { it >= 0 }?.let { stack[it] = ChatRoute(id, top.profile, title) } }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
          CompositionLocalProvider(LocalBotName provides botName, net.sitekings.hermeshq.ui.chat.LocalChatSheets provides sheets,
            net.sitekings.hermeshq.ui.chat.LocalChatSlots provides voiceSlots, net.sitekings.hermeshq.ui.chat.LocalChatPullRequest provides chatPrCard) { // [voice] LocalChatSlots
            net.sitekings.hermeshq.ui.chat.ChatHeader(
                title = headerTitle,
                model = state.model.pill,
                project = projectBadge,
                subtitle = headerSubtitle,
                pullRequest = chatPr,
                head = if (botChat) ({ HeadView(head, 28.dp, profile = top.profile, liveWork = state.busy && activityNotice == null) }) else null,
                unread = net.sitekings.hermeshq.ui.chat.unreadElsewhere(model, top.storedId, top.profile),
                onBack = { stack.removeAt(stack.lastIndex) },
                titleMenu = { expanded, dismiss -> net.sitekings.hermeshq.ui.menus.ChatTitleMenu(expanded, dismiss, botName, sheets, chat, offline = model.connection?.link?.value != net.sitekings.hermeshq.net.GatewayConnection.Link.Ready) },
                more = {
                    ChatMoreMenu(
                        model, chat, ref, shownTitle, botChat = botChat,
                        onTitle = { titles[ref.key] = it },
                        onLeave = { stack.remove(top) },
                        onNewChat = { id -> openHere(id, "New Chat") },
                        onOpenChat = { id -> stack.add(ChatRoute(id, top.profile, "New Chat")) },
                    )
                },
                status = when {
                    linkWords != null -> linkWords
                    activityNotice != null -> activityNotice
                    waiting -> "Waiting for your approval"
                    state.switchNotice?.endsWith("…") == true -> state.switchNotice
                    state.busy -> state.status ?: "Working…"
                    shownTitle != (bot?.name ?: shownTitle) -> shownTitle
                    else -> null
                },
                statusColor = if (waiting) colors.attention else HQColors.label2,
            )
            net.sitekings.hermeshq.ui.voice.TalkAwayPill("${top.profile}/${top.storedId}", Modifier.align(Alignment.CenterHorizontally)) { id, p, t -> stack.add(ChatRoute(id, p, t)) } // [voice]
            ChatScreen(chat, model.requests, sheets, head, model, botChat, onOpenChat = { id, title -> stack.add(ChatRoute(id, top.profile, title)) })
          }
        }
        return
    }

    // The fourth tab is Kanban when the gateway's boards hold tasks, else Artifacts (upstream PagesTabs §4.2).
    val account = (model.phase.collectAsState().value as? AppModel.Phase.SignedIn)?.account
    var tools by remember(account?.key) {
        mutableStateOf(account?.let { net.sitekings.hermeshq.pages.ToolTabs.cached(it.key) } ?: net.sitekings.hermeshq.pages.ToolTabs.of(net.sitekings.hermeshq.pages.KanbanAvailability.ABSENT))
    }
    LaunchedEffect(account?.key) { runCatching { tools = net.sitekings.hermeshq.pages.toolTabs(model) } }
    var morePage by remember { mutableStateOf<String?>(null) }
    // [tile-widgets] A widget's tap: Tiles (on More), and its tile over it (TilesScreen opens it).
    val widgetOpen by net.sitekings.hermeshq.widgets.TileWidgetRoute.pending.collectAsState()
    LaunchedEffect(widgetOpen) {
        if (net.sitekings.hermeshq.widgets.TileWidgetRoute.showTiles(widgetOpen)) { stack.clear(); tab = 4; morePage = "pinned"; net.sitekings.hermeshq.widgets.TileWidgetRoute.shown() }
    }
    val openChat: (String, String, String) -> Unit = { id, profile, title -> stack.add(ChatRoute(id, profile, title)) }
    val kanbanTab = tools.tab == net.sitekings.hermeshq.pages.ToolTabs.KANBAN
    val sessionRows by model.sessions.collectAsState()
    val unreadBotsForTab by model.unreadBots.collectAsState()
    // [updates] A newer HQ counts once on More (its Settings row and Settings › About carry it too).
    val appUpdate = if (net.sitekings.hermeshq.update.AppUpdates.available.collectAsState().value != null) 1 else 0
    val moreBadge = (net.sitekings.hermeshq.more.MoreState.forModel(model)?.state?.collectAsState()?.value?.badge ?: 0) + appUpdate
    val sessionsUnread = sessionRows.rows.count { it.unread && !it.archived && it.slice == "recents" && !it.isBackgroundRun }
    val allTabs = listOf(
        TabItem("Bots", Icons.Filled.SmartToy, unreadBotsForTab.size),
        // [sessions] The tab's red count: unread chats (owner's screenshot, 2026-12-12).
        TabItem("Sessions", Icons.Filled.Forum, badge = sessionsUnread),
        TabItem("Jobs", Icons.Filled.EventRepeat),
        if (kanbanTab) TabItem("Kanban", Icons.Filled.ViewKanban) else TabItem("Artifacts", Icons.Filled.PhotoLibrary),
        TabItem("More", Icons.Filled.Pending, moreBadge),
    )
    // [settings] The bar holds the account's tab order, then More; `tab` stays the screen's own index (0–4).
    val barScreens = tabOrder.map { it.ordinal } + 4
    val tabs = barScreens.map { allTabs[it] }
    if (tab != 4 && tab !in barScreens) tab = barScreens.first()
    val hiddenRows = net.sitekings.hermeshq.settings.TabOrder.DEFAULT.filter { it !in tabOrder }.map { it.key }
    BackHandler(enabled = tab == 4 && morePage != null) { morePage = null }
    var awayHeight by remember { mutableStateOf(0) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val appPicture = net.sitekings.hermeshq.settings.ChatLookPrefs.get(context).appBackdrop.collectAsState().value.source != null
        if (tab == 0 || tab == 1 || appPicture) ListBackdrop(Modifier.matchParentSize())
        androidx.compose.runtime.CompositionLocalProvider(LocalPageBackdrop provides appPicture) { TabContent(awayHeight) {
            when (tab) {
                0 -> BotsScreen(
                    model, emptySet(), onOpen = { openBot(it) }, onNewChat = { id, profile -> stack.add(ChatRoute(id, profile, "New Chat")) },
                    onOpenChat = { row -> model.clearSessionUnread(row); stack.add(ChatRoute(row.id, row.profile, row.displayTitle)) },
                    onTalk = { openBot(it, net.sitekings.hermeshq.ui.voice.VoiceLaunch.Kind.TALK) },
                    onMemo = { openBot(it, net.sitekings.hermeshq.ui.voice.VoiceLaunch.Kind.MEMO) },
                    // View Sessions: Sessions with this bot's chip picked.
                    onViewSessions = { bot -> model.sessionsCenter(context).setBotFilter(bot.profile); tab = 1 },
                    onOpenRoom = { openRoom = it },
                )
                1 -> SessionsScreen(model) { row ->
                    model.clearSessionUnread(row)
                    stack.add(ChatRoute(row.id, row.profile, row.displayTitle))
                }
                2 -> net.sitekings.hermeshq.pages.jobs.JobsScreen(model, openChat)
                3 -> if (kanbanTab) net.sitekings.hermeshq.pages.kanban.KanbanScreen(model, openChat)
                     else net.sitekings.hermeshq.pages.artifacts.ArtifactsScreen(model, openChat)
                else -> when (morePage) {
                    "edit-tabs" -> net.sitekings.hermeshq.settings.TabOrderPage(model) { morePage = null }
                    "settings" -> net.sitekings.hermeshq.settings.SettingsScreen(
                        model, net.sitekings.hermeshq.settings.SettingsHooks(
                            openRoute = { morePage = it },
                            voiceScreen = { back -> net.sitekings.hermeshq.ui.voice.VoiceSettingsScreen(onBack = back, connection = model.connection, bots = { model.roster.value.bots }) },
                        ),
                    ) { morePage = null }
                    "botProfiles" -> net.sitekings.hermeshq.ui.profiles.BotProfilesScreen(model, onOpenBot = { openBot(it) }, onBack = { morePage = null })
                    "kanban" -> MorePageFrame("Kanban", { morePage = null }) { net.sitekings.hermeshq.pages.kanban.KanbanScreen(model, openChat) }
                    "artifacts" -> MorePageFrame("Artifacts", { morePage = null }) {
                        net.sitekings.hermeshq.pages.artifacts.ArtifactsScreen(model, openChat, showTitle = false)
                    }
                    // [settings] Tabs hidden in Settings › Appearance › Tabs open from More.
                    "bots" -> MorePageFrame("Bots", { morePage = null }) {
                        BotsScreen(model, emptySet(), onOpen = { openBot(it) }, onNewChat = { id, profile -> stack.add(ChatRoute(id, profile, "New Chat")) },
                            onOpenChat = { row -> model.clearSessionUnread(row); stack.add(ChatRoute(row.id, row.profile, row.displayTitle)) },
                            onOpenRoom = { openRoom = it })
                    }
                    "sessions" -> MorePageFrame("Sessions", { morePage = null }) {
                        SessionsScreen(model) { row -> model.clearSessionUnread(row); stack.add(ChatRoute(row.id, row.profile, row.displayTitle)) }
                    }
                    "jobs" -> MorePageFrame("Jobs", { morePage = null }) { net.sitekings.hermeshq.pages.jobs.JobsScreen(model, openChat) }
                    else -> net.sitekings.hermeshq.ui.more.MoreTab(model, hiddenRows.map { if (it == "workspace") tools.tab else it } + tools.moreRows, morePage, { morePage = it }, openChat)
                }
            }
        } }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) { // [voice] the away pill above the tab bar
            Box(Modifier.onSizeChanged { awayHeight = it.height }) {
                net.sitekings.hermeshq.ui.voice.TalkAwayPill(null) { id, p, t -> stack.add(ChatRoute(id, p, t)) }
            }
            FloatingTabBar(tabs, barScreens.indexOf(tab).coerceAtLeast(0)) { i -> val t = barScreens[i]; if (t == tab && t == 4) morePage = null; tab = t }
        }
    }
    if (opening) Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
    openError?.let {
        HQAlertDialog(onDismissRequest = { openError = null }, confirmButton = { HQAlertButton(onClick = { openError = null }) { Text("OK") } }, text = { Text(it) })
    }
}

@Composable
private fun TabContent(awayHeight: Int, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalAwayPillHeight provides with(LocalDensity.current) { awayHeight.toDp() }) {
        Column(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
private fun ListBackdrop(modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val look = remember(context) { net.sitekings.hermeshq.settings.ChatLookPrefs.get(context) }
    val app by look.appBackdrop.collectAsState()
    val dark = LocalHQDark.current
    if (app.source != null) {
        // The shared renderer uses sameAsApp to select the app photo directory, not the chat one.
        net.sitekings.hermeshq.ui.chat.ChatBackdropView(app.copy(sameAsApp = true), dark, context, modifier)
        Box(modifier.background(MaterialTheme.colorScheme.background.copy(alpha = 0.62f)))
    } else if (dark && !LocalHQSkinned.current) {
        val dusk = remember {
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to androidx.compose.ui.graphics.Color(0xFF020206),
                0.72f to androidx.compose.ui.graphics.Color(0xFF090E1B),
                1f to androidx.compose.ui.graphics.Color(0xFF020308),
            )
        }
        Box(modifier.background(dusk))
    }
}

/**
 * Room under a list for the floating tab bar: the bar (about 64 dp plus its 8 dp margin), the system navigation bar it
 * floats above (three-button or gesture), and blank space so the last row can scroll clear of the bar, as on iOS.
 */
val TabBarClearance: androidx.compose.ui.unit.Dp
    @Composable get() = 132.dp + androidx.compose.foundation.layout.WindowInsets.navigationBars
        .asPaddingValues().calculateBottomPadding()

/** A page opened from More: iOS's "‹ More" glass back capsule over the page (which draws its own large title). */
@Composable
private fun MorePageFrame(@Suppress("UNUSED_PARAMETER") title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            net.sitekings.hermeshq.ui.kit.GlassBackButton("More", onBack)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

