package net.sitekings.hermeshq.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Ported from upstream Tests/Voice/LiveWordsTidyTests.swift (docs/spec/3x-live-words.md §2.1, §5): "uh" and "um" left
 * out, the person's fixes and names written, fixes learned from words fixed in review. The vectors are iOS's own.
 */
class LiveWordsTidyTest {
    private val tidy = LiveWordsTidy(
        fixes = listOf(WordFix("Kua", "CUA"), WordFix("from mountain", "for Robin")),
        names = LiveWordsTidy.builtInNames + listOf("Ivy", "Home"),
    )

    @Test fun fillersAreLeftOutAndTheSentenceStillReads() {
        assertEquals("So where exactly are the calls? And scored by an AI.", tidy.apply("So where exactly are the calls? And, uh, scored by an AI."))
        assertEquals("Yeah, I'm okay with that.", tidy.apply("Uh, yeah, I'm okay with that."))
        assertEquals(
            "I need you to find there's a realistic toy robot. Toy that I need.",
            tidy.apply("I need you to find there's a realistic toy robot. Uh, toy that I need."),
        )
        assertEquals("I think.", tidy.apply("I think, um."))
        assertEquals("", tidy.apply("Um"))
        assertEquals("", tidy.apply("Ummm, erm, uhm"))
    }

    @Test fun namesHeardAsOtherWordsAreWrittenAsNames() {
        assertEquals(
            "If that crash has not been fixed yet, create a Claude Code session on my desktop to look into it.",
            tidy.apply("If that crash has not been fixed yet, create a, uh, clawed code session on my desktop to look into it."),
        )
        assertEquals(
            "Have we had any recent crashes or TestFlight feedback submitted that we have not reviewed?",
            tidy.apply("Have we had any recent crashes or test flight feedback submitted that we have not reviewed?"),
        )
        assertEquals("Use Claude Code and the TestFlight build on my iPhone.", tidy.apply("Use cloud code and the testflight build on my iphone."))
        assertEquals("Open the GitHub page and ChatGPT.", tidy.apply("Open the github page and chat gpt."))
        assertEquals("Ask Hermes about the Home Assistant setup.", tidy.apply("Ask Hermes about the home assistant setup."))
    }

    @Test fun everydayWordsThatSoundLikeANameAreLeftAlone() {
        // "her mess" sounds like Hermes, and "Home" is a bot's name: one-word names are only cased when they have their
        // own casing, and sounds are matched for names of two words or more.
        assertEquals("Go home and tidy the kitchen, some of it.", tidy.apply("Go home and tidy the kitchen, some of it."))
        assertEquals("Code the cloud function.", tidy.apply("Code the cloud function."))
    }

    @Test fun thePersonsFixesAreWritten() {
        assertEquals(
            "I need you to always remember that you, that you can use, CUA, like that.",
            tidy.apply("I need you to always remember that you, that you can use, Kua, like that."),
        )
        assertEquals(
            "Can you make me an image of a rainbow with a bunch of hearts all over the page, for Robin to color?",
            tidy.apply("Can you make me an image of, um, a rainbow with a bunch of hearts all over the page, from mountain to color?"),
        )
        // A fix never reaches across a sentence's end.
        assertEquals("Go from. Mountain air is cold.", tidy.apply("Go from. Mountain air is cold."))
    }

    @Test fun shownWordsAreTidiedTooButTheNewestStayPending() {
        val shown = tidy.apply(LiveWordsText(settled = "Uh, start a", pending = "clawed code session"))
        assertEquals("Start a Claude Code session", shown.all)
        assertTrue(shown.pending.isNotEmpty())
    }

    @Test fun soundKeysMatchWhatTheEngineMishears() {
        assertEquals(Phonetic.key("Claude"), Phonetic.key("clawed"))
        assertEquals(Phonetic.key("Claude"), Phonetic.key("cloud"))
        assertEquals(Phonetic.key("night"), Phonetic.key("knight"))
        assertNotEquals(Phonetic.key("Skellington"), Phonetic.key("Skeleton"))
        assertNotEquals(Phonetic.key("Hermes"), Phonetic.key("her"))
    }

    // WordFixLessonTests

    @Test fun aFixedNameIsLearned() {
        assertEquals(listOf(WordFix("Kua", "CUA")), WordFixes.lessons("you can use, Kua, like that", "you can use, CUA, like that"))
        assertEquals(listOf(WordFix("from mountain", "for Robin")), WordFixes.lessons("the page, from mountain to color?", "the page, for Robin to color?"))
        assertEquals(listOf(WordFix("Skeleton", "Skellington")), WordFixes.lessons("a Jack Skeleton toy", "a Jack Skellington toy"))
    }

