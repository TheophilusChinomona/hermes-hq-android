package net.sitekings.hermeshq.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/**
 * One palette of a skin (upstream `SkinSeeds`, HermesKit/Theme/SkinSeeds.generated.swift): the slots the phone paints
 * with, as ARGB. [brand] is the desktop's `midground ?? ring`, the accent.
 */
data class SkinPalette(
    val background: Long, val foreground: Long, val card: Long, val muted: Long, val mutedForeground: Long,
    val brand: Long, val border: Long, val destructive: Long,
) {
    /** What the desktop paints for this palette whatever mode was asked (`rendersDark`). */
    val rendersDark: Boolean get() = Color(background).luminance() <= 0.2159f
}

/**
 * Settings › Appearance › Theme (upstream `SkinCatalog`, Skin.swift): the bundled skins in the picker's order, each a
 * light palette and an optional dark one. A skin with one palette draws the same in Light and Dark.
 */
data class Skin(
    val id: String, val label: String, val description: String, val light: SkinPalette, val dark: SkinPalette?,
    /** The skin's own typeface: [MONOSPACED] for Cyberpunk, or null for the app's font (upstream `Skin.sansFamily`). */
    val sansFamily: String? = null,
) {
    /** Whether this skin draws the app's text in the system monospace face, in both looks (upstream `usesMonospacedUI`). */
    val usesMonospacedUI: Boolean get() = sansFamily == MONOSPACED
    val hasOneLook: Boolean get() = dark == null
    /** The card's tag for a one-palette skin ("Dark Only" / "Light Only"), null otherwise. */
    val onlyModeTag: String? get() = if (hasOneLook) (if (light.rendersDark) "Dark Only" else "Light Only") else null
    fun palette(dark: Boolean): SkinPalette = if (dark) this.dark ?: light else light
    /** Whether the page draws dark for a requested mode (a one-palette skin keeps its own). */
    fun drawsDark(wantsDark: Boolean): Boolean = if (hasOneLook) light.rendersDark else wantsDark

    companion object {
        /** Upstream's sentinel family name for the system monospace face. */
        const val MONOSPACED = "SF Mono"
    }
}

object SkinCatalog {
    const val DEFAULT_ID = "nous"

