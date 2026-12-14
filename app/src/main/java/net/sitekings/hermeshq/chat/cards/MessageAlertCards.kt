package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.PluginCard
import java.net.URI

/**
 * [alerts] Rich incoming notification and event cards in chat across external services, ported from the iPhone's
 * HermesKit/Alerts/MessageAlertCards.swift: messaging (Slack, Discord, Teams, Messages, WhatsApp…), email, calendars and
 * meetings, code and issues, ops and deploys, commerce and CRM, social and calls.
 *
 * Three ways in feed the same card, as on the iPhone:
 * 1. A structured tool call (`notify_message`, `slack_notification`, `notification_card`, `email_notification`,
 *    `calendar_alert`, `github_notification`, `incident_alert`, …) with its metadata, facts, attachments, reactions,
 *    thread, link and a tailored action (Reply / Respond / Investigate / Follow Up / the bot's own / none).
 * 2. A settled assistant reply's plain words that read as one forwarded notification or a digest of up to
 *    [MAX_BATCH_CARDS] (headers, key-value lines, quotes, natural prose ending in an action link): the card takes the
 *    alert's words and the bot's own words before and after stay its bubbles ([MessageAlertPlainText]). Ordinary prose
 *    is never read as a card.
 * 3. A plugin card (`display_kind: "plugin_card"`) carrying an alert directive or posted by a notification plugin.
 *
 * Everything reads the transcript alone. A quick action goes back as an ordinary message of yours starting
 * with `[Hermes HQ alert n-<8hex>: <verb>]`, whose bubble shows only your words.
 */
object MessageAlertCards {
    const val TOOL = "notify_message"
    const val SLACK_TOOL = "slack_notification"
    val TOOLS: Set<String> = setOf(
        TOOL, SLACK_TOOL, "notification_card", "alert_card", "notify_alert", "show_notification", "email_notification",
        "calendar_alert", "event_notification", "github_notification", "incident_alert",
    )
    const val MAX_ATTACHMENTS = 4
    const val MAX_REACTIONS = 6
    const val MAX_META = 4
    const val MAX_PLAIN_TEXT_CHARS = 2800
    const val MAX_BATCH_PLAIN_TEXT_CHARS = 6400
    const val MAX_BATCH_CARDS = 6

    enum class Category { MESSAGING, EMAIL, CALENDAR, ISSUE, OPS, COMMERCE, SOCIAL, CALL, GENERAL }
    enum class Severity { NORMAL, POSITIVE, WARNING, CRITICAL }

    sealed class ActionKind {
        object Reply : ActionKind()
        object Respond : ActionKind()
        object Investigate : ActionKind()
        object FollowUp : ActionKind()
        data class Custom(val label: String) : ActionKind()
        object None : ActionKind()

        val buttonTitle: String get() = when (this) {
            Reply -> "Reply"; Respond -> "Respond"; Investigate -> "Investigate"; FollowUp -> "Follow Up"; is Custom -> label; None -> ""
        }
        val wireVerb: String get() = when (this) {
            Reply -> "reply"; Respond -> "respond"; Investigate -> "investigate"; FollowUp -> "follow_up"; is Custom -> "action"; None -> ""
        }
        val bannerLead: String get() = when (this) {
            Reply -> "Replying to"; Respond -> "Responding to"; Investigate -> "Investigating"; FollowUp -> "Following up on"; is Custom -> label; None -> ""
        }
        /** Sent only knows the words reached the bot, so the receipt never claims "Replied". */
        val receiptLead: String get() = when (this) {
            Investigate -> "Asked to investigate"; FollowUp -> "Asked to follow up"; else -> "Sent"
        }
        /** The bubble for a quick action sent with no words of its own. */
        val emptyWord: String get() = when (this) {
            Reply, None -> "Reply"; Respond -> "Respond"; Investigate -> "Investigate"; FollowUp -> "Follow up"; is Custom -> label
        }
        val sendingLead: String get() = when (this) { Reply -> "Sending reply…"; Respond -> "Sending response…"; else -> "Sending…" }
        val queuedLead: String get() = when (this) { Reply -> "Reply queued"; Respond -> "Response queued"; else -> "Queued" }
        val contextInstruction: String get() = when (this) {
            Reply -> "draft or send this reply."
            Respond -> "respond to or update this event."
            Investigate -> "investigate or act on this alert."
            FollowUp -> "follow up on this alert."
            is Custom -> "$label: handle this request for the alert."
            None -> "act on this alert."
        }
    }

    data class MetaField(val label: String, val value: String) {
        val displayText: String get() = if (label.isEmpty()) value else "$label: $value"
    }
    data class Attachment(val name: String, val note: String)
    data class Reaction(val emoji: String, val count: Int?) {
        val label: String get() = if (count != null && count > 0) "$emoji $count" else emoji
    }
    data class Link(val title: String, val url: URI)
    data class ReplyTo(val app: String, val to: String = "", val place: String = "", val from: String = "", val threadRef: String = "")

    data class Alert(
        val id: String,
        /** Source app ("Slack", "Gmail", "GitHub", "Google Calendar", "Sentry", …). */
        val app: String,
        val workspace: String = "",
        val from: String = "",
        /** Channel, repo/issue, room or location ("#launch", "DM", "acme/ios-app#412"). */
        val place: String = "",
        val `when`: String = "",
        val badge: String = "",
        val title: String = "",
        /** The bot's own note beside the external message. */
        val note: String = "",
        /** The external message's words; empty when only the bot's note exists. */
        val body: String,
        val category: Category = Category.MESSAGING,
        val severity: Severity = Severity.NORMAL,
        val meta: List<MetaField> = emptyList(),
        val attachments: List<Attachment> = emptyList(),
        val reactions: List<Reaction> = emptyList(),
        val thread: List<DraftCards.Message> = emptyList(),
        val link: Link? = null,
        val replyTo: ReplyTo? = null,
        val suggestedReply: String = "",
        val action: ActionKind = ActionKind.Reply,
    ) {
        /** Copy gives the headline too, so a copied email keeps its subject. */
        val copyableText: String get() = listOf(title, body.ifEmpty { note }).filter { it.isNotEmpty() }.joinToString("\n")
        val isMeetingLink: Boolean get() = link?.let { isMeetingURL(it.url) } ?: false

        /** Who/where a quick action targets, for the composer strip and the wire message. */
        val replyDestination: String get() {
            val targetApp = (replyTo?.app?.takeIf { it.isNotEmpty() } ?: app).trim(CardText::isSpace)
            val to = (replyTo?.to?.takeIf { it.isNotEmpty() } ?: from).trim(CardText::isSpace)
            val where = (replyTo?.place?.takeIf { it.isNotEmpty() } ?: place).trim(CardText::isSpace)
            val isDM = where.lowercase() == "dm" || where.lowercase() == "direct message"
            val parts = ArrayList<String>()
            if (to.isNotEmpty()) {
                if (where.isNotEmpty() && !isDM && where.lowercase() != to.lowercase()) parts += "$to in $where" else parts += to
            } else if (where.isNotEmpty()) parts += where
            else if (title.isNotEmpty()) parts += CardText.prefix(title, 48)
            if (parts.isEmpty()) return if (targetApp.isNotEmpty()) "$targetApp alert" else "alert"
            return parts.joinToString(" · ")
        }
    }

