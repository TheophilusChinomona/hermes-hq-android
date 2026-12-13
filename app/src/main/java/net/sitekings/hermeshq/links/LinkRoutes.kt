package net.sitekings.hermeshq.links

import android.content.Intent
import android.net.Uri
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.notify.ChatTarget

/**
 * hermes://session/<id> names a stored chat but not its bot. As upstream's alert route does, the bot is taken only
 * from an unambiguous match in the lists this phone already holds (a session row, or a bot's own chat); once the
 * lists have loaded and nothing (or more than one bot) matches, the link opens nothing.
 */
object SessionLinkRoute {
    sealed class Step {
        data class Open(val target: ChatTarget) : Step()
        data object Wait : Step()
        data object Drop : Step()
    }

    /** How long a link waits for the lists on a cold launch. */
    const val WAIT_MS = 120_000L

    fun step(id: String, rows: List<SessionRow>, bots: List<Bot>, loaded: Boolean): Step {
        if (!DeepLink.validSession(id)) return Step.Drop
        val listed = rows.filter { it.id == id }
        val canonical = bots.filter { b -> b.canonical?.let { it.openId == id || it.id == id } == true }
        val profiles = (listed.map { it.profile } + canonical.map { it.profile }).toSet()
        if (profiles.size != 1) return if (loaded) Step.Drop else Step.Wait
        val profile = profiles.single()
        val bot = canonical.firstOrNull { it.profile == profile }
        val title = if (bot != null) BOT_CHAT_TITLE else listed.first { it.profile == profile }.displayTitle
        return Step.Open(ChatTarget(id, profile, title))
    }
}

/** A connect link's address against the gateway in use (the same gateway: nothing to change, and that is said). */
object ConnectLinkRule {
    fun sameGateway(current: GatewayAccount, address: String): Boolean =
        GatewayAccount.accountKey(current.url, "") == GatewayAccount.accountKey(address, "")

    /** "Already connected to Studio" */
    fun alreadyConnected(name: String): String = "Already connected to $name"

    const val ADD_TITLE = "Add a Gateway?"
    const val CONTINUE = "Continue"
    const val CANCEL = "Cancel"
}

/**
 * What another app shared to HQ (ACTION_SEND / SEND_MULTIPLE): text and up to [MAX_IMAGES] photos. Only `content:`
 * photos from other apps are taken; a `file:` path or one of HQ's own files is refused, so a share can never hand
 * HQ's private files to a chat.
 */
data class SharedItems(val text: String, val images: List<Uri>, val skippedImages: Int) {
    val isEmpty: Boolean get() = text.isBlank() && images.isEmpty()

    companion object {
        /** The most photos one share carries (upstream ShareRules.maxImages). */
        const val MAX_IMAGES = 10
        /** The most shared text one share reads (upstream ShareRules.maxSharedText). */
        const val MAX_TEXT = 256 * 1024

        const val SEND_TO = "Send to"
        const val BOT_CHAT = "Bot Chat"
        const val PREPARING = "Preparing…"
        const val TITLE = "HQ"

        /** More photos than one share takes: which were kept (upstream ShareSheetState.overCap). */
        fun overCap(skipped: Int): String? = if (skipped > 0) "Only the first $MAX_IMAGES photos are sent." else null

        fun from(intent: Intent, ownAuthorities: Set<String>): SharedItems? {
            val action = intent.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
            val type = intent.type?.lowercase() ?: return null
            val text = if (type.startsWith("text/") || action == Intent.ACTION_SEND)
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(MAX_TEXT)?.trim() ?: "" else ""
            val streams: List<Uri> = if (!type.startsWith("image/")) emptyList() else when (action) {
                Intent.ACTION_SEND -> listOfNotNull(stream(intent))
                else -> streams(intent)
            }
            val safe = streams.filter { acceptable(it, ownAuthorities) }.distinct()
            val kept = safe.take(MAX_IMAGES)
            return SharedItems(text, kept, safe.size - kept.size).takeIf { !it.isEmpty }
        }

        /** A photo another app offers: `content:` only, never one of HQ's own providers. */
        fun acceptable(uri: Uri, ownAuthorities: Set<String>): Boolean =
            uri.scheme.equals("content", ignoreCase = true) && !uri.authority.isNullOrEmpty() &&
                ownAuthorities.none { it.equals(uri.authority, ignoreCase = true) }

        @Suppress("DEPRECATION")
        private fun stream(intent: Intent): Uri? = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }.getOrNull()

        @Suppress("DEPRECATION")
        private fun streams(intent: Intent): List<Uri> = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        }.getOrNull()?.filterNotNull() ?: emptyList()
    }
}
