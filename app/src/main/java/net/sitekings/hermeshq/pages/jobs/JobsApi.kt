package net.sitekings.hermeshq.pages.jobs

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayAddress
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/** A non-2xx answer from a Jobs route, with the gateway's own `detail` when it sent one. */
class JobsHttpError(val status: Int, val detail: String?) : Exception("Gateway HTTP $status")

/** Run Now ran, but a paused job could not be paused again afterwards. */
class RestorePauseError(val reason: String) : Exception(reason)

/**
 * The Jobs page's REST calls (upstream docs/spec/1x-pages.md §3.1, docs/spec/3x-jobs.md §3). Every per-job call names
 * the job's owner profile. No JSON-RPC: the socket only gives `cron.changed`.
 */
class JobsApi(private val http: GatewayHttp) {
    private suspend fun send(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement? = null, timeoutS: Long = 30): JsonElement {
        val a = http.request(method, path, query, body, timeoutS)
        if (!a.ok) throw JobsHttpError(a.status, detailOf(a.body))
        if (a.body.isBlank()) return JsonNull
        return a.json() ?: throw GatewayError("not-hermes", "The gateway’s answer couldn’t be read.")
    }

    private fun owner(profile: String) = listOf("profile" to profile)

    /** `GET /api/cron/jobs?profile=<scope>` ("all" or a profile), timeout 60 s. */
    suspend fun list(scope: String): List<CronJob> = CronJob.list(send("GET", LIST_PATH, owner(scope), timeoutS = 60))

    /** One job, fresh. A missing job is a [JobsHttpError] 404. */
    suspend fun job(id: String, profile: String): CronJob? = CronJob.from(send("GET", jobPath(id), owner(profile)))?.let { fill(it, profile) }

    /** A job's runs, newest first (`?limit=20`). */
    suspend fun runs(id: String, profile: String): List<CronRun> =
        CronRun.list(send("GET", jobPath(id) + "/runs", listOf("limit" to "20") + owner(profile)))

    suspend fun setPaused(job: CronJob, pause: Boolean): CronJob? =
        CronJob.from(send("POST", jobPath(job.id) + if (pause) "/pause" else "/resume", owner(job.owner)))?.let { fill(it, job.owner) }

    suspend fun delete(job: CronJob) { send("DELETE", jobPath(job.id), owner(job.owner)) }

    suspend fun create(body: JsonObject, profile: String): CronJob? =
        CronJob.from(send("POST", LIST_PATH, owner(profile), body, WRITE_TIMEOUT_S))?.let { fill(it, profile) }

    suspend fun update(job: CronJob, updates: JsonObject): CronJob? =
        CronJob.from(send("PUT", jobPath(job.id), owner(job.owner), buildJsonObject { put("updates", updates) }, WRITE_TIMEOUT_S))?.let { fill(it, job.owner) }

    /** The job templates (`GET /api/cron/blueprints?profile=`); empty on a Hermes without them. */
    suspend fun blueprints(profile: String): List<Blueprint> = try {
        Blueprint.list(send("GET", "/api/cron/blueprints", owner(profile)))
    } catch (e: JobsHttpError) {
        if (e.status == 404 || e.status == 405) emptyList() else throw e
    }

    /** A job from a template (`POST /api/cron/blueprints/instantiate?profile=` `{blueprint, values}`). */
    suspend fun instantiate(key: String, values: Map<String, String>, profile: String): CronJob? {
        val body = buildJsonObject {
            put("blueprint", key)
            put("values", buildJsonObject { values.forEach { (k, v) -> put(k, v) } })
        }
        return CronJob.from(send("POST", "/api/cron/blueprints/instantiate", owner(profile), body, WRITE_TIMEOUT_S))?.let { fill(it, profile) }
    }

    suspend fun deliveryTargets(profile: String): List<DeliveryTarget> = DeliveryTarget.list(send("GET", "/api/cron/delivery-targets", owner(profile)))

    suspend fun modelProviders(profile: String): List<JobModelProvider> =
        JobModelProvider.list(send("GET", "/api/model/options", listOf("explicit_only" to "1") + owner(profile)))

    /** A script run's saved output (`<hermes_home>/cron/output/<job>/<stem>.md`), with its result sections first. */
    suspend fun outputDocument(job: CronJob, stem: String): String {
        val home = job.hermesHome?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: throw GatewayError("gateway-error", "This run’s output isn’t available.")
        val a = http.request("GET", "/api/fs/download", listOf("path" to "$home/cron/output/${job.id}/$stem.md", "profile" to job.owner), timeoutS = 60)
        if (!a.ok) throw JobsHttpError(a.status, detailOf(a.body))
        return runDocumentFirst(a.body)
    }

