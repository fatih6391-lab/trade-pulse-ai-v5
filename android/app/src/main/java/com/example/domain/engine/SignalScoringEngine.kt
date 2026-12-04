package com.example.domain.engine

import com.example.domain.model.Candle
import com.example.domain.model.ExchangeId
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.RiskConfig
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import java.util.UUID
import kotlin.math.abs

data class SignalCandidate(
    val direction: SignalDirection,
    val score: Int,
    val breakdown: ScoreBreakdown,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val takeProfit3: Double,
    val riskRewardRatio: Double,
    val indicators: IndicatorSnapshot,
    val htfConfirmation: HigherTimeframeConfirmation,
    val candleCloseTimeMs: Long,
    val stopMethod: String = "ATR"
)

/**
 * Transparent 100-point heuristic signal scoring and ATR risk-management engine.
 *
 * Weight breakdown:
 * - Trend Alignment:             0..25 pts
 * - Momentum:                    0..20 pts
 * - Volume Confirmation:         0..15 pts
 * - RSI / MACD Confirmation:     0..15 pts
 * - Support / Resistance:        0..15 pts
 * - Multi-Timeframe Agreement:   0..10 pts
 *
 * Rules:
 * - Uses ONLY completed candles (excludes the currently open/forming candle).
 * - Rejects stale, inconsistent, or insufficient (<205 completed candles) data.
 * - Heuristic technical score (not a probability of profit).
 */
object SignalScoringEngine {

    /**
     * Filters out ALL still-forming or exchange-unconfirmed candles relative to [nowMs],
     * deduplicates by openTimeMs, and returns candles sorted ascending.
     */
    fun extractCompletedCandles(
        rawCandles: List<Candle>,
        timeframe: Timeframe,
        nowMs: Long = System.currentTimeMillis()
    ): List<Candle> {
        if (rawCandles.isEmpty()) return emptyList()
        val dedup = LinkedHashMap<Long, Candle>(rawCandles.size)
        for (c in rawCandles) {
            val expectedClose = maxOf(c.closeTimeMs, c.openTimeMs + timeframe.durationMs)
            if (expectedClose <= nowMs - 2_000L) {
                dedup[c.openTimeMs] = c
            }
        }
        return dedup.values.sortedBy { it.openTimeMs }
    }

    /**
     * Checks if the latest completed candle is fresh (<= 3 bars old) and not future-skewed.
     */
    fun isDataFresh(
        completedCandles: List<Candle>,
        timeframe: Timeframe,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val last = completedCandles.lastOrNull() ?: return false
        val ageMs = nowMs - last.closeTimeMs
        val maxAllowedStaleMs = timeframe.durationMs * 3L
        return ageMs in -60_000L..maxAllowedStaleMs
    }

