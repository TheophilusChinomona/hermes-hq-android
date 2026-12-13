package net.sitekings.hermeshq.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.net.GatewayAddress
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.HttpBase
import net.sitekings.hermeshq.net.LoopbackRelay
import net.sitekings.hermeshq.net.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Hermes Cloud's sign-in (iOS HermesKit/Cloud/PortalAuth.swift): the phone's own login to Nous Portal, apart from any
// gateway's. Portal publishes OAuth for its agent-management API: a public client registers itself (RFC 7591, no
// secret), signs in with PKCE in the browser (a Custom Tab), and gets a bearer + rotating refresh token with scope
// `mcp:manage_agents`. The redirect is the same 127.0.0.1 loopback relay Sign in with Nous uses, so each sign-in
// registers a client for its own port (Portal matches redirect URIs exactly). The pair lives in its own encrypted file.

object Portal {
    const val BASE = "https://portal.nousresearch.com"
    const val SCOPE = "mcp:manage_agents"
    /** The protected resource the token is for (RFC 8707 `resource`). */
    const val RESOURCE = "https://portal.nousresearch.com/mcp"
    const val AGENTS_PAGE = "https://portal.nousresearch.com/agents"
    /** Portal's New Agent page: its current sizes and prices. */
    const val NEW_AGENT_PAGE = "https://portal.nousresearch.com/agents/new"
}

class PortalError(val kind: Kind, message: String, val mayHaveRun: Boolean = false) : Exception(message) {
    enum class Kind { SIGNED_OUT, NETWORK, SERVER, REFUSED, CANCELLED }

    override fun equals(other: Any?): Boolean = other is PortalError && other.kind == kind && other.message == message && other.mayHaveRun == mayHaveRun
    override fun hashCode(): Int = kind.hashCode() * 31 + (message?.hashCode() ?: 0)

    companion object {
        fun signedOut() = PortalError(Kind.SIGNED_OUT, "Sign in to Nous Portal again.")
        fun problem() = PortalError(Kind.SERVER, "Nous Portal had a problem. Try again.")
        fun cancelled() = PortalError(Kind.CANCELLED, "")
    }
}

/** The phone's Portal login: the client this sign-in registered, and its token pair. Never logged. */
@Serializable
data class PortalCredentials(
    val clientId: String,
    val accessToken: String,
    val refreshToken: String? = null,
    /** Seconds since 1970; 0 = Portal didn't say. */
    val expiresAt: Double = 0.0,
    val obtainedAt: Double = 0.0,
) {
    /** Renew a minute early; a pair with no expiry is used until Portal answers 401. */
    fun needsRenewal(now: Double = nowSeconds()): Boolean = expiresAt.isFinite() && expiresAt > 0 && now >= expiresAt - 60

    override fun toString(): String = "PortalCredentials(clientId=$clientId, expiresAt=$expiresAt)"

    companion object {
        /** The token endpoint's answer. [previous] keeps the refresh token when a renewal doesn't send a new one. */
        fun read(value: JsonElement?, clientId: String, previous: PortalCredentials? = null, now: Double = nowSeconds()): PortalCredentials? {
            val access = value["access_token"].trimmed ?: return null
            val raw = value["expires_in"].number ?: 0.0
            val lifetime = if (raw.isFinite() && raw > 0 && raw <= 1e10) raw else 0.0
            return PortalCredentials(
                clientId, access, value["refresh_token"].trimmed ?: previous?.refreshToken,
                expiresAt = if (lifetime > 0) now + lifetime else 0.0, obtainedAt = now,
            )
        }
    }
}

internal fun nowSeconds(): Double = System.currentTimeMillis() / 1000.0

/** Where the Portal login is kept. */
interface PortalStore {
    fun read(): PortalCredentials?
    /** False when it couldn't be written (the pair is then kept in memory until a later write takes it). */
    fun save(credentials: PortalCredentials): Boolean
    fun clear()
}

/**
 * The Portal login on the phone: AES-GCM with an Android Keystore key, in no-backup storage (as [net.sitekings.hermeshq.net.AccountVault]
 * keeps gateway sign-ins), so a restored backup can never replay a spent refresh token.
 */
