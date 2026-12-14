package net.sitekings.hermeshq.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.ChatTime
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.settings.BubbleStyle
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.HQType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TranscriptParityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun widthsUseThePaneAndPlainRepliesOnlyChangeTheBotSide() {
        val look = mutableStateOf(ChatLook())
        val paneWidth = mutableStateOf(280.dp)
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f), LocalChatLook provides look.value) {
                    Column(Modifier.width(paneWidth.value), horizontalAlignment = Alignment.End) {
                        ParityBubble(mine = true, tail = true) { Box(Modifier.fillMaxWidth().height(20.dp).testTag("sent")) }
                        ParityBubble(mine = false, tail = true) { Box(Modifier.fillMaxWidth().height(20.dp).testTag("reply")) }
                        ParityBubble(mine = true, tail = false) { Text("Hi", style = HQType.body, modifier = Modifier.testTag("short")) }
                    }
                }
            }
        }
        val sent = rule.onNodeWithTag("sent")
        val reply = rule.onNodeWithTag("reply")
        sent.assertWidthIsEqualTo(196.dp)
        reply.assertWidthIsEqualTo(229.dp)
        val short = rule.onNodeWithTag("short").getUnclippedBoundsInRoot()
        assertTrue(short.left > sent.getUnclippedBoundsInRoot().left)

        rule.runOnIdle { look.value = ChatLook(plainReplies = true) }
        sent.assertWidthIsEqualTo(196.dp)
        reply.assertWidthIsEqualTo(264.dp)

        rule.runOnIdle {
            look.value = ChatLook()
            paneWidth.value = 180.dp
        }
        sent.assertWidthIsEqualTo(146.dp)
        reply.assertWidthIsEqualTo(146.dp)
    }

    @Test fun streamedReplyKeepsRichContentAndCodeActionWhenItSettles() {
        val streaming = mutableStateOf(true)
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatLook provides ChatLook(style = BubbleStyle.GLASS, hasBackground = true)) {
                    val live = streaming.value
                    val text = if (live) "Packing list" else "Packing list\n\n- [Trail guide](https://example.com/trail)\n\n```text\nwater and map\n```"
                    val message = ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(Part.Text(text, open = live)), pending = live)
                    MessageRow(message, null, null, false, false, !live, RowActions({}, {}, {}, {}), null)
                }
            }
        }
        rule.onNodeWithText("Packing list").assertIsDisplayed()
        rule.runOnIdle { streaming.value = false }
        rule.onNodeWithText("Packing list").assertIsDisplayed()
        rule.onNodeWithText("Trail guide").assertIsDisplayed()
        rule.onNodeWithText("water and map").assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy Code").assertHasClickAction()
    }

    @Test fun contrastedFillKeepsTranslucencyWhenSafeAndRaisesItOverWallpaper() {
        val night = Color(0xFF182532)
        val paper = Color(0xFFF9EADB)
        val preferred = 0.60f
        val nightFill = readableBubbleFill(night, preferred, Color.White, null)
        val paperFill = readableBubbleFill(paper, preferred, Color.Black, null)
        assertTrue(nightFill.alpha > preferred && nightFill.alpha < 1f)
        assertEquals(paper.copy(alpha = preferred), paperFill)
        for (wallpaper in listOf(Color.Black, Color.White, Color(0xFFCE8F25))) {
            assertReadable(Color.White, nightFill.compositeOver(wallpaper))
            assertReadable(Color.Black, paperFill.compositeOver(wallpaper))
        }
    }

    @Test fun paleCustomTintWithWhiteInkGetsAReadablePlate() {
        val tint = Color(0xFF72C2F3)
        val fill = readableBubbleFill(tint, 1f, Color.White, Color.White)
        assertEquals(1f, fill.alpha, 0f)
        assertTrue(fill.luminance() < tint.luminance())
        assertTrue(fill.blue > fill.green && fill.green > fill.red)
        assertReadable(Color.White, fill)
    }

    @Test fun knownBackdropKeepsAnAlreadyLegibleTintOnEitherSideOfTheInk() {
        val ink = Color(0xFF767676)
        assertReadable(ink, Color.White)
        assertEquals(Color.White, readableBubbleFill(Color.White, 1f, ink, Color.White))
    }

    @Test fun darkNousGlassReadsInlineLinksAndTimeEvenOnUndimmedWhiteWallpaper() {
        val base = Color(0xFF262628)
        val link = Color(0xFF0A84FF)
        val secondary = Color(0xFF8E8E93)
        val fill = readableBubbleFill(base, 0.70f, Color.White, null)
        val whiteSurface = fill.compositeOver(Color.White)
        assertTrue("Unadjusted link must reproduce the contrast problem", contrast(link, whiteSurface) < 4.5f)
        assertTrue("Unadjusted timestamp must reproduce the contrast problem", contrast(secondary, whiteSurface) < 4.5f)
        val reply = ChatMessage("reply", ChatMessage.Role.ASSISTANT,
            listOf(Part.Text("Read the [trail guide](https://example.com/trail).")), timestamp = 120.0)
        rule.setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = link)) {
                val colors = LocalChatColors.current.copy(botBubble = base, onBotBubble = Color.White, secondaryText = secondary)
                CompositionLocalProvider(LocalChatColors provides colors,
                    LocalChatLook provides ChatLook(style = BubbleStyle.GLASS, hasBackground = true)) {
                    MessageRow(reply, null, null, false, false, true, RowActions({}, {}, {}, {}), null)
                }
            }
        }
        val paragraph = rule.onNodeWithText("Read the trail guide.").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val annotation = paragraph.getLinkAnnotations(0, paragraph.length).single().item as LinkAnnotation.Url
        assertEquals("https://example.com/trail", annotation.url)
        val linkInk = checkNotNull(annotation.styles?.style).color
        val layouts = ArrayList<TextLayoutResult>()
        rule.onNodeWithText(ChatTime.clock(120.0)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        val timeInk = layouts.single().layoutInput.style.color
        for (wallpaper in listOf(Color.Black, Color.White, Color(0xFFCE8F25))) {
            val surface = fill.compositeOver(wallpaper)
            assertReadable(linkInk.compositeOver(surface), surface)
            assertReadable(timeInk.compositeOver(surface), surface)
        }
    }

    private fun assertReadable(ink: Color, fill: Color) = assertTrue(contrast(ink, fill) >= 4.5f)

    private fun contrast(ink: Color, fill: Color): Float {
        val a = ink.luminance()
        val b = fill.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }
}
