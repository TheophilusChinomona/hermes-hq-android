package net.sitekings.hermeshq.groups

/**
 * The words of a room (iOS HermesKit/Groups/GroupRowWords.swift): its Bots-list second line, "1 bot" / "N bots",
 * the typing and title-bar lines, and the Activity page's lines. Pure.
 */
object GroupWords {
    enum class Tone { SECONDARY, TINT, ORANGE }

    data class Line(val text: String, val tone: Tone)

    fun bots(count: Int) = if (count == 1) "1 bot" else "$count bots"

    /** `Ivy is replying…` / `Ivy and Scout are replying…` / `Ivy, Scout and 2 more are replying…`. */
    fun replying(names: List<String>): String = when (names.size) {
        0 -> "Replying…"
        1 -> "${names[0]} is replying…"
        2 -> "${names[0]} and ${names[1]} are replying…"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more are replying…"
    }

    /** `You: <text>` / `Ivy: <text>`, flattened to one line, `…` when it has no words. */
    fun preview(entry: GroupMessage, labels: Map<String, String>): String {
        val who = when (entry.author) {
            GroupMessage.Author.YOU -> "You"
            GroupMessage.Author.SCHEDULED -> "Scheduled"
            GroupMessage.Author.MEMBER -> labels[entry.member] ?: entry.member ?: "Bot"
        }
        val flat = entry.text.replace(Regex("[*_`#>]+"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(160)
        return "$who: ${flat.ifEmpty { "…" }}"
    }

    /** The members' display names, in roster order. */
    fun names(room: HostedRoom, labels: Map<String, String>): List<String> =
        room.members.map { labels[it.profile] ?: it.displayName ?: it.profile }

    /** The row's second line, first state that applies. */
    fun secondLine(room: HostedRoom, labels: Map<String, String>): Line {
        if (room.running && room.waitingOnUser) return Line("Waiting for your reply", Tone.ORANGE)
        if (room.running) return Line(replying(listOfNotNull(room.turn?.let { labels[it] ?: it })), Tone.TINT)
        room.log.lastOrNull()?.let { return Line(preview(it, labels), Tone.SECONDARY) }
        return Line(bots(room.members.size), Tone.SECONDARY)
    }

    /** The room's title-bar line: who is replying, else the members' names (`N bots` when that is long). */
    fun statusLine(room: HostedRoom, labels: Map<String, String>, offline: Boolean): String {
        if (offline) return "Offline"
        if (room.running) {
            if (room.waitingOnUser) return "Waiting for your reply"
            room.turn?.let { return replying(listOf(labels[it] ?: it)) }
        }
        val names = names(room, labels)
        if (names.isEmpty()) return "No bots yet"
        val joined = names.joinToString(", ")
        return if (joined.length > 32) bots(names.size) else joined
    }

    /** The typing row under the log while a round runs. */
    fun typing(room: HostedRoom, labels: Map<String, String>): String? {
        if (!room.running) return null
        val turn = room.turn ?: return "Replying…"
        return if (room.waitingOnUser) "Waiting for your answer" else "${labels[turn] ?: turn} is replying…"
    }

    /** One Activity line; `name` is the member's display name. */
    fun activity(event: GroupActivity, name: String): Pair<String, Boolean> = when (event.kind) {
        GroupActivity.Kind.QUEUED -> "You sent a message" to false
        GroupActivity.Kind.REPLIED -> "$name replied" to false
        GroupActivity.Kind.PASSED -> "$name passed" to false
        GroupActivity.Kind.FAILED -> {
            val reason = event.detail?.trim().orEmpty()
            when {
                event.member.isEmpty() -> (reason.ifEmpty { "A send failed" }) to true
                reason.isEmpty() -> "$name hit an error" to true
                else -> "$name hit an error — $reason" to true
            }
        }
        GroupActivity.Kind.CANCELLED -> "Turn interrupted by a newer message" to false
        GroupActivity.Kind.STOPPED -> "You stopped the room — remaining turns are held until resumed" to false
        GroupActivity.Kind.SETTLED -> "Turn settled" to false
        GroupActivity.Kind.CAPPED -> "Turn stopped at the round/message cap" to false
    }
}
