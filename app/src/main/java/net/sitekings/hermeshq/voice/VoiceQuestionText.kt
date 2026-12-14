package net.sitekings.hermeshq.voice

import net.sitekings.hermeshq.chat.Ask

// A bot's question during a live voice conversation (upstream HermesKit/Voice/VoiceQuestion.swift): the bot puts up a
// question card that can only be answered by tapping; with a live voice going, the voice asks it instead, and what the
// person says next is the answer.

object VoiceQuestionText {
    private const val RECOMMENDED = " (Recommended)"

    /** What the voice is given to ask: each question, then its choices. */
    fun spoken(questions: List<Ask.Question>): String {
        val asked = questions.map { q ->
            val words = LiveVoiceWire.collapse(q.text)
            val choices = q.choices.map(LiveVoiceWire::collapse).filter { it.isNotEmpty() }
            if (choices.isEmpty()) words else {
                val list = if (choices.size == 1) choices[0] else choices.dropLast(1).joinToString(", ") + ", or " + choices.last()
                "$words The choices are: $list."
            }
        }
        return "Before I can go on, I need to know: " + asked.joinToString(" And: ")
    }

    /**
     * The answer sent for one question: the choice the person named (its words, or "the first one"), else what they
     * said. A choice's " (Recommended)" mark is not part of its name, and is not sent.
     */
    fun answer(said: String, question: Ask.Question): String {
        val words = LiveVoiceWire.collapse(said)
        val choices = question.choices.map { it.removeSuffix(RECOMMENDED) }
        if (choices.isEmpty()) return words
        val heard = plain(words)
        val named = choices.filter { choice ->
            val name = plain(choice)
            name.isNotEmpty() && (" $heard ".contains(" $name ") || (heard.length >= 4 && " $name ".contains(" $heard ")))
        }
        if (named.size == 1) return named[0]
        if (named.isNotEmpty()) return words
        // "The first one", "option two", "number 3", "the last one".
        val tokens = heard.split(' ').filter { it.isNotEmpty() }
        if (tokens.size > 4) return words
        if ("last" in tokens) return choices.last()
        val ordinals = listOf("first", "second", "third", "fourth", "fifth")
        val numbers = listOf("one", "two", "three", "four", "five")
        val counting = tokens.size == 1 || "option" in tokens || "number" in tokens || "choice" in tokens
        val hits = choices.indices.take(ordinals.size).filter { i ->
            ordinals[i] in tokens || (i + 1).toString() in tokens || (counting && numbers[i] in tokens)
        }
        return if (hits.size == 1) choices[hits[0]] else words
    }

    /** Lowercased letters and digits, single spaces. */
    fun plain(text: String): String =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}
