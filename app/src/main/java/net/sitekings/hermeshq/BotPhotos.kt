package net.sitekings.hermeshq

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.io.File
import java.security.MessageDigest

/**
 * Photo heads (upstream docs/spec/3x-photoheads.md, HermesKit/Store/BotPhotoStore.swift, App/Heads/BotFaces.swift): a
 * bot can wear a photo (its profile's avatar asset) instead of its drawn head. The avatar is fetched with
 * `profiles.get_asset {name, asset:"avatar"}` when the roster says `has_avatar`, and classified: a 288 × 288 PNG is a
 * saved head's mirror and a 160 × 160 PNG desktop Hermes's backfill (both: the head wins); any other picture that decodes
 * is a photo, drawn as an app-icon tile (corner 22.37 %). Kept on the device downsampled to 256 px, with a verdict per bot.
 */
object BotPhotoRules {
    enum class Verdict { NONE, MIRROR, BACKFILL, PHOTO, UNREADABLE }

    /** The app-icon tile's corner, as a share of its side. */
    const val CORNER_SHARE = 0.2237f
    const val EDGE = 256

    /** PNG width × height from its IHDR, or null when the bytes are not a PNG. */
    fun pngSize(bytes: ByteArray): Pair<Int, Int>? {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        if (bytes.size < 24 || !bytes.copyOfRange(0, 8).contentEquals(sig)) return null
        if (String(bytes, 12, 4, Charsets.US_ASCII) != "IHDR") return null
        fun int(at: Int) = ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }

