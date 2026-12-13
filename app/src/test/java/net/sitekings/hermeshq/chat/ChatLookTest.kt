package net.sitekings.hermeshq.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.settings.Backdrop
import net.sitekings.hermeshq.settings.BackdropPhotos
import net.sitekings.hermeshq.settings.BackdropPreset
import net.sitekings.hermeshq.settings.BackdropSource
import net.sitekings.hermeshq.settings.BotMessageColour
import net.sitekings.hermeshq.settings.BubbleStyle
import net.sitekings.hermeshq.settings.ChatLookPrefs
import net.sitekings.hermeshq.settings.ChatSwipeLeft
import net.sitekings.hermeshq.settings.ComposerStyle
import net.sitekings.hermeshq.settings.LinkBrowser
import net.sitekings.hermeshq.settings.MessageColour
import net.sitekings.hermeshq.settings.MessageColourPreset
import net.sitekings.hermeshq.settings.SendWhileBusy
import net.sitekings.hermeshq.settings.ThinkingDrive
import net.sitekings.hermeshq.ui.chat.ChatLinkHandler
import net.sitekings.hermeshq.ui.chat.ChatLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Reactions, threads and the chat look (Appearance › Chats, Settings › Chat), against upstream's rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatLookTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun msg(id: String, role: ChatMessage.Role, text: String, row: Long? = null, at: Double? = null, pending: Boolean = false) =
        ChatMessage(id, role, if (text.isEmpty()) emptyList() else listOf(Part.Text(text)), timestamp = at, rowId = row, pending = pending)

    private fun reaction(emoji: String, author: String, at: Double? = null) = buildJsonObject {
        put("emoji", emoji); put("author", author); at?.let { put("at", it) }
    }

    // ---- Message Reactions ---------------------------------------------------------------------------------------

    @Test fun decodeKeepsOnePerAuthorAndSkipsJunk() {
        val list = buildJsonArray {
            add(reaction("👍", "user", 1.0))
            add(reaction("❤️", "USER", 2.0))
            add(reaction("😂", "assistant", 3.0))
            add(buildJsonObject { put("author", "user") })
            add(JsonPrimitive("nope"))
            add(reaction("   ", "assistant"))
        }
        val out = MessageReactions.decode(list)
        assertEquals(listOf("❤️" to "user", "😂" to "assistant"), out.map { it.emoji to it.author })
        assertTrue(out.first().isMine)
        assertEquals(emptyList<MessageReaction>(), MessageReactions.decode(JsonNull))
    }

    @Test fun fromRowReadsReactionsOrDisplayMetadata() {
        val direct = buildJsonObject { put("reactions", buildJsonArray { add(reaction("👍", "user")) }) }
        assertEquals("👍", MessageReactions.fromRow(direct).single().emoji)
        val meta = buildJsonObject { put("display_metadata", buildJsonObject { put("reactions", buildJsonArray { add(reaction("❓", "assistant")) }) }) }
        assertEquals("❓", MessageReactions.fromRow(meta).single().emoji)
        val legacy = buildJsonObject { put("display_metadata", """{"reactions":[{"emoji":"‼️","author":"assistant"}]}""") }
        assertEquals("‼️", MessageReactions.fromRow(legacy).single().emoji)
        assertEquals(emptyList<MessageReaction>(), MessageReactions.fromRow(buildJsonObject { put("display_metadata", "{broken") }))
    }

    @Test fun applyingTogglesAndReplaces() {
        val start = listOf(MessageReaction("😂", "assistant", 1.0))
        val liked = MessageReactions.applying(start, "👍", at = 5.0)
        assertEquals(listOf("😂", "👍"), liked.map { it.emoji })
        val loved = MessageReactions.applying(liked, "❤️", at = 6.0)
        assertEquals(listOf("😂", "❤️"), loved.map { it.emoji })
        assertEquals(start, MessageReactions.applying(loved, "❤️"))
        assertEquals(start, MessageReactions.applying(loved, null))
    }

    @Test fun mergeKeepsTheNewerPerAuthor() {
        val a = listOf(MessageReaction("👍", "user", 10.0))
        assertEquals("👍", MessageReactions.merge(a, listOf(MessageReaction("❤️", "user", 5.0))).single().emoji)
        assertEquals("❤️", MessageReactions.merge(a, listOf(MessageReaction("❤️", "user", 11.0))).single().emoji)
        assertEquals(2, MessageReactions.merge(a, listOf(MessageReaction("❤️", "assistant"))).size)
    }

    @Test fun chipsSpokenAndParams() {
        val list = listOf(MessageReaction("👍", "user"), MessageReaction("👍", "assistant"), MessageReaction("❓", "assistant"))
        val chips = MessageReactions.chips(list)
        assertEquals(listOf(ReactionChip("👍", 2, true), ReactionChip("❓", 1, false)), chips)
        assertEquals("Reactions: Thumbs Up from you, Thumbs Up from Ivy, Question Mark from Ivy", MessageReactions.spoken(list, "Ivy"))
        val byRow = MessageReactions.reactParams("👍", 42L, "assistant")
        assertEquals(JsonPrimitive(42L), byRow["row_id"]); assertNull(byRow["newest_role"]); assertEquals(JsonPrimitive("user"), byRow["author"])
        val retract = MessageReactions.reactParams(null, null, "user")
        assertEquals(JsonNull, retract["emoji"]); assertEquals(JsonPrimitive("user"), retract["newest_role"])
        val (back, row) = MessageReactions.answer(buildJsonObject { put("row_id", 7); put("reactions", buildJsonArray { add(reaction("👍", "user")) }) })
        assertEquals(7L, row); assertEquals("👍", back.single().emoji)
        assertEquals("display.message_reactions", MessageReactions.CONFIG_KEY)
    }

    @Test fun historyCarriesReactionsAndTheirRow() {
        val rows = listOf(
            buildJsonObject { put("id", 1); put("role", "user"); put("content", "Plan Friday?"); put("timestamp", 100.0)
                put("display_metadata", buildJsonObject { put("reactions", buildJsonArray { add(reaction("❤️", "assistant")) }) }) },
            buildJsonObject { put("id", 2); put("role", "assistant"); put("content", "Sure, here is a plan."); put("timestamp", 101.0)
                put("reactions", buildJsonArray { add(reaction("👍", "user")) }) },
        )
        val folded = HistoryFold.fold(rows)
        assertEquals("❤️", folded.first { it.role == ChatMessage.Role.USER }.reactions.single().emoji)
        val reply = folded.first { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("👍", reply.reactions.single().emoji)
        assertEquals(2L, reply.reactionTarget)
    }

    // ---- Threads ---------------------------------------------------------------------------------------------------

    @Test fun seedMergesTrimsAndClosesWithTheAnchor() {
        val messages = listOf(
            msg("a0", ChatMessage.Role.ASSISTANT, "Hello from Otto."),
            msg("u1", ChatMessage.Role.USER, "Book a table."),
            msg("u2", ChatMessage.Role.USER, "For two."),
            msg("a1", ChatMessage.Role.ASSISTANT, "Done: 7 pm at example.com Bistro.", row = 9),
            msg("a2", ChatMessage.Role.ASSISTANT, "", pending = true),
        )
        val rows = ThreadSeed.rows(messages, running = false, anchorRow = 9)
        assertEquals(listOf("user", "assistant"), rows.map { it.role })
        assertEquals("Book a table.\n\nFor two.", rows[0].text)
        assertTrue(rows[1].text.endsWith("[thread anchor: row 9]"))
        assertEquals(9L, ThreadSeed.anchorRow(rows[1].text))
        assertTrue(ThreadSeed.isClosingNote(rows[1].text))
        // A running reply: the closing note is its own row and says the main chat keeps that job.
        val running = ThreadSeed.rows(messages.take(3), running = true)
        assertEquals("assistant", running.last().role)
        assertTrue(running.last().text.contains("still working on that in the main chat"))
        assertEquals(emptyList<ThreadSeed.Row>(), ThreadSeed.rows(listOf(msg("a", ChatMessage.Role.ASSISTANT, "Hi")), false))
    }

    @Test fun seedStaysWithinItsBudget() {
        val long = "x".repeat(10_000)
        val messages = (0 until 60).map { i -> msg("m$i", if (i % 2 == 0) ChatMessage.Role.USER else ChatMessage.Role.ASSISTANT, "$i $long") }
        val rows = ThreadSeed.rows(messages, running = false)
        assertTrue(rows.size <= ThreadSeed.MAX_TURNS + 1)
        assertTrue(rows.all { it.text.length <= ThreadSeed.PER_ROW_CHARACTERS + 200 })
        assertTrue(rows.dropLast(1).sumOf { it.text.length } <= ThreadSeed.MAX_CHARACTERS)
        assertEquals("user", rows.first().role)
        assertTrue(ThreadSeed.clipped(long, 1_000).contains("[…]"))
        assertEquals(1_000, ThreadSeed.clipped(long, 1_000).length)
    }

    @Test fun createParamsNeverNameAParent() {
        val p = ThreadRules.createParams("ivy", listOf(ThreadSeed.Row("user", "Hi")), "/srv/demo")
        assertEquals("ivy", p["profile"]!!.let { (it as JsonPrimitive).content })
        assertNull(p["parent_session_id"])
        assertEquals("hidden", p["messages"]!!.jsonArray[0].jsonObject["display_kind"]!!.let { (it as JsonPrimitive).content })
        assertEquals("s-77", ThreadRules.createdId(buildJsonObject { put("stored_session_id", "s-77") }))
    }

    @Test fun anchorsOpenAndFold() {
        val list = listOf(
            msg("u1", ChatMessage.Role.USER, "First", row = 1, at = 10.0),
            msg("a1", ChatMessage.Role.ASSISTANT, "Answer", row = 2, at = 11.0),
            msg("u2", ChatMessage.Role.USER, "Second", row = 3, at = 20.0),
        )
        val byId = ChatThread("t1", null, 15.0, "a1", null, emptyList())
        val byRow = ChatThread("t2", "Bot Chat #2", 15.0, null, 2, emptyList())
        val byTime = ChatThread("t3", "Flight on Friday", 15.0, null, null, listOf(msg("x", ChatMessage.Role.USER, "Q")))
        assertEquals(1, ThreadRules.anchorIndex(byId, list))
        assertEquals(1, ThreadRules.anchorIndex(byRow, list))
        assertEquals(0, ThreadRules.anchorIndex(byTime, list))
        assertEquals(setOf(0, 1), ThreadRules.byAnchor(listOf(byId, byRow, byTime), list).keys)
        // Open while nothing the bot finished comes after it; folded once a later reply lands.
        assertTrue(ThreadRules.isOpen(byId, 1, list))
        assertFalse(ThreadRules.isOpen(byTime, 0, list))
        assertTrue(ThreadRules.isOpen(byTime, 0, list, running = true))
        assertEquals("Thread", ThreadRules.name(byRow))
        assertEquals("Flight on Friday · 1 message", ThreadRules.foldedLine(byTime))
        assertEquals(listOf(byTime), ThreadRules.unanchored(listOf(byTime), emptyList()))
    }

    @Test fun shownKeepsYourLastMessageOn() {
        val t = ChatThread("t", "Plan", 1.0, null, null, listOf(
            msg("1", ChatMessage.Role.USER, "a"), msg("2", ChatMessage.Role.ASSISTANT, "b"),
            msg("3", ChatMessage.Role.USER, "c"), msg("4", ChatMessage.Role.ASSISTANT, "d"),
        ))
        val (shown, earlier) = ThreadRules.shown(t)
        assertEquals(listOf("3", "4"), shown.map { it.id }); assertEquals(2, earlier)
        assertEquals("Plan" to "4 messages", ThreadRules.header(t))
    }

    @Test fun readDropsTheHiddenSeedAndHealsLegacyOnes() {
        val note = ThreadSeed.closingNote(false, 12)
        val hidden = listOf(
            buildJsonObject { put("id", 1); put("role", "user"); put("content", "old"); put("display_kind", "hidden") },
            buildJsonObject { put("id", 2); put("role", "assistant"); put("content", note); put("display_kind", "hidden") },
            buildJsonObject { put("id", 3); put("role", "user"); put("content", "In the thread"); put("timestamp", 5.0) },
        )
        val (messages, anchor) = ThreadRules.read(hidden)
        assertEquals(12L, anchor); assertEquals(listOf("In the thread"), messages.map { ThreadSeed.words(it) })
        val legacy = hidden.map { JsonObject(it - "display_kind") }
        val (healed, anchor2) = ThreadRules.read(legacy)
        assertEquals(12L, anchor2); assertEquals(listOf("In the thread"), healed.map { ThreadSeed.words(it) })
    }

    @Test fun threadLinksPersistPerAccount() {
        val store = ThreadLinks(context.getSharedPreferences("threads-test", Context.MODE_PRIVATE))
        val acct = "https://gw.example.com"
        store.add(acct, BotThreadLink("t1", "otto", "parent", 1.0, 4, "m4"))
        store.add(acct, BotThreadLink("t2", "otto", "other", 2.0))
        assertEquals(listOf("t1"), store.of(acct, "otto", "parent").map { it.storedId })
        assertTrue(store.isThread(acct, "otto", "t2"))
        assertFalse(store.isThread("https://other.example.com", "otto", "t2"))
        ThreadLinks.holdFirstSend("t1", "Hello")
        assertEquals("Hello", ThreadLinks.takeFirstSend("t1")); assertNull(ThreadLinks.takeFirstSend("t1"))
    }

    // ---- Appearance › Chats, Settings › Chat ----------------------------------------------------------------------

    private lateinit var prefs: ChatLookPrefs

    @Before fun fresh() {
        val sp = context.getSharedPreferences("chat-look-test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = ChatLookPrefs(sp, File(context.filesDir, "chat-look-test").apply { deleteRecursively(); mkdirs() })
    }

    @Test fun defaultsMatchUpstream() {
        assertEquals(18, prefs.bubbleCorners.value)
        assertEquals(BubbleStyle.SOLID, prefs.bubbleStyle.value)
        assertFalse(prefs.plainReplies.value)
        assertEquals(MessageColour.Theme, prefs.messageColour.value)
        assertEquals(ThinkingDrive.LIGHTSPEED, prefs.thinkingDrive.value)
        assertEquals(ComposerStyle.COMPACT, prefs.composerStyle.value)
        assertEquals(LinkBrowser.IN_APP, prefs.linkBrowser.value)
        assertEquals(ChatSwipeLeft.CHATS, prefs.chatSwipeLeft.value)
        assertEquals(SendWhileBusy.AUTO, prefs.sendWhileBusy.value)
        assertFalse(prefs.rememberFlash.value)
        assertNull(prefs.chatShows())
    }

    @Test fun settingsPersistUnderUpstreamKeys() {
        prefs.setBubbleCorners(40); prefs.setBubbleStyle(BubbleStyle.GLASS); prefs.setThinkingDrive(ThinkingDrive.AFTERBURNER)
        prefs.setComposerStyle(ComposerStyle.CLASSIC); prefs.setLinkBrowser(LinkBrowser.SYSTEM); prefs.setChatSwipeLeft(ChatSwipeLeft.THREADS)
        prefs.setSendWhileBusy(SendWhileBusy.QUEUE); prefs.setRememberFlash(true)
        prefs.setMessageColour(MessageColour.Preset(MessageColourPreset.TEAL))
        val sp = context.getSharedPreferences("chat-look-test", Context.MODE_PRIVATE)
        assertEquals(24, sp.getInt(ChatLookPrefs.KEY_BUBBLE_CORNERS, 0))
        assertEquals("default", sp.getString(ChatLookPrefs.KEY_LINKS, null))
        assertEquals("queue", sp.getString(ChatLookPrefs.KEY_SEND_WHILE_BUSY, null))
        val again = ChatLookPrefs(sp, File(context.filesDir, "chat-look-test"))
        assertEquals(24, again.bubbleCorners.value)
        assertEquals(BubbleStyle.GLASS, again.bubbleStyle.value)
        assertEquals(ThinkingDrive.AFTERBURNER, again.thinkingDrive.value)
        assertEquals(ComposerStyle.CLASSIC, again.composerStyle.value)
        assertEquals(ChatSwipeLeft.THREADS, again.chatSwipeLeft.value)
        assertTrue(again.rememberFlash.value)
        assertEquals(MessageColour.Preset(MessageColourPreset.TEAL), again.messageColour.value)
        again.resetAll()
        assertEquals(18, again.bubbleCorners.value); assertEquals(SendWhileBusy.AUTO, again.sendWhileBusy.value)
    }

    @Test fun messageColoursParseAndBotChoicesWin() {
        assertEquals(MessageColour.Custom(0x3A7DFF), MessageColour.from("#3A7DFF"))
        assertEquals(MessageColour.Theme, MessageColour.from("#12345"))
        assertNull(MessageColour.parseHex("#-12345")); assertNull(MessageColour.parseHex("3A7DFF0"))
        assertEquals(0xFF3A7DFF, MessageColour.Custom(0x3A7DFF).argb(false))
        val face = MessageColour.Face(0xFF078267)
        assertNull(BotMessageColour.effective(MessageColour.Theme, BotMessageColour.Choice.App, face))
        assertEquals(face, BotMessageColour.effective(MessageColour.BotFace, BotMessageColour.Choice.App, face))
        assertEquals(face, BotMessageColour.effective(MessageColour.Theme, BotMessageColour.Choice.Face, face))
        val teal = MessageColour.Preset(MessageColourPreset.TEAL)
        assertEquals(teal, BotMessageColour.effective(MessageColour.BotFace, BotMessageColour.Choice.Colour(teal), face))
        val acct = "https://gw.example.com"
        prefs.setBotColour(acct, "wren", BotMessageColour.Choice.Face)
        assertEquals(BotMessageColour.Choice.Face, prefs.botColour(acct, "wren"))
        assertEquals(BotMessageColour.Choice.App, prefs.botColour(acct, "juno"))
        prefs.setBotColour(acct, "wren", BotMessageColour.Choice.App)
        assertEquals(BotMessageColour.Choice.App, prefs.botColour(acct, "wren"))
    }

    @Test fun backgroundsFollowTheAppWhenAsked() {
        assertTrue(prefs.chatBackdrop.value.sameAsApp)
        prefs.setBackdropSource(true, BackdropSource.Preset(BackdropPreset.entries.first()))
        val shown = prefs.chatShows()!!
        assertEquals(BackdropSource.Preset(BackdropPreset.entries.first()), shown.source)
        assertEquals(Backdrop.defaultDim(false), shown.dim)
        prefs.setChatsUseAppBackground(false)
        assertNull(prefs.chatShows())
        prefs.setBackdropSource(false, BackdropSource.Colour(0x112233)); prefs.setBackdropDim(false, 500)
        assertEquals(80, prefs.chatShows()!!.dim)
        assertTrue(ChatLookPrefs.isFileName("photo-1.jpg")); assertFalse(ChatLookPrefs.isFileName("../x.jpg"))
        assertEquals(4, BackdropPhotos.sampleSize(12_000, 9_000)); assertEquals(1, BackdropPhotos.sampleSize(2_000, 1_000))
    }

    @Test fun reactionsSwitchIsWrittenOncePerBot() {
        val acct = "https://gw.example.com"
        assertNull(prefs.reactionsWritten(acct, "herald"))
        prefs.noteReactionsWritten(acct, "herald", true)
        assertEquals(true, prefs.reactionsWritten(acct, "herald"))
        assertNull(prefs.reactionsWritten(acct, "otto"))
    }

    @Test fun linksTintedAndEnums() {
        assertEquals("in-app", ChatLinkHandler.route("https://example.com/a", LinkBrowser.IN_APP))
        assertEquals("browser", ChatLinkHandler.route("https://example.com/a", LinkBrowser.SYSTEM))
        assertEquals("system", ChatLinkHandler.route("mailto:demo@example.com", LinkBrowser.IN_APP))
        assertEquals(BubbleStyle.SOLID, ChatLook(style = BubbleStyle.TINTED, hasBackground = false).appliedStyle)
        assertEquals(BubbleStyle.TINTED, ChatLook(style = BubbleStyle.TINTED, hasBackground = true).appliedStyle)
        assertEquals(SendWhileBusy.STEER, SendWhileBusy.from("steer")); assertEquals(SendWhileBusy.AUTO, SendWhileBusy.from("nope"))
        assertEquals(ComposerStyle.COMPACT, ComposerStyle.from(null)); assertEquals(ChatSwipeLeft.CHATS, ChatSwipeLeft.from("browser"))
        assertEquals(ThinkingDrive.CALM, ThinkingDrive.from("calm"))
    }
}
