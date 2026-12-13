package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Upstream Tests/Pages/TasksTriageTests.swift's vectors for allTags, the Completed Logbook and the tag picker. */
class TasksBookTest {
    private val zone = ZoneId.of("America/Chicago")
    /** 2026-11-18 10:00 in Chicago. */
    private val now = ZonedDateTime.of(2026, 11, 18, 10, 0, 0, 0, zone).toInstant()

    private fun task(id: String, title: String, status: String = "open", tags: List<String> = emptyList(), doneAt: String? = null) =
        TodoTask(id = id, title = title, who = "me", status = status, tags = tags, doneAt = doneAt,
            createdAt = "2026-10-01T08:00:00-05:00", updatedAt = "2026-10-01T08:00:00-05:00")

    @Test fun allTagsCountsFrequency() {
        val tasks = listOf(
            task("a", "Draft Q4 budget", tags = listOf("finance", "q4")), task("b", "Pay vendor", tags = listOf("Finance")),
            task("c", "Order cables", tags = listOf("office")), task("d", "Archive receipt", "done", listOf("finance", "done-only")),
        )
        assertEquals(listOf("finance", "done-only", "office", "q4"), TodoBook.allTags(tasks))
    }

    @Test fun logbookGroupsCompletedTasksChronologicallyAndSearches() {
        val tasks = listOf(
            task("open-one", "Still open"),
            task("done-today", "Send contract", "done", listOf("legal"), "2026-11-18T09:15:00-06:00"),
            task("done-yesterday", "File receipts", "done", doneAt = "2026-11-17T16:00:00-06:00"),
            task("done-week", "Book dentist", "done", doneAt = "2026-11-14T11:00:00-06:00"),
            task("done-month", "Renew passport", "done", doneAt = "2026-11-02T11:00:00-06:00"),
            task("done-oct", "Autumn cleanup", "done", doneAt = "2026-10-12T10:00:00-05:00"),
        )
        val groups = TodoBook.logbook(tasks, "", now, zone)
        assertEquals(listOf("Today", "Yesterday", "This Week", "Earlier This Month", "October 2026"), groups.map { it.title })
        assertEquals(listOf("done-today", "done-yesterday", "done-week", "done-month", "done-oct"), groups.flatMap { it.tasks }.map { it.id })
        val searched = TodoBook.logbook(tasks, "legal", now, zone)
        assertEquals(1, searched.size)
        assertEquals(listOf("done-today"), searched[0].tasks.map { it.id })
    }

    @Test fun tagPickerTogglesFiltersCommitsCommaSeparatedAndCapsAtTen() {
        var saved = emptyList<String>()
        val picker = TodoTagPicker(listOf("money"), listOf("money", "hiring", "q4", "home")) { saved = it }
        assertEquals(listOf("money", "hiring", "q4", "home"), picker.allKnown)
        picker.input = "hi"
        assertEquals(listOf("hiring"), picker.filteredKnown)
        picker.toggle("hiring")
        assertTrue(picker.isSelected("hiring"))
        picker.toggle("money")
        assertFalse(picker.isSelected("money"))
        picker.input = "#2026, taxes, hiring"
        picker.commit()
        assertEquals(listOf("hiring", "2026", "taxes"), saved)

        val capped = TodoTagPicker((1..9).map { "t$it" }, emptyList()) { saved = it }
        capped.input = "t10, t11, t12"
        assertFalse(capped.commit())
        assertEquals(0, capped.slots)
        assertEquals("t11, t12", capped.input)
        capped.toggle("t1")
        capped.addFromInput()
        assertEquals("t11", capped.selected.last())
        assertEquals("t12", capped.input)
        capped.input = ""
        assertTrue(capped.commit())
        assertEquals(10, saved.size)
        assertEquals("t11", saved.last())
    }
}
