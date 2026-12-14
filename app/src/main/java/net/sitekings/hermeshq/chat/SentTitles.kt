package net.sitekings.hermeshq.chat

import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part

/**
 * [presence] The short titles long requests show in their bubble (upstream `HermesKit/Presence/SentTitles.swift`): a
 * main-bot request ("Install the HQ browser add-on on this Hermes.") goes out as its whole prompt, and its bubble keeps
 * the title when the chat reads its stored rows again. The newest [LIMIT] are kept for this app run; the stored row
 * always holds the whole prompt. Titles only, never anything typed by the person.
 */
object SentTitles {
    const val LIMIT = 8

    private val titles = HashMap<String, String>()
    private val prompts = HashMap<String, String>()
    private val order = ArrayList<String>()

    /** `text.replace(/\s+/g, ' ').trim()`. */
    fun flat(text: String): String = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    @Synchronized fun note(text: String, title: String) {
        val key = flat(text)
        if (key.isEmpty() || title.isBlank() || key == flat(title)) return
        if (key !in titles) order += key
        titles[key] = title
        prompts[key] = text
        while (order.size > LIMIT) {
            val dropped = order.removeAt(0)
            titles.remove(dropped); prompts.remove(dropped)
        }
    }

    @Synchronized fun title(forStored: String): String? = titles[flat(forStored)]

    /** The request a title stands for, when [typed] is exactly one of the titles (whitespace aside). */
    @Synchronized fun prompt(forTitle: String): String? {
        val wanted = flat(forTitle)
        if (wanted.isEmpty()) return null
        val key = order.lastOrNull { titles[it]?.let(::flat) == wanted } ?: return null
        return prompts[key]
    }

    /** Stored rows as the chat shows them: a user row that is one of the titled prompts shows its title. */
    fun applied(messages: List<ChatMessage>): List<ChatMessage> {
        if (synchronized(this) { titles.isEmpty() }) return messages
        return messages.map { m ->
            if (m.role != ChatMessage.Role.USER) return@map m
            val title = title(m.text) ?: return@map m
            m.copy(parts = m.parts.filter { it !is Part.Text } + Part.Text(title))
        }
    }

    /** Tests. */
    @Synchronized fun clear() { titles.clear(); prompts.clear(); order.clear() }
}
