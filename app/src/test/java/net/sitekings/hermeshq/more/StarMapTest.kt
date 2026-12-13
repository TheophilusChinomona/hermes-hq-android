package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Vectors from upstream `Tests/Pages/More/StarMapTests.swift`. */
class StarMapTest {
    private fun skill(id: String, category: String = "coding", used: Int = 0, by: String? = "agent", pinned: Boolean = false) =
        StarNode(id, id, false, category, used, "active", by, pinned, null, null)

    /** `count` skills over `categories` categories of uneven size (the upstream generator, bit for bit). */
    private fun sample(count: Int, categories: Int = 12, seed: ULong = 7UL): List<StarNode> {
        var state = seed
        fun next(): ULong { state = state * 6364136223846793005UL + 1442695040888963407UL; return state shr 33 }
        return (0 until count).map { index ->
            val a = next() % (categories * 2).toULong()
            val b = next() % categories.toULong()
            val category = "cat-${minOf(a, b)}"
            val used = if ((next() % 5UL) == 0UL) 0 else (next() % 200UL).toInt()
            skill("skill-$index", category, used, pinned = next() % 9UL == 0UL)
        }
    }

    private fun layout(nodes: List<StarNode>, edges: List<StarEdge> = emptyList()) = StarLayout.layout(nodes, edges)

    // MARK: layout

    @Test fun theSameGraphGivesTheSamePoints() {
        val nodes = sample(300)
        val edges = (0 until 200).map { StarEdge("skill-$it", "skill-${(it * 7 + 3) % 300}") }
        val first = layout(nodes, edges)
        assertEquals(first, layout(nodes, edges))
        assertEquals(300, first.stars.size)
        val shuffled = layout(nodes.reversed(), edges.reversed())
        assertEquals(first.stars.associate { it.node.id to it.point }, shuffled.stars.associate { it.node.id to it.point })
        assertEquals(first.clusters.map { it.category }, shuffled.clusters.map { it.category })
    }

    @Test fun theHashIsStableAcrossLaunches() {
        assertEquals(0xcbf29ce484222325UL, StarLayout.stableHash(""))
        assertEquals(0xaf63dc4c8601ec8cUL, StarLayout.stableHash("a"))
        assertEquals(StarLayout.stableHash("coding"), StarLayout.stableHash("coding"))
    }

    @Test fun noTwoStarsOfAClusterOverlapAtOneTimes() {
        for (count in listOf(1, 2, 5, 60, 700, 2000)) {
            for (nodes in listOf(sample(count), (0 until count).map { skill("big-$it", "cat-${it % 3}", used = 500) })) {
                val l = layout(nodes)
                l.clusters.indices.forEach { ci ->
                    val stars = l.stars.filter { it.cluster == ci }
                    for (a in stars.indices) for (b in a + 1 until stars.size) {
                        val d = hypot(stars[a].point.x - stars[b].point.x, stars[a].point.y - stars[b].point.y)
                        assertTrue("${stars[a].node.id} and ${stars[b].node.id} overlap at $count", d >= stars[a].radius + stars[b].radius)
                    }
                }
            }
        }
    }

    @Test fun clustersKeepApartOnTheRing() {
        for (count in listOf(2, 3, 60, 2000, 5000)) {
            val l = layout(sample(count))
            for (a in l.clusters.indices) for (b in a + 1 until l.clusters.size) {
                val one = l.clusters[a]; val two = l.clusters[b]
                val d = hypot(one.center.x - two.center.x, one.center.y - two.center.y)
                assertTrue("${one.category} and ${two.category} at $count", d >= one.radius + two.radius + StarLayout.GAP - 0.5)
            }
        }
    }

    @Test fun categoriesAreOrderedBySizeAndTheMostUsedIsInTheMiddle() {
        val nodes = listOf(skill("a1", "small", used = 1), skill("b1", "large", used = 3), skill("b2", "large", used = 90),
            skill("b3", "large"), skill("c1", "middle"), skill("c2", "middle", used = 2))
        val l = layout(nodes)
        assertEquals(listOf("large", "middle", "small"), l.clusters.map { it.category })
        assertEquals(listOf(3, 2, 1), l.clusters.map { it.count })
        assertTrue(l.clusters[0].center.y < l.clusters[1].center.y)
        assertTrue(abs(l.clusters[0].center.x) < 0.001)
        val large = l.stars.filter { it.cluster == 0 }
        assertEquals(listOf("b2", "b1", "b3"), large.map { it.node.id })
        val c = l.clusters[0].center
        val distances = large.map { hypot(it.point.x - c.x, it.point.y - c.y) }
        assertEquals(distances.sorted(), distances)
        val alone = layout(listOf(skill("only")))
        assertEquals(0.0, alone.clusters[0].center.x, 0.0); assertEquals(0.0, alone.clusters[0].center.y, 0.0)
        assertEquals(0.0, alone.stars[0].point.x, 0.0); assertEquals(0.0, alone.stars[0].point.y, 0.0)
    }

