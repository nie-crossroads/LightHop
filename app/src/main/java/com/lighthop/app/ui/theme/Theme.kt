package com.lighthop.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object LightHopPalette {
    val Background = Color(0xFF101116)
    val Surface = Color(0xFF1C1E26)
    val Raised = Color(0xFF272A34)
    val Rule = Color(0xFF30333E)
    val Outline = Color(0xFF666B7C)
    val Primary = Color(0xFFFF814E)
    val PrimaryTrack = Color(0xFFFF733A)
    val OnPrimary = Color(0xFF281208)
    val AccentText = Color(0xFFFF9D72)
    val Tint = Color(0xFF402920)
    val Text = Color(0xFFF6F6FA)
    val Muted = Color(0xFFAFB3C1)
    val Success = Color(0xFF4DE3AD)
    val BrandMark = Color(0xFFFF632E)
}

/**
 * Fixed dark scheme. Light colours, dynamic colour and system dark-mode following are never used.
 */
private val LightHopDarkColors = darkColorScheme(
    primary = LightHopPalette.Primary,
    onPrimary = LightHopPalette.OnPrimary,
    primaryContainer = LightHopPalette.Tint,
    onPrimaryContainer = LightHopPalette.AccentText,
    secondary = LightHopPalette.AccentText,
    onSecondary = LightHopPalette.OnPrimary,
    background = LightHopPalette.Background,
    onBackground = LightHopPalette.Text,
    surface = LightHopPalette.Surface,
    onSurface = LightHopPalette.Text,
    surfaceVariant = LightHopPalette.Raised,
    onSurfaceVariant = LightHopPalette.Muted,
    outline = LightHopPalette.Rule,
    outlineVariant = LightHopPalette.Rule,
    error = Color(0xFFFF7A7A),
    onError = Color(0xFF2B0909),
    surfaceContainer = LightHopPalette.Surface,
    surfaceContainerHigh = LightHopPalette.Surface,
    surfaceContainerLow = LightHopPalette.Background,
    surfaceContainerLowest = LightHopPalette.Background
)

@Composable
fun LightHopTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightHopDarkColors,
        typography = Typography(),
        content = content
    )
}