    /**
     * Evaluates higher-timeframe trend strictly:
     * - Missing, insufficient (<205), or stale HTF candles return UNAVAILABLE with agreed = false (0 MTF pts).
     * - Never treats missing higher-timeframe data as confirmed.
     */
    fun evaluateHigherTimeframe(
        htfCandles: List<Candle>?,
        htf: Timeframe?,
        direction: SignalDirection,
        nowMs: Long = System.currentTimeMillis(),
        enforceFreshness: Boolean = true
    ): HigherTimeframeConfirmation {
        if (htf == null) {
            return HigherTimeframeConfirmation(
                higherTimeframe = null,
                agreed = false,
                htfTrend = "HIGHEST_TIMEFRAME",
                isHighestTimeframe = true,
                confirmationNote = "4h is the highest available timeframe"
            )
        }
        if (htfCandles.isNullOrEmpty()) {
            return HigherTimeframeConfirmation(
                higherTimeframe = htf,
                agreed = false,
                htfTrend = "UNAVAILABLE",
                isHighestTimeframe = false,
                confirmationNote = "Higher timeframe (${htf.code}) data missing — not confirmed"
            )
        }
        val completed = if (enforceFreshness) {
            extractCompletedCandles(htfCandles, htf, nowMs)
        } else {
            htfCandles.sortedBy { it.openTimeMs }
        }
        if (completed.size < TechnicalIndicatorEngine.MIN_CANDLES_REQUIRED) {
            return HigherTimeframeConfirmation(
                higherTimeframe = htf,
                agreed = false,
                htfTrend = "UNAVAILABLE",
                isHighestTimeframe = false,
                confirmationNote = "Higher timeframe (${htf.code}) has insufficient candles (${completed.size}/${TechnicalIndicatorEngine.MIN_CANDLES_REQUIRED}) — not confirmed"
            )
        }
        if (enforceFreshness && !isDataFresh(completed, htf, nowMs)) {
            return HigherTimeframeConfirmation(
                higherTimeframe = htf,
                agreed = false,
                htfTrend = "UNAVAILABLE",
                isHighestTimeframe = false,
                confirmationNote = "Higher timeframe (${htf.code}) data is stale — not confirmed"
            )
        }

        val snap = TechnicalIndicatorEngine.computeLatestSnapshot(completed)
            ?: return HigherTimeframeConfirmation(
                higherTimeframe = htf,
                agreed = false,
                htfTrend = "UNAVAILABLE",
                isHighestTimeframe = false,
                confirmationNote = "Higher timeframe (${htf.code}) indicator unavailable — not confirmed"
            )

        val lastClose = completed.last().close
        val bullish = lastClose > snap.ema200 && snap.ema21 >= snap.ema50 && snap.macdHistogram >= 0.0
        val bearish = lastClose < snap.ema200 && snap.ema21 <= snap.ema50 && snap.macdHistogram <= 0.0

        val trendLabel = when {
            bullish -> "BULLISH"
            bearish -> "BEARISH"
            lastClose > snap.ema50 && snap.ema9 > snap.ema21 -> "BULLISH"
            lastClose < snap.ema50 && snap.ema9 < snap.ema21 -> "BEARISH"
            else -> "NEUTRAL"
        }

        val agreed = when (direction) {
            SignalDirection.LONG -> trendLabel == "BULLISH"
            SignalDirection.SHORT -> trendLabel == "BEARISH"
        }

        return HigherTimeframeConfirmation(
            higherTimeframe = htf,
            agreed = agreed,
            htfTrend = trendLabel,
            htfEma50 = snap.ema50,
            htfEma200 = snap.ema200,
            htfRsi14 = snap.rsi14,
            isHighestTimeframe = false,
            confirmationNote = if (agreed) {
                "${htf.code} higher timeframe confirms ${direction.name} ($trendLabel)"
            } else {
                "${htf.code} higher timeframe is $trendLabel (does not confirm ${direction.name})"
            }
        )
    }

    /**
     * Evaluates completed candles for both LONG and SHORT setups and returns the strongest
     * candidate if its heuristic score meets [minScore].
     */
    fun evaluateCompletedCandles(
        completedCandles: List<Candle>,
        timeframe: Timeframe,
        htfCandles: List<Candle>? = null,
        riskConfig: RiskConfig = RiskConfig(),
        minScore: Int = 80,
        nowMs: Long = System.currentTimeMillis(),
        enforceFreshness: Boolean = true,
        structureStops: Boolean = true
    ): SignalCandidate? {
        if (completedCandles.size < TechnicalIndicatorEngine.MIN_CANDLES_REQUIRED) return null
        if (enforceFreshness && !isDataFresh(completedCandles, timeframe, nowMs)) return null

        val series = TechnicalIndicatorEngine.computeChartSeries(completedCandles)
        val snap = TechnicalIndicatorEngine.computeLatestSnapshot(completedCandles) ?: return null
        val prevIdx = completedCandles.lastIndex - 1
        if (prevIdx < 0) return null

        val lastCandle = completedCandles.last()
        val prevHist = series.macdHistogram[prevIdx]
        val prevEma21 = series.ema21[prevIdx]
        if (prevHist.isNaN() || prevEma21.isNaN()) return null

        val htf = timeframe.higherTimeframe()
        val longHtf = if (htf != null) {
            evaluateHigherTimeframe(htfCandles, htf, SignalDirection.LONG, nowMs, enforceFreshness)
        } else {
            val macroBull = lastCandle.close > snap.ema200 && snap.ema50 > snap.ema200
            HigherTimeframeConfirmation(
                higherTimeframe = null,
                agreed = macroBull,
                htfTrend = "HIGHEST_TIMEFRAME",
                htfEma50 = snap.ema50,
                htfEma200 = snap.ema200,
                htfRsi14 = snap.rsi14,
                isHighestTimeframe = true,
                confirmationNote = if (macroBull) {
                    "4h is the highest available timeframe; macro EMA50/EMA200 aligns LONG"
                } else {
                    "4h is the highest available timeframe; macro EMA50/EMA200 not aligned LONG"
                }
            )
        }

        val shortHtf = if (htf != null) {
            evaluateHigherTimeframe(htfCandles, htf, SignalDirection.SHORT, nowMs, enforceFreshness)
        } else {
            val macroBear = lastCandle.close < snap.ema200 && snap.ema50 < snap.ema200
            HigherTimeframeConfirmation(
                higherTimeframe = null,
                agreed = macroBear,
                htfTrend = "HIGHEST_TIMEFRAME",
                htfEma50 = snap.ema50,
                htfEma200 = snap.ema200,
                htfRsi14 = snap.rsi14,
                isHighestTimeframe = true,
                confirmationNote = if (macroBear) {
                    "4h is the highest available timeframe; macro EMA50/EMA200 aligns SHORT"
                } else {
                    "4h is the highest available timeframe; macro EMA50/EMA200 not aligned SHORT"
                }
            )
        }

        val longBreakdown = scoreLong(lastCandle, snap, prevHist, prevEma21, longHtf)
        val shortBreakdown = scoreShort(lastCandle, snap, prevHist, prevEma21, shortHtf)

        val chosenDirection: SignalDirection
        val chosenBreakdown: ScoreBreakdown
        val chosenHtf: HigherTimeframeConfirmation

        if (longBreakdown.total >= shortBreakdown.total) {
            chosenDirection = SignalDirection.LONG
            chosenBreakdown = longBreakdown
            chosenHtf = longHtf
        } else {
            chosenDirection = SignalDirection.SHORT
            chosenBreakdown = shortBreakdown
            chosenHtf = shortHtf
        }

        if (chosenBreakdown.total < minScore) return null

        val structureLevel = if (!structureStops) null
            else if (chosenDirection == SignalDirection.LONG) snap.nearestSupport else snap.nearestResistance
        val riskLevels = calculateRiskLevels(
            entryPrice = lastCandle.close,
            atr14 = snap.atr14,
            direction = chosenDirection,
            riskConfig = riskConfig,
            structureLevel = structureLevel
        ) ?: return null

        return SignalCandidate(
            direction = chosenDirection,
            score = chosenBreakdown.total,
            breakdown = chosenBreakdown,
            entryPrice = riskLevels.entry,
            stopLoss = riskLevels.stopLoss,
            takeProfit1 = riskLevels.tp1,
            takeProfit2 = riskLevels.tp2,
            takeProfit3 = riskLevels.tp3,
            riskRewardRatio = riskLevels.rrRatio,
            indicators = snap,
            htfConfirmation = chosenHtf,
            candleCloseTimeMs = lastCandle.closeTimeMs,
            stopMethod = riskLevels.stopMethod
        )
    }

