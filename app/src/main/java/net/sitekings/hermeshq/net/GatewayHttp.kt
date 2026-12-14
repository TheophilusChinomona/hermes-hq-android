package net.sitekings.hermeshq.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A coded gateway failure (spec 01 §10 vocabulary). */
class GatewayError(val code: String, message: String = code, val status: Int? = null, val body: String? = null) :
    Exception(message) {
    val isRejection: Boolean get() = code in setOf("auth-rejected", "no-password", "signed-out", "session-ended")

    /** Words for the person. */
    val friendly: String get() = when (code) {
        "auth-rejected", "session-ended" -> "Sign in again."
        "unreachable" -> "Gateway unreachable. Check your network or VPN."
        "timeout" -> "Your gateway is slow to answer."
        "rate-limited" -> "Your gateway is busy. Try again shortly."
        "tailscale-off" -> "Turn on Tailscale to reach this gateway."
        "insecure-url" -> "Use https for this address."
        "invalid-url" -> "That address doesn't look right."
        "not-hermes" -> "This address answered, but not as Hermes."
        "host-rejected" -> "Hermes refused this address. Use the address Hermes is set up for."
        "tls" -> "The secure connection failed."
        "gateway-outdated" -> "Update Hermes on your gateway."
        "no-password" -> "This gateway doesn't sign in with a password."
        "nous-unavailable" -> "This gateway doesn't offer Sign in with Nous."
        "nous-cancelled" -> ""
        "not-owner" -> "This Nous account isn't allowed on this gateway."
        "blocked" -> "Something between you and Hermes refused the request."
        else -> message ?: code
    }
}

fun IOException.toGatewayError(): GatewayError = when (this) {
    is SocketTimeoutException -> GatewayError("timeout")
    is UnknownHostException, is ConnectException -> GatewayError("unreachable", message ?: "unreachable")
    is SSLException -> GatewayError("tls", message ?: "tls")
    else -> if (message?.contains("CLEARTEXT", ignoreCase = true) == true) GatewayError("insecure-url")
    else GatewayError("unreachable", message ?: "unreachable")
}

/** A cookie jar seeded from (and saved back to) the account, generic over cookie names. */
class AccountCookieJar(initial: List<SavedCookie>) : CookieJar {
    private val cookies = LinkedHashMap<String, Cookie>()
    @Volatile var changed = false

    init {
        initial.forEach { s ->
            val b = Cookie.Builder().name(s.name).value(s.value).path(s.path)
            if (s.hostOnly) b.hostOnlyDomain(s.domain) else b.domain(s.domain)
            s.expiresAt?.let { b.expiresAt(it * 1000) }
            if (s.secure) b.secure()
            if (s.httpOnly) b.httpOnly()
            runCatching { b.build() }.getOrNull()?.let { cookies[keyOf(it)] = it }
        }
    }

    private fun keyOf(c: Cookie) = "${c.domain}|${c.path}|${c.name}"

    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (c in cookies) {
            val k = keyOf(c)
            val old = this.cookies[k]
            if (c.expiresAt < System.currentTimeMillis()) {
                if (this.cookies.remove(k) != null) changed = true
            } else if (old == null || old.value != c.value) {
                this.cookies[k] = c; changed = true
            } else {
                this.cookies[k] = c
            }
        }
    }

    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return cookies.values.filter { it.expiresAt > now && it.matches(url) }
    }

    @Synchronized fun snapshot(): List<SavedCookie> = cookies.values.map {
        SavedCookie(
            name = it.name, value = it.value, domain = it.domain, path = it.path,
            expiresAt = if (it.persistent) it.expiresAt / 1000 else null,
            secure = it.secure, httpOnly = it.httpOnly, hostOnly = it.hostOnly,
        )
    }

    @Synchronized fun clear() { cookies.clear(); changed = true }
}

