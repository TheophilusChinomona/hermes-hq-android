package net.sitekings.hermeshq.models

import net.sitekings.hermeshq.settings.ProviderOption

/**
 * The model catalogs read in this app run (upstream `ModelCatalogCache`, memory only), per gateway account and bot
 * profile, as the gateway answered them (before Settings › Providers' choices). The menus read a profile's own; the
 * cross-app sync reads every provider the account's catalogs listed ([rawProviders]).
 */
object ModelCatalogCache {
    private data class Key(val account: String, val profile: String)
    private class Entry(val providers: List<ProviderOption>, val at: Long)

    private val entries = HashMap<Key, Entry>()
    private val listeners = HashMap<String, MutableList<() -> Unit>>()
    private var clock = 0L

    /** A catalog read answered: kept, and the account's listeners told (on the caller's thread). */
    fun store(account: String, profile: String, providers: List<ProviderOption>) {
        synchronized(this) { entries[Key(account, ModelPrefs.normalizeProfile(profile))] = Entry(providers, ++clock) }
        synchronized(listeners) { listeners[account]?.toList() }?.forEach { it() }
    }

    /** [profile]'s last catalog on [account]; null before one was read in this app run. */
    fun cached(account: String, profile: String): List<ProviderOption>? =
        synchronized(this) { entries[Key(account, ModelPrefs.normalizeProfile(profile))]?.providers }

    /** Every provider [account]'s catalogs listed, newest first, each provider once with the union of its models. */
    fun rawProviders(account: String): List<CatalogRow> {
        val sorted = synchronized(this) { entries.filter { it.key.account == account }.values.sortedByDescending { it.at } }
        val order = ArrayList<String>()
        val bySlug = HashMap<String, Pair<String, MutableList<String>>>()
        for (entry in sorted) for (row in entry.providers) {
            val key = VisibilityPrefs.providerKey(row.slug)
            val existing = bySlug[key]
            if (existing != null) {
                row.models.forEach { if (it !in existing.second) existing.second += it }
            } else {
                order += key
                bySlug[key] = row.slug to row.models.toMutableList()
            }
        }
        return order.mapNotNull { k -> bySlug[k]?.let { CatalogRow(it.first, it.second) } }
    }

    fun listen(account: String, onStore: () -> Unit): () -> Unit {
        synchronized(listeners) { listeners.getOrPut(account) { mutableListOf() }.add(onStore) }
        return { synchronized(listeners) { listeners[account]?.remove(onStore) } }
    }

    fun forget(account: String) = synchronized(this) { entries.keys.removeAll { it.account == account } }

    /** Tests: a clean slate. */
    fun clear() = synchronized(this) { entries.clear() }
}
