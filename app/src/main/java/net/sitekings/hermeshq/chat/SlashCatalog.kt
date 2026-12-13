package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str

/** `commands.catalog`'s answer, as far as the phone reads it (upstream `CommandsCatalog`). */
data class CommandsCatalog(
    val pairs: List<Pair<String, String>> = emptyList(),
    val categories: List<Pair<String, List<Pair<String, String>>>> = emptyList(),
    /** "/name" → (argument_mode, desktop). */
    val commands: Map<String, Pair<String?, String?>> = emptyMap(),
    val canon: Map<String, String> = emptyMap(),
    /** "/skill" → (usage, origin). */
    val skills: Map<String, Pair<Int, String?>> = emptyMap(),
    val retired: Map<String, String> = emptyMap(),
    val warning: String = "",
) {
    companion object {
        private fun pairs(e: JsonElement?): List<Pair<String, String>> = (e as? JsonArray)?.mapNotNull { p ->
            val a = p as? JsonArray ?: return@mapNotNull null
            val c = a.getOrNull(0)?.asStr() ?: return@mapNotNull null
            c to (a.getOrNull(1)?.asStr() ?: "")
        } ?: emptyList()

        fun parse(answer: JsonElement?): CommandsCatalog {
            val o = answer.asObj() ?: return CommandsCatalog()
            return CommandsCatalog(
                pairs = pairs(o["pairs"]),
                categories = (o["categories"] as? JsonArray)?.mapNotNull { c ->
                    val co = c.asObj() ?: return@mapNotNull null
                    (co.str("name") ?: "") to pairs(co["pairs"])
                } ?: emptyList(),
                commands = o["commands"].asObj()?.mapNotNull { (k, v) ->
                    val m = v.asObj() ?: return@mapNotNull null
                    k.lowercase() to (m.str("argument_mode") to m.str("desktop"))
                }?.toMap() ?: emptyMap(),
                canon = o["canon"].asObj()?.mapNotNull { (k, v) -> v.asStr()?.let { k.lowercase() to it.lowercase() } }?.toMap() ?: emptyMap(),
                skills = o["skills"].asObj()?.mapNotNull { (k, v) ->
                    val m = v.asObj() ?: return@mapNotNull null
                    k.lowercase() to ((m.int("usage") ?: 0) to m.str("origin"))
                }?.toMap() ?: emptyMap(),
                retired = o["retired"].asObj()?.mapNotNull { (k, v) -> v.asStr()?.let { k.lowercase() to it } }?.toMap() ?: emptyMap(),
                warning = o.str("warning") ?: "",
            )
        }
    }
}

/**
 * The slash commands as the phone lists and runs them (upstream `SlashCatalog`, `SlashCommand`,
 * `ComposerDrawerModel.mode`; spec 1x-menus §7–8, 3x-composer §8–9). Pure.
 */
object SlashCatalog {
    sealed class Surface {
        data class Action(val name: String) : Surface()
        data class Picker(val name: String) : Surface()
        data class Rpc(val method: String) : Surface()
        data object Exec : Surface()
        data class Unavailable(val reason: String) : Surface()
    }

    data class Spec(val name: String, val description: String? = null, val aliases: List<String> = emptyList(), val surface: Surface, val hidden: Boolean = false, val argumentMode: String? = null)

