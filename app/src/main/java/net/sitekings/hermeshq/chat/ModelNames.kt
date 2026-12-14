package net.sitekings.hermeshq.chat

/** Model names as people read them (upstream `HermesKit/Model/ModelNames.swift`, spec 1x-menus §2.2). Pure. */
object ModelNames {
    val reasoningEfforts = listOf("minimal", "low", "medium", "high", "xhigh", "max", "ultra")

    fun modelBaseId(model: String): String = model.trim().substringAfterLast('/')

    private val variantTags = listOf(
        Regex("-fast$", RegexOption.IGNORE_CASE) to "Fast",
        Regex("-flash$", RegexOption.IGNORE_CASE) to "Flash",
        Regex("-thinking$", RegexOption.IGNORE_CASE) to "Thinking",
        Regex("-preview$", RegexOption.IGNORE_CASE) to "Preview",
        Regex("-latest$", RegexOption.IGNORE_CASE) to "Latest",
    )
    private val quant = Regex("-(?:UD-)?(Q\\d(?:_[A-Z0-9]+)*|IQ\\d(?:_[A-Z0-9]+)*|F16|BF16)$", RegexOption.IGNORE_CASE)
    private val instructTail = Regex("-(?:Instruct|Chat)(?:-\\d{4})?$", RegexOption.IGNORE_CASE)
    private val contextWindow = Regex("\\[(\\d+[mk])\\]$", RegexOption.IGNORE_CASE)
    private val datePin = Regex("-\\d{8}$")
    private val wordStart = Regex("\\b\\w")
    private val parameterCount = Regex("\\b(a?)(\\d+(?:\\.\\d+)?)b\\b", RegexOption.IGNORE_CASE)
    private val vendorCasing = listOf(
        "\\bDeepseek\\b" to "DeepSeek", "\\bGlm\\b" to "GLM", "\\bMinimax\\b" to "MiniMax", "\\bOpenai\\b" to "OpenAI",
        "\\bErnie\\b" to "ERNIE", "\\bMimo\\b" to "MiMo", "\\bBge\\b" to "BGE", "\\bVl\\b" to "VL", "\\bIt\\b" to "IT",
        "\\bFp8\\b" to "FP8", "\\bAi\\b" to "AI", "\\bOss\\b" to "OSS",
    ).map { Regex(it.first) to it.second }
    private val claudePrefix = Regex("^claude-", RegexOption.IGNORE_CASE)
    private val digitHyphenDigit = Regex("(\\d)-(?=\\d)")
    private val gptPrefix = Regex("^gpt-", RegexOption.IGNORE_CASE)
    private val geminiPrefix = Regex("^gemini-", RegexOption.IGNORE_CASE)
    private val dashSeparators = Regex("[-–—]+")
    private val spaces = Regex("\\s+")

    fun spacesInsteadOfDashes(text: String) = dashSeparators.replace(text, " ").replace(spaces, " ").trim()

    fun titleCase(text: String) = wordStart.replace(text) { it.value.uppercase() }.trim()

    private fun vendor(text: String): String {
        var cased = parameterCount.replace(text) { m -> "${m.groupValues[1].uppercase()}${m.groupValues[2]}B" }
        for ((p, r) in vendorCasing) cased = p.replace(cased, r)
        return cased
    }

    private fun prettifyBase(base: String): String = when {
        claudePrefix.containsMatchIn(base) -> vendor(titleCase(spacesInsteadOfDashes(digitHyphenDigit.replace(claudePrefix.replace(base, ""), "$1."))))
        gptPrefix.containsMatchIn(base) -> vendor(titleCase(spacesInsteadOfDashes(gptPrefix.replace(base, "GPT "))))
        geminiPrefix.containsMatchIn(base) -> vendor(titleCase(spacesInsteadOfDashes(geminiPrefix.replace(base, "Gemini "))))
        else -> vendor(titleCase(spacesInsteadOfDashes(base)))
    }

    data class Tags(val base: String, val variant: String, val quant: String)

    fun splitTrailingTags(input: String): Tags {
        var base = input
        var variant = ""
        var quantLabel = ""
        var progress = true
        while (progress) {
            progress = false
            if (variant.isEmpty()) {
                for ((p, label) in variantTags) if (p.containsMatchIn(base)) {
                    variant = label; base = p.replace(base, ""); progress = true; break
                }
            }
            if (quantLabel.isEmpty()) {
                val m = quant.find(base)
                if (m != null) {
                    quantLabel = m.groupValues[1].split('_').first().uppercase()
                    base = instructTail.replace(base.dropLast(m.value.length), "")
                    progress = true
                }
            }
        }
        return Tags(base, variant, quantLabel)
    }