    data class RiskLevels(
        val entry: Double,
        val stopLoss: Double,
        val tp1: Double,
        val tp2: Double,
        val tp3: Double,
        val rrRatio: Double,
        val stopMethod: String = "ATR"
    )

    /**
     * V5 (mirrors backend): when the stop placed 0.25 ATR beyond the nearest swing support (LONG) /
     * resistance (SHORT) lies 0.75-3.0 ATR from entry, the stop is anchored to that structure;
     * otherwise the classic ATR stop is used.
     */
    fun calculateRiskLevels(
        entryPrice: Double,
        atr14: Double,
        direction: SignalDirection,
        riskConfig: RiskConfig,
        structureLevel: Double? = null
    ): RiskLevels? {
        if (entryPrice <= 0.0 || atr14 <= 0.0) return null
        var riskDistance = (atr14 * riskConfig.stopLossAtrMultiplier)
            .coerceAtLeast(entryPrice * 0.0025) // Floor at 0.25% to avoid dust stops
        var stopMethod = "ATR"

        if (structureLevel != null && structureLevel.isFinite() && structureLevel > 0.0) {
            val structural = if (direction == SignalDirection.LONG) {
                entryPrice - (structureLevel - atr14 * 0.25)
            } else {
                structureLevel + atr14 * 0.25 - entryPrice
            }
            if (structural >= atr14 * 0.75 && structural <= atr14 * 3.0) {
                riskDistance = structural.coerceAtLeast(entryPrice * 0.0025)
                stopMethod = "STRUCTURE"
            }
        }

        val stopLoss: Double
        val tp1: Double
        val tp2: Double
        val tp3: Double

        if (direction == SignalDirection.LONG) {
            stopLoss = (entryPrice - riskDistance).coerceAtLeast(entryPrice * 0.05)
            val actualRisk = (entryPrice - stopLoss).coerceAtLeast(1e-12)
            tp1 = entryPrice + actualRisk * riskConfig.tp1RMultiple
            tp2 = entryPrice + actualRisk * riskConfig.tp2RMultiple
            tp3 = entryPrice + actualRisk * riskConfig.tp3RMultiple
        } else {
            stopLoss = entryPrice + riskDistance
            val actualRisk = (stopLoss - entryPrice).coerceAtLeast(1e-12)
            tp1 = (entryPrice - actualRisk * riskConfig.tp1RMultiple).coerceAtLeast(entryPrice * 0.01)
            tp2 = (entryPrice - actualRisk * riskConfig.tp2RMultiple).coerceAtLeast(entryPrice * 0.005)
            tp3 = (entryPrice - actualRisk * riskConfig.tp3RMultiple).coerceAtLeast(entryPrice * 0.001)
        }

        val rr = riskConfig.tp3RMultiple
        return RiskLevels(entryPrice, stopLoss, tp1, tp2, tp3, rr, stopMethod)
    }

