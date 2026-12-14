package net.sitekings.hermeshq.chat

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import java.util.UUID

/**
 * ⋯ › More › Files and Changes (upstream `ChatWorkspace`): the chat's folder over REST with the chat's profile.
 *   Files    GET /api/fs/list?path=<dir>            → {entries:[{name, path, isDirectory}], error?}
 *            GET /api/fs/read-text?path=<file>      → {path, text, binary?, truncated?, byteSize?}
 *   Changes  GET /api/git/review/list?path=<cwd>&scope=uncommitted → {files:[{path, added, removed, status, staged}]}
 *            GET /api/git/review/diff?path=<cwd>&file=<f>&scope=uncommitted&staged=<bool> → {diff}
 * Read-only.
 */
class ChatWorkspace(private val http: GatewayHttp, private val profile: String) {
    data class Entry(val name: String, val path: String, val isDirectory: Boolean)
    data class FileText(val path: String, val text: String, val binary: Boolean, val truncated: Boolean)
    data class Change(val path: String, val added: Int, val removed: Int, val status: String, val staged: Boolean) {
        val statusName: String get() = statusName(status)
    }

    private suspend fun read(path: String, items: List<Pair<String, String>>) =
        http.json("GET", path, items + ("profile" to profile)).asObj() ?: throw GatewayError("shape", "Hermes answered in a shape this app doesn't read.")

    suspend fun list(directory: String): List<Entry> {
        val o = read("/api/fs/list", listOf("path" to directory))
        o.str("error")?.takeIf { it.isNotBlank() }?.let { throw GatewayError("fs", it) }
        val entries = o.arr("entries")?.mapNotNull { e ->
            val eo = e.asObj() ?: return@mapNotNull null
            val name = eo.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Entry(name, eo.str("path")?.takeIf { it.isNotBlank() } ?: (directory.trimEnd('/') + "/" + name), eo.bool("isDirectory") ?: eo.bool("is_directory") ?: false)
        } ?: emptyList()
        return sorted(entries)
    }

    suspend fun readText(path: String): FileText {
        val o = read("/api/fs/read-text", listOf("path" to path))
        return FileText(o.str("path") ?: path, o.str("text") ?: "", o.bool("binary") ?: false, o.bool("truncated") ?: false)
    }

    suspend fun changes(directory: String): List<Change> {
        val o = read("/api/git/review/list", listOf("path" to directory, "scope" to "uncommitted"))
        o.str("error")?.takeIf { it.isNotBlank() }?.let { throw GatewayError("git", it) }
        return o.arr("files")?.mapNotNull { f ->
            val fo = f.asObj() ?: return@mapNotNull null
            val path = fo.str("path")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Change(path, fo.int("added") ?: 0, fo.int("removed") ?: 0, fo.str("status") ?: "M", fo.bool("staged") ?: false)
        }?.filterNot { excluded(it.path) } ?: emptyList()
    }

    /**
     * Whether [path] is inside a repository (`GET /api/fs/git-root` → `{root}`): asked when Changes is empty, since
     * Hermes answers an empty list for a folder that is not a repository. Null when the gateway can't say.
     */
    suspend fun isRepository(path: String): Boolean? = try {
        gitRoot(http.json("GET", "/api/fs/git-root", listOf("path" to path, "profile" to profile)))
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    suspend fun diff(directory: String, change: Change): String =
        read("/api/git/review/diff", listOf("path" to directory, "file" to change.path, "scope" to "uncommitted", "staged" to change.staged.toString())).str("diff") ?: ""

    companion object {
        val excludedParts = setOf("node_modules", ".git", "dist", "build", ".next", ".cache", "__pycache__", ".venv", "venv", ".DS_Store", "Pods", "DerivedData", ".turbo", "coverage")
        /** `{root: "<path>"}` is a repository, `{root: ""}` or `{root: null}` is not; any other answer can't say. */
        fun gitRoot(answer: kotlinx.serialization.json.JsonElement?): Boolean? {
            val o = answer.asObj() ?: return null
            if (!o.containsKey("root")) return null
            return !o.str("root").isNullOrEmpty()
        }
        fun excluded(path: String) = path.split('/').any { it in excludedParts }
        fun sorted(entries: List<Entry>) = entries.sortedWith(compareBy<Entry> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        fun statusName(status: String) = when (status.uppercase()) {
            "A" -> "Added"; "D" -> "Deleted"; "R" -> "Renamed"; "C" -> "Copied"; "U" -> "Conflict"; "?" -> "New file"; else -> "Changed"
        }
    }
}

/** ⋯ › Prompts (upstream `PromptLibrary`): saved prompts on this phone, shared by every bot and chat. */
class PromptLibrary private constructor(private val context: Context) {
    @Serializable
    data class Prompt(val id: String = UUID.randomUUID().toString(), val title: String = "", val text: String, val updated: Long = System.currentTimeMillis()) {
        val displayTitle: String get() = title.trim().ifEmpty { text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "Untitled Prompt" }
    }

    private val prefs = context.getSharedPreferences("hq_prompts", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<Prompt> = runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Prompt.serializer()), prefs.getString("prompts", "[]") ?: "[]") }.getOrDefault(emptyList())

    private fun save(list: List<Prompt>) = prefs.edit().putString("prompts", json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Prompt.serializer()), list)).apply()

    fun upsert(p: Prompt) {
        val list = all()
        save(if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p.copy(updated = System.currentTimeMillis()) else it } else listOf(p) + list)
    }

    fun delete(id: String) = save(all().filterNot { it.id == id })

    companion object {
        @Volatile private var instance: PromptLibrary? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: PromptLibrary(context.applicationContext).also { instance = it } }
    }
}