class PortalVault(context: Context) : PortalStore {
    private val file = File(context.noBackupFilesDir, "portal.bin")
    private val lock = Any()

    override fun read(): PortalCredentials? = synchronized(lock) {
        if (!file.exists()) return null
        runCatching {
            val raw = file.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            HermesJson.decodeFromString<PortalCredentials>(String(c.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8))
        }.getOrNull()
    }

    override fun save(credentials: PortalCredentials): Boolean = synchronized(lock) {
        runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val body = c.doFinal(HermesJson.encodeToString(credentials).toByteArray(Charsets.UTF_8))
            val tmp = File(file.parentFile, "portal.tmp")
            tmp.writeBytes(c.iv + body)
            if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) }
        }.isSuccess
    }

    override fun clear() = synchronized(lock) { file.delete(); Unit }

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
        private const val ALIAS = "hermeshq.portal.v1"
        /** JVM tests only: Robolectric has no AndroidKeyStore. Never set in the app. */
        @androidx.annotation.VisibleForTesting internal var keyForTests: SecretKey? = null
    }
}

/** Portal's OAuth endpoints. No cookies, no redirects followed, nothing logged. */
class PortalAuth(private val base: String = Portal.BASE, client: OkHttpClient = HttpBase.client) {
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .callTimeout(60, TimeUnit.SECONDS).build()

    /** RFC 7591: a public client for this one redirect. */
    suspend fun register(redirect: String): String {
        val body = buildJsonObject {
            put("client_name", "HQ")
            putJsonArray("redirect_uris") { add(redirect) }
            putJsonArray("grant_types") { add("authorization_code"); add("refresh_token") }
            putJsonArray("response_types") { add("code") }
            put("token_endpoint_auth_method", "none")
            put("scope", Portal.SCOPE)
        }
        val value = send("/api/oauth/register", body.toString(), "application/json")
        return value["client_id"].trimmed ?: throw PortalError.problem()
    }

    /** Strictly encoded, as the gateway's own sign-in is: no bare "+", no "=http://" for a proxy's filter to refuse. */
    fun authorizeUrl(clientId: String, redirect: String, challenge: String, state: String): String =
        base.trimEnd('/') + "/oauth/authorize?" + listOf(
            "response_type" to "code", "client_id" to clientId, "redirect_uri" to redirect, "code_challenge" to challenge,
            "code_challenge_method" to "S256", "state" to state, "scope" to Portal.SCOPE, "resource" to Portal.RESOURCE,
        ).joinToString("&") { (k, v) -> GatewayAddress.encode(k) + "=" + GatewayAddress.encode(v) }

    suspend fun redeem(code: String, verifier: String, redirect: String, clientId: String): PortalCredentials {
        val value = postForm("/api/oauth/token", mapOf(
            "grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect, "client_id" to clientId,
            "code_verifier" to verifier, "resource" to Portal.RESOURCE,
        ))
        return PortalCredentials.read(value, clientId) ?: throw PortalError.problem()
    }

    /** A spent or revoked refresh token answers 400/401: signed out. */
    suspend fun renew(credentials: PortalCredentials): PortalCredentials {
        val refresh = credentials.refreshToken ?: throw PortalError.signedOut()
        val value = try {
            postForm("/api/oauth/token", mapOf(
                "grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to credentials.clientId, "resource" to Portal.RESOURCE,
            ))
        } catch (e: PortalError) {
            if (e.kind == PortalError.Kind.REFUSED) throw PortalError.signedOut()
            throw e
        }
        return PortalCredentials.read(value, credentials.clientId, previous = credentials) ?: throw PortalError.problem()
    }

    private suspend fun postForm(path: String, form: Map<String, String>): JsonElement {
        val encoded = form.entries.sortedBy { it.key }.joinToString("&") { (k, v) -> GatewayAddress.encode(k) + "=" + GatewayAddress.encode(v) }
        return send(path, encoded, "application/x-www-form-urlencoded")
    }

