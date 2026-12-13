package net.sitekings.hermeshq.actions

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * The writes behind the Sessions rows, the Bots rows and the chat's ⋯ (upstream `SessionStore+Actions.swift`,
 * `LiveChatSession+ChatActions.swift`, `BotStore+Editing.swift`). Every write shows at once and comes back on failure;
 * each throws on failure so the caller's alert can say why and offer Try Again.
 *
 *   Pin, Mark as Read/Unread, Archive, Rename   PATCH /api/sessions/{id}?profile=p   {field, "profile": p}  (fenced)
 *   Rename in an open chat                      RPC session.title {session_id, profile, title}, else the PATCH
 *   Delete Chat                                 DELETE /api/sessions/{id}?profile=p (fenced), after session.interrupt
 *                                               (a reply running) and session.close of an open chat
 *   Share                                       GET /api/sessions/{id}/messages?order=oldest&limit=500&offset=n …
 *   Pin / Hide a bot                            profiles.list {include_sessions:false}, then profiles.configure
 *                                               {name, ui_meta: {"hermes-bots": whole merged object}}
 *   New Chat                                    session.create {profile, follow_profile_config} (AppModel.newChat)
 */

/** A chat as the actions address it: its owner and stored id. */
data class ChatRef(val profile: String, val id: String) {
    val key: String get() = "$profile/$id"
}

val SessionRow.ref: ChatRef get() = ChatRef(profile, id)

fun AppModel.transport(): SessionTransport = connection?.let(::ConnectionTransport) ?: throw ActionError(ActionText.NOT_CONNECTED)

fun AppModel.sessionRow(ref: ChatRef): SessionRow? = sessions.value.rows.firstOrNull { it.profile == ref.profile && it.id == ref.id }

/**
 * One optimistic row edit: `change` shows now (held against list reads) and the write follows; a failure puts the row
 * back as it was and rethrows.
 */
private suspend fun <R> AppModel.editRow(ref: ChatRef, change: (SessionRow) -> SessionRow?, write: suspend () -> R): R {
    val before = sessionRow(ref)
    sessionFence.hold(ref.key, change)
    editSessions { rows -> rows.mapNotNull { if (it.ref == ref) change(it) else it } }
    try {
        val result = write()
        sessionFence.settle(ref.key)
        return result
    } catch (e: Exception) {
        sessionFence.release(ref.key)
        if (before != null) editSessions { rows -> if (rows.any { it.ref == ref }) rows.map { if (it.ref == ref) before else it } else rows + before }
        throw e
    }
}

private fun field(name: String, value: Boolean) = buildJsonObject { put(name, value) }

suspend fun AppModel.setSessionPinned(ref: ChatRef, pinned: Boolean) {
    val t = transport()
    editRow(ref, { it.copy(pinned = pinned) }) { SessionWrite.patch(t, ref.id, ref.profile, field("pinned", pinned)) }
}

suspend fun AppModel.setSessionUnread(ref: ChatRef, unread: Boolean) {
    val t = transport()
    noteUnreadMark(ref.profile, ref.id, unread) // the device's own marker (upstream SessionStore.setUnread)
    editRow(ref, { it.copy(unread = unread) }) { SessionWrite.patch(t, ref.id, ref.profile, field("unread", unread)) }
}

/** Archive: the row leaves the list now. Unarchive: it comes back (an archived row isn't listed until then). */
suspend fun AppModel.setSessionArchived(ref: ChatRef, archived: Boolean, row: SessionRow? = null) {
    val t = transport()
    if (archived) {
        editRow(ref, { null }) { SessionWrite.patch(t, ref.id, ref.profile, field("archived", true)) }
        return
    }
    sessionFence.release(ref.key)
    val back = (row ?: sessionRow(ref))?.copy(archived = false)
    if (back != null) editSessions { rows -> if (rows.any { it.ref == ref }) rows else rows + back }
    try {
        SessionWrite.patch(t, ref.id, ref.profile, field("archived", false))
    } catch (e: Exception) {
        editSessions { rows -> rows.filterNot { it.ref == ref } }
        throw e
    }
}

/**
 * Rename: the row shows the title now; an open chat tries `session.title` first (its runtime id), and any failure there,
 * or an emptied title, goes as `PATCH {"title"}`. Returns the title the gateway stored.
 */
suspend fun AppModel.renameSession(ref: ChatRef, title: String, runtimeId: String? = null): String {
    val t = transport()
    val typed = title.trim()
    return editRow(ref, { it.copy(title = typed.ifEmpty { null }) }) {
        val viaSocket = if (typed.isNotEmpty() && runtimeId != null) runCatching {
            t.call("session.title", buildJsonObject { put("session_id", runtimeId); put("profile", ref.profile); put("title", typed) }, 30_000)
                .asObj()?.str("title")?.takeIf { it.isNotEmpty() } ?: typed
        }.getOrNull() else null
        viaSocket ?: (SessionWrite.patch(t, ref.id, ref.profile, buildJsonObject { put("title", typed) }).asObj()?.str("title") ?: typed)
    }.also { stored -> editSessions { rows -> rows.map { if (it.ref == ref) it.copy(title = stored.ifEmpty { null }) else it } } }
}