    val localSpecs = listOf(
        Spec("/new", "Start a new chat", listOf("/reset", "/clear"), Surface.Action("new")),
        Spec("/stop", "Stop the active turn and background processes", surface = Surface.Action("stop")),
        Spec("/branch", "Branch the latest message into a new chat", listOf("/fork"), Surface.Action("branch")),
        Spec("/yolo", "Toggle YOLO — auto-approve dangerous commands", surface = Surface.Action("yolo")),
        Spec("/reasoning", "Reasoning effort or display", surface = Surface.Action("reasoning"), argumentMode = "options"),
        Spec("/wake", surface = Surface.Action("wake"), argumentMode = "options"),
        Spec("/handoff", surface = Surface.Action("handoff"), argumentMode = "options"),
        Spec("/profile", surface = Surface.Action("profile")),
        Spec("/skin", surface = Surface.Action("skin"), argumentMode = "options"),
        Spec("/title", "Rename the current session", surface = Surface.Action("title"), argumentMode = "text"),
        Spec("/help", "Show desktop slash commands", listOf("/commands"), Surface.Action("help")),
        Spec("/browser", surface = Surface.Action("browser"), argumentMode = "options"),
        Spec("/journey", aliases = listOf("/learning", "/memory-graph"), surface = Surface.Action("journey")),
        Spec("/model", "Switch the model for this session", surface = Surface.Picker("model"), hidden = true),
        Spec("/resume", "Resume a saved session", listOf("/sessions", "/switch"), Surface.Picker("session"), argumentMode = "mixed"),
        Spec("/compress", "Compress this conversation context", listOf("/compact"), Surface.Action("compress"), argumentMode = "text"),
        Spec("/btw", "Ask a side question about this conversation without interrupting it", listOf("/side"), Surface.Action("btw"), argumentMode = "text"),
        Spec("/bg", "Run a prompt in a background session", listOf("/background"), Surface.Action("background"), argumentMode = "text"),
        Spec("/pet", surface = Surface.Action("pet"), argumentMode = "options"),
        Spec("/hatch", aliases = listOf("/generate-pet"), surface = Surface.Action("hatch")),
        Spec("/save", "Save the current transcript to JSON", surface = Surface.Rpc("session.save")),
        Spec("/status", "Show current session status", surface = Surface.Rpc("session.status")),
    )
    private val specByName = localSpecs.associateBy { it.name }
    private val aliasToCanonical = localSpecs.flatMap { s -> s.aliases.map { it to s.name } }.toMap()

    val nativeUnsupported = setOf(
        "branch", "fork", "resume", "sessions", "switch", "profile", "skin", "wake", "handoff", "browser", "journey", "learning",
        "memory-graph", "pet", "hatch", "generate-pet",
    )
    val phoneHidden = setOf("timestamps", "ts", "focus", "egress", "codex-runtime", "codex_runtime", "debug", "worktree")
    private val sheetOnly = setOf("help", "commands")
    private val unavailableReasons = setOf("advanced", "composer-voice", "messaging", "settings", "terminal")
    private val argumentModes = setOf("options", "text", "mixed")

    fun normalize(command: String): String {
        val t = command.trim()
        val s = if (t.startsWith("/")) t else "/$t"
        return (s.split(Regex("\\s+")).firstOrNull() ?: "").lowercase()
    }

    fun bareName(command: String) = normalize(command).drop(1)
    private fun withSlash(c: String) = if (c.startsWith("/")) c else "/$c"

    fun canonical(command: String, catalog: CommandsCatalog?): String {
        val n = normalize(command)
        return aliasToCanonical[n] ?: catalog?.canon?.get(n) ?: n
    }

    private fun meta(command: String, catalog: CommandsCatalog?): Pair<String?, String?>? {
        val cmds = catalog?.commands ?: return null
        val n = normalize(command)
        return cmds[aliasToCanonical[n] ?: catalog.canon[n] ?: n] ?: cmds[n]
    }

    fun resolve(command: String, catalog: CommandsCatalog?): Spec? {
        specByName[canonical(command, catalog)]?.let { return it }
        val m = meta(command, catalog) ?: return null
        val name = canonical(command, catalog)
        if (m.second != null && m.second in unavailableReasons) return Spec(name, surface = Surface.Unavailable(m.second!!))
        return Spec(name, surface = Surface.Exec, hidden = m.second == "hidden", argumentMode = m.first?.takeIf { it in argumentModes })
    }

