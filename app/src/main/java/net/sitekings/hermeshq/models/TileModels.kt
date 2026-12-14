package net.sitekings.hermeshq.models

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import net.sitekings.hermeshq.chat.ModelNames
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.jobs.CronJob

// [tile-models] Which model updates the tiles (upstream HermesKit/Pages/TileModels.swift). A tile is kept fresh by a cron
// job (`TileJobs.match`). Hermes picks a run's model as: the job's own pin (`model` + `provider`) > `cron.model` > the
// bot's main model. An unpinned job follows its bot and walks the bot's fallback chain; a pinned job falls back to
// nothing, unless the job carries its own `fallback_providers`.
//
// Settings › Models › Tile Model sets, per gateway account, a Default model and a Fallback model (none: each bot's own).
// `TileModels.desired` turns those into the one change a job needs, or none; the app remembers each pin it applied, so it
// only ever takes back its own pins, never one set by hand, by the bot, or on the Jobs page.

/** A provider and model, as the settings keep them and `fallback_providers` lists them. */
data class TileModelPick(val provider: String, val model: String) {
    companion object {
        fun of(provider: String, model: String) = TileModelPick(provider.trim(), model.trim())

        fun from(e: JsonElement?): TileModelPick? {
            val o = e as? JsonObject ?: return null
            val model = (o["model"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return of((o["provider"] as? JsonPrimitive)?.contentOrNull ?: "", model)
        }

        /** `fallback_providers` as a job carries it: `[{provider, model}]`, a bare "provider:model" string read too. */
        fun list(value: JsonElement?): List<TileModelPick>? {
            val rows = value as? JsonArray ?: return null
            return rows.mapNotNull { item ->
                val p = item as? JsonPrimitive
                if (p != null && p.isString) {
                    val parts = p.content.split(":", limit = 2)
                    return@mapNotNull if (parts.size == 2) of(parts[0], parts[1]) else of("", p.content)
                }
                val o = item as? JsonObject ?: return@mapNotNull null
                val model = (o["model"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                of((o["provider"] as? JsonPrimitive)?.contentOrNull ?: "", model)
            }
        }
    }

    /** The same model: a missing provider on either side matches any (a hand pin may name the model alone). */
    fun same(other: TileModelPick): Boolean =
        model == other.model && (provider.isEmpty() || other.provider.isEmpty() || provider.equals(other.provider, ignoreCase = true))

    val json: JsonObject get() = JsonObject(mapOf("provider" to JsonPrimitive(provider), "model" to JsonPrimitive(model)))
}

/** What the app last wrote to a job: its pin, and the fallback it sent with it (null: none sent). */
data class TileModelApplied(val pin: TileModelPick, val fallback: TileModelPick?) {
    val json: JsonObject get() = JsonObject(pin.json + (fallback?.let { mapOf("fallback" to it.json) } ?: emptyMap()))

    companion object {
        fun from(e: JsonElement?): TileModelApplied? {
            val pin = TileModelPick.from(e) ?: return null
            return TileModelApplied(pin, TileModelPick.from((e as JsonObject)["fallback"]))
        }
    }
}

object TileModels {
    sealed class Fallback {
        /** The field isn't sent. */
        data object Leave : Fallback()
        /** `fallback_providers: [{provider, model}]`. */
        data class Set(val pick: TileModelPick) : Fallback()
        /** `fallback_providers: null`: the one the app sent before is taken back. */
        data object Clear : Fallback()
    }

    /** The one write a job needs: the pin to set (null takes it away), the fallback, and what the app remembers after. */
    data class Plan(val pin: TileModelPick?, val fallback: Fallback, val record: TileModelApplied?) {
        /** The `updates` of `PUT /api/cron/jobs/<id>`. */
        val updates: JsonObject get() = JsonObject(buildMap {
            put("model", pin?.let { JsonPrimitive(it.model) } ?: JsonNull)
            put("provider", pin?.provider?.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
            when (fallback) {
                Fallback.Leave -> Unit
                is Fallback.Set -> put("fallback_providers", JsonArray(listOf(fallback.pick.json)))
                Fallback.Clear -> put("fallback_providers", JsonNull)
            }
        })
    }

    /** A job that runs a script and no model: never touched. */
    fun isScriptOnly(job: CronJob): Boolean = job.noAgent || ((job.prompt ?: "").isBlank() && !job.script.isNullOrEmpty())

    /** The job's own pin, null when it follows its bot. */
    fun pin(job: CronJob): TileModelPick? = job.model?.trim()?.takeIf { it.isNotEmpty() }?.let { TileModelPick.of(job.provider ?: "", it) }

    fun isAppPin(job: CronJob, applied: TileModelApplied?): Boolean {
        val p = pin(job) ?: return false
        return applied != null && p.same(applied.pin)
    }

    /**
     * The change [job] needs, or null when it needs none (or isn't the app's to change). [override]: this tile's own
     * model. [chosen]/[fallback]: the account's Tile Model settings (null: each bot's own). [applied]: what the app last wrote.
     */
    fun desired(job: CronJob, override: TileModelPick?, chosen: TileModelPick?, fallback: TileModelPick?, applied: TileModelApplied?): Plan? {
        if (isScriptOnly(job)) return null
        val current = pin(job)
        val appPin = isAppPin(job, applied)
        // A pin set somewhere else is kept, unless this tile has its own model.
        if (override == null && current != null && !appPin) return null
        val target = override ?: chosen
        if (target == null) {
            // Each bot's own: only the app's own pin is taken back.
            if (current == null || !appPin) return null
            val clear = applied?.fallback != null && sentFallbackStands(job, applied)
            return Plan(null, if (clear) Fallback.Clear else Fallback.Leave, null)
        }
        val pinMatches = current?.same(target) ?: false
        if (fallback != null) {
            if (pinMatches && fallbackMatches(job, fallback, if (appPin) applied else null)) return null
            return Plan(target, Fallback.Set(fallback), TileModelApplied(target, fallback))
        }
        // Each bot's own fallback: no field, but the one the app sent earlier goes.
        if (appPin && applied?.fallback != null && sentFallbackStands(job, applied)) return Plan(target, Fallback.Clear, TileModelApplied(target, null))
        return if (pinMatches) null else Plan(target, Fallback.Leave, TileModelApplied(target, null))
    }

    private fun fallbackMatches(job: CronJob, fallback: TileModelPick, applied: TileModelApplied?): Boolean {
        TileModelPick.list(job.fallbackProviders)?.let { return it.size == 1 && it[0].same(fallback) }
        return applied?.fallback?.same(fallback) ?: false
    }

    private fun sentFallbackStands(job: CronJob, applied: TileModelApplied?): Boolean {
        val sent = applied?.fallback ?: return false
        val carried = TileModelPick.list(job.fallbackProviders) ?: return true
        return carried.any { it.same(sent) }
    }

    // ---- Words ------------------------------------------------------------------------------------------------------

    fun name(pick: TileModelPick): String = ModelNames.displayName(pick.model)

    const val EACH_BOTS_MODEL = "Each Bot’s Own Model"
    const val EACH_BOTS_FALLBACK = "Each Bot’s Own Fallback"
    const val DEFAULT_FOOTER = "Separate from your bots’ chat model. A cheaper, faster model usually handles tile updates well."

    fun defaultValue(chosen: TileModelPick?) = chosen?.let(::name) ?: EACH_BOTS_MODEL

    /** "2 tiles’ jobs changed.", "Couldn’t change 1 tile: …". */
    fun appliedWords(changed: Int, failed: List<String>): String {
        failed.firstOrNull()?.let { first ->
            val count = if (failed.size == 1) "1 tile" else "${failed.size} tiles"
            val done = if (changed == 0) "" else " " + (if (changed == 1) "1 other tile was" else "$changed other tiles were") + " changed."
            return "Couldn’t change $count: $first$done"
        }
        return when (changed) {
            0 -> "No tile’s job needed a change."
            1 -> "1 tile’s job changed."
            else -> "$changed tiles’ jobs changed."
        }
    }

    /** The page's footer, honest about what a Hermes without per-job fallbacks does. */
    fun footer(chosen: TileModelPick?, fallback: TileModelPick?): String {
        val lines = ArrayList<String>()
        lines += if (chosen == null) "Each tile’s job runs its bot’s own model and falls back as that bot does. A tile’s own model (hold the tile › Updates › Model) still wins."
        else "Tiles run this model unless a tile has its own (hold the tile › Updates › Model). A model set on a job by hand or by its bot is kept."
        if (fallback != null && chosen == null) lines += "This fallback goes only with a picked model: a tile given its own model falls back to it. Tiles on their bot’s own model use that bot’s fallbacks."
        if (fallback != null) lines += "The fallback goes with a picked model. Until your gateway’s Hermes can carry a fallback for each job, a tile on a picked model won’t fall back: if its model fails, the update fails."
        else if (chosen != null) lines += "A tile on a picked model doesn’t use its bot’s fallbacks: if its model fails, the update fails. Pick a fallback to add one."
        return lines.joinToString("\n\n")
    }

    /** The Model submenu's line, what runs it now: "Sonnet 5", "Opus 5.5 · Otto’s model", "Otto’s own model". */
    fun modelSubtitle(job: CronJob, botName: String, botModel: String?): String {
        if (isScriptOnly(job)) return "A script, no model"
        pin(job)?.let { return name(it) }
        if (!botModel.isNullOrEmpty()) return "$botModel · $botName’s model"
        return "$botName’s own model"
    }

    /** "Use Tile Default (Sonnet 5)", "Use Tile Default (Otto’s Model)". */
    fun useDefaultTitle(chosen: TileModelPick?, botName: String, botModel: String?): String = when {
        chosen != null -> "Use Tile Default (${name(chosen)})"
        !botModel.isNullOrEmpty() -> "Use Tile Default ($botModel)"
        else -> "Use Tile Default ($botName’s Model)"
    }

    /** What a bot with no starred or recent models offers a tile: the first six models of its current (else first ready) provider. */
    fun catalogPicks(providers: List<net.sitekings.hermeshq.settings.ProviderOption>, limit: Int = 6): List<TileModelPick> {
        val ready = providers.filter { it.isReady }
        val first = ready.firstOrNull { it.isCurrent } ?: ready.firstOrNull() ?: return emptyList()
        return first.models.take(limit).map { TileModelPick.of(first.slug, it) }
    }

    /** A tile's short list: its own pick, the account's starred models, then recent ones, then (none) the catalog's first few. */
    fun shortList(favorites: List<String>, recents: List<TileModelPick>, catalog: List<TileModelPick>, keep: TileModelPick?, limit: Int = 6): List<TileModelPick> {
        val out = ArrayList<TileModelPick>()
        fun add(p: TileModelPick) {
            if (p.model.isEmpty() || out.any { it.model == p.model && it.provider.equals(p.provider, ignoreCase = true) }) return
            out += p
        }
        keep?.let(::add)
        for (key in favorites) {
            val parts = key.split("::")
            if (parts.size == 2) add(TileModelPick.of(parts[0], parts[1]))
        }
        recents.forEach(::add)
        if (out.size <= (if (keep == null) 0 else 1)) catalog.forEach(::add)
        return out.take(limit)
    }
}

/** Settings › Tile Model and the tiles' own models, per gateway account ("hq.tileModels.<name>|<account>"). */
class TileModelSettings(private val prefs: SharedPreferences, private val accountId: String) {
    constructor(context: Context, accountId: String) : this(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE), accountId)

    private fun key(name: String) = "$PREFIX$name|$accountId"
    private fun read(name: String): JsonElement? = prefs.getString(key(name), null)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }
    private fun write(name: String, value: JsonElement?) {
        if (value == null) prefs.edit().remove(key(name)).apply() else prefs.edit().putString(key(name), value.toString()).apply()
    }

    var defaultModel: TileModelPick?
        get() = TileModelPick.from(read("default"))
        set(v) = write("default", v?.json)

    var fallbackModel: TileModelPick?
        get() = TileModelPick.from(read("fallback"))
        set(v) = write("fallback", v?.json)

    /** Each tile's own model, by its job's key (`<profile>|<id>`). */
    fun override(jobKey: String): TileModelPick? = TileModelPick.from((read("overrides") as? JsonObject)?.get(jobKey))

    fun setOverride(pick: TileModelPick?, jobKey: String) {
        val all = LinkedHashMap((read("overrides") as? JsonObject) ?: emptyMap())
        if (pick == null) all.remove(jobKey) else all[jobKey] = pick.json
        write("overrides", if (all.isEmpty()) null else JsonObject(all))
    }

    fun applied(jobKey: String): TileModelApplied? = TileModelApplied.from((read("applied") as? JsonObject)?.get(jobKey))

    fun setApplied(record: TileModelApplied?, jobKey: String) {
        val all = LinkedHashMap((read("applied") as? JsonObject) ?: emptyMap())
        if (record == null) all.remove(jobKey) else all[jobKey] = record.json
        write("applied", if (all.isEmpty()) null else JsonObject(all))
    }

    fun plan(job: CronJob): TileModels.Plan? = TileModels.desired(job, override(job.key), defaultModel, fallbackModel, applied(job.key))

    /** After the write went through: what the app now owns on the job. */
    fun wrote(plan: TileModels.Plan, jobKey: String) = setApplied(plan.record, jobKey)

    companion object {
        const val PREFIX = "hq.tileModels."
        private const val FILE = "tile_models"
    }
}
