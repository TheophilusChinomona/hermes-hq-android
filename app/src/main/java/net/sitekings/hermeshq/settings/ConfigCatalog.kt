package net.sitekings.hermeshq.settings

import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.asStr

/**
 * The gateway's settings in the iOS app's sections and pages (upstream `ConfigCatalog`), with the keys Hermes's own
 * desktop app offers for each (`apps/desktop/src/app/settings/constants.ts` SECTIONS). A page shows only the keys
 * the gateway's schema or record has.
 */
object ConfigCatalog {
    data class Section(val id: String, val title: String, val pages: List<ConfigPage>)

    val contextWindow = ConfigPage("model.context", "Context Window", listOf("model_context_length"))
    val fallback = ConfigPage("model.fallback", "Fallback Models", listOf("fallback_providers"))
    val auxiliary = ConfigPage(
        "model.auxiliary", "Auxiliary Models",
        listOf(
            "auxiliary.vision.provider", "auxiliary.vision.model", "auxiliary.web_extract.provider", "auxiliary.web_extract.model",
            "auxiliary.compression.provider", "auxiliary.compression.model", "auxiliary.session_search.provider", "auxiliary.session_search.model",
            "auxiliary.approval.provider", "auxiliary.approval.model", "auxiliary.title_generation.provider", "auxiliary.title_generation.model",
        ),
    )
    val moa = ConfigPage("model.moa", "Mixture of Agents", listOf("moa.default_preset", "moa.active_preset"))
    val subagents = ConfigPage(
        "advanced.subagents", "Subagents",
        listOf(
            "delegation.model", "delegation.provider", "delegation.max_iterations", "delegation.max_concurrent_children",
            "delegation.child_timeout_seconds", "delegation.reasoning_effort",
        ),
    )

    val behavior = ConfigPage("chat.behavior", "Behavior", listOf("display.personality", "timezone", "display.show_reasoning", "agent.clarify_timeout"))
    val attachments = ConfigPage("chat.attachments", "Attachments", listOf("agent.image_input_mode"))

    val projects = ConfigPage("workspace.projects", "Projects", listOf("terminal.cwd", "desktop.repo_scan_enabled", "desktop.repo_scan_roots", "desktop.repo_scan_exclude_paths"))
    val shell = ConfigPage("workspace.shell", "Shell", listOf("terminal.persistent_shell", "terminal.env_passthrough"))
    val files = ConfigPage("workspace.files", "Files", listOf("code_execution.mode", "file_read_max_chars"))

    val approvals = ConfigPage("safety.approvals", "Approvals", listOf("approvals.mode", "approvals.timeout", "approvals.mcp_reload_confirm", "command_allowlist"))
    val privacy = ConfigPage("safety.privacy", "Privacy & Network", listOf("security.redact_secrets", "security.allow_private_urls"))
    val checkpoints = ConfigPage("safety.checkpoints", "Checkpoints", listOf("checkpoints.enabled", "checkpoints.max_snapshots"))

    val browserProfile = ConfigPage("browser.profile", "Browser Profile", listOf("browser.use_real_profile"))
    val browserLocal = ConfigPage("browser.local", "Local & Private URLs", listOf("browser.allow_private_urls", "browser.auto_local_for_private_urls"))

    val persistentMemory = ConfigPage(
        "memory.persistent", "Persistent Memory",
        listOf("memory.memory_enabled", "memory.user_profile_enabled", "memory.memory_char_limit", "memory.user_char_limit", "memory.provider"),
    )
    val compression = ConfigPage(
        "memory.context", "Context & Compression",
        listOf(
            "context.engine", "compression.enabled", "compression.threshold", "compression.codex_gpt55_autoraise", "compression.target_ratio",
            "compression.protect_last_n", "auxiliary.compression.timeout",
        ),
    )

    val limits = ConfigPage("advanced.runtime", "Agent Limits", listOf("agent.max_turns", "agent.api_max_retries", "agent.service_tier"))
    val tools = ConfigPage("advanced.tools", "Tool Access", listOf("toolsets", "agent.tool_use_enforcement"))
    val output = ConfigPage("advanced.output", "Output Limits", listOf("tool_output.max_bytes", "tool_output.max_lines", "tool_output.max_line_length"))
    val updates = ConfigPage("advanced.updates", "Updates", listOf("updates.non_interactive_local_changes"))

    /** Terminal Backend: the backend, its timeout, and only the selected backend's image. */
    val backends = listOf("local", "docker", "singularity", "modal", "daytona", "ssh")
    fun terminal(config: JsonElement?): ConfigPage {
        val backend = ConfigPath.get(config, "terminal.backend").asStr() ?: "local"
        val image = "terminal.${backend}_image".takeIf { backend in setOf("docker", "singularity", "modal", "daytona") }
        return ConfigPage("advanced.terminal", "Terminal Backend", listOfNotNull("terminal.backend", "terminal.timeout", image))
    }

    val sections = listOf(
        Section("chat", "Replies & Attachments", listOf(behavior, attachments)),
        Section("workspace", "Workspace & Tasks", listOf(projects, shell, files)),
        Section("safety", "Safety", listOf(approvals, privacy, checkpoints)),
        Section("browser", "Browser", listOf(browserProfile, browserLocal)),
        Section("memory", "Memory", listOf(persistentMemory, compression)),
        Section("advanced", "Advanced", listOf(limits, tools, output, subagents, updates)),
    )

    fun section(id: String): Section? = sections.firstOrNull { it.id == id }

    /** Every page, for Settings search (the Terminal page with no backend chosen). */
    val allPages: List<ConfigPage>
        get() = listOf(contextWindow, fallback, auxiliary, moa) + sections.flatMap { it.pages } + terminal(null)
}