    private val fineTune = Regex("^ft:([^:]+):")
    private val routeSuffix = Regex(":(free|beta|extended|nitro|floor|online|thinking|exacto)$", RegexOption.IGNORE_CASE)
    private val bedrockVendor = Regex(
        "^(?:(?:us|eu|apac|ap|au|ca|jp|global|us-gov)\\.)?(?:anthropic|amazon|meta|cohere|ai21|mistral|deepseek|qwen|openai|writer|twelvelabs|stability|luma|minimax|moonshot|moonshotai|google|nvidia)\\.",
        RegexOption.IGNORE_CASE,
    )
    private val bedrockVersion = Regex("-v\\d+(?::\\d+)?$", RegexOption.IGNORE_CASE)
    private val vertexPin = Regex("@(?:\\d{8}|\\d{3}|latest|default)$", RegexOption.IGNORE_CASE)
    private val dashedDate = Regex("-\\d{4}-\\d{2}-\\d{2}$")
    private val ggufWord = Regex("-GGUF$", RegexOption.IGNORE_CASE)
    private val colonQuant = Regex(":(?=(?:UD-)?(?:Q\\d(?:_[A-Z0-9]+)*|IQ\\d(?:_[A-Z0-9]+)*|F16|BF16)$)", RegexOption.IGNORE_CASE)

    private fun unwrap(id0: String): Pair<String, List<String>> {
        var id = id0
        val tags = ArrayList<String>()
        fineTune.find(id)?.let { id = it.groupValues[1]; tags += "Fine-tuned" }
        routeSuffix.find(id)?.let { m ->
            id = id.dropLast(m.value.length)
            val w = m.groupValues[1]
            tags += w.take(1).uppercase() + w.drop(1).lowercase()
        }
        if (bedrockVendor.containsMatchIn(id)) id = bedrockVersion.replace(bedrockVendor.replace(id, ""), "")
        id = vertexPin.replace(id, "")
        id = colonQuant.replace(id, "-")
        return id to tags
    }

    /** A clean name plus an optional tag ("Fast", "Q4", "1M"). */
    fun displayParts(model: String): Pair<String, String> {
        val (id, wrapTags) = unwrap(modelBaseId(model))
        val split = splitTrailingTags(id)
        var base = split.base
        val tags = listOf(split.variant, split.quant).filter { it.isNotEmpty() }.toMutableList()
        contextWindow.find(base)?.let { w -> tags += w.groupValues[1].uppercase(); base = base.dropLast(w.value.length) }
        tags += wrapTags.filter { it !in tags }
        base = ggufWord.replace(dashedDate.replace(datePin.replace(base, ""), ""), "")
        val pretty = prettifyBase(base)
        val trimmed = model.trim()
        return (if (pretty.isEmpty()) (if (trimmed.isEmpty()) "No model" else spacesInsteadOfDashes(trimmed)) else pretty) to tags.joinToString(" ")
    }

    /**
     * "Opus 4.5", "GPT 5.5 Fast", "Sonnet 5 1M"; "No model" for "". A name given in Settings › Providers (Rename Model)
     * wins when it is the only one given to this model.
     */
    fun displayName(model: String): String =
        net.sitekings.hermeshq.settings.ProviderPrefs.activeNames.modelNameAny(model)?.let { spacesInsteadOfDashes(it) } ?: builtInName(model)

    /** A model's name under one provider: the owner's for it there, else the usual one. */
    fun displayName(model: String, provider: String): String =
        net.sitekings.hermeshq.settings.ProviderPrefs.activeNames.modelName(provider, model)?.let { spacesInsteadOfDashes(it) } ?: displayName(model)

    /** The name made from the id alone (no owner's name): the original a rename goes back to. */
    fun builtInName(model: String): String {
        val (name, tag) = displayParts(model)
        return if (tag.isEmpty()) name else "$name $tag"
    }

    fun variantTag(model: String) = splitTrailingTags(modelBaseId(model)).variant

    /** "GPT 5.5 · Fast" — the composer's model capsule and the switch notices. */
    fun pillLabel(model: String, fastMode: Boolean = false): String {
        val name = displayParts(model).first
        val tag = if (model.isBlank()) "" else if (fastMode) "Fast" else variantTag(model)
        return if (tag.isEmpty()) name else "$name · $tag"
    }

    private val fillerWord = Regex(
        "^(?:instruct|chat|it|hf|\\d{4}|fp\\d+|bf16|nvfp4|int\\d+|w\\d+a\\d+|awq|gptq|gguf|mlx|exl\\d|\\d+-?bit)$",
        RegexOption.IGNORE_CASE,
    )

    /** A short name for a narrow place: "Qwen3 235B A22B Instruct 2507 FP8" → "Qwen3 235B A22B". */
    fun compact(name: String): String {
        val words = name.split(' ').filter { it.isNotEmpty() && !fillerWord.matches(it) }.toMutableList()
        if (words.size > 1 && words[0].lowercase() == "meta" && words[1].lowercase().startsWith("llama")) words.removeAt(0)
        return if (words.size < 2) name else words.joinToString(" ")
    }
}
