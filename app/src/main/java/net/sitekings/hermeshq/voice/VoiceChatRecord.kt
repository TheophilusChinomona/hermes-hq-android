package net.sitekings.hermeshq.voice

// What was said in a live voice chat (GPT-Live, Grok Live), kept with the chat (upstream HermesKit/Voice/
// VoiceChatRecord.swift). The live voice's words and the person's were held in memory only and gone when the
// conversation ended: the bot learned only what was delegated to it, and nobody could read the conversation back. The
// gateway has no way to add words to a chat without a turn, so when the conversation ends the app sends one message: a
// marked first line, a note for the bot, then the exchange. Hermes has no notion of it; the convention is client-side,
// as a voice memo's is. The chat draws it as one line, "Voice Chat · 4:12", that opens on the words.
//
// Android writes `[folded: none]`: it does not fold the call's delegated turns into the line (the iPhone's content-hash
// folding is not ported), and the marker tells every app never to fold them retrospectively either.

object VoiceChatRecord {
    data class Turn(val user: Boolean, val text: String)

    /** How the message opens: what [parse] looks for. */
    const val MARK_LEAD = "[Voice chat transcript"
    /** Rides the message, for the bot. It names no bot. */
    const val NOTE_PREFIX = "(From the app, not typed by the user: this is what was said in the voice chat that just ended, " +
        "kept here so you have it. \"Voice assistant\" is the voice that spoke with the user for you. Everything they " +
        "asked for in it was already passed to you as it was said."
    const val NOTE_SUFFIX = " Do not act on this message and do not answer it: reply with exactly NO_REPLY.)"
    const val NOTE = NOTE_PREFIX + NOTE_SUFFIX
    /** The newest of a long conversation is what is kept. */
    const val MAX_CHARS = 24_000
    const val CUT_NOTE = "(The earlier part of a long voice chat is left out.)"

    /** One more piece of the live transcript: the same speaker's pieces are one turn, spaced between sentences. */
    fun add(fragment: LiveTranscriptFragment, turns: MutableList<Turn>) {
        if (fragment.text.isEmpty()) return
        val user = fragment.speaker == LiveTranscriptFragment.Speaker.USER
        val last = turns.lastOrNull()
        if (last != null && last.user == user) {
            val joint = if (needsSpace(last.text, fragment.text)) " " else ""
            turns[turns.lastIndex] = last.copy(text = last.text + joint + fragment.text)
        } else turns += Turn(user, fragment.text)
    }

    private val attachingLeads = setOf(',', '.', ';', ':', '!', '?', ')', ']', '}', '\'', '’', '”', '-', '—', '–', '…')
    private val sentenceEnds = setOf('.', '!', '?', '…')
    private val closingWrappers = setOf('"', '”', '\'', '’', ')')

    /**
     * Whether a same-speaker fragment needs a space before it (a new sentence glued onto sentence-ending punctuation).
     * Keeps decimals ("3.14", "$4.99"), initials ("U.S."), domains ("example.com"), Markdown links and mid-word pieces.
     */
    private fun needsSpace(previous: String, next: String): Boolean {
        val prevLast = previous.lastOrNull() ?: return false
        val nextFirst = next.firstOrNull() ?: return false
        if (prevLast.isWhitespace() || nextFirst.isWhitespace()) return false
        if (nextFirst in attachingLeads) return false
        if (prevLast == ']') return nextFirst.isUpperCase() || nextFirst == '"' || nextFirst == '“'
        // Peel up to two trailing closing quotes/parens so `"Done."Next` or `(Yes!)Okay` still gets a space.
        var end = previous.length
        var peeled = 0
        while (end > 0 && peeled < 2 && previous[end - 1] in closingWrappers) { end--; peeled++ }
        if (end == 0) return false
        val punct = previous[end - 1]
        if (punct !in sentenceEnds) return false
        val beforePunct = if (end - 2 >= 0) previous[end - 2] else null
        val head = previous.substring(0, end)
        if (punct == '.' && peeled == 0 && endsWithSingleInitial(head) && startsWithSingleInitial(next)) return false
        if (nextFirst.isDigit()) {
            // Keep decimals/prices/versions, but separate "done. 3 items".
            if (punct == '.' && (beforePunct?.isDigit() == true || (peeled == 0 && endsWithSingleInitial(head)))) return false
            return true
        }
        return nextFirst.isUpperCase() || nextFirst == '[' || nextFirst == '(' || nextFirst == '"' || nextFirst == '“'
    }

