package net.sitekings.hermeshq.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Chat colours on top of Material 3: Telegram-like bubbles (spec 06), tinted to the system palette. */
@Immutable
data class ChatColors(
    val userBubble: Color,
    val onUserBubble: Color,
    val botBubble: Color,
    val onBotBubble: Color,
    val codeBackground: Color,
    val attention: Color,
    val danger: Color,
    val success: Color,
    val secondaryText: Color,
)

/** Whether HQ is drawing dark (Settings › Appearance may override the system). */
val LocalHQDark = staticCompositionLocalOf { false }

/** True while a skin other than Nous paints the app: tinted words follow its accent instead of Nous blue. */
val LocalHQSkinned = staticCompositionLocalOf { false }

val LocalChatColors = staticCompositionLocalOf {
    ChatColors(Color.Blue, Color.White, Color.LightGray, Color.Black, Color.LightGray, Color(0xFFE8860C), Color.Red, Color(0xFF2E7D32), Color.Gray)
}

/** HQ's own palette (spec 06 §2, "Nous" skin): the same colours as the iOS app, not the wallpaper's. */
private val LightHQ = lightColorScheme(
    primary = Color(0xFF0053FD), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Color(0xFF0040DD),
    secondary = Color(0xFF0053FD), onSecondary = Color.White,
    secondaryContainer = Color(0x1F767680), onSecondaryContainer = Color(0xF01F2328),
    background = Color(0xFFFEFEFE), onBackground = Color(0xF01F2328),
    surface = Color(0xFFFEFEFE), onSurface = Color(0xF01F2328),
    surfaceVariant = Color(0xFFF2F2F7), onSurfaceVariant = Color(0xBD1F2328),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F7F9), surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFEDEDF1), surfaceContainerHighest = Color(0xFFE9E9EB),
    outline = Color(0xFFC6C6C8), outlineVariant = Color(0x4A3C3C43),
    error = Color(0xFFD70015), onError = Color.White,
)
private val DarkHQ = darkColorScheme(
    primary = Color(0xFF4A84FE), onPrimary = Color.White,
    primaryContainer = Color(0xFF1B2F5C), onPrimaryContainer = Color(0xFF0A84FF),
    secondary = Color(0xFF4A84FE), onSecondary = Color.White,
    secondaryContainer = Color(0x3D767680), onSecondaryContainer = Color(0xF0E6EDF3),
    background = Color(0xFF0D1015), onBackground = Color(0xF0E6EDF3),
    surface = Color(0xFF0D1015), onSurface = Color(0xF0E6EDF3),
    surfaceVariant = Color(0xFF1C1C1E), onSurfaceVariant = Color(0xBDE6EDF3),
    surfaceContainerLowest = Color(0xFF0D1015), surfaceContainerLow = Color(0xFF15171C), surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF26282C), surfaceContainerHighest = Color(0xFF2C2C2E),
    outline = Color(0xFF38383A), outlineVariant = Color(0x99545458),
    error = Color(0xFFFF453A), onError = Color.White,
)

/** Inter, the open face nearest SF Pro (the iOS app's system font), at its weights. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(w: Int) = androidx.compose.ui.text.font.Font(
    net.sitekings.hermeshq.R.font.inter, androidx.compose.ui.text.font.FontWeight(w),
    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)),
)
val HQFont = androidx.compose.ui.text.font.FontFamily(inter(400), inter(500), inter(600), inter(700))

/** Material's type roles at iOS Dynamic Type's Large sizes, so stock controls read like the iOS app. */
private fun hqTypography(): androidx.compose.material3.Typography {
    fun t(size: Int, line: Int, w: Int = 400, track: Double = -0.2) = androidx.compose.ui.text.TextStyle(
        fontFamily = HQFont, fontSize = size.sp, lineHeight = line.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight(w), letterSpacing = track.sp,
    )
    return androidx.compose.material3.Typography(
        displayLarge = t(34, 41, 700, -0.4), displayMedium = t(34, 41, 700, -0.4), displaySmall = t(28, 34, 700, -0.4),
        headlineLarge = t(34, 41, 700, -0.4), headlineMedium = t(28, 34, 700, -0.4), headlineSmall = t(22, 28, 700, -0.3),
        titleLarge = t(20, 25, 600), titleMedium = t(17, 22, 600), titleSmall = t(15, 20, 600, -0.1),
        bodyLarge = t(17, 22), bodyMedium = t(15, 20, track = -0.1), bodySmall = t(13, 18, track = 0.0),
        labelLarge = t(17, 22, 600), labelMedium = t(13, 18, 500, 0.0), labelSmall = t(11, 13, 500, 0.0),
    )
}

/**
 * iOS corner radii for the stock controls Material still draws: 10 pt text fields and chips, 14 pt cards, 22 pt
 * menus and dialogs, 38 pt sheet tops (iOS 26's sheet).
 */
private val hqShapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(38.dp),
)

@Composable
fun HermesTheme(content: @Composable () -> Unit) {
    // Settings › Appearance (System, Light, Dark).
    val context = androidx.compose.ui.platform.LocalContext.current
    val mode by net.sitekings.hermeshq.settings.AppPrefs.get(context).themeMode.collectAsState()
    val wantsDark = when (mode) {
        net.sitekings.hermeshq.settings.ThemeMode.LIGHT -> false
        net.sitekings.hermeshq.settings.ThemeMode.DARK -> true
        else -> isSystemInDarkTheme()
    }
    // Settings › Appearance › Theme (a skin; one with a single palette keeps its own look) and UI Scale.
    val looks = net.sitekings.hermeshq.settings.AppearancePrefs.get(context)
    val skinId by looks.skin.collectAsState()
    val uiScale by looks.uiScale.collectAsState()
    val skin = SkinCatalog.resolved(skinId)
    val dark = skin.drawsDark(wantsDark)
    val scheme = SkinCatalog.scheme(skin, dark, if (dark) DarkHQ else LightHQ)
    val chat = ChatColors(
        userBubble = if (skin.id != SkinCatalog.DEFAULT_ID) scheme.primary else if (dark) Color(0xFF3863BF) else Color(0xFF0053FD),
        onUserBubble = scheme.onPrimary,
        botBubble = if (skin.id != SkinCatalog.DEFAULT_ID) scheme.surfaceContainerHigh else if (dark) Color(0xFF26282C) else Color(0xFFE9E9EB),
        onBotBubble = scheme.onSurface,
        codeBackground = if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7),
        attention = if (dark) Color(0xFFFF9F0A) else Color(0xFFC93400),
        danger = scheme.error,
        success = if (dark) Color(0xFF30D158) else Color(0xFF248A3D),
        secondaryText = scheme.onSurfaceVariant,
    )
    MaterialTheme(colorScheme = scheme, typography = hqTypography(), shapes = hqShapes) {
        val base = androidx.compose.ui.platform.LocalDensity.current
        val density = if (uiScale == 100) base else androidx.compose.ui.unit.Density(base.density * uiScale / 100f, base.fontScale)
        androidx.compose.runtime.CompositionLocalProvider(
            LocalChatColors provides chat, LocalHQDark provides dark, LocalHQSkinned provides (skin.id != SkinCatalog.DEFAULT_ID),
            androidx.compose.ui.platform.LocalDensity provides density, content = content,
        )
    }
}
