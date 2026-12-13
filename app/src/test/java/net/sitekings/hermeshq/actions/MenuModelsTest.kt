package net.sitekings.hermeshq.actions

import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.SessionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuModelsTest {
    private fun titles(rows: List<MenuRow<*>>) = rows.map { it.title }

    @Test fun theChatMoreMenuByUse() {
        val c = ChatMenuModel.compact(ChatMenuState())
        assertEquals(listOf("Pin", "Archive", "Share"), titles(c.tiles))
        assertEquals("Rename…", c.rename?.title)
        assertEquals(listOf("Mark as Unread"), titles(c.more))
        assertEquals("Delete Chat", c.delete?.title)
        assertTrue(c.delete!!.destructive)
    }

    @Test fun aBotChatOffersNoRenameArchiveOrDelete() {
        val c = ChatMenuModel.compact(ChatMenuState(pinned = true, unread = true, botChat = true))
        assertEquals(listOf("Unpin", "Share"), titles(c.tiles))
        assertNull(c.rename)
        assertNull(c.delete)
        assertEquals(listOf("Mark as Read"), titles(c.more))
    }

    @Test fun anEmptyChatHasNothingToShareOrMarkUnread() {
        val c = ChatMenuModel.compact(ChatMenuState(empty = true, archived = true))
        assertEquals(listOf("Pin", "Unarchive"), titles(c.tiles))
        assertTrue(c.more.isEmpty())
    }

    @Test fun writesWaitForTheGatewayButShareDoesNot() {
        val all = ChatMenuModel.all(ChatMenuState(offline = true))
        assertEquals(listOf("Share"), titles(all.filter { !it.disabled }))
    }

    private fun row(pinned: Boolean = false, unread: Boolean = false, archived: Boolean = false) =
        SessionRow("s-garden", "Garden plan", null, null, "default", 1.0, 2.0, 4, null, pinned, unread, archived, "recent")

    @Test fun aSessionRowMenu() {
        assertEquals(listOf(listOf("Pin", "Mark Unread", "Share"), listOf("Rename…", "Copy Chat ID"), listOf("Archive"), listOf("Delete Chat")),
            SessionMenuModel.sections(row()).map(::titles))
        assertEquals(listOf("Unpin", "Mark Read", "Share"), titles(SessionMenuModel.sections(row(pinned = true, unread = true))[0]))
        assertEquals(listOf("Unarchive"), titles(SessionMenuModel.sections(row(archived = true))[2]))
    }

    private fun bot(meta: BotMeta) = Bot("ivy", false, "Ivy", null, null, null, false, null, meta, null)

    @Test fun aBotRowMenu() {
        val shown = BotMenuModel.menu(bot(BotMeta()))
        assertEquals(listOf("Talk", "Memo", "Pin"), titles(shown.tiles))
        assertEquals(listOf("Bot Info", "Change Face", "New Chat", "View Sessions"), titles(shown.groups[0]))
        assertEquals(listOf("Mute", "Mark as Unread"), titles(shown.groups[1]))
        assertEquals(listOf("Chats Under Ivy", "More"), titles(shown.groups[2]))
        assertEquals(listOf("Edit Bot", "Move to Section", "Hide from Bots"), titles(shown.more))
        val hidden = BotMenuModel.menu(bot(BotMeta(hidden = true)), unread = true, muted = true)
        assertEquals(listOf("Talk", "Memo"), titles(hidden.tiles))
        assertEquals(listOf("Bot Info", "Change Face", "New Chat"), titles(hidden.groups[0]))
        assertEquals(listOf("Unmute", "Show in Bots"), titles(hidden.groups[1]))
        assertEquals(listOf("More"), titles(hidden.groups[2]))
        assertEquals("Mark as Read", hidden.more.last().title)
        assertEquals("Unpin", BotMenuModel.menu(bot(BotMeta(hidden = true, pinned = true))).tiles.last().title)
    }

    private fun msg(role: ChatMessage.Role, text: String, open: Boolean = false, unconfirmed: Boolean = false, notice: Boolean = false) =
        ChatMessage("m1", role, listOf(Part.Text(text, open = open)), unconfirmed = unconfirmed, systemNotice = notice)

    @Test fun aMessageHoldMenu() {
        val you = msg(ChatMessage.Role.USER, "hi")
        assertEquals(MessageKind.YOU, MessageMenuModel.kind(you))
        assertEquals(listOf("Copy"), titles(MessageMenuModel.tiles(MessageKind.YOU, false)))
        assertEquals(listOf("Select Text"), titles(MessageMenuModel.rows(MessageKind.YOU, false, undelivered = false)))
        val failed = MessageMenuModel.rows(MessageKind.YOU, false, undelivered = true)
        assertEquals(listOf("Select Text", "Send Again", "Delete"), titles(failed))
        assertTrue(failed.last().destructive)
        assertEquals(listOf("Copy", "Share"), titles(MessageMenuModel.tiles(MessageKind.REPLY, false)))
        assertEquals(listOf("Select Text"), titles(MessageMenuModel.rows(MessageKind.REPLY, false, undelivered = true)))
    }

    @Test fun aStreamingReplyOnlyCopiesAndSelects() {
        val live = msg(ChatMessage.Role.ASSISTANT, "Writing", open = true)
        assertTrue(MessageMenuModel.streaming(live))
        val tiles = MessageMenuModel.tiles(MessageKind.REPLY, true)
        assertEquals(listOf(false, true), tiles.map { it.disabled })
        assertEquals(listOf(false), MessageMenuModel.rows(MessageKind.REPLY, true, false).map { it.disabled })
    }

    @Test fun noticesAndEmptyRowsHaveNoMenu() {
        assertNull(MessageMenuModel.kind(msg(ChatMessage.Role.SYSTEM, "Model changed")))
        assertNull(MessageMenuModel.kind(msg(ChatMessage.Role.ASSISTANT, "x", notice = true)))
        assertNull(MessageMenuModel.kind(msg(ChatMessage.Role.ASSISTANT, "  ")))
    }
}