/** Raw HTTP answer. */
class HttpAnswer(val status: Int, val body: String, val headers: okhttp3.Headers) {
    val ok get() = status in 200..299
    fun json(): JsonElement? = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull()

    /** A refusal Hermes itself wrote: JSON object with a string `error` or any `detail`, and no `cloudflare_error`. */
    val hermesWritten: Boolean get() {
        val o = json() as? JsonObject ?: return false
        return o["cloudflare_error"] == null && (o.str("error") != null || o["detail"] != null)
    }
}

private val JSON_TYPE = "application/json".toMediaType()

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

/** One OkHttp base shared by the whole app: no redirects, no cache (spec 01 §9). */
object HttpBase {
    val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /** A cookieless client for probes and sign-in calls. */
    fun plain(timeoutS: Long = 15): OkHttpClient = client.newBuilder()
        .callTimeout(timeoutS, TimeUnit.SECONDS)
        .build()

    suspend fun send(client: OkHttpClient, request: Request, maxBytes: Long = 32L shl 20): HttpAnswer = withContext(Dispatchers.IO) {
        val response = try { client.newCall(request).await() } catch (e: IOException) { throw e.toGatewayError() }
        response.use { r ->
            val len = r.body?.contentLength() ?: -1
            if (len > maxBytes) throw GatewayError("response-too-large")
            val source = r.body?.source()
            val body = if (source == null) "" else {
                source.request(maxBytes + 1)
                if (source.buffer.size > maxBytes) throw GatewayError("response-too-large")
                source.buffer.readUtf8()
            }
            HttpAnswer(r.code, body, r.headers)
        }
    }

    fun jsonBody(o: JsonElement) = o.toString().toRequestBody(JSON_TYPE)
    val emptyJson get() = "{}".toRequestBody(JSON_TYPE)
}

/**
 * The signed-in account's REST client (spec 01 §8–9): cookie jar for password accounts, bearer for Nous;
 * a Hermes-written 401 renews once and retries once.
 */
