package net.sitekings.hermeshq.chat.cards

import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Alert
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Attachment
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Category
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.ExtractedPlainText
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.ExtractedPlainTextBatch
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Link
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MetaField
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.ReplyTo
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Severity
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MAX_ATTACHMENTS
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MAX_BATCH_CARDS
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MAX_BATCH_PLAIN_TEXT_CHARS
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MAX_META
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.MAX_PLAIN_TEXT_CHARS
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.service

/**
 * [alerts] Alerts read from a settled assistant reply's plain words, ported line for line from the iPhone's
 * HermesKit/Alerts/MessageAlertCards.swift ("Plain-Text Multi-Service & Multi-Card Extraction" through "Multi-Service
 * Link Helpers"): the same patterns, the same order, the same limits. A reply reads as cards only when it is clearly a
 * forwarded notification (a header, key-value lines, a quote beside a service link, or natural prose with an alert icon
 * or a strong action link) or a digest of 2 to [MAX_BATCH_CARDS] of them; ordinary prose, confirmations of the bot's
 * own work, code, tables and documents stay bubbles.
 */
internal object MessageAlertPlainText {
    private fun rx(p: String, ci: Boolean = true): Regex = if (ci) Regex(p, RegexOption.IGNORE_CASE) else Regex(p)
    private fun Regex.t(text: String): Boolean = containsMatchIn(text)
    /** The first match's groups (0 = the whole match); null where a group took no part. */
    private fun Regex.g(text: String): List<String?>? = find(text)?.groups?.map { it?.value }

    private fun ts(s: String) = CardText.trimSpaces(s)
    private fun tw(s: String) = CardText.trim(s)
    private fun count(s: String) = CardText.count(s)
    private fun over(s: String, max: Int) = s.length > max && count(s) > max
    private fun trimSet(s: String, chars: String, spaces: Boolean = true, newlines: Boolean = false): String =
        s.trim { (spaces && CardText.isSpace(it)) || (newlines && CardText.isNewline(it)) || it in chars }
    private fun isPunctuation(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true
        else -> false
    }
    private fun firstChar(s: String): String = CardText.prefix(s, 1)
    /** Swift's `split(separator: " ")`: empty pieces left out. */
    private fun words(s: String): List<String> = s.split(' ').filter { it.isNotEmpty() }
    private fun whiteWords(s: String): List<String> = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
    private fun dropFirstChar(s: String): String = s.substring(firstChar(s).length)
    private fun capitalFirst(s: String): String = firstChar(s).uppercase() + dropFirstChar(s)

    // ---- Alternations and the registry's hosts ----

    private val EXCLUDED_BARE_ALIASES = setOf("x", "text", "mail", "front", "monday", "phone", "signal", "spark")
    /** Aliases longest first so "google calendar" / "microsoft teams" match before "calendar" / "teams". */
    private val PLAIN_ALT: String = MessageAlertCards.SERVICES.flatMap { it.aliases }.filter { it !in EXCLUDED_BARE_ALIASES }
        .sortedByDescending { count(it) }.joinToString("|") { Regex.escape(it) }
    /** Stricter set allowed inside `[Service]` brackets and explicit "New <Service> …" headlines (never `[x]`). */
    private val BRACKET_ALT: String = MessageAlertCards.SERVICES.flatMap { it.aliases }.filter { it != "x" }
        .sortedByDescending { count(it) }.joinToString("|") { Regex.escape(it) }
    private val KNOWN_HOSTS: Set<String> = MessageAlertCards.SERVICES.flatMap { it.hosts }.toSet()
    /** Everyday words taken as a service only in brackets or as a bare headline, never to open a sentence. */
    private val BRACKET_ONLY_ALIASES = setOf("monday", "text", "calendar", "email", "teams")

    // ---- Entry ----

    private val cache = LinkedHashMap<String, Any>()
    private val NONE = Any()

    fun extractBatch(raw: String): ExtractedPlainTextBatch? {
        val trimmed = tw(raw)
        if (trimmed.isEmpty() || over(trimmed, MAX_BATCH_PLAIN_TEXT_CHARS)) return null
        if (!mightContainNotification(trimmed)) return null
        synchronized(cache) { cache[trimmed]?.let { return if (it === NONE) null else it as ExtractedPlainTextBatch } }
        val extracted = extractBatchUncached(trimmed)
        synchronized(cache) {
            if (cache.size >= 128) cache.clear()
            cache[trimmed] = extracted ?: NONE
        }
        return extracted
    }

    private val FAST_KEYWORDS = listOf(
        "slack", "discord", "teams", "imessage", "whatsapp", "telegram", "signal",
        "gmail", "outlook", "apple mail", "email", "calendar", "gcal", "zoom", "google meet", "calendly",
        "github", "gitlab", "linear", "jira", "asana", "trello", "clickup", "notion", "figma", "google docs", "google drive",
        "sentry", "pagerduty", "datadog", "better stack", "vercel", "netlify", "cloudflare", "circleci", "supabase", "aws",
        "stripe", "paypal", "shopify", "hubspot", "salesforce", "zendesk", "intercom", "twitter", "linkedin",
        "voicemail", "missed call", "meeting in ", "meeting starting", "deploy failed", "build failed", "ci failed",
        "sms", "text message", "new message from", "invited you to", "emailed you", "texted you", "left a voicemail", "left you a voicemail",
        "open dm", "open thread", "open email", "view pr", "join zoom", "join meet",
    )

    /** Cheap pre-filter so ordinary chat bubbles skip the pattern work entirely. */
    private fun mightContainNotification(text: String): Boolean {
        val lower = text.lowercase()
        if (lower.contains("http://") || lower.contains("https://")) {
            for (host in KNOWN_HOSTS) if (lower.contains(host)) return true
        }
        return FAST_KEYWORDS.any { lower.contains(it) }
    }

    // ---- Patterns ----

    private val ANY_HTTPS_URL = rx("""https://[^\s<>)\]"']+""")
    private val ANY_MARKDOWN_LINK = rx("""\[([^\]\n]{1,80})\]\((https://[^\s)]+)\)""")
    private val BARE_LINK_LINE = rx("""^\s*(?:link|permalink|open(?:\s+in\s+[a-z0-9 ]{2,24})?|join(?:\s+[a-z0-9 ]{2,24})?|url)\s*:\s*(https://\S+)\s*$""")

    /** Replies about the bot's own actions, setup instructions or empty checks rather than a forwarded alert. */
    private val NON_ALERT_LEAD = rx(
        """^(?:(?:i['’]?ve |i |i just |i['’]?ve just )?(?:sent|posted|replied|emailed|texted|messaged|drafted|created|opened|merged|closed|deployed|scheduled|rescheduled|cancelled|canceled|updated|checked|searched|looked|found no|didn['’]t find|could(?:n['’]t| not)|will|can)\b|sent (?:it|that|your|the)\b|posted (?:it|that|to)\b|done\s*[—–:-]|no new |nothing new (?:in|on)\b|all caught up\b|your (?:revised |updated )?(?:slack |email |gmail |discord |teams )?draft\b|here(?:'s| is) how to\b|to set up )""",
    )

    /** Explicit notification header patterns across every service. */
    private val EXPLICIT_HEADER_PATTERNS: List<Regex> = listOf(
        // 1. "[Slack] …", "[Slack DM] …", "[Gmail] …", "[GitHub PR] …", "[Sentry Alert] …"
        rx("""^\[(?:$BRACKET_ALT)(?:\s+(?:dm|direct\s+message|mention|notification|alert|message|thread|reply|pr|pull\s+request|issue|review|error|incident|deploy|build|ci|payment|dispute|order|lead|invite|reminder|meeting|event|comment|ticket|update))?\]"""),
        // 2. "New Slack DM …", "Urgent Gmail from …", "GitHub PR Merged …", "Sentry Alert …", "Vercel Deploy Failed …"
        rx("""^(?:new\s+|urgent\s+|upcoming\s+|critical\s+)?(?:$BRACKET_ALT)\s+(?:(?:pr|pull\s+request)\s+(?:review(?:\s+request(?:ed)?)?|merged|approved|comment|closed|opened)|(?:issue|ticket)\s+(?:assigned|comment|closed|opened|mention|updated)|message|dm|direct\s+message|mention|notification|alert|thread\s+reply|reply|ping|ticket|email|mail|invite|invitation|reminder|meeting|event|comment|review(?:\s+request(?:ed)?)?|pr|pull\s+request|issue|assigned|merged|approved|release|shared|incident|error|warning|outage|monitor\s+down|resolved|triggered|deploy(?:ment)?\s+(?:failed|ready|succeeded)|deployed|build\s+(?:failed|passed)|ci\s+(?:failed|passed)|workflow\s+failed|payment(?:\s+failed)?|failed\s+payment|dispute|chargeback|refund|order|invoice|lead|deal)\b"""),
        // 3. "New email from …" / "Urgent email from …" / "New text message from …" / "New SMS from …"
        rx("""^(?:new|urgent)\s+(?:text\s+message|email|mail|gmail|outlook|text|sms|imessage|dm|direct\s+message|voicemail|missed\s+call)\b"""),
        // 4. "Missed call from …" / "Voicemail from …" / "Meeting in 10 min …" / "Upcoming meeting …"
        rx("""^(?:(?:new\s+)?(?:missed\s+call|voicemail)\b|(?:upcoming\s+)?(?:meeting|event|call)\s+(?:starting\s+|starts\s+)?in\s+\d+\s*(?:m|min|mins|minute|minutes|h|hr|hour|hours)\b|upcoming\s+(?:meeting|event)\s*(?:[:—–-]|in\b))"""),
        // 5. "Slack · Dana Reyes · #launch" / "Gmail · Alex Rivera · 11:03 AM"
        rx("""^(?:$PLAIN_ALT)\s*[·|•]\s*\S"""),
        // 6. "Slack — Dana Reyes in #launch" / "Sentry — Production" (checked further so prose definitions never match)
        rx("""^(?:$PLAIN_ALT)\s*[—–-]\s*\S"""),
        // 7. Natural person-action lead: "Dana Reyes mentioned you in #launch on Slack:", "Alex Rivera emailed you:"
        rx("""^[A-Za-z0-9][^\n:]{0,50}?\s+(?:sent(?:\s+you)?\s+a\s+(?:$BRACKET_ALT)\s+(?:message|dm|direct\s+message|email|text)|(?:dm['’]?d|messaged|pinged|mentioned)\s+you\s+(?:(?:in\s+#[^\s,;:]+\s+)?on\s+(?:$BRACKET_ALT)|on\s+(?:$BRACKET_ALT)(?:\s+in\s+#[^\s,;:]+)?)|emailed\s+you(?:\s+(?:on|via)\s+(?:gmail|outlook|apple\s+mail))?|texted\s+you(?:\s+(?:on|via)\s+(?:imessage|messages|whatsapp|signal|sms))?|requested\s+your\s+review\s+(?:on|in)\s+(?:github|gitlab)|assigned\s+(?:you|[^\s]+)\s+(?:to\s+you\s+)?(?:on|in)\s+(?:linear|jira|github|gitlab|asana)|commented\s+on\s+[^\n:]{1,40}\s+(?:on|in)\s+(?:github|gitlab|linear|jira|notion|figma|google\s+docs)|left\s+(?:you\s+)?a\s+voicemail|invited\s+you\s+to\b)"""),
    )

    /** Brief one-line intros bots put before one or more notification blocks. */
    private val INTRO_LEAD = rx(
        """^(?:heads?\s+up|fyi|just\s+in|update|alert|ping|while\s+you\s+were\s+away|here(?:'s| is| are)\s+(?:what\s+came\s+in|\d+\s+new|the\s+latest|a\s+new)|you\s+(?:got|have)\s+(?:\d+|a)\s+(?:new\s+)?(?:notifications?|alerts?|messages?|emails?|updates?|slack|discord|github|calendar|linear)|new\s+(?:alert|notification|inbox|updates?))\b""",
    )

    private val KV_FIELD = rx(
        """^\s*(?:[-*•]\s*)?(?:\*\*)?(app|platform|source|service|workspace|team|server|org|account|from|sender|author|organizer|caller|customer|channel|in|where|room|repo|repository|project|location|time|when|timestamp|at|date|subject|title|event|meeting|issue|pr|ticket|status|priority|severity|branch|environment|env|amount|due|duration|attendees|events|assignee|order|invoice|reason|badge|kind|type|note|bot\s+note|context|commentary|preview|actual\s+message|original\s+message|quote|excerpt|message|text|body|notes|summary|transcript|error|attachment|file|link|url|permalink|join)(?:\*\*)?\s*:\s*(.+)$""",
    )