    // GENERATED from upstream SkinSeeds.generated.swift (background, foreground, card, muted, mutedForeground, brand,
    // border, destructive) and Skin.swift's names. Hand edits: "ios" is named for this phone.
    val all: List<Skin> = listOf(
        Skin("nous", "Nous", "Neutral greys with Nous blue", SkinPalette(0xFFFFFFFFL, 0xFF1F2328L, 0xFFF6F8FAL, 0xFFF6F6F6L, 0xFF656D76L, 0xFF0053FDL, 0xFFD0D7DEL, 0xFFCF222EL), SkinPalette(0xFF0D1117L, 0xFFE6EDF3L, 0xFF010409L, 0xFF1A1E24L, 0xFF7D8590L, 0xFF4A84FEL, 0xFF30363DL, 0xFFF85149L)),
        Skin("portal", "Hermes Portal", "Hermes Desktop’s midnight navy and soft white with electric blue", SkinPalette(0xFFF2F2F2L, 0xFF171719L, 0xFFFAFAFAL, 0xFFE8E8E8L, 0xFF62626BL, 0xFF0000F2L, 0xFFD8D8D8L, 0xFFB3293DL), SkinPalette(0xFF07071AL, 0xFFF2F2F2L, 0xFF131325L, 0xFF1C1C20L, 0xFFA1A1ABL, 0xFF8585FFL, 0xFF29292FL, 0xFFF0949EL)),
        Skin("paper", "Paper", "Warm ivory and ink, easy on the eyes", SkinPalette(0xFFF8F9F3L, 0xFF141410L, 0xFFFDFDFAL, 0xFFF2F3EEL, 0xFF4A4A47L, 0xFF22221FL, 0xFFDCDDD3L, 0xFFCF222EL), SkinPalette(0xFF000000L, 0xFFF5F4EEL, 0xFF161615L, 0xFF121211L, 0xFFB7B5ACL, 0xFFEDECE6L, 0xFF2E2E2BL, 0xFFF85149L)),
        Skin("github", "GitHub", "GitHub Light Default and Dark Default", SkinPalette(0xFFFFFFFFL, 0xFF1F2328L, 0xFFF6F8FAL, 0xFFF6F6F6L, 0xFF656D76L, 0xFF196D31L, 0xFFD0D7DEL, 0xFFCF222EL), SkinPalette(0xFF0D1117L, 0xFFE6EDF3L, 0xFF010409L, 0xFF1A1E24L, 0xFF7D8590L, 0xFF4F9E5EL, 0xFF30363DL, 0xFFF85149L)),
        Skin("catppuccin", "Catppuccin", "Soothing pastels — Latte and Mocha", SkinPalette(0xFFEFF1F5L, 0xFF4C4F69L, 0xFFE6E9EFL, 0xFFE8EBEFL, 0xFF4C4F69L, 0xFF6D2EBFL, 0xFFACB0BEL, 0xFFD20F39L), SkinPalette(0xFF1E1E2EL, 0xFFCDD6F4L, 0xFF181825L, 0xFF29293AL, 0xFFCDD6F4L, 0xFFCBA6F7L, 0xFF585B70L, 0xFFF38BA8L)),
        Skin("everforest", "Everforest", "Warm, low-contrast forest greens", SkinPalette(0xFFFDF6E3L, 0xFF5C6A72L, 0xFFFDF6E3L, 0xFFF7F0DEL, 0xFF939F91L, 0xFF586B35L, 0xFFFDF6E3L, 0xFFF1706FL), SkinPalette(0xFF2D353BL, 0xFFD3C6AAL, 0xFF2D353BL, 0xFF373E42L, 0xFF859289L, 0xFFA7C080L, 0xFF2D353BL, 0xFFDA6362L)),
        Skin("solarized", "Solarized", "Fixed-contrast light and dark", SkinPalette(0xFFFDF6E3L, 0xFF1F1F1FL, 0xFFD3CBB7L, 0xFFF4EDDBL, 0xFF9CA8A6L, 0xFF675E34L, 0xFFDDD6C1L, 0xFFE25563L), SkinPalette(0xFF002B36L, 0xFF839496L, 0xFF002B36L, 0xFF08313CL, 0xFF586E75L, 0xFF6EA1C4L, 0xFF234751L, 0xFFE35957L)),
        Skin("rose-pine", "Rosé Pine", "Muted pine, rosé and iris — Dawn and Main", SkinPalette(0xFFFAF4EDL, 0xFF464261L, 0xFFFFFAF3L, 0xFFF4EDE8L, 0xFF797593L, 0xFF907AA9L, 0xFFCECACDL, 0xFFB4637AL), SkinPalette(0xFF191724L, 0xFFE0DEF4L, 0xFF1F1D2EL, 0xFF21202EL, 0xFF908CAAL, 0xFFC4A7E7L, 0xFF524F67L, 0xFFEB6F92L)),
        Skin("nous-alt", "Nous Alt", "Glass neutrals, cream on mission-blue", SkinPalette(0xFFF8FAFFL, 0xFF17171AL, 0xFFFFFFFFL, 0xFFF2F6FFL, 0xFF666678L, 0xFF0053FDL, 0x380053FDL, 0xFFC72E4DL), SkinPalette(0xFF0D2F86L, 0xFFFFE6CBL, 0xFF12378FL, 0xFF183F9AL, 0xFFB5C7F3L, 0xFF0053FDL, 0xFF3158ADL, 0xFFC0473AL)),
        Skin("codex", "Codex", "Clean white and deep graphite with crisp Codex blue", SkinPalette(0xFFFFFFFFL, 0xFF0D0D0DL, 0xFFF7F7F8L, 0xFFF3F3F5L, 0xFF636369L, 0xFF0169CCL, 0xFFE2E2E6L, 0xFFE02E2AL), SkinPalette(0xFF111111L, 0xFFFCFCFCL, 0xFF191919L, 0xFF1E1E20L, 0xFF8E8E93L, 0xFF0169CCL, 0xFF2E2E32L, 0xFFE02E2AL)),
        Skin("notion", "Notion", "Warm editorial ink in light and calm charcoal in dark", SkinPalette(0xFFFFFFFFL, 0xFF37352FL, 0xFFF7F6F3L, 0xFFF1F0ECL, 0xFF787774L, 0xFF3183D8L, 0xFFE3E2DFL, 0xFFA31515L), SkinPalette(0xFF191919L, 0xFFD9D9D8L, 0xFF202020L, 0xFF262626L, 0xFF9B9A97L, 0xFF3183D8L, 0xFF333333L, 0xFFFA423EL)),
        Skin("vercel", "Vercel", "Pure white and true OLED black with electric blue", SkinPalette(0xFFFFFFFFL, 0xFF171717L, 0xFFF4F4F5L, 0xFFF5F5F5L, 0xFF666666L, 0xFF006AFFL, 0xFFEAEAEAL, 0xFFEB001DL), SkinPalette(0xFF000000L, 0xFFEDEDEDL, 0xFF141414L, 0xFF161616L, 0xFF888888L, 0xFF006EFEL, 0xFF262626L, 0xFFF13342L)),
        Skin("night-owl", "Night Owl", "Light Owl paper by day, deep midnight navy by night", SkinPalette(0xFFFBFBFBL, 0xFF403F53L, 0xFFF4F5F7L, 0xFFF0F0F0L, 0xFF5F6B80L, 0xFF436FCBL, 0xFFD9D9D9L, 0xFFDE3D3BL), SkinPalette(0xFF011627L, 0xFFD6DEEBL, 0xFF0B253AL, 0xFF0D2940L, 0xFF7E97ACL, 0xFF82AAFFL, 0xFF1D3B53L, 0xFFEF5350L)),
        Skin("midnight", "Midnight", "Deep blue-violet with cool accents", SkinPalette(0xFF08081CL, 0xFFDDD6FFL, 0xFF0D0D28L, 0xFF13133AL, 0xFF7C7AB0L, 0xFF8B80E8L, 0xFF1E1E52L, 0xFFB03060L), null),
        Skin("ember", "Ember", "Warm crimson and bronze — forge vibes", SkinPalette(0xFF160800L, 0xFFFFD8B0L, 0xFF1E0E04L, 0xFF2A1408L, 0xFFAA7A56L, 0xFFD97316L, 0xFF3A1C08L, 0xFFC43010L), null),
        Skin("mono", "Mono", "Clean grayscale — minimal and focused", SkinPalette(0xFF0E0E0EL, 0xFFEAEAEAL, 0xFF141414L, 0xFF1E1E1EL, 0xFF808080L, 0xFF9A9A9AL, 0xFF2A2A2AL, 0xFFA84040L), null),
        Skin("slate", "Slate", "Cool slate blue — focused developer theme", SkinPalette(0xFF0D1117L, 0xFFC9D1D9L, 0xFF161B22L, 0xFF21262DL, 0xFF8B949EL, 0xFF58A6FFL, 0xFF30363DL, 0xFFCF4848L), null),
        Skin("cyberpunk", "Cyberpunk", "Neon green on black — matrix terminal", SkinPalette(0xFF000A00L, 0xFF00FF41L, 0xFF001200L, 0xFF001A00L, 0xFF1A8A30L, 0xFF00FF41L, 0xFF003000L, 0xFFFF003CL), null, Skin.MONOSPACED),
        Skin("lobster", "Lobster", "Deep slate navy with crisp zinc text and coral red", SkinPalette(0xFF111827L, 0xFFE4E4E7L, 0xFF1A2336L, 0xFF1F293DL, 0xFF94A3B8L, 0xFFFF5C5CL, 0xFF2D3B55L, 0xFFFF5C5CL), null),
        Skin("factory-dark", "Haze", "Soft white and charcoal with lavender accents", SkinPalette(0xFFF8F7FBL, 0xFF25232EL, 0xFFFFFFFFL, 0xFFEFEDF5L, 0xFF635F70L, 0xFF6046B3L, 0xFFD8D5E2L, 0xFFB02F4CL), SkinPalette(0xFF1A191FL, 0xFFF0EFF4L, 0xFF27262EL, 0xFF222128L, 0xFFA4A1B2L, 0xFFA99AF5L, 0xFF393740L, 0xFFF18393L)),
        Skin("ios", "System Colors", "System colors, true black in dark, system blue", SkinPalette(0xFFFFFFFFL, 0xFF000000L, 0xFFF2F2F7L, 0xFFF2F2F7L, 0xFF8A8A8EL, 0xFF007AFFL, 0xFFC6C6C8L, 0xFFFF3B30L), SkinPalette(0xFF000000L, 0xFFFFFFFFL, 0xFF1C1C1EL, 0xFF1C1C1EL, 0xFF8D8D93L, 0xFF0A84FFL, 0xFF38383AL, 0xFFFF453AL)),
    )

