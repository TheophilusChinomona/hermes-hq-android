package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.PagesRest

/** A page a bot's dashboard plugin adds (upstream `PluginDashboardPage`). */
data class PluginPage(
    val name: String, val label: String, val description: String?, val icon: String, val tabPath: String,
    val entry: String, val css: String?, val hasApi: Boolean,
) {
    companion object {
        /** Plugins HQ draws itself. */
        val shownNatively = setOf("kanban")
        /** GBrain has its own row in Apps & Extensions. */
        const val GBRAIN = "hermes-hq-gbrain"

        fun read(e: JsonElement?): List<PluginPage> = (e as? JsonArray)?.mapNotNull { read(it as? JsonObject) } ?: emptyList()

        fun read(row: JsonObject?): PluginPage? {
            row ?: return null
            val name = row["name"].trimmedText() ?: return null
            val entry = row["entry"].trimmedText() ?: return null
            if (name in shownNatively) return null
            val tab = row["tab"] as? JsonObject
            if (tab?.get("hidden").strictBool() == true) return null
            val override = tab?.get("override")
            if (override != null && override !is JsonNull && override.strictBool() != false) return null
            val path = tab?.get("path").trimmedText() ?: return null
            return PluginPage(
                name = name, label = row["label"].trimmedText() ?: DisplayName.title(name), description = row["description"].text(),
                icon = row["icon"].trimmedText() ?: "", tabPath = if (path.startsWith("/")) path else "/$path", entry = entry,
                css = row["css"].trimmedText(), hasApi = row["has_api"].strictBool() ?: false,
            )
        }

        fun assetPath(name: String, file: String, profile: String): String {
            val scope = if (profile.isEmpty() || profile == "default") "" else "@${PagesRest.segment(profile)}/"
            val clean = file.split('/').filter { it != "." && it != ".." && it.isNotEmpty() }.map { PagesRest.segment(it) }
            return "/dashboard-plugins/$scope${PagesRest.segment(name)}/${clean.joinToString("/")}"
        }

        /** The lucide icon as a key the UI maps to a glyph ("NotebookPen" → "notebookpen"). */
        fun iconKey(icon: String) = icon.lowercase().replace("-", "").replace("_", "")
    }
}

/** A page listed on More, with the bots that have it (upstream `PluginPagesMore.merge`). */
data class MergedPluginPage(val page: PluginPage, val profiles: List<String>)

object PluginPagesMore {
    const val HEADER = "Plugin Pages"
    const val TILE = 0xFF00C7BE

    fun merge(byBot: Map<String, List<PluginPage>>, bots: List<String>): List<MergedPluginPage> {
        val pages = LinkedHashMap<String, Pair<PluginPage, MutableList<String>>>()
        bots.forEach { b -> byBot[b]?.forEach { p -> pages.getOrPut(p.name) { p to ArrayList() }.second.add(b) } }
        return pages.values.map { MergedPluginPage(it.first, it.second) }
            .filter { it.page.name != PluginPage.GBRAIN }
            .sortedWith { a, b -> naturalCompare(a.page.label, b.page.label) }
    }

    /** "N Bots", or the one bot's name; null with only one visible bot. */
    fun status(merged: MergedPluginPage, visibleBots: Int, botName: (String) -> String): String? = when {
        visibleBots <= 1 -> null
        merged.profiles.size == 1 -> botName(merged.profiles[0])
        else -> "${merged.profiles.size} Bots"
    }

    fun isDue(lastRead: Long?, now: Long): Boolean = lastRead == null || now - lastRead >= 600_000

    /** Case-insensitive, numbers by value ("Page 2" before "Page 10"). */
    fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) x.toBigInteger().compareTo(y.toBigInteger()) else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }

    suspend fun list(http: GatewayHttp, profile: String): List<PluginPage> =
        PluginPage.read(http.json("GET", "/api/dashboard/plugins", MoreWire.profileQuery(profile), timeoutS = 30))
}

/** What a plugin page may ask the app for (upstream `PluginPageBridge`). */
object PluginPageBridge {
    val methods = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

    fun isValidPluginIdentifier(p: String): Boolean =
        p.isNotEmpty() && p != "." && p != ".." && p.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '.' || it == '_' || it == '-' }

    private fun bad(raw: String) = raw.any { it == '\\' || it.code < 0x20 || it.code == 0x7F }

    private fun decode(path: String): String? = runCatching { java.net.URI("https://page.invalid$path").path }.getOrNull()

    private fun splitRaw(raw: String): Pair<String, String> {
        val noFrag = raw.substringBefore('#')
        val q = noFrag.indexOf('?')
        return if (q < 0) noFrag to "" else noFrag.substring(0, q) to noFrag.substring(q + 1)
    }

    /** Only the plugin's own `/api/plugins/<name>/` routes, with the bot's `profile` forced on. */
    fun allowedPath(raw: String, plugin: String, profile: String): String? {
        if (!isValidPluginIdentifier(plugin)) return null
        if (!raw.startsWith("/") || raw.startsWith("//") || raw.length >= 8192 || bad(raw)) return null
        val (path, query) = splitRaw(raw)
        val decoded = decode(path) ?: return null
        if (decoded.split('/').any { it == ".." || it == "." }) return null
        val own = "/api/plugins/$plugin"
        if (decoded != own && !decoded.startsWith("$own/")) return null
        val items = query.split('&').filter { it.isNotEmpty() }.filter { item ->
            val n = runCatching { java.net.URLDecoder.decode(item.substringBefore('='), "UTF-8") }.getOrDefault(item)
            n.lowercase() != "profile"
        }.toMutableList()
        if (profile.isNotEmpty() && profile != "default") items.add("profile=" + PagesRest.segment(profile))
        return if (items.isEmpty()) path else path + "?" + items.joinToString("&")
    }

    fun allowedAssetPath(path: String, query: String, plugin: String, profile: String): String? {
        val raw = path + query
        if (!path.startsWith("/") || path.startsWith("//") || raw.length >= 8192 || bad(raw)) return null
        val assets = PluginPage.assetPath(plugin, "", profile)
        if (!path.startsWith(assets)) return null
        val decoded = decode(path) ?: return null
        val decodedAssets = decode(assets) ?: return null
        if (bad(decoded) || !decoded.startsWith(decodedAssets)) return null
        if (path.split('/').any { it == ".." || it == "." } || decoded.split('/').any { it == ".." || it == "." }) return null
        return raw
    }

    fun permits(method: String, plugin: String, readOnly: Boolean) = !readOnly || plugin != PluginPage.GBRAIN || method == "GET" || method == "HEAD"

    /** FastAPI's bare "Not Found": the server has no route for the plugin at all. */
    fun routeMissing(status: Int, body: String?): Boolean {
        if (status != 404) return false
        if (body.isNullOrEmpty()) return true
        val v = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() ?: return false
        return ((v as? JsonObject)?.get("detail")).trimmedText() == "Not Found"
    }

    fun mimeType(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "js", "mjs" -> "application/javascript"; "css" -> "text/css"; "json", "map" -> "application/json"
        "svg" -> "image/svg+xml"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "webp" -> "image/webp"
        "woff2" -> "font/woff2"; "woff" -> "font/woff"; "ttf" -> "font/ttf"; "html" -> "text/html"
        else -> "application/octet-stream"
    }

    const val CSP = "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; " +
        "font-src 'self' data: blob:; media-src 'self' data: blob:; connect-src 'self'; frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'self';"
}
