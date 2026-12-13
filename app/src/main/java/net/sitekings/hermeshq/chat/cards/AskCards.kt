package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import java.net.URI

/**
 * [asks] A bot asks before it acts for you (the add-on's `ask_to_act`), ported from the iPhone's HermesKit/Asks/AskCards.swift.
 * Someone wrote to you ("Dana asked if we start with the pilot group"), and the bot wants your one-word answer before it
 * drafts the reply. It is drawn in the chat as a card: where it came from, their words, what they attached, a link to
 * the place, the question, a button per choice, "Something else…" and what the bot does next. The tool sends nothing
 * and doesn't wait: the card is the tool call, and your answer goes back as an ordinary message whose first line names
 * the card:
 *
 *     [Hermes HQ ask a-1a2b3c4d: 1]
 *     Yes.
 *     (Your question was: "Start with the pilot group?" Go on as you said: I'll draft the reply. Nothing gets sent.)
 *
 * [asks v2] When the bot already knows what it would write for a choice it passes that reply (`replies`, one per
 * choice, and `reply_to`). Tapping such a choice only picks it: the card shows the reply with Send and Edit, and Send
 * answers with the choice and the reply together (`[Hermes HQ ask a-…: 1 send]`).
 *
 * Everything here reads the transcript alone, so a card shows the same state after a relaunch and on another device.
 * The id is made from the call's own words (the add-on makes the same one). Parsing is lenient: a wrong value is left
 * out, and only a call without a question is not a card.
 */
object AskCards {
    const val TOOL = "ask_to_act"
    val DEFAULT_CHOICES = listOf("Yes", "No")
    const val MAX_CHOICES = 3
    const val MAX_ATTACHMENTS = 4
    /** [asks v2] Each reply may run this long (the add-on's own limit). */
    const val MAX_REPLY = 20_000
    const val RECOMMENDED_LABEL = "(Recommended)"

    data class Attachment(val name: String, val note: String)
    data class Link(val title: String, val url: URI)
    /** [asks v2] Where a choice's ready reply goes: the app, and who, about what, from which account. */
    data class ReplyTo(val app: String, val to: String = "", val subject: String = "", val from: String = "")

    data class Ask(
        val id: String,
        val question: String,
        /** What the bot does once you answer ("I'll draft the reply. Nothing gets sent."). May be empty. */
        val then: String,
        /** Two or three; the first is the bot's pick. */
        val choices: List<String>,
        val app: String = "",
        val from: String = "",
        val place: String = "",
        val `when`: String = "",
        val quote: String = "",
        val attachments: List<Attachment> = emptyList(),
        val link: Link? = null,
        /** [asks v2] The reply the bot would write for each choice ("" for none); empty when it gave none. */
        val replies: List<String> = emptyList(),
        val replyTo: ReplyTo? = null,
        /** 0-based index of the bot's recommended choice; nil when the choices are neutral peers. */
        val recommended: Int? = null,
        /** One-line rationale shown quietly under the recommended choice. */
        val why: String = "",
    ) {
        /** It came from an external channel, person or link: the card shows the source header. */
        val hasExternalSource: Boolean get() = app.isNotEmpty() || from.isNotEmpty() || place.isNotEmpty() || `when`.isNotEmpty() || link != null
    }

    sealed class Answer {
        /** The choice's 1-based number, and the words its message carries. */
        data class Choice(val n: Int, val line: String) : Answer()
        /** What you typed under "Something else…". */
        data class Other(val words: String) : Answer()
        /** [asks v2] A choice with its ready reply approved to send. */
        data class Sent(val n: Int, val line: String, val reply: String) : Answer()
    }

    data class RowAnswer(val answer: Answer, val delivery: CardDelivery)

    // ---- The call ----

    /** The ask a tool call holds; nil when it isn't one, it failed, its arguments aren't JSON or it has no question. */
    fun parse(t: Part.Tool): Ask? {
        if (t.toolName != TOOL || t.isError) return null
        return CardText.args(t)?.let(::parse)
    }

    /** Choice label cleaned for display (a trailing "(Recommended)" comes off: the card draws it). */
    fun choiceTitle(choice: String): String = bareChoice(choice)

    fun bareChoice(choice: String): String =
        if (choice.endsWith(RECOMMENDED_LABEL)) CardText.trim(choice.dropLast(RECOMMENDED_LABEL.length)) else choice