    private suspend fun send(path: String, body: String, type: String): JsonElement {
        val request = Request.Builder().url(base.trimEnd('/') + path)
            .post(body.toRequestBody(type.toMediaType())).header("Accept", "application/json").build()
        val (status, text) = fetch(client, request)
        val value = parseJson(text) ?: JsonNull
        return when (status) {
            in 200..299 -> value
            400, 401, 403 -> {
                // Only an OAuth/Portal JSON refusal ends the saved Portal login: a proxy, captive portal or Cloudflare
                // challenge with 400/401/403 says nothing about the refresh token, so the login is kept.
                if (!isPortalRefusal(value)) throw PortalError.problem()
                throw PortalError(PortalError.Kind.REFUSED, value["error_description"].trimmed ?: "Nous Portal refused the sign-in.")
            }
            else -> throw PortalError.problem()
        }
    }

    companion object {
        private const val MAX_BYTES = 4L shl 20

        /** True when [value] is a JSON refusal written by Portal's OAuth endpoints (never HTML, empty or Cloudflare JSON). */
        fun isPortalRefusal(value: JsonElement?): Boolean {
            val o = value as? JsonObject ?: return false
            if (o.containsKey("cloudflare_error")) return false
            if (o["error"].string != null) return true
            return !o["detail"].isNull
        }

        /** One request; the status and the body (at most 4 MB). Never repeats it: a create that timed out may have made an agent. */
        internal suspend fun fetch(client: OkHttpClient, request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
            val response = try { client.newCall(request).await() } catch (e: IOException) { throw mapped(e) }
            response.use { r ->
                val source = r.body?.source()
                val text = if (source == null) "" else {
                    try {
                        source.request(MAX_BYTES + 1)
                        if (source.buffer.size > MAX_BYTES) throw PortalError.problem()
                        source.buffer.readUtf8()
                    } catch (e: IOException) { throw mapped(e) }
                }
                r.code to text
            }
        }

        /** A failed request in words. A timeout or a dropped connection may have reached Portal: [PortalError.mayHaveRun]. */
        fun mapped(error: IOException): PortalError = when (error) {
            is InterruptedIOException -> PortalError(PortalError.Kind.NETWORK, "Nous Portal took too long to answer.", mayHaveRun = true)
            is UnknownHostException -> PortalError(PortalError.Kind.NETWORK, "Couldn’t reach Nous Portal.")
            is java.net.ConnectException -> PortalError(PortalError.Kind.NETWORK, "Couldn’t reach Nous Portal.")
            is javax.net.ssl.SSLHandshakeException -> PortalError(PortalError.Kind.NETWORK, "Couldn’t reach Nous Portal.")
            // Anything else (a dropped connection, "unexpected end of stream") may have come after the request went out.
            else -> PortalError(PortalError.Kind.NETWORK, "The connection to Nous Portal dropped.", mayHaveRun = true)
        }
    }
}

/** The phone's Portal login over time: one renewal at a time, every rotation saved before it's used. */
class PortalLogin(private val store: PortalStore, private val auth: PortalAuth = PortalAuth()) {
    private val renewing = Mutex()
    private val lock = Any()
    /** A rotated pair the store refused: Portal already spent the refresh token the store holds, so this copy is the login. */
    @Volatile private var unsaved: PortalCredentials? = null
    /** Bumped by a sign-in or sign-out: a renewal that started before it is not the login any more. */
    @Volatile private var generation = 0

    val isSignedIn: Boolean get() = current() != null

    fun adopt(credentials: PortalCredentials) = synchronized(lock) {
        generation++
        unsaved = if (store.save(credentials)) null else credentials
    }

    fun signOut() = synchronized(lock) {
        generation++
        unsaved = null
        store.clear()
    }

    /** Signs out only if the login still holds [accessToken] (a late 401 never wipes a newer sign-in or rotation). */
    fun signOutIfMatching(accessToken: String) = synchronized(lock) {
        if (current()?.accessToken == accessToken) { generation++; unsaved = null; store.clear() }
    }

