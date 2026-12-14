package net.sitekings.hermeshq.ui.kit

import androidx.compose.foundation.layout.Box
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
