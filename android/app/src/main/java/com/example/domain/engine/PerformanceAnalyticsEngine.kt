package com.example.domain.engine

import com.example.domain.model.ExchangeId
import com.example.domain.model.GroupPerformance
import com.example.domain.model.PerformanceWindowMetrics
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import kotlin.math.abs

enum class PerformancePeriod(val label: String, val durationMs: Long?) {
    DAILY("Daily", 24 * 60 * 60_000L),
    WEEKLY("Weekly", 7 * 24 * 60 * 60_000L),
    MONTHLY("Monthly", 30 * 24 * 60 * 60_000L),
    ALL("All Time", null)
}

data class PerformanceCostConfig(
    val feePercentPerSide: Double = 0.10,
    val spreadPercent: Double = 0.04,
    val slippagePercent: Double = 0.05
) {
    val roundTripCostFraction: Double
        get() = (feePercentPerSide * 2.0 + spreadPercent + slippagePercent * 2.0) / 100.0
}

/**
 * Honest institutional historical performance analytics calculator:
 * - Strictly excludes incomplete signals (ACTIVE, TP1_HIT, TP2_HIT) from closed wins/losses and win rate.
 * - Tracks EXPIRED signals separately and excludes them from TP/SL win-rate denominator.
 * - Deducts realistic round-trip fees, spread, and slippage in R-multiples from every closed signal.
 */
object PerformanceAnalyticsEngine {

    fun computeRoundTripCostInR(
        signal: TradingSignal,
        costConfig: PerformanceCostConfig = PerformanceCostConfig()
    ): Double {
        val riskDistance = abs(signal.entryPrice - signal.stopLoss).coerceAtLeast(1e-12)
        return (signal.entryPrice * costConfig.roundTripCostFraction) / riskDistance
    }

    private fun isClosedResolved(signal: TradingSignal): Boolean =
        signal.status == SignalStatus.TP3_HIT || signal.status == SignalStatus.STOP_LOSS_HIT

    private fun isIncompleteOpen(signal: TradingSignal): Boolean =
        signal.status == SignalStatus.ACTIVE ||
            signal.status == SignalStatus.TP1_HIT ||
            signal.status == SignalStatus.TP2_HIT

    private fun resolveGrossR(signal: TradingSignal): Double =
        signal.realizedRMultiple ?: when (signal.status) {
            SignalStatus.TP3_HIT -> 2.0
            SignalStatus.STOP_LOSS_HIT -> -1.0
            else -> 0.0
        }

    fun calculate(
        allSignals: List<TradingSignal>,
        period: PerformancePeriod,
        nowMs: Long = System.currentTimeMillis(),
        costConfig: PerformanceCostConfig = PerformanceCostConfig()
    ): PerformanceWindowMetrics {
        val cutoff = period.durationMs?.let { nowMs - it } ?: Long.MIN_VALUE
        val scoped = allSignals
            .filter { it.createdAtMs >= cutoff }
            .sortedBy { it.createdAtMs }

        val activeUnfinished = scoped.count { isIncompleteOpen(it) }
        val expired = scoped.count { it.status == SignalStatus.EXPIRED }

        // Only terminal TP3_HIT and STOP_LOSS_HIT signals are counted as closed wins/losses.
        val resolved = scoped.filter { isClosedResolved(it) }

        val netRValues = resolved.map { sig ->
            resolveGrossR(sig) - computeRoundTripCostInR(sig, costConfig)
        }

        val wins = netRValues.count { it > 0.0 }
        val losses = netRValues.count { it <= 0.0 }
        val winRate = if (resolved.isNotEmpty()) (wins.toDouble() / resolved.size.toDouble()) * 100.0 else 0.0
        val avgR = if (netRValues.isNotEmpty()) netRValues.average() else 0.0

        var equity = 0.0
        var peak = 0.0
        var maxDd = 0.0
        for (r in netRValues) {
            equity += r
            if (equity > peak) peak = equity
            val dd = peak - equity
            if (dd > maxDd) maxDd = dd
        }

        val byExchange = ExchangeId.entries.associateWith { ex ->
            summarizeGroup(scoped.filter { it.exchange == ex }, costConfig)
        }
        val byTimeframe = Timeframe.entries.associateWith { tf ->
            summarizeGroup(scoped.filter { it.timeframe == tf }, costConfig)
        }

        return PerformanceWindowMetrics(
            totalSignals = scoped.size,
            closedSignals = resolved.size,
            activeUnfinishedSignals = activeUnfinished,
            winningSignals = wins,
            losingSignals = losses,
            expiredSignals = expired,
            winRatePercent = winRate,
            averageRMultiple = avgR,
            maxDrawdownR = maxDd,
            byExchange = byExchange,
            byTimeframe = byTimeframe
        )
    }

    private fun summarizeGroup(
        signals: List<TradingSignal>,
        costConfig: PerformanceCostConfig
    ): GroupPerformance {
        val resolved = signals.filter { isClosedResolved(it) }
        val netRs = resolved.map { sig ->
            resolveGrossR(sig) - computeRoundTripCostInR(sig, costConfig)
        }
        val wins = netRs.count { it > 0.0 }
        val losses = netRs.count { it <= 0.0 }
        val winRate = if (resolved.isNotEmpty()) (wins.toDouble() / resolved.size.toDouble()) * 100.0 else 0.0
        val avgR = if (netRs.isNotEmpty()) netRs.average() else 0.0
        return GroupPerformance(
            total = signals.size,
            closed = resolved.size,
            wins = wins,
            losses = losses,
            winRatePercent = winRate,
            averageR = avgR
        )
    }
}
