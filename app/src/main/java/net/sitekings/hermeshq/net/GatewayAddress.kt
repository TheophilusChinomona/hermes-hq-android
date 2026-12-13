package net.sitekings.hermeshq.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.NetworkInterface

/** Gateway address rules (spec 01 §2.1–2.4). */
object GatewayAddress {

    class Invalid(val code: String) : Exception(code)

    private val schemePrefix = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val probeShape = Regex("""^(https?://)?[^\s/]+\.[^\s/]+""", RegexOption.IGNORE_CASE)

    /** Typed text → a full URL: lowercased scheme, http only where cleartext is allowed. */
    fun normalizeTyped(input: String): String {
        val text = input.trim()
        schemePrefix.find(text)?.let { m ->
            return m.value.lowercase() + text.substring(m.value.length)
        }
        val host = hostOf(text)
        return (if (cleartextAllowed(host)) "http://" else "https://") + text
    }

    fun shouldProbe(text: String): Boolean = probeShape.containsMatchIn(text.trim())

    private fun hostOf(text: String): String {
        if (text.startsWith("[")) return text.substringBefore("]").removePrefix("[")
        return text.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
    }

    /** Validates and returns the stored form (`scheme://authority/path`, trailing slashes trimmed). */
    fun validated(url: String): String {
        val text = url.trim()
        val m = Regex("^(https?)://", RegexOption.IGNORE_CASE).find(text) ?: throw Invalid("invalid-url")
        val parsed = text.toHttpUrlOrNull() ?: throw Invalid("invalid-url")
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) throw Invalid("invalid-url")
        if (parsed.query != null || parsed.fragment != null || text.contains('?') || text.contains('#')) throw Invalid("invalid-url")
        if (parsed.host.isEmpty()) throw Invalid("invalid-url")
        if (parsed.scheme == "http" && !cleartextAllowed(parsed.host)) throw Invalid("insecure-url")
        val scheme = m.groupValues[1].lowercase()
        val afterScheme = text.substring(m.value.length)
        val authorityEnd = afterScheme.indexOf('/').let { if (it < 0) afterScheme.length else it }
        val authority = afterScheme.substring(0, authorityEnd).lowercase()
        val path = afterScheme.substring(authorityEnd).trimEnd('/')
        return "$scheme://$authority$path"
    }

    /** Hosts that may be reached over plain http: loopback, private ranges, tailnet, local names. */
    fun cleartextAllowed(rawHost: String): Boolean {
        val host = rawHost.lowercase().removePrefix("[").removeSuffix("]").removeSuffix(".")
        if (host.isEmpty()) return false
        if (host.contains(':')) {
            if (host == "::1") return true
            val first = host.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
            return (first and 0xffc0) == 0xfe80 || (first and 0xfe00) == 0xfc00
        }
        if (host.all { it.isDigit() || it == '.' }) {
            val o = host.split('.').map { it.toIntOrNull() ?: return false }
            if (o.size != 4 || o.any { it !in 0..255 }) return false
            return o[0] == 127 || o[0] == 10 || (o[0] == 172 && o[1] in 16..31) ||
                (o[0] == 192 && o[1] == 168) || (o[0] == 169 && o[1] == 254) ||
                (o[0] == 100 && (o[1] and 0xc0) == 64)
        }
        if (host == "localhost") return true
        return listOf(".local", ".ts.net", ".home.arpa", ".internal", ".lan").any { host.endsWith(it) }
    }

    /** `http://` to a tailnet-only address: refuse while Tailscale is off (spec 01 §2.4). */
    fun isTailnetOnly(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (u.scheme != "http") return false
        val host = u.host.lowercase()
        if (host.endsWith(".ts.net")) return true
        if (host.contains(':')) return host.startsWith("fd7a:115c:a1e0:")
        val o = host.split('.').mapNotNull { it.toIntOrNull() }
        return o.size == 4 && o[0] == 100 && (o[1] and 0xc0) == 64
    }

    fun tailscaleUp(): Boolean = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { nif ->
            nif.isUp && nif.inetAddresses.toList().any { a ->
                val b = a.address
                (b.size == 4 && (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64) ||
                    (b.size == 16 && (b[0].toInt() and 0xff) == 0xfd && (b[1].toInt() and 0xff) == 0x7a &&
                        (b[2].toInt() and 0xff) == 0x11 && (b[3].toInt() and 0xff) == 0x5c)
            }
        }
    }.getOrDefault(false)

    /**
     * `base + path` kept under the base (a reverse-proxy prefix stays in front); query values encode `+` as `%2B`.
     */
    fun endpoint(base: String, path: String, query: List<Pair<String, String>> = emptyList()): HttpUrl {
        require(path.startsWith("/") && !path.startsWith("//")) { "bad path" }
        require(path.none { it == '\\' || it.code < 0x20 }) { "bad path" }
        val b = base.toHttpUrlOrNull() ?: throw Invalid("invalid-url")
        val full = (base.trimEnd('/') + path).toHttpUrlOrNull() ?: throw Invalid("invalid-url")
        require(full.host == b.host && full.port == b.port) { "host changed" }
        val prefix = b.encodedPath.trimEnd('/')
        require(full.encodedPath.startsWith("$prefix/")) { "outside base" }
        val builder = full.newBuilder()
        query.forEach { (k, v) -> builder.addEncodedQueryParameter(encode(k), encode(v)) }
        return builder.build()
    }

    /** Strict encoding: keep only unreserved characters (spec 01 §5 step 5). */
    fun encode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    /** `ws(s)://…/api/ws?profile=<p>&ticket=<t>` (spec 01 §10.1). */
    fun socketUrl(base: String, profile: String, ticket: String): String {
        val u = endpoint(base, "/api/ws", listOf("profile" to profile, "ticket" to ticket)).toString()
        return when {
            u.startsWith("https://") -> "wss://" + u.removePrefix("https://")
            else -> "ws://" + u.removePrefix("http://")
        }
    }
}
