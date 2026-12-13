package net.sitekings.hermeshq

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.settings.BotMetaWrite
import net.sitekings.hermeshq.settings.ChatTextSize
import net.sitekings.hermeshq.settings.ConfigCopy
import net.sitekings.hermeshq.settings.ConfigCatalog
import net.sitekings.hermeshq.settings.ConfigPath
import net.sitekings.hermeshq.settings.ConfigRenderer
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.EnvKey
import net.sitekings.hermeshq.settings.FieldControl
import net.sitekings.hermeshq.settings.FieldSchema
import net.sitekings.hermeshq.settings.ModelCatalog
import net.sitekings.hermeshq.settings.ModelChoice
import net.sitekings.hermeshq.settings.ModelSetOutcome
import net.sitekings.hermeshq.settings.ProviderOption
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsWords
import net.sitekings.hermeshq.settings.SoulDocument
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.settings.Toolset
import net.sitekings.hermeshq.settings.isFastTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun j(s: String): JsonElement = HermesJson.parseToJsonElement(s)
private fun o(s: String): JsonObject = j(s).jsonObject

class ConfigPathTest {
    private val record = j("""{"approvals":{"mode":"smart","timeout":60},"toolsets":["web","memory"],"agent":{"max_turns":120}}""")

    @Test fun getAndSetByDottedPath() {
        assertEquals(JsonPrimitive("smart"), ConfigPath.get(record, "approvals.mode"))
        assertNull(ConfigPath.get(record, "approvals.mode.deeper"))
        assertNull(ConfigPath.get(record, "__proto__.x"))
        val next = ConfigPath.set(record, "display.personality", JsonPrimitive("concise"))
        assertEquals(JsonPrimitive("concise"), ConfigPath.get(next, "display.personality"))
        assertEquals(JsonPrimitive(60), ConfigPath.get(next, "approvals.timeout"))
    }

    @Test fun diffSendsOnlyChangedBranches() {
        val next = ConfigPath.set(record, "approvals.mode", JsonPrimitive("manual"))
        assertEquals(o("""{"approvals":{"mode":"manual"}}"""), ConfigPath.diff(record, next))
        // 120 and 120.0 are the same value: nothing to send.
        val same = ConfigPath.set(record, "agent.max_turns", JsonPrimitive(120.0))
        assertTrue(ConfigPath.diff(record, same).isEmpty())
        // Arrays go whole.
        val lists = ConfigPath.set(record, "toolsets", JsonArray(listOf(JsonPrimitive("web"))))
        assertEquals(o("""{"toolsets":["web"]}"""), ConfigPath.diff(record, lists))
        // A new key with null is not sent.
        assertTrue(ConfigPath.diff(record, ConfigPath.set(record, "x", kotlinx.serialization.json.JsonNull)).isEmpty())
    }

    @Test fun mergeIsDeep() {
        val merged = ConfigPath.merge(record, o("""{"approvals":{"mode":"off"},"toolsets":[]}"""))
        assertEquals(JsonPrimitive("off"), ConfigPath.get(merged, "approvals.mode"))
        assertEquals(JsonPrimitive(60), ConfigPath.get(merged, "approvals.timeout"))
        assertEquals(JsonArray(emptyList()), ConfigPath.get(merged, "toolsets"))
    }

    @Test fun clearingToolsetsNeedsConfirmation() {
        assertTrue(ConfigPath.clearsToolsets(j("""["web"]"""), j("[]")))
        assertFalse(ConfigPath.clearsToolsets(j("[]"), j("[]")))
        assertFalse(ConfigPath.clearsToolsets(j("""["web"]"""), j("""["memory"]""")))
    }
}

