package net.sitekings.hermeshq

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.NousTokens
import net.sitekings.hermeshq.settings.CompletionCue
import net.sitekings.hermeshq.settings.ConfigCatalog
import net.sitekings.hermeshq.settings.GatewayNaming
import net.sitekings.hermeshq.settings.PluginReport
import net.sitekings.hermeshq.settings.PluginUpdate
import net.sitekings.hermeshq.settings.PluginWords
import net.sitekings.hermeshq.settings.SignOutWords
import net.sitekings.hermeshq.settings.bots.BotOps
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi
import net.sitekings.hermeshq.settings.bots.Connector
import net.sitekings.hermeshq.settings.bots.HeadRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors ported from upstream `Tests/Settings/SettingsModelTests.swift` and the Swift sources they cover. */
class SettingsPortTest {
    private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

    // ---- U5 gateway names ----------------------------------------------------------------------------------------

    @Test fun namesTheGatewayByItsComputer() {
        val cases = listOf(
            "http://100.101.102.103:9119" to "Your Gateway", "http://127.0.0.1:9241" to "Your Gateway",
            "http://[::1]:9119" to "Your Gateway", "http://localhost:9119" to "Your Gateway",
            "https://mac-mini.tail1234.ts.net" to "Mac mini", "http://alexs-Mac-Studio.local:9119" to "Alex’s Mac Studio",
            "http://alexs-macbook-pro.local:9119" to "Alex’s MacBook Pro", "" to "Your Gateway", "not a url" to "Your Gateway",
        )
        cases.forEach { (url, want) -> assertEquals(url, want, GatewayNaming.friendlyName(url)) }
    }

    @Test fun putsTheAddressOnItsOwnLine() {
        assertEquals("100.101.102.103:9119", GatewayNaming.host("http://100.101.102.103:9119/", port = true))
        assertEquals("gw.example.com", GatewayNaming.host("https://gw.example.com/path", port = true))
        assertEquals("", GatewayNaming.host(null, port = true))
    }

    @Test fun rowsNameEachGatewayWithWhoIsSignedIn() {
        assertEquals("Office Mac" to "office-mac.tail1234.ts.net · owner", GatewayNaming.row("https://office-mac.tail1234.ts.net", null, "owner", true))
        assertEquals("100.101.102.103:9400" to "qa · Signed Out", GatewayNaming.row("http://100.101.102.103:9400", null, "qa", false))
        assertEquals("Work Server" to "100.101.102.103:9400 · qa", GatewayNaming.row("http://100.101.102.103:9400", "Work Server", "qa", true))
        assertEquals("100.101.102.103:9400", GatewayNaming.row("http://100.101.102.103:9400", "  ", "qa", true).first)
    }

    @Test fun signOutAndRemoveSayWhatGoes() {
        assertEquals("its drafts", SignOutWords.lost(0, 0))
        assertEquals("its drafts and 1 unsent message", SignOutWords.lost(1, 0))
        assertEquals("its drafts, 2 unsent messages and 1 voice recording", SignOutWords.lost(2, 1))
        val only = SignOutWords.signOut("Home Mac", null, 0, 0)
        assertEquals("Sign out of Home Mac?", only.first)
        assertEquals("Its drafts on this phone are deleted. Your bots and chats stay on Home Mac. You can sign in again any time.", only.second)
        assertEquals(
            "Studio leaves this list and HQ switches to Mac Mini. Its drafts, 2 unsent messages and 3 voice recordings on this phone are deleted. " +
                "Your bots and chats stay on Studio. You can sign in again any time.",
            SignOutWords.signOut("Studio", "Mac Mini", 2, 3).second,
        )
        assertEquals("qa is signed out of this gateway on this phone, and its drafts here are deleted. You can add it again.", SignOutWords.remove("qa", 0, 0))
    }

