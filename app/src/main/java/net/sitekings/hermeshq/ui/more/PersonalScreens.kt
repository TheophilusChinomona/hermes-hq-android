package net.sitekings.hermeshq.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.EnvKey
import net.sitekings.hermeshq.more.LinkWallet
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.Passwords
import net.sitekings.hermeshq.more.ShopPay
import net.sitekings.hermeshq.more.ShoppingVault
import net.sitekings.hermeshq.more.VaultItem
import net.sitekings.hermeshq.more.VaultSource
import net.sitekings.hermeshq.ui.TabBarClearance

/**
 * Passwords (upstream `PasswordsPage`): the gateway vault's saved logins, cards and addresses by name and username
 * only, the password managers bots fill from, and which API keys are saved. Secret values never reach the phone:
 * `vault.list` sends no secrets and `/api/env` only says whether a key is set.
 */
@Composable
fun PasswordsScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var items by remember { mutableStateOf<List<VaultItem>?>(null) }
    var sources by remember { mutableStateOf<List<VaultSource>>(emptyList()) }
    var keys by remember { mutableStateOf<List<EnvKey>>(emptyList()) }
    var failed by remember { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) }
    LaunchedEffect(gen) {
        val conn = model.connection ?: return@LaunchedEffect
        try {
            coroutineScope {
                val s = async { runCatching { VaultSource.list(conn.call("vault.sources", JsonObject(emptyMap()), 15_000)) }.getOrDefault(emptyList()) }
                val k = async { runCatching { Passwords.envKeys(conn.http.json("GET", "/api/env", timeoutS = 20)) }.getOrDefault(emptyList()) }
                items = VaultItem.list(conn.call("vault.list", JsonObject(emptyMap()), 30_000))
                sources = s.await(); keys = k.await(); failed = null
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = MoreWire.reason(e) }
    }
    MorePage("Passwords", onBack) {
        val list = items
        when {
            list == null && failed != null -> FailedState("Couldn’t Load Passwords", "Passwords", failed!!) { failed = null; gen++ }
            list == null -> PageState("Loading…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                if (list.isEmpty()) item {
                    PageState("No Saved Logins", "Logins your bots save while they browse show up here. Passwords stay on ${MoreWire.hostPhrase}.", Icons.Filled.Key)
                }
                Passwords.groups(list).forEach { g ->
                    item(key = "g:" + g.kind) {
                        MoreGroup(header = g.title) {
                            g.items.forEachIndexed { i, it ->
                                if (i > 0) RowDivider(16)
                                FactRow(it.label, Passwords.detail(it) ?: "••••••••")
                            }
                        }
                    }
                }
                if (sources.isNotEmpty()) item {
                    MoreGroup(header = "Password Managers") {
                        sources.forEachIndexed { i, s -> if (i > 0) RowDivider(16); FactRow(s.name, s.subtitle) }
                    }
                }
                val provider = Passwords.providerKeys(keys); val tools = Passwords.toolKeys(keys)
                if (provider.isNotEmpty() || tools.isNotEmpty()) item {
                    MoreGroup(header = "API Keys", footer = "Keys are saved on ${MoreWire.hostPhrase}. HQ only sees whether each one is set.") {
                        if (provider.isNotEmpty()) FactRow("Model Providers", Passwords.setCount(provider))
                        if (provider.isNotEmpty() && tools.isNotEmpty()) RowDivider(16)
                        if (tools.isNotEmpty()) FactRow("Tools & Services", Passwords.setCount(tools))
                    }
                }
                item {
                    MoreGroup(footer = "Adding, editing and unlocking passwords isn’t in HQ for Android yet.") {}
                }
            }
        }
    }
}

/**
 * Shopping & Payments (upstream `ShoppingPaymentsPage`), read-only: Shop Pay's state, the Link wallet's cards
 * (brand and last four only), and the vault's saved cards and addresses. Nothing here buys, pays or signs in.
 */
@Composable
fun ShoppingScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var shop by remember { mutableStateOf<ShopPay?>(null) }
    var link by remember { mutableStateOf<LinkWallet?>(null) }
    var vault by remember { mutableStateOf<List<VaultItem>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val conn = model.connection ?: return@LaunchedEffect
        coroutineScope {
            val p = MoreWire.profileParams("default")
            val a = async {
                runCatching {
                    val servers = conn.call("mcp.servers.list", p, 30_000)
                    val status = runCatching { conn.call("mcp.servers.status", p, 30_000) }.getOrNull()
                    ShopPay.resolve(servers, status)
                }.getOrNull()
            }
            val b = async {
                runCatching {
                    val r = conn.http.request("GET", "/api/plugins/hermes-hq-push/vault/link", timeoutS = 20)
                    if (r.ok) LinkWallet.from(r.json()) else null
                }.getOrNull()
            }
            val c = async { runCatching { VaultItem.list(conn.call("vault.list", JsonObject(emptyMap()), 30_000)).filter { it.kind == "payment" || it.kind == "address" } }.getOrNull() }
            shop = a.await(); link = b.await(); vault = c.await(); loaded = true
        }
    }
    MorePage("Shopping & Payments", onBack) {
        if (!loaded) { PageState("Loading…", spinner = true); return@MorePage }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup(header = "Shop Pay", footer = shop?.summary ?: "Couldn’t read Shop Pay’s state.") {
                    MoreRow("Shop Pay", MoreGlyphs.of("bag.fill"), Color(0xFF5A31F4), value = shop?.badge ?: "—",
                        valueIsIssue = shop is ShopPay.Error, chevron = false) {}
                }
            }
            item {
                val l = link
                MoreGroup(header = "Link", footer = "Bots ask before every checkout; you approve each one in Link. Card numbers never reach HQ.") {
                    MoreRow("Link Wallet", MoreGlyphs.of("creditcard"), Color(0xFF00D66F), value = when {
                        l == null -> "—"; !l.supported -> "Not Available"; l.authenticated -> "Connected"; else -> "Not Connected"
                    }, chevron = false) {}
                    if (l != null) {
                        RowDivider(16)
                        NoteRow(l.summaryLine)
                        l.cards.forEach { c -> RowDivider(16); FactRow(c.displayName, if (c.isDefault) "Default" else null) }
                    }
                }
            }
            item {
                val v = vault
                MoreGroup(header = "Saved in Passwords") {
                    FactRow("Cards & Addresses", v?.let(ShoppingVault::summary) ?: "—")
                    v?.forEach { i -> RowDivider(16); FactRow(i.label, Passwords.detail(i)) }
                }
            }
            item { MoreGroup(footer = "Connecting Shop Pay or Link and adding cards isn’t in HQ for Android yet.") {} }
        }
    }
}
