package net.sitekings.hermeshq.ui.chat

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.BackgroundProcess
import net.sitekings.hermeshq.chat.ChatActivity
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.HistoryFold
import net.sitekings.hermeshq.chat.SideTaskKind
import net.sitekings.hermeshq.chat.SideTaskRow
import net.sitekings.hermeshq.chat.SubagentProgress
import net.sitekings.hermeshq.chat.SubagentRoster
import net.sitekings.hermeshq.chat.SubagentStatus
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.settleTools
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.menus.ActionHost
import net.sitekings.hermeshq.ui.menus.MessageHoldMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityParityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun elapsedUsesTheOriginalStartAndAMonotonicTick() {
        val clock = ActivityPresentation.clock(startedAt = 120.0, wallMillis = 123_200, monotonicMillis = 8_000)!!
        assertEquals(3_200L, clock.elapsedMillis(8_000))
        assertEquals(8_400L, clock.elapsedMillis(13_200))
        // Reopening a row midway doesn't restart an in-flight call from zero.
        val reopened = ActivityPresentation.clock(startedAt = 120.0, wallMillis = 128_400, monotonicMillis = 13_200)!!
        assertEquals(clock.elapsedMillis(14_000), reopened.elapsedMillis(14_000))
        assertNull(ActivityPresentation.clock(null, 123_200, 8_000))
        assertEquals("1:00:00", ActivityPresentation.formatTime(3600))
    }

    @Test fun caseWithOverlappingStepsNeverExposesArgumentsInTheLiveLabel() {
        val older = Part.Tool("read", "read_file")
        val newer = Part.Tool("command", "terminal", args = buildJsonObject {
            put("command", "print " + "invented-example".repeat(100) + "\nprint another line")
        })
        assertEquals(newer, ActivityPresentation.current(listOf(older, newer)))
        assertEquals("Running a command", ActivityPresentation.activeLabel(newer))
        assertEquals(older, ActivityPresentation.current(listOf(older, newer.copy(interrupted = true))))
        assertNull(ActivityPresentation.total(listOf(older, newer)))
    }

    @Test fun stoppedFailedAndMissingResultsAreNotRunningOrCountedAsSuccesses() {
        val read = Part.Tool("read", "read_file", startedAt = 120.0, completedAt = 124.0)
        val failed = Part.Tool("command", "terminal", isError = true, durationS = 2.0)
        val stopped = Part.Tool("open", "browser_navigate", interrupted = true)
        val orphan = Part.Tool("orphan", "web_search", startedAt = 123.0)
        val run = ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(read, failed, stopped, orphan))
            .settleTools().parts.filterIsInstance<Part.Tool>()
        assertNull(ActivityPresentation.current(run))
        assertEquals("1 failed · 1 stopped · 1 without results", ActivityPresentation.outcomes(run))
        assertEquals("0:06", ActivityPresentation.total(listOf(read, failed)))
        assertNull(ActivityPresentation.total(run))
        val live = ChatMessage("live", ChatMessage.Role.ASSISTANT, listOf(orphan), pending = true)
        assertEquals(orphan, ActivityPresentation.current(ActivityPresentation.messageSteps(live)))
    }

    @Test fun theShelfSelectsOnlyVisibleStepsFromLiveReplySegments() {
        val old = ChatMessage("old", ChatMessage.Role.ASSISTANT, listOf(Part.Tool("old-step", "terminal", unavailable = true)))
        val active = Part.Tool("read", "read_file")
        val reply = ChatMessage("reply", ChatMessage.Role.ASSISTANT,
            listOf(Part.Tool("hidden", "clarify"), active), pending = true)
        val side = SideTaskRow.message(SideTaskKind.BACKGROUND, "bg", null, "The check is complete.", 120.0)
        assertTrue(ActivityPresentation.replySteps(listOf(old, side)).isEmpty())
        assertEquals(listOf(active), ActivityPresentation.replySteps(listOf(old, reply, side)))
        val interim = reply.copy(pending = false, interim = true)
        assertEquals(listOf(active), ActivityPresentation.replySteps(listOf(old, interim, side)))
        assertTrue(ActivityPresentation.replySteps(listOf(old, interim.settleTools(), side)).isEmpty())
    }

    @Test fun reconnectAndSettlementReplaceTheSameRowAndKeepItsActions() {
        val first = Part.Tool("first", "read_file")
        val second = Part.Tool("second", "terminal")
        val live = ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(first, second), pending = true)
        val message = mutableStateOf(live)
        val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Ready)
        var selected: List<Part.Tool>? = null
        var selectedSingle: Part.Tool? = null
        val actions = RowActions({ selectedSingle = it }, { selected = it }, {}, {})
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(LocalActivityLink provides link) {
                    MessageRow(message.value, null, null, false, false, true, actions, null)
                }
            }
        }
        rule.onAllNodesWithText("Running a command").assertCountEquals(1)
        rule.runOnIdle { message.value = live.copy(pending = false, interim = true) }
        rule.onAllNodesWithText("Running a command").assertCountEquals(1)
        rule.runOnIdle { link.value = GatewayConnection.Link.Down("Invented outage", 0) }
        rule.onAllNodesWithText("Reconnecting…").assertCountEquals(1)
        rule.runOnIdle { link.value = GatewayConnection.Link.Ready }
        rule.onAllNodesWithText("Running a command").assertCountEquals(1)

        val settled = listOf(first.copy(result = JsonPrimitive("example.com"), durationS = 2.0), second.copy(interrupted = true))
        rule.runOnIdle { message.value = live.copy(parts = settled, pending = false) }
        rule.onAllNodesWithText("Running a command").assertCountEquals(0)
        rule.onAllNodesWithText("2 steps").assertCountEquals(1)
        rule.onNodeWithText("2 steps").performClick()
        rule.runOnIdle { assertEquals(settled, selected) }

        rule.runOnIdle { message.value = live.copy(parts = settled.take(1), pending = false) }
        rule.onNodeWithText("1 step").performClick()
        rule.runOnIdle { assertEquals(settled[0], selectedSingle) }
    }

    @Test fun backgroundAndHelperHaveSeparateTargetsAtNarrowWidthAndLargeText() {
        val activity = ChatActivity.State(
            roster = SubagentRoster(listOf(SubagentProgress(id = "helper", goal = "Check example.com",
                status = SubagentStatus.RUNNING, startedAt = 120.0, updatedAt = 121.0))),
            processes = listOf(BackgroundProcess("job", "show example.com status", "running")),
        )
        var opens = 0
        rule.setContent {
            HermesTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.4f)) {
                    Box(Modifier.width(240.dp)) { ActivityPill(activity) { opens++ } }
                }
            }
        }
        val helper = rule.onNodeWithText("1 helper")
        val background = rule.onNodeWithText("1 background task")
        val helperBounds = helper.getUnclippedBoundsInRoot()
        val backgroundBounds = background.getUnclippedBoundsInRoot()
        assertTrue(helperBounds.right <= backgroundBounds.left)
        val helperHeight = helperBounds.bottom - helperBounds.top
        val backgroundHeight = backgroundBounds.bottom - backgroundBounds.top
        assertTrue(helperHeight >= 48.dp && backgroundHeight >= 48.dp)
        helper.performClick()
        background.performClick()
        rule.runOnIdle { assertEquals(2, opens) }
    }

    @Test fun settledRunsKeepTheirPositionAndFailureIsNotPresentedAsSuccess() {
        val done = Part.Tool("read", "read_file", result = JsonPrimitive("example.com"))
        val failed = Part.Tool("run", "terminal", result = JsonPrimitive("Could not finish"), isError = true)
        val reply = ChatMessage("reply", ChatMessage.Role.ASSISTANT,
            listOf(Part.Text("Before the check"), done, failed, Part.Text("After the check")))
        var selected: List<Part.Tool>? = null
        rule.setContent {
            HermesTheme {
                MessageRow(reply, null, null, false, false, true, RowActions({}, { selected = it }, {}, {}), null)
            }
        }
        val before = rule.onNodeWithText("Before the check").getUnclippedBoundsInRoot()
        val steps = rule.onNodeWithText("2 steps")
        val capsule = steps.getUnclippedBoundsInRoot()
        val after = rule.onNodeWithText("After the check").getUnclippedBoundsInRoot()
        assertTrue(before.bottom <= capsule.top && capsule.bottom <= after.top)
        rule.onNodeWithText("1 failed").assertExists()
        steps.performClick()
        rule.runOnIdle { assertEquals(listOf(done, failed), selected) }
    }

    @Test fun detailSnapshotTracksConnectionWithoutClaimingTheStepIsStillLive() {
        val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Ready)
        val tool = Part.Tool("read", "read_file")
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(LocalActivityLink provides link) { ActivitySheet(listOf(tool)) {} }
            }
        }
        rule.onNodeWithText("Showing steps as they were when opened.").assertExists()
        rule.onNodeWithText("In progress when opened").assertExists()
        rule.runOnIdle { link.value = GatewayConnection.Link.Paused }
        rule.onNodeWithText("Connection paused\nShowing steps as they were when opened.").assertExists()
    }

    @Test fun backgroundResultStaysCollapsedWithoutChangingSideQuestion() {
        val background = SideTaskRow.message(SideTaskKind.BACKGROUND, "bg", "Check example.com", "The background check is complete.", 120.0)
        val side = SideTaskRow.message(SideTaskKind.BTW, "side", "Is the service up?", "The service is up.", 121.0)
        rule.setContent {
            HermesTheme {
                Column {
                    SideResultRow(background, SideTaskRow.parse(background.text)!!)
                    SideResultRow(side, SideTaskRow.parse(side.text)!!)
                }
            }
        }
        rule.onNodeWithText("The service is up.").assertExists()
        rule.onNodeWithText("The background check is complete.").assertDoesNotExist()
        rule.onNodeWithText("Background task finished: Check example.com").performClick()
        rule.onNodeWithText("The background check is complete.").assertExists()
        rule.onNodeWithText("The service is up.").assertExists()
    }

    @Test fun historicalToolHasTheSameUnavailableStatusFromCapsuleAndHoldMenu() {
        val row = HermesJson.parseToJsonElement("""{
            "role":"assistant","row_id":9,"content":"Historical reply.",
            "tool_calls":[{"id":"missing","name":"terminal"}]
        }""").asObj()!!
        val message = HistoryFold.fold(listOf(row)).single()
        val scope = CoroutineScope(Job())
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), {}, {}), scope, defaultProfile = { "default" })
        val chat = ChatSession("stored-history", "default", "History", conn, TranscriptCache(rule.activity), scope)
        val sheets = ChatSheets()
        var capsule: Part.Tool? = null
        try {
            rule.setContent {
                HermesTheme {
                    ActionHost {
                        CompositionLocalProvider(LocalChatSheets provides sheets) {
                            MessageHoldMenu(chat, message) { hold ->
                                MessageRow(message, null, null, false, false, true, RowActions({ capsule = it }, {}, {}, {}), hold)
                            }
                            sheets.steps?.let { ActivitySheet(it) { sheets.steps = null } }
                        }
                    }
                }
            }
            rule.onNodeWithText("1 without results").assertExists()
            rule.onNodeWithText("1 step").performClick()
            rule.runOnIdle { assertEquals(ActivityPresentation.Status.UNAVAILABLE, ActivityPresentation.status(checkNotNull(capsule))) }
            rule.onNodeWithText("Historical reply.").performTouchInput { longClick() }
            rule.onNodeWithText("Show Steps").performClick()
            // The clickable step summary merges its title and status; the output text is a separate node.
            val unavailable = hasText("Result unavailable")
            rule.onNode(hasClickAction() and hasText("Ran 1 command") and unavailable).assertExists()
            rule.onNode(!hasClickAction() and unavailable).assertExists()
            rule.onNodeWithText("In progress when opened").assertDoesNotExist()
            rule.runOnIdle { assertEquals(listOf(capsule), sheets.steps) }
        } finally {
            scope.cancel()
        }
    }

    @Test fun activeDotsPulseAndStopRequestingFramesWhenDisconnected() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        rule.mainClock.autoAdvance = false
        val link = MutableStateFlow<GatewayConnection.Link>(GatewayConnection.Link.Ready)
        var phase: State<Float>? = null
        rule.setContent {
            CompositionLocalProvider(LocalActivityLink provides link) {
                val value = activityDotPhase()
                SideEffect { phase = value }
            }
        }
        rule.mainClock.advanceTimeBy(64)
        val earlier = rule.runOnIdle { activityDotAlpha(checkNotNull(phase).value, 0) }
        rule.mainClock.advanceTimeBy(128)
        val later = rule.runOnIdle { activityDotAlpha(checkNotNull(phase).value, 0) }
        assertTrue(later > earlier)

        rule.runOnIdle { link.value = GatewayConnection.Link.Down("Fixture outage", 0) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { assertNull(phase) }
    }

    @Test fun reducedMotionKeepsLiveDotsStaticAndComposeIdle() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var checked = false
        rule.setContent {
            HermesTheme {
                val phase = activityDotPhase()
                SideEffect {
                    assertNull(phase)
                    checked = true
                }
                ActivityDots()
                Text("Active step")
            }
        }
        rule.onNodeWithText("Active step").assertExists()
        rule.runOnIdle { assertTrue(checked) }
    }

    @Test fun expandingAndCollapsingMovesOlderRowsSmoothlyWithoutMovingTheVisibleAnchor() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val background = SideTaskRow.message(SideTaskKind.BACKGROUND, "bg", "Check example.com",
            "The background check is complete.\n\nThe first page passed.\n\nThe second page passed.", 120.0)
        rule.setContent {
            HermesTheme {
                LazyColumn(Modifier.height(300.dp), state = rememberLazyListState(initialFirstVisibleItemIndex = 1), reverseLayout = true) {
                    item("latest") { Text("Latest", Modifier.height(48.dp)) }
                    item("anchor") { Text("Scroll anchor", Modifier.height(48.dp)) }
                    item("side") { SideResultRow(background, SideTaskRow.parse(background.text)!!) }
                    item("older") { Text("Older neighbor", Modifier.height(48.dp)) }
                    items(8) { Text("Earlier $it", Modifier.height(48.dp)) }
                }
            }
        }
        val anchor = rule.onNodeWithText("Scroll anchor")
        val older = rule.onNodeWithText("Older neighbor")
        val button = rule.onNodeWithText("Background task finished: Check example.com")
        val anchorTop = anchor.getUnclippedBoundsInRoot().top
        val closed = older.getUnclippedBoundsInRoot().top

        rule.mainClock.autoAdvance = false
        button.performClick()
        rule.mainClock.advanceTimeBy(96)
        val expanding = older.getUnclippedBoundsInRoot().top
        assertEquals(anchorTop, anchor.getUnclippedBoundsInRoot().top)
        rule.mainClock.advanceTimeBy(256)
        val opened = older.getUnclippedBoundsInRoot().top
        assertTrue(opened < expanding && expanding < closed)
        assertEquals(anchorTop, anchor.getUnclippedBoundsInRoot().top)
        rule.onNodeWithText("The second page passed.").assertExists()

        button.performClick()
        rule.mainClock.advanceTimeBy(96)
        val collapsing = older.getUnclippedBoundsInRoot().top
        assertTrue(opened < collapsing && collapsing < closed)
        assertEquals(anchorTop, anchor.getUnclippedBoundsInRoot().top)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("The second page passed.").assertDoesNotExist()
        assertEquals(closed, older.getUnclippedBoundsInRoot().top)
        assertEquals(anchorTop, anchor.getUnclippedBoundsInRoot().top)
    }
}
