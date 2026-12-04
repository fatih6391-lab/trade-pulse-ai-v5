package com.example.ui.screens

import com.example.localization.AppStrings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.BacktestRunEntity
import com.example.domain.engine.PerformancePeriod
import com.example.domain.model.BacktestMetrics
import com.example.domain.model.ExchangeId
import com.example.domain.model.PerformanceWindowMetrics
import com.example.domain.model.Timeframe
import com.example.domain.util.Formatters
import com.example.ui.components.DirectionBadge
import com.example.ui.components.EmptyTerminalState
import com.example.ui.components.KpiTile
import com.example.ui.components.NoticeBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalPanel
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.BacktestUiState
import java.util.Locale

private val BACKTEST_SYMBOLS = listOf(AppStrings.tr("BTC/USDT"), AppStrings.tr("ETH/USDT"), AppStrings.tr("SOL/USDT"), AppStrings.tr("BNB/USDT"), AppStrings.tr("XRP/USDT"))

@Composable
fun PerformanceScreen(
    period: PerformancePeriod,
    metrics: PerformanceWindowMetrics,
    backtestState: BacktestUiState,
    backtestHistory: List<BacktestRunEntity>,
    onSelectPeriod: (PerformancePeriod) -> Unit,
    onUpdateBacktest: ((BacktestUiState) -> BacktestUiState) -> Unit,
    onRunBacktest: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("performance_screen"))
    ) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = TerminalNavy,
            contentColor = TerminalCyan,
            indicator = { positions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(positions[selectedTab]),
                    color = TerminalCyan
                )
            }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text(AppStrings.tr("Live Analytics"), style = MaterialTheme.typography.labelLarge) },
                modifier = Modifier.testTag(AppStrings.tr("perf_tab_analytics"))
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(AppStrings.tr("Historical Backtest"), style = MaterialTheme.typography.labelLarge) },
                modifier = Modifier.testTag(AppStrings.tr("perf_tab_backtest"))
            )
        }

        if (selectedTab == 0) {
            LiveAnalyticsTab(period = period, metrics = metrics, onSelectPeriod = onSelectPeriod)
        } else {
            HistoricalBacktestTab(
                state = backtestState,
                history = backtestHistory,
                onUpdate = onUpdateBacktest,
                onRun = onRunBacktest
            )
        }
    }
}

