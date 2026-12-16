package net.sitekings.hermeshq.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

// ---- Gateway ---------------------------------------------------------------------------------------------------

/** The gateway page (spec 1x-settings §3.4/§4.5): every saved gateway, the connection in use, Sign Out. */
@Composable
fun GatewayPage(model: AppModel, onBack: () -> Unit) {
    val accounts by model.accounts.collectAsState()
    val current = model.connection?.http?.account
    var child by remember(current?.key) { mutableStateOf<String?>(null) }
    val backToGateway = { child = null }
    val backToStatus = { child = "command-center" }
    when (child) {
        "command-center" -> return net.sitekings.hermeshq.ui.more.StatusScreen(model, backToGateway) { child = it }
        "command-center.logs" -> return net.sitekings.hermeshq.ui.more.RecentLogsScreen(model, backToStatus)
        "messaging" -> return net.sitekings.hermeshq.ui.more.MessagingScreen(model, backToStatus)
        "notifications" -> {
            androidx.activity.compose.BackHandler(onBack = backToGateway)
            return NotificationsPage(model, backToGateway)
        }
    }
    var rename by remember { mutableStateOf<GatewayAccount?>(null) }
    var remove by remember { mutableStateOf<GatewayAccount?>(null) }
    var switchTo by remember { mutableStateOf<GatewayAccount?>(null) }
    var signOut by remember { mutableStateOf(false) }
    val allGateways by model.gatewayPrefs.allGateways.collectAsState()
    val title = if (accounts.size > 1) "Gateways" else "Gateway"
    val currentTitle = current?.let { a -> GatewayNaming.title(accounts.firstOrNull { it.key == a.key } ?: a) } ?: GatewayNaming.UNNAMED
    // [update-flow] Each gateway's own client for its Hermes version and Update (the one in use, or its saved sign-in).
    fun updateApi(a: GatewayAccount): net.sitekings.hermeshq.more.CommandCenterApi? {
        if (!a.signedIn) return null
        val http = if (a.key == current?.key) model.connection?.http else model.secondaryHttp(a)
        return http?.let { net.sitekings.hermeshq.more.CommandCenterApi(it) }
    }
    LaunchedEffect(accounts.map { it.key to it.signedIn }, current?.key) {
        accounts.forEach { a -> updateApi(a)?.let { net.sitekings.hermeshq.ui.more.HermesUpdateCenter.refresh(a.key, it) } }
    }
    fun updateHermes(a: GatewayAccount) {
        val api = updateApi(a) ?: return
        val inUse = a.key == current?.key
        net.sitekings.hermeshq.ui.more.HermesUpdateCenter.update(
            a.key, GatewayNaming.title(a), net.sitekings.hermeshq.ui.more.HermesUpdateCenter.place(a, inUse), api,
            botName = { p -> (if (inUse) model.botFor(p)?.name else null) ?: p.replaceFirstChar { it.uppercase() } },
        )
    }

    DirectoryPage(title, onBack) {
        group(
            "gateways", header = "Gateways",
            footer = if (accounts.size > 1) {
                "Each gateway keeps its own chats, drafts and sign-in on this phone. Switching doesn’t sign you out. Alerts come only from the gateway in use."
            } else "Each gateway keeps its own chats, drafts and sign-in.",
        ) {
            accounts.forEach { a ->
                val (rowTitle, subtitle) = GatewayNaming.row(a)
                val inUse = a.key == current?.key
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    val update = net.sitekings.hermeshq.ui.more.HermesUpdateCenter.rowUpdate(
                        a.key, nous = net.sitekings.hermeshq.cloud.CloudCopy.isCloud(a.url), signedIn = a.signedIn,
                    )
                    Column(Modifier.weight(1f)) {
                        NavRow(rowTitle, help = subtitle, chevron = false) { if (!inUse) switchTo = a else rename = a }
                        update?.let { u -> GatewayUpdateLine(u, rowTitle) { net.sitekings.hermeshq.ui.more.HermesUpdateCenter.show(a.key) } }
                    }
                    if (update?.canUpdate == true) {
                        Text("Update", style = HQType.subheadline, color = HQColors.tint,
                            modifier = Modifier.padding(horizontal = 8.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Update Hermes on $rowTitle") { updateHermes(a) }
                                .padding(8.dp).testTag("gateway-row-update-$rowTitle"))
                    }
                    if (inUse) Icon(Icons.Rounded.Check, "In use", tint = HQColors.tint, modifier = Modifier.padding(end = 16.dp))
                }
            }
            ActionRow("Add Gateway…", icon = RowIcon(Icons.Rounded.Add)) { model.addGateway() }
            ActionRow(net.sitekings.hermeshq.cloud.CloudCopy.MENU_TITLE, icon = RowIcon(Icons.Rounded.CloudQueue)) { net.sitekings.hermeshq.cloud.GatewaySheets.openCloud() }
        }
        // [all-gateways] iOS GatewayPageView: the merged Bots list, offered once two or more gateways are saved.
        if (net.sitekings.hermeshq.gateways.AllGatewaysMode.canEnable(accounts)) {
            group("all-gateways", footer = net.sitekings.hermeshq.gateways.AllGatewaysMode.FOOTER) {
                SwitchRow(net.sitekings.hermeshq.gateways.AllGatewaysMode.TOGGLE, allGateways) { model.gatewayPrefs.setAllGateways(it) }
            }
        }
        if (current != null) {
            val row = accounts.firstOrNull { it.key == current.key } ?: current
            group(
                "connection", header = "Connection",
                footer = "The address is where HQ finds your gateway. You stay signed in on this phone until you sign out.",
            ) {
                NavRow("Name", currentTitle) { rename = row }
                InfoRow("Address", GatewayNaming.host(current.url, port = true))
                InfoRow("Account", GatewayNaming.accountName(current))
                if (net.sitekings.hermeshq.cloud.CloudCopy.isCloud(current.url)) {
                    ActionRow(net.sitekings.hermeshq.cloud.CloudCopy.MANAGE_AGENT) { net.sitekings.hermeshq.cloud.GatewaySheets.openCloud(current.url) }
                }
            }
            group("system", dividerStart = ICON_DIVIDER) {
                NavRow("Status & Maintenance", icon = RowIcon(Icons.Rounded.Speed, Tiles.indigo)) { child = "command-center" }
                NavRow("Notifications", icon = RowIcon(Icons.Rounded.NotificationsActive, Tiles.red)) { child = "notifications" }
            }
            accounts.filter { it.key != current.key }.takeIf { it.isNotEmpty() }?.let { others ->
                group("remove", footer = "Remove a gateway you no longer use. Its sign-in and chats leave this phone.") {
                    others.forEach { a -> ActionRow("Remove ${GatewayNaming.title(a)}…", destructive = true) { remove = a } }
                }
            }
            group("signout") { ActionRow("Sign Out", destructive = true) { signOut = true } }
        }
    }

    net.sitekings.hermeshq.ui.more.HermesUpdateCenterSheet()
    rename?.let { a ->
        TextEditDialog(
            title = "Rename Gateway", initial = a.label ?: "", placeholder = GatewayNaming.friendlyName(a.url),
            help = "A name for ${GatewayNaming.host(a.url, port = true)} on this phone. Leave it blank to use its address.",
            validate = { if (it.trim().length > 60) "Use 60 characters or fewer." else null },
            onSave = { model.renameAccount(a.key, it); rename = null }, onDismiss = { rename = null },
        )
    }
    remove?.let { a ->
        ConfirmDialog(
            "Remove ${GatewayNaming.title(a)}?", SignOutWords.remove(GatewayNaming.accountName(a), 0, 0), "Remove Gateway", destructive = true,
            onConfirm = { model.removeAccount(a.key); remove = null }, onDismiss = { remove = null },
        )
    }
    switchTo?.let { a ->
        ConfirmDialog(
            "Switch to ${GatewayNaming.title(a)}?", "Your chats here stay on $currentTitle. You can switch back any time.", "Switch",
            onConfirm = { switchTo = null; PluginWatch.forget(); model.switchTo(a) }, onDismiss = { switchTo = null },
        )
    }
    if (signOut) {
        val next = accounts.firstOrNull { it.key != current?.key }?.let { GatewayNaming.title(it) }
        val (t, m) = SignOutWords.signOut(currentTitle, next, 0, 0)
        ConfirmDialog(t, m, "Sign Out", destructive = true, onConfirm = { signOut = false; PluginWatch.forget(); model.signOut() }, onDismiss = { signOut = false })
    }
}

