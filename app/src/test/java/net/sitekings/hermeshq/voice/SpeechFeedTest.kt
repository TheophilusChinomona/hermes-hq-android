package net.sitekings.hermeshq.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from upstream Tests/Talk/TalkSpeechFeedTests.swift (3x-talk §3.3, §3.4). */
class SpeechFeedTest {
    private val reply = """
        Run `npm install` to start the server. You can read [the docs](https://example.com/guide) for more detail.

        Here is the command:

        ```sh
        ls -la. It lists every file! Even hidden ones.
        ```

        That lists every file. **Done** and dusted, with `one more` span to finish it.
    """.trimIndent()

    private fun growing(text: String, step: Int): List<String> {
        val cps = text.codePoints().toArray()
        val out = ArrayList<String>()
        var end = step
        while (end < cps.size) { out += String(cps, 0, end); end += step }
        out += text
        return out
    }

    @Test fun streamSendsTheWrittenReply() {
        for (step in listOf(1, 3, 5, 7, 40)) {
            val feed = SpeechFeed()
            val sent = StringBuilder()
            for (prefix in growing(reply, step)) { feed.set(prefix); sent.append(feed.nextStreamText(false).orEmpty()) }
            sent.append(feed.nextStreamText(true).orEmpty())
            assertEquals("step $step", reply, sent.toString())
            assertNull(feed.nextStreamText(true))
        }
    }

    @Test fun aWholeReplyIsCleanedWhole() {
        val feed = SpeechFeed()
        feed.set(reply)
        val sent = feed.nextStreamText(true)!!
        assertEquals(SpeechText.sanitizeForSpeech(reply), sent)
        assertFalse(sent.contains("`") || sent.contains("https") || sent.contains("ls -la"))
        assertTrue(sent.contains("Here is the command. That lists every file."))
        assertEquals("Wait... what? Yes. Done.", SpeechText.sanitizeForSpeech("Wait... what? Yes. Done."))
        val nothing = SpeechFeed()
        nothing.set("```\ncode only\n```")
        assertNull(nothing.nextStreamText(true))
    }

    @Test fun codePointsNotChars() {
        val text = "Family: 👨‍👩‍👧 and café au lait."
        val cps = text.codePoints().toArray()
        val feed = SpeechFeed()
        val sent = StringBuilder()
        for (end in 1..cps.size) { feed.set(String(cps, 0, end)); feed.nextStreamText(false)?.let { sent.append(it) } }
        feed.nextStreamText(true)?.let { sent.append(it) }
        assertEquals(text, sent.toString())
    }

    @Test fun clipSentencesSkipCode() {
        val feed = SpeechFeed()
        val said = ArrayList<String>()
        for (prefix in growing(reply, 7)) { feed.set(prefix); said += feed.nextSentences(false) }
        said += feed.nextSentences(true)
        val joined = said.joinToString(" ")
        assertFalse(joined.contains("ls -la"))
        assertTrue(joined.contains("That lists every file."))
        assertTrue(said.none { it.contains("`") })
    }
}
