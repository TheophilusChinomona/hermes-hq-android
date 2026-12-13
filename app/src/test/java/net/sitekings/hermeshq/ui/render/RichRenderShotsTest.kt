package net.sitekings.hermeshq.ui.render

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import net.sitekings.hermeshq.chat.render.LinkPreview
import net.sitekings.hermeshq.chat.render.LinkPreviews
import net.sitekings.hermeshq.chat.render.MathTex
import net.sitekings.hermeshq.chat.render.TablePage
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.MarkdownText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Tables, formulas, diagrams and link chips drawn in a reply, the way the iPhone draws them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h3000dp-xxhdpi")
class RichRenderShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun clear() { LinkPreviews.stub = null }

    private val reply = """
        **Plans by team** (monthly, example data):

        | Plan | Seats | Price | Storage | Support | Notes |
        |---|---:|---:|---|---|---|
        | Starter | 1 | $5 | 10 GB | Email | For trying it out |
        | Team | 10 | $20 | 100 GB | Chat | Most teams start here |
        | Studio | 40 | $60 | 1 TB | Phone | Includes the audit log |

        The roots are ${'$'}x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}${'$'}, and ${'$'}E = mc^2${'$'} stays text.

        $$
        \sum_{i=1}^{n} i = \frac{n(n+1)}{2} \qquad \int_{0}^{\infty} e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}
        $$

        $$
        f(x) = \begin{cases} x^2 & \text{if } x \ge 0 \\ -x & \text{otherwise} \end{cases} \quad \begin{pmatrix} 1 & 2 \\ 3 & 4 \end{pmatrix}
        $$

        ```mermaid
        flowchart LR
          subgraph Pipeline[Build Pipeline]
            A[Commit] --> B{Tests pass?}
          end
          B -->|yes| C([Deploy])
          B -.->|no| D[Fix]
          D --> A
        ```

        ```mermaid
        sequenceDiagram
          participant U as User
          participant B as Bot
          U->>B: Draft the release notes
          B-->>U: Here is a first pass
          U->>B: Thanks
        ```

        ```mermaid
        stateDiagram-v2
          [*] --> Idle
          Idle --> Running : start
          Running --> Idle : stop
          Running --> [*]
        ```

        ```mermaid
        pie showData title Budget Split
          "Hosting" : 40
          "Support" : 35
          "Tools" : 25
        ```
    """.trimIndent()

    @Test fun aRichReplyDraws() {
        LinkPreviews.stub = mapOf("https://example.com/docs/guide" to LinkPreview("Example Guide", null))
        rule.setContent {
            HermesTheme {
                Column(Modifier.background(Color.White).padding(12.dp).width(380.dp)) {
                    MarkdownText(reply, Color.Black)
                    LinkChip("https://example.com/docs/guide")
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("3 rows · 6 columns").assertExists()
        rule.onNodeWithContentDescription("Flowchart diagram. Opens the diagram.").assertExists()
        rule.onNodeWithContentDescription("Link, Example Guide, example.com").assertExists()
        rule.onRoot().captureRoboImage("build/shots/rich-render.png")
    }

    @Test fun theTablePageOpens() {
        rule.setContent { HermesTheme { MarkdownText(reply.substringBefore("The roots"), Color.Black) } }
        rule.onNodeWithText("3 rows · 6 columns").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Plans by team").assertExists()
        rule.onNodeWithText("monthly, example data · 3 rows · 6 columns").assertExists()
        rule.onNodeWithText(TablePage.COPY_TITLE).assertExists()
        rule.onRoot().captureRoboImage("build/shots/table-page.png")
    }

    @Test fun pagePathsStayInTheirFolder() {
        assertEquals("/home/demo/pages/app.js", HtmlPages.resolve("/home/demo/pages", "/p/app.js"))
        assertEquals("/home/demo/pages/img/a b.png", HtmlPages.resolve("/home/demo/pages", "/p/img/a%20b.png"))
        assertNull(HtmlPages.resolve("/home/demo/pages", "/p/../secret.txt"))
        assertNull(HtmlPages.resolve("/home/demo/pages", "/other"))
        assertEquals("Quarterly Board", HtmlPages.title("<html><head><title> Quarterly &amp;\n Board </title>".replace("&amp;\n ", "")))
    }

    @Test fun videoWords() {
        assertEquals("0:45", InlineVideo.formatDuration(45_000))
        assertEquals("1:02:03", InlineVideo.formatDuration(3_723_000))
        assertEquals("MP4 · 0:45 · 4.2 MB", InlineVideo.detail("clip.mp4", 45_000, 4_200_000))
        assertEquals("MOV", InlineVideo.detail("clip.mov", null, null))
    }

    @Test fun formulasTypesetToBoxes() {
        assertEquals(true, MathTex.parse("\\frac{a}{b}") is MathTex.Node.Frac)
    }
}
