package net.sitekings.hermeshq.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ChatRef
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.menus.ActionHost
import net.sitekings.hermeshq.ui.menus.ChatMoreMenu
import net.sitekings.hermeshq.ui.menus.ChatTitleMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h600dp-mdpi")
class HeaderParityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun longIdentityStaysCenteredAtLargeTypeAndReservesSpaceAboveFirstMessage() {
        val name = "Marigold Observatory release readiness and weekly maintenance"
        val model = "Lumen Ultra Extended Reasoning Edition"
        var backs = 0
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.8f)) {
                    Column(Modifier.width(320.dp).testTag("chat")) {
                        ChatHeader(name, model, head = { Box(Modifier.size(28.dp)) }, unread = 124, onBack = { backs++ },
                            titleMenu = { _, _ -> }, more = { ChatOverflowButton {} }, status = "Preparing notes",
                            statusColor = Color.DarkGray, project = ChatProjectBadge("Night Sky Project"))
                        Text("First invented message")
                    }
                }
            }
        }
        val back = rule.onNodeWithContentDescription("Back, 124 unread").assertHasClickAction()
        val identity = rule.onNodeWithContentDescription("$name, Project: Night Sky Project, $model").assertHasClickAction()
        val overflow = rule.onNodeWithContentDescription("Chat Actions").assertHasClickAction()
        val chatBounds = rule.onNodeWithTag("chat").fetchSemanticsNode().boundsInRoot
        val backBounds = back.fetchSemanticsNode().boundsInRoot
        val identityBounds = identity.fetchSemanticsNode().boundsInRoot
        val overflowBounds = overflow.fetchSemanticsNode().boundsInRoot
        assertEquals(chatBounds.center.x, identityBounds.center.x, 1f)
        assertTrue(backBounds.right < identityBounds.left && identityBounds.right < overflowBounds.left)
        assertTrue(listOf(backBounds, identityBounds, overflowBounds).all { it.width >= 48f && it.height >= 48f })
        val status = rule.onNodeWithText("Preparing notes").fetchSemanticsNode().boundsInRoot
        val firstMessage = rule.onNodeWithText("First invented message").fetchSemanticsNode().boundsInRoot
        assertTrue(identityBounds.bottom < status.top && status.bottom < firstMessage.top)
        back.performClick()
        rule.runOnIdle { assertEquals(1, backs) }
    }

    @Test fun fixedIdentityRouteChangeClosesItsMenuWithoutResettingOnModelUpdates() {
        val first = ChatSheets()
        val second = ChatSheets()
        var route by mutableStateOf(first)
        var model by mutableStateOf("Lumen Tiny")
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatSheets provides route, LocalLayoutDirection provides LayoutDirection.Rtl) {
                    ChatHeader("Marigold", model, null, 0, onBack = {},
                        titleMenu = { open, dismiss -> ChatTitleMenu(open, dismiss, "Marigold", route) },
                        more = { ChatOverflowButton {} }, status = null, statusColor = Color.Black)
                }
            }
        }
        val back = rule.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot
        val overflow = rule.onNodeWithContentDescription("Chat Actions").fetchSemanticsNode().boundsInRoot
        assertTrue(back.left > overflow.right)
        rule.onNodeWithContentDescription("Marigold, Lumen Tiny").performClick()
        rule.onNodeWithText("All Models…").assertExists()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Chat identity")).assertExists()
        rule.runOnIdle { model = "Lumen Large" }
        rule.onNodeWithText("All Models…").assertExists()
        rule.runOnIdle { route = second }
        rule.onNodeWithText("All Models…").assertDoesNotExist()
        rule.onNodeWithContentDescription("Marigold, Lumen Large").performClick()
        rule.onNodeWithText("All Models…").performClick().assertDoesNotExist()
        rule.runOnIdle { assertTrue(second.models && !first.models) }
    }

    @Test fun liveOverflowRoutesFindInfoAndMoreAndKeepsOfflineWritesDisabled() {
        val model = AppModel(rule.activity.applicationContext)
        val account = DemoGateway.account()
        val conn = GatewayConnection(GatewayHttp(account, onAccountChanged = {}, onRejected = {}), model.scope, defaultProfile = { "default" })
        val ref = ChatRef("default", "example-chat")
        model.cache.write(account.key, ref.profile, ref.id, listOf(ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(Part.Text("Invented reply")))))
        val chat = ChatSession(ref.id, ref.profile, "Marigold", conn, model.cache, model.scope)
        val sheets = ChatSheets()
        var botChat by mutableStateOf(false)
        try {
            rule.setContent {
                MaterialTheme {
                    ActionHost {
                        CompositionLocalProvider(LocalChatSheets provides sheets) {
                            ChatMoreMenu(model, chat, ref, "Example chat", botChat, onTitle = {}, onLeave = {}, onNewChat = {})
                        }
                    }
                }
            }
            val actions = rule.onNodeWithContentDescription("Chat Actions")
            actions.performClick()
            rule.onNodeWithText("Pin").assertIsNotEnabled()
            rule.onNodeWithText("Share").assertHasClickAction()
            rule.onNodeWithText("Archive").assertIsNotEnabled()
            rule.onNodeWithText("Find").performClick()
            rule.runOnIdle { assertTrue(sheets.finding) }
            rule.onNodeWithText("Find").assertDoesNotExist()

            actions.performClick()
            rule.onNodeWithText("Info").performScrollTo().performClick()
            rule.runOnIdle { assertTrue(sheets.info) }

            rule.runOnIdle { botChat = true }
            actions.performClick()
            rule.onNodeWithText("Archive").assertDoesNotExist()
            rule.onNodeWithText("Rename…").assertDoesNotExist()
            rule.onNodeWithText("More").performScrollTo().performClick()
            rule.onNodeWithText("Delete Chat").assertDoesNotExist()
            rule.onNodeWithText("Files").performClick()
            rule.runOnIdle { assertEquals(WorkspaceKind.FILES, sheets.workspace) }
        } finally {
            model.scope.cancel()
        }
    }

    @Test fun hiddenBotChatReloadsItsPinOnReopenWithoutSharingItAcrossGateways() {
        val model = AppModel(rule.activity.applicationContext)
        val ref = ChatRef("default", DemoState.ATLAS_CHAT)
        fun gateway(username: String): GatewayConnection {
            val http = GatewayHttp(DemoGateway.account().copy(username = username), onAccountChanged = {}, onRejected = {})
            // Demo REST is in-process; set only the link indicator, with no background session-list refresh.
            return GatewayConnection(http, model.scope, defaultProfile = { "default" }).also { conn ->
                val link = GatewayConnection::class.java.getDeclaredField("_link").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                // `_link` wraps its MutableStateFlow (it logs each change), so reach the flow inside it.
                val holder = link.get(conn)!!
                val flow = holder.javaClass.getDeclaredField("flow").apply { isAccessible = true }
                (flow.get(holder) as MutableStateFlow<GatewayConnection.Link>).value = GatewayConnection.Link.Ready
            }
        }
        val first = gateway("demo-alpha")
        val second = gateway("demo-beta")
        val selected = AppModel::class.java.getDeclaredField("connection").apply { isAccessible = true }
        var chat by mutableStateOf<ChatSession?>(null)
        fun enter(conn: GatewayConnection) {
            selected.set(model, conn)
            chat = ChatSession(ref.id, ref.profile, "Atlas", conn, model.cache, model.scope)
            assertTrue(model.sessions.value.rows.none { it.id == ref.id && it.profile == ref.profile })
        }
        fun waitForAction(label: String) {
            rule.waitUntil(5_000) { rule.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().size == 1 }
        }
        try {
            enter(first)
            rule.setContent {
                MaterialTheme {
                    ActionHost {
                        chat?.let { ChatMoreMenu(model, it, ref, "Atlas", botChat = true, onTitle = {}, onLeave = {}, onNewChat = {}) }
                    }
                }
            }
            val actions = rule.onNodeWithContentDescription("Chat Actions")
            actions.performClick()
            waitForAction("Pin")
            rule.onNodeWithText("Pin").performClick()
            actions.performClick()
            waitForAction("Unpin")

            rule.runOnIdle { chat = null }
            actions.assertDoesNotExist()
            rule.runOnIdle { enter(first) }
            actions.performClick()
            waitForAction("Unpin")
            rule.onNodeWithText("Unpin").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Pinned"))

            rule.runOnIdle { enter(second) } // Same owner and stored ID, a different gateway account.
            actions.performClick()
            waitForAction("Pin")
            rule.onNodeWithText("Pin").assertIsEnabled()
            rule.onNodeWithText("Unpin").assertDoesNotExist()
        } finally {
            model.scope.cancel()
        }
    }

    @Test fun quickActionsInvokeOnlyProvidedCallbacksAndShowPinnedOfflineState() {
        val picked = mutableListOf<String>()
        var pinned by mutableStateOf(false)
        var online by mutableStateOf(true)
        var hasMessages by mutableStateOf(true)
        rule.setContent {
            MaterialTheme {
                ChatQuickActions(pinned, online,
                    onFind = if (hasMessages) ({ picked += "find" }) else null,
                    onTogglePin = { pinned = !pinned; picked += "pin" },
                    onShare = if (hasMessages) ({ picked += "share" }) else null,
                )
            }
        }
        val find = rule.onNodeWithText("Find").assertHasClickAction()
        val pin = rule.onNodeWithText("Pin").assertHasClickAction()
        val share = rule.onNodeWithText("Share").assertHasClickAction()
        assertTrue(find.fetchSemanticsNode().boundsInRoot.right < pin.fetchSemanticsNode().boundsInRoot.left)
        assertTrue(pin.fetchSemanticsNode().boundsInRoot.right < share.fetchSemanticsNode().boundsInRoot.left)
        find.performClick()
        pin.performClick()
        share.performClick()
        rule.runOnIdle {
            assertEquals(listOf("find", "pin", "share"), picked)
            online = false
            hasMessages = false
        }
        rule.onNodeWithText("Unpin").assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Pinned"))
        rule.onNodeWithText("Find").assertDoesNotExist()
        rule.onNodeWithText("Share").assertDoesNotExist()
    }

    @Test fun nestedMoreReturnsToRootAndReopensAtRootAfterSystemBack() {
        var available by mutableStateOf(true)
        rule.setContent {
            MaterialTheme {
                var expanded by remember { mutableStateOf(false) }
                val enabled = available
                ChatOverflowMenu(expanded, onOpen = { expanded = true }, onDismiss = { expanded = false },
                    pinned = false, pinEnabled = true, onFind = null, onTogglePin = {}, onShare = null,
                    rows = { repeat(20) { HQMenuItem("Root action $it") {} } },
                    moreRows = {
                        HQMenuItem("Changes", enabled = enabled) {}
                        repeat(20) { HQMenuItem("Nested action $it") {} }
                    })
            }
        }
        rule.onNodeWithContentDescription("Chat Actions").performClick()
        rule.onNodeWithText("More").performScrollTo().performClick()
        rule.onNodeWithText("Root action 0").assertDoesNotExist()
        rule.onNodeWithText("Changes").assertExists()
        rule.runOnIdle { available = false }
        rule.onNodeWithText("Changes").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        rule.onNodeWithText("More").assertIsDisplayed()
        rule.onNodeWithText("More").performClick()
        pressBack()
        rule.onNodeWithText("Changes").assertDoesNotExist()
        rule.onNodeWithContentDescription("Chat Actions").performClick()
        rule.onNodeWithText("Root action 0").assertIsDisplayed()
        rule.onNodeWithText("Changes").assertDoesNotExist()
    }
}
