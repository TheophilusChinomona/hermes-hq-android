package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.net.URI

/** A saved login, card or address (`vault.list`). Secrets never come over this wire. */
data class VaultItem(val id: String, val kind: String, val label: String, val origin: String?, val identifier: String?, val backend: String?) {
    companion object {
        fun list(e: JsonElement?): List<VaultItem> = ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            val id = o["id"].trimmedText() ?: return@mapNotNull null
            VaultItem(id, o["kind"].trimmedText() ?: "login", o["label"].trimmedText() ?: id, o["origin"].trimmedText(), o["identifier"].trimmedText(), o["backend"].trimmedText())
        } ?: emptyList()
    }
}

/** A password manager the gateway can fill from (`vault.sources`, only those that need unlocking). */
data class VaultSource(val id: String, val name: String, val enabled: Boolean, val unlocked: Boolean, val installed: Boolean) {
    val subtitle: String get() = when {
        !installed -> "Not installed on ${MoreWire.hostPhrase}"
        !enabled -> "Off: bots don’t fill logins from it."
        unlocked -> "On: bots fill logins from it. Unlocked."
        else -> "On, but locked: unlock it so bots can fill logins."
    }

    companion object {
        fun list(e: JsonElement?): List<VaultSource> = ((e as? JsonObject)?.get("sources") as? JsonArray)?.mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            val id = o["name"].trimmedText() ?: return@mapNotNull null
            if (o["needs_unlock"].strictBool() != true) return@mapNotNull null
            VaultSource(id, o["display_name"].trimmedText() ?: DisplayName.title(id), o["enabled"].strictBool() ?: false,
                o["unlocked"].strictBool() ?: false, o["installed"].strictBool() ?: false)
        } ?: emptyList()
    }
}

/** An `/api/env` row: only whether it is set and its category; values stay on the gateway. */
data class EnvKey(val key: String, val category: String?, val isSet: Boolean, val channelManaged: Boolean, val description: String?, val url: String?)

object Passwords {
    data class Group(val kind: String, val title: String, val items: List<VaultItem>)

    fun groups(items: List<VaultItem>): List<Group> {
        val known = listOf("login" to "Logins", "payment" to "Cards", "address" to "Addresses")
        val byKind = items.groupBy { it.kind }
        val order = known.map { it.first }.filter { it in byKind } + byKind.keys.filter { k -> known.none { it.first == k } }.sorted()
        return order.map { k ->
            Group(k, known.firstOrNull { it.first == k }?.second ?: DisplayName.title(k), byKind[k]!!.sortedBy { it.label.lowercase() })
        }
    }

    fun detail(i: VaultItem): String? = i.identifier?.takeIf { it.isNotEmpty() }
        ?: i.origin?.let { runCatching { URI(it).host }.getOrNull() ?: it }?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

    private val hidden = Regex("wake_?word|hey hermes|porcupine|picovoice", RegexOption.IGNORE_CASE)

    fun envKeys(e: JsonElement?): List<EnvKey> = (e as? JsonObject)?.mapNotNull { (k, v) ->
        val o = v as? JsonObject ?: return@mapNotNull null
        EnvKey(k, o["category"].trimmedText(), o["is_set"].strictBool() ?: false, o["channel_managed"].strictBool() ?: false, o["description"].text(), o["url"].text())
    }?.filter { k -> listOf(k.key, k.description ?: "", k.url ?: "").none { hidden.containsMatchIn(it) } } ?: emptyList()

    fun setCount(keys: List<EnvKey>): String = keys.count { it.isSet }.let { if (it == 0) "None saved" else "$it saved" }
    fun providerKeys(keys: List<EnvKey>) = keys.filter { it.category == "provider" && !it.channelManaged }
    fun toolKeys(keys: List<EnvKey>) = keys.filter { (it.category == "tool" || it.category == "setting" || it.category == "messaging") && !it.channelManaged }

    /** The saved value's redacted preview: "«redacted:XYZ»" → "XYZ"; anything else (even an unredacted value) → dots. */
    fun preview(redacted: String?): String? = when {
        redacted.isNullOrEmpty() -> null
        redacted.startsWith("«redacted:") && redacted.endsWith("»") -> redacted.removePrefix("«redacted:").removeSuffix("»").trim()
        else -> "••••••••"
    }
}

/** Shop Pay's state from the gateway's MCP servers (upstream `ShopPayWallet.resolve`). */
sealed class ShopPay {
    data object NotInstalled : ShopPay()
    data class Disabled(val server: String) : ShopPay()
    data class NeedsSignIn(val server: String, val url: String?, val optional: Boolean) : ShopPay()
    data class Connected(val server: String, val url: String?) : ShopPay()
    data class Error(val server: String, val detail: String) : ShopPay()

