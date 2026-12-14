package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.sessions.SessionLatestRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A live voice chat's words kept with the chat, and a bot's question asked by the voice (upstream VoiceChatRecordTests, GPTLiveTests). */
class VoiceChatRecordTest {
    private fun fragment(user: Boolean, text: String, at: Int = 0) =
        LiveTranscriptFragment(if (user) LiveTranscriptFragment.Speaker.USER else LiveTranscriptFragment.Speaker.ASSISTANT, text, at, at)

    private fun turns(vararg pieces: Pair<Boolean, String>): List<VoiceChatRecord.Turn> {
        val out = ArrayList<VoiceChatRecord.Turn>()
        pieces.forEach { VoiceChatRecord.add(fragment(it.first, it.second), out) }
        return out
    }

    @Test fun piecesOfOneSpeakerAreOneTurn() {
        val said = turns(false to "Hi ", false to "there.", true to "What's on ", true to "my calendar?", false to "Two things.")
        assertEquals(3, said.size)
        assertEquals(listOf("Hi there.", "What's on my calendar?", "Two things."), VoiceChatRecord.settled(said).map { it.text })
    }

    @Test fun separateSentencesGetCleanSpacingWithoutBreakingDecimalsInitialsLinksOrJitter() {
        val said = ArrayList<VoiceChatRecord.Turn>()
        listOf("Checking now.", "The park trail opens at nine.", "\"Done.\"", "Next item.").forEach { VoiceChatRecord.add(fragment(false, it), said) }
        listOf("Check the U.", "S.", "Army calen", "dar at example.", "com for $4.", "99 and v3.", "14 [Guide]", "(https://example.com). Plan B.", "Then done.", "3 items.")
            .forEach { VoiceChatRecord.add(fragment(true, it), said) }
        val settled = VoiceChatRecord.settled(said)
        assertEquals(2, settled.size)
        assertEquals("Checking now. The park trail opens at nine. \"Done.\" Next item.", settled[0].text)
        assertEquals("Check the U.S. Army calendar at example.com for $4.99 and v3.14 [Guide](https://example.com). Plan B. Then done. 3 items.", settled[1].text)
    }

    @Test fun theMessageOpensWithItsMarkAndReadsBack() {
        val said = turns(false to "Hi there.", true to "What's on my calendar?", false to "Two things: lunch at noon and a call at three.")
        val message = VoiceChatRecord.message(said, 252.0)!!
        assertTrue(message.startsWith("[Voice chat transcript · 4:12]\n(From the app"))
        assertTrue(message.contains("reply with exactly NO_REPLY"))
        assertTrue(message.contains("[folded: none]"))
        assertTrue(message.contains("\nUser: What's on my calendar?\nVoice assistant: Two things"))
        val found = VoiceChatRecord.parse(message)!!
        assertEquals("Voice Chat · 4:12", found.title)
        assertEquals("Voice: Hi there.\n\nYou: What's on my calendar?\n\nVoice: Two things: lunch at noon and a call at three.", found.words)
        assertFalse(found.words.contains("From the app"))
        assertFalse(found.words.contains("folded"))
        assertTrue(VoiceChatRecord.isRecord(message))
    }

    @Test fun nothingIsSentWhenThePersonSaidNothingOrOnlyStop() {
        assertNull(VoiceChatRecord.message(emptyList(), 10.0))
        assertNull(VoiceChatRecord.message(turns(false to "Hello, I'm here."), 10.0))
        assertNull(VoiceChatRecord.message(turns(false to "Hello.", true to " Stop. "), 10.0))
        assertNull(VoiceChatRecord.message(turns(true to "   "), 10.0))
    }

    @Test fun aLongConversationKeepsItsNewestPart() {
        val pieces = (0 until 400).map { (it % 2 == 0) to ("Turn number $it " + "word ".repeat(30)) }.toTypedArray()
        val message = VoiceChatRecord.message(turns(*pieces), 3_700.0)!!
        assertTrue(message.length < VoiceChatRecord.MAX_CHARS + 1_000)
        assertTrue(message.contains(VoiceChatRecord.CUT_NOTE))
        assertTrue(message.contains("Turn number 399"))
        assertFalse(message.contains("Turn number 0 "))
        assertEquals("Voice Chat · 1:01:40", VoiceChatRecord.parse(message)?.title)
    }

    @Test fun ordinaryMessagesAreNotRecords() {
        assertNull(VoiceChatRecord.parse("What did we say in the voice chat?"))
        assertNull(VoiceChatRecord.parse("[Voice chat transcript and more words"))
        assertFalse(VoiceChatRecord.isRecord("[Voice chat transcripts are great]"))
    }

