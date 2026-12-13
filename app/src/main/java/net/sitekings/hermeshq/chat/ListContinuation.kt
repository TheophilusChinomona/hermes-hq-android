package net.sitekings.hermeshq.chat

/**
 * A new line typed inside a list carries the list on, as in Notes and most chat apps: under "- milk" it starts "- ",
 * under "3. Ship it" it starts "4. ", and a checklist line starts "- [ ] ". A new line on an item with nothing after
 * its marker ends the list instead: the marker goes and the line is left empty.
 *
 * Offsets are UTF-16, as in a text field. The same rules are in the iPhone app (`ListContinuation`).
 */
object ListContinuation {
    /** Replace the text from [start] to [end] with [text]; the cursor lands at the end of the inserted text. */
    data class Edit(val start: Int, val end: Int, val text: String)

    private val marker = Regex("""^([ \t]*)(?:([-*+•])|(\d{1,9})([.)]))([ \t]+)(\[[ xX]\][ \t]+)?""")

    /**
     * The edit a new line makes with the selection [selStart]..[selEnd], or null for a plain line break (the line
     * isn't a list item, or the cursor sits inside its marker).
     */
    fun newline(text: String, selStart: Int, selEnd: Int = selStart): Edit? {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val m = marker.find(text.substring(lineStart, lineEnd)) ?: return null
        val markerEnd = lineStart + m.value.length
        if (start < markerEnd) return null
        val indent = m.groupValues[1]
        val checkbox = if (m.groupValues[6].isNotEmpty()) "[ ] " else ""
        // Nothing on the item but its marker: the list ends here.
        if (text.substring(markerEnd, start).isBlank() && text.substring(end, lineEnd).isBlank()) {
            return Edit(lineStart, lineEnd, "")
        }
        val next = m.groupValues[2].ifEmpty {
            val n = m.groupValues[3].toLongOrNull() ?: return null
            "${n + 1}${m.groupValues[4]}"
        }
        return Edit(start, end, "\n$indent$next $checkbox")
    }
}
