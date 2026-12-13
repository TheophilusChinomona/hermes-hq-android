package net.sitekings.hermeshq.chat.render

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A rectangle in the diagram's points. */
data class MRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val maxX get() = x + w
    val maxY get() = y + h
    val midX get() = x + w / 2
    val midY get() = y + h / 2
    fun union(o: MRect): MRect {
        val nx = min(x, o.x); val ny = min(y, o.y)
        return MRect(nx, ny, max(maxX, o.maxX) - nx, max(maxY, o.maxY) - ny)
    }
    fun inset(dx: Float, dy: Float) = MRect(x + dx, y + dy, w - 2 * dx, h - 2 * dy)
    fun intersects(o: MRect) = x < o.maxX && o.x < maxX && y < o.maxY && o.y < maxY
}

/**
 * Where a Mermaid diagram's pieces stand (upstream `App/Chat/Render/MermaidRenderer` layout): ranks and orders for a
 * flowchart or state diagram, columns for a sequence diagram, and the sizes the inline card and the expanded page use.
 * Text is measured by the caller's [Measure], so this stays pure.
 */
object MermaidLayout {
    /** One-line width of [text] at [size] (medium weight); the height of [text] wrapped to [width]. */
    interface Measure {
        fun width(text: String, size: Float): Float
        fun wrappedHeight(text: String, size: Float, width: Float): Float
    }

    const val MAX_NODE_WIDTH = 220f
    const val MAX_NODE_HEIGHT = 150f
    const val LABEL_INSET = 8f
    const val ARCH_TIERS = 6
    const val ARCH_STEP = 14f
    const val NODE_FONT = 13.5f
    const val EDGE_FONT = 11f

    class Flow(val width: Float, val height: Float, val direction: MermaidDiagram.Direction, val frames: Map<String, MRect>,
               val nodes: List<MermaidDiagram.FlowNode>, val subgraphBoxes: List<Pair<String, MRect>>)

    class Sequence(val width: Float, val height: Float, val participants: List<String>, val x: Map<String, Float>,
                   val messages: List<MermaidDiagram.SequenceMessage>, val headerHeight: Float, val rowHeight: Float, val columnSpacing: Float)

    /** The diagram's full natural size (the expanded page and Copy Image). */
    fun naturalSize(d: MermaidDiagram, m: Measure): Pair<Float, Float> = when (val k = d.kind) {
        is MermaidDiagram.Kind.Flowchart -> flow(k.direction, k.nodes, k.edges, k.subgraphs, m).let { it.width to it.height }
        is MermaidDiagram.Kind.State -> flow(MermaidDiagram.Direction.TOP_DOWN, k.nodes, k.edges, emptyList(), m).let { it.width to it.height }
        is MermaidDiagram.Kind.Sequence -> sequence(k.participants, k.messages, m).let { it.width to it.height }
        is MermaidDiagram.Kind.Pie -> {
            val legendRows = max(1, k.slices.size)
            460f to (if (k.title.isEmpty()) 28f else 54f) + max(200f, legendRows * 26f + 32f)
        }
    }

    /** The least an overflowing diagram is drawn at inline before it scrolls sideways instead. */
    const val MIN_INLINE_SCALE = 0.72f

    /** The visible card area and the scrollable canvas for an inline diagram at [maxWidth]: (viewport w, canvas w, h). */
    fun inlineCanvas(natural: Pair<Float, Float>, maxWidth: Float): Triple<Float, Float, Float> {
        val (nw, nh) = natural
        val targetW = max(180f, maxWidth)
        val fitW = min(1f, targetW / max(1f, nw))
        var scale = max(MIN_INLINE_SCALE, fitW)
        scale = min(scale, 360f / max(1f, nh))
        val maxCanvasW = targetW * 2.8f
        if (ceil(nw * scale) > maxCanvasW) scale = maxCanvasW / max(1f, nw)
        val canvasW = max(targetW, min(maxCanvasW, ceil(nw * scale)))
        val canvasH = min(360f, max(120f, ceil(nh * scale)))
        return Triple(targetW, canvasW, canvasH)
    }

