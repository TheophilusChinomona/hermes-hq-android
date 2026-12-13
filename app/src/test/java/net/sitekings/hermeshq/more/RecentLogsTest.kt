package net.sitekings.hermeshq.more

import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Recent Logs' query, parsing and level marks (upstream `LogLines`, `CommandCenterAPI.logsQuery`). */
class RecentLogsTest {
    @Test fun queryAsksForTheAgentLogAndALevelFloor() {
        assertEquals(listOf("file" to "agent", "lines" to "200"), LogLines.query(LogLevel.ALL))
        assertEquals(listOf("file" to "agent", "lines" to "200", "level" to "ERROR"), LogLines.query(LogLevel.ERRORS))
        assertEquals(listOf("file" to "agent", "lines" to "50", "level" to "WARNING"), LogLines.query(LogLevel.WARNINGS, 50))
    }

    @Test fun parseKeepsTextLinesWithoutTheirEndings() {
        val json = HermesJson.parseToJsonElement("""{"file":"agent","lines":["one\n","two\r\n",3,null,"","three"]}""")
        assertEquals(listOf("one", "two", "", "three"), LogLines.parse(json))
        assertEquals(emptyList<String>(), LogLines.parse(HermesJson.parseToJsonElement("""{"file":"agent"}""")))
        assertEquals(emptyList<String>(), LogLines.parse(null))
    }

    @Test fun levelIsReadFromTheLinesFirstWords() {
        assertEquals(LogLines.Level.ERROR, LogLines.level("2026-10-13 09:15:02,123 ERROR gateway.run: boom"))
        assertEquals(LogLines.Level.ERROR, LogLines.level("[CRITICAL] disk full"))
        assertEquals(LogLines.Level.WARNING, LogLines.level("2026-10-13 09:15:02,123 WARNING tools.web: slow"))
        assertEquals(LogLines.Level.WARNING, LogLines.level("[WARN] retrying"))
        assertNull(LogLines.level("2026-10-13 09:15:02,123 INFO gateway.run: an ERROR later in the message"))
        assertNull(LogLines.level(""))
    }
}