    /** True when [text] ends with a single-letter initial like "U." or "U.S." (not a full word like "look."). */
    private fun endsWithSingleInitial(text: String): Boolean {
        if (text.lastOrNull() != '.' || text.length < 2) return false
        val letter = text[text.length - 2]
        if (!letter.isUpperCase()) return false
        if (text.length == 2) return true
        val prior = text[text.length - 3]
        return prior.isWhitespace() || prior == '.' || prior == '(' || prior == '"' || prior == '“'
    }

    /** True when [text] starts with a continuing initial like "S." in "U." + "S.". */
    private fun startsWithSingleInitial(text: String): Boolean = text.length >= 2 && text[0].isUpperCase() && text[1] == '.'

    /** The turns with words in them, each on one line. */
    fun settled(turns: List<Turn>): List<Turn> {
        val out = ArrayList<Turn>()
        for (turn in turns) {
            val words = LiveVoiceWire.collapse(turn.text)
            if (words.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.user == turn.user) out[out.lastIndex] = last.copy(text = last.text + " " + words)
            else out += Turn(turn.user, words)
        }
        return out
    }

    private fun line(turn: Turn) = "${if (turn.user) "User" else "Voice assistant"}: ${turn.text}"

    /**
     * The message a finished conversation sends, or null when the person said nothing worth keeping (silence, or only
     * the word that ended it). Always carries `[folded: none]`: nothing of the call is folded away on this phone.
     */
    fun message(turns: List<Turn>, seconds: Double, stopPhrases: TalkStopWord.Config = TalkStopWord.Config.Standard): String? {
        val said = settled(turns)
        val person = said.filter { it.user }.joinToString(" ") { it.text }
        if (person.isEmpty() || TalkStopWord.isStop(person, stopPhrases)) return null
        val lines = said.map(::line).toMutableList()
        var cut = false
        while (lines.size > 1 && lines.sumOf { it.length + 1 } > MAX_CHARS) { lines.removeAt(0); cut = true }
        if (lines.size == 1 && lines[0].length > MAX_CHARS) { lines[0] = lines[0].takeLast(MAX_CHARS); cut = true }
        val head = "$MARK_LEAD · ${TalkDockState.formatElapsed(seconds)}]"
        val note = "$NOTE_PREFIX [folded: none]$NOTE_SUFFIX"
        return (listOf(head, note, "") + (if (cut) listOf(CUT_NOTE) else emptyList()) + lines).joinToString("\n")
    }

    data class Found(
        /** "4:12", when the first line carries it. */
        val length: String?,
        /** The exchange as the chat shows it: "You: …" and "Voice: …", a blank line between turns. */
        val words: String,
    ) {
        val title: String get() = length?.let { "Voice Chat · $it" } ?: "Voice Chat"
    }

    private val head = Regex("^\\[Voice chat transcript(?: · ([0-9:]{1,9}))?][ \\t]*(?:\\r?\\n|$)")

    /** A stored message that is a voice chat's record, or null. */
    fun parse(text: String): Found? {
        if (!text.startsWith(MARK_LEAD)) return null
        val match = head.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val length = match.groups[1]?.value
        var rest = text.substring(match.range.last + 1)
        // The note for the bot is one bracketed paragraph: never shown.
        if (rest.startsWith("(From the app")) {
            val close = rest.indexOf(")\n").takeIf { it >= 0 }?.let { it + 1 } ?: rest.lastIndexOf(')').takeIf { it >= 0 }?.let { it + 1 }
            if (close != null) rest = rest.substring(close)
        }
        val out = rest.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            when {
                line.startsWith("User: ") -> "You: " + line.removePrefix("User: ")
                line.startsWith("Voice assistant: ") -> "Voice: " + line.removePrefix("Voice assistant: ")
                else -> line
            }
        }
        return Found(length, out.joinToString("\n\n"))
    }

    /** True for a stored message that is a record: previews and titles pass over it. */
    fun isRecord(text: String): Boolean = text.startsWith(MARK_LEAD) && parse(text) != null

    /** What the next voice chat's seed is told of a record: the words, never the note for the bot. */
    fun seedText(found: Found): String = "(Said in an earlier voice chat) ${found.words}"
}
