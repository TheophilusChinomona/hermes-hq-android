package net.sitekings.hermeshq.chat.render

/**
 * A Mermaid diagram read from a fenced block (upstream `HermesKit/Chat/MermaidParser`): flowchart/graph, sequence
 * diagram, state diagram and pie. Any other kind (gantt, class, ER, mindmap…) is not drawn: it stays a code block.
 */
data class MermaidDiagram(val source: String, val kind: Kind) {
    enum class Direction { TOP_DOWN, BOTTOM_UP, LEFT_RIGHT, RIGHT_LEFT }
    enum class NodeShape { RECT, ROUNDED, STADIUM, DIAMOND, CIRCLE, CYLINDER, HEXAGON }
    enum class EdgeStyle { SOLID, DASHED, THICK, OPEN }

    data class FlowNode(val id: String, var label: String, var shape: NodeShape, var subgraph: String?)
    data class FlowEdge(val from: String, val to: String, val label: String, val style: EdgeStyle, val directed: Boolean)
    data class FlowSubgraph(val id: String, val title: String)
    data class SequenceMessage(val from: String, val to: String, val text: String, val dashed: Boolean, val openArrow: Boolean)
    data class PieSlice(val label: String, val value: Double)

    sealed class Kind {
        data class Flowchart(val direction: Direction, val nodes: List<FlowNode>, val edges: List<FlowEdge>, val subgraphs: List<FlowSubgraph>) : Kind()
        data class Sequence(val participants: List<String>, val messages: List<SequenceMessage>) : Kind()
        data class State(val nodes: List<FlowNode>, val edges: List<FlowEdge>) : Kind()
        data class Pie(val title: String, val showData: Boolean, val slices: List<PieSlice>) : Kind()
    }

    val kindLabel: String
        get() = when (kind) {
            is Kind.Flowchart -> "Flowchart"
            is Kind.Sequence -> "Sequence Diagram"
            is Kind.State -> "State Diagram"
            is Kind.Pie -> "Pie Chart"
        }
}

private typealias Parsed = Triple<String, String, MermaidDiagram.NodeShape>

object MermaidParser {
    fun isMermaidLanguage(language: String?): Boolean {
        val raw = language?.trim()?.lowercase().orEmpty()
        return raw == "mermaid" || raw == "mmd"
    }

    const val MAX_SOURCE_LENGTH = 60_000
    const val MAX_LINES = 600
    const val MAX_LINE_LENGTH = 1_200
    const val MAX_NODES = 160
    const val MAX_EDGES = 400
    const val MAX_PARTICIPANTS = 16
    const val MAX_MESSAGES = 120
    const val MAX_SLICES = 24
    const val MAX_PIE_VALUE = 1e15

    private val initDirective = Regex("""%%\{[\s\S]*?\}%%""")

    fun parse(source: String): MermaidDiagram? {
        if (source.length > MAX_SOURCE_LENGTH) return null
        var normalized = source.replace("\r\n", "\n")
        if (normalized.contains("%%{")) normalized = initDirective.replace(normalized, "")
        val rawLines = withoutFrontMatter(normalized.split("\n"))
        if (rawLines.size > MAX_LINES) return null
        val lines = rawLines.mapNotNull(::cleanLine)
        val first = lines.firstOrNull() ?: return null
        if (lines.any { it.length > MAX_LINE_LENGTH }) return null
        val lower = first.lowercase()
        if (lower.startsWith("flowchart") || lower.startsWith("graph")) {
            val d = parseFlowchart(lines)
            return if (d.nodes.isNotEmpty() && d.nodes.size <= MAX_NODES && d.edges.size <= MAX_EDGES) MermaidDiagram(source, d) else null
        }
        if (lower.startsWith("sequencediagram")) {
            val d = parseSequence(lines.drop(1))
            return if ((d.participants.isNotEmpty() || d.messages.isNotEmpty()) && d.participants.size <= MAX_PARTICIPANTS &&
                d.messages.size <= MAX_MESSAGES) MermaidDiagram(source, d) else null
        }
        if (lower.startsWith("statediagram")) {
            val d = parseState(lines.drop(1))
            return if (d.nodes.isNotEmpty() && d.nodes.size <= MAX_NODES && d.edges.size <= MAX_EDGES) MermaidDiagram(source, d) else null
        }
        if (lower == "pie" || lower.startsWith("pie ")) {
            val d = parsePie(lines)
            return if (d.slices.isNotEmpty() && d.slices.size <= MAX_SLICES) MermaidDiagram(source, d) else null
        }
        return null
    }

