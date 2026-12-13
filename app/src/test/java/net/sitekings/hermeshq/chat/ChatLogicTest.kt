package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** Vectors ported from the iOS app's tests (ApprovalExpiry, ModelNames, ChatActions, MenusUnit, LinkText, CodeLanguage). */
class ChatLogicTest {
    // ---- ApprovalExpiry ----

    @Test fun approvalExpiryLabels() {
        val t0 = 1_000_000.0
        assertEquals("Expires within 0:42", ApprovalExpiry.label(t0, 60.0, t0 + 18))
        assertEquals("Expires within 0:01", ApprovalExpiry.label(t0, 60.0, t0 + 59.5))
        assertEquals("Expired", ApprovalExpiry.label(t0, 60.0, t0 + 60))
        assertEquals("Expires within 5 min", ApprovalExpiry.label(t0, 300.0, t0 + 10))
        assertEquals("Expires within 1:25", ApprovalExpiry.label(t0, 300.0, t0 + 215))
        assertEquals("Expires within 2 min", ApprovalExpiry.label(t0, 91.0, t0))
        assertEquals("Expires within 1:30", ApprovalExpiry.label(t0, 90.0, t0))
        assertEquals("Expired", ApprovalExpiry.label(t0, 0.0, t0))
        assertEquals("Expires within 99 min", ApprovalExpiry.label(t0, 99 * 60.0, t0))
        assertEquals("Expires within 2 h", ApprovalExpiry.label(t0, 120 * 60.0, t0))
        assertEquals("Expires within 90 min", ApprovalExpiry.label(t0, 120 * 60.0, t0 + 1800))
    }

    @Test fun approvalCountdownAndTimeout() {
        val t0 = 1_000_000.0
        assertEquals("Expires within 0:00" to true, ApprovalExpiry.countdown(t0, 60.0, t0 + 1, t0 + 61))
        assertEquals("Expired" to false, ApprovalExpiry.countdown(t0, 60.0, t0 + 61, t0 + 61))
        assertEquals("" to false, ApprovalExpiry.countdown(t0, null, null, t0))
        assertEquals(120.0, ApprovalExpiry.timeout(Json.parseToJsonElement("""{"approvals":{"timeout":120}}""")), 0.0)
        assertEquals(45.0, ApprovalExpiry.timeout(Json.parseToJsonElement("""{"approvals":{"timeout":"45"}}""")), 0.0)
        assertEquals(300.0, ApprovalExpiry.timeout(Json.parseToJsonElement("""{"approvals":{"timeout":0}}""")), 0.0)
        assertEquals(300.0, ApprovalExpiry.timeout(Json.parseToJsonElement("""{}""")), 0.0)
    }

    // ---- ModelNames ----

    @Test fun modelDisplayNames() {
        val cases = listOf(
            Triple("claude-opus-4-5-20251101", "Opus 4.5", "Opus 4.5"),
            Triple("claude-sonnet-5[1m]", "Sonnet 5 1M", "Sonnet 5"),
            Triple("gpt-5.5-fast", "GPT 5.5 Fast", "GPT 5.5 · Fast"),
            Triple("gemini-2.5-pro", "Gemini 2.5 Pro", "Gemini 2.5 Pro"),
            Triple("glm-5.2", "GLM 5.2", "GLM 5.2"),
            Triple("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", "DeepSeek V4.1 · Flash"),
            Triple("anthropic/claude-opus-4.5", "Opus 4.5", "Opus 4.5"),
            Triple("qwen2.5-coder:14b", "Qwen2.5 Coder:14B", "Qwen2.5 Coder:14B"),
            Triple("Qwen3-30B-A3B-Instruct-2507-UD-Q4_K_XL", "Qwen3 30B A3B Q4", "Qwen3 30B A3B"),
            Triple("moonshotai/kimi-k2-thinking", "Kimi K2 Thinking", "Kimi K2 · Thinking"),
            Triple("hermes-4", "Hermes 4", "Hermes 4"),
            Triple("", "No model", "No model"),
        )
        for ((id, name, pill) in cases) {
            assertEquals(id, name, ModelNames.displayName(id))
            assertEquals(id, pill, ModelNames.pillLabel(id))
        }
    }

