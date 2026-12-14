package net.sitekings.hermeshq.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.models.ModelPrefs
import net.sitekings.hermeshq.models.TileModelPick
import net.sitekings.hermeshq.models.TileModelSettings
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.voice.WordFix
import net.sitekings.hermeshq.voice.WordFixes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

/**
 * [sync] The settings documents between devices through a gateway that keeps `ui_meta` as Hermes does (a revision per
 * key, compare-and-swap writes), and the iPhone's wire format (upstream `SettingsSyncTests`, `GatewaySyncTests`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var clock = 1_000_000.0
    private var serial = 0

    /** The default bot's `ui_meta` as Hermes keeps it. */
    private class FakeGateway : GatewaySyncTransport {
        val meta = LinkedHashMap<String, JsonElement>()
        val revisions = HashMap<String, Int>()
        var writes = 0
        var refuseNext = 0
        var error: Exception? = null
        override suspend fun profiles(): JsonElement = buildJsonObject {
            put("profiles", buildJsonArray {
                add(buildJsonObject { put("name", "otto") })
                add(buildJsonObject {
                    put("name", "default"); put("is_default", true)
                    put("ui_meta", JsonObject(meta.toMap()))
                    put("ui_meta_revisions", JsonObject(revisions.mapValues { JsonPrimitive(it.value) }))
                })
            })
        }
        override suspend fun configure(params: JsonObject): JsonElement {
            error?.let { throw it }
            writes++
            val incoming = params["ui_meta"] as JsonObject
            val expected = params["ui_meta_expected_revisions"] as? JsonObject
            val conflict = refuseNext > 0 || expected?.any { (k, v) -> (v as JsonPrimitive).intOrNull != (revisions[k] ?: 0) } == true
            if (conflict) {
                refuseNext--
                return buildJsonObject { put("applied", buildJsonObject { put("ui_meta", false); put("ui_meta_conflicts", buildJsonObject { }) }) }
            }
            for ((k, v) in incoming) { meta[k] = v; revisions[k] = (revisions[k] ?: 0) + 1 }
            return buildJsonObject { put("applied", buildJsonObject { put("ui_meta", true) }) }
        }
        fun document(name: String) = ((meta["hermes-hq-sync.$name"] as JsonObject)["data"] as JsonObject)
    }

    private inner class Device(val gateway: FakeGateway, val account: String = "https://gw.example.com\nsam${serial++}") {
        val tag = "dev${serial++}-${System.nanoTime()}"
        fun prefs(file: String): SharedPreferences = context.getSharedPreferences("$tag-$file", Context.MODE_PRIVATE)
        val book = prefs("book")
        val store = SyncedSettingsStore(::prefs, account)
        val settings = SettingsSync(false, account, store, book).also { it.now = { clock } }
        val library = SettingsSync(true, account, store, book).also { it.now = { clock } }
        val sync = GatewaySync(gateway, account, "Android", book, scope, now = { clock }).also { it.debounceMs = 3_600_000; it.backoffUnitMs = 3_600_000 }
        val adopted = ArrayList<String>()
        val tiles get() = TileModelSettings(prefs(SyncedSettings.TILE_MODELS), account)

        init {
            for (d in listOf(settings, library)) {
                d.syncChanged = { sync.changed(d.syncName) }
                d.onAdopted = { adopted += it }
                sync.register(d)
            }
        }

        fun push() = runBlocking { settings.checkNow(); library.checkNow(); sync.flushNow() }
        fun pull() = runBlocking { settings.checkNow(); library.checkNow(); sync.pulled(gateway.profiles()) }
        fun set(file: String, edit: SharedPreferences.Editor.() -> Unit) { prefs(file).edit().apply(edit).commit(); clock += 1_000 }
    }

    private val haiku = TileModelPick.of("anthropic", "claude-haiku-5-5")
    private val astra = TileModelPick.of("openai", "gpt-6.2-astra")

    // ---- Wire format ----------------------------------------------------------------------------------------------------

    @Test fun valuesTravelInTheIphonesTaggedForm() {
        val gw = FakeGateway()
        val a = Device(gw)
        a.set(SyncedSettings.APP) { putString("hq.appearance", "dark"); putBoolean("hq.inAppTips", false); putInt("hq.attachmentLimitMb", 12) }
        a.set(SyncedSettings.VOICE) { putString("hq.voice.replyVoice", "phone"); putFloat("hq.voice.memoSpeed", 1.5f) }
        a.tiles.defaultModel = haiku
        a.set(SyncedSettings.VOICE) { putString(WordFixes.KEY, WordFixes.encode(listOf(WordFix("kua", "CUA")))) }
        a.push()

        val doc = gw.document("settings")
        fun v(key: String) = (doc[key] as JsonObject)["v"]
        assertEquals(SyncedValue.string("dark"), v("hqn.appearance"))
        assertEquals(SyncedValue.bool(false), v("hqn.inAppTips"))
        assertEquals(SyncedValue.number(12.0), v("hqn.attachmentLimitMb"))
        assertEquals(SyncedValue.string("iphone"), v("hq.voice.replyVoice"))
        assertEquals(SyncedValue.number(1.5), v("hq.voice.memoSpeed"))
        // A dictionary on the iPhone: {"o": {"provider": {"s": …}, "model": {"s": …}}}, under the account token.
        assertEquals(HermesJson.parseToJsonElement("""{"o":{"provider":{"s":"anthropic"},"model":{"s":"claude-haiku-5-5"}}}"""),
            v("hq.tileModels.default|{account}"))
        assertTrue(doc.keys.none { it.contains(a.account) })
        // Word Fixes are the iPhone's Data in the library document.
        val fixes = ((gw.document("library")["hq.voice.wordFixes"] as JsonObject)["v"])
        val bytes = SyncedValue.dataOf(fixes)!!.toString(Charsets.UTF_8)
        assertEquals(listOf(WordFix("kua", "CUA")), WordFixes.decode(bytes))
        val envelope = gw.meta["hermes-hq-sync.settings"] as JsonObject
        assertEquals(1, (envelope["v"] as JsonPrimitive).intOrNull)
        assertEquals("Android", (envelope["by"] as JsonPrimitive).content)
    }

    @Test fun anIphonesDocumentLandsInThisPhonesPreferences() {
        val gw = FakeGateway()
        val prompt = """[{"id":"8C1D5E0A-7A51-4E1B-9F11-2F3E4D5C6B7A","title":"Standup","text":"Summarize yesterday.","updated":787000000.5}]"""
        val tile = """{"o":{"provider":{"s":"openai"},"model":{"s":"gpt-6.2-astra"}}}"""
        fun entry(v: JsonElement) = buildJsonObject { put("at", 5_000_000); put("v", v) }
        gw.meta["hermes-hq-sync.settings"] = GatewaySyncEnvelope(5_000_000.0, "iPhone", JsonObject(mapOf(
            "hqn.appearance" to entry(SyncedValue.string("light")),
            "hq.voice.replyVoice" to entry(SyncedValue.string("iphone")),
            "hqn.theme.bubbleCorners" to entry(SyncedValue.number(10.0)),
            "hq.tileModels.fallback|{account}" to entry(HermesJson.parseToJsonElement(tile)),
            "hqn.theme.desktopLook" to entry(SyncedValue.bool(true)),          // an iPhone-only setting: nowhere to keep it
        ))).json
        gw.meta["hermes-hq-sync.library"] = GatewaySyncEnvelope(5_000_000.0, "iPhone", JsonObject(mapOf(
            "hq.prompts.library" to entry(SyncedValue.data(prompt.toByteArray())),
            "hq.voice.wordFixes" to entry(SyncedValue.data("""[{"heard":"hermes h q","meant":"Hermes HQ"}]""".toByteArray())),
        ))).json
        val b = Device(gw)
        b.pull()

        assertEquals("light", b.prefs(SyncedSettings.APP).getString("hq.appearance", null))
        assertEquals("phone", b.prefs(SyncedSettings.VOICE).getString("hq.voice.replyVoice", null))
        assertEquals(10, b.prefs(SyncedSettings.CHAT_LOOK).getInt("hqn.theme.bubbleCorners", 0))
        assertEquals(astra, b.tiles.fallbackModel)
        assertEquals(listOf(WordFix("hermes h q", "Hermes HQ")), WordFixes.decode(b.prefs(SyncedSettings.VOICE).getString(WordFixes.KEY, null)))
        val ours = HermesJson.parseToJsonElement(b.prefs(SyncedSettings.PROMPTS).getString("prompts", null)!!) as JsonArray
        val first = ours[0] as JsonObject
        assertEquals("8c1d5e0a-7a51-4e1b-9f11-2f3e4d5c6b7a", (first["id"] as JsonPrimitive).content)
        assertEquals(((787000000.5 + 978_307_200) * 1000).toLong(), (first["updated"] as JsonPrimitive).content.toLong())
        assertTrue(b.adopted.contains("hq.appearance"))
        // Taken and unchanged: the bytes read back as the iPhone wrote them, so nothing goes back just to reformat them.
        assertEquals(prompt, SyncedValue.dataOf(b.store.snapshot(true)["hq.prompts.library"])!!.toString(Charsets.UTF_8))
        b.push()
        assertEquals(0, gw.writes)
        // The iPhone-only setting stays in the document when this phone writes.
        b.set(SyncedSettings.APP) { putString("hq.appearance", "dark") }
        b.push()
        assertEquals(SyncedValue.bool(true), (gw.document("settings")["hqn.theme.desktopLook"] as JsonObject)["v"])
    }

    @Test fun credentialSoundingKeysAndOtherAccountsNeverTravel() {
        assertNull(SyncedSettings.accountWire("hq.tileModels.api_key|acct", "acct"))
        assertNull(SyncedSettings.accountWire("hq.tileModels.default|other", "acct"))
        assertNull(SyncedSettings.accountWire("hq.unlisted.default|acct", "acct"))
        assertEquals("hq.tileModels.default|{account}", SyncedSettings.accountWire("hq.tileModels.default|acct", "acct"))
        // An account key with a credential-sounding host still syncs: the check reads the key without the account.
        assertEquals("pages.filesRoot.{account}.otto", SyncedSettings.accountWire("pages.filesRoot.https://tokenhost.example.com\nsam.otto", "https://tokenhost.example.com\nsam"))

        val gw = FakeGateway()
        val a = Device(gw)
        TileModelSettings(a.prefs(SyncedSettings.TILE_MODELS), "https://other.example.com\nsam").defaultModel = haiku
        a.push()
        assertTrue(gw.meta["hermes-hq-sync.settings"]?.let { (it as JsonObject)["data"] as JsonObject }?.keys.orEmpty().none { it.startsWith("hq.tileModels.") })
    }

    @Test fun defaultProjectFolderAndBotColourTravelUnderTheIphonesKeys() {
        val gw = FakeGateway()
        val a = Device(gw)
        val b = Device(gw)
        val folderKey = "hqn.defaultProjectFolder.${a.account}.default"
        val colourKey = "hqn.botMessageColour.${a.account}.wren"
        a.set(SyncedSettings.APP) { putString(folderKey, "/home/sam/projects/demo") }
        a.set(SyncedSettings.CHAT_LOOK) { putString(colourKey, "face") }
        a.push()
        val doc = gw.document("settings")
        assertEquals(SyncedValue.string("/home/sam/projects/demo"), (doc["hqn.defaultProjectFolder.{account}.default"] as JsonObject)["v"])
        assertEquals(SyncedValue.string("face"), (doc["hqn.botMessageColour.{account}.wren"] as JsonObject)["v"])
        b.pull()
        assertEquals("/home/sam/projects/demo", b.prefs(SyncedSettings.APP).getString("hqn.defaultProjectFolder.${b.account}.default", null).let { it })
    }

    // ---- Merge rules ----------------------------------------------------------------------------------------------------

    @Test fun twoDevicesKeepEachOthersChangesAndTheNewerOfEachSettingWins() {
        val gw = FakeGateway()
        val a = Device(gw)
        val b = Device(gw)
        a.set(SyncedSettings.APP) { putString("hq.appearance", "dark") }
        a.push()
        b.pull()
        assertEquals("dark", b.prefs(SyncedSettings.APP).getString("hq.appearance", null))

        // Each changes a different setting while the other is away; both survive.
        a.set(SyncedSettings.APP) { putString("hq.chat.toolCallStyle", "rows") }
        b.set(SyncedSettings.CHAT_LOOK) { putString("hqn.thinkingDrive", "calm") }
        a.push()
        b.push()          // rebases over A's write
        a.pull()
        assertEquals("calm", a.prefs(SyncedSettings.CHAT_LOOK).getString("hqn.thinkingDrive", null))
        assertEquals("rows", b.prefs(SyncedSettings.APP).getString("hq.chat.toolCallStyle", null))

        // The same setting on both: the later change wins on both.
        a.set(SyncedSettings.APP) { putString("hq.appearance", "light") }
        b.set(SyncedSettings.APP) { putString("hq.appearance", "system") }
        a.push(); b.push(); a.pull()
        assertEquals("system", a.prefs(SyncedSettings.APP).getString("hq.appearance", null))
        assertEquals("system", b.prefs(SyncedSettings.APP).getString("hq.appearance", null))
    }

    @Test fun tileModelChoicesFollowTheAccountToAnotherDeviceSignedInDifferently() {
        val gw = FakeGateway()
        val a = Device(gw, "https://gw.example.com\nsam")
        val b = Device(gw, "https://gw.example.com/\nsam@example.com")
        a.tiles.defaultModel = haiku
        a.tiles.fallbackModel = astra
        a.tiles.setOverride(astra, "otto|job-1")
        a.push()
        b.pull()
        assertEquals(haiku, b.tiles.defaultModel)
        assertEquals(astra, b.tiles.fallbackModel)
        assertEquals(astra, b.tiles.override("otto|job-1"))
        // Back to each bot's own on B: A takes the removal.
        b.tiles.defaultModel = null
        clock += 1_000
        b.push(); a.pull()
        assertNull(a.tiles.defaultModel)
    }

    @Test fun removingASettingTravelsAsNull() {
        val gw = FakeGateway()
        val a = Device(gw); val b = Device(gw)
        a.set(SyncedSettings.VOICE) { putString(WordFixes.KEY, WordFixes.encode(listOf(WordFix("kua", "CUA")))) }
        a.push(); b.pull()
        assertNotNull(b.prefs(SyncedSettings.VOICE).getString(WordFixes.KEY, null))
        a.set(SyncedSettings.VOICE) { remove(WordFixes.KEY) }
        a.push(); b.pull()
        assertNull(b.prefs(SyncedSettings.VOICE).getString(WordFixes.KEY, null))
        assertEquals(JsonNull, (gw.document("library")["hq.voice.wordFixes"] as JsonObject)["v"])
    }

    @Test fun firstContactJoinsBothDevicesFavourites() {
        val gw = FakeGateway()
        val a = Device(gw); val b = Device(gw)
        fun favs(d: Device, vararg keys: String) = d.set(SyncedSettings.MODELS) { putString("${ModelPrefs.FAVORITES}|${d.account}", JsonArray(keys.map(::JsonPrimitive)).toString()) }
        favs(a, "anthropic::claude-opus-5-5", "openai::gpt-6.2-astra")
        a.push()
        favs(b, "openrouter::qwen/qwen3-coder")
        b.pull()          // B's own change waits: its write settles it
        b.push()          // first contact: B's own star joins A's
        val merged = HermesJson.parseToJsonElement(b.prefs(SyncedSettings.MODELS).getString("${ModelPrefs.FAVORITES}|${b.account}", null)!!) as JsonArray
        assertEquals(setOf("anthropic::claude-opus-5-5", "openai::gpt-6.2-astra", "openrouter::qwen/qwen3-coder"), merged.map { (it as JsonPrimitive).content }.toSet())
        a.pull()
        val back = HermesJson.parseToJsonElement(a.prefs(SyncedSettings.MODELS).getString("${ModelPrefs.FAVORITES}|${a.account}", null)!!) as JsonArray
        assertEquals(3, back.size)
    }

    @Test fun rebaseKeepsAStarAddedOnEachDevice() {
        val gw = FakeGateway()
        val a = Device(gw); val b = Device(gw)
        fun favs(d: Device, vararg keys: String) = d.set(SyncedSettings.MODELS) { putString("${ModelPrefs.FAVORITES}|${d.account}", JsonArray(keys.map(::JsonPrimitive)).toString()) }
        fun read(d: Device) = (HermesJson.parseToJsonElement(d.prefs(SyncedSettings.MODELS).getString("${ModelPrefs.FAVORITES}|${d.account}", null)!!) as JsonArray).map { (it as JsonPrimitive).content }.toSet()
        favs(a, "anthropic::claude-opus-5-5")
        a.push(); b.pull()
        favs(a, "anthropic::claude-opus-5-5", "openai::gpt-6.2-astra")
        favs(b, "anthropic::claude-opus-5-5", "openrouter::qwen/qwen3-coder")
        a.push(); b.push(); a.pull()
        val all = setOf("anthropic::claude-opus-5-5", "openai::gpt-6.2-astra", "openrouter::qwen/qwen3-coder")
        assertEquals(all, read(a))
        assertEquals(all, read(b))
    }

    @Test fun anUnstampedSettingTakesTheGatewaysCopyOnFirstContact() {
        val gw = FakeGateway()
        val a = Device(gw)
        a.set(SyncedSettings.APP) { putString("hq.appearance", "dark") }
        a.push()
        // B had a value from before sync existed (no time): the gateway's copy is the starting point.
        val tag = "pre-${System.nanoTime()}"
        context.getSharedPreferences("$tag-${SyncedSettings.APP}", Context.MODE_PRIVATE).edit().putString("hq.appearance", "light").commit()
        val store = SyncedSettingsStore({ context.getSharedPreferences("$tag-$it", Context.MODE_PRIVATE) }, "acct-b")
        val doc = SettingsSync(false, "acct-b", store, context.getSharedPreferences("$tag-book", Context.MODE_PRIVATE))
        doc.adoptSynced(gw.document("settings"), GatewaySyncMerge.FIRST_CONTACT, null)
        assertEquals("dark", context.getSharedPreferences("$tag-${SyncedSettings.APP}", Context.MODE_PRIVATE).getString("hq.appearance", null))
    }

    @Test fun anOlderRemoteValueNeverOverwritesANewerLocalOne() {
        val gw = FakeGateway()
        val a = Device(gw)
        a.set(SyncedSettings.APP) { putString("hq.appearance", "dark") }
        a.push()
        // A copy written long ago by a device whose clock is behind.
        val stale = JsonObject(mapOf("hqn.appearance" to buildJsonObject { put("at", 10); put("v", SyncedValue.string("light")) }))
        a.settings.adoptSynced(stale, GatewaySyncMerge.REPLACE, null)
        assertEquals("dark", a.prefs(SyncedSettings.APP).getString("hq.appearance", null))
    }

    // ---- The gateway ----------------------------------------------------------------------------------------------------

    @Test fun aConflictedWriteReadsAgainAndTriesOnce() {
        val gw = FakeGateway()
        val a = Device(gw)
        gw.refuseNext = 1
        a.set(SyncedSettings.APP) { putBoolean("hq.fileBrowser", true) }
        a.push()                       // refused: waits
        assertTrue(a.sync.hasPending)
        runBlocking { a.sync.flushNow() }
        assertFalse(a.sync.hasPending)
        assertEquals(SyncedValue.bool(true), (gw.document("settings")["hqn.fileBrowser"] as JsonObject)["v"])
    }

    @Test fun aGatewayThatCantKeepDocumentsIsNotAskedAgainUntilTheNextChange() {
        val gw = FakeGateway()
        val a = Device(gw)
        gw.error = RpcException(-32601, "Method not found")
        a.set(SyncedSettings.APP) { putBoolean("hq.fileBrowser", true) }
        a.push()
        val tries = gw.writes
        runBlocking { a.sync.flushNow() }
        assertEquals(tries, gw.writes)
        gw.error = null
        a.set(SyncedSettings.APP) { putBoolean("hq.fileBrowser", false) }
        a.push()
        assertEquals(SyncedValue.bool(false), (gw.document("settings")["hqn.fileBrowser"] as JsonObject)["v"])
    }

    @Test fun signOutForgetsOnlyThePerAccountBookkeeping() {
        val gw = FakeGateway()
        val a = Device(gw)
        a.set(SyncedSettings.APP) { putString("hq.appearance", "dark") }
        a.tiles.defaultModel = haiku
        a.push()
        SettingsSync.forgetAccountKeys(a.book, a.account)
        val stamps = HermesJson.parseToJsonElement(a.book.getString("hq.gatewaySync.stamps.settings|${a.account}", null)!!) as JsonObject
        assertTrue("hqn.appearance" in stamps)
        assertTrue(stamps.keys.none { it.contains(SyncedSettings.ACCOUNT_TOKEN) })
        assertFalse(a.book.contains(GatewaySync.stateKey("settings", a.account)))
    }

    @Test fun promptsConvertBetweenThisPhonesListAndTheIphones() {
        val ours = """[{"id":"5b8f4c2e-1111-4a2b-9c3d-000000000001","title":"","text":"Plan my week.","updated":1765000000123}]"""
        val theirs = HermesJson.parseToJsonElement(SyncedCodec.Prompts.toTheirs(ours)) as JsonArray
        val row = theirs[0] as JsonObject
        assertEquals("5B8F4C2E-1111-4A2B-9C3D-000000000001", (row["id"] as JsonPrimitive).content)
        val back = HermesJson.parseToJsonElement(SyncedCodec.Prompts.toOurs(theirs.toString())!!) as JsonArray
        assertEquals(HermesJson.parseToJsonElement(ours), back)
        assertEquals("[]", String(Base64.getDecoder().decode((SyncedCodec.Prompts.read("[]") as JsonObject)["d"].let { (it as JsonPrimitive).content })))
    }
}
