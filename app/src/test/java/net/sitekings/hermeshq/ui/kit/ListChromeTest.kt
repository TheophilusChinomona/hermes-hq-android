package net.sitekings.hermeshq.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ListChromeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun panelClearsFloatingTabsAndOptionalVoicePill() {
        val pill = mutableStateOf(0.dp)
        val inset = mutableStateOf(16.dp)
        rule.setContent {
            Box(Modifier.fillMaxSize().padding(bottom = inset.value)) {
                CompositionLocalProvider(LocalAwayPillHeight provides pill.value) {
                    Box(Modifier.listPanel().fillMaxSize().testTag("panel"))
                }
                Box(Modifier.align(Alignment.BottomCenter).testTag("bar")) {
                    FloatingTabBar(emptyList(), 0) {}
                }
            }
        }
        for (navigation in listOf(16.dp, 48.dp)) for (voice in listOf(0.dp, 56.dp)) {
            rule.runOnIdle { inset.value = navigation; pill.value = voice }
            val panel = rule.onNodeWithTag("panel").fetchSemanticsNode().boundsInRoot
            val bar = rule.onNodeWithTag("bar").fetchSemanticsNode().boundsInRoot
            assertEquals(with(rule.density) { (voice + 10.dp).toPx() }, bar.top - panel.bottom, 2f)
        }
    }

    @Test fun gatewayAndTitleShareAColumnBesideActions() {
        rule.setContent {
            LargeTitleHeader("Sessions", subtitle = { Text("Demo") }) {
                Box(Modifier.size(156.dp, 44.dp).testTag("actions"))
            }
        }
        val title = rule.onNodeWithText("Sessions").fetchSemanticsNode().boundsInRoot
        val gateway = rule.onNodeWithText("Demo").fetchSemanticsNode().boundsInRoot
        val actions = rule.onNodeWithTag("actions").fetchSemanticsNode().boundsInRoot
        assertEquals(title.left, gateway.left, 1f)
        assertTrue(title.right <= actions.left)
        assertTrue(gateway.top >= title.bottom)
        assertTrue(gateway.top < actions.bottom)
    }
}
