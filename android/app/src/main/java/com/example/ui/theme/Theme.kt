package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TradePulseDarkColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = TextPrimary,
    primaryContainer = AccentSoft,
    onPrimaryContainer = TextPrimary,
    secondary = TerminalCyan,
    onSecondary = TerminalObsidian,
    secondaryContainer = TerminalCyanBg,
    onSecondaryContainer = TerminalCyan,
    tertiary = TerminalAmber,
    onTertiary = TerminalObsidian,
    tertiaryContainer = TerminalAmberBg,
    onTertiaryContainer = TerminalAmber,
    background = TerminalObsidian,
    onBackground = TextPrimary,
    surface = TerminalNavy,
    onSurface = TextPrimary,
    surfaceVariant = TerminalNavyElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = TerminalObsidian,
    surfaceContainerLow = TerminalNavySubtle,
    surfaceContainer = TerminalNavy,
    surfaceContainerHigh = TerminalNavyElevated,
    outline = TerminalBorder,
    outlineVariant = TerminalBorderStrong,
    error = ShortCrimsonRed,
    onError = TextPrimary,
    errorContainer = ShortCrimsonRedBg,
    onErrorContainer = ShortCrimsonRed
)

val TerminalShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun TradePulseTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TradePulseDarkColorScheme,
        typography = Typography,
        shapes = TerminalShapes,
        content = content
    )
}
