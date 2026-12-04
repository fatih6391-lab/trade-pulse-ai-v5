package com.example.domain.engine

import com.example.domain.model.BacktestConfig
import com.example.domain.model.BacktestMetrics
import com.example.domain.model.BacktestResult
import com.example.domain.model.BacktestTrade
import com.example.domain.model.Candle
import com.example.domain.model.SignalDirection
import kotlin.math.abs

/**
 * Historical bar-by-bar backtesting engine with:
 * - Zero look-ahead bias (evaluates strictly candles 0..i and enters on bar i+1 open)
 * - Trading fees, bid-ask spread, and execution slippage deducted in R-multiples
 * - Conservative intrabar resolution (if both SL and TP are touched on the same candle, SL is assumed hit first)
 * - 70/30 In-Sample vs Out-of-Sample split
 */
object BacktestingEngine {

    fun runBacktest(
        candles: List<Candle>,
        config: BacktestConfig,
        htfCandles: List<Candle>? = null
    ): BacktestResult {
        val sorted = candles.sortedBy { it.openTimeMs }
        val minStart = TechnicalIndicatorEngine.MIN_CANDLES_REQUIRED
        if (sorted.size <= minStart + 2) {
            return emptyResult(config, sorted.size)
        }

        val totalEvaluatedBars = sorted.size - minStart - 1
        val oosStartIdx = minStart + (totalEvaluatedBars * 0.70).toInt()

        val trades = mutableListOf<BacktestTrade>()
        var barIdx = minStart

        val roundTripCostPct = (config.feePercentPerSide * 2.0 + config.spreadPercent + config.slippagePercent * 2.0) / 100.0
        val entryFrictionPct = (config.spreadPercent / 2.0 + config.slippagePercent) / 100.0

        while (barIdx < sorted.size - 1) {
            // Strictly historical slice up to and including barIdx (no future candle leakage)
            val historicalSlice = sorted.subList(0, barIdx + 1)
            val signalBar = sorted[barIdx]

            // Strictly causal higher-timeframe slice: only HTF candles closed on or before signalBar.closeTimeMs
            val causalHtf = htfCandles?.filter { it.closeTimeMs <= signalBar.closeTimeMs }

            val candidate = SignalScoringEngine.evaluateCompletedCandles(
                completedCandles = historicalSlice,
                timeframe = config.timeframe,
                htfCandles = causalHtf,
                riskConfig = config.riskConfig,
                minScore = config.minScore,
                nowMs = signalBar.closeTimeMs,
                enforceFreshness = false
            )

            if (candidate == null) {
                barIdx++
                continue
            }

            // Execute entry on the NEXT candle's open (zero look-ahead)
            val entryBar = sorted[barIdx + 1]
            val rawEntry = entryBar.open
            val effectiveEntry = if (candidate.direction == SignalDirection.LONG) {
                rawEntry * (1.0 + entryFrictionPct)
            } else {
                rawEntry * (1.0 - entryFrictionPct)
            }

            val levels = SignalScoringEngine.calculateRiskLevels(
                entryPrice = effectiveEntry,
                atr14 = candidate.indicators.atr14,
                direction = candidate.direction,
                riskConfig = config.riskConfig
            )
            if (levels == null) {
                barIdx++
                continue
            }

            val riskPerUnit = abs(levels.entry - levels.stopLoss).coerceAtLeast(1e-12)
            val feeR = (levels.entry * roundTripCostPct) / riskPerUnit

            // Walk forward bar-by-bar until SL, TP3, or max holding horizon (48 bars)
            val maxExitIdx = (barIdx + 1 + 48).coerceAtMost(sorted.lastIndex)
            var exitIdx = maxExitIdx
            var exitPrice = sorted[maxExitIdx].close
            var exitReason = "TIME_EXIT"
            var realizedR = 0.0
            var tp1Hit = false
            var tp2Hit = false

            for (j in (barIdx + 1)..maxExitIdx) {
                val bar = sorted[j]
                if (candidate.direction == SignalDirection.LONG) {
                    // Conservative priority: check published Stop Loss BEFORE any new Take Profit on the same candle
                    if (bar.low <= levels.stopLoss) {
                        exitIdx = j
                        exitPrice = levels.stopLoss
                        exitReason = when {
                            tp2Hit -> "TP2_THEN_SL"
                            tp1Hit -> "TP1_THEN_SL"
                            else -> "STOP_LOSS"
                        }
                        // Consistent 3-tranche partial-profit model matching live outcome tracker
                        realizedR = when {
                            tp2Hit -> (config.riskConfig.tp1RMultiple + config.riskConfig.tp2RMultiple - 1.0) / 3.0
                            tp1Hit -> (config.riskConfig.tp1RMultiple - 2.0) / 3.0
                            else -> -1.0
                        }
                        break
                    }
                    if (!tp1Hit && bar.high >= levels.tp1) tp1Hit = true
                    if (!tp2Hit && bar.high >= levels.tp2) tp2Hit = true
                    if (bar.high >= levels.tp3) {
                        exitIdx = j
                        exitPrice = levels.tp3
                        exitReason = "TP3"
                        realizedR = (config.riskConfig.tp1RMultiple +
                            config.riskConfig.tp2RMultiple +
                            config.riskConfig.tp3RMultiple) / 3.0
                        break
                    }
                } else {
                    if (bar.high >= levels.stopLoss) {
                        exitIdx = j
                        exitPrice = levels.stopLoss
                        exitReason = when {
                            tp2Hit -> "TP2_THEN_SL"
                            tp1Hit -> "TP1_THEN_SL"
                            else -> "STOP_LOSS"
                        }
                        realizedR = when {
                            tp2Hit -> (config.riskConfig.tp1RMultiple + config.riskConfig.tp2RMultiple - 1.0) / 3.0
                            tp1Hit -> (config.riskConfig.tp1RMultiple - 2.0) / 3.0
                            else -> -1.0
                        }
                        break
                    }
                    if (!tp1Hit && bar.low <= levels.tp1) tp1Hit = true
                    if (!tp2Hit && bar.low <= levels.tp2) tp2Hit = true
                    if (bar.low <= levels.tp3) {
                        exitIdx = j
                        exitPrice = levels.tp3
                        exitReason = "TP3"
                        realizedR = (config.riskConfig.tp1RMultiple +
                            config.riskConfig.tp2RMultiple +
                            config.riskConfig.tp3RMultiple) / 3.0
                        break
                    }
                }

                if (j == maxExitIdx) {
                    val remainingR = if (candidate.direction == SignalDirection.LONG) {
                        (bar.close - levels.entry) / riskPerUnit
                    } else {
                        (levels.entry - bar.close) / riskPerUnit
                    }
                    realizedR = when {
                        tp2Hit -> (config.riskConfig.tp1RMultiple + config.riskConfig.tp2RMultiple + remainingR) / 3.0
                        tp1Hit -> (config.riskConfig.tp1RMultiple + 2.0 * remainingR) / 3.0
                        else -> remainingR
                    }
                }
            }

            val netR = realizedR - feeR
            trades.add(
                BacktestTrade(
                    direction = candidate.direction,
                    score = candidate.score,
                    entryTimeMs = entryBar.openTimeMs,
                    exitTimeMs = sorted[exitIdx].closeTimeMs,
                    entryPrice = levels.entry,
                    exitPrice = exitPrice,
                    stopLoss = levels.stopLoss,
                    takeProfit3 = levels.tp3,
                    netRMultiple = netR,
                    exitReason = exitReason,
                    isOutOfSample = barIdx >= oosStartIdx
                )
            )

            // Resume scanning after exit bar (no overlapping simultaneous trades on same pair)
            barIdx = exitIdx + 1
        }

        val equityCurve = buildEquityCurve(trades)
        val inSampleTrades = trades.filter { !it.isOutOfSample }
        val oosTrades = trades.filter { it.isOutOfSample }
        val longTrades = trades.filter { it.direction == SignalDirection.LONG }
        val shortTrades = trades.filter { it.direction == SignalDirection.SHORT }

        return BacktestResult(
            config = config,
            candlesAnalyzed = sorted.size,
            overall = summarizeTrades(trades),
            inSample = summarizeTrades(inSampleTrades),
            outOfSample = summarizeTrades(oosTrades),
            longMetrics = summarizeTrades(longTrades),
            shortMetrics = summarizeTrades(shortTrades),
            equityCurveR = equityCurve,
            trades = trades.reversed(),
            executedAtMs = System.currentTimeMillis()
        )
    }

