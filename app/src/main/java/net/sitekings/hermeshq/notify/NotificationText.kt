package net.sitekings.hermeshq.notify

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Who an alert is from: the bot's name, the chat's own title, its group room, and whether it is a bot's chat. */
data class NotificationWho(val sender: String = "", val chat: String = "", val group: String = "", val bot: Boolean = false)

data class NotificationCopy(val title: String, val subtitle: String = "", val body: String)

/**
 * Alert words, ported from upstream HermesKit/Push/NotificationText.swift: who an alert is from and what it says,
 * with secrets masked. Shared cases: upstream Tests/Fixtures/push/notification-preview-cases.json.
 */
object NotificationText {
    const val REDACTED = "••••"
    const val PREVIEW_MAX = 180
    private const val HOST_PHRASE = "the computer running Hermes"

    fun notification(kind: String, who: NotificationWho?, text: String?, title: String? = null, body: String? = null, previews: Boolean = true): NotificationCopy {
        fun passed(value: String?, fallback: String): String =
            value?.let { redact(oneLine(it)).take(240) }?.takeIf { it.isNotEmpty() } ?: fallback
        when (kind) {
            "test" -> return NotificationCopy(passed(title, "HQ"), body = passed(body, "Notifications are working."))
            "plugin" -> return NotificationCopy(passed(title, "HQ"), body = if (previews) passed(body, "Notifications are working.") else "Open HQ to see what’s new")
            "credits" -> return NotificationCopy(passed(title, "Credits"), body = if (previews) passed(body, "Your credit balance changed.") else "Your credit balance changed")
        }
        val named = sanitized(who ?: NotificationWho())
        val sender = named.sender
        val group = named.group
        val chat = if (genericChat(named.chat) || named.chat == sender) "" else named.chat
        val bot = who?.bot == true || group.isNotEmpty()
        val name = when {
            group.isNotEmpty() -> if (sender.isEmpty()) group else "$sender · $group"
            bot || chat.isEmpty() -> sender
            else -> chat
        }
        val approval = kind == "approval.request" || kind == "approval"
        val reply = kind == "message.complete" || kind == "turnDone"
        if (!previews) {
            val from = if (sender.isEmpty()) group else if (group.isEmpty()) sender else "$sender in $group"
            val line = when {
                approval -> if (from.isEmpty()) "A request needs your approval" else "$from needs your approval"
                kind == "input" -> if (from.isEmpty()) "A question is waiting for your answer" else "$from is waiting for your answer"
                reply -> if (from.isEmpty()) "New reply" else "New reply from $from"
                kind == "turnError" -> if (from.isEmpty()) "A reply couldn’t finish" else "$from couldn’t finish a reply"
                kind == "backgroundDone" -> "A background task finished"
                else -> "Open HQ to see what’s new"
            }
            return NotificationCopy("", body = line)
        }
        val fallback = when {
            approval -> "Approval needed"
            kind == "input" -> "Question"
            reply -> "New reply"
            kind == "turnError" -> "Reply failed"
            kind == "backgroundDone" -> "Background task"
            else -> "HQ"
        }
        val heading = name.ifEmpty { fallback }
        val subtitle = if (group.isEmpty() && chat != heading) chat else ""
        val shown = preview(text ?: "")
        val line = when (kind) {
            "approval.request", "approval" -> {
                val command = commandSummary(text ?: "")
                val about = preview(body ?: "")
                if (command.isNotEmpty()) "Wants to run: $command" else about.ifEmpty { "Needs your approval" }
            }
            "input" -> shown.ifEmpty { "Waiting for your answer" }
            "message.complete", "turnDone" -> shown.ifEmpty { "New reply" }
            "turnError" -> if (shown.isEmpty()) "Couldn’t finish this reply" else "Couldn’t finish: ${errorSentence(preview(text ?: "", 150))}"
            "backgroundDone" -> shown.ifEmpty { "A background task finished" }
            else -> shown.ifEmpty { "Open HQ to see what’s new" }
        }
        return NotificationCopy(heading, subtitle, line)
    }

    fun sanitized(who: NotificationWho): NotificationWho {
        fun named(v: String, max: Int) = clip(redact(oneLine(v)), max)
        return NotificationWho(named(who.sender, 60), named(who.chat, 80), named(who.group, 60), who.bot)
    }

    fun genericChat(title: String) = title.lowercase() in setOf(
        "", "bot chat", "new chat", "new session", "new conversation", "untitled", "untitled chat", "untitled session", "chat",
    )

