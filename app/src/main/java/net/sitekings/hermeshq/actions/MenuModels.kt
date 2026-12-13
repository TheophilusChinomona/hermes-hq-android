package net.sitekings.hermeshq.actions

import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.SessionRow

/**
 * Which list and chat actions show, and when. Pure value logic ported from upstream `ChatActionsModel.swift`
 * (`ChatMenuModel`, `MessageMenuModel`), `SessionsOrganizer.menuNodes` and `BotsOrganizer.menuNodes`, limited to the
 * actions this app performs. Menus are one line per row (docs/spec/menu-uniformity.md): no subtitles; an unavailable
 * row is disabled.
 */
data class MenuRow<out I>(val id: I, val title: String, val disabled: Boolean = false, val destructive: Boolean = false)

// ---- The chat's ⋯ -----------------------------------------------------------------------------------------------

enum class ChatMenuItem { SHARE, PIN, UNREAD, RENAME, ARCHIVE, DELETE }

/** What the ⋯ reads before it opens. */
data class ChatMenuState(
    val pinned: Boolean = false,
    val unread: Boolean = false,
    val archived: Boolean = false,
    /** A bot's own chat ("Bot Chat"): no Rename, Archive or Delete — any of them would leave the bot starting over. */
    val botChat: Boolean = false,
    /** No messages yet: nothing that acts on them (Share, Mark as Unread). */
    val empty: Boolean = false,
    /** Writes are off while the gateway can't be reached. */
    val offline: Boolean = false,
)

/** The ⋯ by use (upstream `ChatMenuModel.compact`): three tiles, Rename…, then the rest with Delete Chat last. */
data class ChatMenuCompact(
    val tiles: List<MenuRow<ChatMenuItem>>,
    val rename: MenuRow<ChatMenuItem>?,
    val more: List<MenuRow<ChatMenuItem>>,
    val delete: MenuRow<ChatMenuItem>?,
)

object ChatMenuModel {
    private fun row(id: ChatMenuItem, title: String, s: ChatMenuState, writing: Boolean = false, destructive: Boolean = false) =
        MenuRow(id, title, disabled = writing && s.offline, destructive = destructive)

    fun tiles(s: ChatMenuState): List<MenuRow<ChatMenuItem>> = if (s.empty) emptyList() else listOf(row(ChatMenuItem.SHARE, "Share", s))

    /** Pin, Mark as Read/Unread, Rename…. */
    fun rows(s: ChatMenuState): List<MenuRow<ChatMenuItem>> = buildList {
        add(row(ChatMenuItem.PIN, if (s.pinned) "Unpin" else "Pin", s, writing = true))
        if (!s.empty || s.unread) add(row(ChatMenuItem.UNREAD, if (s.unread) "Mark as Read" else "Mark as Unread", s, writing = true))
        if (!s.botChat) add(row(ChatMenuItem.RENAME, "Rename…", s, writing = true))
    }

    /** Archive (or Unarchive) and Delete Chat; none in a bot's own chat. */
    fun danger(s: ChatMenuState): List<MenuRow<ChatMenuItem>> = if (s.botChat) emptyList() else listOf(
        row(ChatMenuItem.ARCHIVE, if (s.archived) "Unarchive" else "Archive", s, writing = true),
        row(ChatMenuItem.DELETE, "Delete Chat", s, writing = true, destructive = true),
    )

    fun all(s: ChatMenuState) = tiles(s) + rows(s) + danger(s)

    fun compact(s: ChatMenuState): ChatMenuCompact {
        val offered = all(s)
        fun pick(id: ChatMenuItem) = offered.firstOrNull { it.id == id }
        val tiles = listOf(ChatMenuItem.PIN, ChatMenuItem.ARCHIVE, ChatMenuItem.SHARE).mapNotNull(::pick).take(3)
        val tiled = tiles.map { it.id }.toSet()
        val more = listOf(ChatMenuItem.UNREAD, ChatMenuItem.SHARE).filter { it !in tiled }.mapNotNull(::pick)
        return ChatMenuCompact(tiles, pick(ChatMenuItem.RENAME), more, pick(ChatMenuItem.DELETE))
    }
}

// ---- A Sessions row ---------------------------------------------------------------------------------------------

enum class SessionMenuItem { PIN, UNREAD, SHARE, RENAME, COPY_ID, ARCHIVE, DELETE, MOVE, INFO }

/** A row's long-press menu (upstream `SessionsOrganizer.menuNodes`): sections, separated. */
object SessionMenuModel {
    /** [sessions] `move` / `info`: the Sessions tab's rows add Move to Project… and Chat Info (upstream `SessionsOrganizer`). */
    fun sections(row: SessionRow, move: Boolean = false, info: Boolean = false): List<List<MenuRow<SessionMenuItem>>> = listOf(
        listOf(
            MenuRow(SessionMenuItem.PIN, if (row.pinned) "Unpin" else "Pin"),
            MenuRow(SessionMenuItem.UNREAD, if (row.unread) "Mark Read" else "Mark Unread"),
            MenuRow(SessionMenuItem.SHARE, "Share"),
        ),
        listOfNotNull(
            MenuRow(SessionMenuItem.RENAME, "Rename…"),
            if (move) MenuRow(SessionMenuItem.MOVE, "Move to Project…") else null,
            if (info) MenuRow(SessionMenuItem.INFO, "Chat Info") else null,
            MenuRow(SessionMenuItem.COPY_ID, "Copy Chat ID"),
        ),
        listOf(MenuRow(SessionMenuItem.ARCHIVE, if (row.archived) "Unarchive" else "Archive")),
        listOf(MenuRow(SessionMenuItem.DELETE, "Delete Chat", destructive = true)),
    )
}