@Composable
private fun LiveAnalyticsTab(
    period: PerformancePeriod,
    metrics: PerformanceWindowMetrics,
    onSelectPeriod: (PerformancePeriod) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PerformancePeriod.entries.forEach { p ->
                    FilterChip(
                        selected = period == p,
                        onClick = { onSelectPeriod(p) },
                        label = { Text(AppStrings.tr(p.label), style = MonoLabelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = TerminalNavy,
                            labelColor = TextSecondary,
                            selectedContainerColor = TerminalCyan.copy(alpha = 0.16f),
                            selectedLabelColor = TerminalCyan
                        )
                    )
                }
            }
        }

        item {
            NoticeBanner(
                text = AppStrings.tr("Honest accounting: ${metrics.activeUnfinishedSignals} incomplete open signal(s) (ACTIVE / TP1 / TP2) are strictly excluded from win rate; closed R metrics include round-trip fees, spread & slippage."),
                isError = false
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KpiTile(
                    label = AppStrings.tr("Total Signals"),
                    value = AppStrings.tr("${metrics.totalSignals}"),
                    sublabel = AppStrings.tr("${metrics.closedSignals} resolved"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("Win Rate"),
                    value = if (metrics.closedSignals > 0) String.format(Locale.US, AppStrings.tr("%.1f%%"), metrics.winRatePercent) else AppStrings.tr("--"),
                    valueColor = if (metrics.winRatePercent >= 50.0) LongNeonGreen else TextPrimary,
                    sublabel = AppStrings.tr("${metrics.winningSignals}W / ${metrics.losingSignals}L"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KpiTile(
                    label = AppStrings.tr("Average R"),
                    value = if (metrics.closedSignals > 0) Formatters.formatRMultiple(metrics.averageRMultiple) else AppStrings.tr("--"),
                    valueColor = if (metrics.averageRMultiple >= 0.0) LongNeonGreen else ShortCrimsonRed,
                    sublabel = AppStrings.tr("Resolved outcomes"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("Max Drawdown"),
                    value = if (metrics.closedSignals > 0) AppStrings.tr("-${String.format(Locale.US, "%.2fR", metrics.maxDrawdownR)}") else AppStrings.tr("--"),
                    valueColor = ShortCrimsonRed,
                    sublabel = AppStrings.tr("${metrics.expiredSignals} expired"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (metrics.totalSignals == 0) {
            item {
                EmptyTerminalState(
                    icon = Icons.Default.Assessment,
                    title = AppStrings.tr("No Signal History in ${AppStrings.tr(period.label)} Window"),
                    description = AppStrings.tr("Run the Market Scanner to log live signals and automatically track real TP/SL outcomes, or switch to the Historical Backtest tab to validate strategy metrics immediately.")
                )
            }
        } else {
            item {
                SectionHeader(title = AppStrings.tr("Exchange Performance"))
                Spacer(modifier = Modifier.height(4.dp))
                TerminalPanel {
                    metrics.byExchange.forEach { (ex, perf) ->
                        PerformanceBreakdownRow(
                            label = ex.displayName,
                            total = perf.total,
                            wins = perf.wins,
                            losses = perf.losses,
                            winRate = perf.winRatePercent,
                            avgR = perf.averageR,
                            hasClosed = perf.closed > 0
                        )
                    }
                }
            }
            item {
                SectionHeader(title = AppStrings.tr("Timeframe Performance"))
                Spacer(modifier = Modifier.height(4.dp))
                TerminalPanel {
                    metrics.byTimeframe.forEach { (tf, perf) ->
                        PerformanceBreakdownRow(
                            label = tf.code,
                            total = perf.total,
                            wins = perf.wins,
                            losses = perf.losses,
                            winRate = perf.winRatePercent,
                            avgR = perf.averageR,
                            hasClosed = perf.closed > 0
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PerformanceBreakdownRow(
    label: String,
    total: Int,
    wins: Int,
    losses: Int,
    winRate: Double,
    avgR: Double,
    hasClosed: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.width(84.dp))
        Text(AppStrings.tr("$total sig"), style = MonoLabelSmall, color = TextSecondary)
        Text(AppStrings.tr("${wins}W/${losses}L"), style = MonoLabelSmall, color = TextSecondary)
        Text(
            text = if (hasClosed) String.format(Locale.US, AppStrings.tr("%.1f%%"), winRate) else AppStrings.tr("--"),
            style = MonoLabelSmall,
            color = if (hasClosed && winRate >= 50.0) LongNeonGreen else TextMuted
        )
        Text(
            text = if (hasClosed) Formatters.formatRMultiple(avgR) else AppStrings.tr("--"),
            style = MonoLabelSmall,
            color = if (hasClosed && avgR >= 0.0) LongNeonGreen else if (hasClosed) ShortCrimsonRed else TextMuted
        )
    }
    HorizontalDivider(color = TerminalBorder.copy(alpha = 0.5f))
}

@Composable
private fun HistoricalBacktestTab(
    state: BacktestUiState,
    history: List<BacktestRunEntity>,
    onUpdate: ((BacktestUiState) -> BacktestUiState) -> Unit,
    onRun: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TerminalPanel {
                Text(AppStrings.tr("CAUSAL HISTORICAL BACKTESTER"), style = MaterialTheme.typography.labelLarge, color = TerminalCyan)
                Text(
                    AppStrings.tr("Bar-by-bar simulation • Zero look-ahead • Includes ${state.feePercent}%/side fee, ${state.spreadPercent}% spread, ${state.slippagePercent}% slippage & 70/30 OOS split."),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(AppStrings.tr("PAIR"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BACKTEST_SYMBOLS.forEach { sym ->
                        FilterChip(
                            selected = state.symbol == sym,
                            onClick = { onUpdate { it.copy(symbol = sym) } },
                            label = { Text(sym, style = MonoLabelSmall) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(AppStrings.tr("EXCHANGE & TIMEFRAME"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExchangeId.entries.forEach { ex ->
                        FilterChip(
                            selected = state.exchange == ex,
                            onClick = { onUpdate { it.copy(exchange = ex) } },
                            label = { Text(ex.displayName, style = MonoLabelSmall) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Timeframe.entries.forEach { tf ->
                        FilterChip(
                            selected = state.timeframe == tf,
                            onClick = { onUpdate { it.copy(timeframe = tf) } },
                            label = { Text(tf.code, style = MonoLabelSmall) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onRun,
                    enabled = !state.isRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LongNeonGreen,
                        contentColor = TerminalObsidian
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(AppStrings.tr("run_backtest_button"))
                ) {
                    if (state.isRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TerminalObsidian)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(AppStrings.tr("Simulating Real Historical Candles..."))
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(AppStrings.tr("Run Out-of-Sample Backtest"))
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            item { NoticeBanner(text = state.errorMessage, isError = true) }
        }

        state.result?.let { res ->
            item {
                SectionHeader(
                    title = AppStrings.tr("Backtest Results (${res.candlesAnalyzed} Real Candles)"),
                    subtitle = AppStrings.tr("${res.config.exchange.displayName} ${res.config.symbol} ${res.config.timeframe.code} • Min Score ${res.config.minScore}")
                )
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiTile(
                        label = AppStrings.tr("Win Rate"),
                        value = String.format(Locale.US, AppStrings.tr("%.1f%%"), res.overall.winRatePercent),
                        valueColor = if (res.overall.winRatePercent >= 50.0) LongNeonGreen else TerminalAmber,
                        sublabel = AppStrings.tr("${res.overall.winningTrades}W / ${res.overall.losingTrades}L"),
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = AppStrings.tr("Profit Factor"),
                        value = String.format(Locale.US, AppStrings.tr("%.2f"), res.overall.profitFactor),
                        valueColor = if (res.overall.profitFactor >= 1.2) LongNeonGreen else ShortCrimsonRed,
                        sublabel = AppStrings.tr("${res.overall.totalTrades} trades"),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiTile(
                        label = AppStrings.tr("Average R"),
                        value = Formatters.formatRMultiple(res.overall.averageR),
                        valueColor = if (res.overall.averageR >= 0.0) LongNeonGreen else ShortCrimsonRed,
                        sublabel = AppStrings.tr("Net ${Formatters.formatRMultiple(res.overall.netR)}"),
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = AppStrings.tr("Max Drawdown"),
                        value = AppStrings.tr("-${String.format(Locale.US, "%.2fR", res.overall.maxDrawdownR)}"),
                        valueColor = ShortCrimsonRed,
                        sublabel = AppStrings.tr("Fee & slip adjusted"),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Equity Curve Canvas
            item {
                TerminalPanel {
                    Text(AppStrings.tr("CUMULATIVE R EQUITY CURVE"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Spacer(modifier = Modifier.height(8.dp))
                    EquityCurveCanvas(curve = res.equityCurveR)
                }
            }

            // In-Sample vs Out-of-Sample & Long vs Short comparison
            item {
                TerminalPanel {
                    Text(AppStrings.tr("VALIDATION & DIRECTION SPLIT"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Spacer(modifier = Modifier.height(6.dp))
                    MetricComparisonRow(AppStrings.tr("In-Sample (70%)"), res.inSample)
                    MetricComparisonRow(AppStrings.tr("Out-of-Sample (30%)"), res.outOfSample)
                    MetricComparisonRow(AppStrings.tr("LONG Trades"), res.longMetrics)
                    MetricComparisonRow(AppStrings.tr("SHORT Trades"), res.shortMetrics)
                }
            }

            if (res.trades.isNotEmpty()) {
                item { SectionHeader(title = AppStrings.tr("Simulated Trades (${res.trades.size})")) }
                items(res.trades.take(15)) { trade ->
                    TerminalPanel(padding = 10.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                DirectionBadge(trade.direction)
                                Column {
                                    Text(
                                        AppStrings.tr("${trade.exitReason} • Score ${trade.score}${if (trade.isOutOfSample) " • OOS" else " • IS"}"),
                                        style = MonoLabelSmall,
                                        color = TextPrimary
                                    )
                                    Text(
                                        AppStrings.tr("In ${Formatters.formatPrice(trade.entryPrice)} -> Out ${Formatters.formatPrice(trade.exitPrice)}"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextMuted
                                    )
                                }
                            }
                            Text(
                                text = Formatters.formatRMultiple(trade.netRMultiple),
                                style = MonoPriceMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (trade.netRMultiple >= 0.0) LongNeonGreen else ShortCrimsonRed
                            )
                        }
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item { SectionHeader(title = AppStrings.tr("Saved Backtest Runs")) }
            items(history.take(5), key = { it.id }) { run ->
                TerminalPanel(padding = 10.dp) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(AppStrings.tr("${run.exchangeId.uppercase()} ${run.symbol} (${run.timeframe})"), style = MonoLabelSmall, color = TextPrimary)
                        Text(
                            AppStrings.tr("WR ${String.format(Locale.US, "%.1f%%", run.winRatePercent)} | PF ${String.format(Locale.US, "%.2f", run.profitFactor)} | ${run.totalTrades}T"),
                            style = MonoLabelSmall,
                            color = TerminalCyan
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricComparisonRow(label: String, m: BacktestMetrics) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.width(135.dp))
        Text(AppStrings.tr("${m.totalTrades}T"), style = MonoLabelSmall, color = TextPrimary)
        Text(String.format(Locale.US, AppStrings.tr("%.1f%%"), m.winRatePercent), style = MonoLabelSmall, color = TerminalCyan)
        Text(
            Formatters.formatRMultiple(m.averageR),
            style = MonoLabelSmall,
            color = if (m.averageR >= 0.0) LongNeonGreen else ShortCrimsonRed
        )
    }
    HorizontalDivider(color = TerminalBorder.copy(alpha = 0.5f))
}

@Composable
private fun EquityCurveCanvas(curve: List<Double>) {
    val minVal = (curve.minOrNull() ?: 0.0).coerceAtMost(0.0)
    val maxVal = (curve.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    val span = (maxVal - minVal).coerceAtLeast(0.5)
    val endPositive = (curve.lastOrNull() ?: 0.0) >= 0.0
    val lineColor = if (endPositive) LongNeonGreen else ShortCrimsonRed

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(TerminalNavySubtle)
            .padding(8.dp)
    ) {
        val zeroY = size.height - ((0.0 - minVal) / span).toFloat() * size.height
        drawLine(TerminalBorder, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.2f)
        if (curve.size < 2) return@Canvas

        val stepX = size.width / (curve.size - 1).toFloat()
        val path = Path()
        curve.forEachIndexed { idx, v ->
            val x = idx * stepX
            val y = (size.height - ((v - minVal) / span).toFloat() * size.height).coerceIn(0f, size.height)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 2.4f))
    }
}
