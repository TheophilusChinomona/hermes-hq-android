package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part

/**
 * [drafts] A bot's draft for review (the add-on's `draft_message`), ported from the iPhone's HermesKit/Drafts/DraftCards.swift:
 * a message the bot wrote for you to send to someone else (Slack, email, a text), drawn in the chat as a card with the
 * text, Send, Edit and Don't Send. The tool sends nothing and doesn't wait: the card is the tool call, and your answer
 * goes back as an ordinary message whose first line names the draft:
 *
 *     [Hermes HQ draft d-1a2b3c4d: send]
 *     Send this to #finance (Slack) exactly as written:
 *
 *     <the final text, edits included>
 *
 *     [Hermes HQ draft d-1a2b3c4d: skip]
 *     Don't send this draft.
 *
 * The bot then sends that text with its own tool for the place. Everything here reads the transcript alone. A draft's
 * id is made from its words (the add-on makes the same one), so nothing depends on the tool's result.
 */
object DraftCards {
    const val TOOL = "draft_message"
    /** The card shows this many messages of the conversation a draft answers (the add-on's MAX_THREAD): the newest. */
    const val MAX_THREAD = 30
    /** The card shows this many lines of a draft until Show All. */
    const val CLAMP_LINES = 14

    /** One earlier message of the conversation a draft answers (`thread`): who, when (as the bot said it), the words. */
    data class Message(val from: String, val `when`: String, val text: String)

    data class Draft(
        val id: String,
        /** Where it goes, as the bot named it: "Slack", "Email". */
        val app: String,
        /** Who or where: "#finance", "dana@example.com". May be empty. */
        val to: String,
        val cc: String = "",
        val bcc: String = "",
        val subject: String,
        val body: String,
        /** The account or address it's sent from, when the bot said. */
        val from: String = "",
        /** `app` without what the bot added to it: "Email" of "Email — from me@x.com". */
        val appName: String = "",
        /** What else the bot put in `app` that isn't a sender: "Acme workspace" of "Slack (Acme workspace)". */
        val via: String = "",
        /** The conversation it answers, oldest first. Empty when the bot gave none. */
        val thread: List<Message> = emptyList(),
    )

    /** One labelled line of the card's header: To, From, Via, Subject. */
    data class Field(val label: String, val value: String, val strong: Boolean = false, val people: Boolean = false)

    sealed class Answer {
        /** Send, with the text that went back when the message carries it (your edits included). */
        data class Send(val body: String?) : Answer()
        object Skip : Answer()
    }

    // ---- The call ----

    /** The draft a tool call holds; nil when it isn't one, it failed, or its arguments aren't whole. */
    fun draft(t: Part.Tool): Draft? {
        if (t.toolName != TOOL || t.isError) return null
        val args = CardText.args(t) ?: return null
        return draft(args)
    }

    fun draft(args: JsonObject): Draft? {
        val body = CardText.trimmed(args["body"])
        val rawApp = CardText.trimmed(args["app"])
        if (body.isEmpty() || rawApp.isEmpty()) return null
        val rawTo = CardText.trimmed(args["to"])
        val rawSubject = CardText.trimmed(args["subject"])
        val app = oneLine(rawApp)
        val parts = split(app)
        val from = oneLine(CardText.trimmed(args["from"]))
        return Draft(
            id = id(rawApp, rawTo, rawSubject, body), app = app, to = oneLine(rawTo), cc = recipients(args["cc"]), bcc = recipients(args["bcc"]),
            subject = oneLine(rawSubject), body = body, appName = oneLine(parts.first), via = oneLine(parts.third),
            from = from.ifEmpty { oneLine(parts.second) }, thread = thread(args["thread"]),
        )
    }

    private fun oneLine(text: String): String = CardText.lines(text).map(CardText::trimSpaces).filter { it.isNotEmpty() }.joinToString(" ")

