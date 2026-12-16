package net.sitekings.hermeshq.ui.more

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-xhdpi")
class MoreWorkspaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun groupedRowsRespectMissingRoutesAndKeepSearchDestinations() {
        val model = AppModel(rule.activity.applicationContext)
        val sections = hubSections(model, listOf("jobs"), MoreState.State(missing = setOf("files", "messaging")), null, { it }, 0)
        fun titles(header: String) = sections.single { it.header == header }.rows.map { it.title }
        assertEquals(listOf("Changes", "Terminal"), titles("Files & Terminal"))
        assertEquals(listOf("Bot Profiles", "Import Sessions"), titles("Bots & Channels"))
        assertEquals("Status & Maintenance", titles("Insights & Status").first())
        assertEquals(listOf("Passwords", "Shopping & Payments"), titles("Personal"))
        assertEquals(listOf("jobs"), searchRows(sections, "cron").map { it.route })
        assertEquals(emptyList<String>(), searchRows(sections, "telegram").map { it.route })
    }

    @Test fun editTabsOpensTheTabEditor() {
        val model = AppModel(rule.activity.applicationContext)
        var route = ""
        rule.setContent { MoreHub(model, emptyList()) { route = it } }
        rule.onNodeWithText("Edit Tabs").performClick()
        assertEquals("edit-tabs", route)
    }
}
