package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TradePulseDarkColorScheme = darkColorScheme(
    primary = LongNeonGreen,
    onPrimary = TerminalObsidian,
    primaryContainer = LongNeonGreenBg,
    onPrimaryContainer = LongNeonGreen,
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
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp)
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