    private fun withoutFrontMatter(lines: List<String>): List<String> {
        val start = lines.indexOfFirst { it.isNotBlank() }
        if (start < 0 || lines[start].trim() != "---") return lines
        val end = (start + 1 until lines.size).firstOrNull { lines[it].trim() == "---" } ?: return lines
        return lines.subList(end + 1, lines.size)
    }

    private fun cleanLine(raw: String): String? {
        var line = raw.trim()
        if (line.isEmpty() || line.startsWith("%%")) return null
        // Inline `%%` comments only outside double-quoted strings.
        var inQuote = false
        var escaped = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuote) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') inQuote = false
            } else if (ch == '"') inQuote = true
            else if (ch == '%' && i + 1 < line.length && line[i + 1] == '%') { line = line.substring(0, i).trim(); break }
            i++
        }
        return line.ifEmpty { null }
    }

    // ---- Flowchart ---------------------------------------------------------------------------------------------------

    private fun parseFlowchart(lines: List<String>): MermaidDiagram.Kind.Flowchart {
        val headerStatements = splitStatements(lines[0])
        val headerParts = (headerStatements.firstOrNull() ?: "").split(Regex("\\s+")).filter { it.isNotEmpty() }
        val direction = when (if (headerParts.size > 1) headerParts[1].uppercase() else "TD") {
            "LR" -> MermaidDiagram.Direction.LEFT_RIGHT
            "RL" -> MermaidDiagram.Direction.RIGHT_LEFT
            "BT" -> MermaidDiagram.Direction.BOTTOM_UP
            else -> MermaidDiagram.Direction.TOP_DOWN
        }
        val body = headerStatements.drop(1) + lines.drop(1)
        val nodes = ArrayList<MermaidDiagram.FlowNode>()
        val nodeIndex = HashMap<String, Int>()
        val edges = ArrayList<MermaidDiagram.FlowEdge>()
        val subgraphs = ArrayList<MermaidDiagram.FlowSubgraph>()
        val stack = ArrayList<String>()
        val empty = MermaidDiagram.Kind.Flowchart(direction, emptyList(), emptyList(), emptyList())

        fun upsert(p: Parsed) {
            val (id, label, shape) = p
            val idx = nodeIndex[id]
            if (idx != null) {
                if (label != id || shape != MermaidDiagram.NodeShape.RECT) { nodes[idx].label = label; nodes[idx].shape = shape }
                if (nodes[idx].subgraph == null && stack.isNotEmpty()) nodes[idx].subgraph = stack.last()
            } else {
                nodeIndex[id] = nodes.size
                nodes += MermaidDiagram.FlowNode(id, label, shape, stack.lastOrNull())
            }
        }

        for (raw in body) {
            for (stmt in splitStatements(raw)) {
                val s = stmt.trim()
                if (s.isEmpty()) continue
                val low = s.lowercase()
                if (listOf("style ", "classdef ", "class ", "linkstyle ", "click ", "direction ").any { low.startsWith(it) }) continue
                if (low.startsWith("subgraph")) {
                    val rest = s.drop("subgraph".length).trim()
                    val id = if (rest.isEmpty()) "sg${subgraphs.size + 1}" else extractSubgraphId(rest)
                    subgraphs += MermaidDiagram.FlowSubgraph(id, extractSubgraphTitle(rest, id))
                    stack += id
                    continue
                }
                if (low == "end") { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1); continue }
                val chain = parseEdgeChain(s, MAX_EDGES - edges.size) ?: return empty
                if (chain.second.isEmpty()) {
                    parseNodeToken(s)?.let(::upsert)
                } else {
                    for (n in chain.first) {
                        upsert(n)
                        if (nodes.size > MAX_NODES) return empty
                    }
                    edges += chain.second
                }
                if (nodes.size > MAX_NODES || edges.size > MAX_EDGES) return empty
            }
        }
        return MermaidDiagram.Kind.Flowchart(direction, nodes, edges, subgraphs)
    }

    private fun splitOutside(text: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inQuote = false
        var escaped = false
        var depth = 0
        for (ch in text) {
            if (inQuote) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') inQuote = false
            } else if (ch == '"') inQuote = true
            else {
                if (ch == '[' || ch == '(' || ch == '{') depth++
                else if (ch == ']' || ch == ')' || ch == '}') depth = maxOf(0, depth - 1)
                else if (ch == sep && depth == 0) { out += cur.toString(); cur.clear(); continue }
            }
            cur.append(ch)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun splitStatements(line: String) = splitOutside(line, ';')

    private fun splitAmpersand(segment: String) = splitOutside(segment, '&').map { it.trim() }.filter { it.isNotEmpty() }

    private fun extractSubgraphId(rest: String): String {
        val bracket = rest.indexOf('[')
        if (bracket >= 0) {
            val prefix = rest.substring(0, bracket).trim()
            if (prefix.isNotEmpty()) return prefix
        }
        return rest.trim('"', '\'', ' ')
    }

    private fun extractSubgraphTitle(rest: String, fallback: String): String {
        val open = rest.indexOf('[')
        val close = rest.lastIndexOf(']')
        if (open in 0 until close) {
            val inner = rest.substring(open + 1, close).trim('"', '\'', ' ')
            if (inner.isNotEmpty()) return inner
        }
        return rest.trim('"', '\'', ' ').ifEmpty { fallback }
    }

    private class RawEdgeOp(val start: Int, val end: Int, val style: MermaidDiagram.EdgeStyle, val directed: Boolean, val label: String)

    private class EdgePattern(val regex: Regex, val style: MermaidDiagram.EdgeStyle, val directed: Boolean, val label: Int?)

    /** Edge operators, most specific first. */
    private val edgePatterns: List<EdgePattern> = run {
        val words = """((?:[^\-\n>|]|-(?!-))+?)"""
        val S = MermaidDiagram.EdgeStyle.SOLID
        val D = MermaidDiagram.EdgeStyle.DASHED
        val T = MermaidDiagram.EdgeStyle.THICK
        val O = MermaidDiagram.EdgeStyle.OPEN
        listOf(
            EdgePattern(Regex("""-\.+\s*([^.\-\n>|]+?)\s*\.+->"""), D, true, 1),
            EdgePattern(Regex("""(?<![=<])==\s*([^=\n>|]+?)\s*={2,}>"""), T, true, 1),
            EdgePattern(Regex("""(?<![-<])--(?!-)\s*$words\s*-{2,}>"""), S, true, 1),
            EdgePattern(Regex("""(?<![-<])--(?!-)\s*$words\s*-{3,}(?!>)"""), O, false, 1),
            EdgePattern(Regex("""<?-\.+->\s*\|([^|\n]*)\|"""), D, true, 1),
            EdgePattern(Regex("""<?={2,}>\s*\|([^|\n]*)\|"""), T, true, 1),
            EdgePattern(Regex("""<?-{2,}>\s*\|([^|\n]*)\|"""), S, true, 1),
            EdgePattern(Regex("""-{3,}\s*\|([^|\n]*)\|"""), O, false, 1),
            EdgePattern(Regex("""<?-\.+->"""), D, true, null),
            EdgePattern(Regex("""-\.+-"""), D, false, null),
            EdgePattern(Regex("""<?={2,}>"""), T, true, null),
            EdgePattern(Regex("""={3,}"""), T, false, null),
            EdgePattern(Regex("""<?-{2,}>"""), S, true, null),
            EdgePattern(Regex("""(?<=\s)[ox]-{2,}[ox](?=\s|$)"""), O, false, null),
            EdgePattern(Regex("""-{2,}[ox](?=\s|$)"""), O, false, null),
            EdgePattern(Regex("""-{3,}"""), O, false, null),
        )
    }

    private fun findEdgeOperators(line: String): List<RawEdgeOp> {
        // Bracketed and quoted spans are masked, so an operator inside a label isn't taken for an edge.
        val clean = StringBuilder(line.length)
        var inQuote = false
        var escaped = false
        var depth = 0
        for (ch in line) {
            var hide = inQuote || depth > 0
            if (inQuote) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') { inQuote = false; hide = true }
            } else if (ch == '"') { inQuote = true; hide = true }
            else if (ch == '[' || ch == '(' || ch == '{') { depth++; hide = true }
            else if (ch == ']' || ch == ')' || ch == '}') { hide = hide || depth > 0; depth = maxOf(0, depth - 1) }
            clean.append(if (hide) '_' else ch)
        }
        val masked = clean.toString()
        val found = ArrayList<RawEdgeOp>()
        val occupied = ArrayList<IntRange>()
        for (p in edgePatterns) {
            for (m in p.regex.findAll(masked)) {
                val r = m.range
                if (occupied.any { it.first <= r.last && r.first <= it.last }) continue
                val label = p.label?.let { g -> m.groups[g]?.range?.let { cleanLabel(line.substring(it.first, it.last + 1)) } } ?: ""
                occupied += r
                found += RawEdgeOp(r.first, r.last + 1, p.style, p.directed, label)
            }
        }
        return found.sortedBy { it.start }
    }

    /** Chained edges (`A[Start] --> B{Check} -->|Yes| C`) and `&` fan-outs. Null when the edge budget overflows. */
    private fun parseEdgeChain(line: String, budget: Int): Pair<List<Parsed>, List<MermaidDiagram.FlowEdge>>? {
        val ops = findEdgeOperators(line)
        if (ops.isEmpty()) return emptyList<Parsed>() to emptyList()
        val segments = ArrayList<String>()
        var cursor = 0
        for (op in ops) { segments += line.substring(cursor, op.start).trim(); cursor = op.end }
        segments += line.substring(cursor).trim()
        val segmentNodes = segments.map { seg -> splitAmpersand(seg).mapNotNull(::parseNodeToken) }
        val all = segmentNodes.flatten()
        val edges = ArrayList<MermaidDiagram.FlowEdge>()
        ops.forEachIndexed { i, op ->
            if (i + 1 >= segmentNodes.size) return@forEachIndexed
            val left = segmentNodes[i].size
            val right = segmentNodes[i + 1].size
            if (left > 0 && right > 0) {
                val remaining = budget - edges.size
                if (remaining <= 0 || left > remaining / right) return null
            }
            for (l in segmentNodes[i]) for (r in segmentNodes[i + 1]) edges += MermaidDiagram.FlowEdge(l.first, r.first, op.label, op.style, op.directed)
        }
        return all to edges
    }

    private fun stripClassSuffix(raw: String): String {
        var inQuote = false
        var escaped = false
        var depth = 0
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (inQuote) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') inQuote = false
            } else if (ch == '"') inQuote = true
            else if (ch == '[' || ch == '(' || ch == '{') depth++
            else if (ch == ']' || ch == ')' || ch == '}') depth = maxOf(0, depth - 1)
            else if (depth == 0 && ch == ':' && raw.startsWith(":::", i)) return raw.substring(0, i).trim()
            i++
        }
        return raw
    }

    private fun matchesDelimiters(rest: String, open: String, close: String): Boolean {
        if (!rest.startsWith(open) || !rest.endsWith(close) || rest.length < open.length + close.length) return false
        val inner = rest.substring(open.length, rest.length - close.length)
        val openChar = open.first()
        val closeChar = close.last()
        if (open.length < 2 || !open.all { it == openChar } || !close.all { it == closeChar }) return true
        var inQuote = false
        var escaped = false
        var balance = 0
        for (ch in inner) {
            if (inQuote) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') inQuote = false
            } else if (ch == '"') inQuote = true
            else if (ch == openChar) balance++
            else if (ch == closeChar) { balance--; if (balance < 0) return false }
        }
        return balance == 0
    }

    private val shapeDelimiters = listOf(
        Triple("(((", ")))", MermaidDiagram.NodeShape.CIRCLE),
        Triple("([", "])", MermaidDiagram.NodeShape.STADIUM),
        Triple("[(", ")]", MermaidDiagram.NodeShape.CYLINDER),
        Triple("[[", "]]", MermaidDiagram.NodeShape.RECT),
        Triple("((", "))", MermaidDiagram.NodeShape.CIRCLE),
        Triple("{{", "}}", MermaidDiagram.NodeShape.HEXAGON),
        Triple("[/", "/]", MermaidDiagram.NodeShape.RECT),
        Triple("[\\", "\\]", MermaidDiagram.NodeShape.RECT),
        Triple("[/", "\\]", MermaidDiagram.NodeShape.RECT),
        Triple("[\\", "/]", MermaidDiagram.NodeShape.RECT),
        Triple("[", "]", MermaidDiagram.NodeShape.RECT),
        Triple("(", ")", MermaidDiagram.NodeShape.ROUNDED),
        Triple("{", "}", MermaidDiagram.NodeShape.DIAMOND),
    )

    private fun parseNodeToken(raw: String): Parsed? {
        val token = stripClassSuffix(raw.trim())
        if (token.isEmpty()) return null
        var idEnd = 0
        while (idEnd < token.length && token[idEnd] !in "[({") idEnd++
        var rawId = token.substring(0, idEnd).trim()
        var rest = token.substring(idEnd).trim()
        // The flag shape, `A>Label]`.
        if (rest.isEmpty() && token.endsWith("]")) {
            val flag = token.indexOf('>')
            if (flag >= 0) { rawId = token.substring(0, flag).trim(); rest = "[" + token.substring(flag + 1) }
        }
        if (rawId.isEmpty()) return null
        if (rest.isEmpty()) return Triple(rawId, rawId, MermaidDiagram.NodeShape.RECT)
        for ((open, close, shape) in shapeDelimiters) {
            if (matchesDelimiters(rest, open, close)) {
                val label = cleanLabel(rest.substring(open.length, rest.length - close.length))
                return Triple(rawId, label.ifEmpty { rawId }, shape)
            }
        }
        return Triple(rawId, rawId, MermaidDiagram.NodeShape.RECT)
    }

    private val tagPattern = Regex("""</?[a-zA-Z][^<>]{0,40}>""")
    private val iconPattern = Regex("""\bfa[bsrl]?:fa-[a-z0-9-]+\s*""")

    /** A label's words as they'd read: quotes off, `<br>` as a line break, tags and icon names out, common entities. */
    internal fun cleanLabel(s: String): String {
        var out = unquote(s)
        if (out.startsWith("`") && out.endsWith("`") && out.length >= 2) out = out.substring(1, out.length - 1)
        for ((entity, ch) in listOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "#quot;" to "\"",
            "&nbsp;" to " ", "#amp;" to "&", "#35;" to "#", "&#39;" to "'", "#lt;" to "<", "#gt;" to ">")) out = out.replace(entity, ch)
        out = tagPattern.replace(out, "")
        out = iconPattern.replace(out, "")
        out = out.replace("**", "")
        return out.split("\n").joinToString("\n") { it.trim() }.trim()
    }

    private fun unquote(s: String): String {
        var out = s.trim()
        if (((out.startsWith("\"") && out.endsWith("\"")) || (out.startsWith("'") && out.endsWith("'"))) && out.length >= 2) {
            out = out.substring(1, out.length - 1)
        }
        for (br in listOf("<br/>", "<br>", "<br />", "<BR/>", "<BR>", "<br >")) out = out.replace(br, "\n")
        return out
    }

    // ---- Sequence diagram ------------------------------------------------------------------------------------------

    private val sequenceArrow = Regex("""^(.+?)\s*(<<-->>|<<->>|-->>|->>|-->|->|--x|-x|--\)|-\))\s*([+-]?[^:]+?)(?:\s*:\s*(.*))?$""")
    private val sequenceSkipped = listOf("note", "activate", "deactivate", "autonumber", "end", "loop", "alt", "else", "opt",
        "par", "and", "critical", "option", "break", "rect", "box", "title", "create", "destroy", "link", "links", "properties", "details")

    private fun parseSequence(lines: List<String>): MermaidDiagram.Kind.Sequence {
        val participants = ArrayList<String>()
        val aliases = HashMap<String, String>()
        val messages = ArrayList<MermaidDiagram.SequenceMessage>()
        fun add(raw: String, display: String? = null): String {
            val id = raw.trim()
            if (!display.isNullOrEmpty()) aliases[id] = display
            val shown = aliases[id] ?: id
            if (shown !in participants) participants += shown
            return shown
        }
        for (line in lines) {
            val low = line.lowercase()
            if (low.startsWith("participant ") || low.startsWith("actor ")) {
                val rest = line.drop(if (low.startsWith("participant ")) 12 else 6).trim()
                val asAt = rest.lowercase().indexOf(" as ")
                if (asAt >= 0) add(rest.substring(0, asAt).trim(), cleanLabel(rest.substring(asAt + 4)).replace("\n", " "))
                else add(cleanLabel(rest).replace("\n", " "))
                continue
            }
            if (sequenceSkipped.any { low == it || low.startsWith("$it ") }) continue
            val m = sequenceArrow.find(line) ?: continue
            val fromRaw = m.groupValues[1].trim()
            val arrow = m.groupValues[2]
            var toRaw = m.groupValues[3].trim()
            if (toRaw.startsWith("+") || toRaw.startsWith("-")) toRaw = toRaw.drop(1)
            val text = m.groups[4]?.value?.let { cleanLabel(it).replace("\n", " ") } ?: ""
            if (fromRaw.isEmpty() || toRaw.isEmpty()) continue
            messages += MermaidDiagram.SequenceMessage(add(fromRaw), add(toRaw), text, arrow.startsWith("--"), arrow == "->" || arrow == "-->")
        }
        return MermaidDiagram.Kind.Sequence(participants, messages)
    }

    // ---- State diagram ---------------------------------------------------------------------------------------------

    private val stateTransition = Regex("""^(.+?)\s*-->\s*([^:]+?)(?:\s*:\s*(.*))?$""")

    private fun parseState(lines: List<String>): MermaidDiagram.Kind.State {
        val nodes = ArrayList<MermaidDiagram.FlowNode>()
        val index = HashMap<String, Int>()
        val edges = ArrayList<MermaidDiagram.FlowEdge>()
        fun upsert(id: String, label: String? = null, shape: MermaidDiagram.NodeShape? = null, rename: Boolean = true) {
            val finalShape = shape ?: if (id == "[*]") MermaidDiagram.NodeShape.CIRCLE else MermaidDiagram.NodeShape.ROUNDED
            val finalLabel = label ?: if (id == "[*]") "●" else id
            val idx = index[id]
            if (idx != null) {
                if (rename && !label.isNullOrEmpty()) nodes[idx].label = label
            } else {
                index[id] = nodes.size
                nodes += MermaidDiagram.FlowNode(id, finalLabel, finalShape, null)
            }
        }
        var inNote = false
        for (line in lines) {
            val low = line.lowercase()
            if (inNote) { if (low == "end note") inNote = false; continue }
            if (low.startsWith("note ")) { inNote = !line.contains(':'); continue }
            if (low.startsWith("direction ") || low == "{" || low == "}" || low == "--" || low.startsWith("classdef ") ||
                low.startsWith("class ") || low.startsWith("hide ") || low.startsWith("scale ") || low.startsWith("title ")) continue
            if (low.startsWith("state ")) {
                val rest = line.drop(6).trim()
                val asAt = rest.lowercase().indexOf(" as ")
                if (asAt >= 0) upsert(rest.substring(asAt + 4).trim(' ', '{'), cleanLabel(rest.substring(0, asAt)), MermaidDiagram.NodeShape.ROUNDED)
                continue
            }
            val m = stateTransition.find(line)
            if (m != null) {
                val from = m.groupValues[1].trim()
                val to = m.groupValues[2].trim()
                val label = m.groups[3]?.value?.let { cleanLabel(it).replace("\n", " ") } ?: ""
                val fromId = if (from == "[*]") "__start__" else from
                val toId = if (to == "[*]") "__end__" else to
                upsert(fromId, if (from == "[*]") "Start" else from,
                    if (from == "[*]") MermaidDiagram.NodeShape.CIRCLE else MermaidDiagram.NodeShape.ROUNDED, rename = false)
                upsert(toId, if (to == "[*]") "End" else to,
                    if (to == "[*]") MermaidDiagram.NodeShape.CIRCLE else MermaidDiagram.NodeShape.ROUNDED, rename = false)
                edges += MermaidDiagram.FlowEdge(fromId, toId, label, MermaidDiagram.EdgeStyle.SOLID, true)
                continue
            }
            val colon = line.indexOf(':')
            if (colon >= 0) {
                val id = line.substring(0, colon).trim()
                val desc = cleanLabel(line.substring(colon + 1))
                if (id.isNotEmpty()) upsert(id, if (desc.isEmpty()) id else "$id\n$desc", MermaidDiagram.NodeShape.ROUNDED)
            }
        }
        return MermaidDiagram.Kind.State(nodes, edges)
    }

    // ---- Pie ---------------------------------------------------------------------------------------------------------

    private val pieSlice = Regex("""^"([^"]+)"\s*:\s*([0-9]{1,18}(?:\.[0-9]{1,9})?)$""")

    private fun parsePie(lines: List<String>): MermaidDiagram.Kind.Pie {
        val header = lines[0]
        val showData = header.lowercase().contains("showdata")
        var title = ""
        val t = header.lowercase().indexOf("title ")
        if (t >= 0) title = cleanLabel(header.substring(t + 6)).replace("\n", " ")
        val slices = ArrayList<MermaidDiagram.PieSlice>()
        for (line in lines.drop(1)) {
            if (line.lowercase().startsWith("title ")) { title = cleanLabel(line.drop(6)).replace("\n", " "); continue }
            val m = pieSlice.find(line) ?: continue
            val v = m.groupValues[2].toDoubleOrNull() ?: continue
            if (!v.isFinite() || v <= 0 || v > MAX_PIE_VALUE) continue
            slices += MermaidDiagram.PieSlice(cleanLabel(m.groupValues[1]).replace("\n", " "), v)
        }
        return MermaidDiagram.Kind.Pie(title, showData, slices)
    }
}