    data class RowReply(val text: String, val delivery: CardDelivery)

    /** One notification read from plain words, with the bot's own words before and after it. */
    data class ExtractedPlainText(val before: String, val alert: Alert, val after: String)

    /** One or more notifications read from a settled reply or a digest, with the bot's own words around them. */
    data class ExtractedPlainTextBatch(val before: String, val alerts: List<Alert>, val after: String)

    // ---- Service registry ----

    data class ServiceDef(val canonical: String, val aliases: List<String>, val hosts: List<String>, val category: Category, val defaultAction: ActionKind)

    private fun s(c: String, a: List<String>, h: List<String>, cat: Category, act: ActionKind) = ServiceDef(c, a, h, cat, act)
    private val R = ActionKind.Reply
    private val RS = ActionKind.Respond
    private val INV = ActionKind.Investigate
    private val FU = ActionKind.FollowUp

    val SERVICES: List<ServiceDef> = listOf(
        // Messaging & chat
        s("Slack", listOf("slack"), listOf("slack.com"), Category.MESSAGING, R),
        s("Discord", listOf("discord"), listOf("discord.com", "discordapp.com"), Category.MESSAGING, R),
        s("Microsoft Teams", listOf("microsoft teams", "ms teams", "teams"), listOf("teams.microsoft.com"), Category.MESSAGING, R),
        s("iMessage", listOf("imessage"), emptyList(), Category.MESSAGING, R),
        s("Messages", listOf("messages", "sms", "text message", "text"), emptyList(), Category.MESSAGING, R),
        s("WhatsApp", listOf("whatsapp"), listOf("whatsapp.com", "wa.me"), Category.MESSAGING, R),
        s("Telegram", listOf("telegram"), listOf("telegram.org", "t.me"), Category.MESSAGING, R),
        s("Signal", listOf("signal"), emptyList(), Category.MESSAGING, R),
        s("Google Chat", listOf("google chat", "gchat"), listOf("chat.google.com"), Category.MESSAGING, R),
        s("Mattermost", listOf("mattermost"), listOf("mattermost.com"), Category.MESSAGING, R),
        s("Intercom", listOf("intercom"), listOf("intercom.com"), Category.MESSAGING, R),
        s("Zendesk", listOf("zendesk"), listOf("zendesk.com"), Category.MESSAGING, R),
        s("Front", listOf("front"), listOf("frontapp.com"), Category.MESSAGING, R),
        s("Help Scout", listOf("help scout", "helpscout"), listOf("helpscout.com"), Category.MESSAGING, R),
        // Email
        s("Gmail", listOf("gmail", "google mail"), listOf("mail.google.com"), Category.EMAIL, R),
        s("Spark", listOf("spark", "spark mail"), listOf("sparkmailapp.com"), Category.EMAIL, R),
        s("Outlook", listOf("outlook", "microsoft outlook"), listOf("outlook.office.com", "outlook.office365.com", "outlook.live.com"), Category.EMAIL, R),
        s("Apple Mail", listOf("apple mail", "icloud mail"), emptyList(), Category.EMAIL, R),
        s("Email", listOf("email", "mail"), emptyList(), Category.EMAIL, R),
        // Calendar & meetings
        s("Google Calendar", listOf("google calendar", "gcal"), listOf("calendar.google.com"), Category.CALENDAR, RS),
        s("Apple Calendar", listOf("apple calendar"), emptyList(), Category.CALENDAR, RS),
        s("Calendar", listOf("calendar"), emptyList(), Category.CALENDAR, RS),
        s("Zoom", listOf("zoom"), listOf("zoom.us"), Category.CALENDAR, RS),
        s("Google Meet", listOf("google meet"), listOf("meet.google.com"), Category.CALENDAR, RS),
        s("Calendly", listOf("calendly"), listOf("calendly.com"), Category.CALENDAR, RS),
        // Code, issues & docs
        s("GitHub", listOf("github"), listOf("github.com"), Category.ISSUE, R),
        s("GitLab", listOf("gitlab"), listOf("gitlab.com"), Category.ISSUE, R),
        s("Linear", listOf("linear"), listOf("linear.app"), Category.ISSUE, R),
        s("Jira", listOf("jira"), listOf("atlassian.net"), Category.ISSUE, R),
        s("Asana", listOf("asana"), listOf("asana.com"), Category.ISSUE, R),
        s("Trello", listOf("trello"), listOf("trello.com"), Category.ISSUE, R),
        s("ClickUp", listOf("clickup"), listOf("clickup.com"), Category.ISSUE, R),
        s("Monday", listOf("monday.com", "monday"), listOf("monday.com"), Category.ISSUE, R),
        s("Todoist", listOf("todoist"), listOf("todoist.com"), Category.ISSUE, R),
        s("Basecamp", listOf("basecamp"), listOf("basecamp.com"), Category.ISSUE, R),
        s("Notion", listOf("notion"), listOf("notion.so", "notion.site"), Category.ISSUE, R),
        s("Figma", listOf("figma"), listOf("figma.com"), Category.ISSUE, R),
        s("Google Docs", listOf("google docs", "google sheets"), listOf("docs.google.com"), Category.ISSUE, R),
        s("Google Drive", listOf("google drive"), listOf("drive.google.com"), Category.ISSUE, R),
        s("Loom", listOf("loom"), listOf("loom.com"), Category.ISSUE, R),
        // Ops, monitoring & deploys
        s("Sentry", listOf("sentry"), listOf("sentry.io"), Category.OPS, INV),
        s("PagerDuty", listOf("pagerduty"), listOf("pagerduty.com"), Category.OPS, INV),
        s("Datadog", listOf("datadog"), listOf("datadoghq.com"), Category.OPS, INV),
        s("Better Stack", listOf("better stack", "betterstack"), listOf("betterstack.com"), Category.OPS, INV),
        s("Vercel", listOf("vercel"), listOf("vercel.com"), Category.OPS, INV),
        s("Netlify", listOf("netlify"), listOf("netlify.com"), Category.OPS, INV),
        s("Cloudflare", listOf("cloudflare"), listOf("cloudflare.com"), Category.OPS, INV),
        s("CircleCI", listOf("circleci"), listOf("circleci.com"), Category.OPS, INV),
        s("Supabase", listOf("supabase"), listOf("supabase.com"), Category.OPS, INV),
        s("AWS", listOf("aws", "amazon web services"), listOf("aws.amazon.com"), Category.OPS, INV),
        // Commerce & CRM
        s("Stripe", listOf("stripe"), listOf("stripe.com"), Category.COMMERCE, FU),
        s("PayPal", listOf("paypal"), listOf("paypal.com"), Category.COMMERCE, FU),
        s("Shopify", listOf("shopify"), listOf("shopify.com", "myshopify.com"), Category.COMMERCE, FU),
        s("HubSpot", listOf("hubspot"), listOf("hubspot.com"), Category.COMMERCE, FU),
        s("Salesforce", listOf("salesforce"), listOf("salesforce.com", "force.com"), Category.COMMERCE, FU),
        // Social & calls
        s("X", listOf("twitter", "x"), listOf("x.com", "twitter.com"), Category.SOCIAL, R),
        s("LinkedIn", listOf("linkedin"), listOf("linkedin.com"), Category.SOCIAL, R),
        s("Voicemail", listOf("voicemail"), emptyList(), Category.CALL, R),
        s("Missed Call", listOf("missed call"), emptyList(), Category.CALL, R),
        s("Phone", listOf("phone", "facetime"), emptyList(), Category.CALL, R),
    )