    fun flow(direction: MermaidDiagram.Direction, nodes: List<MermaidDiagram.FlowNode>, edges: List<MermaidDiagram.FlowEdge>,
             subgraphs: List<MermaidDiagram.FlowSubgraph>, m: Measure): Flow {
        if (nodes.isEmpty()) return Flow(240f, 120f, direction, emptyMap(), emptyList(), emptyList())
        val rank = flowRanks(nodes.map { it.id }, edges.map { it.from to it.to }).toMutableMap()
        var maxRank = rank.values.maxOrNull() ?: 0
        val reversed = direction == MermaidDiagram.Direction.BOTTOM_UP || direction == MermaidDiagram.Direction.RIGHT_LEFT
        if (reversed) for (k in rank.keys.toList()) rank[k] = maxRank - rank.getValue(k)
        maxRank = rank.values.maxOrNull() ?: 0
        val buckets = List(maxRank + 1) { ArrayList<MermaidDiagram.FlowNode>() }
        for (n in nodes) buckets[min(maxRank, max(0, rank[n.id] ?: 0))].add(n)
        val layers = orderedLayers(buckets, edges)

        val horizontal = direction == MermaidDiagram.Direction.LEFT_RIGHT || direction == MermaidDiagram.Direction.RIGHT_LEFT
        val arched = edges.count { e ->
            val r1 = rank[e.from] ?: 0; val r2 = rank[e.to] ?: 0
            abs(r2 - r1) != 1 || (if (reversed) r2 > r1 else r2 < r1)
        }
        val hasSkip = arched > 0
        val archRoom = 58f + (min(arched, ARCH_TIERS) - 1) * ARCH_STEP
        val pad = 24f
        val rankGap = if (horizontal) 50f else 44f
        val peerGap = 22f

        fun nodeSize(n: MermaidDiagram.FlowNode): Pair<Float, Float> {
            if (n.shape == MermaidDiagram.NodeShape.CIRCLE && (n.label == "Start" || n.label == "End" || n.label == "●")) return 44f to 44f
            val lines = n.label.split("\n")
            val maxLineW = lines.maxOfOrNull { ceil(m.width(it, NODE_FONT)) } ?: 40f
            val diamond = n.shape == MermaidDiagram.NodeShape.DIAMOND
            val w = min(MAX_NODE_WIDTH, max(76f, maxLineW + if (diamond) 42f else 28f))
            val textH = ceil(m.wrappedHeight(n.label, NODE_FONT, w - LABEL_INSET * 2 - if (diamond) 20f else 0f))
            val h = min(MAX_NODE_HEIGHT, max(38f, textH + if (diamond) 30f else 18f))
            return w to h
        }
        val sizes = nodes.associate { it.id to nodeSize(it) }
        val gapAfter = MutableList(layers.size) { rankGap }
        if (horizontal) {
            for (e in edges) {
                if (e.label.isEmpty()) continue
                val a = rank[e.from] ?: continue
                val b = rank[e.to] ?: continue
                if (abs(a - b) != 1 || min(a, b) !in gapAfter.indices) continue
                val words = min(180f, ceil(m.width(e.label, EDGE_FONT)))
                gapAfter[min(a, b)] = max(gapAfter[min(a, b)], words + 10 + 36)
            }
        }
        val frames = HashMap<String, MRect>()
        if (horizontal) {
            var x = pad
            var lastGap = rankGap
            val topPad = if (hasSkip) archRoom else pad
            val colHeights = layers.map { layer -> layer.sumOf { (sizes[it.id]?.second ?: 40f).toDouble() }.toFloat() + max(0, layer.size - 1) * peerGap }
            val contentH = colHeights.maxOrNull() ?: 60f
            val totalH = contentH + topPad + pad
            layers.forEachIndexed { li, layer ->
                if (layer.isEmpty()) return@forEachIndexed
                val colW = layer.maxOf { sizes[it.id]?.first ?: 90f }
                var y = topPad + (contentH - colHeights[li]) / 2
                for (n in layer) {
                    val (w, h) = sizes[n.id] ?: (90f to 40f)
                    frames[n.id] = MRect(x + (colW - w) / 2, y, w, h)
                    y += h + peerGap
                }
                lastGap = gapAfter[li]
                x += colW + lastGap
            }
            val totalW = max(240f, x - lastGap + pad)
            return Flow(totalW, max(140f, totalH), direction, frames, nodes, subgraphBoxes(subgraphs, nodes, frames))
        } else {
            var y = pad
            val sidePad = if (hasSkip) archRoom else pad
            val rowWidths = layers.map { layer -> layer.sumOf { (sizes[it.id]?.first ?: 90f).toDouble() }.toFloat() + max(0, layer.size - 1) * peerGap }
            val contentW = rowWidths.maxOrNull() ?: 200f
            val totalW = max(260f, contentW + pad + sidePad)
            layers.forEachIndexed { li, layer ->
                if (layer.isEmpty()) return@forEachIndexed
                val rowH = layer.maxOf { sizes[it.id]?.second ?: 40f }
                var x = pad + (contentW - rowWidths[li]) / 2
                for (n in layer) {
                    val (w, h) = sizes[n.id] ?: (90f to 40f)
                    frames[n.id] = MRect(x, y + (rowH - h) / 2, w, h)
                    x += w + peerGap
                }
                y += rowH + rankGap
            }
            val totalH = max(140f, y - rankGap + pad)
            return Flow(totalW, totalH, direction, frames, nodes, subgraphBoxes(subgraphs, nodes, frames))
        }
    }

