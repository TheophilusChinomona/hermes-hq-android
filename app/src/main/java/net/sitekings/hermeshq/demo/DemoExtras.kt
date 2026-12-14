package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson

/**
 * The demo gateway's invented answers for Capabilities (tool setup, connectors, plugins, skill pages, hub search),
 * Jobs (blueprints, the Cron Inbox, run history) and the Hermes update flow. Every name, address and value here is
 * made up (example.com); keys are only ever "set" or "not set".
 */
internal object DemoExtras {
    private fun json(text: String): JsonElement = HermesJson.parseToJsonElement(text.trimIndent())

    // ---- Capabilities ----------------------------------------------------------------------------------------------

    fun toolsetConfig(name: String): JsonElement = when (name) {
        "web" -> json("""
            {"has_category":true,"active_search_backend":"duckduckgo","active_extract_backend":"builtin","providers":[
             {"name":"DuckDuckGo","badge":"Free","tag":"No key needed","is_active":true,"status":"ready","env_vars":[],"capabilities":["search"]},
             {"name":"Firecrawl","badge":"Paid","tag":"Reads hard pages","is_active":false,"status":"needs_keys","capabilities":["search","extract"],
              "env_vars":[{"key":"FIRECRAWL_API_KEY","prompt":"Firecrawl API key","url":"https://www.example.com/keys","is_set":false}]}]}
        """)
        "image_gen" -> json("""
            {"has_category":false,"providers":[
             {"name":"Example Images","badge":"Paid","tag":"Fast drafts","is_active":true,"status":"needs_keys",
              "env_vars":[{"key":"EXAMPLE_IMAGES_KEY","prompt":"Example Images key","url":"https://www.example.com/keys","is_set":false}]}]}
        """)
        else -> json("""{"has_category":false,"providers":[]}""")
    }

    fun toolModels(name: String): JsonElement = if (name == "image_gen") json("""
        {"has_models":true,"provider":"Example Images","current":"draft-2","default":"draft-2","models":[
         {"id":"draft-2","display":"Draft 2","speed":"Fast","price":"$"},{"id":"studio-1","display":"Studio 1","speed":"Slower","strengths":"Detail","price":"$$"}]}
    """) else json("""{"has_models":false}""")

    val TERMINAL_BACKENDS = json("""
        {"active":"local","backends":[
         {"name":"local","label":"Local","description":"Runs on the computer running Hermes","status":"ready"},
         {"name":"docker","label":"Docker","description":"Runs in a container","status":"needs_setup","detail":"Docker isn’t installed on that computer."}]}
    """)

    val TOOL_USAGE = json("""{"tools":[{"tool":"web_search","count":42},{"tool":"terminal","count":17},{"tool":"memory","count":1250}]}""")

    fun skillContent(name: String): JsonElement = buildJsonObject {
        put("name", name)
        put("content", "---\nname: $name\ndescription: An invented demo skill.\n---\n\n# ${name.replaceFirstChar(Char::uppercase)}\n\n" +
            "Use this skill when the person asks for it. Keep answers short and cite pages on www.example.com.\n")
    }

    fun hubSearch(query: String): JsonElement = buildJsonObject {
        val q = query.trim().lowercase()
        val all = listOf(
            Triple("meeting-notes", "Turns a meeting transcript into notes and action items", "official"),
            Triple("release-notes", "Drafts release notes from a list of changes", "community"),
            Triple("recipe-scaler", "Scales a recipe to a number of servings", "community"),
        ).filter { q.isEmpty() || it.first.contains(q) || it.second.lowercase().contains(q) }
        put("results", kotlinx.serialization.json.buildJsonArray {
            all.forEach { (n, d, trust) -> add(buildJsonObject { put("name", n); put("description", d); put("identifier", "example/$n"); put("source", "example-hub"); put("trust_level", trust) }) }
        })
        put("installed", JsonObject(emptyMap()))
    }

    val SKILL_UPDATES = json("""{"updates":[{"name":"summarize","identifier":"example/summarize","source":"example-hub"}]}""")

    val CONFIG_ISSUES = json("""{"issues":[{"severity":"warning","message":"model.fallback names a model no provider offers","hint":"Pick a fallback model in Settings › Models."}]}""")

    val MCP_SERVERS = json("""
        {"servers":[
         {"name":"example-docs","transport":"http","enabled":true,"source":"config","url":"https://mcp.example.com/docs","description":"Search the example.com docs"},
         {"name":"tasks-board","transport":"http","enabled":true,"source":"config","url":"https://mcp.example.com/tasks","auth":"oauth","oauth_tokens_present":false},
         {"name":"files","transport":"stdio","enabled":false,"source":"config","command":"npx"}]}
    """)

