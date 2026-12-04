package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.ExchangeId
import com.example.domain.model.Timeframe
import com.example.domain.util.Formatters
import com.example.ui.components.CandlestickChartView
import com.example.ui.components.ChartOverlayToggles
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.ChoiceChip
import com.example.ui.design.EmptyState
import com.example.ui.design.IconCircle
import com.example.ui.design.InfoBanner
import com.example.ui.design.NumLarge
import com.example.ui.design.Pill
import com.example.ui.design.Segmented
import com.example.ui.theme.Accent
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalGold
import com.example.ui.theme.TerminalViolet
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.ChartUiState

private val QUICK_CHART_PAIRS = listOf(
    "BTC/USDT", "ETH/USDT", "SOL/USDT", "BNB/USDT", "XRP/USDT", "ADA/USDT", "DOGE/USDT", "AVAX/USDT", "LINK/USDT"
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
            .testTag("charts_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val last = state.candles.lastOrNull()
            val first = state.candles.firstOrNull()
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(state.symbol, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                        Text(
                            "${state.exchange.displayName} · ${state.timeframe.code}" + if (state.usingCachedData) " · önbellek" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp, color = Accent)
                    } else {
                        IconCircle(Icons.Filled.Refresh, Accent, onClick = onRefresh, modifier = Modifier.testTag("chart_refresh_button"))
                    }
                }
                if (last != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Formatters.formatPrice(last.close), style = NumLarge, color = TextPrimary)
                        if (first != null && first.open > 0) {
                            val pct = (last.close - first.open) / first.open * 100.0
                            Spacer(Modifier.size(10.dp))
                            Pill(Formatters.formatPercent(pct) + " · görünen dönem", if (pct >= 0) LongNeonGreen else ShortCrimsonRed)
                        }
                    }
                }
            }
        }
        item {
            ChipRow {
                val pairs = if (state.symbol in QUICK_CHART_PAIRS) QUICK_CHART_PAIRS else listOf(state.symbol) + QUICK_CHART_PAIRS
                pairs.forEach { pair ->
                    ChoiceChip(pair.removeSuffix("/USDT"), state.symbol == pair, { onSelectSymbol(pair) })
                }
            }
        }
        item {
            Segmented(
                options = Timeframe.entries.toList(),
                selected = state.timeframe,
                label = { it.code },
                onSelect = onSelectTimeframe
            )
        }
        item {
            ChipRow {
                ExchangeId.entries.forEach { ex ->
                    ChoiceChip(ex.displayName, state.exchange == ex, { onSelectExchange(ex) }, color = TerminalCyan)
                }
            }
        }
        state.errorMessage?.let { err ->
            item { InfoBanner(err, color = TerminalAmber) }
        }
        item {
            AppCard(contentPadding = PaddingValues(8.dp)) {
                if (state.candles.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.CandlestickChart,
                        title = if (state.isLoading) "Grafik yükleniyor…" else "Veri yok",
                        message = "Mumlar borsadan alınıyor. İnternet bağlantısını kontrol edin."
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
        item {
            Text("Göstergeler", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            val t = state.toggles
            ChipRow {
                ChoiceChip("EMA", t.showEmas, { onToggleOverlay { it.copy(showEmas = !it.showEmas) } }, color = TerminalGold)
                ChoiceChip("VWAP", t.showVwap, { onToggleOverlay { it.copy(showVwap = !it.showVwap) } }, color = TerminalViolet)
                ChoiceChip("Bollinger", t.showBollinger, { onToggleOverlay { it.copy(showBollinger = !it.showBollinger) } }, color = TerminalCyan)
                ChoiceChip("Hacim", t.showVolume, { onToggleOverlay { it.copy(showVolume = !it.showVolume) } })
                ChoiceChip("RSI", t.showRsi, { onToggleOverlay { it.copy(showRsi = !it.showRsi) } }, color = TerminalViolet)
                ChoiceChip("MACD", t.showMacd, { onToggleOverlay { it.copy(showMacd = !it.showMacd) } }, color = TerminalAmber)
                ChoiceChip("Sinyal seviyeleri", t.showSignalLevels, { onToggleOverlay { it.copy(showSignalLevels = !it.showSignalLevels) } }, color = LongNeonGreen)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Grafiği kaydırmak için sürükleyin, mum ayrıntısı için dokunun.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