    private fun isAlias(command: String, catalog: CommandsCatalog?): Boolean {
        val n = normalize(command)
        if (aliasToCanonical[n] != null) return true
        val c = catalog?.canon?.get(n) ?: return false
        return c != n
    }

    fun isExtension(command: String, catalog: CommandsCatalog?): Boolean {
        val n = normalize(command)
        if (n.isEmpty() || n == "/") return false
        return specByName[n] == null && aliasToCanonical[n] == null && meta(n, catalog) == null
    }

    fun isSuggestion(command: String, catalog: CommandsCatalog?): Boolean {
        val n = normalize(command)
        if (retiredNotice(n, catalog) != null || isAlias(n, catalog)) return false
        val spec = resolve(n, catalog) ?: return isExtension(n, catalog)
        if (spec.surface is Surface.Unavailable) return false
        return !spec.hidden
    }

    fun retiredNotice(command: String, catalog: CommandsCatalog?): String? {
        val r = catalog?.retired?.takeIf { it.isNotEmpty() } ?: return null
        val n = normalize(command)
        return r[n] ?: r[n.replace('_', '-')]
    }

    fun argumentMode(command: String, catalog: CommandsCatalog?): String? =
        resolve(command, catalog)?.argumentMode ?: meta(command, catalog)?.first?.takeIf { it in argumentModes }

    fun isListed(command: String, catalog: CommandsCatalog, isBotChat: Boolean = false, forDrawer: Boolean = false): Boolean {
        val name = bareName(command)
        if ((!forDrawer && name in sheetOnly) || (isBotChat && name == "title")) return false
        if (forDrawer && name == "model" && (catalog.commands[withSlash(name)] != null || resolve(withSlash(name), catalog) != null)) return true
        return isSuggestion(command, catalog) && name !in phoneHidden && name !in nativeUnsupported
    }

    fun unavailableMessage(reason: String, command: String): String = when (reason) {
        "advanced" -> "$command is not shown in the desktop slash palette. Use the relevant desktop control or terminal interface instead."
        "composer-voice" -> "Voice chat lives in the composer here: tap the voice button."
        "messaging" -> "$command is only used from messaging platforms."
        "settings" -> "$command is managed from the desktop sidebar."
        else -> "$command is only available in the terminal interface."
    }

    private val plainWords = mapOf(
        "reasoning" to "Reasoning effort, or show or hide the reasoning", "usage" to "Token usage and rate limits",
        "tools" to "Turn tools on or off", "rollback" to "List or restore file checkpoints", "bundles" to "List skill bundles",
        "pause" to "Pause all new work (emergency stop)", "undo" to "Go back and re-prompt", "queue" to "Queue a prompt for the next turn",
        "clear" to "Start a new session", "copy" to "Copy the last reply",
    )

    /** A description without its terminal syntax (`slashDescription`). */
    fun plainDescription(command: String, text: String?): String {
        if (bareName(command) == "help") return "Show the commands list"
        plainWords[bareName(command)]?.let { return it }
        var out = (text ?: "").trim()
        if (out.isEmpty()) return out
        out = Regex("`([^`]*)`").replace(out, "$1")
        out = Regex("\\s*\\((?:[^()]*?(?:/\\w|--\\w|\\baliases?\\b|\\be\\.g\\.)[^()]*)\\)", RegexOption.IGNORE_CASE).replace(out, "")
        out = Regex(":\\s*/\\w[\\s\\S]*$").replace(out, "")
        val kept = StringBuilder()
        var depth = 0
        for (ch in out) {
            if (ch == '[' || ch == '<') { depth++; continue }
            if ((ch == ']' || ch == '>') && depth > 0) { depth--; continue }
            if (depth == 0) kept.append(ch)
        }
        out = Regex("\\s--?[\\w-]+").replace(kept.toString(), "")
        out = Regex("\\s*\\|\\s*").replace(out, " ")
        out = Regex("\\s+").replace(out, " ")
        out = Regex("[\\s;:,.|]+$").replace(out, "").trim()
        return out.replaceFirstChar { it.uppercase() }
    }

