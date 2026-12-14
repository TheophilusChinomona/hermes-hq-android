package net.sitekings.hermeshq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.appendInlineContent
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaRefs
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.chat.render.LinkPreviewParsing
import net.sitekings.hermeshq.chat.render.MathText
import net.sitekings.hermeshq.chat.render.MermaidParser
import net.sitekings.hermeshq.chat.render.TableData
import net.sitekings.hermeshq.ui.render.InlineMathText
import net.sitekings.hermeshq.ui.render.LinkChip
import net.sitekings.hermeshq.ui.render.MathBlock
import net.sitekings.hermeshq.ui.render.MermaidCard
import net.sitekings.hermeshq.ui.render.PageCard
import net.sitekings.hermeshq.ui.render.TableCard
import net.sitekings.hermeshq.ui.render.VideoCard
import net.sitekings.hermeshq.ui.attachments.ReplyMedia
import net.sitekings.hermeshq.ui.attachments.rememberMediaLinkHandler

/** The Markdown subset replies use (spec 03 §9): fences, headings, lists, quotes, tables, inline styles, links. */
object Markdown {

    sealed class Block {
        data class Paragraph(val text: String) : Block()
        data class Heading(val level: Int, val text: String) : Block()
        data class Code(val lang: String, val code: String) : Block()
        data class Quote(val text: String, val alert: String?) : Block()
        data class ListItem(val marker: String, val text: String, val depth: Int, val checked: Boolean?) : Block()
        /** A table, its columns' declared sides (`:---:`, `---:`) and the caption that introduces it (upstream TableData). */
        data class Table(
            val rows: List<List<String>>,
            val alignments: List<TableData.Alignment> = emptyList(),
            val caption: String? = null,
        ) : Block()
        data object Rule : Block()
    }

    private val thinkTags = Regex("""(?s)<(think|thinking|reasoning|thought|reasoning_scratchpad|scratchpad|analysis)>.*?</\1>\s*""")
    private val openThink = Regex("""(?s)^\s*<(think|thinking|reasoning|thought|analysis)>.*$""")
    private val previewMarker = Regex("""\[Preview:[^\]]*\]\(#preview[^)]*\)""")
    private val media = Regex("""MEDIA:\s*[`"']?(/[^\s`"']+|[A-Za-z]:\\[^\s`"']+)[`"']?""")
    /** `::preview{file="…"}` alone on a line: an HTML page to show as a page card (upstream PageCardView). */
    private val previewDirective = Regex("""(?m)^\s*::preview\{([^}\n]*)\}\s*$""")
    private val previewAttribute = Regex("""(?:^|\s)(?:file|src|path)\s*=\s*(?:"([^"\n]+)"|'([^'\n]+)'|(\S+))""")

    /** The file a `::preview{…}` directive names, when it looks like a path at all. */
    fun previewPath(attributes: String): String? {
        val g = previewAttribute.find(attributes)?.groups ?: return null
        val path = (g[1] ?: g[2] ?: g[3])?.value?.trim().orEmpty()
        return path.takeIf { it.contains('/') || it.contains('\\') || Regex("""\.[^.]""").containsMatchIn(it) }
    }