    fun service(named: String): ServiceDef? {
        val clean = CardText.trim(DraftCards.split(named).first).lowercase()
        if (clean.isEmpty()) return null
        SERVICES.firstOrNull { it.canonical.lowercase() == clean || clean in it.aliases }?.let { return it }
        // Whole words only: "Mailchimp" is not Email, "Bloomberg" not Loom.
        return serviceByWords(clean, minAliasLength = 2)
    }

    /** Lowercased runs of letters and digits: "Acme Slack (DM)" -> ["acme", "slack", "dm"]. */
    internal fun wordTokens(text: String): List<String> = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    internal val ALIAS_TOKENS: List<Pair<ServiceDef, List<Pair<String, List<String>>>>> = SERVICES.map { d -> d to d.aliases.map { it to wordTokens(it) } }

    internal fun containsRun(words: List<String>, run: List<String>): Boolean {
        if (run.isEmpty() || run.size > words.size) return false
        return (0..words.size - run.size).any { words.subList(it, it + run.size) == run }
    }

    internal fun serviceByWords(text: String, minAliasLength: Int, hostedOnly: Boolean = false): ServiceDef? {
        val words = wordTokens(text)
        if (words.isEmpty()) return null
        for ((def, aliases) in ALIAS_TOKENS) {
            if (hostedOnly && def.hosts.isEmpty()) continue
            for ((alias, run) in aliases) if (CardText.count(alias) >= minAliasLength && containsRun(words, run)) return def
        }
        return null
    }

    fun service(url: URI): ServiceDef? {
        val host = url.host?.lowercase()?.trimEnd('.') ?: return null
        for (def in SERVICES) for (domain in def.hosts) if (host == domain || host.endsWith(".$domain")) return def
        return null
    }

    fun serviceFromEmail(raw: String): ServiceDef? {
        val lower = raw.lowercase()
        val at = lower.lastIndexOf('@')
        if (at < 0) return null
        val domain = lower.substring(at + 1).trim { !(it.isLetterOrDigit() || it == '.' || it == '-') }
        return when (domain) {
            "gmail.com", "googlemail.com" -> service("Gmail")
            "outlook.com", "hotmail.com", "live.com" -> service("Outlook")
            "icloud.com", "me.com" -> service("Apple Mail")
            else -> null
        }
    }

    fun isMeetingURL(url: URI): Boolean {
        val host = url.host?.lowercase() ?: return false
        if (host == "zoom.us" || host.endsWith(".zoom.us")) return true
        if (host == "meet.google.com") return true
        if ((host == "teams.microsoft.com" || host.endsWith(".teams.microsoft.com")) && (url.path ?: "").lowercase().contains("meetup")) return true
        if (host == "webex.com" || host.endsWith(".webex.com")) return true
        return false
    }

    // ---- Tool call parsing ----

    /** The alert a tool call holds; nil when it isn't one, it failed or it says nothing. */
    fun parse(t: Part.Tool): Alert? {
        if (t.toolName !in TOOLS || t.isError) return null
        val o = CardText.args(t) ?: return null
        val defaultApp = when (t.toolName) {
            SLACK_TOOL -> "Slack"
            "email_notification" -> "Email"
            "calendar_alert", "event_notification" -> "Calendar"
            "github_notification" -> "GitHub"
            "incident_alert" -> "Incident"
            else -> ""
        }
        val alert = parse(o, defaultApp) ?: return null
        // The id the add-on hands the bot (alerts.py `alert_id`): the raw trimmed app, from, where and body args.
        val rawBody = CardText.trimmed(o["body"])
        return if (rawBody.isNotEmpty()) alert.copy(id = id(CardText.trimmed(o["app"]), CardText.trimmed(o["from"]), CardText.trimmed(o["where"]), rawBody)) else alert
    }

    private val GENERIC_APPS = setOf("", "email", "mail", "notification", "alert", "calendar", "meeting", "event")