class ConfigRendererTest {
    private val schema = FieldSchema.fields(j("""{"fields":{
        "approvals.mode":{"type":"string","category":"approvals"},
        "approvals.timeout":{"type":"number"},
        "approvals.mcp_reload_confirm":{"type":"boolean","description":"Ask before reloading connectors"},
        "command_allowlist":{"type":"list","description":"Commands that never need approval"},
        "timezone":{"type":"select","options":["","America/New_York","Etc/UTC"]},
        "display.personality":{"type":"string"},
        "agent.reasoning_effort":{"type":"string"},
        "agent.tool_use_enforcement":{"type":"string"}
    }}"""))
    private val config = j("""{"approvals":{"mode":"smart","timeout":60,"mcp_reload_confirm":true},"command_allowlist":["ls","git status"],
        "timezone":"America/Chicago","display":{"personality":"concise"},"personalities":{"Pirate2":{},"none":{}},
        "agent":{"tool_use_enforcement":"auto"}}""")

    @Test fun approvalsPageFieldsAndControls() {
        val fields = ConfigRenderer.fields(ConfigCatalog.approvals, schema, config, j("""{"approvals":{"mode":"manual"}}"""))
        assertEquals(listOf("approvals.mode", "approvals.timeout", "approvals.mcp_reload_confirm", "command_allowlist"), fields.map { it.key })
        val mode = fields[0]
        assertEquals("Approval Mode", mode.label)
        assertEquals(FieldControl.Choice(listOf("manual", "smart", "off")), mode.control)
        assertEquals("Smart", ConfigRenderer.summary(mode))
        assertTrue(mode.canReset)
        assertEquals(FieldControl.Number, fields[1].control)
        assertEquals("On", ConfigRenderer.summary(fields[2]))
        assertEquals("2 commands", ConfigRenderer.summary(fields[3]))
        // The schema's description is dropped when it only repeats the label.
        assertNull(fields[2].description)
    }

    @Test fun choicesKeepTheCurrentValue() {
        val tz = ConfigRenderer.field("timezone", schema, config, null)!!
        assertEquals(FieldControl.Choice(listOf("", "America/New_York", "Etc/UTC", "America/Chicago")), tz.control)
        assertEquals("Chicago (America)", ConfigRenderer.summary(tz))
        assertEquals("UTC", ConfigRenderer.optionLabel("timezone", "Etc/UTC"))
        assertEquals("System Default", ConfigRenderer.optionLabel("timezone", ""))
    }

    @Test fun personalitiesIncludeTheGatewaysOwn() {
        val options = ConfigRenderer.personalityOptions(config)
        assertEquals("", options.first())
        assertTrue("pirate2" in options)
        assertFalse("none" in options)
        assertEquals("None", ConfigRenderer.optionLabel("display.personality", ""))
    }

    @Test fun reasoningAndToolUseValues() {
        assertEquals("medium", ConfigCopy.reasoningEffort(null))
        assertEquals("none", ConfigCopy.reasoningEffort(JsonPrimitive(false)))
        assertEquals("Extra High", ConfigRenderer.optionLabel("agent.reasoning_effort", "xhigh"))
        assertEquals(JsonPrimitive(true), ConfigRenderer.choiceValue("agent.tool_use_enforcement", "true", JsonPrimitive("auto")))
        assertEquals(JsonPrimitive("auto"), ConfigRenderer.choiceValue("agent.tool_use_enforcement", "auto", JsonPrimitive(true)))
        assertEquals(JsonPrimitive(30L), ConfigRenderer.choiceValue("x", "30", JsonPrimitive(60)))
        assertTrue(isFastTier(JsonPrimitive("Fast")))
        assertFalse(isFastTier(JsonPrimitive("normal")))
    }

    @Test fun typedValues() {
        assertEquals(JsonPrimitive(0), ConfigRenderer.numberValue(" "))
        assertEquals(JsonPrimitive(1200L), ConfigRenderer.numberValue("1,200"))
        assertEquals(JsonPrimitive(0.5), ConfigRenderer.numberValue("0.5"))
        assertNull(ConfigRenderer.numberValue("ten"))
        assertEquals(j("""["ls","git status"]"""), ConfigRenderer.listValue(" ls , git status ,, "))
    }