    private val CHANNEL_TOKEN = rx("""(?:^|\s)(#[a-z0-9][a-z0-9._-]{0,60})\b""")
    private val ISSUE_KEY = rx("""(?:^|\s)([A-Z]{2,10}-\d{1,6}|[a-z0-9_.-]+/[a-z0-9_.-]+#\d{1,6}|#\d{1,6})\b""", ci = false)
    private val REPO_REF = rx("""(?:^|\s)([a-z0-9_.-]+/[a-z0-9_.-]+#\d{1,6})\b""", ci = false)
    private val PAREN_META = rx("""\(([^()\n]{2,40})\)\s*:?\s*$""", ci = false)
    private val TIME_VALUE = rx(
        """^(?:\d{1,2}:\d{2}(?:\s*[ap]m)?(?:\s*[–—-]\s*\d{1,2}:\d{2}(?:\s*[ap]m)?)?(?:\s+[A-Z]{2,4})?|\d+\s*(?:s|sec|secs|m|min|mins|h|hr|hrs)\s+ago|in\s+\d+\s*(?:m|min|mins|h|hr|hrs)|just\s+now|(?:today|yesterday|tomorrow)(?:\s+(?:at\s+)?\d{1,2}:\d{2}(?:\s*[ap]m)?)?|(?:mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{1,2}(?:,\s*\d{1,2}:\d{2}(?:\s*[ap]m)?)?)$""",
    )
    private val HR_LINE = rx("""^\s*(?:---+|\*\*\*+|___+)\s*$""", ci = false)
    private val TABLE_RULE = rx("""(?m)^\s*\|?[-: ]+\|[-: |]+$""", ci = false)

    private fun extractBatchUncached(text: String): ExtractedPlainTextBatch? {
        if (text.contains("```") || text.contains("~~~") || text.contains("::preview") || text.contains("#page:")) return null
        if (TABLE_RULE.t(text)) return null

        val rawLines = text.replace("\r\n", "\n").split("\n")
        if (rawLines.isEmpty()) return null

        // The first line saying the bot did something, found nothing, or how to set something up: no alert.
        rawLines.firstOrNull { ts(it).isNotEmpty() }?.let { if (NON_ALERT_LEAD.t(cleanHeaderCandidate(it))) return null }

        // Two or more explicit notification sections.
        tryExtractMultipleAlerts(rawLines)?.let { return it }
        // Two or more natural-prose alerts (each ending in an action link).
        tryExtractMultipleNaturalAlerts(rawLines)?.let { return it }

        // A document in sections (`---`) is never one alert card.
        if (rawLines.any { HR_LINE.t(it) }) return null

        // Two or more headers that didn't split into cards stay a plain bubble, never one card that hands every
        // alert to the first sender.
        val headerLines = rawLines.filter { l ->
            val t = ts(l)
            t.isNotEmpty() && !t.startsWith(">") && isExplicitStructuredHeader(cleanHeaderCandidate(t))
        }
        if (headerLines.size >= 2) return null

        if (over(text, MAX_PLAIN_TEXT_CHARS)) return null
        extractSinglePlainText(rawLines)?.let { return ExtractedPlainTextBatch(it.before, listOf(it.alert), it.after) }
        extractNaturalProseAlert(rawLines)?.let { return ExtractedPlainTextBatch(it.before, listOf(it.alert), it.after) }
        return null
    }

    /** 2..MAX_BATCH_CARDS notifications separated by `---` or blank lines before distinct explicit headers. */
    private fun tryExtractMultipleAlerts(lines: List<String>): ExtractedPlainTextBatch? {
        val headerStarts = ArrayList<Int>()
        for (idx in lines.indices) {
            val raw = ts(lines[idx])
            if (raw.isEmpty() || raw.startsWith(">")) continue
            // At the top, or after a blank line or a rule (line 1 may follow a short intro on line 0).
            if (idx > 0) {
                val prev = ts(lines[idx - 1])
                if (prev.isNotEmpty() && !HR_LINE.t(prev)) {
                    if (!(idx == 1 && INTRO_LEAD.t(cleanHeaderCandidate(prev)))) continue
                }
            }
            if (isExplicitStructuredHeader(cleanHeaderCandidate(raw))) headerStarts += idx
        }
        if (headerStarts.size < 2 || headerStarts.size > MAX_BATCH_CARDS) return null

        val before = tw(lines.subList(0, headerStarts[0]).filter { !HR_LINE.t(it) }.joinToString("\n"))
        if (before.isNotEmpty() && (count(before) > 160 || NON_ALERT_LEAD.t(cleanHeaderCandidate(before)))) return null

        val alerts = ArrayList<Alert>()
        var trailingAfter = ""
        for (i in headerStarts.indices) {
            val start = headerStarts[i]
            val end = if (i + 1 < headerStarts.size) headerStarts[i + 1] else lines.size
            val slice = lines.subList(start, end).toMutableList()
            while (slice.isNotEmpty() && (ts(slice.last()).isEmpty() || HR_LINE.t(slice.last()))) slice.removeAt(slice.size - 1)
            // A rule still inside the slice means a non-alert section between cards.
            if (slice.any { HR_LINE.t(it) }) return null
            val parsed = extractSinglePlainText(slice) ?: return null
            // Middle cards never swallow unparsed trailing prose (a mixed essay stays whole).
            if (i + 1 < headerStarts.size && parsed.after.isNotEmpty()) return null
            alerts += parsed.alert
            if (i + 1 == headerStarts.size) trailingAfter = parsed.after
        }
        if (alerts.size < 2) return null
        return ExtractedPlainTextBatch(if (MessageAlertCards.isReadyBoilerplate(before)) "" else before, alerts,
            if (MessageAlertCards.isReadyBoilerplate(trailingAfter)) "" else trailingAfter)
    }

    // ---- Natural-prose alerts ----

    private val URGENT_LEAD_ICONS = setOf("⚡", "🚨", "⚠️", "⚠", "🔴", "❗", "‼️", "🔥")
    private val ALERT_LEAD_ICONS = setOf(
        "⚡", "🚨", "⚠️", "⚠", "🔴", "🟠", "❗", "‼️", "🔥",
        "🔔", "💬", "📩", "📨", "📧", "📅", "📆", "⏰", "📞", "💳", "📣", "📢", "🆕", "🟣",
    )

    private val NATURAL_NON_ALERT_LEAD = rx(
        """^(?:here(?:'s| is| are)\s+the\s+link|you\s+can\s+find|we\s+decided|for\s+context|see\s+|check\s+out\s+|take\s+a\s+look|as\s+discussed|earlier\s+we|your\s+inbox(?:es)?\s+(?:are|is)|i\s+(?:archived|fixed|found\s+(?:a|the|this)\s+(?:article|doc|page|repo|file|guide)))\b""",
    )

    private val ACTION_CTA_LABEL = rx(
        """^(?:open|view|join|go\s+to|see)\s+(?:dm|direct\s+message|thread|message|chat|channel|email|mail|inbox|pr|pull\s+request|issue|ticket|alert|incident|deploy|deployment|build|event|meeting|call|zoom|meet|dispute|payment|order|in\s+[a-z0-9 ]{2,24}|on\s+[a-z0-9 ]{2,24}|this\s+(?:dm|thread|message|email|pr|issue|ticket|alert|event))$""",
    )

    private val STRONG_MESSAGE_CTA = rx(
        """^(?:open\s+(?:dm|direct\s+message|thread|message|email|mail)|open\s+in\s+(?:slack|gmail|spark|outlook|discord|teams|linear|github|jira|notion)|view\s+(?:alert|incident|pr|issue|ticket)|join\s+(?:zoom|meet|meeting|call))$""",
    )

    private val NATURAL_ALERT_CUE = rx(
        """\b(?:is\s+(?:waiting|asking|checking|looking|following\s+up)|waiting\s+(?:on|for)|pinged|messaged|dm['’]?d|dmed|replied|responded|followed\s+up|asked(?:\s+you|\s+about|\s+for|\s+in|\s+on)?|mentioned\s+you|tagged\s+you|sent\s+you|sent\s+an?\s+(?:dm|message|email|slack|note|file|link)|emailed(?:\s+(?:you|about|regarding|to|with|over))?|texted\s+you|left\s+(?:you\s+)?a\s+(?:comment|message|voicemail|note)|missed\s+(?:a\s+)?call|wants\s+to\s+know|needs\s+(?:your|a|the|it|to)|checking\s+in|reached\s+out|wrote\s+in|posted\s+in|starts?\s+in\s+\d+|starting\s+in\s+\d+|coming\s+up\s+in|requested\s+your\s+review|review\s+requested|assigned\s+(?:to\s+you|you)|build\s+failed|deploy(?:ment)?\s+failed|ci\s+failed|checks?\s+failed|alert\s+triggered|error\s+spike|is\s+down|outage|incident|dispute|chargeback|payment\s+failed)\b""",
    )

    /** The bot telling of its own work ("I opened a draft PR", "we've sent it") is no incoming alert. */
    private val SELF_WORK = rx(
        """\b(?:I|[Ww]e)(?:['’]ve|['’]ll|\s+have|\s+just|\s+also)?\s+(?:opened|created|drafted|sent|posted|made|fixed|updated|pushed|merged|wrote|added|filed|scheduled|moved|shared|replied|emailed|booked|started)\b""",
        ci = false,
    )

    /** A reply that opens on the user or the bot ("You asked about…", "Here's the…") is the bot talking. */
    private val SELF_LEAD_WORDS = setOf("you", "i", "we", "it", "i've", "i'll", "i'm", "we've", "we'll", "we're", "here's")

    private val NATURAL_LEAD_PERSON = rx(
        """^(?:\*\*)?([A-Z][a-zA-Z'’-]+(?:\s+[A-Z][a-zA-Z'’-]+){0,2})(?:\*\*)?(?:\s*\([^()\n]{1,32}\))?\s+(?:is\s+(?:waiting|asking|checking|looking|following\s+up)|waiting|pinged|messaged|dm['’]?d|dmed|replied|responded|followed\s+up|asked|mentioned|tagged|sent|emailed|texted|left|wants|needs|reached\s+out|wrote|posted|requested|assigned|approved|commented|invited|called|just\s+(?:sent|emailed|messaged|pinged|replied|asked|posted|left|commented))\b""",
        ci = false,
    )

    private val NON_PERSON_LEAD_WORDS = setOf(
        "your", "the", "this", "that", "new", "build", "deploy", "deployment", "meeting", "event", "call",
        "design", "sprint", "weekly", "daily", "monthly", "alert", "error", "check", "checks", "payment",
        "order", "invoice", "ticket", "issue", "system", "service", "server", "urgent", "reminder",
        "heads", "quick", "just", "here", "please", "production", "staging", "slack", "gmail", "discord",
        "github", "gitlab", "linear", "sentry", "stripe", "vercel", "pagerduty", "datadog", "calendar",
        "zoom", "notion", "figma", "jira", "teams", "outlook", "email", "imessage", "whatsapp", "telegram",
        // The user and the bot are never the sender of an incoming alert.
        "you", "i", "we", "it", "i've", "here's", "i'll", "we've",
    )

    /** 2..MAX_BATCH_CARDS natural-prose alerts separated by blank lines or `---`, each self-contained. */
    private fun tryExtractMultipleNaturalAlerts(lines: List<String>): ExtractedPlainTextBatch? {
        val blocks = ArrayList<List<String>>()
        var current = ArrayList<String>()
        for (line in lines) {
            val trimmed = ts(line)
            if (trimmed.isEmpty() || HR_LINE.t(trimmed)) {
                if (current.isNotEmpty()) { blocks += current; current = ArrayList() }
            } else current += line
        }
        if (current.isNotEmpty()) blocks += current
        if (blocks.size < 2 || blocks.size > MAX_BATCH_CARDS + 2) return null

        var before = ""
        var startIdx = 0
        blocks.firstOrNull()?.let { firstBlock ->
            val firstText = tw(firstBlock.joinToString("\n"))
            if (firstBlock.size == 1 && count(firstText) <= 140 && INTRO_LEAD.t(cleanHeaderCandidate(firstText)) &&
                extractNaturalProseAlert(firstBlock) == null) {
                before = firstText
                startIdx = 1
            }
        }
        val alertBlocks = blocks.subList(startIdx, blocks.size)
        if (alertBlocks.size < 2 || alertBlocks.size > MAX_BATCH_CARDS) return null

        val alerts = ArrayList<Alert>()
        for (block in alertBlocks) {
            val parsed = extractNaturalProseAlert(block)
            if (parsed == null || parsed.before.isNotEmpty() || parsed.after.isNotEmpty()) return null
            alerts += parsed.alert
        }
        if (alerts.size < 2) return null
        return ExtractedPlainTextBatch(if (MessageAlertCards.isReadyBoilerplate(before)) "" else before, alerts, "")
    }

