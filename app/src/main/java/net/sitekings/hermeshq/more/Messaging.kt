package net.sitekings.hermeshq.more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.pages.pgString
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * More › Messaging (docs/spec/3x-morepages.md §12; upstream `HermesKit/Pages/More/MessagingAPI.swift`): the messaging
 * apps a bot can use, their keys, who may message the bot, Telegram's guided setup and the gateway restart a change
 * may need. A key's value only ever rides in a PUT body: never a URL, a log line or storage.
 */

/** One REST call (`GatewayHttp.json`), so the APIs can be driven by a fake in tests. */
fun interface MoreRest {
    suspend fun json(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement?, timeoutS: Long): JsonElement

    companion object {
        fun of(http: GatewayHttp) = MoreRest { m, p, q, b, t -> http.json(m, p, q, b, t) }
    }
}

/** "Your gateway’s answer couldn’t be read." — an answer without the shape a page needs. */
class UnreadableAnswer : Exception("Your gateway’s answer couldn’t be read.")

/** Dates the messaging routes send: epoch seconds (number or numeric string) or ISO-8601, a missing zone read as UTC. */
object MessagingDates {
    fun parse(e: JsonElement?): Double? {
        val p = e as? JsonPrimitive ?: return null
        if (p is kotlinx.serialization.json.JsonNull) return null
        val raw = p.content.trim()
        if (raw.isEmpty()) return null
        raw.toDoubleOrNull()?.let { return if (it.isFinite()) it else null }
        return parse(raw)
    }

    fun parse(raw: String): Double? {
        val s = raw.trim()
        val instant = runCatching { Instant.parse(s) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(s).toInstant(ZoneOffset.UTC) }.getOrNull()
            ?: return null
        return instant.epochSecond + instant.nano / 1e9
    }
}

