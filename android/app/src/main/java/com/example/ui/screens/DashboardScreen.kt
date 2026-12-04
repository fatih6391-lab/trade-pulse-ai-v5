package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.example.data.local.UserSettings
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.MarketTicker
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.SignalDirection
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.EmptyState
import com.example.ui.design.ExchangeDot
import com.example.ui.design.GhostButton
import com.example.ui.design.IconCircle
import com.example.ui.design.InfoBanner
import com.example.ui.design.NumHero
import com.example.ui.design.NumMedium
import com.example.ui.design.Pill
import com.example.ui.design.PrimaryButton
import com.example.ui.design.SectionTitle
import com.example.ui.design.SignalCard
import com.example.ui.design.StatTile
import com.example.ui.theme.Accent
import com.example.ui.theme.HeroGradient
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.DashboardMarketState

@Composable
fun DashboardScreen(
    marketState: DashboardMarketState,
    signals: List<TradingSignal>,
    exchangeHealth: List<ExchangeHealth>,
    scannerStatus: ScannerStatusSnapshot,
    settings: UserSettings,
    onRefreshMarkets: () -> Unit,
    onRunScan: () -> Unit,
    onSyncFeed: () -> Unit,
    onOpenSignal: (TradingSignal) -> Unit,
    onOpenSignals: () -> Unit,
    onOpenChartPair: (MarketTicker) -> Unit
) {
    val open = signals.filter { !it.status.isTerminal }.sortedByDescending { it.createdAtMs }
    val closed = signals.filter { it.status.isTerminal && it.realizedRMultiple != null }
    val wins = closed.count { (it.realizedRMultiple ?: 0.0) > 0.0 }
    val winRate = if (closed.isNotEmpty()) wins * 100.0 / closed.size else null
    val totalR = closed.sumOf { it.realizedRMultiple ?: 0.0 }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { MarketHero(marketState, onRefreshMarkets) }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    text = if (scannerStatus.isRunning) "Taranıyor…" else "Şimdi tara",
                    onClick = onRunScan,
                    icon = Icons.Filled.Radar,
                    enabled = !scannerStatus.isRunning,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = "GitHub'dan al",
                    onClick = onSyncFeed,
                    icon = Icons.Filled.CloudSync,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Açık sinyal", "${open.size}", Modifier.weight(1f), valueColor = Accent)
                StatTile(
                    "Kazanma",
                    winRate?.let { "%" + String.format(java.util.Locale.US, "%.0f", it) } ?: "—",
                    Modifier.weight(1f),
                    valueColor = if ((winRate ?: 0.0) >= 50) LongNeonGreen else TerminalAmber,
                    hint = "${closed.size} kapanan"
                )
                StatTile(
                    "Toplam R",
                    if (closed.isEmpty()) "—" else Formatters.formatRMultiple(totalR),
                    Modifier.weight(1f),
                    valueColor = if (totalR >= 0) LongNeonGreen else ShortCrimsonRed
                )
            }
        }

        if (settings.lastFeedScanAtMs > 0L) {
            item {
                InfoBanner(
                    "GitHub tarayıcısının son taraması: ${Formatters.formatRelativeAge(settings.lastFeedScanAtMs)}",
                    color = TerminalCyan,
                    icon = Icons.Filled.CloudSync
                )
            }
        }

        item {
            SectionTitle(
                "Açık sinyaller",
                subtitle = if (open.isEmpty()) null else "En yeni ${minOf(open.size, 5)} sinyal",
                action = {
                    if (signals.isNotEmpty()) {
                        Text(
                            "Tümü ›",
                            style = MaterialTheme.typography.labelLarge,
                            color = Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = onOpenSignals)
                                .padding(8.dp)
                        )
                    }
                }
            )
        }
        if (open.isEmpty()) {
            item {
                AppCard {
                    EmptyState(
                        icon = Icons.Filled.Bolt,
                        title = "Şu an açık sinyal yok",
                        message = "Tarama yapınca ya da GitHub tarayıcısından sinyal gelince burada görünür."
                    )
                }
            }
        } else {
            items(open.take(5), key = { it.id }) { s -> SignalCard(s, onClick = { onOpenSignal(s) }) }
        }

        if (marketState.topTickers.isNotEmpty()) {
            item { SectionTitle("Piyasa", subtitle = "Hacme göre en likit çiftler") }
            item {
                AppCard(contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp)) {
                    marketState.topTickers.take(8).forEach { t -> TickerRow(t, onClick = { onOpenChartPair(t) }) }
                }
            }
        }

        if (exchangeHealth.isNotEmpty()) {
            item { SectionTitle("Borsalar") }
            item {
                ChipRow {
                    exchangeHealth.forEach { h ->
                        ExchangeDot(
                            name = h.exchange.displayName + (h.latencyMs?.let { " · ${it}ms" } ?: ""),
                            ok = h.state == ConnectionState.CONNECTED || h.state == ConnectionState.DEGRADED
                        )
                    }
                }
            }
        }

        item {
            Text(
                "Bu uygulama yatırım tavsiyesi vermez. Sinyaller teknik göstergelerin otomatik yorumudur.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun MarketHero(state: DashboardMarketState, onRefresh: () -> Unit) {
    val btc = state.btcTicker
    AppCard(brush = HeroGradient, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Bitcoin", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                Spacer(Modifier.height(2.dp))
                Text(
                    btc?.let { "$" + Formatters.formatPrice(it.lastPrice) } ?: "—",
                    style = NumHero,
                    color = TextPrimary
                )
            }
            IconCircle(Icons.Filled.Refresh, Accent, size = 40.dp, onClick = onRefresh)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            btc?.let {
                val up = it.priceChangePercent24h >= 0
                Pill(Formatters.formatPercent(it.priceChangePercent24h) + " · 24s", if (up) LongNeonGreen else ShortCrimsonRed)
                Spacer(Modifier.width(8.dp))
            }
            state.ethTicker?.let {
                Pill("ETH " + Formatters.formatPercent(it.priceChangePercent24h), if (it.priceChangePercent24h >= 0) LongNeonGreen else ShortCrimsonRed)
                Spacer(Modifier.width(8.dp))
            }
            state.volatility?.let { v ->
                Pill("Oynaklık: " + volatilityTr(v.regimeLabel), TerminalAmber)
            }
        }
        state.volatility?.let { v ->
            Spacer(Modifier.height(14.dp))
            val total = (v.advancingCount + v.decliningCount).coerceAtLeast(1)
            val upShare = v.advancingCount.toFloat() / total
            Text(
                "Yükselen ${v.advancingCount} · Düşen ${v.decliningCount}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(ShortCrimsonRed.copy(alpha = 0.7f))
            ) {
                if (upShare > 0f) {
                    Box(
                        Modifier
                            .weight(upShare.coerceAtLeast(0.001f))
                            .height(8.dp)
                            .background(LongNeonGreen)
                    )
                }
                if (upShare < 1f) Spacer(Modifier.weight((1f - upShare).coerceAtLeast(0.001f)))
            }
        }
        state.errorMessage?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = TerminalAmber)
        }
        if (state.lastUpdatedMs > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Güncellendi: ${Formatters.formatRelativeAge(state.lastUpdatedMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun TickerRow(t: MarketTicker, onClick: () -> Unit) {
    val up = t.priceChangePercent24h >= 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(TerminalNavySubtle),
            contentAlignment = Alignment.Center
        ) {
            Text(t.baseAsset.take(3), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(
                "${t.exchange.displayName} · Hacim ${Formatters.formatCompactUsd(t.quoteVolume24h)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Formatters.formatPrice(t.lastPrice), style = NumMedium, color = TextPrimary)
            Text(
                Formatters.formatPercent(t.priceChangePercent24h),
                style = MaterialTheme.typography.labelLarge,
                color = if (up) LongNeonGreen else ShortCrimsonRed
            )
        }
    }
}

private fun volatilityTr(label: String): String = when (label.uppercase()) {
    "LOW" -> "Düşük"
    "MODERATE" -> "Orta"
    "ELEVATED" -> "Yüksek"
    "HIGH" -> "Çok yüksek"
    else -> label
}

@Suppress("unused")
private val keep = SignalDirection.LONG
