package net.sitekings.hermeshq.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-xhdpi")
class SettingsDirectoryTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun galleryShowsTwoSelectableThemesWithoutOverlap() {
        val looks = AppearancePrefs.get(rule.activity)
        val initial = looks.skin.value
        try {
            rule.setContent { HermesTheme { SkinsPage {} } }
            val left = rule.onNodeWithText("Nous").getUnclippedBoundsInRoot()
            val right = rule.onNodeWithText("Hermes Portal").getUnclippedBoundsInRoot()
            assertTrue(left.right <= right.left && right.right <= 320.dp)
            rule.onNodeWithText("Hermes Portal").performClick().assertIsSelected()
            assertEquals("Hermes Portal", net.sitekings.hermeshq.ui.SkinCatalog.resolved(looks.skin.value).label)
        } finally {
            looks.setSkin(initial)
        }
    }

    @Test fun wallpaperEditorsStaySeparateAndReturnToSummary() {
        rule.setContent { HermesTheme { BackgroundsPage {} } }
        rule.onNodeWithText("App Background").performClick()
        rule.onNodeWithText("Illustrated").performClick()
        rule.onNodeWithText("Snowy Village").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Chat Background").performClick()
        rule.onNodeWithText("Use App Background").assertExists()
        rule.onNodeWithText("Cards").assertDoesNotExist()
    }

    @Test fun soundPickerKeepsCurrentChoiceAndReturnsToCompactRows() {
        val prefs = AppPrefs.get(rule.activity)
        val initial = prefs.completionSound.value
        try {
            prefs.setCompletionSound(true)
            rule.setContent { HermesTheme { SoundsHapticsPage {} } }
            val sound = rule.onNodeWithText("Sound")
            val haptics = rule.onNodeWithText("Haptics")
            assertTrue(sound.getUnclippedBoundsInRoot().bottom <= haptics.getUnclippedBoundsInRoot().top)
            sound.performClick()
            val variant = prefs.completionSoundVariant.value
            rule.onNodeWithText(variant.label).assertIsSelected()
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithText("Completion Sound").performClick()
            sound.assertDoesNotExist()
            assertEquals(variant, prefs.completionSoundVariant.value)
        } finally {
            prefs.setCompletionSound(initial)
        }
    }

    @Test fun chatControlsAreSearchableByTheirVisibleNamesWithoutAGateway() {
        for (label in listOf("File Changes", "Greeting on Empty Chats", "Files Button in Chats", "Other Chats at the Top", "New Chat Asks for a Project")) {
            assertEquals(SettingsRoute.Chat, SettingsSearch.find(label, gateway = false).singleOrNull()?.route)
        }
    }

    @Test fun narrowScaleOptionsWrapAndStaySelectable() {
        val looks = AppearancePrefs.get(rule.activity)
        val initial = looks.uiScale.value
        try {
            rule.setContent { HermesTheme { AppearancePage {} } }
            val first = rule.onNodeWithText("90%")
            val last = rule.onNodeWithText("150%")
            last.performScrollTo()
            assertTrue(first.getUnclippedBoundsInRoot().bottom <= last.getUnclippedBoundsInRoot().top)
            last.performClick().assertIsSelected()
            assertEquals(150, looks.uiScale.value)
        } finally {
            looks.setUiScale(initial)
        }
    }

    @Test fun replyPreviewsControlTheChatBubblePreferenceAtNarrowWidths() {
        val look = ChatLookPrefs.get(rule.activity)
        val initial = look.plainReplies.value
        try {
            rule.setContent { HermesTheme { AppearancePage {} } }
            val bubbles = rule.onNodeWithText("Bubbles")
            val plain = rule.onNodeWithText("Plain")
            val left = bubbles.getUnclippedBoundsInRoot()
            val right = plain.getUnclippedBoundsInRoot()
            assertTrue(left.left >= 0.dp && left.right <= right.left && right.right <= 320.dp)
            assertTrue(left.bottom - left.top >= 48.dp)
            plain.performClick().assertIsSelected()
            assertTrue(look.plainReplies.value)
            bubbles.performClick().assertIsSelected()
            assertTrue(!look.plainReplies.value)
        } finally {
            look.setPlainReplies(initial)
        }
    }
}