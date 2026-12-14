package net.sitekings.hermeshq

import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.actions.BotMenuModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.notify.AlertPrefs
import net.sitekings.hermeshq.settings.Changelog
import net.sitekings.hermeshq.settings.CustomProvider
import net.sitekings.hermeshq.settings.CustomProviderDraft
import net.sitekings.hermeshq.settings.CustomProviderMode
import net.sitekings.hermeshq.settings.CustomProviderTest
import net.sitekings.hermeshq.settings.EnvKey
import net.sitekings.hermeshq.settings.LicenseNotices
import net.sitekings.hermeshq.settings.ProviderAddRoute
import net.sitekings.hermeshq.settings.ProviderAdding
import net.sitekings.hermeshq.settings.ProviderOption
import net.sitekings.hermeshq.settings.ProviderPreset
import net.sitekings.hermeshq.settings.ProviderPrefs
import net.sitekings.hermeshq.settings.bots.BotInfoStatus
import net.sitekings.hermeshq.settings.bots.BotInfoTileRules
import net.sitekings.hermeshq.settings.bots.BotInfoWords
import net.sitekings.hermeshq.settings.bots.BotMuteWords
import net.sitekings.hermeshq.settings.bots.BotVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import java.util.Locale

/** Bot Info's header, tiles, mute and voice; Add Provider and HQ's provider choices; What's New and Licenses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BotInfoExtrasTest {
    private fun json(s: String) = Json.parseToJsonElement(s)
    private val hour = 3_600_000L

    @Test fun statusLine() {
        val now = 1_700_000_000_000L
        val sec = now / 1000.0
        assertEquals(BotInfoStatus.Line("Offline", BotInfoStatus.Tone.SECONDARY), BotInfoStatus.line(true, sec, online = false, nowMs = now))
        assertEquals(BotInfoStatus.Line("Working…", BotInfoStatus.Tone.TINT), BotInfoStatus.line(true, sec, true, now))
        assertEquals("Active now", BotInfoStatus.line(false, sec - 30, true, now)!!.text)
        assertEquals("Active 5 min ago", BotInfoStatus.line(false, sec - 300, true, now)!!.text)
        assertEquals("Active 3 hr ago", BotInfoStatus.line(false, sec - 3 * 3600, true, now)!!.text)
        assertEquals("Active 4 days ago", BotInfoStatus.line(false, sec - 4 * 86_400, true, now, ZoneOffset.UTC)!!.text)
        assertNull(BotInfoStatus.line(false, 0.0, true, now))
    }

    @Test fun tilesAndMuteWords() {
        val ids = BotInfoTileRules.tiles(talk = true, memo = false, screen = true, muted = true, online = false)
        assertEquals(listOf(BotInfoTileRules.Id.TALK, BotInfoTileRules.Id.SCREEN, BotInfoTileRules.Id.MUTE), ids.map { it.id })
        assertTrue(ids[0].disabled)
        assertFalse(ids[1].disabled)
        assertEquals("Unmute", ids[2].label)
        assertEquals("Mute", BotInfoTileRules.tiles(false, false, false, false, true).single().label)

        val now = 1_700_000_000_000L
        assertEquals("Off", BotMuteWords.value(null, now))
        assertEquals("Off", BotMuteWords.value(now - 1, now))
        assertEquals("Always", BotMuteWords.value(AlertPrefs.FOREVER, now))
        assertEquals("Until 11:13 PM", BotMuteWords.value(now + hour, now, ZoneOffset.UTC, Locale.US))
        assertEquals("Until Wed, Nov 15", BotMuteWords.value(now + 24 * hour, now, ZoneOffset.UTC, Locale.US))
        assertEquals("off", BotMuteWords.choice(null, now))
        assertEquals("ALWAYS", BotMuteWords.choice(AlertPrefs.FOREVER, now))
        assertNull(BotMuteWords.choice(now + hour, now))
        assertEquals("All Chats with Ivy", BotInfoWords.allChats("Ivy"))
    }

    @Test fun muteStoreIsTheRowMenus() {
        val prefs = AlertPrefs(ApplicationProvider.getApplicationContext())
        val gw = "https://studio.example.com|qa"
        prefs.setMuted(gw, "ivy", AlertPrefs.MuteChoice.HOUR.until())
        assertTrue(prefs.isMuted(gw, "ivy"))
        prefs.setMuted(gw, "ivy", null)
        assertFalse(prefs.isMuted(gw, "ivy"))
    }

    @Test fun botVoiceShowsOneProvider() {
        val config = json("""{"tts":{"provider":"openai","openai":{"voice":"nova"},"edge":{"voice":"x"}}}""")
        val keys = BotVoice.keys(config)
        assertTrue("tts.openai.voice" in keys)
        assertFalse("tts.edge.voice" in keys)
        assertTrue("tts.provider" in keys && "voice.auto_tts" in keys)
        assertEquals("nova · Openai", BotVoice.value(config))
        assertEquals("Default", BotVoice.value(json("{}")))
        assertNull(BotVoice.value(null))
        assertEquals(listOf("tts.provider", "voice.auto_tts"), BotVoice.keys(null))
    }

    @Test fun rowMenuScreenEntry() {
        val bot = Bot("ivy", false, "Ivy", null, null, null, false, null, BotMeta(), null)
        assertEquals(4, BotMenuModel.menu(bot).groups[0].size)
        assertEquals("View Screen", BotMenuModel.menu(bot, screen = "View Screen").groups[0].last().title)
    }

    @Test fun customProviderDraft() {
        val saved = CustomProvider.from(json("""{"id":"home","name":"Home","base_url":"http://192.0.2.9:8080/v1","model":"m1","models":["m2"],"context_length":8000,"has_api_key":true,"api_mode":"chat_completions"}""").let { it as kotlinx.serialization.json.JsonObject })!!
        assertEquals(listOf("m1", "m2"), saved.models)
        assertEquals(CustomProviderMode.CHAT_COMPLETIONS, saved.mode)
        val draft = CustomProviderDraft.of(saved)
        assertFalse(draft.differs(CustomProviderDraft.of(saved)))
        val cleared = draft.copy(contextLength = "")
        assertTrue(cleared.differs(draft))
        assertEquals("null", cleared.body()["context_length"].toString())
        assertNull(draft.copy(key = "").body()["api_key"])
        assertEquals("\"\"", draft.copy(removeKey = true).body()["api_key"].toString())
        assertEquals("\"home\"", draft.body()["id"].toString())

        val fresh = CustomProviderDraft(name = "Lab", baseUrl = "example.com")
        assertEquals("Enter the whole address, starting with http:// or https://.", fresh.addressProblem)
        assertFalse(fresh.canSave)
        val tested = CustomProviderDraft(name = "Lab", baseUrl = "https://api.example.com/")
            .apply(CustomProviderTest(ok = true, models = listOf("a", "b"), resolvedBaseUrl = "https://api.example.com/v1"))
        assertEquals("a", tested.model)
        assertEquals("https://api.example.com/v1", tested.baseUrl)
        assertTrue(tested.canSave)
        assertEquals("Connected. Found 2 models.", CustomProviderTest(ok = true, models = listOf("a", "b")).summary)
        assertEquals("Couldn’t reach this address.", CustomProviderTest(ok = false, reachable = false).summary)
        assertEquals("Enter a whole number of tokens, like 128000.", tested.copy(contextLength = "lots").contextProblem)
    }

    @Test fun addProviderRoutes() {
        val openrouter = ProviderPreset.ALL.first { it.id == "openrouter" }
        val ollama = ProviderPreset.ALL.first { it.id == "ollama" }
        val keys = listOf(
            EnvKey("OPENROUTER_API_KEY", "OpenRouter API key", "provider", isSet = false, isPassword = true),
            EnvKey("ACME_API_KEY", "Acme API key", "provider", isSet = true, isPassword = true),
            EnvKey("SEARCH_API_KEY", "Search", "tool", isSet = false, isPassword = true),
        )
        assertTrue(ProviderAdding.route(openrouter, keys) is ProviderAddRoute.Key)
        assertTrue(ProviderAdding.route(openrouter, emptyList()) is ProviderAddRoute.Custom)
        assertFalse(ProviderAdding.isAdded(openrouter, keys, emptyList()))
        val lm = CustomProvider("lm", "LM", "http://127.0.0.1:1234/v1", "m")
        assertFalse(ProviderAdding.isAdded(ollama, keys, listOf(lm)))
        assertTrue(ProviderAdding.isAdded(ollama, keys, listOf(lm.copy(baseUrl = "http://127.0.0.1:11434/v1"))))
        assertEquals(listOf("ACME_API_KEY"), ProviderAdding.builtIns(keys).map { it.key })
        assertEquals("Acme", ProviderAdding.builtInName(keys[1]))
    }

    @Test fun providerPrefsHideAndRename() {
        val prefs = ProviderPrefs(ApplicationProvider.getApplicationContext(), "https://gw.example.com|demo")
        val options = listOf(ProviderOption("openai", "OpenAI", listOf("a"), true, null, null), ProviderOption("groq", "Groq", listOf("b"), true, null, null))
        prefs.setOff("Groq", true)
        prefs.setName("openai", "Work", "OpenAI")
        val state = prefs.state.value
        assertEquals(listOf("Work"), ProviderPrefs.apply(options, state).map { it.name })
        assertEquals(listOf("Work", "Groq"), ProviderPrefs.apply(options, state, keep = "groq").map { it.name })
        prefs.setName("openai", "OpenAI", "OpenAI")
        prefs.setOff("groq", false)
        val again = ProviderPrefs(ApplicationProvider.getApplicationContext(), "https://gw.example.com|demo").state.value
        assertEquals(ProviderPrefs.State(), again)
    }

    @Test fun changelogAndLicenses() {
        val md = """
            # Changelog

            Intro text that is not a release.

            ## [Unreleased]

            ## [0.2.1] - 2026-12-13

            ### Added
            - Updates without ADB: Settings › About checks a feed,
              then installs it.
            - See [the guide](https://example.com/guide) and `tools/x.sh`.

            ### Fixed
            - A fix.

            ## [0.2.0] - 2026-12-13

            Parity round 3.

            ### Added
            - Heads move.
        """.trimIndent()
        val releases = Changelog.parse(md)
        assertEquals(listOf("0.2.1", "0.2.0"), releases.map { it.version })
        assertEquals("2026-12-13", releases[0].date)
        assertEquals(listOf("Added", "Fixed"), releases[0].groups.map { it.first })
        assertEquals("Updates without ADB: Settings › About checks a feed, then installs it.", releases[0].groups[0].second[0])
        assertEquals("See the guide and tools/x.sh.", releases[0].groups[0].second[1])
        assertEquals(listOf("Parity round 3."), releases[1].intro)

        val bundled = java.io.File("../CHANGELOG.md").takeIf { it.exists() } ?: java.io.File("CHANGELOG.md")
        if (bundled.exists()) assertTrue(Changelog.parse(bundled.readText()).isNotEmpty())

        assertEquals("Hermes Agent", LicenseNotices.all.first().name)
        assertTrue(LicenseNotices.all.any { it.name == "OkHttp" && it.meta == "Apache License 2.0" })
    }
}
