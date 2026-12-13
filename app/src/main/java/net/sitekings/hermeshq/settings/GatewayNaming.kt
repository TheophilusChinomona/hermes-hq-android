package net.sitekings.hermeshq.settings

import net.sitekings.hermeshq.net.GatewayAccount
import java.net.URI

/**
 * How a saved gateway is named on this phone (spec 1x-settings §4.2; upstream `HermesKit/Model/GatewayNaming.swift`):
 * a name given here wins, else its computer's name when the address has one ("alexs-Mac-Studio.local" reads
 * "Alex’s Mac Studio"), else the address. Pure.
 */
object GatewayNaming {
    const val UNNAMED = "Your Gateway"
    const val NOUS_ACCOUNT = "Nous account"
    const val OWN_LOGIN_ACCOUNT = "Single sign-on"

    private val localSuffix = Regex("""\.(?:local|lan|home|localdomain)$""", RegexOption.IGNORE_CASE)
    private val ipv4 = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
    private val ownerMac = Regex("""^(.+?)s-(Mac|MacBook|iMac|Mac-mini|Mac-Studio|Mac-Pro)\b""", RegexOption.IGNORE_CASE)
    private val dashes = Regex("-+")
    private val localhost = Regex("^localhost$", RegexOption.IGNORE_CASE)
    private val macWords = mapOf(
        "mac" to "Mac", "macbook" to "MacBook", "imac" to "iMac", "studio" to "Studio", "pro" to "Pro", "air" to "Air", "mini" to "mini",
    )

    /** No local suffix, the first label of a dotted name, "<owner>s-Mac…" → "<owner>’s-Mac…", dashes as spaces. */
    fun friendlyHostName(host: String): String {
        val name = localSuffix.replaceFirst(host.trim(), "")
        if (name.isEmpty() || ipv4.matches(name)) return name
        val short = if (name.contains('.') && name.none { it.isWhitespace() }) name.split('.')[0] else name
        return dashes.replace(ownerMac.replaceFirst(short, "$1’s-$2"), " ").trim()
    }

    private fun parse(url: String?): URI? = url?.trim()?.takeIf { it.isNotEmpty() }?.let {
        runCatching { URI(it) }.getOrNull()?.takeIf { u -> u.scheme != null && !u.host.isNullOrEmpty() }
    }

    /** The host without port (brackets stripped), or with port ("host:port") unless it is the scheme's default. */
    fun host(url: String?, port: Boolean): String {
        val u = parse(url) ?: return ""
        val host = u.host.lowercase()
        val bare = if (host.startsWith("[") && host.endsWith("]")) host.drop(1).dropLast(1) else host
        if (!port) return bare
        val shown = if (bare.contains(':')) "[$bare]" else bare
        val p = u.port
        val default = (u.scheme == "http" && p == 80) || (u.scheme == "https" && p == 443)
        return if (p > 0 && !default) "$shown:$p" else shown
    }

    /** The gateway as people name it (without a label): its computer's name, else "Your Gateway". Never an address. */
    fun friendlyName(url: String?): String {
        val host = host(url, port = false)
        if (host.isEmpty() || ipv4.matches(host) || host.contains(':') || localhost.matches(host)) return UNNAMED
        val name = friendlyHostName(host).split(' ').joinToString(" ") { macWords[it.lowercase()] ?: it }
        if (name.isEmpty()) return UNNAMED
        return name.substring(0, 1).uppercase() + name.substring(1)
    }

    /** The account's name in a row: "Nous account" for Sign in with Nous (or "Single sign-on"), else the username. */
    fun accountName(account: GatewayAccount): String = when {
        account.isNous && account.nous?.provider != null -> OWN_LOGIN_ACCOUNT
        account.isNous -> NOUS_ACCOUNT
        else -> account.username
    }

    /** The row's title and subtitle. `label` is the name given on this phone (null when none). */
    fun row(url: String, label: String?, accountName: String, hasSession: Boolean): Pair<String, String> {
        val given = label?.trim().orEmpty()
        val friendly = given.ifEmpty { friendlyName(url) }
        val address = host(url, port = true).ifEmpty { url }
        val named = friendly != UNNAMED
        val subtitle = listOf(if (named) address else "", accountName, if (hasSession) "" else "Signed Out")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        return (if (named) friendly else address) to subtitle
    }

    fun row(account: GatewayAccount): Pair<String, String> = row(account.url, account.label, accountName(account), account.signedIn)

    /** The title alone (menus, the gateway card). */
    fun title(url: String, label: String?): String = row(url, label, "", true).first

    fun title(account: GatewayAccount): String = title(account.url, account.label)
}

/**
 * What Sign Out and Remove Gateway say before they run (upstream `App/Settings/SignOutWords.swift`), with "phone" for
 * the device: the gateway by its given name, where the app goes next, and what this phone deletes for the account.
 */
object SignOutWords {
    const val DEVICE = "phone"

    fun signOut(name: String, next: String?, unsent: Int, recordings: Int): Pair<String, String> {
        val lost = lost(unsent, recordings)
        val sentences = listOfNotNull(
            next?.let { "$name leaves this list and HQ switches to $it." },
            lost.substring(0, 1).uppercase() + lost.substring(1) + " on this $DEVICE are deleted.",
            "Your bots and chats stay on $name. You can sign in again any time.",
        )
        return "Sign out of $name?" to sentences.joinToString(" ")
    }

    fun remove(accountName: String, unsent: Int, recordings: Int): String =
        "$accountName is signed out of this gateway on this $DEVICE, and " + lost(unsent, recordings) + " here are deleted. You can add it again."

    /** "its drafts", or "its drafts, 2 unsent messages and 1 voice recording". */
    fun lost(unsent: Int, recordings: Int): String {
        val parts = mutableListOf("its drafts")
        if (unsent > 0) parts += if (unsent == 1) "1 unsent message" else "$unsent unsent messages"
        if (recordings > 0) parts += if (recordings == 1) "1 voice recording" else "$recordings voice recordings"
        if (parts.size == 1) return parts[0]
        return parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
}
