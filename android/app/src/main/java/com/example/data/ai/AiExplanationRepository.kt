package com.example.data.ai

import com.example.localization.AppStrings

import com.example.domain.model.AiSignalExplanation
import com.example.domain.model.SignalDirection
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import java.util.Locale
import kotlin.math.abs

/**
 * Single AI explanation interface for Trade Pulse AI.
 *
 * All AI narratives are routed through this abstraction so a Firebase AI Logic (Gemini)
 * implementation can be plugged in seamlessly when Firebase is enabled, while guaranteeing
 * a verified deterministic technical fallback that never fabricates prices or indicators.
 */
interface AiExplanationRepository {
    suspend fun explainSignal(signal: TradingSignal): AiSignalExplanation
}

/**
 * Deterministic verified technical fallback implementation used when Firebase AI Logic
 * is not enabled. Uses strictly calculated indicator telemetry and calculated risk levels.
 */
class DeterministicFallbackAiRepository : AiExplanationRepository {

    companion object {
        val FIREBASE_NOTICE =
            AppStrings.tr("Sample deterministic explanation active — live Gemini AI analysis requires Firebase AI Logic.")
    }

    override suspend fun explainSignal(signal: TradingSignal): AiSignalExplanation {
        val ind = signal.indicators
        val isLong = signal.direction == SignalDirection.LONG
        val dirWord = if (isLong) AppStrings.tr("LONG") else AppStrings.tr("SHORT")
        val supporting = mutableListOf<String>()
        val disagreeing = mutableListOf<String>()
        val risks = mutableListOf<String>()

        // 1. EMA Stack & EMA 200
        val emaAligned = if (isLong) {
            ind.ema9 > ind.ema21 && ind.ema21 > ind.ema50
        } else {
            ind.ema9 < ind.ema21 && ind.ema21 < ind.ema50
        }
        if (emaAligned) {
            supporting.add(
                AppStrings.tr("EMA 9/21/50 stack aligned ${if (isLong) "bullish" else "bearish"} ") +
                    AppStrings.tr("(${Formatters.formatPrice(ind.ema9)} / ${Formatters.formatPrice(ind.ema21)} / ${Formatters.formatPrice(ind.ema50)}).")
            )
        } else {
            disagreeing.add(AppStrings.tr("Short- and medium-term EMA stack (9/21/50) is only partially aligned."))
        }

        val ema200Aligned = if (isLong) signal.entryPrice > ind.ema200 else signal.entryPrice < ind.ema200
        if (ema200Aligned) {
            supporting.add(
                AppStrings.tr("Price (${Formatters.formatPrice(signal.entryPrice)}) holds ") +
                    AppStrings.tr("${if (isLong) "above" else "below"} EMA 200 (${Formatters.formatPrice(ind.ema200)}).")
            )
        } else {
            disagreeing.add(
                AppStrings.tr("Price is trading ${if (isLong) "below" else "above"} EMA 200 (${Formatters.formatPrice(ind.ema200)}), creating counter-trend macro friction.")
            )
            risks.add(AppStrings.tr("Counter-trend exposure relative to the 200-period exponential moving average."))
        }

        // 2. RSI 14
        val rsiFmt = String.format(Locale.US, AppStrings.tr("%.1f"), ind.rsi14)
        val rsiOptimal = if (isLong) ind.rsi14 in 48.0..69.0 else ind.rsi14 in 31.0..52.0
        if (rsiOptimal) {
            supporting.add(AppStrings.tr("RSI(14) at $rsiFmt reflects constructive ${if (isLong) "bullish" else "bearish"} momentum without extreme exhaustion."))
        } else if ((isLong && ind.rsi14 > 70.0) || (!isLong && ind.rsi14 < 30.0)) {
            disagreeing.add(AppStrings.tr("RSI(14) at $rsiFmt is stretched into ${if (isLong) "overbought" else "oversold"} territory."))
            risks.add(AppStrings.tr("Elevated mean-reversion risk with RSI(14) at $rsiFmt."))
        } else {
            disagreeing.add(AppStrings.tr("RSI(14) at $rsiFmt has not yet entered optimal directional expansion range."))
        }

        // 3. MACD
        val macdAligned = if (isLong) {
            ind.macdLine > ind.macdSignal && ind.macdHistogram > 0.0
        } else {
            ind.macdLine < ind.macdSignal && ind.macdHistogram < 0.0
        }
        if (macdAligned) {
            supporting.add(AppStrings.tr("MACD line confirms ${if (isLong) "positive" else "negative"} crossover with histogram at ${String.format(Locale.US, "%.4f", ind.macdHistogram)}."))
        } else {
            disagreeing.add(AppStrings.tr("MACD histogram (${String.format(Locale.US, "%.4f", ind.macdHistogram)}) has not fully confirmed directional expansion."))
        }

        // 4. Volume & VWAP
        val volRatioFmt = String.format(Locale.US, AppStrings.tr("%.2fx"), ind.volumeRatio)
        if (ind.volumeRatio >= 1.10) {
            supporting.add(AppStrings.tr("Completed bar volume ($volRatioFmt 20-bar SMA) confirms active participation."))
        } else {
            disagreeing.add(AppStrings.tr("Volume ($volRatioFmt 20-bar SMA) is muted relative to the 20-period average."))
            risks.add(AppStrings.tr("Below-average participation could slow follow-through toward TP2/TP3."))
        }

        val vwapAligned = if (isLong) signal.entryPrice >= ind.vwap else signal.entryPrice <= ind.vwap
        if (vwapAligned) {
            supporting.add(AppStrings.tr("Price trades ${if (isLong) "above" else "below"} session VWAP (${Formatters.formatPrice(ind.vwap)})."))
        } else {
            disagreeing.add(AppStrings.tr("Price remains on the opposing side of session VWAP (${Formatters.formatPrice(ind.vwap)})."))
        }

        // 5. ADX
        val adxFmt = String.format(Locale.US, AppStrings.tr("%.1f"), ind.adx14)
        if (ind.adx14 >= 20.0) {
            supporting.add(AppStrings.tr("ADX(14) at $adxFmt indicates active trend strength (+DI ${String.format(Locale.US, "%.1f", ind.plusDi14)} / -DI ${String.format(Locale.US, "%.1f", ind.minusDi14)})."))
        } else {
            disagreeing.add(AppStrings.tr("ADX(14) at $adxFmt signals a low-trend / range-bound regime."))
            risks.add(AppStrings.tr("Low ADX ($adxFmt) raises choppy whipsaw probability around entry."))
        }

        // 6. Higher timeframe context
        val htf = signal.htfConfirmation
        val htfContext = when {
            htf.higherTimeframe != null && htf.agreed ->
                AppStrings.tr("Higher timeframe (${htf.higherTimeframe.code}) confirms ${htf.htfTrend} structure ") +
                    AppStrings.tr("(HTF RSI ${htf.htfRsi14?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A"}), adding +${signal.scoreBreakdown.multiTimeframe}/10 MTF score.")
            htf.higherTimeframe != null && htf.htfTrend == "UNAVAILABLE" ->
                AppStrings.tr("Higher timeframe (${htf.higherTimeframe.code}) data was unavailable at snapshot time; primary ${signal.timeframe.code} structure scored independently.")
            htf.higherTimeframe != null -> {
                risks.add(AppStrings.tr("Higher timeframe (${htf.higherTimeframe.code}) currently reads ${htf.htfTrend}, not fully aligned with $dirWord."))
                AppStrings.tr("Higher timeframe (${htf.higherTimeframe.code}) reads ${htf.htfTrend}, contrasting with the primary ${signal.timeframe.code} $dirWord setup.")
            }
            else ->
                AppStrings.tr("Primary 4h macro structure evaluated directly against EMA 200 (${htf.htfTrend}).")
        }

