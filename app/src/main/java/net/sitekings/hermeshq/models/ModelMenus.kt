package net.sitekings.hermeshq.models

import net.sitekings.hermeshq.chat.ModelNames
import net.sitekings.hermeshq.settings.ProviderOption

/**
 * Which starred and recent models the menus offer, and in what order (upstream `ModelMenuContext.input`,
 * `ModelSheetModel`, `ModelPanelModel.build` and `ComposerPlusMenu.favoriteSectionMenu`). Pure: the screens pass the
 * account's stores and the chat's catalog in.
 */
object ModelMenus {
    /** The title menu lists this many favourites inline; the rest go under More Favorites. */
    const val TITLE_INLINE = 6
    /** The model card's Switch Model lists every favourite, then this many recents. */
    const val PANEL_RECENTS = 5

    data class Section(val provider: String, val title: String, val models: List<ModelEntry>) {
        val isFavorites: Boolean get() = provider.isEmpty()
    }

    data class TitleFavorites(val shown: List<ModelEntry>, val overflow: List<ModelEntry>)

    /** A catalog's models as the menus show them (ready providers, in the gateway's order). */
    fun choices(providers: List<ProviderOption>): List<ModelEntry> =
        providers.filter { it.isReady }.flatMap { p -> p.models.map { ModelEntry(it, ModelNames.displayName(it), p.slug, p.name) } }

    /** The catalog's rows for the starred keys, in starred order: exact `provider::model` first, then the provider's case ignored. */
    fun favoriteRows(models: List<ModelEntry>, keys: List<String>): List<ModelEntry> {
        val byKey = LinkedHashMap<String, ModelEntry>()
        val byLower = LinkedHashMap<String, ModelEntry>()
        for (m in models) { byKey.putIfAbsent(m.key, m); byLower.putIfAbsent(ModelPrefs.lowercasedKey(m.key), m) }
        val seen = HashSet<String>()
        return keys.mapNotNull { k -> (byKey[k] ?: byLower[ModelPrefs.lowercasedKey(k)])?.takeIf { seen.add(it.key) } }
    }

    /** Favourites before a catalog is read: each `provider::model` key described from the key alone. */
    fun favoritesFromKeys(keys: List<String>): List<ModelEntry> = keys.mapNotNull { k ->
        DesktopModelVisibility.split(k)?.let { (provider, model) -> ModelEntry(model, ModelNames.displayName(model), provider) }
    }

    /**
     * [stale-stars] The starred models the menus list: the catalog's rows for them; with no catalog read for this bot in
     * this app run, each star read from its key, but none the bot's last catalog didn't list and none from a provider it
     * didn't list. With Favorites Wait for Models on, none until the catalog answers.
     */
    fun favorites(keys: List<String>, catalog: List<ModelEntry>?, knownProviders: Set<String>?, missing: Set<String>, waitForCatalog: Boolean): List<ModelEntry> {
        if (catalog == null && (waitForCatalog || knownProviders == null)) return emptyList()
        val rows = catalog?.let { favoriteRows(it, keys) } ?: favoritesFromKeys(keys).filter { it.key !in missing }
        return knownProviders?.let { known -> rows.filter { it.provider in known } } ?: rows
    }

    /** The recents the catalog still lists (none before it is read), each matched by id and provider (case ignored). */
    fun recents(recents: List<ModelEntry>, catalog: List<ModelEntry>?): List<ModelEntry> {
        catalog ?: return emptyList()
        return recents.mapNotNull { r ->
            catalog.firstOrNull { it.id == r.id && it.provider == r.provider }
                ?: catalog.firstOrNull { it.id == r.id && it.provider.equals(r.provider, ignoreCase = true) }
        }
    }

    /** The title menu's Favorite Models: [TITLE_INLINE] inline, the chat's model swapped in when it would overflow. */
    fun titleFavorites(favorites: List<ModelEntry>, isCurrent: (ModelEntry) -> Boolean, limit: Int = TITLE_INLINE): TitleFavorites {
        val n = limit.coerceAtLeast(1)
        val shown = favorites.take(n).toMutableList()
        val overflow = favorites.drop(n).toMutableList()
        val active = overflow.indexOfFirst(isCurrent)
        if (active >= 0 && shown.isNotEmpty()) {
            val a = overflow.removeAt(active)
            val displaced = shown.removeAt(shown.lastIndex)
            shown += a
            overflow.add(0, displaced)
        }
        return TitleFavorites(shown, overflow)
    }

    /** The model card's Switch Model: every favourite, then up to [PANEL_RECENTS] recents that aren't favourites or the chat's own. */
    fun panel(favorites: List<ModelEntry>, recents: List<ModelEntry>, current: Pair<String, String>?): Pair<List<ModelEntry>, List<ModelEntry>> {
        val seen = HashSet<String>()
        val favs = favorites.filter { seen.add(it.key) }
        val rec = recents.filter { r -> current == null || !(r.id == current.second && r.provider == current.first) }
            .filter { seen.add(it.key) }.take(PANEL_RECENTS)
        return favs to rec
    }

    /**
     * All Models' sections (`ModelSheetModel.sections`): Favorites first (never while searching), then each provider's
     * models matching every word of [query]; a provider with none is left out.
     */
    fun sheetSections(providers: List<ProviderOption>, query: String, favorites: List<ModelEntry>): List<Section> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        val out = ArrayList<Section>()
        if (words.isEmpty() && favorites.isNotEmpty()) out += Section("", "Favorites", favorites)
        for (p in providers.filter { it.isReady }) {
            val models = p.models.filter { m -> "$m ${ModelNames.displayName(m)} ${p.slug} ${p.name}".lowercase().let { t -> words.all { it in t } } }
            if (models.isNotEmpty()) out += Section(p.slug, p.name, models.map { ModelEntry(it, ModelNames.displayName(it), p.slug, p.name) })
        }
        return out
    }

    /** A provider's section shows its heading alone: never while searching, never Favorites. */
    fun isFolded(section: Section, query: String, folded: Set<String>): Boolean =
        query.isBlank() && !section.isFavorites && section.provider in folded

    /**
     * [ghost-stars] What a catalog read leaves for the next chat's menus, drawn before its own read answers: the
     * providers it listed and the stars it didn't. Uses the catalog as the gateway sent it.
     */
    fun noteCatalog(prefs: ModelPrefs, profile: String, raw: List<ProviderOption>) {
        prefs.setKnownProviders(raw.filter { it.models.isNotEmpty() }.map { it.slug }.toSet(), profile)
        val all = raw.flatMap { p -> p.models.map { ModelEntry(it, it, p.slug, p.name) } }
        val resolved = favoriteRows(all, prefs.favorites).map { ModelPrefs.lowercasedKey(it.key) }.toSet()
        prefs.setMissingStars(prefs.favorites.filter { ModelPrefs.lowercasedKey(it) !in resolved }.toSet(), profile)
    }
}