class GatewayHttp internal constructor(
    account: GatewayAccount,
    private val onAccountChanged: (GatewayAccount) -> Unit,
    private val onRejected: (GatewayAccount) -> Unit,
    /** The demo account's in-process gateway, also injectable for deterministic offline tests. */
    private val demo: net.sitekings.hermeshq.demo.DemoGateway?,
) {
    constructor(account: GatewayAccount, onAccountChanged: (GatewayAccount) -> Unit, onRejected: (GatewayAccount) -> Unit) :
        this(account, onAccountChanged, onRejected, if (account.isDemo) net.sitekings.hermeshq.demo.DemoGateway() else null)

    @Volatile var account: GatewayAccount = account
        private set
    val jar = AccountCookieJar(account.cookies)

    val isDemo: Boolean get() = demo != null
    val client: OkHttpClient = HttpBase.client.newBuilder().cookieJar(if (account.isNous) CookieJar.NO_COOKIES else jar)
        .apply { demo?.let { addInterceptor(it.interceptor) } }.build()
    /** Where the `/api/ws` JSON-RPC socket is dialled: the shared client, or the demo gateway's in-process socket. */
    val sockets: okhttp3.WebSocket.Factory = demo?.sockets ?: client
    private val refreshLock = Mutex()
    @Volatile var rejected = false
        private set

    val baseUrl: String get() = account.url

    fun url(path: String, query: List<Pair<String, String>> = emptyList()): HttpUrl = GatewayAddress.endpoint(baseUrl, path, query)

    private fun admit() {
        if (GatewayAddress.isTailnetOnly(baseUrl) && !GatewayAddress.tailscaleUp()) throw GatewayError("tailscale-off")
        if (rejected) throw GatewayError("auth-rejected", "Authentication expired or rejected. Sign in again.")
    }

    private fun decorate(b: Request.Builder): Request.Builder {
        b.header("Content-Type", "application/json")
        account.nous?.let { b.header("Authorization", "Bearer ${it.accessToken}") }
        return b
    }

    /** Sends an authenticated request. Returns the raw answer for any status the caller wants to handle. */
    suspend fun request(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonElement? = null,
        timeoutS: Long = 30,
    ): HttpAnswer {
        admit()
        renewIfDue()
        val c = client.newBuilder().callTimeout(timeoutS.coerceIn(1, 120), TimeUnit.SECONDS).build()
        fun build(): Request {
            val rb = Request.Builder().url(url(path, query))
            val rbody = when {
                body != null -> HttpBase.jsonBody(body)
                method == "GET" || method == "HEAD" -> null
                else -> HttpBase.emptyJson
            }
            rb.method(method, rbody)
            return decorate(rb).build()
        }
        val maxBytes = if (path.startsWith("/api/auth/") || path.startsWith("/auth/")) 1L shl 20 else 32L shl 20
        val started = System.nanoTime()
        var answer = HttpBase.send(c, build(), maxBytes)
        if (answer.status == 401 && path.startsWith("/api/") && answer.hermesWritten) {
            renewAfter401()
            answer = HttpBase.send(c, build(), maxBytes)
            if ((answer.status == 401 || answer.status == 403) && answer.hermesWritten) reject()
        }
        // [perf-log] Detailed Logging: the route (ids tagged, no query), its status and time; never a body. The log's
        // own uploads aren't logged (each would log the next).
        if (path != net.sitekings.hermeshq.diagnostics.LogUploader.ROUTE) {
            val status = answer.status
            net.sitekings.hermeshq.diagnostics.AppLog.trace("net") {
                "$method ${net.sitekings.hermeshq.diagnostics.AppLog.path(path)} → $status in ${(System.nanoTime() - started) / 1_000_000} ms"
            }
        }
        return settle(answer)
    }

    private suspend fun renewAfter401() {
        val before = account.nous?.accessToken
        refresh()
        if (account.nous != null && account.nous?.accessToken == before) throw GatewayError("unavailable", "Couldn't renew the sign-in.")
    }

    private fun settle(answer: HttpAnswer): HttpAnswer {
        saveCookiesIfChanged()
        if (answer.status == 400 && answer.body.contains("Invalid Host header")) throw GatewayError("host-rejected")
        if (answer.status == 429) throw GatewayError("rate-limited")
        return answer
    }

    /** A client for transfers: 60 s idle read/write, no overall deadline (spec 1x-attachments §3.3). */
    private fun transferClient(): OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()

    /**
     * POSTs a body already built on disk (a multipart upload, spec 1x-attachments §3.3) with this account's auth.
     * The file is streamed, never held in memory; a Hermes-written 401 renews once and re-sends the same file.
     */
    suspend fun upload(
        path: String,
        query: List<Pair<String, String>>,
        contentType: String,
        bodyFile: File,
        progress: ((sent: Long, total: Long) -> Unit)? = null,
    ): HttpAnswer {
        admit()
        renewIfDue()
        val c = transferClient()
        fun build(): Request {
            val body = FileBody(bodyFile, contentType.toMediaType(), progress)
            return decorate(Request.Builder().url(url(path, query)).post(body)).header("Content-Type", contentType).build()
        }
        var answer = HttpBase.send(c, build(), 1L shl 20)
        if (answer.status == 401 && path.startsWith("/api/") && answer.hermesWritten) {
            renewAfter401()
            answer = HttpBase.send(c, build(), 1L shl 20)
            if ((answer.status == 401 || answer.status == 403) && answer.hermesWritten) reject()
        }
        return settle(answer)
    }

    /**
     * GETs into [to] (never into memory). Past [ceiling] bytes → `response-too-large` and nothing is left behind.
     * A non-2xx answer comes back with its (small) body and no file. [method] and [body] default to a plain GET;
     * a POST download (a profile export) sends its JSON [body].
     */
    suspend fun download(
        path: String, query: List<Pair<String, String>>, to: File, ceiling: Long,
        method: String = "GET", body: JsonElement? = null,
    ): HttpAnswer {
        admit()
        renewIfDue()
        val c = transferClient()
        fun build(): Request = decorate(Request.Builder().url(url(path, query)).method(
            method, if (method == "GET" || method == "HEAD") null else (body?.let(HttpBase::jsonBody) ?: HttpBase.emptyJson),
        )).build()
        var answer = fetchTo(c, build(), to, ceiling)
        if (answer.status == 401 && path.startsWith("/api/") && answer.hermesWritten) {
            renewAfter401()
            answer = fetchTo(c, build(), to, ceiling)
            if ((answer.status == 401 || answer.status == 403) && answer.hermesWritten) reject()
        }
        return settle(answer)
    }

    private suspend fun fetchTo(c: OkHttpClient, request: Request, to: File, ceiling: Long): HttpAnswer = withContext(Dispatchers.IO) {
        val response = try { c.newCall(request).await() } catch (e: IOException) { throw e.toGatewayError() }
        response.use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) {
                val source = body?.source()
                val text = if (source == null) "" else { source.request(64L shl 10); source.buffer.readUtf8(minOf(source.buffer.size, 64L shl 10)) }
                return@withContext HttpAnswer(r.code, text, r.headers)
            }
            if (body.contentLength() > ceiling) throw GatewayError("response-too-large")
            val partial = File(to.parentFile, to.name + ".part")
            to.parentFile?.mkdirs()
            try {
                var count = 0L
                partial.outputStream().use { out ->
                    val input = body.byteStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        count += n
                        if (count > ceiling) throw GatewayError("response-too-large")
                        out.write(buf, 0, n)
                    }
                }
                if (!partial.renameTo(to)) throw GatewayError("unavailable", "Couldn't save the download.")
            } catch (e: IOException) {
                partial.delete(); throw e.toGatewayError()
            } catch (e: Exception) {
                partial.delete(); throw e
            }
            HttpAnswer(r.code, "", r.headers)
        }
    }

    /** JSON GET/POST that throws on non-2xx. */
    suspend fun json(method: String, path: String, query: List<Pair<String, String>> = emptyList(), body: JsonElement? = null, timeoutS: Long = 30): JsonElement {
        val a = request(method, path, query, body, timeoutS)
        if (!a.ok) {
            val detail = (a.json() as? JsonObject)?.let { it.str("detail") ?: it.str("error") }
            throw GatewayError("http-${a.status}", "Gateway HTTP ${a.status}" + (detail?.let { ": ${it.take(240)}" } ?: ""), a.status, a.body)
        }
        return a.json() ?: throw GatewayError("not-hermes")
    }

    /** `POST /api/auth/ws-ticket` (spec 01 §9). A 401 renews once, then the session ends. */
    suspend fun wsTicket(timeoutS: Long = 8): String {
        val a = request("POST", "/api/auth/ws-ticket", body = JsonObject(emptyMap()), timeoutS = timeoutS)
        when {
            a.ok -> return (a.json() as? JsonObject)?.str("ticket")?.takeIf { it.isNotEmpty() } ?: throw GatewayError("not-hermes")
            (a.status == 401 || a.status == 403) && a.hermesWritten -> { reject(); throw GatewayError("auth-rejected") }
            a.status == 404 || a.status == 405 -> throw GatewayError("gateway-outdated")
            a.status in 500..599 -> throw GatewayError("unavailable", "Hermes isn't answering right now.")
            else -> throw GatewayError("blocked", "Gateway HTTP ${a.status}")
        }
    }

    fun saveCookiesIfChanged() {
        if (account.isNous || !jar.changed || rejected) return
        jar.changed = false
        account = account.copy(cookies = jar.snapshot())
        onAccountChanged(account)
    }

    private fun reject() {
        rejected = true
        account = account.copy(cookies = emptyList(), nous = null, rejected = true)
        onAccountChanged(account)
        onRejected(account)
        throw GatewayError("auth-rejected", "Authentication expired or rejected. Sign in again.")
    }

    // ---- Renewal -------------------------------------------------------------------------------------------

    private suspend fun renewIfDue() {
        val n = account.nous ?: return
        val now = System.currentTimeMillis() / 1000
        val obtained = n.obtainedAt
        val due = if (n.expiresAt <= 0) false
        else if (obtained == null) n.expiresAt - now < 60
        else {
            val lifetime = n.expiresAt - obtained
            lifetime > 0 && now >= obtained + maxOf(lifetime - 60, lifetime / 2)
        }
        if (due) runCatching { refresh() }.onFailure { e ->
            if (e is GatewayError && e.isRejection) throw e
            if (n.expiresAt > 0 && now > n.expiresAt + 5) throw e
        }
    }

    /**
     * Single flight per client. Password: re-ask `/api/auth/me`. Nous: rotate the pair and persist before use; single
     * flight per account across clients too ([all-gateways] a parked gateway's news read and the gateway in use may each
     * hold a client for one account), and a pair another client already rotated is taken instead of spending the old one.
     */
    suspend fun refresh() {
        val startedWith = account
        refreshLock.withLock {
            if (account !== startedWith) return // another caller already renewed
            refreshesRun++
            val n = account.nous
            val began = System.nanoTime()
            val what = if (n == null) "cookie" else "nous"
            var how = "renewed"
            var ok = false
            try {
                if (n == null) refreshCookies()
                else NousRenewals.lock(account.key).withLock {
                    val newer = NousRenewals.newer(account.key, n)
                    if (newer != null) {
                        how = "took the pair another client renewed"
                        account = account.copy(nous = newer)
                        onAccountChanged(account)
                    } else refreshNous(n)
                }
                ok = true
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    net.sitekings.hermeshq.diagnostics.AppLog.note("net", net.sitekings.hermeshq.diagnostics.PerfEvents.authRefresh(what,
                        net.sitekings.hermeshq.diagnostics.PerfEvents.ms(began), failure = (e as? GatewayError)?.code ?: e.javaClass.simpleName))
                }
                throw e
            } finally {
                if (ok && !rejected) net.sitekings.hermeshq.diagnostics.AppLog.trace("net") {
                    net.sitekings.hermeshq.diagnostics.PerfEvents.authRefresh(what, net.sitekings.hermeshq.diagnostics.PerfEvents.ms(began), how = how)
                }
            }
        }
    }

    /** [perf-returns] Credential refreshes this client has run (a dial's ticket says when it waited for one). */
    @Volatile var refreshesRun = 0
        private set

    private suspend fun refreshCookies() {
        val rb = Request.Builder().url(url("/api/auth/me")).get().header("Accept", "application/json")
        val a = HttpBase.send(client, rb.build(), 1L shl 20)
        when {
            a.ok -> { jar.changed = true; saveCookiesIfChanged() }
            (a.status == 401 || a.status == 403) && a.hermesWritten -> reject()
            else -> throw GatewayError("unavailable", "Gateway HTTP ${a.status}")
        }
    }

    private suspend fun refreshNous(n: NousTokens) {
        val body = buildJsonObject {
            put("refresh_token", n.refreshToken)
            put("provider", n.provider ?: "nous")
        }
        var attempt = 0
        while (true) {
            val rb = Request.Builder().url(url("/auth/native/refresh")).post(HttpBase.jsonBody(body))
                .header("Accept", "application/json").header("Content-Type", "application/json")
            val a = HttpBase.send(HttpBase.plain(30), rb.build(), 1L shl 20)
            // A proxy or upstream hiccup (502/503/504) is not an ended session: wait and send the same pair again
            // (iOS RetryLater). Hermes didn't take the refresh token, so resending it is no replay.
            if (a.status in setOf(502, 503, 504) && !a.hermesWritten && attempt < 3) {
                attempt++
                kotlinx.coroutines.delay(2000L shl (attempt - 1))
                continue
            }
            if (a.status == 503 && (a.json() as? JsonObject)?.str("error") == "refresh_pending" && attempt < 4) {
                attempt++
                val wait = a.headers["Retry-After"]?.toLongOrNull()?.coerceIn(1, 10) ?: 2
                kotlinx.coroutines.delay(wait * 1000)
                continue
            }
            when {
                a.ok -> {
                    val next = NousAnswer.parse(a, n.provider ?: "nous") ?: throw GatewayError("unavailable", "Unexpected renewal answer")
                    if (next.userId != n.userId) throw GatewayError("unavailable", "Renewal answered for another account")
                    val rotated = next.copy(refreshToken = next.refreshToken.ifEmpty { n.refreshToken })
                    account = account.copy(nous = rotated)
                    NousRenewals.rotated(account.key, n, rotated)
                    onAccountChanged(account) // persisted before the retried request goes out
                }
                a.status in setOf(400, 401, 403) && a.hermesWritten -> reject()
                a.status == 429 -> throw GatewayError("rate-limited")
                else -> throw GatewayError("unavailable", "Your gateway didn't answer just now (HTTP ${a.status}). You're still signed in.")
            }
            return
        }
    }
}

