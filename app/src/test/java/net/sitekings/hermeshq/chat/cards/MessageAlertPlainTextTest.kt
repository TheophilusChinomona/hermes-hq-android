package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.HistoryFold
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.ActionKind
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Category
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.Severity
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.PluginCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [alerts] The iPhone's plain-text and plugin-card vectors (Tests/Alerts/MessageAlertCardsTests.swift and
 * MessageAlertCardsStressTests.swift), with their exact input words and expectations: alerts read from a settled
 * reply's words, digests, natural prose, plugin cards, and ordinary prose that never becomes a card.
 */
class MessageAlertPlainTextTest {
    private fun ex(text: String) = MessageAlertCards.extractPlainText(text) ?: throw AssertionError("No alert in: ${text.take(80)}")
    private fun alert(text: String) = ex(text).alert
    private fun batch(text: String) = MessageAlertCards.extractPlainTextBatch(text) ?: throw AssertionError("No batch in: ${text.take(80)}")
    private fun assistant(id: String, parts: List<Part>, row: Long = 1) = ChatMessage(id, ChatMessage.Role.ASSISTANT, parts, rowId = row)
    private fun text(t: String, open: Boolean = false) = Part.Text(t, open = open)
    private fun toolCall(args: Map<String, JsonElement>, name: String = MessageAlertCards.TOOL, id: String = "c1", isError: Boolean = false) =
        Part.Tool(id, name, JsonObject(args).toString(), isError = isError)
    private fun s(vararg kv: Pair<String, String>): Map<String, JsonElement> = kv.associate { it.first to JsonPrimitive(it.second) }
    private fun system(id: String, words: String, card: PluginCard) =
        ChatMessage(id, ChatMessage.Role.SYSTEM, listOf(text(words)), rowId = 12, systemNotice = true, pluginCard = card)

    // ---- MessageAlertCardsTests: plain-text Slack notification extraction ----

    @Test fun plainTextMarkdownSlackNotificationExtractsCleanly() {
        val extracted = ex(
            """
            Heads up — Dana pinged you while you were away:

            💬 **New Slack mention** from **Dana Reyes** in **#launch** (11:03 AM)
            > We're ready to flip the feature flag for the pilot workspace.
            [Open in Slack](https://acme.slack.com/archives/C0123/p1700000000123456)
            """.trimIndent(),
        )
        assertEquals("Heads up — Dana pinged you while you were away:", extracted.before)
        assertTrue(extracted.after.isEmpty())
        val a = extracted.alert
        assertEquals("Slack", a.app)
        assertEquals("Acme", a.workspace)
        assertEquals("Dana Reyes", a.from)
        assertEquals("#launch", a.place)
        assertEquals("11:03 AM", a.`when`)
        assertEquals("Mention", a.badge)
        assertEquals("We're ready to flip the feature flag for the pilot workspace.", a.body)
        assertEquals("Open in Slack", a.link?.title)
        assertEquals("https://acme.slack.com/archives/C0123/p1700000000123456", a.link?.url.toString())
    }

    @Test fun plainTextKeyValueAndBracketAndDotFormatsExtractCleanly() {
        val ex1 = alert(
            """
            **Slack Notification**
            From: Alex Rivera
            Channel: #engineering
            Time: 2:15 PM
            Attachment: crash.log

            > Memory usage spiked on worker-2 after the 2pm deploy.
            https://acme.slack.com/archives/C99/p1700000000111111
            """.trimIndent(),
        )
        assertEquals("Alex Rivera", ex1.from)
        assertEquals("#engineering", ex1.place)
        assertEquals("2:15 PM", ex1.`when`)
        assertEquals("crash.log", ex1.attachments.firstOrNull()?.name)
        assertEquals("Memory usage spiked on worker-2 after the 2pm deploy.", ex1.body)
        assertNotNull(ex1.link)

        val ex2 = alert("[Slack DM] Marcus Chen: Are we still on for 3pm?")
        assertEquals("Marcus Chen", ex2.from)
        assertEquals("DM", ex2.place)
        assertEquals("DM", ex2.badge)
        assertEquals("Are we still on for 3pm?", ex2.body)

        val ex3 = alert("Slack · Elena Vance · #design · 9:40 AM\nUpdated the header spacing in Figma.")
        assertEquals("Elena Vance", ex3.from)
        assertEquals("#design", ex3.place)
        assertEquals("9:40 AM", ex3.`when`)
        assertEquals("Updated the header spacing in Figma.", ex3.body)

        val ex4 = alert("**Dana Reyes** mentioned you in **#launch** on Slack:\n> Can you approve the release notes?")
        assertEquals("Dana Reyes", ex4.from)
        assertEquals("#launch", ex4.place)
        assertEquals("Mention", ex4.badge)
        assertEquals("Can you approve the release notes?", ex4.body)
    }

    @Test fun ordinaryProseMentioningSlackDoesNotBecomeAnAlertCard() {
        for (sample in listOf(
            "I checked Slack and there is nothing urgent right now.",
            "Sent your reply to Dana on Slack.",
            "Sure, I can send that message to #launch on Slack whenever you're ready.",
            "No new Slack messages since this morning.",
            "Your Slack draft for #finance is ready to review.",
            "Here's how to set up Slack webhooks:\n1. Go to api.slack.com\n2. Create an app",
            "```json\n{\"slack\": \"hello\"}\n```",
            "See https://acme.slack.com/archives/C1/p1 for historical context on why we picked SQLite.",
        )) assertNull("Should not classify as Slack alert: $sample", MessageAlertCards.extractPlainText(sample))
    }