    @Test fun cloudWrappersUnwrap() {
        val cases = mapOf(
            "us.anthropic.claude-3-7-sonnet-20250219-v1:0" to "3.7 Sonnet",
            "anthropic.claude-3-5-haiku-20241022-v1:0" to "3.5 Haiku",
            "amazon.nova-pro-v1:0" to "Nova Pro",
            "claude-3-5-sonnet@20240620" to "3.5 Sonnet",
            "claude-sonnet-4@20250514" to "Sonnet 4",
            "meta-llama/llama-3.3-70b-instruct:free" to "Llama 3.3 70B Instruct Free",
            "openai/gpt-oss-20b:free" to "GPT OSS 20B Free",
            "gpt-4o-2024-08-06" to "GPT 4o",
            "ft:gpt-4o-mini-2024-07-18:acme::9abcDEF" to "GPT 4o Mini Fine-tuned",
            "unsloth/Qwen3-30B-A3B-GGUF:Q4_K_M" to "Qwen3 30B A3B Q4",
            "lmstudio-community/Meta-Llama-3.1-8B-Instruct-GGUF" to "Meta Llama 3.1 8B Instruct",
        )
        for ((id, name) in cases) assertEquals(id, name, ModelNames.displayName(id))
    }

    // ---- ChatTime: day lines, runs, times ----

    private val zone = ZoneId.of("America/New_York")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toEpochSecond().toDouble()
    private fun msg(id: String, role: ChatMessage.Role, t: Double?, text: String = "x") = ChatMessage(id, role, listOf(Part.Text(text)), t)

    @Test fun separatorsAndRuns() {
        val now = at(2026, 12, 12, 18, 0)
        val messages = listOf(
            msg("u1", ChatMessage.Role.USER, at(2026, 12, 10, 9, 0)),
            msg("a1", ChatMessage.Role.ASSISTANT, at(2026, 12, 10, 9, 1)),
            msg("a2", ChatMessage.Role.ASSISTANT, at(2026, 12, 10, 9, 3)),
            msg("u2", ChatMessage.Role.USER, at(2026, 12, 11, 20, 0)),
            msg("u3", ChatMessage.Role.USER, at(2026, 12, 12, 8, 55)),
            msg("a3", ChatMessage.Role.ASSISTANT, at(2026, 12, 12, 9, 40)),
        )
        val l = ChatTime.layout(messages, now, zone, Locale.US)
        assertEquals("Dec 10 9:00 AM", l["u1"]?.separator)
        assertNull(l["a1"]?.separator)
        assertTrue(l["a2"]!!.joinsAbove)
        assertFalse(l["a1"]!!.endsRun)
        assertTrue(l["a2"]!!.endsRun)
        assertEquals("Yesterday 8:00 PM", l["u2"]?.separator)
        assertEquals("Today 8:55 AM", l["u3"]?.separator)
        // A same-day gap of half an hour or more shows the clock only.
        assertEquals("9:40 AM", l["a3"]?.separator)
        assertEquals("9:14 AM", ChatTime.clock(at(2026, 12, 12, 9, 14), zone, Locale.US))
    }

    // ---- Message menu, rewinds, branch, export ----

    @Test fun replyAndYourMenus() {
        val ctx = MessageActions.Context(latest = true)
        assertEquals(listOf(MessageActions.Item.COPY, MessageActions.Item.SHARE), MessageActions.tiles(MessageActions.Kind.REPLY, ctx).map { it.id })
        assertEquals(listOf(MessageActions.Item.SELECT_TEXT, MessageActions.Item.REGENERATE, MessageActions.Item.BRANCH), MessageActions.rows(MessageActions.Kind.REPLY, ctx).map { it.id })
        assertEquals(listOf(MessageActions.Item.SELECT_TEXT, MessageActions.Item.BRANCH), MessageActions.rows(MessageActions.Kind.REPLY, MessageActions.Context()).map { it.id })
        assertEquals("Show Steps", MessageActions.rows(MessageActions.Kind.REPLY, MessageActions.Context(steps = true)).last().title)
        val mine = MessageActions.Context(canEdit = true, canRewind = true)
        assertEquals(listOf(MessageActions.Item.COPY, MessageActions.Item.EDIT), MessageActions.tiles(MessageActions.Kind.YOU, mine).map { it.id })
        val rows = MessageActions.rows(MessageActions.Kind.YOU, mine)
        assertEquals(listOf(MessageActions.Item.SELECT_TEXT, MessageActions.Item.REWIND), rows.map { it.id })
        assertTrue(rows.last().destructive)
        assertEquals("Rewind to Here", rows.last().title)
        val undelivered = MessageActions.rows(MessageActions.Kind.YOU, MessageActions.Context(undelivered = true))
        assertEquals(listOf("Select Text", "Send Again", "Delete"), undelivered.map { it.title })
        val streaming = MessageActions.Context(latest = true, streaming = true)
        val all = MessageActions.tiles(MessageActions.Kind.REPLY, streaming) + MessageActions.rows(MessageActions.Kind.REPLY, streaming)
        assertEquals(listOf(MessageActions.Item.COPY, MessageActions.Item.SELECT_TEXT), all.filter { !it.disabled }.map { it.id })
        val running = MessageActions.rows(MessageActions.Kind.REPLY, MessageActions.Context(latest = true, running = true))
        assertTrue(running.first { it.id == MessageActions.Item.REGENERATE }.disabled)
        assertTrue(running.first { it.id == MessageActions.Item.BRANCH }.disabled)
        val offline = MessageActions.rows(MessageActions.Kind.YOU, MessageActions.Context(canRewind = true, offline = true))
        assertTrue(offline.first { it.id == MessageActions.Item.REWIND }.disabled)
        assertFalse(offline.first { it.id == MessageActions.Item.SELECT_TEXT }.disabled)
    }

