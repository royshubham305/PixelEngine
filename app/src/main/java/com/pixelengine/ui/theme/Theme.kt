package com.pixelengine.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** App colors that Material's scheme has no slot for, resolved per theme. */
@Immutable
data class PePalette(
    val background: Color,
    val surfaceCard: Color,
    val surfaceHigh: Color,
    val accent: Color,
    val accentButton: Color,
    val onAccentButton: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val outlineSoft: Color
)

internal val DarkPalette = PePalette(
    background = Color(0xFF101216),
    surfaceCard = Color(0xFF1B1E27),
    surfaceHigh = Color(0xFF232735),
    accent = Color(0xFFA5B4FC),
    accentButton = Color(0xFFA5B4FC),
    onAccentButton = Color(0xFF14162B),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF9CA3AF),
    success = Color(0xFF86EFAC),
    warning = Color(0xFFFCD34D),
    danger = Color(0xFFF87171),
    outlineSoft = Color(0xFF2E3442)
)

internal val LightPalette = PePalette(
    background = Color(0xFFF4F5F9),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFE9EBF3),
    accent = Color(0xFF4650C8),
    accentButton = Color(0xFF4650C8),
    onAccentButton = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF14151A),
    textSecondary = Color(0xFF555B6B),
    success = Color(0xFF166534),
    warning = Color(0xFF8A4B08),
    danger = Color(0xFFB3261E),
    outlineSoft = Color(0xFFC9CBD6)
)

private val LocalPalette = staticCompositionLocalOf { DarkPalette }

val Background: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.background
val SurfaceCard: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surfaceCard
val SurfaceHigh: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surfaceHigh
val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
val AccentButton: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accentButton
val OnAccentButton: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.onAccentButton
val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textPrimary
val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textSecondary
val Success: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.success
val Warning: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.warning
val Danger: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.danger
val OutlineSoft: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.outlineSoft

private val DarkScheme = darkColorScheme(
    primary = DarkPalette.accent,
    onPrimary = Color(0xFF14162B),
    primaryContainer = Color(0xFF252A45),
    onPrimaryContainer = DarkPalette.accent,
    secondary = Color(0xFFB6C0D6),
    onSecondary = Color(0xFF161A23),
    tertiary = DarkPalette.success,
    background = DarkPalette.background,
    onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.surfaceCard,
    onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.surfaceHigh,
    onSurfaceVariant = DarkPalette.textSecondary,
    outline = DarkPalette.outlineSoft,
    outlineVariant = Color(0xFF272C39),
    error = DarkPalette.danger,
    onError = Color(0xFF2A1113)
)

private val LightScheme = lightColorScheme(
    primary = LightPalette.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E4FF),
    onPrimaryContainer = Color(0xFF11143A),
    secondary = LightPalette.textSecondary,
    tertiary = LightPalette.success,
    background = LightPalette.background,
    onBackground = LightPalette.textPrimary,
    surface = LightPalette.surfaceCard,
    onSurface = LightPalette.textPrimary,
    surfaceVariant = LightPalette.surfaceHigh,
    onSurfaceVariant = LightPalette.textSecondary,
    outline = LightPalette.outlineSoft,
    error = LightPalette.danger
)

@Composable
fun PixelEngineTheme(themeSetting: String = "dark", content: @Composable () -> Unit) {
    val dark = when (themeSetting) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            content = content
        )
    }
}