    /**
     * Each node's rank: how many steps it sits from the start. An arrow back to an earlier step (a retry, a loop)
     * doesn't count, so a loop leaves its nodes in the order they were written. Linear in nodes and edges.
     */
    fun flowRanks(nodes: List<String>, edges: List<Pair<String, String>>): Map<String, Int> {
        val known = LinkedHashSet(nodes)
        for ((a, b) in edges) { known += a; known += b }
        val order = known.toList()
        val outgoing = HashMap<String, MutableList<String>>()
        val incoming = HashMap<String, Int>()
        for ((a, b) in edges) if (a != b) {
            outgoing.getOrPut(a) { ArrayList() } += b
            incoming[b] = (incoming[b] ?: 0) + 1
        }
        val state = HashMap<String, Int>()   // 1 on the path, 2 done
        val back = HashSet<Pair<String, String>>()
        fun walk(root: String) {
            if (state[root] != null) return
            val stack = ArrayList<IntArray>()   // index into ids, next
            val ids = ArrayList<String>()
            ids += root; stack += intArrayOf(0, 0)
            state[root] = 1
            while (stack.isNotEmpty()) {
                val top = stack.last()
                val id = ids[top[0]]
                val outs = outgoing[id] ?: emptyList<String>()
                if (top[1] < outs.size) {
                    val to = outs[top[1]]
                    top[1]++
                    when (state[to]) {
                        null -> { state[to] = 1; ids += to; stack += intArrayOf(ids.size - 1, 0) }
                        1 -> back += id to to
                        else -> {}
                    }
                } else {
                    state[id] = 2
                    stack.removeAt(stack.size - 1)
                }
            }
        }
        for (id in order) if ((incoming[id] ?: 0) == 0) walk(id)
        for (id in order) walk(id)
        val forward = HashMap<String, MutableList<String>>()
        val waiting = HashMap<String, Int>()
        for ((from, outs) in outgoing) for (to in outs) if ((from to to) !in back) {
            forward.getOrPut(from) { ArrayList() } += to
            waiting[to] = (waiting[to] ?: 0) + 1
        }
        val rank = HashMap<String, Int>()
        val queue = ArrayList(order.filter { (waiting[it] ?: 0) == 0 })
        for (id in queue) rank[id] = 0
        var head = 0
        while (head < queue.size) {
            val cur = queue[head++]
            for (to in forward[cur] ?: emptyList<String>()) {
                rank[to] = max(rank[to] ?: 0, (rank[cur] ?: 0) + 1)
                waiting[to] = (waiting[to] ?: 1) - 1
                if (waiting[to] == 0) queue += to
            }
        }
        for (id in order) if (rank[id] == null) rank[id] = 0
        return rank
    }

