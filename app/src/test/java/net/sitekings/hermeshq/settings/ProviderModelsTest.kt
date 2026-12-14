package net.sitekings.hermeshq.settings

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [visible-models] A provider page's per-model Show switches, Show All and Hide All, into ProviderPrefs' hidden list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProviderModelsTest {
    @get:Rule val rule = createComposeRule()

    private fun prefs(account: String) = ProviderPrefs(ApplicationProvider.getApplicationContext(), account).also {
        it.setVisibility(emptySet(), emptySet())
    }

    @Test fun hidingKeysByProviderAndTellsTheSync() {
        val prefs = prefs("visible-1@example.com")
        var told = 0
        prefs.listen { told++ }
        prefs.setHidden("Anthropic", listOf("claude-haiku-4.5", " claude-opus-4.5 "), hide = true)
        assertEquals(setOf("anthropic::claude-haiku-4.5", "anthropic::claude-opus-4.5"), prefs.state.value.hidden)
        assertTrue(prefs.state.value.isHidden("anthropic", "claude-haiku-4.5"))
        prefs.setHidden("anthropic", listOf("claude-haiku-4.5"), hide = true)
        assertEquals(1, told)
        prefs.setHidden("anthropic", listOf("claude-haiku-4.5"), hide = false)
        assertEquals(setOf("anthropic::claude-opus-4.5"), prefs.state.value.hidden)
        assertEquals(2, told)
        // It stays on this phone across a fresh read.
        assertEquals(setOf("anthropic::claude-opus-4.5"), ProviderPrefs(ApplicationProvider.getApplicationContext(), "visible-1@example.com").state.value.hidden)
        // The menus leave it out, except the model in use.
        val option = ProviderOption("anthropic", "Anthropic", listOf("claude-opus-4.5", "claude-sonnet-4.5"), true, null, null)
        assertEquals(listOf("claude-sonnet-4.5"), ProviderPrefs.apply(listOf(option), prefs.state.value).single().models)
        assertEquals(option.models, ProviderPrefs.apply(listOf(option), prefs.state.value, keep = "anthropic", keepModel = "claude-opus-4.5").single().models)
    }

    @Test fun searchAndFooters() {
        val models = (1..14).map { "model-$it" } + "claude-opus-4.5"
        assertEquals(listOf("claude-opus-4.5"), ProviderModelList.filter(models, "OPUS"))
        assertEquals(models, ProviderModelList.filter(models, "  "))
        assertEquals("No model matches “zzz”.", ProviderModelList.footer(emptyList(), " zzz ", off = false))
        assertEquals(ProviderModelList.FOOTER_OFF, ProviderModelList.footer(models, "", off = true))
        assertEquals(ProviderModelList.FOOTER, ProviderModelList.footer(models, "", off = false))
    }

    @Test fun thePageSwitchesHideAndShow() {
        val prefs = prefs("visible-2@example.com")
        val models = listOf("claude-opus-4.5", "claude-haiku-4.5")
        rule.setContent {
            val state by prefs.state.collectAsState()
            LazyColumn { providerModels("anthropic", models, state, prefs, "") {} }
        }
        rule.onNodeWithText("Models").assertExists()
        rule.onNodeWithTag("provider-models.show-all").assertIsNotEnabled()
        rule.onNodeWithTag("provider-model.claude-haiku-4.5").performClick()
        rule.waitForIdle()
        assertTrue(prefs.state.value.isHidden("anthropic", "claude-haiku-4.5"))
        rule.onNodeWithTag("provider-models.hide-all").performClick()
        rule.waitForIdle()
        assertTrue(models.all { prefs.state.value.isHidden("anthropic", it) })
        rule.onNodeWithTag("provider-models.hide-all").assertIsNotEnabled()
        rule.onNodeWithTag("provider-models.show-all").performClick()
        rule.waitForIdle()
        assertFalse(models.any { prefs.state.value.isHidden("anthropic", it) })
        rule.onNodeWithText(ProviderModelList.FOOTER).assertExists()
    }

    @Test fun aModelCanBeRenamedAndAddedAndTheNamesStay() {
        val prefs = prefs("visible-3@example.com")
        prefs.setModelName("Anthropic", "claude-opus-4.5", "  Big One ", original = "Opus 4.5")
        assertEquals("Big One", prefs.state.value.modelName("anthropic", "claude-opus-4.5"))
        assertEquals("Big One", prefs.state.value.modelNameAny("claude-opus-4.5"))
        // The name shows wherever the model's name is read, and resetting (or typing the original) puts it back.
        assertEquals("Big One", net.sitekings.hermeshq.chat.ModelNames.displayName("claude-opus-4.5"))
        assertEquals("Big One", net.sitekings.hermeshq.chat.ModelNames.displayName("claude-opus-4.5", "anthropic"))
        assertEquals("Opus 4.5", net.sitekings.hermeshq.chat.ModelNames.builtInName("claude-opus-4.5"))
        assertEquals("Big One", ProviderModelList.name(prefs.state.value, "anthropic", "claude-opus-4.5"))
        // Two providers that name one model differently: only the provider's own page shows its name.
        prefs.setModelName("openrouter", "claude-opus-4.5", "Other", "Opus 4.5")
        assertEquals(null, prefs.state.value.modelNameAny("claude-opus-4.5"))
        prefs.setModelName("openrouter", "claude-opus-4.5", "Opus 4.5", "Opus 4.5")
        assertEquals(null, prefs.state.value.modelName("openrouter", "claude-opus-4.5"))
        // Add Model…: after the provider's own, a hidden one shown again, and it stays across a fresh read.
        prefs.setHidden("anthropic", listOf("my-model"), hide = true)
        prefs.addExtra("anthropic", " my-model ")
        prefs.addExtra("anthropic", "my-model")
        assertEquals(listOf("my-model"), prefs.state.value.extraModels("Anthropic"))
        assertFalse(prefs.state.value.isHidden("anthropic", "my-model"))
        val option = ProviderOption("anthropic", "Anthropic", listOf("claude-opus-4.5"), true, null, null)
        assertEquals(listOf("claude-opus-4.5", "my-model"), ProviderPrefs.apply(listOf(option), prefs.state.value).single().models)
        val again = ProviderPrefs(ApplicationProvider.getApplicationContext(), "visible-3@example.com").state.value
        assertEquals(listOf("my-model"), again.extraModels("anthropic"))
        assertEquals("Big One", again.modelName("anthropic", "claude-opus-4.5"))
        prefs.setModelName("anthropic", "my-model", "Mine", "my-model")
        prefs.removeExtra("anthropic", "my-model")
        assertEquals(emptyList<String>(), prefs.state.value.extraModels("anthropic"))
        assertEquals(null, prefs.state.value.modelName("anthropic", "my-model"))
        prefs.setModelName("anthropic", "claude-opus-4.5", null, "Opus 4.5")
        assertEquals("Opus 4.5", net.sitekings.hermeshq.chat.ModelNames.displayName("claude-opus-4.5"))
    }

    @Test fun addModelSendsTheIdWithTheEndpointsSave() {
        val draft = CustomProviderDraft(id = "home", name = "Home", baseUrl = "https://models.example.com/v1", model = "base", addModels = listOf(" extra-1 ", ""))
        assertEquals("[\"extra-1\"]", draft.body()["models"].toString())
        assertEquals(null, draft.copy(addModels = emptyList()).body()["models"])
        assertFalse(draft.differs(draft.copy(addModels = emptyList())))
    }

    @Test fun theNoteSaysWhenAModelWasAddedByYou() {
        assertEquals("my-model · Added by you", ProviderModelList.note("my-model", "Mine", added = true))
        assertEquals("Added by you", ProviderModelList.note("Same", "Same", added = true))
        assertEquals(null, ProviderModelList.note("Same", "Same"))
    }

    @Test fun theNameOpensRenameAndTheSwitchShowsOrHides() {
        val prefs = prefs("visible-4@example.com")
        prefs.addExtra("anthropic", "my-model")
        val models = listOf("claude-opus-4.5", "my-model")
        var renamed: String? = null
        var added = 0
        rule.setContent {
            val state by prefs.state.collectAsState()
            LazyColumn { providerModels("anthropic", models, state, prefs, "", onRename = { renamed = it }, onAdd = { added++ }) {} }
        }
        rule.onNodeWithText("my-model · Added by you", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("provider-model.rename.my-model", useUnmergedTree = true).performClick()
        assertEquals("my-model", renamed)
        rule.onNodeWithTag("provider-model.show.my-model", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertTrue(prefs.state.value.isHidden("anthropic", "my-model"))
        rule.onNodeWithTag("provider-models.add", useUnmergedTree = true).performClick()
        assertEquals(1, added)
    }
}
