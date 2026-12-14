package net.sitekings.hermeshq.sync

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import net.sitekings.hermeshq.net.HermesJson
import kotlin.math.roundToLong

// [sync] Which settings follow the owner from device to device (upstream `SyncedSettingKeys`), and how each is kept on
// this phone. The synced documents use the iPhone's keys and value types, so an iPhone, a Mac and this phone read the
// same document: a key here is the iPhone's, and [SyncedSettings.global] says which of this phone's preferences holds it
// and how its value turns into the iPhone's (a JSON string here is the iPhone's Data, or its dictionary).
//
// What stays on each phone, as on iOS: its UI Scale, density and tab order, backgrounds (pictures are files here),
// notification and haptics choices, and every sign-in (never in these preferences; a key that even sounds like a
// credential is refused).

/** How one of this phone's stored values becomes the documents' tagged value, and back. */
sealed class SyncedCodec {
    /** The tagged value for the stored [raw] (from `SharedPreferences.getAll`), or null when nothing usable is stored. */
    abstract fun read(raw: Any?): JsonElement?
    /** Stores [value] under [key]; false when it isn't one this setting can hold (nothing is written). */
    abstract fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean

    data object Bool : SyncedCodec() {
        override fun read(raw: Any?) = (raw as? Boolean)?.let(SyncedValue::bool)
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            e.putBoolean(key, SyncedValue.boolOf(value) ?: return false); return true
        }
    }

    data object Whole : SyncedCodec() {
        override fun read(raw: Any?) = when (raw) { is Int -> SyncedValue.number(raw.toDouble()); is Long -> SyncedValue.number(raw.toDouble()); else -> null }
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            val n = SyncedValue.numberOf(value) ?: return false
            e.putInt(key, n.roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()); return true
        }
    }

    data object Fraction : SyncedCodec() {
        override fun read(raw: Any?) = when (raw) { is Float -> SyncedValue.number(raw.toDouble()); is Double -> SyncedValue.number(raw); else -> null }
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            e.putFloat(key, (SyncedValue.numberOf(value) ?: return false).toFloat()); return true
        }
    }

    /** A string; [theirs] renames this phone's values to the iPhone's where the two differ ("phone" ↔ "iphone"). */
    data class Text(val theirs: Map<String, String> = emptyMap()) : SyncedCodec() {
        override fun read(raw: Any?) = (raw as? String)?.let { SyncedValue.string(theirs[it] ?: it) }
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            val v = SyncedValue.stringOf(value) ?: return false
            e.putString(key, theirs.entries.firstOrNull { it.value == v }?.key ?: v); return true
        }
    }

    /** JSON text here, the iPhone's Data (JSON bytes) there; the bytes are kept as they came. */
    data object JsonData : SyncedCodec() {
        override fun read(raw: Any?) = (raw as? String)?.let { SyncedValue.data(it.toByteArray(Charsets.UTF_8)) }
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            val text = SyncedValue.dataOf(value)?.toString(Charsets.UTF_8) ?: return false
            if (runCatching { HermesJson.parseToJsonElement(text) }.isFailure) return false
            e.putString(key, text); return true
        }
    }

    /** JSON text here, the iPhone's dictionary or list there. */
    data object JsonTree : SyncedCodec() {
        override fun read(raw: Any?) = (raw as? String)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }?.let(SyncedValue::tree)
        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            val plain = SyncedValue.plain(value) ?: return false
            if (plain !is JsonObject && plain !is JsonArray) return false
            e.putString(key, plain.toString()); return true
        }
    }

    /**
     * ⋯ › Prompts: this phone's list (`{id, title, text, updated: ms}`) as the iPhone's Data (`[SavedPrompt]`: upper-case
     * UUIDs, `updated` in seconds since 2001). The bytes last taken from another device are kept beside the list
     * ([WIRE]), so a list taken and not changed here reads back as the same bytes (no write just to reformat it).
     */
    data object Prompts : SyncedCodec() {
        const val WIRE = "hq.prompts.library.wire"
        private const val SINCE_2001 = 978_307_200.0

        override fun read(raw: Any?): JsonElement? = (raw as? String)?.let { SyncedValue.data(toTheirs(it).toByteArray(Charsets.UTF_8)) }

        /** As [read], but the bytes kept from the last take while the list is still the one they made. */
        fun read(raw: Any?, wire: Any?): JsonElement? {
            val text = raw as? String ?: return null
            (wire as? String)?.let { kept ->
                val at = kept.indexOf('\n')
                if (at > 0 && kept.substring(at + 1) == text) return JsonObject(mapOf("d" to JsonPrimitive(kept.substring(0, at))))
            }
            return read(text)
        }

        override fun write(e: SharedPreferences.Editor, key: String, value: JsonElement): Boolean {
            val bytes = SyncedValue.dataOf(value) ?: return false
            val ours = toOurs(bytes.toString(Charsets.UTF_8)) ?: return false
            e.putString(key, ours)
            e.putString(WIRE, java.util.Base64.getEncoder().encodeToString(bytes) + "\n" + ours)
            return true
        }

        fun toTheirs(ours: String): String {
            val rows = runCatching { HermesJson.parseToJsonElement(ours) }.getOrNull() as? JsonArray ?: return "[]"
            return JsonArray(rows.mapNotNull { r ->
                val o = r as? JsonObject ?: return@mapNotNull null
                val text = (o["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val ms = (o["updated"] as? JsonPrimitive)?.longOrNull ?: 0L
                JsonObject(mapOf(
                    "id" to JsonPrimitive(id.uppercase()), "title" to JsonPrimitive((o["title"] as? JsonPrimitive)?.contentOrNull ?: ""),
                    "text" to JsonPrimitive(text), "updated" to SyncedValue.num(ms / 1000.0 - SINCE_2001),
                ))
            }).toString()
        }

        fun toOurs(theirs: String): String? {
            val rows = runCatching { HermesJson.parseToJsonElement(theirs) }.getOrNull() as? JsonArray ?: return null
            return JsonArray(rows.mapNotNull { r ->
                val o = r as? JsonObject ?: return@mapNotNull null
                val text = (o["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val seconds = (o["updated"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                JsonObject(mapOf(
                    "id" to JsonPrimitive(id.lowercase()), "title" to JsonPrimitive((o["title"] as? JsonPrimitive)?.contentOrNull ?: ""),
                    "text" to JsonPrimitive(text), "updated" to JsonPrimitive(((seconds + SINCE_2001) * 1000).roundToLong()),
                ))
            }).toString()
        }
    }
}

/** A synced setting: the documents' (iPhone's) key, and where this phone keeps it. */
data class SyncedSetting(val wire: String, val file: String, val key: String, val codec: SyncedCodec)

/** Settings kept per gateway account: every key in [file] starting with [prefix] and naming the account. */
data class SyncedAccountSetting(val prefix: String, val file: String, val codec: SyncedCodec)

object SyncedSettings {
    const val APP = "hq_app_prefs"
    const val CHAT_LOOK = "hq_chat_look"
    const val VOICE = "hq_voice_prefs"
    const val MODELS = "model_prefs"
    const val TILE_MODELS = "tile_models"
    const val MORE = "more"
    const val PROMPTS = "hq_prompts"

    const val ACCOUNT_TOKEN = "{account}"

    private fun s(wire: String, file: String, key: String = wire, codec: SyncedCodec) = SyncedSetting(wire, file, key, codec)

    /** The "settings" document's switches and choices this phone has (the iPhone's others it has no row for). */
    val global: List<SyncedSetting> = listOf(
        // Appearance and Theme
        s("hqn.appearance", APP, "hq.appearance", SyncedCodec.Text()),
        s("hqn.theme.skin", APP, "hq.theme.skin", SyncedCodec.Text()),
        s("hqn.theme.bubbleCorners", CHAT_LOOK, codec = SyncedCodec.Whole),
        s("hqn.theme.bubbleStyle", CHAT_LOOK, codec = SyncedCodec.Text()),
        s("hqn.theme.messageColour", CHAT_LOOK, codec = SyncedCodec.Text()),
        s("hqn.theme.plainReplies", CHAT_LOOK, codec = SyncedCodec.Bool),
        s("hqn.workingRing", APP, "hq.workingRing", SyncedCodec.Bool),
        s("hqn.head.style", APP, "hq.head.style", SyncedCodec.JsonData),
        // Chat
        s("hqn.inAppTips", APP, "hq.inAppTips", SyncedCodec.Bool),
        s("hqn.introSplash", APP, "hq.introSplash", SyncedCodec.Bool),
        s("hqn.fileBrowser", APP, "hq.fileBrowser", SyncedCodec.Bool),
        s("hqn.attachmentLimitMb", APP, "hq.attachmentLimitMb", SyncedCodec.Whole),
        s("hqn.reactions", APP, "hq.reactions", SyncedCodec.Bool),
        s("hqn.reactions.touched", APP, "hq.reactions.touched", SyncedCodec.Bool),
        s("hq.chat.toolCallStyle", APP, codec = SyncedCodec.Text()),
        s("hq.chat.toolCallsAfterReply", APP, codec = SyncedCodec.Text()),
        s("hq.chat.fileChanges", APP, codec = SyncedCodec.Text()),
        s("hqn.thinkingDrive", CHAT_LOOK, codec = SyncedCodec.Text()),
        s("hqn.newChatAsksProject", APP, "hq.newChatAsksProject", SyncedCodec.Bool),
        s("hqn.sendWhileBusy", CHAT_LOOK, codec = SyncedCodec.Text()),
        s("hqn.composerStyle", CHAT_LOOK, codec = SyncedCodec.Text()),
        s("hq.models.waitForCatalog", MODELS, codec = SyncedCodec.Bool),
        // Sounds
        s("hqn.completionSoundOn", APP, "hq.completionSoundOn", SyncedCodec.Bool),
        s("hqn.completionSoundVariant", APP, "hq.completionSoundVariant", SyncedCodec.Whole),
        // Voice
        s("hq.voice.sendOnRelease", VOICE, codec = SyncedCodec.Bool),
        s("hq.voice.readRepliesAloud", VOICE, codec = SyncedCodec.Bool),
        s("hq.voice.engine", VOICE, codec = SyncedCodec.Text()),
        s("hq.voice.replyVoice", VOICE, codec = SyncedCodec.Text(mapOf("phone" to "iphone"))),
        s("hq.voice.memoSpeed", VOICE, codec = SyncedCodec.Fraction),
        s("hq.voice.liveWords", VOICE, codec = SyncedCodec.Bool),
    )

    /** The "library" document: saved Prompts and Word Fixes, the big lists. */
    val library: List<SyncedSetting> = listOf(
        s("hq.prompts.library", PROMPTS, "prompts", SyncedCodec.Prompts),
        s("hq.voice.wordFixes", VOICE, codec = SyncedCodec.JsonData),
    )

    /**
     * Settings kept per gateway account. The account's key on this phone is in the key; in the documents it reads
     * `{account}`, so it lands on the account another device has for the same gateway.
     */
    val account: List<SyncedAccountSetting> = listOf(
        SyncedAccountSetting("hermes.desktop.favorite-models|", MODELS, SyncedCodec.JsonData),
        SyncedAccountSetting("hermes.desktop.model-presets|", MODELS, SyncedCodec.JsonData),
        SyncedAccountSetting("dispatch.chat.recentModels|", MODELS, SyncedCodec.JsonData),
        SyncedAccountSetting("hq.models.folded-providers|", MODELS, SyncedCodec.JsonTree),
        SyncedAccountSetting("pages.filesRoot.", MORE, SyncedCodec.Text()),
        // Settings › Default Project Folder (kept per account and profile), and Bot Info › Settings › Colour.
        SyncedAccountSetting("hqn.defaultProjectFolder.", APP, SyncedCodec.Text()),
        SyncedAccountSetting("hqn.botMessageColour.", CHAT_LOOK, SyncedCodec.Text()),
        // [tile-models] Settings › Tile Model, each tile's own model, and the pins the app applied.
        SyncedAccountSetting("hq.tileModels.", TILE_MODELS, SyncedCodec.JsonTree),
    )

    /** Every preferences file a synced setting lives in. */
    val files: Set<String> = (global + library).map { it.file }.toSet() + account.map { it.file }

    private val credential = Regex("token|secret|passw|api[_-]?key|bearer|cookie|credential|session[_-]?key|private[_-]?key", RegexOption.IGNORE_CASE)

    /**
     * The documents' key for one of this phone's per-account keys, or null when it doesn't travel. The credential check
     * reads the key without the account in it (this phone's account key is the gateway's address and user name).
     */
    fun accountWire(key: String, accountId: String): String? {
        if (accountId.isEmpty() || !key.contains(accountId) || account.none { key.startsWith(it.prefix) }) return null
        val wire = key.replace(accountId, ACCOUNT_TOKEN)
        return if (credential.containsMatchIn(wire)) null else wire
    }

    /** This phone's key for a per-account key from the documents. */
    fun accountLocal(wire: String, accountId: String): String? =
        if (!wire.contains(ACCOUNT_TOKEN) || accountId.isEmpty()) null else wire.replace(ACCOUNT_TOKEN, accountId)
}

/** Reads and writes the synced settings where this phone keeps them, by the documents' keys. */
class SyncedSettingsStore(private val prefs: (String) -> SharedPreferences, private val accountId: String) {
    private val byWire = (SyncedSettings.global + SyncedSettings.library).associateBy { it.wire }

    /** The document's settings now, by their documents' key. */
    fun snapshot(library: Boolean): Map<String, JsonElement> {
        val out = LinkedHashMap<String, JsonElement>()
        val list = if (library) SyncedSettings.library else SyncedSettings.global
        val all = HashMap<String, Map<String, *>>()
        fun all(file: String) = all.getOrPut(file) { prefs(file).all }
        for (s in list) {
            val raw = all(s.file)[s.key] ?: continue
            val v = if (s.codec is SyncedCodec.Prompts) s.codec.read(raw, all(s.file)[SyncedCodec.Prompts.WIRE]) else s.codec.read(raw)
            v?.let { out[s.wire] = it }
        }
        if (library || accountId.isEmpty()) return out
        for (a in SyncedSettings.account) for ((key, raw) in all(a.file)) {
            if (!key.startsWith(a.prefix)) continue
            val wire = SyncedSettings.accountWire(key, accountId) ?: continue
            a.codec.read(raw)?.let { out[wire] = it }
        }
        return out
    }

    /** Where a documents' key lives on this phone (file, key, codec), or null when this phone has no such setting. */
    fun locate(wire: String, library: Boolean): Triple<String, String, SyncedCodec>? {
        if (wire.contains(SyncedSettings.ACCOUNT_TOKEN)) {
            if (library) return null
            val local = SyncedSettings.accountLocal(wire, accountId) ?: return null
            val a = SyncedSettings.account.firstOrNull { local.startsWith(it.prefix) } ?: return null
            if (SyncedSettings.accountWire(local, accountId) != wire) return null
            return Triple(a.file, local, a.codec)
        }
        val s = byWire[wire] ?: return null
        if ((s in SyncedSettings.library) != library) return null
        return Triple(s.file, s.key, s.codec)
    }

    /** Writes another device's value (null removes it). False when it couldn't be stored. */
    fun write(wire: String, value: JsonElement?, library: Boolean): Boolean {
        val (file, key, codec) = locate(wire, library) ?: return false
        val e = prefs(file).edit()
        if (value == null) {
            e.remove(key)
            if (codec is SyncedCodec.Prompts) e.remove(SyncedCodec.Prompts.WIRE)
        } else if (!codec.write(e, key, value)) return false
        e.commit()
        return true
    }

    /** This phone's key for a documents' key (for the screens that read again). */
    fun localKey(wire: String, library: Boolean): String? = locate(wire, library)?.second
}
