package com.example.ui.screens

import com.example.localization.AppStrings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.SignalStatusUpdateEntity
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.components.DirectionBadge
import com.example.ui.components.NoticeBanner
import com.example.ui.components.ScoreGaugeRing
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalPanel
import com.example.ui.components.TerminalTag
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavyElevated
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun SignalDetailScreen(
    signal: TradingSignal,
    statusUpdates: List<SignalStatusUpdateEntity>,
    isWatchlisted: Boolean,
    isRegeneratingAi: Boolean,
    onBack: () -> Unit,
    onOpenOnChart: () -> Unit,
    onSendTelegramAlert: () -> Unit,
    onRegenerateAi: () -> Unit,
    onToggleWatchlist: () -> Unit
) {
    BackHandler(onBack = onBack)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("signal_detail_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(AppStrings.tr("signal_detail_back_button"))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = AppStrings.tr("Back"),
                            tint = TextPrimary
                        )
                    }
                    Column {
                        Text(signal.symbol, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                        Text(
                            AppStrings.tr("${signal.exchange.displayName} • ${signal.timeframe.code} • Created ${Formatters.formatTimestampShort(signal.createdAtMs)}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onToggleWatchlist,
                    modifier = Modifier.testTag(AppStrings.tr("signal_detail_watchlist_button"))
                ) {
                    Icon(
                        imageVector = if (isWatchlisted) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = AppStrings.tr("Toggle Watchlist"),
                        tint = if (isWatchlisted) TerminalAmber else TextSecondary
                    )
                }
            }
        }

        // Primary Hero Summary Card with Score Gauge
        item {
            TerminalPanel(backgroundColor = TerminalNavyElevated) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            DirectionBadge(signal.direction)
                            StatusPill(signal.status)
                            TerminalTag(AppStrings.tr(signal.strengthBand.label), TerminalCyan)
                        }
                        Text(
                            text = AppStrings.tr("Risk/Reward 1:${String.format(Locale.US, "%.1f", signal.riskRewardRatio)} (TP3)"),
                            style = MonoPriceMedium,
                            color = TerminalCyan
                        )
                        Text(
                            text = AppStrings.tr("24h Quote Vol: ${Formatters.formatCompactUsd(signal.quoteVolume24h)}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        val htfHeader = if (signal.htfConfirmation.isHighestTimeframe || signal.htfConfirmation.higherTimeframe == null) {
                            AppStrings.tr("4h Highest Available TF")
                        } else {
                            AppStrings.tr("HTF ${signal.htfConfirmation.higherTimeframe.code}")
                        }
                        val htfState = when {
                            signal.htfConfirmation.htfTrend == "UNAVAILABLE" -> AppStrings.tr("UNAVAILABLE (NOT CONFIRMED)")
                            signal.htfConfirmation.agreed -> AppStrings.tr("${signal.htfConfirmation.htfTrend} (CONFIRMED)")
                            else -> AppStrings.tr(signal.htfConfirmation.htfTrend)
                        }
                        Text(
                            text = AppStrings.tr("$htfHeader: $htfState"),
                            style = MonoLabelSmall,
                            color = if (signal.htfConfirmation.agreed) LongNeonGreen else TerminalAmber
                        )
                    }
                    ScoreGaugeRing(score = signal.score, size = 78.dp)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenOnChart,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TerminalCyan,
                            contentColor = TerminalObsidian
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag(AppStrings.tr("signal_open_chart_button"))
                    ) {
                        Icon(Icons.Default.CandlestickChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(AppStrings.tr("Open Chart"))
                    }
                    OutlinedButton(
                        onClick = onSendTelegramAlert,
                        modifier = Modifier
                            .weight(1f)
                            .testTag(AppStrings.tr("signal_send_telegram_button"))
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = LongNeonGreen, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(AppStrings.tr("Telegram Alert"), color = TextPrimary)
                    }
                }
            }
        }

        // Execution & Risk Levels Ladder
        item {
            SectionHeader(title = AppStrings.tr("Execution & Risk Management Levels"), subtitle = AppStrings.tr("Immutable creation snapshot — no automatic order execution"))
            Spacer(modifier = Modifier.height(6.dp))
            TerminalPanel {
                PriceLevelRow(AppStrings.tr("Entry Price (Completed Close)"), signal.entryPrice, TerminalCyan)
                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 8.dp))
                PriceLevelRow(AppStrings.tr("Stop Loss (ATR-Based)"), signal.stopLoss, ShortCrimsonRed)
                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 8.dp))
                PriceLevelRow(AppStrings.tr("Take Profit 1 (1R)"), signal.takeProfit1, LongNeonGreen)
                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 8.dp))
                PriceLevelRow(AppStrings.tr("Take Profit 2 (2R)"), signal.takeProfit2, LongNeonGreen)
                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 8.dp))
                PriceLevelRow(AppStrings.tr("Take Profit 3 (3R)"), signal.takeProfit3, LongNeonGreen)
            }
        }

        // Transparent 100-Point Heuristic Breakdown
        item {
            SectionHeader(title = AppStrings.tr("100-Point Heuristic Score Breakdown"), subtitle = AppStrings.tr("Technical confluence score — not a probability of profit"))
            Spacer(modifier = Modifier.height(6.dp))
            val b = signal.scoreBreakdown
            TerminalPanel {
                ScoreBarRow(AppStrings.tr("Trend Alignment"), b.trendAlignment, 25, LongNeonGreen)
                ScoreBarRow(AppStrings.tr("Momentum"), b.momentum, 20, TerminalCyan)
                ScoreBarRow(AppStrings.tr("Volume Confirmation"), b.volumeConfirmation, 15, TerminalCyan)
                ScoreBarRow(AppStrings.tr("RSI / MACD Confirmation"), b.rsiMacdConfirmation, 15, LongNeonGreen)
                ScoreBarRow(AppStrings.tr("Support / Resistance"), b.supportResistance, 15, TerminalAmber)
                ScoreBarRow(AppStrings.tr("Multi-Timeframe Agreement"), b.multiTimeframe, 10, LongNeonGreen)
            }
        }

        // AI Explanation Panel (Gemini via Firebase AI Logic + Deterministic Fallback)
        item {
            SectionHeader(
                title = AppStrings.tr("Gemini AI Technical Explanation"),
                subtitle = AppStrings.tr("Strictly grounded in verified calculated indicators"),
                trailing = {
                    OutlinedButton(
                        onClick = onRegenerateAi,
                        enabled = !isRegeneratingAi,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag(AppStrings.tr("regenerate_gemini_button"))
                    ) {
                        if (isRegeneratingAi) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = TerminalCyan)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = LongNeonGreen, modifier = Modifier.size(14.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isRegeneratingAi) AppStrings.tr("Analyzing...") else AppStrings.tr("Gemini"), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                    }
                }
            )
            Spacer(modifier = Modifier.height(6.dp))
            val exp = signal.aiExplanation
            if (exp != null) {
                TerminalPanel {
                    if (exp.isPlaceholderFallback) {
                        NoticeBanner(text = exp.providerNotice, isError = false)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = AppStrings.tr("Gemini AI"), tint = LongNeonGreen, modifier = Modifier.size(15.dp))
                            Text(AppStrings.tr(exp.providerNotice), style = MonoLabelSmall, color = LongNeonGreen)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("WHY DETECTED"), style = MaterialTheme.typography.labelSmall, color = TerminalCyan)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(exp.whyDetected, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("SUPPORTING INDICATORS"), style = MaterialTheme.typography.labelSmall, color = LongNeonGreen)
                    Spacer(modifier = Modifier.height(4.dp))
                    exp.supportingIndicators.forEach { bullet ->
                        BulletRow(bullet, Icons.Default.CheckCircle, LongNeonGreen)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("DISAGREEING / CAVEAT INDICATORS"), style = MaterialTheme.typography.labelSmall, color = TerminalAmber)
                    Spacer(modifier = Modifier.height(4.dp))
                    exp.disagreeingIndicators.forEach { bullet ->
                        BulletRow(bullet, Icons.Default.Warning, TerminalAmber)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("HIGHER TIMEFRAME CONTEXT"), style = MaterialTheme.typography.labelSmall, color = TerminalCyan)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(exp.higherTimeframeContext, style = MaterialTheme.typography.bodySmall, color = TextSecondary)

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("ENTRY & EXIT RATIONALE"), style = MaterialTheme.typography.labelSmall, color = TerminalCyan)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(exp.entryExitRationale, style = MaterialTheme.typography.bodySmall, color = TextSecondary)

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(AppStrings.tr("KEY RISKS"), style = MaterialTheme.typography.labelSmall, color = ShortCrimsonRed)
                    Spacer(modifier = Modifier.height(4.dp))
                    exp.keyRisks.forEach { risk ->
                        BulletRow(risk, Icons.Default.Warning, ShortCrimsonRed)
                    }
                }
            }
        }

        // Full 12 Technical Indicators Telemetry Grid
        item {
            SectionHeader(title = AppStrings.tr("Verified Indicator Snapshot (12 Indicators)"))
            Spacer(modifier = Modifier.height(6.dp))
            val ind = signal.indicators
            val rows = listOf(
                AppStrings.tr("EMA 9") to Formatters.formatPrice(ind.ema9),
                AppStrings.tr("EMA 21") to Formatters.formatPrice(ind.ema21),
                AppStrings.tr("EMA 50") to Formatters.formatPrice(ind.ema50),
                AppStrings.tr("EMA 200") to Formatters.formatPrice(ind.ema200),
                AppStrings.tr("RSI (14)") to String.format(Locale.US, AppStrings.tr("%.2f"), ind.rsi14),
                AppStrings.tr("ADX (14)") to AppStrings.tr("${String.format(Locale.US, "%.1f", ind.adx14)} (+${String.format(Locale.US, "%.0f", ind.plusDi14)}/-${String.format(Locale.US, "%.0f", ind.minusDi14)})"),
                AppStrings.tr("MACD Line") to String.format(Locale.US, AppStrings.tr("%.5f"), ind.macdLine),
                AppStrings.tr("MACD Signal") to String.format(Locale.US, AppStrings.tr("%.5f"), ind.macdSignal),
                AppStrings.tr("MACD Hist") to String.format(Locale.US, AppStrings.tr("%.5f"), ind.macdHistogram),
                AppStrings.tr("ATR (14)") to Formatters.formatPrice(ind.atr14),
                AppStrings.tr("VWAP") to Formatters.formatPrice(ind.vwap),
                AppStrings.tr("Vol / SMA20") to String.format(Locale.US, AppStrings.tr("%.2fx"), ind.volumeRatio),
                AppStrings.tr("BB Upper") to Formatters.formatPrice(ind.bollingerUpper),
                AppStrings.tr("BB Lower") to Formatters.formatPrice(ind.bollingerLower),
                AppStrings.tr("Support") to Formatters.formatPrice(ind.nearestSupport),
                AppStrings.tr("Resistance") to Formatters.formatPrice(ind.nearestResistance)
            )
            TerminalPanel {
                rows.chunked(2).forEachIndexed { idx, pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { (k, v) ->
                            Column(modifier = Modifier.weight(1f)) {
                                Text(AppStrings.tr(k), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                                Text(v, style = MonoLabelSmall.copy(fontWeight = FontWeight.SemiBold), color = TextPrimary)
                            }
                        }
                    }
                    if (idx < rows.chunked(2).lastIndex) {
                        HorizontalDivider(color = TerminalBorder.copy(alpha = 0.6f))
                    }
                }
            }
        }

        // Status Audit Timeline
        if (statusUpdates.isNotEmpty()) {
            item {
                SectionHeader(title = AppStrings.tr("Outcome Tracking Timeline"))
                Spacer(modifier = Modifier.height(6.dp))
                TerminalPanel {
                    statusUpdates.forEach { upd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = AppStrings.tr("${upd.previousStatus} -> ${upd.newStatus}"),
                                style = MonoLabelSmall,
                                color = TerminalCyan
                            )
                            Text(
                                text = AppStrings.tr("${Formatters.formatPrice(upd.triggerPrice)} • ${Formatters.formatTimestampShort(upd.timestampMs)}"),
                                style = MonoLabelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PriceLevelRow(label: String, price: Double, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Text(
            text = AppStrings.tr("$${Formatters.formatPrice(price)}"),
            style = MonoPriceMedium.copy(fontWeight = FontWeight.Bold),
            color = color
        )
    }
}

@Composable
private fun ScoreBarRow(label: String, points: Int, maxPoints: Int, color: Color) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(AppStrings.tr("$points / $maxPoints"), style = MonoLabelSmall, color = TextPrimary)
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { (points.toFloat() / maxPoints.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = color,
            trackColor = TerminalBorder
        )
    }
}

@Composable
private fun BulletRow(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color) {
    Row(
        modifier = Modifier.padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(14.dp)
                .background(Color.Transparent)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        }
        Spacer(modifier = Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}