    private val ITEM_REF_HEADER = rx(
        """^(?:#(\d{1,6}))\s*[·•—–|/-]\s*([A-Z][a-zA-Z'’-]+(?:\s+[A-Z][a-zA-Z'’-]+){0,2})(?:\s*[·•—–|/-]\s*(.+))?$""",
        ci = false,
    )

    private val PREVIEW_LABEL_LINE = rx(
        """^\s*(?:[-*•]\s*)?(?:\*\*)?(?:actual\s+message|original\s+message|message\s+preview|message|preview|quote|excerpt|they\s+wrote|he\s+wrote|she\s+wrote|says|wrote)(?:\*\*)?\s*:\s*(.*)$""",
    )

    private val STANDALONE_QUOTED_LINE = rx("""^\s*(?:[“"]([^”"\n]{8,})[”"])\s*$""", ci = false)

    /**
     * Natural-prose lines as (note: the bot's words, preview: the external message) when the bot included a verbatim
     * excerpt (a `>` quote, a `Message:` / `Preview:` / `Quote:` line, or a standalone quoted line beside its words);
     * (prose, "") when only the bot's words are there.
     */
    private fun splitNaturalNoteAndPreview(lines: List<String>): Pair<String, String> {
        // 1. Quote lines are the message.
        if (lines.any { ts(it).startsWith(">") }) {
            val quoteLines = ArrayList<String>()
            val noteLines = ArrayList<String>()
            for (raw in lines) {
                val t = ts(raw)
                if (t.startsWith(">")) quoteLines += if (t.startsWith("> ")) t.substring(2) else t.substring(1)
                else noteLines += raw
            }
            // Drop a bare label line introducing the quote ("Actual message:", "Message:").
            while (noteLines.isNotEmpty()) {
                val last = ts(noteLines.last())
                if (last.isEmpty() || PREVIEW_LABEL_LINE.g(last)?.get(1)?.let { ts(it).isEmpty() } == true) noteLines.removeAt(noteLines.size - 1) else break
            }
            while (noteLines.isNotEmpty() && ts(noteLines.first()).isEmpty()) noteLines.removeAt(0)
            val preview = unwrapOuterQuotes(tw(quoteLines.joinToString("\n")))
            val note = tw(noteLines.joinToString("\n"))
            if (preview.isNotEmpty()) return note to preview
        }

        // 2. A labelled preview line (`Message: "…"`, `Preview: …`, `Quote: …`, `Actual message: …`).
        val labelIdx = lines.indexOfFirst { l -> PREVIEW_LABEL_LINE.g(l)?.get(1)?.let { ts(it).isNotEmpty() } == true }
        if (labelIdx >= 0) {
            val firstVal = PREVIEW_LABEL_LINE.g(lines[labelIdx])?.get(1)
            if (firstVal != null) {
                val previewParts = arrayListOf(ts(firstVal))
                var endIdx = labelIdx + 1
                while (endIdx < lines.size) {
                    val trimmed = ts(lines[endIdx])
                    if (trimmed.isEmpty()) break
                    if (PREVIEW_LABEL_LINE.t(trimmed)) break
                    previewParts += trimmed
                    endIdx++
                }
                val noteLines = lines.subList(0, labelIdx).toMutableList()
                if (endIdx < lines.size) noteLines += lines.subList(endIdx, lines.size)
                val preview = unwrapOuterQuotes(tw(previewParts.joinToString("\n")))
                val note = tw(noteLines.joinToString("\n"))
                if (preview.isNotEmpty()) return note to preview
            }
        }

        // 3. A standalone double-quoted line beside the bot's words (2+ non-empty lines).
        val nonEmpty = lines.indices.filter { ts(lines[it]).isNotEmpty() }
        if (nonEmpty.size >= 2) {
            val quoteIdx = nonEmpty.firstOrNull { STANDALONE_QUOTED_LINE.t(lines[it]) }
            val inner = quoteIdx?.let { STANDALONE_QUOTED_LINE.g(lines[it])?.get(1)?.let(::tw) }
            if (quoteIdx != null && !inner.isNullOrEmpty()) {
                val note = tw(lines.filterIndexed { idx, _ -> idx != quoteIdx }.joinToString("\n"))
                if (note.isNotEmpty()) return note to inner
            }
        }

        return tw(lines.joinToString("\n")) to ""
    }

    private val BULLET = rx("""^\s*(?:[-•]|\*(?!\*))\s+""", ci = false)

    /**
     * A natural alert from the bot ("⚡ Dana Reyes is waiting on Slack for …\n[Open DM](https://…)") that tells of an
     * incoming message or event and ends with an action link, or carries an alert icon and an incoming cue.
     */
    private fun extractNaturalProseAlert(rawLines: List<String>): ExtractedPlainText? {
        var lines = rawLines.toMutableList()
        while (lines.isNotEmpty() && ts(lines.first()).isEmpty()) lines.removeAt(0)
        while (lines.isNotEmpty() && ts(lines.last()).isEmpty()) lines.removeAt(lines.size - 1)
        if (lines.isEmpty()) return null

        val joined = lines.joinToString("\n")
        if (over(joined, 1600)) return null

        // Long essays stay plain (at most 4 paragraphs, so the bot's words and a quote fit).
        val paragraphCount = joined.split("\n\n").count { tw(it).isNotEmpty() }
        if (paragraphCount > 4) return null

        val firstLine = ts(lines[0])
        val cleanFirst = cleanHeaderCandidate(firstLine)
        if (NON_ALERT_LEAD.t(cleanFirst) || NATURAL_NON_ALERT_LEAD.t(cleanFirst)) return null

        // An optional one-line intro before an alert paragraph led by an icon.
        var before = ""
        if (lines.size >= 2 && INTRO_LEAD.t(cleanFirst) && !startsWithAlertIcon(firstLine)) {
            val rel = lines.subList(1, lines.size).indexOfFirst { ts(it).isNotEmpty() }
            if (rel >= 0 && startsWithAlertIcon(ts(lines[rel + 1]))) {
                before = firstLine
                lines = lines.subList(rel + 1, lines.size).toMutableList()
            }
        }

        // A leading list bullet on a single-item block (a bulleted digest item) comes off.
        val first = lines.first()
        val bullet = BULLET.find(first)
        if (bullet != null && lines.drop(1).none { BULLET.t(it) }) {
            val stripped = first.substring(bullet.range.last + 1)
            if (ts(stripped).isNotEmpty()) lines[0] = stripped
        }

        val leadLine = ts(lines[0])
        val hasUrgentIcon = startsWithUrgentIcon(leadLine)
        val hasAlertIcon = startsWithAlertIcon(leadLine)

        val extractedLink = extractTrailingActionLink(lines, allowBareServiceURL = hasAlertIcon)
        var bodyLines = (extractedLink?.first ?: lines).toMutableList()
        val link = extractedLink?.second
        val isStrongCTA = link?.let { STRONG_MESSAGE_CTA.t(it.title) } ?: false

        // An optional numbered item header (`#1920 · Dana Reyes · Acme Slack`).
        val refMeta = ArrayList<MetaField>()
        var headerFrom = ""
        var headerSourceHint = ""
        val ref = if (bodyLines.size >= 2) ITEM_REF_HEADER.g(cleanHeaderCandidate(bodyLines[0])) else null
        if (ref != null) {
            val g: List<String?> = ref
            val refNum = g[1]
            val person = g[2]
            if (refNum != null && person != null) {
                val trimmedPerson = ts(person)
                val firstWord = words(trimmedPerson).firstOrNull()?.lowercase() ?: ""
                if (trimmedPerson.isNotEmpty() && firstWord !in NON_PERSON_LEAD_WORDS) {
                    headerFrom = trimmedPerson
                    refMeta += MetaField("", "#$refNum")
                    headerSourceHint = ts(g[3] ?: "")
                    bodyLines.removeAt(0)
                    while (bodyLines.isNotEmpty() && ts(bodyLines.first()).isEmpty()) bodyLines.removeAt(0)
                }
            }
        }

        if (bodyLines.isEmpty()) return null
        val (splitNote, splitPreview) = splitNaturalNoteAndPreview(bodyLines)
        val rawNote = stripLeadingEmojiOnly(splitNote)
        val rawPreview = tw(splitPreview)
        val combinedText = listOf(rawNote, rawPreview).filter { it.isNotEmpty() }.joinToString("\n")
        if (combinedText.isEmpty()) return null

        val plainForMatch = stripMarkdownInline(listOf(headerSourceHint, combinedText).filter { it.isNotEmpty() }.joinToString("\n"))
        val hasAlertCue = NATURAL_ALERT_CUE.t(plainForMatch) || rawPreview.isNotEmpty()

        // The bot talking about the user or its own work stays a bubble whatever link it ends with; only an alert
        // icon says otherwise.
        if (!hasAlertIcon) {
            val lead = whiteWords(stripMarkdownInline(rawNote)).firstOrNull()
                ?.let { w -> w.lowercase().replace("’", "'").trim(::isPunctuation) } ?: ""
            if (lead in SELF_LEAD_WORDS || SELF_WORK.t(plainForMatch)) return null
        }

        // The app from the link, the header's hint or the words; never from a link's label alone.
        var app = ""
        link?.url?.let { service(it) }?.let { app = it.canonical }
        if (app.isEmpty() && headerSourceHint.isNotEmpty()) {
            app = firstMentionedService(headerSourceHint)?.canonical ?: service(headerSourceHint)?.canonical ?: ""
        }
        if (app.isEmpty()) app = firstMentionedService(plainForMatch)?.canonical ?: ""
        if (app.isEmpty() && link != null) {
            val title = link.title.lowercase()
            if (title.contains("email") || title.contains("mail")) app = "Email"
            else if (title.contains("meeting") || title.contains("call")) app = "Calendar"
        }
        if (app.isEmpty()) return null

        // The sender: the header's person, else a leading capitalised name followed by an incoming-alert verb.
        var from = headerFrom
        if (from.isEmpty()) {
            val candidate = NATURAL_LEAD_PERSON.g(rawNote)?.get(1)
            if (candidate != null) {
                val trimmedName = ts(candidate)
                val firstWord = words(trimmedName).firstOrNull()?.lowercase()?.replace("’", "'") ?: ""
                if (trimmedName.isNotEmpty() && firstWord !in NON_PERSON_LEAD_WORDS) from = trimmedName
            }
        }

        // With a trailing action link: an alert icon, an unmistakable action label, or a sender. Without one: an
        // alert icon, an incoming cue and a short alert.
        if (link != null) {
            if (!(hasAlertIcon || isStrongCTA || from.isNotEmpty())) return null
        } else {
            if (!(hasAlertIcon && hasAlertCue && !over(joined, 850))) return null
        }

        val def = service(app)
        app = def?.canonical ?: app
        var workspace = link?.let { MessageAlertCards.slackWorkspace(it.url) } ?: ""
        if (workspace.isEmpty() && headerSourceHint.isNotEmpty()) {
            val trimmedHint = trimSet(headerSourceHint.replace(app, "", ignoreCase = true), "·•—–-()")
            if (trimmedHint.isNotEmpty() && count(trimmedHint) <= 40) workspace = trimmedHint
        }

        // The place: DM / Thread / #channel / owner/repo#N; never a bare KEY-123 ("GPT-4" is no channel).
        var place = ""
        if (link != null) {
            val lLower = link.title.lowercase()
            if (lLower.contains("dm") || lLower.contains("direct message") || (link.url.path ?: "").contains("/archives/D")) place = "DM"
            else if (lLower.contains("thread")) place = "Thread"
        }
        if (place.isEmpty()) CHANNEL_TOKEN.g(" $plainForMatch")?.get(1)?.let { ch ->
            val candidate = cleanPlace(ch)
            // A pure number like `#1920` is an item, not a channel.
            if (!dropFirstChar(candidate).all { it.isDigit() }) place = candidate
        }
        if (place.isEmpty()) REPO_REF.g(" $plainForMatch")?.get(1)?.let { place = cleanPlace(it) }

        // Badge and severity. Incident and Urgent come only from an urgent icon, never a word mid-sentence.
        val lowerPlain = plainForMatch.lowercase()
        val badge = when {
            lowerPlain.contains("build failed") || lowerPlain.contains("ci failed") || lowerPlain.contains("checks failed") -> "CI Failed"
            lowerPlain.contains("deploy failed") || lowerPlain.contains("deployment failed") -> "Deploy Failed"
            lowerPlain.contains("dispute") || lowerPlain.contains("chargeback") -> "Dispute"
            hasUrgentIcon && (lowerPlain.contains("incident") || lowerPlain.contains("outage") || lowerPlain.contains("is down")) -> "Incident"
            hasUrgentIcon -> "Urgent"
            lowerPlain.contains("requested your review") || lowerPlain.contains("review requested") -> "Review"
            lowerPlain.contains("assigned to you") || lowerPlain.contains("assigned you") -> "Assigned"
            lowerPlain.contains("starts in ") || lowerPlain.contains("starting in ") -> "Reminder"
            place == "DM" -> "DM"
            place == "Thread" -> "Thread"
            else -> ""
        }

        val normalizedBadge = MessageAlertCards.normalizeBadge(badge)
        val category = def?.category ?: Category.GENERAL

        // The external message's words go to `body`, the bot's to `note`. An automated event (ops, calendar,
        // commerce, calls) with no separate quote is its own preview; a person's message without a quote stays the
        // bot's note.
        val finalNote: String
        var finalBody: String
        if (rawPreview.isNotEmpty()) { finalNote = rawNote; finalBody = rawPreview }
        else if (category == Category.OPS || category == Category.CALENDAR || category == Category.COMMERCE || category == Category.CALL) { finalNote = ""; finalBody = rawNote }
        else { finalNote = rawNote; finalBody = "" }
        if (app == "Slack" && finalBody.isNotEmpty()) finalBody = MessageAlertCards.cleanSlackMrkdwn(finalBody)

        val severity = MessageAlertCards.inferSeverity(normalizedBadge, category, "", listOf(finalBody, finalNote).filter { it.isNotEmpty() }.joinToString(" "))
        val action = MessageAlertCards.defaultAction(category, severity, normalizedBadge, def)

        val idSeed = finalBody.ifEmpty { finalNote }
        val alertFrom = CardText.prefix(from, 100)
        val alertPlace = CardText.prefix(place, 100)
        val alert = Alert(
            id = MessageAlertCards.id(app, from, place, idSeed), app = app, workspace = CardText.prefix(workspace, 60),
            from = alertFrom, place = alertPlace, `when` = "", badge = normalizedBadge, title = "", note = finalNote, body = finalBody,
            category = category, severity = severity, meta = refMeta,
            link = link?.let { Link(MessageAlertCards.linkTitle(it.title, app, it.url), it.url) },
            replyTo = ReplyTo(app, alertFrom, alertPlace), action = action,
        )
        return ExtractedPlainText(if (MessageAlertCards.isReadyBoilerplate(before)) "" else before, alert, "")
    }