    data class Row(val command: String, val description: String, val skill: Boolean)
    data class Section(val title: String, val rows: List<Row>)

    /** The Commands sheet's sections: the catalog's categories, then Skills (most used first, unused bundled dropped). */
    fun sections(catalog: CommandsCatalog, isBotChat: Boolean = false, forDrawer: Boolean = false): List<Section> {
        val seen = HashSet<String>()
        fun row(c: String, d: String, skill: Boolean): Row {
            seen += withSlash(c).lowercase()
            return Row(withSlash(c), plainDescription(c, specByName[canonical(c, catalog)]?.description ?: d), skill)
        }
        val groups = catalog.categories.ifEmpty { listOf("Commands" to catalog.pairs) }
        val out = groups.map { (name, pairs) ->
            Section(name.ifEmpty { "Commands" }, pairs.filter { isListed(it.first, catalog, isBotChat, forDrawer) }.map { row(it.first, it.second, false) })
        }.toMutableList()
        val extensions = catalog.pairs.filter { (c, _) ->
            withSlash(c).lowercase() !in seen && isExtension(c, catalog) && isListed(c, catalog, isBotChat, forDrawer)
        }
        val skills = rankSkills(extensions, catalog)
        if (skills.isNotEmpty()) out += Section("Skills", skills.map { row(it.first, it.second, true) })
        return out.filter { it.rows.isNotEmpty() }
    }

    fun rankSkills(rows: List<Pair<String, String>>, catalog: CommandsCatalog): List<Pair<String, String>> {
        if (catalog.skills.isEmpty()) return rows
        fun entry(r: Pair<String, String>) = catalog.skills[canonical(r.first, catalog)]
        val kept = rows.filter { r -> entry(r)?.let { it.second != "bundled" || it.first > 0 } ?: true }
        return kept.withIndex().sortedWith(compareBy({ -(entry(it.value)?.first ?: 0) }, { it.value.first.lowercase() }, { it.index })).map { it.value }
    }

    /** Rows whose command or description holds every typed word (a leading "/" ignored). */
    fun filter(sections: List<Section>, query: String): List<Section> {
        val words = query.lowercase().removePrefix("/").split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return sections
        return sections.map { s -> s.copy(rows = s.rows.filter { r -> "${r.command} ${r.description}".lowercase().let { t -> words.all { it in t } } }) }
            .filter { it.rows.isNotEmpty() }
    }