    fun oneLine(text: String) = replace(text, "\\s+") { " " }.trim()

    fun preview(markdown: String, max: Int = PREVIEW_MAX) = clip(oneLine(redact(plainText(redact(markdown)))), max)

    fun clip(text: String, max: Int = PREVIEW_MAX): String {
        if (text.length <= max) return text
        var cut = text.take(max - 1)
        val space = cut.lastIndexOf(' ')
        if (space >= 0 && space >= (max * 0.6).toInt()) cut = cut.substring(0, space)
        return replace(cut, "[\\s,.;:!?\\-–—]+$") { "" } + "…"
    }

    fun valueRequestLine(method: String, params: Map<String, String?>): String {
        fun v(k: String) = params[k]?.trim()?.takeIf { it.isNotEmpty() }
        return when (method) {
            "sudo" -> "Your administrator password is needed"
            "vault.unlock_prompt" -> "Unlock ${v("display_name") ?: v("backend") ?: "your password manager"} to continue"
            "vault.save_login" -> (v("site") ?: v("origin"))?.let { "Save your $it login?" } ?: "Save a login?"
            "vault.code" -> v("site")?.let { "A verification code for $it is needed" } ?: "A verification code is needed"
            else -> v("prompt") ?: "A password or secret is needed"
        }
    }