    /** A page the chat shows as a page card rather than a file row. */
    fun isPage(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("html", "htm")

    fun preprocess(src: String, streaming: Boolean): String {
        var s = thinkTags.replace(src, "")
        if (streaming || s.trimStart().startsWith("<")) s = openThink.replace(s, "")
        s = previewMarker.replace(s, "")
        s = previewDirective.replace(s) { m ->
            val path = previewPath(m.groupValues[1]) ?: return@replace m.value
            val name = path.substringAfterLast('/').substringAfterLast('\\')
            "\n[Page: $name](#media:${java.net.URLEncoder.encode(path, "UTF-8")})\n"
        }
        s = media.replace(s) { m ->
            val path = m.groupValues[1].trimEnd('.', ',', ';', ':', '!', '?')
            val name = path.substringAfterLast('/').substringAfterLast('\\')
            val kind = when (name.substringAfterLast('.', "").lowercase()) {
                "png", "jpg", "jpeg", "gif", "webp", "heic" -> "Image"
                "mp4", "mov", "m4v", "webm" -> "Video"
                "mp3", "m4a", "wav", "ogg", "opus" -> "Audio"
                "html", "htm" -> "Page"
                else -> "File"
            }
            "[$kind: $name](#media:${java.net.URLEncoder.encode(path, "UTF-8")})"
        }
        return s
    }

    fun parse(src: String): List<Block> {
        val lines = src.replace("\r\n", "\n").split('\n')
        val out = ArrayList<Block>()
        val para = StringBuilder()
        fun flushPara() { if (para.isNotBlank()) out += Block.Paragraph(para.toString().trimEnd()); para.clear() }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimStart()
            val fence = Regex("^(```+|~~~+)\\s*([\\w+#.-]*)").find(trimmed)
            when {
                fence != null -> {
                    flushPara()
                    val marker = fence.groupValues[1]
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(marker)) { code.append(lines[i]).append('\n'); i++ }
                    val body = code.toString().trimEnd('\n')
                    if (body.isNotBlank()) out += Block.Code(fence.groupValues[2], body)
                }
                trimmed.isEmpty() -> flushPara()
                Regex("^#{1,6}\\s").containsMatchIn(trimmed) -> {
                    flushPara()
                    val level = trimmed.takeWhile { it == '#' }.length
                    out += Block.Heading(level, trimmed.drop(level).trim().trimEnd('#').trim())
                }
                Regex("^(\\*\\s*){3,}$|^(-\\s*){3,}$|^(_\\s*){3,}$").matches(trimmed) -> { flushPara(); out += Block.Rule }
                trimmed.startsWith(">") -> {
                    flushPara()
                    val q = StringBuilder()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) { q.append(lines[i].trimStart().removePrefix(">").removePrefix(" ")).append('\n'); i++ }
                    i--
                    var text = q.toString().trimEnd()
                    val alert = Regex("^\\[!(note|tip|important|warning|caution)]\\s*\\n?", RegexOption.IGNORE_CASE).find(text)
                    if (alert != null) text = text.substring(alert.range.last + 1)
                    out += Block.Quote(text, alert?.groupValues?.get(1)?.lowercase())
                }
                trimmed.startsWith("|") && i + 1 < lines.size && Regex("^\\|?\\s*:?-{2,}").containsMatchIn(lines[i + 1].trim()) -> {
                    flushPara()
                    val rows = ArrayList<List<String>>()
                    rows += cells(trimmed)
                    val alignments = cells(lines[i + 1].trim()).map { c ->
                        when {
                            c.startsWith(":") && c.endsWith(":") -> TableData.Alignment.CENTER
                            c.endsWith(":") -> TableData.Alignment.RIGHT
                            else -> TableData.Alignment.NATURAL
                        }
                    }
                    val caption = when (val before = out.lastOrNull()) {
                        is Block.Heading -> TableData.caption(plain(before.text), lastLineIsHeading = true)
                        is Block.Paragraph -> TableData.caption(plain(before.text))
                        else -> null
                    }
                    i += 2
                    while (i < lines.size && lines[i].trim().startsWith("|")) { rows += cells(lines[i].trim()); i++ }
                    i--
                    out += Block.Table(rows, alignments, caption)
                }
                Regex("^(\\s*)([-*+]|\\d+[.)])\\s+").containsMatchIn(line) -> {
                    flushPara()
                    val m = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$").find(line)!!
                    var text = m.groupValues[3]
                    var checked: Boolean? = null
                    Regex("^\\[([ xX])]\\s+").find(text)?.let { c -> checked = c.groupValues[1] != " "; text = text.substring(c.range.last + 1) }
                    val marker = m.groupValues[2].let { if (it[0].isDigit()) it.dropLast(1) + "." else "•" }
                    // Continuation lines (indented, not a new item) join the item.
                    while (i + 1 < lines.size && lines[i + 1].isNotBlank() && lines[i + 1].startsWith("  ") &&
                        !Regex("^\\s*([-*+]|\\d+[.)])\\s+").containsMatchIn(lines[i + 1])) { text += "\n" + lines[i + 1].trim(); i++ }
                    out += Block.ListItem(marker, text, m.groupValues[1].length / 2, checked)
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
            }
            i++
        }
        flushPara()
        return out
    }

    private fun cells(row: String) = row.trim().removePrefix("|").removeSuffix("|").split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }

    /** Words without their emphasis marks (a caption's title). */
    fun plain(text: String) = text.replace(Regex("""\*\*|__|`|(?<![\w*])\*(?!\s)|(?<!\s)\*(?![\w*])"""), "")

    private val url = Regex("""https?://[^\s<>"'`*]+[^\s<>"'`*.,;:!?。，、；：！？（）「」『』【】《》〈〉)\]]""")

    /**
     * Inline: **bold**, *italic*, ~~strike~~, `code`, [text](url), bare https links. With [mediaLinks], `#media:` and
     * file-path links (and `![alt](path)` images) are tappable links the chat's media handler opens.
     */
    fun inline(
        text: String, linkColor: Color, codeBg: Color, mediaLinks: Boolean = false, math: List<MathText.Taken> = emptyList(),
    ): AnnotatedString = buildAnnotatedString {
        var i = 0
        val s = text.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        while (i < s.length) {
            val rest = s.substring(i)
            when {
                s[i] == MathText.INLINE_OPEN || s[i] == MathText.BLOCK_OPEN -> {
                    val close = s.indexOf(MathText.CLOSE, i + 1)
                    val taken = if (close > i) s.substring(i + 1, close).toIntOrNull()?.let { math.getOrNull(it) } else null
                    if (taken != null) {
                        val index = s.substring(i + 1, close).toInt()
                        if (net.sitekings.hermeshq.ui.render.mathTree(taken.source, taken.block) != null) {
                            appendInlineContent(net.sitekings.hermeshq.ui.render.inlineMathId(index), taken.written)
                        } else {
                            val readable = MathText.readable(taken.source, taken.block)
                            if (readable != null) append(net.sitekings.hermeshq.ui.render.readableMath(readable, SpanStyle()))
                            else withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 0.9.em())) { append(taken.written) }
                        }
                        i = close + 1; continue
                    }
                }
                rest.startsWith("`") -> {
                    val end = s.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 0.9.em())) { append(s.substring(i + 1, end)) }
                        i = end + 1; continue
                    }
                }
                rest.startsWith("**") || rest.startsWith("__") -> {
                    val m = rest.substring(0, 2)
                    val end = s.indexOf(m, i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inline(s.substring(i + 2, end), linkColor, codeBg, mediaLinks, math)) }
                        i = end + 2; continue
                    }
                }
                rest.startsWith("~~") -> {
                    val end = s.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inline(s.substring(i + 2, end), linkColor, codeBg, mediaLinks, math)) }
                        i = end + 2; continue
                    }
                }
                (rest.startsWith("*") || rest.startsWith("_")) && rest.length > 2 && !rest[1].isWhitespace() &&
                    (i == 0 || !s[i - 1].isLetterOrDigit()) -> {
                    val m = rest[0]
                    val end = s.indexOf(m, i + 1)
                    if (end > i + 1 && !s[end - 1].isWhitespace() && (end + 1 >= s.length || !s[end + 1].isLetterOrDigit())) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(s.substring(i + 1, end), linkColor, codeBg, mediaLinks, math)) }
                        i = end + 1; continue
                    }
                }
                rest.startsWith("[") || rest.startsWith("![") -> {
                    val image = rest.startsWith("!")
                    val m = Regex("^\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)").find(if (image) rest.substring(1) else rest)
                    if (m != null) {
                        val href = m.groupValues[2]
                        val label = m.groupValues[1].ifEmpty { href }
                        if (mediaLinks && MediaRefs.gatewayPath(href) != null) {
                            withLink(LinkAnnotation.Url(href, TextLinkStyles(SpanStyle(color = linkColor)))) { append(label) }
                        } else if (href.startsWith("http://") || href.startsWith("https://")) {
                            withLink(LinkAnnotation.Url(href, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(label) }
                        } else {
                            withStyle(SpanStyle(color = linkColor)) { append(label) }
                        }
                        i += m.value.length + (if (image) 1 else 0); continue
                    }
                }
                rest.startsWith("http://") || rest.startsWith("https://") -> {
                    val m = url.find(rest)
                    if (m != null && m.range.first == 0) {
                        var u = m.value
                        if (u.endsWith(")") && !u.contains("(")) u = u.dropLast(1)
                        withLink(LinkAnnotation.Url(u, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(u) }
                        i += u.length; continue
                    }
                }
                rest.startsWith("\\") && rest.length > 1 && rest[1] in "\\`*_{}[]()#+-.!~|>" -> { append(rest[1]); i += 2; continue }
            }
            append(s[i]); i++
        }
    }

    private fun Double.em() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Em)
}