    @Test fun plainTextAssistantAndCronMessagesBuildRichAlertRows() {
        val words = "Heads up:\n\n💬 **New Slack DM** from **Dana Reyes** (11:03 AM)\n> Are we good to ship?\n[Open in Slack](https://acme.slack.com/archives/D1/p1)"
        val plainMsg = assistant("a1", listOf(text(words)), 10)
        assertEquals("Heads up:", batch(words).before)
        val cards = MessageAlertCards.alerts(plainMsg)
        assertEquals(1, cards.size)
        assertEquals("a1|alertt0", cards[0].first)
        assertEquals("Dana Reyes", cards[0].second.from)
        assertEquals("DM", cards[0].second.badge)

        // Streaming messages stay plain until settled.
        assertTrue(MessageAlertCards.alerts(assistant("a1", listOf(text(words, open = true)), 10)).isEmpty())
        assertTrue(MessageAlertCards.alerts(plainMsg.copy(pending = true)).isEmpty())

        // A cron hand-off (your side of the chat) never draws a card; the bot's reply below is the card.
        val cron = ChatMessage("cr1", ChatMessage.Role.USER,
            listOf(text("**#1920 · Dana Reyes · Acme Slack**\nDana is waiting for the onboarding contact today at 4pm.\n[Open DM](https://acme.slack.com/archives/D1/p1)")), rowId = 11)
        val reply = assistant("a2", listOf(text("⚡ Dana Reyes is waiting on Slack for the onboarding contact she needs before 4pm.\n[Open DM](https://acme.slack.com/archives/D1/p1)")), 12)
        assertTrue(MessageAlertCards.alerts(cron).isEmpty())
        assertEquals(1, MessageAlertCards.alerts(reply).size)
        assertTrue(MessageAlertCards.alerts(assistant("a3", listOf(text("[SILENT]")), 13)).isEmpty())
    }

    @Test fun pluginCardWithSlackAlertDirectiveBuildsRichAlertRow() {
        val sys = system("pc1", "Ready to roll out.", PluginCard("slack-watcher", "evt-1", "notify_message",
            mapOf("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch", "when" to "11:05 AM")))
        val cards = MessageAlertCards.alerts(sys)
        assertEquals(1, cards.size)
        assertEquals("pc1|alertpcard", cards[0].first)
        assertEquals("Dana Reyes", cards[0].second.from)
        assertEquals("Ready to roll out.", cards[0].second.body)
    }

    @Test fun plainTextExtractionCoversEmailMessagingCalendarCodeOpsCommerceAndCalls() {
        val gmail = alert(
            """
            📧 **New Gmail** from Alex Rivera (2m ago)
            Subject: Q4 Launch Sign-off
            > Can you review the final numbers before 3pm?
            [Open in Gmail](https://mail.google.com/mail/u/0/#inbox/abc123)
            """.trimIndent(),
        )
        assertEquals("Gmail", gmail.app)
        assertEquals("Alex Rivera", gmail.from)
        assertEquals("2m ago", gmail.`when`)
        assertEquals("Q4 Launch Sign-off", gmail.title)
        assertEquals("Can you review the final numbers before 3pm?", gmail.body)
        assertEquals(Category.EMAIL, gmail.category)
        assertEquals(ActionKind.Reply, gmail.action)
        assertEquals("Open in Gmail", gmail.link?.title)

        val discord = alert("[Discord] Maya Lin in #design (11:05 AM): Uploaded the refreshed app icons.\nhttps://discord.com/channels/100/200/300")
        assertEquals("Discord", discord.app)
        assertEquals("Maya Lin", discord.from)
        assertEquals("#design", discord.place)
        assertEquals("11:05 AM", discord.`when`)
        assertEquals("Uploaded the refreshed app icons.", discord.body)
        assertEquals("Open in Discord", discord.link?.title)

        val teams = alert("🟣 **Microsoft Teams** · Dana Reyes · Engineering\nAre we still on for the 3pm sync?")
        assertEquals("Microsoft Teams", teams.app)
        assertEquals("Dana Reyes", teams.from)
        assertEquals("Engineering", teams.place)
        assertEquals("Are we still on for the 3pm sync?", teams.body)

        val imsg = alert("💬 **New iMessage** from Jordan Kim (11:14 AM): Running 5 minutes late, grab me a coffee?")
        assertEquals("iMessage", imsg.app)
        assertEquals("Jordan Kim", imsg.from)
        assertEquals("11:14 AM", imsg.`when`)
        assertEquals("Running 5 minutes late, grab me a coffee?", imsg.body)

        val cal = alert(
            """
            📅 **Meeting in 10 min** — Design Review (2:00 PM – 2:30 PM)
            Attendees: Dana Reyes, Alex Rivera
            Location: Conference Room B
            [Join Zoom](https://zoom.us/j/1234567890)
            """.trimIndent(),
        )
        assertEquals(Category.CALENDAR, cal.category)
        assertEquals("Meeting", cal.badge)
        assertEquals("2:00 PM – 2:30 PM", cal.`when`)
        assertEquals("Conference Room B", cal.place)
        assertEquals("Design Review", cal.body)
        assertTrue(cal.isMeetingLink)
        assertEquals(ActionKind.Respond, cal.action)
        assertTrue(cal.meta.any { it.label == "Attendees" })

        val gh = alert(
            """
            🐙 **GitHub Review Requested** — `acme/ios-app#412` by Sam Patel
            Branch: fix/card-layout
            > Ready for another pass on the dark mode shadows.
            https://github.com/acme/ios-app/pull/412
            """.trimIndent(),
        )
        assertEquals("GitHub", gh.app)
        assertEquals("Review", gh.badge)
        assertEquals("acme/ios-app#412", gh.place)
        assertEquals("Sam Patel", gh.from)
        assertEquals("Ready for another pass on the dark mode shadows.", gh.body)
        assertTrue(gh.meta.any { it.label == "Branch" && it.value == "fix/card-layout" })
        assertEquals("Open in GitHub", gh.link?.title)

        val linear = alert("[Linear] ENG-204 assigned to you by Priya Shah: Fix dark mode card shadow\nhttps://linear.app/acme/issue/ENG-204")
        assertEquals("Linear", linear.app)
        assertEquals("ENG-204", linear.place)
        assertEquals("Priya Shah", linear.from)
        assertEquals("Assigned", linear.badge)
        assertEquals("Fix dark mode card shadow", linear.body)

        val sentry = alert(
            """
            🚨 **Sentry Alert** — Production (`ios-gateway`)
            TypeError: Cannot read properties of undefined (42 events in 5m)
            https://acme.sentry.io/issues/99123
            """.trimIndent(),
        )
        assertEquals("Sentry", sentry.app)
        assertEquals("Production", sentry.workspace)
        assertEquals("ios-gateway", sentry.place)
        assertEquals(Severity.CRITICAL, sentry.severity)
        assertEquals(ActionKind.Investigate, sentry.action)
        assertEquals("Open in Sentry", sentry.link?.title)

        val vercel = alert(
            """
            **Vercel Deploy Failed** — `hermes-web` (main)
            Build exited with code 1 in 48s
            https://vercel.com/acme/hermes-web/deployments/dpl_123
            """.trimIndent(),
        )
        assertEquals("Vercel", vercel.app)
        assertEquals("Deploy Failed", vercel.badge)
        assertEquals(Severity.CRITICAL, vercel.severity)
        assertEquals(ActionKind.Investigate, vercel.action)

        val stripe = alert(
            """
            💳 **Stripe Dispute** — Northwind Labs
            Amount: $149.00
            Due: Dec 14
            Reason: Unrecognized charge
            https://dashboard.stripe.com/disputes/dp_123
            """.trimIndent(),
        )
        assertEquals("Stripe", stripe.app)
        assertEquals("Dispute", stripe.badge)
        assertEquals(Severity.CRITICAL, stripe.severity)
        assertEquals(ActionKind.FollowUp, stripe.action)
        assertEquals("Unrecognized charge", stripe.body)
        assertTrue(stripe.meta.any { it.label == "Amount" && it.value == "$149.00" })
        assertTrue(stripe.meta.any { it.label == "Due" && it.value == "Dec 14" })

        val vm = alert("📞 **New Voicemail** from Alex Rivera (10:15 AM): Hey, call me back when you get a minute about Tuesday's flight.")
        assertEquals("Voicemail", vm.app)
        assertEquals("Voicemail", vm.badge)
        assertEquals("Alex Rivera", vm.from)
        assertEquals(Category.CALL, vm.category)
    }