    private fun startsWithUrgentIcon(line: String): Boolean = firstChar(ts(line)) in URGENT_LEAD_ICONS
    private fun startsWithAlertIcon(line: String): Boolean = firstChar(ts(line)) in ALERT_LEAD_ICONS

    private fun stripLeadingEmojiOnly(text: String): String {
        var s = tw(text)
        while (s.isNotEmpty()) {
            val f = firstChar(s)
            if (f in ALERT_LEAD_ICONS || f == " " || f == "\t") s = s.substring(f.length) else break
        }
        return tw(s)
    }

    private val PREP_SKIP = setOf("text", "mail", "front", "monday", "signal", "phone")
    private val BARE_SKIP = setOf("email", "messages", "calendar", "signal", "phone", "front", "monday", "spark")

    /** The service a sentence names: "on Slack", "in Gmail", "via Discord" first, then a long alias anywhere (whole words). */
    private fun firstMentionedService(text: String): MessageAlertCards.ServiceDef? {
        val words = MessageAlertCards.wordTokens(text)
        for (prep in listOf("on", "in", "via", "from")) {
            for ((def, aliases) in MessageAlertCards.ALIAS_TOKENS) for ((alias, run) in aliases) {
                if (count(alias) >= 4 && alias !in PREP_SKIP && run.isNotEmpty() && MessageAlertCards.containsRun(words, listOf(prep) + run)) return def
            }
        }
        for ((def, aliases) in MessageAlertCards.ALIAS_TOKENS) for ((alias, run) in aliases) {
            if (count(alias) >= 5 && alias !in BARE_SKIP && run.isNotEmpty() && MessageAlertCards.containsRun(words, run)) return def
        }
        return null
    }

    private fun trimTrailingBlank(lines: MutableList<String>): MutableList<String> {
        while (lines.isNotEmpty() && ts(lines.last()).isEmpty()) lines.removeAt(lines.size - 1)
        return lines
    }

    /** The action link a natural alert ends with, and the lines without it. */
    private fun extractTrailingActionLink(lines: List<String>, allowBareServiceURL: Boolean): Pair<List<String>, Link>? {
        val lastIdx = lines.indexOfLast { ts(it).isNotEmpty() }
        if (lastIdx < 0) return null
        var lastTrimmed = ts(lines[lastIdx])
        if (lastTrimmed.endsWith(").")) lastTrimmed = lastTrimmed.dropLast(1)

        // 1. A markdown action link alone on the last line: `[Open DM](https://…)`.
        val cleanLast = cleanHeaderCandidate(lastTrimmed)
        ANY_MARKDOWN_LINK.find(cleanLast)?.let { m ->
            val url = CardText.https(m.groupValues[2])
            if (m.value == cleanLast && url != null) {
                val label = ts(m.groupValues[1])
                if (ACTION_CTA_LABEL.t(label) || (service(url) != null && count(label) <= 36)) {
                    val remaining = trimTrailingBlank(lines.subList(0, lastIdx).toMutableList())
                    if (remaining.isNotEmpty()) return remaining to Link(label, url)
                }
            }
        }

        // 2. A bare known-service link alone on the last line (when an alert icon leads).
        if (allowBareServiceURL) standaloneServiceBareLink(lastTrimmed, "")?.let { bare ->
            val remaining = trimTrailingBlank(lines.subList(0, lastIdx).toMutableList())
            if (remaining.isNotEmpty()) return remaining to bare
        }

        // 3. A markdown action link at the very end of the last line: `… [Open DM](https://…)`.
        ANY_MARKDOWN_LINK.findAll(lastTrimmed).lastOrNull()?.let { m ->
            val url = CardText.https(m.groupValues[2])
            if (m.range.last + 1 == lastTrimmed.length && url != null) {
                val label = ts(m.groupValues[1])
                if (ACTION_CTA_LABEL.t(label) || (service(url) != null && count(label) <= 36)) {
                    val prefix = trimSet(lastTrimmed.substring(0, m.range.first), "·—–-")
                    val remaining = lines.subList(0, lastIdx).toMutableList()
                    if (prefix.isNotEmpty()) remaining += prefix
                    if (remaining.isNotEmpty()) return remaining to Link(label, url)
                }
            }
        }

        // 4. An action link ending an earlier paragraph, followed by 1–2 short linkless paragraphs of the bot's own.
        val paraRanges = ArrayList<IntRange>()
        var pStart: Int? = null
        for (i in lines.indices) {
            if (ts(lines[i]).isEmpty()) {
                pStart?.let { paraRanges += it until i; pStart = null }
            } else if (pStart == null) pStart = i
        }
        pStart?.let { paraRanges += it until lines.size }
        if (paraRanges.size in 2..3) {
            for (pIdx in paraRanges.size - 2 downTo 0) {
                val tailJoined = lines.subList(paraRanges[pIdx + 1].first, lines.size).joinToString("\n")
                if (ANY_HTTPS_URL.t(tailJoined) || ANY_MARKDOWN_LINK.t(tailJoined)) break

                val endLineIdx = paraRanges[pIdx].last
                var candidate = ts(lines[endLineIdx])
                if (candidate.endsWith(").")) candidate = candidate.dropLast(1)

                var matched: Pair<String?, Link>? = null
                val cleanCand = cleanHeaderCandidate(candidate)
                val whole = ANY_MARKDOWN_LINK.find(cleanCand)
                val wholeUrl = whole?.let { CardText.https(it.groupValues[2]) }
                if (whole != null && whole.value == cleanCand && wholeUrl != null && service(wholeUrl) != null) {
                    val label = ts(whole.groupValues[1])
                    if (ACTION_CTA_LABEL.t(label)) matched = null to Link(label, wholeUrl)
                } else {
                    val last = ANY_MARKDOWN_LINK.findAll(candidate).lastOrNull()
                    val lastUrl = last?.let { CardText.https(it.groupValues[2]) }
                    if (last != null && last.range.last + 1 == candidate.length && lastUrl != null && service(lastUrl) != null) {
                        val label = ts(last.groupValues[1])
                        if (ACTION_CTA_LABEL.t(label)) {
                            val prefix = trimSet(candidate.substring(0, last.range.first), "·—–-")
                            matched = prefix.ifEmpty { null } to Link(label, lastUrl)
                        }
                    }
                }

                if (matched != null) {
                    val remaining = lines.toMutableList()
                    val replacement = matched.first
                    if (replacement != null) remaining[endLineIdx] = replacement
                    else {
                        remaining.removeAt(endLineIdx)
                        if (endLineIdx > 0 && endLineIdx < remaining.size && ts(remaining[endLineIdx - 1]).isEmpty() && ts(remaining[endLineIdx]).isEmpty()) {
                            remaining.removeAt(endLineIdx)
                        }
                    }
                    while (remaining.isNotEmpty() && ts(remaining.first()).isEmpty()) remaining.removeAt(0)
                    trimTrailingBlank(remaining)
                    if (remaining.isNotEmpty()) return remaining to matched.second
                }
            }
        }
        return null
    }

    // ---- One structured notification ----

    private fun extractSinglePlainText(rawLines: List<String>): ExtractedPlainText? {
        val joined = rawLines.joinToString("\n")
        if (tw(joined).isEmpty()) return null

        rawLines.firstOrNull { ts(it).isNotEmpty() }?.let { if (NON_ALERT_LEAD.t(cleanHeaderCandidate(it))) return null }

        // Where the notification begins (line 0, or after 1–2 short intro lines).
        var headerIndex: Int? = null
        for (idx in 0 until minOf(rawLines.size, 4)) {
            val line = ts(rawLines[idx])
            if (line.isEmpty()) continue
            val clean = cleanHeaderCandidate(line)
            if (isExplicitStructuredHeader(clean)) { headerIndex = idx; break }
            if (idx == 0 && !INTRO_LEAD.t(clean) && count(line) > 120) break
        }

        val serviceLink = firstServiceLink(joined)
        val hasKVBlock = countKVLines(rawLines) >= 2
        val hasQuote = rawLines.any { ts(it).startsWith(">") } || hasWrappedQuote(joined)

        if (headerIndex == null) {
            val topMentionsService = rawLines.take(6).any { MessageAlertCards.serviceByWords(it, minAliasLength = 4) != null }
            if (hasKVBlock && (serviceLink != null || topMentionsService)) {
                headerIndex = rawLines.indexOfFirst { ts(it).isNotEmpty() }.takeIf { it >= 0 }
            } else if (serviceLink != null && hasQuote) {
                val idx = rawLines.indexOfFirst { ts(it).isNotEmpty() }
                if (idx >= 0 && looksLikeSenderOrChannelLine(cleanHeaderCandidate(rawLines[idx]))) headerIndex = idx
            }
        }

        val startIdx = headerIndex ?: return null
        val before = tw(rawLines.subList(0, startIdx).joinToString("\n"))
        if (before.isNotEmpty() && NON_ALERT_LEAD.t(cleanHeaderCandidate(before))) return null
        return parseNotificationBlock(rawLines.subList(startIdx, rawLines.size), before, serviceLink)
    }

