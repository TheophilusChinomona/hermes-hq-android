package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str

/** Tool-step wording (spec 03 §8.1–8.2). */
object ToolWords {

    val cardTools = setOf("clarify", "delegate_task", "image_generate", "manage_catalog", "manage_connections", "edit_file", "patch", "write_file")
    val silentTools = setOf("react_to_message", "todo", "todo_list")
    private val fileEdits = setOf("edit_file", "patch", "write_file")

    enum class Category(val past: String, val present: String, val one: String, val many: String) {
        EDIT("Edited", "Editing", "file", "files"),
        EXPLORE("Explored", "Exploring", "file", "files"),
        SEARCH("Searched", "Searching", "query", "queries"),
        READ("Read", "Reading", "page", "pages"),
        BROWSE("Opened", "Opening", "page", "pages"),
        INTERACT("Performed", "Performing", "browser action", "browser actions"),
        ANALYZE("Analyzed", "Analyzing", "image", "images"),
        RUN("Ran", "Running", "command", "commands"),
        DELEGATE("Delegated", "Delegating", "task", "tasks"),
        OTHER("Used", "Using", "tool", "tools"),
    }

    fun category(name: String): Category = when {
        name in fileEdits -> Category.EDIT
        name in setOf("read_file", "search_files", "list_files") -> Category.EXPLORE
        name in setOf("terminal", "execute_code") -> Category.RUN
        name in setOf("web_search", "session_search_recall") -> Category.SEARCH
        name == "web_extract" -> Category.READ
        name == "browser_navigate" -> Category.BROWSE
        name.startsWith("browser_") -> Category.INTERACT
        name == "vision_analyze" -> Category.ANALYZE
        name == "delegate_task" -> Category.DELEGATE
        else -> Category.OTHER
    }

    fun verbFor(name: String): String = category(name).present

    private fun arg(t: Part.Tool, vararg keys: String): String? {
        val o = t.args.asObj() ?: return null
        return keys.firstNotNullOfOrNull { o.str(it)?.takeIf { s -> s.isNotBlank() } }
    }

    /** The single item a step names: a file basename, “query”, a host or the command. */
    fun target(t: Part.Tool, live: Boolean): String? {
        return when (category(t.toolName)) {
            Category.EDIT, Category.EXPLORE -> arg(t, "path", "file", "filepath", "pattern", "query")?.substringAfterLast('/')
            Category.SEARCH -> arg(t, "query", "q")?.let { "“$it”" }
            Category.READ, Category.BROWSE -> arg(t, "url")?.let { runCatching { java.net.URI(it).host }.getOrNull() ?: it }
            Category.RUN -> if (live) arg(t, "command", "code")?.lines()?.firstOrNull()?.take(60) else null
            else -> null
        }
    }

    /** One step's title: "Ran ls -la", "Edited app.ts", "Used web_lookup". */
    fun title(t: Part.Tool, live: Boolean = t.running): String {
        val c = category(t.toolName)
        val verb = if (live) c.present else c.past
        val tgt = target(t, live)
        return when {
            tgt != null -> "$verb $tgt"
            c == Category.OTHER -> "$verb ${t.toolName}"
            else -> "$verb 1 ${c.one}"
        }
    }

    /** A run of steps: "Ran 3 commands, explored app.ts · 4s". */
    fun summary(tools: List<Part.Tool>): String {
        val live = tools.any { it.running }
        val groups = tools.groupBy { category(it.toolName) }
        val clauses = Category.entries.mapNotNull { c ->
            val items = groups[c] ?: return@mapNotNull null
            val present = live && items.any { it.running }
            val verb = if (present) c.present else c.past
            if (items.size == 1) {
                val tgt = target(items[0], present)
                when {
                    tgt != null -> "$verb $tgt"
                    c == Category.OTHER -> "$verb ${items[0].toolName}"
                    else -> "$verb 1 ${c.one}"
                }
            } else "$verb ${items.size} ${c.many}"
        }.mapIndexed { i, s -> if (i == 0) s else s.replaceFirstChar { it.lowercase() } }
        val failed = tools.count { it.isError }
        val text = (clauses + if (failed > 0) listOf("$failed tool call${if (failed == 1) "" else "s"} failed") else emptyList()).joinToString(", ")
        val dur = tools.mapNotNull { it.durationS }.sum()
        return if (dur >= 1) "$text · ${dur.toInt()}s" else text
    }

    /** Command, output and exit code for the step sheet. */
    fun details(t: Part.Tool): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val cmd = arg(t, "command", "code")
        if (cmd != null) out += "Command" to cmd
        else if (t.argsText.isNotBlank() && t.argsText != "{}") out += "Input" to pretty(t.argsText)
        t.inlineDiff?.let { out += "Changes" to it }
        val r = t.result
        val o = r as? JsonObject
        if (o != null && (o.containsKey("stdout") || o.containsKey("stderr") || o.containsKey("output"))) {
            (o.str("stdout") ?: o.str("output"))?.takeIf { it.isNotBlank() }?.let { out += "Output" to it }
            o.str("stderr")?.takeIf { it.isNotBlank() }?.let { out += "Error output" to it }
            o.int("exit_code")?.takeIf { it != 0 }?.let { out += "Exit code" to it.toString() }
        } else if (r != null) {
            val text = r.asStrOrJson()
            if (text.isNotBlank()) out += (if (t.isError) "Error" else "Output") to text
        } else if (t.unavailable) out += "Output" to "Result unavailable"
        else if (t.interrupted) out += "Output" to "Stopped"
        return out
    }

    private fun kotlinx.serialization.json.JsonElement.asStrOrJson(): String =
        (this as? kotlinx.serialization.json.JsonPrimitive)?.content ?: pretty(toString())

    private fun pretty(json: String): String = runCatching {
        val el = net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(json)
        kotlinx.serialization.json.Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
    }.getOrDefault(json)
}