    fun parse(o: JsonObject, defaultApp: String = ""): Alert? {
        val body = firstTrimmed(o, listOf("body", "preview", "message_preview", "actual_message", "quote", "excerpt", "snippet", "message", "text", "content", "description"))
        var note = firstTrimmed(o, listOf("note", "bot_note", "bot_message", "bot_comment", "commentary", "context", "bot_summary", "assistant_note", "reason", "notes"))
        val rawSummary = firstTrimmed(o, listOf("summary"))
        var title = line(firstValue(o, listOf("title", "subject", "headline", "event")), 140)
        if (rawSummary.isNotEmpty()) {
            if (body.isNotEmpty() && note.isEmpty() && (CardText.count(rawSummary) > 90 || rawSummary.contains("\n") || rawSummary.contains(". ") || rawSummary.endsWith("."))) {
                if (rawSummary != body) note = rawSummary
            } else if (title.isEmpty()) {
                title = line(JsonPrimitive(rawSummary), 140)
            } else if (note.isEmpty() && rawSummary != body && rawSummary != title) {
                note = rawSummary
            }
        }
        if (note.isNotEmpty() && note == body) note = ""
        if (body.isEmpty() && note.isEmpty() && title.isEmpty()) return null

        val link = parseLink(o)
        val from = line(firstValue(o, listOf("from", "sender", "author", "user", "person", "organizer", "caller", "customer")), 100)
        var rawApp = line(firstValue(o, listOf("app", "platform", "source", "service", "provider")), 40)
        val lowerApp = rawApp.lowercase()
        if (lowerApp in GENERIC_APPS) {
            val inferred = link?.url?.let(::service)
            if (inferred != null) {
                // Keep "Google Calendar" even if the join link is Zoom; only upgrade generic names when they agree or rawApp is empty.
                if (rawApp.isEmpty() || lowerApp == "notification" || lowerApp == "alert" ||
                    ((lowerApp == "email" || lowerApp == "mail") && inferred.category == Category.EMAIL) ||
                    (lowerApp == "calendar" && inferred.category == Category.CALENDAR)) rawApp = inferred.canonical
            } else if (rawApp.isEmpty() || lowerApp == "email" || lowerApp == "mail") {
                serviceFromEmail(from)?.let { rawApp = it.canonical }
            }
        }
        if (rawApp.isEmpty()) rawApp = defaultApp.ifEmpty { "Notification" }

        val split = DraftCards.split(rawApp)
        val appBase = split.first.ifEmpty { rawApp }
        val def = service(appBase)
        val app = def?.canonical ?: appBase

        var workspace = line(firstValue(o, listOf("workspace", "team", "server", "via", "org", "organization", "account")), 60)
        if (workspace.isEmpty()) workspace = line(JsonPrimitive(split.third), 60)
        if (workspace.isEmpty()) link?.url?.let { workspace = slackWorkspace(it) ?: "" }

        var place = line(firstValue(o, listOf("where", "channel", "place", "room", "conversation", "repo", "repository", "project", "location")), 100)
        if (place.isEmpty()) place = line(firstValue(o, listOf("issue", "pr", "ticket")), 60)
        val `when` = line(firstValue(o, listOf("when", "time", "timestamp", "sent", "date")), 60)
        // Not `event` or `type`: `event` is already the title, and `type: "message"` is no badge.
        var badge = line(firstValue(o, listOf("badge", "kind", "tag", "event_type", "status_badge")), 24)
        if (badge.isNotEmpty() && badge.lowercase() == title.lowercase()) badge = ""
        if (badge.isEmpty() && CardText.bool(o["urgent"]) == true) badge = "Urgent"
        if (badge.isEmpty() && CardText.bool(o["mention"]) == true) badge = "Mention"
        if (badge.isEmpty() && CardText.bool(o["critical"]) == true) badge = "Critical"
        val normalizedBadge = normalizeBadge(badge)

        val effectiveBody = if (body.isEmpty() && note.isEmpty()) title else body
        val effectiveTitle = if (body.isEmpty() && note.isEmpty()) "" else title
        val severityText = listOf(effectiveBody, note).filter { it.isNotEmpty() }.joinToString(" ")

        val category = parseCategory(o["category"], def, app, normalizedBadge)
        val severity = parseSeverity(o["severity"] ?: o["level"], normalizedBadge, category, effectiveTitle, severityText)
        val meta = parseMeta(o, place, `when`, normalizedBadge, note)
        val idSeed = effectiveBody.ifEmpty { note }
        val base = Alert(
            id = id(app, from, place, idSeed), app = app, workspace = workspace, from = from, place = place, `when` = `when`,
            badge = normalizedBadge, title = effectiveTitle, note = note,
            body = if (app.lowercase().contains("slack")) cleanSlackMrkdwn(effectiveBody) else effectiveBody,
            category = category, severity = severity, meta = meta,
            attachments = parseAttachments(o["attachments"]), reactions = parseReactions(o["reactions"]),
            thread = DraftCards.thread(o["thread"]), link = link?.let { Link(linkTitle(it.title, app, it.url), it.url) },
            suggestedReply = CardText.trimmed(firstValue(o, listOf("suggested_reply", "draft", "reply"))),
            action = parseAction(o, category, severity, normalizedBadge, o["reply_to"] != null),
        )
        return base.copy(replyTo = parseReplyTo(o["reply_to"], base))
    }

    internal fun normalizeBadge(raw: String): String {
        val t = CardText.trim(raw)
        if (t.isEmpty()) return ""
        return when (t.lowercase()) {
            "dm", "direct message", "direct_message" -> "DM"
            "mention", "at_mention" -> "Mention"
            "thread", "thread_reply", "thread reply" -> "Thread"
            "urgent", "high", "priority" -> "Urgent"
            "critical", "p0", "p1", "sev0", "sev1" -> "Critical"
            "alert" -> "Alert"
            "pr", "pull_request", "pull request" -> "PR"
            "ci_failed", "ci failed", "build_failed", "workflow_failed" -> "CI Failed"
            "deploy_failed", "deploy failed" -> "Deploy Failed"
            "payment_failed", "payment failed" -> "Payment Failed"
            "missed_call", "missed call" -> "Missed Call"
            "review_requested", "review requested" -> "Review"
            "in_review", "in review" -> "In Review"
            "in_progress", "in progress" -> "In Progress"
            else -> CardText.prefix(t, 1).uppercase() + t.substring(CardText.prefix(t, 1).length)
        }
    }

    // ---- Category, severity and action ----

