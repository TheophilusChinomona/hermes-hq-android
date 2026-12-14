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
}
