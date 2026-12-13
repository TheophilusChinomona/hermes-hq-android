package net.sitekings.hermeshq.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.SpawnStatus
import net.sitekings.hermeshq.more.SpawnStatusAnswer
import net.sitekings.hermeshq.more.SpawnTree
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** Reads `delegation.status` for each bot and builds the tree (upstream `SpawnTreeModel.read`). */
suspend fun readSpawnTree(model: AppModel): Result<SpawnTree> {
    val conn = model.connection ?: return Result.failure(IllegalStateException("Not connected."))
    val bots = model.roster.value.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }.map { it.profile }.ifEmpty { listOf("default") }
    val answers = coroutineScope {
        bots.map { b -> async { b to runCatching { SpawnStatusAnswer.from(conn.call("delegation.status", MoreWire.profileParams(b), 15_000)) } } }.awaitAll()
    }
    val ok = answers.mapNotNull { (b, r) -> r.getOrNull()?.let { b to it } }
    if (ok.isEmpty()) return Result.failure(answers.firstNotNullOfOrNull { it.second.exceptionOrNull() } ?: IllegalStateException("The gateway couldn’t do that."))
    val sessions = model.sessions.value.rows.associate { it.id to (it.profile to it.displayTitle) }
    return Result.success(SpawnTree.build(ok, sessions))
}

@Composable
fun SpawnTreeScreen(model: AppModel, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    BackHandler(onBack = onBack)
    var tree by remember { mutableStateOf<SpawnTree?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var refreshFailed by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis() / 1000.0) }
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(generation) {
        while (true) {
            val r = try { readSpawnTree(model) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            r.onSuccess { tree = it; failed = null; refreshFailed = false; now = System.currentTimeMillis() / 1000.0; MoreState.forModel(model)?.markMissing("spawn-tree", false) }
                .onFailure { e ->
                    if (tree != null) refreshFailed = true
                    else { failed = MoreWire.reason(e); if (MoreWire.isMissingRoute(e)) MoreState.forModel(model)?.markMissing("spawn-tree", true) }
                }
            delay(when { r.isFailure -> 10_000L; (tree?.active ?: 0) > 0 -> 3_000L; else -> 15_000L })
        }
    }
    MorePage("Spawn Tree", onBack) {
        val t = tree
        when {
            t == null && failed != null -> FailedState("Couldn’t Load Spawn Tree", "Spawn Tree", failed!!) { failed = null; generation++ }
            t == null -> PageState("Loading subagents…", spinner = true)
            t.isEmpty && !t.paused && !refreshFailed -> PageState("No Subagents Running",
                "When a bot hands work to subagents (helper bots it starts), they show up here while they run.", Icons.Filled.AccountTree)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item {
                    MoreGroup {
                        if (refreshFailed) NoteRow("Couldn’t refresh. Showing the last list.")
                        Text(t.header, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, modifier = Modifier.padding(16.dp))
                        if (t.paused) Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PauseCircle, null, tint = HQColors.orange, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                            Text("New subagents are paused on this gateway.", style = HQType.subheadline, color = HQColors.label2)
                        }
                    }
                }
                if (t.isEmpty) item { MoreGroup { NoteRow("No live subagents.") } }
                t.bots.forEach { bot ->
                    item(key = bot.profile) {
                        val b = model.botFor(bot.profile)
                        Column {
                            Row(Modifier.padding(start = 36.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                HeadView(b?.let { Head.forBot(it) } ?: Head.default(bot.profile), 22.dp); Spacer(Modifier.width(8.dp))
                                Text(model.ownerName(bot.profile), style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
                            }
                            MoreGroup {
                                bot.chats.forEachIndexed { ci, chat ->
                                    if (ci > 0) RowDivider(16)
                                    val openIt = chat.sessionId?.let { sid -> { openChat(sid, bot.profile, chat.title) } }
                                    Row(Modifier.fillMaxWidth().let { m -> openIt?.let { m.tap(onClick = it) } ?: m }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.ChatBubbleOutline, null, tint = HQColors.label2, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                                        Text(chat.title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, maxLines = 2, modifier = Modifier.weight(1f))
                                        if (openIt != null) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
                                    }
                                    chat.rows.forEach { row ->
                                        val r = row.record
                                        Row(Modifier.fillMaxWidth().let { m -> openIt?.let { m.tap(onClick = it) } ?: m }
                                            .padding(start = (16 + row.indent * 16).dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            when (r.status) {
                                                SpawnStatus.RUNNING -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                                                SpawnStatus.QUEUED -> Icon(Icons.Filled.Schedule, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
                                                SpawnStatus.DONE -> Icon(Icons.Filled.CheckCircle, null, tint = SysColors.green(net.sitekings.hermeshq.ui.LocalHQDark.current), modifier = Modifier.size(20.dp))
                                                SpawnStatus.FAILED -> Icon(Icons.Filled.Error, null, tint = HQColors.red, modifier = Modifier.size(20.dp))
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(r.goal ?: "Subagent", style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                Text(SpawnTree.detail(r, now), style = HQType.footnote, color = if (r.status == SpawnStatus.FAILED) HQColors.red else HQColors.label2, maxLines = 2)
                                            }
                                            if (openIt != null) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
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
}
