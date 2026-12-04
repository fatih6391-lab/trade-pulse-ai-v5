package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// TRADE PULSE AI — V5 "Midnight" palette (modern card UI).
// Legacy names are kept so the candlestick chart and older components pick up the new colours.

val TerminalObsidian = Color(0xFF090C13)       // App background
val TerminalNavy = Color(0xFF121722)           // Card surface
val TerminalNavyElevated = Color(0xFF1A2131)   // Raised surface / pressed
val TerminalNavySubtle = Color(0xFF0E121B)     // Inputs / insets
val TerminalBorder = Color(0xFF222A3A)         // Hairline border
val TerminalBorderStrong = Color(0xFF323C52)   // Focus border

val LongNeonGreen = Color(0xFF2BD17E)          // LONG / positive
val LongNeonGreenBg = Color(0x242BD17E)
val ShortCrimsonRed = Color(0xFFFF5C7A)        // SHORT / negative
val ShortCrimsonRedBg = Color(0x24FF5C7A)

val TerminalCyan = Color(0xFF4FA3FF)           // Info / EMA9
val TerminalCyanBg = Color(0x244FA3FF)
val TerminalAmber = Color(0xFFFFB547)          // Warning / EMA21
val TerminalAmberBg = Color(0x24FFB547)
val TerminalViolet = Color(0xFFB79CFF)         // EMA50 / VWAP / RSI
val TerminalGold = Color(0xFFF5C542)           // EMA200

val TextPrimary = Color(0xFFF4F6FB)
val TextSecondary = Color(0xFF9AA4B8)
val TextMuted = Color(0xFF667089)

// V5 accents
val Accent = Color(0xFF7C6CFF)                 // Primary brand (violet)
val AccentBlue = Color(0xFF4F8CFF)
val AccentSoft = Color(0x297C6CFF)

val BrandGradient: Brush
    get() = Brush.linearGradient(listOf(Accent, AccentBlue))

val LongGradient: Brush
    get() = Brush.linearGradient(listOf(Color(0xFF1E9E63), LongNeonGreen))

val ShortGradient: Brush
    get() = Brush.linearGradient(listOf(Color(0xFFD9365A), ShortCrimsonRed))

val HeroGradient: Brush
    get() = Brush.linearGradient(listOf(Color(0xFF1B1F3B), Color(0xFF141A2C), Color(0xFF10202E)))
