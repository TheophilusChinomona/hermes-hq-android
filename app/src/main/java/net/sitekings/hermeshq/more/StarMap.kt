package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One star: a skill or a memory (`GET /api/learning/graph`, upstream `StarMapWire.swift`). */
data class StarNode(
    val id: String, val label: String, val isMemory: Boolean, val category: String, val useCount: Int,
    val state: String, val createdBy: String?, val pinned: Boolean, val timestamp: Double?, val memorySource: String?,
)
data class StarEdge(val source: String, val target: String)
data class MemoryCard(val id: Int, val source: String, val title: String, val body: String, val timestamp: Double?)

data class StarGraph(val nodes: List<StarNode>, val edges: List<StarEdge>, val memory: List<MemoryCard>) {
    val isEmpty: Boolean get() = nodes.isEmpty() && memory.isEmpty()

    companion object {
        class Unreadable : Exception("Your gateway’s answer couldn’t be read.")

        private fun truthy(e: JsonElement?): Boolean {
            val p = e as? JsonPrimitive ?: return false
            if (!p.isString) { p.booleanOrNull?.let { return it }; p.doubleOrNull?.let { return it != 0.0 }; return false }
            return p.content.lowercase() in setOf("true", "1", "yes")
        }

        fun from(e: JsonElement?): StarGraph {
            val o = e as? JsonObject ?: throw Unreadable()
            val nodesJson = o["nodes"] as? JsonArray ?: throw Unreadable()
            val nodes = LinkedHashMap<String, StarNode>()
            nodesJson.forEach { n ->
                val x = n as? JsonObject ?: return@forEach
                val id = x["id"].trimmedText() ?: return@forEach
                if (nodes.containsKey(id)) return@forEach
                val memory = (x["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "memory"
                nodes[id] = StarNode(
                    id = id,
                    label = x["label"].trimmedText() ?: id,
                    isMemory = memory,
                    category = x["category"].trimmedText() ?: if (memory) "memory" else "general",
                    useCount = maxOf(0, x["useCount"].intValue() ?: 0),
                    state = x["state"].trimmedText() ?: "active",
                    createdBy = x["createdBy"].trimmedText(),
                    pinned = truthy(x["pinned"]),
                    timestamp = x["timestamp"].doubleValue(),
                    memorySource = x["memorySource"].trimmedText(),
                )
            }
            val pairs = HashSet<Set<String>>()
            val edges = (o["edges"] as? JsonArray)?.mapNotNull { ed ->
                val x = ed as? JsonObject ?: return@mapNotNull null
                val s = x["source"].trimmedText() ?: return@mapNotNull null
                val t = x["target"].trimmedText() ?: return@mapNotNull null
                if (s == t || s !in nodes || t !in nodes || !pairs.add(setOf(s, t))) return@mapNotNull null
                StarEdge(s, t)
            } ?: emptyList()
            var index = 0
            val memory = (o["memory"] as? JsonArray)?.mapNotNull { m ->
                val x = m as? JsonObject ?: return@mapNotNull null
                val title = x["title"].text()?.trim() ?: ""
                val body = x["body"].text()?.trim() ?: ""
                if (title.isEmpty() && body.isEmpty()) return@mapNotNull null
                MemoryCard(index++, x["source"].trimmedText() ?: "memory", title, body, x["timestamp"].doubleValue())
            } ?: emptyList()
            return StarGraph(nodes.values.toList(), edges, memory)
        }

        /** `GET /api/learning/node`: the node's text, trimmed. */
        fun nodeContent(e: JsonElement?): String = ((e as? JsonObject)?.get("content")).text()?.trim() ?: ""

        /** Text after a leading YAML front matter. */
        fun stripFrontMatter(text: String): String {
            if (!text.startsWith("---")) return text
            val end = text.indexOf("\n---", 3)
            if (end < 0) return text
            return text.substring(text.indexOf('\n', end + 1).let { if (it < 0) text.length else it + 1 }).trim()
        }
    }
}

enum class StarFilter(val title: String) {
    ALL("All"), USED("Used"), LEARNED("Learned");

    fun keeps(n: StarNode): Boolean = when (this) {
        ALL -> true
        USED -> n.useCount > 0
        LEARNED -> !n.isMemory && n.createdBy in setOf("agent", "learn")
    }
}

data class StarSection(val category: String, val rows: List<StarNode>) {
    val header: String get() = "${DisplayName.title(category)} · ${rows.size}"
}

object StarRules {
    fun sections(nodes: List<StarNode>, filter: StarFilter): List<StarSection> =
        nodes.filter { !it.isMemory && filter.keeps(it) }.groupBy { it.category }
            .map { (c, rows) -> StarSection(c, rows.sortedWith(compareByDescending<StarNode> { it.useCount }.thenBy { it.label.lowercase() }.thenBy { it.id })) }
            .sortedWith(compareByDescending<StarSection> { it.rows.size }.thenBy { it.category })

    fun subtitle(skills: Int, categories: Int) =
        "${if (skills == 1) "1 skill" else "$skills skills"} across ${if (categories == 1) "1 category" else "$categories categories"}"

    fun usedLine(n: Int) = when { n <= 0 -> "Not used yet"; n == 1 -> "Used 1 time"; else -> "Used $n times" }
    fun kindWord(n: StarNode) = if (n.isMemory) (if (n.memorySource == "profile") "Profile Memory" else "Memory") else "Skill"
    fun createdByWord(raw: String?): String? = when (raw) {
        null, "" -> null; "agent" -> "Hermes"; "learn" -> "Taught by You"; "user" -> "You"; "memory" -> "Memory"
        else -> DisplayName.title(raw)
    }
    fun folds(body: String) = body.length > 140 || body.count { it == '\n' } >= 4
}

/** The map's pure layout (upstream `StarMapLayout.swift`): clusters on a ring, stars on a golden spiral. */
object StarLayout {
    const val SPACING = 11.0
    val GOLDEN = PI * (3 - sqrt(5.0))
    const val GAP = 30.0
    const val LABEL_DROP = 8.0
    const val PALETTE_COUNT = 12
    val PALETTE = longArrayOf(0xFF5E5CE6, 0xFF30B94D, 0xFF0A84FF, 0xFF00A2B8, 0xFF8E5CD9, 0xFFE5446D, 0xFFA2845E, 0xFFF0902A, 0xFFC9A000, 0xFFE0483E, 0xFF1FAE8C, 0xFF7A8CA8)

    fun diameter(u: Int): Double = min(14.0, 4 + sqrt(max(0, u).toDouble()) * 1.25)

    /** FNV-1a 64 over UTF-8. */
    fun stableHash(s: String): ULong {
        var h = 0xcbf29ce484222325UL
        s.toByteArray(Charsets.UTF_8).forEach { b -> h = (h xor (b.toUByte().toULong())) * 0x100000001b3UL }
        return h
    }

    fun colors(categories: Collection<String>): Map<String, Int> {
        val taken = BooleanArray(PALETTE_COUNT)
        var count = 0
        val out = HashMap<String, Int>()
        categories.toSortedSet().forEach { c ->
            var slot = (stableHash(c) % PALETTE_COUNT.toULong()).toInt()
            while (count < PALETTE_COUNT && taken[slot]) slot = (slot + 1) % PALETTE_COUNT
            if (!taken[slot]) { taken[slot] = true; count++ }
            out[c] = slot
        }
        return out
    }

    fun slotFor(category: String, map: Map<String, Int>) = map[category] ?: (stableHash(category) % PALETTE_COUNT.toULong()).toInt()

    data class Pt(val x: Double, val y: Double)
    data class Star(val node: StarNode, val point: Pt, val radius: Double, val cluster: Int)
    data class Cluster(val category: String, val center: Pt, val radius: Double, val isMemory: Boolean, val count: Int) {
        val title: String get() = DisplayName.title(category)
        val side: Pt get() { val d = hypot(center.x, center.y); return if (d <= 0.5) Pt(0.0, 1.0) else Pt(center.x / d, center.y / d) }
        val labelPoint: Pt get() = Pt(center.x + side.x * (radius + LABEL_DROP), center.y + side.y * (radius + LABEL_DROP))
    }
    data class Layout(val stars: List<Star>, val clusters: List<Cluster>, val edges: List<Pair<Int, Int>>, val minX: Double, val minY: Double, val maxX: Double, val maxY: Double)

    /** Ring centres for cluster radii, clockwise from the top. */
    fun ring(radii: List<Double>): List<Pt> {
        val n = radii.size
        if (n <= 1) return radii.map { Pt(0.0, 0.0) }
        val reach = radii.map { it + GAP / 2 }
        fun spread(r: Double) = reach.sumOf { 2 * asin(min(1.0, it / r)) }
        var low = reach.max()
        var high = max(low, reach.sum())
        if (spread(low) > 2 * PI) {
            repeat(48) { val mid = (low + high) / 2; if (spread(mid) > 2 * PI) low = mid else high = mid }
        } else high = low
        val r = high
        val widths = reach.map { 2 * asin(min(1.0, it / r)) }
        val spare = max(0.0, 2 * PI - widths.sum()) / n
        var angle = -PI / 2
        return (0 until n).map { i ->
            if (i > 0) angle += (widths[i - 1] + widths[i]) / 2 + spare
            Pt(r * cos(angle), r * sin(angle))
        }
    }

    fun layout(nodes: List<StarNode>, edges: List<StarEdge>): Layout {
        val unique = LinkedHashMap<String, StarNode>(); nodes.forEach { unique.putIfAbsent(it.id, it) }
        val groups = unique.values.groupBy { it.category }.entries
            .sortedWith(compareByDescending<Map.Entry<String, List<StarNode>>> { it.value.size }.thenBy { it.key })
        data class Local(val node: StarNode, val p: Pt, val r: Double)
        val locals = groups.map { (cat, members) ->
            val phase = (stableHash(cat) % 3600UL).toDouble() / 3600 * 2 * PI
            members.sortedWith(compareByDescending<StarNode> { it.useCount }.thenBy { it.id }).mapIndexed { i, n ->
                val d = if (members.size == 1) 0.0 else SPACING * sqrt(i + 0.5)
                val a = phase + i * GOLDEN
                Local(n, Pt(d * cos(a), d * sin(a)), diameter(n.useCount) / 2)
            }
        }
        val radii = locals.map { l -> max(12.0, l.maxOf { hypot(it.p.x, it.p.y) + it.r }) }
        val centers = ring(radii)
        val stars = ArrayList<Star>(); val clusters = ArrayList<Cluster>()
        groups.forEachIndexed { ci, g ->
            val c = centers[ci]
            clusters.add(Cluster(g.key, c, radii[ci], g.value.all { it.isMemory }, g.value.size))
            locals[ci].forEach { stars.add(Star(it.node, Pt(c.x + it.p.x, c.y + it.p.y), it.r, ci)) }
        }
        val index = stars.withIndex().associate { it.value.node.id to it.index }
        val seen = HashSet<Pair<Int, Int>>()
        val edgeIdx = edges.mapNotNull { e ->
            val a = index[e.source] ?: return@mapNotNull null; val b = index[e.target] ?: return@mapNotNull null
            if (a == b || !seen.add(min(a, b) to max(a, b))) null else a to b
        }
        var minX = 0.0; var minY = 0.0; var maxX = 0.0; var maxY = 0.0
        clusters.forEachIndexed { i, c ->
            val lw = c.title.length * 7.5 + 10; val lh = 20.0
            val lp = c.labelPoint; val s = c.side
            val lx = lp.x - lw * (0.5 - s.x * 0.5); val ly = lp.y - lh * (0.5 - s.y * 0.5)
            val boxes = listOf(doubleArrayOf(c.center.x - c.radius, c.center.y - c.radius, c.center.x + c.radius, c.center.y + c.radius), doubleArrayOf(lx, ly, lx + lw, ly + lh))
            boxes.forEach { b -> if (i == 0 && b === boxes[0]) { minX = b[0]; minY = b[1]; maxX = b[2]; maxY = b[3] } else { minX = min(minX, b[0]); minY = min(minY, b[1]); maxX = max(maxX, b[2]); maxY = max(maxY, b[3]) } }
        }
        return Layout(stars, clusters, edgeIdx, minX, minY, maxX, maxY)
    }

    /** The nearest star within [reach]; ties go to the lower index. */
    fun hit(stars: List<Star>, x: Double, y: Double, reach: Double): Int? {
        var best: Int? = null; var bestD = Double.MAX_VALUE
        stars.forEachIndexed { i, s -> val d = hypot(s.point.x - x, s.point.y - y); if (d <= reach && d < bestD) { best = i; bestD = d } }
        return best
    }

    fun fit(w: Double, h: Double, sw: Double, sh: Double, margin: Double = 16.0): Double =
        if (w <= 0 || h <= 0) 1.0 else min((sw - 2 * margin) / w, (sh - 2 * margin) / h)

    fun starRadius(r: Double, scale: Double) = if (scale <= 1) max(0.75, r * scale) else r * sqrt(scale)
    fun floorFor(fit: Double) = max(0.05, min(0.5, fit))
    @Suppress("unused") fun cell(x: Double) = floor(x / 64).toInt()
}