    @Test fun multiAlertDigestAndCronBatchesEmitIndependentRichCards() {
        val digest = """
            While you were away — 3 new notifications:

            [Discord] Maya Lin in #design (11:05 AM): Uploaded the refreshed app icons.
            https://discord.com/channels/100/200/300

            ---

            [Linear] ENG-204 assigned to you by Priya Shah: Fix dark mode card shadow
            https://linear.app/acme/issue/ENG-204

            ---

            💬 **New iMessage** from Jordan Kim (11:19 AM): Running 5 minutes late!
        """.trimIndent()
        assertTrue(batch(digest).before.contains("3 new notifications"))
        val msg = assistant("dg1", listOf(text(digest)), 20)
        val cards = MessageAlertCards.alerts(msg)
        assertEquals(listOf("Discord", "Linear", "iMessage"), cards.map { it.second.app })

        val batchMsg = assistant("dg2", listOf(text("[Slack] Dana Reyes in #launch: Flag flipped.\n\n---\n\n[GitHub PR] acme/ios#412 by Sam Patel: Ready for review.\nhttps://github.com/acme/ios/pull/412")), 21)
        val batchCards = MessageAlertCards.alerts(batchMsg)
        assertEquals(2, batchCards.size)
        assertNotEquals(batchCards[0].first, batchCards[1].first)
        assertEquals(listOf("dg2|alertt0_0", "dg2|alertt0_1"), batchCards.map { it.first })

        // Replying to the second card marks only the second card.
        val wire = MessageAlertCards.replyMessage(batchCards[1].second, "LGTM, approving now!")
        val replyMsg = ChatMessage("u-batch-r", ChatMessage.Role.USER, listOf(text(wire)), rowId = 22)
        val map = MessageAlertCards.repliesByRow(listOf(batchMsg, replyMsg))
        assertNull(map[batchCards[0].first])
        assertEquals("LGTM, approving now!", map[batchCards[1].first]?.text)
    }

    @Test fun midParagraphActionLinkAndBulletedSlackSparkDigestExtractCleanly() {
        val single = batch(
            """
            **Dana Reyes** asked on Slack how to structure the partner payout sheet before tomorrow's review. [Open DM](https://acme.slack.com/archives/D10/p100)

            A clean way to frame it is a flat base tier plus a monthly milestone bonus so Finance can reconcile it in one row.
            """.trimIndent(),
        )
        assertEquals(1, single.alerts.size)
        val slack = single.alerts[0]
        assertEquals("Slack", slack.app)
        assertEquals("Acme", slack.workspace)
        assertEquals("Dana Reyes", slack.from)
        assertEquals("DM", slack.place)
        assertEquals("Open DM", slack.link?.title)
        assertTrue(slack.note.contains("partner payout sheet"))
        assertTrue(slack.note.contains("flat base tier"))
        assertFalse(slack.note.contains("Open DM"))

        val multi = batch(
            """
            - **Dana Reyes** posted in #ops asking whether the staging migration window moved. [Open message](https://acme.slack.com/archives/C20/p200)

            - **Elena Vance** emailed about the vendor renewal deadline on Friday afternoon. [Open in Spark](https://sparkmailapp.com/dpl/example-thread-1)
            """.trimIndent(),
        )
        assertEquals(2, multi.alerts.size)
        assertEquals("Slack", multi.alerts[0].app)
        assertEquals("Dana Reyes", multi.alerts[0].from)
        assertEquals("#ops", multi.alerts[0].place)
        assertEquals("Open message", multi.alerts[0].link?.title)
        assertFalse(multi.alerts[0].note.startsWith("- "))
        assertEquals("Spark", multi.alerts[1].app)
        assertEquals(Category.EMAIL, multi.alerts[1].category)
        assertEquals("Elena Vance", multi.alerts[1].from)
        assertEquals("Open in Spark", multi.alerts[1].link?.title)
        assertFalse(multi.alerts[1].note.startsWith("- "))
    }

