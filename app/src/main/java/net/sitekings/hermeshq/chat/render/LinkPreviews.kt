package net.sitekings.hermeshq.chat.render

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * Link titles and site icons: reading the markup (upstream `HermesKit/Net/LinkPreviewParsing`). Only a site's own
 * title and marks are used, never a third-party icon service.
 */
object LinkPreviewParsing {
    const val TITLE_MAX = 240
    const val HTML_LIMIT = 256 * 1024
    const val IMAGE_LIMIT = 64 * 1024

    private val unusableTitle = Regex("""\b(access denied|attention required|captcha|error|forbidden|just a moment|request blocked|too many requests|sign[ -]?in|log[ -]?in)\b""", RegexOption.IGNORE_CASE)
    private val signInArrival = Regex("""^accounts\.google\.com$|/ServiceLogin\b|/signin\b|/login\b|/o/oauth2/""", RegexOption.IGNORE_CASE)
    private val entity = Regex("""&(#x[0-9a-f]+|#\d+|[a-z]+);""", RegexOption.IGNORE_CASE)
    private val titleTag = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val metaTag = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val linkTag = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val baseTag = Regex("""<base\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val anyTag = Regex("""<[^>]*>""")
    private val spaces = Regex("""\s+""")
    private val iconRel = Regex("""\b(icon|apple-touch-icon|apple-touch-icon-precomposed|mask-icon|fluid-icon)\b""")
    private val titleKey = Regex("""^(og:title|twitter:title)$""", RegexOption.IGNORE_CASE)
    /** Characters that reorder or hide text: never in a title. */
    private val bidi = Regex("[\u202A-\u202E\u2066-\u2069\u200B-\u200F\uFEFF]")
    private val entities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–",
        "mdash" to "—", "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "middot" to "·", "bull" to "•")

    fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        return entity.replace(text) { m ->
            val name = m.groupValues[1]
            if (name.startsWith("#")) {
                val digits = name.drop(1)
                val code = if (digits.startsWith("x") || digits.startsWith("X")) digits.drop(1).toIntOrNull(16) else digits.toIntOrNull()
                if (code != null && code in 1..0x10FFFF && code !in 0xD800..0xDFFF) String(Character.toChars(code)) else m.value
            } else entities[name.lowercase()] ?: m.value
        }
    }

    fun attribute(tag: String, name: String): String {
        val p = Regex("\\b" + Regex.escape(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))", RegexOption.IGNORE_CASE)
        val g = p.find(tag)?.groups ?: return ""
        return listOf(g[2], g[3], g[4]).firstNotNullOfOrNull { it?.value?.takeIf(String::isNotEmpty) } ?: ""
    }

    /** The page's own title, or its Open Graph title when `<title>` is empty. "" for error and sign-in pages. */
    fun titleFromHtml(html: String): String {
        val head = html.take(HTML_LIMIT)
        var title = titleTag.find(head)?.groupValues?.get(1) ?: ""
        if (title.isBlank()) {
            for (m in metaTag.findAll(head)) {
                val tag = m.value
                val key = attribute(tag, "property").ifEmpty { attribute(tag, "name") }
                if (titleKey.matches(key)) { title = attribute(tag, "content"); break }
            }
        }
        var clean = decodeEntities(anyTag.replace(title, ""))
        clean = bidi.replace(clean, "")
        clean = spaces.replace(clean, " ").trim().take(TITLE_MAX)
        return if (clean.isNotEmpty() && !unusableTitle.containsMatchIn(clean)) clean else ""
    }

    /** The final address is a sign-in page: its title is not the document's. */
    fun isSignInArrival(host: String, path: String): Boolean = signInArrival.containsMatchIn(host) || signInArrival.containsMatchIn(path)

    private fun absolute(href: String, base: String): String {
        val clean = decodeEntities(href.trim())
        if (clean.isEmpty()) return ""
        val url = base.toHttpUrlOrNull()?.resolve(clean) ?: return ""
        return if (url.scheme == "https") url.toString() else ""
    }

    /** Declared icons ranked (scalable, then larger), then the well-known paths; the top five, https only. */
    fun iconCandidates(html: String, pageUrl: String): List<String> {
        val declaredBase = absolute(attribute(baseTag.find(html)?.value ?: "", "href"), pageUrl)
        val base = declaredBase.ifEmpty { pageUrl }
        val scored = ArrayList<Pair<String, Int>>()
        for (m in linkTag.findAll(html)) {
            val tag = m.value
            val rel = attribute(tag, "rel").lowercase()
            if (!iconRel.containsMatchIn(rel)) continue
            val url = absolute(attribute(tag, "href"), base)
            if (url.isEmpty()) continue
            val type = attribute(tag, "type").lowercase()
            val sizes = attribute(tag, "sizes").lowercase()
            val declared = sizes.split(Regex("\\s+")).filter { it.isNotEmpty() }
                .maxOfOrNull { t -> if (t == "any") 512 else t.substringBefore('x').toIntOrNull() ?: 0 } ?: 0
            val score = if (type.contains("svg") || rel.contains("mask-icon")) 1024
                else if (declared > 0) minOf(declared, 512) else if (rel.contains("apple-touch-icon")) 180 else 96
            scored += url to score
        }
        pageUrl.toHttpUrlOrNull()?.takeIf { it.scheme == "https" }?.let { page ->
            val origin = "https://${page.host}" + if (page.port != 443) ":${page.port}" else ""
            scored += "$origin/apple-touch-icon.png" to 50
            scored += "$origin/favicon.ico" to 48
            scored += "$origin/favicon.png" to 47
        }
        val best = LinkedHashMap<String, Int>()
        for ((u, s) in scored) best[u] = maxOf(best[u] ?: 0, s)
        return best.entries.withIndex().sortedWith { a, b ->
            if (a.value.value != b.value.value) b.value.value.compareTo(a.value.value) else a.index.compareTo(b.index)
        }.map { it.value.key }.take(5)
    }

    /** Magic bytes decide, never the server's header. "" for anything that is not a picture (or is under 48 bytes). */
    fun imageMime(bytes: ByteArray, declared: String = ""): String {
        if (bytes.size < 48) return ""
        fun at(offset: Int, sig: IntArray) = sig.indices.all { offset + it < bytes.size && (bytes[offset + it].toInt() and 0xFF) == sig[it] }
        if (at(0, intArrayOf(0x89, 0x50, 0x4E, 0x47))) return "image/png"
        if (at(0, intArrayOf(0xFF, 0xD8, 0xFF))) return "image/jpeg"
        if (at(0, intArrayOf(0x47, 0x49, 0x46, 0x38))) return "image/gif"
        if (at(0, intArrayOf(0x00, 0x00, 0x01, 0x00))) return "image/x-icon"
        if (at(0, intArrayOf(0x52, 0x49, 0x46, 0x46)) && at(8, intArrayOf(0x57, 0x45, 0x42, 0x50))) return "image/webp"
        val head = String(bytes, 0, minOf(1024, bytes.size), Charsets.UTF_8).lowercase()
        return if (head.contains("<svg") || (declared.lowercase().contains("svg") && head.contains("<"))) "image/svg+xml" else ""
    }

    /** The page's text: the header's charset, then `<meta charset>`, then UTF-8. */
    fun decode(data: ByteArray, contentType: String): String {
        val sniff = String(data, 0, minOf(2048, data.size), Charsets.UTF_8)
        val declared = Regex("""charset=([\w-]+)""", RegexOption.IGNORE_CASE).find(contentType)?.groupValues?.get(1)
            ?: Regex("""<meta[^>]+charset=["']?([\w-]+)""", RegexOption.IGNORE_CASE).find(sniff)?.groupValues?.get(1) ?: "utf-8"
        val cs = runCatching { Charset.forName(declared) }.getOrDefault(Charsets.UTF_8)
        return String(data, cs)
    }