    @Test fun nousAccountsReadNousAccount() {
        val nous = GatewayAccount("http://127.0.0.1:9739", "nous:x", nous = NousTokens(accessToken = "t", refreshToken = "r", expiresAt = 0, userId = "u"))
        assertEquals("Nous account", GatewayNaming.accountName(nous))
        assertEquals("qa", GatewayNaming.accountName(GatewayAccount("http://127.0.0.1:9738", "qa")))
    }

    // ---- U7 heads (web values from `head.ts`) --------------------------------------------------------------------

    private val web: JsonObject by lazy {
        Json.parseToJsonElement(javaClass.classLoader!!.getResource("settings-web-heads.json")!!.readText()).jsonObject
    }

    /** Every field except `hat`, which native always writes as "none". */
    private fun same(record: HeadRecord, expected: JsonElement?) {
        assertEquals((expected as JsonObject) - "hat", record.stored - "hat")
    }

    @Test fun storedHeadOfTheDefaultAndOfAnEditMatchTheSpec() {
        same(HeadRecord.defaultShapeRecord("ivy"), web["defaultIvy"])
        val edited = HeadRecord.defaultShapeRecord("ivy").copy(form = "hex", look = "ovals")
        assertEquals(web["editedIvy"], edited.stored)
    }

    @Test fun rollHeadAndIdeasMatchTheWebWithAFixedSeed() {
        val random = Head.Companion.Mulberry(42)
        val roll = HeadRecord.roll({ random.next() }, "shape")
        same(roll, web["roll42"])
        assertEquals("none", roll.hat)
        val hashed = Head.Companion.Mulberry(HeadRecord.nameHash("research|shape|3"))
        same(HeadRecord.roll({ hashed.next() }, "shape"), web["rollHash"])
        val ideas = HeadRecord.ideas("ivy", "Ivy Plans trips", 0)
        assertEquals(10, ideas.size)
        ideas.forEachIndexed { i, idea -> same(idea, (web["ideasIvy"] as JsonArray)[i]) }
        HeadRecord.ideas("inbox", "Inbox Sorts my email", 1).forEachIndexed { i, idea -> same(idea, (web["ideasInbox"] as JsonArray)[i]) }
    }

    @Test fun parseHeadMatchesTheWebForOldRecords() {
        val old = HeadRecord.parse(j("""{"theme":"shape","color":"teal","seed":5.5,"form":"star","mouth":"smile","blush":true,"tile":"dark","v":4}"""))
        assertEquals(JsonObject(web["parsedOld"]!!.jsonObject + ("headset" to JsonPrimitive(false))), old!!.stored)
        val dots = HeadRecord.parse(j("""{"theme":"dots","pattern":"face","seed":1234,"v":3}"""))
        assertEquals(JsonObject(web["parsedDots"]!!.jsonObject + ("headset" to JsonPrimitive(false))), dots!!.stored)
        assertNull(HeadRecord.parse(JsonPrimitive("x")))
        assertNull(HeadRecord.parse(j("""{"color":"teal"}""")))
        val record = HeadRecord.defaultShapeRecord("research")
        assertEquals(record, HeadRecord.parse(record.stored))
    }

    @Test fun savesNeverWriteAHat() {
        val record = HeadRecord.defaultShapeRecord("x").copy(hat = "crown")
        assertEquals("none", record.forSaving.hat)
        assertEquals(JsonPrimitive("none"), record.forSaving.stored["hat"])
        assertEquals("none", HeadRecord.parse(j("""{"theme":"robot","shape":"dome"}"""))!!.themedAsShape.tile)
    }