    fun commandSummary(command: String, max: Int = 120): String {
        val lines = command.split(Regex("\\r\\n|\\r|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val first = lines.firstOrNull() ?: return ""
        val line = clip(replace(redact(first), "\\s+") { " " }, max)
        return if (lines.size > 1 && !line.endsWith("…")) "$line …" else line
    }

    /** Whether an alert may offer Approve / Deny: the whole command is shown and nothing in it was masked. */
    fun approvable(summary: String) = summary.isNotEmpty() && !summary.endsWith("…") && !summary.contains(REDACTED)

    fun errorSentence(reason: String): String {
        val text = replace(reason.trim(), "\\.+$") { "" }
        val word = text.takeWhile { it.code < 128 && it.isLetter() }.lowercase()
        return if (word in setOf("usage", "this", "the", "your", "that", "a", "an", "it", "there")) text.take(1).lowercase() + text.drop(1) else text
    }

    /** Why a turn failed, in a few words: a usage limit and when it lifts, a chat open elsewhere, a known code, else the first sentence. */
    fun errorReason(
        error: String, code: String? = null, provider: String? = null, resetsAt: Double? = null,
        now: Instant = Instant.now(), locale: Locale = Locale.getDefault(), zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val limit = "\\b429\\b|usage[_ ]limit|rate[_ ]?limit|quota (?:is )?(?:exhausted|exceeded)|too many requests"
        if (code == "rate_limit" || code == "upstream_rate_limit" || matches(error, limit, true)) {
            var at = resetsAt
            if (at == null) first(error, "resets?_at[\"'\\s:=]+(\\d{10})\\b", true)?.let { at = it.toDouble() }
            if (at == null) for (wait in listOf(
                "retry after\\s+(\\d+(?:\\.\\d+)?)\\s*s", "resets?_in_seconds[\"'\\s:=]+(\\d+)", "retry-after[\"'\\s:=]+(\\d+)",
                "resets? in\\s+(\\d+)\\s*s(?:ec(?:ond)?s?)?\\b",
            )) {
                val s = first(error, wait, true)?.toDoubleOrNull()
                if (s != null) { at = now.epochSecond + s; break }
            }
            val who = provider?.takeIf { it.isNotEmpty() }?.let { it.take(1).uppercase() + it.drop(1) + " usage limit" } ?: "Usage limit"
            val until = at?.takeIf { it > now.epochSecond } ?: return errorSentence("$who reached")
            val whenAt = Instant.ofEpochMilli((until * 1000).toLong()).atZone(zone)
            val sameDay = whenAt.toLocalDate() == now.atZone(zone).toLocalDate()
            val fmt = DateTimeFormatter.ofPattern(if (sameDay) "h:mm a" else "EEE, MMM d h:mm a", locale)
            return errorSentence("$who reached until ${fmt.format(whenAt)}")
        }
        if (code == "SESSION_NOT_OWNED" || matches(error, "open in another Hermes window|another live owner|SESSION_NOT_OWNED|session has another", true)) {
            return "this chat is open somewhere else"
        }
        val known = mapOf(
            "auth" to "the AI service rejected the sign-in", "auth_permanent" to "the AI service rejected the sign-in", "billing" to "out of credits",
            "context_overflow" to "this conversation is too long", "payload_too_large" to "this message is too large", "timeout" to "the reply timed out",
            "stream_drop" to "the reply was cut off", "overloaded" to "the AI service is overloaded", "server_error" to "the AI service had a problem",
            "model_not_found" to "this model isn’t available", "content_policy_blocked" to "the AI service declined this request",
            "disk_full" to "the disk on $HOST_PHRASE is full", "loop_error" to "Hermes got stuck in a loop",
        )
        if (code != null) known[code]?.let { return it }
        val plain = preview(error, 150)
        return errorSentence(first(plain, "^(.{12,}?[.!?])\\s") ?: plain)
    }

    // ---- Markdown as plain text --------------------------------------------------------------------------------

    fun plainText(markdown: String): String {
        data class Line(val text: String, val end: String)
        val lines = ArrayList<Line>()
        var fence = ""
        val source = markdown.take(4000).replace("\r\n", "\n").replace("\r", "\n")
        for (raw in source.split("\n")) {
            val open = first(raw, "^\\s*(`{3,}|~{3,})")
            if (fence.isNotEmpty()) {
                if (open != null && open.first() == fence.first() && open.length >= fence.length &&
                    raw.trim().drop(open.length).trim().isEmpty()) fence = ""
                continue
            }
            if (open != null) { fence = open; lines += Line("[code]", ""); continue }
            var line = raw.trim()
            var end = ""
            if (line.isEmpty() || matches(line, "^([-*_]\\s*){3,}$") || matches(line, "^\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?$")) continue
            line = replace(line, "^(>\\s?)+") { "" }
            if (matches(line, "^#{1,6}\\s+")) { line = replace(line, "^#{1,6}\\s+") { "" }; end = ":" }
            else if (matches(line, "^([-*+]|\\d{1,3}[.)])\\s+")) {
                line = replace(replace(line, "^([-*+]|\\d{1,3}[.)])\\s+") { "" }, "^\\[[ xX]\\]\\s+") { "" }; end = "."
            } else if (line.startsWith("|")) {
                line = replace(replace(line, "^\\||\\|$") { "" }.trim(), "\\s*\\|\\s*") { " · " }; end = "."
            }
            lines += Line(line, end)
        }
        var text = lines.mapIndexed { i, l ->
            if (i < lines.size - 1 && l.end.isNotEmpty() && !matches(l.text, "[.!?:;,…]$")) l.text + l.end else l.text
        }.joinToString("\n")
        text = replace(text, "!\\[[^\\]]*\\]\\([^)]*\\)") { "[image]" }
        text = replace(text, "<img\\b[^>]*>", true) { "[image]" }
        text = replace(text, "\\[([^\\]]+)\\]\\([^)]*\\)") { it[1] }
        text = replace(text, "<(https?://[^>\\s]+)>") { it[1] }
        val out = StringBuilder()
        var rest = text
        val code = Regex("`[^`\\n]+`")
        while (true) {
            val m = code.find(rest) ?: break
            out.append(inline(rest.substring(0, m.range.first))).append(m.value.drop(1).dropLast(1))
            rest = rest.substring(m.range.last + 1)
        }
        return out.append(inline(rest)).toString()
    }

    private fun inline(t: String): String {
        var text = replace(t, "</?(?:br|p|div|li|ul|ol|tr|table|h[1-6]|blockquote|details|summary|pre)\\b[^>]*>", true) { " " }
        text = replace(text, "</?(?:a|b|i|u|s|em|strong|span|sup|sub|small|code|kbd|mark|del|ins|thead|tbody|td|th)\\b[^>]*>", true) { "" }
        text = replace(text, "(\\*\\*|__)(?=\\S)([^\\n]+?)(?<=\\S)\\1") { it[2] }
        text = replace(text, "(?<![A-Za-z0-9_*])\\*(?=\\S)([^*\\n]+?)(?<=\\S)\\*(?![A-Za-z0-9_*])") { it[1] }
        text = replace(text, "(?<![A-Za-z0-9_])_(?=\\S)([^_\\n]+?)(?<=\\S)_(?![A-Za-z0-9_])") { it[1] }
        return replace(text, "~~(?=\\S)([^~\\n]+?)(?<=\\S)~~") { it[1] }
    }

    // ---- Masking (redactPrivate, rule for rule and in the same order) ------------------------------------------

    private fun random(text: String) = matches(text, "\\d") && matches(text, "[A-Za-z]") && matches(text, "[A-Za-z0-9]{16,}")

    private const val VALUE = """(?:"([^"]+)("?)|'([^']+)('?)|([^\s"'`<>]+))"""
    private const val KEY = """(?<![A-Za-z0-9_.-])([A-Za-z0-9_.-]{0,40}?(?:pass|pw|secret|token|key|auth|credential|sig)[A-Za-z0-9_.-]{0,40})"""
    private const val ARGUMENT = """("[^"]*"?|'[^']*'?|[^\s"']+)"""
    private val strongKeys = setOf(
        "password", "passwd", "passphrase", "passcode", "secret", "secrets", "credential", "credentials", "apikey", "accesskey",
        "privatekey", "secretkey", "authtoken", "accesstoken", "refreshtoken", "idtoken", "sessiontoken", "clientsecret", "bearertoken",
    )
    private val passwordKeys = setOf("password", "passwd", "passphrase", "passcode")
    private val weakKeys = setOf("token", "tokens", "key", "keys", "auth", "authorization", "bearer", "signature", "sig")
    private val proseWords = setOf(
        "the", "a", "an", "i", "we", "you", "your", "my", "our", "their", "his", "her", "its", "it", "this", "that", "these", "those",
        "same", "not", "no", "none", "null", "nil", "true", "false", "yes", "required", "optional", "hidden", "redacted", "empty",
        "blank", "unset", "unchanged", "provided", "needed", "missing", "see", "use", "is", "was", "are", "be", "will", "should",
        "must", "can", "set", "reset", "changed", "stored", "saved", "sent", "and", "or", "in", "on", "at", "for", "from", "with",
        "of", "to", "if", "when", "only", "also", "still", "just", "now", "here", "there", "below", "above", "as", "by", "via",
    )

    fun secretKeyKind(key: String): String {
        val caps = !matches(key, "[a-z]")
        val split = replace(replace(key, "([a-z0-9])([A-Z])") { "${it[1]}_${it[2]}" }, "([A-Z]+)([A-Z][a-z])") { "${it[1]}_${it[2]}" }.lowercase()
        val parts = replace(split, "[^a-z0-9]+") { " " }.split(' ').filter { it.isNotEmpty() }
        val pairs = parts.zipWithNext { a, b -> a + b }
        val last = parts.lastOrNull() ?: ""
        if (parts.any { it in passwordKeys } || last == "pass" || last == "pw" || (last == "pwd" && parts.size > 1) ||
            (caps && parts.any { it.endsWith("password") || it.endsWith("passwd") })) return "password"
        if ((parts + pairs).any { it in strongKeys } || (caps && parts.any { it.endsWith("secret") })) return "strong"
        return if (parts.any { it in weakKeys } || (caps && parts.any { it.endsWith("token") })) "weak" else ""
    }

    private fun opaque(v: String) =
        random(v) || (v.length >= 16 && matches(v, "^[A-Fa-f0-9]+$")) || (v.length >= 20 && matches(v, "^[A-Za-z0-9_./+=-]+$")) ||
            (v.length >= 12 && listOf("[a-z]", "[A-Z]", "[0-9]").count { matches(v, it) } >= 2)

    private fun reference(v: String) =
        matches(v, """^(?:\${'$'}\{?[A-Za-z_][A-Za-z0-9_]*\}?${'$'}|\${'$'}\(|\${'$'}\{\{|process\.env\.|os\.(?:getenv|environ))""")

    private fun filePath(v: String) =
        matches(v, """^(?:~|\.{1,2})?/[A-Za-z0-9._/-]*${'$'}""") && v.split('/').none { random(it) }

    private fun maskValue(kind: String, value: String, quoted: Boolean): String {
        var core = value
        if (!quoted) while (core.isNotEmpty() && core.last() in ".,;:)]}") core = core.dropLast(1)
        if (kind.isEmpty() || !matches(core, "[A-Za-z0-9]") || reference(core)) return value
        val keep = if (kind == "weak") !opaque(core) || filePath(core)
        else (!quoted && core.lowercase() in proseWords) || (kind == "strong" && filePath(core))
        return if (keep) value else REDACTED + value.drop(core.length)
    }

    private fun valued(kind: String, g: List<String>): String {
        fun quoted(q: String, content: String, end: String): String {
            val shown = maskValue(kind, content, true)
            return q + (if (shown == content) assignments(content) else shown) + end
        }
        if (g[3].isNotEmpty()) return quoted("\"", g[3], g[4])
        if (g[5].isNotEmpty()) return quoted("'", g[5], g[6])
        val value = g[7]
        val head = value.takeWhile { it !in ",;&" }
        if (kind == "password" || kind == "strong") {
            if (head.isNotEmpty() && maskValue(kind, head, false) == head) return head + assignments(value.drop(head.length))
            return maskValue(kind, value, false)
        }
        return maskValue(kind, head, false) + assignments(value.drop(head.length))
    }

    private fun assignments(text: String): String =
        replace(text, KEY + """(["']?\s*[:=]\s*)""" + VALUE, true) { it[1] + it[2] + valued(secretKeyKind(it[1]), it) }

    fun phrase(value: String): Int {
        var end = 0
        var words = 0
        for (m in Regex("\\S+").findAll(value)) {
            val word = m.value
            var core = word
            while (core.isNotEmpty() && core.last() in ".,;:!?)]}") core = core.dropLast(1)
            if (!matches(core, "[A-Za-z0-9]") || core.lowercase() in proseWords || word.first() in "([{") break
            words++
            end = m.range.first + core.length
            if (core != word) break
        }
        return if (words >= 2) end else 0
    }

    private fun maskedArgument(value: String): String? {
        val quote = value.firstOrNull()?.toString()?.takeIf { it == "\"" || it == "'" } ?: ""
        val closed = quote.isNotEmpty() && value.length > 1 && value.endsWith(quote)
        val content = if (quote.isEmpty()) value else value.drop(1).dropLast(if (closed) 1 else 0)
        if (!matches(content, "[A-Za-z0-9]") || content.startsWith("-") || reference(content)) return null
        return if (quote.isEmpty()) REDACTED else quote + REDACTED + (if (closed) quote else "")
    }

    private fun masking(g: List<String>, head: String, value: String): String = maskedArgument(value)?.let { head + it } ?: g[0]

    fun redact(text: String): String {
        val mask: (List<String>) -> String = { if (random(it[0])) REDACTED else it[0] }
        var out = replace(text, """-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----[\s\S]*?(?:-----END (?:[A-Z0-9]+ )*PRIVATE KEY-----|\z)""") { REDACTED }
        out = replace(out, "eyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]*") { REDACTED }
        out = replace(out, """(?<![0-9])[0-9]{8,10}:[A-Za-z0-9_-]{30,}""") { REDACTED }
        out = replace(out, """(?<![A-Za-z0-9])SG\.[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{16,}""") { REDACTED }
        out = replace(out, """(?<![A-Za-z0-9_-])[MNO][A-Za-z0-9_-]{23,27}\.[A-Za-z0-9_-]{6,7}\.[A-Za-z0-9_-]{27,40}""", transform = mask)
        for (token in listOf(
            "(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{20,}", "(?<![A-Za-z0-9])[rs]k_(?:live|test)_[A-Za-z0-9]{20,}",
            "(?<![A-Za-z0-9])(?:xai-|gsk_|pplx-|r8_|hf_)[A-Za-z0-9]{20,}",
            "(?<![A-Za-z0-9])(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|glpat-[A-Za-z0-9_-]{20,})",
            "(?<![A-Za-z0-9])xox[abprs]-[A-Za-z0-9-]{10,}", "(?<![A-Za-z0-9])AIza[0-9A-Za-z_-]{35}",
            "(?<![A-Za-z0-9])(?:AKIA|ASIA)[0-9A-Z]{16}(?![A-Za-z0-9])", "(?<![A-Za-z0-9])npm_[A-Za-z0-9]{30,}",
        )) out = replace(out, token, transform = mask)
        out = replace(out, """(authorization["']?\s*[:=]\s*["']?(?:basic|bearer|token|digest|negotiate|ntlm|apikey|key)\s+)([^\s"'`,;]+)""", true) {
            if (matches(it[2], "[A-Za-z0-9]")) it[1] + REDACTED else it[0]
        }
        out = replace(out, """(?<![A-Za-z0-9_])(bearer\s+)([A-Za-z0-9._~+/-]{20,}=*)""", true) { it[1] + REDACTED }
        out = replace(out, """(?<!\S)(-u|--user)(\s+|=)(?:"([^\s:"]+):([^"]*)("?)|'([^\s:']+):([^']*)('?)|([^\s:"']+):([^\s"']+))""") { g ->
            g[1] + g[2] + when {
                g[3].isNotEmpty() -> "\"${g[3]}:$REDACTED${g[5]}"
                g[6].isNotEmpty() -> "'${g[6]}:$REDACTED${g[8]}"
                else -> "${g[9]}:$REDACTED"
            }
        }
        out = replace(out, """(?<!\S)(--(?:password|passwd|pass|passphrase|token|api-key|apikey|secret|client-secret|auth-token|access-token))(=|\s+)""" + ARGUMENT) {
            masking(it, it[1] + it[2], it[3])
        }
        out = replace(out, """(?<![A-Za-z0-9_.-])((?:mysql[A-Za-z0-9_-]*|mariadb[A-Za-z0-9_-]*|mongo(?:sh|dump|restore|import|export)?|sshpass|(?:docker|podman|nerdctl|buildah|skopeo|oras)\s+login|helm\s+registry\s+login)\b[^\n|;&]{0,200}?\s-p|redis-cli\b[^\n|;&]{0,200}?\s-a)([ \t]*)""" + ARGUMENT) {
            masking(it, it[1] + it[2], it[3])
        }
        out = replace(out, """(?<![A-Za-z0-9_.-])(htpasswd\b[^\n|;&]{0,200}?\s-[A-Za-z]*b[A-Za-z]*\b[^\n|;&]{0,300}\s)("[^"]*"?|'[^']*'?|[^\s"'|;&]+)(?=[ \t]*(?:[|;&\n]|\z))""") {
            masking(it, it[1], it[2])
        }
        out = replace(out, """(?<![A-Za-z0-9+.-])([a-z][a-z0-9+.-]*://[^\s/:@?#]*):([^\s/?#]*)@""", true) { if (it[2].isEmpty()) it[0] else "${it[1]}:$REDACTED@" }
        out = replace(out, """(?<![A-Za-z0-9+.-])([a-z][a-z0-9+.-]*://)([^\s/:@?#]{8,})@""", true) { if (opaque(it[2])) "${it[1]}$REDACTED@" else it[0] }
        out = replace(out, """([?&#](?:access_token|refresh_token|id_token|auth_token|session_token|token|api_key|apikey|key|secret|client_secret|password|passwd|pass|pwd|auth|jwt|code|sig|signature|x-amz-signature|x-amz-credential|x-amz-security-token)=)[^&\s#]+""", true) {
            it[1] + REDACTED
        }
        out = replace(out, """(?<![A-Za-z0-9_])(api[ _-]?key|access[ _-]?key|secret[ _-]?key|access[ _-]?token|auth[ _-]?token|password|passwd|passcode|passphrase|token|secret)(\s+(?:is|was)\s*:?\s+)""" + VALUE, true) { g ->
            val quoted = g[7].isEmpty()
            var core = if (quoted) g[3] + g[5] else g[7]
            if (!quoted) while (core.isNotEmpty() && core.last() in ".,;:)]}") core = core.dropLast(1)
            val hide = quoted || opaque(core) || (matches(g[1], "pass", true) && matches(core, "[^A-Za-z]") && core.length >= 4)
            if (hide) g[1] + g[2] + valued("password", g) else g[0]
        }
        out = replace(out, KEY + """(["']?(?:[ \t]*:[ \t]*|[ \t]+=[ \t]*|=[ \t]+))([^\s"'`<>][^\n<`]*)""", true) { g ->
            val end = if (secretKeyKind(g[1]) == "password") phrase(g[3]) else 0
            if (end > 0) g[1] + g[2] + REDACTED + g[3].drop(end) else g[0]
        }
        return assignments(out)
    }

    // ---- Regex helpers (NSRegularExpression semantics: unmatched groups are "") ---------------------------------

    private val patterns = ConcurrentHashMap<String, Regex>()
    private fun rx(p: String, ci: Boolean) = patterns.getOrPut("$ci:$p") { if (ci) Regex(p, RegexOption.IGNORE_CASE) else Regex(p) }
    fun matches(text: String, p: String, ci: Boolean = false) = rx(p, ci).containsMatchIn(text)
    fun first(text: String, p: String, ci: Boolean = false): String? = rx(p, ci).find(text)?.groups?.get(1)?.value
    fun replace(text: String, p: String, ci: Boolean = false, transform: (List<String>) -> String): String {
        val sb = StringBuilder()
        var last = 0
        for (m in rx(p, ci).findAll(text)) {
            sb.append(text, last, m.range.first)
            sb.append(transform(m.groups.map { it?.value ?: "" }))
            last = m.range.last + 1
        }
        return sb.append(text, last, text.length).toString()
    }
}
