package com.example.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import com.example.localization.AppStrings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.ChartIndicatorSeries
import com.example.domain.model.Candle
import com.example.domain.util.Formatters
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalGold
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TerminalViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ChartSignalOverlay(
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double
)

data class ChartOverlayToggles(
    val showEmas: Boolean = true,
    val showBollinger: Boolean = false,
    val showVwap: Boolean = true,
    val showVolume: Boolean = true,
    val showRsi: Boolean = true,
    val showMacd: Boolean = true,
    val showSignalLevels: Boolean = true
)

/**
 * Institutional Candlestick Chart with synchronized pan, crosshair tap inspection,
 * EMA 9/21/50/200, Bollinger Bands, VWAP, Entry/SL/TP1-TP3 horizontal lines,
 * Volume histogram, RSI(14), and MACD(12,26,9) sub-panes.
 */
@Composable
fun CandlestickChartView(
    candles: List<Candle>,
    series: ChartIndicatorSeries?,
    overlay: ChartSignalOverlay?,
    toggles: ChartOverlayToggles,
    visibleBars: Int = 64,
    modifier: Modifier = Modifier
) {
    if (candles.isEmpty()) return

    val totalBars = candles.size
    val clampedVisible = visibleBars.coerceIn(24, min(140, totalBars))
    var scrollOffsetBars by remember(totalBars, clampedVisible) { mutableFloatStateOf(0f) }
    var inspectedIndex by remember(totalBars) { mutableStateOf<Int?>(null) }

    val maxOffset = (totalBars - clampedVisible).coerceAtLeast(0).toFloat()
    val endIndex = (totalBars - scrollOffsetBars.roundToInt()).coerceIn(clampedVisible, totalBars)
    val startIndex = (endIndex - clampedVisible).coerceAtLeast(0)
    val visibleCandles = candles.subList(startIndex, endIndex)
    val activeIdx = (inspectedIndex?.coerceIn(startIndex, endIndex - 1)) ?: (endIndex - 1)
    val activeCandle = candles[activeIdx]

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TerminalNavy)
            .border(1.dp, TerminalBorder, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        // Live OHLCV Crosshair Telemetry Strip
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = Formatters.formatTimestampShort(activeCandle.openTimeMs),
                style = MonoLabelSmall,
                color = TextMuted
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(AppStrings.tr("O ${Formatters.formatPrice(activeCandle.open)}"), style = MonoLabelSmall, color = TextSecondary)
                Text(AppStrings.tr("H ${Formatters.formatPrice(activeCandle.high)}"), style = MonoLabelSmall, color = LongNeonGreen)
                Text(AppStrings.tr("L ${Formatters.formatPrice(activeCandle.low)}"), style = MonoLabelSmall, color = ShortCrimsonRed)
                Text(
                    AppStrings.tr("C ${Formatters.formatPrice(activeCandle.close)}"),
                    style = MonoLabelSmall.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
            }
        }

        if (toggles.showEmas && series != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LegendChip(AppStrings.tr("EMA9"), series.ema9.getOrNull(activeIdx), TerminalCyan)
                LegendChip(AppStrings.tr("EMA21"), series.ema21.getOrNull(activeIdx), TerminalAmber)
                LegendChip(AppStrings.tr("EMA50"), series.ema50.getOrNull(activeIdx), TerminalViolet)
                LegendChip(AppStrings.tr("EMA200"), series.ema200.getOrNull(activeIdx), TerminalGold)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Main Price + Overlays + Signal Levels Canvas
        var minPrice = visibleCandles.minOf { it.low }
        var maxPrice = visibleCandles.maxOf { it.high }
        if (toggles.showSignalLevels && overlay != null) {
            minPrice = min(minPrice, min(overlay.stopLoss, min(overlay.entryPrice, overlay.tp3)))
            maxPrice = max(maxPrice, max(overlay.stopLoss, max(overlay.entryPrice, overlay.tp3)))
        }
        val pricePad = ((maxPrice - minPrice) * 0.08).coerceAtLeast(maxPrice * 0.002)
        val plotMin = minPrice - pricePad
        val plotMax = maxPrice + pricePad
        val plotRange = (plotMax - plotMin).coerceAtLeast(1e-9)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(TerminalNavySubtle)
                .border(1.dp, TerminalBorder.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                .pointerInput(totalBars, clampedVisible) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        val barWidth = size.width.toFloat() / clampedVisible.coerceAtLeast(1)
                        val deltaBars = dragAmount / barWidth.coerceAtLeast(1f)
                        scrollOffsetBars = (scrollOffsetBars + deltaBars).coerceIn(0f, maxOffset)
                    }
                }
                .pointerInput(startIndex, endIndex) {
                    detectTapGestures { offset ->
                        val count = (endIndex - startIndex).coerceAtLeast(1)
                        val relIdx = ((offset.x / size.width.toFloat()) * count).toInt()
                            .coerceIn(0, count - 1)
                        inspectedIndex = startIndex + relIdx
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 8.dp, horizontal = 6.dp)) {
                val count = visibleCandles.size
                if (count == 0) return@Canvas
                val stepX = size.width / count.toFloat()
                val bodyWidth = (stepX * 0.66f).coerceIn(2f, 14f)

                fun priceToY(p: Double): Float {
                    return (size.height - ((p - plotMin) / plotRange).toFloat() * size.height)
                        .coerceIn(0f, size.height)
                }

                // Horizontal grid lines
                for (g in 0..4) {
                    val y = size.height * (g / 4f)
                    drawLine(
                        color = TerminalBorder.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f
                    )
                }

                // Bollinger Bands fill / outlines
                if (toggles.showBollinger && series != null) {
                    drawSeriesLine(series.bbUpper, startIndex, endIndex, stepX, ::priceToY, TerminalCyan.copy(alpha = 0.38f), 1.2f)
                    drawSeriesLine(series.bbLower, startIndex, endIndex, stepX, ::priceToY, TerminalCyan.copy(alpha = 0.38f), 1.2f)
                }

                // Candlesticks
                for (i in 0 until count) {
                    val c = visibleCandles[i]
                    val centerX = i * stepX + stepX / 2f
                    val color = if (c.isBullish) LongNeonGreen else ShortCrimsonRed
                    val yHigh = priceToY(c.high)
                    val yLow = priceToY(c.low)
                    val yOpen = priceToY(c.open)
                    val yClose = priceToY(c.close)

                    // Wick
                    drawLine(
                        color = color,
                        start = Offset(centerX, yHigh),
                        end = Offset(centerX, yLow),
                        strokeWidth = 1.6f
                    )
                    // Body
                    val topY = min(yOpen, yClose)
                    val heightY = max(abs(yClose - yOpen), 1.5f)
                    drawRect(
                        color = color,
                        topLeft = Offset(centerX - bodyWidth / 2f, topY),
                        size = Size(bodyWidth, heightY)
                    )
                }

                // Moving averages & VWAP
                if (series != null) {
                    if (toggles.showEmas) {
                        drawSeriesLine(series.ema9, startIndex, endIndex, stepX, ::priceToY, TerminalCyan, 1.8f)
                        drawSeriesLine(series.ema21, startIndex, endIndex, stepX, ::priceToY, TerminalAmber, 1.8f)
                        drawSeriesLine(series.ema50, startIndex, endIndex, stepX, ::priceToY, TerminalViolet, 2.0f)
                        drawSeriesLine(series.ema200, startIndex, endIndex, stepX, ::priceToY, TerminalGold, 2.2f)
                    }
                    if (toggles.showVwap) {
                        drawSeriesLine(
                            series.vwap,
                            startIndex,
                            endIndex,
                            stepX,
                            ::priceToY,
                            Color.White.copy(alpha = 0.7f),
                            1.5f,
                            dashed = true
                        )
                    }
                }

                // Signal Entry / SL / TP1 / TP2 / TP3 horizontal levels
                if (toggles.showSignalLevels && overlay != null) {
                    drawLevelLine(priceToY(overlay.entryPrice), TerminalCyan, dashed = false)
                    drawLevelLine(priceToY(overlay.stopLoss), ShortCrimsonRed, dashed = true)
                    drawLevelLine(priceToY(overlay.tp1), LongNeonGreen.copy(alpha = 0.7f), dashed = true)
                    drawLevelLine(priceToY(overlay.tp2), LongNeonGreen.copy(alpha = 0.85f), dashed = true)
                    drawLevelLine(priceToY(overlay.tp3), LongNeonGreen, dashed = false)
                }

                // Inspected crosshair vertical line
                val relActive = activeIdx - startIndex
                if (relActive in 0 until count) {
                    val cx = relActive * stepX + stepX / 2f
                    drawLine(
                        color = TextSecondary.copy(alpha = 0.45f),
                        start = Offset(cx, 0f),
                        end = Offset(cx, size.height),
                        strokeWidth = 1.2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                }
            }

            // Right-side min / mid / max price labels
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp, top = 6.dp, bottom = 6.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                PriceAxisTag(Formatters.formatPrice(plotMax))
                PriceAxisTag(Formatters.formatPrice((plotMax + plotMin) / 2.0))
                PriceAxisTag(Formatters.formatPrice(plotMin))
            }
        }

        // Signal Level Legend if active
        if (toggles.showSignalLevels && overlay != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(AppStrings.tr("ENTRY ${Formatters.formatPrice(overlay.entryPrice)}"), style = MonoLabelSmall, color = TerminalCyan)
                Text(AppStrings.tr("SL ${Formatters.formatPrice(overlay.stopLoss)}"), style = MonoLabelSmall, color = ShortCrimsonRed)
                Text(AppStrings.tr("TP1 ${Formatters.formatPrice(overlay.tp1)}"), style = MonoLabelSmall, color = LongNeonGreen)
                Text(AppStrings.tr("TP3 ${Formatters.formatPrice(overlay.tp3)}"), style = MonoLabelSmall, color = LongNeonGreen)
            }
        }

        // Volume Pane
        if (toggles.showVolume) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = AppStrings.tr("VOLUME (${Formatters.formatCompactUsd(activeCandle.volume * activeCandle.close)})"),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
            Spacer(modifier = Modifier.height(4.dp))
            val maxVol = visibleCandles.maxOf { it.volume }.coerceAtLeast(1e-9)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(TerminalNavySubtle)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                val stepX = size.width / visibleCandles.size.toFloat()
                val bw = (stepX * 0.65f).coerceIn(2f, 12f)
                for (i in visibleCandles.indices) {
                    val c = visibleCandles[i]
                    val h = ((c.volume / maxVol).toFloat() * size.height).coerceAtLeast(1f)
                    val color = if (c.isBullish) LongNeonGreen.copy(alpha = 0.55f) else ShortCrimsonRed.copy(alpha = 0.55f)
                    drawRect(
                        color = color,
                        topLeft = Offset(i * stepX + (stepX - bw) / 2f, size.height - h),
                        size = Size(bw, h)
                    )
                }
            }
        }

        // RSI(14) Sub-Pane
        if (toggles.showRsi && series != null) {
            Spacer(modifier = Modifier.height(8.dp))
            val rsiVal = series.rsi14.getOrNull(activeIdx)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(AppStrings.tr("RSI (14)"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Text(
                    text = if (rsiVal != null && !rsiVal.isNaN()) String.format(Locale.US, AppStrings.tr("%.2f"), rsiVal) else AppStrings.tr("--"),
                    style = MonoLabelSmall,
                    color = TerminalViolet
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(TerminalNavySubtle)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                val y70 = size.height * 0.30f
                val y30 = size.height * 0.70f
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                drawLine(ShortCrimsonRed.copy(alpha = 0.4f), Offset(0f, y70), Offset(size.width, y70), 1f, pathEffect = dash)
                drawLine(LongNeonGreen.copy(alpha = 0.4f), Offset(0f, y30), Offset(size.width, y30), 1f, pathEffect = dash)

                val stepX = size.width / visibleCandles.size.toFloat()
                drawSeriesLine(
                    values = series.rsi14,
                    startIdx = startIndex,
                    endIdx = endIndex,
                    stepX = stepX,
                    mapY = { v -> (size.height - (v.coerceIn(0.0, 100.0) / 100.0).toFloat() * size.height) },
                    color = TerminalViolet,
                    strokeWidth = 2f
                )
            }
        }

        // MACD (12, 26, 9) Sub-Pane
        if (toggles.showMacd && series != null) {
            Spacer(modifier = Modifier.height(8.dp))
            val mLine = series.macdLine.getOrNull(activeIdx)
            val mSig = series.macdSignal.getOrNull(activeIdx)
            val mHist = series.macdHistogram.getOrNull(activeIdx)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(AppStrings.tr("MACD (12, 26, 9)"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Text(
                    text = if (mHist != null && !mHist.isNaN()) {
                        AppStrings.tr("L ${String.format(Locale.US, "%.3f", mLine ?: 0.0)}  S ${String.format(Locale.US, "%.3f", mSig ?: 0.0)}")
                    } else AppStrings.tr("--"),
                    style = MonoLabelSmall,
                    color = TerminalCyan
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val macdSliceMax = (startIndex until endIndex).maxOfOrNull { idx ->
                max(
                    abs(series.macdLine[idx].takeIf { !it.isNaN() } ?: 0.0),
                    max(
                        abs(series.macdSignal[idx].takeIf { !it.isNaN() } ?: 0.0),
                        abs(series.macdHistogram[idx].takeIf { !it.isNaN() } ?: 0.0)
                    )
                )
            }?.coerceAtLeast(1e-9) ?: 1.0

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(TerminalNavySubtle)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                val zeroY = size.height / 2f
                drawLine(TerminalBorder, Offset(0f, zeroY), Offset(size.width, zeroY), 1f)
                val stepX = size.width / visibleCandles.size.toFloat()
                val bw = (stepX * 0.55f).coerceIn(2f, 10f)

                fun mapMacdY(v: Double): Float =
                    (zeroY - (v / macdSliceMax).toFloat() * (size.height * 0.45f)).coerceIn(0f, size.height)

                for (i in 0 until visibleCandles.size) {
                    val hVal = series.macdHistogram[startIndex + i]
                    if (hVal.isNaN()) continue
                    val y = mapMacdY(hVal)
                    val top = min(y, zeroY)
                    val h = abs(y - zeroY).coerceAtLeast(1f)
                    drawRect(
                        color = if (hVal >= 0.0) LongNeonGreen.copy(alpha = 0.55f) else ShortCrimsonRed.copy(alpha = 0.55f),
                        topLeft = Offset(i * stepX + (stepX - bw) / 2f, top),
                        size = Size(bw, h)
                    )
                }
                drawSeriesLine(series.macdLine, startIndex, endIndex, stepX, ::mapMacdY, TerminalCyan, 1.6f)
                drawSeriesLine(series.macdSignal, startIndex, endIndex, stepX, ::mapMacdY, TerminalAmber, 1.5f)
            }
        }
    }
}

@Composable
private fun LegendChip(label: String, value: Double?, color: Color) {
    val txt = if (value != null && !value.isNaN()) AppStrings.tr("$label ${Formatters.formatPrice(value)}") else AppStrings.tr("$label --")
    Text(text = txt, style = MonoLabelSmall, color = color)
}

@Composable
private fun PriceAxisTag(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(TerminalNavy.copy(alpha = 0.85f))
            .padding(horizontal = 4.dp, vertical = 1.dp)
    ) {
        Text(text = text, style = MonoLabelSmall, color = TextSecondary)
    }
}

private fun DrawScope.drawSeriesLine(
    values: DoubleArray,
    startIdx: Int,
    endIdx: Int,
    stepX: Float,
    mapY: (Double) -> Float,
    color: Color,
    strokeWidth: Float,
    dashed: Boolean = false
) {
    val path = Path()
    var started = false
    for (idx in startIdx until endIdx) {
        if (idx !in values.indices) continue
        val v = values[idx]
        if (v.isNaN() || v.isInfinite()) {
            started = false
            continue
        }
        val x = (idx - startIdx) * stepX + stepX / 2f
        val y = mapY(v)
        if (!started) {
            path.moveTo(x, y)
            started = true
        } else {
            path.lineTo(x, y)
        }
    }
    if (started) {
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = strokeWidth,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null
            )
        )
    }
}

private fun DrawScope.drawLevelLine(y: Float, color: Color, dashed: Boolean) {
    drawLine(
        color = color,
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = 1.6f,
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) else null
    )
}

private fun DoubleArray.getOrNull(index: Int): Double? = if (index in indices) this[index] else null