    fun isRecommended(choice: String): Boolean = bareChoice(choice) != choice

    fun parse(o: JsonObject): Ask? {
        val question = CardText.trimmed(o["question"])
        if (question.isEmpty()) return null
        val from = CardText.trimmed(o["from"])
        val quote = CardText.trimmed(o["quote"])
        val choices = choices(o["choices"])
        val app = line(o["app"], 40)
        var link: Link? = null
        CardText.obj(o["link"])?.let { l ->
            CardText.https(CardText.trimmed(l["url"]))?.let { url ->
                val title = line(l["title"], 60)
                link = Link(title.ifEmpty { defaultLinkTitle(app) }, url)
            }
        }
        val attachments = (CardText.arr(o["attachments"]) ?: emptyList()).mapNotNull { v ->
            val a = CardText.obj(v)
            if (a != null) {
                val name = line(a["name"], 80)
                if (name.isEmpty()) null else Attachment(name, line(a["note"], 160))
            } else {
                val name = line(v, 80)
                if (name.isEmpty()) null else Attachment(name, "")
            }
        }.take(MAX_ATTACHMENTS)
        val ask = Ask(
            id = id(question, from, quote, choices), question = question, then = CardText.trimmed(o["then"]), choices = choices,
            app = app, from = line(o["from"], 120), place = line(o["where"], 120), `when` = line(o["when"], 60), quote = quote,
            attachments = attachments, link = link, why = line(o["why"], 200), recommended = parseRecommended(o["recommended"], choices),
        )
        return readReplies(o, ask)
    }

    private fun parseRecommended(v: JsonElement?, choices: List<String>): Int? {
        CardText.int(v)?.let { if (it in choices.indices) return it }
        if (CardText.bool(v) == true && choices.isNotEmpty()) return 0
        CardText.str(v)?.let(CardText::trim)?.takeIf { it.isNotEmpty() }?.let { label ->
            val needle = bareChoice(label).lowercase()
            val idx = choices.indexOfFirst { bareChoice(it).lowercase() == needle }
            if (idx >= 0) return idx
        }
        return choices.indexOfFirst(::isRecommended).takeIf { it >= 0 }
    }

    /** [asks v2] `replies` and `reply_to`: kept only with one reply per choice, one not blank, and an app to send them on. */
    private fun readReplies(o: JsonObject, ask: Ask): Ask {
        val items = CardText.arr(o["replies"]) ?: return ask
        if (items.size != ask.choices.size) return ask
        val replies = items.map { val w = CardText.trimmed(it); if (CardText.count(w) <= MAX_REPLY) w else "" }
        if (replies.none { it.isNotEmpty() }) return ask
        val r = CardText.obj(o["reply_to"]) ?: JsonObject(emptyMap())
        val app = line(r["app"], 40).ifEmpty { ask.app }
        if (app.isEmpty()) return ask
        return ask.copy(replies = replies, replyTo = ReplyTo(app, line(r["to"], 300), line(r["subject"], 300), line(r["from"], 300)))
    }

    /** [asks v2] The ready reply for a choice (0-based); nil when it has none (a tap answers at once). */
    fun reply(ask: Ask, index: Int): String? =
        if (ask.replyTo != null && index in ask.replies.indices && ask.replies[index].isNotEmpty()) ask.replies[index] else null

    /** The bot's choices: two or three distinct words (trimmed, blanks left out); anything else is Yes / No. */
    fun choices(v: JsonElement?): List<String> {
        val out = ArrayList<String>()
        for (item in CardText.arr(v) ?: emptyList()) {
            val words = CardText.trimmed(item)
            if (words.isNotEmpty() && words !in out) out += words
        }
        return if (out.size >= 2) out.take(MAX_CHOICES) else DEFAULT_CHOICES
    }

    fun defaultLinkTitle(app: String): String = if (app.isEmpty()) "Open" else "Open in $app"

    /** "a-" and the first 8 hex digits of SHA-256 over question, from, quote and the choices, one per line, each trimmed. */
    fun id(question: String, from: String, quote: String, choices: List<String>): String =
        "a-" + CardText.hash8((listOf(question, from, quote) + choices).joinToString("\n") { CardText.trim(it) })

    private fun line(v: JsonElement?, max: Int) = CardText.lineKeepingBlanks(v, max)

    // ---- Words ----

