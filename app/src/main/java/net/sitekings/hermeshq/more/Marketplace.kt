package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * More › Marketplace (upstream `HermesKit/Plugins/PluginCatalog.swift`): Hermes' reviewed plugin catalog as the docs
 * site publishes it (/docs/api/plugins.json). No gateway call lists it, so the app reads the file itself; a pick is
 * installed with `plugins.manage install {catalog_name}` (an older Hermes: by its address at the reviewed commit).
 */
object Marketplace {
    const val CATALOG_URL = "https://hermes-agent.nousresearch.com/docs/api/plugins.json"

    enum class Category(val raw: String, val title: String, val blurb: String) {
        MEMORY("memory", "Memory", "Long-term memory and context for your bots."),
        TOOLS("tools", "Tools", "New tools your bots can use."),
        MODELS("models", "Models", "More model and inference providers."),
        WEB("web", "Web & Browser", "Search, reading pages and browser control."),
        VOICE("voice", "Voice", "Speech, voices and live audio."),
        PLATFORM("platform", "Messaging", "Reach your bots from more chat apps."),
        AUTOMATION("automation", "Automation", "Hooks, wake-ups and work that runs on its own."),
        GENERAL("general", "General", "Plugins that do a bit of everything."),
        DESKTOP("desktop", "Hermes Desktop", "Panes and views for the Hermes desktop app. They show only in Hermes on a computer, not in HQ.");
        companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: GENERAL }
    }

    data class Entry(
        val name: String, val description: String, val repo: String, val sha: String, val subdir: String, val tier: String,
        val category: Category, val maintainer: String, val version: String, val requiresHermes: String, val platforms: List<String>,
        val providesTools: List<String>, val requiresEnv: List<String>, val docsUrl: String?, val stars: Int?, val featured: Int?,
    ) {
        val title: String get() = title(name)
        val installIdentifier: String get() = if (subdir.isEmpty()) repo else "$repo#$subdir"
        val pageUrl: String get() = "https://hermes-agent.nousresearch.com/marketplace/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val tierWord: String? get() = when (tier) { "official" -> "Official"; "verified" -> "Certified"; else -> null }
        val about: String get() = split(description).first
        val disclosure: String? get() = split(description).second
        val summary: String get() {
            var text = about
            for (joiner in listOf(": ", " — ", " - ")) {
                if (text.lowercase().startsWith((title + joiner).lowercase())) {
                    val rest = text.substring(title.length + joiner.length)
                    text = rest.replaceFirstChar { it.uppercase() }
                    break
                }
            }
            return firstSentence(text)
        }
        val hermesWords: String? get() {
            val words = requiresHermes.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { p ->
                when {
                    p.startsWith(">=") -> "${p.drop(2).trim()} or newer"
                    p.startsWith("<") && !p.startsWith("<=") -> "before ${p.drop(1).trim()}"
                    p.startsWith("==") -> "exactly ${p.drop(2).trim()}"
                    else -> p
                }
            }
            return words.takeIf { it.isNotEmpty() }?.joinToString(", ")
        }
        val platformWords: String? get() {
            val names = platforms.map { mapOf("macos" to "macOS", "linux" to "Linux", "windows" to "Windows")[it.lowercase()] ?: it }
            return when (names.size) { 0 -> null; 1 -> names[0]; else -> names.dropLast(1).joinToString(", ") + " and " + names.last() }
        }

        /** How well it answers [query] (0 = not at all): its name first, then who made it, then its words; every word must be somewhere. */
        fun score(query: String): Int {
            val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return 1
            val n = name.lowercase(); val t = title.lowercase(); val maker = maintainer.lowercase(); val text = description.lowercase()
            var total = 0
            for (w in words) {
                total += when {
                    n == w || t == w -> 100
                    n.startsWith(w) || t.startsWith(w) -> 60
                    n.contains(w) || t.contains(w) -> 40
                    maker.contains(w) -> 20
                    category.title.lowercase().contains(w) || providesTools.any { it.lowercase().contains(w) } -> 12
                    text.contains(w) -> 5
                    else -> return 0
                }
            }
            return total
        }
    }

    /** The published list; anything it can't use is skipped, never fatal (a wrong-typed field reads as missing). */
    fun decode(json: JsonElement): List<Entry> = (json as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
        val o = e.asObj() ?: return@mapNotNull null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        fun list(k: String, from: JsonObject? = o) = (from?.get(k) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
        fun int(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull?.toDoubleOrNull()?.toInt()
        fun https(raw: String?) = raw?.takeIf { it.startsWith("https://") && it.length > 8 }
        val name = s("name")?.trim()?.ifEmpty { null } ?: return@mapNotNull null
        val repo = s("repo")?.trim()?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
        val caps = o["capabilities"].asObj()
        Entry(name, s("description") ?: "", repo, s("sha") ?: "", s("subdir") ?: "", (s("tier") ?: "community").lowercase(), Category.of(s("category")),
            s("maintainer") ?: "", s("version") ?: "", s("requiresHermes") ?: "", list("platforms"), list("providesTools", caps), list("requiresEnv", caps),
            https(s("docsUrl")), int("stars"), int("featured")?.takeIf { it > 0 })
    }

    /** The entries that answer [query], best first; equal answers keep the list's order (most stars first). */
    fun search(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim()
        if (q.isEmpty()) return entries
        return entries.mapIndexedNotNull { i, e -> e.score(q).takeIf { it > 0 }?.let { Triple(i, it, e) } }
            .sortedWith(compareByDescending<Triple<Int, Int, Entry>> { it.second }.thenBy { it.first }).map { it.third }
    }

    fun split(description: String): Pair<String, String?> {
        val text = description.trim()
        for (marker in listOf("Disclosure — ", "Disclosure - ", "Disclosure: ", "Disclosure —")) {
            val i = text.indexOf(marker)
            if (i < 0) continue
            val about = text.substring(0, i).trim()
            val rest = text.substring(i + marker.length).trim()
            if (rest.isEmpty()) return (about.ifEmpty { text }) to null
            return (about.ifEmpty { rest }) to rest.replaceFirstChar { it.uppercase() }
        }
        return text to null
    }

    /** Up to the first ". " that ends a sentence (not "e.g. " or "v1.2"), at most about 180 characters. */
    fun firstSentence(text: String): String {
        var end = text.length
        var from = 0
        while (true) {
            val i = text.indexOf(". ", from)
            if (i < 0) break
            val lastWord = text.substring(0, i).split(' ', '(').lastOrNull() ?: ""
            if (lastWord.lowercase() !in setOf("e.g", "i.e", "etc", "vs", "approx", "incl") && (lastWord.length > 1 || lastWord.firstOrNull()?.isDigit() == false)) { end = i + 1; break }
            from = i + 2
        }
        val sentence = text.substring(0, end).trim()
        if (sentence.length <= 180) return sentence
        val cut = sentence.take(170)
        val trimmed = cut.lastIndexOf(' ').let { if (it > 0) cut.substring(0, it) else cut }
        return trimmed.trimEnd(' ', ',', ';', ':', '—', '-') + "…"
    }

    fun starWords(n: Int): String = when {
        n >= 10_000 -> "${n / 1000}k"
        n >= 1000 -> { val tenths = (n + 50) / 100; if (tenths % 10 == 0) "${tenths / 10}k" else "${tenths / 10}.${tenths % 10}k" }
        else -> "$n"
    }

    private val brand = mapOf(
        "ai" to "AI", "api" to "API", "aws" to "AWS", "cli" to "CLI", "css" to "CSS", "csv" to "CSV", "db" to "DB", "gcp" to "GCP",
        "hq" to "HQ", "html" to "HTML", "http" to "HTTP", "id" to "ID", "ios" to "iOS", "js" to "JS", "json" to "JSON", "llm" to "LLM",
        "macos" to "macOS", "mcp" to "MCP", "ocr" to "OCR", "pdf" to "PDF", "pr" to "PR", "prs" to "PRs", "rss" to "RSS", "sdk" to "SDK",
        "seo" to "SEO", "sms" to "SMS", "sql" to "SQL", "ssh" to "SSH", "stt" to "STT", "svg" to "SVG", "tts" to "TTS", "ts" to "TS",
        "ui" to "UI", "url" to "URL", "ux" to "UX", "xml" to "XML", "yaml" to "YAML",
        "github" to "GitHub", "gitlab" to "GitLab", "openai" to "OpenAI", "openrouter" to "OpenRouter", "youtube" to "YouTube",
        "linkedin" to "LinkedIn", "imessage" to "iMessage", "iphone" to "iPhone", "ipad" to "iPad", "whatsapp" to "WhatsApp",
        "elevenlabs" to "ElevenLabs", "deepseek" to "DeepSeek", "hubspot" to "HubSpot", "clickup" to "ClickUp", "posthog" to "PostHog",
        "pagerduty" to "PagerDuty", "tiktok" to "TikTok", "wordpress" to "WordPress", "xai" to "xAI", "arxiv" to "arXiv",
        "duckduckgo" to "DuckDuckGo", "searxng" to "SearXNG", "chatgpt" to "ChatGPT", "gpt" to "GPT", "mysql" to "MySQL",
        "postgresql" to "PostgreSQL", "sqlite" to "SQLite", "graphql" to "GraphQL", "javascript" to "JavaScript",
        "typescript" to "TypeScript", "icloud" to "iCloud", "applescript" to "AppleScript", "mongodb" to "MongoDB",
        "huggingface" to "Hugging Face", "lmstudio" to "LM Studio", "pypi" to "PyPI", "npm" to "npm", "fal" to "FAL",
        "macbook" to "MacBook", "imap" to "IMAP", "smtp" to "SMTP", "oauth" to "OAuth", "jira" to "Jira", "nous" to "Nous",
    )

    /** An id as a title (upstream `DisplayName.title`): text with capitals or spaces is someone's own spelling and is kept. */
    fun title(id: String): String {
        val text = id.trim()
        if (text.isEmpty() || text != text.lowercase() || text.contains(' ')) return text
        val parts = text.split('-', '_').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return text
        return parts.joinToString(" ") { brand[it] ?: it.replaceFirstChar { c -> c.uppercase() } }
    }

    /** `plugins.manage install {catalog_name}` params. */
    fun installParams(profile: String, name: String): JsonObject = buildJsonObject {
        put("profile", profile); put("action", "install"); put("catalog_name", name); put("enable", true)
    }

    /** A Hermes from before `catalog_name` (2026-09) says it needs an identifier. */
    fun predatesCatalogName(e: Throwable): Boolean = e is RpcException && e.code == 4019 && e.message.contains("identifier")
}

/** Reading the catalog (the public docs site, no gateway credentials sent) and installing a pick on one bot. */
class MarketplaceApi(private val conn: GatewayConnection?, private val client: OkHttpClient) {
    suspend fun catalog(): List<Marketplace.Entry> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // The demo sends nothing anywhere, the public catalog included.
        if (conn?.http?.isDemo == true) throw GatewayError("demo", net.sitekings.hermeshq.demo.DemoGateway.NOT_AVAILABLE)
        val c = client.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
        c.newCall(Request.Builder().url(Marketplace.CATALOG_URL).build()).execute().use { r ->
            if (!r.isSuccessful) throw GatewayError("http-${r.code}", "The plugin catalog didn’t load (HTTP ${r.code}).")
            Marketplace.decode(HermesJson.parseToJsonElement(r.body?.string() ?: "[]"))
        }
    }

    /** Installed plugin names on [profile] (`plugins.manage list`), catalog names included. */
    suspend fun installed(profile: String): Set<String> {
        val c = conn ?: return emptySet()
        val rows = c.call("plugins.manage", buildJsonObject { put("action", "list"); put("profile", profile) }, 30_000).asObj()?.get("plugins") as? JsonArray ?: return emptySet()
        return rows.mapNotNull { it.asObj() }.flatMap { listOfNotNull(it.str("name"), it.str("catalog_name")) }.toSet()
    }

    /** Installs [entry] on [profile]; returns Hermes' note (missing keys, restart) or null. */
    suspend fun install(entry: Marketplace.Entry, profile: String): String? {
        val c = conn ?: throw GatewayError("gateway-error", "Not connected")
        val answer = try {
            c.call("plugins.manage", Marketplace.installParams(profile, entry.name), 120_000)
        } catch (e: RpcException) {
            if (!Marketplace.predatesCatalogName(e)) throw e
            c.call("plugins.manage", buildJsonObject {
                put("profile", profile); put("action", "install"); put("identifier", entry.installIdentifier); put("enable", true)
                if (entry.sha.isNotEmpty()) put("ref", entry.sha)
            }, 120_000)
        }.asObj()
        if (answer?.bool("ok") == false) throw GatewayError("gateway-error", answer.str("error") ?: answer.str("message") ?: "Hermes couldn’t install ${entry.title}.")
        val missing = (answer?.get("missing_env") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        val restart = answer?.bool("needs_restart") == true
        return listOfNotNull(
            missing.takeIf { it.isNotEmpty() }?.let { "It needs ${it.joinToString(", ")} set for the bot before it works." },
            if (restart) "Restart the gateway to start it." else null,
        ).joinToString(" ").ifEmpty { null }
    }
}
