package net.sitekings.hermeshq.profiles

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.attachments.AttachmentStager
import net.sitekings.hermeshq.chat.attachments.StagedFile
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HttpAnswer
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.str
import java.io.File
import java.net.URLEncoder

/** One row of `GET /api/profiles` (`_profile_to_dict`). Never carries secrets: `has_env` only says a key file exists. */
data class ProfileInfo(
    val name: String,
    val path: String = "",
    val isDefault: Boolean = name == "default",
    val model: String? = null,
    val provider: String? = null,
    val hasEnv: Boolean = false,
    val skillCount: Int = 0,
    val gatewayRunning: Boolean = false,
    val description: String = "",
    val descriptionAuto: Boolean = false,
    val displayName: String = "",
    val botTitle: String = "",
    val distributionName: String? = null,
    val distributionVersion: String? = null,
    val distributionSource: String? = null,
    val hasAlias: Boolean = false,
) {
    val isDistribution: Boolean get() = !distributionName.isNullOrBlank()

    companion object {
        fun from(o: JsonObject): ProfileInfo? {
            val name = o.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return ProfileInfo(
                name = name,
                path = o.str("path") ?: "",
                isDefault = o.bool("is_default") ?: (name == "default"),
                model = o.str("model")?.takeIf { it.isNotBlank() },
                provider = o.str("provider")?.takeIf { it.isNotBlank() },
                hasEnv = o.bool("has_env") ?: false,
                skillCount = (o.long("skill_count") ?: 0L).toInt(),
                gatewayRunning = o.bool("gateway_running") ?: false,
                description = o.str("description") ?: "",
                descriptionAuto = o.bool("description_auto") ?: false,
                displayName = o.str("display_name") ?: "",
                botTitle = o.str("bot_title") ?: "",
                distributionName = o.str("distribution_name")?.takeIf { it.isNotBlank() },
                distributionVersion = o.str("distribution_version")?.takeIf { it.isNotBlank() },
                distributionSource = o.str("distribution_source")?.takeIf { it.isNotBlank() },
                hasAlias = o.bool("has_alias") ?: false,
            )
        }
    }
}

/** A profile whose delete did not finish (`unfinished_deletes`): hidden from the list, its files still there. */
data class UnfinishedDelete(val name: String, val path: String, val message: String)

data class ProfileList(val profiles: List<ProfileInfo>, val unfinished: List<UnfinishedDelete>) {
    /** Names a new profile can't take: live ones and unfinished deletes. */
    val takenNames: Set<String> get() = profiles.map { it.name }.toSet() + unfinished.map { it.name }

    companion object {
        fun parse(e: JsonElement): ProfileList {
            val o = e.asObj() ?: throw ProfileApiError(0, null, "Your gateway answered in a way HQ doesn't understand.")
            val rows = o.arr("profiles")?.mapNotNull { it.asObj()?.let(ProfileInfo::from) } ?: emptyList()
            val unfinished = o.arr("unfinished_deletes")?.mapNotNull { it.asObj() }?.mapNotNull { u ->
                val n = u.str("name") ?: return@mapNotNull null
                UnfinishedDelete(n, u.str("path") ?: "", u.str("message") ?: "")
            } ?: emptyList()
            // The default profile first, then the gateway's order (iOS Bot Profiles).
            return ProfileList(rows.sortedBy { if (it.isDefault) 0 else 1 }, unfinished)
        }
    }
}

/** How a new profile starts (Desktop CreateProfileDialog clone source + the API's `clone_all`). */
enum class CreateMode { BLANK, CLONE_CONFIG, CLONE_ALL }

/** `POST /api/profiles` (`ProfileCreate`): only the keys the Desktop sends, plus `description`. */
data class CreateRequest(
    val name: String,
    val mode: CreateMode,
    val source: String? = null,
    val soul: String? = null,
    val description: String? = null,
    val noSkills: Boolean = false,
) {
    fun body(): JsonObject = buildJsonObject {
        put("name", name.trim())
        when (mode) {
            CreateMode.BLANK -> { put("clone_from", JsonNull); if (noSkills) put("no_skills", true) }
            CreateMode.CLONE_CONFIG -> put("clone_from", source ?: "default")
            CreateMode.CLONE_ALL -> { put("clone_from", source ?: "default"); put("clone_all", true) }
        }
        soul?.takeIf { it.isNotBlank() }?.let { put("soul", it) }
        description?.trim()?.takeIf { it.isNotEmpty() }?.let { put("description", it) }
    }
}

data class ActiveProfiles(val active: String, val current: String)

/** `DELETE /api/profiles/<n>`: done, or done with the identity settlement still pending (its retry command). */
data class DeleteResult(val path: String, val settlementPending: Boolean, val retryCommand: String?)

