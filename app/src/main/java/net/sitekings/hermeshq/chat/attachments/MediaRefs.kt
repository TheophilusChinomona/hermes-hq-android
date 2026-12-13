package net.sitekings.hermeshq.chat.attachments

import java.net.URLDecoder

/** Media inside a bot's markdown (spec §7.5): `#media:` links (from `MEDIA:` lines), images and file-path links. */
object MediaRefs {
    private val link = Regex("""!?\[([^\]]*)]\(([^)\s]+)(?:\s+"[^"]*")?\)""")

    /**
     * The gateway path a link target names: `#media:<percent-encoded path>`, an absolute path (`/…`, `~/…`, `C:\…`),
     * or `file://…`. Null for anything else (https and other links stay links).
     */
    fun gatewayPath(href: String): String? {
        val path = when {
            href.startsWith("#media:") -> runCatching { URLDecoder.decode(href.removePrefix("#media:"), "UTF-8") }.getOrNull()
            href.startsWith("file://") -> runCatching { URLDecoder.decode(href.removePrefix("file://"), "UTF-8") }.getOrNull()
            href.startsWith("/") && !href.startsWith("//") -> href
            href.startsWith("~/") -> href
            Regex("^[A-Za-z]:\\\\").containsMatchIn(href) -> href
            else -> null
        }
        return path?.takeIf { it.isNotBlank() }
    }

    fun attachment(path: String): MessageAttachment {
        val image = MediaKinds.isImage(path)
        return MessageAttachment(
            if (image) MessageAttachment.Kind.IMAGE else MessageAttachment.Kind.FILE,
            MessageAttachment.Source.Gateway(path), MediaKinds.name(path, image),
        )
    }

    /**
     * A paragraph whose only content is media links (separated by whitespace): its attachments, in order. Null when
     * the paragraph has words, or a link that isn't a gateway path.
     */
    fun onlyMedia(paragraph: String): List<MessageAttachment>? {
        val matches = link.findAll(paragraph).toList()
        if (matches.isEmpty()) return null
        if (link.replace(paragraph, "").isNotBlank()) return null
        return matches.map { m -> attachment(gatewayPath(m.groupValues[2]) ?: return null) }
    }
}

/** Frames for photos in a bubble (spec §7.3), in dp; pure so the row's size is known before any pixel loads. */
object MediaLayout {
    /** One photo: `w = min(maxW, 260)`, height by aspect, clamped to 100…320 (narrowing to ≥ 150 when tall). */
    fun single(maxW: Float, pw: Int?, ph: Int?): Pair<Float, Float> {
        val w0 = minOf(maxW, 260f)
        if (pw == null || ph == null || pw <= 0 || ph <= 0) return w0 to 195f
        var w = w0
        var h = w * ph / pw
        if (h > 320f) { h = 320f; w = maxOf(150f, minOf(maxW, 320f * pw / ph)) }
        if (h < 100f) h = 100f
        return kotlin.math.round(w) to kotlin.math.round(h)
    }

    /** Grid tile side for two columns 8 dp apart. */
    fun tileSide(width: Float): Float = kotlin.math.floor((width - 8f) / 2f)

    /** How many tiles a grid draws (at most 4; the 4th says "+N" for the rest). */
    fun shownTiles(count: Int): Int = minOf(count, 4)

    fun extra(count: Int): Int = maxOf(0, count - 4)
}
