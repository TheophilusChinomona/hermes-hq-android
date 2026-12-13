package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.HermesJson

/** Parses JSON text for the More tests (upstream tests' `json(_:)`). */
internal fun json(text: String): JsonElement = HermesJson.parseToJsonElement(text)