    private fun parseCategory(v: JsonElement?, def: ServiceDef?, app: String, badge: String): Category {
        CardText.str(v)?.let(CardText::trim)?.lowercase()?.takeIf { it.isNotEmpty() }?.let { raw ->
            when (raw) {
                "messaging", "chat", "dm" -> return Category.MESSAGING
                "email", "mail" -> return Category.EMAIL
                "calendar", "meeting", "event" -> return Category.CALENDAR
                "issue", "code", "pr", "ticket", "doc", "docs" -> return Category.ISSUE
                "ops", "incident", "deploy", "ci", "monitor", "error" -> return Category.OPS
                "commerce", "payment", "billing", "crm", "order" -> return Category.COMMERCE
                "social" -> return Category.SOCIAL
                "call", "phone", "voicemail" -> return Category.CALL
            }
        }
        if (def != null) return def.category
        val b = badge.lowercase()
        if (listOf("ci", "deploy", "incident", "outage", "error").any { b.contains(it) }) return Category.OPS
        if (listOf("meeting", "invite", "reminder").any { b.contains(it) }) return Category.CALENDAR
        if (listOf("payment", "dispute", "order").any { b.contains(it) }) return Category.COMMERCE
        if (listOf("pr", "review", "issue").any { b.contains(it) }) return Category.ISSUE
        if (wordTokens(app).any { it == "mail" || it == "email" }) return Category.EMAIL
        return Category.GENERAL
    }

    private fun parseSeverity(v: JsonElement?, badge: String, category: Category, title: String, body: String): Severity {
        CardText.str(v)?.let(CardText::trim)?.lowercase()?.takeIf { it.isNotEmpty() }?.let { raw ->
            when (raw) {
                "critical", "error", "failed", "failure", "urgent", "high", "danger", "red" -> return Severity.CRITICAL
                "warning", "warn", "medium", "amber", "yellow" -> return Severity.WARNING
                "positive", "success", "ok", "resolved", "good", "green" -> return Severity.POSITIVE
                "normal", "info", "low" -> return Severity.NORMAL
            }
        }
        return inferSeverity(badge, category, title, body)
    }

    /** The iPhone's `inferSeverity`: the badge, an ops "Alert", then the headline's words (the body is not read). */
    @Suppress("UNUSED_PARAMETER")
    internal fun inferSeverity(badge: String, category: Category, title: String, body: String): Severity {
        val fromBadge = severityFromBadge(badge)
        if (fromBadge != Severity.NORMAL) return fromBadge
        if (category == Category.OPS && badge.lowercase() == "alert") return Severity.CRITICAL
        val t = title.lowercase()
        if (listOf("failed", "outage", "dispute", "critical").any { t.contains(it) }) return Severity.CRITICAL
        if (t.contains("warning") || t.contains("overdue")) return Severity.WARNING
        return Severity.NORMAL
    }

    internal fun severityFromBadge(badge: String): Severity = when (badge.lowercase()) {
        "urgent", "critical", "error", "failed", "ci failed", "deploy failed", "payment failed", "incident", "outage", "dispute", "missed call" -> Severity.CRITICAL
        "warning", "reminder", "overdue", "expiring", "pending" -> Severity.WARNING
        "merged", "deployed", "resolved", "approved", "paid", "ci passed" -> Severity.POSITIVE
        else -> Severity.NORMAL
    }

    private fun parseAction(o: JsonObject, category: Category, severity: Severity, badge: String, hasExplicitReplyTo: Boolean): ActionKind {
        val custom = line(o["action_label"], 24)
        if (CardText.bool(o["replyable"]) == false) return if (custom.isNotEmpty()) ActionKind.Custom(custom) else ActionKind.None
        if (custom.isNotEmpty()) return ActionKind.Custom(custom)
        val kind = line(firstValue(o, listOf("action", "action_kind")), 24).lowercase()
        if (kind.isNotEmpty()) return when (kind) {
            "reply" -> ActionKind.Reply
            "respond", "rsvp" -> ActionKind.Respond
            "investigate", "triage", "debug" -> ActionKind.Investigate
            "follow_up", "followup", "follow up" -> ActionKind.FollowUp
            "none", "off", "read_only" -> ActionKind.None
            else -> ActionKind.Custom(CardText.prefix(kind, 1).uppercase() + kind.substring(CardText.prefix(kind, 1).length))
        }
        if (hasExplicitReplyTo) return ActionKind.Reply
        return defaultAction(category, severity, badge, null)
    }

    /** A failure badge asks to investigate, a good ops event to follow up; else the service's own action, else the kind's. */
    internal fun defaultAction(category: Category, severity: Severity, badge: String, def: ServiceDef?): ActionKind {
        val b = badge.lowercase()
        if (b == "ci failed" || b == "deploy failed" || b == "incident" || b == "outage" || b == "error") return ActionKind.Investigate
        if (category == Category.OPS && severity == Severity.POSITIVE) return ActionKind.FollowUp
        if (def != null) return def.defaultAction
        return when (category) {
            Category.MESSAGING, Category.EMAIL, Category.ISSUE, Category.SOCIAL, Category.CALL -> ActionKind.Reply
            Category.CALENDAR -> ActionKind.Respond
            Category.OPS -> ActionKind.Investigate
            Category.COMMERCE -> ActionKind.FollowUp
            Category.GENERAL -> if (severity == Severity.CRITICAL) ActionKind.Investigate else ActionKind.Reply
        }
    }

    private val TOP_META = listOf(
        "status" to "Status", "priority" to "Priority", "branch" to "Branch", "environment" to "Env", "env" to "Env", "amount" to "Amount",
        "due" to "Due", "duration" to "Duration", "attendees" to "Attendees", "events" to "Events", "assignee" to "Assignee", "order" to "Order", "reason" to "Reason",
    )