    private val CHAT_APPS = listOf("slack", "telegram", "discord", "message", "text", "whatsapp", "sms", "signal", "teams", "chat")

    /** The kind of round mark beside the source line: mail, chat or a question. */
    fun glyph(ask: Ask): CardGlyph {
        val kind = ask.app.lowercase()
        if (kind.isEmpty()) return CardGlyph.QUESTION
        if (listOf("mail", "gmail", "outlook").any { kind.contains(it) }) return CardGlyph.MAIL
        if (CHAT_APPS.any { kind.contains(it) }) return CardGlyph.CHAT
        return CardGlyph.QUESTION
    }

    /** The row id of an `ask_to_act` call in a message. */
    fun rowId(messageId: String, callId: String): String = "$messageId|ask$callId"

    /**
     * [calm-chat] Ask rows left unanswered after a later normal human turn or a later ask card in a later message.
     * Sibling asks in one message stay live while another sibling is answered.
     */
    fun staleRowIds(messages: List<ChatMessage>): Set<String> {
        var last = -1
        messages.forEachIndexed { i, m ->
            if (DraftCards.isNormalHumanTurn(m)) last = i
            else if (m.role == ChatMessage.Role.ASSISTANT && CardText.tools(m).any { it.toolName == TOOL && parse(it) != null }) last = i
        }
        if (last <= 0) return emptySet()
        val out = HashSet<String>()
        for (i in 0 until last) {
            val m = messages[i]
            if (m.role != ChatMessage.Role.ASSISTANT) continue
            for (c in CardText.tools(m)) if (c.toolName == TOOL && parse(c) != null) out += rowId(m.id, c.toolCallId)
        }
        return out
    }

    /** Whether `messages[index]` is a card tap answering an ask in the message right above (non-system). */
    fun isAdjacentAnswerEcho(messages: List<ChatMessage>, index: Int, askId: String): Boolean {
        var scan = index - 1
        while (scan >= 0) {
            val prev = messages[scan]
            if (prev.role == ChatMessage.Role.SYSTEM) { scan--; continue }
            if (prev.role != ChatMessage.Role.ASSISTANT) return false
            return CardText.tools(prev).any { it.toolName == TOOL && parse(it)?.id == askId }
        }
        return false
    }

    private val READY_BOILERPLATE = Regex(
        """^(?:(?:the|your)\s+(?:approval|decision|ask|action|confirmation)\s+card\s+is\s+ready(?:\s+(?:above|below|for\s+review|to\s+review))?[.!]?|waiting\s+(?:on\s+you|for\s+your\s+(?:approval|answer|reply|call|confirmation))[.!]?|let\s+me\s+know\s+(?:how\s+you(?:['’]d|\s+would)\s+like\s+to\s+proceed|what\s+you(?:['’]d|\s+would)\s+like\s+(?:me\s+)?to\s+do)[.!]?)$""",
    )

    /** [calm-chat] An assistant's words beside an ask card that are only card-ready chrome, so they can be left out. */
    fun isReadyBoilerplate(text: String): Boolean {
        val t = CardText.trim(text)
        if (t.isEmpty() || CardText.count(t) > 90 || t.any(CardText::isNewline) || t.contains("http://") || t.contains("https://") || t.contains("`")) return false
        return READY_BOILERPLATE.containsMatchIn(CardText.collapsed(t))
    }

    /** What follows the app on the source line: "Dana Reyes · DM · 11:03 AM". */
    fun sourceDetail(ask: Ask): String = listOf(ask.from, ask.place, ask.`when`).filter { it.isNotEmpty() }.joinToString(" · ")

    /** [asks v2] The reply block's header: "Reply to Dana Reyes · Slack" or "Reply on Slack", then " · from <account>". */
    fun replyHeading(to: ReplyTo): String =
        (if (to.to.isEmpty()) "Reply on ${to.app}" else "Reply to ${to.to} · ${to.app}") + (if (to.from.isEmpty()) "" else " · from ${to.from}")

    /** The choice's words as the answer's second line: "Yes." ("Really?" keeps its own mark). */
    fun sentence(choice: String): String {
        val last = choice.lastOrNull() ?: return choice
        return if (last in ".!?…") choice else "$choice."
    }

    // ---- The answers ----