    /**
     * A bare address's text: its host (without "www.", with a port that isn't the default) and path, "…" standing for
     * a query or fragment it leaves out; or the page's title with that host once the title is known.
     */
    fun bareLinkLabel(title: String?, target: String): String {
        val fetched = title?.trim().orEmpty()
        val url = target.toHttpUrlOrNull()
        if (url == null || url.host.isEmpty()) return fetched.ifEmpty { target }
        fun bare(h: String) = if (h.lowercase().startsWith("www.")) h.drop(4) else h
        val explicitPort = Regex("""^[a-z]+://[^/]*:(\d+)""", RegexOption.IGNORE_CASE).find(target)?.groupValues?.get(1)
        val host = bare(url.host) + (explicitPort?.let { ":$it" } ?: "")
        if (fetched.isNotEmpty()) return if (fetched.lowercase().contains(bare(url.host).lowercase())) fetched else "$fetched · $host"
        var path = url.encodedPath.let { runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
        if (path == "/") path = ""
        if (path.endsWith("/")) path = path.dropLast(1)
        val more = !url.encodedQuery.isNullOrEmpty() || !url.encodedFragment.isNullOrEmpty() || target.contains('?') || target.contains('#')
        return host + path + if (more) "…" else ""
    }

    /** The host a chip names: without "www.". */
    fun displayHost(target: String): String {
        val host = target.toHttpUrlOrNull()?.host ?: return ""
        return if (host.lowercase().startsWith("www.")) host.drop(4) else host
    }

    /** The paragraph is one bare https address and nothing else (`[text](url)` is not bare). */
    fun loneWebAddress(paragraph: String): String? {
        val text = paragraph.trim()
        if (!text.startsWith("https://") || text.length > 2048 || text.any { it.isWhitespace() }) return null
        val url = text.toHttpUrlOrNull() ?: return null
        return text.takeIf { url.host.contains('.') }
    }
}

/**
 * Which hosts an address found in a reply may be read from (upstream `PublicHostPolicy`): a reply can be written by a
 * prompt injection, so a preview comes only from the public internet over https, never the phone's network, the
 * gateway's tailnet, loopback, or a name that resolves to one.
 */
object PublicHosts {
    fun publicHttps(raw: String): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443) return false
        var host = url.host.lowercase()
        if (host.contains(':')) return false
        while (host.endsWith(".")) host = host.dropLast(1)
        if (!host.contains('.') || host.startsWith(".") || host.contains("..")) return false
        if (listOf(".local", ".localhost", ".internal", ".lan", ".home.arpa", ".ts.net").any { host.endsWith(it) }) return false
        val labels = host.split('.')
        if (!Regex("^(0x[0-9a-f]*|[0-9]+)$").matches(labels.last())) return true
        val octets = labels.mapNotNull { l -> if (l.length <= 3 && !(l.length > 1 && l.startsWith("0"))) l.toIntOrNull()?.takeIf { it in 0..255 } else null }
        return labels.size == 4 && octets.size == 4 && publicAddress(octets.map { it.toByte() }.toByteArray())
    }

    /** A globally routable address (4 or 16 bytes). */
    fun publicAddress(bytes: ByteArray): Boolean {
        val b = bytes.map { it.toInt() and 0xFF }
        if (b.size == 4) {
            val (a, x, c) = Triple(b[0], b[1], b[2])
            return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && x in 64..127) || (a == 169 && x == 254) ||
                (a == 172 && x in 16..31) || (a == 192 && x == 168) || (a == 192 && x == 0 && (c == 0 || c == 2)) ||
                (a == 198 && x in 18..19) || (a == 198 && x == 51 && c == 100) || (a == 203 && x == 0 && c == 113))
        }
        if (b.size != 16) return false
        val v4 = bytes.copyOfRange(12, 16)
        if (b.subList(0, 10).all { it == 0 } && ((b[10] == 0xff && b[11] == 0xff) || (b[10] == 0 && b[11] == 0))) {
            return (b[10] == 0xff || b[12] != 0) && publicAddress(v4)
        }
        if (b.subList(0, 12) == listOf(0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0)) return publicAddress(v4)
        if (b.subList(0, 6) == listOf(0x00, 0x64, 0xff, 0x9b, 0x00, 0x01)) return false
        if (b.subList(0, 4) == listOf(0x20, 0x01, 0x00, 0x00)) return false
        if (b[0] == 0x20 && b[1] == 0x02) return publicAddress(bytes.copyOfRange(2, 6))
        val (x, y) = b[0] to b[1]
        return !((x and 0xfe) == 0xfc || (x == 0xfe && (y and 0x80) == 0x80) || x == 0xff ||
            (x == 0x20 && y == 0x01 && b[2] == 0x0d && b[3] == 0xb8) || (x == 0x01 && y == 0 && b.subList(2, 8).all { it == 0 }))
    }

    /** DNS that answers only public addresses: a name resolving to a private one is refused on every connection. */
    val dns: Dns = object : Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            if (all.isEmpty() || all.any { !publicAddress(it.address) }) throw UnknownHostException("not a public host")
            return all
        }
    }
}

