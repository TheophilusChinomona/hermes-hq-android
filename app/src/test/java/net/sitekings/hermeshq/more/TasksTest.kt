package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Upstream Tests/Pages/TodoViewsTests.swift's vectors: which tasks each view shows and in what order. */
class TasksTest {
    private val zone = ZoneId.of("America/Chicago")
    /** Wednesday 2026-11-04, 09:41 in Chicago. */
    private val now = ZonedDateTime.of(2026, 11, 4, 9, 41, 0, 0, zone).toInstant()

    private fun task(
        id: String, who: String = "me", bot: String? = null, status: String = "open", note: String = "", due: String? = null,
        section: String? = null, updated: String = "2026-11-04T08:00:00-06:00", created: String = "2026-11-03T08:00:00-06:00",
        doneAt: String? = null, by: String? = null, position: Double = 0.0, choices: List<String> = emptyList(),
    ) = TodoTask(id = id, title = id, who = who, bot = bot, status = status, statusNote = note, due = due, section = section,
        updatedAt = updated, createdAt = created, doneAt = doneAt, createdBy = by, position = position, choices = choices)

    private val lists = listOf(TodoUserSection("work", "Work"), TodoUserSection("home", "Home"))

    private fun groups(tasks: List<TodoTask>, view: TodoView, sort: String = "smart") =
        TodoViews.groups(tasks, view, lists, listOf("default", "finance", "research"), now, sort, zone = zone).map { it.kind to it.tasks.map { t -> t.id } }

    private val list = listOf(
        task("late", due = "2026-11-01"),
        task("cleaning", due = "2026-11-04T18:00:00-06:00"),
        task("apps", due = "2026-11-04T17:00:00-06:00", section = "work"),
        task("dentist", who = "together", bot = "default", status = "ready", note = "Number and a Dec 9 slot", due = "2026-11-04"),
        task("passport", who = "together", bot = "default", status = "working", due = "2026-11-04"),
        task("contract", who = "together", bot = "default", status = "ready", due = "2026-11-05T10:00:00-06:00", updated = "2026-11-04T09:00:00-06:00"),
        task("venues", who = "bot", bot = "research", status = "needs_you", note = "What’s the budget?", due = "2026-11-08", updated = "2026-11-04T09:30:00-06:00"),
        task("invoices", who = "bot", bot = "finance", status = "working", note = "3 of 5 accounts", due = "2026-11-04"),
        task("report", who = "bot", bot = "finance", due = "2026-11-06"),
        task("gift", who = "together", bot = "default", due = "2026-11-12"),
        task("porch"),
        task("desk", section = "home"),
        task("water", status = "done", due = "2026-11-04", doneAt = "2026-11-04T08:10:00-06:00"),
        task("flights", status = "done", section = "work", doneAt = "2026-11-01T08:10:00-06:00"),
        task("ledger", who = "bot", bot = "finance", status = "done", doneAt = "2026-11-04T07:00:00-06:00"),
    )

    @Test fun todayIsYourDayThenWhatWaitsOnYou() {
        val today = groups(list, TodoView.Today)
        assertEquals(listOf(TodoGroupKind.Overdue, TodoGroupKind.Today, TodoGroupKind.Waiting, TodoGroupKind.Next("home"), TodoGroupKind.Done), today.map { it.first })
        assertEquals(listOf("late"), today[0].second)
        assertEquals(listOf("dentist", "passport", "apps", "cleaning"), today[1].second)
        assertEquals(listOf("venues", "contract"), today[2].second)
        assertEquals(listOf("desk"), today[3].second)
        assertEquals(listOf("water"), today[4].second)
    }

    @Test fun aBotsOwnTaskStaysOutOfYourDay() {
        val today = groups(list, TodoView.Today).flatMap { it.second }
        assertFalse(today.contains("invoices"))
        assertTrue(today.contains("venues"))
        assertFalse(groups(list, TodoView.Upcoming).flatMap { it.second }.contains("report"))
        assertFalse(groups(list, TodoView.Inbox).flatMap { it.second }.contains("report"))
    }