    @Test fun holdMenuTitle() {
        assertEquals("Hermes · 9:14 AM", MessageActions.title("Hermes", null, null, "9:14 AM"))
        assertEquals("Hermes · Opus 4.5 · 9:14 AM", MessageActions.title("Hermes", "Opus 4.5", "Sonnet 5", "9:14 AM"))
        assertEquals("You", MessageActions.title("You", "Sonnet 5", "Sonnet 5", ""))
    }

    @Test fun rewindParamsAndSurvivors() {
        val p = RewindParams.make(13, listOf(11, 12, 13, 14))
        assertEquals(JsonPrimitive(13L), p["truncate_before_row_id"])
        assertEquals(JsonPrimitive(true), p["confirm_truncate"])
        assertEquals(JsonPrimitive(true), p["confirm_empty_truncate"])
        assertEquals(JsonArray(listOf(11L, 12L, 13L, 14L).map { JsonPrimitive(it) }), p["rebind_survivor_row_ids"])
        assertNull(p["truncate_before_user_ordinal"])
        val map = RewindParams.survivorMap(buildJsonObject {
            put("survivor_row_id_map", buildJsonObject { put("11", 21); put("12", JsonNull); put("x", 3) })
        })
        assertEquals(2, map.size)
        assertEquals(21L, map[11])
        assertTrue(map.containsKey(12) && map[12] == null)
        assertTrue(RewindParams.survivorMap(buildJsonObject { put("status", "streaming") }).isEmpty())
    }

    @Test fun branchCountsTextMessages() {
        val messages = listOf(
            msg("u1", ChatMessage.Role.USER, null), msg("a1", ChatMessage.Role.ASSISTANT, null),
            ChatMessage("n1", ChatMessage.Role.SYSTEM, listOf(Part.Text("notice")), systemNotice = true),
            ChatMessage("t1", ChatMessage.Role.ASSISTANT, listOf(Part.Tool("c1", "terminal"))),
            msg("u2", ChatMessage.Role.USER, null),
        )
        assertEquals(2, RewindParams.branchCount("a1", messages))
        assertEquals(3, RewindParams.branchCount("u2", messages))
        assertNull(RewindParams.branchCount("missing", messages))
    }

    @Test fun exportNameAndPayload() {
        assertEquals("trip-planning-20261005.json", ChatExport.fileName("20261005_090000_menus001", "Trip planning!"))
        assertEquals("session-abc.json", ChatExport.fileName("abc", null))
        assertEquals("session-abc.json", ChatExport.fileName("abc", "  ✈️  "))
        val text = ChatExport.payload("s1", "Trip", listOf(buildJsonObject { put("role", "user"); put("content", "hi"); put("id", 3) }), Instant.parse("2026-12-12T00:00:00Z"))
        val json = Json.parseToJsonElement(text).jsonObject
        assertEquals(listOf("exported_at", "session_id", "title", "session", "message_count", "messages"), json.keys.toList())
        assertEquals(JsonPrimitive("s1"), json["session_id"])
        assertEquals(JsonNull, json["session"])
        assertEquals(JsonPrimitive(1), json["message_count"])
    }

    // ---- Find ----

