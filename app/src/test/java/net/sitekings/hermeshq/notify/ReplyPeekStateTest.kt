package net.sitekings.hermeshq.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The peek replaces itself and counts the others (upstream ReplyPeek.show). */
class ReplyPeekStateTest {
    private fun alert(chat: String, name: String = "Ivy", body: String = "Done.") = PeekAlert(name, body, "Launch plan", ChatTarget(chat, "ivy", "Launch plan"))

    @Test fun aSecondReplyTakesThePlaceAndCounts() {
        val s = ReplyPeekState()
        s.show(alert("a"))
        assertEquals(0, s.shown.value!!.others)
        s.show(alert("a"))
        assertEquals(0, s.shown.value!!.others)
        s.show(alert("b"))
        assertEquals(1, s.shown.value!!.others)
        s.show(alert("c"))
        assertEquals(2, s.shown.value!!.others)
        val serial = s.shown.value!!.serial
        s.dismiss(serial - 1)
        assertEquals(serial, s.shown.value!!.serial)
        s.dismiss(serial)
        assertNull(s.shown.value)
        s.show(alert("d"))
        assertEquals(0, s.shown.value!!.others)
    }

    @Test fun talkBackHearsWhoWhereAndHowMany() {
        assertEquals("Ivy replied in Launch plan: Done., and 1 more reply", ReplyPeekState.spoken(alert("a"), 1))
        assertEquals("Ivy replied in Launch plan, and 2 more replies", ReplyPeekState.spoken(alert("a", body = ""), 2))
        assertEquals("Ivy replied: Done.", ReplyPeekState.spoken(PeekAlert("Ivy", "Done.", "", ChatTarget("a", "ivy", "")), 0))
    }
}
