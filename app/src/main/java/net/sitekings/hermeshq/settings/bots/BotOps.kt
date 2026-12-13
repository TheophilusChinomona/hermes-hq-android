package net.sitekings.hermeshq.settings.bots

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ActionError
import net.sitekings.hermeshq.actions.ActionText
import net.sitekings.hermeshq.actions.BotMetaWrite
import net.sitekings.hermeshq.actions.PinnedSection
import net.sitekings.hermeshq.actions.SessionTransport
import net.sitekings.hermeshq.actions.transport
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.ui.headPng

/**
 * The bot writes behind Bot Info, Edit Head, New Bot, Duplicate and Delete (spec 1x-settings §5–8; upstream
 * `BotStore+Editing.swift`, `BotStore+Extras.swift`, `S/ui-heads/sync.ts`). `hermes-bots` meta goes through
 * [BotMetaWrite] (fresh slim read, merge, whole object; last writer wins). The head is a compare-and-swap on its
 * revision. Every call throws an [ActionError] whose reason a "Couldn’t …" alert shows.
 */
object BotOps {
    const val HEAD_KEY = "dispatch-head"

    /** The section a move or pin picks, by id: the roster's bots name them (Android keeps no section list of its own). */
    fun sections(bots: List<Bot>): List<Pair<String, String>> = bots
        .mapNotNull { b -> b.meta.sectionId?.takeIf { it.isNotBlank() && it != PinnedSection.ID }?.let { it to (b.meta.sectionName ?: "") } }
        .filter { it.second.isNotBlank() }
        .distinctBy { it.first }
        .sortedBy { it.second.lowercase() }

    /** The section a bot shows under (a pinned bot: the section it came from). */
    fun shownSectionId(bot: Bot): String? = bot.meta.sectionId?.takeIf { it.isNotBlank() && it != PinnedSection.ID }

    /** `sectionMovePatch` (upstream `PinnedSection.swift`), with an unpinned bot's own move as its fallback. */
    fun sectionMovePatch(meta: Map<String, JsonElement>?, target: String?, targetName: String?): Map<String, JsonElement> {
        val name: (String) -> String? = { id -> if (id == target) targetName else PinnedSection.recordedName(meta, id) }
        val pinned = PinnedSection.truthy(meta?.get("pinned"))
        if (target == PinnedSection.ID) return if (pinned) emptyMap() else PinnedSection.pinPatch(meta, true, name)
        if (pinned) {
            return if (target == null) mapOf(PinnedSection.HOME_KEY to JsonNull)
            else mapOf(PinnedSection.HOME_KEY to JsonObject(mapOf("id" to JsonPrimitive(target), "name" to (targetName?.let(::JsonPrimitive) ?: JsonNull))))
        }
        return mapOf(
            "sectionId" to (target?.let(::JsonPrimitive) ?: JsonNull),
            "sectionName" to (targetName?.let(::JsonPrimitive) ?: JsonNull),
        )
    }

    /** A new section's id, as the web makes them. */
    fun newSectionId(): String = "sec-" + java.util.UUID.randomUUID().toString().take(8)

    // ---- Heads -----------------------------------------------------------------------------------------------

    /** A head as the gateway holds it now: the record (null when none was saved) and its revision. */
    data class StoredHead(val record: HeadRecord?, val revision: Int)

    suspend fun readHead(t: SessionTransport, profile: String): StoredHead {
        val row = listedRow(t, profile) ?: throw ActionError("Your gateway no longer lists this bot.")
        val rev = row.obj("ui_meta_revisions")?.int(HEAD_KEY) ?: 0
        return StoredHead(HeadRecord.parse(row.obj("ui_meta")?.get(HEAD_KEY)), rev)
    }

    sealed class HeadOutcome {
        data class Saved(val revision: Int) : HeadOutcome()
        data class Conflict(val actual: Int) : HeadOutcome()
        data class Failed(val notice: String) : HeadOutcome()
    }

    const val HEAD_CONFLICT = "This bot’s head was changed on another device. Save again to replace it with yours."
    const val HEAD_UNSUPPORTED = "This gateway can’t save bot heads yet. Update Hermes on the computer, then try again."
    const val HEAD_NOT_SAVED = "The gateway didn’t save the head. Try again."
    const val HEAD_NO_ANSWER = "The gateway didn’t answer. Check the connection and try again."

    /** `profiles.configure` for a head (null resets it), fenced by [revision] (spec §7.5). */
    fun headParams(profile: String, record: HeadRecord?, revision: Int) = buildJsonObject {
        put("name", profile)
        put("ui_meta", JsonObject(mapOf(HEAD_KEY to (record?.forSaving?.stored ?: JsonNull))))
        put("ui_meta_expected_revisions", buildJsonObject { put(HEAD_KEY, revision) })
    }