// ---- A Bots row -------------------------------------------------------------------------------------------------

enum class BotMenuItem { TALK, MEMO, PIN, INFO, FACE, NEW_CHAT, VIEW_SESSIONS, SCREEN, MUTE, UNREAD, SHOW, CHATS_UNDER, MORE, EDIT, MOVE, HIDE, WATCH_BROWSER }

/** A bot row's hold menu, iPhone layout: tiles, then groups separated by a line; More ›'s rows. */
data class BotMenu(
    val tiles: List<MenuRow<BotMenuItem>>,
    val groups: List<List<MenuRow<BotMenuItem>>>,
    val more: List<MenuRow<BotMenuItem>>,
)

/**
 * A bot row's long-press menu (upstream `BotsOrganizer.menuNodes`, iPhone): Talk · Memo · Pin tiles; Bot Info, Change
 * Face, New Chat, View Sessions, the Screen entry; Mute ›, Mark as Read/Unread, Chats Under <bot> ›, More › (Edit Bot,
 * Move to Section ›, Hide from Bots). A hidden bot offers Show in Bots in the read toggle's place (the toggle moves into
 * More), and no Pin, View Sessions or Chats Under. [screen] is the Screen entry's title (View Screen, Watch Screen or
 * Latest Screenshots), null for none. [browser]: More › starts with Watch Browser (a gateway that can have one).
 */
object BotMenuModel {
    fun menu(bot: Bot, unread: Boolean = false, muted: Boolean = false, screen: String? = null, browser: Boolean = false): BotMenu {
        val hidden = bot.meta.hidden
        val tiles = buildList {
            add(MenuRow(BotMenuItem.TALK, "Talk"))
            add(MenuRow(BotMenuItem.MEMO, "Memo"))
            // A hidden bot's pin would show nowhere: it offers Show in Bots, not Pin (an existing pin can still go).
            if (!hidden || bot.meta.pinned) add(MenuRow(BotMenuItem.PIN, if (bot.meta.pinned) "Unpin" else "Pin"))
        }
        val info = buildList {
            add(MenuRow(BotMenuItem.INFO, "Bot Info"))
            add(MenuRow(BotMenuItem.FACE, "Change Face"))
            add(MenuRow(BotMenuItem.NEW_CHAT, "New Chat"))
            if (!hidden) add(MenuRow(BotMenuItem.VIEW_SESSIONS, "View Sessions"))
            screen?.let { add(MenuRow(BotMenuItem.SCREEN, it)) }
        }
        val read = MenuRow(BotMenuItem.UNREAD, if (unread) "Mark as Read" else "Mark as Unread")
        val status = listOf(
            MenuRow(BotMenuItem.MUTE, if (muted) "Unmute" else "Mute"),
            if (hidden) MenuRow(BotMenuItem.SHOW, "Show in Bots") else read,
        )
        val place = buildList {
            if (!hidden) add(MenuRow(BotMenuItem.CHATS_UNDER, "Chats Under ${bot.name}"))
            add(MenuRow(BotMenuItem.MORE, "More"))
        }
        val more = buildList {
            if (browser) add(MenuRow(BotMenuItem.WATCH_BROWSER, "Watch Browser"))
            add(MenuRow(BotMenuItem.EDIT, "Edit Bot"))
            add(MenuRow(BotMenuItem.MOVE, "Move to Section"))
            add(if (hidden) read else MenuRow(BotMenuItem.HIDE, "Hide from Bots"))
        }
        return BotMenu(tiles, listOf(info, status, place), more)
    }
}

// ---- A message's hold menu --------------------------------------------------------------------------------------

enum class MessageMenuItem { COPY, SHARE, SELECT_TEXT, SEND_AGAIN, DELETE }
enum class MessageKind { YOU, REPLY }

object MessageMenuModel {
    /** Your bubble, a reply (the chat's bot or a delivery), or nothing (system notices and errors-only rows). */
    fun kind(m: ChatMessage): MessageKind? = when {
        m.systemNotice || m.role == ChatMessage.Role.SYSTEM -> null
        m.parts.none { it is Part.Text && it.text.isNotBlank() } -> null
        m.role == ChatMessage.Role.USER -> MessageKind.YOU
        else -> MessageKind.REPLY
    }

    /** Still being written: everything but Copy and Select Text waits. */
    fun streaming(m: ChatMessage) = m.pending || m.parts.any { it is Part.Text && it.open }

    private fun row(id: MessageMenuItem, title: String, streaming: Boolean, destructive: Boolean = false) =
        MenuRow(id, title, disabled = streaming && id != MessageMenuItem.COPY && id != MessageMenuItem.SELECT_TEXT, destructive = destructive)

    /** Tiles: yours Copy; a reply's Copy and Share. */
    fun tiles(kind: MessageKind, streaming: Boolean): List<MenuRow<MessageMenuItem>> = when (kind) {
        MessageKind.YOU -> listOf(row(MessageMenuItem.COPY, "Copy", streaming))
        MessageKind.REPLY -> listOf(row(MessageMenuItem.COPY, "Copy", streaming), row(MessageMenuItem.SHARE, "Share", streaming))
    }

    /** Select Text; on your unconfirmed send, Send Again and Delete. */
    fun rows(kind: MessageKind, streaming: Boolean, undelivered: Boolean): List<MenuRow<MessageMenuItem>> = buildList {
        add(row(MessageMenuItem.SELECT_TEXT, "Select Text", streaming))
        if (kind == MessageKind.YOU && undelivered) {
            add(row(MessageMenuItem.SEND_AGAIN, "Send Again", streaming))
            add(row(MessageMenuItem.DELETE, "Delete", streaming, destructive = true))
        }
    }
}
