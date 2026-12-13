package net.sitekings.hermeshq

import net.sitekings.hermeshq.model.Head
import org.junit.Assert.assertEquals
import org.junit.Test

/** Vectors from upstream Tests/HeadModelTests.swift (the spec 02 §10.3 table is stale for ivy and otto). */
class HeadTest {
    @Test fun hashVectors() {
        assertEquals(2470140894L, Head.hash("default"))
        assertEquals(2466054493L, Head.hash("ivy"))
        assertEquals(3348504771L, Head.hash("hermes"))
        assertEquals(3797079355L, Head.hash("inbox"))
        assertEquals(501755363L, Head.hash("otto"))
        assertEquals(Head.hash("Otto "), Head.hash("otto"))
    }

    @Test fun defaultHeads() {
        assertEquals(Head("wine", "round", 322657247L), Head.default("default"))
        assertEquals(Head("teal", "square", 318570846L), Head.default("ivy"))
        Head.default("hermes").let { assertEquals("butter", it.color); assertEquals("round", it.form) }
        Head.default("inbox").let { assertEquals("pink", it.color); assertEquals("round", it.form) }
        assertEquals(Head("grape", "square", 501755363L), Head.default("otto"))
        assertEquals(Head.default("ivy"), Head.default("  Ivy "))
        assertEquals(Head.default("default"), Head.default("   "))
    }
}
