package net.sitekings.hermeshq.ui.menus

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ActionError
import net.sitekings.hermeshq.actions.ChatRef
import net.sitekings.hermeshq.actions.ConnectionTransport
import net.sitekings.hermeshq.actions.SessionWrite
import net.sitekings.hermeshq.actions.TranscriptText
import net.sitekings.hermeshq.actions.deleteSession
import net.sitekings.hermeshq.actions.hideSession
import net.sitekings.hermeshq.actions.renameSession
import net.sitekings.hermeshq.actions.restoreSession
import net.sitekings.hermeshq.actions.sessionTranscript
import net.sitekings.hermeshq.actions.setSessionArchived
import net.sitekings.hermeshq.actions.setSessionPinned
import net.sitekings.hermeshq.actions.setSessionUnread
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.ChatTime
import net.sitekings.hermeshq.chat.MessageActions
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.chat.ChatOverflowMenu
import net.sitekings.hermeshq.ui.chat.ChatSheets
import net.sitekings.hermeshq.ui.chat.GlassMenu
import net.sitekings.hermeshq.ui.chat.LocalChatSheets
import net.sitekings.hermeshq.ui.chat.LocalChatSlots
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuTile
import net.sitekings.hermeshq.ui.kit.HQMenuTiles
import net.sitekings.hermeshq.chat.ModelPricesModel
import net.sitekings.hermeshq.chat.ModelsDevCache
import net.sitekings.hermeshq.chat.UsageLimitsModel
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.outlined.Paid
import net.sitekings.hermeshq.ui.chat.SelectTextSheet
import net.sitekings.hermeshq.ui.chat.WorkspaceKind
import java.io.File

/** The open chat's bot name, for the hold menu's title ("Otto · 9:14 AM"). */
val LocalBotName = staticCompositionLocalOf { "Hermes" }

/** Chat actions shared by the quick tiles and the menu rows. */
private enum class More { FIND, PIN, ARCHIVE, SHARE, INFO, UNREAD, FILES, CHANGES, BRANCH, EXPORT, DELETE }

/**
 * The chat's ⋯: Find · Pin · Share above the main rows, with less frequent actions on the More page.
 * A bot's own chat offers no Rename, Archive or Delete. Writes are off while the gateway can't be reached.
 */