@Composable
fun MarkdownText(
    text: String, color: Color, streaming: Boolean = false, modifier: Modifier = Modifier,
    linkColor: Color = Color.Unspecified, secondaryColor: Color = Color.Unspecified,
    /** [linked-notes] Each top-level heading as it is placed: its ordinal among the headings, its words, where it is. */
    onHeading: ((index: Int, text: String, at: androidx.compose.ui.layout.LayoutCoordinates) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val link = if (linkColor == Color.Unspecified) MaterialTheme.colorScheme.primary else linkColor
    val secondary = if (secondaryColor == Color.Unspecified) colors.secondaryText else secondaryColor
    // Formulas come out first so Markdown never reads their `_` and `*` (upstream MathText.extract).
    val (blocks, formulas) = remember(text, streaming) {
        val pre = Markdown.preprocess(text, streaming)
        if (pre.length > 200_000) return@remember listOf(Markdown.Block.Paragraph(pre)) to emptyList()
        val taken = MathText.extract(pre)
        val parsed = runCatching { Markdown.parse(taken.text) }.getOrNull()
        if (parsed != null) parsed to taken.formulas else listOf(Markdown.Block.Paragraph(pre)) to emptyList()
    }
    val blockFormula = Regex("^\\s*${MathText.BLOCK_OPEN}(\\d+)${MathText.CLOSE}\\s*$")
    val scale = net.sitekings.hermeshq.ui.chat.LocalChatTextScale.current
    val body = MaterialTheme.typography.bodyLarge.copy(color = color, fontSize = (17 * scale).sp, lineHeight = (22 * scale).sp)
    // In a chat, media links open the viewer or the file (spec 1x-attachments §7.5); elsewhere they stay text.
    val mediaHandler = rememberMediaLinkHandler()
    val media = mediaHandler != null
    CompositionLocalProvider(LocalUriHandler provides (mediaHandler ?: LocalUriHandler.current)) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var headingIndex = 0
        blocks.forEach { b ->
            when (b) {
                is Markdown.Block.Paragraph -> {
                    val display = blockFormula.find(b.text)?.groupValues?.get(1)?.toIntOrNull()?.let { formulas.getOrNull(it) }
                    val only = if (media && display == null) remember(b.text) { MediaRefs.onlyMedia(b.text) } else null
                    val lone = if (media && !streaming && only == null && display == null) remember(b.text) { LinkPreviewParsing.loneWebAddress(b.text) } else null
                    when {
                        display != null -> MathBlock(display.source, color, body.fontSize)
                        only != null && !streaming && only.size == 1 && Markdown.isPage(only[0].name) -> PageCard(only[0])
                        only != null && !streaming && only.all { isVideo(it) } -> only.forEach { VideoCard(it) }
                        only != null -> ReplyMedia(only)
                        lone != null -> LinkChip(lone)
                        else -> InlineMathText(Markdown.inline(b.text, link, colors.codeBackground, media, formulas), body, formulas)
                    }
                }
                is Markdown.Block.Heading -> {
                    val ordinal = headingIndex++
                    InlineMathText(
                        Markdown.inline(b.text, link, colors.codeBackground, media, formulas), formulas = formulas,
                        style = body.copy(fontWeight = FontWeight.SemiBold, fontSize = when (b.level) { 1 -> 20.sp; 2 -> 18.sp; else -> 17.sp }),
                        modifier = Modifier.padding(top = 4.dp).then(
                            if (onHeading != null) Modifier.onGloballyPositioned { onHeading(ordinal, b.text, it) } else Modifier,
                        ),
                    )
                }
                is Markdown.Block.Code -> {
                    val diagram = if (!streaming && MermaidParser.isMermaidLanguage(b.lang)) remember(b.code) { MermaidParser.parse(b.code) } else null
                    if (diagram != null) MermaidCard(diagram) else CodeBlock(b.lang, b.code)
                }
                is Markdown.Block.Quote -> {
                    val alertColor = when (b.alert) {
                        "note" -> Color(0xFF2770D9); "tip" -> Color(0xFF2E7D32); "important" -> Color(0xFF7C3AED)
                        "warning" -> Color(0xFFC77700); "caution" -> Color(0xFFD32F2F); else -> null
                    }
                    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).then(if (alertColor != null) Modifier.clip(RoundedCornerShape(8.dp)).background(alertColor.copy(alpha = 0.12f)) else Modifier)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(alertColor ?: secondary.copy(alpha = 0.5f)))
                        Column(Modifier.padding(start = 10.dp, top = if (alertColor != null) 6.dp else 0.dp, bottom = if (alertColor != null) 6.dp else 0.dp)) {
                            if (b.alert != null) Text(b.alert.replaceFirstChar { it.uppercase() }, color = alertColor ?: color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            MarkdownText(MathText.restore(b.text, formulas), if (alertColor != null) color else secondary,
                                linkColor = link, secondaryColor = secondary)
                        }
                    }
                }
                is Markdown.Block.ListItem -> Row(Modifier.padding(start = (b.depth * 16).dp)) {
                    Text(
                        when (b.checked) { true -> "☑"; false -> "☐"; null -> b.marker },
                        style = body, modifier = Modifier.width(if (b.marker.length > 2) 28.dp else 20.dp),
                    )
                    InlineMathText(Markdown.inline(b.text, link, colors.codeBackground, media, formulas), body, formulas)
                }
                is Markdown.Block.Table -> TableCard(b, color, formulas)
                Markdown.Block.Rule -> Spacer(Modifier.height(4.dp))
            }
        }
    }
    }
}