    @Test fun recognisesTheDesktopCopyBy288Square() {
        fun png(w: Int, h: Int): String {
            val bytes = mutableListOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52)
            listOf(w, h).forEach { v -> bytes += listOf(v ushr 24, (v ushr 16) and 0xFF, (v ushr 8) and 0xFF, v and 0xFF) }
            bytes += listOf(8, 6, 0, 0, 0)
            return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(ByteArray(bytes.size) { bytes[it].toByte() })
        }
        assertTrue(BotOps.isHeadMirror(png(288, 288)))
        assertFalse(BotOps.isHeadMirror(png(288, 512)))
        assertFalse(BotOps.isHeadMirror(png(512, 512)))
        assertFalse(BotOps.isHeadMirror("data:image/jpeg;base64,/9j/4AAQ"))
        assertFalse(BotOps.isHeadMirror(null))
    }

    // ---- Head compare-and-swap outcomes (upstream `BotStore.saveHead`) -------------------------------------------

    @Test fun headSaveOutcomes() {
        assertEquals(BotOps.HeadOutcome.Conflict(7), BotOps.headOutcome(j("""{"applied":{"ui_meta":false,"ui_meta_conflicts":{"dispatch-head":{"expected":3,"actual":7}}}}"""), 3))
        assertEquals(BotOps.HeadOutcome.Failed(BotOps.HEAD_UNSUPPORTED), BotOps.headOutcome(j("""{"ok":true}"""), 3))
        assertEquals(BotOps.HeadOutcome.Failed(BotOps.HEAD_UNSUPPORTED), BotOps.headOutcome(j("""{"applied":{"description":true}}"""), 3))
        assertEquals(BotOps.HeadOutcome.Failed(BotOps.HEAD_NOT_SAVED), BotOps.headOutcome(j("""{"applied":{"ui_meta":false}}"""), 3))
        assertEquals(BotOps.HeadOutcome.Saved(9), BotOps.headOutcome(j("""{"applied":{"ui_meta":true,"ui_meta_revisions":{"dispatch-head":9}}}"""), 3))
        assertEquals(BotOps.HeadOutcome.Saved(4), BotOps.headOutcome(j("""{"applied":{"ui_meta":true}}"""), 3))
        val params = BotOps.headParams("ivy", null, 5)
        assertEquals(JsonPrimitive(5), params["ui_meta_expected_revisions"]!!.jsonObject["dispatch-head"])
        assertEquals(JsonNull, params["ui_meta"]!!.jsonObject["dispatch-head"])
    }

    @Test fun sectionMovesWriteTheSectionOrThePinnedHome() {
        val plain = BotOps.sectionMovePatch(mapOf("sectionId" to JsonPrimitive("a")), "b", "Work")
        assertEquals(JsonPrimitive("b"), plain["sectionId"]); assertEquals(JsonPrimitive("Work"), plain["sectionName"])
        val none = BotOps.sectionMovePatch(null, null, null)
        assertEquals(JsonNull, none["sectionId"])
        val pinned = BotOps.sectionMovePatch(mapOf("pinned" to JsonPrimitive(true)), "b", "Work")
        assertEquals(setOf(net.sitekings.hermeshq.actions.PinnedSection.HOME_KEY), pinned.keys)
    }

    // ---- U8 install-blocked parsing ------------------------------------------------------------------------------

    @Test fun installBlockedCurrentAndLegacyShapes() {
        val current = listOf(
            "Scanning…", "Not installed: the security scan found 2 high-risk pattern(s) in 'org/skill' (listed above).",
            "Hermes never installs unverified skills with high-risk findings, even with --force.",
        )
        assertEquals(2 to true, CapabilitiesApi.installBlocked(current))
        assertEquals(0 to false, CapabilitiesApi.installBlocked(listOf("Not installed:   the security scan found", "high-risk pattern(s) in 'official/x'. Re-run with --force.")))
        assertEquals(3 to true, CapabilitiesApi.installBlocked(listOf("Installation blocked: Blocked (community source + caution verdict, 3 findings). Use --force to override.")))
        assertEquals(1 to false, CapabilitiesApi.installBlocked(listOf("Installation blocked: Blocked (official source + caution verdict, 1 finding).")))
        assertNull(CapabilitiesApi.installBlocked(listOf("Installed blender-mcp")))
        assertEquals(
            "The security scan flagged 2 items to review and the skill comes from an unverified source. Read the scan before deciding whether to trust the author.",
            CapabilitiesApi.blockedMessage(2, true),
        )
        assertEquals("The security scan flagged risky patterns to review. Read the scan before deciding whether to trust the author.", CapabilitiesApi.blockedMessage(0, false))
    }

    @Test fun connectorStatusWords() {
        fun c(status: String?, enabled: Boolean = true, tools: Int = 0) = Connector("x", enabled, null, status, tools)
        assertEquals("Connected · 3 tools", CapabilitiesApi.statusWords(c("connected", tools = 3)))
        assertEquals("Connected · 1 tool", CapabilitiesApi.statusWords(c("connected", tools = 1)))
        assertEquals("Off", CapabilitiesApi.statusWords(c("connected", enabled = false)))
        assertEquals("Couldn’t connect", CapabilitiesApi.statusWords(c("failed")))
        assertEquals("Starts when needed", CapabilitiesApi.statusWords(c("configured")))
        assertEquals("Not started", CapabilitiesApi.statusWords(c(null)))
    }

    // ---- Plugin and add-on reminders (upstream `PluginUpdateReminder`, `AddOnReminder`) ---------------------------

    @Test fun reminderWords() {
        val bots = PluginReport(lacking = listOf("Delfi", "Lake", "Third"))
        assertEquals("Add-on Update Available", bots.addOnTitle)
        assertEquals("Delfi, Lake and 1 more don’t have Hermes’s add-on for HQ yet, so their approvals and questions can’t reach you.", bots.addOnFooter)
        assertEquals("Solo doesn’t have Hermes’s add-on for HQ yet, so its approvals and questions can’t reach you.", PluginReport(lacking = listOf("Solo")).addOnFooter)
        assertEquals("Add-on Needed", PluginReport(main = PluginReport.AddOnNeed.MISSING).addOnTitle)
        val one = PluginReport(updates = listOf(PluginUpdate("default", "Hermes", "google", "1.0", "1.1"), PluginUpdate("ivy", "Ivy", "google", "1.0", "1.1")))
        assertEquals("Plugin Update Available", one.pluginTitle)
        assertEquals("Google has a newer version.", one.pluginFooter)
        val two = PluginReport(updates = listOf(PluginUpdate("default", "Hermes", "weather-now", "1", null), PluginUpdate("default", "Hermes", "google", "1", null)))
        assertEquals("2 Plugin Updates Available", two.pluginTitle)
        assertEquals("Weather Now and Google have newer versions.", two.pluginFooter)
        assertNull(PluginReport().addOnTitle); assertNull(PluginReport().pluginTitle)
        assertTrue(PluginWords.versionAtLeast("0.9.94", "0.9.93"))
        assertTrue(PluginWords.versionAtLeast("0.9.12", "0.9.9"))
        assertFalse(PluginWords.versionAtLeast("0.9", "0.9.1"))
        assertFalse(PluginWords.versionAtLeast("beta", "0.1"))
    }

    // ---- Catalog and sound -----------------------------------------------------------------------------------------

    @Test fun terminalPageShowsOnlyTheSelectedBackendsImage() {
        assertEquals(listOf("terminal.backend", "terminal.timeout"), ConfigCatalog.terminal(null).keys)
        assertEquals(listOf("terminal.backend", "terminal.timeout", "terminal.docker_image"), ConfigCatalog.terminal(j("""{"terminal":{"backend":"docker"}}""")).keys)
        assertEquals(listOf("terminal.backend", "terminal.timeout"), ConfigCatalog.terminal(j("""{"terminal":{"backend":"ssh"}}""")).keys)
    }

    @Test fun completionSoundsRenderAudibleSamples() {
        listOf(1, 4, 7, 10).forEach { v ->
            val samples = CompletionCue.render(v)
            assertTrue("variant $v", samples.size > 44_100 / 10)
            assertTrue("variant $v peak", samples.maxOf { kotlin.math.abs(it.toInt()) } > 1_000)
        }
    }
}
