package net.sitekings.hermeshq.pages.artifacts

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.pgString
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream

/**
 * The Artifacts collector (docs/spec/1x-pages.md §5.4): files, images and links the bots produced, found in recent
 * transcripts. A port of upstream `HermesKit/Pages/ArtifactCollector.swift` (and the `MEDIA:` / `::preview` /
 * `sandbox:` readers it uses), with `Tests/Pages/ArtifactCollectorTests.swift` as the oracle. Pure.
 */
object ArtifactCollector {
    const val PAGE_SIZE = 100
    /** A transcript page over this many characters fails its session. */
    const val MAX_PAGE_CHARS = 32_000_000
    const val SAFE_LOAD_MESSAGE = "Session transcript page exceeds the Desktop safe-load limit; use the Web Dashboard export for this session."

    private val CI = setOf(RegexOption.IGNORE_CASE)

    // ---- Patterns (copied from the sources) ------------------------------------------------------------------

    private val markdownImage = Regex("""!\[([^\]]*)\]\(([^)\s]+)\)""")
    private val markdownLink = Regex("""\[([^\]]+)\]\(([^)\s]+)\)""")
    private val urlRE = Regex("""https?://[^\s<>"'`)\]*\\]+""")
    private val pathRE = Regex("""(^|[\s("'`])((?:/|~[\\/]|\.\.?[\\/]|\\\\)[^\s"'`<>]+(?:\.[a-z0-9]{1,8})?)""", CI)
    private val windowsPathRE = Regex("""(^|[\s("'`])([A-Za-z]:[\\/][^\s"'`<>]+(?:\.[a-z0-9]{1,8})?)""", CI)
    val imageExt = Regex("""\.(?:png|jpe?g|gif|webp|svg|bmp)(?:\?.*)?$""", CI)
    private val fileExt = Regex("""\.(?:png|jpe?g|gif|webp|svg|bmp|pdf|txt|json|md|csv|xlsx?|docx?|pptx?|html|zip|tar|gz|avi|flac|m4a|mkv|mp3|ogg|opus|wav|webm|mp4|mov)(?:\?.*)?$""", CI)
    private val producerTool = Regex("""(?:^|_)(?:creat(?:e|ion)|download|export|generat(?:e|ion)|render|save|speech|tts|write)(?:_|$)""", CI)
    private val strongKey = Regex("""^(?:artifact_(?:file|image|path|url)|files?_(?:created|modified|written)|generated_(?:file|image|path|url)|media_tag|output_(?:file|path|url)|result_(?:file|path|url)|saved_to|screenshot_path)$""", CI)
    private val producerKey = Regex("""^(?:artifact(?:s|_(?:file|image|path|url))?|attachment(?:s|_(?:file|image|path|url))?|download(?:s|_(?:file|path|url))?|(?:audio|image|video)(?:_(?:file|path|url))?|file_path|local_path|media(?:_(?:file|path|url))?|path)$""", CI)
    private val shellOutputKey = Regex("""^(?:output|stdout|path)$""", CI)
    private val screenshotPath = Regex("""Screenshot path:\s*([^\r\n<>]+)""", CI)
    private val pipCacheDir = Regex("""/(?:\.cache/pip|library/caches/pip|appdata/local/pip/cache)/""")
    private val wheel = Regex("""\.whl(?:\.metadata)?$""")
    private val packageIndexDist = Regex("""/packages/.+\.(?:tar\.gz|tar\.bz2|zip|egg)(?:\.metadata)?$""")
    private val artifactFilePath = Regex("""^(?:file:|/|[~.][\\/]|\.\.[\\/]|[a-z]:[\\/]|\\\\)""", CI)