/** A link's title and its site's icon (bytes of a PNG, JPEG, GIF, ICO or WebP). */
data class LinkPreview(val title: String, val icon: ByteArray?) {
    override fun equals(other: Any?) = other is LinkPreview && other.title == title && other.icon.contentEquals(icon)
    override fun hashCode() = title.hashCode() * 31 + (icon?.contentHashCode() ?: 0)
}

/**
 * The phone's own bounded, cookieless https read for link chips (upstream `LinkPreviews` / `LinkPreviewFetcher`):
 * no cookies, no cache, 5 s timeouts, public hosts only (checked on every redirect and by DNS), three reads at a time,
 * a page read up to 256 KB and an icon up to 64 KB. Refusals are remembered for the run; a network failure is asked
 * again a minute later.
 */
object LinkPreviews {
    private const val MAX_PAGES = 64
    private const val MAX_ICONS = 128
    private const val MAX_FAILED = 512
    private const val MAX_REDIRECTS = 5
    private const val RETRY_AFTER_MS = 60_000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES).cache(null).dns(PublicHosts.dns)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS)
            .build()
    }
    private val gate = Semaphore(3)
    private val lock = Any()
    private val pages = LinkedHashMap<String, LinkPreview>(16, 0.75f, true)
    private val failed = HashSet<String>()
    private val cooling = HashMap<String, Long>()
    private val flights = HashMap<String, CompletableDeferred<LinkPreview?>>()
    private val icons = LinkedHashMap<String, ByteArray?>(16, 0.75f, true)

    /** Tests and screenshots: answers by address instead of the network (null value = a page that can't be read). */
    @Volatile var stub: Map<String, LinkPreview?>? = null

    fun known(url: String): LinkPreview? = synchronized(lock) { pages[url] }

    private class Transient : IOException()
    private class Fetched(val url: String, val type: String, val data: ByteArray)

    suspend fun preview(raw: String): LinkPreview? {
        stub?.let { return it[raw] }
        var waitFor: CompletableDeferred<LinkPreview?>? = null
        val mine = CompletableDeferred<LinkPreview?>()
        synchronized(lock) {
            pages[raw]?.let { return it }
            if (raw in failed) return null
            val flight = flights[raw]
            if (flight != null) {
                waitFor = flight
            } else {
                cooling[raw]?.let { until -> if (System.currentTimeMillis() < until) return null else cooling.remove(raw) }
                if (!PublicHosts.publicHttps(raw)) { remember(raw); return null }
                flights[raw] = mine
            }
        }
        waitFor?.let { return it.await() }
        val outcome = runCatching { gate.withPermit { load(raw) } }
        val result = outcome.getOrNull()
        synchronized(lock) {
            flights.remove(raw)
            when {
                result != null -> { pages[raw] = result; while (pages.size > MAX_PAGES) pages.remove(pages.keys.first()) }
                outcome.exceptionOrNull() is Transient -> cooling[raw] = System.currentTimeMillis() + RETRY_AFTER_MS
                else -> remember(raw)
            }
        }
        mine.complete(result)
        return result
    }

    private fun remember(raw: String) {
        if (failed.size >= MAX_FAILED) failed.clear()
        failed += raw
    }

    private suspend fun load(raw: String): LinkPreview? {
        val page = fetch(raw, "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1", LinkPreviewParsing.HTML_LIMIT, truncates = true)
        val lower = page.type.lowercase()
        var title = ""
        var candidates = LinkPreviewParsing.iconCandidates("", page.url)
        val final = page.url.toHttpUrlOrNull()
        if (lower.contains("html") || lower.contains("xml")) {
            val html = LinkPreviewParsing.decode(page.data, page.type)
            title = if (final != null && LinkPreviewParsing.isSignInArrival(final.host, final.encodedPath)) "" else LinkPreviewParsing.titleFromHtml(html)
            candidates = LinkPreviewParsing.iconCandidates(html, page.url)
        }
        val icon = icon(final?.host ?: "", candidates)
        if (title.isEmpty() && icon == null) return null
        return LinkPreview(title, icon)
    }

    private suspend fun icon(host: String, candidates: List<String>): ByteArray? {
        val key = host.lowercase()
        synchronized(lock) { if (icons.containsKey(key)) return icons[key] }
        var found: ByteArray? = null
        for (c in candidates) {
            if (!PublicHosts.publicHttps(c)) continue
            val r = runCatching { fetch(c, "image/*", LinkPreviewParsing.IMAGE_LIMIT, truncates = false) }.getOrNull() ?: continue
            val mime = LinkPreviewParsing.imageMime(r.data, r.type)
            // No SVG rasteriser here: a scalable icon is skipped for the next candidate.
            if (mime.isEmpty() || mime == "image/svg+xml") continue
            found = r.data
            break
        }
        synchronized(lock) {
            icons[key] = found
            while (icons.size > MAX_ICONS) icons.remove(icons.keys.first())
        }
        return found
    }

    private suspend fun fetch(start: String, accept: String, limit: Int, truncates: Boolean): Fetched = withContext(Dispatchers.IO) {
        var url = start
        var hop = 0
        var fetched: Fetched? = null
        while (fetched == null) {
            if (!PublicHosts.publicHttps(url)) throw IOException("not a public https host")
            val request = Request.Builder().url(url).header("Accept", accept).build()
            val response = try {
                client.newCall(request).execute()
            } catch (e: UnknownHostException) {
                throw IOException("not resolvable", e)
            } catch (e: IOException) {
                throw Transient()
            }
            response.use { r ->
                if (r.isRedirect) {
                    val next = r.header("Location")?.let { r.request.url.resolve(it) }?.toString()
                    hop++
                    if (next == null || hop > MAX_REDIRECTS || !next.startsWith("https://")) throw IOException("redirect refused")
                    url = next
                } else {
                    if (!r.isSuccessful) throw IOException("status ${r.code}")
                    val body = r.body ?: throw IOException("no body")
                    if (!truncates && body.contentLength() > limit) throw IOException("too large")
                    val source = body.source()
                    val buf = okio.Buffer()
                    while (buf.size < limit + 1L) { if (source.read(buf, 8192) == -1L) break }
                    if (buf.size > limit && !truncates) throw IOException("too large")
                    fetched = Fetched(r.request.url.toString(), r.header("Content-Type") ?: "", buf.readByteArray(minOf(buf.size, limit.toLong())))
                }
            }
        }
        fetched!!
    }
}