    @Test fun starsAreFourToFourteenPointsAcross() {
        assertEquals(4.0, StarLayout.diameter(0), 0.0)
        assertEquals(4.0, StarLayout.diameter(-5), 0.0)
        assertEquals(14.0, StarLayout.diameter(64), 0.0)
        assertEquals(14.0, StarLayout.diameter(1_000_000), 0.0)
        assertTrue(StarLayout.diameter(4) > StarLayout.diameter(1))
        assertTrue(layout(sample(400)).stars.all { it.radius in 2.0..7.0 })
    }

    @Test fun coloursAreStableAndDistinctWhileThePaletteLasts() {
        val twelve = (0 until 12).map { "cat-$it" }
        val colors = StarLayout.colors(twelve)
        assertEquals(12, colors.values.toSet().size)
        assertEquals(colors, StarLayout.colors(twelve.reversed() + twelve))
        assertTrue(colors.values.all { it in 0 until 12 })
        val many = StarLayout.colors((0 until 40).map { "c$it" })
        assertEquals(40, many.size)
        assertTrue(many.values.all { it in 0 until 12 })
        assertTrue(StarLayout.colors(emptyList()).isEmpty())
        assertEquals(colors["cat-3"], StarLayout.slotFor("cat-3", colors))
    }

    @Test fun edgesKeepOnlyRealPairsOnce() {
        val l = layout(listOf(skill("a"), skill("b"), skill("c")),
            listOf(StarEdge("a", "b"), StarEdge("b", "a"), StarEdge("a", "a"), StarEdge("a", "gone"), StarEdge("c", "a")))
        assertEquals(2, l.edges.size)
    }

    @Test fun duplicateIdsAreOneStar() {
        val l = layout(listOf(skill("a", used = 3), skill("a", "other", used = 9), skill("b")))
        assertEquals(listOf("a", "b"), l.stars.map { it.node.id }.sorted())
        assertEquals(1, l.clusters.size)
    }

    @Test fun aTapTakesTheNearestStarWithinItsTarget() {
        val l = layout(sample(200))
        for (star in l.stars) {
            assertEquals(star.node.id, StarLayout.hit(l.stars, star.point.x, star.point.y, 22.0)?.let { l.stars[it].node.id })
        }
        val two = layout(listOf(skill("big", used = 200), skill("small", used = 0)))
        val big = two.stars.first { it.node.id == "big" }; val small = two.stars.first { it.node.id == "small" }
        fun between(t: Double) = StarLayout.hit(two.stars, small.point.x + (big.point.x - small.point.x) * t,
            small.point.y + (big.point.y - small.point.y) * t, 22.0)?.let { two.stars[it].node.id }
        assertEquals("small", between(0.4))
        assertEquals("big", between(0.6))
        val away = StarLayout.hit(two.stars, big.point.x + 30, big.point.y, 22.0)
        assertTrue(away == null || two.stars[away].node.id == "small")
        val one = layout(listOf(skill("one")))
        assertEquals(0, StarLayout.hit(one.stars, 21.0, 0.0, 22.0))
        assertNull(StarLayout.hit(one.stars, 21.0, 0.0, 11.0))
        assertNull(StarLayout.hit(emptyList(), 0.0, 0.0, 22.0))
    }

    @Test fun hitTestingMatchesAPlainSearch() {
        val l = layout(sample(1500))
        var state = 99UL
        fun next(): Double { state = state * 6364136223846793005UL + 1442695040888963407UL; return (state shr 40).toDouble() / (1 shl 24).toDouble() }
        repeat(400) {
            val x = l.minX + next() * (l.maxX - l.minX)
            val y = l.minY + next() * (l.maxY - l.minY)
            val reach = listOf(5.5, 22.0, 44.0)[(next() * 3).toInt() % 3]
            var best: Int? = null; var bestD = 0.0
            l.stars.forEachIndexed { i, s ->
                val d = hypot(s.point.x - x, s.point.y - y)
                if (d <= reach && (best == null || d < bestD)) { best = i; bestD = d }
            }
            assertEquals(best, StarLayout.hit(l.stars, x, y, reach))
        }
    }

    @Test fun fiveThousandNodesLayOutQuickly() {
        val nodes = sample(5000)
        val edges = (0 until 10_000).map { StarEdge("skill-${it % 5000}", "skill-${(it * 13 + 1) % 5000}") }
        val start = System.nanoTime()
        val l = layout(nodes, edges)
        assertEquals(5000, l.stars.size)
        assertTrue((System.nanoTime() - start) < 2_000_000_000L)
    }

    // MARK: camera

