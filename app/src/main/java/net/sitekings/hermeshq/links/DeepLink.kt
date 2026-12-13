package net.sitekings.hermeshq.links

/**
 * hermes:// links (upstream HermesKit/Links/DeepLink.swift and NotificationRules.link/connectAddress): a chat to open,
 * a gateway address for the sign-in form, or any other `hermes://<kind>/<name>?<params>` within the old shell's
 * bounds. Everything here is untrusted input: a link that fails a bound is nil and is ignored silently.
 */
sealed class DeepLink {
    data class Session(val id: String) : DeepLink()
    data class Connect(val address: String) : DeepLink()
    data class Other(val kind: String, val name: String, val params: List<Param>) : DeepLink()

    data class Param(val key: String, val value: String)

    companion object {
        const val SCHEME = "hermes"
        const val MAX_BYTES = 32_768
        const val MAX_NAME = 1_024
        const val MAX_PARAMS = 32
        const val MAX_KEY = 64
        const val MAX_VALUE = 16_384
        private val kindRE = Regex("^[a-z0-9][a-z0-9-]{0,63}$")
        private val sessionRE = Regex("^[A-Za-z0-9_-]+$")

        private fun hasControl(text: String) = text.any { it.code < 0x20 || it.code == 0x7F }

        /** A stored session id a link, an alert or a route may carry. */
        fun validSession(id: String): Boolean = id.isNotEmpty() && id.length <= 160 && sessionRE.matches(id)

        fun parse(raw: String?): DeepLink? {
            if (raw == null) return null
            if (raw.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
            // A URL never holds a space or a control character as written (iOS's URL(string:) refuses them).
            if (raw.any { it.code <= 0x20 || it.code == 0x7F }) return null
            val schemeEnd = raw.indexOf("://").takeIf { it > 0 } ?: return null
            if (!raw.substring(0, schemeEnd).equals(SCHEME, ignoreCase = true)) return null
            val rest = raw.substring(schemeEnd + 3)
            // The kind is case-sensitive as written ("Bad_Kind" is refused).
            val kind = rest.takeWhile { it != '/' && it != '?' && it != '#' }
            if (!kindRE.matches(kind)) return null
            val afterKind = rest.substring(kind.length)
            val hash = afterKind.indexOf('#')
            val fragment = hash >= 0
            val beforeFragment = if (fragment) afterKind.substring(0, hash) else afterKind
            val q = beforeFragment.indexOf('?')
            val rawPath = if (q >= 0) beforeFragment.substring(0, q) else beforeFragment
            val rawQuery = if (q >= 0) beforeFragment.substring(q + 1) else null
            return when (kind) {
                "session" -> {
                    if (rawQuery != null || fragment) return null
                    val id = decode(rawPath)?.trim('/') ?: return null
                    if (validSession(id)) Session(id) else null
                }
                "connect" -> connectAddress(rawQuery)?.let { Connect(it) }
                else -> {
                    if (fragment) return null
                    val name = decode(rawPath)?.trim('/') ?: return null
                    if (name.length > MAX_NAME || hasControl(name)) return null
                    val params = ArrayList<Param>()
                    if (!rawQuery.isNullOrEmpty()) {
                        val items = rawQuery.split('&')
                        if (items.size > MAX_PARAMS) return null
                        for (item in items) {
                            val eq = item.indexOf('=')
                            val key = decode(if (eq >= 0) item.substring(0, eq) else item) ?: return null
                            val value = if (eq >= 0) decode(item.substring(eq + 1)) ?: return null else ""
                            if (key.isEmpty() || key.length > MAX_KEY || value.length > MAX_VALUE || hasControl(key) || hasControl(value)) return null
                            params += Param(key, value)
                        }
                    }
                    Other(kind, name, params)
                }
            }
        }

        /**
         * hermes://connect?url=https://… (the connect QR on the gateway computer): a plain https address, a host with a
         * dot, an optional port, nothing else. It only fills the sign-in form; it never signs in by itself.
         */
        private fun connectAddress(rawQuery: String?): String? {
            if (rawQuery.isNullOrEmpty()) return null
            val raw = rawQuery.split('&').firstNotNullOfOrNull { item ->
                val eq = item.indexOf('=')
                if (eq >= 0 && decode(item.substring(0, eq)) == "url") decode(item.substring(eq + 1)) else null
            } ?: return null
            if (raw.length > 300 || hasControl(raw)) return null
            val target = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
            val host = target.host ?: return null
            if (target.scheme != "https" || !host.contains('.') || target.rawUserInfo != null || target.rawQuery != null ||
                target.rawFragment != null || !(target.rawPath.isNullOrEmpty() || target.rawPath == "/")) return null
            return "https://" + host.lowercase() + (if (target.port >= 0) ":${target.port}" else "")
        }

        /** Percent-decoding as URLComponents does it ("+" stays "+"); nil for a broken escape or bytes that aren't UTF-8. */
        internal fun decode(s: String): String? {
            if ('%' !in s) return s
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 >= s.length) return null
                    val b = s.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                    out.write(b); i += 3
                } else {
                    out.write(c.toString().toByteArray(Charsets.UTF_8)); i++
                }
            }
            val decoder = Charsets.UTF_8.newDecoder()
            return runCatching { decoder.decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString() }.getOrNull()
        }

        /** "/blueprint weekly team=core" (params in the order given; a value with a space is quoted). */
        fun blueprintCommand(name: String, params: List<Param>): String? {
            val clean = name.trim(' ', '\t')
            if (clean.isEmpty() || clean.any { it.isWhitespace() }) return null
            val out = StringBuilder("/blueprint $clean")
            for (p in params) {
                val value = if (p.value.isEmpty() || p.value.any { it.isWhitespace() }) "\"" + p.value.replace("\"", "\\\"") + "\"" else p.value
                out.append(" ${p.key}=$value")
            }
            return out.toString()
        }

        /** "That isn’t available on Android yet." */
        fun unavailable(device: String): String = "That isn’t available on $device yet."
    }
}

/** Links that arrive before the app can act on them (signed out): the last four are kept and replayed once. */
class DeepLinkQueue {
    private val held = ArrayList<String>()
    val pending: List<String> get() = held.toList()

    fun hold(url: String) {
        held += url
        while (held.size > LIMIT) held.removeAt(0)
    }

    fun drain(): List<String> = held.toList().also { held.clear() }

    companion object { const val LIMIT = 4 }
}
