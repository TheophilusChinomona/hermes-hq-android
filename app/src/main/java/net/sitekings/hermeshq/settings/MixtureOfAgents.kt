package net.sitekings.hermeshq.settings

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.profiles.scopeQuery

// ---- The record: pure rules (upstream HermesKit MixtureRecord.swift) -----------------------------------------------

/** The record Hermes serves at `GET /api/model/moa` and takes whole at `PUT`. */
object MixtureRecord {
    const val PROVIDER = "moa"

    /** The default preset's fields Hermes repeats on the record's top level. */
    val flatKeys = listOf(
        "aggregator", "aggregator_temperature", "reference_models", "reference_temperature",
        "reference_timeout", "degraded_reference_policy", "fanout", "enabled",
    )

    fun presets(record: JsonObject): Map<String, JsonObject> =
        record.obj("presets")?.mapNotNull { (k, v) -> v.asObj()?.let { k to it } }?.toMap() ?: emptyMap()

    fun presetNames(record: JsonObject): List<String> = presets(record).keys.sorted()

    /** `default_preset` if it names a preset, else the first name in sorted order ("" with none). */
    fun defaultPreset(record: JsonObject): String {
        val names = presetNames(record)
        val named = record.str("default_preset")
        return if (named != null && named in names) named else names.firstOrNull() ?: ""
    }

    private fun slotDone(slot: JsonElement?): Boolean {
        val o = slot.asObj() ?: return false
        return !o.str("provider").isNullOrBlank() && !o.str("model").isNullOrBlank()
    }

    /** Hermes takes only a record with a preset, a reference in each and every slot named (`validate_moa_payload`). */
    fun complete(record: JsonObject): Boolean {
        val all = presets(record)
        return all.isNotEmpty() && all.values.all { p ->
            val refs = p.arr("reference_models") ?: JsonArray(emptyList())
            refs.isNotEmpty() && refs.all(::slotDone) && slotDone(p["aggregator"])
        }
    }

    /** A preset is enabled unless it says otherwise. */
    fun isEnabled(preset: JsonObject?): Boolean = preset?.bool("enabled") ?: true

    fun anyEnabled(record: JsonObject): Boolean = presets(record).values.any { isEnabled(it) }

    private fun with(o: JsonObject, key: String, value: JsonElement): JsonObject = JsonObject(o + (key to value))

    private fun putPresets(record: JsonObject, all: Map<String, JsonObject>): JsonObject = with(record, "presets", JsonObject(all))

    /** The default preset's fields copied onto the top level. */
    fun mirrored(record: JsonObject): JsonObject {
        val preset = presets(record)[defaultPreset(record)] ?: return record
        val flat = flatKeys.mapNotNull { k -> preset[k]?.let { k to it } }
        return JsonObject(record + flat)
    }

    fun replacing(name: String, preset: JsonObject, record: JsonObject): JsonObject =
        mirrored(putPresets(record, presets(record) + (name to preset)))

    /** Turning it on with no preset enabled: the default preset enabled. Null when one already is. */
    fun enabling(record: JsonObject): JsonObject? {
        if (anyEnabled(record)) return null
        val name = defaultPreset(record)
        val preset = presets(record)[name] ?: return null
        return replacing(name, with(preset, "enabled", JsonPrimitive(true)), record)
    }

    /** A preset's name as Hermes keeps it: lowercase, letters/digits/"-" kept, other runs one "_", at most 40. */
    fun slug(typed: String): String {
        val out = StringBuilder()
        for (c in typed.trim().lowercase()) {
            if (c.isLetterOrDigit() || c == '-') out.append(c)
            else if (out.isNotEmpty() && out.last() != '_') out.append('_')
        }
        while (out.isNotEmpty() && out.last() == '_') out.setLength(out.length - 1)
        return out.toString().take(40)
    }

    /** Why a typed name can't be a new preset's; null when it can (or is still empty). */
    fun nameProblem(typed: String, record: JsonObject): String? {
        val name = slug(typed)
        if (name.isEmpty()) return if (typed.isBlank()) null else "Use letters or numbers in the name."
        if (presets(record).keys.any { it.lowercase() == name }) return "There is already a preset with that name."
        return null
    }

