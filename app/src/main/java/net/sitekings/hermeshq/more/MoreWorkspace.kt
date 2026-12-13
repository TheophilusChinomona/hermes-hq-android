package net.sitekings.hermeshq.more

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.artifacts.ArtifactWords

/**
 * More › Files and Changes (docs/spec/3x-morepages.md §11; upstream `HermesKit/Pages/More/MoreWorkspaceRoot.swift`):
 * which folder the pages show and the words around it. Precedence: 1) the folder chosen here for this gateway and bot;
 * else 2) the folder of the bot's chat last on screen; else 3) the gateway's `GET /api/fs/default-cwd`.
 */
object MoreWorkspaceRoot {
    enum class Source { CHOSEN, CHAT, GATEWAY }
    data class Root(val path: String, val source: Source)
    data class Words(val title: String, val body: String)

    fun resolve(chosen: String?, chatFolder: String?, gatewayDefault: String?): Root? {
        folder(chosen)?.let { return Root(it, Source.CHOSEN) }
        folder(chatFolder)?.let { return Root(it, Source.CHAT) }
        folder(gatewayDefault)?.let { return Root(it, Source.GATEWAY) }
        return null
    }

    /** A usable folder path: absolute, trimmed, no trailing slash ("/" stays "/"). */
    fun folder(raw: String?): String? {
        var path = raw?.trim() ?: return null
        if (!path.startsWith("/")) return null
        while (path.length > 1 && path.endsWith("/")) path = path.dropLast(1)
        return path
    }

    fun needsGatewayDefault(chosen: String?, chatFolder: String?) = folder(chosen) == null && folder(chatFolder) == null

    fun key(account: String, profile: String) = "pages.filesRoot.$account.${profile.ifEmpty { "default" }}"

    private fun prefs(context: Context) = context.getSharedPreferences("more", Context.MODE_PRIVATE)
    fun chosen(context: Context, account: String, profile: String): String? = folder(prefs(context).getString(key(account, profile), null))
    /** null (or a relative path) forgets the choice: "Use Chat’s Folder". */
    fun setChosen(context: Context, path: String?, account: String, profile: String) {
        val p = folder(path)
        prefs(context).edit().apply { if (p != null) putString(key(account, profile), p) else remove(key(account, profile)) }.apply()
    }

    /** The gateway user's home: the default profile lives in "<home>/.hermes"; null when unknown (nothing is shortened). */
    fun gatewayHome(defaultProfilePath: String?): String? {
        val path = defaultProfilePath?.trim() ?: return null
        if (!path.startsWith("/")) return null
        val i = path.indexOf("/.hermes").takeIf { it >= 0 } ?: return null
        val after = path.substring(i + "/.hermes".length)
        if (after.isNotEmpty() && !after.startsWith("/")) return null
        return path.substring(0, i).ifEmpty { null }
    }

    /** The default profile's folder out of `GET /api/profiles`. */
    fun gatewayHome(profiles: JsonElement?): String? {
        val rows = ((profiles as? JsonObject)?.get("profiles") as? JsonArray ?: profiles as? JsonArray)?.mapNotNull { it.asObj() } ?: return null
        val row = rows.firstOrNull { it.bool("is_default") == true } ?: rows.firstOrNull { it.str("name") == "default" }
        return gatewayHome(row?.str("path"))
    }

    /** "~/Projects/app" inside the gateway user's home; any other folder keeps its whole path. */
    fun display(path: String, home: String?): String {
        var value = path.trim()
        while (value.length > 1 && value.endsWith("/")) value = value.dropLast(1)
        if (home.isNullOrEmpty() || !value.startsWith("/")) return value
        if (value == home) return "~"
        return if (value.startsWith("$home/")) "~" + value.substring(home.length) else value
    }

    fun name(path: String): String = path.split('/').lastOrNull { it.isNotEmpty() } ?: "/"

    fun parent(path: String): String? {
        val p = folder(path) ?: return null
        if (p == "/") return null
        return p.substringBeforeLast('/').ifEmpty { "/" }
    }

    fun sourceLine(source: Source, chatTitle: String?): String = when (source) {
        Source.CHOSEN -> "Folder you chose"
        Source.CHAT -> chatTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { "The folder of “$it”" } ?: "The folder of your last chat"
        Source.GATEWAY -> "The default folder on ${MoreWire.hostPhrase}"
    }

    /** What Files says when its folder can't be read: the reason in words, never "(ENOENT)". */
    fun folderErrorText(code: String, chatFolder: Boolean): Words {
        val folder = if (chatFolder) "This chat’s folder" else "This folder"
        val reason = code.trim()
        fun starts(word: String): Boolean {
            if (!reason.startsWith(word)) return false
            val next = reason.getOrNull(word.length) ?: return true
            return !(next.isLetterOrDigit() || next == '_')
        }
        val host = MoreWire.hostPhrase
        val hostSentence = host.replaceFirstChar { it.uppercase() }
        return when {
            starts("ENOENT") -> Words("Folder Not Found", "$folder no longer exists on $host.")
            starts("EACCES") || starts("EPERM") -> Words("Can’t Open This Folder", "$hostSentence doesn’t allow HQ to read ${if (chatFolder) "this chat’s folder" else "this folder"}.")
            starts("ENOTDIR") -> Words("Not a Folder", "$folder is a file on $host, not a folder.")
            else -> Words("Couldn’t Read This Folder", reason.ifEmpty { "$hostSentence did not say why." })
        }
    }