    /** Each rank's nodes in an order that keeps arrows short; a subgraph's nodes stay together. */
    private fun orderedLayers(layers: List<List<MermaidDiagram.FlowNode>>, edges: List<MermaidDiagram.FlowEdge>): List<List<MermaidDiagram.FlowNode>> {
        if (layers.size <= 1 || layers.none { it.size > 1 }) return layers
        val neighbours = HashMap<String, MutableList<String>>()
        for (e in edges) if (e.from != e.to) {
            neighbours.getOrPut(e.from) { ArrayList() } += e.to
            neighbours.getOrPut(e.to) { ArrayList() } += e.from
        }
        val out = layers.toMutableList()
        val slot = HashMap<String, Double>()
        fun place(layer: List<MermaidDiagram.FlowNode>) {
            layer.forEachIndexed { i, n -> slot[n.id] = if (layer.size == 1) 0.5 else i.toDouble() / (layer.size - 1) }
        }
        out.forEach(::place)
        fun sort(index: Int, other: Int) {
            val layer = out[index]
            if (layer.size <= 1 || other !in out.indices) return
            val fixed = out[other].map { it.id }.toSet()
            val written = layer.withIndex().associate { it.value.id to it.index }
            fun pull(n: MermaidDiagram.FlowNode): Double {
                val near = (neighbours[n.id] ?: emptyList<String>()).filter { it in fixed }.mapNotNull { slot[it] }
                return if (near.isEmpty()) slot[n.id] ?: 0.5 else near.sum() / near.size
            }
            val groups = LinkedHashMap<String, MutableList<MermaidDiagram.FlowNode>>()
            for (n in layer) groups.getOrPut(n.subgraph?.let { "sg|$it" } ?: "n|${n.id}") { ArrayList() } += n
            val firstSeen = groups.keys.withIndex().associate { it.value to it.index }
            fun middle(key: String): Double { val mem = groups[key] ?: return 0.0; return mem.sumOf(::pull) / max(1, mem.size) }
            val sorted = groups.keys.sortedWith { a, b ->
                val ma = middle(a); val mb = middle(b)
                if (ma != mb) ma.compareTo(mb) else (firstSeen[a] ?: 0).compareTo(firstSeen[b] ?: 0)
            }
            out[index] = sorted.flatMap { key ->
                (groups[key] ?: emptyList()).sortedWith { a, b ->
                    val pa = pull(a); val pb = pull(b)
                    if (pa != pb) pa.compareTo(pb) else (written[a.id] ?: 0).compareTo(written[b.id] ?: 0)
                }
            }
            place(out[index])
        }
        repeat(2) {
            for (i in 1 until out.size) sort(i, i - 1)
            for (i in out.size - 2 downTo 0) sort(i, i + 1)
        }
        return out
    }

    private fun subgraphBoxes(subgraphs: List<MermaidDiagram.FlowSubgraph>, nodes: List<MermaidDiagram.FlowNode>,
                              frames: Map<String, MRect>): List<Pair<String, MRect>> = subgraphs.mapNotNull { sg ->
        val rects = nodes.filter { it.subgraph == sg.id }.mapNotNull { frames[it.id] }
        if (rects.isEmpty()) return@mapNotNull null
        val u = rects.reduce { a, b -> a.union(b) }
        sg.title to MRect(u.x - 12, u.y - 18 - 4, u.w + 24, u.h + 36)
    }

    fun sequence(participants: List<String>, messages: List<MermaidDiagram.SequenceMessage>, m: Measure): Sequence {
        val pad = 24f
        val headerH = 34f
        val rowH = 42f
        val place = participants.withIndex().associate { it.value to it.index }
        var widest = 0f
        for (msg in messages) {
            if (msg.text.isEmpty()) continue
            val a = place[msg.from] ?: continue
            val b = place[msg.to] ?: continue
            val span = max(1, abs(a - b)).toFloat()
            widest = max(widest, ceil(m.width(msg.text, EDGE_FONT)) / span)
        }
        val spacing = min(250f, max(136f, widest + 28))
        val x = participants.withIndex().associate { it.value to pad + spacing / 2 + it.index * spacing }
        val w = max(280f, pad * 2 + max(1, participants.size) * spacing)
        val h = pad * 2 + headerH + 20 + max(1, messages.size) * rowH + 16
        return Sequence(w, h, participants, x, messages, headerH, rowH, spacing)
    }

    /** "Formatted" the way the pie's legend says a value: a whole number plainly, else one decimal. */
    fun formatNumber(value: Double): String =
        if (Math.rint(value) == value && abs(value) < 1e15) value.toLong().toString() else String.format(java.util.Locale.US, "%.1f", value)
}
