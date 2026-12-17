package com.meow.garminhudlink.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * "VFD Cat" theme: dark-first, VFD amber/green + cream cat, matching the launcher icon and
 * docs/branding-concept.png. Dynamic Material You colors are deliberately disabled so the
 * brand stays consistent across phones; light mode is a warm cream/ink derivative for
 * daylight readability.
 */
private val DarkColors = darkColorScheme(
    primary = VfdGreen,
    onPrimary = Color(0xFF052016),
    primaryContainer = Color(0xFF1E5A43),
    onPrimaryContainer = Color(0xFFCFFFE6),
    secondary = HudAmber,
    onSecondary = Color(0xFF2A1600),
    secondaryContainer = Color(0xFF5A3A12),
    onSecondaryContainer = Color(0xFFFFE2B8),
    tertiary = CatCream,
    onTertiary = Ink,
    background = Void,
    onBackground = CatCream,
    surface = Panel,
    onSurface = Color(0xFFE8EEF4),
    surfaceVariant = PanelLift,
    onSurfaceVariant = Color(0xFFB7C4D0),
    outline = Color(0xFF3A4856),
    outlineVariant = Color(0xFF2A3642),
    error = SignalRed,
    onError = Color(0xFF2B0000),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = VfdGreenDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB8F5D8),
    onPrimaryContainer = Color(0xFF002115),
    secondary = HudAmberDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDCB8),
    onSecondaryContainer = Color(0xFF2E1700),
    tertiary = Color(0xFF3B4A57),
    onTertiary = Color.White,
    background = Color(0xFFF7F2E8),
    onBackground = Ink,
    surface = Color(0xFFFFFDF8),
    onSurface = Ink,
    surfaceVariant = CatCreamDim,
    onSurfaceVariant = Color(0xFF4A535C),
    outline = Color(0xFF7A848D),
    outlineVariant = Color(0xFFD6CCBD),
    error = SignalRedDeep,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

@Composable
fun GarminHudLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Kept for call-site compatibility; VFD Cat intentionally ignores wallpaper colors.
    @Suppress("UNUSED_PARAMETER")
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography,
        content = content,
    )
}
