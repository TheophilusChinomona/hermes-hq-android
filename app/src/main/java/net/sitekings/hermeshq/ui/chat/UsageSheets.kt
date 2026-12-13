package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.CatalogProvider
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.ModelPricesModel
import net.sitekings.hermeshq.chat.ModelsDevCache
import net.sitekings.hermeshq.chat.ModelsDevPrices
import net.sitekings.hermeshq.chat.UsageBalance
import net.sitekings.hermeshq.chat.UsageGauge
import net.sitekings.hermeshq.chat.UsageLimitsModel
import net.sitekings.hermeshq.chat.UsagePace
import net.sitekings.hermeshq.chat.UsageRead
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.sessions.SessionInfoRow
import net.sitekings.hermeshq.sessions.SessionUsage
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQField
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/*
 * ⋯ › Usage & Limits and ⋯ › Model Prices (upstream App/Chat/Menus/UsageLimitsSheet.swift, ModelPricesSheet.swift),
 * drawn from model.options, session.usage, this chat's /usage and billing.state.
 */

private fun why(e: Throwable) = (e as? GatewayError)?.friendly ?: e.message ?: "Something went wrong."

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun UsageLimitsSheet(chat: ChatSession, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val link by chat.gateway.link.collectAsState()
    val offline = link !is GatewayConnection.Link.Ready
    var providers by remember { mutableStateOf<List<CatalogProvider>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var updatedAt by remember { mutableStateOf<Long?>(null) }
    var usage by remember { mutableStateOf<SessionUsage?>(null) }
    var credits by remember { mutableStateOf<List<String>>(emptyList()) }
    var report by remember { mutableStateOf<UsageRead<Map<String, UsageBalance>>>(UsageRead.NotAsked) }
    var billing by remember { mutableStateOf<UsageRead<JsonElement>>(UsageRead.NotAsked) }
    var showQuiet by remember { mutableStateOf(false) }

    LaunchedEffect(chat) {
        coroutineScope {
            async {
                try {
                    providers = chat.readCatalog(); updatedAt = System.currentTimeMillis()
                    // The gateway asks the providers in the background after a read: once, a moment later, what it learned.
                    if (UsageLimitsModel.worthAskingAgain(providers!!)) {
                        delay(4_000)
                        runCatching { chat.readCatalog() }.getOrNull()?.let { providers = it; updatedAt = System.currentTimeMillis() }
                    }
                } catch (e: Exception) {
                    if (providers == null) failed = why(e)
                }
            }
            // This chat's own numbers: only a running chat is asked (asking would start one).
            if (chat.runtimeId != null) async {
                runCatching { chat.sessionCall("session.usage", 5_000) {} }.getOrNull()?.let { a ->
                    usage = SessionUsage.decode(a.asObj()?.get("usage") ?: a)
                    credits = UsageLimitsModel.creditLines(a)
                }
            }
            if (!offline && chat.runtimeId != null) async {
                report = UsageRead.Pending
                report = try {
                    val out = chat.sessionCall("slash.exec", 45_000) { put("command", "usage") }.asObj()?.str("output") ?: ""
                    UsageRead.Done(UsageLimitsModel.reportedBalances(out))
                } catch (e: Exception) { UsageRead.Failed(why(e)) }
            }
            // billing.state reads the gateway's own Nous login whichever bot asks: only the main bot's chats ask it.
            if (!offline && (chat.profile.isEmpty() || chat.profile == "default")) async {
                billing = UsageRead.Pending
                billing = try {
                    UsageRead.Done(chat.gateway.call("billing.state", buildJsonObject { if (chat.profile.isNotEmpty()) put("profile", chat.profile) }, 20_000))
                } catch (e: Exception) { UsageRead.Failed(why(e)) }
            }
        }
    }

    HQSheet(onDismissRequest = onDismiss) {
        SheetHeader("Usage & Limits", onDismiss)
        UsageLimitsModel.freshness(updatedAt, System.currentTimeMillis(), offline)?.let {
            Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            val all = providers
            val currentProvider = state.model.provider
            val blocks = all?.let { UsageLimitsModel.blocks(it, currentProvider) } ?: emptyList()
            UsageLimitsModel.headline(blocks)?.let { (block, gauge) ->
                ShelfGroup("At a Glance") { GaugeRow(gauge, subtitle = listOfNotNull(block.title, block.account).joinToString(" · ")) }
            }
            if (credits.isNotEmpty()) ShelfGroup("Credits") {
                credits.forEachIndexed { i, line ->
                    if (i > 0) RowHairline()
                    Text(line, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
            val chatRows = UsageLimitsModel.chatRows(usage)
            if (chatRows.isNotEmpty()) ShelfGroup("This Chat") {
                chatRows.forEachIndexed { i, r -> if (i > 0) RowHairline(); InfoRow(r) }
            }
            when {
                all == null && failed != null -> ShelfGroup("Plan Limits") { Message("Couldn’t read your plans. $failed") }
                all == null -> ShelfGroup("Plan Limits") {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { ActivitySpinner(); Spacer(Modifier.width(10.dp)); Text("Checking your plans…", style = HQType.body, color = HQColors.label2) }
                }
                blocks.isEmpty() -> ShelfGroup("Plan Limits", footer = "None of your signed-in providers report a plan limit.") {}
                else -> blocks.forEach { block ->
                    val title = listOfNotNull(block.title, block.account).joinToString(" · ") + if (block.current) " · This Chat" else ""
                    ShelfGroup(title) {
                        block.gauges.forEachIndexed { i, g -> if (i > 0) RowHairline(); GaugeRow(g) }
                        block.notes.forEachIndexed { i, n -> if (i > 0 || block.gauges.isNotEmpty()) RowHairline(); Message(n) }
                        UsageLimitsModel.blockBalance(block, report)?.let { b ->
                            RowHairline()
                            ValueRow("Credits balance", (b as? UsageBalance.Amount)?.text ?: if (b == UsageBalance.Unlimited) "Unlimited" else "—")
                        }
                    }
                }
            }
            if (all != null) {
                val rows = UsageLimitsModel.balanceRows(all, blocks, currentProvider, report, billing, offline)
                if (rows.isNotEmpty()) {
                    val loud = rows.filter { !it.quiet }
                    val quiet = rows.filter { it.quiet }
                    ShelfGroup("Pay As You Go", footer = UsageLimitsModel.BALANCE_FOOTER) {
                        loud.forEachIndexed { i, r -> if (i > 0) RowHairline(); ValueRow(r.label, r.value, r.note) }
                        if (quiet.isNotEmpty()) {
                            if (loud.isNotEmpty()) RowHairline()
                            if (showQuiet) quiet.forEachIndexed { i, r -> if (i > 0) RowHairline(); ValueRow(r.label, r.value, r.note) }
                            else Text(
                                if (quiet.size == 1) "1 more with no balance reported" else "${quiet.size} more with no balance reported",
                                style = HQType.body, color = HQColors.tint,
                                modifier = Modifier.fillMaxWidth().tap { showQuiet = true }.padding(horizontal = 16.dp, vertical = 11.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GaugeRow(g: UsageGauge, subtitle: String? = null) {
    val colors = LocalChatColors.current
    val tone = if (g.low) colors.danger else if (g.warning) colors.attention else HQColors.tint
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(g.title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Text(g.leftText, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = if (g.low || g.warning) tone else HQColors.label)
        }
        if (subtitle != null) Text(subtitle, style = HQType.footnote, color = HQColors.label2)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(HQColors.fill3)) {
            Box(Modifier.fillMaxWidth(g.left.toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(tone))
        }
        Spacer(Modifier.height(6.dp))
        val line = listOfNotNull(g.reset?.replaceFirstChar(Char::uppercase), g.pace?.takeIf { it !is UsagePace.UsedUp || g.reset == null }?.text).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = HQType.footnote, color = if (g.pace is UsagePace.RunsOut) colors.attention else HQColors.label2)
    }
}

@Composable
private fun InfoRow(r: SessionInfoRow) = ValueRow(r.label, r.value, r.note)

@Composable
private fun ValueRow(label: String, value: String, note: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = HQType.body, color = HQColors.label)
            if (!note.isNullOrBlank()) Text(note, style = HQType.footnote, color = HQColors.label2)
        }
        Text(value, style = HQType.body, color = HQColors.label2)
    }
}

@Composable
private fun Message(text: String) = Text(text, style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp))

@Composable
private fun RowHairline() = Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(HQColors.separator))

// ---- Model Prices ------------------------------------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ModelPricesSheet(chat: ChatSession, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val ctx = LocalContext.current
    var providers by remember { mutableStateOf<List<CatalogProvider>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var fallback by remember { mutableStateOf<ModelsDevPrices?>(ModelsDevCache.stored(ctx.cacheDir)) }
    var fallbackFailed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(chat) {
        try {
            var rows = chat.readCatalog()
            providers = rows
            if (ModelPricesModel.needsFallback(rows)) {
                fallback = ModelsDevCache.load(ctx.cacheDir, net.sitekings.hermeshq.net.HttpBase.plain(30))
                fallbackFailed = fallback == null
            }
            if (ModelPricesModel.worthAskingAgain(rows)) {
                delay(4_000)
                runCatching { chat.readCatalog() }.getOrNull()?.let { rows = it; providers = it }
            }
        } catch (e: Exception) {
            if (providers == null) failed = why(e)
        }
    }

    HQSheet(onDismissRequest = onDismiss) {
        SheetHeader("Model Prices", onDismiss)
        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { HQField(query, { query = it }, singleLine = true, placeholder = { Text("Search Models") }) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            val all = providers
            when {
                all == null && failed != null -> Message("Couldn’t read the models. $failed")
                all == null -> Row(Modifier.padding(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActivitySpinner(); Spacer(Modifier.width(10.dp)); Text("Checking prices…", style = HQType.body, color = HQColors.label2)
                }
                else -> {
                    val current = state.model.takeIf { it.model.isNotBlank() }?.let { it.model to it.provider }
                    val sections = ModelPricesModel.sections(all, fallback, fallbackFailed, query, current)
                    if (sections.isEmpty()) Message(if (query.isBlank()) "None of your signed-in providers list models." else "No models match “$query”.")
                    sections.forEach { s ->
                        ShelfGroup(s.title, footer = s.footer) {
                            s.rows.forEachIndexed { i, r ->
                                if (i > 0) RowHairline()
                                ValueRow(if (r.current) "${r.name} · This Chat" else r.name, "", r.detail)
                            }
                        }
                    }
                }
            }
        }
    }
}
