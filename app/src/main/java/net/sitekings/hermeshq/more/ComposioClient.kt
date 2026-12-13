package net.sitekings.hermeshq.more

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Connect Apps' Composio side (upstream `HermesKit/Composio/ComposioClient.swift`, spec 3x-capabilities §10.2–10.3):
 * the owner's own Composio key kept on this phone, and the only requests the app makes to Composio. The key is read
 * per request, sent as `x-api-key` to Composio's base only, never follows a redirect, and is never logged or put in an
 * error.
 */
class ComposioError(val kind: Kind, override val message: String) : Exception(message) {
    enum class Kind { BAD_KEY, NOT_FOUND, RATE_LIMITED, SERVER, REJECTED, NO_KEY, NETWORK }

    companion object {
        val noKey get() = ComposioError(Kind.NO_KEY, "Add your Composio API key first.")
        val problem get() = ComposioError(Kind.SERVER, "Composio had a problem. Try again.")
    }
}

/** The key, encrypted with a key that never leaves this phone's keystore (the iPhone's Keychain item, this device only). */
class ComposioKeys(context: Context) {
    private val file = File(context.noBackupFilesDir, "composio.key")
    private val lock = Any()

    fun read(): String? = synchronized(lock) {
        if (!file.exists()) return null
        runCatching {
            val raw = file.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            String(c.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8).ifEmpty { null }
        }.getOrNull()
    }

    /** Saved: whether a key is kept; hint: its last 4 characters. */
    fun status(): Pair<Boolean, String> = read()?.let { true to it.takeLast(4) } ?: (false to "")

    fun save(value: String) = synchronized(lock) {
        if (!plausible(value)) throw ComposioError(ComposioError.Kind.BAD_KEY, "That doesn’t look like a Composio key.")
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val body = c.doFinal(value.toByteArray(Charsets.UTF_8))
            val tmp = File(file.parentFile, "composio.key.tmp")
            tmp.writeBytes(c.iv + body)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        } catch (e: Exception) {
            throw ComposioError(ComposioError.Kind.REJECTED, "This phone couldn’t save the key.")
        }
    }

    fun clear() = synchronized(lock) { file.delete(); Unit }

    private fun key(): SecretKey {
        keyForTests?.let { return it }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val ALIAS = "hermeshq.composio.v1"
        private val PLAUSIBLE = Regex("^[A-Za-z0-9_.\\-]{8,256}$")
        fun plausible(key: String) = PLAUSIBLE.matches(key)
        /** JVM tests only: Robolectric has no AndroidKeyStore. Never set in the app. */
        @androidx.annotation.VisibleForTesting internal var keyForTests: SecretKey? = null
    }
}

// ---- Types -----------------------------------------------------------------------------------------------------------

