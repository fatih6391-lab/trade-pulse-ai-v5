package com.example.ui.screens

import com.example.localization.AppStrings

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.MarketTicker
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.components.ConnectionDot
import com.example.ui.components.DirectionBadge
import com.example.ui.components.EmptyTerminalState
import com.example.ui.components.KpiTile
import com.example.ui.components.NoticeBanner
import com.example.ui.components.ScoreBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalPanel
import com.example.ui.components.TerminalTag
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.MonoPriceLarge
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavyElevated
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.DashboardMarketState
import java.util.Locale

@Composable
fun DashboardScreen(
    marketState: DashboardMarketState,
    signals: List<TradingSignal>,
    exchangeHealth: List<ExchangeHealth>,
    scannerStatus: ScannerStatusSnapshot,
    backendHealth: com.example.data.remote.BackendHealthStatus = com.example.data.remote.BackendHealthStatus(connected = false),
    isBackendConfigured: Boolean = false,
    onRefreshMarkets: () -> Unit,
    onRunScan: () -> Unit,
    onOpenSignal: (TradingSignal) -> Unit,
    onOpenScanner: () -> Unit,
    onOpenChartPair: (MarketTicker) -> Unit
) {
    val activeSignals = signals.filter { !it.status.isTerminal }
    val longCount = activeSignals.count { it.direction == SignalDirection.LONG }
    val shortCount = activeSignals.count { it.direction == SignalDirection.SHORT }
    val strongestOpportunities = activeSignals.sortedByDescending { it.score }.take(5)
    val connectedCount = exchangeHealth.count { it.state == ConnectionState.CONNECTED }
    val isMarketStale = marketState.lastUpdatedMs > 0L &&
        (System.currentTimeMillis() - marketState.lastUpdatedMs) > 10 * 60_000L

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("dashboard_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header telemetry strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = AppStrings.tr("MARKET OVERVIEW"),
                        style = MaterialTheme.typography.labelLarge,
                        color = TerminalCyan
                    )
                    Text(
                        text = if (marketState.lastUpdatedMs > 0L) {
                            AppStrings.tr("Last update ${Formatters.formatTimeOnly(marketState.lastUpdatedMs)} • $connectedCount/6 exchanges live")
                        } else {
                            AppStrings.tr("Connecting to 6 public exchange feeds...")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefreshMarkets,
                        modifier = Modifier.testTag(AppStrings.tr("dashboard_refresh_button"))
                    ) {
                        if (marketState.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = TerminalCyan
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = AppStrings.tr("Refresh markets"),
                                tint = TextPrimary
                            )
                        }
                    }
                    Button(
                        onClick = onRunScan,
                        enabled = !scannerStatus.isRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LongNeonGreen,
                            contentColor = TerminalObsidian
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag(AppStrings.tr("dashboard_quick_scan_button"))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radar,
                            contentDescription = AppStrings.tr("Scan markets"),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (scannerStatus.isRunning) AppStrings.tr("Scanning...") else AppStrings.tr("Scan Now"),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        if (isBackendConfigured && !backendHealth.connected) {
            item {
                NoticeBanner(
                    text = if (backendHealth.authError) {
                        AppStrings.tr("Backend Auth Error: ${backendHealth.message}")
                    } else {
                        AppStrings.tr("Backend Disconnected: ${backendHealth.message}")
                    },
                    isError = true
                )
            }
        } else if (isBackendConfigured && backendHealth.isStale) {
            item {
                NoticeBanner(
                    text = AppStrings.tr("Stale Backend Data: last server scan was at ${Formatters.formatTimeOnly(backendHealth.lastScanAtMs)}. Check your 24/7 scanner server."),
                    isError = false
                )
            }
        } else if (isMarketStale && !marketState.isRefreshing) {
            item {
                NoticeBanner(
                    text = AppStrings.tr("Stale Market Quotes: last refresh was over 10 minutes ago. Tap Refresh to pull live prices."),
                    isError = false
                )
            }
        }

        if (!marketState.errorMessage.isNullOrBlank()) {
            item {
                NoticeBanner(text = marketState.errorMessage, isError = true)
            }
        }

        // BTC & ETH Live Institutional Ticker Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BenchmarkPriceCard(
                    label = AppStrings.tr("BTC / USDT"),
                    ticker = marketState.btcTicker,
                    onClick = { marketState.btcTicker?.let(onOpenChartPair) },
                    modifier = Modifier.weight(1f).testTag(AppStrings.tr("btc_price_card"))
                )
                BenchmarkPriceCard(
                    label = AppStrings.tr("ETH / USDT"),
                    ticker = marketState.ethTicker,
                    onClick = { marketState.ethTicker?.let(onOpenChartPair) },
                    modifier = Modifier.weight(1f).testTag(AppStrings.tr("eth_price_card"))
                )
            }
        }

        // Active Signal KPI Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KpiTile(
                    label = AppStrings.tr("Active Signals"),
                    value = activeSignals.size.toString(),
                    valueColor = TextPrimary,
                    sublabel = AppStrings.tr("${signals.size} total logged"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("LONG"),
                    value = longCount.toString(),
                    valueColor = LongNeonGreen,
                    sublabel = AppStrings.tr("Bullish setups"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("SHORT"),
                    value = shortCount.toString(),
                    valueColor = ShortCrimsonRed,
                    sublabel = AppStrings.tr("Bearish setups"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Market Volatility Overview
        item {
            val vol = marketState.volatility
            TerminalPanel(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = AppStrings.tr("MARKET VOLATILITY & BREADTH"),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (vol != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = AppStrings.tr(vol.regimeLabel),
                                    style = MonoPriceLarge,
                                    color = when (vol.regimeLabel) {
                                        AppStrings.tr("HIGH") -> ShortCrimsonRed
                                        AppStrings.tr("ELEVATED") -> TerminalAmber
                                        AppStrings.tr("MODERATE") -> TerminalCyan
                                        else -> LongNeonGreen
                                    }
                                )
                                Text(
                                    text = AppStrings.tr("Avg 24h Range ${String.format(Locale.US, "%.2f%%", vol.averageRangePercent24h)}"),
                                    style = MonoLabelSmall,
                                    color = TextSecondary
                                )
                            }
                        } else {
                            Text(
                                text = AppStrings.tr("Unavailable"),
                                style = MonoPriceMedium,
                                color = TextMuted
                            )
                        }
                    }
                    if (vol != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = AppStrings.tr("${vol.advancingCount} UP / ${vol.decliningCount} DOWN"),
                                style = MonoLabelSmall,
                                color = if (vol.advancingCount >= vol.decliningCount) LongNeonGreen else ShortCrimsonRed
                            )
                            Text(
                                text = AppStrings.tr("Top ${vol.sampleSize} USDT pairs"),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                    }
                }
            }
        }

        // Strongest Current Opportunities
        item {
            SectionHeader(
                title = AppStrings.tr("Strongest Current Opportunities"),
                subtitle = AppStrings.tr("Verified completed-candle setups scoring >= 80/100"),
                trailing = {
                    OutlinedButton(
                        onClick = onOpenScanner,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(AppStrings.tr("Scanner"), style = MaterialTheme.typography.labelMedium, color = TerminalCyan)
                    }
                }
            )
        }

        if (strongestOpportunities.isEmpty()) {
            item {
                EmptyTerminalState(
                    icon = Icons.Default.Radar,
                    title = AppStrings.tr("No Qualified Signals Yet"),
                    description = AppStrings.tr("Run a live multi-exchange market scan to evaluate liquid USDT spot pairs across 5m, 15m, 1h, and 4h timeframes."),
                    action = {
                        Button(
                            onClick = onRunScan,
                            enabled = !scannerStatus.isRunning,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LongNeonGreen,
                                contentColor = TerminalObsidian
                            )
                        ) {
                            Text(if (scannerStatus.isRunning) AppStrings.tr("Scanning Exchanges...") else AppStrings.tr("Run Live Market Scan"))
                        }
                    }
                )
            }
        } else {
            items(strongestOpportunities, key = { it.id }) { signal ->
                SignalCompactCard(signal = signal, onClick = { onOpenSignal(signal) })
            }
        }

        // 6-Exchange Connection Status Matrix
        item {
            Spacer(modifier = Modifier.height(4.dp))
            SectionHeader(
                title = AppStrings.tr("Exchange Connectivity (6 Public Spot Feeds)"),
                subtitle = AppStrings.tr("No private keys • Read-only OHLCV & ticker endpoints")
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                exchangeHealth.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { health ->
                            ExchangeStatusCard(health = health, modifier = Modifier.weight(1f))
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Top Liquid Spot Movers
        if (marketState.topTickers.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                SectionHeader(
                    title = AppStrings.tr("Most Liquid USDT Spot Markets"),
                    subtitle = AppStrings.tr("Tap any pair to inspect live candlestick chart")
                )
            }
            items(marketState.topTickers.take(8), key = { AppStrings.tr("${it.exchange.id}:${it.symbol}") }) { ticker ->
                TerminalPanel(
                    modifier = Modifier.fillMaxWidth(),
                    padding = 12.dp,
                    onClick = { onOpenChartPair(ticker) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = Icons.Default.ShowChart,
                                contentDescription = ticker.symbol,
                                tint = TerminalCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Column {
                                Text(ticker.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(
                                    AppStrings.tr("${ticker.exchange.displayName} • Vol ${Formatters.formatCompactUsd(ticker.quoteVolume24h)}"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = AppStrings.tr("$${Formatters.formatPrice(ticker.lastPrice)}"),
                                style = MonoPriceMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = Formatters.formatPercent(ticker.priceChangePercent24h),
                                style = MonoLabelSmall,
                                color = if (ticker.priceChangePercent24h >= 0.0) LongNeonGreen else ShortCrimsonRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BenchmarkPriceCard(
    label: String,
    ticker: MarketTicker?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TerminalPanel(
        modifier = modifier,
        backgroundColor = TerminalNavyElevated,
        padding = 12.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            if (ticker != null) {
                TerminalTag(ticker.exchange.displayName, TerminalCyan)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (ticker != null) {
            Text(
                text = AppStrings.tr("$${Formatters.formatPrice(ticker.lastPrice)}"),
                style = MonoPriceLarge,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = Formatters.formatPercent(ticker.priceChangePercent24h),
                    style = MonoLabelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (ticker.priceChangePercent24h >= 0.0) LongNeonGreen else ShortCrimsonRed
                )
                Text(
                    text = AppStrings.tr("Vol ${Formatters.formatCompactUsd(ticker.quoteVolume24h)}"),
                    style = MonoLabelSmall,
                    color = TextMuted
                )
            }
        } else {
            Text(AppStrings.tr("Unavailable"), style = MonoPriceMedium, color = TextMuted)
            Text(AppStrings.tr("Awaiting live quote"), style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
    }
}

@Composable
fun SignalCompactCard(
    signal: TradingSignal,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TerminalPanel(
        modifier = modifier
            .fillMaxWidth()
            .testTag(AppStrings.tr("signal_card_${signal.id}")),
        onClick = onClick,
        padding = 13.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DirectionBadge(signal.direction)
                Column {
                    Text(
                        text = signal.symbol,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = AppStrings.tr("${signal.exchange.displayName} • ${signal.timeframe.code} • ${Formatters.formatRelativeAge(signal.createdAtMs)}"),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ScoreBadge(signal.score)
                StatusPill(signal.status)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PriceMiniStat(AppStrings.tr("ENTRY"), Formatters.formatPrice(signal.entryPrice), TextPrimary)
            PriceMiniStat(AppStrings.tr("SL"), Formatters.formatPrice(signal.stopLoss), ShortCrimsonRed)
            PriceMiniStat(AppStrings.tr("TP1"), Formatters.formatPrice(signal.takeProfit1), LongNeonGreen)
            PriceMiniStat(AppStrings.tr("R:R"), AppStrings.tr("1:${String.format(Locale.US, "%.1f", signal.riskRewardRatio)}"), TerminalCyan)
        }
    }
}

@Composable
private fun PriceMiniStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(value, style = MonoLabelSmall.copy(fontWeight = FontWeight.SemiBold), color = color)
    }
}

@Composable
private fun ExchangeStatusCard(health: ExchangeHealth, modifier: Modifier = Modifier) {
    TerminalPanel(modifier = modifier, padding = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ConnectionDot(health.state)
                Text(health.exchange.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            }
            Text(
                text = health.latencyMs?.let { AppStrings.tr("${it}ms") } ?: health.state.name,
                style = MonoLabelSmall,
                color = when (health.state) {
                    ConnectionState.CONNECTED -> LongNeonGreen
                    ConnectionState.DEGRADED -> TerminalAmber
                    ConnectionState.OFFLINE -> ShortCrimsonRed
                    ConnectionState.CHECKING -> TerminalCyan
                }
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (health.state == ConnectionState.CONNECTED) {
                AppStrings.tr("${health.liquidUsdtPairs} liquid / ${health.discoveredUsdtPairs} USDT")
            } else {
                health.errorMessage ?: AppStrings.tr("Checking public endpoint...")
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
            maxLines = 1
        )
    }
}
