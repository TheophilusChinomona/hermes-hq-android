package net.sitekings.hermeshq.chat.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `Tests/QuickWinsTests` (Mermaid) vectors. */
class MermaidParserTest {
    @Test fun flowchartWithSubgraph() {
        val d = MermaidParser.parse("""
            flowchart LR
              subgraph Pipeline[Build Pipeline]
                A[Commit] --> B{Tests pass?}
              end
              B -->|yes| C([Deploy])
              B -.->|no| D[Fix]
              D --> A
        """.trimIndent())
        val k = d?.kind as MermaidDiagram.Kind.Flowchart
        assertEquals(MermaidDiagram.Direction.LEFT_RIGHT, k.direction)
        assertEquals(4, k.nodes.size)
        assertEquals(4, k.edges.size)
        assertEquals(listOf("Build Pipeline"), k.subgraphs.map { it.title })
        assertEquals("Flowchart", d.kindLabel)
        assertEquals(MermaidDiagram.NodeShape.DIAMOND, k.nodes.first { it.id == "B" }.shape)
        assertEquals("yes", k.edges.first { it.to == "C" }.label)
        assertEquals(MermaidDiagram.EdgeStyle.DASHED, k.edges.first { it.to == "D" }.style)
    }

    @Test fun sequenceWithAliases() {
        val d = MermaidParser.parse("""
            sequenceDiagram
              participant U as User
              participant B as Bot
              U->>B: Hello
              B-->>U: Hi there
              U->>B: Thanks
        """.trimIndent())
        val k = d?.kind as MermaidDiagram.Kind.Sequence
        assertEquals(listOf("User", "Bot"), k.participants)
        assertEquals(3, k.messages.size)
        assertTrue(k.messages[1].dashed)
    }

    @Test fun stateDiagram() {
        val d = MermaidParser.parse("stateDiagram-v2\n  [*] --> Idle\n  Idle --> Running : start\n  Running --> [*]")
        val k = d?.kind as MermaidDiagram.Kind.State
        assertEquals(4, k.nodes.size)
        assertEquals(3, k.edges.size)
    }

    @Test fun pie() {
        val d = MermaidParser.parse("pie showData title Budget Split\n  \"Rent\" : 40\n  \"Food\" : 35.5\n  \"Fun\" : 24.5")
        val k = d?.kind as MermaidDiagram.Kind.Pie
        assertEquals("Budget Split", k.title)
        assertTrue(k.showData)
        assertEquals(3, k.slices.size)
    }

    @Test fun otherKindsStayCode() {
        for (src in listOf("classDiagram\n  A <|-- B", "gantt\n  title Plan", "erDiagram\n  A ||--o{ B : has", "mindmap\n  root",
            "timeline\n  title T", "journey\n  title J")) assertNull(src, MermaidParser.parse(src))
    }

    @Test fun aLargeCyclicGraphParsesAndRanks() {
        val src = "graph TD\n" + (0 until 50).joinToString("\n") { "  n$it[\"Step $it --> next\"] --> n${(it + 1) % 50}" }
        val d = MermaidParser.parse(src)
        assertNotNull(d)
        val k = d!!.kind as MermaidDiagram.Kind.Flowchart
        assertEquals(50, k.nodes.size)
        val ranks = MermaidLayout.flowRanks(k.nodes.map { it.id }, k.edges.map { it.from to it.to })
        assertEquals(49, ranks.values.max())
    }

    @Test fun inlineCanvasClamps() {
        val (view, canvas, h) = MermaidLayout.inlineCanvas(2000f to 300f, 340f)
        assertEquals(340f, view)
        assertEquals(340f * 2.8f, canvas, 0.5f)
        assertTrue(h in 120f..360f)
    }
}