data class MessagingEnvVar(
    val key: String, val prompt: String = "", val description: String = "", val isPassword: Boolean = false,
    val isSet: Boolean = false, val redactedValue: String? = null, val required: Boolean = false,
    val advanced: Boolean = false, val url: String? = null,
) {
    val label: String get() = prompt.trim().ifEmpty { key }

    /** The value words a key row shows: "Not Set", "Required", "Set" or "Set · <preview>". Never the value itself. */
    val valueWords: String get() {
        if (!isSet) return if (required) "Required" else "Not Set"
        val preview = preview(redactedValue)?.takeIf { p -> p.any { it.isLetterOrDigit() } } ?: return "Set"
        return "Set · $preview"
    }

    companion object {
        fun from(e: JsonElement?): MessagingEnvVar? {
            val o = e as? JsonObject ?: return null
            val key = o["key"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return MessagingEnvVar(
                key, o["prompt"].text() ?: "", o["description"].text() ?: "", o["is_password"].strictBool() == true,
                o["is_set"].strictBool() == true, o["redacted_value"].text(), o["required"].strictBool() == true,
                o["advanced"].strictBool() == true, o["url"].text()?.takeIf { it.isNotBlank() },
            )
        }

        /** The gateway's masked preview (upstream `EnvKeys.preview`): "«redacted:abc…»" → "abc…", other masks → dots. */
        fun preview(value: String?): String? {
            if (value.isNullOrEmpty()) return null
            if (!value.startsWith("«redacted")) return value
            if (value.startsWith("«redacted:") && value.endsWith("»")) {
                val inner = value.removePrefix("«redacted:").removeSuffix("»").trim()
                if (inner.isNotEmpty()) return inner
            }
            return "••••••••"
        }
    }
}

data class MessagingStatus(val text: String, val tone: Tone) {
    enum class Tone(val sortRank: Int) { BAD(0), WARN(1), GOOD(2), MUTED(3) }

    companion object {
        /** The status rule (§12 (2), `S/messaging-state.ts`). */
        fun of(p: MessagingPlatform): MessagingStatus {
            if (!p.configured) return MessagingStatus("Needs setup", Tone.WARN)
            if (!p.enabled) return MessagingStatus("Off", Tone.MUTED)
            p.errorMessage?.trim()?.takeIf { it.isNotEmpty() }?.let { return MessagingStatus(it, Tone.BAD) }
            val state = p.state?.trim()?.lowercase() ?: ""
            if (!p.gatewayRunning) {
                return if (state == "startup_failed") MessagingStatus("Startup failed", Tone.BAD) else MessagingStatus("Not running", Tone.WARN)
            }
            return when (state) {
                "connected" -> MessagingStatus("Connected", Tone.GOOD)
                "connecting" -> MessagingStatus("Connecting…", Tone.WARN)
                "retrying" -> MessagingStatus("Retrying…", Tone.WARN)
                "fatal" -> MessagingStatus("Error", Tone.BAD)
                "startup_failed" -> MessagingStatus("Startup failed", Tone.BAD)
                "pending_restart" -> if (p.updatedAt == null) MessagingStatus("Status unknown", Tone.WARN) else MessagingStatus("Restart needed", Tone.WARN)
                "", "status_unknown" -> MessagingStatus("Status unknown", Tone.WARN)
                "disabled" -> MessagingStatus("Off", Tone.MUTED)
                "not_configured" -> MessagingStatus("Needs setup", Tone.WARN)
                "gateway_stopped" -> MessagingStatus("Not running", Tone.WARN)
                else -> MessagingStatus(titled(state), Tone.WARN)
            }
        }

        fun titled(state: String): String = state.split('_', ' ', '-').filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}

data class MessagingPlatform(
    val id: String, val name: String = id, val description: String = "", val docsUrl: String? = null,
    val configured: Boolean = false, val enabled: Boolean = false, val gatewayRunning: Boolean = false,
    val state: String? = null, val errorCode: String? = null, val errorMessage: String? = null,
    /** Epoch seconds of the gateway's last report; null when it never reported. */
    val updatedAt: Double? = null, val envVars: List<MessagingEnvVar> = emptyList(),
) {
    val status: MessagingStatus get() = MessagingStatus.of(this)
    val keys: List<MessagingEnvVar> get() = envVars.filter { !it.advanced }
    val advancedKeys: List<MessagingEnvVar> get() = envVars.filter { it.advanced }

    /** The setup guide, only as a web link. */
    val guide: String? get() = docsUrl?.trim()?.takeIf { u ->
        val scheme = u.substringBefore(':', "").lowercase()
        (scheme == "http" || scheme == "https") && u.length > scheme.length + 3
    }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return listOf(id, name, description, status.text).any { it.contains(q, ignoreCase = true) }
    }

    companion object {
        fun from(e: JsonElement?): MessagingPlatform? {
            val o = e as? JsonObject ?: return null
            val id = o["id"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val vars = (o["env_vars"] as? JsonArray).orEmpty().mapNotNull(MessagingEnvVar::from).distinctBy { it.key }
            return MessagingPlatform(
                id, o["name"].text()?.trim()?.takeIf { it.isNotEmpty() } ?: id, o["description"].text()?.trim() ?: "",
                o["docs_url"].text(), o["configured"].strictBool() == true, o["enabled"].strictBool() == true,
                o["gateway_running"].strictBool() == true, o["state"].text(), o["error_code"].text(), o["error_message"].text(),
                MessagingDates.parse(o["updated_at"]), vars,
            )
        }

        /** The `platforms` array, deduplicated by id; nothing for any other shape. */
        fun list(e: JsonElement?): List<MessagingPlatform> =
            ((e as? JsonObject)?.get("platforms") as? JsonArray).orEmpty().mapNotNull(::from).distinctBy { it.id }

        /** The order the list shows: problems first (error, needs setup, connected, off), then by name. */
        fun sorted(list: List<MessagingPlatform>, query: String = ""): List<MessagingPlatform> =
            list.filter { it.matches(query) }.sortedWith(compareBy<MessagingPlatform> { it.status.tone.sortRank }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

        /** The tile colour key and glyph for a platform id. */
        fun symbol(id: String): String = when (id.lowercase()) {
            "telegram" -> "paperplane.fill"; "discord" -> "gamecontroller.fill"; "slack" -> "number"
            "email" -> "envelope.fill"; "sms" -> "message.fill"; "whatsapp" -> "phone.bubble.fill"
            "signal" -> "bubble.left.fill"; "matrix" -> "square.grid.3x3.fill"; "webhook" -> "arrow.triangle.branch"
            "api_server" -> "server.rack"; "homeassistant" -> "house.fill"; else -> "bubble.left.and.bubble.right"
        }
    }
}

data class MessagingUpdateResult(val hotServed: Boolean = false, val liveApplied: Boolean? = null, val liveState: String? = null, val liveDetail: String? = null) {
    val appliedLive: Boolean get() = liveApplied ?: hotServed
    val needsCredentials: Boolean get() = liveState == "not_configured"
    val restartDetail: String? get() = liveDetail?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        fun from(e: JsonElement?): MessagingUpdateResult {
            val o = e as? JsonObject ?: return MessagingUpdateResult()
            val live = o["live"] as? JsonObject
            return MessagingUpdateResult(o["hot_served"].strictBool() == true, live?.get("applied").strictBool(), live?.get("state").text(), live?.get("detail").text())
        }
    }
}

data class MessagingTestResult(val ok: Boolean, val message: String) {
    companion object {
        fun from(e: JsonElement?): MessagingTestResult {
            val o = e as? JsonObject
            val ok = o?.get("ok").strictBool() == true
            val words = o?.get("message").text()?.trim()?.takeIf { it.isNotEmpty() }
            return MessagingTestResult(ok, words ?: if (ok) "Connected." else "The gateway gave no answer for this test.")
        }
    }
}

data class PairingPerson(val platform: String, val userId: String, val userName: String? = null, val requestId: String? = null, val ageMinutes: Double? = null) {
    val id: String get() = "$platform:$userId"
    val name: String get() = userName?.trim()?.takeIf { it.isNotEmpty() } ?: userId

    val age: String? get() {
        val m = ageMinutes ?: return null
        return when {
            m < 1 -> "Just now"
            m < 60 -> "${m.toInt()} min ago"
            m < 2880 -> "${(m / 60).toInt()} hr ago"
            else -> "${(m / 1440).toInt()} days ago"
        }
    }

    companion object {
        fun from(e: JsonElement?): PairingPerson? {
            val o = e as? JsonObject ?: return null
            val platform = o["platform"].text()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val user = o["user_id"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return PairingPerson(platform, user, o["user_name"].text()?.takeIf { it.isNotBlank() },
                o["request_id"].pgString()?.trim()?.takeIf { it.isNotEmpty() }, o["age_minutes"].doubleValue())
        }
    }
}

data class MessagingPairing(val pending: List<PairingPerson> = emptyList(), val approved: List<PairingPerson> = emptyList()) {
    fun pending(platform: String) = pending.filter { it.platform == platform.lowercase() }
    fun approved(platform: String) = approved.filter { it.platform == platform.lowercase() }

    companion object {
        fun from(e: JsonElement?): MessagingPairing {
            val o = e as? JsonObject ?: return MessagingPairing()
            fun people(key: String) = (o[key] as? JsonArray).orEmpty().mapNotNull(PairingPerson::from)
            return MessagingPairing(people("pending").filter { it.requestId != null }.distinctBy { it.id }, people("approved").distinctBy { it.id })
        }
    }
}

data class TelegramSetupStart(val pairingId: String, val deepLink: String, val qrPayload: String, val suggestedUsername: String? = null, val expiresAt: Double? = null) {
    /** The link to open: https or tg only. */
    val openUrl: String? get() = deepLink.trim().takeIf { u ->
        val scheme = u.substringBefore(':', "").lowercase()
        scheme == "https" || scheme == "tg"
    }

    companion object {
        fun from(e: JsonElement?): TelegramSetupStart? {
            val o = e as? JsonObject ?: return null
            val id = o["pairing_id"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val link = o["deep_link"].text()?.trim()?.takeIf { it.isNotEmpty() }
            val qr = o["qr_payload"].text()?.trim()?.takeIf { it.isNotEmpty() }
            if (link == null && qr == null) return null
            return TelegramSetupStart(id, link ?: qr!!, qr ?: link!!, o["suggested_username"].text()?.takeIf { it.isNotBlank() }, MessagingDates.parse(o["expires_at"]))
        }
    }
}

sealed interface TelegramSetupStatus {
    data object Waiting : TelegramSetupStatus
    data class Ready(val botUsername: String?, val ownerUserId: String?) : TelegramSetupStatus

    companion object {
        fun from(e: JsonElement?): TelegramSetupStatus {
            val o = e as? JsonObject ?: return Waiting
            if (o["status"].text()?.trim()?.lowercase() != "ready") return Waiting
            return Ready(o["bot_username"].text()?.trim()?.takeIf { it.isNotEmpty() }, o["owner_user_id"].pgString()?.trim()?.takeIf(TelegramSetup::isUserId))
        }
    }
}

data class TelegramSetupApplied(val botUsername: String? = null, val needsRestart: Boolean = false, val restartStarted: Boolean = false, val restartError: String? = null) {
    companion object {
        fun from(e: JsonElement?): TelegramSetupApplied {
            val o = e as? JsonObject ?: return TelegramSetupApplied()
            return TelegramSetupApplied(o["bot_username"].text()?.trim()?.takeIf { it.isNotEmpty() }, o["needs_restart"].strictBool() == true,
                o["restart_started"].strictBool() == true, o["restart_error"].text()?.takeIf { it.isNotBlank() })
        }
    }
}

/** The request bodies, with exactly their keys. The profile rides in the body only for approve / revoke / apply. */
object MessagingBodies {
    private fun named(profile: String?) = !(profile.isNullOrEmpty() || profile == "default")

    fun enabled(on: Boolean): JsonElement = buildJsonObject { put("enabled", on) }
    fun env(key: String, value: String): JsonElement = buildJsonObject { put("env", buildJsonObject { put(key, value) }) }
    fun clear(key: String): JsonElement = buildJsonObject { put("clear_env", JsonArray(listOf(JsonPrimitive(key)))) }
    fun approve(platform: String, requestId: String, profile: String?): JsonElement = buildJsonObject {
        put("platform", platform); put("request_id", requestId); if (named(profile)) put("profile", profile)
    }
    fun revoke(platform: String, userId: String, profile: String?): JsonElement = buildJsonObject {
        put("platform", platform); put("user_id", userId); if (named(profile)) put("profile", profile)
    }
    fun telegramStart(botName: String?): JsonElement = buildJsonObject { botName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("bot_name", it) } }
    fun telegramApply(allowed: List<String>, profile: String?): JsonElement = buildJsonObject {
        put("allowed_user_ids", JsonArray(allowed.map(::JsonPrimitive))); if (named(profile)) put("profile", profile)
    }
}

/** Messaging's REST calls. */
class MessagingApi(private val rest: MoreRest) {
    constructor(http: GatewayHttp) : this(MoreRest.of(http))

    private fun q(profile: String?) = MoreWire.profileQuery(profile)
    private fun seg(s: String) = PagesRest.segment(s)

    suspend fun platforms(profile: String?): List<MessagingPlatform> {
        val answer = rest.json("GET", "/api/messaging/platforms", q(profile), null, 30)
        if ((answer as? JsonObject)?.get("platforms") !is JsonArray) throw UnreadableAnswer()
        return MessagingPlatform.list(answer)
    }

    suspend fun update(id: String, body: JsonElement, profile: String?): MessagingUpdateResult =
        MessagingUpdateResult.from(rest.json("PUT", "/api/messaging/platforms/${seg(id)}", q(profile), body, 30))

    suspend fun test(id: String, profile: String?): MessagingTestResult =
        MessagingTestResult.from(rest.json("POST", "/api/messaging/platforms/${seg(id)}/test", q(profile), null, 45))

    suspend fun pairing(profile: String?): MessagingPairing = MessagingPairing.from(rest.json("GET", "/api/pairing", q(profile), null, 30))

    suspend fun approve(platform: String, requestId: String, profile: String?) {
        rest.json("POST", "/api/pairing/approve", emptyList(), MessagingBodies.approve(platform, requestId, profile), 30)
    }

    suspend fun revoke(platform: String, userId: String, profile: String?) {
        rest.json("POST", "/api/pairing/revoke", emptyList(), MessagingBodies.revoke(platform, userId, profile), 30)
    }

    suspend fun telegramStart(botName: String?, profile: String?): TelegramSetupStart =
        TelegramSetupStart.from(rest.json("POST", "/api/messaging/telegram/onboarding/start", q(profile), MessagingBodies.telegramStart(botName), 45))
            ?: throw UnreadableAnswer()

    suspend fun telegramStatus(pairingId: String, profile: String?): TelegramSetupStatus =
        TelegramSetupStatus.from(rest.json("GET", "/api/messaging/telegram/onboarding/${seg(pairingId)}", q(profile), null, 20))

    suspend fun telegramApply(pairingId: String, allowed: List<String>, profile: String?): TelegramSetupApplied =
        TelegramSetupApplied.from(rest.json("POST", "/api/messaging/telegram/onboarding/${seg(pairingId)}/apply", q(profile), MessagingBodies.telegramApply(allowed, profile), 60))

    suspend fun telegramCancel(pairingId: String, profile: String?) {
        rest.json("DELETE", "/api/messaging/telegram/onboarding/${seg(pairingId)}", q(profile), null, 15)
    }

    /** `POST /api/gateway/restart[?profile=]` → the action's name ("gateway-restart"). */
    suspend fun restart(profile: String?): String = GatewayRestart.start(rest, profile)
}

/**
 * Restart Gateway (§12 (6)): `POST /api/gateway/restart`, then `GET /api/actions/<name>/status?lines=200` every 2 s.
 * Reads that fail while the gateway is down are expected; after 90 s the page says it is still restarting and keeps
 * reading more slowly. A Hermes with no status route is "untracked".
 */
object GatewayRestart {
    const val notice = "Restart your gateway to use this change."
    const val confirmTitle = "Restart Your Gateway?"
    const val confirmBody = "Bots stop for a moment and running replies are interrupted."
    const val untrackedText = "Restart sent. This Hermes doesn’t report a restart’s progress, so it can’t be followed here."

    sealed interface Phase {
        data object Idle : Phase
        data object Running : Phase
        data object Stalled : Phase
        data class Finished(val ok: Boolean, val lastLine: String?) : Phase
        data object Untracked : Phase
        data class Failed(val reason: String) : Phase
    }

    data class Words(val text: String, val isError: Boolean, val spinner: Boolean, val ok: Boolean = false)

    fun words(p: Phase): Words? = when (p) {
        Phase.Idle -> null
        Phase.Running -> Words("Restarting…", false, true)
        Phase.Stalled -> Words("Still restarting. This page updates when your gateway is back.", false, true)
        Phase.Untracked -> Words(untrackedText, false, false)
        is Phase.Finished -> if (p.ok) Words("Gateway Restarted", false, false, ok = true) else Words(p.lastLine ?: "The gateway didn’t restart.", true, false)
        is Phase.Failed -> Words(p.reason, true, false)
    }

    suspend fun start(rest: MoreRest, profile: String?): String {
        val o = rest.json("POST", "/api/gateway/restart", MoreWire.profileQuery(profile), null, 30) as? JsonObject ?: JsonObject(emptyMap())
        if (o["ok"].strictBool() == false) throw IllegalStateException(o["message"].trimmedText() ?: o["error"].trimmedText() ?: "The gateway couldn’t start that.")
        return o["name"].trimmedText() ?: "gateway-restart"
    }

    /** Runs the restart to its end, reporting each phase. Cancellation stops the polling. */
    suspend fun run(rest: MoreRest, profile: String?, intervalMs: Long = 2_000, patienceMs: Long = 90_000, onPhase: (Phase) -> Unit) {
        onPhase(Phase.Running)
        val name = try { start(rest, profile) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            onPhase(Phase.Failed(MoreWire.reason(e))); return
        }
        var waited = 0L
        var stalled = false
        while (true) {
            val wait = if (stalled) intervalMs * 3 else intervalMs
            delay(wait); waited += wait
            val status = try {
                rest.json("GET", "/api/actions/${PagesRest.segment(name)}/status", listOf("lines" to "200"), null, 10)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (e is GatewayError && e.status == 404) { onPhase(Phase.Untracked); return }
                null
            }
            if (status != null) {
                val st = ActionStatus.from(status)
                if (!st.running) { onPhase(Phase.Finished(st.exitCode == null || st.exitCode == 0, st.lastLine)); return }
            }
            if (!stalled && waited >= patienceMs) { stalled = true; onPhase(Phase.Stalled) }
            if (waited >= patienceMs * 10) { onPhase(Phase.Finished(false, null)); return }
        }
    }
}

/**
 * Telegram's guided setup (§12 (5)): start → wait for the person to confirm in Telegram (polled every 2 s until the
 * link expires) → finish with the allowed user ids → applied. Closing cancels the pairing the gateway holds.
 */
class TelegramSetup(private val scope: CoroutineScope, private val calls: Calls, private val pollMs: Long = 2_000, private val now: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    class Calls(
        val start: suspend () -> TelegramSetupStart,
        val status: suspend (String) -> TelegramSetupStatus,
        val apply: suspend (String, List<String>) -> TelegramSetupApplied,
        val cancel: suspend (String) -> Unit,
    )

    sealed interface Phase {
        data object Idle : Phase
        data object Starting : Phase
        data class Waiting(val start: TelegramSetupStart) : Phase
        data class Ready(val start: TelegramSetupStart, val bot: String?, val owner: String?) : Phase
        data class Applying(val start: TelegramSetupStart, val bot: String?, val owner: String?) : Phase
        data class Applied(val result: TelegramSetupApplied) : Phase
        data object Expired : Phase
        data class Failed(val reason: String) : Phase
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice
    private var job: Job? = null
    private var held: String? = null

    fun begin() {
        if (_phase.value is Phase.Starting || _phase.value is Phase.Waiting || _phase.value is Phase.Applying) return
        _phase.value = Phase.Starting; _notice.value = null
        job?.cancel()
        job = scope.launch {
            val start = try { calls.start() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _phase.value = Phase.Failed(MoreWire.reason(e)); return@launch
            }
            held = start.pairingId
            _phase.value = Phase.Waiting(start)
            poll(start)
        }
    }

    private suspend fun poll(start: TelegramSetupStart) {
        while (true) {
            start.expiresAt?.let { if (now() >= it) { expire(); return } }
            val st = try { calls.status(start.pairingId) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val code = PagesRest.status(e)
                if (code == 404 || code == 410) { held = null; expire(); return }
                _notice.value = "Still waiting for Telegram. ${MoreWire.reason(e)}"
                null
            }
            if (st is TelegramSetupStatus.Ready) {
                _notice.value = null
                _phase.value = Phase.Ready(start, st.botUsername, st.ownerUserId); return
            }
            delay(pollMs)
        }
    }

    private suspend fun expire() {
        held?.let { id -> runCatching { calls.cancel(id) } }
        held = null
        _phase.value = Phase.Expired
    }

    /** Finish with the typed ids (or the owner Telegram reported). */
    fun finish(typed: String) {
        val ready = _phase.value as? Phase.Ready ?: return
        val allowed = userIds(typed) ?: ready.owner?.let { if (typed.isBlank()) listOf(it) else null }
        if (allowed.isNullOrEmpty()) { _notice.value = "Add at least one Telegram user ID."; return }
        _notice.value = null
        _phase.value = Phase.Applying(ready.start, ready.bot, ready.owner)
        job = scope.launch {
            try {
                val r = calls.apply(ready.start.pairingId, allowed)
                held = null
                _phase.value = Phase.Applied(if (r.botUsername == null) r.copy(botUsername = ready.bot) else r)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val code = PagesRest.status(e)
                if (code == 404 || code == 410) { held = null; _phase.value = Phase.Expired; return@launch }
                _notice.value = MoreWire.reason(e)
                _phase.value = ready
            }
        }
    }

    /** Closing the sheet: cancels the poll and lets the gateway drop the pairing it holds. Not while saving. */
    fun close() {
        if (_phase.value is Phase.Applying) return
        job?.cancel(); job = null
        held?.let { id -> held = null; scope.launch { runCatching { calls.cancel(id) } } }
        if (_phase.value !is Phase.Applied) _phase.value = Phase.Idle
        _notice.value = null
    }

    companion object {
        fun isUserId(s: String): Boolean = s.length in 1..20 && s.all { it in '0'..'9' }

        /** "42, 43" → ["42", "43"]: split on commas, spaces and new lines; every piece must be an id. */
        fun userIds(typed: String): List<String>? {
            val parts = typed.split(',', ' ', '\n', '\t').filter { it.isNotEmpty() }
            if (parts.isEmpty() || !parts.all(::isUserId)) return null
            return parts.distinct()
        }

        fun connectedText(bot: String?): String {
            val name = bot?.trim(' ', '@').orEmpty()
            return if (name.isEmpty()) "Connected to Telegram" else "Connected to @$name"
        }

        /** "m:ss" left before `expiresAt`. */
        fun remaining(expiresAt: Double?, now: Double): String? {
            val left = ((expiresAt ?: return null) - now).toInt().coerceAtLeast(0)
            return "%d:%02d".format(left / 60, left % 60)
        }
    }
}