    @Test fun ordinaryProseAcrossAllServicesNeverFalselyBecomesAnAlertCard() {
        for (sample in listOf(
            "I sent the email in Gmail and closed the GitHub PR.",
            "No new GitHub notifications or Linear issues since this morning.",
            "Notion — a collaborative workspace tool for notes and wikis.",
            "[x] Finished testing Discord and Slack webhooks",
            "I scheduled the Google Calendar meeting for 2:00 PM tomorrow.",
            "I checked Sentry and Datadog — everything looks green.",
            "Done — deployed to Vercel and notified the team in Microsoft Teams.",
            "Here's how to connect Stripe webhooks to your backend.",
            "This change should spark a good discussion during planning.",
            "| Service | Status |\n| --- | --- |\n| GitHub | OK |",
        )) assertNull("Should not classify as alert: $sample", MessageAlertCards.extractPlainTextBatch(sample))
    }

    @Test fun nonSlackPluginCardsResolveCleanly() {
        val sys = system("pc-gh", "Checks failed on main.", PluginCard("github-watcher", "evt-gh-1", "github_notification",
            mapOf("where" to "acme/ios-app#412", "badge" to "CI Failed", "url" to "https://github.com/acme/ios-app/pull/412")))
        val cards = MessageAlertCards.alerts(sys)
        assertEquals(1, cards.size)
        assertEquals("GitHub", cards[0].second.app)
        assertEquals(ActionKind.Investigate, cards[0].second.action)
        assertEquals(Severity.CRITICAL, cards[0].second.severity)
    }

    // ---- MessageAlertCardsHonestyTests ----

    @Test fun kindWordSentencesAndOutgoingConfirmationsStayBubbles() {
        for (t in listOf(
            "Monday meeting moved to 3 PM — I've updated your calendar.\n\nLet me know if that works.",
            "Linear issue tracking works like this:\n1. Create the issue\n2. Assign it",
            "Zoom meeting links can be added to any Google Calendar event:\n\n1. Open the event\n2. Paste the link",
            "Calendar invite sent to Dana for Tuesday at 2 PM.\n\nWant me to add a Zoom link?",
            "Teams meeting at 3 is cancelled, so you're free.\n\nAnything else?",
            "Slack meeting notes are below:\n- Ship Friday\n- Review Monday",
            "Slack message sent to Dana: Running 10 min late.",
        )) assertNull("Should stay a bubble: ${t.take(60)}", MessageAlertCards.extractPlainTextBatch(t))

        val sentry = alert("[Sentry] Alert in ios-gateway")
        assertEquals("Sentry", sentry.app)
        assertEquals("ios-gateway", sentry.place)
        assertNull(MessageAlertCards.extractPlainText("[Sentry] the checkout build keeps failing after the rollout."))
        val reminder = alert("Calendar Reminder\nEvent: Design Review\nTime: 2:00 PM")
        assertEquals("Calendar", reminder.app)
        assertEquals("2:00 PM", reminder.`when`)
    }

    @Test fun commentaryAfterAnInlineOrMessageBodyIsTheBotsOwnBubble() {
        val inline = ex("[Slack] Dana Reyes in #launch: Are we shipping today?\n\nShe probably wants a yes/no before standup. Want me to reply?")
        assertEquals("Dana Reyes", inline.alert.from)
        assertEquals("Are we shipping today?", inline.alert.body)
        assertEquals("She probably wants a yes/no before standup. Want me to reply?", inline.after)

        val kv = ex("[Gmail] Alex Rivera\nSubject: Budget\nMessage: Can you sign off by Friday?\n\nI think this needs your sign-off before the board meeting.")
        assertEquals("Budget", kv.alert.title)
        assertEquals("Can you sign off by Friday?", kv.alert.body)
        assertEquals("I think this needs your sign-off before the board meeting.", kv.after)
    }

    @Test fun digestsThatDontSplitIntoCardsStayOneBubble() {
        assertNull(MessageAlertCards.extractPlainTextBatch("[Slack] Dana: ready?\n[Gmail] Alex Rivera: Budget attached\n[GitHub] Sam requested review on #412"))
        assertNull(MessageAlertCards.extractPlainTextBatch(
            "Here's your morning summary:\n\n- Slack — 3 unread mentions in #launch\n- Gmail — 2 new emails from Alex Rivera\n- Calendar — Design Review at 2:00 PM"))
        val seven = (1..7).joinToString("\n\n") { "[Slack] Sam Patel: Update number $it is ready." }
        assertNull(MessageAlertCards.extractPlainTextBatch(seven))
        val six = (1..6).joinToString("\n\n") { "[Slack] Sam Patel: Update number $it is ready." }
        assertEquals(6, MessageAlertCards.extractPlainTextBatch(six)?.alerts?.size)
    }

    @Test fun dateAndTimeAndOverflowFactsAreKept() {
        val cal = alert("📅 Google Calendar reminder\nEvent: Design Review\nDate: Tue, Dec 9\nTime: 2:00 PM – 2:30 PM\nLocation: Room 4B\nJoin: https://meet.google.com/abc-defg-hij")
        assertEquals("Tue, Dec 9 · 2:00 PM – 2:30 PM", cal.`when`)
        assertEquals("Room 4B", cal.place)
        assertTrue(cal.isMeetingLink)

        val ops = alert("🚨 Datadog Alert — High CPU on prod-db-1\nStatus: Open\nPriority: P1\nBranch: main\nEnv: production\nAmount: $5\nCPU utilization exceeded 95% for 5 minutes.\nhttps://app.datadoghq.com/monitors/12345")
        assertEquals(MessageAlertCards.MAX_META, ops.meta.size)
        assertTrue(ops.body.contains("CPU utilization exceeded 95%"))
        assertTrue(ops.body.contains("Amount: $5"))
    }

    @Test fun botRepliesEndingInALinkStayBubbles() {
        assertNull(MessageAlertCards.extractPlainTextBatch("You asked about the outage last week — here's the postmortem.\n[Open in Notion](https://www.notion.so/acme/Postmortem-123)"))
        assertNull(MessageAlertCards.extractPlainTextBatch("The fix needs to be reviewed before Friday — I opened a draft PR.\n[View PR](https://github.com/acme/app/pull/42)"))
    }