    /**
     * Run Now (§3.6): read the job first (nothing runs when its state can't be read), trigger it (answers when the run
     * ends, up to 120 s). A paused job is un-paused by the trigger, so it is paused again as soon as its run is seen to
     * start, and once more when the trigger settles (a 404/409 there is a one-shot that removed itself).
     */
    suspend fun runNow(job: CronJob, pollMs: Long = 250): CronJob? = coroutineScope {
        val path = jobPath(job.id)
        val before = send("GET", path, owner(job.owner))
        val beforeObj = before.asObj()
        val ownerName = beforeObj?.str("profile_name")?.takeIf { it.isNotEmpty() } ?: beforeObj?.str("profile")?.takeIf { it.isNotEmpty() } ?: job.owner
        val parsed = CronJob.from(before)
        val paused = parsed?.enabled == false || parsed?.state == "paused"
        val trigger = async { runCatching { send("POST", "$path/trigger", owner(ownerName), timeoutS = RUN_TIMEOUT_S) } }
        if (paused) {
            while (trigger.isActive) {
                delay(pollMs)
                if (!trigger.isActive) break
                val current = runCatching { send("GET", path, owner(ownerName), timeoutS = 2).asObj() }.getOrNull() ?: continue
                if (current["enabled"].jsonBool() == true && current["state"].jsonString() != "paused") {
                    runCatching { send("POST", "$path/pause", owner(ownerName)) }
                    break
                }
            }
        }
        val result = trigger.await()
        if (paused) {
            try {
                send("POST", "$path/pause", owner(ownerName))
            } catch (e: Exception) {
                val status = (e as? JobsHttpError)?.status
                val gone = status == 404 || status == 409 || (e.message ?: "").contains("not found", ignoreCase = true)
                if (!gone) throw RestorePauseError(reason(e))
            }
        }
        CronJob.from(result.getOrThrow())?.let { fill(it, ownerName) }
    }

    private fun fill(job: CronJob, profile: String) = if (job.profile == null) job.copy(profile = profile) else job

    companion object {
        const val LIST_PATH = "/api/cron/jobs"
        const val RUN_TIMEOUT_S = 120L
        const val WRITE_TIMEOUT_S = 15L
        const val OLDER_HERMES = "Not available on this Hermes. Updating Hermes may add it."
        const val CANT_REACH = "Can’t reach your gateway right now. Try again when it’s back."
        const val SLOW_ANSWER = "The gateway is taking a while. Check the list before trying again."
        const val NO_REASON = "The gateway did not say why."
        const val MISSING_ROUTE = "This Hermes can’t do that yet. Update Hermes, then try again."

        /** One path segment, percent-encoded (a job id "job/1" → "job%2F1"). */
        fun jobPath(id: String) = "$LIST_PATH/" + GatewayAddress.encode(id)

        /** FastAPI's `{"detail": "…"}` (an object `detail` shows its `message`), or a short plain-text body. */
        fun detailOf(body: String): String? {
            val json = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull()
            if (json == null) {
                val text = body.trim()
                return if (text.isEmpty() || text.startsWith("<") || text.length > 300) null else text
            }
            val o = json as? JsonObject ?: return null
            o["detail"]?.let { d ->
                d.jsonString()?.takeIf { it.isNotEmpty() }?.let { return it }
                return d.asObj()?.get("message").jsonString()?.takeIf { it.isNotEmpty() }
            }
            return o["error"].jsonString()?.takeIf { it.isNotEmpty() }
        }

        private fun isUnknownRoute(e: JobsHttpError): Boolean {
            if (e.status != 404 && e.status != 405) return false
            val text = e.detail?.trim()?.lowercase() ?: return true
            return text == "not found" || text == "method not allowed"
        }

        /** The gateway's own reason for a refused request, in words. */
        fun reason(e: Throwable): String = when (e) {
            is JobsHttpError -> if (isUnknownRoute(e)) OLDER_HERMES else e.detail ?: "The gateway couldn’t do that."
            is RestorePauseError -> e.reason
            is GatewayError -> if (e.code == "unreachable" || e.code == "timeout") CANT_REACH else e.friendly.ifEmpty { "The gateway couldn’t do that." }
            else -> e.message?.takeIf { it.isNotEmpty() } ?: "The gateway couldn’t do that."
        }

        /** Sent but not answered in time, or a gateway/edge timeout: the work may still be running server-side. */
        fun isSlowAnswer(e: Throwable): Boolean =
            (e is GatewayError && e.code == "timeout") || (e is JobsHttpError && e.status in setOf(502, 504, 524))

        /** A refusal as the editor shows it: the first line of `detail`, at most 200 characters. */
        fun editReason(e: Throwable): String {
            if (isSlowAnswer(e)) return SLOW_ANSWER
            if (e !is JobsHttpError) return reason(e)
            val line = (e.detail ?: "").lineSequence().firstOrNull()?.trim().orEmpty()
            if (line.isEmpty()) return NO_REASON
            if (e.status == 404 && line.lowercase() == "not found") return MISSING_ROUTE
            return if (line.length > 200) line.take(199).trim() + "…" else line
        }

        private val sectionStart = Regex("^(?=## )", RegexOption.MULTILINE)
        private val resultSection = Regex("^## (?:Response|Error|Script Error)[ \\t]*$")

        /** A run document with its "## Response" / "## Error" / "## Script Error" sections first. */
        fun runDocumentFirst(text: String): String {
            val cuts = sectionStart.findAll(text).map { it.range.first }.filter { it > 0 }.toList()
            val pieces = ArrayList<String>()
            var from = 0
            for (cut in cuts) { pieces.add(text.substring(from, cut)); from = cut }
            pieces.add(text.substring(from))
            val head = pieces[0]
            val sections = pieces.drop(1)
            val first = sections.indices.filter { resultSection.matches(sections[it].substringBefore("\n")) }
            if (first.isEmpty() || first == listOf(0)) return text
            fun ended(s: String) = s.replaceFirst(Regex("\n*\\z"), "\n\n")
            val ordered = first.map { sections[it] } + sections.indices.filter { it !in first }.map { sections[it] }
            return (head + ordered.joinToString("") { ended(it) }).replaceFirst(Regex("\n+\\z"), "\n")
        }
    }
}
