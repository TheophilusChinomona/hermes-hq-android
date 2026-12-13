package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * A project page's own choices (upstream `HermesKit/Model/ProjectSettings.swift`, `SessionStore+View`): its Sort, Coding
 * Project, Move Quiet Chats to Done, Notifications, the model and reasoning its new chats start with, and its look. Each
 * is per project key and travels in the synced "sessions" document (`ui_meta["hermes-hq-sync.sessions"].data`) under the
 * iPhone's part names, so the owner's other devices keep the same ones. Pure value code.
 */
data class ProjectSettings(
    val codingProjects: Map<String, Boolean> = emptyMap(),
    val projectSorts: Map<String, String> = emptyMap(),
    val projectAutoDone: Map<String, String> = emptyMap(),
    val projectNotify: Map<String, String> = emptyMap(),
    val projectNewChat: Map<String, ProjectNewChat> = emptyMap(),
    val projectLooks: Map<String, ProjectLook> = emptyMap(),
) {
    fun coding(key: String) = codingProjects[key] == true
    fun sort(key: String) = ProjectSort.of(projectSorts[key])
    fun autoDone(key: String) = ProjectAutoDone.of(projectAutoDone[key])
    fun notify(key: String) = ProjectNotify.of(projectNotify[key])
    fun newChat(key: String) = projectNewChat[key] ?: ProjectNewChat()
    fun look(key: String) = projectLooks[key] ?: ProjectLook()

    /** The project colours the tiles draw (`projectLooks[key].color`). */
    val colors: Map<String, Int> get() = projectLooks.mapNotNull { (k, v) -> v.color?.let { k to it } }.toMap()

    /** The synced document's parts these choices fill. */
    fun parts(): Map<String, JsonElement> = mapOf(
        "codingProjects" to JsonObject(codingProjects.mapValues { JsonPrimitive(it.value) }),
        "projectSorts" to JsonObject(projectSorts.mapValues { JsonPrimitive(it.value) }),
        "projectAutoDone" to JsonObject(projectAutoDone.mapValues { JsonPrimitive(it.value) }),
        "projectNotify" to JsonObject(projectNotify.mapValues { JsonPrimitive(it.value) }),
        "projectNewChat" to JsonObject(projectNewChat.mapValues { it.value.json }),
        "projectLooks" to JsonObject(projectLooks.mapValues { it.value.json }),
    )

    fun toJson(): JsonObject = JsonObject(parts())

    /**
     * The parts written back over a document's [data]: each part the document's entries with this device's laid over
     * them, so a project another device set and this one never touched keeps its choice.
     */
    fun mergedParts(data: JsonObject?): Map<String, JsonElement> = parts().mapValues { (name, mine) ->
        val theirs = data?.get(name) as? JsonObject ?: return@mapValues mine
        JsonObject(theirs + (mine as JsonObject))
    }

    companion object {
        /** A document's choices with this device's own laid over them (the first read of a document from before). */
        fun merged(data: JsonObject?, mine: ProjectSettings): ProjectSettings {
            val theirs = decode(data)
            return ProjectSettings(
                theirs.codingProjects + mine.codingProjects, theirs.projectSorts + mine.projectSorts,
                theirs.projectAutoDone + mine.projectAutoDone, theirs.projectNotify + mine.projectNotify,
                theirs.projectNewChat + mine.projectNewChat, theirs.projectLooks + mine.projectLooks,
            )
        }

        /** The parts of a synced document's `data` (or a saved copy), read leniently; a part it lacks stays [fallback]'s. */
        fun decode(data: JsonObject?, fallback: ProjectSettings = ProjectSettings()): ProjectSettings {
            data ?: return fallback
            fun obj(k: String) = data[k] as? JsonObject
            fun <T> map(k: String, keep: Map<String, T>, read: (JsonElement) -> T?): Map<String, T> =
                obj(k)?.mapNotNull { (key, v) -> read(v)?.let { key to it } }?.toMap() ?: keep
            fun string(e: JsonElement) = (e as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            return ProjectSettings(
                codingProjects = map("codingProjects", fallback.codingProjects) { (it as? JsonPrimitive)?.booleanOrNull },
                projectSorts = map("projectSorts", fallback.projectSorts, ::string),
                projectAutoDone = map("projectAutoDone", fallback.projectAutoDone, ::string),
                projectNotify = map("projectNotify", fallback.projectNotify, ::string),
                projectNewChat = map("projectNewChat", fallback.projectNewChat) { e -> (e as? JsonObject)?.let(ProjectNewChat::of) },
                projectLooks = map("projectLooks", fallback.projectLooks) { e -> (e as? JsonObject)?.let(ProjectLook::of) },
            )
        }
    }
}

/** A project page's Sort (upstream `ProjectSort`): its absence is Needs Me First. */
enum class ProjectSort(val raw: String, val title: String) {
    NEEDS_ME_FIRST("needs-me-first", "Needs Me First"), NEWEST("newest", "Newest"), BY_STATUS("by-status", "By Status");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: NEEDS_ME_FIRST }
}

/** Move Quiet Chats to Done: after how many days without activity ("never", "3", "7", "14", each maybe "+merged"). */
data class ProjectAutoDone(val days: Int? = null, val onMerge: Boolean = false) {
    /** Kept even when it says Never, so sync carries turning it off. */
    val raw: String get() = (days?.toString() ?: "never") + if (onMerge) "+merged" else ""