    @Test fun commentarySenderAndVersionTokensAreNotMisread() {
        val commentary = alert("Dana Reyes just asked about the launch in #launch on Slack:\n> Are we good to flip the flag?\n[Open in Slack](https://acme.slack.com/archives/C1/p1)")
        assertEquals("Dana Reyes", commentary.from)
        assertEquals("#launch", commentary.place)
        assertTrue(commentary.note.contains("just asked about the launch"))
        assertEquals("Are we good to flip the flag?", commentary.body)

        val version = alert("⚡ Dana is waiting on Slack — she wants the GPT-4 numbers before 3pm.")
        assertEquals("Dana", version.from)
        assertTrue(version.place.isEmpty())
        assertEquals("Dana", version.replyDestination)
    }

    @Test fun brandsMatchWholeWordsAndPluginCardsNeedAnAlertDirective() {
        assertNotEquals("Microsoft Teams", MessageAlertCards.extractPlainText("Wren messaged you on TeamSnap: practice moved to 6.")?.alert?.app)
        assertNotEquals("Loom", MessageAlertCards.extractPlainText("Juno messaged you on Bloomberg: rates are up.")?.alert?.app)
        val notice = system("pc-ctx", "Compressed 40 messages", PluginCard("context-saver", "c1", "summary", mapOf("count" to "40")))
        assertTrue(MessageAlertCards.alerts(notice).isEmpty())
        val watcher = notice.copy(pluginCard = PluginCard("slack-watcher", "c2", "summary", mapOf("count" to "3")))
        assertTrue(MessageAlertCards.alerts(watcher).isEmpty())
    }

    @Test fun duplicateToolCallsAndFailedDraftsDontChangeTheCards() {
        val args = s("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch", "body" to "Ready?")
        assertEquals(1, MessageAlertCards.alerts(assistant("r1", listOf(toolCall(args, id = "c1"), toolCall(args, id = "c2")))).size)
        val failedDraft = toolCall(s("app" to "Slack"), name = DraftCards.TOOL, id = "d1", isError = true)
        assertEquals(1, MessageAlertCards.alerts(assistant("r2", listOf(text("[Slack] Dana Reyes in #launch: Original message"), failedDraft), 2)).size)
    }

    // ---- MessageAlertCardsStressTests ----

    @Test fun everyCategoryPlainTextEdgeCasesExtractAccurately() {
        val discord = alert("[Discord] Maya Lin in #design (Acme Server): New icon exports are ready.\nhttps://discord.com/channels/1/2/3")
        assertEquals("Discord", discord.app)
        assertEquals("Acme", discord.workspace)
        assertEquals("Maya Lin", discord.from)
        assertEquals("#design", discord.place)

        val whatsapp = alert("💬 **New WhatsApp message** from Carlos Mendez (+1 555-0192): At the north entrance now.")
        assertEquals("WhatsApp", whatsapp.app)
        assertEquals("Carlos Mendez", whatsapp.from)
        assertEquals("+1 555-0192", whatsapp.place)
        assertEquals("At the north entrance now.", whatsapp.body)

        val textMsg = alert("New text message from Alex Rivera: On my way, 5 mins out.")
        assertEquals("Messages", textMsg.app)
        assertEquals("Alex Rivera", textMsg.from)
        assertEquals("On my way, 5 mins out.", textMsg.body)

        val telegram = alert("[Telegram] Elena Vance: Check the staging link.")
        assertEquals("Telegram", telegram.app)
        assertEquals("Elena Vance", telegram.from)
        val signal = alert("[Signal] Sam Patel: Call me when you land.")
        assertEquals("Signal", signal.app)
        assertEquals("Sam Patel", signal.from)
        val zendesk = alert("[Zendesk Ticket] #8841 from Northwind Support: Billing export fails on Safari.\nhttps://acme.zendesk.com/agent/tickets/8841")
        assertEquals("Zendesk", zendesk.app)
        assertEquals("#8841", zendesk.place)
        assertEquals("Northwind Support", zendesk.from)

        val emailKVHeader = alert("📧 **New Email** — From: Alex Rivera\nSubject: Contract Redline\n> Attached is the final version.")
        assertEquals("Email", emailKVHeader.app)
        assertEquals("Alex Rivera", emailKVHeader.from)
        assertEquals("Contract Redline", emailKVHeader.title)
        assertEquals("Attached is the final version.", emailKVHeader.body)

        val emailed = alert("**Alex Rivera** emailed you:\nSubject: Q4 Budget\n> Looks approved on our side.")
        assertEquals("Email", emailed.app)
        assertEquals("Alex Rivera", emailed.from)
        assertEquals("Q4 Budget", emailed.title)

        val outlook = alert("Outlook · Priya Shah · 9:15 AM\nSubject: Board Notes\nShared the final slide edits.")
        assertEquals("Outlook", outlook.app)
        assertEquals("Priya Shah", outlook.from)
        assertEquals("9:15 AM", outlook.`when`)

        val gcalDot = alert("📅 **Google Calendar** · Design Review · 2:00 PM – 2:30 PM\nLocation: Room 4B\n[Join Meet](https://meet.google.com/abc-defg-hij)")
        assertEquals("Google Calendar", gcalDot.app)
        assertTrue(gcalDot.from.isEmpty())
        assertEquals("2:00 PM – 2:30 PM", gcalDot.`when`)
        assertEquals("Room 4B", gcalDot.place)
        assertTrue(gcalDot.isMeetingLink)
        assertEquals(ActionKind.Respond, gcalDot.action)

        val invite = alert("Chris Park invited you to Design Review (Tomorrow 2:00 PM):\n> Let's finalize the Q4 roadmap.")
        assertEquals("Calendar", invite.app)
        assertEquals("Chris Park", invite.from)
        assertEquals("Invite", invite.badge)
        assertEquals("Design Review", invite.title)
        assertEquals("Tomorrow 2:00 PM", invite.`when`)

        val prMerged = alert("🐙 **GitHub PR Merged** — `acme/ios-app#412` by Sam Patel\n> Shipped the rich notification cards!\nhttps://github.com/acme/ios-app/pull/412")
        assertEquals("GitHub", prMerged.app)
        assertEquals("Merged", prMerged.badge)
        assertEquals(Severity.POSITIVE, prMerged.severity)
        assertEquals("acme/ios-app#412", prMerged.place)
        assertEquals("Sam Patel", prMerged.from)

        val linearDot = alert("Linear · ENG-204 · In Review · Priya Shah\nUpdated the card shadow clearance.")
        assertEquals("Linear", linearDot.app)
        assertEquals("ENG-204", linearDot.place)
        assertEquals("In Review", linearDot.badge)
        assertEquals("Priya Shah", linearDot.from)

        val figma = alert("🎨 **Figma Comment** on Mobile Cards by Elena Vance\n> Let's bump the header spacing to 12pt.\nhttps://www.figma.com/file/abc123/Mobile-Cards")
        assertEquals("Figma", figma.app)
        assertEquals("Comment", figma.badge)
        assertEquals("Mobile Cards", figma.place)
        assertEquals("Elena Vance", figma.from)

        val pd = alert("🚨 **PagerDuty Incident** — API Latency High\nSeverity: P1\nService: checkout-api\nStatus: Triggered\nhttps://acme.pagerduty.com/incidents/P12345")
        assertEquals("PagerDuty", pd.app)
        assertEquals("Incident", pd.badge)
        assertEquals(Severity.CRITICAL, pd.severity)
        assertEquals(ActionKind.Investigate, pd.action)
        assertTrue(pd.body.contains("checkout-api") || pd.meta.any { it.value == "checkout-api" })

        val dd = alert("🚨 **Datadog Alert** — High CPU on prod-db-1\nStatus: Alert\nEnv: production\nCPU utilization exceeded 95% for 5 minutes.\nhttps://app.datadoghq.com/monitors/12345")
        assertEquals("Datadog", dd.app)
        assertEquals(Severity.CRITICAL, dd.severity)
        assertFalse(dd.meta.any { it.value.lowercase() == "alert" })
        assertTrue(dd.meta.any { it.label == "Env" && it.value == "production" })

        val vercelOK = alert("✅ **Vercel Deployed** — `hermes-web` (main)\nProduction deployment succeeded in 32s.\nhttps://vercel.com/acme/hermes-web/deployments/dpl_99")
        assertEquals("Vercel", vercelOK.app)
        assertEquals("Deployed", vercelOK.badge)
        assertEquals(Severity.POSITIVE, vercelOK.severity)
        assertEquals(ActionKind.FollowUp, vercelOK.action)

        val sentryDot = alert("Sentry · Production · ios-gateway · Incident\nUnhandled exception in sync worker.")
        assertEquals("Sentry", sentryDot.app)
        assertTrue(sentryDot.from.isEmpty())
        assertEquals("Production", sentryDot.workspace)
        assertEquals("ios-gateway", sentryDot.place)
        assertEquals(Severity.CRITICAL, sentryDot.severity)

        val stripePay = alert("💰 **Stripe Payment** — $2,400.00 from Northwind Labs\nStatus: Paid\nInvoice: INV-2048\nAnnual team plan renewal cleared.\nhttps://dashboard.stripe.com/payments/pi_123")
        assertEquals("Stripe", stripePay.app)
        assertEquals("Northwind Labs", stripePay.from)
        assertEquals("$2,400.00", stripePay.place)
        assertTrue(stripePay.meta.any { it.label == "Invoice" && it.value == "INV-2048" })

        val tweet = alert("[Twitter] @danareyes mentioned you: Love the new native layout!\nhttps://x.com/danareyes/status/123456")
        assertEquals("X", tweet.app)
        assertEquals("danareyes", tweet.from)
        assertEquals("Mention", tweet.badge)
        assertEquals("Love the new native layout!", tweet.body)

        val missed = alert("📞 **Missed Call** from Jordan Kim (10:42 AM)")
        assertEquals("Missed Call", missed.app)
        assertEquals("Missed Call", missed.badge)
        assertEquals("Jordan Kim", missed.from)
        assertEquals("10:42 AM", missed.`when`)
        assertEquals(Severity.CRITICAL, missed.severity)
        assertEquals("Missed call", missed.body)
    }