    private fun parseNotificationBlock(lines: List<String>, before: String, fallbackLink: Link?): ExtractedPlainText? {
        var app = ""
        var workspace = ""
        var from = ""
        var place = ""
        var `when` = ""
        var badge = ""
        var title = ""
        var note = ""
        val meta = ArrayList<MetaField>()
        val attachments = ArrayList<Attachment>()
        var link = fallbackLink
        var bodyLines = ArrayList<String>()
        var inlineBody = ""
        var matchedDashOnly = false
        var hadKV = false
        var hadQuote = false

        var idx = 0
        lines.firstOrNull()?.let { first ->
            val h = parseHeaderLine(first)
            if (h.app.isNotEmpty()) app = h.app
            if (h.from.isNotEmpty()) from = h.from
            if (h.place.isNotEmpty()) place = h.place
            if (h.`when`.isNotEmpty()) `when` = h.`when`
            if (h.badge.isNotEmpty()) badge = h.badge
            if (h.workspace.isNotEmpty()) workspace = h.workspace
            if (h.title.isNotEmpty()) title = h.title
            if (h.inlineBody.isNotEmpty()) inlineBody = h.inlineBody
            matchedDashOnly = h.matchedDashOnly
            if (h.consumedHeader) idx = 1
        }

        var inBody = false
        // A body that began inline ("[Slack] Dana: Are we shipping?") or as a Message:/Body: value ends at the first
        // blank line; what follows is the bot's own words, drawn as its bubble below the card.
        var bodyFromKV = false
        var blankAfterBody = false
        var inAfter = false
        val afterLines = ArrayList<String>()
        // Facts the card has no room for (a second title, lines past the facts cap) join the body.
        val overflow = ArrayList<String>()
        var whenKey = if (`when`.isEmpty()) "" else "header"
        while (idx < lines.size) {
            val raw = lines[idx]
            val trimmedLine = ts(raw)
            if (trimmedLine.isEmpty()) {
                if (inAfter) afterLines += ""
                else {
                    if ((inlineBody.isNotEmpty() && (inBody || bodyLines.isEmpty())) || (inBody && bodyFromKV)) blankAfterBody = true
                    if (inBody) bodyLines += ""
                }
                idx++
                continue
            }

            val ml = standaloneServiceMarkdownLink(trimmedLine)
            if (ml != null) {
                if (link == null || ml.title.isNotEmpty()) link = ml
                idx++
                continue
            }
            val bl = standaloneServiceBareLink(trimmedLine, app)
            if (bl != null) {
                if (link == null) link = bl
                idx++
                continue
            }

            // A later line that is itself a header means a digest this card would swallow: stay a bubble.
            if (idx > 0 && !trimmedLine.startsWith(">") && isExplicitStructuredHeader(cleanHeaderCandidate(trimmedLine))) return null

            if (inAfter) {
                afterLines += raw
                idx++
                continue
            }

            val kv = if (!inBody) KV_FIELD.g(trimmedLine) else null
            val key = kv?.get(1)?.lowercase()
            val v = kv?.get(2)
            if (key != null && v != null) {
                val value = tw(stripMarkdownInline(v))
                hadKV = true
                when (key) {
                    "app", "platform", "source", "service" -> {
                        if (key == "service" && app.isNotEmpty() && service(app)?.category == Category.OPS) {
                            if (place.isEmpty()) place = cleanPlace(value)
                            else if (meta.size < MAX_META && value.isNotEmpty()) meta += MetaField("Service", CardText.prefix(value, 48))
                            else if (value.isNotEmpty() && value.lowercase() != place.lowercase()) overflow += "Service: $value"
                        } else {
                            val parts = DraftCards.split(value)
                            val name = parts.first.ifEmpty { value }
                            if (app.isEmpty() || app == "Email" || app == "Calendar") app = service(name)?.canonical ?: name
                            if (workspace.isEmpty() && parts.third.isNotEmpty()) workspace = parts.third
                        }
                    }
                    "workspace", "team", "server", "org", "account" -> if (workspace.isEmpty()) workspace = value
                    "from", "sender", "author", "organizer", "caller", "customer" -> if (from.isEmpty()) from = cleanPerson(value)
                    "channel", "in", "where", "room", "repo", "repository", "project", "location" -> {
                        if (place.isEmpty()) place = cleanPlace(value)
                        else if (meta.size < MAX_META) meta += MetaField(MessageAlertCards.capitalized(key), CardText.prefix(value, 48))
                        else if (value.isNotEmpty() && value.lowercase() != place.lowercase()) overflow += "${MessageAlertCards.capitalized(key)}: $value"
                    }
                    "time", "when", "timestamp", "at", "date" -> {
                        if (`when`.isEmpty()) { `when` = value; whenKey = key }
                        else if (value.isNotEmpty() && !`when`.lowercase().contains(value.lowercase())) {
                            // Date and Time lines both count: "Tue, Dec 9 · 2:00 PM – 2:30 PM".
                            if (key != whenKey) { `when` = "${`when`} · $value"; whenKey = key }
                            else overflow += "${MessageAlertCards.capitalized(key)}: $value"
                        }
                    }
                    "subject", "title", "event", "meeting" -> {
                        if (title.isEmpty()) title = value
                        else if (value.isNotEmpty() && value.lowercase() != title.lowercase()) overflow += "${MessageAlertCards.capitalized(key)}: $value"
                    }
                    "issue", "pr", "ticket" -> {
                        if (place.isEmpty() && count(value) <= 40) place = value
                        else if (title.isEmpty()) title = value
                        else if (meta.size < MAX_META) meta += MetaField(key.uppercase(), CardText.prefix(value, 48))
                        else if (value.isNotEmpty()) overflow += "${key.uppercase()}: $value"
                    }
                    "badge", "kind", "type" -> if (badge.isEmpty()) badge = MessageAlertCards.normalizeBadge(value)
                    "status", "priority", "severity", "branch", "environment", "env", "amount", "due", "duration", "attendees", "events", "assignee", "order", "invoice", "reason" -> {
                        val label = if (key == "env") "Env" else capitalFirst(key)
                        if (value.isNotEmpty()) {
                            val lowerVal = value.lowercase()
                            val isDup = lowerVal == badge.lowercase() || lowerVal == place.lowercase() || lowerVal == `when`.lowercase() ||
                                meta.any { it.label.lowercase() == label.lowercase() && it.value.lowercase() == lowerVal }
                            if (!isDup) {
                                if (meta.size < MAX_META) meta += MetaField(label, CardText.prefix(value, 48)) else overflow += "$label: $value"
                            }
                        }
                        if ((key == "severity" || key == "status") && badge.isEmpty() && count(value) <= 20) {
                            val norm = MessageAlertCards.normalizeBadge(value)
                            if (MessageAlertCards.severityFromBadge(norm) != Severity.NORMAL) badge = norm
                        }
                    }
                    "attachment", "file" -> if (value.isNotEmpty()) attachments += Attachment(CardText.prefix(value, 80), "")
                    "link", "url", "permalink", "join" -> (firstServiceLink(v) ?: firstHTTPSLink(v, app))?.let { link = it }
                    "note", "bot note", "context", "commentary" -> {
                        val rawNote = tw(v)
                        if (rawNote.isNotEmpty()) note = if (note.isEmpty()) rawNote else note + "\n" + rawNote
                    }
                    "message", "text", "body", "preview", "actual message", "original message", "quote", "excerpt", "notes", "summary", "transcript", "error" -> {
                        if (ts(v).isNotEmpty()) {
                            bodyLines += ts(v)
                            inBody = true
                            bodyFromKV = true
                        }
                    }
                }
                idx++
                continue
            }

            if (blankAfterBody) {
                inAfter = true
                afterLines += raw
                idx++
                continue
            }

            if (trimmedLine.startsWith(">")) hadQuote = true
            inBody = true
            bodyLines += raw
            idx++
        }

        while (bodyLines.isNotEmpty() && ts(bodyLines.first()).isEmpty()) bodyLines.removeAt(0)
        while (bodyLines.isNotEmpty() && ts(bodyLines.last()).isEmpty()) bodyLines.removeAt(bodyLines.size - 1)

        var after = tw(afterLines.joinToString("\n"))
        if (after.isEmpty()) splitQuoteAndTrailingNote(bodyLines)?.let { (quote, tail) ->
            bodyLines = ArrayList(quote)
            after = tail
        }

        val strippedBodyLines = bodyLines.map { l ->
            val t = ts(l)
            when {
                t.startsWith("> ") -> t.substring(2)
                t == ">" -> ""
                t.startsWith(">") -> t.substring(1)
                else -> l
            }
        }

        var body = tw(strippedBodyLines.joinToString("\n"))
        if (body.isEmpty()) body = inlineBody
        else if (inlineBody.isNotEmpty()) body = inlineBody + "\n" + body

        stripTrailingServiceLink(body, app)?.let { (rest, l) ->
            if (link == null) link = l
            body = rest
        }

        body = unwrapOuterQuotes(body)
        if (app.isEmpty() || app == "Email" || app == "Calendar") {
            val inferred = link?.url?.let { service(it) }
            if (inferred != null) {
                if (app.isEmpty() || (app == "Email" && inferred.category == Category.EMAIL) || (app == "Calendar" && inferred.category == Category.CALENDAR)) {
                    app = inferred.canonical
                }
            } else if (app.isEmpty() || app == "Email") {
                MessageAlertCards.serviceFromEmail(from)?.let { app = it.canonical }
            }
        }
        if (app.isEmpty()) return null

        val def = service(app)
        app = def?.canonical ?: app
        if (app == "Slack") body = MessageAlertCards.cleanSlackMrkdwn(body)
        body = tw(body)
        if (overflow.isNotEmpty()) {
            val extra = overflow.joinToString("\n")
            body = if (body.isEmpty()) extra else body + "\n" + extra
        }

        // A prose definition matching `<Service> — <explanation>` ("Notion — a workspace tool") is no alert.
        if (matchedDashOnly && !hadKV && !hadQuote && link == null && from.isEmpty() && place.isEmpty() && `when`.isEmpty() && badge.isEmpty() && meta.isEmpty()) return null

        if (body.isEmpty() && title.isEmpty()) {
            if (meta.isNotEmpty()) {
                val reasonIdx = meta.indexOfFirst { it.label.lowercase() == "reason" }
                if (reasonIdx >= 0) body = meta.removeAt(reasonIdx).value
                else if (meta.size >= 2) { body = meta.joinToString(" · ") { it.displayText }; meta.clear() }
            } else if (app == "Missed Call" && from.isNotEmpty()) body = "Missed call"
        }

        val effectiveBody = if (body.isEmpty() && note.isEmpty()) title else body
        val effectiveTitle = if (body.isEmpty() && note.isEmpty()) "" else title
        if (effectiveBody.isEmpty() && note.isEmpty()) return null
        if (from.isEmpty() && place.isEmpty() && badge.isEmpty() && `when`.isEmpty() && meta.isEmpty() && effectiveTitle.isEmpty() && link == null) return null

        if (workspace.isEmpty()) link?.url?.let { workspace = MessageAlertCards.slackWorkspace(it) ?: "" }
        if (badge.isEmpty()) {
            val pLower = place.lowercase()
            badge = when {
                pLower == "dm" || pLower == "direct message" -> "DM"
                pLower.contains("thread") -> "Thread"
                def?.category == Category.CALENDAR && `when`.isNotEmpty() -> "Meeting"
                app == "Missed Call" -> "Missed Call"
                app == "Voicemail" -> "Voicemail"
                else -> ""
            }
        }

        val normalizedBadge = MessageAlertCards.normalizeBadge(badge)
        val category = def?.category ?: Category.GENERAL
        val severity = MessageAlertCards.inferSeverity(normalizedBadge, category, effectiveTitle,
            listOf(effectiveBody, note).filter { it.isNotEmpty() }.joinToString(" "))
        val action = MessageAlertCards.defaultAction(category, severity, normalizedBadge, def)

        val idSeed = effectiveBody.ifEmpty { note }
        val alertFrom = CardText.prefix(from, 100)
        val alertPlace = CardText.prefix(place, 100)
        val resolvedLink = link?.let { Link(MessageAlertCards.linkTitle(it.title, app, it.url), it.url) }
        val alert = Alert(
            id = MessageAlertCards.id(app, from, place, idSeed), app = app, workspace = CardText.prefix(workspace, 60),
            from = alertFrom, place = alertPlace, `when` = CardText.prefix(`when`, 60), badge = normalizedBadge,
            title = CardText.prefix(effectiveTitle, 140), note = note, body = effectiveBody, category = category, severity = severity,
            meta = meta.take(MAX_META), attachments = attachments.take(MAX_ATTACHMENTS), link = resolvedLink,
            replyTo = ReplyTo(app, alertFrom, alertPlace), action = action,
        )
        return ExtractedPlainText(if (MessageAlertCards.isReadyBoilerplate(before)) "" else before, alert,
            if (MessageAlertCards.isReadyBoilerplate(after)) "" else after)
    }

    // ---- Header lines ----