    val badge: String get() = when (this) {
        NotInstalled -> "Not Set Up"; is Disabled -> "Off"; is NeedsSignIn -> if (optional) "Sign In" else "Needs Sign-In"
        is Connected -> "Connected"; is Error -> "Issue"
    }
    val summary: String get() = when (this) {
        NotInstalled -> "Search Shopify stores, track Shop orders, and check out with Shop Pay."
        is Disabled -> "Shop Pay is installed but turned off for your default bot."
        is NeedsSignIn -> if (optional) "Catalog search is on. Sign in to your Shop account for saved addresses, Shop Pay cards, and order tracking."
            else "Sign in to your Shop account so your bots can check out with Shop Pay."
        is Connected -> "Signed in to your Shop account for saved addresses, Shop Pay checkout, and order tracking."
        is Error -> detail
    }

    companion object {
        fun resolve(servers: JsonElement?, status: JsonElement?): ShopPay {
            val list = ((servers as? JsonObject)?.get("servers") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val statusMap = ((status as? JsonObject)?.get("servers") as? JsonArray)?.mapNotNull { it as? JsonObject }
                ?.mapNotNull { o -> o["name"].trimmedText()?.let { it to o["status"].trimmedText() } }?.toMap() ?: emptyMap()
            val s = list.firstOrNull { o ->
                val name = o["name"].trimmedText()?.lowercase()
                val host = o["url"].trimmedText()?.let { runCatching { URI(it).host }.getOrNull() }
                name == "shop" || name == "shop_pay" || host == "mcp.shop.com"
            } ?: return NotInstalled
            val name = s["name"].trimmedText()!!
            val url = s["url"].trimmedText()
            if (s["enabled"].strictBool() == false) return Disabled(name)
            val st = statusMap[name] ?: s["status"].trimmedText() ?: "configured"
            return if (s["oauth_tokens_present"].strictBool() == true) {
                if (st == "failed") Error(name, "Shop Pay had trouble connecting. Sign in again or inspect it in Connectors.") else Connected(name, url)
            } else NeedsSignIn(name, url, optional = st != "failed")
        }
    }
}

/** Stripe Link through the HQ push plugin (`GET /api/plugins/hermes-hq-push/vault/link`). */
data class LinkWallet(val supported: Boolean, val authenticated: Boolean, val cliInstalled: Boolean, val canInstall: Boolean, val cards: List<Card>) {
    data class Card(val brand: String, val last4: String, val isDefault: Boolean) {
        val displayName: String get() = "${brandName(brand)} ····$last4"
    }

    val summaryLine: String get() = when {
        !authenticated && !cliInstalled && !canInstall -> "Requires Node.js on the gateway computer"
        !authenticated -> "Approve bot shopping checkouts in Link with one tap"
        cards.isEmpty() -> "Connected · Add a card in Link to start paying"
        else -> (cards.firstOrNull { it.isDefault } ?: cards[0]).displayName + if (cards.size > 1) " · +${cards.size - 1} more" else ""
    }

    companion object {
        fun brandName(b: String) = when (b.lowercase()) {
            "amex", "american_express" -> "Amex"; "visa" -> "Visa"; "mastercard" -> "Mastercard"; "discover" -> "Discover"
            "diners", "diners_club" -> "Diners"; "jcb" -> "JCB"; "unionpay" -> "UnionPay"; "" -> "Card"
            else -> b.replaceFirstChar { it.uppercase() }
        }

        fun from(e: JsonElement?): LinkWallet {
            val o = e as? JsonObject ?: JsonObject(emptyMap())
            val cards = (o["cards"] as? JsonArray)?.mapNotNull { c ->
                val x = c as? JsonObject ?: return@mapNotNull null
                x["id"].trimmedText() ?: return@mapNotNull null
                val last = x["last4"].trimmedText() ?: return@mapNotNull null
                Card(x["brand"].text() ?: "", last.takeLast(4), x["is_default"].strictBool() ?: false)
            } ?: emptyList()
            return LinkWallet(o["supported"].strictBool() ?: false, o["authenticated"].strictBool() ?: false,
                o["cli_installed"].strictBool() ?: false, o["can_install"].strictBool() ?: false, cards)
        }
    }
}

object ShoppingVault {
    fun summary(items: List<VaultItem>): String {
        val cards = items.count { it.kind == "payment" }; val addr = items.count { it.kind == "address" }
        val parts = listOfNotNull(
            if (cards > 0) (if (cards == 1) "1 card" else "$cards cards") else null,
            if (addr > 0) (if (addr == 1) "1 address" else "$addr addresses") else null,
        )
        return if (parts.isEmpty()) "None saved" else parts.joinToString(", ")
    }
}
