package net.sitekings.hermeshq.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/** One release as the update feed (`update.json`) describes it, with [apkUrl] already resolved and checked. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val size: Long,
    val notes: String?,
    val minSdk: Int?,
)

/**
 * The self-update feed: `{"versionCode", "versionName", "apk", "sha256", "size", "notes"?, "minSdk"?}`. Parsing is strict
 * about types and values (unknown keys are ignored so the feed can grow). Feed and APK addresses must be https, or http
 * on a private LAN address (10/8, 172.16/12, 192.168/16, `.local`), and never carry a user or password.
 */
object UpdateFeed {
    class Invalid(message: String) : Exception(message)

    /** Larger than any real HQ build; a feed claiming more is wrong. */
    const val MAX_APK_BYTES = 300L * 1024 * 1024
    private val hex64 = Regex("^[0-9a-fA-F]{64}$")
    private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun parse(text: String, feedUrl: String): UpdateInfo {
        val feed = checkUrl(feedUrl)
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: throw Invalid("The update feed isn’t a JSON object.")
        val versionCode = int(root, "versionCode") ?: throw Invalid("The update feed has no versionCode.")
        if (versionCode <= 0) throw Invalid("The update feed’s versionCode must be positive.")
        val versionName = string(root, "versionName")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 }
            ?: throw Invalid("The update feed has no valid versionName.")
        val apk = string(root, "apk")?.trim()?.takeIf { it.isNotEmpty() } ?: throw Invalid("The update feed has no apk address.")
        val sha = string(root, "sha256")?.trim()?.takeIf { hex64.matches(it) }?.lowercase()
            ?: throw Invalid("The update feed’s sha256 isn’t 64 hex digits.")
        val size = long(root, "size") ?: throw Invalid("The update feed has no size.")
        if (size <= 0 || size > MAX_APK_BYTES) throw Invalid("The update feed’s size is out of range.")
        val notes = string(root, "notes")?.trim()?.takeIf { it.isNotEmpty() }?.take(4000)
        val minSdk = int(root, "minSdk")
        if (minSdk != null && minSdk !in 1..1000) throw Invalid("The update feed’s minSdk is out of range.")
        val resolved = runCatching { feed.resolve(apk) }.getOrElse { throw Invalid("The update feed’s apk address isn’t valid.") }
        val apkUrl = checkUrl(resolved.toString()).toString()
        return UpdateInfo(versionCode, versionName, apkUrl, sha, size, notes, minSdk)
    }

    /** Throws [Invalid] unless [url] is an absolute https URL, or http on a private LAN host, with no user info. */
    fun checkUrl(url: String): URI {
        val uri = runCatching { URI(url.trim()) }.getOrElse { throw Invalid("That address isn’t valid.") }
        val scheme = uri.scheme?.lowercase() ?: throw Invalid("The address needs https://.")
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: throw Invalid("The address has no host.")
        if (uri.rawUserInfo != null) throw Invalid("The address can’t include a user name or password.")
        when (scheme) {
            "https" -> Unit
            "http" -> if (!httpAllowed(host)) throw Invalid("Use https://. Plain http is allowed only on your home network.")
            else -> throw Invalid("The address needs https://.")
        }
        return uri
    }

    /** Plain http only on private IPv4 ranges (10/8, 172.16/12, 192.168/16) and `.local` names. */
    fun httpAllowed(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.endsWith(".local") && h.length > ".local".length) return true
        val m = ipv4.matchEntire(h) ?: return false
        val o = m.groupValues.drop(1).map { it.toInt() }
        if (o.any { it > 255 }) return false
        return o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168)
    }

    /** An update is offered only when it is newer than what is installed and this phone can run it. */
    fun isNewer(info: UpdateInfo, installedCode: Long, sdk: Int): Boolean =
        info.versionCode.toLong() > installedCode && (info.minSdk == null || sdk >= info.minSdk)

    /** What the UI shows for a feed address: the host only, never a path or query that might hold a token. */
    fun displayHost(url: String): String = runCatching { URI(url.trim()).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "Not Set"

    private fun prim(root: JsonObject, key: String): JsonPrimitive? = when (val v: JsonElement? = root[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> v
        else -> throw Invalid("The update feed’s $key has the wrong type.")
    }

    private fun string(root: JsonObject, key: String): String? = prim(root, key)?.let {
        if (!it.isString) throw Invalid("The update feed’s $key must be text.")
        it.content
    }

    private fun long(root: JsonObject, key: String): Long? = prim(root, key)?.let {
        if (it.isString) throw Invalid("The update feed’s $key must be a number.")
        it.content.toLongOrNull() ?: throw Invalid("The update feed’s $key must be a whole number.")
    }

    private fun int(root: JsonObject, key: String): Int? = long(root, key)?.let {
        if (it !in Int.MIN_VALUE..Int.MAX_VALUE) throw Invalid("The update feed’s $key is out of range.")
        it.toInt()
    }
}
