package net.sitekings.hermeshq.net

import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/** What `/api/status` says about signing in (spec 01 §8). */
data class ProbeResult(
    val known: Boolean,
    val nous: Boolean = false,
    val password: Boolean = false,
    val ownLoginProvider: String? = null,
    val ownLoginLabel: String? = null,
) {
    val showPassword get() = !known || password
    val showBrowser get() = !known || nous || ownLoginProvider != null
}

object SignIn {

    private fun admit(url: String) {
        if (GatewayAddress.isTailnetOnly(url) && !GatewayAddress.tailscaleUp()) throw GatewayError("tailscale-off")
    }

    /** Public probe: no query, no cookies, 5 s (spec 01 §8). */
    suspend fun probe(typed: String): ProbeResult {
        if (net.sitekings.hermeshq.demo.DemoGateway.isDemoAddress(typed)) return ProbeResult(true, password = true)
        val url = runCatching { GatewayAddress.validated(GatewayAddress.normalizeTyped(typed)) }.getOrNull() ?: return ProbeResult(false)
        if (GatewayAddress.isTailnetOnly(url) && !GatewayAddress.tailscaleUp()) return ProbeResult(false)
        return runCatching {
            val a = HttpBase.send(HttpBase.plain(5), Request.Builder().url(GatewayAddress.endpoint(url, "/api/status")).header("Accept", "application/json").build(), 1L shl 20)
            val o = a.json() as? JsonObject
            val providers = o?.arr("auth_providers")?.mapNotNull { it.asStr() }
            if (!a.ok || providers == null) return ProbeResult(false)
            val flows = o.arr("auth_flows")?.mapNotNull { it.asStr() } ?: emptyList()
            val nous = "nous" in providers && "native_pkce" in flows
            var ownName: String? = null
            var ownLabel: String? = null
            if (!nous && "native_pkce" in flows && providers.any { it != "basic" }) {
                ownLoginProvider(url)?.let { (n, l) -> ownName = n; ownLabel = l }
            }
            ProbeResult(true, nous, "basic" in providers, ownName, ownLabel)
        }.getOrDefault(ProbeResult(false))
    }

    private suspend fun ownLoginProvider(url: String): Pair<String, String>? {
        val a = HttpBase.send(HttpBase.plain(5), Request.Builder().url(GatewayAddress.endpoint(url, "/api/auth/providers")).header("Accept", "application/json").build(), 1L shl 20)
        val p = (a.json() as? JsonObject)?.arr("providers")?.mapNotNull { it.asObj() }
            ?.firstOrNull { it.str("name") != "nous" && it.bool("supports_password") != true } ?: return null
        val name = p.str("name") ?: return null
        val display = p.str("display_name")
        val label = if (name == "self-hosted" || display.isNullOrBlank() || display.length > 24) "Sign in with Single Sign-On" else "Sign in with $display"
        return name to label
    }

    /** Typed password sign-in: providers → password-login → me (spec 01 §4). Never retried. */
    suspend fun password(typedUrl: String, username: String, password: String): GatewayAccount {
        if (net.sitekings.hermeshq.demo.DemoGateway.isDemoAddress(typedUrl)) return net.sitekings.hermeshq.demo.DemoGateway.signIn(username, password)
        val url = GatewayAddress.validated(GatewayAddress.normalizeTyped(typedUrl))
        admit(url)
        val jar = AccountCookieJar(emptyList())
        val client = HttpBase.plain(15).newBuilder().cookieJar(jar).build()
        fun req(path: String) = Request.Builder().url(GatewayAddress.endpoint(url, path))
            .header("Accept", "application/json").header("Content-Type", "application/json")

        val providers = HttpBase.send(client, req("/api/auth/providers").get().build(), 1L shl 20)
        if (providers.status == 404) {
            val status = HttpBase.send(client, req("/api/status").get().build(), 1L shl 20)
            val v = (status.json() as? JsonObject)?.str("version")
            throw GatewayError(if (status.ok && v != null) "gateway-outdated" else "not-hermes")
        }
        if (providers.status == 429) throw GatewayError("rate-limited")
        if (!providers.ok) throw GatewayError("gateway-error", "Gateway HTTP ${providers.status}")
        val provider = (providers.json() as? JsonObject)?.arr("providers")?.mapNotNull { it.asObj() }
            ?.firstOrNull { it.bool("supports_password") == true }?.str("name") ?: throw GatewayError("no-password")

        val body = buildJsonObject { put("provider", provider); put("username", username); put("password", password) }
        val login = HttpBase.send(client, req("/auth/password-login").post(HttpBase.jsonBody(body)).build(), 1L shl 20)
        when {
            login.ok -> if (login.json() !is JsonObject) throw GatewayError("not-hermes")
            login.status == 401 -> throw GatewayError("bad-credentials", "That username or password isn't right.")
            login.status == 429 -> throw GatewayError("rate-limited", "Too many sign-in attempts. Try again shortly.")
            login.status == 400 && login.body.contains("Invalid Host header") -> throw GatewayError("host-rejected")
            else -> throw GatewayError("gateway-error", "Gateway HTTP ${login.status}")
        }
        verifyMe(client, url, null)
        return GatewayAccount(url = url, username = username.trim(), provider = provider, cookies = jar.snapshot())
    }