    @Test fun upcomingIsEachComingDay() {
        val up = groups(list, TodoView.Upcoming)
        assertEquals(listOf("2026-11-05", "2026-11-08", "2026-11-12").map { TodoGroupKind.Day(it) }, up.map { it.first })
        assertEquals(listOf(listOf("contract"), listOf("venues"), listOf("gift")), up.map { it.second })
    }

    @Test fun inboxIsWhatHasNoList() {
        val loose = setOf("late", "cleaning", "dentist", "passport", "contract", "gift", "porch")
        assertEquals(listOf(loose, setOf("water")), groups(list, TodoView.Inbox).map { it.second.toSet() })
        val orphan = task("orphan", section = "gone")
        val stale = task("stale", updated = "2026-10-10T08:00:00-05:00", created = "2026-10-10T08:00:00-05:00", by = "default")
        val inbox = groups(list + listOf(orphan, stale), TodoView.Inbox)
        assertEquals(listOf(TodoGroupKind.Open, TodoGroupKind.Stale, TodoGroupKind.Done), inbox.map { it.first })
        assertEquals(loose + "orphan", inbox[0].second.toSet())
        assertEquals(listOf("stale"), inbox[1].second)
    }

    @Test fun aListIsItsTasksInYourOrder() {
        val work = groups(list, TodoView.List("work"))
        assertEquals(listOf(TodoGroupKind.Open, TodoGroupKind.Done), work.map { it.first })
        assertEquals(listOf("apps"), work[0].second)
        assertEquals(listOf("flights"), work[1].second)
        val ordered = listOf(task("b", section = "work", position = 2.0), task("a", due = "2026-11-09", section = "work", position = 1.0),
            task("c", due = "2026-11-05", section = "work", position = 3.0))
        assertEquals(listOf("a", "b", "c"), groups(ordered, TodoView.List("work"))[0].second)
    }

    @Test fun futureBotChecksStayInBots() {
        for (check in listOf("2026-11-04T15:41:01Z", "2026-11-05", "2026-11-05T01:00:00+09:00")) {
            val item = task("Check the paper kite", who = "bot", bot = "default", status = "ready").copy(nextCheck = check)
            assertFalse(TodoViews.waitsOnYou(item, now, zone))
            assertTrue(groups(listOf(item), TodoView.Today).isEmpty())
            assertEquals(listOf(item.id), groups(listOf(item), TodoView.Bots).first().second)
            assertEquals(0, TodoViews.openCount(listOf(item), TodoView.Today, now = now, zone = zone))
            assertEquals(1, TodoViews.openCount(listOf(item), TodoView.Bots, now = now, zone = zone))
        }
    }

    @Test fun readyWithoutAFutureCheckStillWaits() {
        for (check in listOf(null, "invalid", "2026-11-03", "2026-11-04", "2026-11-04T15:40:59Z", "2026-11-04T15:41:00Z")) {
            val item = task("Review the paper boat", who = "bot", bot = "default", status = "ready").copy(nextCheck = check)
            assertTrue(check ?: "nil", TodoViews.waitsOnYou(item, now, zone))
            assertEquals(TodoGroupKind.Waiting, groups(listOf(item), TodoView.Today).first().first)
        }
    }

    @Test fun futureStartsGateEveryTodaySection() {
        for (who in listOf("me", "together", "bot")) for (status in listOf("open", "working", "ready")) for (due in listOf(null, "2026-11-03", "2026-11-04")) {
            val item = task("Paper kite", who = who, bot = "default", status = status, due = due, section = "home").copy(starts = "2026-11-05")
            assertTrue(groups(listOf(item), TodoView.Today).isEmpty())
            assertFalse(TodoViews.waitsOnYou(item, now, zone))
            assertEquals(listOf(item.id), groups(listOf(item), TodoView.List("home")).first().second)
            assertEquals(listOf(item.id), groups(listOf(item), if (who == "bot") TodoView.Bots else TodoView.Upcoming).first().second)
        }
    }