    @Test fun adversarialProseChecklistsTablesEssaysAndConfirmationsStayPlainBubbles() {
        for (sample in listOf(
            "I sent your reply to Dana on Slack.",
            "I've emailed Alex Rivera via Gmail.",
            "Posted your update to #design on Discord.",
            "Replied to Jordan on iMessage.",
            "Merged the GitHub pull request and closed ENG-204 in Linear.",
            "Deployed the hotfix to Vercel and resolved the PagerDuty incident.",
            "Scheduled the Google Calendar meeting for tomorrow at 2:00 PM.",
            "Done — updated the Notion doc and shared it in Microsoft Teams.",
            "Checked Sentry, Datadog, and Stripe — no issues found.",
            "Created the Jira ticket and assigned it to Sam.",
            "No new Slack messages, Gmail threads, or Linear issues.",
            "Nothing new in Discord or GitHub since 9 AM.",
            "All caught up across Slack, Gmail, and Calendar.",
            "Notion — a flexible workspace for docs and wikis.",
            "Sentry — an error monitoring platform for production apps.",
            "Stripe — a payment processor for online businesses.",
            "Linear — a fast issue tracker for engineering teams.",
            "GitHub — a hosting service for Git repositories.",
            "Discord — a chat app originally built for communities.",
            "[x] Verified Slack and Gmail integration\n[ ] Test Linear webhooks",
            "[x] Check Discord permissions",
            "```swift\n// [Slack] Dana Reyes: hello\n```",
            "~~~\n[Gmail] Alex: hello\n~~~",
            "| App | Unread |\n| --- | --- |\n| Slack | 0 |\n| Gmail | 0 |",
            "::preview[Dashboard](https://example.com)\nSentry overview.",
            "See #page:overview for the GitHub summary.",
            "We decided on Swift Testing back in https://github.com/acme/ios-app/pull/10 because it runs in parallel.",
            "Here's how to connect PagerDuty alerts to your Slack channel:\n1. Open PagerDuty\n2. Add webhook",
            "[Slack] Dana Reyes in #launch: Flag is ready.\n\n---\n\nHere is my analysis of why the rollout metric improved over the last three weeks with no regressions.\n\n---\n\n[Discord] Maya Lin in #design: Icons uploaded.",
        )) assertNull("False positive on ordinary prose: ${sample.take(80)}", MessageAlertCards.extractPlainTextBatch(sample))
    }