/** `POST …/describe-auto`: a failed generation is `ok:false` with a reason (shown inline, not as an error). */
data class DescribeResult(val ok: Boolean, val reason: String?, val description: String?)

/** A refused or failed profile call: the gateway's own `detail` when it wrote one. */
class ProfileApiError(val status: Int, val detail: String?, private val fallback: String? = null) : Exception(detail ?: fallback ?: "HTTP $status") {
    val reason: String get() = detail?.trim()?.takeIf { it.isNotEmpty() }?.take(600) ?: fallback ?: when (status) {
        400, 409, 422 -> "Your gateway refused the change."
        401, 403 -> "Sign in again."
        404 -> "That profile isn’t on your gateway any more."
        405 -> "Update Hermes on your gateway to use this."
        in 500..599 -> "Hermes hit an error. Try again."
        else -> "Gateway HTTP $status"
    }

    /** Older gateways answer an unknown route 404 "Not Found" / 405 (the Desktop's isUnsupportedDownloadRouteError). */
    val unsupported: Boolean get() = status == 405 || (status == 404 && (detail == null || detail.trim().equals("not found", true)))
}

/** The HTTP the profile calls need: the signed-in account's client in the app, a fake in tests. */
interface ProfilesTransport {
    suspend fun request(method: String, path: String, body: JsonElement? = null, timeoutS: Long = 30): HttpAnswer
    suspend fun download(path: String, to: File, ceiling: Long, body: JsonElement): HttpAnswer
    /** Puts a local archive on the gateway (managed files upload) and returns where it landed. */
    suspend fun stage(file: File, name: String): StagedFile
    suspend fun release(folder: String)
}

/** The app's transport: [GatewayHttp] plus the attachments stager for the import upload. */
class GatewayProfilesTransport(private val http: GatewayHttp, tempDirectory: File) : ProfilesTransport {
    private val stager = AttachmentStager(http, tempDirectory)
    override suspend fun request(method: String, path: String, body: JsonElement?, timeoutS: Long) =
        http.request(method, path, body = body, timeoutS = timeoutS)
    override suspend fun download(path: String, to: File, ceiling: Long, body: JsonElement) =
        http.download(path, emptyList(), to, ceiling, method = "POST", body = body)
    override suspend fun stage(file: File, name: String): StagedFile = stager.stage(file, name, "")
    override suspend fun release(folder: String) = stager.release(folder, "")
}

/**
 * Hermes profile management over REST (`hermes_cli/web_routers/profiles.py`, the Desktop's `api/profiles.ts`).
 * Every write is one call the gateway settles itself (it serialises profile directory changes); nothing here is
 * retried on its own, and archive bytes never pass through memory or the log.
 */
class ProfilesApi(private val transport: ProfilesTransport) {

    suspend fun list(): ProfileList = ProfileList.parse(json("GET", "/api/profiles", timeoutS = 60))

    /**
     * `POST /api/profiles`. A SOUL the gateway didn't apply at create (older gateways: no `soul_set`) is written with
     * `PUT …/soul`, as the Desktop does. An answer lost to a timeout is settled by reading the list: if the profile
     * is there, it was made (the handler can run past this client's deadline).
     */
    suspend fun create(request: CreateRequest): String {
        val id = ProfileNames.canonical(request.name)
        val answer = try {
            json("POST", "/api/profiles", request.body(), timeoutS = 120).asObj()
        } catch (e: GatewayError) {
            if (e.code != "timeout") throw e
            if (list().profiles.none { it.name == id }) throw e
            null
        }
        val soulSet = answer?.bool("soul_set")
        if (!request.soul.isNullOrBlank() && soulSet != true) saveSoul(id, request.soul)
        return id
    }

    /** `PATCH /api/profiles/<n>` `{"new_name"}`; the default profile takes a display name and keeps its id. */
    suspend fun rename(name: String, newName: String): String {
        val o = json("PATCH", "/api/profiles/${segment(name)}", buildJsonObject { put("new_name", newName.trim()) }, timeoutS = 60).asObj()
        return o?.str("name") ?: ProfileNames.normalize(newName)
    }

    /** `DELETE /api/profiles/<n>`. Never the default (refused here first, as the Desktop does). */
    suspend fun delete(name: String): DeleteResult {
        val id = name.trim()
        require(id.isNotEmpty()) { "Profile name required" }
        if (id.lowercase() == "default") throw ProfileApiError(400, "The default profile cannot be deleted.")
        val o = json("DELETE", "/api/profiles/${segment(id)}", timeoutS = 60).asObj()
        return DeleteResult(o?.str("path") ?: "", o?.bool("settlement_pending") == true, o?.str("retry_command"))
    }

    suspend fun active(): ActiveProfiles {
        val o = json("GET", "/api/profiles/active").asObj()
        return ActiveProfiles(o?.str("active") ?: "default", o?.str("current") ?: "default")
    }

