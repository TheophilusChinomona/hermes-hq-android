package net.sitekings.hermeshq.widgets

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.more.Tiles

/**
 * [tile-widgets] Where a widget's tap takes the app (upstream App/Widgets/WidgetRouter.swift): `widget/tile` opens
 * Tiles and that tile over it (one since unpinned, or another account's: Tiles alone), `widget/tiles` opens Tiles,
 * `widget/open` the app as it was. Signed out there are no tabs: the link is dropped (it lapses after [LIFETIME_MS]).
 */
object TileWidgetRoute {
    const val LIFETIME_MS = 120_000L

    data class Pending(val link: WidgetLink, val at: Long)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending

    /** A `hermes://widget/…` link: true when it is ours (handled, or one this build doesn't read: nothing more). */
    fun take(raw: String?, now: Long = System.currentTimeMillis()): Boolean {
        val uri = runCatching { android.net.Uri.parse(raw ?: return false) }.getOrNull() ?: return false
        if (!uri.scheme.equals(WidgetLink.SCHEME, ignoreCase = true) || !uri.host.equals("widget", ignoreCase = true)) return false
        when (val link = WidgetLink.parse(raw)) {
            null, WidgetLink.Open -> Unit
            else -> _pending.value = Pending(link, now)
        }
        return true
    }

    /** Tiles should show now: a fresh link for Tiles or a tile. */
    fun showTiles(p: Pending?, now: Long = System.currentTimeMillis()): Boolean = p != null && now - p.at < LIFETIME_MS

    /** Tiles alone was asked for: done once it shows. */
    fun shown() { if (_pending.value?.link !is WidgetLink.Tile) _pending.value = null }

    /**
     * The pin a fresh `widget/tile` link opens on this account's Tiles (null: none, and the link is spent). [account]:
     * the signed-in account's key, as the index carries it hashed.
     */
    fun pinFor(pins: List<Tiles.Pin>, account: String?, now: Long = System.currentTimeMillis()): Tiles.Pin? {
        val p = _pending.value ?: return null
        val link = p.link as? WidgetLink.Tile
        _pending.value = null
        if (link == null || now - p.at >= LIFETIME_MS || account == null) return null
        if (link.account != TileWidgetIndex.key(account)) return null
        return pins.firstOrNull { TileWidgetIndex.key(it.id) == link.key }
    }

    fun resetForTests() { _pending.value = null }
}