@Composable
fun CodeBlock(lang: String, code: String) {
    val colors = LocalChatColors.current
    val clipboard = LocalClipboardManager.current
    val dark = LocalHQDark.current
    val label = net.sitekings.hermeshq.chat.CodeLanguage.label(lang)
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1_500); copied = false } }
    val ink = MaterialTheme.colorScheme.onSurface
    val styled = remember(code, label, dark) {
        val palette = if (dark) listOf(Color(0xFFFF7AB2), Color(0xFFFC6A5D), Color(0xFF7F8C98), Color(0xFFD0BF69))
        else listOf(Color(0xFFAD3DA4), Color(0xFFC41A16), Color(0xFF707F8C), Color(0xFF1C00CF))
        androidx.compose.ui.text.buildAnnotatedString {
            append(code)
            net.sitekings.hermeshq.chat.CodeHighlight.spans(code, label).forEach { sp ->
                val c = palette[sp.kind.ordinal]
                addStyle(androidx.compose.ui.text.SpanStyle(color = c, fontWeight = if (sp.kind == net.sitekings.hermeshq.chat.CodeHighlight.Kind.KEYWORD) FontWeight.SemiBold else null), sp.start, sp.end)
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.codeBackground)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label ?: "", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.secondaryText, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable { clipboard.setText(AnnotatedString(code)); copied = true }
                    .padding(horizontal = 8.dp, vertical = 8.dp).semantics { contentDescription = if (copied) "Copied" else "Copy Code" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(
                    if (copied) androidx.compose.material.icons.Icons.Rounded.Check else androidx.compose.material.icons.Icons.Rounded.ContentCopy,
                    null, tint = colors.secondaryText, modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(if (copied) "Copied" else "Copy", fontSize = 12.sp, color = colors.secondaryText)
            }
        }
        SelectionContainer {
            Text(
                styled, fontFamily = FontFamily.Monospace, fontSize = (13 * net.sitekings.hermeshq.ui.chat.LocalChatTextScale.current).sp, lineHeight = (18 * net.sitekings.hermeshq.ui.chat.LocalChatTextScale.current).sp,
                color = ink,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
        }
    }
}

private fun isVideo(a: MessageAttachment) = MediaKinds.kind(a.name) == MediaKinds.Kind.VIDEO
