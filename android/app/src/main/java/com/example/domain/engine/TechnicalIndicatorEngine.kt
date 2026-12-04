package com.example.domain.engine

import com.example.domain.model.Candle
import com.example.domain.model.IndicatorSnapshot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ChartIndicatorSeries(
    val ema9: DoubleArray,
    val ema21: DoubleArray,
    val ema50: DoubleArray,
    val ema200: DoubleArray,
    val rsi14: DoubleArray,
    val macdLine: DoubleArray,
    val macdSignal: DoubleArray,
    val macdHistogram: DoubleArray,
    val bbUpper: DoubleArray,
    val bbMiddle: DoubleArray,
    val bbLower: DoubleArray,
    val vwap: DoubleArray,
    val volumeSma20: DoubleArray,
    val atr14: DoubleArray
)

data class AdxResult(
    val adx: Double,
    val plusDi: Double,
    val minusDi: Double
)

data class SupportResistanceLevels(
    val nearestSupport: Double,
    val nearestResistance: Double,
    val supports: List<Double>,
    val resistances: List<Double>
)

/**
 * Pure deterministic quantitative technical analysis engine.
 * Implements all 12 indicators with standard institutional formulas and zero look-ahead bias.
 */
object TechnicalIndicatorEngine {

    const val MIN_CANDLES_REQUIRED = 205

    fun computeEmaSeries(values: DoubleArray, period: Int): DoubleArray {
        val n = values.size
        val out = DoubleArray(n) { Double.NaN }
        if (n < period || period <= 0) return out

        var sum = 0.0
        for (i in 0 until period) {
            sum += values[i]
        }
        var ema = sum / period
        out[period - 1] = ema
        val k = 2.0 / (period + 1.0)
        for (i in period until n) {
            ema = (values[i] - ema) * k + ema
            out[i] = ema
        }
        return out
    }

    fun computeSmaSeries(values: DoubleArray, period: Int): DoubleArray {
        val n = values.size
        val out = DoubleArray(n) { Double.NaN }
        if (n < period || period <= 0) return out

        var windowSum = 0.0
        for (i in 0 until n) {
            windowSum += values[i]
            if (i >= period) {
                windowSum -= values[i - period]
            }
            if (i >= period - 1) {
                out[i] = windowSum / period
            }
        }
        return out
    }

    /**
     * Wilder's RSI(14) series.
     */
    fun computeRsiSeries(closes: DoubleArray, period: Int = 14): DoubleArray {
        val n = closes.size
        val out = DoubleArray(n) { Double.NaN }
        if (n <= period) return out

        var gainSum = 0.0
        var lossSum = 0.0
        for (i in 1..period) {
            val delta = closes[i] - closes[i - 1]
            if (delta >= 0.0) gainSum += delta else lossSum -= delta
        }
        var avgGain = gainSum / period
        var avgLoss = lossSum / period
        out[period] = rsiFromAverages(avgGain, avgLoss)

        for (i in (period + 1) until n) {
            val delta = closes[i] - closes[i - 1]
            val gain = if (delta > 0.0) delta else 0.0
            val loss = if (delta < 0.0) -delta else 0.0
            avgGain = ((avgGain * (period - 1)) + gain) / period
            avgLoss = ((avgLoss * (period - 1)) + loss) / period
            out[i] = rsiFromAverages(avgGain, avgLoss)
        }
        return out
    }

    private fun rsiFromAverages(avgGain: Double, avgLoss: Double): Double {
        if (avgLoss == 0.0 && avgGain == 0.0) return 50.0
        if (avgLoss == 0.0) return 100.0
        val rs = avgGain / avgLoss
        return 100.0 - (100.0 / (1.0 + rs))
    }

    /**
     * Standard MACD (12, 26, 9).
     */
    fun computeMacdSeries(
        closes: DoubleArray,
        fastPeriod: Int = 12,
        slowPeriod: Int = 26,
        signalPeriod: Int = 9
    ): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val n = closes.size
        val fast = computeEmaSeries(closes, fastPeriod)
        val slow = computeEmaSeries(closes, slowPeriod)
        val macdLine = DoubleArray(n) { Double.NaN }
        val signalLine = DoubleArray(n) { Double.NaN }
        val histogram = DoubleArray(n) { Double.NaN }

