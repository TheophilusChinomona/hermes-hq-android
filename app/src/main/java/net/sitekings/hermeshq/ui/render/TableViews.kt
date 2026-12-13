package net.sitekings.hermeshq.ui.render

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.render.MathText
import net.sitekings.hermeshq.chat.render.TableData
import net.sitekings.hermeshq.chat.render.TablePage
import net.sitekings.hermeshq.chat.render.TableText
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.Markdown
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQSheetColors
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File

private val cellPadH = 10.dp
private val cellPadV = 6.dp
/** The widest a column grows before its words wrap, in dp. */
private const val CELL_MAX = 260f

/** Column widths for a table: natural, squeezed to [available] when that keeps short cells whole, else natural (scrolls). */
private fun columnWidths(
    rows: List<List<String>>, columns: Int, available: Float, density: Float, measure: (String, Boolean) -> Pair<Float, Float>,
): Pair<List<Float>, Boolean> {
    val cells = rows.mapIndexed { r, row -> (0 until columns).map { c -> measure(row.getOrElse(c) { "" }, r == 0) } }
    val natural = (0 until columns).map { c -> minOf(CELL_MAX * density, cells.maxOf { it[c].first }) }
    val minimum = (0 until columns).map { c -> cells.maxOf { it[c].second } }
    if (natural.sum() <= available) return natural to true
    val fitted = TableData.fit(natural, minimum, available)
    val squeezes = TableData.squeezeBreaksShortCells(cells.map { r -> r.map { it.first } }, natural, fitted)
    return if (squeezes || fitted.sum() > available + 0.5f) natural to false else fitted to true
}

/** A cell's words: inline Markdown and formulas, links tappable. */
@Composable
private fun cellText(raw: String, formulas: List<MathText.Taken>): AnnotatedString {
    val colors = LocalChatColors.current
    return Markdown.inline(raw, MaterialTheme.colorScheme.primary, colors.codeBackground, false, formulas)
}

/**
 * A reply's table (upstream Transcript table card): columns fitted to the bubble when the words allow, numbers on the
 * right, a footer counting rows and columns with an Expand mark; a tap opens the table page.
 */
@Composable
fun TableCard(table: Markdown.Block.Table, color: Color, formulas: List<MathText.Taken>) {
    val colors = LocalChatColors.current
    val source = remember(table, formulas) { table.rows.map { r -> r.map { MathText.restore(it, formulas) } } }
    val page = remember(source, table.caption, table.alignments) { TablePage(source, table.caption, table.alignments) }
    val columns = page.columns
    if (columns == 0) return
    var open by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val d = LocalDensity.current
    val style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, color = color)
    val shape = RoundedCornerShape(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = with(d) { maxWidth.toPx() }
        val pad = with(d) { (cellPadH * 2).toPx() }
        val (widths, fits) = remember(table, available) {
            columnWidths(table.rows, columns, available, d.density) { text, header ->
                val s = if (header) style.copy(fontWeight = FontWeight.SemiBold) else style
                val words = Markdown.plain(text)
                val line = measurer.measure(words, s, softWrap = false, maxLines = 1).size.width + pad
                val longest = words.split(' ').maxOfOrNull { measurer.measure(it, s, softWrap = false, maxLines = 1).size.width.toFloat() } ?: 0f
                line to (longest + pad)
            }
        }
        Column(Modifier.clip(shape).border(0.5.dp, HQColors.separator, shape).background(colors.codeBackground.copy(alpha = 0.45f)).tap { open = true }
            .semantics { contentDescription = "Table, ${page.titles.second}. Opens the table." }) {
            Column(if (fits) Modifier else Modifier.horizontalScroll(rememberScrollState())) {
                table.rows.forEachIndexed { r, row ->
                    Row(Modifier.height(IntrinsicSize.Min).then(if (fits) Modifier.fillMaxWidth() else Modifier)
                        .then(if (r == 0) Modifier.background(colors.codeBackground) else Modifier)) {
                        (0 until columns).forEach { c ->
                            val align = page.alignment(c)
                            Text(
                                cellText(row.getOrElse(c) { "" }, formulas), style = style,
                                fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal,
                                textAlign = when (align) { TableData.Alignment.RIGHT -> TextAlign.End; TableData.Alignment.CENTER -> TextAlign.Center; else -> TextAlign.Start },
                                modifier = Modifier.width(with(d) { widths[c].toDp() }).fillMaxHeight().padding(horizontal = cellPadH, vertical = cellPadV),
                            )
                        }
                    }
                    if (r < table.rows.size - 1) Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator.copy(alpha = 0.5f)))
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator))
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                val body = page.rows.size - 1
                Text("$body ${if (body == 1) "row" else "rows"} · $columns ${if (columns == 1) "column" else "columns"}",
                    style = HQType.caption1, color = colors.secondaryText, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.OpenInFull, "Expand", tint = colors.secondaryText, modifier = Modifier.size(14.dp))
            }
        }
    }
    if (open) TableSheet(page, formulas) { open = false }
}