    @Test fun blankLineDigestDuplicateAlertsAndDraftSuppression() {
        val digest = """
            While you were away — 4 new alerts:

            [Slack DM] Dana Reyes: Ready to flip the pilot flag?

            [Discord] Maya Lin in #design: Uploaded refreshed icons.

            [GitHub PR] acme/ios#412 by Sam Patel: Ready for another look.

            [Slack DM] Dana Reyes: Ready to flip the pilot flag?
        """.trimIndent()
        val msg = assistant("d-multi", listOf(text(digest)), 50)
        val cards = MessageAlertCards.alerts(msg)
        assertEquals(4, cards.size)
        assertEquals("All 4 digest rows must have unique row ids, even duplicates", 4, cards.map { it.first }.toSet().size)

        // Duplicates #1 and #4 are the same message: a reply to either marks both; the others stay open.
        val dupWire = MessageAlertCards.replyMessage(cards[3].second, "Ship it!")
        val queued = MessageAlertCards.repliesByRow(listOf(msg), listOf(dupWire))
        assertEquals(MessageAlertCards.RowReply("Ship it!", CardDelivery.QUEUED), queued[cards[0].first])
        assertNull(queued[cards[1].first])
        assertNull(queued[cards[2].first])
        assertEquals(MessageAlertCards.RowReply("Ship it!", CardDelivery.QUEUED), queued[cards[3].first])
        val failed = ChatMessage("u-fail", ChatMessage.Role.USER, listOf(text(dupWire)), rowId = 52, error = "Offline")
        assertEquals(CardDelivery.FAILED, MessageAlertCards.repliesByRow(listOf(msg, failed))[cards[3].first]?.delivery)

        // A rich tool card (a draft) on the same message holds the plain-text cards back.
        val draftCall = toolCall(s("app" to "Slack", "to" to "#launch", "body" to "Draft text"), name = DraftCards.TOOL, id = "dr1")
        val mixed = assistant("mix", listOf(text("[Slack] Dana Reyes in #launch: Original message"), draftCall), 55)
        assertTrue(MessageAlertCards.alerts(mixed).isEmpty())
    }

    @Test fun pathologicalInputsStayFast() {
        val pathological = listOf(
            "Slack " + "a ".repeat(1000),
            "From: ".repeat(200) + "Slack",
            "GitHub " + "— ".repeat(300) + "test",
            "[Slack] ".repeat(100),
            "💬 " + "*".repeat(500) + "Slack" + "*".repeat(500),
            "> Slack line\n".repeat(150),
            "Sentry " + "(11:03 AM) ".repeat(100),
            "Linear " + "ENG-123 ".repeat(200),
            "Discord " + "in #channel ".repeat(150),
            "Dana " + "mentioned ".repeat(200) + "on Slack:",
        )
        val start = System.nanoTime()
        for (round in 0 until 6) for (sample in pathological) MessageAlertCards.extractPlainTextBatch("$sample $round")
        val ms = (System.nanoTime() - start) / 1_000_000
        // The iPhone's budget is 1 s; a cold JVM in a shared test run gets a little more room.
        assertTrue("Plain-text extraction took ${ms}ms on pathological inputs", ms < 3000)
    }