    private class ParsedHeader {
        var app = ""
        var from = ""
        var place = ""
        var `when` = ""
        var badge = ""
        var workspace = ""
        var title = ""
        var inlineBody = ""
        var consumedHeader = false
        var matchedDashOnly = false
    }

    private val BRACKET_HEADER = rx(
        """^\[($BRACKET_ALT)(?:\s+(dm|direct\s+message|mention|notification|alert|message|thread|reply|pr|pull\s+request|issue|review|error|incident|deploy|build|ci|payment|dispute|order|lead|invite|reminder|meeting|event|comment|ticket|update))?\]\s*(.*)$""",
    )
    private val DOT_HEADER = rx("""^($PLAIN_ALT)\s*[·|•]\s*(.+)$""")
    private val DASH_HEADER = rx("""^($PLAIN_ALT)\s*[—–-]\s*(.+)$""")
    private val NAMED_HEADER = rx(
        """^(?:(new|urgent|upcoming|critical)\s+)?($BRACKET_ALT)\s+((?:pr|pull\s+request)\s+(?:review(?:\s+request(?:ed)?)?|merged|approved|comment|closed|opened)|(?:issue|ticket)\s+(?:assigned|comment|closed|opened|mention|updated)|dm|direct\s+message|mention|thread\s+reply|reply|notification|alert|message|ping|ticket|email|mail|invite|invitation|reminder|meeting|event|comment|review(?:\s+request(?:ed)?)?|pr|pull\s+request|issue|assigned|merged|approved|release|shared|incident|error|warning|outage|monitor\s+down|resolved|triggered|deploy(?:ment)?\s+(?:failed|ready|succeeded)|deployed|build\s+(?:failed|passed)|ci\s+(?:failed|passed)|workflow\s+failed|payment(?:\s+failed)?|failed\s+payment|dispute|chargeback|refund|order|invoice|lead|deal)\b(.*)$""",
    )
    private val SIMPLE_NEW_SERVICE = rx(
        """^(new|urgent)\s+(text\s+message|email|mail|gmail|outlook|text|sms|imessage|dm|direct\s+message|voicemail|missed\s+call)(?:\s+(?:message|alert|notification))?\b(.*)$""",
    )
    private val CALL_OR_MEETING_HEADER = rx(
        """^(?:(?:new\s+)?(missed\s+call|voicemail)\b(.*)|(?:upcoming\s+)?(meeting|event|call)\s+(?:starting\s+|starts\s+)?(in\s+\d+\s*(?:m|min|mins|minute|minutes|h|hr|hour|hours))\b(.*)|upcoming\s+(meeting|event)\s*(?:[:—–-]\s*(.*))?)$""",
    )
    private val PERSON_ACTION_HEADER = rx(
        """^([A-Za-z0-9][^\n:]{0,50}?)\s+(sent(?:\s+you)?\s+a\s+($BRACKET_ALT)\s+(?:message|dm|direct\s+message|email|text)|(?:dm['’]?d|messaged|pinged|mentioned)\s+you\s+(?:in\s+(#[^\s,;:]+)\s+)?on\s+($BRACKET_ALT)|emailed\s+you(?:\s+(?:on|via)\s+(gmail|outlook|apple\s+mail))?|texted\s+you(?:\s+(?:on|via)\s+(imessage|messages|whatsapp|signal|sms))?|requested\s+your\s+review\s+(?:on|in)\s+(github|gitlab)|assigned\s+(?:you\s+)?([^\s]+)(?:\s+to\s+you)?\s+(?:on|in)\s+(linear|jira|github|gitlab|asana)|commented\s+on\s+([^\n:]{1,40}?)\s+(?:on|in)\s+(github|gitlab|linear|jira|notion|figma|google\s+docs)|left\s+(?:you\s+)?a\s+voicemail|invited\s+you\s+to\b)\b(.*)$""",
    )

    private fun dropLeadDash(s: String, colon: Boolean = false): String =
        if (s.startsWith("—") || s.startsWith("–") || s.startsWith("-") || (colon && s.startsWith(":"))) ts(s.substring(1)) else s

    private fun parseHeaderLine(raw: String): ParsedHeader {
        val out = ParsedHeader()
        val cleaned = cleanHeaderCandidate(raw)
        if (cleaned.isEmpty()) return out

        // 1. "[Slack DM] Dana Reyes: message" / "[Gmail] Alex Rivera: …" / "[Linear] ENG-204 …"
        BRACKET_HEADER.g(cleaned)?.let { g ->
            val svc = g[1] ?: return@let
            out.consumedHeader = true
            out.app = service(svc)?.canonical ?: svc
            g[2]?.let { out.badge = badgeFromKind(it) }
            val rest = ts(g[3] ?: "")
            // A tail the header can't place ("[Sentry] the build broke again") is never dropped or copied into place.
            if (!parseHeaderTail(rest, out, allowColonBody = true)) return ParsedHeader()
            if (out.badge == "DM" && out.place.isEmpty()) out.place = "DM"
            return out
        }

        // 2. "Slack · Dana Reyes · #launch · 11:03 AM" / "GitHub · acme/ios#412 · Review" / "Google Calendar · Design Review · 2:00 PM"
        DOT_HEADER.g(cleaned)?.let { g ->
            val svc = g[1] ?: return@let
            val rest = g[2] ?: return@let
            out.consumedHeader = true
            val def = service(svc)
            out.app = def?.canonical ?: svc
            val colonSplit = splitMetadataColon(rest)
            val metaPart = colonSplit?.first ?: rest
            colonSplit?.second?.let { out.inlineBody = it }
            val segments = metaPart.split('·', '|', '•').map(::tw).filter { it.isNotEmpty() }
            for (seg in segments) {
                val cleanSeg = seg.trim { it == ':' }
                val lower = cleanSeg.lowercase()
                if (TIME_VALUE.t(cleanSeg)) {
                    if (out.`when`.isEmpty()) out.`when` = cleanSeg
                } else if (cleanSeg.startsWith("#") || lower == "dm" || lower == "direct message" || lower.contains("thread") || ISSUE_KEY.t(" $cleanSeg")) {
                    if (out.place.isEmpty()) out.place = cleanPlace(cleanSeg)
                    if (lower == "dm" || lower == "direct message") out.badge = "DM"
                } else if (isRecognizedBadgeWord(lower)) {
                    if (out.badge.isEmpty()) out.badge = MessageAlertCards.normalizeBadge(cleanSeg)
                } else if (def?.category == Category.CALENDAR) {
                    if (out.title.isEmpty()) out.title = cleanSeg
                    else if (out.place.isEmpty()) out.place = cleanPlace(cleanSeg)
                } else if (def?.category == Category.OPS) {
                    if (out.workspace.isEmpty()) out.workspace = cleanSeg
                    else if (out.place.isEmpty()) out.place = cleanPlace(cleanSeg)
                } else if (out.from.isEmpty()) out.from = cleanPerson(cleanSeg)
                else if (out.place.isEmpty()) out.place = cleanPlace(cleanSeg)
                else if (out.workspace.isEmpty()) out.workspace = cleanSeg
            }
            if (def?.category == Category.OPS && out.place.isEmpty() && out.workspace.isNotEmpty()) {
                out.place = out.workspace
                out.workspace = ""
            }
            return out
        }

        // 3. "New Slack DM from Dana Reyes…" / "GitHub Review Requested — acme/app#412" / "Sentry Alert — Production"
        NAMED_HEADER.g(cleaned)?.let { g ->
            val svc = g[2] ?: return@let
            val kind = g[3] ?: return@let
            out.consumedHeader = true
            out.app = service(svc)?.canonical ?: svc
            val prefix = (g[1] ?: "").lowercase()
            val mapped = badgeFromKind(kind)
            out.badge = mapped.ifEmpty { if (prefix == "urgent" || prefix == "critical") MessageAlertCards.normalizeBadge(prefix) else "" }
            val rest = dropLeadDash(ts(g[4] ?: ""))
            // "<Service> <kind>" heads a card only as a headline ("Slack DM from Dana", "Sentry Alert — Production"),
            // never a sentence; an everyday word (Monday, Calendar, Teams…) heads one only with nothing after it.
            val bareWord = prefix.isEmpty() && svc.lowercase() in BRACKET_ONLY_ALIASES && rest.trim { it == ':' || it == ' ' }.isNotEmpty()
            if (bareWord || !readsAsHeadline(rest) || !parseHeaderTail(rest, out, allowColonBody = true)) return ParsedHeader()
            if (out.badge == "DM" && out.place.isEmpty()) out.place = "DM"
            return out
        }

        // 4. "New Gmail from Alex Rivera" / "Urgent Email from CFO" / "New iMessage from Jordan"
        SIMPLE_NEW_SERVICE.g(cleaned)?.let { g ->
            val lead = g[1] ?: return@let
            val svc = g[2] ?: return@let
            out.consumedHeader = true
            val sLower = svc.lowercase()
            if (sLower == "dm" || sLower == "direct message") {
                out.app = "Messages"; out.badge = "DM"; out.place = "DM"
            } else {
                out.app = service(svc)?.canonical ?: svc
                if (lead.lowercase() == "urgent") out.badge = "Urgent"
                if (sLower == "missed call") out.badge = "Missed Call"
                if (sLower == "voicemail") out.badge = "Voicemail"
            }
            parseHeaderTail(dropLeadDash(ts(g[3] ?: "")), out, allowColonBody = true)
            return out
        }

        // 5. "Meeting in 10 min — Design Review (2:00 PM)" / "Missed call from Dana" / "Voicemail from Alex"
        CALL_OR_MEETING_HEADER.g(cleaned)?.let { g ->
            out.consumedHeader = true
            val callKind = g[1]
            if (callKind != null) {
                val isVM = callKind.lowercase().contains("voicemail")
                out.app = if (isVM) "Voicemail" else "Missed Call"
                out.badge = if (isVM) "Voicemail" else "Missed Call"
                parseHeaderTail(ts(g[2] ?: ""), out, allowColonBody = true)
                return out
            }
            out.app = "Calendar"
            out.badge = "Meeting"
            g[4]?.takeIf { it.isNotEmpty() }?.let { out.`when` = it }
            var rest = dropLeadDash(ts(g[5] ?: g[7] ?: ""), colon = true)
            // A trailing time range "(2:00 PM – 2:30 PM)".
            PAREN_META.g(rest)?.let { pt ->
                val whole = pt[0]
                val inside = pt[1]
                if (whole != null && inside != null && TIME_VALUE.t(ts(inside))) {
                    out.`when` = ts(inside)
                    rest = ts(rest.substring(0, rest.length - whole.length))
                }
            }
            val colonSplit = splitMetadataColon(rest)
            if (colonSplit != null) {
                if (colonSplit.first.isNotEmpty()) out.title = colonSplit.first
                out.inlineBody = colonSplit.second
            } else if (rest.isNotEmpty()) {
                // A service named in the rest ("Google Calendar (2:00 PM)").
                val svc = service(rest)
                if (svc != null) out.app = svc.canonical
                else out.title = rest.trim { it == ':' || it == '—' || it == '–' || it == '-' || it == ' ' }
            }
            return out
        }

        // 6. "Slack — Dana Reyes in #launch" / "Discord — #design"
        DASH_HEADER.g(cleaned)?.let { g ->
            val svc = g[1] ?: return@let
            val rest = g[2] ?: return@let
            out.consumedHeader = true
            out.matchedDashOnly = true
            out.app = service(svc)?.canonical ?: svc
            parseHeaderTail(rest, out, allowColonBody = true)
            return out
        }

        // 7. A person-action sentence: "Dana Reyes mentioned you in #launch on Slack:", "Alex Rivera emailed you:"
        PERSON_ACTION_HEADER.g(cleaned)?.let { g ->
            val person = g[1] ?: return@let
            val verb = g[2] ?: return@let
            out.consumedHeader = true
            out.from = cleanPerson(person)
            val vLower = verb.lowercase()
            val svcName = g[3] ?: g[5] ?: g[6] ?: g[7] ?: g[8] ?: g[10] ?: g[12]
            if (!svcName.isNullOrEmpty()) out.app = service(svcName)?.canonical ?: svcName
            else if (vLower.contains("emailed")) out.app = "Email"
            else if (vLower.contains("texted")) out.app = "Messages"
            else if (vLower.contains("voicemail")) { out.app = "Voicemail"; out.badge = "Voicemail" }
            else if (vLower.contains("invited you")) { out.app = "Calendar"; out.badge = "Invite" }
            if (vLower.contains("dm") || vLower.contains("direct message")) { out.badge = "DM"; out.place = "DM" }
            else if (vLower.contains("mentioned") || vLower.contains("pinged")) out.badge = "Mention"
            else if (vLower.contains("requested your review")) out.badge = "Review"
            else if (vLower.contains("assigned")) {
                out.badge = "Assigned"
                g[9]?.takeIf { it.isNotEmpty() }?.let { out.place = cleanPlace(it) }
            } else if (vLower.contains("commented")) {
                out.badge = "Comment"
                g[11]?.takeIf { it.isNotEmpty() }?.let { out.place = cleanPlace(it) }
            }
            g[4]?.takeIf { it.isNotEmpty() }?.let { out.place = cleanPlace(it) }
            parseHeaderTail(ts(g[13] ?: ""), out, allowColonBody = true)
            return out
        }

        // 8. A plain sender / channel / issue line before a service link and a quote.
        if (looksLikeSenderOrChannelLine(cleaned)) {
            out.consumedHeader = true
            if (!parseHeaderTail(cleaned, out, allowColonBody = true)) return ParsedHeader()
        }
        return out
    }

