package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.example.data.local.BacktestRunEntity
import com.example.domain.engine.PerformancePeriod
import com.example.domain.model.BacktestMetrics
import com.example.domain.model.ExchangeId
import com.example.domain.model.GroupPerformance
import com.example.domain.model.PerformanceWindowMetrics
import com.example.domain.model.Timeframe
import com.example.domain.util.Formatters
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.ChoiceChip
import com.example.ui.design.GhostButton
import com.example.ui.design.InfoBanner
import com.example.ui.design.KeyValueRow
import com.example.ui.design.MeterBar
import com.example.ui.design.PrimaryButton
import com.example.ui.design.SectionTitle
import com.example.ui.design.Segmented
import com.example.ui.design.SliderRow
import com.example.ui.design.StatTile
import com.example.ui.theme.Accent
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.BacktestUiState

private val BACKTEST_SYMBOLS = listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "BNB/USDT", "XRP/USDT")
private const val REPORT_URL = "https://github.com/fatih6391-lab/trade-pulse-ai-v5/blob/main/reports/backtest-latest.md"

private fun pct(v: Double) = "%" + String.format(java.util.Locale.US, "%.1f", v)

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
    val uri = LocalUriHandler.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Segmented(
                options = PerformancePeriod.entries.toList(),
                selected = period,
                label = {
                    when (it) {
                        PerformancePeriod.DAILY -> "Gün"
                        PerformancePeriod.WEEKLY -> "Hafta"
                        PerformancePeriod.MONTHLY -> "Ay"
                        PerformancePeriod.ALL -> "Tümü"
                    }
                },
                onSelect = onSelectPeriod
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    "Kazanma oranı",
                    if (metrics.closedSignals > 0) pct(metrics.winRatePercent) else "—",
                    Modifier.weight(1f),
                    valueColor = if (metrics.winRatePercent >= 50) LongNeonGreen else TerminalAmber,
                    hint = "${metrics.winningSignals} K / ${metrics.losingSignals} Z"
                )
                StatTile(
                    "Ortalama R",
                    if (metrics.closedSignals > 0) Formatters.formatRMultiple(metrics.averageRMultiple) else "—",
                    Modifier.weight(1f),
                    valueColor = if (metrics.averageRMultiple >= 0) LongNeonGreen else ShortCrimsonRed,
                    hint = "işlem başına"
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Toplam", "${metrics.totalSignals}", Modifier.weight(1f))
                StatTile("Açık", "${metrics.activeUnfinishedSignals}", Modifier.weight(1f), valueColor = Accent)
                StatTile("Maks. düşüş", Formatters.formatRMultiple(-metrics.maxDrawdownR), Modifier.weight(1f), valueColor = ShortCrimsonRed)
            }
        }
        item {
            InfoBanner(
                "Açık sinyaller ve TP1/TP2'de bekleyenler kazanma oranına sayılmaz; sadece kapanmış işlemler sayılır.",
                color = TextSecondary
            )
        }

        if (metrics.byTimeframe.isNotEmpty()) {
            item { SectionTitle("Periyoda göre") }
            item {
                AppCard {
                    metrics.byTimeframe.entries.sortedBy { it.key.ordinal }.forEach { (tf, g) -> GroupRow(tf.code, g) }
                }
            }
        }
        if (metrics.byExchange.isNotEmpty()) {
            item { SectionTitle("Borsaya göre") }
            item {
                AppCard {
                    metrics.byExchange.entries.sortedByDescending { it.value.total }.forEach { (ex, g) -> GroupRow(ex.displayName, g) }
                }
            }
        }

        item { SectionTitle("Backtest", subtitle = "Puanlama geçmişte işe yarıyor muydu?") }
        item {
            AppCard {
                Text("Uzun dönem raporu (önerilen)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                    "GitHub'da 10 coin × 3 periyot × 1-2 yıllık gerçek OKX verisiyle, eğitim/test ayrımlı backtest çalışır. Rapor her güncellemede yenilenir.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                GhostButton(
                    "Raporu aç",
                    onClick = { runCatching { uri.openUri(REPORT_URL) } },
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        item {
            AppCard {
                Text("Hızlı test (telefonda, son 500 mum)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    BACKTEST_SYMBOLS.forEach { sym ->
                        ChoiceChip(sym.removeSuffix("/USDT"), backtestState.symbol == sym, { onUpdateBacktest { it.copy(symbol = sym) } })
                    }
                }
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    Timeframe.entries.forEach { tf ->
                        ChoiceChip(tf.code, backtestState.timeframe == tf, { onUpdateBacktest { it.copy(timeframe = tf) } })
                    }
                }
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    listOf(ExchangeId.OKX, ExchangeId.BINANCE, ExchangeId.BYBIT).forEach { ex ->
                        ChoiceChip(ex.displayName, backtestState.exchange == ex, { onUpdateBacktest { it.copy(exchange = ex) } })
                    }
                }
                SliderRow(
                    title = "En düşük puan",
                    value = backtestState.minScore.toFloat(),
                    range = 60f..95f,
                    steps = 34,
                    valueText = "${backtestState.minScore}",
                    onValueChange = { v -> onUpdateBacktest { it.copy(minScore = v.toInt()) } }
                )
                PrimaryButton(
                    if (backtestState.isRunning) "Çalışıyor…" else "Testi çalıştır",
                    onClick = onRunBacktest,
                    icon = Icons.Filled.Science,
                    enabled = !backtestState.isRunning,
                    modifier = Modifier.fillMaxWidth()
                )
                backtestState.errorMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = TerminalAmber)
                }
            }
        }
        backtestState.result?.let { r ->
            item {
                AppCard {
                    Text("Sonuç · ${r.candlesAnalyzed} mum", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Spacer(Modifier.height(8.dp))
                    if (r.equityCurveR.size >= 2) {
                        EquityCurve(r.equityCurveR)
                        Spacer(Modifier.height(10.dp))
                    }
                    MetricsBlock("Tümü", r.overall)
                    MetricsBlock("Eğitim dönemi", r.inSample)
                    MetricsBlock("Test dönemi (görülmemiş)", r.outOfSample)
                    MetricsBlock("Sadece LONG", r.longMetrics)
                    MetricsBlock("Sadece SHORT", r.shortMetrics)
                    Text(
                        "500 mum küçük bir örnek; kararlar için GitHub raporuna bakın.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
            }
        }
        if (backtestHistory.isNotEmpty()) {
            item { SectionTitle("Geçmiş testler") }
            items(backtestHistory.take(10), key = { it.id }) { run ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${run.symbol} · ${run.timeframe} · ${run.minScore}+", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(Formatters.formatTimestampShort(run.executedAtMs), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${run.totalTrades} işlem · ${pct(run.winRatePercent)}", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            Text(
                                "ort. " + Formatters.formatRMultiple(run.averageR),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (run.averageR >= 0) LongNeonGreen else ShortCrimsonRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(label: String, g: GroupPerformance) {
    MeterBar(
        label = "$label · ${g.closed} kapanan",
        value = g.winRatePercent.toFloat(),
        max = 100f,
        color = if (g.averageR >= 0) LongNeonGreen else ShortCrimsonRed,
        valueText = if (g.closed > 0) "${pct(g.winRatePercent)} · ${Formatters.formatRMultiple(g.averageR)}" else "—"
    )
}

@Composable
private fun MetricsBlock(title: String, m: BacktestMetrics) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = Accent)
        KeyValueRow("İşlem / kazanma", "${m.totalTrades} · ${pct(m.winRatePercent)}")
        KeyValueRow("Ortalama R", Formatters.formatRMultiple(m.averageR), if (m.averageR >= 0) LongNeonGreen else ShortCrimsonRed)
        KeyValueRow("Net R / kâr faktörü", "${Formatters.formatRMultiple(m.netR)} · ${String.format(java.util.Locale.US, "%.2f", m.profitFactor)}")
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun EquityCurve(points: List<Double>) {
    val min = points.minOrNull() ?: 0.0
    val max = points.maxOrNull() ?: 0.0
    val range = (max - min).takeIf { it > 1e-9 } ?: 1.0
    val end = points.last()
    val color = if (end >= 0) LongNeonGreen else ShortCrimsonRed
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
    ) {
        val stepX = size.width / (points.size - 1).coerceAtLeast(1)
        fun y(v: Double) = (size.height - ((v - min) / range * size.height)).toFloat()
        val zeroY = y(0.0).coerceIn(0f, size.height)
        drawLine(TerminalBorder, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 2f)
        val path = Path()
        points.forEachIndexed { i, v ->
            val x = i * stepX
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, color, style = Stroke(width = 5f))
    }
}