    @Test fun naturalProseAlertsWithActionLinksAndInlineMarkdownUpgradeCleanly() {
        val withPreview = ex(
            """
            ⚡ Dana Reyes is waiting on Slack for the **staging webhook token** before the **3:30pm partner demo**. Jordan Park rotated the sandbox credentials this morning, so she may already have the latest value ready to share.
            > "Hey — do you have that staging webhook token handy? Need it before the 3:30 partner demo."
            [Open DM](https://acme.slack.com/archives/D0123DANA/p1700000000123456)
            """.trimIndent(),
        ).alert
        assertEquals("Slack", withPreview.app)
        assertEquals("Acme", withPreview.workspace)
        assertEquals("DM", withPreview.place)
        assertEquals("Dana Reyes", withPreview.from)
        assertEquals("Urgent", withPreview.badge)
        assertEquals(Severity.CRITICAL, withPreview.severity)
        assertEquals("Open DM", withPreview.link?.title)
        assertEquals(ActionKind.Reply, withPreview.action)
        assertTrue(withPreview.note.contains("staging webhook token"))
        assertFalse(withPreview.note.startsWith("⚡"))
        assertEquals("Hey — do you have that staging webhook token handy? Need it before the 3:30 partner demo.", withPreview.body)
        assertFalse(withPreview.body.contains("[Open DM]"))

        val labeled = alert(
            """
            ⚡ Elena Vance emailed about the **Q4 board deck** and needs sign-off before 5pm.
            Message: "Could you approve the revised Q4 margin slide before 5pm?"
            [Open in Gmail](https://mail.google.com/mail/u/0/#inbox/abc123)
            """.trimIndent(),
        )
        assertEquals("Gmail", labeled.app)
        assertEquals("Elena Vance", labeled.from)
        assertTrue(labeled.note.contains("Q4 board deck"))
        assertEquals("Could you approve the revised Q4 margin slide before 5pm?", labeled.body)

        val quoted = alert(
            """
            ⚡ Dana Reyes pinged you on Slack about the demo token.
            "Do you have that staging webhook token handy?"
            [Open DM](https://acme.slack.com/archives/D1/p2)
            """.trimIndent(),
        )
        assertTrue(quoted.note.contains("pinged you on Slack"))
        assertEquals("Do you have that staging webhook token handy?", quoted.body)

        val numbered = alert(
            """
            ⚡ #1920 · Dana Reyes · Acme Slack
            Dana is waiting for the **staging webhook token** before the **3:30pm partner demo**.
            [Open DM](https://acme.slack.com/archives/D0123DANA/p1700000000123456)
            """.trimIndent(),
        )
        assertEquals("Dana Reyes", numbered.from)
        assertTrue(numbered.meta.any { it.value == "#1920" })
        assertFalse(numbered.note.contains("#1920"))
        assertTrue(numbered.body.isEmpty())

        val noteOnly = alert(
            """
            ⚡ Dana Reyes is waiting on Slack for the **staging webhook token** before the **3:30pm partner demo**. Jordan Park rotated the sandbox credentials this morning, so she may already have the latest value ready to share.
            [Open DM](https://acme.slack.com/archives/D0123DANA/p1700000000123456)
            """.trimIndent(),
        )
        assertEquals("Slack", noteOnly.app)
        assertEquals("Dana Reyes", noteOnly.from)
        assertTrue(noteOnly.body.isEmpty())
        assertTrue(noteOnly.note.contains("3:30pm partner demo"))
        assertFalse(noteOnly.note.contains("[Open DM]"))
        assertFalse(noteOnly.note.startsWith("⚡"))
        assertEquals(noteOnly.note, noteOnly.copyableText)

        val gh = alert("Sam Patel requested your review on `acme/ios-app#412` and asked about the dark-mode contrast ratio.\n[View PR](https://github.com/acme/ios-app/pull/412)")
        assertEquals("GitHub", gh.app)
        assertEquals("Sam Patel", gh.from)
        assertEquals("acme/ios-app#412", gh.place)
        assertEquals("Review", gh.badge)
        assertEquals("View PR", gh.link?.title)

        val cal = alert("Design Review starts in 10 minutes with Dana Reyes and Alex Rivera. [Join Zoom](https://zoom.us/j/1234567890)")
        assertEquals("Zoom", cal.app)
        assertTrue(cal.isMeetingLink)
        assertEquals("Reminder", cal.badge)
        assertEquals(ActionKind.Respond, cal.action)
        assertEquals("Join Zoom", cal.link?.title)
        assertTrue(cal.body.isNotEmpty())

        val vercel = alert("🚨 Build failed on main in `hermes-web` with exit code 1 during typecheck.\n[View Deploy](https://vercel.com/acme/hermes-web/deployments/dpl_123)")
        assertEquals("Vercel", vercel.app)
        assertEquals(Severity.CRITICAL, vercel.severity)
        assertEquals(ActionKind.Investigate, vercel.action)
        assertTrue(vercel.body.isNotEmpty())

        val linkless = alert("⚡ Dana Reyes is waiting on Slack for the onboarding link before 4pm.")
        assertEquals("Slack", linkless.app)
        assertEquals("Dana Reyes", linkless.from)
        assertEquals("Urgent", linkless.badge)

        val digest = batch(
            """
            ⚡ Dana Reyes is waiting on Slack for the staging webhook token before 3:30pm.
            > "Do you have the staging token handy?"
            [Open DM](https://acme.slack.com/archives/D1/p1)

            📧 Elena Vance sent an email asking for sign-off on the Q4 deck.
            > "Can you sign off on the Q4 deck today?"
            [Open in Gmail](https://mail.google.com/mail/u/0/#inbox/abc)
            """.trimIndent(),
        )
        assertEquals(listOf("Slack", "Gmail"), digest.alerts.map { it.app })
        assertTrue(digest.alerts.all { it.note.isNotEmpty() && it.body.isNotEmpty() })

        val inboxSummary = """
            Morning inbox check: **Team 7 unread, Billing 4, Support 1.** Support came down from 34 open threads yesterday, and all remaining items are tagged for Friday.

            I archived 8 older threads earlier, so the rest were cleared from another mail client.
        """.trimIndent()
        assertNull(MessageAlertCards.extractPlainTextBatch(inboxSummary))
        assertNull(MessageAlertCards.extractPlainTextBatch("Here's the link to the repo we discussed earlier.\n[Open in GitHub](https://github.com/acme/ios-app)"))
        assertNull(MessageAlertCards.extractPlainTextBatch("You can find the design tokens in Figma.\n[Open in Figma](https://www.figma.com/file/abc/Tokens)"))
    }

    // ---- The Android wiring: Show Original keys, the stored plugin card ----

    @Test fun originalKeysNameOnlyPlainTextCards() {
        assertEquals("dg2|orig|0", MessageAlertCards.originalKey(MessageAlertCards.rowId("dg2", "t0_1"), "dg2"))
        assertEquals("m1|orig|3", MessageAlertCards.originalKey(MessageAlertCards.rowId("m1", "t3"), "m1"))
        assertNull(MessageAlertCards.originalKey(MessageAlertCards.rowId("m1", "c1"), "m1"))
        assertNull(MessageAlertCards.originalKey(MessageAlertCards.rowId("m1", "pcard"), "m1"))
        assertNull(MessageAlertCards.originalKey(MessageAlertCards.rowId("m1", "tool_1"), "m1"))
    }

    @Test fun demoPlainTextReplyDrawsAGitHubCard() {
        val a = alert("🐙 **GitHub Review Requested** — `example/launch-site#42` by Jordan Lee\n> The pricing page copy is ready for one more look.\n[View PR](https://example.com/launch-site/pull/42)")
        assertEquals("GitHub", a.app)
        assertEquals("Review", a.badge)
        assertEquals("example/launch-site#42", a.place)
        assertEquals("Jordan Lee", a.from)
        assertEquals("View PR", a.link?.title)
    }

    @Test fun storedPluginCardRowKeepsItsDirective() {
        val row = buildJsonObject {
            put("role", "system"); put("row_id", 7); put("display_kind", "plugin_card"); put("content", "Ready to roll out.")
            put("display_metadata", buildJsonObject {
                put("plugin_card", buildJsonObject {
                    put("plugin_id", "slack-watcher"); put("card_id", "evt-1")
                    put("directive", buildJsonObject {
                        put("name", "notify_message")
                        put("attrs", buildJsonObject { put("app", "Slack"); put("from", "Dana Reyes"); put("where", "#launch") })
                    })
                })
            })
        }
        val m = HistoryFold.fold(listOf(row)).single()
        assertEquals(PluginCard("slack-watcher", "evt-1", "notify_message", mapOf("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch")), m.pluginCard)
        val a = MessageAlertCards.alerts(m).single().second
        assertEquals("Dana Reyes", a.from)
        assertEquals("Ready to roll out.", a.body)
    }
}
