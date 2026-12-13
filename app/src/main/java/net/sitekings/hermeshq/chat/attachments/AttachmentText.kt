package net.sitekings.hermeshq.chat.attachments

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str

/**
 * The attach RPCs' params and answers and the prompt text (spec 1x-attachments §3.4–§3.8; upstream
 * `AttachmentSender.swift`). Exact param sets: Hermes answers any other key with 4000.
 */
object AttachmentSender {
    /** What a photo-only send says (parity); your bubble hides it (A4). */
    const val DEFAULT_QUESTION = "What do you see in this image?"

    /** The `prompt.submit` text: the files' refs (one per line), a blank line, your words; photos alone ask the default question. */
    fun promptText(typed: String, fileRefs: List<String>, hasImages: Boolean): String {
        val body = typed.trim()
        val refs = fileRefs.filter { it.isNotEmpty() }.joinToString("\n")
        val text = listOf(refs, body).filter { it.isNotEmpty() }.joinToString("\n\n")
        return if (text.isEmpty() && hasImages) DEFAULT_QUESTION else text
    }

    /** Your bubble's text: what you typed, or the default question for photos alone (drawn as no text). */
    fun bubbleText(typed: String, items: List<DraftAttachment>): String {
        val body = typed.trim()
        return if (body.isEmpty() && items.any { it.kind == AttachmentKind.IMAGE }) DEFAULT_QUESTION else typed
    }

    fun imageAttachParams(session: String, path: String, profile: String): JsonObject = buildJsonObject {
        put("session_id", session); put("path", path); put("profile", profile)
    }

    fun fileAttachParams(session: String, path: String, name: String, profile: String): JsonObject = buildJsonObject {
        put("session_id", session); put("path", path); put("name", name); put("profile", profile)
    }

    fun imageDetachParams(session: String, path: String, profile: String): JsonObject = imageAttachParams(session, path, profile)

    /** One attach's outcome. */
    data class Attached(
        /** A file's `ref_text`, verbatim (null for photos). */
        val refText: String?,
        /** Where the gateway keeps it: a photo's path; a file's stored path (`path`, else `ref_path`). */
        val storedPath: String,
        /** file.attach copied it out of staging. */
        val uploaded: Boolean,
        val width: Int? = null,
        val height: Int? = null,
    )

    /** `image.attach` answer: success = `attached == true`; null means refused. */
    fun parseImageAttach(result: JsonElement?, path: String): Attached? {
        val o = result.asObj() ?: return null
        if (o.bool("attached") != true) return null
        return Attached(null, o.str("path")?.takeIf { it.isNotEmpty() } ?: path, false, o.int("width"), o.int("height"))
    }

    /** `file.attach` answer: success = `attached != false` and a non-empty `ref_text`; null means refused. */
    fun parseFileAttach(result: JsonElement?, path: String): Attached? {
        val o = result.asObj() ?: return null
        if (o.bool("attached") == false) return null
        val ref = o.str("ref_text")?.takeIf { it.isNotEmpty() } ?: return null
        val stored = o.str("path")?.takeIf { it.isNotEmpty() } ?: o.str("ref_path")?.takeIf { it.isNotEmpty() } ?: path
        return Attached(ref, stored, o.bool("uploaded") == true)
    }

    /** The refusal words of an attach answer that didn't succeed. */
    fun refusal(result: JsonElement?, name: String): String =
        result.asObj()?.str("message")?.takeIf { it.isNotBlank() } ?: notAccepted(name)

    fun notAccepted(name: String) = "Your gateway didn’t accept “$name”."

    /** The runtime is stale: 4001, or 4007 "…no longer live" / "…retry resume". Resume once and attach again. */
    fun isStale(code: Int?, message: String): Boolean =
        code == 4001 || (code == 4007 && (message.contains("no longer live", ignoreCase = true) || message.contains("retry resume", ignoreCase = true)))

    /** The path a file's `ref_text` names (`@file:<path>`, quotes stripped). */
    fun refPath(refText: String): String? {
        val t = refText.trim()
        if (!t.startsWith("@file:")) return null
        return AttachmentHydration.unquote(t.removePrefix("@file:"))
    }

    /** The queue card's words: the text, else "Photo", "2 Photos", "report.pdf", "3 Attachments" (spec §6.4). */
    fun queueLabel(text: String, items: List<DraftAttachment>): String {
        if (text.isNotBlank() || items.isEmpty()) return text
        val photos = items.count { it.kind == AttachmentKind.IMAGE }
        return when {
            items.size == 1 && photos == 1 -> "Photo"
            items.size == 1 -> items[0].name
            photos == items.size -> "${items.size} Photos"
            else -> "${items.size} Attachments"
        }
    }
}