    companion object {
        val DAY_CHOICES = listOf(3, 7, 14)
        fun of(raw: String?): ProjectAutoDone {
            val parts = (raw ?: "").split("+")
            return ProjectAutoDone(parts.first().toIntOrNull()?.takeIf { it in DAY_CHOICES }, parts.drop(1).contains("merged"))
        }
        fun title(days: Int?) = days?.let { "After $it Days" } ?: "Never"
    }
}

/** A project's Notifications (upstream `ProjectNotify`): the raw values are what the document carries. */
enum class ProjectNotify(val raw: String, val title: String) {
    ALL("all", "All"), NEEDS_ME("needsMe", "Only When It Needs Me"), MUTE("mute", "Mute");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: ALL }
}

/** The model and reasoning a project's New Chat starts with; a part left out is the bot's own. */
data class ProjectNewChat(val provider: String? = null, val model: String? = null, val reasoning: String? = null) {
    val json: JsonObject
        get() = buildJsonObject {
            model?.let { put("model", it) }
            if (model != null) provider?.let { put("provider", it) }
            reasoning?.let { put("reasoning", it) }
        }

    /** What `session.create` is given on top of its own parameters. */
    val createParams: Map<String, String>
        get() = buildMap {
            if (!model.isNullOrEmpty()) {
                put("model", model)
                if (!provider.isNullOrEmpty()) put("provider", provider)
            }
            if (!reasoning.isNullOrEmpty()) put("reasoning_effort", reasoning)
        }

    companion object {
        fun of(o: JsonObject): ProjectNewChat {
            fun text(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }
            val model = text("model")
            return ProjectNewChat(if (model == null) null else text("provider"), model, text("reasoning"))
        }
        /** Settings › Models' reasoning levels (`ConfigCopy.reasoningEfforts`). */
        val REASONING = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")
        fun reasoningTitle(level: String) = when (level) {
            "none" -> "Off"; "xhigh" -> "Extra High"; else -> level.replaceFirstChar { it.uppercase() }
        }
    }
}

/** A project's own emoji or symbol and colour (an index into [ProjectColors.names]); emoji and symbol exclude each other. */
data class ProjectLook(val emoji: String? = null, val symbol: String? = null, val color: Int? = null) {
    val json: JsonObject
        get() = buildJsonObject {
            emoji?.let { put("emoji", it) }
            if (emoji == null) symbol?.let { put("symbol", it) }
            color?.let { put("color", it) }
        }

    /** "Default Folder", "🚀 · Teal", "Teal Folder" (a symbol picked on the iPhone reads as "Symbol"). */
    val summary: String
        get() {
            val name = color?.let { ProjectColors.names.getOrNull(it) }
            return when {
                emoji != null -> name?.let { "$emoji · $it" } ?: emoji
                symbol != null -> name?.let { "Symbol · $it" } ?: "Symbol"
                name != null -> "$name Folder"
                else -> "Default Folder"
            }
        }

    companion object {
        fun of(o: JsonObject): ProjectLook {
            val emoji = (o["emoji"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
            val symbol = (o["symbol"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
            val color = (o["color"] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }?.takeIf { it in ProjectColors.names.indices }
            return ProjectLook(emoji, if (emoji == null) symbol else null, color)
        }
        /** The iPhone's curated project emojis. */
        val EMOJIS = listOf("🚀", "🛠️", "📱", "🌐", "🎨", "✨", "⚡", "📝", "📚", "📊", "💰", "🛒",
            "🏠", "🌿", "🎵", "🎮", "📷", "🔒", "🧪", "🤖", "📦", "🎯", "🔥", "❤️")
    }
}

/**
 * A linked repository (`GET /api/plugins/hermes-hq-push/sessions/pr-repos` → `repos[]`): the git folder a project's
 * chats work in, its main branch and the public GitHub repository it shows as.
 */
data class PrRepo(val project: String?, val path: String, val main: String = "main", val publicRepo: String? = null, val mirror: Boolean = false) {
    companion object {
        const val PATH = "/api/plugins/hermes-hq-push/sessions/pr-repos"

        fun of(e: JsonElement?): PrRepo? {
            val o = e as? JsonObject ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
            val path = s("path") ?: return null
            return PrRepo(s("project"), path, s("main") ?: "main", s("public_repo"), (o["mirror"] as? JsonPrimitive)?.booleanOrNull == true)
        }

        /** `{repos:[…]}`; null when the answer has no `repos` (a gateway without the route). */
        fun list(e: JsonElement?): List<PrRepo>? = ((e as? JsonObject)?.get("repos") as? JsonArray)?.mapNotNull(::of)

        /** "owner/repo" from what was typed: a GitHub link, a git URL or the name itself; null when it isn't one. */
        fun ownerRepo(text: String): String? {
            var t = text.trim().removeSuffix("/").removeSuffix(".git")
            if (t.isEmpty()) return null
            t = t.replace(Regex("^(https?://)?(www\\.)?github\\.com[/:]"), "").replace(Regex("^git@github\\.com:"), "")
            val parts = t.split('/').filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            val ok = Regex("^[A-Za-z0-9_.-]+$")
            return if (parts[0].matches(ok) && parts[1].matches(ok)) "${parts[0]}/${parts[1]}" else null
        }

        /** The last folder of a path ("app" for "/Users/you/Projects/app"). */
        fun folderName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
    }
}