        // 7. Support/Resistance proximity risk
        val riskDist = abs(signal.entryPrice - signal.stopLoss)
        val riskPct = if (signal.entryPrice > 0.0) (riskDist / signal.entryPrice) * 100.0 else 0.0
        val atrPct = if (signal.entryPrice > 0.0) (ind.atr14 / signal.entryPrice) * 100.0 else 0.0
        if (atrPct > 3.0) {
            risks.add(AppStrings.tr("Elevated volatility: ATR(14) is ${String.format(Locale.US, "%.2f%%", atrPct)} of price; size position conservatively."))
        }
        risks.add(AppStrings.tr("Heuristic technical score (${signal.score}/100) is not a guaranteed probability of profit; always respect stop-loss invalidation."))

        val whyDetected = AppStrings.tr("Verified ${signal.timeframe.code} $dirWord signal on ${signal.exchange.displayName} ${signal.symbol} ") +
            AppStrings.tr("scored ${signal.score}/100 (${signal.strengthBand.label}) on completed candle close at ${Formatters.formatPrice(signal.entryPrice)} ") +
            AppStrings.tr("with Trend ${signal.scoreBreakdown.trendAlignment}/25, Momentum ${signal.scoreBreakdown.momentum}/20, and Volume ${signal.scoreBreakdown.volumeConfirmation}/15.")

        val entryExitRationale = AppStrings.tr("Entry anchored at completed close ${Formatters.formatPrice(signal.entryPrice)}. ") +
            AppStrings.tr("ATR(14) is ${Formatters.formatPrice(ind.atr14)} (${String.format(Locale.US, "%.2f%%", atrPct)}), placing invalidation Stop Loss at ") +
            AppStrings.tr("${Formatters.formatPrice(signal.stopLoss)} (${String.format(Locale.US, "%.2f%%", riskPct)} risk distance). ") +
            AppStrings.tr("Scaled targets sit at TP1 ${Formatters.formatPrice(signal.takeProfit1)}, TP2 ${Formatters.formatPrice(signal.takeProfit2)}, ") +
            AppStrings.tr("and TP3 ${Formatters.formatPrice(signal.takeProfit3)} (up to 1:${String.format(Locale.US, "%.1f", signal.riskRewardRatio)} R:R). ") +
            AppStrings.tr("Nearest structural Support: ${Formatters.formatPrice(ind.nearestSupport)} | Resistance: ${Formatters.formatPrice(ind.nearestResistance)}.")

        return AiSignalExplanation(
            summary = AppStrings.tr("${signal.symbol} $dirWord (${signal.score}/100) on ${signal.exchange.displayName} ${signal.timeframe.code} — ") +
                AppStrings.tr("${supporting.size} confirming factors, ${disagreeing.size} caveats, HTF ${htf.htfTrend}."),
            whyDetected = whyDetected,
            supportingIndicators = supporting,
            disagreeingIndicators = if (disagreeing.isEmpty()) listOf(AppStrings.tr("No major primary indicator disagreements detected at snapshot close.")) else disagreeing,
            higherTimeframeContext = htfContext,
            keyRisks = risks,
            entryExitRationale = entryExitRationale,
            isPlaceholderFallback = true,
            providerNotice = FIREBASE_NOTICE
        )
    }
}
