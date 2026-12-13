package net.sitekings.hermeshq.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListContinuationTest {
    /** Applies a new line at the end of [text] (or at [at]) and returns the field afterwards. */
    private fun enter(text: String, at: Int = text.length): String {
        val e = ListContinuation.newline(text, at) ?: return text.substring(0, at) + "\n" + text.substring(at)
        return text.substring(0, e.start) + e.text + text.substring(e.end)
    }

    @Test fun bulletsCarryOn() {
        assertEquals("- milk\n- ", enter("- milk"))
        assertEquals("* milk\n* ", enter("* milk"))
        assertEquals("+ milk\n+ ", enter("+ milk"))
        assertEquals("• milk\n• ", enter("• milk"))
    }

    @Test fun numbersCount() {
        assertEquals("1. Plan\n2. ", enter("1. Plan"))
        assertEquals("9) Plan\n10) ", enter("9) Plan"))
        assertEquals("Intro\n3. Ship it\n4. ", enter("Intro\n3. Ship it"))
    }

    @Test fun indentAndChecklistsCarryOn() {
        assertEquals("- a\n  - b\n  - ", enter("- a\n  - b"))
        assertEquals("- [x] done\n- [ ] ", enter("- [x] done"))
        assertEquals("1. [ ] one\n2. [ ] ", enter("1. [ ] one"))
    }

    @Test fun anEmptyItemEndsTheList() {
        assertEquals("- milk\n", enter("- milk\n- "))
        assertEquals("1. a\n", enter("1. a\n2. "))
        assertEquals("- [x] a\n", enter("- [x] a\n- [ ] "))
        assertEquals("", enter("  - "))
    }

    @Test fun aSplitItemTakesTheRestOfTheLine() {
        assertEquals("- milk\n- eggs", enter("- milkeggs", at = 6))
        assertEquals("1. a\n2. b\n3. c", enter("1. a\n2. bc", at = 9))
    }

    @Test fun plainLinesAndMarkersAreLeftAlone() {
        assertNull(ListContinuation.newline("Hello", 5))
        assertNull(ListContinuation.newline("-milk", 5))         // no space: not a list
        assertNull(ListContinuation.newline("1.5 litres", 10))   // a number, not an item
        assertNull(ListContinuation.newline("- milk", 1))        // cursor inside the marker
        assertNull(ListContinuation.newline("", 0))
    }

    @Test fun aSelectionIsReplaced() {
        val e = ListContinuation.newline("- milk and eggs", 6, 15)!!
        assertEquals(ListContinuation.Edit(6, 15, "\n- "), e)
    }
}