    @Test fun findIsCaseAndDiacriticInsensitive() {
        val messages = listOf(
            msg("u1", ChatMessage.Role.USER, null, "Any café ideas in Lisbon?"),
            msg("a1", ChatMessage.Role.ASSISTANT, null, "Try the CAFE by the river."),
            ChatMessage("n1", ChatMessage.Role.SYSTEM, listOf(Part.Text("cafe notice")), systemNotice = true),
        )
        assertEquals(listOf("u1", "a1"), ChatFind.matches("cafe", messages))
        assertEquals(listOf("u1"), ChatFind.matches("  lisbon ", messages))
        assertTrue(ChatFind.matches("", messages).isEmpty())
        assertEquals(listOf("a1"), ChatFind.matches("river", messages + msg("s1", ChatMessage.Role.SYSTEM, null, "river"), skip = setOf("s1")))
        assertEquals(2, ChatFind.occurrences("an", "a banana"))
        assertEquals(2, ChatFind.occurrences("aa", "aaaa"))
        assertEquals("2 of 5", ChatFind.countText(1, 5, "x"))
        assertEquals("No Results", ChatFind.countText(null, 0, "x"))
        assertEquals("", ChatFind.countText(null, 0, "  "))
        assertEquals("No Results Yet", ChatFind.countText(null, 0, "x", hasOlder = true))
        assertEquals(0, ChatFind.step(4, 5, true))
        assertEquals(4, ChatFind.step(0, 5, false))
        assertEquals(2, ChatFind.step(null, 3, false))
        assertNull(ChatFind.step(null, 0, true))
    }

    // ---- Slash commands ----

    private fun catalog() = CommandsCatalog.parse(Json.parseToJsonElement("""
        {"pairs":[["/help","Show help"],["/new","Start a new session"],["/title","Set the title"],["/status","Show current session status"],
                  ["/model","Switch model"],["/usage","Show usage"],["/yolo","Toggle YOLO"],["/plan","Write a plan"],["/release-notes","Draft release notes"]],
         "categories":[{"name":"Session","pairs":[["/new","Start a new session"],["/title","Set the title"],["/status","Show current session status"]]},
                       {"name":"Configuration","pairs":[["/model","Switch model"],["/yolo","Toggle YOLO"]]},
                       {"name":"Info","pairs":[["/help","Show help"],["/usage","Show usage"]]},
                       {"name":"Tools & Skills","pairs":[["/plan","Write a plan"]]}],
         "commands":{"/plan":{"argument_mode":"text"}},
         "skills":{"/release-notes":{"usage":"Draft release notes"}}}
    """.trimIndent()))

    @Test fun slashTextAndPicks() {
        assertTrue(SlashCatalog.matches("/usage"))
        assertTrue(SlashCatalog.matches("/plan a\n b"))
        assertFalse(SlashCatalog.matches("/usr/local"))
        assertFalse(SlashCatalog.matches("run /x"))
        assertTrue(SlashCatalog.matches("/"))
        assertTrue(SlashCatalog.matches("  /status  "))
        assertEquals("usage" to "", SlashCatalog.parse("/usage"))
        assertEquals("plan" to "a\n b", SlashCatalog.parse("/Plan a\n b "))
        assertEquals("" to "", SlashCatalog.parse("/"))
        assertEquals("" to "", SlashCatalog.parse("/ words"))
        assertEquals("Turn On YOLO?", SlashCatalog.confirmation("/yolo", yoloOn = false)?.title)
        assertNull(SlashCatalog.confirmation("/yolo", yoloOn = true))
        assertEquals("Undo", SlashCatalog.confirmation("/UNDO", yoloOn = false)?.button)
        assertNull(SlashCatalog.confirmation("/status", yoloOn = false))
        val c = catalog()
        assertEquals(SlashCatalog.PickAction.MODELS, SlashCatalog.pickAction(SlashCatalog.Row("/model", "", false), c))
        assertEquals(SlashCatalog.PickAction.SEND, SlashCatalog.pickAction(SlashCatalog.Row("/status", "", false), c))
        assertEquals(SlashCatalog.PickAction.INSERT, SlashCatalog.pickAction(SlashCatalog.Row("/plan", "", false), c))
        assertEquals("/plan ", SlashCatalog.commandInsert("plan"))
        assertEquals("sta", SlashCatalog.drawerQuery("/sta"))
        assertEquals("", SlashCatalog.drawerQuery("/"))
        assertNull(SlashCatalog.drawerQuery("/status now"))
        assertNull(SlashCatalog.drawerQuery("/usr/local"))
    }

