package com.example.ui.screens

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.local.SignalStatusUpdateEntity
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.DirectionPill
import com.example.ui.design.GhostButton
import com.example.ui.design.IconCircle
import com.example.ui.design.InfoBanner
import com.example.ui.design.KeyValueRow
import com.example.ui.design.MeterBar
import com.example.ui.design.Pill
import com.example.ui.design.PriceLadder
import com.example.ui.design.PrimaryButton
import com.example.ui.design.ScoreRing
import com.example.ui.design.SectionTitle
import com.example.ui.design.StatusPill
import com.example.ui.design.labelTr
import com.example.ui.design.scoreColor
import com.example.ui.design.statusColor
import com.example.ui.design.strengthTr
import com.example.ui.theme.Accent
import com.example.ui.theme.HeroGradient
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TerminalViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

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
    val ind = signal.indicators
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalObsidian)
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconCircle(Icons.AutoMirrored.Filled.ArrowBack, TextPrimary, onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(signal.symbol, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Text(
                    "${signal.exchange.displayName} · ${signal.timeframe.code} · ${Formatters.formatTimestampShort(signal.createdAtMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            IconCircle(
                if (isWatchlisted) Icons.Filled.Star else Icons.Filled.StarBorder,
                if (isWatchlisted) TerminalAmber else TextSecondary,
                onClick = onToggleWatchlist
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero
            item {
                AppCard(brush = HeroGradient, contentPadding = PaddingValues(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DirectionPill(signal.direction)
                                Spacer(Modifier.width(8.dp))
                                StatusPill(signal.status)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                signal.direction.labelTr(),
                                style = MaterialTheme.typography.titleLarge,
                                color = if (signal.direction == SignalDirection.LONG) LongNeonGreen else ShortCrimsonRed
                            )
                            Text(
                                "${strengthTr(signal.score)} sinyal · Risk/Ödül 1:${String.format(java.util.Locale.US, "%.1f", signal.riskRewardRatio)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                            signal.realizedRMultiple?.let { r ->
                                Spacer(Modifier.height(8.dp))
                                Pill("Sonuç " + Formatters.formatRMultiple(r), if (r >= 0) LongNeonGreen else ShortCrimsonRed, filled = true)
                            }
                        }
                        ScoreRing(signal.score, size = 84.dp, stroke = 8.dp)
                    }
                }
            }

            // Context
            signal.contextNote?.takeIf { it.isNotBlank() }?.let { note ->
                item {
                    ChipRow {
                        note.split(" • ").forEach { part ->
                            val color = when {
                                part.startsWith("Ceza") -> TerminalAmber
                                part.contains("Yükseliş") -> LongNeonGreen
                                part.contains("Düşüş") -> ShortCrimsonRed
                                else -> TerminalCyan
                            }
                            Pill(part, color)
                        }
                    }
                }
            }

            // Levels
            item { SectionTitle("Fiyat seviyeleri") }
            item { AppCard { PriceLadder(signal) } }

            // Actions
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Grafikte aç", onClick = onOpenOnChart, icon = Icons.Filled.CandlestickChart, modifier = Modifier.weight(1f))
                    GhostButton("Telegram", onClick = onSendTelegramAlert, icon = Icons.Filled.Send, modifier = Modifier.weight(1f))
                }
            }

            // Score breakdown
            item { SectionTitle("Puan dağılımı", subtitle = "Toplam ${signal.score}/100") }
            item {
                val b = signal.scoreBreakdown
                AppCard {
                    MeterBar("Trend (EMA dizilimi)", b.trendAlignment.toFloat(), 25f)
                    MeterBar("Momentum", b.momentum.toFloat(), 20f)
                    MeterBar("Hacim", b.volumeConfirmation.toFloat(), 15f)
                    MeterBar("RSI + MACD", b.rsiMacdConfirmation.toFloat(), 15f)
                    MeterBar("Destek / direnç", b.supportResistance.toFloat(), 15f)
                    MeterBar("Üst periyot onayı", b.multiTimeframe.toFloat(), 10f, color = TerminalViolet)
                    val raw = b.total
                    if (raw > signal.score) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Ham puan $raw · piyasa koşulları nedeniyle -${raw - signal.score}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TerminalAmber
                        )
                    }
                }
            }

            // HTF + indicators
            item { SectionTitle("Göstergeler") }
            item {
                AppCard {
                    val htf = signal.htfConfirmation
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Üst periyot", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
                        Pill(
                            (htf.higherTimeframe?.code ?: "4h") + " · " + htfTr(htf.htfTrend),
                            if (htf.agreed) LongNeonGreen else TextSecondary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    KeyValueRow("RSI (14)", String.format(java.util.Locale.US, "%.1f", ind.rsi14), rsiColor(ind.rsi14))
                    KeyValueRow("ADX (14)", String.format(java.util.Locale.US, "%.1f", ind.adx14))
                    KeyValueRow("MACD histogram", String.format(java.util.Locale.US, "%.5f", ind.macdHistogram), if (ind.macdHistogram >= 0) LongNeonGreen else ShortCrimsonRed)
                    KeyValueRow("ATR (14)", Formatters.formatPrice(ind.atr14))
                    KeyValueRow("EMA 50 / 200", "${Formatters.formatPrice(ind.ema50)} / ${Formatters.formatPrice(ind.ema200)}")
                    KeyValueRow("VWAP", Formatters.formatPrice(ind.vwap))
                    KeyValueRow("Destek / direnç", "${Formatters.formatPrice(ind.nearestSupport)} / ${Formatters.formatPrice(ind.nearestResistance)}")
                    KeyValueRow(
                        "Hacim / ortalama",
                        if (ind.volumeSma20 > 0) String.format(java.util.Locale.US, "%.2f×", ind.volume / ind.volumeSma20) else "—"
                    )
                    KeyValueRow("24s hacim", Formatters.formatCompactUsd(signal.quoteVolume24h))
                }
            }

            // AI
            item {
                SectionTitle(
                    "Yapay zekâ yorumu",
                    action = {
                        if (isRegeneratingAi) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = Accent)
                        } else {
                            GhostButton(if (signal.aiExplanation == null) "Oluştur" else "Yenile", onClick = onRegenerateAi, icon = Icons.Filled.AutoAwesome)
                        }
                    }
                )
            }
            item {
                val exp = signal.aiExplanation
                AppCard {
                    if (exp == null) {
                        Text(
                            "Bu sinyal için henüz yorum yok. \"Oluştur\"a dokunun.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    } else {
                        Text(exp.summary, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
                        if (exp.whyDetected.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Label("Neden bulundu")
                            Text(exp.whyDetected, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        if (exp.supportingIndicators.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Label("Destekleyenler")
                            exp.supportingIndicators.forEach { Bullet(it, LongNeonGreen) }
                        }
                        if (exp.disagreeingIndicators.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Label("Karşı olanlar")
                            exp.disagreeingIndicators.forEach { Bullet(it, ShortCrimsonRed) }
                        }
                        if (exp.keyRisks.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Label("Riskler")
                            exp.keyRisks.forEach { Bullet(it, TerminalAmber) }
                        }
                        if (exp.entryExitRationale.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Label("Giriş / çıkış mantığı")
                            Text(exp.entryExitRationale, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        if (exp.providerNotice.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(exp.providerNotice, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        }
                    }
                }
            }

            // Timeline
            item { SectionTitle("Geçmiş") }
            item {
                AppCard {
                    TimelineRow("Sinyal oluştu", Formatters.formatTimestampShort(signal.createdAtMs), Accent, "Giriş ${Formatters.formatPrice(signal.entryPrice)}")
                    statusUpdates.sortedBy { it.timestampMs }.forEach { u ->
                        val st = runCatching { SignalStatus.valueOf(u.newStatus) }.getOrNull()
                        TimelineRow(
                            st?.labelTr() ?: u.newStatus,
                            Formatters.formatTimestampShort(u.timestampMs),
                            st?.let { statusColor(it) } ?: TextSecondary,
                            "Fiyat ${Formatters.formatPrice(u.triggerPrice)}" + (u.realizedRMultiple?.let { " · " + Formatters.formatRMultiple(it) } ?: "")
                        )
                    }
                    if (statusUpdates.isEmpty()) {
                        Text("Henüz hedef veya stop olmadı.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                }
            }

            item {
                InfoBanner(
                    "Yatırım tavsiyesi değildir. Pozisyon büyüklüğünü stop mesafesine göre ayarlayın.",
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = Accent)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Bullet(text: String, color: Color) {
    Row(modifier = Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
    }
}

@Composable
private fun TimelineRow(title: String, time: String, color: Color, detail: String) {
    Row(modifier = Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 4.dp)
                .size(12.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Text(time, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    }
}

private fun htfTr(trend: String): String = when (trend) {
    "BULLISH" -> "Yükseliş"
    "BEARISH" -> "Düşüş"
    "NEUTRAL" -> "Yatay"
    "UNAVAILABLE" -> "Veri yok"
    "HIGHEST_TIMEFRAME" -> "En üst periyot"
    else -> trend
}

private fun rsiColor(rsi: Double): Color = when {
    rsi >= 70 -> ShortCrimsonRed
    rsi <= 30 -> LongNeonGreen
    else -> TextPrimary
}

@Suppress("unused")
private val keep = scoreColor(0)
