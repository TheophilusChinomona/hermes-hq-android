package net.sitekings.hermeshq.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.Foreign
import net.sitekings.hermeshq.more.ForeignPage
import net.sitekings.hermeshq.more.ForeignPreview
import net.sitekings.hermeshq.more.ForeignSession
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** Import Sessions (upstream `ForeignSessionsPage`): Claude Code and Codex chats on Hermes's computer, previewed and imported. */
@Composable
fun ImportSessionsScreen(model: AppModel, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    var source by rememberSaveable { mutableStateOf(Foreign.Source.ALL) }
    var rows by remember { mutableStateOf<List<ForeignSession>?>(null) }
    var host by remember { mutableStateOf<String?>(null) }
    var next by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var gen by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<ForeignSession?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler { if (preview != null) preview = null else onBack() }

    suspend fun page(offset: Int): ForeignPage {
        val conn = model.connection ?: throw IllegalStateException("Not connected.")
        return ForeignPage.from(conn.call("session.foreign.list", Foreign.listParams(null, source.wire, offset), 60_000))
    }
    LaunchedEffect(source, gen) {
        try {
            val p = page(0); rows = p.sessions; host = p.host; next = p.nextOffset; failed = null
            MoreState.forModel(model)?.markMissing("import-sessions", false)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            failed = Foreign.scanHelp(e)
            if (MoreWire.isMissingRoute(e)) MoreState.forModel(model)?.markMissing("import-sessions", true)
        }
    }

    preview?.let { p -> ForeignPreviewPage(model, p, { preview = null }, openChat); return }

    MorePage("Import Sessions", onBack) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Foreign.Source.entries.forEach { s -> HQChip(s.title, s == source) { if (s != source) { source = s; rows = null; failed = null } } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(40.dp).glass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = HQColors.label2, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search", style = HQType.body, color = HQColors.label3)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
            }
        }
        val list = rows
        when {
            list == null && failed != null -> PageState("Couldn’t Read Sessions", failed, Icons.Filled.SystemUpdateAlt, retry = { failed = null; gen++ })
            list == null -> PageState("Looking for sessions…", Foreign.readingFrom(host), spinner = true)
            list.isEmpty() -> PageState("No Sessions Found", "Claude Code and Codex chats on ${Foreign.friendlyHost(host).ifEmpty { MoreWire.hostPhrase }} show up here.", Icons.Filled.SystemUpdateAlt)
            else -> {
                val shown = Foreign.filter(list, query)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                    item { Text(Foreign.readingFrom(host), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 36.dp, top = 6.dp)) }
                    item {
                        MoreGroup {
                            if (shown.isEmpty()) NoteRow("No matches.")
                            shown.forEachIndexed { i, r ->
                                if (i > 0) RowDivider(16)
                                Column(Modifier.fillMaxWidth().tap { preview = r }.padding(horizontal = 16.dp, vertical = 11.dp)) {
                                    Text(Foreign.title(r), style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(Foreign.detail(r, source == Foreign.Source.ALL), style = HQType.footnote, color = HQColors.label2, maxLines = 1)
                                    Foreign.excerpt(r)?.let { Text(it, style = HQType.footnote, color = HQColors.label3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                    }
                    if (next != null && query.isBlank()) item {
                        MoreGroup {
                            ActionRow("Load More", busy = loadingMore) {
                                loadingMore = true
                                scope.launch {
                                    try { val p = page(next!!); rows = Foreign.merge(rows ?: emptyList(), p.sessions); next = p.nextOffset }
                                    catch (e: CancellationException) { throw e } catch (_: Exception) { }
                                    loadingMore = false
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForeignPreviewPage(model: AppModel, row: ForeignSession, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    var preview by remember { mutableStateOf<ForeignPreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val title = Foreign.title(row)
    LaunchedEffect(row.id) {
        val conn = model.connection ?: return@LaunchedEffect
        try { preview = ForeignPreview.from(conn.call("session.foreign.preview", Foreign.idParams(null, row.id), 60_000)) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
    }
    MorePage(title, onBack, actions = {
        GlassTextButton(if (preview?.alreadyImported != null) "Open" else "Import", bold = true, tint = HQColors.tint) {
            if (importing) return@GlassTextButton
            val conn = model.connection ?: return@GlassTextButton
            preview?.alreadyImported?.let { openChat(it, "default", title); return@GlassTextButton }
            importing = true; error = null
            scope.launch {
                try {
                    val (id, _) = Foreign.importResult(conn.call("session.foreign.import", Foreign.idParams(null, row.id), 120_000))
                    model.refreshSessions()
                    openChat(id, "default", title)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
                importing = false
            }
        }
    }) {
        val p = preview
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item { Text(Foreign.detail(row, true), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
            error?.let { item { MoreGroup { NoteRow(it, HQColors.red) } } }
            if (importing) item { MoreGroup { NoteRow("Importing…", spinner = true) } }
            when {
                p == null && error == null -> item { PageState("Loading…", spinner = true) }
                p != null -> {
                    p.messages.forEachIndexed { i, (role, text) ->
                        item(key = i) {
                            val mine = role == "user"
                            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                                Text(Foreign.previewText(text), style = HQType.subheadline, color = if (mine) androidx.compose.ui.graphics.Color.White else HQColors.label,
                                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (mine) HQColors.tint else MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 9.dp))
                            }
                        }
                    }
                    if (p.truncated) item { Text("Showing the first ${p.messages.size} of ${p.total} messages.", style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.label2, modifier = Modifier.padding(20.dp)) }
                }
            }
        }
    }
}