    val MCP_STATUS = json("""
        {"servers":[{"name":"example-docs","status":"connected","tools":3},{"name":"tasks-board","status":"failed","tools":0},{"name":"files","status":"configured","tools":0}]}
    """)

    fun mcpTest(name: String): JsonElement = when (name) {
        "example-docs" -> json("""
            {"ok":true,"tools":[{"name":"search_docs","description":"Search the docs"},{"name":"read_page","description":"Read one page"},
             {"name":"list_sections","description":"List the docs’ sections"}]}
        """)
        "tasks-board" -> json("""{"ok":false,"tools":[],"error":"401 unauthorized","oauth_needed":true,"oauth_tokens_present":false}""")
        else -> json("""{"ok":false,"tools":[],"error":"This connector is off."}""")
    }

    val MCP_CONFIG = json("""
        {"example-docs":{"url":"https://mcp.example.com/docs","headers":{"Authorization":"Bearer demo-not-a-real-token"},"tools":{"exclude":["list_sections"],"permissions":{"read_page":"needs_approval"}}},
         "tasks-board":{"url":"https://mcp.example.com/tasks","auth":"oauth"},
         "files":{"command":"npx","args":["-y","example-files-server","--root","/home/demo"]}}
    """)

    val EXTRA_PLUGIN = json("""
        {"name":"weather-now","key":"weather-now","status":"enabled","version":"1.2.0","source":"git","description":"Current weather for a place",
         "update_available":true,"update_target":"1.3.0","settings_schema":[
          {"key":"units","type":"enum","label":"Units","choices":["metric","imperial"],"value":"metric"},
          {"key":"api_key","type":"secret","label":"API Key","has_value":false}]}
    """)

    // ---- Jobs ------------------------------------------------------------------------------------------------------

    val BLUEPRINTS = json("""
        {"blueprints":[
         {"key":"daily-brief","title":"Daily Brief","description":"A short summary of your day every morning","category":"Daily",
          "fields":[{"name":"time","type":"time","label":"Time","default":"07:30"},
                    {"name":"recurrence","type":"enum","label":"Days","options":["everyday","weekdays","weekends"],"default":"weekdays"},
                    {"name":"deliver","type":"text","label":"Deliver to","default":"origin"}]},
         {"key":"site-watch","title":"Website Watch","description":"Checks a page and tells you when it changes","category":"Monitoring",
          "fields":[{"name":"url","type":"text","label":"Page","help":"a page address, like www.example.com/pricing"},
                    {"name":"interval_h","type":"enum","label":"How often","options":["1","6","24"],"default":"6"}]}]}
    """)

    fun inbox(unreadOff: Set<String>): JsonElement {
        val items = listOf(
            Triple("cron-brief", "morning-brief", "Morning brief"),
        )
        return buildJsonObject {
            put("items", kotlinx.serialization.json.buildJsonArray {
                items.forEach { (sid, job, name) ->
                    add(buildJsonObject {
                        put("session_id", sid); put("job_id", job); put("job_name", name)
                        put("delivered_at", System.currentTimeMillis() / 1000.0 - 3 * 3600)
                        put("preview", "Two meetings today, one invoice due Friday, and the backups ran cleanly.")
                        put("unread", sid !in unreadOff); put("running", false)
                    })
                }
            })
            put("unread_count", items.count { it.first !in unreadOff })
        }
    }

    fun runs(jobId: String): JsonElement = if (jobId == "morning-brief") buildJsonObject {
        put("runs", kotlinx.serialization.json.buildJsonArray {
            add(buildJsonObject {
                put("id", "cron-brief"); put("source", "cron"); put("title", "Morning brief"); put("profile", "default")
                put("preview", "Good morning. Two meetings today, one invoice due Friday, and the backups ran cleanly.")
                put("message_count", 2); put("started_at", System.currentTimeMillis() / 1000.0 - 3 * 3600)
                put("ended_at", System.currentTimeMillis() / 1000.0 - 3 * 3600 + 40)
            })
        })
    } else buildJsonObject { put("runs", kotlinx.serialization.json.JsonArray(emptyList())) }

    // ---- Hermes update ---------------------------------------------------------------------------------------------

    val ACTIVE_WORK = json("""{"active_work":[{"id":"scout:turn","profile":"scout","label":"Scout is replying","kind":"turn"}],"count":1}""")

    val RECEIPT = json("""{"summary":{"outcome":"success","action_id":"demo-update-1","post_version":"0.21.5","followups":[]}}""")
}