    private val mediaExts = listOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "tiff", "svg", "mp4", "mov", "avi", "mkv", "webm", "3gp", "mp3", "m2a", "wav",
        "ogg", "opus", "m4a", "flac", "pdf", "docx", "doc", "odt", "rtf", "txt", "md", "epub", "xlsx", "xls", "ods", "csv", "tsv",
        "json", "xml", "yaml", "yml", "kmz", "kml", "geojson", "gpx", "pptx", "ppt", "odp", "key", "zip", "tar", "gz", "tgz", "bz2",
        "xz", "7z", "rar", "apk", "ipa", "html", "htm",
    )
    private val mediaTag: Regex = run {
        val alternation = mediaExts.sortedByDescending { it.length }.joinToString("|")
        val anchored = """(?:~/|/|[A-Za-z]:[/\\])\S+?(?:[^\S\n]+\S+?)*?\.(?:$alternation)(?=[\s`"'*_,;:)\]}]|MEDIA:|$)"""
        val bare = """[^\s`"]+"""
        Regex("""[`"']?MEDIA:\s*(`[^`\n]+`|"[^"\n]+"|'[^'\n]+'|$anchored|$bare)[`"']?""")
    }
    private val previewDirective = Regex("""^\s*::preview\{([^}\n]*)\}\s*$""")
    private val previewFile = Regex("""(?:^|\s)(?:file|src|path)\s*=\s*(?:"([^"\n]+)"|'([^'\n]+)'|(\S+))""")

    // ---- Small pieces -------------------------------------------------------------------------------------------

    fun isArtifactFilePath(value: String) = artifactFilePath.containsMatchIn(value)

    private fun isWindowsPath(value: String) = Regex("""^[A-Za-z]:[\\/]""").containsMatchIn(value) || value.startsWith("\\\\")

    private fun looksLikePathOrURL(value: String) =
        value.startsWith("http://") || value.startsWith("https://") || value.startsWith("data:image/") || isArtifactFilePath(value)

    /** Percent-decoding that fails (null) on a malformed escape or bytes that aren't UTF-8, like `removingPercentEncoding`. */
    fun percentDecode(value: String): String? {
        if ('%' !in value) return value
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            if (value[i] == '%') {
                if (i + 2 >= value.length) return null
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write(hi * 16 + lo)
                i += 3
            } else {
                val cp = value.codePointAt(i)
                out.write(String(Character.toChars(cp)).toByteArray(Charsets.UTF_8))
                i += Character.charCount(cp)
            }
        }
        return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString() }.getOrNull()
    }

    private fun web(value: String): HttpUrl? = value.toHttpUrlOrNull()

    private fun decodedPath(url: HttpUrl) = percentDecode(url.encodedPath) ?: url.encodedPath

    private fun pathForFiltering(value: String): String {
        if (Regex("""^(?:https?|file)://""", CI).containsMatchIn(value)) {
            web(value)?.let { return decodedPath(it).lowercase() }
            if (value.lowercase().startsWith("file://")) return (percentDecode(value.drop(7)) ?: value.drop(7)).lowercase()
        }
        return value.replace("\\", "/").lowercase()
    }

    private fun isPythonPackageDownload(value: String): Boolean {
        val path = pathForFiltering(value)
        return pipCacheDir.containsMatchIn(path) || wheel.containsMatchIn(path) ||
            (Regex("^https?://", CI).containsMatchIn(value) && packageIndexDist.containsMatchIn(path))
    }

    fun looksLikeArtifact(value: String, explicit: Boolean = false): Boolean {
        if (!explicit && isPythonPackageDownload(value)) return false
        if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("data:image/")) return true
        if (!looksLikePathOrURL(value)) return false
        if (explicit) return true
        return imageExt.containsMatchIn(value) || fileExt.containsMatchIn(value)
    }

    private fun isQuote(c: Char) = c == '"' || c == '\'' || c == '`'

    /** Strip up to 3 layers of matching quotes, trailing `` ` ``/`*`, trailing `),.;`. */
    fun normalizeValue(value: String): String {
        var t = value.trim()
        repeat(3) {
            if (t.length < 2 || !isQuote(t.first()) || t.first() != t.last()) return@repeat
            t = t.substring(1, t.length - 1).trim()
        }
        t = t.replaceFirst(Regex("""[`*]+$"""), "")
        return t.replaceFirst(Regex("""[),.;]+$"""), "")
    }

    /** `#media:<encoded path>` → the path. */
    fun mediaPathFromHref(href: String): String? =
        if (href.startsWith("#media:")) percentDecode(href.removePrefix("#media:")) else null

    /** `sandbox:/mnt/data/x.png` (a ChatGPT-style download link) → the path; null when it isn't a safe one. */
    fun sandboxPath(value: String): String? {
        if (!value.take(8).equals("sandbox:", ignoreCase = true) || value.toByteArray().size > 4096) return null
        var raw = value.drop(8)
        if (raw.startsWith("///")) raw = raw.drop(2)
        if (!raw.startsWith("/") || raw.startsWith("//") || raw.contains('?') || raw.contains('#') || raw.lowercase().contains("%2f")) return null
        val path = percentDecode(raw) ?: return null
        if (path.contains('\\') || path.contains(':') || path.any { it.isISOControl() }) return null
        val parts = path.drop(1).split("/")
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return path
    }

    private fun decodeMediaHref(value: String): String {
        val destination = mediaPathFromHref(value) ?: value
        if (destination.take(8).equals("sandbox:", ignoreCase = true)) return sandboxPath(destination) ?: ""
        return destination
    }

    private fun unquoteMediaValue(value: String): String {
        val t = value.trim()
        if (t.length >= 2 && isQuote(t.first()) && t.first() == t.last()) return t.substring(1, t.length - 1)
        return t.replaceFirst(Regex("""[`"'*_]{1,3}$"""), "")
    }

    private fun isPlausibleMediaPath(value: String) = value.contains('/') || value.contains('\\') || Regex("""\.[^.]""").containsMatchIn(value)

    /** Raw `MEDIA:` values in [text], quotes intact; bare captures shed trailing sentence punctuation. */
    fun mediaTagValues(text: String): List<String> = mediaTag.findAll(text).mapNotNull { m ->
        val value = m.groupValues[1]
        var path = value.trim()
        if (path.length >= 2 && isQuote(path.first()) && path.first() == path.last()) path = path.substring(1, path.length - 1)
        else if (path.endsWith("`") || path.endsWith("\"")) path = path.dropLast(1)
        var end = path.length
        while (end > 0 && path[end - 1] in ".,;:!?") {
            if (!isPlausibleMediaPath(path.substring(0, end - 1))) break
            end--
        }
        val punctuation = path.length - end
        if (!isPlausibleMediaPath(path.substring(0, end))) null
        else if (punctuation > 0) value.dropLast(punctuation) else value
    }.toList()

    /** The desktop app's inline page (`::preview{file="…"}`): its file. */
    fun previewPath(line: String): String? {
        if (!line.contains("::preview{")) return null
        val attrs = previewDirective.find(line)?.groupValues?.get(1) ?: return null
        val f = previewFile.find(attrs) ?: return null
        for (i in 1..3) {
            val g = f.groups[i] ?: continue
            val path = g.value.trim()
            return if (isPlausibleMediaPath(path)) path else null
        }
        return null
    }

    // ---- Phone fixes (src/artifact-collect.ts) ------------------------------------------------------------------

    private val pathWord = Regex("""^(?:[a-z][a-z0-9+.-]*://|/|~[\\/]|\.\.?[\\/]|data:)""", CI)
    private val hosted = Regex("""^//(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,}(?::\d+)?/""", CI)
    private val windowsPathStart = Regex("""^(?:[A-Za-z]:[\\/]|\\\\)""")

    /** One value per artifact: splits literal "\n"/"\r"/"\t" and real line breaks, and whitespace only when every word is a path. */
    fun splitArtifactValue(value: String): List<String> {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (Regex("^data:", CI).containsMatchIn(trimmed)) return listOf(trimmed)
        val lines = if (windowsPathStart.containsMatchIn(trimmed)) listOf(trimmed)
        else trimmed.replace(Regex("""\\[nrt]|[\r\n]+"""), "\u0000").split("\u0000")
        val out = ArrayList<String>()
        for (line in lines) {
            val text = line.trim()
            if (text.isEmpty()) continue
            val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size > 1 && words.all { pathWord.containsMatchIn(it) }) out += words else out += text
        }
        return out
    }

    /** "//host.tld/…" is a web URL without its scheme. */
    fun hostedArtifactURL(value: String) = if (hosted.containsMatchIn(value)) "https:$value" else value

    /** A path the gateway resolves against the session's working directory. */
    fun relativeArtifactPath(value: String) =
        !windowsPathStart.containsMatchIn(value) && !Regex("""^(?:[a-z][a-z0-9+.-]*:|/|~)""", CI).containsMatchIn(value)

    fun artifactCandidates(value: String, session: ArtifactSessionRow): List<String> {
        val noCwd = session.lacksCwd
        return splitArtifactValue(value).map(::hostedArtifactURL).filter { !(noCwd && relativeArtifactPath(it)) }
    }

    /** A link to a file keeps the file's own name ("CHANGELOG.md"); "" when the URL does not end in one. */
    fun urlFileLabel(href: String): String {
        val url = web(href) ?: return ""
        val name = decodedPath(url).split('/').lastOrNull { it.isNotEmpty() } ?: ""
        return if (Regex("""^[^\\/]+\.[A-Za-z][A-Za-z0-9]{0,7}$""").matches(name)) name else ""
    }

    private val ccTLDs: Set<String> = ("ac ad ae af ag ai al am ao aq ar as at au aw ax az ba bb bd be bf bg bh bi bj bm bn bo bq br bs bt bw by bz " +
        "ca cc cd cf cg ch ci ck cl cm cn co cr cu cv cw cx cy cz de dj dk dm do dz ec ee eg er es et eu fi fj fk fm fo fr ga gb gd ge gf gg " +
        "gh gi gl gm gn gp gq gr gs gt gu gw gy hk hm hn hr ht hu id ie il im in io iq ir is it je jm jo jp ke kg kh ki km kn kp kr kw ky kz " +
        "la lb lc li lk lr ls lt lu lv ly ma mc md me mg mh mk ml mm mn mo mp mq mr ms mt mu mv mw mx my mz na nc ne nf ng ni nl no np nr nu " +
        "nz om pa pe pf pg ph pk pl pm pn pr ps pt pw py qa re ro rs ru rw sa sb sc sd se sg sh si sk sl sm sn so sr ss st su sv sx sy sz tc " +
        "td tf tg th tj tk tl tm tn to tr tt tv tw tz ua ug uk us uy uz va vc ve vg vi vn vu wf ws ye yt za zm zw ai").split(" ").toSet()

    /** "..." inside a URL elides it, except a git compare range inside one path segment. */
    private fun elided(raw: String): Boolean {
        if (!raw.contains("...")) return false
        val parts = Regex("""^([a-z][a-z0-9+.-]*://[^/?#]*)([^?#]*)(.*)$""", CI).find(raw) ?: return true
        val (origin, path, rest) = parts.destructured
        if (origin.contains("...") || rest.contains("...")) return true
        return path.split("/").any { seg -> seg.contains("...") && !Regex("""^[\w.-]*\w\.{3}\w[\w.-]*$""").matches(seg) }
    }

    /** A URL the transcript cut off ("https://example.co…"). [next] is the character after the match. */
    fun urlCutOff(raw: String, next: String = ""): Boolean {
        if (Regex("""\.{2,}$|…""").containsMatchIn(raw) || next == "…" || elided(raw)) return true
        val stripped = raw.replaceFirst(Regex("""[.,;:!?*_~`…]+$"""), "")
        val hostPart = Regex("""^[a-z][a-z0-9+.-]*://([^/?#]*)""", CI).find(stripped)?.groupValues?.get(1)?.substringAfterLast('@')
            ?: return true
        val host = if (hostPart.startsWith("[")) hostPart else hostPart.substringBefore(':')
        if (host.isEmpty() || web(stripped) == null) return true
        if (!host.contains('.') || Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""").matches(host) || host.startsWith("[")) return false
        val tld = host.split('.').last()
        if (tld.lowercase().startsWith("xn--")) return false
        if (!Regex("^[a-z]+$", CI).matches(tld) || tld.length < 2) return true
        return tld.length == 2 && tld.lowercase() !in ccTLDs
    }

    // ---- Labels ---------------------------------------------------------------------------------------------------

    private fun cleanSlug(segment: String): String {
        val decoded = percentDecode(segment) ?: return ""
        var s = decoded.replaceFirst(Regex("""\.a\d+\..*$""", CI), "")
        s = s.replaceFirst(Regex("""\.(?:html?|php|aspx?)$""", CI), "")
        s = s.replaceFirst(Regex("""(?:[-_.](?:[a-z]{1,3}\d{2,}|i\d{2,}))+$""", CI), "")
        s = s.replace(Regex("[_-]+"), " ")
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    fun hostPathLabel(value: String): String {
        val url = web(value) ?: return value
        val shortHost = url.host.removePrefix("www.")
        var path = decodedPath(url)
        if (path == "/") path = ""
        if (path.endsWith("/")) path = path.dropLast(1)
        return shortHost + path
    }

    /** A link's title from its slug ("…/getting-started" → "Getting Started"), else host + path. */
    fun urlSlugTitleLabel(value: String): String {
        val url = web(value) ?: return value
        for (segment in url.encodedPath.split('/').filter { it.isNotEmpty() }.reversed()) {
            val cleaned = cleanSlug(segment)
            if (cleaned.isEmpty() || !Regex("[a-z]", CI).containsMatchIn(cleaned)) continue
            if (Regex("""^(?:[a-z]{1,3}\d+|\d+)$""", CI).matches(cleaned.replace(" ", ""))) continue
            val identifier = cleaned.any { it.isDigit() } || cleaned.any { it.isUpperCase() } || cleaned.contains('.')
            val label = if (identifier && !cleaned.contains(' ')) cleaned
            else Regex("""\b[a-z]""").replace(cleaned) { it.value.uppercase() }
            if (label.length >= 4) return label
        }
        return hostPathLabel(value)
    }

    fun label(value: String, kind: ArtifactKind): String {
        if (value.startsWith("data:")) return "Image"
        if (kind == ArtifactKind.LINK) return urlFileLabel(value).ifEmpty { urlSlugTitleLabel(value) }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            urlFileLabel(value).takeIf { it.isNotEmpty() }?.let { return it }
            return web(value)?.let { decodedPath(it).split('/').lastOrNull { s -> s.isNotEmpty() } } ?: value
        }
        var path = value
        if (path.startsWith("file://")) path = percentDecode(path.drop(7)) ?: path
        return path.split('/', '\\').lastOrNull { it.isNotEmpty() } ?: value
    }

    fun kind(value: String): ArtifactKind = when {
        value.startsWith("data:image/") || imageExt.containsMatchIn(value) -> ArtifactKind.IMAGE
        isArtifactFilePath(value) -> ArtifactKind.FILE
        else -> ArtifactKind.LINK
    }

    /** http/https/data as is; file paths → a `file://` URL string (only used to tell artifacts apart). */
    fun href(value: String): String = when {
        value.startsWith("http://") || value.startsWith("https://") || value.startsWith("data:") || value.startsWith("file://") -> value
        value.startsWith("/") || isWindowsPath(value) ->
            "file://" + value.replace("%", "%25").replace("#", "%23").replace("?", "%3F")
        else -> value
    }

    // ---- Messages ---------------------------------------------------------------------------------------------------

    fun messageText(message: JsonObject): String {
        for (key in listOf("content", "text", "context")) {
            val v = message[key] as? JsonPrimitive ?: continue
            if (v is JsonNull || !v.isString) continue
            if (v.content.isNotBlank()) return v.content
        }
        return ""
    }

    private fun normalizeTimestamp(value: Double?): Double? {
        if (value == null || !value.isFinite() || value <= 0) return null
        return if (value < 10_000_000_000.0) value * 1000 else value
    }

    private fun untrustedToolPayload(value: String): String? {
        val trimmed = value.trim()
        val open = Regex("""^<untrusted_tool_result\b[^>]*>\s*""").find(trimmed)?.value ?: return null
        val close = trimmed.lastIndexOf("</untrusted_tool_result>")
        if (close < 0 || close <= open.length) return null
        val wrapped = trimmed.substring(open.length, close).trim()
        val blank = wrapped.indexOf("\n\n")
        return if (blank >= 0) wrapped.substring(blank + 2).trim() else wrapped
    }

    private fun parseToolPayloads(text: String): List<JsonElement> = listOfNotNull(text, untrustedToolPayload(text)).mapNotNull { c ->
        if (c.isBlank()) null else runCatching { kotlinx.serialization.json.Json.parseToJsonElement(c) }.getOrNull()?.takeIf { it !is JsonNull && it !is JsonPrimitive }
    }

    private fun structuredPayload(message: JsonObject): JsonElement? = when (val content = message["content"]) {
        is JsonObject -> if (content.bool("_multimodal") == true) content["meta"]?.takeIf { it !is JsonNull } else content
        is JsonArray -> content
        else -> null
    }

    private fun collectStrings(value: JsonElement, keyPath: String, collector: (String, String) -> Unit) {
        when (value) {
            is JsonPrimitive -> if (value !is JsonNull && value.isString) collector(value.content, keyPath)
            is JsonArray -> value.forEachIndexed { i, e -> collectStrings(e, "$keyPath.$i", collector) }
            is JsonObject -> value.keys.sorted().forEach { k -> collectStrings(value[k]!!, if (keyPath.isEmpty()) k else "$keyPath.$k", collector) }
        }
    }

    private fun collectFromText(text: String, push: (String, Boolean) -> Unit) {
        mediaTagValues(text).forEach { push(unquoteMediaValue(it), true) }
        text.split("\n").forEach { line -> previewPath(line)?.let { push(it, true) } }
        markdownImage.findAll(text).forEach { push(it.groupValues[2], false) }
        markdownLink.findAll(text).forEach { m ->
            if (m.range.first > 0 && text[m.range.first - 1] == '!') return@forEach
            val value = decodeMediaHref(m.groupValues[2])
            if (looksLikeArtifact(value)) push(value, false)
        }
        urlRE.findAll(text).forEach { m ->
            val raw = m.value
            val end = m.range.last + 1
            val next = if (end < text.length) text.substring(end, end + 1) else ""
            if (urlCutOff(raw, next)) return@forEach
            val value = raw.replaceFirst(Regex("""[.,;:!?*_~`]+$"""), "")
            if (looksLikeArtifact(value)) push(value, false)
        }
        pathRE.findAll(text).forEach { push(it.groupValues[2], false) }
        windowsPathRE.findAll(text).forEach { push(it.groupValues[2], false) }
    }

    /** The values in what a shell printed that are on the machine: every web address (and inline picture) dropped. */
    fun localValues(raw: String): List<String> =
        splitArtifactValue(normalizeValue(decodeMediaHref(raw))).map { hostedArtifactURL(normalizeValue(it)) }
            .filter { !Regex("^(?:https?:|data:)", CI).containsMatchIn(it) }

    // ---- Junk -------------------------------------------------------------------------------------------------------

    private class JunkRule(val hosts: List<String> = emptyList(), val path: Regex? = null, val keep: Regex? = null)

    private val junkRules = listOf(
        JunkRule(
            hosts = listOf("tiktok.com", "instagram.com", "facebook.com", "linkedin.com", "x.com", "twitter.com", "youtube.com"),
            keep = Regex("""^/(?:(?:[^/]+/)+status/\d|(?:p|reels?|tv|shorts|live|embed)/[^/?]+|watch/?\?(?:[^#]*&)?v=|playlist\?|@[^/]+/video/\d|(?:[^/]+/)?(?:posts|videos)/[^/?]+|feed/update/|pulse/|events/\d|jobs/view/|photo|permalink|story\.php|groups/[^/]+/(?:posts|permalink)/|adsmanager/|business/|ads/manager/)"""),
        ),
        JunkRule(path = Regex("""unsubscribe|\bunsub\b|opt[-_]?out|(?:e-?mail|subscription)s?[-_]?(?:preferences?|prefs|cent(?:er|re))|manage[-_]?(?:subscriptions?|preferences|prefs)|preference[-_]?cent(?:er|re)""")),
        JunkRule(
            hosts = listOf(
                "list-manage.com", "mailchi.mp", "mcusercontent.com", "campaign-archive.com", "mail.beehiiv.com", "media.beehiiv.com",
                "sendgrid.net", "klclick.com", "klclick1.com", "klclick2.com", "klclick3.com", "trk.klaviyo.com", "ctrk.klaviyo.com",
                "klaviyomail.com", "hubspotlinks.com", "hubspotemail.net", "track.hubspot.com", "mandrillapp.com", "mailgun.org",
                "mailgun.net", "sparkmailapp.com", "cdninstagram.com", "fbcdn.net",
            ),
        ),
        JunkRule(hosts = listOf("googleusercontent.com"), path = Regex("""^/(?:meips|proxy)/""")),
        JunkRule(path = Regex("""(?:^|/)(?:opens?|pixel|beacon)(?:\.[a-z]{2,4})?(?:/|\?|$)|(?:^|/)(?:track|trk|tracking)(?:/(?:open|click)|\.(?:gif|png|php|aspx?))|(?:^|/)ls/click|(?:^|[/_-])(?:1x1|spacer|transparent|blank)\.(?:gif|png)(?:\?|$)|/1x1(?:/|\?|$)""")),
    )

    /** An address that is mail plumbing or a social profile, never something a bot made or the owner wants back. */
    fun isJunk(value: String): Boolean {
        if (!Regex("^https?://", CI).containsMatchIn(value)) return false
        val url = web(value) ?: return false
        val host = url.host.lowercase().removePrefix("www.")
        val rest = decodedPath(url).lowercase() + (url.encodedQuery?.let { "?" + it.lowercase() } ?: "")
        return junkRules.any { rule ->
            (rule.hosts.isEmpty() || rule.hosts.any { host == it || host.endsWith(".$it") }) &&
                (rule.path?.containsMatchIn(rest) ?: true) && !(rule.keep?.containsMatchIn(rest) ?: false)
        }
    }

    private val botStateFolder = Regex("""(?:^|/)\.hermes/(?:[^/]+/)*?(?:state|[^/]+_state)/""", CI)
    fun isBotStateFile(value: String) = isArtifactFilePath(value) && botStateFolder.containsMatchIn(value.replace("\\", "/"))

    private val workingPicture = Regex("""(?:^|/)\.hermes/(?:[^/]+/)*?cache/(?:images|screenshots)/|/\.config/browser-harness/tmp/|(?:^|/)(?:computer_use|browser_screenshot)_[0-9a-f]+\.(?:png|jpe?g|webp)$""", CI)
    fun isWorkingPicture(value: String) = isArtifactFilePath(value) && workingPicture.containsMatchIn(value.replace("\\", "/"))

    private val savedEmailPart = Regex("""(?:^|/)[^/]*email[_-]?evidence[^/]*/|(?:^|/)[^/]*(?:mail|icloud|inbox|outlook|mime|eml)[^/]*/(?:[^/]+/)*part-\d+(?:\.\d+)*\.(?:png|jpe?g|gif|webp|bmp|svg)$|(?:^|/)image0\d\d\.(?:png|jpe?g|gif)$""", CI)
    fun isSavedEmailPart(value: String) = savedEmailPart.containsMatchIn(pathForFiltering(value))

    private val webIcon = Regex("""(?:^|/)(?:favicon|apple-touch-icon|android-chrome|mstile|safari-pinned-tab)[^/]*\.(?:png|ico|svg|jpe?g|gif|webp)$|/weather/(?:[^/]+/)*(?:\d+x\d+|icons?)/|/onebox/weather/|/img/wn?/\d+[dn](?:@\dx)?\.png$|(?:^|/)wsymbols?\d*_|(?:^|/)weather[-_]?icons?/|/icons?/weather/""", CI)
    fun isWebIcon(value: String) = webIcon.containsMatchIn(pathForFiltering(value))

    /** "//cdn…/icon.png" (or its JSON-escaped `\/\/cdn…`) is a web address without its scheme, never a file. */
    fun isSchemelessWebAddress(value: String) = value.replace(Regex("""\\+/"""), "/").startsWith("//")

    private val compactionHead = Regex("""^\s*\[(?:CONTEXT COMPACTION|CONTEXT SUMMARY\]:|PRIOR CONTEXT\b)""")
    fun isCompactionSummary(message: JsonObject): Boolean =
        message.bool("_compressed_summary") == true || compactionHead.containsMatchIn(messageText(message).take(300))

    private val lookingTool = Regex("""^(?:computer_use|browser_[a-z_]+|vision_analyze)$""")

    private fun collectFromMessage(message: JsonObject, pushAny: (String, Boolean) -> Unit) {
        val role = message.str("role")
        val text = messageText(message)
        if (role == "assistant") {
            if (text.isNotEmpty()) collectFromText(text, pushAny)
            return
        }
        if (role != "tool") return
        val name = (message.str("tool_name") ?: message.str("name") ?: "").trim().lowercase()
        val producer = producerTool.containsMatchIn(name) || name.startsWith("bfl_flux3_")
        val terminal = name == "terminal"
        val looking = lookingTool.matches(name)
        val push: (String, Boolean) -> Unit = push@{ raw, explicit ->
            if (explicit && !terminal) { pushAny(raw, true); return@push }
            if (looking) return@push
            if (!terminal) { pushAny(raw, false); return@push }
            localValues(raw).filter { kind(it) != ArtifactKind.IMAGE }.forEach { pushAny(it, false) }
        }
        val payloads = parseToolPayloads(text).toMutableList()
        // A tool that failed made nothing.
        if (payloads.any { (it as? JsonObject)?.bool("success") == false }) return
        if (text.isNotEmpty() && (producer || terminal)) collectFromText(text, push)
        if (name == "browser_vision" && text.isNotEmpty()) screenshotPath.findAll(text).forEach { push(it.groupValues[1], false) }
        structuredPayload(message)?.let { payloads += it }
        for (parsed in payloads) {
            collectStrings(parsed, "tool_result") { value, keyPath ->
                val segments = keyPath.split('.').filter { it.isNotEmpty() && it.toIntOrNull() == null }
                val shellOutput = terminal && segments.any { shellOutputKey.matches(it) }
                val explicitKey = segments.any { strongKey.matches(it) || (producer && producerKey.matches(it)) }
                if (!shellOutput && !explicitKey) return@collectStrings
                if (shellOutput) {
                    if (value.isNotEmpty()) collectFromText(value, push)
                    return@collectStrings
                }
                mediaTagValues(value).forEach { push(unquoteMediaValue(it), true) }
                val normalized = normalizeValue(decodeMediaHref(value))
                if (normalized.isNotEmpty() && looksLikeArtifact(normalized)) push(normalized, false)
            }
        }
    }

    /** Artifacts in one page of a session's transcript, first occurrence per value (later ones counted as repeats). */
    fun collect(session: ArtifactSessionRow, messages: List<JsonObject>, now: Double = System.currentTimeMillis().toDouble()): List<ArtifactRecord> {
        val found = HashMap<String, Int>()
        val out = ArrayList<ArtifactRecord>()
        val title = session.displayTitle
        for (message in messages) {
            val role = message.str("role")
            if ((role != "assistant" && role != "tool") || isCompactionSummary(message)) continue
            collectFromMessage(message) { raw, explicit ->
                val normalized = normalizeValue(decodeMediaHref(raw))
                val parts = if (explicit) listOf(normalized) else splitArtifactValue(normalized).filter { !isSchemelessWebAddress(it) }
                for (candidate in parts.flatMap { artifactCandidates(it, session) }) {
                    val value = normalizeValue(candidate)
                    if (value.isEmpty() || !looksLikeArtifact(value, explicit) || isJunk(value)) continue
                    if (!explicit && (isBotStateFile(value) || isWorkingPicture(value) || isSavedEmailPart(value) || isWebIcon(value))) continue
                    val key = "${ArtifactRecord.sessionKey(session.profile, session.id)}:$value"
                    val index = found[key]
                    if (index != null) { out[index] = out[index].copy(repeats = out[index].repeats + 1); continue }
                    val kind = kind(value)
                    val stamp = normalizeTimestamp(message.double("timestamp")) ?: normalizeTimestamp(session.lastActive)
                        ?: normalizeTimestamp(session.startedAt) ?: now
                    found[key] = out.size
                    out += ArtifactRecord(
                        id = key, kind = kind, value = value, href = href(value), label = label(value, kind),
                        sessionId = session.id, profile = session.profile, sessionTitle = title, timestamp = stamp,
                    )
                }
            }
        }
        return out
    }

    /**
     * Across sessions, one per [profile, kind, value, href], newest first: a file at a full path, or a link, is one row
     * (the newest chat's, counting every mention); a relative path stays one per chat. The same record arriving twice
     * counts once, with the larger count.
     */
    fun unique(items: List<ArtifactRecord>): List<ArtifactRecord> {
        val seen = HashMap<String, Int>()
        val counts = ArrayList<HashMap<String, Int>>()
        val out = ArrayList<ArtifactRecord>()
        for (item in items.sortedByDescending { it.timestamp }) {
            val chat = if (relativeArtifactPath(item.value)) item.sessionId else ""
            val key = "${item.profile ?: ""}\u001F$chat\u001F${item.kind}\u001F${item.value}\u001F${item.href}"
            val index = seen[key]
            if (index != null) {
                counts[index][item.id] = maxOf(counts[index][item.id] ?: 0, item.repeats)
                out[index] = out[index].copy(repeats = counts[index].values.sum())
                continue
            }
            seen[key] = out.size
            counts += hashMapOf(item.id to item.repeats)
            out += item
        }
        return out
    }

    /** The messages of one transcript page answer (`{"messages":[…],"pagination":{…}}` or a bare list). */
    fun pageMessages(page: JsonElement): List<JsonObject> =
        ((page as? JsonObject)?.get("messages") as? JsonArray ?: page as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    /** The next page's offset, or null when this page was the last (short, empty, or no `pagination`). */
    fun nextOffset(page: JsonElement, offset: Int): Int? {
        val messages = pageMessages(page)
        val limit = ((page as? JsonObject)?.get("pagination") as? JsonObject)?.get("limit").pgString()?.toIntOrNull() ?: return null
        return if (messages.isNotEmpty() && messages.size >= limit) offset + messages.size else null
    }
}

class ArtifactLoadException(message: String) : Exception(message)