    private suspend fun verifyMe(client: okhttp3.OkHttpClient, url: String, bearer: String?) {
        val rb = Request.Builder().url(GatewayAddress.endpoint(url, "/api/auth/me")).get()
            .header("Accept", "application/json").header("Content-Type", "application/json")
        bearer?.let { rb.header("Authorization", "Bearer $it") }
        val me = HttpBase.send(client, rb.build(), 1L shl 20)
        when {
            me.ok -> if (me.json() !is JsonObject) throw GatewayError(if (me.json() == null) "not-hermes" else "gateway-error")
            (me.status == 401 || me.status == 403) -> throw GatewayError("auth-rejected", "Hermes didn't accept the sign-in.")
            else -> throw GatewayError("gateway-error", "Gateway HTTP ${me.status}")
        }
    }

    /** Launch restore: one `/api/auth/me` (renews an expired access cookie on the same request). */
    suspend fun restore(http: GatewayHttp) {
        val a = http.request("GET", "/api/auth/me", timeoutS = 7)
        if ((a.status == 401 || a.status == 403) && a.hermesWritten) throw GatewayError("session-ended", "Sign in again.")
        if (!a.ok) throw GatewayError("unavailable", "Gateway HTTP ${a.status}")
        http.jar.changed = true
        http.saveCookiesIfChanged()
    }

    // ---- Sign in with Nous: RFC 8252 native PKCE through the gateway ------------------------------------------

    class NousAttempt(
        val authorizeUrl: String,
        private val url: String,
        private val provider: String,
        private val verifier: String,
        private val state: String,
        private val relay: LoopbackRelay,
    ) {
        /** Waits for the browser redirect, then redeems the code. */
        suspend fun finish(): GatewayAccount {
            val cb = try {
                withTimeout(600_000) { relay.result.await() }
            } catch (e: TimeoutCancellationException) {
                relay.close(); throw GatewayError("timeout")
            }
            if (cb.error != null && cb.code == null) throw GatewayError("nous-failed", "Sign-in failed: ${cb.error}")
            if (cb.state == null || !MessageDigest.isEqual(cb.state.toByteArray(), state.toByteArray())) throw GatewayError("nous-failed", "Sign-in failed. Try again.")
            val code = cb.code ?: throw GatewayError("nous-failed")
            val body = buildJsonObject { put("code", code); put("code_verifier", verifier) }
            val a = HttpBase.send(
                HttpBase.plain(15),
                Request.Builder().url(GatewayAddress.endpoint(url, "/auth/native/token")).post(HttpBase.jsonBody(body))
                    .header("Accept", "application/json").header("Content-Type", "application/json").build(),
                1L shl 20,
            )
            val tokens = when {
                a.ok -> NousAnswer.parse(a, provider) ?: throw GatewayError("gateway-error", "Unexpected sign-in answer.")
                a.status in setOf(400, 401, 403) && a.hermesWritten -> {
                    val err = (a.json() as? JsonObject)?.str("error") ?: if (a.status == 403) "not_authorized" else "session_expired"
                    throw GatewayError(if (err == "not_authorized") "not-owner" else "nous-failed", if (err == "not_authorized") "This Nous account isn't allowed on this gateway." else "Sign-in failed. Try again.")
                }
                a.status in setOf(400, 401, 403) -> throw GatewayError("blocked")
                a.status == 429 -> throw GatewayError("rate-limited")
                else -> throw GatewayError("gateway-error", "Gateway HTTP ${a.status}")
            }
            verifyMe(HttpBase.plain(15), url, tokens.accessToken)
            return GatewayAccount(url = url, username = "nous:" + tokens.userId, provider = provider, nous = tokens)
        }

        fun cancel() = relay.close()
        val settled get() = relay.result.isCompleted
    }