    /** The bytes of a `data:…;base64,` URL, or null. */
    fun dataBytes(dataUrl: String?): ByteArray? {
        val url = dataUrl?.trim() ?: return null
        val comma = url.indexOf(',')
        if (!url.startsWith("data:") || comma < 0 || !url.substring(0, comma).endsWith(";base64")) return null
        return runCatching { Base64.decode(url.substring(comma + 1), Base64.DEFAULT) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** §4.1 in order: nothing → none; a 288 PNG → mirror; a 160 PNG → backfill; decodable → photo; else unreadable. */
    fun classify(found: Boolean, bytes: ByteArray?, decodes: (ByteArray) -> Boolean): Verdict {
        if (!found || bytes == null || bytes.isEmpty()) return Verdict.NONE
        pngSize(bytes)?.let { (w, h) ->
            if (w == 288 && h == 288) return Verdict.MIRROR
            if (w == 160 && h == 160) return Verdict.BACKFILL
        }
        return if (decodes(bytes)) Verdict.PHOTO else Verdict.UNREADABLE
    }

    fun sha16(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
}

/** The decoded photos every face asks for, by profile (the signed-in gateway's). Read by [net.sitekings.hermeshq.ui.HeadView]. */
object BotFaces {
    private val _photos = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val photos: StateFlow<Map<String, ImageBitmap>> = _photos
    internal fun set(map: Map<String, ImageBitmap>) { _photos.value = map }
    internal fun put(profile: String, image: ImageBitmap?) {
        _photos.value = if (image == null) _photos.value - profile else _photos.value + (profile to image)
    }
}

/**
 * The signed-in gateway's avatars: verdicts kept in `files/botphotos-<account>/index.json` and photos as 256 px PNGs beside
 * it. Fetches go one at a time, 250 ms apart: on a bot's first sight with `has_avatar`, when its saved look changed
 * (another device may have saved a photo or a head), and after a failure on a 30 s / 2 min / 10 min ladder.
 */
class BotPhotoStore(private val context: Context, private val scope: CoroutineScope) {
    private data class Entry(val verdict: BotPhotoRules.Verdict, val signature: String, val fingerprint: String? = null)

    private var account: String? = null
    private val index = HashMap<String, Entry>()
    /** A kept photo that one answer said is gone: the next agreeing answer removes it (Hermes can say false by mistake). */
    private val doubted = HashSet<String>()
    private val retryAt = HashMap<String, Long>()
    private val failures = HashMap<String, Int>()
    private var queue: Job? = null
    private var pending: List<Bot> = emptyList()

    private fun dir(): File = File(context.filesDir, "botphotos-${account?.let { net.sitekings.hermeshq.gateways.AccountScope.id(it) }}")
    private fun file(profile: String) = File(dir(), BotPhotoRules.sha16(profile.toByteArray()) + ".png")

    /** A gateway account is in use (null: none): its kept verdicts and photos are loaded. */
    fun use(accountKey: String?) {
        if (accountKey == account) return
        account = accountKey
        index.clear(); doubted.clear(); retryAt.clear(); failures.clear()
        queue?.cancel(); queue = null
        BotFaces.set(emptyMap())
        if (accountKey == null) return
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val o = runCatching { HermesJson.parseToJsonElement(File(dir(), "index.json").readText()).asObj() }.getOrNull()
                val entries = o?.mapNotNull { (p, v) ->
                    val e = v.asObj() ?: return@mapNotNull null
                    val verdict = runCatching { BotPhotoRules.Verdict.valueOf(e.str("verdict") ?: "") }.getOrNull() ?: return@mapNotNull null
                    p to Entry(verdict, e.str("signature") ?: "", e.str("fingerprint"))
                }?.toMap() ?: emptyMap()
                val images = entries.filterValues { it.verdict == BotPhotoRules.Verdict.PHOTO }.mapNotNull { (p, _) ->
                    runCatching { BitmapFactory.decodeFile(file(p).path)?.asImageBitmap() }.getOrNull()?.let { p to it }
                }.toMap()
                entries to images
            }
            if (account != accountKey) return@launch
            index.putAll(loaded.first)
            BotFaces.set(loaded.second)
            if (pending.isNotEmpty()) rowsArrived(pending, connection)
        }
    }

    private var connection: GatewayConnection? = null

    /** A roster arrived: fetch what it says changed (§4.3). */
    fun rowsArrived(bots: List<Bot>, conn: GatewayConnection?) {
        connection = conn
        pending = bots
        if (account == null || conn == null) return
        val now = System.currentTimeMillis()
        val due = ArrayList<Bot>()
        for (bot in bots) {
            val have = index[bot.profile]
            val sig = signature(bot)
            if (!bot.hasAvatar) {
                if (have?.verdict == BotPhotoRules.Verdict.PHOTO) {
                    if (doubted.add(bot.profile)) continue
                    forget(bot.profile, sig)
                } else if (have == null || have.verdict != BotPhotoRules.Verdict.NONE) {
                    index[bot.profile] = Entry(BotPhotoRules.Verdict.NONE, sig); saveIndex()
                }
                continue
            }
            doubted.remove(bot.profile)
            if ((retryAt[bot.profile] ?: 0L) > now) continue
            if (have == null || have.signature != sig || have.verdict == BotPhotoRules.Verdict.NONE) due += bot
        }
        if (due.isEmpty() || queue?.isActive == true) return
        queue = scope.launch {
            for (bot in due) {
                if (account == null) return@launch
                fetch(bot, conn)
                delay(250)
            }
        }
    }

    /** The bot's saved look (its head record and Hermes Bots record): a change may mean a new picture. */
    private fun signature(bot: Bot): String = (bot.headRecord?.toString() ?: "") + "|" + bot.meta.toString().hashCode()

    private suspend fun fetch(bot: Bot, conn: GatewayConnection) {
        val profile = bot.profile
        val sig = signature(bot)
        val answer = try {
            conn.call("profiles.get_asset", buildJsonObject { put("name", profile); put("asset", "avatar") }, 30_000).asObj()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            // Silent: the verdict stays; asked again after 30 s, then 2 min, then 10 min.
            val n = (failures[profile] ?: 0) + 1
            failures[profile] = n
            retryAt[profile] = System.currentTimeMillis() + when (n) { 1 -> 30_000L; 2 -> 120_000L; else -> 600_000L }
            return
        }
        failures.remove(profile); retryAt.remove(profile)
        val bytes = BotPhotoRules.dataBytes(answer?.str("data"))
        var decoded: Bitmap? = null
        val verdict = withContext(Dispatchers.Default) {
            BotPhotoRules.classify(answer?.bool("found") == true, bytes) { b ->
                decoded = runCatching { BitmapFactory.decodeByteArray(b, 0, b.size) }.getOrNull()?.takeIf { it.width >= 1 && it.height >= 1 }
                decoded != null
            }
        }
        val had = index[profile]
        if (verdict != BotPhotoRules.Verdict.PHOTO && had?.verdict == BotPhotoRules.Verdict.PHOTO && doubted.add(profile)) return
        doubted.remove(profile)
        if (verdict != BotPhotoRules.Verdict.PHOTO) { forget(profile, sig, verdict); return }
        val pic = decoded ?: return
        val small = withContext(Dispatchers.Default) { shrink(pic) }
        index[profile] = Entry(verdict, sig, bytes?.let(BotPhotoRules::sha16))
        BotFaces.put(profile, small.asImageBitmap())
        withContext(Dispatchers.IO) {
            runCatching { dir().mkdirs(); file(profile).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        saveIndex()
    }

    private fun forget(profile: String, sig: String, verdict: BotPhotoRules.Verdict = BotPhotoRules.Verdict.NONE) {
        index[profile] = Entry(verdict, sig)
        BotFaces.put(profile, null)
        scope.launch(Dispatchers.IO) { runCatching { file(profile).delete() } }
        saveIndex()
    }

    /** At most 256 px on the long side. */
    private fun shrink(b: Bitmap): Bitmap {
        val long = maxOf(b.width, b.height)
        if (long <= BotPhotoRules.EDGE) return b
        val k = BotPhotoRules.EDGE.toFloat() / long
        return Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true)
    }

    private fun saveIndex() {
        val snapshot = JsonObject(index.mapValues { (_, e) ->
            buildJsonObject { put("verdict", e.verdict.name); put("signature", e.signature); e.fingerprint?.let { put("fingerprint", it) } }
        })
        val target = File(dir(), "index.json")
        scope.launch(Dispatchers.IO) {
            runCatching {
                dir().mkdirs()
                val tmp = File(dir(), "index.json.tmp")
                tmp.writeText(snapshot.toString())
                tmp.renameTo(target)
            }
        }
    }

    /** Sign-out or gateway removal: the account's photos go. */
    fun purge(accountKey: String) {
        val folder = File(context.filesDir, "botphotos-${net.sitekings.hermeshq.gateways.AccountScope.id(accountKey)}")
        scope.launch(Dispatchers.IO) { runCatching { folder.deleteRecursively() } }
        if (accountKey == account) use(null)
    }

}