        val validStart = slowPeriod - 1
        if (n <= validStart + signalPeriod) {
            return Triple(macdLine, signalLine, histogram)
        }

        for (i in validStart until n) {
            macdLine[i] = fast[i] - slow[i]
        }

        // Compute EMA of valid MACD slice
        var sum = 0.0
        for (i in validStart until validStart + signalPeriod) {
            sum += macdLine[i]
        }
        var sig = sum / signalPeriod
        val sigIdx = validStart + signalPeriod - 1
        signalLine[sigIdx] = sig
        histogram[sigIdx] = macdLine[sigIdx] - sig
        val k = 2.0 / (signalPeriod + 1.0)
        for (i in (sigIdx + 1) until n) {
            sig = (macdLine[i] - sig) * k + sig
            signalLine[i] = sig
            histogram[i] = macdLine[i] - sig
        }
        return Triple(macdLine, signalLine, histogram)
    }

    /**
     * Bollinger Bands (20, 2.0 std dev).
     */
    fun computeBollingerBands(
        closes: DoubleArray,
        period: Int = 20,
        stdMultiplier: Double = 2.0
    ): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val n = closes.size
        val upper = DoubleArray(n) { Double.NaN }
        val middle = computeSmaSeries(closes, period)
        val lower = DoubleArray(n) { Double.NaN }
        if (n < period) return Triple(upper, middle, lower)

        for (i in (period - 1) until n) {
            val mean = middle[i]
            var variance = 0.0
            for (j in (i - period + 1)..i) {
                val diff = closes[j] - mean
                variance += diff * diff
            }
            val std = sqrt(variance / period)
            upper[i] = mean + stdMultiplier * std
            lower[i] = mean - stdMultiplier * std
        }
        return Triple(upper, middle, lower)
    }

    /**
     * Wilder's ATR(14).
     */
    fun computeAtrSeries(candles: List<Candle>, period: Int = 14): DoubleArray {
        val n = candles.size
        val out = DoubleArray(n) { Double.NaN }
        if (n <= period) return out

        val tr = DoubleArray(n)
        tr[0] = candles[0].high - candles[0].low
        for (i in 1 until n) {
            val h = candles[i].high
            val l = candles[i].low
            val prevC = candles[i - 1].close
            tr[i] = max(h - l, max(abs(h - prevC), abs(l - prevC)))
        }

        var sum = 0.0
        for (i in 1..period) {
            sum += tr[i]
        }
        var atr = sum / period
        out[period] = atr
        for (i in (period + 1) until n) {
            atr = ((atr * (period - 1)) + tr[i]) / period
            out[i] = atr
        }
        return out
    }

    /**
     * Rolling Session VWAP (resets on UTC day boundary, or rolling 24 bars fallback).
     */
    fun computeVwapSeries(candles: List<Candle>): DoubleArray {
        val n = candles.size
        val out = DoubleArray(n) { Double.NaN }
        if (n == 0) return out

        var cumulativePv = 0.0
        var cumulativeVol = 0.0
        var currentDayBucket = -1L
        val msPerDay = 86_400_000L

        for (i in 0 until n) {
            val c = candles[i]
            val dayBucket = c.openTimeMs / msPerDay
            if (dayBucket != currentDayBucket) {
                currentDayBucket = dayBucket
                cumulativePv = 0.0
                cumulativeVol = 0.0
            }
            val typicalPrice = (c.high + c.low + c.close) / 3.0
            val vol = c.volume.coerceAtLeast(0.0)
            cumulativePv += typicalPrice * vol
            cumulativeVol += vol
            out[i] = if (cumulativeVol > 0.0) cumulativePv / cumulativeVol else typicalPrice
        }
        return out
    }

    /**
     * Wilder's ADX(14), +DI(14), -DI(14).
     */
    fun computeLatestAdx(candles: List<Candle>, period: Int = 14): AdxResult {
        val n = candles.size
        if (n < period * 2 + 1) return AdxResult(0.0, 0.0, 0.0)

        val tr = DoubleArray(n)
        val plusDm = DoubleArray(n)
        val minusDm = DoubleArray(n)

        for (i in 1 until n) {
            val curr = candles[i]
            val prev = candles[i - 1]
            val upMove = curr.high - prev.high
            val downMove = prev.low - curr.low
            plusDm[i] = if (upMove > downMove && upMove > 0.0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0.0) downMove else 0.0
            tr[i] = max(
                curr.high - curr.low,
                max(abs(curr.high - prev.close), abs(curr.low - prev.close))
            )
        }

        var smoothTr = 0.0
        var smoothPlus = 0.0
        var smoothMinus = 0.0
        for (i in 1..period) {
            smoothTr += tr[i]
            smoothPlus += plusDm[i]
            smoothMinus += minusDm[i]
        }

        val dxValues = ArrayList<Double>(n)
        var latestPlusDi = 0.0
        var latestMinusDi = 0.0

        for (i in period until n) {
            if (i > period) {
                smoothTr = smoothTr - (smoothTr / period) + tr[i]
                smoothPlus = smoothPlus - (smoothPlus / period) + plusDm[i]
                smoothMinus = smoothMinus - (smoothMinus / period) + minusDm[i]
            }
            val pDi = if (smoothTr > 0.0) 100.0 * (smoothPlus / smoothTr) else 0.0
            val mDi = if (smoothTr > 0.0) 100.0 * (smoothMinus / smoothTr) else 0.0
            latestPlusDi = pDi
            latestMinusDi = mDi
            val diSum = pDi + mDi
            val dx = if (diSum > 0.0) 100.0 * abs(pDi - mDi) / diSum else 0.0
            dxValues.add(dx)
        }

        if (dxValues.size < period) {
            return AdxResult(dxValues.lastOrNull() ?: 0.0, latestPlusDi, latestMinusDi)
        }

        var adx = dxValues.subList(0, period).average()
        for (i in period until dxValues.size) {
            adx = ((adx * (period - 1)) + dxValues[i]) / period
        }
        return AdxResult(adx = adx, plusDi = latestPlusDi, minusDi = latestMinusDi)
    }

    /**
     * Swing-pivot Support & Resistance clustering over recent completed candles.
     */
    fun detectSupportResistance(
        candles: List<Candle>,
        lookback: Int = 100,
        pivotRadius: Int = 3
    ): SupportResistanceLevels {
        val slice = if (candles.size > lookback) candles.takeLast(lookback) else candles
        if (slice.size < pivotRadius * 2 + 1) {
            val low = slice.minOfOrNull { it.low } ?: 0.0
            val high = slice.maxOfOrNull { it.high } ?: 0.0
            return SupportResistanceLevels(low, high, listOf(low), listOf(high))
        }

        val lastClose = slice.last().close
        val rawSupports = mutableListOf<Double>()
        val rawResistances = mutableListOf<Double>()

        for (i in pivotRadius until (slice.size - pivotRadius)) {
            val pivotLow = slice[i].low
            val pivotHigh = slice[i].high
            var isSwingLow = true
            var isSwingHigh = true
            for (offset in 1..pivotRadius) {
                if (slice[i - offset].low <= pivotLow || slice[i + offset].low < pivotLow) {
                    isSwingLow = false
                }
                if (slice[i - offset].high >= pivotHigh || slice[i + offset].high > pivotHigh) {
                    isSwingHigh = false
                }
            }
            if (isSwingLow) rawSupports.add(pivotLow)
            if (isSwingHigh) rawResistances.add(pivotHigh)
        }

        val clusteredSupports = clusterLevels(rawSupports, tolerancePct = 0.004)
        val clusteredResistances = clusterLevels(rawResistances, tolerancePct = 0.004)

        val recentLow = slice.takeLast(30).minOf { it.low }
        val recentHigh = slice.takeLast(30).maxOf { it.high }

        val nearestSupport = clusteredSupports
            .filter { it <= lastClose }
            .maxOrNull()
            ?: min(recentLow, lastClose * 0.985)

        val nearestResistance = clusteredResistances
            .filter { it >= lastClose }
            .minOrNull()
            ?: max(recentHigh, lastClose * 1.015)

        return SupportResistanceLevels(
            nearestSupport = nearestSupport,
            nearestResistance = nearestResistance,
            supports = clusteredSupports,
            resistances = clusteredResistances
        )
    }

    private fun clusterLevels(levels: List<Double>, tolerancePct: Double): List<Double> {
        if (levels.isEmpty()) return emptyList()
        val sorted = levels.sorted()
        val clusters = mutableListOf<MutableList<Double>>()
        for (lvl in sorted) {
            val lastCluster = clusters.lastOrNull()
            if (lastCluster == null) {
                clusters.add(mutableListOf(lvl))
            } else {
                val avg = lastCluster.average()
                if (avg > 0.0 && abs(lvl - avg) / avg <= tolerancePct) {
                    lastCluster.add(lvl)
                } else {
                    clusters.add(mutableListOf(lvl))
                }
            }
        }
        return clusters.map { it.average() }
    }

    fun computeChartSeries(candles: List<Candle>): ChartIndicatorSeries {
        val closes = DoubleArray(candles.size) { candles[it].close }
        val volumes = DoubleArray(candles.size) { candles[it].volume }
        val (macdLine, macdSig, macdHist) = computeMacdSeries(closes)
        val (bbUpper, bbMiddle, bbLower) = computeBollingerBands(closes)
        return ChartIndicatorSeries(
            ema9 = computeEmaSeries(closes, 9),
            ema21 = computeEmaSeries(closes, 21),
            ema50 = computeEmaSeries(closes, 50),
            ema200 = computeEmaSeries(closes, 200),
            rsi14 = computeRsiSeries(closes, 14),
            macdLine = macdLine,
            macdSignal = macdSig,
            macdHistogram = macdHist,
            bbUpper = bbUpper,
            bbMiddle = bbMiddle,
            bbLower = bbLower,
            vwap = computeVwapSeries(candles),
            volumeSma20 = computeSmaSeries(volumes, 20),
            atr14 = computeAtrSeries(candles, 14)
        )
    }

    /**
     * Computes a complete IndicatorSnapshot on the last completed candle in [completedCandles].
     * Returns null if data is insufficient (< 205 candles) or contains NaN/invalid values.
     */
    fun computeLatestSnapshot(completedCandles: List<Candle>): IndicatorSnapshot? {
        if (completedCandles.size < MIN_CANDLES_REQUIRED) return null
        val series = computeChartSeries(completedCandles)
        val idx = completedCandles.lastIndex
        val last = completedCandles[idx]
        val adx = computeLatestAdx(completedCandles, 14)
        val sr = detectSupportResistance(completedCandles)

        val values = listOf(
            series.ema9[idx], series.ema21[idx], series.ema50[idx], series.ema200[idx],
            series.rsi14[idx], series.macdLine[idx], series.macdSignal[idx], series.macdHistogram[idx],
            series.bbUpper[idx], series.bbMiddle[idx], series.bbLower[idx],
            series.atr14[idx], series.vwap[idx], series.volumeSma20[idx]
        )
        if (values.any { it.isNaN() || it.isInfinite() }) return null
        if (series.atr14[idx] <= 0.0 || last.close <= 0.0) return null

        return IndicatorSnapshot(
            ema9 = series.ema9[idx],
            ema21 = series.ema21[idx],
            ema50 = series.ema50[idx],
            ema200 = series.ema200[idx],
            rsi14 = series.rsi14[idx],
            macdLine = series.macdLine[idx],
            macdSignal = series.macdSignal[idx],
            macdHistogram = series.macdHistogram[idx],
            bollingerUpper = series.bbUpper[idx],
            bollingerMiddle = series.bbMiddle[idx],
            bollingerLower = series.bbLower[idx],
            atr14 = series.atr14[idx],
            vwap = series.vwap[idx],
            volume = last.volume,
            volumeSma20 = series.volumeSma20[idx],
            adx14 = adx.adx,
            plusDi14 = adx.plusDi,
            minusDi14 = adx.minusDi,
            nearestSupport = sr.nearestSupport,
            nearestResistance = sr.nearestResistance
        )
    }
}