    /** A stored id that is not in the catalog (retired, corrupt) draws as the default. */
    fun resolved(id: String?): Skin = all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }

    /**
     * The Material scheme a skin paints (the general rules, not upstream's per-skin iOS looks): the page and its
     * surfaces from the palette, the accent as primary. Nous keeps HQ's own hand-tuned scheme ([nous]).
     */
    fun scheme(skin: Skin, dark: Boolean, nous: ColorScheme): ColorScheme {
        if (skin.id == DEFAULT_ID) return nous
        val p = skin.palette(dark)
        val bg = Color(p.background)
        val fg = Color(p.foreground)
        val card = Color(p.card)
        val muted = Color(p.muted)
        val brand = Color(p.brand)
        val onBrand = if (brand.luminance() > 0.5f) Color.Black else Color.White
        val raised = fg.copy(alpha = if (dark) 0.08f else 0.04f).compositeOver(bg)
        val raised2 = fg.copy(alpha = if (dark) 0.12f else 0.07f).compositeOver(bg)
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = brand, onPrimary = onBrand,
            primaryContainer = brand.copy(alpha = 0.18f).compositeOver(bg), onPrimaryContainer = brand,
            secondary = brand, onSecondary = onBrand,
            secondaryContainer = muted, onSecondaryContainer = fg,
            background = bg, onBackground = fg, surface = bg, onSurface = fg,
            surfaceVariant = card, onSurfaceVariant = Color(p.mutedForeground),
            surfaceContainerLowest = bg, surfaceContainerLow = card, surfaceContainer = muted,
            surfaceContainerHigh = raised, surfaceContainerHighest = raised2,
            outline = Color(p.border), outlineVariant = Color(p.border).copy(alpha = 0.6f),
            error = Color(p.destructive), onError = Color.White,
        )
    }
}