@Composable
fun ChatMoreMenu(
    model: AppModel, chat: ChatSession, ref: ChatRef, title: String, botChat: Boolean,
    onTitle: (String) -> Unit, onLeave: () -> Unit, onNewChat: (storedId: String) -> Unit,
    onOpenChat: (storedId: String) -> Unit = onNewChat,
) {
    val ui = LocalActionUi.current
    val sheets = LocalChatSheets.current
    val slots = LocalChatSlots.current
    val ctx = LocalContext.current
    val state by chat.state.collectAsState()
    val sessions by model.sessions.collectAsState()
    val link by (model.connection?.link ?: remember { MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Connecting) }).collectAsState()
    val botName = LocalBotName.current
    var open by remember(chat, ref) { mutableStateOf(false) }
    var renaming by remember(chat, ref) { mutableStateOf(false) }
    val conn = chat.voiceConnection
    val currentGateway = model.connection === conn
    var ownUnread by remember(chat, ref) { mutableStateOf(false) }
    var ownArchived by remember(chat, ref) { mutableStateOf(false) }
    var hiddenPinned by remember(conn, ref) { mutableStateOf<Boolean?>(null) }
    val row: SessionRow? = sessions.rows.firstOrNull { currentGateway && it.profile == ref.profile && it.id == ref.id }
    val pinState = row?.pinned ?: hiddenPinned
    val pinned = pinState == true
    val unread = row?.unread ?: ownUnread
    val archived = row?.archived ?: ownArchived
    val offline = link != GatewayConnection.Link.Ready
    val readHiddenPin = open && currentGateway && !offline && row == null && hiddenPinned == null
    LaunchedEffect(conn, ref, readHiddenPin) {
        if (readHiddenPin) {
            try {
                hiddenPinned = SessionWrite.readPinned(ConnectionTransport(conn), ref)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Leave Pin disabled if the stored state is unknown; reopening the menu retries the read.
            }
        }
    }
    val empty = state.messages.none { it.role != ChatMessage.Role.SYSTEM && !it.systemNotice && it.parts.isNotEmpty() }
    val bot = model.botFor(ref.profile)

    fun share() = ui.run("Couldn’t Share Chat", once = "share:" + ref.key) {
        val s = chat.state.value
        val text = if (!s.olderAvailable && !s.loading) TranscriptText.text(title, botName, s.messages)
        else model.sessionTranscript(ref, title, botName)
        ui.share(text, title)
    }

    fun perform(item: More) {
        open = false
        when (item) {
            More.FIND -> sheets?.finding = true
            More.INFO -> sheets?.info = true
            More.SHARE -> share()
            More.PIN -> if (pinState != null) ui.run(if (pinned) "Couldn’t Unpin Chat" else "Couldn’t Pin Chat", once = "pin:${chat.draftKey}") {
                if (model.connection !== conn) throw ActionError("This chat’s gateway is no longer selected.")
                model.setSessionPinned(ref, !pinned)
                hiddenPinned = !pinned
            }
            More.UNREAD -> ui.run(if (unread) "Couldn’t Mark as Read" else "Couldn’t Mark as Unread") {
                model.setSessionUnread(ref, !unread); ownUnread = !unread
            }
            More.ARCHIVE -> if (archived) {
                ui.run("Couldn’t Unarchive Chat") { model.setSessionArchived(ref, false, row); ownArchived = false }
            } else {
                ui.run("Couldn’t Archive Chat") {
                    model.setSessionArchived(ref, true)
                    onLeave()
                    ui.offerUndo("Archived “$title”") { ui.run("Couldn’t Unarchive Chat") { model.setSessionArchived(ref, false, row) } }
                }
            }
            More.DELETE -> {
                var saved: SessionRow? = null
                val runtime = chat.runtimeId
                ui.deleteWithUndo(hide = { saved = model.hideSession(ref); onLeave() }, restore = { model.restoreSession(ref, saved) }) {
                    model.deleteSession(ref, runtime, chat.state.value.busy)
                }
            }
            More.FILES -> sheets?.workspace = WorkspaceKind.FILES
            More.CHANGES -> sheets?.workspace = WorkspaceKind.CHANGES
            More.BRANCH -> ui.run("Couldn’t Branch Chat", once = "branch:" + ref.key) { onOpenChat(chat.branch(null)) }
            More.EXPORT -> ui.run("Couldn’t Export Chat", once = "export:" + ref.key) {
                val (name, text) = chat.exportJson()
                val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
                val file = File(dir, name).apply { writeText(text) }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, MediaIntents.uri(ctx, file))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(Intent.createChooser(send, "Export Chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    ChatOverflowMenu(
        expanded = open, onOpen = { open = true }, onDismiss = { open = false }, pinned = pinned, pinEnabled = currentGateway && !offline && pinState != null,
        onFind = if (!empty && sheets != null) ({ perform(More.FIND) }) else null,
        onTogglePin = { perform(More.PIN) },
        onShare = if (!empty) ({ perform(More.SHARE) }) else null,
        rows = {
            HQMenuItem("New Chat", Icons.Outlined.Edit, enabled = !(bot == null || offline)) {
                open = false
                ui.run("Couldn’t Start a New Chat", once = "new:" + ref.profile) {
                    onNewChat(model.newChat(bot ?: throw ActionError("This chat’s bot isn’t on your gateway anymore.")))
                }
            }
            HQMenuItem("Prompts", Icons.Outlined.LibraryBooks) { open = false; sheets?.prompts = true }
            if (chat.runtimeId != null && sheets != null) {
                // Usage & Limits and Model Prices read the gateway: offline they are dimmed.
                val catalog = chat.usageCatalog
                HQMenuItem("Usage & Limits", Icons.Rounded.Speed, enabled = !offline, subtitle = if (offline) "Offline" else UsageLimitsModel.menuSubtitle(catalog, state.model.provider)) { open = false; sheets.usage = true }
                HQMenuItem("Model Prices", Icons.Outlined.Paid, enabled = !offline, subtitle = if (offline) "Offline" else ModelPricesModel.menuSubtitle(catalog, state.model.model, state.model.provider, ModelsDevCache.stored(ctx.cacheDir))) { open = false; sheets.prices = true }
            }
            slots.moreMenuItems(chat).forEach { extra -> HQMenuItem(extra.title, extra.icon, enabled = !extra.disabled) { open = false; extra.onClick() } }
            if (botChat) HQMenuItem("Chats with $botName", Icons.Outlined.Forum) { open = false; sheets?.botChats = true }
            if (!botChat) HQMenuItem("Rename…", Icons.Rounded.EditNote, enabled = !offline) { open = false; renaming = true }
            if (!botChat) {
                HQMenuItem(if (archived) "Unarchive" else "Archive", if (archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, enabled = !offline) { perform(More.ARCHIVE) }
            }
            HQMenuItem("Info", Icons.Outlined.Info) { perform(More.INFO) }
        },
        moreRows = {
            if (!empty || unread) HQMenuItem(if (unread) "Mark as Read" else "Mark as Unread", if (unread) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread, enabled = !offline) { perform(More.UNREAD) }
            HQMenuItem("Files", Icons.Outlined.Folder) { perform(More.FILES) }
            HQMenuItem("Changes", Icons.Rounded.Difference) { perform(More.CHANGES) }
            if (!empty) {
                HQMenuItem("Branch in New Chat", Icons.Rounded.AccountTree, enabled = !offline) { perform(More.BRANCH) }
                HQMenuItem("Export Chat…", Icons.Rounded.Download, enabled = !offline) { perform(More.EXPORT) }
            }
            if (!botChat) {
                HQMenuDivider()
                HQMenuItem("Delete Chat", Icons.Outlined.Delete, destructive = true, enabled = !offline) { perform(More.DELETE) }
            }
        },
    )
    if (renaming) RenameDialog(row?.title?.trim() ?: title, onDismiss = { renaming = false }) { typed ->
        val before = title
        onTitle(typed.ifEmpty { "Untitled Chat" })
        ui.run("Couldn’t Rename Chat") {
            try {
                val stored = model.renameSession(ref, typed, chat.runtimeId)
                onTitle(stored.ifEmpty { "Untitled Chat" })
            } catch (e: Exception) {
                onTitle(before)
                throw e
            }
        }
    }
}

/**
 * The bot capsule's menu: Favorite Models, All Models…, then Chats with <bot>, Thinking & Controls…, Bot Info.
 */
@Composable
fun ChatTitleMenu(expanded: Boolean, onDismiss: () -> Unit, botName: String, sheets: ChatSheets, chat: ChatSession? = null, offline: Boolean = false) {
    val switcher = chat?.let { net.sitekings.hermeshq.ui.chat.rememberModelSwitcher(it) }
    GlassMenu(expanded = expanded, onDismiss = onDismiss, centered = true) {
        // [favorites] One-tap Favorite Models above All Models… (upstream ComposerPlusMenu.titleMenuItems).
        if (chat != null && switcher != null) net.sitekings.hermeshq.ui.chat.TitleMenuFavorites(chat, offline, switcher, onDismiss)
        HQMenuItem("All Models…", Icons.Rounded.Search) { onDismiss(); sheets.models = true }
        HQMenuDivider()
        HQMenuItem("Chats with $botName", Icons.Outlined.ChatBubbleOutline) { onDismiss(); sheets.botChats = true }
        HQMenuItem("Thinking & Controls…", Icons.Rounded.TextFields) { onDismiss(); sheets.thinking = true }
        HQMenuItem("Bot Info", Icons.Outlined.Info) { onDismiss(); sheets.botInfo = true }
    }
    switcher?.let { net.sitekings.hermeshq.ui.chat.ModelSwitchDialogs(it) }
}

/**
 * A message's hold menu (upstream `MessageMenuModel`, spec 1x §9): "<sender> · <model> · <when>", tiles Copy (and
 * Edit on yours) or Copy · [Read Aloud] · Share on a reply; then Select Text, Regenerate (the newest reply), Branch in
 * New Chat, Rewind to Here (yours), Send Again and Delete (an undelivered send). Read Aloud comes from the voice feature
 * through [LocalChatSlots]. `content` draws the message and gets the call that opens the menu (null when it has none).
 */
@Composable
fun MessageHoldMenu(chat: ChatSession, m: ChatMessage, content: @Composable (onHold: (() -> Unit)?) -> Unit) {
    val kind = MessageActions.kind(m) ?: return content(null)
    val ui = LocalActionUi.current
    val sheets = LocalChatSheets.current
    val slots = LocalChatSlots.current
    val botName = LocalBotName.current
    val state by chat.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var confirmRewind by remember { mutableStateOf(false) }
    val openChat = LocalOpenChat.current
    // [cards] A card's answer is copied as its bubble reads ("Send it"), never as the wire words.
    val markdown = TranscriptText.messageText(m).let { if (kind == MessageActions.Kind.YOU) net.sitekings.hermeshq.chat.cards.CardWire.bubbleWords(it) ?: it else it }
    val latestReply = state.messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT && !it.systemNotice }?.id == m.id
    val streaming = m.parts.any { (it as? net.sitekings.hermeshq.model.Part.Text)?.open == true } || (latestReply && state.busy)
    val c = MessageActions.Context(
        latest = latestReply, streaming = streaming, running = state.busy,
        canEdit = kind == MessageActions.Kind.YOU && chat.canRewind(m.id) && !net.sitekings.hermeshq.chat.cards.CardWire.isAnswer(m.text), // [cards] never back to the field as wire words canRewind = kind == MessageActions.Kind.YOU && chat.canRewind(m.id),
        undelivered = m.unconfirmed || (m.error != null && kind == MessageActions.Kind.YOU), offline = !chat.online,
        steps = kind == MessageActions.Kind.REPLY && m.parts.any { it is net.sitekings.hermeshq.model.Part.Tool && it.toolName !in net.sitekings.hermeshq.ui.chat.SILENT_TOOLS },
    )
    val sender = if (kind == MessageActions.Kind.YOU) "You" else m.deliveryFrom ?: botName
    val time = ChatTime.time(m)?.let { "${ChatTime.dayName(it, System.currentTimeMillis() / 1000.0)} ${ChatTime.clock(it)}" } ?: ""
    val extras = if (kind == MessageActions.Kind.REPLY) slots.holdMenuItems(chat, m) else emptyList()
    val board = net.sitekings.hermeshq.ui.chat.cards.LocalCards.current
    val originals = remember(m) {
        if (kind != MessageActions.Kind.REPLY) emptyList()
        else net.sitekings.hermeshq.chat.cards.MessageAlertCards.alerts(m).mapNotNull { net.sitekings.hermeshq.chat.cards.MessageAlertCards.originalKey(it.first, m.id) }.distinct()
    }
    // Message Reactions (Settings, default Off): the six Tapbacks on top; Reply in Thread under Select Text.
    val ctx = LocalContext.current
    val reactionsOn by net.sitekings.hermeshq.settings.AppPrefs.get(ctx).messageReactions.collectAsState()
    val canReact = !c.undelivered && reactionsOn && chat.canReact(m.id, true)
    val canThread = sheets != null && !streaming && m.error == null && !m.pending &&
        !net.sitekings.hermeshq.chat.ThreadLinks.get(ctx).isThread(chat.accountKey, chat.profile, chat.storedId)

    fun pick(item: MessageActions.Item) {
        open = false
        when (item) {
            MessageActions.Item.COPY -> ui.copy(markdown)
            MessageActions.Item.SHARE -> ui.share(TranscriptText.readableText(markdown), null)
            MessageActions.Item.SELECT_TEXT -> selecting = true
            MessageActions.Item.EDIT -> sheets?.editing = m
            MessageActions.Item.REGENERATE -> if (!chat.regenerate()) ui.run("Couldn’t Regenerate") { throw ActionError("This reply can’t be regenerated.") }
            MessageActions.Item.BRANCH -> ui.run("Couldn’t Branch Chat", once = "branch:" + m.id) { val id = chat.branch(m.id); openChat?.invoke(id) }
            MessageActions.Item.STEPS -> sheets?.steps = m.parts.filterIsInstance<net.sitekings.hermeshq.model.Part.Tool>().filter { it.toolName !in net.sitekings.hermeshq.ui.chat.SILENT_TOOLS }
            MessageActions.Item.REWIND -> confirmRewind = true
            MessageActions.Item.RETRY -> chat.sendAgain(m.id)
            MessageActions.Item.DELETE -> chat.deleteUnconfirmed(m.id)
        }
    }
    Box {
        content { open = true }
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            HQMenuHeader(MessageActions.title(sender, null, null, time))
            if (canReact) net.sitekings.hermeshq.ui.chat.ReactStrip(m.reactions.firstOrNull { it.isMine }?.emoji) { e ->
                open = false
                ui.run("Couldn’t React") { chat.react(m.id, e) }
            }
            val tiles = MessageActions.tiles(kind, c).map { r ->
                HQMenuTile(r.title, when (r.id) { MessageActions.Item.EDIT -> Icons.Outlined.Edit; MessageActions.Item.SHARE -> Icons.Rounded.Share; else -> Icons.Rounded.ContentCopy }, r.disabled) { pick(r.id) }
            }
            val withExtras = if (extras.isEmpty()) tiles else tiles.take(1) + extras.map { e -> HQMenuTile(e.title, e.icon ?: Icons.Rounded.Send, e.disabled) { open = false; e.onClick() } } + tiles.drop(1)
            HQMenuTiles(withExtras.take(3))
            MessageActions.rows(kind, c).forEach { r ->
                HQMenuItem(
                    r.title,
                    when (r.id) {
                        MessageActions.Item.SELECT_TEXT -> Icons.Rounded.TextFields
                        MessageActions.Item.REGENERATE -> Icons.Rounded.Refresh
                        MessageActions.Item.BRANCH -> Icons.Rounded.AccountTree
                        MessageActions.Item.STEPS -> Icons.Rounded.ChevronRight
                        MessageActions.Item.REWIND -> Icons.AutoMirrored.Rounded.Undo
                        MessageActions.Item.RETRY -> Icons.Rounded.Send
                        else -> Icons.Outlined.Delete
                    },
                    enabled = !r.disabled, destructive = r.destructive,
                ) { pick(r.id) }
                if (r.id == MessageActions.Item.SELECT_TEXT && canThread) {
                    HQMenuItem("Reply in Thread", Icons.AutoMirrored.Rounded.Reply, enabled = chat.online) { open = false; sheets?.threadFrom = m }
                }
            }
            // [alerts] A reply whose words drew as alert cards: Show Original draws them as the bot's bubble again.
            if (kind == MessageActions.Kind.REPLY && board != null && originals.isNotEmpty()) {
                val shown = originals.all { board.isOpen(it) }
                HQMenuItem(if (shown) "Show as Card" else "Show Original", Icons.AutoMirrored.Rounded.FormatAlignLeft) {
                    open = false
                    originals.forEach { k -> if (shown) board.collapse(k) else if (!board.isOpen(k)) board.toggle(k) }
                }
            }
        }
    }
    if (selecting) SelectTextSheet(TranscriptText.readableText(markdown), onCopy = ui::copy) { selecting = false }
    if (confirmRewind) HQAlertDialog(
        onDismissRequest = { confirmRewind = false },
        title = { Text("Rewind to Here?") },
        text = { Text("Everything after this message is removed from the chat, and it runs again from here.") },
        confirmButton = {
            HQAlertButton(onClick = {
                confirmRewind = false
                if (!chat.rewindTo(m.id)) ui.run("Couldn’t Rewind") { throw ActionError("This message can’t be rewound to.") }
            }) { Text("Rewind and Rerun", color = net.sitekings.hermeshq.ui.LocalChatColors.current.danger) }
        },
        dismissButton = { HQAlertButton(onClick = { confirmRewind = false }) { Text("Cancel") } },
    )
}

/** Where Branch in New Chat opens the new chat (the screen provides it). */
val LocalOpenChat = staticCompositionLocalOf<((String) -> Unit)?> { null }