    private fun parseMeta(o: JsonObject, existingPlace: String, existingWhen: String, existingBadge: String, existingNote: String): List<MetaField> {
        val out = ArrayList<MetaField>()
        val seen = HashSet<String>()
        fun add(label: String, value: String) {
            val v = CardText.trim(value)
            if (v.isEmpty() || out.size >= MAX_META) return
            val lower = v.lowercase()
            if (lower == existingPlace.lowercase() || lower == existingWhen.lowercase() || lower == existingBadge.lowercase()) return
            if (!seen.add(label.lowercase() + "|" + lower)) return
            out += MetaField(CardText.prefix(label, 24), CardText.prefix(v, 48))
        }
        val raw = o["meta"] ?: o["fields"] ?: o["details"]
        if (raw != null) {
            val list = CardText.arr(raw)
            val dict = CardText.obj(raw)
            if (list != null) for (item in list) {
                val io = CardText.obj(item)
                val s = CardText.str(item)
                if (io != null) add(line(firstValue(io, listOf("label", "key", "name")), 24), line(firstValue(io, listOf("value", "text")), 48))
                else if (s != null) {
                    val colon = s.indexOf(':')
                    if (colon >= 0) add(CardText.trimSpaces(s.substring(0, colon)), CardText.trimSpaces(s.substring(colon + 1))) else add("", s)
                }
            } else if (dict != null) for (key in dict.keys.sorted()) {
                add(capitalized(key.replace("_", " ")), line(dict[key], 48))
            }
        }
        for ((key, label) in TOP_META) {
            if (out.size >= MAX_META) break
            // A `reason` already shown as the note isn't repeated in the foot line.
            if (key == "reason" && existingNote.isNotEmpty() && CardText.trimmed(o[key]) == existingNote) continue
            val v = o[key] ?: continue
            val s = CardText.str(v)
            val n = CardText.int(v)
            val a = CardText.arr(v)
            when {
                s != null -> add(label, line(JsonPrimitive(s), 48))
                n != null -> add(label, "$n")
                a != null -> a.mapNotNull { CardText.str(it) }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { add(label, it.take(3).joinToString(", ")) }
            }
        }
        return out
    }