    @Test fun navigationCountsAgreeWithEveryView() {
        val sections = (0 until 100).map { TodoUserSection("list$it", "List $it") }
        val items = list.toMutableList()
        for (index in 0 until 500) {
            items += TodoTask(id = "a$index", title = "Item", who = if (index % 2 == 0) "bot" else "me",
                status = listOf("ready", "open", "needs_you", "done", "working")[index % 5],
                due = listOf(null, "2026-11-03", "2026-11-04", "2026-11-05", null, null, null)[index % 7],
                section = sections[index % 100].id, starts = listOf(null, "2026-11-03", "2026-11-04", "2026-11-05")[index % 4], goal = "paused")
        }
        items += TodoTask(id = "later", title = "Later", who = "bot", status = "ready", nextCheck = "2026-11-04T10:00:00-06:00")
        val counts = TodoViews.counts(items, sections, now, zone)
        val views = listOf(TodoView.Today, TodoView.Upcoming, TodoView.Inbox, TodoView.Bots) + sections.map { TodoView.List(it.id) }
        for (v in views) {
            val grouped = TodoViews.groups(items, v, sections, now = now, paused = setOf("paused"), zone = zone)
            assertEquals(v.key, TodoViews.openCount(grouped), counts[v.key] ?: 0)
        }
    }

    @Test fun datesReadDaysAndMoments() {
        assertEquals(false, TodoDates.due("2026-11-05", zone)?.hasTime)
        assertEquals(ZonedDateTime.of(2026, 11, 5, 0, 0, 0, 0, zone).toInstant(), TodoDates.due("2026-11-05", zone)?.date)
        assertEquals(true, TodoDates.due("2026-11-05T17:00:00-06:00", zone)?.hasTime)
        assertEquals(TodoDates.moment("2026-11-05T23:00:00Z"), TodoDates.moment("2026-11-05T23:00:00.000000+00:00"))
        assertEquals(ZonedDateTime.of(2026, 11, 5, 9, 30, 0, 0, zone).toInstant(), TodoDates.moment("2026-11-05T09:30:00", zone))
        assertNull(TodoDates.due("invalid", zone))
        assertEquals("2026-11-05T17:00:00-06:00", TodoDates.wire(java.time.LocalDate.of(2026, 11, 5), java.time.LocalTime.of(17, 0), zone))
        assertEquals("Tomorrow", TodoViews.dayHeading("2026-11-05", now, zone))
        assertEquals("Fri, Nov 6", TodoViews.dayHeading("2026-11-06", now, zone))
    }

    @Test fun readsTheWireLeniently() {
        val t = TodoTask.from(json("""{"id":"t1","rev":"x","title":"A","priority":7,"bot":"","due":"","tags":[" a ",3,""],"steps":[{"id":"s1","title":"x","done":true}],"section":null}"""))!!
        assertEquals(0, t.rev); assertEquals(0, t.priority); assertNull(t.bot); assertNull(t.due); assertEquals(listOf("a"), t.tags)
        assertEquals(1, t.steps.size); assertNull(t.section)
        val a = TodoListAnswer.from(json("""{"rev":5,"unchanged":true}"""))!!
        assertTrue(a.unchanged); assertNull(a.tasks)
        val conflict = TasksApi.conflictTask(json("""{"detail":{"task":{"id":"t1","rev":4,"title":"B"}}}"""))!!
        assertEquals(4, conflict.rev)
        assertTrue(TaskEdits.clashes(t, conflict, setOf("title")))
        assertFalse(TaskEdits.clashes(t, conflict, setOf("status")))
    }

    @Test fun bodiesCarryOnlyWhatWasSet() {
        assertEquals(setOf("title"), TasksStore.newTaskFields(" Buy milk ", "", null, null).keys)
        val all = TasksStore.newTaskFields("x", "n", "2026-11-05", "work", who = "together", bot = "finance", priority = 2)
        assertEquals(setOf("title", "notes", "due", "section", "who", "bot", "priority"), all.keys)
        assertEquals(JsonPrimitive("finance"), all["bot"])
        val local = TodoUserSection(TodoIDs.local(), "Errands")
        assertEquals(JsonPrimitive(""), local.json()["id"])
        assertEquals(JsonPrimitive(true), local.json()["today"])
    }
}