    @Test fun inferredSchema() {
        assertEquals(FieldSchema.Kind.BOOLEAN, FieldSchema.inferred(JsonPrimitive(true)).kind)
        assertEquals(FieldSchema.Kind.NUMBER, FieldSchema.inferred(JsonPrimitive(3)).kind)
        assertEquals(FieldSchema.Kind.LIST, FieldSchema.inferred(j("[]")).kind)
        assertEquals(FieldSchema.Kind.STRING, FieldSchema.inferred(JsonPrimitive("true")).kind)
    }
}

class SettingsWireTest {
    private val options = ProviderOption.list(j("""{"providers":[
        {"slug":"openai","name":"OpenAI","models":[],"authenticated":false,"auth_type":"api_key","key_env":"OPENAI_API_KEY"},
        {"slug":"anthropic","name":"Anthropic","models":["claude-opus-5.5","claude-sonnet-5"],"authenticated":true},
        {"slug":"moa","name":"Mixture of Agents","models":["balanced"],"authenticated":true},
        {"name":"no slug"}
    ]}"""))

    @Test fun providersReadyFirst() {
        assertEquals(3, options.size)
        assertEquals(listOf("anthropic", "moa", "openai"), ModelCatalog.ordered(options).map { it.slug })
        assertFalse(options.first { it.slug == "openai" }.isReady)
        assertEquals("OPENAI_API_KEY", options.first { it.slug == "openai" }.keyEnv)
    }

    @Test fun modelDescriptionsAndKeptModel() {
        val current = ModelChoice("anthropic", "claude-haiku-5")
        assertEquals("claude-haiku-5 · Anthropic", ModelCatalog.describe(options, current))
        assertEquals("Not Set", ModelCatalog.describe(options, null))
        assertEquals("x · Some Provider", ModelCatalog.describe(options, ModelChoice("some_provider", "x")))
        val anthropic = options.first { it.slug == "anthropic" }
        assertEquals(listOf("claude-haiku-5", "claude-opus-5.5", "claude-sonnet-5"), ModelCatalog.models(anthropic, current))
        assertEquals(ModelChoice("anthropic", "claude-opus-5.5"), ModelChoice.from(j("""{"provider":"anthropic","model":"claude-opus-5.5"}""")))
    }

    @Test fun modelSetAnswers() {
        val sent = ModelChoice("anthropic", "claude-opus-ultra")
        val ask = ModelSetOutcome.read(j("""{"ok":false,"confirm_required":true,"confirm_message":"Costs more."}"""), sent)
        assertEquals(ModelSetOutcome.Confirm("Costs more."), ask)
        assertEquals(ModelSetOutcome.Refused, ModelSetOutcome.read(j("""{"ok":false}"""), sent))
        assertEquals(ModelSetOutcome.Saved(ModelChoice("anthropic", "alias-x")),
            ModelSetOutcome.read(j("""{"ok":true,"model":"alias-x"}"""), sent))
    }

    @Test fun envKeysNeverKeepValues() {
        val keys = EnvKey.list(j("""{"OPENAI_API_KEY":{"is_set":false,"is_password":true,"redacted_value":null},
            "ANTHROPIC_API_KEY":{"is_set":true,"is_password":true,"redacted_value":"«redacted:sk-a...0000»","description":"Anthropic API key"}}"""))
        assertEquals(listOf("ANTHROPIC_API_KEY", "OPENAI_API_KEY"), keys.map { it.key })
        assertTrue(keys[0].isSet)
        assertFalse(keys.toString().contains("redacted"))
    }

