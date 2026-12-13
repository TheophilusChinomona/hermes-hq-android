package net.sitekings.hermeshq.ui.more
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import androidx.compose.material.icons.outlined.Refresh
import net.sitekings.hermeshq.ui.kit.HQSheet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.StarFilter
import net.sitekings.hermeshq.more.StarGraph
import net.sitekings.hermeshq.more.StarLayout
import net.sitekings.hermeshq.more.StarNode
import net.sitekings.hermeshq.more.StarRules
import net.sitekings.hermeshq.ui.MarkdownText
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarMapScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var profile by rememberSaveable { mutableStateOf("default") }
    var graph by remember { mutableStateOf<StarGraph?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var refreshFailed by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(StarFilter.ALL) }
    var showMap by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var gen by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<StarNode?>(null) }
    LaunchedEffect(profile, gen) {
        val http = model.connection?.http ?: return@LaunchedEffect
        try {
            val g = StarGraph.from(http.json("GET", "/api/learning/graph", MoreWire.profileQuery(profile), timeoutS = 60))
            graph = g; failed = null; refreshFailed = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (graph != null) refreshFailed = true
            else {
                val missing = profile == "default" && (MoreWire.isMissingRoute(e) || e is StarGraph.Companion.Unreadable)
                failed = if (missing) MoreWire.olderHermes else MoreWire.reason(e)
                if (missing) MoreState.forModel(model)?.markMissing("star-map", true)
            }
        }
    }
    val bots = model.roster.value.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    MorePage("Star Map", onBack, actions = {
        Box {
            GlassCircleButton(Icons.AutoMirrored.Filled.Sort, "Filter") { if (graph != null) menu = true }
            HQMenu(menu, { menu = false }) {
                StarFilter.entries.forEach { f -> HQMenuItem(f.title, checked = f == filter) { filter = f; menu = false } }
                HQMenuDivider()
                HQMenuItem("Refresh", Icons.Outlined.Refresh) { menu = false; gen++ }
            }
        }
    }) {
        val g = graph
        if (g != null || bots.size > 1) Column(Modifier.padding(horizontal = 16.dp)) {
            if (bots.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bots.forEach { b -> HQChip(b.name, b.profile == profile) { if (profile != b.profile) { profile = b.profile; graph = null; failed = null } } }
            }
            if (g != null) {
                Row(Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(CircleShape).background(HQColors.fill3).padding(3.dp)) {
                    listOf(true to "Map", false to "List").forEach { (m, t) ->
                        Box(Modifier.weight(1f).height(32.dp).clip(CircleShape).background(if (showMap == m) HQColors.glass else Color.Transparent).tap { showMap = m }, Alignment.Center) {
                            Text(t, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
                        }
                    }
                }
                val secs = StarRules.sections(g.nodes, filter)
                Text(StarRules.subtitle(secs.sumOf { it.rows.size }, secs.size), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                if (refreshFailed) Text("Couldn’t refresh. Showing the last map.", style = HQType.footnote, color = HQColors.red)
            }
        }
        when {
            g == null && failed != null -> FailedState("Couldn’t Load Star Map", "Star Map", failed!!) { failed = null; gen++ }
            g == null -> PageState("Loading…", spinner = true)
            g.isEmpty -> PageState("Nothing Learned Yet", "As Hermes builds skills and memories for your work, they appear here.", Icons.Filled.AutoAwesome)
            filter != StarFilter.ALL && g.nodes.none { filter.keeps(it) } -> PageState("No ${filter.title} Skills", "Nothing here matches this filter yet.") {
                Spacer(Modifier.height(12.dp)); GlassTextButton("Show All", tint = HQColors.tint) { filter = StarFilter.ALL }
            }
            showMap -> StarCanvas(g, filter) { open = it }
            else -> StarList(g, filter) { open = it }
        }
    }
    open?.let { node ->
        HQSheet(onDismissRequest = { open = null }) { NodeSheet(model, profile, node) }
    }
}

@Composable
private fun StarList(g: StarGraph, filter: StarFilter, onOpen: (StarNode) -> Unit) {
    val sections = remember(g, filter) { StarRules.sections(g.nodes, filter) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
        sections.forEach { s ->
            item(key = "c:" + s.category) {
                MoreGroup(header = s.header) {
                    s.rows.forEachIndexed { i, n ->
                        if (i > 0) RowDivider(16)
                        Row(Modifier.fillMaxWidth().tap { onOpen(n) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(n.label, style = HQType.body, color = HQColors.label)
                                Text(StarRules.usedLine(n.useCount), style = HQType.footnote, color = HQColors.label2)
                            }
                            if (n.pinned) Icon(Icons.Filled.PushPin, "Pinned", tint = HQColors.label2, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (filter == StarFilter.ALL && g.memory.isNotEmpty()) item {
            MoreGroup(header = "Memory") {
                g.memory.forEachIndexed { i, m ->
                    if (i > 0) RowDivider(16)
                    var unfolded by remember(m.id) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (m.title.isNotEmpty()) Text(m.title, style = HQType.headline, color = HQColors.label, maxLines = if (unfolded) Int.MAX_VALUE else 2)
                        if (m.body.isNotEmpty() && m.body != m.title) Text(m.body, style = HQType.subheadline, color = HQColors.label2, maxLines = if (unfolded) Int.MAX_VALUE else 4)
                        if (StarRules.folds(m.body)) Text(if (unfolded) "Show Less" else "Show More", style = HQType.subheadline, color = HQColors.tint,
                            modifier = Modifier.padding(top = 6.dp).tap { unfolded = !unfolded })
                    }
                }
            }
        }
    }
}

/** The map: clusters on a ring, pinch to zoom, drag to pan, tap a star for its sheet. */
@Composable
private fun StarCanvas(g: StarGraph, filter: StarFilter, onOpen: (StarNode) -> Unit) {
    val layout = remember(g, filter) { StarLayout.layout(g.nodes.filter { filter.keeps(it) }, g.edges) }
    val colors = remember(g) { StarLayout.colors(g.nodes.map { it.category }.toSet()) }
    val measurer = rememberTextMeasurer()
    var scale by remember(layout) { mutableStateOf(0f) }
    var center by remember(layout) { mutableStateOf(Offset((layout.minX + layout.maxX).toFloat() / 2, (layout.minY + layout.maxY).toFloat() / 2)) }
    val label = HQColors.label; val label2 = HQColors.label2
    Box(Modifier.fillMaxSize().padding(bottom = TabBarClearance)) {
        Canvas(Modifier.fillMaxSize()
            .pointerInput(layout) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val density = this.density
                    val s = (scale * zoom).coerceIn(0.05f, 4f)
                    scale = s
                    center -= pan / (s * density)
                }
            }
            .pointerInput(layout) {
                detectTapGestures { p ->
                    val d = this.density
                    val wx = (p.x - size.width / 2f) / (scale * d) + center.x
                    val wy = (p.y - size.height / 2f) / (scale * d) + center.y
                    StarLayout.hit(layout.stars, wx.toDouble(), wy.toDouble(), 22.0 / scale)?.let { onOpen(layout.stars[it].node) }
                }
            }) {
            val d = density
            if (scale == 0f) {
                val fitW = (size.width / d).toDouble(); val fitH = (size.height / d).toDouble()
                scale = StarLayout.fit(layout.maxX - layout.minX, layout.maxY - layout.minY, fitW, fitH, 12.0).coerceIn(0.05, 1.0).toFloat()
            }
            val s = scale * d
            fun screen(x: Double, y: Double) = Offset(((x - center.x) * s + size.width / 2).toFloat(), ((y - center.y) * s + size.height / 2).toFloat())
            val calm = if (layout.edges.size <= 250) 1f else maxOf(0.3f, kotlin.math.sqrt(250f / layout.edges.size))
            layout.edges.take(1500).forEach { (a, b) ->
                val p = layout.stars[a].point; val q = layout.stars[b].point
                drawLine(label2.copy(alpha = 0.25f * calm), screen(p.x, p.y), screen(q.x, q.y), strokeWidth = 1f)
            }
            layout.stars.forEach { st ->
                val c = Color(StarLayout.PALETTE[StarLayout.slotFor(st.node.category, colors)])
                val r = (StarLayout.starRadius(st.radius, scale.toDouble()) * d).toFloat()
                val p = screen(st.point.x, st.point.y)
                if (st.node.useCount > 0 && layout.stars.size <= 500) drawCircle(c.copy(alpha = 0.16f), r * 1.9f, p)
                drawCircle(c, r, p)
                if (st.node.pinned && r >= 2 * d) drawCircle(label.copy(alpha = 0.7f), r + 2.5f * d, p, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
            layout.clusters.forEach { cl ->
                val lp = cl.labelPoint
                drawLabel(measurer, cl.title, screen(lp.x, lp.y), cl.side.x.toFloat(), cl.side.y.toFloat(), label2)
            }
            if (scale > 1.6f) layout.stars.sortedByDescending { it.node.useCount }.take(60).forEach { st ->
                val p = screen(st.point.x, st.point.y)
                val name = if (st.node.label.length > 24) st.node.label.take(23) + "…" else st.node.label
                val m = measurer.measure(name, HQType.caption2.copy(color = label.copy(alpha = 0.9f)))
                drawText(m, topLeft = Offset(p.x - m.size.width / 2f, p.y + st.radius.toFloat() * s + 3 * d))
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLabel(measurer: TextMeasurer, text: String, at: Offset, sx: Float, sy: Float, color: Color) {
    val m = measurer.measure(text, HQType.caption1.copy(fontWeight = FontWeight.SemiBold, color = color))
    val ax = 0.5f - sx * 0.5f; val ay = 0.5f - sy * 0.5f
    drawText(m, topLeft = Offset(at.x - m.size.width * ax, at.y - m.size.height * ay))
}

@Composable
private fun NodeSheet(model: AppModel, profile: String, node: StarNode) {
    var content by remember(node.id) { mutableStateOf<String?>(null) }
    var error by remember(node.id) { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) }
    LaunchedEffect(node.id, gen) {
        val http = model.connection?.http ?: return@LaunchedEffect
        try {
            content = StarGraph.stripFrontMatter(StarGraph.nodeContent(http.json("GET", "/api/learning/node", listOf("id" to node.id) + MoreWire.profileQuery(profile), timeoutS = 30)))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            error = if ((e as? net.sitekings.hermeshq.net.GatewayError)?.status == 404) "This is no longer in the map." else "Couldn’t load this."
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
        Text(node.label, style = HQType.title2, color = HQColors.label)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOfNotNull(StarRules.kindWord(node), net.sitekings.hermeshq.more.DisplayName.title(node.category), net.sitekings.hermeshq.more.DisplayName.title(node.state), if (node.pinned) "Pinned" else null)
                .forEach { Pill(it) }
        }
        val quiet = listOfNotNull(if (!node.isMemory) StarRules.usedLine(node.useCount) else null, StarRules.createdByWord(node.createdBy)?.let { "Created by $it" })
        if (quiet.isNotEmpty()) Text(quiet.joinToString(" · "), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer).padding(14.dp)) {
            when {
                error != null -> {
                    Text(error!!, style = HQType.subheadline, color = HQColors.label2)
                    if (error == "Couldn’t load this.") Text("Try Again", style = HQType.subheadline, color = HQColors.tint, modifier = Modifier.padding(top = 6.dp).tap { error = null; gen++ })
                }
                content == null -> Row(verticalAlignment = Alignment.CenterVertically) { net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Loading…", color = HQColors.label2) }
                else -> MarkdownText(content!!, HQColors.label)
            }
        }
    }
}
