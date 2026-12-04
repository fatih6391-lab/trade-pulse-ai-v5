package com.example.ui.screens

import com.example.localization.AppStrings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.ExchangeId
import com.example.domain.model.Timeframe
import com.example.ui.components.CandlestickChartView
import com.example.ui.components.ChartOverlayToggles
import com.example.ui.components.EmptyTerminalState
import com.example.ui.components.NoticeBanner
import com.example.ui.components.TerminalPanel
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.ChartUiState

private val QUICK_CHART_PAIRS = listOf(
    AppStrings.tr("BTC/USDT"), AppStrings.tr("ETH/USDT"), AppStrings.tr("SOL/USDT"), AppStrings.tr("BNB/USDT"), AppStrings.tr("XRP/USDT"), AppStrings.tr("ADA/USDT"), AppStrings.tr("DOGE/USDT"), AppStrings.tr("AVAX/USDT")
)

@Composable
fun ChartsScreen(
    state: ChartUiState,
    onSelectExchange: (ExchangeId) -> Unit,
    onSelectSymbol: (String) -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onToggleOverlay: ((ChartOverlayToggles) -> ChartOverlayToggles) -> Unit,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("charts_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Pair + Exchange + Refresh header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = AppStrings.tr("${state.symbol} • ${state.timeframe.code}"),
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = AppStrings.tr("${state.exchange.displayName} Spot • Drag to pan, tap bar for OHLCV crosshair"),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag(AppStrings.tr("chart_refresh_button"))
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TerminalCyan)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = AppStrings.tr("Reload chart"), tint = TextPrimary)
                    }
                }
            }
        }

        // Quick Pair Selector
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val pairs = if (state.symbol in QUICK_CHART_PAIRS) QUICK_CHART_PAIRS else listOf(state.symbol) + QUICK_CHART_PAIRS
                pairs.forEach { pair ->
                    ChartSelectorChip(
                        selected = state.symbol == pair,
                        label = pair,
                        accent = LongNeonGreen,
                        onClick = { onSelectSymbol(pair) }
                    )
                }
            }
        }

        // Exchange + Timeframe Selector Panel
        item {
            TerminalPanel(padding = 10.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Timeframe.entries.forEach { tf ->
                        ChartSelectorChip(
                            selected = state.timeframe == tf,
                            label = tf.code,
                            accent = TerminalCyan,
                            onClick = { onSelectTimeframe(tf) }
                        )
                    }
                    ExchangeId.entries.forEach { ex ->
                        ChartSelectorChip(
                            selected = state.exchange == ex,
                            label = ex.displayName,
                            accent = TextPrimary,
                            onClick = { onSelectExchange(ex) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                // Overlay Toggles
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChartSelectorChip(state.toggles.showEmas, AppStrings.tr("EMA 9/21/50/200"), TerminalCyan) {
                        onToggleOverlay { it.copy(showEmas = !it.showEmas) }
                    }
                    ChartSelectorChip(state.toggles.showBollinger, AppStrings.tr("BB(20)"), TerminalCyan) {
                        onToggleOverlay { it.copy(showBollinger = !it.showBollinger) }
                    }
                    ChartSelectorChip(state.toggles.showVwap, AppStrings.tr("VWAP"), TextPrimary) {
                        onToggleOverlay { it.copy(showVwap = !it.showVwap) }
                    }
                    ChartSelectorChip(state.toggles.showVolume, AppStrings.tr("Volume"), LongNeonGreen) {
                        onToggleOverlay { it.copy(showVolume = !it.showVolume) }
                    }
                    ChartSelectorChip(state.toggles.showRsi, AppStrings.tr("RSI(14)"), TerminalCyan) {
                        onToggleOverlay { it.copy(showRsi = !it.showRsi) }
                    }
                    ChartSelectorChip(state.toggles.showMacd, AppStrings.tr("MACD"), TerminalCyan) {
                        onToggleOverlay { it.copy(showMacd = !it.showMacd) }
                    }
                    if (state.overlay != null) {
                        ChartSelectorChip(state.toggles.showSignalLevels, AppStrings.tr("SL/TP Levels"), LongNeonGreen) {
                            onToggleOverlay { it.copy(showSignalLevels = !it.showSignalLevels) }
                        }
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            item {
                NoticeBanner(text = state.errorMessage, isError = !state.usingCachedData)
            }
        }

        // Candlestick + Indicator Chart View
        item {
            if (state.isLoading && state.candles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = TerminalCyan)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(AppStrings.tr("Fetching live OHLCV from ${state.exchange.displayName}..."), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            } else if (state.candles.isEmpty()) {
                EmptyTerminalState(
                    icon = Icons.Default.CandlestickChart,
                    title = AppStrings.tr("Chart Data Unavailable"),
                    description = AppStrings.tr("Could not load candles for ${state.symbol} on ${state.exchange.displayName}. Try switching exchange or refreshing.")
                )
            } else {
                CandlestickChartView(
                    candles = state.candles,
                    series = state.series,
                    overlay = state.overlay,
                    toggles = state.toggles
                )
            }
        }
    }
}

@Composable
private fun ChartSelectorChip(
    selected: Boolean,
    label: String,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MonoLabelSmall) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = TerminalNavy,
            labelColor = TextMuted,
            selectedContainerColor = accent.copy(alpha = 0.16f),
            selectedLabelColor = accent
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = TerminalBorder,
            selectedBorderColor = accent.copy(alpha = 0.55f)
        )
    )
}