    @Test fun fittingStarSizesAndTheZoomFloor() {
        assertEquals(0.5, StarLayout.fit(800.0, 400.0, 432.0, 632.0), 0.0)
        assertEquals(1.0, StarLayout.fit(0.0, 0.0, 400.0, 600.0), 0.0)
        assertEquals(7.0, StarLayout.starRadius(7.0, 1.0), 0.0)
        assertEquals(3.5, StarLayout.starRadius(7.0, 0.5), 0.0)
        assertEquals(0.75, StarLayout.starRadius(2.0, 0.1), 0.0)
        assertEquals(14.0, StarLayout.starRadius(7.0, 4.0), 0.0)
        assertEquals(0.2, StarLayout.floorFor(0.2), 0.0)
        assertEquals(0.5, StarLayout.floorFor(0.9), 0.0)
        assertEquals(0.5, StarLayout.floorFor(3.0), 0.0)
        assertEquals(0.05, StarLayout.floorFor(0.0), 0.0)
    }

    // MARK: rules

    private val nodes = listOf(skill("alpha", "coding", 3, "agent"), skill("beta", "coding", 0, "learn", pinned = true),
        skill("gamma", "coding", 12, null), skill("delta", "writing", 0, "agent"),
        skill("Echo", "writing", 0, "user"), skill("zeta", "email", 1, null),
        StarNode("memory:memory:0:abc", "A note", true, "memory", 0, "active", "memory", false, null, null))

    @Test fun theFilters() {
        fun ids(f: StarFilter) = nodes.filter(f::keeps).map { it.id }
        assertEquals(7, ids(StarFilter.ALL).size)
        assertEquals(listOf("alpha", "gamma", "zeta"), ids(StarFilter.USED))
        assertEquals(listOf("alpha", "beta", "delta"), ids(StarFilter.LEARNED))
        assertEquals(listOf("All", "Used", "Learned"), StarFilter.entries.map { it.title })
    }

    @Test fun theListsSections() {
        val all = StarRules.sections(nodes, StarFilter.ALL)
        assertEquals(listOf("Coding · 3", "Writing · 2", "Email · 1"), all.map { it.header })
        assertEquals(listOf("gamma", "alpha", "beta"), all[0].rows.map { it.id })
        assertEquals(listOf("delta", "Echo"), all[1].rows.map { it.id })
        assertEquals("6 skills across 3 categories", StarRules.subtitle(all.sumOf { it.rows.size }, all.size))
        val used = StarRules.sections(nodes, StarFilter.USED)
        assertEquals(listOf("Coding · 2", "Email · 1"), used.map { it.header })
        assertEquals("3 skills across 2 categories", StarRules.subtitle(used.sumOf { it.rows.size }, used.size))
        assertEquals(listOf("Coding · 2", "Writing · 1"), StarRules.sections(nodes, StarFilter.LEARNED).map { it.header })
        assertTrue(StarRules.sections(emptyList(), StarFilter.ALL).isEmpty())
    }

    @Test fun theWords() {
        assertEquals("1 skill across 1 category", StarRules.subtitle(1, 1))
        assertEquals("0 skills across 0 categories", StarRules.subtitle(0, 0))
        assertEquals("Not used yet", StarRules.usedLine(0))
        assertEquals("Used 1 time", StarRules.usedLine(1))
        assertEquals("Used 42 times", StarRules.usedLine(42))
        assertEquals("Software Development", DisplayName.title("software-development"))
        assertEquals("Mlops", DisplayName.title("mlops"))
        assertEquals("GitHub", DisplayName.title("GitHub"))
        assertEquals("General", DisplayName.title(""))
        assertEquals("Hermes", StarRules.createdByWord("agent"))
        assertEquals("Taught by You", StarRules.createdByWord("learn"))
        assertNull(StarRules.createdByWord(null))
        assertEquals("Memory", StarRules.kindWord(nodes[6]))
        assertEquals("Skill", StarRules.kindWord(nodes[0]))
        assertFalse(StarRules.folds("short"))
        assertTrue(StarRules.folds("x".repeat(20_000)))
        assertTrue(StarRules.folds("a\nb\nc\nd\ne"))
        val shown = listOf(StarRules.subtitle(2, 1), StarRules.usedLine(3), StarRules.createdByWord("agent") ?: "")
        assertFalse(shown.joinToString("").lowercase().contains("dispatch"))
    }

    // MARK: wire