    private val TAIL_ACTION = rx("""^(.+?)\s+(mentioned\s+you|replied\s+to\s+you|messaged\s+you|dm['’]?d\s+you)$""")
    private val FROM_IN = rx("""^(?:from|by)\s+(.+?)\s+(?:in|on)\s+(#[^\s,;()]+|DM|direct\s+message|[a-z0-9_.-]+/[a-z0-9_.-]+(?:#\d+)?|[A-Z]{2,10}-\d+)(?:\s+(.+))?$""")
    private val BARE_FROM_IN = rx("""^(.+?)\s+in\s+(#[^\s,;()]+|DM|direct\s+message)(?:\s+(.+))?$""")
    private val PLACE_BY = rx("""^((?:[${'$'}€£¥][\d,]+(?:\.\d+)?)|[^\s,;()]+(?:\s+[^\s,;()]+)?)\s+(?:by|from)\s+(.+)$""")
    private val IN_FROM = rx("""^(?:in|on)\s+(.+?)\s+(?:from|by)\s+(.+)$""")
    private val FROM_ONLY = rx("""^(?:from|by)\s+(.+)$""")
    private val IN_ONLY = rx("""^(?:in|on)\s+(#[^\s,;()]+|DM|direct\s+message|[a-z0-9_.-]+/[a-z0-9_.-]+(?:#\d+)?)$""")
    private val ASSIGNED_BY = rx("""^([A-Z]{2,10}-\d+|[a-z0-9_.-]+/[a-z0-9_.-]+#\d+)\s+(?:assigned\s+to\s+you\s+)?by\s+(.+)$""")
    /** "[Sentry] Alert in ios-gateway": a short headline, then the place after "in". */
    private val WORD_IN_PLACE = rx("""^(?:(.{1,40}?)\s+)?in\s+([^\s,;()]+(?:\s+[^\s,;()]+)?)$""")
    private val KV_FROM_PREFIX = rx("""^(?:from|sender|author|by)\s*:\s+""")
    private val WORKSPACE_SUFFIX = rx("""\s+(?:workspace|server)$""")

    private fun dropSuffix(s: String, whole: String): String = ts(s.substring(0, s.length - whole.length))

    /**
     * Places a header's tail into from / place / when / title. False when some of it fits nowhere, so the caller
     * keeps the reply a bubble instead of dropping the words or filing a sentence as a name.
     */
    private fun parseHeaderTail(raw: String, out: ParsedHeader, allowColonBody: Boolean): Boolean {
        var meta = tw(raw)
        if (meta.isEmpty()) return true

        // An inline "From: Alex Rivera" is a sender, not an inline body.
        KV_FROM_PREFIX.find(meta)?.let { meta = "from " + meta.substring(it.range.last + 1) }

        if (allowColonBody) splitMetadataColon(meta)?.let { (m, body) ->
            meta = m
            out.inlineBody = body
        }
        if (meta.endsWith(":")) meta = ts(meta.dropLast(1))

        // A trailing verb phrase ("@danareyes mentioned you" / "Dana replied to you").
        TAIL_ACTION.g(meta)?.let { g ->
            val who = g[1]
            val act = g[2]
            if (who != null && act != null) {
                meta = ts(who)
                val actLower = act.lowercase()
                if (out.badge.isEmpty()) {
                    if (actLower.contains("mentioned")) out.badge = "Mention"
                    else if (actLower.contains("replied")) out.badge = "Reply"
                    else if (actLower.contains("dm")) out.badge = "DM"
                }
            }
        }

        // A trailing "(11:03 AM)" / "(#launch)" / "(Acme workspace)" / "(main)".
        PAREN_META.g(meta)?.let { g ->
            val whole = g[0]
            val inside = g[1]
            if (whole != null && inside != null) {
                val trimmedInside = ts(inside)
                val lower = trimmedInside.lowercase()
                if (TIME_VALUE.t(trimmedInside)) {
                    out.`when` = trimmedInside
                    meta = dropSuffix(meta, whole)
                } else if (trimmedInside.startsWith("#") || lower == "dm" || lower == "direct message") {
                    if (out.place.isEmpty()) out.place = cleanPlace(trimmedInside)
                    meta = dropSuffix(meta, whole)
                } else if (lower.endsWith("workspace") || lower.endsWith("server")) {
                    if (out.workspace.isEmpty()) out.workspace = trimmedInside.replace(WORKSPACE_SUFFIX, "")
                    meta = dropSuffix(meta, whole)
                } else if (out.place.isEmpty() && count(trimmedInside) <= 32) {
                    out.place = cleanPlace(trimmedInside)
                    meta = dropSuffix(meta, whole)
                }
            }
        }

        ASSIGNED_BY.g(meta)?.let { g ->
            val key = g[1]
            val person = g[2]
            if (key != null && person != null) {
                if (out.place.isEmpty()) out.place = cleanPlace(key)
                if (out.from.isEmpty()) out.from = cleanPerson(person)
                if (out.badge.isEmpty() && meta.lowercase().contains("assigned")) out.badge = "Assigned"
                return true
            }
        }
        FROM_IN.g(meta)?.let { g ->
            val person = g[1]
            val channel = g[2]
            if (person != null && channel != null) {
                if (out.from.isEmpty()) out.from = cleanPerson(person)
                if (out.place.isEmpty()) out.place = cleanPlace(channel)
                val extra = g[3]?.let(::ts)
                if (!extra.isNullOrEmpty() && TIME_VALUE.t(extra) && out.`when`.isEmpty()) out.`when` = extra
                return true
            }
        }
        BARE_FROM_IN.g(meta)?.let { g ->
            val person = g[1]
            val channel = g[2]
            if (person != null && channel != null) {
                if (out.place.isEmpty()) out.place = cleanPlace(channel)
                val extra = g[3]?.let(::ts)
                if (!extra.isNullOrEmpty() && TIME_VALUE.t(extra) && out.`when`.isEmpty()) out.`when` = extra
                // "Dana Reyes just asked about the launch in #launch" is commentary, not a sender.
                if (!looksLikePerson(cleanPerson(person))) return false
                if (out.from.isEmpty()) out.from = cleanPerson(person)
                return true
            }
        }
        IN_FROM.g(meta)?.let { g ->
            val channel = g[1]
            val person = g[2]
            if (channel != null && person != null) {
                if (out.place.isEmpty()) out.place = cleanPlace(channel)
                if (out.from.isEmpty()) out.from = cleanPerson(person)
                return true
            }
        }
        FROM_ONLY.g(meta)?.get(1)?.let { person ->
            if (out.from.isEmpty()) out.from = cleanPerson(person)
            return true
        }
        IN_ONLY.g(meta)?.get(1)?.let { channel ->
            if (out.place.isEmpty()) out.place = cleanPlace(channel)
            return true
        }
        PLACE_BY.g(meta)?.let { g ->
            val loc = g[1]
            val person = g[2]
            if (loc != null && person != null && (loc.startsWith("#") || loc.contains("/") || ISSUE_KEY.t(" $loc") || loc.startsWith("$"))) {
                if (out.place.isEmpty()) out.place = cleanPlace(loc)
                if (out.from.isEmpty()) out.from = cleanPerson(person)
                return true
            }
        }
        if (meta.startsWith("#") || ISSUE_KEY.t(" $meta")) {
            val key = ISSUE_KEY.g(" $meta")?.get(1)
            if (key != null && out.place.isEmpty()) {
                out.place = cleanPlace(key)
                val rest = trimSet(meta.replace(key, ""), "·-–—()")
                if (rest.isNotEmpty() && out.title.isEmpty()) out.title = rest
            } else if (out.place.isEmpty()) out.place = cleanPlace(meta)
            return true
        }
        if (meta.isNotEmpty()) {
            val ch = CHANNEL_TOKEN.g(" $meta")?.get(1)
            val svc = service(out.app)
            if (ch != null && out.place.isEmpty()) {
                out.place = cleanPlace(ch)
                val without = trimSet(meta.replace(ch, ""), "·-–—()")
                if (without.isNotEmpty() && out.from.isEmpty()) {
                    if (!looksLikePerson(cleanPerson(without))) return false
                    out.from = cleanPerson(without)
                }
            } else if (svc != null && (svc.category == Category.OPS || svc.category == Category.CALENDAR)) {
                // Never copy a whole unparsed tail into `place`: only a headline's "in <x>" or a bare name.
                val wip = if (out.place.isEmpty() && !isSentenceLike(meta)) WORD_IN_PLACE.g(meta) else null
                val spot = wip?.get(2)
                if (svc.category == Category.CALENDAR && out.badge == "Invite" && out.title.isEmpty()) {
                    out.title = meta
                } else if (wip != null && spot != null) {
                    out.place = cleanPlace(spot)
                    val word = wip[1]?.let(::ts)
                    if (!word.isNullOrEmpty() && out.title.isEmpty()) out.title = word
                } else if (count(meta) <= 60 && words(meta).size <= 4 && !isSentenceLike(meta)) {
                    // A bare name: an event's name is its title; an ops tail names the project or environment.
                    if (svc.category == Category.CALENDAR && out.title.isEmpty()) out.title = meta
                    else if (out.place.isEmpty()) out.place = cleanPlace(meta)
                    else if (out.workspace.isEmpty() && count(meta) <= 40) out.workspace = cleanPlace(meta)
                    else return false
                } else return false
            } else if (out.from.isEmpty() && count(meta) <= 60 && looksLikePerson(meta)) {
                out.from = cleanPerson(meta)
            } else return false
        }
        return true
    }

    private val NOT_NAME_WORDS = setOf(
        "is", "are", "was", "were", "be", "has", "have", "had", "can", "could", "will", "would", "should",
        "asked", "said", "wrote", "wants", "needs", "just", "sent", "moved", "works", "tracking", "notes", "links",
        "about", "to", "for", "with", "below", "above", "here", "there", "this", "that", "it", "you", "i", "we",
    )

    /** A sender reads like a name or handle: at most 4 words, no article lead, no sentence words. */
    private fun looksLikePerson(raw: String): Boolean {
        val w = whiteWords(raw)
        val first = w.firstOrNull() ?: return false
        if (w.size > 4 || first.lowercase() in setOf("a", "an", "the")) return false
        return w.none { it in NOT_NAME_WORDS }
    }

    private val SENTENCE_VERBS = setOf(
        "is", "are", "was", "were", "has", "have", "had", "can", "could", "will", "would", "should",
        "moved", "sent", "asked", "said", "wrote", "wants", "needs", "just", "updated", "cancelled", "canceled",
    )

    /** Ends like a sentence, or carries a lowercase verb a headline wouldn't. */
    private fun isSentenceLike(text: String): Boolean {
        val t = ts(text)
        if (t.isNotEmpty() && t.last() in ".?!") return true
        return t.split(' ', ',').filter { it.isNotEmpty() }.any { it in SENTENCE_VERBS }
    }

    private val HEADLINE_LEAD_WORDS = setOf("from", "by", "in", "on", "at", "for", "via")

    /** What follows "<Service> <kind>" in a headline: nothing, a name, or from / by / in / on…, short, no sentence end. */
    private fun readsAsHeadline(rest: String): Boolean {
        var meta = ts(rest)
        splitMetadataColon(meta)?.let { meta = it.first }
        while (meta.endsWith(":")) meta = ts(meta.dropLast(1))
        if (meta.isEmpty()) return true
        if (count(meta) > 80 || isSentenceLike(meta)) return false
        val first = words(meta).firstOrNull()
        if (first != null && first.all { it.isLowerCase() }) return first in HEADLINE_LEAD_WORDS
        return true
    }

