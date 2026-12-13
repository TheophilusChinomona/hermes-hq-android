package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonObject

/**
 * The demo's rich-reply chat: a wide table with its caption, inline and display formulas, a Mermaid flowchart, a video,
 * a bare link and a page card, so "Try the Demo" shows every way a reply draws. Invented data only (example.com).
 */
internal object DemoRich {
    const val CHAT = "chat-rich-render"
    private const val CLIP = "/home/demo/clips/launch-teaser.mp4"
    private const val PAGE = "/home/demo/pages/signups-dashboard.html"

    /** The files the demo gateway serves for this chat, by gateway path (bundled resources). */
    private val files = mapOf(CLIP to "demo/launch-teaser.mp4", PAGE to "demo/signups-dashboard.html")

    fun file(path: String?): ByteArray? {
        val resource = files[path ?: return null] ?: return null
        return DemoRich::class.java.classLoader?.getResourceAsStream(resource)?.use { it.readBytes() }
    }

    val REPLY = """
        Here is the launch summary.

        **Signups by channel** (last 7 days, example data):

        | Channel | Visits | Signups | Rate | Cost | Owner | Notes |
        |---|---:|---:|---:|---:|---|---|
        | Search | 12,400 | 372 | 3.0% | $1,180 | Robin | Best week since spring |
        | Newsletter | 5,900 | 236 | 4.0% | $0 | Avery | Sent Tuesday morning |
        | Social | 8,100 | 129 | 1.6% | $640 | Jules | Video post did best |
        | Partners | 2,300 | 115 | 5.0% | $300 | Morgan | Two new partners live |

        The rate is ${'$'}r = \frac{\text{signups}}{\text{visits}}${'$'}, so search sits at ${'$'}r \approx 0.03${'$'}.

        $$
        \text{CAC} = \frac{\sum_{i=1}^{n} \text{cost}_i}{\sum_{i=1}^{n} \text{signups}_i}
        $$

        ```mermaid
        flowchart LR
          A[Visit] --> B{Signs up?}
          B -->|yes| C([Welcome email])
          B -->|no| D[Retarget]
          D --> A
        ```

        The teaser cut is ready:

        MEDIA:$CLIP

        The full write-up is on the docs site:

        https://example.com/docs/launch

        ::preview{file="$PAGE"}
    """.trimIndent()

    fun rows(state: DemoState): List<JsonObject> = listOf(
        state.row("user", "Summarise the launch week with the numbers, the funnel, the teaser and the dashboard.", 9 * 60.0),
        state.row("assistant", REPLY, 8 * 60.0),
    )
}