    /** Names that start with the typing, then names that hold it, then description-only matches. */
    fun ranked(sections: List<Section>, query: String): List<Section> {
        val q = query.trim().lowercase().removePrefix("/")
        if (q.isEmpty()) return sections
        fun rank(r: Row?): Int {
            r ?: return 4
            val name = bareName(r.command)
            return when { name.startsWith(q) -> 1; name.contains(q) -> 2; else -> 3 }
        }
        return sections.map { s -> s.copy(rows = s.rows.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }) }
            .withIndex().sortedWith(compareBy({ rank(it.value.rows.firstOrNull()) }, { it.index })).map { it.value }
    }

    enum class PickAction { SEND, MODELS, INSERT }

    /** A skill or a command that takes more inserts "/cmd "; /model opens the model sheet; anything else sends. */
    fun pickAction(row: Row, catalog: CommandsCatalog?): PickAction {
        if (row.skill) return PickAction.INSERT
        val surface = resolve(row.command, catalog)?.surface
        if (surface == Surface.Picker("model")) return PickAction.MODELS
        if (surface is Surface.Picker) return PickAction.INSERT
        return if (argumentMode(row.command, catalog) == null) PickAction.SEND else PickAction.INSERT
    }

    data class Confirmation(val title: String, val message: String, val button: String)

    fun confirmation(command: String, yoloOn: Boolean): Confirmation? = when (bareName(command)) {
        "yolo" -> if (yoloOn) null else Confirmation("Turn On YOLO?", "Dangerous commands will run without asking you first, until you run /yolo again.", "Turn On")
        "pause" -> Confirmation("Pause All Work?", "New work stops until it’s resumed.", "Pause")
        "undo" -> Confirmation("Undo the Last Turn?", "Your last message and its reply are taken back, so you can prompt again.", "Undo")
        else -> null
    }

    // ---- Slash text ----

    private val commandPattern = Regex("^/[^\\s/]*(?:\\s|$)")

    /** `/usage`, `/plan do it` are commands; `/usr/local/bin` and `run /x` are prose. */
    fun matches(text: String) = commandPattern.containsMatchIn(text.trim())

    /** Name (lower-cased, no slash; "" for "/", "/ words") and the argument, trimmed. */
    fun parse(command: String): Pair<String, String> {
        val s = command.trimStart('/')
        if (s.isEmpty() || s[0].isWhitespace()) return "" to ""
        val end = s.indexOfFirst { it.isWhitespace() }.let { if (it < 0) s.length else it }
        return s.substring(0, end).lowercase() to s.substring(end).trim()
    }

    /** The drawer opens while the whole field is a command being typed: "/" then a letter, word characters or "-". */
    fun drawerQuery(text: String, caret: Int = text.length): String? {
        if (caret != text.length || !text.startsWith("/")) return null
        if (text.length == 1) return ""
        if (!text[1].isLetter()) return null
        val end = text.indexOfFirst { it.isWhitespace() }
        if (end >= 0) return null
        if (!text.drop(1).all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
        return text.drop(1)
    }

    /** A pick's text in the field: "/cmd " (a command's argument is typed after it). */
    fun commandInsert(command: String): String = withSlash(command.trim()) + " "
}

/** Slash answers in words (upstream `SlashResults`): `renderRpcResult` and `parseCommandDispatch`. */
object SlashResults {
    fun render(response: JsonElement?): String {
        val r = response.asObj() ?: return ""
        r["summary"].asObj()?.let { s ->
            val headline = s.str("headline")
            if (!headline.isNullOrEmpty()) {
                val lines = mutableListOf((if (s["noop"]?.asStr() == "true") "" else "✓ ") + headline)
                s.str("token_line")?.takeIf { it.isNotBlank() }?.let { lines += "  $it" }
                s.str("note")?.takeIf { it.isNotBlank() }?.let { lines += "  $it" }
                return lines.joinToString("\n")
            }
        }
        val status = r.str("status")
        if (status == "queued") return r.str("text").let { if (it.isNullOrEmpty()) "Steered next tool call" else "Steered · \"$it\" queued for next tool call" }
        if (status == "rejected") return "Steer rejected — agent declined input"
        (r["killed"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()?.let { n ->
            return if (n > 0) "Stopped $n background process${if (n == 1) "" else "es"}." else "No background processes to stop."
        }
        r.str("file")?.takeIf { it.isNotEmpty() }?.let { return "Saved transcript to $it" }
        r.str("output")?.takeIf { it.isNotEmpty() }?.let { return it }
        if (r["total"] != null || r["input"] != null || r["calls"] != null) {
            fun n(k: String) = "%,d".format((r[k].asStr()?.toDoubleOrNull() ?: 0.0).toLong())
            return "Usage: ${n("calls")} calls · ${n("input")} in / ${n("output")} out · ${n("total")} total"
        }
        return ""
    }

    fun directive(raw: JsonElement?): kotlinx.serialization.json.JsonObject? {
        val o = raw.asObj() ?: return null
        return when (o.str("type")) {
            "alias" -> o.takeIf { o.str("target") != null }
            "exec", "plugin" -> o
            "prefill", "send" -> o.takeIf { o.str("message") != null }
            "skill" -> o.takeIf { o.str("name") != null }
            else -> null
        }
    }
}