    /** An optional recipient list (`cc` / `bcc`), a string or an array of strings, as one line joined by ", ". */
    private fun recipients(v: JsonElement?): String {
        val raw = CardText.arr(v)?.mapNotNull { CardText.str(it) } ?: listOf(CardText.str(v) ?: "")
        return raw.flatMap { CardText.lines(it) }
            .map { it.trim { c -> CardText.isWs(c) || c == ',' || c == ';' } }
            .filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** The `thread` argument as messages ({from, when, text}, near names read too, or bare strings); the newest 30. */
    fun thread(v: JsonElement?): List<Message> {
        val items = CardText.arr(v) ?: return emptyList()
        fun first(o: JsonObject, keys: List<String>): String = keys.firstNotNullOfOrNull { k -> CardText.trimmed(o[k]).takeIf { it.isNotEmpty() } } ?: ""
        val messages = items.mapNotNull { item ->
            val o = CardText.obj(item)
            if (o != null) {
                val text = first(o, listOf("text", "body", "content", "message"))
                if (text.isEmpty()) null else Message(first(o, listOf("from", "sender", "author", "name")), first(o, listOf("when", "time", "date", "sent")), text)
            } else {
                val text = CardText.trimmed(item)
                if (text.isEmpty()) null else Message("", "", text)
            }
        }
        return messages.takeLast(MAX_THREAD)
    }

    /**
     * A bot may say more than the app's name in `app` ("Email — from me@x.com", "Slack (Acme workspace)"): the name is
     * what comes before the first break, a sender is what follows "from", anything else is `via`.
     */
    fun split(app: String): Triple<String, String, String> {
        var cut: IntRange? = null
        for (mark in listOf(" — ", " – ", " - ", " (", ", ", ": ", " from ", " via ")) {
            val at = app.indexOf(mark, ignoreCase = true)
            if (at >= 0 && (cut == null || at < cut.first)) cut = at until at + mark.length
        }
        if (cut == null || cut.first <= 0) return Triple(app, "", "")
        val name = CardText.trimSpaces(app.substring(0, cut.first))
        val lead = CardText.trimSpaces(app.substring(cut.first, cut.last + 1)).lowercase()
        var rest = app.substring(cut.last + 1).trim { it == ' ' || it == ')' }
        var isFrom = lead == "from"
        for (word in listOf("from ", "via ")) if (rest.lowercase().startsWith(word)) {
            isFrom = word == "from "
            rest = CardText.trimSpaces(rest.substring(word.length))
        }
        if (name.isEmpty() || rest.isEmpty()) return Triple(app, "", "")
        return if (isFrom) Triple(name, rest, "") else Triple(name, "", rest)
    }

    /** "d-" and the first 8 hex digits of SHA-256 over the four values joined by newlines, as drafts.py `draft_id`. */
    fun id(app: String, to: String, subject: String, body: String): String = "d-" + CardText.hash8(listOf(app, to, subject, body).joinToString("\n"))

    // ---- Words ----

    fun name(d: Draft): String = d.appName.ifEmpty { d.app }

    /** "#finance (Slack)", or "Slack" when the bot named no one. */
    fun place(d: Draft): String = if (d.to.isEmpty()) name(d) else "${d.to} (${name(d)})"

    private val CHAT_APPS = listOf("slack", "telegram", "discord", "message", "text", "whatsapp", "sms", "signal", "teams")

    fun glyph(d: Draft): CardGlyph {
        val kind = name(d).lowercase()
        if (listOf("mail", "gmail", "outlook").any { kind.contains(it) }) return CardGlyph.MAIL
        if (CHAT_APPS.any { kind.contains(it) }) return CardGlyph.CHAT
        return CardGlyph.PENCIL
    }

    /** [calm-chat] A newer draft to the same app and recipient replaces an earlier unanswered one. */
    fun targetKey(d: Draft): String {
        val app = CardText.trim(name(d)).lowercase()
        val to = CardText.trim(d.to).lowercase()
        if (to.isNotEmpty()) return "$app|$to"
        return "$app||" + CardText.trim(d.subject).lowercase()
    }

    fun rowId(messageId: String, callId: String): String = "$messageId|draft$callId"

    /**
     * [calm-chat] Draft rows superseded by a later draft to the same destination in a later assistant message. Calls in
     * one message never supersede each other; only waiting drafts are shown superseded.
     */
    fun supersededRowIds(messages: List<ChatMessage>): Set<String> {
        val latest = HashMap<String, Pair<String, Int>>()
        val all = ArrayList<Triple<String, Int, String>>()
        messages.forEachIndexed { i, m ->
            if (m.role != ChatMessage.Role.ASSISTANT) return@forEachIndexed
            for (c in CardText.tools(m)) {
                if (c.toolName != TOOL) continue
                val d = draft(c) ?: continue
                val target = targetKey(d)
                val id = rowId(m.id, c.toolCallId)
                latest[target] = id to i
                all += Triple(target, i, id)
            }
        }
        if (all.size <= 1) return emptySet()
        val out = HashSet<String>()
        for ((target, index, id) in all) {
            val l = latest[target] ?: continue
            if (l.first != id && l.second != index) out += id
        }
        return out
    }

    /** [calm-chat] Draft rows left unanswered after at least 2 later normal human turns (you moved on). */
    fun staleRowIds(messages: List<ChatMessage>): Set<String> {
        val total = messages.count(::isNormalHumanTurn)
        if (total < 2) return emptySet()
        var soFar = 0
        val out = HashSet<String>()
        for (m in messages) {
            if (isNormalHumanTurn(m)) { soFar++; continue }
            if (m.role != ChatMessage.Role.ASSISTANT) continue
            if (total - soFar < 2) break
            for (c in CardText.tools(m)) if (c.toolName == TOOL && draft(c) != null) out += rowId(m.id, c.toolCallId)
        }
        return out
    }

    /** [calm-chat] A normal human turn: typed, a memo, an attachment; not a delivery and not a card's answer. */
    fun isNormalHumanTurn(m: ChatMessage): Boolean {
        if (m.role != ChatMessage.Role.USER || m.deliveryFrom != null || m.systemNotice) return false
        return !CardWire.isAnswer(CardText.trim(CardText.texts(m).joinToString("\n")))
    }

    /** Whether `messages[index]` is a Send / Don't Send tap answering a draft drawn in the message right above. */
    fun isAdjacentAnswerEcho(messages: List<ChatMessage>, index: Int, draftId: String): Boolean {
        var scan = index - 1
        while (scan >= 0) {
            val prev = messages[scan]
            if (prev.role == ChatMessage.Role.SYSTEM) { scan--; continue }
            if (prev.role != ChatMessage.Role.ASSISTANT) return false
            return CardText.tools(prev).any { it.toolName == TOOL && draft(it)?.id == draftId }
        }
        return false
    }

    private val READY_BOILERPLATE = Regex(
        """^(?:(?:your|the)\s+(?:(?:revised|updated|new|corrected)\s+)?(?:[a-z0-9][a-z0-9&/-]{0,18}(?:\s+[a-z0-9&/-]{1,12})?\s+)?(?:draft|text|message|email|reply|note)(?:\s+(?:for|to)\s+[^.!?\n]{1,60})?\s+is\s+ready(?:\s+(?:to|for)\s+(?:review|send|sending|your\s+(?:review|approval)))?[.!]?(?:\s+nothing(?:['’]s|\s+has)\s+been\s+sent(?:\s+yet)?[.!]?)?|nothing(?:['’]s|\s+has)\s+been\s+sent(?:\s+yet)?[.!]?)$""",
    )

    /** [calm-chat] Stock "Your draft is ready to review. Nothing's been sent." beside a draft card, so it can be left out. */
    fun isReadyBoilerplate(text: String): Boolean {
        val t = CardText.trim(text)
        if (t.isEmpty() || CardText.count(t) > 140 || t.any(CardText::isNewline) || t.contains("http://") || t.contains("https://") || t.contains("`")) return false
        return READY_BOILERPLATE.containsMatchIn(CardText.collapsed(t))
    }

    /**
     * A thread message's words for the card's preview (the iPhone's DraftThreadText.flat): its lines run together,
     * without an opening greeting ("Hi Alex,") or the lines it quotes from an earlier email ("> …"). The second value is
     * false when that left anything out or changed its shape.
     */
    fun threadPreview(words: String): Pair<String, Boolean> {
        var lines = CardText.lines(words).map(CardText::trimSpaces).filter { it.isNotEmpty() }
        val all = lines.size
        val said = lines.filter { !it.startsWith(">") }
        if (said.isNotEmpty()) lines = said
        if (lines.size > 1 && CardText.count(lines[0]) <= 40 && lines[0].endsWith(",")) lines = lines.drop(1)
        return lines.joinToString(" ") to (all <= 1)
    }

    /** The button under the preview that opens the conversation a draft answers. */
    fun threadTitle(d: Draft): String = if (d.thread.size == 1) "Show Whole Message" else "Show Conversation (${d.thread.size})"

    /** The card's header: "Email draft", "Slack draft". */
    fun heading(d: Draft): String = "${name(d)} draft"

    /** The lines under the header, in a letter's order; the ones the bot left out aren't there. */
    fun fields(d: Draft): List<Field> = buildList {
        if (d.to.isNotEmpty()) add(Field("To", d.to, people = true))
        if (d.cc.isNotEmpty()) add(Field("Cc", d.cc, people = true))
        if (d.bcc.isNotEmpty()) add(Field("Bcc", d.bcc, people = true))
        if (d.from.isNotEmpty()) add(Field("From", d.from))
        if (d.via.isNotEmpty()) add(Field("Via", d.via))
        if (d.subject.isNotEmpty()) add(Field("Subject", d.subject, strong = true))
    }

    const val PEOPLE_SHOWN = 12
    const val PEOPLE_NAME_LENGTH = 80

    /** A list of people as the card shows it: every name while there are few, then the first 12 and how many more. */
    fun shownPeople(value: String): String {
        val names = value.split(",").map(CardText::trim).filter { it.isNotEmpty() }
            .map { if (CardText.count(it) > PEOPLE_NAME_LENGTH) CardText.prefix(it, PEOPLE_NAME_LENGTH) + "…" else it }
        if (names.size <= PEOPLE_SHOWN + 1) return names.joinToString(", ")
        return names.take(PEOPLE_SHOWN).joinToString(", ") + ", and ${names.size - PEOPLE_SHOWN} more"
    }

    // ---- The answer ----

    private const val WRITTEN = " exactly as written:"
    private const val EDITED_LEAD = "I edited it. "

    /** What Send sends: the mark, where it goes, then `body` (the card's text, edits included). */
    fun sendMessage(d: Draft, body: String): String {
        val final = CardText.trim(body)
        val edited = final != d.body
        val app = oneLine(name(d))
        val to = oneLine(d.to)
        val place = if (to.isEmpty()) app else "$to ($app)"
        val from = oneLine(d.from)
        val via = oneLine(d.via)
        val lines = arrayListOf(
            "[Hermes HQ draft ${d.id}: send]",
            (if (edited) EDITED_LEAD else "") + (if (to.isEmpty()) "Send this on $app" else "Send this to $place") +
                (if (from.isEmpty()) "" else " from $from") + (if (via.isEmpty()) "" else " ($via)") + WRITTEN,
        )
        oneLine(d.cc).takeIf { it.isNotEmpty() }?.let { lines += "Cc: $it" }
        oneLine(d.bcc).takeIf { it.isNotEmpty() }?.let { lines += "Bcc: $it" }
        oneLine(d.subject).takeIf { it.isNotEmpty() }?.let { lines += "Subject: $it" }
        return lines.joinToString("\n") + "\n\n" + final
    }

    /** What Don't Send sends. */
    fun skipMessage(d: Draft): String = "[Hermes HQ draft ${d.id}: skip]\nDon't send this draft."

    /** How every answer starts. */
    const val MARK_LEAD = "[Hermes HQ draft "
    private val MARK = Regex("""^\s*\[Hermes HQ draft (d-[0-9a-f]{8}): (send|skip)\]""")

    /** The draft a message of yours answers, and how. */
    fun answer(text: String): Pair<String, Answer>? {
        if (!CardText.dropLeadingWhite(text).startsWith(MARK_LEAD)) return null
        val g = MARK.find(text) ?: return null
        val id = g.groupValues[1]
        if (g.groupValues[2] == "skip") return id to Answer.Skip
        val rest = text.substring(g.value.length)
        val gap = rest.indexOf("\n\n")
        if (gap < 0) return id to Answer.Send(null)
        val body = CardText.trim(rest.substring(gap + 2))
        return id to Answer.Send(body.ifEmpty { null })
    }

    /** Your bubble's words for an answer: "Send it", "Send it with my edits" or "Don’t send it". */
    fun bubbleWords(text: String): String? {
        val (_, a) = answer(text) ?: return null
        return when (a) {
            Answer.Skip -> "Don’t send it"
            is Answer.Send -> {
                val lines = CardText.trim(text).split("\n")
                if ((lines.getOrNull(1) ?: "").startsWith(EDITED_LEAD)) "Send it with my edits" else "Send it"
            }
        }
    }

    /**
     * Every draft card the chat's messages answer, by the card's row id; the newest answer wins. An answer settles the
     * newest card with its id drawn before it, never one drawn after it. Queued answers count too.
     */
    fun answersByRow(messages: List<ChatMessage>, queued: List<String> = emptyList()): Map<String, Answer> {
        val newest = HashMap<String, String>()
        val out = HashMap<String, Answer>()
        for (m in messages) when (m.role) {
            ChatMessage.Role.ASSISTANT -> for (c in CardText.tools(m)) {
                if (c.toolName != TOOL) continue
                val d = draft(c) ?: continue
                newest[d.id] = rowId(m.id, c.toolCallId)
            }
            ChatMessage.Role.USER -> for (t in CardText.texts(m)) {
                val (id, a) = answer(t) ?: continue
                newest[id]?.let { out[it] = a }
            }
            ChatMessage.Role.SYSTEM -> Unit
        }
        for (t in queued) { val (id, a) = answer(t) ?: continue; newest[id]?.let { out[it] = a } }
        return out
    }
}