    /** `POST /api/profiles/active`: the sticky profile new CLI runs and gateways start in (`hermes profile use`). */
    suspend fun setActive(name: String): String =
        json("POST", "/api/profiles/active", buildJsonObject { put("name", name) }).asObj()?.str("active") ?: ProfileNames.normalize(name)

    /** `GET …/setup-command`: `hermes setup` for default, `<name> setup` otherwise. */
    suspend fun setupCommand(name: String): String =
        json("GET", "/api/profiles/${segment(name)}/setup-command").asObj()?.str("command")
            ?: if (name == "default") "hermes setup" else "$name setup"

    /** `GET …/soul` → (text, exists). */
    suspend fun soul(name: String): Pair<String, Boolean> {
        val o = json("GET", "/api/profiles/${segment(name)}/soul").asObj()
        return (o?.str("content") ?: "") to (o?.bool("exists") ?: false)
    }

    suspend fun saveSoul(name: String, content: String) {
        json("PUT", "/api/profiles/${segment(name)}/soul", buildJsonObject { put("content", content) })
    }

    /** `PUT …/description`: user-authored, so the auto-describer leaves it alone. */
    suspend fun setDescription(name: String, description: String): String =
        json("PUT", "/api/profiles/${segment(name)}/description", buildJsonObject { put("description", description.trim()) })
            .asObj()?.str("description") ?: description.trim()

    /** `PUT …/model`: this profile's own main model (not the dashboard's). */
    suspend fun setModel(name: String, provider: String, model: String) {
        json("PUT", "/api/profiles/${segment(name)}/model", buildJsonObject { put("provider", provider); put("model", model) })
    }

    /** `POST …/describe-auto` (an LLM round-trip, up to a minute). */
    suspend fun describeAuto(name: String, overwrite: Boolean): DescribeResult {
        val o = json("POST", "/api/profiles/${segment(name)}/describe-auto", buildJsonObject { put("overwrite", overwrite) }, timeoutS = 90).asObj()
        return DescribeResult(o?.bool("ok") == true, o?.str("reason")?.takeIf { it.isNotBlank() }, o?.str("description"))
    }

    /** `GET …/desktop-overlay`: whether an imported profile carried the Desktop's appearance file. */
    suspend fun hasDesktopOverlay(name: String): Boolean =
        json("GET", "/api/profiles/${segment(name)}/desktop-overlay").asObj()?.bool("exists") == true

    /**
     * `POST …/export/download` into [to]: the CLI's archive (credentials and private stores excluded by the gateway).
     * Streamed to disk; nothing of it is read or logged here.
     */
    suspend fun export(name: String, to: File, ceiling: Long = EXPORT_CEILING) {
        val a = transport.download("/api/profiles/${segment(name)}/export/download", to, ceiling, buildJsonObject {
            put("extra_files", JsonObject(emptyMap()))
        })
        if (!a.ok) throw refusal(a)
    }

    /**
     * Import a local archive as a new profile: upload it to the gateway's files (the browser Desktop's path), then
     * `POST /api/profiles/import {"archive", "name"}`; the staged copy is removed either way. An import never
     * replaces a profile: the gateway refuses a name that exists.
     */
    suspend fun importArchive(file: File, fileName: String, name: String?): String {
        val staged = transport.stage(file, fileName)
        try {
            val o = json("POST", "/api/profiles/import", buildJsonObject {
                put("archive", staged.path)
                if (!name.isNullOrBlank()) put("name", name.trim()) else put("name", JsonNull)
            }, timeoutS = 120).asObj()
            return o?.str("name") ?: name ?: ""
        } finally {
            try { transport.release(staged.folder) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* best effort, once */ }
        }
    }

    private suspend fun json(method: String, path: String, body: JsonElement? = null, timeoutS: Long = 30): JsonElement {
        val a = transport.request(method, path, body, timeoutS)
        if (!a.ok) throw refusal(a)
        return a.json() ?: throw ProfileApiError(a.status, null, "Your gateway answered in a way HQ doesn't understand.")
    }

    companion object {
        /** A profile with skills and memories is usually a few MB; a gigabyte is clearly wrong. */
        const val EXPORT_CEILING: Long = 1L shl 30

        fun segment(name: String): String = URLEncoder.encode(name, "UTF-8").replace("+", "%20")

        fun refusal(a: HttpAnswer): ProfileApiError {
            val o = a.json().asObj()
            val detail = o?.str("detail") ?: o?.str("error")
            return ProfileApiError(a.status, detail)
        }

        /** Words for any failure from these calls. */
        fun reason(e: Throwable): String = when (e) {
            is ProfileApiError -> e.reason
            is GatewayError -> e.friendly.ifEmpty { e.message ?: e.code }
            is IllegalArgumentException -> e.message ?: ProfileNames.HINT
            else -> e.message ?: "Something went wrong."
        }
    }
}