    /** Step 1–5: status, PKCE, loopback listener, authorize URL. The caller opens [NousAttempt.authorizeUrl] in a Custom Tab. */
    suspend fun startNous(typedUrl: String): NousAttempt = withContext(Dispatchers.IO) {
        if (net.sitekings.hermeshq.demo.DemoGateway.isDemoAddress(typedUrl)) throw GatewayError("nous-unavailable")
        val url = GatewayAddress.validated(GatewayAddress.normalizeTyped(typedUrl))
        admit(url)
        val status = HttpBase.send(HttpBase.plain(15), Request.Builder().url(GatewayAddress.endpoint(url, "/api/status")).header("Accept", "application/json").build(), 1L shl 20)
        if (status.status == 429) throw GatewayError("rate-limited")
        if (status.status == 400 && status.body.contains("Invalid Host header")) throw GatewayError("host-rejected")
        val o = status.json() as? JsonObject
        if (!status.ok || o == null || !o.containsKey("auth_required")) throw GatewayError("not-hermes")
        val providers = o.arr("auth_providers")?.mapNotNull { it.asStr() } ?: emptyList()
        val flows = o.arr("auth_flows")?.mapNotNull { it.asStr() } ?: emptyList()
        val provider = when {
            "nous" in providers && "native_pkce" in flows -> "nous"
            "native_pkce" in flows -> ownLoginProvider(url)?.first ?: throw GatewayError("nous-unavailable")
            else -> throw GatewayError("nous-unavailable")
        }
        val rnd = SecureRandom()
        fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val verifier = b64(ByteArray(64).also(rnd::nextBytes))
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = b64(ByteArray(32).also(rnd::nextBytes))
        val relay = LoopbackRelay.start()
        val redirect = "http://127.0.0.1:${relay.port}/callback"
        val authorize = GatewayAddress.endpoint(url, "/auth/native/authorize").toString() + "?" + listOf(
            "provider" to provider, "code_challenge" to challenge, "code_challenge_method" to "S256",
            "redirect_uri" to redirect, "state" to state,
        ).joinToString("&") { (k, v) -> GatewayAddress.encode(k) + "=" + GatewayAddress.encode(v) }
        NousAttempt(authorize, url, provider, verifier, state, relay)
    }
}

/**
 * The loopback redirect listener (spec 01 §5.1): 127.0.0.1 only, OS port, at most 4 connections,
 * 10 s per request head, closes itself after 900 s.
 */
class LoopbackRelay private constructor(private val server: ServerSocket) {
    data class Callback(val code: String?, val error: String?, val state: String?, val iss: String? = null)

    val port: Int get() = server.localPort
    val result = CompletableDeferred<Callback>()

    fun close() {
        runCatching { server.close() }
        if (!result.isCompleted) result.completeExceptionally(GatewayError("nous-cancelled", ""))
    }

    private fun run() {
        val deadline = System.currentTimeMillis() + 900_000
        var accepted = 0
        try {
            server.soTimeout = 1000
            while (!server.isClosed && accepted < 4 && System.currentTimeMillis() < deadline && !result.isCompleted) {
                val s = try { server.accept() } catch (_: java.net.SocketTimeoutException) { continue }
                accepted++
                handle(s)
            }
        } catch (_: Exception) {
        } finally {
            runCatching { server.close() }
            if (!result.isCompleted) result.completeExceptionally(GatewayError("nous-cancelled", ""))
        }
    }

    private fun handle(s: Socket) = s.use { sock ->
        sock.soTimeout = 10_000
        val head = StringBuilder()
        val input = sock.getInputStream()
        val buf = ByteArray(1024)
        while (head.length < 8192 && !head.contains("\r\n\r\n")) {
            val n = runCatching { input.read(buf) }.getOrDefault(-1)
            if (n <= 0) break
            head.append(String(buf, 0, n, Charsets.ISO_8859_1))
        }
        val page = "<!doctype html><meta name=viewport content='width=device-width'><title>Signed in</title>" +
            "<body style='font-family:sans-serif;text-align:center;padding-top:4em'><h2>✓ Signed in</h2>" +
            "<p>Return to the app to finish connecting.</p></body>"
        val bytes = page.toByteArray(Charsets.UTF_8)
        sock.getOutputStream().apply {
            write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n" +
                "Connection: close\r\nContent-Length: ${bytes.size}\r\n\r\n").toByteArray())
            write(bytes); flush()
        }
        val line = head.lineSequence().firstOrNull() ?: return
        val parts = line.split(' ')
        if (parts.size < 2 || parts[0] != "GET") return
        val target = parts[1]
        if (!target.startsWith("/callback?")) return
        val q = target.substringAfter('?').split('&').mapNotNull {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrNull()
        }.toMap()
        if (q["code"] != null || q["error"] != null) {
            result.complete(Callback(q["code"], q["error"], q["state"], q["iss"]))
            runCatching { server.close() }
        }
    }

    companion object {
        fun start(): LoopbackRelay {
            val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
            return LoopbackRelay(server).also { r -> thread(name = "nous-relay", isDaemon = true) { r.run() } }
        }
    }
}