/** [update-flow] Under a gateway row: "Hermes 0.22.5 · 0.23.0 available", or "Updating Studio…" (a tap: the sheet). */
@Composable
private fun GatewayUpdateLine(update: net.sitekings.hermeshq.ui.more.GatewayRowUpdate, rowTitle: String, onShow: () -> Unit) {
    val run = update.run
    val m = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
    if (run != null) {
        androidx.compose.foundation.layout.Row(
            m.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Shows the update", onClick = onShow).testTag("gateway-row-updating-$rowTitle"),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            if (run.isRunning) {
                net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(12.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
            }
            Text(update.text, style = HQType.footnote, color = HQColors.tintText, maxLines = 2)
        }
    } else {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                update.version?.let { append(it) }
                update.available?.let { av ->
                    if (update.version != null) append(" · ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = HQColors.tintText)); append(av); pop()
                }
            },
            style = HQType.footnote, color = HQColors.label2, modifier = m.testTag("gateway-row-version-$rowTitle"),
        )
    }
}

// ---- Billing ---------------------------------------------------------------------------------------------------

/** Billing (upstream `BillingPageView`): `billing.state`, read only. */
@Composable
fun BillingPage(conn: GatewayConnection, onBack: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(conn, reload) {
        try { state = conn.call("billing.state").asObj() ?: JsonObject(emptyMap()); error = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }
    SettingsPage("Billing", onBack) {
        val s = state
        when {
            s == null && error != null -> item { FailureCard("Couldn’t Load Billing. $error", onRetry = { error = null; reload++ }) }
            s == null -> item { LoadingRow() }
            s.bool("free_tier_account") == true -> item {
                SectionFooter("This gateway uses Nous’s free tier${s.str("free_tier_model")?.let { " ($it)" } ?: ""}. There’s no account or balance to show.")
            }
            s.bool("logged_in") != true -> group("signed-out", footer = "Sign in to Nous Portal on your gateway computer to see your balance here.") {
                Text(s.str("error") ?: "Your gateway isn’t signed in to a Nous account, so there’s no billing to show.",
                    style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
            }
            else -> {
                group("portal", header = "Nous Portal") {
                    s.str("org_name")?.let { InfoRow("Account", it) }
                    s.str("balance_display")?.let { InfoRow("Balance", it) }
                    (s.obj("card")?.let { it.str("display") ?: it.str("masked") })?.let { InfoRow("Payment Method", it) }
                    s.obj("auto_reload")?.let { r -> InfoRow("Auto Reload", if (r.bool("enabled") == true) "To ${r.str("reload_to_display") ?: ""}" else "Off") }
                }
                s.obj("usage")?.takeIf { it.bool("available") == true }?.let { u ->
                    group("usage", header = "Usage") {
                        u.str("plan_name")?.let { InfoRow("Plan", it) }
                        u.str("renews_display")?.let { InfoRow("Renews", it) }
                        u.obj("plan_bar")?.let { UsageBar("Plan Allowance", it) }
                        u.obj("topup_bar")?.let { UsageBar("Top-Up", it) }
                        u.str("total_spendable_display")?.let { InfoRow("Available", it) }
                    }
                }
                s.str("portal_url")?.takeIf { it.startsWith("https://") }?.let { url ->
                    group("manage", footer = "Change your plan, card or top-ups on the web.") {
                        ActionRow("Manage on Nous Portal") { openUrl(context, url) }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageBar(title: String, bar: JsonObject) {
    val fraction = (bar.double("fill_fraction") ?: 0.0).coerceIn(0.0, 1.0)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        androidx.compose.foundation.layout.Row {
            Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Text("${bar.str("remaining_display") ?: ""} of ${bar.str("total_display") ?: ""} left", style = HQType.body, color = HQColors.label2)
        }
        LinearProgressIndicator(progress = { (1 - fraction).toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}
