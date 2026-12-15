package net.sitekings.hermeshq.ui.menus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.BotChatsChoice
import net.sitekings.hermeshq.actions.BotChatsMode
import net.sitekings.hermeshq.actions.BotChatsPrefs
import net.sitekings.hermeshq.actions.BotMenuItem
import net.sitekings.hermeshq.actions.BotMenuModel
import net.sitekings.hermeshq.actions.MenuRow
import net.sitekings.hermeshq.actions.SessionMenuItem
import net.sitekings.hermeshq.actions.SessionMenuModel
import net.sitekings.hermeshq.actions.deleteSession
import net.sitekings.hermeshq.actions.hideSession
import net.sitekings.hermeshq.actions.ref
import net.sitekings.hermeshq.actions.renameSession
import net.sitekings.hermeshq.actions.restoreSession
import net.sitekings.hermeshq.actions.sessionTranscript
import net.sitekings.hermeshq.actions.setBotHidden
import net.sitekings.hermeshq.actions.setBotPinned
import net.sitekings.hermeshq.actions.setSessionArchived
import net.sitekings.hermeshq.actions.setSessionPinned
import net.sitekings.hermeshq.actions.setSessionUnread
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.notify.AlertPrefs
import net.sitekings.hermeshq.settings.bots.BotOps
import net.sitekings.hermeshq.settings.bots.EditHeadScreen
import net.sitekings.hermeshq.settings.bots.moveBotToSection
import net.sitekings.hermeshq.ui.kit.HQContextMenuBox
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuTile
import net.sitekings.hermeshq.ui.kit.HQMenuTiles
import net.sitekings.hermeshq.ui.kit.HQSheetColors
import net.sitekings.hermeshq.ui.kit.HQSubmenu