/** Delete with Undo, first half: the row leaves every list now (held until [restoreSession] or the delete settles). */
fun AppModel.hideSession(ref: ChatRef): SessionRow? {
    val row = sessionRow(ref)
    sessionFence.hold(ref.key) { null }
    editSessions { rows -> rows.filterNot { it.ref == ref } }
    return row
}

/** Undo, or a failed delete: the row comes back. */
fun AppModel.restoreSession(ref: ChatRef, row: SessionRow?) {
    sessionFence.release(ref.key)
    if (row != null) editSessions { rows -> if (rows.any { it.ref == ref }) rows else rows + row }
}

/**
 * Delete Chat: an open chat's running reply is stopped and its runtime closed first; then the fenced `DELETE` (which
 * stops a still-busy chat and tries again). The cached transcript goes too.
 */
suspend fun AppModel.deleteSession(ref: ChatRef, runtimeId: String? = null, busy: Boolean = false) {
    val t = transport()
    if (runtimeId != null) {
        val scope = buildJsonObject { put("session_id", runtimeId); put("profile", ref.profile) }
        if (busy) runCatching { t.call("session.interrupt", scope, 15_000) }
        runCatching { t.call("session.close", scope, 15_000) }
    }
    SessionWrite.delete(t, ref.id, ref.profile)
    sessionFence.settle(ref.key)
    connection?.http?.account?.key?.let { cache.write(it, ref.profile, ref.id, emptyList()) }
}

/** The whole chat as text for the share sheet, every page read. */
suspend fun AppModel.sessionTranscript(ref: ChatRef, title: String?, botName: String): String =
    TranscriptText.text(title, botName, TranscriptText.fetchAll(transport(), ref.id, ref.profile))

// ---- Bots --------------------------------------------------------------------------------------------------------

suspend fun AppModel.setBotPinned(bot: Bot, pinned: Boolean) = writeBotMeta(bot, bot.meta.copy(pinned = pinned)) { meta ->
    PinnedSection.pinPatch(meta, pinned) { id -> sectionNameFor(id) ?: PinnedSection.recordedName(meta, id) }
}

suspend fun AppModel.setBotHidden(bot: Bot, hidden: Boolean) = writeBotMeta(bot, bot.meta.copy(hidden = hidden)) { meta ->
    if (PinnedSection.truthy(meta["hidden"]) == hidden) null else mapOf("hidden" to JsonPrimitive(hidden))
}

/**
 * [presence] "Alert When It Uses Its Computer" (upstream `setScreenNotice`): written only when it changes; a refused
 * write puts back exactly what was stored, so a failed flip never turns the Mac's opt-in on.
 */
suspend fun AppModel.setScreenNotice(bot: Bot, on: Boolean) = writeBotMeta(bot, bot.meta.copy(screenNotice = on)) { meta ->
    if (((meta["screenAutoOpen"] as? JsonPrimitive)?.content != "false") == on) null else mapOf("screenAutoOpen" to JsonPrimitive(on))
}

/** A section the roster still has, by id (Android keeps no section records of its own: the bots' metas name them). */
private fun AppModel.sectionNameFor(id: String): String? =
    roster.value.bots.firstOrNull { it.meta.sectionId == id && !it.meta.sectionName.isNullOrBlank() }?.meta?.sectionName

/** What this app reads back from a meta object. */
private fun BotMeta.overlaid(meta: Map<String, JsonElement>) = copy(
    pinned = PinnedSection.truthy(meta["pinned"]),
    hidden = PinnedSection.truthy(meta["hidden"]),
    sectionId = (meta["sectionId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
    sectionName = (meta["sectionName"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
)

/**
 * One bot setting: `shown` draws now and is held against roster reads; [BotMetaWrite] does the write. On failure the row
 * goes back as it was.
 */
private suspend fun AppModel.writeBotMeta(bot: Bot, shown: BotMeta, patch: (Map<String, JsonElement>) -> Map<String, JsonElement>?) {
    val t = transport()
    if (shown == bot.meta) return
    fun show(meta: BotMeta) {
        botFence.hold(bot.profile) { it.copy(meta = meta) }
        editRoster { bots -> bots.map { if (it.profile == bot.profile) it.copy(meta = meta) else it } }
    }
    show(shown)
    val saved = try {
        BotMetaWrite.write(t, bot.profile, scope, patch)
    } catch (e: Exception) {
        botFence.release(bot.profile)
        editRoster { bots -> bots.map { if (it.profile == bot.profile) bot else it } }
        throw e
    }
    show(bot.meta.overlaid(saved))
    botFence.settle(bot.profile)
    refreshRoster()
}