    @Test fun slashSectionsAndSearch() {
        val sections = SlashCatalog.sections(catalog())
        val all = sections.flatMap { it.rows }.map { it.command }
        assertTrue(all.contains("/title") && all.contains("/status"))
        assertTrue(sections.any { s -> s.rows.any { it.skill && it.command == "/release-notes" } })
        val bot = SlashCatalog.sections(catalog(), isBotChat = true).flatMap { it.rows }.map { it.command }
        assertFalse(bot.contains("/title") || bot.contains("/help"))
        assertEquals(listOf("/usage"), SlashCatalog.filter(sections, "usage").flatMap { it.rows }.map { it.command })
        assertEquals(listOf("/status"), SlashCatalog.filter(sections, "/STATUS").flatMap { it.rows }.map { it.command })
        assertTrue(SlashCatalog.filter(sections, "nothing like it").isEmpty())
        assertEquals("Show the commands list", SlashCatalog.plainDescription("/help", null))
        assertEquals("Frob things", SlashCatalog.plainDescription("/frob", "Frob things: /frob [a|b] [--force]"))
        assertEquals("Start a new thing", SlashCatalog.plainDescription("/frob", "start a new thing"))
    }

    @Test fun slashResultsRender() {
        assertEquals("✓ Compressed\n  10k → 2k tokens", SlashResults.render(Json.parseToJsonElement("""{"summary":{"headline":"Compressed","token_line":"10k → 2k tokens"}}""")))
        assertEquals("Stopped 2 background processes.", SlashResults.render(Json.parseToJsonElement("""{"killed":2}""")))
        assertEquals("No background processes to stop.", SlashResults.render(Json.parseToJsonElement("""{"killed":0}""")))
        assertEquals("prefill", SlashResults.directive(Json.parseToJsonElement("""{"type":"prefill","message":"hi"}"""))?.get("type")?.let { (it as JsonPrimitive).content })
        assertNull(SlashResults.directive(Json.parseToJsonElement("""{"type":"send"}""")))
    }

    // ---- Composer helpers ----

    @Test fun linkText() {
        assertEquals("https://example.com/post", LinkText.normalised("example.com/post"))
        assertEquals("https://Sub.Example.co.uk?x=1", LinkText.normalised("  Sub.Example.co.uk?x=1 "))
        assertEquals("https://10.0.0.1:8080/x", LinkText.normalised("10.0.0.1:8080/x"))
        assertEquals("HTTPS://A.COM", LinkText.normalised("HTTPS://A.COM"))
        assertEquals("hello world", LinkText.normalised("hello world"))
        assertEquals("mailto:a@b.co", LinkText.normalised("mailto:a@b.co"))
        assertEquals("ftp://x.com", LinkText.normalised("ftp://x.com"))
        assertTrue(LinkText.isLink("https://a"))
        assertFalse(LinkText.isLink("https://"))
        assertFalse(LinkText.isLink("ftp://a.com"))
        assertEquals("example.com/post", LinkText.display("https://example.com/post"))
        assertEquals("`https://e.com/a(b)`", LinkText.refValue("https://e.com/a(b)"))
        assertEquals("\"a `b` c\"", LinkText.refValue("a `b` c"))
        assertEquals("@url:https://example.com/post\n\nhi", LinkText.withLinks("hi", listOf("https://example.com/post")))
        assertEquals("@url:https://example.com/post", LinkText.withLinks("", listOf("https://example.com/post")))
    }

    @Test fun codeLanguagesAndThinking() {
        assertEquals("Shell", CodeLanguage.label("bash"))
        assertEquals("Python", CodeLanguage.label("py"))
        assertEquals("HCL", CodeLanguage.label("hcl"))
        assertNull(CodeLanguage.label("text"))
        assertNull(CodeLanguage.label(""))
        assertEquals("Elm", CodeLanguage.label("elm"))
        assertEquals("Low · Thinks briefly", ThinkingLevels.label("low"))
        assertEquals(8, ThinkingLevels.stops.size)
        val spans = CodeHighlight.spans("val x = \"hi\" // note", "Kotlin")
        assertEquals(listOf(CodeHighlight.Kind.KEYWORD, CodeHighlight.Kind.STRING, CodeHighlight.Kind.COMMENT), spans.map { it.kind })
    }

    @Test fun modelStateMerges() {
        val s = ChatModelState().merged(Json.parseToJsonElement("""{"model":"claude-opus-4-5-20251101","provider":"anthropic","reasoning_effort":"low","yolo":true}""").jsonObject)
        assertEquals("Opus 4.5", s.pill)
        assertEquals("low", s.reasoningEffort)
        assertTrue(s.yolo)
        assertEquals("anthropic", s.merged(null).provider)
    }
}