private fun JsonElement?.cObj(): JsonObject? = this as? JsonObject
private fun JsonElement?.cText(): String = ((this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: "").trim()
private fun JsonElement?.cTrim(): String? = cText().ifEmpty { null }
private fun JsonElement?.cFlag(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

data class ComposioSession(val id: String, val mcpUrl: String, val userId: String, val multiAccount: Boolean? = null) {
    companion object {
        fun read(v: JsonElement?): ComposioSession? {
            val o = v.cObj() ?: return null
            val id = o["session_id"].cTrim() ?: o["id"].cTrim() ?: return null
            return ComposioSession(
                id, o["mcp"].cObj()?.get("url").cText(), o["config"].cObj()?.get("user_id").cTrim() ?: o["user_id"].cText(),
                o["config"].cObj()?.get("multi_account").cObj()?.get("enable").cFlag() ?: o["multi_account"].cObj()?.get("enable").cFlag(),
            )
        }

        /** One session holds up to 5 accounts per app; a call that names none gets the default one. */
        val multiAccountConfig = buildJsonObject { put("enable", true); put("max_accounts_per_toolkit", 5); put("require_explicit_selection", false) }
    }
}

data class ComposioAccount(val id: String, val status: String, val reason: String, val createdAt: String, val alias: String = "", val wordId: String = "") {
    val isActive get() = status == "ACTIVE"
    val wasConnected get() = status in setOf("ACTIVE", "EXPIRED", "INACTIVE")
    val needsSignIn get() = status == "EXPIRED" || status == "INACTIVE"
    fun title(number: Int) = if (alias.isEmpty()) "Account $number" else ComposioAlias.shown(alias)

    companion object {
        fun read(v: JsonElement?): ComposioAccount? {
            val o = v.cObj() ?: return null
            val id = o["id"].cTrim() ?: o["nanoid"].cTrim() ?: return null
            return ComposioAccount(
                id, o["status"].cText().uppercase(), o["status_reason"].cTrim() ?: o["statusReason"].cText(),
                o["created_at"].cTrim() ?: o["createdAt"].cText(), o["alias"].cText(), o["word_id"].cText(),
            )
        }
    }
}

/** An account's short name. Composio's rule: lowercase letters, digits and "-", unique per app for the user. */
object ComposioAlias {
    const val MAX = 32
    fun normalized(typed: String): String? {
        val out = StringBuilder()
        var dash = false
        for (ch in typed.lowercase()) {
            if (ch.code < 128 && ch.isLetterOrDigit()) { out.append(ch); dash = false }
            else if ((ch == '-' || ch == '_' || ch.isWhitespace()) && out.isNotEmpty() && !dash) { out.append('-'); dash = true }
        }
        return out.toString().trimEnd('-').take(MAX).trimEnd('-').ifEmpty { null }
    }

    fun shown(alias: String) = alias.split('-').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
}

data class ComposioToolkit(
    val slug: String, val name: String, val logo: String, val description: String, val noAuth: Boolean,
    val account: ComposioAccount?, val managedSchemes: List<String> = emptyList(),
) {
    val connected get() = account?.wasConnected == true
    val needsSignIn get() = account?.needsSignIn == true

    companion object {
        fun read(v: JsonElement?): ComposioToolkit? {
            val o = v.cObj() ?: return null
            val slug = o["slug"].cTrim() ?: return null
            val meta = o["meta"].cObj()
            return ComposioToolkit(
                slug, o["name"].cTrim() ?: slug, meta?.get("logo").cText(), meta?.get("description").cText(),
                o["is_no_auth"].cFlag() ?: meta?.get("isNoAuth").cFlag() ?: false, ComposioAccount.read(o["connected_account"]),
                (o["composio_managed_auth_schemes"] as? JsonArray)?.mapNotNull { it.cTrim() }.orEmpty(),
            )
        }
    }
}

data class ComposioToolkitPage(val items: List<ComposioToolkit>, val next: String)
data class ComposioLink(val redirectUrl: String, val accountId: String)
data class ComposioTool(val slug: String, val name: String, val description: String)

// ---- Client -----------------------------------------------------------------------------------------------------------

class ComposioClient(private val keys: ComposioKeys, private val base: HttpUrl = PRODUCTION) {
    private class Route(
        val method: String, val path: List<String>, val query: List<Pair<String, String>> = emptyList(), val body: JsonObject? = null,
    )

    private suspend fun send(route: Route, override: String? = null): JsonElement {
        val key = override ?: keys.read() ?: throw ComposioError.noKey
        val url = base.newBuilder().apply {
            route.path.forEach { addPathSegment(if (it == "." || it == "..") "_" else it) }
            route.query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        if (url.host != base.host || url.scheme != base.scheme) throw ComposioError.problem
        val request = Request.Builder().url(url).header("x-api-key", key).header("Accept", "application/json")
            .method(route.method, route.body?.toString()?.toRequestBody(JSON) ?: if (route.method == "GET" || route.method == "DELETE") null else "{}".toRequestBody(JSON))
            .build()
        return withContext(Dispatchers.IO) {
            val response = try { http.newCall(request).execute() } catch (e: SocketTimeoutException) {
                throw ComposioError(ComposioError.Kind.NETWORK, "Composio took too long to answer")
            } catch (e: UnknownHostException) {
                throw ComposioError(ComposioError.Kind.NETWORK, "This phone is offline")
            } catch (e: IOException) {
                throw ComposioError(ComposioError.Kind.NETWORK, "Couldn’t reach Composio")
            }
            response.use { r ->
                val bytes = r.body?.byteStream()?.use { it.readNBytesCompat(MAX_BODY + 1) } ?: ByteArray(0)
                if (bytes.size > MAX_BODY) throw ComposioError.problem
                val value = runCatching { HermesJson.parseToJsonElement(String(bytes, Charsets.UTF_8)) }.getOrDefault(JsonNull)
                if (r.code in 200..299) value else throw error(r.code, value, key)
            }
        }
    }

    suspend fun createSession(userId: String) = session(send(createRoute(userId)))
    suspend fun readSession(id: String) = session(send(Route("GET", listOf("api", "v3.1", "tool_router", "session", id))))

    /** Setup: checks a key that is not saved yet by re-reading (or else creating) the session with it. */
    suspend fun check(key: String, userId: String, sessionId: String?): ComposioSession {
        if (!sessionId.isNullOrEmpty()) {
            try { return session(send(Route("GET", listOf("api", "v3.1", "tool_router", "session", sessionId)), key)) } catch (e: ComposioError) {
                if (e.kind != ComposioError.Kind.NOT_FOUND) throw e
            }
        }
        return session(send(createRoute(userId), key))
    }

    suspend fun toolkits(session: String, search: String = "", slugs: List<String> = emptyList(), cursor: String = "", limit: Int = 30, connectedOnly: Boolean = false): ComposioToolkitPage {
        val q = buildList {
            add("limit" to limit.toString())
            if (search.isNotEmpty()) add("search" to search)
            if (slugs.isNotEmpty()) add("toolkits" to slugs.joinToString(","))
            if (cursor.isNotEmpty()) add("cursor" to cursor)
            if (connectedOnly) add("is_connected" to "true")
        }
        val v = send(Route("GET", listOf("api", "v3.1", "tool_router", "session", session, "toolkits"), q)).cObj()
        val next = (v?.get("next_cursor") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return ComposioToolkitPage((v?.get("items") as? JsonArray)?.mapNotNull(ComposioToolkit::read).orEmpty(), next)
    }

    /** A Connect Link; with an [alias], for another account of the app under that name (the v3.1 route). */
    suspend fun link(session: String, toolkit: String, alias: String? = null, callback: String? = null): ComposioLink {
        val body = buildJsonObject {
            put("toolkit", toolkit)
            alias?.let { put("alias", it) }
            callback?.let { put("callback_url", it) }
        }
        val v = send(Route("POST", listOf("api", if (alias != null) "v3.1" else "v3", "tool_router", "session", session, "link"), body = body)).cObj()
        val url = v?.get("redirect_url").cTrim() ?: throw ComposioError.problem
        return ComposioLink(url, v?.get("connected_account_id").cText())
    }

    suspend fun account(id: String): ComposioAccount =
        ComposioAccount.read(send(Route("GET", listOf("api", "v3", "connected_accounts", id)))) ?: throw ComposioError.problem

    suspend fun disconnect(id: String) { send(Route("DELETE", listOf("api", "v3", "connected_accounts", id))) }

    /** Every account of one app for this user that was connected at some point, oldest first. */
    suspend fun accounts(user: String, toolkit: String): List<ComposioAccount> {
        val v = send(Route("GET", listOf("api", "v3.1", "connected_accounts"), listOf(
            "user_ids" to user, "toolkit_slugs" to toolkit, "order_by" to "created_at", "order_direction" to "asc", "limit" to "50",
        ))).cObj()
        return (v?.get("items") as? JsonArray)?.mapNotNull(ComposioAccount::read)?.filter { it.wasConnected }.orEmpty()
            .withIndex().sortedWith(compareBy({ it.value.createdAt.ifEmpty { null } ?: "￿" }, { it.index })).map { it.value }
    }

    /** Names (or renames) an account; "" clears the name. */
    suspend fun rename(id: String, alias: String) {
        send(Route("PATCH", listOf("api", "v3.1", "connected_accounts", id), body = buildJsonObject { put("alias", alias) }))
    }

    /** `important=true` first and, when that answer is empty, once more without it. */
    suspend fun tools(toolkit: String): List<ComposioTool> {
        fun read(v: JsonElement) = ((v.cObj()?.get("items")) as? JsonArray)?.mapNotNull { row ->
            val o = row.cObj() ?: return@mapNotNull null
            o["slug"].cTrim()?.let { ComposioTool(it, o["name"].cTrim() ?: it, o["description"].cText()) }
        }.orEmpty()
        fun route(important: Boolean) = Route("GET", listOf("api", "v3", "tools"),
            listOf("toolkit_slug" to toolkit, "limit" to "50") + if (important) listOf("important" to "true") else emptyList())
        return read(send(route(true))).ifEmpty { read(send(route(false))) }
    }

    private fun createRoute(userId: String) = Route("POST", listOf("api", "v3.1", "tool_router", "session"), body = buildJsonObject {
        put("user_id", userId)
        put("manage_connections", buildJsonObject { put("enable", true) })
        put("multi_account", ComposioSession.multiAccountConfig)
    })

    private fun session(v: JsonElement) = ComposioSession.read(v) ?: throw ComposioError.problem

    companion object {
        val PRODUCTION = "https://backend.composio.dev".toHttpUrl()
        private const val MAX_BODY = 2 * 1024 * 1024
        private val JSON = "application/json".toMediaType()

        /** Ephemeral (no cookies, no cache) and never following a redirect, so the key header can't follow one. */
        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES)
                .callTimeout(20, TimeUnit.SECONDS).build()
        }

        /** Composio's own `error.message`, capped at 300 characters with the key masked. */
        fun message(body: JsonElement, key: String): String? {
            val raw = body.cObj()?.get("error").cObj()?.get("message").cTrim() ?: body.cObj()?.get("message").cTrim() ?: return null
            return (if (key.isEmpty()) raw else raw.replace(key, "••••")).take(300)
        }

        fun error(status: Int, body: JsonElement, key: String = ""): ComposioError {
            val own = message(body, key)
            return when {
                status == 401 -> ComposioError(ComposioError.Kind.BAD_KEY, "Composio didn’t accept this API key.")
                status == 403 -> ComposioError(ComposioError.Kind.BAD_KEY, own ?: "This API key can’t use that Composio project.")
                status == 404 -> ComposioError(ComposioError.Kind.NOT_FOUND, own ?: "Composio couldn’t find that.")
                status == 429 -> ComposioError(ComposioError.Kind.RATE_LIMITED, "Composio is rate-limiting requests. Try again in a minute.")
                status == 408 || status >= 500 || status in 300..399 -> ComposioError.problem
                else -> ComposioError(ComposioError.Kind.REJECTED, own ?: "Composio refused the request ($status).")
            }
        }

        /** A Connect Link must be https on composio.dev or a subdomain, with no user info. */
        fun connectLink(raw: String): HttpUrl? {
            val url = raw.toHttpUrlOrNull() ?: return null
            val host = url.host.lowercase()
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            return url.takeIf { it.scheme == "https" && (host == "composio.dev" || host.endsWith(".composio.dev")) }
        }

        /** Composio says an app has no sign-in it provides ("does not manage auth for toolkit …"). */
        fun isOwnAppRefusal(e: ComposioError) = e.message.lowercase().contains("does not manage auth")
        fun ownAppMessage(name: String) =
            "Composio doesn’t provide a sign-in for $name. To connect it, add your own $name developer app as an auth config in your Composio dashboard, then try again."
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** The catalog and words (upstream `ComposioCatalog`). */
object ComposioCatalog {
    val popular = listOf("gmail", "googlecalendar", "googledrive", "slack", "github", "notion", "outlook", "googlesheets",
        "linear", "dropbox", "hubspot", "googledocs", "jira", "asana", "trello", "zoom")
    const val POPULAR_SHOWN = 8

    data class Category(val id: String, val title: String, val color: Long, val slugs: List<String>)

    val categories = listOf(
        Category("email", "Email & Calendar", 0xFFD93025, listOf("gmail", "googlecalendar", "outlook", "calendly", "cal", "mailchimp", "sendgrid")),
        Category("docs", "Docs & Files", 0xFF1A5FD0, listOf("googledrive", "googledocs", "googlesheets", "notion", "dropbox", "box", "one_drive", "airtable", "confluence")),
        Category("chat", "Chat & Meetings", 0xFF248A3D, listOf("slack", "discord", "microsoft_teams", "zoom", "telegram", "whatsapp")),
        Category("dev", "Developer Tools", 0xFF3A3A3C, listOf("github", "gitlab", "linear", "jira", "sentry", "vercel", "supabase", "bitbucket")),
        Category("sales", "Sales & CRM", 0xFFB45309, listOf("hubspot", "salesforce", "pipedrive", "attio", "apollo", "zoho")),
        Category("tasks", "Tasks & Projects", 0xFF6D28D9, listOf("asana", "trello", "todoist", "clickup", "monday", "linear", "notion")),
    )

    /** "Hermes", "Hermes and Inbox", "Hermes, Inbox and Ivy", "Hermes, Inbox and 3 more". */
    fun nameList(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
}