    /** A new preset, a copy of [source] with `enabled:true`. Null when the name is empty or taken, or nothing to copy. */
    fun adding(typed: String, source: String, record: JsonObject): Pair<JsonObject, String>? {
        val name = slug(typed)
        if (name.isEmpty() || nameProblem(typed, record) != null) return null
        val copy = presets(record)[source] ?: return null
        return putPresets(record, presets(record) + (name to with(copy, "enabled", JsonPrimitive(true)))) to name
    }

    /** The record without a preset; null for the last preset or an unknown name. */
    fun deleting(name: String, record: JsonObject): JsonObject? {
        val all = presets(record).toMutableMap()
        if (all.size <= 1 || all.remove(name) == null) return null
        var next = putPresets(record, all)
        if (record.str("default_preset") == name || defaultPreset(record) == name) {
            next = with(next, "default_preset", JsonPrimitive(all.keys.sorted().first()))
        }
        if (record.str("active_preset") == name) next = with(next, "active_preset", JsonPrimitive(""))
        return mirrored(next)
    }

    /** [name] as the preset `/moa` uses. Null when it already is, or isn't a preset. */
    fun settingDefault(name: String, record: JsonObject): JsonObject? {
        if (presets(record)[name] == null || defaultPreset(record) == name) return null
        return mirrored(with(with(record, "default_preset", JsonPrimitive(name)), "active_preset", JsonPrimitive(name)))
    }

    fun canRemoveReference(preset: JsonObject?): Boolean = (preset?.arr("reference_models")?.size ?: 0) > 1

    /** The footer under Aggregator, from the preset's `fanout`. */
    fun adviceLine(preset: JsonObject?): String {
        val fanout = (preset?.str("fanout") ?: "user_turn").lowercase()
        val often = when {
            fanout == "per_iteration" -> "at every step"
            fanout.startsWith("every_n:") && (fanout.removePrefix("every_n:").toIntOrNull() ?: 0) >= 2 ->
                "every ${fanout.removePrefix("every_n:").toInt()} steps"
            else -> "once per message"
        }
        return "The aggregator answers and uses the tools. The reference models advise it $often."
    }

    fun slot(provider: String, model: String, enabled: Boolean? = null): JsonObject = JsonObject(
        buildMap {
            put("provider", JsonPrimitive(provider)); put("model", JsonPrimitive(model))
            if (enabled != null) put("enabled", JsonPrimitive(enabled))
        },
    )

    fun references(preset: JsonObject?): List<JsonObject> = preset?.arr("reference_models")?.mapNotNull { it.asObj() } ?: emptyList()

    fun withReferences(preset: JsonObject, refs: List<JsonObject>): JsonObject = with(preset, "reference_models", JsonArray(refs))

    /** `moa` is its own provider and never a slot. */
    fun slotProviders(options: List<ProviderOption>): List<ProviderOption> =
        options.filterNot { it.slug.equals(PROVIDER, ignoreCase = true) }

    /** The Show switch as shown: the catalog's word once it has come, else any preset enabled; never while off locally. */
    fun shown(localOff: Boolean, showPending: Boolean, catalogListsMoa: Boolean?, record: JsonObject): Boolean {
        if (localOff) return false
        return showPending || (catalogListsMoa ?: anyEnabled(record))
    }
}

// ---- The wire ------------------------------------------------------------------------------------------------------

private class MoaApi(private val conn: GatewayConnection, private val profile: String?) {
    private val scoped: List<Pair<String, String>> get() = profile?.let { listOf("profile" to it) } ?: emptyList()

    suspend fun record(): JsonObject = conn.http.json("GET", "/api/model/moa", scoped).asObj() ?: throw SettingsRefused()

    /** The whole record; a PUT answer holding `presets` replaces the local one. */
    suspend fun save(record: JsonObject): JsonObject {
        val answer = conn.http.json("PUT", "/api/model/moa", scoped, record).asObj()
        if (answer?.bool("ok") == false) throw SettingsRefused()
        return if (answer?.obj("presets") != null) answer else record
    }

    suspend fun options(): List<ProviderOption> =
        ProviderOption.list(conn.http.json("GET", "/api/model/options", listOf("explicit_only" to "1") + scoped))
}