    private fun computeMtfPoints(
        htf: HigherTimeframeConfirmation,
        price: Double,
        ema200: Double,
        direction: SignalDirection
    ): Int {
        if (htf.htfTrend == "UNAVAILABLE") {
            // Missing or stale higher-timeframe data is NEVER treated as confirmed (0 pts).
            return 0
        }
        if (htf.isHighestTimeframe) {
            if (htf.agreed) return 10
            val partialMacro = if (direction == SignalDirection.LONG) price > ema200 else price < ema200
            return if (partialMacro) 5 else 0
        }
        return when {
            htf.agreed -> 10
            htf.htfTrend == "NEUTRAL" -> 5
            else -> 0
        }
    }

    private fun scoreLong(
        candle: Candle,
        s: IndicatorSnapshot,
        prevMacdHist: Double,
        prevEma21: Double,
        htf: HigherTimeframeConfirmation
    ): ScoreBreakdown {
        val price = candle.close

        // 1. Trend Alignment (0..25)
        var trend = 0
        if (s.ema9 > s.ema21) trend += 6
        if (s.ema21 > s.ema50) trend += 6
        if (price > s.ema200) trend += 7
        if (s.ema50 > s.ema200) trend += 3
        if (s.adx14 >= 20.0 && s.plusDi14 > s.minusDi14) trend += 3

        // 2. Momentum (0..20)
        var momentum = 0
        if (price > s.vwap) momentum += 5
        if (s.ema21 > prevEma21) momentum += 5
        if (candle.isBullish) momentum += 4
        if (price > s.bollingerMiddle && price < s.bollingerUpper * 1.005) momentum += 4
        if (s.adx14 >= 25.0 && s.plusDi14 > s.minusDi14) momentum += 2

        // 3. Volume Confirmation (0..15)
        val volRatio = s.volumeRatio
        val volumeScore = when {
            volRatio >= 1.60 -> 15
            volRatio >= 1.30 -> 13
            volRatio >= 1.10 -> 10
            volRatio >= 0.90 -> 6
            else -> 2
        }

        // 4. RSI / MACD Confirmation (0..15)
        var rsiMacd = 0
        rsiMacd += when {
            s.rsi14 in 52.0..68.0 -> 8
            s.rsi14 in 45.0..73.0 -> 5
            s.rsi14 < 45.0 -> 2
            else -> 1 // Overbought exhaustion penalty (>73)
        }
        if (s.macdLine > s.macdSignal && s.macdHistogram > 0.0) {
            rsiMacd += if (s.macdHistogram >= prevMacdHist) 7 else 5
        } else if (s.macdHistogram > prevMacdHist) {
            rsiMacd += 3
        }

        // 5. Support / Resistance Structure (0..15)
        var sr = 0
        val distToSupportAtr = (price - s.nearestSupport) / s.atr14
        val distToResistanceAtr = (s.nearestResistance - price) / s.atr14
        sr += when {
            distToSupportAtr in 0.1..2.5 -> 8
            distToSupportAtr in 0.0..4.0 -> 5
            else -> 2
        }
        sr += when {
            distToResistanceAtr >= 1.8 -> 7 // Clear headroom to TP
            distToResistanceAtr >= 1.0 -> 4
            else -> 1
        }

        // 6. Multi-Timeframe Confirmation (0..10)
        val mtf = computeMtfPoints(htf, price, s.ema200, SignalDirection.LONG)

        return ScoreBreakdown(
            trendAlignment = trend.coerceIn(0, 25),
            momentum = momentum.coerceIn(0, 20),
            volumeConfirmation = volumeScore.coerceIn(0, 15),
            rsiMacdConfirmation = rsiMacd.coerceIn(0, 15),
            supportResistance = sr.coerceIn(0, 15),
            multiTimeframe = mtf.coerceIn(0, 10)
        )
    }