    private fun buildEquityCurve(trades: List<BacktestTrade>): List<Double> {
        val curve = ArrayList<Double>(trades.size + 1)
        curve.add(0.0)
        var running = 0.0
        for (t in trades) {
            running += t.netRMultiple
            curve.add(running)
        }
        return curve
    }

    fun summarizeTrades(trades: List<BacktestTrade>): BacktestMetrics {
        if (trades.isEmpty()) {
            return BacktestMetrics(0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val wins = trades.count { it.netRMultiple > 0.0 }
        val losses = trades.count { it.netRMultiple <= 0.0 }
        val grossProfit = trades.filter { it.netRMultiple > 0.0 }.sumOf { it.netRMultiple }
        val grossLoss = abs(trades.filter { it.netRMultiple < 0.0 }.sumOf { it.netRMultiple })
        val profitFactor = when {
            grossLoss > 0.0 -> grossProfit / grossLoss
            grossProfit > 0.0 -> 99.99
            else -> 0.0
        }
        val netR = trades.sumOf { it.netRMultiple }
        val avgR = netR / trades.size

        var peak = 0.0
        var equity = 0.0
        var maxDd = 0.0
        for (t in trades) {
            equity += t.netRMultiple
            if (equity > peak) peak = equity
            val dd = peak - equity
            if (dd > maxDd) maxDd = dd
        }

        return BacktestMetrics(
            totalTrades = trades.size,
            winningTrades = wins,
            losingTrades = losses,
            winRatePercent = (wins.toDouble() / trades.size.toDouble()) * 100.0,
            profitFactor = profitFactor,
            averageR = avgR,
            maxDrawdownR = maxDd,
            netR = netR
        )
    }

    private fun emptyResult(config: BacktestConfig, count: Int): BacktestResult {
        val zero = BacktestMetrics(0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0)
        return BacktestResult(
            config = config,
            candlesAnalyzed = count,
            overall = zero,
            inSample = zero,
            outOfSample = zero,
            longMetrics = zero,
            shortMetrics = zero,
            equityCurveR = listOf(0.0),
            trades = emptyList(),
            executedAtMs = System.currentTimeMillis()
        )
    }
}