    /** What a head save's answer means (pure, unit-tested). */
    fun headOutcome(result: JsonElement?, revision: Int): HeadOutcome {
        val applied = result.asObj()?.obj("applied")
        applied?.obj("ui_meta_conflicts")?.obj(HEAD_KEY)?.let { c -> return HeadOutcome.Conflict(c.int("actual") ?: revision) }
        if (applied == null || "ui_meta" !in applied) return HeadOutcome.Failed(HEAD_UNSUPPORTED)
        if ((applied["ui_meta"] as? JsonPrimitive)?.content != "true") return HeadOutcome.Failed(HEAD_NOT_SAVED)
        val next = applied.obj("ui_meta_revisions")?.int(HEAD_KEY)
        return HeadOutcome.Saved(if (next != null && next > revision) next else revision + 1)
    }

    suspend fun saveHead(t: SessionTransport, profile: String, record: HeadRecord?, revision: Int): HeadOutcome {
        val result = try {
            t.call("profiles.configure", headParams(profile, record, revision), 30_000)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return HeadOutcome.Failed((e as? RpcException)?.message?.takeIf { it.isNotBlank() } ?: HEAD_NO_ANSWER)
        }
        return headOutcome(result, revision)
    }

    /** The desktop copy (spec §7.5 Mirror): best effort, never fails the save. */
    suspend fun mirrorHead(t: SessionTransport, profile: String, record: HeadRecord?) {
        runCatching {
            if (record != null) {
                val png = headPng(record.head, HeadRecord.MIRROR_SIZE)
                val data = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png)
                t.call("profiles.set_asset", buildJsonObject { put("name", profile); put("asset", "avatar"); put("data", data) }, 30_000)
            } else {
                val got = t.call("profiles.get_asset", buildJsonObject { put("name", profile); put("asset", "avatar") }, 30_000).asObj()
                if (got?.bool("found") == true && isHeadMirror(got.str("data"))) {
                    t.call("profiles.set_asset", buildJsonObject { put("name", profile); put("asset", "avatar"); put("clear", true) }, 30_000)
                }
            }
        }
    }

    /** Whether an avatar data URL is this app's own copy of a head: a PNG whose IHDR says exactly 288 × 288. */
    fun isHeadMirror(dataUrl: String?): Boolean {
        val prefix = "data:image/png;base64,"
        if (dataUrl == null || !dataUrl.startsWith(prefix)) return false
        val bytes = runCatching { java.util.Base64.getDecoder().decode(dataUrl.removePrefix(prefix).take(32)) }.getOrNull() ?: return false
        if (bytes.size < 24) return false
        fun int(at: Int) = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (bytes[at + i].toLong() and 0xFF) }
        return int(16) == HeadRecord.MIRROR_SIZE.toLong() && int(20) == HeadRecord.MIRROR_SIZE.toLong()
    }

    /** This bot's row from a slim `profiles.list`. */
    suspend fun listedRow(t: SessionTransport, profile: String): JsonObject? =
        t.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000).asObj()
            ?.arr("profiles")?.mapNotNull { it.asObj() }?.firstOrNull { it.str("name") == profile }
}

/** Writes one bot's `hermes-bots` meta: shown now, held against roster reads, put back on failure. */
suspend fun AppModel.writeBotMetaPatch(bot: Bot, shown: BotMeta, patch: (Map<String, JsonElement>) -> Map<String, JsonElement>?) {
    val t = transport()
    fun show(meta: BotMeta) {
        botFence.hold(bot.profile) { it.copy(meta = meta) }
        editRoster { bots -> bots.map { if (it.profile == bot.profile) it.copy(meta = meta) else it } }
    }
    show(shown)
    try {
        BotMetaWrite.write(t, bot.profile, scope, patch)
    } catch (e: Exception) {
        botFence.release(bot.profile)
        editRoster { bots -> bots.map { if (it.profile == bot.profile) bot else it } }
        throw e
    }
    botFence.settle(bot.profile)
    refreshRoster()
}

/** Section › a section, Unassigned (null) or a new one (spec §5.4). */
suspend fun AppModel.moveBotToSection(bot: Bot, target: String?, targetName: String?) {
    val shown = if (bot.meta.pinned) bot.meta else bot.meta.copy(sectionId = target, sectionName = targetName)
    writeBotMetaPatch(bot, shown) { meta -> BotOps.sectionMovePatch(meta, target, targetName).takeIf { it.isNotEmpty() } }
}

/** Edit Head's save: the head shows on every row now; the desktop copy follows. */
suspend fun AppModel.saveBotHead(profile: String, record: HeadRecord?, revision: Int): BotOps.HeadOutcome {
    val t = transport()
    val outcome = BotOps.saveHead(t, profile, record, revision)
    if (outcome is BotOps.HeadOutcome.Saved) {
        val stored = record?.forSaving?.stored
        botFence.hold(profile) { it.copy(headRecord = stored) }
        editRoster { bots -> bots.map { if (it.profile == profile) it.copy(headRecord = stored) else it } }
        botFence.settle(profile)
        scope.launch { BotOps.mirrorHead(t, profile, record?.forSaving) }
    }
    return outcome
}

/** The head a bot shows (its row's record), for the editor's opening. */
fun Bot.headRecordOrDefault(): HeadRecord = HeadRecord.forBot(profile, headRecord)

/** The head a bot is drawn with. */
fun Bot.drawnHead(): Head = Head.forBot(this)