    /** The next voice chat is told what was said, not the note written for the bot; the bot's NO_REPLY is not seeded. */
    @Test fun theNextVoiceChatHearsTheWordsOnly() {
        val message = VoiceChatRecord.message(turns(true to "Book the dentist for Friday.", false to "Done."), 65.0)!!
        fun m(id: String, role: ChatMessage.Role, text: String) = ChatMessage(id, role, listOf(Part.Text(text)), timestamp = 100.0)
        val seed = Talk.seedTurns(listOf(m("m1", ChatMessage.Role.USER, message), m("m2", ChatMessage.Role.ASSISTANT, "NO_REPLY"), m("m3", ChatMessage.Role.USER, "And the vet?")))
        assertEquals(2, seed.size)
        assertEquals("(Said in an earlier voice chat) You: Book the dentist for Friday.\n\nVoice: Done.", seed[0].text)
        assertFalse(seed[0].text.contains("NO_REPLY"))
        assertEquals("And the vet?", seed[1].text)
    }

    /** A chat's preview passes over the record and the bot's silent answer to it. */
    @Test fun previewsSkipTheRecord() {
        val message = VoiceChatRecord.message(turns(true to "Book the dentist.", false to "Done."), 65.0)!!
        fun row(id: Int, role: String, text: String) = buildJsonObject { put("id", id); put("role", role); put("content", JsonPrimitive(text)) }
        val rows = listOf(row(1, "user", "Remind me about lunch"), row(2, "assistant", "Sure, at noon."), row(3, "user", message), row(4, "assistant", "NO_REPLY"))
        assertEquals("Sure, at noon." to "assistant", SessionLatestRules.latest(rows))
    }

    @Test fun aSpokenAnswerNamesTheChoice() {
        val question = Ask.Question("a", "Do you mean a government shutdown, an outage, or something else?",
            listOf("Government shutdown", "Internet or power outage", "Something in the news"), false)
        assertEquals("Before I can go on, I need to know: Do you mean a government shutdown, an outage, " +
            "or something else? The choices are: Government shutdown, Internet or power outage, or Something in the news.", VoiceQuestionText.spoken(listOf(question)))
        assertEquals("Government shutdown", VoiceQuestionText.answer("the government shutdown.", question))
        assertEquals("Internet or power outage", VoiceQuestionText.answer("I meant the internet or power outage one", question))
        assertEquals("Government shutdown", VoiceQuestionText.answer("The first one", question))
        assertEquals("Internet or power outage", VoiceQuestionText.answer("option two", question))
        assertEquals("Something in the news", VoiceQuestionText.answer("the last one", question))
        assertEquals("No, I mean whether the store closes early", VoiceQuestionText.answer("No, I mean whether the store closes early", question))
        val open = Ask.Question("b", "Which city?", emptyList(), false)
        assertEquals("Before I can go on, I need to know: Which city?", VoiceQuestionText.spoken(listOf(open)))
        assertEquals("Austin", VoiceQuestionText.answer("  Austin ", open))
        // A recommended choice is named without its mark, and sent without it.
        val marked = Ask.Question("c", "Which size?", listOf("Small (Recommended)", "Large"), false)
        assertEquals("Small", VoiceQuestionText.answer("small please", marked))
    }

    @Test fun botInfoNamesTheBotsOwnVoice() {
        val config = buildJsonObject { put("voice", buildJsonObject { put("gpt_live", buildJsonObject { put("voice", "cedar") }) }) }
        assertNull(LiveVoices.botValue(TalkEngine.GPT_LIVE, null))
        assertEquals(LiveVoices.name("cedar", TalkEngine.GPT_LIVE), LiveVoices.botValue(TalkEngine.GPT_LIVE, config))
        assertEquals("Text to Speech", LiveVoices.botValue(TalkEngine.STANDARD, config))
        assertEquals("Heard the next time you talk with Ivy. Your other bots keep their voices.", LiveVoices.botFooter("Ivy"))
        assertNotNull(LiveVoices.key(TalkEngine.GPT_LIVE))
    }

    @Test fun theElevenLabsRowNamesTheVoice() {
        val names = net.sitekings.hermeshq.ui.voice.ElevenLabsVoiceNames
        assertEquals("Not Set", names.label(""))
        names.remember(listOf(LiveVoiceGateway.Voice("Rachel", "voice-example-1")))
        assertEquals("Rachel", names.label("voice-example-1"))
        assertEquals("custom-example", names.label("custom-example"))
    }
}
