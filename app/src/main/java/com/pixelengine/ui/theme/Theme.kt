package com.pixelengine.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Background = Color(0xFF101216)
val SurfaceCard = Color(0xFF1B1E27)
val SurfaceHigh = Color(0xFF232735)
val Accent = Color(0xFFA5B4FC)
val AccentDeep = Color(0xFF6366F1)
val TextPrimary = Color(0xFFF5F5F7)
val TextSecondary = Color(0xFF9CA3AF)
val Success = Color(0xFF86EFAC)
val Warning = Color(0xFFFCD34D)
val Danger = Color(0xFFF87171)
val OutlineSoft = Color(0xFF2E3442)

private val DarkScheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF14162B),
    primaryContainer = Color(0xFF252A45),
    onPrimaryContainer = Accent,
    secondary = Color(0xFFB6C0D6),
    onSecondary = Color(0xFF161A23),
    tertiary = Success,
    background = Background,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = OutlineSoft,
    outlineVariant = Color(0xFF272C39),
    error = Danger,
    onError = Color(0xFF2A1113)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF4F5BD5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E4FF),
    onPrimaryContainer = Color(0xFF11143A),
    secondary = Color(0xFF5A6072),
    background = Color(0xFFF7F7FA),
    onBackground = Color(0xFF14151A),
    surface = Color.White,
    onSurface = Color(0xFF14151A),
    surfaceVariant = Color(0xFFECEDF3),
    onSurfaceVariant = Color(0xFF5A6072),
    outline = Color(0xFFC9CBD6),
    error = Color(0xFFB3261E)
)

@Composable
fun PixelEngineTheme(themeSetting: String = "dark", content: @Composable () -> Unit) {
    val dark = when (themeSetting) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        content = content
    )
}