/** A Sessions row menu's symbols (upstream `SessionsOrganizer`'s SF Symbols, as outlines). */
internal fun sessionIcon(item: SessionMenuItem, row: SessionRow): ImageVector = when (item) {
    SessionMenuItem.PIN -> Icons.Outlined.PushPin
    SessionMenuItem.UNREAD -> if (row.unread) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread
    SessionMenuItem.SHARE -> Icons.Outlined.Share
    SessionMenuItem.RENAME -> Icons.Outlined.DriveFileRenameOutline
    SessionMenuItem.COPY_ID -> Icons.Outlined.ContentCopy
    SessionMenuItem.MOVE -> Icons.AutoMirrored.Outlined.DriveFileMove
    SessionMenuItem.INFO -> Icons.Outlined.Info
    SessionMenuItem.ARCHIVE -> if (row.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive
    SessionMenuItem.DELETE -> Icons.Outlined.Delete
}

/**
 * A Sessions row's long-press menu (upstream `SessionsOrganizer`): Pin · Mark Read/Unread · Share; Rename…, Copy Chat
 * ID; Archive (with Undo); Delete Chat (with Undo, sent when the Undo line ends). `content` draws the row and gets the
 * call that opens the menu; the row stays sharp over the dimmed page while the menu is open.
 */
@Composable
fun SessionRowMenu(
    model: AppModel,
    row: SessionRow,
    onMove: (() -> Unit)? = null,
    onInfo: (() -> Unit)? = null,
    content: @Composable (openMenu: () -> Unit, perform: (SessionMenuItem) -> Unit) -> Unit,
) {
    val ui = LocalActionUi.current
    var open by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val title = row.displayTitle

    fun perform(item: SessionMenuItem) {
        open = false
        when (item) {
            SessionMenuItem.PIN -> ui.run(if (row.pinned) "Couldn’t Unpin Chat" else "Couldn’t Pin Chat") { model.setSessionPinned(row.ref, !row.pinned) }
            SessionMenuItem.UNREAD -> ui.run(if (row.unread) "Couldn’t Mark as Read" else "Couldn’t Mark as Unread") { model.setSessionUnread(row.ref, !row.unread) }
            SessionMenuItem.SHARE -> ui.run("Couldn’t Share Chat", once = "share:" + row.ref.key) {
                ui.share(model.sessionTranscript(row.ref, row.title, model.ownerName(row.profile)), title)
            }
            SessionMenuItem.RENAME -> renaming = true
            SessionMenuItem.COPY_ID -> ui.copy(row.id)
            SessionMenuItem.MOVE -> onMove?.invoke()
            SessionMenuItem.INFO -> onInfo?.invoke()
            SessionMenuItem.ARCHIVE -> archive(model, ui, row)
            SessionMenuItem.DELETE -> {
                var saved: SessionRow? = null
                ui.deleteWithUndo(hide = { saved = model.hideSession(row.ref) }, restore = { model.restoreSession(row.ref, saved) }) {
                    model.deleteSession(row.ref)
                }
            }
        }
    }

    HQContextMenuBox(expanded = open, onDismissRequest = { open = false }, title = title, row = { content({ open = true }, ::perform) }) {
        val sections = SessionMenuModel.sections(row, move = onMove != null, info = onInfo != null)
        HQMenuTiles(sections.first().map { r -> HQMenuTile(r.title, sessionIcon(r.id, row), r.disabled) { perform(r.id) } })
        MenuSections(sections.drop(1), { sessionIcon(it, row) }, ::perform)
    }
    if (renaming) RenameDialog(row.title?.trim().orEmpty(), onDismiss = { renaming = false }) { typed ->
        ui.run("Couldn’t Rename Chat") { model.renameSession(row.ref, typed) }
    }
}

/** Archive: the row goes now and "Archived “title”" offers Undo; on an archived row the same verb unarchives. */
internal fun archive(model: AppModel, ui: ActionUi, row: SessionRow, after: () -> Unit = {}) {
    if (row.archived) {
        ui.run("Couldn’t Unarchive Chat") { model.setSessionArchived(row.ref, false, row) }
        return
    }
    ui.run("Couldn’t Archive Chat") {
        model.setSessionArchived(row.ref, true)
        after()
        ui.offerUndo("Archived “${row.displayTitle}”") {
            ui.run("Couldn’t Unarchive Chat") { model.setSessionArchived(row.ref, false, row) }
        }
    }
}

/** What a bot row's menu opens outside the Bots list. */
data class BotRowActions(
    val onNewChat: (storedId: String, profile: String) -> Unit,
    val onTalk: (Bot) -> Unit = {},
    val onMemo: (Bot) -> Unit = {},
    val onViewSessions: (Bot) -> Unit = {},
)

private fun botIcon(item: BotMenuItem, unread: Boolean, muted: Boolean): ImageVector = when (item) {
    BotMenuItem.TALK -> Icons.Rounded.GraphicEq
    BotMenuItem.MEMO -> Icons.Outlined.Mic
    BotMenuItem.PIN -> Icons.Outlined.PushPin
    BotMenuItem.INFO -> Icons.Outlined.Info
    BotMenuItem.FACE -> Icons.Outlined.SentimentSatisfied
    BotMenuItem.NEW_CHAT -> Icons.Outlined.EditNote
    BotMenuItem.VIEW_SESSIONS -> Icons.Outlined.Forum
    BotMenuItem.SCREEN -> Icons.Outlined.DesktopWindows
    BotMenuItem.MUTE -> if (muted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff
    BotMenuItem.UNREAD -> if (unread) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread
    BotMenuItem.SHOW -> Icons.Outlined.Visibility
    BotMenuItem.CHATS_UNDER -> Icons.Outlined.Forum
    BotMenuItem.MORE -> Icons.Rounded.MoreHoriz
    BotMenuItem.EDIT -> Icons.Outlined.Edit
    BotMenuItem.MOVE -> Icons.Outlined.Folder
    BotMenuItem.HIDE -> Icons.Outlined.VisibilityOff
    BotMenuItem.WATCH_BROWSER -> Icons.Outlined.Language
}

/**
 * A Bots row's long-press menu (upstream `BotsOrganizer.menuNodes`, iPhone; owner's screenshot 2026-12-12): the bot's
 * name; Talk · Memo · Pin; Bot Info, Change Face, New Chat, View Sessions; Mute ›, Mark as Unread; Chats Under <bot> ›,
 * More › (Edit Bot, Move to Section ›, Hide from Bots with Undo). The pressed row stays sharp over the dimmed list.
 */
@Composable
fun BotRowMenu(
    model: AppModel, bot: Bot, unread: Boolean, actions: BotRowActions,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    val ui = LocalActionUi.current
    val context = LocalContext.current
    val chatsPrefs = remember { BotChatsPrefs.get(context) }
    val mutes by model.alertPrefs.muted.collectAsState()
    val allChoice by chatsPrefs.all.collectAsState()
    val ownChoices by chatsPrefs.own.collectAsState()
    val roster by model.roster.collectAsState()
    var open by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var face by remember { mutableStateOf(false) }
    var screen by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf(false) }
    var newSection by remember { mutableStateOf(false) }
    val muted = (net.sitekings.hermeshq.notify.AlertPrefs.lookup(mutes, model.connection?.http?.account?.key, bot.profile) ?: 0L) > System.currentTimeMillis()
    val screenTitle = net.sitekings.hermeshq.screen.ScreenKinds.kind(model.connection?.http?.account?.key).menuTitle
    val menu = BotMenuModel.menu(bot, unread, muted, screen = screenTitle, browser = model.connection != null)

    fun hide(hidden: Boolean) {
        if (!hidden) {
            ui.run("Couldn’t Show ${bot.name}") { model.setBotHidden(bot, false) }
            return
        }
        ui.run("Couldn’t Hide ${bot.name}") {
            model.setBotHidden(bot, true)
            ui.offerUndo("Hidden") { ui.run("Couldn’t Show ${bot.name}") { model.setBotHidden(bot.copy(meta = bot.meta.copy(hidden = true)), false) } }
        }
    }

    fun perform(item: BotMenuItem) {
        open = false
        when (item) {
            BotMenuItem.TALK -> actions.onTalk(bot)
            BotMenuItem.MEMO -> actions.onMemo(bot)
            BotMenuItem.PIN -> {
                val pin = !bot.meta.pinned
                ui.run(if (pin) "Couldn’t Pin ${bot.name}" else "Couldn’t Unpin ${bot.name}") { model.setBotPinned(bot, pin) }
            }
            BotMenuItem.INFO, BotMenuItem.EDIT -> info = true
            BotMenuItem.FACE -> face = true
            BotMenuItem.NEW_CHAT -> ui.run("Couldn’t Start a New Chat", once = "new:" + bot.profile) { actions.onNewChat(model.newChat(bot), bot.profile) }
            BotMenuItem.VIEW_SESSIONS -> actions.onViewSessions(bot)
            BotMenuItem.SCREEN -> screen = true
            BotMenuItem.WATCH_BROWSER -> browser = true
            BotMenuItem.MUTE -> model.alertPrefs.setMuted(model.connection?.http?.account?.key, bot.profile, null)
            BotMenuItem.UNREAD -> if (unread) model.markRead(bot) else model.markUnread(bot)
            BotMenuItem.SHOW -> hide(false)
            BotMenuItem.HIDE -> hide(true)
            BotMenuItem.CHATS_UNDER, BotMenuItem.MORE, BotMenuItem.MOVE -> Unit
        }
    }

    @Composable
    fun row(r: MenuRow<BotMenuItem>) {
        val icon = botIcon(r.id, unread, muted)
        when {
            r.id == BotMenuItem.MUTE && !muted -> HQSubmenu(r.title, icon) {
                AlertPrefs.MuteChoice.entries.forEach { c ->
                    HQMenuItem(c.title) { open = false; model.alertPrefs.setMuted(model.connection?.http?.account?.key, bot.profile, c.until()) }
                }
            }
            r.id == BotMenuItem.CHATS_UNDER -> HQSubmenu(r.title, icon) {
                val own = ownChoices[bot.profile]
                HQMenuItem("Same as All Bots", checked = own == null, subtitle = allChoice.summary) { open = false; chatsPrefs.setOwn(bot.profile, null) }
                HQMenuDivider()
                val current = own ?: allChoice
                listOf(BotChatsMode.OFF, BotChatsMode.ACTIVE, BotChatsMode.PINNED).forEach { m ->
                    HQMenuItem(m.title, checked = own != null && current.mode == m, subtitle = m.detail) {
                        open = false; chatsPrefs.setOwn(bot.profile, BotChatsChoice(m, current.count))
                    }
                }
                HQMenuDivider()
                BotChatsChoice.COUNTS.forEach { n ->
                    HQMenuItem("Pinned + $n Recent", checked = own != null && current.mode == BotChatsMode.RECENT && current.count == n) {
                        open = false; chatsPrefs.setOwn(bot.profile, BotChatsChoice(BotChatsMode.RECENT, n))
                    }
                }
            }
            r.id == BotMenuItem.MORE -> HQSubmenu(r.title, icon) {
                menu.more.forEach { m ->
                    if (m.id == BotMenuItem.MOVE) MoveToSection(model, bot, roster.bots, onNew = { open = false; newSection = true }) { open = false }
                    else HQMenuItem(m.title, botIcon(m.id, unread, muted), destructive = m.destructive, enabled = !m.disabled) { perform(m.id) }
                }
            }
            else -> HQMenuItem(r.title, icon, enabled = !r.disabled, destructive = r.destructive) { perform(r.id) }
        }
    }

    HQContextMenuBox(expanded = open, onDismissRequest = { open = false }, title = bot.name, row = { content { open = true } }) {
        HQMenuTiles(menu.tiles.map { r -> HQMenuTile(r.title, botIcon(r.id, unread, muted), r.disabled) { perform(r.id) } })
        menu.groups.filter { it.isNotEmpty() }.forEachIndexed { i, group ->
            if (i > 0) HQMenuDivider()
            group.forEach { row(it) }
        }
    }
    if (info) net.sitekings.hermeshq.settings.bots.BotInfoSheet(
        model, bot.profile,
        actions = net.sitekings.hermeshq.settings.bots.BotInfoActions(onTalk = actions.onTalk, onMemo = actions.onMemo, onAllChats = actions.onViewSessions),
    ) { info = false }
    if (screen) Dialog(onDismissRequest = { screen = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HQSheetColors.page)) {
            net.sitekings.hermeshq.screen.BotScreenPage(model.connection, bot.profile, bot.name, model) { screen = false }
        }
    }
    val askScope = androidx.compose.runtime.rememberCoroutineScope() // [main-bot] outlives the viewer: the request goes once it has closed
    if (browser) Dialog(onDismissRequest = { browser = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HQSheetColors.page)) {
            net.sitekings.hermeshq.browser.BrowserViewerPage(model.connection, bot.profile, bot.name, net.sitekings.hermeshq.settings.MainBotRequest.browserAsk(model, askScope)) { browser = false }
        }
    }
    if (face) Dialog(onDismissRequest = { face = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HQSheetColors.page)) {
            EditHeadScreen(model, bot, onCancel = { face = false }, onSaved = { face = false })
        }
    }
    if (newSection) TextPromptDialog(
        title = "New Section", initial = "", placeholder = "e.g. Clients", action = "Create",
        onDismiss = { newSection = false },
    ) { name -> ui.run("Couldn’t Move ${bot.name}") { model.moveBotToSection(bot, BotOps.newSectionId(), name) } }
}

/** More › Move to Section ›: the sections the roster names (the current one checked), New Section…, Remove from Section. */
@Composable
private fun MoveToSection(model: AppModel, bot: Bot, bots: List<Bot>, onNew: () -> Unit, onDone: () -> Unit) {
    val ui = LocalActionUi.current
    val shown = BotOps.shownSectionId(bot)
    HQSubmenu("Move to Section", Icons.Outlined.Folder) {
        BotOps.sections(bots).forEach { (id, name) ->
            HQMenuItem(name, if (shown == id) null else Icons.Outlined.Folder, checked = shown == id, enabled = shown != id) {
                onDone(); ui.run("Couldn’t Move ${bot.name}") { model.moveBotToSection(bot, id, name) }
            }
        }
        HQMenuDivider()
        HQMenuItem("New Section…", Icons.Outlined.CreateNewFolder) { onNew() }
        if (shown != null) HQMenuItem("Remove from Section", Icons.Outlined.Inbox) {
            onDone(); ui.run("Couldn’t Move ${bot.name}") { model.moveBotToSection(bot, null, null) }
        }
    }
}