    /** What a choice's button sends (`index` 0-based). */
    fun choiceMessage(ask: Ask, index: Int): String? {
        if (index !in ask.choices.indices) return null
        val then = if (ask.then.isEmpty()) "" else " Go on as you said: ${ask.then}"
        return listOf("[Hermes HQ ask ${ask.id}: ${index + 1}]", sentence(ask.choices[index]), "(Your question was: \"${ask.question}\"$then)").joinToString("\n")
    }

    /** What "Something else…" sends: your own words. */
    fun otherMessage(ask: Ask, text: String): String =
        listOf("[Hermes HQ ask ${ask.id}: other]", CardText.trim(text), "(Your question was: \"${ask.question}\")").joinToString("\n")

    /** [asks v2] Send under a choice's ready reply: the choice, where the reply goes, then the reply (your edits included). */
    fun sendMessage(ask: Ask, index: Int, reply: String): String? {
        val to = ask.replyTo ?: return null
        if (index !in ask.choices.indices) return null
        val own = reply(ask, index) ?: return null
        val final = CardText.trim(reply)
        val edited = final != own
        val place = if (to.to.isEmpty()) "Send this on ${to.app}" else "Send this to ${to.to} (${to.app})"
        val lines = arrayListOf(
            "[Hermes HQ ask ${ask.id}: ${index + 1} send]",
            (if (edited) EDITED_LEAD else "") + sentence(ask.choices[index]) + " " + place + (if (to.from.isEmpty()) "" else " from ${to.from}") + WRITTEN,
        )
        if (to.subject.isNotEmpty()) lines += "Subject: ${to.subject}"
        return lines.joinToString("\n") + "\n\n" + final
    }

    private const val WRITTEN = " exactly as written:"
    private const val EDITED_LEAD = "I edited it. "

    /** How every answer starts. */
    const val MARK_LEAD = "[Hermes HQ ask "
    /** "other send" is not an answer: only a choice carries a reply. */
    private val MARK = Regex("""^\s*\[Hermes HQ ask (a-[0-9a-f]{8}): ([1-3]( send)?|other)\]""")
    private val SEND_LINE = Regex("""^(?:I edited it\. )?(.*?) Send this (?:to|on) """)

    /** The card a message of yours answers, and how. */
    fun answer(text: String): Pair<String, Answer>? {
        if (!CardText.dropLeadingWhite(text).startsWith(MARK_LEAD)) return null
        val g = MARK.find(text) ?: return null
        val id = g.groupValues[1]
        val kind = g.groupValues[2]
        if (kind == "other") return id to Answer.Other(otherWords(text))
        val words = secondLine(text)
        val n = kind.take(1).toIntOrNull() ?: return null
        if (g.groups[3] == null) return id to Answer.Choice(n, words)
        val choice = SEND_LINE.find(words)?.groupValues?.get(1) ?: ""
        val rest = text.substring(g.value.length)
        val gap = rest.indexOf("\n\n")
        val reply = if (gap >= 0) CardText.trim(rest.substring(gap + 2)) else ""
        return id to Answer.Sent(n, choice, reply)
    }

    private fun splitLines(text: String) = CardText.trim(text).split("\n")

    /** The first line after the mark. */
    private fun secondLine(text: String): String = splitLines(text).let { if (it.size > 1) CardText.trimSpaces(it[1]) else "" }

    /** What you typed under "Something else…": every line between the mark and the last "(Your question was:" line. */
    private fun otherWords(text: String): String {
        var lines = splitLines(text).drop(1)
        val end = lines.indexOfLast { it.startsWith("(Your question was:") }
        if (end >= 0) lines = lines.subList(0, end)
        return CardText.trim(lines.joinToString("\n") { CardText.trimSpaces(it) })
    }

    /** Typed lines as one, for a receipt or status line. */
    private fun oneLine(words: String): String = CardText.lines(words).map(CardText::trimSpaces).filter { it.isNotEmpty() }.joinToString(" ")

    /** A choice's words without the full stop its message added. */
    fun choiceWords(line: String): String = if (line.endsWith(".") && !line.endsWith("..")) line.dropLast(1) else line

    /** Your bubble's words for an answer: the choice ("Yes"), or what you typed. */
    fun bubbleWords(text: String): String? {
        val (_, a) = answer(text) ?: return null
        return when (a) {
            is Answer.Choice -> choiceWords(a.line).ifEmpty { "Choice ${a.n}" }
            is Answer.Other -> a.words.ifEmpty { "Something else" }
            is Answer.Sent -> {
                val send = if (secondLine(text).startsWith(EDITED_LEAD)) "Send it with my edits" else "Send the reply"
                choiceWords(a.line).ifEmpty { "Choice ${a.n}" } + " · " + send
            }
        }
    }

