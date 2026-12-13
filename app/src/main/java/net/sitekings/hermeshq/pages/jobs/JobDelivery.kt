package net.sitekings.hermeshq.pages.jobs

/** One row of "Send Results To". */
data class DeliveryRow(
    val id: String,
    val title: String,
    /** "Set a home channel first" under a platform that cannot be chosen. */
    val note: String?,
    val selectable: Boolean,
    val checked: Boolean,
)

/**
 * Where a job delivers (upstream HermesKit/Pages/JobDelivery.swift, docs/spec/3x-jobs.md §6.8): the comma-joined value
 * and the rows the editor shows.
 */
object JobDelivery {
    const val FALLBACK = "local"
    const val INBOX = "inbox"
    const val LOCAL_LABEL = "Run History Only"
    const val INBOX_LABEL = "Inbox"
    const val NEEDS_HOME_CHANNEL = "Set a home channel first"

    /** The words the job page and the editor share. */
    val labels = mapOf("local" to LOCAL_LABEL, "inbox" to INBOX_LABEL)

    /** The chosen targets, in order, without repeats; nothing chosen means local. */
    fun parse(value: String): List<String> {
        val seen = LinkedHashSet<String>()
        value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { seen.add(it) }
        return seen.toList().ifEmpty { listOf(FALLBACK) }
    }

    /**
     * A tap on a row: Run History Only (`local`) is a choice of its own; any other row is checked or unchecked beside the
     * other places, and unchecking the last one leaves Run History Only.
     */
    fun pick(value: String, target: String): String {
        if (target == FALLBACK) return FALLBACK
        val places = parse(value).filter { it != FALLBACK }.toMutableList()
        if (!places.remove(target)) places.add(target)
        return if (places.isEmpty()) FALLBACK else places.joinToString(",")
    }

    /** Two values that deliver to the same places (order and repeats aside). */
    fun same(a: String, b: String): Boolean = parse(a) == parse(b)

    data class Groups(val places: List<DeliveryRow>, val bots: List<DeliveryRow>, val needsHome: List<String>)

    /** Places, the bots' chats, and the platforms that cannot be chosen until they have a home channel. */
    fun groups(rows: List<DeliveryRow>): Groups {
        val places = ArrayList<DeliveryRow>(); val bots = ArrayList<DeliveryRow>(); val needsHome = ArrayList<String>()
        for (row in rows) when {
            !row.selectable && !row.checked -> needsHome.add(row.title)
            row.id.startsWith("bot-chat:") -> bots.add(row)
            else -> places.add(row)
        }
        return Groups(places, bots, needsHome)
    }

    /** Run History Only shows checked only when nothing else is. */
    fun historyOnlyBeside(rows: List<DeliveryRow>): List<DeliveryRow> {
        if (rows.none { it.checked && it.id != FALLBACK }) return rows
        return rows.map { if (it.id == FALLBACK) it.copy(checked = false) else it }
    }

    /** "Discord needs a home channel first…" / "Discord and Slack need…": null when every platform has one. */
    fun needsHomeNote(names: List<String>): String? {
        if (names.isEmpty()) return null
        val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return "$list ${if (names.size == 1) "needs" else "need"} a home channel first: send /sethome in the chat that should get results."
    }

    /** The name of one listed target. */
    fun title(target: DeliveryTarget, botNames: Map<String, String>): String {
        if (target.id == "local") return LOCAL_LABEL
        if (target.id == INBOX) return INBOX_LABEL
        if (target.id.startsWith("bot-chat:")) {
            val profile = target.id.removePrefix("bot-chat:")
            botNames[profile]?.takeIf { it.isNotEmpty() }?.let { return "Bot Chat ($it)" }
            return JobWords.readableTargetName(target.name.ifEmpty { "Bot Chat ($profile)" })
        }
        JobWords.platformNames[target.id]?.let { return it }
        return target.name.ifEmpty { JobWords.titleCase(target.id) }
    }

    /**
     * The rows: the gateway's targets in its order (local first), minus a platform without a home channel when one of its
     * chats, or the chat the job came from on it, is already chosen; then every chosen value the gateway no longer lists,
     * kept so an edit never drops a saved route.
     */
    fun rows(
        targets: List<DeliveryTarget>, value: String, origin: CronOrigin? = null,
        chatNames: Map<String, String> = emptyMap(), botNames: Map<String, String> = emptyMap(),
    ): List<DeliveryRow> {
        val selected = parse(value)
        val listed = targets.toMutableList()
        val localIndex = listed.indexOfFirst { it.id == "local" }
        if (localIndex == -1) listed.add(0, DeliveryTarget("local", "Local"))
        else if (localIndex != 0) listed.add(0, listed.removeAt(localIndex))
        val originPlatform = JobWords.known(origin?.platform)
        val shown = listed.filter { t ->
            t.homeTargetSet || t.id in selected ||
                selected.none { other -> other.startsWith(t.id + ":") || (other == "origin" && originPlatform == t.id) }
        }
        val rows = shown.map { t ->
            val checked = t.id in selected
            val needsHome = t.id != "local" && t.id != INBOX && !t.homeTargetSet
            DeliveryRow(t.id, title(t, botNames), if (needsHome) NEEDS_HOME_CHANNEL else null, !needsHome || checked, checked)
        }.toMutableList()
        val known = listed.map { it.id }.toSet()
        val names = chatNames.toMutableMap()
        botNames.forEach { (profile, name) -> names["bot-chat:$profile"] = name }
        for (target in selected) if (target !in known) {
            val t = JobWords.humanDeliverTarget(target, origin, labels, false, names)
            rows.add(DeliveryRow(target, t.ifEmpty { target }, null, true, true))
        }
        return rows
    }
}