    @Test fun toolsetsHideDesktopOnlyAndStripEmoji() {
        val sets = Toolset.list(j("""[
            {"name":"web","label":"🌐 Web","description":"Search and read pages.","enabled":true,"configured":false},
            {"name":"discord","label":"Discord","enabled":true},
            {"name":"terminal","label":"Terminal","enabled":false}
        ]"""))
        assertEquals(listOf("web", "terminal"), sets.map { it.name })
        assertEquals("Web", sets[0].label)
        assertFalse(sets[0].configured)
        assertEquals("🌐", Toolset.stripLabel("🌐"))
    }

    @Test fun soulDocument() {
        assertEquals(SoulDocument("You are Ivy.", true), SoulDocument.from(j("""{"content":"You are Ivy."}""")))
        assertEquals(SoulDocument("", false), SoulDocument.from(j("""{"content":""}""")))
        assertNull(SoulDocument.from(j("[]")))
    }

    @Test fun botMetaMergeKeepsServerAndDropsLocalOnly() {
        val local = o("""{"title":"Old","image":"data:x","chat":"c1","group":"g","pet":"cat"}""")
        val server = o("""{"title":"Wren","pinned":true,"groups":["a"]}""")
        val merged = BotMetaWrite.merge(local, server)
        assertEquals(JsonPrimitive("Wren"), merged["title"])
        assertEquals(JsonPrimitive(true), merged["pinned"])
        assertEquals(JsonPrimitive("data:x"), merged["image"])
        assertNull(merged["chat"])
        assertNull(merged["group"])
        val sent = BotMetaWrite.sendable(merged)
        assertNull(sent["image"]); assertNull(sent["pet"])
        assertEquals(local, BotMetaWrite.merge(local, null))
    }

    @Test fun botMetaServerRowAndOutcomes() {
        val list = j("""{"profiles":[{"name":"juno","ui_meta":{"hermes-bots":{"title":"Juno"}}},{"name":"otto"}]}""")
        assertEquals(true to o("""{"title":"Juno"}"""), BotMetaWrite.serverMeta(list, "juno"))
        assertEquals(true to null, BotMetaWrite.serverMeta(list, "otto"))
        assertEquals(false to null, BotMetaWrite.serverMeta(list, "herald"))

        assertEquals(BotMetaWrite.Outcome.Persisted(4),
            BotMetaWrite.metaOutcome(j("""{"ok":true,"applied":{"ui_meta":true,"ui_meta_revisions":{"hermes-bots":4}}}""")))
        assertEquals(BotMetaWrite.Outcome.Failed(BotMetaWrite.notSavedReason), BotMetaWrite.metaOutcome(j("""{"ok":false,"applied":{"ui_meta":false}}""")))
        assertEquals(BotMetaWrite.Outcome.Failed(BotMetaWrite.unsupportedReason), BotMetaWrite.metaOutcome(j("""{"ok":true}""")))
        assertEquals(true, BotMetaWrite.descriptionApplied(j("""{"applied":{"description":true}}""")))
        assertNull(BotMetaWrite.descriptionApplied(j("""{"ok":true}""")))
    }

    @Test fun failureWords() {
        assertEquals(BotMetaWrite.unsupportedReason, BotMetaWrite.reason(RpcException(4000, "invalid params for profiles.configure: x")))
        assertEquals("disk full", BotMetaWrite.reason(RpcException(5064, "disk full")))
        assertEquals(BotMetaWrite.noAnswer, BotMetaWrite.reason(RpcTransportException("request timed out after 30s: profiles.configure")))
        assertEquals(BotMetaWrite.dropped, BotMetaWrite.reason(RpcTransportException("socket closed (1006)")))
        assertEquals(BotMetaWrite.notConnected, BotMetaWrite.reason(RpcTransportException("gateway unavailable")))
        assertEquals("0.21.5", SettingsApi.cleanVersion("v0.21.5+build7"))
        assertEquals("1.0.0", SettingsApi.cleanVersion("1.0.0-rc1"))
        assertEquals("Herald%20Bot", SettingsApi.segment("Herald Bot"))
    }

