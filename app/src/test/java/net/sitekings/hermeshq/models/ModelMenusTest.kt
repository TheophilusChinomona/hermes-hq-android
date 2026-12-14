package net.sitekings.hermeshq.models

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import net.sitekings.hermeshq.settings.ProviderOption
import net.sitekings.hermeshq.settings.ProviderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Favourites, recents and the pickers' order (upstream ModelMenuContext, ModelSheetModel, ModelPanelModel, ModelPrefs). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelMenusTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun prefs() = ModelPrefs.get(context, "https://gw.example.com|${System.nanoTime()}")

    private fun provider(slug: String, name: String, vararg models: String) = ProviderOption(slug, name, models.toList(), true, null, null)
    private val catalog = listOf(
        provider("openai-codex", "ChatGPT or Codex Subscription", "gpt-6.1-terra", "gpt-6.2-sol", "gpt-6.2-astra"),
        provider("anthropic", "Anthropic", "claude-opus-5-5", "claude-sonnet-5"),
    )
    private fun e(provider: String, id: String) = ModelEntry(id, id, provider)

    @Test fun starringTogglesKeepsOrderAndMatchesProviderCase() {
        val p = prefs()
        p.toggleFavorite("anthropic", "claude-opus-5-5")
        p.toggleFavorite("openai-codex", "gpt-6.2-sol")
        assertEquals(listOf("anthropic::claude-opus-5-5", "openai-codex::gpt-6.2-sol"), p.favorites)
        assertTrue(p.isFavorite("Anthropic", "claude-opus-5-5"))
        p.toggleFavorite("ANTHROPIC", "claude-opus-5-5")   // unstars the differently-cased one
        assertEquals(listOf("openai-codex::gpt-6.2-sol"), p.favorites)
    }

    @Test fun recentsAreNewestFirstOncePerModelThreeAtMost() {
        val p = prefs()
        listOf("a", "b", "c", "a", "d").forEach { p.remember(ModelEntry(it, it.uppercase(), "anthropic", "Anthropic")) }
        assertEquals(listOf("d", "a", "c"), p.recents.map { it.id })
        assertEquals("Anthropic", p.recents[0].providerName)
        p.clearFavoritesAndRecents()
        assertTrue(p.recents.isEmpty())
        assertEquals("Unstars 2 models and forgets 1 recent model. Bots, chats and each bot’s default model stay.", ModelPrefs.clearMessage(2, 1))
        assertEquals("No models are starred or recent on this device. Bots, chats and each bot’s default model stay.", ModelPrefs.clearMessage(0, 0))
    }

    @Test fun favoritesFollowTheCatalogAndHoldBackGhostStars() {
        val keys = listOf("anthropic::claude-sonnet-5", "openai-codex::gpt-6.2-sol", "gone::model", "Anthropic::claude-opus-5-5")
        val choices = ModelMenus.choices(catalog)
        // With the catalog: in starred order, a star it lacks shows nothing, the provider's case ignored.
        assertEquals(listOf("anthropic::claude-sonnet-5", "openai-codex::gpt-6.2-sol", "anthropic::claude-opus-5-5"),
            ModelMenus.favorites(keys, choices, null, emptySet(), false).map { it.key })
        // Before any catalog and none ever read for this bot: nothing (a removed provider's stars did show).
        assertTrue(ModelMenus.favorites(keys, null, null, emptySet(), false).isEmpty())
        // The last read's providers and missing stars hold over until this chat's own read answers.
        assertEquals(listOf("anthropic::claude-sonnet-5", "openai-codex::gpt-6.2-sol"),
            ModelMenus.favorites(keys, null, setOf("anthropic", "openai-codex"), setOf("Anthropic::claude-opus-5-5"), false).map { it.key })
        // Favorites Wait for Models: none without a catalog at all.
        assertTrue(ModelMenus.favorites(keys, null, setOf("anthropic"), emptySet(), true).isEmpty())
    }

    @Test fun aCatalogReadNotesItsProvidersAndMissingStars() {
        val p = prefs()
        p.setFavorites(listOf("anthropic::claude-sonnet-5", "gone::model"))
        ModelMenus.noteCatalog(p, "default", catalog)
        assertEquals(setOf("openai-codex", "anthropic"), p.knownProviders(""))
        assertEquals(setOf("gone::model"), p.missingStars("default"))
        // Starring it again clears it from the missing list.
        p.setFavorites(listOf("anthropic::claude-sonnet-5"))
        p.toggleFavorite("gone", "model")
        assertTrue(p.missingStars("").isEmpty())
        assertNull(p.knownProviders("ivy"))
    }

    @Test fun recentsResolveAgainstTheShownCatalogOnly() {
        val shown = ModelMenus.choices(catalog)
        val r = listOf(e("Anthropic", "claude-sonnet-5"), e("gone", "x"), e("openai-codex", "gpt-6.2-astra"))
        assertEquals(listOf("anthropic::claude-sonnet-5", "openai-codex::gpt-6.2-astra"), ModelMenus.recents(r, shown).map { it.key })
        assertTrue(ModelMenus.recents(r, null).isEmpty())
    }

    @Test fun titleMenuSwapsTheChatsModelIntoTheInlineFavorites() {
        val favs = (1..8).map { e("p", "m$it") }
        val split = ModelMenus.titleFavorites(favs, { it.id == "m8" })
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5", "m8"), split.shown.map { it.id })
        assertEquals(listOf("m6", "m7"), split.overflow.map { it.id })
        assertEquals(6, ModelMenus.titleFavorites(favs, { false }).shown.size)
    }

    @Test fun panelListsEveryFavoriteThenOtherRecents() {
        val favs = listOf(e("a", "1"), e("a", "2"))
        val recents = listOf(e("a", "2"), e("b", "cur"), e("b", "3"), e("b", "4"), e("b", "5"), e("b", "6"), e("b", "7"), e("b", "8"))
        val (f, r) = ModelMenus.panel(favs, recents, "b" to "cur")
        assertEquals(listOf("1", "2"), f.map { it.id })
        assertEquals(listOf("3", "4", "5", "6", "7"), r.map { it.id })
    }

    @Test fun allModelsPutsFavoritesFirstExceptWhileSearchingAndFoldsProviders() {
        val favs = listOf(e("anthropic", "claude-opus-5-5"))
        val sections = ModelMenus.sheetSections(catalog, "", favs)
        assertEquals(listOf("Favorites", "ChatGPT or Codex Subscription", "Anthropic"), sections.map { it.title })
        assertTrue(sections[0].isFavorites)
        val searched = ModelMenus.sheetSections(catalog, "sonnet", favs)
        assertEquals(listOf("anthropic"), searched.map { it.provider })
        assertEquals(listOf("claude-sonnet-5"), searched[0].models.map { it.id })
        assertTrue(ModelMenus.isFolded(sections[2], "", setOf("anthropic")))
        assertFalse(ModelMenus.isFolded(sections[2], "opus", setOf("anthropic")))
        assertFalse(ModelMenus.isFolded(sections[0], "", setOf("")))
    }

    @Test fun hiddenModelsLeaveTheMenusButTheModelInUseStays() {
        val state = ProviderPrefs.State(hidden = setOf("anthropic::claude-sonnet-5", "anthropic::claude-opus-5-5"))
        val shown = ProviderPrefs.apply(catalog, state, keep = "anthropic", keepModel = "claude-opus-5-5")
        assertEquals(listOf("claude-opus-5-5"), shown.first { it.slug == "anthropic" }.models)
        assertEquals(3, shown.first { it.slug == "openai-codex" }.models.size)
    }

    @Test fun waitForModelsIsStoredOnlyWhenOn() {
        assertFalse(ModelPrefs.waitForModels(context))
        ModelPrefs.setWaitForModels(context, true)
        assertTrue(ModelPrefs.waitForModels(context))
        ModelPrefs.setWaitForModels(context, false)
        assertFalse(context.getSharedPreferences("model_prefs", Context.MODE_PRIVATE).contains(ModelPrefs.WAIT_FOR_MODELS))
    }
}
