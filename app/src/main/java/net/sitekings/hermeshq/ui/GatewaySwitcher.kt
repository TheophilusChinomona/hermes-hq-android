package net.sitekings.hermeshq.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.cloud.CloudCopy
import net.sitekings.hermeshq.cloud.GatewaySheets
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.GatewayNaming
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

// The Bots and Sessions titles switch gateways (iOS GatewayTitleSwitcher, spec 1x-settings §4.6): with two or more
// saved gateways the large title gets a subtitle naming the gateway in use, with a chevron, that opens the gateway
// menu (gateways with "Signed Out", then Manage Agent… for a Nous-hosted one, Add Gateway…, Hermes Cloud… and Manage
// Gateways…). One saved gateway: the plain title, as before.

/** What a switch would end now, in words (iOS GatewaySwitchGuard.liveWork); null: nothing. */
object GatewaySwitchGuard {
    data class Live(val message: String, val action: String, val end: () -> Unit)

    fun liveWork(): Live? = when {
        net.sitekings.hermeshq.voice.Talk.isLive() ->
            Live("Your Talk conversation ends when HQ switches gateways.", "End Talk and Switch") { net.sitekings.hermeshq.voice.Talk.end() }
        net.sitekings.hermeshq.voice.MemoController.ui.value.gesture.isRecording ->
            Live("The voice memo you’re recording is discarded when HQ switches gateways.", "Discard and Switch") { net.sitekings.hermeshq.voice.MemoController.reset() }
        else -> null
    }
}

/** One menu row's words: "Name", "Name · Signed Out"; two gateways with one name add the address. */
internal fun switcherRowTitle(account: GatewayAccount, all: List<GatewayAccount>, current: Boolean): String {
    val title = GatewayNaming.title(account)
    val twin = all.any { it.key != account.key && GatewayNaming.title(it) == title }
    val base = if (twin) "$title (${GatewayNaming.host(account.url, port = true)})" else title
    return if (!current && !account.signedIn) "$base · Signed Out" else base
}

/** The subtitle under a list's large title: the gateway in use and ⌄, opening the gateway menu. Nothing with one gateway. */
@Composable
fun GatewaySubtitle(model: AppModel) {
    val accounts by model.accounts.collectAsState()
    if (accounts.size < 2) return
    val current = model.connection?.http?.account
    val currentRow = accounts.firstOrNull { it.key == current?.key } ?: current
    val title = currentRow?.let(GatewayNaming::title) ?: ""
    GatewaySwitcherMenu(
        accounts, current?.key, title,
        onSwitch = { model.switchTo(it) },
        onAdd = { model.addGateway() },
    )
}

/** The subtitle button and its menu, apart from the app's model (the shot tests draw it with invented gateways). */
@Composable
internal fun GatewaySwitcherMenu(
    accounts: List<GatewayAccount>,
    currentKey: String?,
    currentTitle: String,
    onSwitch: (GatewayAccount) -> Unit,
    onAdd: () -> Unit,
    startOpen: Boolean = false,
) {
    var open by remember { mutableStateOf(startOpen) }
    // A step that ends live work waits for the person's word: (title, run).
    var asking by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var live by remember { mutableStateOf<GatewaySwitchGuard.Live?>(null) }

    fun guarded(switchingTo: String?, go: () -> Unit) {
        val work = GatewaySwitchGuard.liveWork()
        if (work == null) { go(); return }
        live = work
        asking = (switchingTo?.let { "Switch to $it?" } ?: "Add a Gateway?") to go
    }

    Box(Modifier.padding(start = 20.dp)) {
        Row(
            Modifier.heightIn(min = 28.dp).tap { open = true }
                .semantics { role = Role.Button; contentDescription = "Gateway: $currentTitle. Shows your gateways." },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(currentTitle, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(3.dp))
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
        }
        HQMenu(open, { open = false }, title = "Gateways") {
            accounts.forEach { a ->
                val isCurrent = a.key == currentKey
                HQMenuItem(
                    switcherRowTitle(a, accounts, isCurrent),
                    icon = if (CloudCopy.isCloud(a.url)) Icons.Rounded.Cloud else null,
                    checked = isCurrent,
                ) {
                    open = false
                    if (!isCurrent) guarded(GatewayNaming.title(a)) { onSwitch(a) }
                }
            }
            HQMenuDivider()
            val current = accounts.firstOrNull { it.key == currentKey }
            if (current != null && CloudCopy.isCloud(current.url)) {
                HQMenuItem(CloudCopy.MANAGE_AGENT, Icons.Rounded.Tune) { open = false; GatewaySheets.openCloud(current.url) }
            }
            HQMenuItem("Add Gateway…", Icons.Rounded.Add) { open = false; guarded(null, onAdd) }
            HQMenuItem(CloudCopy.MENU_TITLE, Icons.Rounded.Cloud) { open = false; guarded(null) { GatewaySheets.openCloud() } }
            HQMenuItem("Manage Gateways…", Icons.Rounded.Settings) { open = false; GatewaySheets.openGateways() }
        }
    }
    asking?.let { (title, go) ->
        val work = live
        ConfirmDialog(
            title, work?.message ?: "", if (title.startsWith("Switch")) work?.action ?: "Switch" else "Continue", destructive = true,
            onConfirm = { asking = null; work?.end?.invoke(); go() }, onDismiss = { asking = null },
        )
    }
}
