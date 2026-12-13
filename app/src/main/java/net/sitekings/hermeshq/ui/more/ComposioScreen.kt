package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.Composio
import net.sitekings.hermeshq.more.ComposioApi
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * More › Composio (spec 3x-capabilities §10.6): which bots have the connected apps, with Turn Off (asks first). Setting
 * Composio up needs the owner's Composio key and Composio's own sign-in, which this app doesn't hold; that is done
 * from HQ on iPhone, iPad, Mac or the web, and shows here once done.
 */
@Composable
fun ComposioScreen(model: AppModel, onBack: () -> Unit) {
    val conn = model.connection
    if (conn == null) { MorePage("Composio", onBack) { PageState("Not Connected", "Composio shows once this gateway is connected.") }; return }
    val roster by model.roster.collectAsState()
    val bots = roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    val api = remember(conn) { ComposioApi(conn) }
    val scope = rememberCoroutineScope()
    val dark = LocalHQDark.current
    var record by remember { mutableStateOf<Composio.Record?>(null) }
    var servers by remember { mutableStateOf<Map<String, Boolean?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick, bots.size) {
        error = null
        try {
            record = api.record()
            servers = bots.associate { b -> b.profile to runCatching { api.server(b.profile) }.getOrNull() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
    }
    MorePage("Composio", onBack) {
        val s = servers
        when {
            s == null && error != null -> FailedState("Can’t Load Composio", "Composio", error!!) { tick++ }
            s == null -> PageState("Loading…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTile(Icons.Filled.Hub, Color(0xFF30B0C7))
                            Spacer(Modifier.width(12.dp))
                            Text("Connect Apps", style = HQType.title2, color = HQColors.label)
                        }
                        Text("Composio lets your bots use Gmail, GitHub, Slack and hundreds of other apps you sign in to once.",
                            style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                item {
                    MoreGroup(header = "Status", footer = if (record == null) "Set Composio up from Hermes HQ on iPhone, iPad, Mac or the web; it needs your Composio key, which this phone never reads." else null) {
                        FactRow("Composio", if (record != null) "Set Up" else "Not Set Up", valueColor = if (record != null) SysColors.green(dark) else HQColors.label2)
                        record?.let { RowDivider(16); FactRow("For", if (it.allBots) "Every Bot" else "Chosen Bots") }
                    }
                }
                item {
                    MoreGroup(header = "Bots", footer = "Turning a bot off removes its Composio connector and key. Accounts you connected stay with Composio.") {
                        bots.forEachIndexed { i, b ->
                            if (i > 0) RowDivider(58)
                            val on = s[b.profile]
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                HeadView(Head.forBot(b), 30.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(b.name, style = HQType.body, color = HQColors.label)
                                    Text(when (on) { null -> "No connected apps"; true -> "Connected apps on"; false -> "Connected apps paused" },
                                        style = HQType.footnote, color = if (on == true) SysColors.green(dark) else HQColors.label2)
                                }
                                if (on != null) SmallButton(if (busy == b.profile) "Turning Off…" else "Turn Off", HQColors.red, enabled = busy == null) {
                                    dialog = MoreDialog("Turn Off Composio for ${b.name}?", "${b.name} loses the apps you connected through Composio. You can set it up again later.", "Turn Off", destructive = true) {
                                        busy = b.profile
                                        scope.launch {
                                            try { api.turnOff(b.profile); tick++ } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                                dialog = MoreDialog("Couldn’t Turn Off Composio", MoreWire.reason(e))
                                            }
                                            busy = null
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
}
