package net.sitekings.hermeshq.pages.artifacts

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.more.Tiles

/**
 * [linked-notes] Links inside a Markdown note (upstream `ArtifactLinks`): what a link is, and the path of a note linked
 * from another note. Pure.
 */
object ArtifactLinks {
    sealed class Kind {
        /** A web link: only http(s) ever leaves the app. */
        data class External(val url: String) : Kind()
        /** Another file: its target as written (percent-decoded), and the `#fragment` after it, if any. */
        data class File(val target: String, val fragment: String?) : Kind()
        /** A heading in the note on screen. */
        data class Hash(val fragment: String) : Kind()
        data object Inert : Kind()
    }

    private val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val drive = Regex("^[A-Za-z]:[\\\\/]")

    fun classify(href: String): Kind {
        val raw = href.trim()
        if (raw.isEmpty()) return Kind.Inert
        if (raw.startsWith("#")) return decoded(raw.drop(1)).let { if (it.isEmpty()) Kind.Inert else Kind.Hash(it) }
        if (raw.startsWith("//")) return web("https:$raw")
        if (raw.lowercase().startsWith("www.")) return web("https://$raw")
        val s = scheme.find(raw)?.groupValues?.get(1)?.lowercase()
        if (s != null && !drive.containsMatchIn(raw)) {
            when (s) {
                "http", "https" -> return web(raw)
                "file" -> Unit
                else -> return Kind.Inert // javascript:, data:, mailto:, custom schemes: never followed from a note
            }
        }
        var target = raw
        var fragment: String? = null
        val hash = target.indexOf('#')
        if (hash >= 0) {
            fragment = decoded(target.substring(hash + 1)).ifEmpty { null }
            target = target.substring(0, hash)
        }
        target = decoded(target)
        if (target.isEmpty() || target.contains('\u0000')) return Kind.Inert
        return Kind.File(target, fragment)
    }

    private fun web(text: String): Kind {
        val host = runCatching { java.net.URI(text).host }.getOrNull()
        return if (host.isNullOrEmpty()) Kind.Inert else Kind.External(text)
    }

    private fun decoded(text: String): String = runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

    /** The path a link in the note at [from] points to: relative is in that note's folder; absolute (or `~/`) is itself. */
    fun linkedNotePath(from: String, target: String): String {
        var link = target.trim()
        if (link.lowercase().startsWith("file://")) link = link.drop(7)
        if (link.startsWith("/") || link == "~" || link.startsWith("~/")) return collapse(link)
        val base = from.trim()
        val folder = base.lastIndexOf('/').let { if (it >= 0) base.substring(0, it + 1) else "" }
        return collapse(folder + link)
    }

    private fun collapse(path: String): String {
        val absolute = path.startsWith("/")
        val out = ArrayList<String>()
        for (segment in path.split('/')) {
            if (segment.isEmpty() || segment == ".") continue
            if (segment == "..") {
                val last = out.lastOrNull()
                if (last != null && last != ".." && last != "~") out.removeAt(out.lastIndex) else if (!absolute) out.add("..")
                continue
            }
            out.add(segment)
        }
        return (if (absolute) "/" else "") + out.joinToString("/")
    }

    /** The last path component ("notes/plan.md" → "plan.md"). */
    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

    /** The host a note's own links are rewritten to, so the Markdown view links them; never loaded. */
    const val NOTE_HOST = "note.hermes-hq.invalid"

    private val mdLink = Regex("""(!?\[[^\]]*]\()([^)\s]+)((?:\s+"[^"]*")?\))""")

    /**
     * The note with its links to files and headings made followable: each such `[text](href)` (outside code fences)
     * points at [NOTE_HOST] with the link as written, and [noteLink] reads it back. Web links are left as they are.
     */
    fun linkable(markdown: String): String {
        var fence: String? = null
        return markdown.split('\n').joinToString("\n") { line ->
            val t = line.trim()
            val open = fence
            when {
                open != null -> { if (t.startsWith(open)) fence = null; line }
                t.startsWith("```") -> { fence = "```"; line }
                t.startsWith("~~~") -> { fence = "~~~"; line }
                else -> mdLink.replace(line) { m ->
                    val href = m.groupValues[2]
                    if (m.groupValues[1].startsWith("!")) return@replace m.value
                    when (classify(href)) {
                        is Kind.File, is Kind.Hash -> m.groupValues[1] + "https://$NOTE_HOST/?l=" + java.net.URLEncoder.encode(href, "UTF-8") + m.groupValues[3]
                        else -> m.value
                    }
                }
            }
        }
    }

    /** A link [linkable] made, back as it was written; null for any other address. */
    fun noteLink(uri: String): String? {
        val prefix = "https://$NOTE_HOST/?l="
        if (!uri.startsWith(prefix)) return null
        return runCatching { java.net.URLDecoder.decode(uri.removePrefix(prefix), "UTF-8") }.getOrNull()
    }

    /** The record a linked note opens as: the first note's chat and bot, the linked path. */
    fun linkedRecord(base: ArtifactRecord, path: String): ArtifactRecord = base.copy(
        id = base.id + "\u001F" + path, kind = ArtifactKind.FILE, value = path, href = path, label = name(path), repeats = 1,
    )
}

/** [pins] Artifacts' pins (upstream `ArtifactPins`): the synced pins document Tiles keeps, read and changed here too. */
object ArtifactPinning {
    /** As rows, Artifacts lists this many pins, then "See All N". */
    const val ROWS_ON_ARTIFACTS = 5

    fun key(r: ArtifactRecord) = Tiles.key(r.profile, r.value)

    /** The pin record of an artifact, as the synced document keeps it (upstream `ArtifactPin(record)`). */
    fun record(r: ArtifactRecord, at: Double): JsonObject {
        val owner = r.profile?.trim()?.ifEmpty { null } ?: "default"
        return buildJsonObject {
            put("id", Tiles.key(owner, r.value))
            put("kind", when (r.kind) { ArtifactKind.IMAGE -> "image"; ArtifactKind.FILE -> "file"; ArtifactKind.LINK -> "link" })
            put("value", r.value); put("label", r.label.ifEmpty { r.value.substringAfterLast('/') }); put("profile", owner)
            put("sessionId", r.sessionId); put("sessionTitle", r.sessionTitle); put("pinnedAt", at)
        }
    }

    /** A pin as an Artifacts record, so it opens as any artifact does; its id is the pin's own ("pin:" first). */
    fun asRecord(pin: Tiles.Pin): ArtifactRecord = ArtifactRecord(
        id = "pin:" + pin.id,
        kind = when (pin.kind) { Tiles.Kind.IMAGE -> ArtifactKind.IMAGE; Tiles.Kind.FILE -> ArtifactKind.FILE; Tiles.Kind.LINK -> ArtifactKind.LINK },
        value = pin.value, href = ArtifactCollector.href(pin.value), label = pin.label, sessionId = pin.sessionId,
        profile = pin.profile, sessionTitle = pin.sessionTitle, timestamp = pin.pinnedAt * 1000,
    )

    /** The pins Artifacts shows: the bot picked (or all), and the search's words in the name, label, value or chat. */
    fun visible(pins: List<Tiles.Pin>, scope: String, query: String): List<Tiles.Pin> {
        val words = query.trim().lowercase()
        return pins.filter { pin ->
            (scope == "all" || pin.profile == scope) &&
                (words.isEmpty() || listOf(pin.name, pin.label, pin.value, pin.sessionTitle).any { it.lowercase().contains(words) })
        }
    }
}