    /** Splits "Dana Reyes in #launch: We're ready" at ": " without breaking clock times (11:03 AM) or links (https://). */
    private fun splitMetadataColon(text: String): Pair<String, String>? {
        var search = 0
        while (true) {
            val colon = text.indexOf(':', search)
            if (colon < 0) return null
            val next = colon + 1
            if (next < text.length && text[next] == ' ') {
                val before = text.substring(0, colon)
                val after = ts(text.substring(next + 1))
                if (!before.endsWith("http") && !before.endsWith("https") && after.isNotEmpty()) return ts(before) to after
            }
            search = next
        }
    }

    private fun isExplicitStructuredHeader(clean: String): Boolean {
        for ((i, r) in EXPLICIT_HEADER_PATTERNS.withIndex()) {
            if (!r.t(clean)) continue
            // Patterns 1 and 2 count only when the header parser takes the line: a placed tail, a headline.
            if (i <= 1 && !parseHeaderLine(clean).consumedHeader) continue
            // Pattern 7 (a person-action lead): a whole sentence ("Dana pinged you on Slack about the demo token.") is
            // left to natural prose so the bot's words stay its note beside any quote.
            if (i == EXPLICIT_HEADER_PATTERNS.size - 1) {
                val g = PERSON_ACTION_HEADER.g(clean)
                if (g != null) {
                    val rest = ts(g[13] ?: "")
                    if (rest.isNotEmpty() && rest.endsWith(".") && !rest.startsWith(":") && !rest.startsWith("(") &&
                        !rest.startsWith("—") && !rest.startsWith("–") && !rest.startsWith("-")) continue
                }
            }
            return true
        }
        return false
    }

    private fun looksLikeSenderOrChannelLine(cleaned: String): Boolean {
        if (count(cleaned) > 120 || cleaned.endsWith(".") || cleaned.endsWith("!") || cleaned.endsWith("?")) return false
        // "Dana Reyes just asked about the launch in #launch on Slack:" is the bot's commentary; natural prose keeps it.
        val line = if (cleaned.endsWith(":")) cleaned.dropLast(1) else cleaned
        BARE_FROM_IN.g(line)?.get(1)?.let { person -> if (!looksLikePerson(cleanPerson(person))) return false }
        val lower = cleaned.lowercase()
        return lower.contains(" in #") || lower.contains(" from ") || lower.contains("dm from ") || lower.contains(" by ") ||
            CHANNEL_TOKEN.t(" $cleaned") || ISSUE_KEY.t(" $cleaned") || MessageAlertCards.serviceByWords(cleaned, minAliasLength = 4) != null
    }

    private fun countKVLines(lines: List<String>): Int = lines.take(10).count { KV_FIELD.t(ts(it)) }

    private val WRAPPED_QUOTE = rx("""[“"][^”"\n]{8,}[”"]""", ci = false)
    private fun hasWrappedQuote(text: String): Boolean = WRAPPED_QUOTE.t(text)

    private fun splitQuoteAndTrailingNote(lines: List<String>): Pair<List<String>, String>? {
        val first = lines.firstOrNull() ?: return null
        if (!ts(first).startsWith(">")) return null
        var endOfQuote = 0
        while (endOfQuote < lines.size) {
            val t = ts(lines[endOfQuote])
            if (t.startsWith(">")) { endOfQuote++; continue }
            if (t.isEmpty()) {
                val nextNonEmpty = lines.subList(endOfQuote + 1, lines.size).firstOrNull { ts(it).isNotEmpty() }
                if (nextNonEmpty != null && ts(nextNonEmpty).startsWith(">")) { endOfQuote++; continue }
            }
            break
        }
        if (endOfQuote >= lines.size) return null
        val tail = tw(lines.subList(endOfQuote, lines.size).joinToString("\n"))
        if (tail.isEmpty()) return null
        return lines.subList(0, endOfQuote) to tail
    }

    // ---- Links ----

    private fun firstServiceLink(text: String): Link? {
        for (m in ANY_MARKDOWN_LINK.findAll(text)) {
            val url = CardText.https(m.groupValues[2]) ?: continue
            if (service(url) == null) continue
            return Link(ts(m.groupValues[1]), url)
        }
        for (m in ANY_HTTPS_URL.findAll(text)) {
            val url = CardText.https(trimTrailingURLPunctuation(m.value)) ?: continue
            val svc = service(url) ?: continue
            return Link(MessageAlertCards.defaultLinkTitle(svc.canonical, url), url)
        }
        return null
    }

    private fun firstHTTPSLink(text: String, app: String): Link? {
        ANY_MARKDOWN_LINK.find(text)?.let { m -> CardText.https(m.groupValues[2])?.let { return Link(ts(m.groupValues[1]), it) } }
        val rawURL = ANY_HTTPS_URL.find(text)?.value ?: return null
        val url = CardText.https(trimTrailingURLPunctuation(rawURL)) ?: return null
        return Link(MessageAlertCards.defaultLinkTitle(service(url)?.canonical ?: app, url), url)
    }

    private fun standaloneServiceMarkdownLink(line: String): Link? {
        val trimmed = cleanHeaderCandidate(line)
        val m = ANY_MARKDOWN_LINK.find(trimmed) ?: return null
        if (m.value != trimmed) return null
        val url = CardText.https(m.groupValues[2]) ?: return null
        val label = m.groupValues[1]
        val lowerLabel = label.lowercase()
        val isActionLabel = lowerLabel.startsWith("open") || lowerLabel.startsWith("view") || lowerLabel.startsWith("join") || lowerLabel.startsWith("see ")
        if (service(url) == null && !isActionLabel) return null
        return Link(ts(label), url)
    }

    private fun standaloneServiceBareLink(line: String, fallbackApp: String): Link? {
        BARE_LINK_LINE.g(line)?.get(1)?.let { rawURL ->
            CardText.https(trimTrailingURLPunctuation(rawURL))?.let { url ->
                return Link(MessageAlertCards.defaultLinkTitle(service(url)?.canonical ?: fallbackApp, url), url)
            }
        }
        val cleaned = stripLeadingDecor(line).trim { it == '<' || it == '>' }
        val url = CardText.https(cleaned) ?: return null
        val svc = service(url) ?: return null
        return Link(MessageAlertCards.defaultLinkTitle(svc.canonical, url), url)
    }

    private fun stripTrailingServiceLink(body: String, app: String): Pair<String, Link>? {
        val trimmed = tw(body)
        ANY_MARKDOWN_LINK.findAll(trimmed).lastOrNull()?.let { m ->
            val url = CardText.https(m.groupValues[2])
            if (m.range.last + 1 == trimmed.length && url != null) {
                val label = ts(m.groupValues[1])
                val lower = label.lowercase()
                if (service(url) != null || lower.startsWith("open") || lower.startsWith("view") || lower.startsWith("join")) {
                    return trimSet(trimmed.substring(0, m.range.first), "·—–-", newlines = true) to Link(label, url)
                }
            }
        }
        ANY_HTTPS_URL.findAll(trimmed).lastOrNull()?.let { m ->
            if (m.range.last + 1 == trimmed.length) {
                val url = CardText.https(trimTrailingURLPunctuation(m.value))
                val svc = url?.let { service(it) }
                if (url != null && svc != null) {
                    return trimSet(trimmed.substring(0, m.range.first), "·—–-", newlines = true) to
                        Link(MessageAlertCards.defaultLinkTitle(svc.canonical.ifEmpty { app }, url), url)
                }
            }
        }
        return null
    }

    private fun trimTrailingURLPunctuation(s: String): String = s.trimEnd { it in ".,;:!?" }

    private val LEADING_ICONS = setOf(
        "💬", "🔔", "📩", "📨", "📧", "⚡", "🚨", "📢", "🟣", "💼", "📣", "🆕", "📌",
        "⚠️", "⚠", "✉️", "✉", "🔴", "🟠", "🟢", "🔵", "#️⃣", "•", "-",
        "📅", "📆", "⏰", "📞", "📱", "💳", "💰", "🚀", "🔥", "❌", "✅", "🛠️", "🛠", "🐙", "🎨", "📝", "📎",
        "🔗", "→", "↗", "👉",
    )
    private val HEADING = rx("""^#{1,6}\s+""", ci = false)

    private fun stripLeadingDecor(line: String): String {
        var s = tw(line)
        HEADING.find(s)?.let { s = s.substring(it.range.last + 1) }
        while (s.isNotEmpty()) {
            val f = firstChar(s)
            if (!(f in LEADING_ICONS || (f.length == 1 && CardText.isWhiteSpace(f[0])) || f == "\r\n")) break
            if (f == "-" && firstChar(s.substring(1)) != " ") break
            s = s.substring(f.length)
        }
        return tw(s)
    }

    private fun cleanHeaderCandidate(line: String): String = stripLeadingDecor(stripMarkdownInline(stripLeadingDecor(line)))

    private val MARKDOWN_INLINE = rx("""\*\*|__|`""", ci = false)
    private fun stripMarkdownInline(text: String): String = tw(text.replace(MARKDOWN_INLINE, ""))

    private fun unwrapOuterQuotes(text: String): String {
        val t = tw(text)
        if (count(t) >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("“") && t.endsWith("”")))) {
            val inside = tw(t.substring(1, t.length - 1))
            if (!inside.contains("\"") && !inside.contains("”")) return inside
        }
        return t
    }

    private fun cleanPerson(raw: String): String {
        val s = trimSet(stripMarkdownInline(raw), ":,·—–-", newlines = true)
        return if (s.startsWith("@") && count(s) > 1) s.substring(1) else s
    }

    private fun cleanPlace(raw: String): String {
        val s = trimSet(stripMarkdownInline(raw), ":,·—–-()", newlines = true)
        if (s.lowercase() == "direct message" || s.lowercase() == "dm") return "DM"
        return s
    }

    private val KNOWN_BADGE_WORDS = setOf(
        "dm", "mention", "urgent", "critical", "thread", "alert", "review", "pr", "issue",
        "assigned", "comment", "merged", "approved", "failed", "ci failed", "deploy failed",
        "error", "incident", "warning", "outage", "resolved", "deployed", "payment", "dispute",
        "order", "lead", "meeting", "invite", "reminder", "missed call", "voicemail", "high",
        "in review", "in progress", "done", "closed", "open", "blocked", "backlog", "todo",
        "cancelled", "canceled",
    )

    private fun isRecognizedBadgeWord(lower: String): Boolean = lower in KNOWN_BADGE_WORDS

    private fun badgeFromKind(kind: String): String {
        val k = whiteWords(ts(kind.lowercase())).joinToString(" ")
        return when (k) {
            "dm", "direct message" -> "DM"
            "mention", "ping", "issue mention" -> "Mention"
            "thread", "thread reply" -> "Thread"
            "alert" -> "Alert"
            "urgent" -> "Urgent"
            "review", "review request", "review requested", "pr review", "pr review request", "pr review requested",
            "pull request review", "pull request review request", "pull request review requested" -> "Review"
            "pr merged", "pull request merged", "merged" -> "Merged"
            "pr approved", "pull request approved", "approved" -> "Approved"
            "pr comment", "pull request comment", "issue comment", "ticket comment", "comment" -> "Comment"
            "pr closed", "pull request closed", "issue closed", "ticket closed" -> "Closed"
            "pr opened", "pull request opened", "pr", "pull request" -> "PR"
            "issue assigned", "ticket assigned", "assigned" -> "Assigned"
            "issue opened", "issue updated", "ticket updated", "issue", "ticket" -> "Issue"
            "release" -> "Release"
            "shared" -> "Shared"
            "incident", "triggered" -> "Incident"
            "error" -> "Error"
            "warning" -> "Warning"
            "outage", "monitor down" -> "Outage"
            "resolved" -> "Resolved"
            "deploy failed", "deployment failed" -> "Deploy Failed"
            "deploy ready", "deploy succeeded", "deployed" -> "Deployed"
            "build failed", "ci failed", "workflow failed" -> "CI Failed"
            "build passed", "ci passed" -> "CI Passed"
            "payment failed", "failed payment" -> "Payment Failed"
            "payment" -> "Payment"
            "dispute", "chargeback" -> "Dispute"
            "refund" -> "Refund"
            "order" -> "Order"
            "invoice" -> "Invoice"
            "lead", "deal" -> capitalFirst(k)
            "invite", "invitation" -> "Invite"
            "reminder" -> "Reminder"
            "meeting", "event" -> "Meeting"
            else -> ""
        }
    }
}
