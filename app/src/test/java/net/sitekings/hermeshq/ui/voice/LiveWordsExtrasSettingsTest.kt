package net.sitekings.hermeshq.ui.voice

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.voice.LiveWords
import net.sitekings.hermeshq.voice.LiveWordsSource
import net.sitekings.hermeshq.voice.LiveWordsText
import net.sitekings.hermeshq.voice.WordFix
import net.sitekings.hermeshq.voice.WordFixes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Voice › Live Words' Language and Word Fixes rows, the Word Fixes pages, and fixing words in review. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveWordsExtrasSettingsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun prefs() = context.getSharedPreferences("hq_voice_prefs", Context.MODE_PRIVATE)

    @Before fun clean() { prefs().edit().clear().commit(); LiveWords.resetForTests(); LiveWords.init(context) }
    @After fun reset() { prefs().edit().clear().commit(); LiveWords.resetForTests() }

    @Test fun languageAndWordFixesRowsShowUnderLiveWords() {
        WordFixes.add(WordFix("Kua", "CUA"))
        WordFixes.add(WordFix("clawed code", "Claude Code"))
        var opened = false
        rule.setContent { HermesTheme { LazyColumn { liveWordsItems(null) { opened = true } } } }
        rule.onNodeWithText("Language", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Automatic (English)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Word Fixes", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("2", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Word Fixes", useUnmergedTree = true).performClick()
        assertTrue(opened)

        // Picking a language keeps it under iOS's key; Automatic stores "".
        rule.onNodeWithText("Automatic (English)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("English (United States)", useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        rule.onNodeWithText("English (United States)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("en-US", LiveWords.language.value)
        assertEquals("en-US", prefs().getString(LiveWords.KEY_LANGUAGE, null))
        rule.onNodeWithText("Automatic (English)", useUnmergedTree = true).assertDoesNotExist()

        // Hermes writes the words in its own Speech to Text language: no Language row then; Word Fixes stays.
        LiveWords.setSource(LiveWordsSource.HERMES)
        rule.waitForIdle()
        rule.onNodeWithText("Language", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Word Fixes", useUnmergedTree = true).assertExists()
    }

    @Test fun theLanguageIsKeptAndAutomaticReadsBackAsNone() {
        LiveWords.setLanguage("pt-BR")
        LiveWords.resetForTests(); LiveWords.init(context)
        assertEquals("pt-BR", LiveWords.language.value)
        LiveWords.setLanguage(null)
        assertEquals("", prefs().getString(LiveWords.KEY_LANGUAGE, null))
        LiveWords.resetForTests(); LiveWords.init(context)
        assertNull(LiveWords.language.value)
    }

    @Test fun learnedFixesAreKeptNewestFirstWithoutRepeats() {
        assertEquals(1, WordFixes.learn("use Kua now", "use CUA now"))
        assertEquals(1, WordFixes.learn("use kua now", "use Kuah now")) // the same heard word: replaced
        WordFixes.add(WordFix("Jack Skeleton", "Jack Skellington"))
        assertEquals(listOf(WordFix("Jack Skeleton", "Jack Skellington"), WordFix("kua", "Kuah")), WordFixes.all.value)
        // Kept under iOS's key, read back on the next start.
        assertEquals(WordFixes.all.value, WordFixes.decode(prefs().getString(WordFixes.KEY, null)))
        WordFixes.resetForTests(); WordFixes.init(context)
        assertEquals(2, WordFixes.all.value.size)
        WordFixes.remove("kua")
        assertEquals(listOf("Jack Skeleton"), WordFixes.all.value.map { it.heard })
        WordFixes.add(WordFix("  same ", "same"))
        WordFixes.add(WordFix("", "x"))
        assertEquals(1, WordFixes.all.value.size)
        WordFixes.removeAll()
        assertTrue(WordFixes.all.value.isEmpty())
        assertNull(prefs().getString(WordFixes.KEY, null))
    }

    @Test fun theWordFixesPageListsAddsAndRemovesAll() {
        WordFixes.add(WordFix("Kua", "CUA"))
        var page by mutableStateOf("list")
        rule.setContent {
            HermesTheme {
                if (page == "list") WordFixesScreen(onBack = {}, onAdd = { page = "add" })
                else AddWordFixScreen(onBack = { page = "list" }, onDone = { page = "list" })
            }
        }
        rule.onNodeWithText("CUA", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Heard as “Kua”", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(WordFixesCopy.NOTE, useUnmergedTree = true).assertExists()

        rule.onNodeWithText("Add Word Fix…", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("voice.word-fix.heard", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText(WordFixesCopy.HEARD_PLACEHOLDER, useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        val fields = rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction(), useUnmergedTree = true)
        fields[0].performTextInput("test flite")
        fields[1].performTextInput("TestFlight")
        rule.onNodeWithText("Save", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(WordFix("test flite", "TestFlight"), WordFixes.all.value.first())
        rule.onNodeWithText("Heard as “test flite”", useUnmergedTree = true).assertExists()

        // A swipe's Delete, as a screen reader reaches it.
        val node = rule.onNodeWithTag("voice.word-fixes.Kua", useUnmergedTree = true).fetchSemanticsNode()
        rule.runOnIdle { node.config[SemanticsActions.CustomActions].first { it.label == "Delete" }.action() }
        rule.waitForIdle()
        assertEquals(listOf("test flite"), WordFixes.all.value.map { it.heard })

        rule.onNodeWithText("Remove All Word Fixes…", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Remove all 1 word fixes?", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Remove All", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertTrue(WordFixes.all.value.isEmpty())
        rule.onNodeWithText(WordFixesCopy.EMPTY, useUnmergedTree = true).assertExists()
    }

    @Test fun saveWaitsForTwoDifferentWords() {
        assertTrue(!WordFixesCopy.canSave("", "x") && !WordFixesCopy.canSave("a ", " a") && WordFixesCopy.canSave("kua", "CUA"))
        rule.setContent { HermesTheme { AddWordFixScreen(onBack = {}, onDone = {}) } }
        rule.onNodeWithText("Save", useUnmergedTree = true).assertExists()
    }

    @Test fun wordsInReviewCanBeFixedWithATap() {
        var edited: String? = null
        rule.setContent { HermesTheme { LiveWordsView(LiveWordsText("Ask Kua to look at it"), onEdited = { edited = it }) } }
        rule.onNodeWithTag("voice.words", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("voice.words.editor", useUnmergedTree = true).performTextInput(" now")
        rule.waitForIdle()
        assertEquals("Ask Kua to look at it now", edited)
    }

    @Test fun wordsAsTheyAreHeardCantBeTapped() {
        rule.setContent { HermesTheme { LiveWordsView(LiveWordsText("Ask Kua")) } }
        rule.onNodeWithTag("voice.words", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("voice.words.editor", useUnmergedTree = true).assertDoesNotExist()
    }
}