    private fun scoreShort(
        candle: Candle,
        s: IndicatorSnapshot,
        prevMacdHist: Double,
        prevEma21: Double,
        htf: HigherTimeframeConfirmation
    ): ScoreBreakdown {
        val price = candle.close

        // 1. Trend Alignment (0..25)
        var trend = 0
        if (s.ema9 < s.ema21) trend += 6
        if (s.ema21 < s.ema50) trend += 6
        if (price < s.ema200) trend += 7
        if (s.ema50 < s.ema200) trend += 3
        if (s.adx14 >= 20.0 && s.minusDi14 > s.plusDi14) trend += 3

        // 2. Momentum (0..20)
        var momentum = 0
        if (price < s.vwap) momentum += 5
        if (s.ema21 < prevEma21) momentum += 5
        if (!candle.isBullish) momentum += 4
        if (price < s.bollingerMiddle && price > s.bollingerLower * 0.995) momentum += 4
        if (s.adx14 >= 25.0 && s.minusDi14 > s.plusDi14) momentum += 2

        // 3. Volume Confirmation (0..15)
        val volRatio = s.volumeRatio
        val volumeScore = when {
            volRatio >= 1.60 -> 15
            volRatio >= 1.30 -> 13
            volRatio >= 1.10 -> 10
            volRatio >= 0.90 -> 6
            else -> 2
        }

        // 4. RSI / MACD Confirmation (0..15)
        var rsiMacd = 0
        rsiMacd += when {
            s.rsi14 in 32.0..48.0 -> 8
            s.rsi14 in 27.0..55.0 -> 5
            s.rsi14 > 55.0 -> 2
            else -> 1 // Oversold exhaustion penalty (<27)
        }
        if (s.macdLine < s.macdSignal && s.macdHistogram < 0.0) {
            rsiMacd += if (s.macdHistogram <= prevMacdHist) 7 else 5
        } else if (s.macdHistogram < prevMacdHist) {
            rsiMacd += 3
        }

        // 5. Support / Resistance Structure (0..15)
        var sr = 0
        val distToResistanceAtr = (s.nearestResistance - price) / s.atr14
        val distToSupportAtr = (price - s.nearestSupport) / s.atr14
        sr += when {
            distToResistanceAtr in 0.1..2.5 -> 8
            distToResistanceAtr in 0.0..4.0 -> 5
            else -> 2
        }
        sr += when {
            distToSupportAtr >= 1.8 -> 7 // Clear room downward to TP
            distToSupportAtr >= 1.0 -> 4
            else -> 1
        }

        // 6. Multi-Timeframe Confirmation (0..10)
        val mtf = computeMtfPoints(htf, price, s.ema200, SignalDirection.SHORT)

        return ScoreBreakdown(
            trendAlignment = trend.coerceIn(0, 25),
            momentum = momentum.coerceIn(0, 20),
            volumeConfirmation = volumeScore.coerceIn(0, 15),
            rsiMacdConfirmation = rsiMacd.coerceIn(0, 15),
            supportResistance = sr.coerceIn(0, 15),
            multiTimeframe = mtf.coerceIn(0, 10)
        )
    }

    fun toTradingSignal(
        candidate: SignalCandidate,
        exchange: ExchangeId,
        symbol: String,
        rawSymbol: String,
        timeframe: Timeframe,
        quoteVolume24h: Double,
        createdAtMs: Long = System.currentTimeMillis()
    ): TradingSignal {
        return TradingSignal(
            id = UUID.randomUUID().toString(),
            exchange = exchange,
            symbol = symbol,
            rawSymbol = rawSymbol,
            direction = candidate.direction,
            timeframe = timeframe,
            score = candidate.score,
            scoreBreakdown = candidate.breakdown,
            entryPrice = candidate.entryPrice,
            stopLoss = candidate.stopLoss,
            takeProfit1 = candidate.takeProfit1,
            takeProfit2 = candidate.takeProfit2,
            takeProfit3 = candidate.takeProfit3,
            riskRewardRatio = candidate.riskRewardRatio,
            status = SignalStatus.ACTIVE,
            realizedRMultiple = null,
            createdAtMs = createdAtMs,
            candleCloseTimeMs = candidate.candleCloseTimeMs,
            updatedAtMs = createdAtMs,
            indicators = candidate.indicators,
            htfConfirmation = candidate.htfConfirmation,
            aiExplanation = null,
            quoteVolume24h = quoteVolume24h
        )
    }

    fun computeRiskDistance(signal: TradingSignal): Double =
        abs(signal.entryPrice - signal.stopLoss).coerceAtLeast(1e-12)
}