    @Test fun theGraphAsTheGatewaySendsIt() {
        val graph = StarGraph.from(json("""
            {"nodes":[{"id":"review-prs","label":"review-prs","kind":"skill","timestamp":1757000000,"category":"coding","useCount":7,
                       "state":"active","createdBy":"agent","pinned":true},
                      {"id":"memory:profile:0:abc123","label":"Likes short notes","kind":"memory","memorySource":"profile","timestamp":null,
                       "category":"memory","useCount":0,"state":"active","createdBy":"memory","pinned":false}],
             "edges":[{"source":"memory:profile:0:abc123","target":"review-prs"}],
             "clusters":[{"category":"coding","count":1},{"category":"memory","count":1}],
             "memory":[{"source":"profile","title":"Likes short notes","body":"Likes short notes\nAlways.","timestamp":1757000000,"fingerprint":"abc123"}],
             "stats":{"nodes":1,"related_edges":0}}
        """))
        assertEquals(2, graph.nodes.size); assertEquals(1, graph.edges.size); assertEquals(1, graph.memory.size)
        assertEquals(StarNode("review-prs", "review-prs", false, "coding", 7, "active", "agent", true, 1_757_000_000.0, null), graph.nodes[0])
        assertTrue(graph.nodes[1].isMemory); assertEquals("profile", graph.nodes[1].memorySource); assertNull(graph.nodes[1].timestamp)
        assertEquals("Likes short notes\nAlways.", graph.memory[0].body)
        assertFalse(graph.isEmpty)
    }

    @Test fun badRowsAreSkippedNeverACrash() {
        // Upstream's third memory row also has "source": 7 (read as "memory" there): see the port report.
        val graph = StarGraph.from(json("""
            {"nodes":[{"id":"a","useCount":"12","pinned":"true","category":null,"state":null,"createdBy":null},
                      {"id":"a","label":"a second copy"},
                      {"label":"no id"}, {"id":""}, {"id":null}, null, 7, "text", [], {"id":["x"]},
                      {"id":42,"label":17,"kind":"planet","useCount":-3,"pinned":1,"category":"  "},
                      {"id":"m","kind":"memory","useCount":null,"timestamp":"1757000000"}],
             "edges":[{"source":"a","target":"42"},{"source":"42","target":"a"},{"source":"a","target":"a"},
                      {"source":"a","target":"gone"},{"source":"a"},null,"x",{"source":1,"target":2}],
             "clusters":"none",
             "memory":[{"title":"","body":""},{"title":"T"},{"body":"B","timestamp":"soon"},null,3,[]],
             "stats":null}
        """))
        assertEquals(listOf("a", "42", "m"), graph.nodes.map { it.id })
        val a = graph.nodes[0]
        assertEquals(12, a.useCount); assertTrue(a.pinned); assertEquals("general", a.category); assertEquals("active", a.state)
        assertEquals("a", a.label)
        val n42 = graph.nodes[1]
        assertEquals("17", n42.label); assertFalse(n42.isMemory); assertEquals(0, n42.useCount); assertTrue(n42.pinned)
        assertEquals("memory", graph.nodes[2].category); assertEquals(1_757_000_000.0, graph.nodes[2].timestamp!!, 0.0)
        assertEquals(listOf(StarEdge("a", "42")), graph.edges)
        assertEquals(listOf("T", ""), graph.memory.map { it.title })
        assertEquals(listOf(0, 1), graph.memory.map { it.id })
        assertEquals("memory", graph.memory[1].source); assertNull(graph.memory[1].timestamp)
    }

    @Test fun whatIsNotAGraphIsAnError() {
        for (text in listOf("[]", "null", "7", "\"graph\"", "{}", "{\"nodes\":null}", "{\"nodes\":{\"id\":\"a\"}}", "{\"nodes\":\"many\"}")) {
            assertThrows(text, StarGraph.Companion.Unreadable::class.java) { StarGraph.from(json(text)) }
        }
        assertTrue(StarGraph.from(json("{\"nodes\":[]}")).isEmpty)
    }

    @Test fun aLargeGraphWithDuplicatesDecodes() {
        val rows = (0 until 6000).joinToString(",") { """{"id":"s${it % 5000}","category":"c${it % 12}","useCount":${it % 50}}""" }
        val edges = (0 until 10_000).joinToString(",") { """{"source":"s${it % 5000}","target":"s${(it * 3 + 1) % 5000}"}""" }
        val graph = StarGraph.from(json("""{"nodes":[$rows],"edges":[$edges]}"""))
        assertEquals(5000, graph.nodes.size)
        assertEquals(5000, graph.nodes.map { it.id }.toSet().size)
        assertTrue(graph.edges.size in 4001..5000)
    }

    @Test fun theNodesText() {
        assertEquals("# A\nSteps.", StarGraph.nodeContent(json("{\"ok\":true,\"kind\":\"skill\",\"id\":\"a\",\"label\":\"a\",\"content\":\"\\n# A\\nSteps.\\n\"}")))
        assertEquals("", StarGraph.nodeContent(json("{\"content\":null}")))
        assertEquals("12", StarGraph.nodeContent(json("{\"content\":12}")))
    }
}
