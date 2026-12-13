package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.text.Normalizer

/** A bot's project (`projects.tree`): its id, name, working root and every folder that belongs to it. */
data class SessionProject(
    val id: String,
    val label: String,
    val root: String,
    val paths: List<String>,
    /** Hermes found it by itself: no saved project behind it. */
    val isAuto: Boolean = false,
    val sessionCount: Int? = null,
    val hasMore: Boolean? = null,
) {
    companion object {
        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        private fun flag(e: JsonElement?): Boolean? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

        /** The tree's projects a chat can move to: every project with a folder (not the folder-less Home bucket). */
        fun decodeTree(json: JsonElement?): List<SessionProject> {
            val list = ((json as? JsonObject)?.get("projects") as? JsonArray) ?: return emptyList()
            return list.mapNotNull { e ->
                val node = e as? JsonObject ?: return@mapNotNull null
                val id = text(node["id"]) ?: return@mapNotNull null
                if (flag(node["isNoProject"]) == true || flag(node["is_no_project"]) == true) return@mapNotNull null
                val label = text(node["label"]) ?: text(node["name"]) ?: id
                val repos = (node["repos"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                val own = text(node["path"]) ?: text(node["primary_path"])
                val repoPaths = repos.mapNotNull { text(it["path"]) }
                val lanes = repos.flatMap { r -> ((r["groups"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { (it as? JsonObject)?.let { g -> text(g["path"]) } } }
                val root = own ?: repoPaths.firstOrNull() ?: return@mapNotNull null
                SessionProject(
                    id = id, label = label, root = root, paths = listOfNotNull(own) + repoPaths + lanes,
                    isAuto = flag(node["isAuto"]) == true || flag(node["is_auto"]) == true,
                    sessionCount = (node["sessionCount"] as? JsonPrimitive)?.intOrNull ?: (node["session_count"] as? JsonPrimitive)?.intOrNull,
                    hasMore = flag(node["hasMore"]) ?: flag(node["has_more"]),
                )
            }
        }

        /** `projectIdForCwd`: the project whose folder holds `cwd` most closely. */
        fun owner(cwd: String?, projects: List<SessionProject>): String? {
            val c = cwd?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            var best: Pair<String, Int>? = null
            for (p in projects) for (path in p.paths) {
                if (c == path || c.startsWith(if (path.endsWith("/")) path else "$path/")) {
                    if (path.length > (best?.second ?: -1)) best = p.id to path.length
                }
            }
            return best?.first
        }

        /** New Project with no folder typed: `~/Projects/<slug>` (`<slug>-2`… on later tries). */
        fun autoFolder(name: String, attempt: Int = 1): String {
            val sb = StringBuilder()
            for (ch in name.lowercase()) {
                if (ch in 'a'..'z' || ch in '0'..'9') sb.append(ch) else if (sb.isNotEmpty() && !sb.endsWith("-")) sb.append('-')
            }
            var slug = sb.toString().take(64).trimEnd('-')
            if (slug.isEmpty()) slug = "project"
            return "~/Projects/" + slug + if (attempt > 1) "-$attempt" else ""
        }
    }
}

/** A project the list can be narrowed to or grouped by. Under All two bots' projects on one folder are one entry. */
data class SessionProjectEntry(val key: String, val label: String, val pathSuffix: String? = null) {
    val displayName: String get() = pathSuffix?.let { "$label · $it" } ?: label
}

object SessionProjects {
    const val homeKey = "home"
    const val homeLabel = "Home"

    /** A project's key: its folder (no trailing slash), else `id:<profile>/<id>`. */
    fun key(project: SessionProject, profile: String): String {
        var root = project.root.trim()
        while (root.length > 1 && root.endsWith("/")) root = root.dropLast(1)
        return if (root.isEmpty()) "id:$profile/${project.id}" else root
    }

    /** A chat's project key, Home when no project of its bot holds its folder. */
    fun key(cwd: String?, profile: String, projectsByProfile: Map<String, List<SessionProject>>): String {
        val projects = projectsByProfile[profile]?.takeIf { it.isNotEmpty() } ?: return homeKey
        val id = SessionProject.owner(cwd, projects) ?: return homeKey
        val project = projects.firstOrNull { it.id == id } ?: return homeKey
        return key(project, profile)
    }

    /** The project holding a chat's folder, with its key, for the chat's header; null when the chat is Home's. */
    fun holder(cwd: String?, profile: String, projectsByProfile: Map<String, List<SessionProject>>): Pair<String, SessionProject>? {
        val projects = projectsByProfile[profile]?.takeIf { it.isNotEmpty() } ?: return null
        val id = SessionProject.owner(cwd, projects) ?: return null
        val project = projects.firstOrNull { it.id == id }?.takeIf { it.label.isNotBlank() } ?: return null
        return key(project, profile) to project
    }

    /** Initials for a project's mark ("Sales Playbook" → "SP"). */
    fun initials(label: String): String? {
        val words = label.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val first = words.firstOrNull()?.firstOrNull() ?: return null
        var mark = first.toString()
        if (words.size > 1) words[1].firstOrNull()?.let { mark += it }
        return mark.uppercase().take(2)
    }

    private fun fold(s: String) = Normalizer.normalize(s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase()

    /** Shortest path ending that tells apart two projects with one name. */
    fun pathSuffixes(entries: List<SessionProjectEntry>): Map<String, String> {
        val byName = LinkedHashMap<String, LinkedHashSet<String>>()
        for (e in entries) byName.getOrPut(fold(e.label)) { LinkedHashSet() }.add(e.key)
        val result = HashMap<String, String>()
        for (keys in byName.values) {
            if (keys.size <= 1) continue
            val counts = HashMap<String, Int>()
            val parts = LinkedHashMap<String, MutableList<String>>()
            for (path in keys) {
                if (!(path.startsWith("/") || path.startsWith("~/"))) continue
                var tail = ""
                for (part in path.split("/").filter { it.isNotEmpty() }.reversed()) {
                    tail = if (tail.isEmpty()) part else "$part/$tail"
                    counts[tail] = (counts[tail] ?: 0) + 1
                    parts.getOrPut(path) { ArrayList() }.add(tail)
                }
                if (tail.isEmpty()) result[path] = path
            }
            for ((path, tails) in parts) result[path] = tails.firstOrNull { counts[it] == 1 } ?: path
        }
        return result
    }

    /** One entry per key (folder), labelled by the first bot's label in `order`, sorted by label. */
    fun entries(projectsByProfile: Map<String, List<SessionProject>>, order: List<String>): List<SessionProjectEntry> {
        val seen = HashSet<String>()
        val out = ArrayList<SessionProjectEntry>()
        val profiles = order.filter { projectsByProfile.containsKey(it) } + projectsByProfile.keys.filter { it !in order }.sorted()
        for (profile in profiles) for (p in projectsByProfile[profile].orEmpty()) {
            val k = key(p, profile)
            if (seen.add(k)) out += SessionProjectEntry(k, p.label)
        }
        val suffixes = pathSuffixes(out + SessionProjectEntry(homeKey, homeLabel))
        return out.map { it.copy(pathSuffix = suffixes[it.key]) }.sortedWith { a, b ->
            val c = naturalCompare(a.label, b.label)
            if (c == 0) a.key.compareTo(b.key) else c
        }
    }

    /** Filter › Project's list: the projects, then Home; nothing while there are no projects. */
    fun menuEntries(projectsByProfile: Map<String, List<SessionProject>>, order: List<String>): List<SessionProjectEntry> {
        val e = entries(projectsByProfile, order)
        return if (e.isEmpty()) emptyList() else e + SessionProjectEntry(homeKey, homeLabel)
    }

    /** Projects the gateway says hold no chat at all (and no more to page). */
    fun verifiedEmpty(projectsByProfile: Map<String, List<SessionProject>>, bot: String?): Set<String> {
        val confirmed = HashSet<String>(); val other = HashSet<String>()
        for ((profile, projects) in projectsByProfile) {
            if (bot != null && bot != profile) continue
            for (p in projects) {
                val id = key(p, profile)
                if (p.sessionCount == 0 && p.hasMore != true) confirmed += id else other += id
            }
        }
        return confirmed - other
    }

    /** Case-insensitive, numbers by value ("Project 2" before "Project 10"). */
    fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger().compareTo(y.toBigInteger())) else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size.compareTo(rb.size)
    }
}