    /** Foundation's `capitalized`: each word's first letter upper, the rest lower. */
    internal fun capitalized(s: String): String = s.split(" ").joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }

    /** Cleans raw Slack mrkdwn angle-bracket tokens (`<#C123|launch>`, `<@U123|dana>`, `<https://x|label>`, `<!here>`). */
    fun cleanSlackMrkdwn(text: String): String = text
        .replace(Regex("<#[A-Z0-9]+\\|([^>]+)>"), "#$1")
        .replace(Regex("<@[A-Z0-9]+\\|([^>]+)>"), "@$1")
        .replace(Regex("<!(here|channel|everyone)(?:\\|[^>]+)?>"), "@$1")
        .replace(Regex("<(https?://[^|>]+)\\|([^>]+)>"), "$2")

    /** A clean workspace label from a Slack URL like `https://acme-eng.slack.com/archives/…` -> "Acme Eng". */
    fun slackWorkspace(url: URI): String? {
        val host = url.host?.lowercase() ?: return null
        if (!host.endsWith(".slack.com")) return null
        val sub = host.dropLast(".slack.com".length)
        if (sub.isEmpty() || sub.contains('.') || sub in setOf("", "app", "api", "files", "hooks", "my", "www", "slack", "example")) return null
        return sub.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    // ---- Ids and words ----

    /** The `n-<8hex>` alert id: SHA-256 of the trimmed fields joined by newlines (the add-on's `alert_id` in alerts.py). */
    fun id(app: String, from: String, place: String, body: String): String =
        "n-" + CardText.hash8(listOf(app, from, place, body).joinToString("\n") { CardText.trim(it) })

    fun rowId(messageId: String, suffix: String): String = "$messageId|alert$suffix"

    fun defaultLinkTitle(app: String, url: URI? = null): String {
        url?.host?.lowercase()?.let { host ->
            if (host == "zoom.us" || host.endsWith(".zoom.us")) return "Join Zoom"
            if (host == "meet.google.com") return "Join Meet"
            if ((host == "teams.microsoft.com" || host.endsWith(".teams.microsoft.com")) && (url.path ?: "").lowercase().contains("meetup")) return "Join Meeting"
        }
        val clean = CardText.trim(app)
        // "Open in <App>" only when the link goes to that app; anywhere else the button names the host.
        if (url != null) {
            val appService = service(clean)?.canonical ?: clean
            val hostService = service(url)
            if (clean.isNotEmpty() && hostService != null && hostService.canonical == appService) return "Open in $clean"
            return openHostTitle(url)
        }
        if (clean.isEmpty() || clean.lowercase() == "notification" || clean.lowercase() == "incident") return "Open"
        return "Open in $clean"
    }

    /** "Open example.net": the link's own host, without `www.`. */
    fun openHostTitle(url: URI): String {
        var host = url.host?.lowercase() ?: return "Open"
        if (host.isEmpty()) return "Open"
        if (host.startsWith("www.")) host = host.substring(4)
        return "Open $host"
    }

    /** The bot's own link title, unless it names a service the link doesn't go to. No title gets [defaultLinkTitle]. */
    fun linkTitle(title: String, app: String, url: URI): String {
        val t = CardText.trim(title)
        if (t.isEmpty()) return defaultLinkTitle(app, url)
        val named = serviceByWords(t, minAliasLength = 2, hostedOnly = true)
        if (named != null && named.canonical != service(url)?.canonical) return openHostTitle(url)
        return t
    }

    /** Header detail beside the sender: "#launch", "Acme · #launch". */
    fun headerDetail(a: Alert): String = listOf(a.workspace, a.place).filter { it.isNotEmpty() }.joinToString(" · ")

    /** 1–2 uppercase initials ("Dana Reyes" -> "DR", "alex.rivera@example.com" -> "AR"). */
    fun initials(name: String): String {
        var cleaned = CardText.trim(name.replace(Regex("<[^>]*>"), " ").replace(Regex("\\([^)]*\\)"), " "))
        val at = cleaned.indexOf('@')
        if (!cleaned.contains(' ') && at > 0) cleaned = cleaned.substring(0, at)
        val words = cleaned.split(Regex("[\\s._-]+")).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        val first = words.firstOrNull()?.firstOrNull() ?: return ""
        if (words.size >= 2) return ("$first" + words.last().first()).uppercase()
        return first.uppercase()
    }

    fun threadTitle(a: Alert): String = if (a.thread.size == 1) "Show Earlier Message" else "Show Thread (${a.thread.size})"

    private val READY_BOILERPLATE = Regex(
        """^(?:(?:here(?:'s| is)|i(?:'ve| have)?\s+(?:shown|posted|shared|surfaced))\s+(?:the|a|your)\s+(?:new\s+)?(?:slack|discord|gmail|email|calendar|github|linear|sentry|message|channel|dm)?\s*(?:notification|alert|message|update)(?:\s+(?:above|below))?[.!]?|new\s+(?:slack|email|gmail|calendar|github|discord|linear|sentry)?\s*(?:notification|alert|message)[.!]?)$""",
    )

    fun isReadyBoilerplate(text: String): Boolean {
        val t = CardText.trim(text)
        if (t.isEmpty() || CardText.count(t) > 100 || t.any(CardText::isNewline) || t.contains("http://") || t.contains("https://") || t.contains("`")) return false
        return READY_BOILERPLATE.containsMatchIn(CardText.collapsed(t))
    }

    // ---- The quick action's wire message and the state read back ----

    const val MARK_LEAD = "[Hermes HQ alert "
    private val MARK = Regex("""^\s*\[Hermes HQ alert (n-[0-9a-f]{8}): (reply|respond|investigate|follow_up|action)\]""")
    /** The custom action's label as `contextInstruction` writes it into the footer. */
    private val CUSTOM_LABEL = Regex("""—\s+([^—\n]{1,40}): handle this request for the alert\.\)\s*$""")
    private val FOOTER_LEADS = listOf("(Replying to ", "(Responding to ", "(Investigating ", "(Following up on ", "(Acting on ")

    /** What a quick reply or action from an alert card sends. */
    fun replyMessage(a: Alert, text: String): String {
        val words = CardText.trim(text)
        val appName = a.replyTo?.app?.takeIf { it.isNotEmpty() } ?: a.app
        val dest = a.replyDestination
        val action = if (a.action == ActionKind.None) ActionKind.Reply else a.action
        val lead = FOOTER_LEADS.firstOrNull { it.drop(1).startsWith(action.bannerLead) } ?: "(Acting on "
        // The thread the reply belongs in, so the bot can post it there.
        val threadRef = CardText.trim(a.replyTo?.threadRef ?: "")
        val thread = if (threadRef.isEmpty()) "" else ", thread $threadRef"
        val context = if (dest.lowercase().contains(appName.lowercase()) || appName.isEmpty()) "$lead$dest$thread — ${action.contextInstruction})"
        else "$lead$dest on $appName$thread — ${action.contextInstruction})"
        return listOf("$MARK_LEAD${a.id}: ${action.wireVerb}]", words, context).joinToString("\n")
    }

    /** The alert a message of yours acts on, and your words (the mark and context footer left out). */
    fun reply(text: String): Pair<String, String>? {
        if (!CardText.dropLeadingWhite(text).startsWith(MARK_LEAD)) return null
        val g = MARK.find(text) ?: return null
        val id = g.groupValues[1]
        val raw = CardText.trim(text).split("\n")
        if (raw.size <= 1) return id to ""
        val body = raw.drop(1).toMutableList()
        val last = CardText.trimSpaces(body.last())
        if (FOOTER_LEADS.any { last.startsWith(it) } && last.endsWith(")")) body.removeAt(body.size - 1)
        return id to CardText.trim(body.joinToString("\n"))
    }

    /** Your bubble's words for a quick reply or action (the wire header and context footer hidden). */
    fun bubbleWords(text: String): String? {
        val (_, words) = reply(text) ?: return null
        if (words.isNotEmpty()) return words
        // An action sent with no words shows the action's own word, never "Replied".
        return when (MARK.find(text)?.groupValues?.get(2) ?: "reply") {
            "respond" -> ActionKind.Respond.emptyWord
            "investigate" -> ActionKind.Investigate.emptyWord
            "follow_up" -> ActionKind.FollowUp.emptyWord
            "action" -> CUSTOM_LABEL.find(text)?.groupValues?.get(1)?.let(CardText::trimSpaces)?.takeIf { it.isNotEmpty() } ?: "Sent"
            else -> ActionKind.Reply.emptyWord
        }
    }

    // ---- Plugin cards ----

    private val ALERT_DIRECTIVES = setOf(
        TOOL, SLACK_TOOL, "notification_card", "alert_card", "notify_alert", "show_notification",
        "message_alert", "slack_alert", "email_notification", "email_alert", "calendar_alert",
        "event_notification", "event_alert", "github_notification", "github_alert", "incident_alert",
        "alert", "notification",
    )

    /** The alert a plugin card holds: an alert directive's attributes, or a notification plugin's own words. */
    fun parsePluginCard(card: PluginCard, text: String): Alert? {
        val directive = (card.directiveName ?: "").lowercase()
        val pluginLower = card.pluginId.lowercase()
        val isAlertDirective = directive in ALERT_DIRECTIVES
        // Whole words: "context-saver" is not Messages ("text"), "frontend-preview" not Front.
        val matched = serviceByWords(pluginLower, minAliasLength = 4)
        val isNotifyPlugin = matched != null || listOf("notify", "alert", "inbox", "mail", "calendar").any { pluginLower.contains(it) }
        if (!isAlertDirective && !isNotifyPlugin) return null
        if (card.directiveAttrs.isNotEmpty()) {
            // Attributes make an alert only under an alert directive; any other plugin card stays its notice.
            if (!isAlertDirective) return null
            val obj = LinkedHashMap<String, JsonElement>()
            for ((k, v) in card.directiveAttrs) obj[k] = JsonPrimitive(v)
            if (obj["body"] == null && obj["text"] == null && obj["message"] == null && CardText.trim(text).isNotEmpty()) obj["body"] = JsonPrimitive(text)
            return parse(JsonObject(obj), matched?.canonical ?: "")
        }
        return extractPlainText(text)?.alert
    }

    // ---- Plain words ----

    /** One plain-text notification (the first of [extractPlainTextBatch]). */
    fun extractPlainText(raw: String): ExtractedPlainText? {
        val batch = extractPlainTextBatch(raw) ?: return null
        val first = batch.alerts.firstOrNull() ?: return null
        return ExtractedPlainText(batch.before, first, batch.after)
    }

    /** One or more notifications in a settled reply or a digest, with the bot's own words before and after; nil for prose. */
    fun extractPlainTextBatch(raw: String): ExtractedPlainTextBatch? = MessageAlertPlainText.extractBatch(raw)

    /** "Show Original": the text part a card was read from draws as the bot's plain bubble again. */
    fun originalKey(messageId: String, partIndex: Int): String = "$messageId|orig|$partIndex"

    /** The key for a card read from plain text (row suffix `t3`, or `t3_1` in a digest); nil for tool and plugin cards. */
    fun originalKey(rowId: String, messageId: String): String? {
        val lead = rowId(messageId, "t")
        if (!rowId.startsWith(lead)) return null
        val rest = rowId.substring(lead.length).split("_")
        if (rest.size !in 1..2 || rest.any { r -> r.isEmpty() || !r.all { it.isDigit() } }) return null
        return originalKey(messageId, rest[0].toIntOrNull() ?: return null)
    }

    /**
     * Whether a reply draws a card of its own (an alert, a draft, an ask, a deck, products or an order, flights or
     * hotels): its plain words are then never read as alerts.
     */
    fun hasSpecialCard(m: ChatMessage): Boolean = CardText.tools(m).any { c ->
        (c.toolName in TOOLS && parse(c) != null) || DraftCards.draft(c) != null || AskCards.parse(c) != null ||
            c.toolName == ProactiveDeckCards.TOOL || c.toolName in ShoppingCards.TOOLS || c.toolName in TravelCards.TOOLS
    }

    /** Whether a reply's words may be read as alerts: settled, and no card of its own. */
    fun readsText(m: ChatMessage): Boolean = m.role == ChatMessage.Role.ASSISTANT && !CardText.streaming(m) && !m.pending && !hasSpecialCard(m)

    /**
     * Every alert card in a message as (row id, alert): a plugin card's, then the tool calls' (a call repeated with
     * the same words is one card), then a settled reply's plain words when it draws no card of its own.
     */
    fun alerts(m: ChatMessage): List<Pair<String, Alert>> {
        if (m.role == ChatMessage.Role.SYSTEM) {
            val card = m.pluginCard ?: return emptyList()
            val a = parsePluginCard(card, CardText.texts(m).joinToString("\n")) ?: return emptyList()
            return listOf(rowId(m.id, "pcard") to a)
        }
        if (m.role != ChatMessage.Role.ASSISTANT) return emptyList()
        val out = ArrayList<Pair<String, Alert>>()
        val seen = HashSet<String>()
        for (c in CardText.tools(m)) {
            if (c.toolName !in TOOLS) continue
            val a = parse(c) ?: continue
            if (seen.add(a.id)) out += rowId(m.id, c.toolCallId) to a
        }
        if (readsText(m)) m.parts.forEachIndexed { i, p ->
            val batch = (p as? Part.Text)?.let { extractPlainTextBatch(it.text) } ?: return@forEachIndexed
            if (batch.alerts.size == 1) out += rowId(m.id, "t$i") to batch.alerts[0]
            else batch.alerts.forEachIndexed { j, a -> out += rowId(m.id, "t${i}_$j") to a }
        }
        return out
    }

    /** Row id -> your latest quick reply and how far it got. A reply marks every card with its id shown before it. */
    fun repliesByRow(messages: List<ChatMessage>, queued: List<String> = emptyList()): Map<String, RowReply> {
        fun marked(t: String) = CardText.dropLeadingWhite(t).startsWith(MARK_LEAD)
        if (queued.none(::marked) && messages.none { m -> m.role == ChatMessage.Role.USER && CardText.texts(m).any(::marked) }) return emptyMap()
        val rows = HashMap<String, MutableList<String>>()
        val out = HashMap<String, RowReply>()
        for (m in messages) {
            for ((row, a) in alerts(m)) rows.getOrPut(a.id) { ArrayList() } += row
            if (m.role != ChatMessage.Role.USER) continue
            val delivery = CardDelivery.of(m)
            for (t in CardText.texts(m)) {
                val (id, words) = reply(t) ?: continue
                rows[id]?.forEach { out[it] = RowReply(words, delivery) }
            }
        }
        for (t in queued) { val (id, words) = reply(t) ?: continue; rows[id]?.forEach { out[it] = RowReply(words, CardDelivery.QUEUED) } }
        return out
    }

    // ---- JSON field helpers ----

    private fun firstValue(o: JsonObject, keys: List<String>): JsonElement? {
        for (k in keys) {
            val v = o[k] ?: continue
            if (CardText.isNull(v)) continue
            val s = CardText.str(v)
            if (s != null && CardText.trim(s).isEmpty()) continue
            return v
        }
        return null
    }

    private fun firstTrimmed(o: JsonObject, keys: List<String>): String = keys.firstNotNullOfOrNull { k -> CardText.trimmed(o[k]).takeIf { it.isNotEmpty() } } ?: ""

    private fun line(v: JsonElement?, max: Int) = CardText.line(v, max)

    private fun parseLink(o: JsonObject): Link? {
        CardText.obj(o["link"])?.let { l -> CardText.https(CardText.trimmed(l["url"]))?.let { return Link(line(l["title"], 60), it) } }
        val s = firstTrimmed(o, listOf("url", "permalink", "link", "join_url"))
        if (s.isNotEmpty()) CardText.https(s)?.let { return Link(line(o["link_title"], 60), it) }
        return null
    }

    private fun parseAttachments(v: JsonElement?): List<Attachment> = (CardText.arr(v) ?: emptyList()).mapNotNull { item ->
        val a = CardText.obj(item)
        if (a != null) {
            val name = line(firstValue(a, listOf("name", "title", "filename")), 80)
            if (name.isEmpty()) null else Attachment(name, line(firstValue(a, listOf("note", "size", "type", "detail")), 120))
        } else line(item, 80).takeIf { it.isNotEmpty() }?.let { Attachment(it, "") }
    }.take(MAX_ATTACHMENTS)

    private fun parseReactions(v: JsonElement?): List<Reaction> = (CardText.arr(v) ?: emptyList()).mapNotNull { item ->
        val r = CardText.obj(item)
        if (r != null) {
            val emoji = line(firstValue(r, listOf("emoji", "name", "icon")), 16)
            if (emoji.isEmpty()) null else Reaction(emoji, CardText.int(r["count"]))
        } else {
            val raw = line(item, 24)
            if (raw.isEmpty()) null else {
                val parts = raw.split(" ", limit = 2)
                val n = if (parts.size == 2) parts[1].toIntOrNull() else null
                if (n != null) Reaction(parts[0], n) else Reaction(raw, null)
            }
        }
    }.take(MAX_REACTIONS)

    private fun parseReplyTo(v: JsonElement?, a: Alert): ReplyTo {
        val r = CardText.obj(v) ?: JsonObject(emptyMap())
        val app = line(r["app"], 40)
        val to = line(firstValue(r, listOf("to", "user", "recipient")), 120)
        val place = line(firstValue(r, listOf("where", "channel", "place")), 120)
        return ReplyTo(app.ifEmpty { a.app }, to.ifEmpty { a.from }, place.ifEmpty { a.place }, line(r["from"], 120),
            line(firstValue(r, listOf("thread_ts", "thread_id", "thread")), 80))
    }
}
