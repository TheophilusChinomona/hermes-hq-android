package net.sitekings.hermeshq.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.ui.SkinCatalog

/** [density] How much a list fits on a screen (upstream `ListDensity`): Standard rows, or Compact ones. */
enum class ListDensity(val raw: String, val label: String) {
    STANDARD("standard", "Standard"), COMPACT("compact", "Compact");

    /** A length at this density (upstream `Density.ios(standard, compact)`). */
    fun pick(standard: Float, compact: Float): Float = if (this == COMPACT) compact else standard

    companion object {
        fun from(raw: String?): ListDensity = entries.firstOrNull { it.raw == raw } ?: STANDARD
    }
}

/** [chats-under] How the line beside each bot's chats looks on the Bots page (upstream `BotChatsStyle`). */
enum class BotChatsStyle(val raw: String, val title: String) {
    BRANCH("branch", "Curved Elbows"), ARROWS("arrows", "Swept Arrows"), SPLINES("splines", "Spline Fan"),
    QUILL("quill", "Tapered Quill"), DOTS("dots", "Metro Track"), RAIL("rail", "Soft Rail"), LINE("line", "Line"),
    DIVIDERS("dividers", "Dividers"), NONE("none", "No Line");

    /** The line ends at the last row's mark instead of short of its foot. */
    val marksRows: Boolean get() = this in setOf(BRANCH, ARROWS, SPLINES, QUILL, DOTS, RAIL)

    companion object {
        fun from(raw: String?): BotChatsStyle = entries.firstOrNull { it.raw == raw } ?: BRANCH
    }
}

/**
 * Settings › Appearance's look settings kept on this phone (upstream `ThemeStore` keys `hqn.theme.*`, `hqn.workingRing`,
 * `hq.bots.chatsUnder.style`): Theme (skin), UI Scale, Density, Chats Under Bots' line and Working Ring. They share
 * [AppPrefs]' file, so Backup & Reset › Reset App Settings clears them too ([AppPrefs.resetAll] calls [reload]).
 */
class AppearancePrefs private constructor(private val prefs: SharedPreferences) {
    private val _skin = MutableStateFlow(SkinCatalog.resolved(prefs.getString(KEY_SKIN, null)).id)
    /** The picked skin's id (Nous by default). */
    val skin: StateFlow<String> = _skin
    fun setSkin(id: String) {
        val clean = SkinCatalog.resolved(id).id
        _skin.value = clean
        prefs.edit().apply { if (clean == SkinCatalog.DEFAULT_ID) remove(KEY_SKIN) else putString(KEY_SKIN, clean) }.apply()
    }

    private val _uiScale = MutableStateFlow(cleanScale(prefs.getInt(KEY_UI_SCALE, 100)))
    /** UI Scale, percent (one of [UI_SCALES]): the whole app's size, text and rows alike, on top of the system's. */
    val uiScale: StateFlow<Int> = _uiScale
    fun setUiScale(percent: Int) {
        val clean = cleanScale(percent)
        _uiScale.value = clean
        prefs.edit().apply { if (clean == 100) remove(KEY_UI_SCALE) else putInt(KEY_UI_SCALE, clean) }.apply()
    }

    private val _density = MutableStateFlow(ListDensity.from(prefs.getString(KEY_DENSITY, null)))
    /** Bots & Sessions › Density: the Bots and Sessions lists' rows. */
    val density: StateFlow<ListDensity> = _density
    fun setDensity(d: ListDensity) {
        _density.value = d
        prefs.edit().apply { if (d == ListDensity.STANDARD) remove(KEY_DENSITY) else putString(KEY_DENSITY, d.raw) }.apply()
    }

    private val _chatsUnderStyle = MutableStateFlow(BotChatsStyle.from(prefs.getString(KEY_CHATS_UNDER_STYLE, null)))
    /** Bots & Sessions › Chats Under Bots: the line beside each bot's chats. */
    val chatsUnderStyle: StateFlow<BotChatsStyle> = _chatsUnderStyle
    fun setChatsUnderStyle(s: BotChatsStyle) {
        _chatsUnderStyle.value = s
        prefs.edit().putString(KEY_CHATS_UNDER_STYLE, s.raw).apply()
    }

    private val _workingRing = MutableStateFlow(prefs.getBoolean(KEY_WORKING_RING, false))
    /**
     * Bots & Sessions › Working Ring ([ring-off-default]: off unless turned on). On, a working bot's row, its pinned
     * face and a working chat's row wear the travelling ring; off, the "Working…" words still say it is busy.
     */
    val workingRing: StateFlow<Boolean> = _workingRing
    fun setWorkingRing(on: Boolean) {
        _workingRing.value = on
        prefs.edit().putBoolean(KEY_WORKING_RING, on).apply()
    }

    /**
     * Reset Appearance… (upstream `Theme.resetAppearance`): the theme, UI Scale, density and the Working Ring back to
     * their defaults. Light or Dark and Chat Text Size are [AppPrefs]'; the caller resets those. Chats Under Bots' line
     * stays (upstream keeps it under its own key).
     */
    fun resetAppearance() {
        setSkin(SkinCatalog.DEFAULT_ID)
        setUiScale(100)
        setDensity(ListDensity.STANDARD)
        setWorkingRing(false)
    }

    /** Reads the stored values again (after Reset App Settings cleared the file). */
    fun reload() {
        _skin.value = SkinCatalog.resolved(prefs.getString(KEY_SKIN, null)).id
        _uiScale.value = cleanScale(prefs.getInt(KEY_UI_SCALE, 100))
        _density.value = ListDensity.from(prefs.getString(KEY_DENSITY, null))
        _chatsUnderStyle.value = BotChatsStyle.from(prefs.getString(KEY_CHATS_UNDER_STYLE, null))
        _workingRing.value = prefs.getBoolean(KEY_WORKING_RING, false)
    }

    companion object {
        private const val FILE = "hq_app_prefs"
        const val KEY_SKIN = "hq.theme.skin"
        const val KEY_UI_SCALE = "hq.theme.uiScale"
        const val KEY_DENSITY = "hq.theme.density"
        const val KEY_CHATS_UNDER_STYLE = "hq.bots.chatsUnder.style"
        const val KEY_WORKING_RING = "hq.workingRing"

        /** UI Scale's presets (upstream `ThemeState.scalePresets`). */
        val UI_SCALES = listOf(90, 100, 110, 125, 150)

        /** A stored percent as the nearest preset. */
        fun cleanScale(percent: Int): Int = UI_SCALES.minBy { kotlin.math.abs(it - percent) }

        @Volatile private var instance: AppearancePrefs? = null

        /** The instance if one was made (Reset App Settings reloads it). */
        internal val existing: AppearancePrefs? get() = instance

        fun get(context: Context): AppearancePrefs = instance ?: synchronized(this) {
            instance ?: AppearancePrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