private fun toast(ctx: Context, words: String) = Toast.makeText(ctx, words, Toast.LENGTH_SHORT).show()

/** The cell's first link, if it has one (Open Link in the cell's menu). */
private fun firstLink(text: AnnotatedString): String? =
    text.getLinkAnnotations(0, text.length).firstNotNullOfOrNull { (it.item as? LinkAnnotation.Url)?.url }

/**
 * The table page (upstream `TableSheetController`): the caption as title over its counts, tap a header to sort
 * (ascending, descending, back), search from eight rows, fit to screen or scroll with the first column held, the share
 * menu (Markdown, CSV, CSV file), hold a cell for its menu, and Copy as Text at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TableSheet(page: TablePage, formulas: List<MathText.Taken> = emptyList(), onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf(page.query) }
    var shareMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val d = LocalDensity.current
    val style = HQType.subheadline.copy(color = HQColors.label)
    var fitWanted by remember { mutableStateOf<Boolean?>(null) }
    fun copy(text: String?, done: String = TablePage.COPIED_TITLE) {
        if (text.isNullOrEmpty()) { toast(ctx, TableText.FAILURE); return }
        clipboard.setText(AnnotatedString(text)); toast(ctx, done)
    }
    HQSheet(onDismissRequest = onClose) {
        val (title, subtitle) = remember(revision) { page.titles }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap(onClick = onClose).semantics { contentDescription = "Close" }.align(Alignment.CenterStart), Alignment.Center) {
                Icon(Icons.Rounded.Close, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.align(Alignment.Center).padding(horizontal = 104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = HQType.caption1, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap { shareMenu = true }.semantics { contentDescription = "Share" }, Alignment.Center) {
                        Icon(Icons.Rounded.IosShare, null, tint = HQColors.label, modifier = Modifier.size(20.dp))
                    }
                    HQMenu(shareMenu, { shareMenu = false }) {
                        HQMenuItem("Copy as Markdown", Icons.Rounded.ContentCopy) { shareMenu = false; copy(page.markdown()) }
                        HQMenuItem("Copy as CSV", Icons.Rounded.ContentCopy) { shareMenu = false; copy(page.csv()) }
                        HQMenuItem("Share CSV File…", Icons.Rounded.IosShare) {
                            shareMenu = false
                            scope.launch {
                                val name = (page.caption?.let { Regex("[^A-Za-z0-9 _-]").replace(it, "").trim().take(60) }?.ifEmpty { null } ?: "Table") + ".csv"
                                val file = runCatching {
                                    withContext(Dispatchers.IO) {
                                        val dir = File(ctx.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
                                        File(dir, name).apply { writeText(page.csv()) }
                                    }
                                }.getOrNull()
                                if (file != null) MediaIntents.share(ctx, file, name) else toast(ctx, "Couldn’t share the table.")
                            }
                        }
                    }
                }
                Box {
                    Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap { moreMenu = true }.semantics { contentDescription = "More" }, Alignment.Center) {
                        Icon(Icons.Rounded.MoreHoriz, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
                    }
                    HQMenu(moreMenu, { moreMenu = false }) {
                        HQMenuItem("Fit to Screen", checked = fitWanted != false) { moreMenu = false; fitWanted = fitWanted == false }
                        HQMenuItem("Original Order", enabled = page.sort != null) { moreMenu = false; page.setSort(null); revision++ }
                        HQMenuDivider()
                        val header = page.rows.firstOrNull().orEmpty()
                        (0 until page.columns).forEach { c ->
                            val name = TableText.cell(header.getOrElse(c) { "" }).ifEmpty { "Column ${c + 1}" }
                            val now = page.sort?.takeIf { it.column == c }
                            HQMenuItem("Sort By $name", checked = now != null,
                                trailingIcon = now?.let { if (it.ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward }) {
                                moreMenu = false; page.setSort(TablePage.Sort(c, now?.ascending?.not() ?: true)); revision++
                            }
                        }
                    }
                }
            }
        }
        if (page.searchable) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                HQTextField(query, { query = it; page.search(it); revision++ }, placeholder = "Search", modifier = Modifier.fillMaxWidth())
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 16.dp, vertical = 8.dp)) {
            val available = with(d) { maxWidth.toPx() }
            val pad = with(d) { (cellPadH * 2).toPx() }
            val shown = remember(revision) { page.shownRows }
            val (widths, canFit) = remember(page.rows, available) {
                columnWidths(page.rows, page.columns, available, d.density) { text, header ->
                    val s = if (header) style.copy(fontWeight = FontWeight.SemiBold) else style
                    val line = measurer.measure(text, s, softWrap = false, maxLines = 1).size.width + pad
                    val longest = text.split(' ').maxOfOrNull { measurer.measure(it, s, softWrap = false, maxLines = 1).size.width.toFloat() } ?: 0f
                    line to (longest + pad)
                }
            }
            val fitted = (fitWanted ?: canFit) && canFit
            val natural = remember(page.rows, available) {
                (0 until page.columns).map { c -> minOf(CELL_MAX * 1.4f * d.density, page.rows.maxOf { r ->
                    measurer.measure(r.getOrElse(c) { "" }, style.copy(fontWeight = FontWeight.SemiBold), softWrap = false, maxLines = 1).size.width + pad
                }) }
            }
            val use = if (fitted) widths else natural
            val scroll = rememberScrollState()
            val shape = RoundedCornerShape(12.dp)
            LazyColumn(Modifier.fillMaxWidth().clip(shape).border(0.5.dp, HQColors.separator, shape).background(HQSheetColors.card)) {
                itemsIndexed(shown, key = { i, _ -> if (i == 0) -1 else page.order[i - 1] }) { i, row ->
                    TableSheetRow(page, row, i, use, fitted, scroll, style, formulas, onSort = { c -> page.cycleSort(c); revision++ },
                        onMenu = { c, action ->
                            when (action) {
                                CellAction.COPY -> copy(TableText.cell(row.getOrElse(c) { "" }))
                                CellAction.ROW -> copy(TableText.text(listOf(row)))
                                CellAction.COLUMN -> copy(page.columnText(c))
                                CellAction.ASC -> { page.setSort(TablePage.Sort(c, true)); revision++ }
                                CellAction.DESC -> { page.setSort(TablePage.Sort(c, false)); revision++ }
                                CellAction.LINK -> Markdown.inline(row.getOrElse(c) { "" }, Color.Unspecified, Color.Unspecified).let { firstLink(it) }?.let { runCatching { uri.openUri(it) } }
                            }
                        })
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).background(MaterialTheme.colorScheme.primary)
                .tap { copy(page.text()) }.semantics { contentDescription = TablePage.COPY_TITLE }, Alignment.Center) {
                Text(TablePage.COPY_TITLE, style = HQType.headline, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

private enum class CellAction { COPY, ROW, COLUMN, ASC, DESC, LINK }

@Composable
private fun TableSheetRow(
    page: TablePage, row: List<String>, index: Int, widths: List<Float>, fitted: Boolean,
    scroll: androidx.compose.foundation.ScrollState, style: TextStyle, formulas: List<MathText.Taken>,
    onSort: (Int) -> Unit, onMenu: (Int, CellAction) -> Unit,
) {
    val d = LocalDensity.current
    val header = index == 0
    val colors = LocalChatColors.current
    @Composable
    fun cell(c: Int) {
        var menu by remember { mutableStateOf(false) }
        val raw = row.getOrElse(c) { "" }
        val text = cellText(raw, formulas)
        val align = page.alignment(c)
        val sort = page.sort?.takeIf { header && it.column == c }
        Box(Modifier.width(with(d) { widths[c].toDp() }).fillMaxHeight()
            .then(if (header) Modifier.background(colors.codeBackground) else Modifier)
            .combinedTap(onClick = { if (header) onSort(c) }, onLongClick = { menu = true })) {
            Row(Modifier.padding(horizontal = cellPadH, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = style, fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = when (align) { TableData.Alignment.RIGHT -> TextAlign.End; TableData.Alignment.CENTER -> TextAlign.Center; else -> TextAlign.Start },
                    modifier = Modifier.weight(1f, fill = true))
                if (sort != null) {
                    Spacer(Modifier.width(2.dp))
                    Icon(if (sort.ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, null, tint = HQColors.label2, modifier = Modifier.size(12.dp))
                }
            }
            HQMenu(menu, { menu = false }) {
                val link = firstLink(Markdown.inline(raw, Color.Unspecified, Color.Unspecified))
                if (link != null) HQMenuItem("Open Link", Icons.Rounded.OpenInNew) { menu = false; onMenu(c, CellAction.LINK) }
                if (header) {
                    HQMenuItem("Sort Ascending", Icons.Rounded.ArrowUpward) { menu = false; onMenu(c, CellAction.ASC) }
                    HQMenuItem("Sort Descending", Icons.Rounded.ArrowDownward) { menu = false; onMenu(c, CellAction.DESC) }
                    HQMenuDivider()
                }
                val words = TableText.cell(raw)
                if (words.isNotEmpty()) HQMenuItem("Copy “${if (words.length > 24) words.take(23) + "…" else words}”", Icons.Rounded.ContentCopy) { menu = false; onMenu(c, CellAction.COPY) }
                HQMenuItem("Copy Row", Icons.Rounded.ContentCopy) { menu = false; onMenu(c, CellAction.ROW) }
                HQMenuItem("Copy Column", Icons.Rounded.ContentCopy) { menu = false; onMenu(c, CellAction.COLUMN) }
            }
        }
    }
    Column {
        Row(Modifier.height(IntrinsicSize.Min)) {
            if (fitted) {
                (0 until page.columns).forEach { cell(it) }
            } else {
                // The first column holds still while the others scroll (every row shares one scroll position).
                cell(0)
                Box(Modifier.width(0.5.dp).fillMaxHeight().background(HQColors.separator))
                Row(Modifier.horizontalScroll(scroll)) { (1 until page.columns).forEach { cell(it) } }
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator.copy(alpha = 0.6f)))
    }
}