private enum class Slot { Reference, Aggregator }

private sealed class Picking {
    data class Change(val slot: Slot, val index: Int) : Picking()
    data object AddReference : Picking()
}

// ---- The page ------------------------------------------------------------------------------------------------------

/** Models › Mixture of Agents for [profile] ("default" or blank is the gateway's own bot; others add `?profile=`). */
@Composable
fun MixtureOfAgentsPage(model: AppModel, profile: String, onBack: () -> Unit, scopePicker: @Composable () -> Unit = {}) {
    val conn = model.connection
    if (conn == null) {
        SettingsPage("Mixture of Agents", onBack) { item { FailureCard("Couldn’t Load Mixture of Agents. Not connected.", onRetry = null) } }
        return
    }
    val query = scopeQuery(profile)
    val api = remember(conn, query) { MoaApi(conn, query) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = conn.http.account.displayHost
    val accountKey = conn.http.account.key
    val roster by model.roster.collectAsState()
    val botName = roster.bots.firstOrNull { it.profile == profile }?.displayName?.takeIf { it.isNotBlank() }
    val prefs = remember { context.getSharedPreferences("hq.settings.moa", Context.MODE_PRIVATE) }
    val offKey = "off.$accountKey"

    var record by remember(api) { mutableStateOf<JsonObject?>(null) }
    var catalog by remember(api) { mutableStateOf<List<ProviderOption>?>(null) }
    var loadError by remember(api) { mutableStateOf<String?>(null) }
    var reload by remember(api) { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<Pair<String, JsonObject>?>(null) }
    var localOff by remember { mutableStateOf(prefs.getBoolean(offKey, false)) }
    var showPending by remember { mutableStateOf(false) }
    var shownName by remember(api) { mutableStateOf<String?>(null) }

    var picking by remember { mutableStateOf<Picking?>(null) }
    var presetPicker by remember { mutableStateOf(false) }
    var newPreset by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var refMenu by remember { mutableStateOf<Int?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api, reload) {
        try {
            // Both arrive before anything shows, so the switch never flips.
            val r = api.record()
            val c = runCatching { api.options() }.getOrNull()
            record = r; catalog = c; loadError = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (record == null) loadError = SettingsApi.errorText(e)
        }
    }

    fun reloadCatalog() { scope.launch { runCatching { api.options() }.getOrNull()?.let { catalog = it } } }

    /** Saves a complete record; an incomplete one stays local (the app never sends one). */
    fun commit(next: JsonObject, deleted: String? = null) {
        record = next
        if (!MixtureRecord.complete(next)) return
        saving = true
        scope.launch {
            try {
                val answer = api.save(next)
                record = answer
                if (deleted != null && MixtureRecord.presets(answer).containsKey(deleted)) {
                    notice = "Hermes on $host kept that preset. Update Hermes there, then delete it again."
                }
                saveError = null
                showPending = false
                reloadCatalog()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                saveError = SettingsApi.errorText(e) to next
            } finally { saving = false }
        }
    }

    if (picking != null) {
        BackHandler { picking = null }
    }
    val rec = record
    val current = picking
    if (current != null && rec != null) {
        val name = shownName?.takeIf { it in MixtureRecord.presetNames(rec) } ?: MixtureRecord.defaultPreset(rec)
        val preset = MixtureRecord.presets(rec)[name]
        SlotChooser(
            title = if (current is Picking.Change && current.slot == Slot.Aggregator) "Aggregator" else "Model",
            note = SettingsWords.appliesOnly(botName),
            providers = MixtureRecord.slotProviders(catalog ?: emptyList()),
            selected = when (current) {
                is Picking.Change -> (if (current.slot == Slot.Aggregator) preset?.obj("aggregator") else MixtureRecord.references(preset).getOrNull(current.index))
                    ?.let { ModelChoice(it.str("provider") ?: "", it.str("model") ?: "") }
                Picking.AddReference -> null
            },
            onBack = { picking = null },
            onPick = { choice ->
                if (preset != null) {
                    val next = when (current) {
                        Picking.AddReference -> MixtureRecord.withReferences(
                            preset, MixtureRecord.references(preset) + MixtureRecord.slot(choice.provider, choice.model),
                        )
                        is Picking.Change -> if (current.slot == Slot.Aggregator) {
                            JsonObject(preset + ("aggregator" to MixtureRecord.slot(choice.provider, choice.model)))
                        } else {
                            val refs = MixtureRecord.references(preset).toMutableList()
                            val old = refs.getOrNull(current.index)
                            if (old != null) {
                                val enabled = old.bool("enabled")
                                refs[current.index] = MixtureRecord.slot(choice.provider, choice.model, enabled)
                            }
                            MixtureRecord.withReferences(preset, refs)
                        }
                    }
                    commit(MixtureRecord.replacing(name, next, rec))
                }
                picking = null
            },
        )
        return
    }

    SettingsPage("Mixture of Agents", onBack) {
        item(key = "scope") { scopePicker() }
        val r = record
        when {
            r == null && loadError != null -> item { FailureCard("Couldn’t Load Mixture of Agents. $loadError", onRetry = { loadError = null; reload++ }) }
            r == null -> item { LoadingRow() }
            else -> {
                val names = MixtureRecord.presetNames(r)
                val defaultName = MixtureRecord.defaultPreset(r)
                val name = shownName?.takeIf { it in names } ?: defaultName
                val preset = MixtureRecord.presets(r)[name]
                val listsMoa = catalog?.any { it.slug.equals(MixtureRecord.PROVIDER, ignoreCase = true) }
                val on = MixtureRecord.shown(localOff, showPending, listsMoa, r)
                val applies = SettingsWords.appliesOnly(botName)
                val providerName = { slug: String -> catalog?.firstOrNull { it.slug.equals(slug, ignoreCase = true) }?.name ?: ConfigRenderer.pretty(slug) }

                group("show", footer = if (on) "To use it, pick Mixture of Agents in a chat’s model menu, or send /moa with a message. $applies" else "Off, it is in no model menu. $applies") {
                    SwitchRow("Show in Model Menus", on, enabled = !saving) { turnOn ->
                        if (!turnOn) {
                            localOff = true; showPending = false
                            prefs.edit().putBoolean(offKey, true).apply()
                        } else {
                            localOff = false
                            prefs.edit().remove(offKey).apply()
                            val enabling = MixtureRecord.enabling(r)
                            if (enabling != null) { showPending = true; commit(enabling) }
                            else if (listsMoa == false) { showPending = true; commit(r) }
                        }
                    }
                }
                if (names.isNotEmpty() && preset != null) {
                    group("preset", footer = if (names.size > 1) (if (name == defaultName) "/moa uses this preset." else "/moa uses ${ConfigRenderer.pretty(defaultName)}.") else null) {
                        NavRow("Preset", ConfigRenderer.pretty(name), enabled = on) { presetPicker = true }
                        ActionRow("New Preset…", enabled = on && !saving) { newPreset = true }
                        if (name != defaultName) ActionRow("Make Default", enabled = on && !saving) {
                            MixtureRecord.settingDefault(name, r)?.let { commit(it) }
                        }
                        if (names.size > 1) ActionRow("Delete Preset", destructive = true, enabled = on && !saving) { confirmDelete = true }
                    }
                    val refs = MixtureRecord.references(preset)
                    group("refs", header = "Reference Models") {
                        refs.forEachIndexed { i, slot ->
                            val value = providerName(slot.str("provider") ?: "") + " · " + (slot.str("model") ?: "") +
                                if (slot.bool("enabled") == false) " · Off" else ""
                            NavRow("Model ${i + 1}", value, enabled = on) { refMenu = i }
                        }
                        ActionRow("Add Model…", enabled = on && !saving) { picking = Picking.AddReference }
                    }
                    val agg = preset.obj("aggregator")
                    group("agg", footer = if (saving) "Saving…" else MixtureRecord.adviceLine(preset)) {
                        NavRow("Aggregator", agg?.let { providerName(it.str("provider") ?: "") + " · " + (it.str("model") ?: "") } ?: "Not Set", enabled = on) {
                            picking = Picking.Change(Slot.Aggregator, 0)
                        }
                    }
                }
            }
        }
    }

    val r = record
    if (r != null) {
        val names = MixtureRecord.presetNames(r)
        val name = shownName?.takeIf { it in names } ?: MixtureRecord.defaultPreset(r)
        if (presetPicker) {
            ChoiceDialog(
                "Preset", names.map { it to ConfigRenderer.pretty(it) }, name,
                onPick = { shownName = it; presetPicker = false }, onDismiss = { presetPicker = false },
            )
        }
        if (newPreset) {
            TextEditDialog(
                title = "New Preset", initial = "", help = "It starts with ${ConfigRenderer.pretty(name)}’s models.",
                placeholder = "Name", saveLabel = "Add",
                validate = { typed ->
                    when {
                        typed.isBlank() -> ""
                        typed.length > 40 -> "Use 40 characters or fewer."
                        else -> MixtureRecord.nameProblem(typed, r)
                    }
                },
                onSave = { typed ->
                    newPreset = false
                    MixtureRecord.adding(typed, name, r)?.let { (next, added) -> shownName = added; commit(next) }
                },
                onDismiss = { newPreset = false },
            )
        }
        if (confirmDelete) {
            ConfirmDialog(
                "Delete ${ConfigRenderer.pretty(name)}?", "A chat set to this preset will need another model.", "Delete", destructive = true,
                onConfirm = {
                    confirmDelete = false
                    MixtureRecord.deleting(name, r)?.let { next -> shownName = null; commit(next, deleted = name) }
                },
                onDismiss = { confirmDelete = false },
            )
        }
        refMenu?.let { i ->
            val preset = MixtureRecord.presets(r)[name]
            val refs = MixtureRecord.references(preset)
            val slot = refs.getOrNull(i)
            if (slot == null || preset == null) refMenu = null else {
                val options = buildList {
                    add("change" to "Change Model…")
                    add("toggle" to if (slot.bool("enabled") == false) "Turn On" else "Turn Off")
                    if (MixtureRecord.canRemoveReference(preset)) add("remove" to "Remove")
                }
                ChoiceDialog(
                    "Model ${i + 1}", options, null,
                    onPick = { choice ->
                        refMenu = null
                        when (choice) {
                            "change" -> picking = Picking.Change(Slot.Reference, i)
                            "toggle" -> {
                                val list = refs.toMutableList()
                                list[i] = JsonObject(slot + ("enabled" to JsonPrimitive(slot.bool("enabled") == false)))
                                commit(MixtureRecord.replacing(name, MixtureRecord.withReferences(preset, list), r))
                            }
                            "remove" -> {
                                val list = refs.toMutableList().also { it.removeAt(i) }
                                commit(MixtureRecord.replacing(name, MixtureRecord.withReferences(preset, list), r))
                            }
                        }
                    },
                    onDismiss = { refMenu = null },
                )
            }
        }
    }
    saveError?.let { (message, unsaved) ->
        FailureAlert(
            "Couldn’t Save Your Change", message,
            onRetry = { saveError = null; commit(unsaved) },
            onDismiss = { saveError = null; reload++ },
        )
    }
    notice?.let { text ->
        FailureAlert("Couldn’t Delete the Preset", text, onRetry = null, onDismiss = { notice = null })
    }
}

/** A provider → model picker for one slot. Nothing is saved here; the choice goes back to the page. */
@Composable
private fun SlotChooser(
    title: String,
    note: String,
    providers: List<ProviderOption>,
    selected: ModelChoice?,
    onBack: () -> Unit,
    onPick: (ModelChoice) -> Unit,
) {
    SettingsPage(title, onBack) {
        item(key = "note") { SectionFooter(note) }
        val ready = ModelCatalog.ordered(providers).filter { it.isReady }
        if (ready.isEmpty()) item(key = "none") { SectionFooter("No providers are set up on your gateway yet.") }
        ready.forEach { p ->
            val models = ModelCatalog.models(p, selected)
            group("p-${p.slug}", header = p.name) {
                models.forEach { m ->
                    val on = selected?.let { it.model == m && it.provider.equals(p.slug, ignoreCase = true) } == true
                    RadioRow(m, selected = on) { onPick(ModelChoice(p.slug, m)) }
                }
                if (models.isEmpty()) Box { SectionFooter("This provider lists no models.") }
            }
        }
    }
}