/**
 * What a stored user row says about attachments (spec §7.1; upstream `AttachmentHydration.swift`).
 * [HistoryFold] already lifts `@image:` lines and leading `@file:`/`@folder:` lines into `attachmentRefs`;
 * this turns those refs into attachments and lifts the forms it doesn't know.
 */
object AttachmentHydration {
    private val attachedAt = Regex("""^\[Image attached at: (.+)]$""")
    private val mediaLine = Regex("""^MEDIA:\s*("[^"\n]+"|`[^`\n]+`|'[^'\n]+'|\S+)$""")
    private val placeholders = setOf(
        "[screenshot]", "[image]", "[screenshot detail=low]", "[screenshot detail=high]", "[screenshot detail=auto]",
    )
    private val leadingRefs = Regex("""^(?:@(?:file|folder|url|image|tool|terminal):[^\n]*\n?)+""")

    /** One pair of surrounding quotes (backticks, double or single) off a ref value. */
    fun unquote(value: String): String {
        val v = value.trim()
        if (v.length < 2) return v
        val f = v.first()
        return if (f == v.last() && f in "`\"'") v.substring(1, v.length - 1) else v
    }

    /** Refs (raw lines) → attachments, in order: files and folders first, then photos (upstream's order). */
    fun fromRefs(refs: List<String>): List<MessageAttachment> {
        val files = ArrayList<MessageAttachment>()
        val images = ArrayList<MessageAttachment>()
        for (raw in refs) {
            val r = raw.trim()
            when {
                r.startsWith("@image:") -> unquote(r.removePrefix("@image:")).takeIf { it.isNotEmpty() }?.let {
                    images += MessageAttachment(MessageAttachment.Kind.IMAGE, MessageAttachment.Source.Gateway(it), MediaKinds.name(it, true))
                }
                r.startsWith("@file:") -> unquote(r.removePrefix("@file:")).takeIf { it.isNotEmpty() }?.let {
                    files += MessageAttachment(MessageAttachment.Kind.FILE, MessageAttachment.Source.Gateway(it), MediaKinds.name(it, false))
                }
                r.startsWith("@folder:") -> unquote(r.removePrefix("@folder:")).takeIf { it.isNotEmpty() }?.let {
                    files += MessageAttachment(MessageAttachment.Kind.FOLDER, MessageAttachment.Source.Gateway(it), MediaKinds.name(it, false))
                }
            }
        }
        return files + images
    }

    /** Everything a message shows: your local copies (before the stored row arrives), then its refs. */
    fun of(m: ChatMessage): List<MessageAttachment> = m.localAttachments + fromRefs(m.attachmentRefs)

    /**
     * The older forms on a user row's text (after HistoryFold's own lifting): `[Image attached at: <path>]` lines and
     * non-audio `MEDIA:` lines with an absolute path become refs (`@image:` / `@file:`); `[image]`/`[screenshot]`
     * placeholders go when the row has a picture. Returns the text left and the refs added.
     */
    fun liftExtras(text: String, hasImages: Boolean): Pair<String, List<String>> {
        if (!text.contains("[Image attached at:") && !text.contains("MEDIA:") && !(hasImages && text.contains('['))) return text to emptyList()
        val refs = ArrayList<String>()
        val kept = ArrayList<String>()
        for (line in text.split('\n')) {
            val t = line.trimEnd()
            val at = attachedAt.find(t)?.groupValues?.get(1)?.trim()
            if (!at.isNullOrEmpty()) { refs += "@image:$at"; continue }
            val media = mediaLine.find(t)
            if (media != null) {
                val p = unquote(media.groupValues[1])
                val k = MediaKinds.kind(p)
                if (p.isNotEmpty() && k != MediaKinds.Kind.AUDIO && (p.startsWith("/") || p.startsWith("~"))) {
                    refs += (if (k == MediaKinds.Kind.IMAGE) "@image:" else "@file:") + p
                    continue
                }
            }
            kept += line
        }
        val anyImage = hasImages || refs.any { it.startsWith("@image:") }
        val out = if (anyImage) kept.filter { it.trim() !in placeholders } else kept
        return out.joinToString("\n").trim() to refs
    }

    /**
     * The display key of a user message's text (spec §7.1 rule 7): the local bubble, the resume snapshot's
     * `inflight.user` (leading `@file:` lines) and the stored row give the same key.
     */
    fun displayKey(text: String): String {
        val noImages = text.lines().filterNot { it.trimEnd().startsWith("@image:") }.joinToString("\n")
        val noLeading = leadingRefs.replace(noImages.trimStart(), "")
        return noLeading.replace(Regex("\\s+"), " ").trim()
    }

    /** A user message whose only words are the default question and that has a photo draws no text (A4). */
    fun hidesText(m: ChatMessage): Boolean =
        m.text.trim() == AttachmentSender.DEFAULT_QUESTION && of(m).any { it.kind == MessageAttachment.Kind.IMAGE }
}