    /** Every card the chat's messages answer, by ask id (the newest answer wins); queued answers count too. */
    fun answers(messages: List<ChatMessage>, queued: List<String> = emptyList()): Map<String, Answer> {
        val out = HashMap<String, Answer>()
        for (m in messages) if (m.role == ChatMessage.Role.USER) for (t in CardText.texts(m)) answer(t)?.let { out[it.first] = it.second }
        for (t in queued) answer(t)?.let { out[it.first] = it.second }
        return out
    }

    /**
     * Answers by card row: each answer of yours settles the newest ask with its id drawn before it (never a later
     * repeat of the same question), with how far its message got.
     */
    fun answersByRow(messages: List<ChatMessage>, queued: List<String> = emptyList()): Map<String, RowAnswer> {
        val latest = HashMap<String, String>()
        val out = HashMap<String, RowAnswer>()
        for (m in messages) when (m.role) {
            ChatMessage.Role.ASSISTANT -> for (c in CardText.tools(m)) {
                if (c.toolName != TOOL) continue
                val ask = parse(c) ?: continue
                latest[ask.id] = rowId(m.id, c.toolCallId)
            }
            ChatMessage.Role.USER -> {
                val delivery = CardDelivery.of(m)
                for (t in CardText.texts(m)) {
                    val (id, a) = answer(t) ?: continue
                    val row = latest[id] ?: continue
                    out[row] = RowAnswer(a, delivery)
                }
            }
            ChatMessage.Role.SYSTEM -> Unit
        }
        for (t in queued) {
            val (id, a) = answer(t) ?: continue
            latest[id]?.let { out[it] = RowAnswer(a, CardDelivery.QUEUED) }
        }
        return out
    }

    /** Short answer phrase for a compact receipt ("Yes", "Yes · Reply approved", or what you typed). */
    fun receiptTitle(ask: Ask, answer: Answer, delivery: CardDelivery = CardDelivery.SENT): String {
        val base = when (answer) {
            is Answer.Choice -> (if (answer.n - 1 in ask.choices.indices) choiceTitle(ask.choices[answer.n - 1]) else choiceWords(answer.line)).ifEmpty { "Choice ${answer.n}" }
            is Answer.Other -> if (answer.words.isEmpty()) "Something else" else oneLine(answer.words)
            is Answer.Sent -> {
                val lead = (if (answer.n - 1 in ask.choices.indices) choiceTitle(ask.choices[answer.n - 1]) else choiceWords(answer.line)).ifEmpty { "Choice ${answer.n}" }
                if (delivery == CardDelivery.SENT) "$lead · Reply approved" else lead
            }
        }
        return when (delivery) {
            CardDelivery.SENT -> base
            CardDelivery.SENDING -> "Sending… · $base"
            CardDelivery.QUEUED -> "Queued · $base"
            CardDelivery.FAILED -> "Delivery unconfirmed · $base"
        }
    }

    /** The quiet line an answered card shows: "You answered: Yes", then "· Delivery unconfirmed" while it carries that mark. */
    fun status(ask: Ask, answer: Answer, delivery: CardDelivery = CardDelivery.SENT): String {
        val unconfirmed = delivery == CardDelivery.FAILED
        val said = when (answer) {
            is Answer.Choice -> "You answered: " + (if (answer.n - 1 in ask.choices.indices) choiceTitle(ask.choices[answer.n - 1]) else choiceWords(answer.line))
            is Answer.Other -> "You answered: " + (if (answer.words.isEmpty()) "something else" else oneLine(answer.words))
            is Answer.Sent -> "You answered: " + (if (answer.n - 1 in ask.choices.indices) choiceTitle(ask.choices[answer.n - 1]) else choiceWords(answer.line)) +
                (if (unconfirmed) "" else " · Reply approved")
        }
        return if (unconfirmed) "$said · Delivery unconfirmed" else said
    }

}

/** The kind of round mark a card's source line wears (the iPhone's SF Symbol per app). */
enum class CardGlyph { MAIL, CHAT, QUESTION, PENCIL }