/**
 * [all-gateways] The newest Nous pair this app run rotated, per account key (memory only, never logged), so a second
 * client for the same account adopts it instead of replaying a spent refresh token.
 */
internal object NousRenewals {
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    /** key → (spent refresh token → the pair that replaced it), the last few rotations. */
    private val chains = java.util.concurrent.ConcurrentHashMap<String, LinkedHashMap<String, NousTokens>>()

    fun lock(key: String): Mutex = locks.getOrPut(key) { Mutex() }

    fun rotated(key: String, from: NousTokens, to: NousTokens) {
        val chain = chains.getOrPut(key) { LinkedHashMap() }
        synchronized(chain) {
            chain[from.refreshToken] = to
            while (chain.size > 8) chain.remove(chain.keys.first())
        }
    }

    /** The newest pair that replaced [held] (same Nous user), when another client already spent [held]'s refresh token. */
    fun newer(key: String, held: NousTokens): NousTokens? {
        val chain = chains[key] ?: return null
        synchronized(chain) {
            var next = chain[held.refreshToken] ?: return null
            var steps = 0
            while (steps++ < 8) next = chain[next.refreshToken] ?: break
            return next.takeIf { it.userId == held.userId && it.refreshToken != held.refreshToken }
        }
    }
}

/** A file streamed as a request body in 64 KiB reads, reporting progress. */
private class FileBody(
    private val file: File,
    private val type: okhttp3.MediaType,
    private val progress: ((Long, Long) -> Unit)?,
) : okhttp3.RequestBody() {
    override fun contentType() = type
    override fun contentLength() = file.length()
    override fun writeTo(sink: okio.BufferedSink) {
        val total = file.length()
        var sent = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                sink.write(buf, 0, n)
                sent += n
                progress?.invoke(sent, total)
            }
        }
    }
}

/** Parses a `/auth/native/token` or `/refresh` 200 (spec 01 §5 step 9). */
object NousAnswer {
    fun parse(a: HttpAnswer, provider: String): NousTokens? {
        val o = a.json() as? JsonObject ?: return null
        val access = o.str("access_token")?.takeIf { it.isNotEmpty() } ?: return null
        val user = o.str("user_id")?.takeIf { it.isNotEmpty() } ?: return null
        if ((o.str("provider") ?: provider) != provider) return null
        val refresh = o.str("refresh_token") ?: ""
        if (provider == "nous" && refresh.isEmpty()) return null
        val exp = o.double("expires_at")?.takeIf { it in 0.0..1e12 }?.toLong() ?: 0L
        return NousTokens(access, refresh, exp, user, System.currentTimeMillis() / 1000, provider.takeIf { it != "nous" })
    }
}
