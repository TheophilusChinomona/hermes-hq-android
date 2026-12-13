package net.sitekings.hermeshq

import net.sitekings.hermeshq.model.RosterRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class RosterRulesTest {
    @Test fun names() {
        assertEquals("Hermes", RosterRules.readableProfile("default"))
        assertEquals("Research Buddy", RosterRules.readableProfile("research-buddy"))
        assertEquals("Otto", RosterRules.botName("otto", "  ", null))
        assertEquals("Herald Prime", RosterRules.botName("herald", "Herald Prime", "Ignored"))
    }

    @Test fun previews() {
        assertEquals("Model changed to model-x", RosterRules.rowPreview("[System: The active model for this chat has changed to vendor/model-x]"))
        assertEquals("Done with the report", RosterRules.rowPreview("Message from agent 'wren': **Done** with the report"))
        assertEquals("hello", RosterRules.rowPreview("[SILENT] hello"))
        assertEquals("", RosterRules.rowPreview(null))
    }

    @Test fun deliverySenders() {
        assertEquals("wren", RosterRules.deliverySender("Message from agent 'Wren': hi"))
        assertEquals("hermes", RosterRules.deliverySender("Message from agent 'default': hi"))
        assertNull(RosterRules.deliverySender("hi there"))
    }

    @Test fun dateGroupsRollOverAt4am() {
        val now = Instant.parse("2026-05-10T12:00:00Z")
        val z = ZoneOffset.UTC
        assertEquals("Earlier today", RosterRules.dateGroup(Instant.parse("2026-05-10T05:00:00Z").toEpochMilli(), now, z))
        // 3 AM belongs to the previous logical day.
        assertEquals("Yesterday", RosterRules.dateGroup(Instant.parse("2026-05-10T03:00:00Z").toEpochMilli(), now, z))
    }
}

class RecentPartTest {
    private val zone = java.time.ZoneId.of("America/New_York")
    private val now = java.time.ZonedDateTime.of(2026, 12, 12, 9, 0, 0, 0, zone).toInstant()
    private fun at(d: Int, h: Int) = java.time.ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @org.junit.Test fun parts() {
        val r = net.sitekings.hermeshq.model.RosterRules
        org.junit.Assert.assertEquals("Today", r.recentPart(at(12, 1), now, zone))
        org.junit.Assert.assertEquals("Yesterday", r.recentPart(at(11, 23), now, zone))
        org.junit.Assert.assertEquals("This Week", r.recentPart(at(6, 12), now, zone))
        org.junit.Assert.assertEquals("Older", r.recentPart(at(5, 12), now, zone))
        org.junit.Assert.assertEquals("Older", r.recentPart(0, now, zone))
    }
}