    const val PREVIEW_KB = 512

    fun fileSize(bytes: Long): String {
        if (bytes >= 1024 * 1024) {
            val text = String.format(java.util.Locale.US, "%.1f", bytes / 1_048_576.0)
            return (if (text.endsWith(".0")) text.dropLast(2) else text) + " MB"
        }
        return "${Math.round(bytes / 1024.0)} KB"
    }

    fun truncatedNotice(byteSize: Long?): String =
        if (byteSize != null && byteSize > PREVIEW_KB * 1024L) "Showing the first $PREVIEW_KB KB of ${fileSize(byteSize)}." else "Showing the first $PREVIEW_KB KB."

    val noChanges = Words("No Changes", "Nothing has changed in this folder since its last saved version.")
    val notGit = Words("Not a Git Folder", "Changes shows what changed in a project that uses Git.")
    fun isNotGit(reason: String): Boolean = reason.lowercase().let { it.contains("not a git repository") || it.contains("not a git repo") }

    /** "+12 −3"; a zero side is left out ("New file · +5"). */
    fun counts(added: Int, removed: Int): String {
        val a = maxOf(0, added); val r = maxOf(0, removed)
        return when { a > 0 && r > 0 -> "+$a −$r"; r > 0 -> "−$r"; else -> "+$a" }
    }

    fun statusLetter(status: String): String = status.trim().uppercase().takeIf { it in setOf("M", "A", "D", "R", "C", "U", "?") } ?: "M"

    /** A change with no counted lines: nothing for a rename/copy, "Binary" for a file not read as text, else a dash. */
    fun linesWord(added: Int, removed: Int, status: String, path: String): String? {
        if (added > 0 || removed > 0) return null
        if (statusLetter(status) in setOf("R", "C")) return ""
        return if (opening(path) == Opening.DOWNLOAD) "Binary" else "—"
    }

    /** "Changed · +15 −1" / "New file · +394" (the screenshot's second line). */
    fun changeLine(c: ChatWorkspace.Change): String {
        val lines = linesWord(c.added, c.removed, c.status, c.path) ?: counts(c.added, c.removed)
        return if (lines.isEmpty()) c.statusName else "${c.statusName} · $lines"
    }

    enum class Opening { TEXT, DOWNLOAD }
    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "heic", "bmp")

    fun opening(name: String): Opening {
        val base = name.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        if (dot <= 0) return Opening.TEXT
        val ext = base.substring(dot + 1).lowercase()
        if (ext.isEmpty()) return Opening.TEXT
        return if (ext in ArtifactWords.textExtensions || ext in setOf("html", "htm", "csv", "tsv", "env", "gitignore", "lock")) Opening.TEXT else Opening.DOWNLOAD
    }

    fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in imageExtensions

    fun dedupedEntries(entries: List<ChatWorkspace.Entry>): List<ChatWorkspace.Entry> { val seen = HashSet<String>(); return entries.filter { seen.add(it.path) } }
    fun dedupedChanges(changes: List<ChatWorkspace.Change>): List<ChatWorkspace.Change> { val seen = HashSet<String>(); return changes.filter { seen.add("${it.staged}|${it.path}") } }
}

/** The More pages' reads that [ChatWorkspace] doesn't cover: the default folder, the home, a text file's size. Read-only. */
class MoreWorkspaceApi(private val http: GatewayHttp, val profile: String) {
    private fun q(vararg items: Pair<String, String>) = items.toList() + MoreWire.profileQuery(profile)

    /** `GET /api/fs/default-cwd` → `{cwd, branch}`. */
    suspend fun defaultCwd(): String? = http.json("GET", "/api/fs/default-cwd", q(), timeoutS = 20).asObj()?.str("cwd")

    /** The gateway user's home from `GET /api/profiles` (null: paths stay whole). */
    suspend fun home(): String? = runCatching { MoreWorkspaceRoot.gatewayHome(http.json("GET", "/api/profiles", timeoutS = 20)) }.getOrNull()

    data class Text(val path: String, val text: String, val binary: Boolean, val truncated: Boolean, val byteSize: Long?)

    suspend fun readText(path: String): Text {
        val o = http.json("GET", "/api/fs/read-text", q("path" to path)).asObj() ?: throw GatewayError("shape", "Hermes answered in a shape this app doesn't read.")
        o.str("error")?.takeIf { it.isNotBlank() }?.let { throw GatewayError("fs", it) }
        return Text(o.str("path") ?: path, o.str("text") ?: "", o.bool("binary") ?: false, o.bool("truncated") ?: false, o["byteSize"].doubleValue()?.toLong())
    }
}
