package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.bots.HeadRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** One demo bot (a Hermes profile): its words, head and `ui_meta`, changed in memory by `profiles.configure`. */
internal class DemoBot(
    val profile: String,
    var description: String,
    var model: String,
    var provider: String,
    val chatId: String,
    val uiMeta: LinkedHashMap<String, JsonElement>,
    var soul: String,
) {
    val revisions = HashMap<String, Int>()
}

/** One demo chat (a stored session) and its rows, oldest first. */
internal class DemoChat(
    val id: String,
    val profile: String,
    var title: String?,
    val startedAt: Double,
    var lastActive: Double,
    val rows: MutableList<JsonObject> = ArrayList(),
    var unread: Boolean = false,
    var pinned: Boolean = false,
    var archived: Boolean = false,
    var cwd: String? = null,
    val source: String = "webui",
) {
    /** A reply runs: what it has said so far, and the prompt it answers. */
    var running = false
    var partial = ""
    var prompt: String? = null

    /** This chat's own model, thinking and Fast, set by `config.set` (null: the bot's own). */
    var model: String? = null
    var provider: String? = null
    var effort: String? = null
    var fast = false

    val spoken: List<JsonObject> get() = rows.filter { it["display_kind"] == null && (it.text("role") == "user" || it.text("role") == "assistant") }
    val preview: String? get() = spoken.lastOrNull { it.text("content").orEmpty().isNotBlank() }?.text("content")?.take(160)
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/**
 * Everything the demo gateway knows: invented bots, chats, jobs, tasks and settings (hq.example.com, no real person or
 * key). Built fresh for each demo sign-in or launch; every write lands here and is gone on sign out or restart.
 */
internal class DemoState(val startedAt: Double) {
    private var nextRow = 1L
    private var nextId = 1
    fun newId(prefix: String) = "$prefix-${nextId++}"

    val bots = LinkedHashMap<String, DemoBot>()
    val chats = LinkedHashMap<String, DemoChat>()
    val jobs = ArrayList<JsonObject>()
    val tasks = ArrayList<JsonObject>()
    /** [tiles-v2] Files on the demo bot's computer the Tiles routes read and write (dashboards only). */
    val files = LinkedHashMap<String, String>()
    val folders = HashSet<String>()
    /** [coding-pr-review] Chats the owner marked Closed ("profile/id"). */
    val prClosed = HashSet<String>()
    val goals = ArrayList<net.sitekings.hermeshq.more.Goal>()
    /** [goals step 3] Bots' offers (`offers` on GET /tasks). */
    val offers = ArrayList<JsonObject>()
    var tasksRev = 1
    var taskSettings: JsonObject = buildJsonObject {
        put("enabled", true); put("ideas", false); put("sort", "smart"); put("capture", "ask"); put("prep_per_day", 6)
        put("quiet_start", "22:00"); put("quiet_end", "08:00"); put("ideas_bot", "default"); put("ideas_at", "07:30"); put("ideas_max", 3)
    }
    var config: JsonObject = HermesJson.parseToJsonElement(CONFIG).let { it as JsonObject }
    var anchorRow = 0L

    fun row(role: String, content: String, agoS: Double, extra: JsonObject.() -> Map<String, JsonElement> = { emptyMap() }): JsonObject {
        val id = nextRow++
        val base = buildJsonObject {
            put("id", id); put("row_id", id); put("role", role); put("content", content); put("timestamp", startedAt - agoS)
        }
        return JsonObject(base + base.extra())
    }

    fun append(chat: DemoChat, role: String, content: String, extra: Map<String, JsonElement> = emptyMap()): JsonObject {
        val r = JsonObject(row(role, content, 0.0) + ("timestamp" to JsonPrimitive(now())) + extra)
        chat.rows += r
        chat.lastActive = now()
        return r
    }

    fun now(): Double = System.currentTimeMillis() / 1000.0

    init { seed() }

    private fun head(theme: String, color: String, seed: Long, shape: String = "dome", visor: String = "band", shell: String = "ink",
        antenna: String = "bulb", ears: String = "headset", pattern: String = "face", tile: String = "dark", form: String = "round",
        look: String = "slits", mouth: String = "none", glyph: String = "✨") =
        HeadRecord(theme = theme, color = color, seed = seed, shape = shape, visor = visor, shell = shell, antenna = antenna, ears = ears,
            mouth = mouth, pattern = pattern, tile = tile, form = form, look = look, glyph = glyph).stored

    private fun bot(profile: String, name: String, role: String, head: JsonObject, chatId: String, pinned: Boolean = false,
        section: String? = null, model: String = "claude-sonnet-4.5") {
        val meta = buildJsonObject {
            put("title", name); put("description", role); put("pinned", pinned)
            section?.let { put("sectionId", it.lowercase()); put("sectionName", it) }
            put("created", (startedAt - 60 * 86400) * 1000)
        }
        bots[profile] = DemoBot(profile, role, model, "anthropic", chatId, linkedMapOf("hermes-bots" to meta, "dispatch-head" to head),
            "# $name\n\nYou are $name, the $role helper on the HQ demo gateway. Be brief, friendly and exact.")
    }

    private fun chat(id: String, profile: String, title: String?, agoS: Double, unread: Boolean = false, pinned: Boolean = false,
        cwd: String? = null, source: String = "webui", rows: DemoState.() -> List<JsonObject>): DemoChat {
        val c = DemoChat(id, profile, title, startedAt - agoS - 3600, startedAt - agoS, rows().toMutableList(), unread, pinned, cwd = cwd, source = source)
        chats[id] = c
        return c
    }

    private fun toolCall(id: String, name: String, args: String) = buildJsonArray {
        add(buildJsonObject {
            put("id", id); put("type", "function")
            put("function", buildJsonObject { put("name", name); put("arguments", args) })
        })
    }

    private fun seed() {
        bot("default", "Atlas", "Chief of staff", head("robot", "teal", 41), ATLAS_CHAT, pinned = true)
        bot("juniper", "Juniper", "Inbox and calendar", head("dots", "pink", 77, mouth = "smile"), "chat-juniper", pinned = true)
        bot("scout", "Scout", "Research and monitoring", head("orb", "sky", 19), SCOUT_CHAT, section = "Work")
        bot("ledger", "Ledger", "Invoices and budgets", head("pixel", "mint", 523), "chat-ledger", section = "Work")
        bot("nova", "Nova", "Writing partner", head("shape", "grape", 812, form = "blob", tile = "none", look = "ovals"), "chat-nova", pinned = true)
        bot("quill", "Quill", "Release notes and docs", head("glyph", "coral", 64, tile = "color", glyph = "QL"), "chat-quill", section = "Work")
        bot("sage", "Sage", "Home and travel", head("shape", "forest", 305, form = "hex", tile = "none", look = "dots"), "chat-sage", section = "Personal")

        chat(ATLAS_CHAT, "default", "Bot Chat", 4 * 60.0) {
            listOf(
                row("user", "Why did last night’s backup fail?", 3700.0),
                row("assistant", "", 3650.0) { mapOf("tool_calls" to toolCall("t1", "terminal", """{"command":"tail -n 5 /var/log/backup.log"}""")) },
                row("tool", """{"output":"02:14:37 write failed: No space left on device","exit_code":0}""", 3640.0) {
                    mapOf("tool_call_id" to JsonPrimitive("t1"), "tool_name" to JsonPrimitive("terminal"))
                },
                row("assistant", "", 3630.0) { mapOf("tool_calls" to toolCall("t2", "terminal", """{"command":"df -h /srv"}""")) },
                row("tool", """{"output":"/dev/sdb1  500G  498G  2.0G 100% /srv","exit_code":0}""", 3620.0) {
                    mapOf("tool_call_id" to JsonPrimitive("t2"), "tool_name" to JsonPrimitive("terminal"))
                },
                row("assistant", "The archive step ran out of disk at 02:14. `/srv` is **100% full** because old nightly archives are never removed.", 3590.0)
                    .also { anchorRow = it.text("row_id")!!.toLong() },
                row("user", "Clean up anything older than 30 days.", 600.0),
                row("assistant", "Here’s the cleanup I added to the job:\n\n```bash\nfind /srv/archives \\\n  -name '*.tgz' \\\n  -mtime +30 -delete\n```\n\nIt freed **212 GB**. Tonight’s run should finish normally.", 540.0) {
                    mapOf("reactions" to buildJsonArray { add(buildJsonObject { put("emoji", "👍"); put("author", "user"); put("at", startedAt - 500) }) })
                },
                row("user", "Perfect, thank you!", 300.0),
                row("assistant", "Done. The archive job keeps 30 days now and staging has room again.", 240.0),
            )
        }
        chat(THREAD_CHAT, "default", "Staging check", 48 * 60.0) {
            listOf(
                row("user", "Why did last night’s backup fail?", 3300.0) { mapOf("display_kind" to JsonPrimitive("hidden")) },
                row("assistant", "The archive step ran out of disk. (This is a side thread of the main chat above: here I answer only what is asked in this thread.) [thread anchor: row $anchorRow]", 3300.0) {
                    mapOf("display_kind" to JsonPrimitive("hidden"))
                },
                row("user", "Can you also check the staging copy?", 3000.0),
                row("assistant", "Staging is fine: 41 GB free, last archive 02:00 today.", 2950.0),
                row("user", "Great, thanks.", 2900.0),
                row("assistant", "Anytime.", 2890.0),
            )
        }
        chat("chat-juniper", "juniper", "Bot Chat", 22 * 60.0, unread = true) {
            listOf(
                row("user", "Can you move my Tuesday meetings? Something came up.", 1800.0),
                row("assistant", "Sure. Here is what I can move:\n\n| Meeting | From | To |\n|---|---|---|\n| Design review | Tue 10:00 | Thu 10:00 |\n| 1:1 with Sam | Tue 14:30 | Thu 15:00 |\n| Vendor call | Tue 16:00 | Thu 16:30 |\n\nShall I send the new invites?", 1750.0),
                row("user", "Yes please.", 1400.0),
                row("assistant", "Three meetings moved to Thursday. I sent the new invites to the team.", 22 * 60.0),
            )
        }
        chat(SCOUT_CHAT, "scout", "Bot Chat", 2 * 60.0) {
            listOf(
                row("user", "Check the uptime logs for the last 24 hours and tell me about anything slow.", 2 * 60.0 + 10),
            )
        }.apply { running = true; partial = "Checking the uptime logs for the last 24 hours…"; prompt = rows.last().text("content") }
        chat("chat-ledger", "ledger", "Bot Chat", 95 * 60.0, unread = true) {
            listOf(
                row("user", "Anything due this week?", 6000.0),
                row("assistant", "Two bills:\n\n- **Invoice #1042** from example.com, $480, due Friday\n- Cloud hosting, $36.20, paid automatically on Thursday\n\nInvoice #1042 from example.com is due Friday. Want me to schedule it?", 95 * 60.0),
            )
        }
        chat("chat-nova", "nova", "Bot Chat", 5 * 3600.0) {
            listOf(
                row("user", "The newsletter intro feels long. Can you tighten it?", 5 * 3600.0 + 120),
                row("assistant", "Here is a tighter intro for the newsletter, about 120 words.\n\n> This month we shipped faster sync, a calmer inbox and a dark mode you asked for. Read on for the details, and a peek at what comes next.", 5 * 3600.0),
            )
        }
        chat("chat-quill", "quill", "Bot Chat", 26 * 3600.0) {
            listOf(
                row("user", "Draft the 2.4 release notes from the merged pull requests.", 26 * 3600.0 + 300),
                row("assistant", "Draft of the 2.4 release notes is ready for review:\n\n## 2.4\n\n- Faster sync on large folders\n- Dark mode for every screen\n- Fixed: search missed accented words", 26 * 3600.0),
            )
        }
        chat("chat-sage", "sage", "Bot Chat", 2 * 86400.0) {
            listOf(
                row("user", "When does my train leave on Saturday?", 2 * 86400.0 + 60),
                row("assistant", "Your train to the coast leaves at 9:14. Seat 42, coach C.", 2 * 86400.0),
            )
        }

        fun pair(id: String, profile: String, title: String, ask: String, answer: String, agoS: Double, unread: Boolean = false,
            pinned: Boolean = false, cwd: String? = null, source: String = "webui") =
            chat(id, profile, title, agoS, unread, pinned, cwd, source) { listOf(row("user", ask, agoS + 90), row("assistant", answer, agoS)) }
        // [cards] One chat with each kind of card Juniper puts in front of you: a question before she acts, a reply
        // to approve, an incoming message. All of it invented.
        chat(CARDS_CHAT, "juniper", "Launch check-in", 12 * 60.0, unread = true) {
            listOf(
                row("user", "Catch me up on the launch threads and handle what you can.", 16 * 60.0),
                row("assistant", "", 15 * 60.0) {
                    mapOf("tool_calls" to toolCall("c1", "notify_message", buildJsonObject {
                        put("app", "Slack"); put("from", "Riley Park"); put("channel", "#launch"); put("when", "9:12 AM")
                        put("badge", "Mention"); put("note", "Riley needs a yes on the rollout plan before noon.")
                        put("message", "Can you review the rollout plan by noon? The pilot group is ready on our side.")
                        put("action", "reply"); put("suggested_reply", "Looks good. Go ahead with the pilot group.")
                        put("url", "https://example.com/launch/rollout")
                    }.toString()))
                },
                row("assistant", "", 14 * 60.0) {
                    mapOf("tool_calls" to toolCall("c2", "ask_to_act", buildJsonObject {
                        put("app", "Gmail"); put("from", "Sam Ortiz"); put("subject", "Venue for the launch dinner")
                        put("quote", "We can hold the back room on Thursday or Friday. Which do you prefer?")
                        put("question", "Book the launch dinner for Thursday?")
                        put("then", "I'll reply to Sam and add it to your calendar.")
                        putJsonArray("choices") { add("Thursday"); add("Friday"); add("Not yet") }
                        put("recommended", 0); put("why", "Thursday is free for the whole team.")
                        putJsonArray("replies") { add("Thursday works. Please hold the back room for 7 PM."); add("Friday works. Please hold the back room for 7 PM."); add("") }
                    }.toString()))
                },
                row("assistant", "", 13 * 60.0) {
                    mapOf("tool_calls" to toolCall("c3", "draft_message", buildJsonObject {
                        put("app", "Gmail"); put("to", "team@example.com"); put("subject", "Launch moves to Thursday")
                        put("body", "Hi all,\n\nThe launch moves to Thursday so the pilot group can finish testing. Everything else stays the same.\n\nThanks!")
                        putJsonArray("thread") {
                            add(buildJsonObject { put("from", "Riley Park"); put("when", "Yesterday"); put("text", "Should we push the launch a day so the pilot group can finish?") })
                        }
                    }.toString()))
                },
                // [alerts] A notification forwarded in plain words draws as a card too (Show Original in its hold menu).
                row("assistant", "🐙 **GitHub Review Requested** — `example/launch-site#42` by Jordan Lee\n> The pricing page copy is ready for one more look.\n[View PR](https://example.com/launch-site/pull/42)", 12.5 * 60),
                row("assistant", "Riley wants a yes on the rollout plan, Sam needs a dinner night, and the team note is ready to send.", 12 * 60.0),
            )
        }

        // [shopping] [travel] [proactive-deck] One chat with Sage's richer cards: products, an order to approve, flights,
        // hotels and a deck of tasks she could take on. All of it invented (example.com).
        fun done(id: String, content: String, agoS: Double, name: String) = row("tool", content, agoS) {
            mapOf("tool_call_id" to JsonPrimitive(id), "tool_name" to JsonPrimitive(name))
        }
        chat(RICH_CARDS_CHAT, "sage", "Offsite trip and gear", 20 * 60.0) {
            val deck = buildJsonObject {
                put("ok", true); put("intro", "Tasks I could help with:"); put("shown", 2)
                putJsonArray("tasks") {
                    add(buildJsonObject {
                        put("card_id", "pt-0a1b2c3d4e"); put("title", "Draft the offsite packing list")
                        put("pitch", "The offsite is two weeks out and nobody has a packing list yet. I can draft one from last year's notes.")
                        put("action_prompt", "Draft a packing list for the team offsite from last year's notes."); put("icon", "checklist")
                        put("category", "prepared_draft"); put("source", "Calendar · Offsite in 2 weeks")
                    })
                    add(buildJsonObject {
                        put("card_id", "pt-5f6a7b8c9d"); put("title", "Compare the two venue quotes")
                        put("pitch", "Both venue quotes arrived this week. I can put them side by side with the totals.")
                        put("action_prompt", "Compare both venue quotes and summarise the differences."); put("icon", "compare")
                        put("category", "prepared_draft")
                    })
                }
            }
            listOf(
                row("user", "Find me trail shoes, flights to New York for the offsite, and a hotel near Midtown.", 30 * 60.0),
                row("assistant", "", 29 * 60.0) {
                    mapOf("tool_calls" to toolCall("s1", "show_products", buildJsonObject {
                        put("note", "Two picks with a wide toe box.")
                        putJsonArray("products") {
                            add(buildJsonObject {
                                put("title", "Trail Runner 2"); put("store", "Example Outfitters"); put("url", "https://example.com/p/trail-runner-2")
                                put("price", 129.99); put("was", 159.99); put("rating", 4.6); put("reviews", 1234); put("badge", "Best value")
                                put("image", "https://example.com/img/trail-runner-2.jpg"); put("delivery", "Free shipping")
                                putJsonArray("why") { add("Wide toe box"); add("Grippy on wet rock") }
                                putJsonArray("caution") { add("Runs a half size small") }
                                putJsonArray("options") { add(buildJsonObject { put("name", "Colour"); put("value", "Navy") }); add(buildJsonObject { put("name", "Size"); put("value", "10") }) }
                                putJsonArray("specs") { add(buildJsonObject { put("label", "Weight"); put("value", "280 g") }) }
                                putJsonArray("offers") { add(buildJsonObject { put("store", "Demo Goods"); put("url", "https://example.com/d/trail-runner-2"); put("price", 134) }) }
                            })
                            add(buildJsonObject {
                                put("title", "Ridge Hiker Mid"); put("store", "Demo Goods"); put("url", "https://example.com/d/ridge-hiker-mid")
                                put("price", 149); put("rating", 4.3); put("stock", "out")
                            })
                        }
                        putJsonArray("follow_ups") { add("Show cheaper ones"); add("Only waterproof") }
                    }.toString()))
                },
                done("s1", """{"ok":true}""", 29 * 60.0 - 1, "show_products"),
                row("assistant", "", 27 * 60.0) {
                    mapOf("tool_calls" to toolCall("s2", "order_card", buildJsonObject {
                        put("store", "Example Outfitters"); put("total", 140.39); put("currency", "USD")
                        putJsonArray("items") {
                            add(buildJsonObject { put("title", "Trail Runner 2"); put("detail", "Navy, 10"); put("qty", 1); put("price", 129.99); put("url", "https://example.com/p/trail-runner-2") })
                        }
                        putJsonArray("charges") { add(buildJsonObject { put("label", "Shipping"); put("amount", 0) }); add(buildJsonObject { put("label", "Tax"); put("amount", 10.4) }) }
                        put("ship_to", buildJsonObject { put("name", "Wren Example"); put("address", "1 Demo Street") })
                        put("pay_with", "Visa ending 4242"); put("arrives", "Fri, Nov 20")
                    }.toString()))
                },
                done("s2", """{"ok":true,"waiting":true}""", 27 * 60.0 - 1, "order_card"),
                row("assistant", "", 25 * 60.0) {
                    mapOf("tool_calls" to toolCall("s3", "show_flights", buildJsonObject {
                        put("trip", "SFO → JFK · Thu May 14 – Sun May 17 · Round trip · 1 adult")
                        putJsonArray("flights") {
                            add(buildJsonObject {
                                put("airline", "Example Air"); put("flight_number", "EA 412"); put("origin", "SFO"); put("destination", "JFK")
                                put("depart_time", "8:15 AM"); put("arrive_time", "4:45 PM"); put("duration", "5h 30m"); put("stops", 0)
                                put("cabin", "Economy"); put("fare_tier", "Main Cabin"); put("price", 348); put("was", 412); put("currency", "USD")
                                put("url", "https://example.com/flights/ea412"); put("badge", "Best")
                                put("carry_on", "1 carry-on included"); put("checked_bag", "$35 first bag")
                                put("change_rule", "Free changes, pay fare difference"); put("refund_rule", "Credit for cancellations before departure")
                                putJsonArray("why") { add("Nonstop with a carry-on included") }
                            })
                            add(buildJsonObject {
                                put("airline", "CloudJet"); put("flight_number", "CJ 88"); put("origin", "SFO"); put("destination", "JFK")
                                put("depart_time", "10:05 AM"); put("arrive_time", "8:10 PM"); put("duration", "7h 05m"); put("stops", 1); put("stop_summary", "1 stop · DEN")
                                put("cabin", "Economy"); put("price", 279); put("currency", "USD"); put("url", "https://example.com/flights/cj88")
                            })
                        }
                    }.toString()))
                },
                done("s3", """{"ok":true}""", 25 * 60.0 - 1, "show_flights"),
                row("assistant", "", 24 * 60.0) {
                    mapOf("tool_calls" to toolCall("s4", "show_hotels", buildJsonObject {
                        put("location", "Midtown, New York"); put("check_in", "May 14"); put("check_out", "May 17"); put("guests", "1 guest")
                        putJsonArray("hotels") {
                            add(buildJsonObject {
                                put("name", "The Example Midtown"); put("neighborhood", "Midtown"); put("address", "100 Example Ave, New York")
                                put("rating", 4.5); put("reviews", 842); put("stars", 4); put("price_per_night", 289); put("total_price", 867); put("currency", "USD")
                                put("url", "https://example.com/hotels/example-midtown"); put("cancellation", "Free cancellation until May 12")
                                putJsonArray("amenities") { add("Wi-Fi"); add("Gym") }
                            })
                            add(buildJsonObject {
                                put("name", "Demo Park Hotel"); put("neighborhood", "Hell's Kitchen"); put("rating", 4.2)
                                put("price_per_night", 219); put("currency", "USD"); put("url", "https://example.com/hotels/demo-park")
                            })
                        }
                    }.toString()))
                },
                done("s4", """{"ok":true}""", 24 * 60.0 - 1, "show_hotels"),
                row("assistant", "", 21 * 60.0) {
                    mapOf("tool_calls" to toolCall("s5", "proactive_task_deck", buildJsonObject { put("intro", "Tasks I could help with:") }.toString()))
                },
                done("s5", deck.toString(), 21 * 60.0 - 1, "proactive_task_deck"),
                row("assistant", "Shoes, an order ready for your OK, two flights, two hotels, and a couple of things I could take off your plate.", 20 * 60.0),
            )
        }
        pair("s-invites", "juniper", "Team offsite planning", "Find a date for the team offsite in May.", "Three dates work for everyone: May 12, 19 and 26. The 19th has the best weather forecast so far.", 30 * 60.0, unread = true, pinned = true)
        pair("s-invoice", "ledger", "Invoice #1042", "What is invoice #1042 for?", "Invoice #1042 is the March design retainer from example.com, $480. Due Friday. Want me to schedule it?", 100 * 60.0, unread = true, cwd = FINANCE)
        pair("s-newsletter", "nova", "Newsletter intro", "Give me three subject lines for the newsletter.", "1. What we shipped in March\n2. Faster sync, calmer inbox\n3. Dark mode is here", 6 * 3600.0)
        pair("s-release", "quill", "Release notes 2.4", "Make the notes friendlier.", "Done. Each line now starts with what you can do, not what we changed.", 27 * 3600.0, pinned = true, cwd = WEBSITE)
        pair("s-competitors", "scout", "Market scan: note apps", "Compare six note apps on price.", "Summary table of six apps and their pricing is ready. Two have a free plan with sync.", 30 * 3600.0)
        pair("s-trip", "sage", "Weekend at the coast", "Book a table for two on Saturday night.", "Booked: Harbour Kitchen, Saturday 19:30, table for two.", 2 * 86400.0 + 3600)
        pair("s-budget", "ledger", "Q3 budget review", "How are we doing against the Q3 budget?", "Spending is 4% under plan. Travel is the only line over, by $120.", 3 * 86400.0, cwd = FINANCE)
        pair("s-groceries", "sage", "Weekly groceries", "Add oat milk and lemons.", "Added oat milk and lemons to the list.", 3 * 86400.0 + 3600)
        pair("s-api", "default", "API rate limits", "How often does the API limit reset?", "The limit resets every 60 seconds. You can send 600 requests per window.", 4 * 86400.0, cwd = WEBSITE)
        chat(DemoRich.CHAT, "scout", "Launch week summary", 8 * 60.0) { DemoRich.rows(this) }
        chat(DemoRich.NOTES_CHAT, "scout", "Launch checklist", 10 * 60.0) { DemoRich.notesRows(this) }
        // At work in the Website project when the demo opens (Sessions' Working group, the project's "Working" line).
        chat(HERO_CHAT, "quill", "Homepage hero refresh", 60.0, cwd = WEBSITE) {
            listOf(row("user", "Write three new headlines for the homepage hero.", 70.0))
        }.apply { running = true; partial = "Drafting three headline options…"; prompt = rows.last().text("content") }
        pair("s-trip-plan", "sage", "Lisbon itinerary", "Plan two days in Lisbon.", "Day one: Alfama and the castle. Day two: Belém and the riverside.", 5 * 86400.0, unread = true, cwd = TRAVEL)
        pair("cron-brief", "default", "Morning brief", "Morning brief, as a short summary.", "Good morning. Two meetings today, one invoice due Friday, and the backups ran cleanly.", 9 * 3600.0, source = "cron")

        fun at(h: Int, m: Int, day: DayOfWeek? = null): (ZonedDateTime) -> Boolean = { t -> t.hour == h && t.minute == m && (day == null || t.dayOfWeek == day) }
        fun job(id: String, name: String, profile: String, expr: String, display: String, period: Long, matches: (ZonedDateTime) -> Boolean, enabled: Boolean = true) {
            jobs += buildJsonObject {
                put("id", id); put("name", name); put("profile", profile)
                put("prompt", "$name, as a short summary.")
                put("schedule", buildJsonObject { put("kind", "cron"); put("expr", expr); put("display", display) })
                put("schedule_display", display)
                put("enabled", enabled); put("state", if (enabled) "scheduled" else "paused")
                put("next_run_at", iso(0, matches)); put("last_run_at", iso(period, matches))
                put("last_status", "ok"); put("deliver", "local")
            }
        }
        job("morning-brief", "Morning brief", "default", "0 7 * * *", "Every day at 7:00", 86400, at(7, 0))
        job("inbox-sweep", "Inbox sweep", "juniper", "*/30 * * * *", "Every 30 minutes", 1800, { it.minute % 30 == 0 })
        job("invoice-check", "Invoice check", "ledger", "0 9 * * 1", "Mondays at 9:00", 7 * 86400, at(9, 0, DayOfWeek.MONDAY))
        job("site-uptime", "Website uptime report", "scout", "0 */6 * * *", "Every 6 hours", 6 * 3600, { it.minute == 0 && it.hour % 6 == 0 })
        job("weekly-digest", "Weekly reading digest", "nova", "0 18 * * 5", "Fridays at 18:00", 7 * 86400, at(18, 0, DayOfWeek.FRIDAY))
        job("backup-verify", "Backup restore drill", "scout", "30 2 * * 0", "Sundays at 2:30", 7 * 86400, at(2, 30, DayOfWeek.SUNDAY), enabled = false)
        DemoTiles.seed(this)
        DemoPullRequests.seed(this)
        jobs += DemoTiles.job(this)

        val today = ZonedDateTime.now().toLocalDate()
        val nowAt = Instant.ofEpochSecond(startedAt.toLong())
        fun ago(days: Long, hours: Long = 0) = nowAt.minusSeconds(days * 86400 + hours * 3600).toString()
        fun task(
            title: String, who: String, bot: String?, due: String?, notes: String = "", done: Boolean = false, priority: Int = 0,
            goal: String? = null, milestone: String? = null, tags: List<String> = emptyList(), doneDaysAgo: Long = 0,
            log: List<Triple<Long, String, String>> = emptyList(), watch: String? = null,
        ) {
            tasks += buildJsonObject {
                put("id", newId("task")); put("rev", 1); put("title", title); put("notes", notes); put("who", who)
                bot?.let { put("bot", it) }
                put("status", if (done) "done" else "open")
                due?.let { put("due", it) }
                put("priority", priority); put("position", tasks.size + 1.0)
                put("created_at", ago(maxOf(doneDaysAgo + 1, 1)))
                if (done) put("done_at", ago(doneDaysAgo, 1))
                put("created_by", "demo")
                goal?.let { put("goal", it) }
                milestone?.let { put("milestone", it) }
                if (tags.isNotEmpty()) put("tags", JsonArray(tags.map(::JsonPrimitive)))
                watch?.let { put("watch", it) }
                if (log.isNotEmpty()) put("log", JsonArray(log.map { (days, by, text) ->
                    buildJsonObject { put("at", ago(days, 2)); put("by", by); put("text", text) }
                }))
            }
        }
        task("Pay invoice #1042", "bot", "ledger", today.plusDays(2).toString(), "Schedule the payment once the PO is approved.", priority = 2,
            tags = listOf("finance"), log = listOf(Triple(3L, "you", "Added this task"), Triple(1L, "ledger", "Found the invoice and drafted the payment")),
            watch = "the PO approval email")
        task("Book the team offsite venue", "together", "juniper", today.plusDays(7).toString(), tags = listOf("office"))
        task("Review the 2.4 release notes", "me", null, today.toString(), priority = 1)
        task("Renew the domain", "me", null, null, done = true, tags = listOf("office"))
        // The beta goal's tasks: one done under the first milestone, two under the next, one with no milestone.
        task("Write the beta FAQ", "me", null, null, done = true, goal = "goal-beta", milestone = "goal-beta-m1", doneDaysAgo = 6,
            log = listOf(Triple(8L, "you", "Added this task"), Triple(6L, "you", "Marked it done")))
        task("Send the second round of invites", "bot", "juniper", today.plusDays(3).toString(), goal = "goal-beta", milestone = "goal-beta-m2",
            tags = listOf("beta", "email"), log = listOf(Triple(2L, "juniper", "Added this task"), Triple(1L, "juniper", "Drafted the invite email")))
        task("Set up the crash report digest", "bot", "scout", null, goal = "goal-beta", milestone = "goal-beta-m2", tags = listOf("beta"))
        task("Post the build notes", "me", null, today.plusDays(1).toString(), goal = "goal-beta", tags = listOf("beta"))
        task("Archive last quarter’s receipts", "me", null, null, done = true, doneDaysAgo = 1, tags = listOf("finance"))
        task("Order new office chairs", "me", null, null, done = true, doneDaysAgo = 40, tags = listOf("office"))
        goals += net.sitekings.hermeshq.demo.DemoGoals.seed(nowAt, today)
        goals += net.sitekings.hermeshq.demo.DemoGoals.someday(nowAt)
        offers += net.sitekings.hermeshq.demo.DemoGoals.offer(nowAt, today)
    }

    /** The first minute after now that [matches] (local time), as the gateway writes it; [back] earlier for the last run. */
    private fun iso(back: Long, matches: (ZonedDateTime) -> Boolean): String {
        var t = ZonedDateTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
        var guard = 0
        while (!matches(t) && guard++ < 8 * 24 * 60) t = t.plusMinutes(1)
        return t.minusSeconds(back).toOffsetDateTime().toString()
    }

    // ---- Wire shapes ---------------------------------------------------------------------------------------------

    fun sessionRow(c: DemoChat): JsonObject = buildJsonObject {
        put("id", c.id); put("title", c.title?.let { JsonPrimitive(it) } ?: JsonNull); put("preview", c.preview?.let { JsonPrimitive(it) } ?: JsonNull)
        put("source", c.source); put("profile", c.profile); put("started_at", c.startedAt); put("last_active", c.lastActive)
        put("message_count", c.spoken.size); put("model", bots[c.profile]?.model ?: "claude-sonnet-4.5")
        put("pinned", c.pinned); put("unread", c.unread); put("archived", c.archived)
        if (!c.unread) put("last_read_at", c.lastActive)
        c.cwd?.let { put("cwd", it) }
        put("is_active", c.running)
    }

    /** Recent Logs: an invented agent log, oldest first, stamped minutes before now as the gateway writes it. */
    fun logLines(): List<String> {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss,SSS")
        val lines = listOf(
            "INFO gateway.run: Gateway started on port 9119",
            "INFO gateway.profiles: Loaded 7 profiles",
            "INFO cron.scheduler: Next run: Morning brief at 07:00",
            "WARNING tools.web: Slow answer from search provider (2.4 s)",
            "INFO session.store: Saved chat Release notes 2.4",
            "ERROR tools.web: Request to example.com timed out after 30 s; retrying",
            "INFO tools.web: Retry succeeded",
            "INFO session.store: Saved chat Invoice #1042",
            "INFO gateway.ws: Client connected (HQ)",
        )
        val now = java.time.LocalDateTime.now()
        return lines.mapIndexed { i, l -> now.minusMinutes(((lines.size - i) * 7).toLong()).format(fmt) + " " + l }
    }

    fun profileRow(b: DemoBot): JsonObject = buildJsonObject {
        put("name", b.profile); put("is_default", b.profile == "default"); put("is_active", b.profile == "default")
        (b.uiMeta["hermes-bots"] as? JsonObject)?.text("title")?.let { put("display_name", it) }
        put("description", b.description); put("model", b.model); put("provider", b.provider); put("has_avatar", false)
        chats[b.chatId]?.let { c ->
            put("canonical_session", buildJsonObject {
                put("id", c.id); put("title", "Bot Chat"); put("preview", c.preview?.let { JsonPrimitive(it) } ?: JsonNull)
                put("started_at", c.startedAt); put("last_active", c.lastActive); put("message_count", c.spoken.size)
            })
        }
        put("ui_meta", JsonObject(b.uiMeta))
        put("ui_meta_revisions", JsonObject(b.revisions.mapValues { JsonPrimitive(it.value) }))
    }

    fun projects(profile: String): JsonObject = buildJsonObject {
        put("projects", buildJsonArray {
            fun project(id: String, label: String, path: String) = add(buildJsonObject {
                put("id", id); put("label", label); put("path", path)
                put("session_count", chats.values.count { it.profile == profile && it.cwd == path })
            })
            when (profile) {
                "default", "quill" -> project("website", "Website", WEBSITE)
                "ledger" -> project("finance", "Finance", FINANCE)
                "sage" -> project("travel", "Travel Plans", TRAVEL)
            }
        })
    }

    companion object {
        const val ATLAS_CHAT = "chat-atlas"
        const val SCOUT_CHAT = "chat-scout"
        const val THREAD_CHAT = "thread-staging"
        const val CARDS_CHAT = "chat-cards"
        const val RICH_CARDS_CHAT = "chat-rich-cards"
        const val WEBSITE = "/home/demo/projects/website"
        const val FINANCE = "/home/demo/projects/finance"
        const val TRAVEL = "/home/demo/projects/travel-plans"
        const val HERO_CHAT = "s-hero"
        const val HERO_REPLY = "Three options for the hero:\n\n1. Your work, in one calm place\n2. Less busywork, more done\n3. Everything your team needs, nothing it doesn’t"
        val UNREAD_BOTS = listOf("juniper", "ledger")
        /** The Atlas reply the staging thread hangs under (its stored row id; the seed numbers rows from 1). */
        const val ANCHOR_ROW = 6L
        const val SCOUT_REPLY = "All six sites stayed up for the last 24 hours. The slowest answer was 840 ms from the EU mirror at 03:12, " +
            "during its nightly backup. Nothing needs your attention."

        /** Settings › every config page reads this record; the keys follow Hermes' own `config.yaml`. */
        val CONFIG = """
            {"model":{"default":"claude-sonnet-4.5","provider":"anthropic","base_url":""},"model_context_length":0,
             "fallback_providers":[],"toolsets":["hermes-cli","web","memory"],"timezone":"",
             "display":{"personality":"concise","show_reasoning":false,"resume_last_session":true},
             "agent":{"max_turns":90,"image_input_mode":"auto","api_max_retries":3,"service_tier":"normal","tool_use_enforcement":"auto","reasoning_effort":"medium"},
             "terminal":{"cwd":"~/work","backend":"local","timeout":180,"persistent_shell":true,"env_passthrough":[]},
             "file_read_max_chars":100000,"tool_output":{"max_bytes":50000,"max_lines":2000,"max_line_length":2000},
             "code_execution":{"mode":"project"},"approvals":{"mode":"manual","timeout":60,"mcp_reload_confirm":true},
             "command_allowlist":["ls","git status"],"security":{"redact_secrets":true,"allow_private_urls":false},
             "browser":{"use_real_profile":false,"allow_private_urls":false,"auto_local_for_private_urls":true},
             "checkpoints":{"enabled":true,"max_snapshots":50},
             "memory":{"memory_enabled":true,"user_profile_enabled":true,"memory_char_limit":2200,"user_char_limit":1375,"provider":""},
             "context":{"engine":"compressor"},"compression":{"enabled":true,"threshold":0.5,"target_ratio":0.2,"protect_last_n":20},
             "delegation":{"model":"","provider":"","max_iterations":50,"max_concurrent_children":3,"child_timeout_seconds":600,"reasoning_effort":""},
             "sessions":{"auto_archive":false,"auto_archive_days":30},"stt":{"enabled":false},"tts":{"enabled":false},"mcp_servers":{}}
        """.trimIndent()

        val SCHEMA = """
            {"fields":{
             "model_context_length":{"type":"number","category":"model","description":"Context window override (tokens)"},
             "fallback_providers":{"type":"list","category":"model"},
             "toolsets":{"type":"list","category":"agent","description":"Enabled toolsets"},
             "timezone":{"type":"select","category":"display","searchable":true,"clearable":true,"options":["","America/Los_Angeles","America/New_York","Europe/London","Europe/Berlin","Asia/Tokyo"]},
             "display.personality":{"type":"string","category":"display"},
             "display.show_reasoning":{"type":"boolean","category":"display"},
             "display.resume_last_session":{"type":"boolean","category":"display"},
             "agent.max_turns":{"type":"number","category":"agent"},
             "agent.reasoning_effort":{"type":"string","category":"agent"},
             "terminal.cwd":{"type":"string","category":"terminal"},
             "terminal.backend":{"type":"string","category":"terminal"},
             "terminal.timeout":{"type":"number","category":"terminal","description":"Seconds before a command is stopped"},
             "approvals.mode":{"type":"string","category":"approvals"},
             "approvals.timeout":{"type":"number","category":"approvals"},
             "command_allowlist":{"type":"list","category":"approvals","description":"Commands that never need approval"},
             "security.redact_secrets":{"type":"boolean","category":"security"},
             "memory.memory_enabled":{"type":"boolean","category":"memory"},
             "memory.user_profile_enabled":{"type":"boolean","category":"memory"},
             "memory.memory_char_limit":{"type":"number","category":"memory","description":"Characters kept in MEMORY.md"},
             "memory.user_char_limit":{"type":"number","category":"memory","description":"Characters kept in USER.md"},
             "compression.enabled":{"type":"boolean","category":"compression"},
             "compression.threshold":{"type":"number","category":"compression","description":"Share of the context window that starts compression"},
             "sessions.auto_archive":{"type":"boolean","category":"sessions"},
             "sessions.auto_archive_days":{"type":"number","category":"sessions"}
            },"category_order":["model","agent","display","terminal","tools","approvals","security","memory"]}
        """.trimIndent()

        /** `GET /api/env`: which keys are set, never a value (these are invented and redacted). */
        val ENV = """
            {"ANTHROPIC_API_KEY":{"description":"Anthropic API key","category":"provider","is_password":true,"advanced":false,"url":"https://console.anthropic.com/settings/keys","tools":[],"channel_managed":false,"is_set":true,"redacted_value":"«redacted:sk-a...demo»"},
             "OPENROUTER_API_KEY":{"description":"OpenRouter API key","category":"provider","is_password":true,"advanced":false,"url":"https://openrouter.ai/keys","tools":[],"channel_managed":false,"is_set":true,"redacted_value":"«redacted:sk-o...demo»"},
             "OPENAI_API_KEY":{"description":"OpenAI API key","category":"provider","is_password":true,"advanced":false,"url":"https://platform.openai.com/api-keys","tools":[],"channel_managed":false,"is_set":false,"redacted_value":null},
             "FIRECRAWL_API_KEY":{"description":"Firecrawl key for web extraction","category":"tool","is_password":true,"advanced":false,"tools":["web_extract"],"channel_managed":false,"is_set":false,"redacted_value":null}}
        """.trimIndent()

        val MODEL_OPTIONS = """
            {"providers":[
             {"slug":"anthropic","name":"Anthropic","models":["claude-sonnet-4.5","claude-opus-4.5","claude-haiku-4.5"],"authenticated":true,"auth_type":"api_key","key_env":"ANTHROPIC_API_KEY",
              "capabilities":{"claude-sonnet-4.5":{"reasoning":true},"claude-opus-4.5":{"reasoning":true,"fast":true},"claude-haiku-4.5":{"reasoning":false}}},
             {"slug":"openrouter","name":"OpenRouter","models":["deepseek/deepseek-v3.2","qwen/qwen3-coder","x-ai/grok-4","x-ai/grok-4-fast"],"authenticated":true,"auth_type":"api_key","key_env":"OPENROUTER_API_KEY"},
             {"slug":"openai","name":"OpenAI","models":[],"authenticated":false,"auth_type":"api_key","key_env":"OPENAI_API_KEY"}]}
        """.trimIndent()

        val TOOLSETS = """
            [{"name":"web","label":"Web","description":"Search and read web pages","enabled":true,"configured":true,"tools":["web_search","web_extract"]},
             {"name":"terminal","label":"Terminal","description":"Run commands on the computer","enabled":true,"configured":true,"tools":["terminal","process"]},
             {"name":"memory","label":"Memory","description":"Remember what matters between chats","enabled":true,"configured":true,"tools":["memory"]},
             {"name":"image_gen","label":"Image Generation","description":"Make pictures from words","enabled":false,"configured":false,"tools":["image_generate"]}]
        """.trimIndent()

        val SKILLS = """
            [{"name":"summarize","description":"Summaries of long pages and threads","category":"writing","enabled":true,"usage":14,"provenance":"hub","locked":false},
             {"name":"calendar","description":"Read and change calendar events","category":"productivity","enabled":true,"usage":9,"provenance":"bundled","locked":true},
             {"name":"uptime","description":"Check websites and report slow answers","category":"devops","enabled":false,"usage":0,"provenance":"local","locked":false}]
        """.trimIndent()
    }
}
