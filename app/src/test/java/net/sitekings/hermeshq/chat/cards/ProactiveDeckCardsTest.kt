package net.sitekings.hermeshq.chat.cards

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.CardStatus
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.PendingAction
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** [proactive-deck] The iPhone's Tests/Proactivity/ProactiveDeckCardsTests.swift vectors: ids, the admitted deck, states, the store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProactiveDeckCardsTest {
    private data class Words(val title: String, val pitch: String, val plan: String)
    private val agenda = Words("Draft the agenda for Thursday's review",
        "Thursday's 10:00 review has no agenda yet, and three open items from last week fit it.",
        "Read last week's notes and draft a one-page agenda.")
    private val quotes = Words("Compare the two venue quotes",
        "Both quotes for the spring offsite arrived this week. I can put them side by side with the totals.",
        "Compare both quotes and summarise the differences.")
    private val reminder = Words("Send the reminder to the whole list", "The reminder is ready to go out to everyone on the list today.", "Send the reminder now.")

    private fun s(v: String) = JsonPrimitive(v)
    private fun proposal(w: Words, icon: String = "draft", category: String = "prepared_draft") =
        JsonObject(mapOf("title" to s(w.title), "pitch" to s(w.pitch), "action_prompt" to s(w.plan), "icon" to s(icon), "category" to s(category)))
    private fun arguments(vararg p: JsonElement) = JsonObject(mapOf("intro" to s("Tasks I could help with:"), "tasks" to JsonArray(p.toList())))
    private fun admittedCard(id: String, w: Words, icon: String = "draft", category: String = "prepared_draft", source: String? = null, loop: String? = null): JsonElement {
        val o = linkedMapOf<String, JsonElement>("card_id" to s(id), "title" to s(w.title), "pitch" to s(w.pitch), "action_prompt" to s(w.plan),
            "icon" to s(icon), "category" to s(category), "loop_id" to (loop?.let(::s) ?: JsonNull))
        source?.let { o["source"] = s(it) }
        return JsonObject(o)
    }
    private fun answer(vararg cards: JsonElement, skipped: List<String> = emptyList()) = JsonObject(mapOf(
        "ok" to JsonPrimitive(true), "intro" to s("Tasks I could help with:"), "shown" to JsonPrimitive(cards.size), "tasks" to JsonArray(cards.toList()),
        "skipped" to JsonArray(skipped.map(::s))))
    private fun deckCall(args: JsonObject, result: JsonElement?, running: Boolean = false, failed: Boolean = false, id: String = "tc-deck") =
        Part.Tool(id, ProactiveDeckCards.TOOL, args.toString(), result = result, isError = failed, completedAt = if (running) null else 1.0)
    private fun task(id: String, w: Words, source: String? = null) = ProactiveDeckCards.Task(id, w.title, w.pitch, w.plan, "draft", "prepared_draft", source)

    @Test fun cardIdMatchesPython() {
        assertEquals("pt-87b9a64f07", ProactiveDeckCards.cardId(agenda.title, agenda.pitch))
        assertEquals("pt-87b9a64f07", ProactiveDeckCards.cardId("  Draft the agenda   for Thursday's review ", agenda.pitch))
        assertEquals("pt-19d560e6af", ProactiveDeckCards.cardId(quotes.title, quotes.pitch))
        assertEquals("pt-79d01f7e6d", ProactiveDeckCards.cardId(reminder.title, reminder.pitch))
        assertEquals("Sort the inbox labels", ProactiveDeckCards.collapse("Sort\u001Fthe inbox labels"))
        assertEquals("pt-f8172aaef4", ProactiveDeckCards.cardId("Sort\u001Fthe inbox labels", "Twelve labels are unused since spring and can be merged."))
        val cooks = "🧑‍🍳".repeat(40)
        val cut = ProactiveDeckCards.prefix(ProactiveDeckCards.collapse(cooks), 90)
        assertEquals(90, cut.codePointCount(0, cut.length))
        assertEquals("pt-db1cbfbbf7", ProactiveDeckCards.cardId(cut, "A pitch that is long enough to count here."))
    }

    @Test fun cardIdShape() {
        for (good in listOf("pt-a1b2c3d4e5", "pt_0", "PT-ABC123", "pt-87b9a64f07")) assertTrue(good, ProactiveDeckCards.isCardId(good))
        for (bad in listOf("", "pt a1", "pt-a1]", "pt:a1", "pt/a1", "pt-é1", "pt-🧑", "a".repeat(65))) assertFalse(bad, ProactiveDeckCards.isCardId(bad))
    }

    @Test fun theDeckIsTheServersAdmittedCards() {
        val args = arguments(proposal(agenda, category = "pre_event"), proposal(quotes, icon = "compare"))
        val result = answer(admittedCard("pt-a1b2c3d4e5", agenda, category = "pre_event", source = "Calendar · Thu 10:00"),
            admittedCard("pt-0f9e8d7c6b", quotes, icon = "compare", loop = "loop-42"))
        val deck = ProactiveDeckCards.parse(deckCall(args, result))!!
        assertEquals("Tasks I could help with:", deck.intro)
        assertEquals(listOf("pt-a1b2c3d4e5", "pt-0f9e8d7c6b"), deck.tasks.map { it.id })
        assertEquals("pt-a1b2c3d4e5,pt-0f9e8d7c6b", deck.id)
        assertEquals(agenda.pitch, deck.tasks[0].pitch); assertEquals(agenda.plan, deck.tasks[0].actionPrompt)
        assertEquals("pre_event", deck.tasks[0].category); assertEquals("Calendar · Thu 10:00", deck.tasks[0].source); assertNull(deck.tasks[0].loopId)
        assertEquals("compare", deck.tasks[1].icon); assertNull(deck.tasks[1].source); assertEquals("loop-42", deck.tasks[1].loopId)
        // The result alone is enough, and as JSON text reads the same.
        assertEquals(deck, ProactiveDeckCards.parse(deckCall(JsonObject(emptyMap()), result)))
        assertEquals(deck, ProactiveDeckCards.parse(deckCall(JsonObject(emptyMap()), JsonPrimitive(result.toString()))))
    }

    @Test fun onlyAFinishedAdmittedCallDraws() {
        val args = arguments(proposal(agenda), proposal(reminder), proposal(quotes))
        val result = answer(admittedCard("pt-a1b2c3d4e5", agenda), admittedCard("pt-0f9e8d7c6b", quotes), skipped = listOf("Blocked 'Send the reminder to the whole list'."))
        assertEquals(listOf(agenda.title, quotes.title), ProactiveDeckCards.parse(deckCall(args, result))!!.tasks.map { it.title })
        assertEquals(3, ProactiveDeckCards.proposed(args).size)
        assertNull(ProactiveDeckCards.parse(deckCall(args, null, running = true)))
        assertNull(ProactiveDeckCards.parse(deckCall(args, result, failed = true)))
        assertNull(ProactiveDeckCards.parse(deckCall(args, null)))
        val refusals = listOf(
            JsonObject(mapOf("ok" to JsonPrimitive(false), "error" to s("Proactivity is off."))),
            JsonObject(mapOf("ok" to JsonPrimitive(true), "intro" to s("x"), "shown" to JsonPrimitive(0), "tasks" to JsonArray(emptyList()))),
            JsonObject(mapOf("ok" to s("true"), "tasks" to JsonArray(listOf(admittedCard("pt-a1b2c3d4e5", agenda))))),
            JsonObject(mapOf("tasks" to JsonArray(listOf(admittedCard("pt-a1b2c3d4e5", agenda))))),
            s("Error: the tool timed out"), JsonNull,
        )
        for (r in refusals) assertNull(r.toString(), ProactiveDeckCards.parse(deckCall(args, r)))
        assertNull(ProactiveDeckCards.parse(deckCall(args, result).copy(toolName = "web_search")))
    }

    @Test fun startMessageAndBubbleWords() {
        val card = task("pt-a1b2c3d4e5", agenda)
        val msg = ProactiveDeckCards.startMessage(card)
        assertTrue(msg.startsWith("[Hermes HQ proactive pt-a1b2c3d4e5: start]"))
        assertEquals("pt-a1b2c3d4e5" to "start", ProactiveDeckCards.action(msg))
        assertEquals(agenda.title, ProactiveDeckCards.bubbleWords(msg))
        assertEquals(agenda.title, CardWire.bubbleWords(msg))
        assertNull(ProactiveDeckCards.bubbleWords("Just a normal message"))
        val you = ChatMessage("u1", ChatMessage.Role.USER, listOf(Part.Text(msg)))
        assertEquals(setOf("pt-a1b2c3d4e5"), ProactiveDeckCards.startedIds(listOf(you)))
        assertEquals(setOf("pt-a1b2c3d4e5"), ProactiveDeckCards.startedIds(emptyList(), listOf(msg)))
    }

    @Test fun remoteStates() {
        val parsed = ProactiveDeckCards.parseStatesResponse("""{"ok":true,"states":{"pt-1111111111":"started","pt-2222222222":"hidden","pt-3333333333":"pending","pt-4444444444":7}}""")
        assertEquals(mapOf("pt-1111111111" to CardStatus.STARTED, "pt-2222222222" to CardStatus.HIDDEN, "pt-3333333333" to CardStatus.PENDING), parsed)
        val remote = mapOf("pt-2222222222" to CardStatus.HIDDEN, "pt-3333333333" to CardStatus.PENDING, "pt-4444444444" to CardStatus.EXPIRED)
        val settled = setOf("pt-1111111111", "pt-2222222222", "pt-3333333333", "pt-4444444444")
        assertEquals(setOf("pt-1111111111", "pt-3333333333"), ProactiveDeckCards.takenBack(remote, true, settled))
        assertEquals(setOf("pt-3333333333"), ProactiveDeckCards.takenBack(remote, false, settled))
        assertNull(ProactiveDeckCards.parseStates("<html>busy</html>"))
        assertTrue(ProactiveDeckCards.parseStatesResponse("{}").isEmpty())
        assertEquals(CardStatus.EXPIRED, ProactiveDeckCards.unhiddenStatus("""{"ok":true,"task":{"card_id":"pt-1111111111","status":"expired"}}"""))
        assertEquals(CardStatus.PENDING, ProactiveDeckCards.unhiddenStatus("""{"ok":true,"task":{"status":"pending"}}"""))
        assertNull(ProactiveDeckCards.unhiddenStatus("""{"ok":true}"""))
    }

    @Test fun startedWins() {
        val states = ProactiveDeckCards.States()
        assertTrue(states.hide("pt-1111111111"))
        assertTrue(states.merge(mapOf("pt-1111111111" to CardStatus.STARTED)))
        assertEquals(listOf("pt-1111111111"), states.started); assertTrue(states.hidden.isEmpty())
        val kept = ProactiveDeckCards.States()
        assertTrue(kept.start("pt-2222222222"))
        assertFalse(kept.merge(mapOf("pt-2222222222" to CardStatus.HIDDEN)))
        assertFalse(kept.hide("pt-2222222222"))
        val both = ProactiveDeckCards.States(started = listOf("pt-3333333333"), hidden = listOf("pt-3333333333", "pt-4444444444"))
        assertEquals(listOf("pt-4444444444"), both.hidden)
        assertTrue(both.start("pt-4444444444")); assertTrue(both.hidden.isEmpty())
        val local = ProactiveDeckCards.States(hidden = listOf("pt-5555555555"))
        assertFalse(local.merge(mapOf("pt-5555555555" to CardStatus.PENDING)))
        assertTrue(local.merge(mapOf("pt-6666666666" to CardStatus.HIDDEN, "pt-7777777777" to CardStatus.STARTED)))
        assertFalse(local.merge(mapOf("pt-6666666666" to CardStatus.HIDDEN, "pt-7777777777" to CardStatus.STARTED)))
    }

    @Test fun waitingActions() {
        var waiting = emptyList<PendingAction>()
        waiting = ProactiveDeckCards.queueing(PendingAction("pt-1111111111", false), waiting)
        waiting = ProactiveDeckCards.queueing(PendingAction("pt-1111111111", false), waiting)
        assertEquals(listOf(PendingAction("pt-1111111111", false)), waiting)
        waiting = ProactiveDeckCards.queueing(PendingAction("pt-2222222222", true), waiting)
        waiting = ProactiveDeckCards.queueing(PendingAction("pt-1111111111", true), waiting)
        assertEquals(listOf(PendingAction("pt-2222222222", true), PendingAction("pt-1111111111", true)), waiting)
        waiting = ProactiveDeckCards.queueing(PendingAction("pt-2222222222", false), waiting)
        assertEquals(2, waiting.size); assertTrue(waiting.all { it.start })
        assertEquals(PendingAction("pt-1111111111", true), PendingAction.of(PendingAction("pt-1111111111", true).stored))
        assertEquals(PendingAction("pt-2222222222", false), PendingAction.of("hide:pt-2222222222"))
        assertNull(PendingAction.of("hide:pt bad]")); assertNull(PendingAction.of("open:pt-2222222222")); assertNull(PendingAction.of("nonsense"))
    }

    @Test fun settledLabels() {
        val t1 = task("pt-1111111111", agenda); val t2 = task("pt-2222222222", quotes); val t3 = task("pt-3333333333", reminder)
        val one = ProactiveDeckCards.Deck("d1", ProactiveDeckCards.DEFAULT_INTRO, listOf(t1))
        val three = ProactiveDeckCards.Deck("d3", ProactiveDeckCards.DEFAULT_INTRO, listOf(t1, t2, t3))
        val oneHidden = ProactiveDeckCards.Row(one, "r", emptySet(), setOf(t1.id))
        assertEquals("Task hidden", ProactiveDeckCards.settledLabel(oneHidden))
        assertEquals("Tasks hidden", ProactiveDeckCards.settledLabel(ProactiveDeckCards.Row(three, "r", emptySet(), setOf(t1.id, t2.id), setOf(t3.id))))
        assertEquals("Started: ${agenda.title} · 2 hidden", ProactiveDeckCards.settledLabel(ProactiveDeckCards.Row(three, "r", setOf(t1.id), setOf(t2.id, t3.id))))
        val lapsed = ProactiveDeckCards.Row(one, "r", emptySet(), emptySet(), setOf(t1.id))
        assertTrue(lapsed.pendingTasks.isEmpty()); assertEquals("No longer current", ProactiveDeckCards.settledLabel(lapsed))
        assertEquals("Hidden · Fewer like this", ProactiveDeckCards.undoLabel(oneHidden.copy(undoId = t1.id)))
        assertEquals("Hidden · Fewer like this · Undo", ProactiveDeckCards.undoLabel(oneHidden.copy(undoId = t1.id, canUndo = true)))
        // The card's header: where it came from, else the intro without its colon.
        assertEquals("Calendar" to " · Thu 10:00", ProactiveDeckCards.headerWords(task("x", agenda, "Calendar · Thu 10:00"), ProactiveDeckCards.DEFAULT_INTRO))
        assertEquals("Tasks I could help with" to "", ProactiveDeckCards.headerWords(t1, ProactiveDeckCards.DEFAULT_INTRO))
    }

    @Test fun undoNeedsAnUnhidePlugin() {
        assertFalse(ProactiveDeckCards.supportsUnhide(null)); assertFalse(ProactiveDeckCards.supportsUnhide(""))
        assertFalse(ProactiveDeckCards.supportsUnhide("0.7.9")); assertFalse(ProactiveDeckCards.supportsUnhide("0.8.0-alpha.1"))
        assertTrue(ProactiveDeckCards.supportsUnhide("0.8.0-beta.1")); assertTrue(ProactiveDeckCards.supportsUnhide("0.8.0")); assertTrue(ProactiveDeckCards.supportsUnhide("0.10.2"))
        assertEquals("/api/plugins/hermes-hq-proactive/tasks/pt-1111111111/unhide", ProactiveDeckCards.taskPath("pt-1111111111", "unhide"))
        assertEquals("0.8.0-beta.1", ProactiveDeckStore.version("""{"version":"0.8.0-beta.1","enabled":true}"""))
        assertNull(ProactiveDeckStore.version("{}"))
        assertEquals(5_000L, ProactiveDeckCards.UNDO_MILLIS)
    }

    @Test fun checkInLine() {
        assertEquals("Proactivity" to "Morning check-in", ProactiveDeckCards.checkInLine("Proactivity", "Check-in"))
        assertEquals("Midday check-in", ProactiveDeckCards.checkInLine("Proactivity midday", "Check-in")?.second)
        assertEquals("Midday check-in", ProactiveDeckCards.checkInLine("Proactivity", "Proactivity Check-in (midday)")?.second)
        assertEquals("Check-in you asked for", ProactiveDeckCards.checkInLine("Proactivity", "Check-in (manual)")?.second)
        assertNull(ProactiveDeckCards.checkInLine("Proactivity", "Your flight moved to 9:40"))
        assertNull(ProactiveDeckCards.checkInLine("Inbox watch", "Check-in"))
    }

    // ---- The store, on one dedicated thread ----

    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "deck-store").apply { isDaemon = true } }.asCoroutineDispatcher()
    private fun prefs() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("deck-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private class FakeClient(var answer: (String, String) -> Pair<Int, String>) : ProactiveDeckStore.Client {
        val log = ArrayList<Triple<String, String, List<Pair<String, String>>>>()
        override suspend fun rest(method: String, path: String, query: List<Pair<String, String>>): Pair<Int, String> {
            log += Triple(method, path, query); return answer(method, path)
        }
    }

    private fun onThread(body: suspend CoroutineScope.(ProactiveDeckStore) -> Unit) = runBlocking(thread) {
        val store = ProactiveDeckStore(prefs(), CoroutineScope(coroutineContext + SupervisorJob()))
        body(store)
    }

    @Test fun undoBeforeTheHideWentOutSendsNothing() = onThread { store ->
        val scope = "account|otto"
        val client = FakeClient { _, _ -> throw java.io.IOException("offline") }
        store.hide("pt-1111111111", scope, client, listOf("profile" to "otto"))
        // The Hide waits (no answer); Undo drops it here.
        val said = CompletableDeferred<Boolean>()
        kotlinx.coroutines.yield()
        store.undoHide("pt-1111111111", scope, client, listOf("profile" to "otto")) { said.complete(it) }
        assertTrue(withTimeout(5_000) { said.await() })
        assertTrue(store.waiting(scope).isEmpty())
        assertTrue(store.states(scope).hidden.isEmpty())
    }

    @Test fun undoAfterTheHideWentOutAsksThePlugin() = onThread { store ->
        val scope = "account|otto"
        val query = listOf("profile" to "otto")
        store.noteVersion("0.8.0-beta.1", scope)
        assertTrue(store.canUndoHide(scope)); assertFalse(store.canUndoHide("account|ivy"))
        val client = FakeClient { _, _ -> 200 to """{"ok":true}""" }
        store.hide("pt-1111111111", scope, client, query, timed = false)
        val input = store.rowsInput(emptyList(), emptyList(), scope)
        assertEquals("pt-1111111111", input.undoId); assertTrue(input.canUndo)
        store.sendWaiting(client, query, scope)
        assertTrue(store.waiting(scope).isEmpty())
        val said = CompletableDeferred<Boolean>()
        store.undoHide("pt-1111111111", scope, client, query) { said.complete(it) }
        assertEquals(listOf("pt-1111111111"), store.states(scope).hidden) // hidden until the plugin answers
        assertTrue(withTimeout(5_000) { said.await() })
        assertTrue(store.states(scope).hidden.isEmpty())
        assertEquals("/api/plugins/hermes-hq-proactive/tasks/pt-1111111111/unhide", client.log.last().second)
        assertEquals(query, client.log.last().third)
        // An older plugin has no such route: hidden again, and no Undo for this bot any more.
        client.answer = { _, _ -> 404 to "" }
        store.hide("pt-2222222222", scope, null, query)
        val later = CompletableDeferred<Boolean>()
        // Handed over already (no client: nothing waits), so the plugin is asked.
        store.undoHide("pt-2222222222", scope, client, query) { later.complete(it) }
        assertFalse(withTimeout(5_000) { later.await() })
        assertEquals(listOf("pt-2222222222"), store.states(scope).hidden)
        assertFalse(store.canUndoHide(scope))
    }

    @Test fun syncBringsBackACardUndoneElsewhere() = onThread { store ->
        val scope = "account|otto"
        store.hide("pt-6666666666", scope, null, emptyList())
        store.hide("pt-7777777777", scope, null, emptyList())
        val client = FakeClient { _, path ->
            when {
                path.endsWith("/status") -> 200 to """{"version":"0.8.0-beta.1"}"""
                path.endsWith("/tasks/states") -> 200 to """{"ok":true,"states":{"pt-7777777777":"hidden"}}"""
                else -> 200 to """{"ok":true}"""
            }
        }
        val before = store.revision.value
        store.sync(client, emptyList(), scope)
        withTimeout(5_000) { while (store.states(scope).hidden.size != 1) kotlinx.coroutines.delay(10) }
        assertEquals(listOf("pt-7777777777"), store.states(scope).hidden)
        assertTrue(store.revision.value > before)
        assertEquals(listOf("PUT", "GET", "GET"), client.log.map { it.first })
    }

    @Test fun statesSurviveARelaunch() = runBlocking(thread) {
        val p = prefs()
        val first = ProactiveDeckStore(p, CoroutineScope(coroutineContext + SupervisorJob()))
        first.hide("pt-1111111111", "a|b", FakeClient { _, _ -> throw java.io.IOException("offline") }, emptyList(), timed = false)
        first.closeHideOffer("a|b")
        val again = ProactiveDeckStore(p, CoroutineScope(coroutineContext + SupervisorJob()))
        assertEquals(listOf("pt-1111111111"), again.states("a|b").hidden)
        assertEquals(listOf(PendingAction("pt-1111111111", false)), again.waiting("a|b"))
        assertNotNull(again.rowsInput(emptyList(), emptyList(), "a|b").hiddenIds.firstOrNull())
    }
}