    @Test fun words() {
        assertEquals("Wren’s Default Model", SettingsWords.mainModelHeader("Wren"))
        assertEquals("Otis’ Default Model", SettingsWords.mainModelHeader("Otis"))
        assertEquals("Default Profile’s Model", SettingsWords.mainModelHeader(" "))
        assertEquals("Connected · 5 Bots · Hermes 0.21.5", SettingsWords.accountLine("Connected", 5, "0.21.5"))
        assertEquals("Offline · 1 Bot", SettingsWords.accountLine("Offline", 1, null))
        assertEquals("Applies to Ivy only. A chat can still switch its own model.", SettingsWords.botModelScope("Ivy", false))
        assertEquals("Applies to Hermes only, the same as Settings › Model. A chat can still switch its own model.",
            SettingsWords.botModelScope("Hermes", true))
    }

    @Test fun appPrefValues() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.from(null))
        assertEquals(ThemeMode.DARK, ThemeMode.from("dark"))
        assertEquals(ChatTextSize.DEFAULT, ChatTextSize.from("huge"))
        assertEquals(1.15f, ChatTextSize.from("large").scale)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConfigStoreTest {
    private val initial = j("""{"approvals":{"mode":"manual","timeout":60},"agent":{"max_turns":90}}""")

    @Test fun debouncedSparseSavesInOrder() = runTest {
        val writes = mutableListOf<JsonObject>()
        val store = ConfigStore(this, read = { ConfigStore.Loaded(initial, emptyMap(), null) }, write = { writes += it })
        store.load(); advanceUntilIdle()
        assertEquals(ConfigStore.Phase.Ready, store.state.value.phase)
        store.set("approvals.mode", JsonPrimitive("smart"))
        store.set("approvals.mode", JsonPrimitive("off"))
        advanceTimeBy(300)
        assertTrue("nothing sent before the pause", writes.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf(o("""{"approvals":{"mode":"off"}}""")), writes)
        // Setting it back to what was saved sends that change; setting the saved value again sends nothing.
        store.set("agent.max_turns", JsonPrimitive(90))
        advanceUntilIdle()
        assertEquals(1, writes.size)
    }

    @Test fun refusedSavePutsTheSavedValueBackAndRetries() = runTest {
        var fail = true
        val writes = mutableListOf<JsonObject>()
        val store = ConfigStore(this, read = { ConfigStore.Loaded(initial, emptyMap(), null) }, write = {
            if (fail) throw RpcException(5064, "disk full") else writes += it
        })
        store.load(); advanceUntilIdle()
        store.set("approvals.mode", JsonPrimitive("off"))
        advanceUntilIdle()
        val failure = store.state.value.failure!!
        assertEquals("disk full", failure.text)
        assertEquals(JsonPrimitive("manual"), store.value("approvals.mode"))
        fail = false
        store.retry(); advanceUntilIdle()
        assertNull(store.state.value.failure)
        assertEquals(JsonPrimitive("off"), store.value("approvals.mode"))
        assertEquals(listOf(o("""{"approvals":{"mode":"off"}}""")), writes)
    }

    @Test fun flushSendsAtOnceAndLoadFailureShows() = runTest {
        val writes = mutableListOf<JsonObject>()
        val store = ConfigStore(this, read = { ConfigStore.Loaded(initial, emptyMap(), null) }, write = { writes += it })
        store.load(); advanceUntilIdle()
        store.set("approvals.timeout", JsonPrimitive(120))
        store.flush()
        advanceTimeBy(1)
        assertEquals(listOf(o("""{"approvals":{"timeout":120}}""")), writes)

        val broken = ConfigStore(this, read = { throw RpcTransportException("socket closed") }, write = {})
        broken.load(); advanceUntilIdle()
        assertEquals(ConfigStore.Phase.Failed(BotMetaWrite.dropped), broken.state.value.phase)
    }
}
