package net.sitekings.hermeshq.ui.chat

import net.sitekings.hermeshq.chat.ToolWords
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part

/** Projection of existing tool parts only. A replay updates the same transcript row, not a second summary. */
internal object ActivityPresentation {
    enum class Status(val label: String) {
        RUNNING("Running"), DONE("Completed"), STOPPED("Stopped"), FAILED("Failed"), UNAVAILABLE("Result unavailable"),
    }

    fun status(tool: Part.Tool): Status = when {
        tool.interrupted -> Status.STOPPED
        tool.isError -> Status.FAILED
        tool.unavailable -> Status.UNAVAILABLE
        tool.running -> Status.RUNNING
        else -> Status.DONE
    }

    fun messageSteps(message: ChatMessage): List<Part.Tool> =
        message.parts.filterIsInstance<Part.Tool>().filterNot { it.toolName in SILENT_TOOLS }

    fun current(tools: List<Part.Tool>): Part.Tool? = tools.lastOrNull { status(it) == Status.RUNNING }

    /** A steer or interim may close a reply segment while its steps are still running. */
    fun replySteps(messages: List<ChatMessage>): List<Part.Tool> = messages.asSequence()
        .filter { it.role == ChatMessage.Role.ASSISTANT && !it.systemNotice }
        .flatMap { message ->
            val steps = messageSteps(message)
            if (message.pending || current(steps) != null) steps else emptyList()
        }.toList()

    fun activeLabel(tool: Part.Tool): String = when (ToolWords.category(tool.toolName)) {
        ToolWords.Category.EDIT -> "Editing a file"
        ToolWords.Category.EXPLORE -> "Exploring files"
        ToolWords.Category.SEARCH -> "Searching"
        ToolWords.Category.READ -> "Reading a page"
        ToolWords.Category.BROWSE -> "Opening a page"
        ToolWords.Category.INTERACT -> "Using the browser"
        ToolWords.Category.ANALYZE -> "Analyzing an image"
        ToolWords.Category.RUN -> "Running a command"
        ToolWords.Category.DELEGATE -> "Delegating a task"
        ToolWords.Category.OTHER -> "Using a tool"
    }

    fun stepCount(size: Int): String = "$size ${if (size == 1) "step" else "steps"}"

    fun outcomes(tools: List<Part.Tool>): String? = listOf(Status.FAILED, Status.STOPPED, Status.UNAVAILABLE)
        .mapNotNull { state ->
            val count = tools.count { status(it) == state }
            count.takeIf { it > 0 }?.let { "$it ${if (state == Status.UNAVAILABLE) "without results" else state.label.lowercase()}" }
        }.takeIf { it.isNotEmpty() }?.joinToString(" · ")

    fun seconds(tool: Part.Tool): Double? = tool.durationS?.takeIf { it.isFinite() && it >= 0 }
        ?: tool.startedAt?.let { start -> tool.completedAt?.minus(start)?.takeIf { it.isFinite() && it >= 0 } }

    // Only show a total when all steps timed themselves. Summed step time is not wall time for parallel calls.
    fun total(tools: List<Part.Tool>): String? {
        if (tools.isEmpty() || current(tools) != null) return null
        val seconds = tools.map { seconds(it) ?: return null }.sum()
        return seconds.takeIf { it.isFinite() }?.let { formatTime(it.toLong()) }
    }

    fun formatTime(seconds: Long): String {
        val hours = seconds / 3600
        if (hours >= 100) return "99h+"
        val minutes = (seconds / 60 % 60).toString().padStart(if (hours > 0) 2 else 1, '0')
        val rest = (seconds % 60).toString().padStart(2, '0')
        return if (hours > 0) "$hours:$minutes:$rest" else "$minutes:$rest"
    }

    fun backgroundLabel(count: Int): String = "$count background ${if (count == 1) "task" else "tasks"}"

    fun clock(startedAt: Double?, wallMillis: Long, monotonicMillis: Long): ElapsedClock? {
        val start = startedAt?.takeIf { it.isFinite() && it > 0 } ?: return null
        return ElapsedClock((wallMillis - start * 1000).toLong().coerceAtLeast(0), monotonicMillis)
    }

    data class ElapsedClock(val initialMillis: Long, val anchorMillis: Long) {
        fun elapsedMillis(nowMillis: Long): Long = initialMillis + (nowMillis - anchorMillis).coerceAtLeast(0)
    }
}