    @Test fun everydayEditsAreNotLearned() {
        // Rewording one memo isn't a fix for every memo.
        assertTrue(WordFixes.lessons("Can you check it", "Can we check it").isEmpty())
        assertTrue(WordFixes.lessons("Send it to him", "Send it to her now").isEmpty())
        assertTrue(WordFixes.lessons("same words", "same words").isEmpty())
        assertTrue(WordFixes.lessons("Ask Ivy", "").isEmpty())
        // Two sentences joined: the second one's first word made lowercase is no fix.
        assertTrue(WordFixes.lessons("That's done. Tomorrow we ship", "That's done, tomorrow we ship").isEmpty())
    }

    @Test fun learnedFixesAreAppliedLongestFirst() {
        val t = LiveWordsTidy(listOf(WordFix("kua", "Kuah"), WordFix("Jack Skeleton", "Jack Skellington")), emptyList())
        assertEquals("Ask Kuah about Jack Skellington.", t.apply("Ask kua about Jack Skeleton."))
    }

    /** The listener the recognizer's words go through: what it settles on is tidied as what it shows is. */
    @Test fun theListenersSettledWordsAreTidied() = runBlocking {
        var finished = false
        val inner = object : LiveWordsListener {
            override fun feed(samples: ShortArray, count: Int) = Unit
            override suspend fun finish(): String { finished = true; return "Um, open clawed code" }
            override fun cancel() = Unit
        }
        val tidied = TidiedLiveWords(inner, LiveWordsTidy(emptyList(), LiveWordsTidy.builtInNames))
        assertEquals("Open Claude Code", tidied.finish())
        assertTrue(finished)
    }

    @Test fun theVocabularyHoldsTheBotsNamesOnceAfterTheAppsOwn() {
        val kept = LiveWordsVocabulary.botNames
        try {
            LiveWordsVocabulary.botNames = { listOf("Ivy", "Hermes") }
            val names = LiveWordsVocabulary.tidy().names
            assertEquals(LiveWordsTidy.builtInNames + "Ivy", names)
            assertEquals("Ask Ivy about the Home Assistant.", LiveWordsVocabulary.tidy().apply("Ask Ivy about the home assistant."))
        } finally {
            LiveWordsVocabulary.botNames = kept
        }
    }

    @Test fun theStoredShapeIsIosOwn() {
        val json = WordFixes.encode(listOf(WordFix("Kua", "CUA")))
        assertEquals("""[{"heard":"Kua","meant":"CUA"}]""", json)
        assertEquals(listOf(WordFix("Kua", "CUA")), WordFixes.decode(json))
        assertTrue(WordFixes.decode("not json").isEmpty())
        assertEquals(listOf(WordFix("a", "b")), WordFixes.decode("""[{"heard":"a","meant":"b"},{"heard":1},"x"]"""))
    }

    // Language (upstream LiveWordsEngine.wanted / choices / allChoices / automaticName)

    @Test fun theChosenLanguageComesFirstThenThePhonesEachOnce() {
        val wanted = LiveWordsLanguage.wanted("pt-BR", listOf("en-US", "pl-PL", "en-US", "emoji"), Locale.forLanguageTag("en-GB"))
        assertEquals(listOf("pt-BR", "en-US", "pl-PL", "en-GB"), wanted.map { it.toLanguageTag() })
        assertEquals(listOf("en-US"), LiveWordsLanguage.wanted("", listOf("en-US"), Locale.forLanguageTag("en-US")).map { it.toLanguageTag() })
        // Only the phone's first four are asked for.
        val many = LiveWordsLanguage.wanted(null, listOf("en-US", "pl-PL", "de-DE", "fr-FR", "it-IT"), Locale.ROOT).map { it.toLanguageTag() }
        assertFalse("it-IT" in many)
    }

    @Test fun languagesAreOfferedByNameThePhonesFirst() {
        val mine = LiveWordsLanguage.choices(listOf("en-US", "pl-PL"), Locale.US)
        assertEquals(listOf(LiveWordsLanguage.Choice("en-US", "English (United States)"), LiveWordsLanguage.Choice("pl-PL", "Polish (Poland)")), mine)
        val all = LiveWordsLanguage.allChoices(mine, listOf("pt-BR", "en-US", "de-DE"), Locale.US)
        assertEquals(listOf("en-US", "pl-PL", "de-DE", "pt-BR"), all.map { it.id })
        assertEquals("Portuguese (Brazil)", LiveWordsLanguage.name("pt-BR", all, Locale.US))
        assertEquals("French (France)", LiveWordsLanguage.name("fr-FR", all, Locale.US))
    }

    @Test fun automaticNamesTheLanguageItMeansNow() {
        assertEquals("Polish", LiveWordsLanguage.automaticName(listOf("pl-PL", "en-US"), Locale.US, Locale.US))
        assertEquals("Automatic (Polish)", LiveWordsLanguage.automaticTitle("Polish"))
        assertEquals("Automatic", LiveWordsLanguage.automaticTitle(null))
    }
}