    /** The login as it stands: a rotation the store hasn't taken yet (tried again now), else the saved one. */
    private fun current(): PortalCredentials? = synchronized(lock) {
        val held = unsaved ?: return store.read()
        if (store.save(held)) unsaved = null
        held
    }

    /**
     * A usable access token: the saved one, renewed first when it's about to lapse (or [force]d after a 401). [refused]
     * is the token the 401 came back for: when the login has moved on since (another call renewed it), the newer one is
     * the answer and nothing is renewed again.
     */
    suspend fun accessToken(force: Boolean = false, refused: String? = null): String {
        val saved = current() ?: throw PortalError.signedOut()
        if (force && refused != null && refused != saved.accessToken && !saved.needsRenewal()) return saved.accessToken
        if (!force && !saved.needsRenewal()) return saved.accessToken
        return renewing.withLock {
            val now = current() ?: throw PortalError.signedOut()
            // Another caller renewed while this one waited.
            if (now.accessToken != saved.accessToken && !now.needsRenewal()) return@withLock now.accessToken
            val started = generation
            // Finished even if the caller goes away: a spent refresh token whose rotation is lost would sign the phone out.
            withContext(NonCancellable) {
                try {
                    val renewed = auth.renew(now)
                    synchronized(lock) { if (generation == started) unsaved = if (store.save(renewed)) null else renewed }
                    renewed.accessToken
                } catch (e: PortalError) {
                    if (e.kind == PortalError.Kind.SIGNED_OUT) synchronized(lock) { if (generation == started) { unsaved = null; store.clear() } }
                    throw e
                }
            }
        }
    }

    companion object {
        @Volatile private var shared: PortalLogin? = null
        fun get(context: Context): PortalLogin = shared ?: synchronized(this) {
            shared ?: PortalLogin(PortalVault(context.applicationContext)).also { shared = it }
        }
    }
}

/**
 * Hermes Cloud's Portal sign-in (iOS `PortalSignIn`): a loopback listener, a client registered for its redirect, Portal's
 * page in a Custom Tab, the code caught on 127.0.0.1 with its state compared in constant time, the code redeemed, the
 * pair saved. Fails closed on a missing or different state.
 */
class PortalAttempt internal constructor(
    val authorizeUrl: String,
    private val redirect: String,
    private val clientId: String,
    private val verifier: String,
    private val state: String,
    private val relay: LoopbackRelay,
) {
    val settled: Boolean get() = relay.result.isCompleted

    fun cancel() = relay.close()

    /** Waits for the browser's redirect (10 minutes), checks it, redeems the code and saves the login. */
    suspend fun finish(auth: PortalAuth, login: PortalLogin) {
        val cb = try {
            withTimeout(600_000) { relay.result.await() }
        } catch (e: TimeoutCancellationException) {
            relay.close(); throw PortalError(PortalError.Kind.NETWORK, "The sign-in took too long. Try again.")
        } catch (e: net.sitekings.hermeshq.net.GatewayError) {
            throw PortalError.cancelled()
        }
        val code = cb.code?.takeIf { it.isNotEmpty() }
        if (cb.state == null || !MessageDigest.isEqual(cb.state.toByteArray(), state.toByteArray()) || code == null) {
            throw PortalError(PortalError.Kind.REFUSED, "Sign-in failed. Try again.")
        }
        login.adopt(auth.redeem(code, verifier, redirect, clientId))
    }

    companion object {
        /** Starts a sign-in: the relay listens before the browser opens, so a fast redirect is never missed. */
        suspend fun start(auth: PortalAuth): PortalAttempt {
            val relay = withContext(Dispatchers.IO) { LoopbackRelay.start() }
            try {
                val rnd = SecureRandom()
                fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
                val verifier = b64(ByteArray(64).also(rnd::nextBytes))
                val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
                val state = b64(ByteArray(32).also(rnd::nextBytes))
                val redirect = "http://127.0.0.1:${relay.port}/callback"
                val clientId = auth.register(redirect)
                return PortalAttempt(auth.authorizeUrl(clientId, redirect, challenge, state), redirect, clientId, verifier, state, relay)
            } catch (e: Throwable) {
                relay.close()
                throw e
            }
        }
    }
}
