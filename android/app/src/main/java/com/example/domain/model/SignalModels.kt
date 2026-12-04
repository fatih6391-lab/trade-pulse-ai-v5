package com.example.domain.model

enum class SignalDirection {
    LONG,
    SHORT
}

enum class SignalStrengthBand(val label: String) {
    VERY_STRONG("Very Strong"), // 90 - 100
    STRONG("Strong"),           // 80 - 89
    MODERATE("Moderate"),       // 70 - 79
    NO_SIGNAL("No Signal");     // < 70

    companion object {
        fun fromScore(score: Int): SignalStrengthBand = when {
            score >= 90 -> VERY_STRONG
            score >= 80 -> STRONG
            score >= 70 -> MODERATE
            else -> NO_SIGNAL
        }
    }
}

enum class SignalStatus(val label: String, val isTerminal: Boolean) {
    ACTIVE("Active", false),
    TP1_HIT("TP1 Hit", false),
    TP2_HIT("TP2 Hit", false),
    TP3_HIT("TP3 Hit", true),
    STOP_LOSS_HIT("Stop Loss", true),
    EXPIRED("Expired", true);

    val isWin: Boolean get() = this == TP1_HIT || this == TP2_HIT || this == TP3_HIT
    val isClosedWin: Boolean get() = this == TP3_HIT
    val isLoss: Boolean get() = this == STOP_LOSS_HIT
}

data class ScoreBreakdown(
    val trendAlignment: Int,        // 0..25
    val momentum: Int,              // 0..20
    val volumeConfirmation: Int,    // 0..15
    val rsiMacdConfirmation: Int,   // 0..15
    val supportResistance: Int,     // 0..15
    val multiTimeframe: Int         // 0..10
) {
    val total: Int
        get() = (trendAlignment + momentum + volumeConfirmation +
            rsiMacdConfirmation + supportResistance + multiTimeframe).coerceIn(0, 100)
}

data class IndicatorSnapshot(
    val ema9: Double,
    val ema21: Double,
    val ema50: Double,
    val ema200: Double,
    val rsi14: Double,
    val macdLine: Double,
    val macdSignal: Double,
    val macdHistogram: Double,
    val bollingerUpper: Double,
    val bollingerMiddle: Double,
    val bollingerLower: Double,
    val atr14: Double,
    val vwap: Double,
    val volume: Double,
    val volumeSma20: Double,
    val adx14: Double,
    val plusDi14: Double,
    val minusDi14: Double,
    val nearestSupport: Double,
    val nearestResistance: Double
) {
    val volumeRatio: Double
        get() = if (volumeSma20 > 0.0) volume / volumeSma20 else 0.0
}

data class HigherTimeframeConfirmation(
    val higherTimeframe: Timeframe?,
    val agreed: Boolean,
    val htfTrend: String, // "BULLISH", "BEARISH", "NEUTRAL", "UNAVAILABLE", "HIGHEST_TIMEFRAME"
    val htfEma50: Double? = null,
    val htfEma200: Double? = null,
    val htfRsi14: Double? = null,
    val isHighestTimeframe: Boolean = false,
    val confirmationNote: String = ""
)

data class RiskConfig(
    val stopLossAtrMultiplier: Double = 1.5,
    val tp1RMultiple: Double = 1.0,
    val tp2RMultiple: Double = 2.0,
    val tp3RMultiple: Double = 3.0
)

data class AiSignalExplanation(
    val summary: String,
    val whyDetected: String,
    val supportingIndicators: List<String>,
    val disagreeingIndicators: List<String>,
    val higherTimeframeContext: String,
    val keyRisks: List<String>,
    val entryExitRationale: String,
    val isPlaceholderFallback: Boolean,
    val providerNotice: String
)

data class TradingSignal(
    val id: String,
    val exchange: ExchangeId,
    val symbol: String,
    val rawSymbol: String,
    val direction: SignalDirection,
    val timeframe: Timeframe,
    val score: Int,
    val scoreBreakdown: ScoreBreakdown,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val takeProfit3: Double,
    val riskRewardRatio: Double,
    val status: SignalStatus,
    val realizedRMultiple: Double?,
    val createdAtMs: Long,
    val candleCloseTimeMs: Long,
    val updatedAtMs: Long,
    val indicators: IndicatorSnapshot,
    val htfConfirmation: HigherTimeframeConfirmation,
    val aiExplanation: AiSignalExplanation?,
    val quoteVolume24h: Double,
    /** V5: market context captured at signal time (BTC regime, funding, stop method...). */
    val contextNote: String? = null
) {
    val strengthBand: SignalStrengthBand get() = SignalStrengthBand.fromScore(score)
}

data class ScannerStatusSnapshot(
    val isRunning: Boolean = false,
    val isContinuous: Boolean = false,
    val currentExchange: ExchangeId? = null,
    val currentSymbol: String? = null,
    val currentTimeframe: Timeframe? = null,
    val completedTasks: Int = 0,
    val totalTasks: Int = 0,
    val signalsGeneratedThisRun: Int = 0,
    val duplicatesSkippedThisRun: Int = 0,
    val errorsThisRun: Int = 0,
    val lastCompletedRunMs: Long? = null,
    val statusMessage: String = "Scanner idle"
) {
    val progress: Float
        get() = if (totalTasks > 0) (completedTasks.toFloat() / totalTasks.toFloat()).coerceIn(0f, 1f) else 0f
}

data class BacktestConfig(
    val exchange: ExchangeId,
    val symbol: String,
    val timeframe: Timeframe,
    val minScore: Int = 80,
    val feePercentPerSide: Double = 0.10,   // 0.10% spot taker fee
    val spreadPercent: Double = 0.04,       // 0.04% bid-ask spread
    val slippagePercent: Double = 0.05,     // 0.05% execution slippage
    val riskConfig: RiskConfig = RiskConfig()
)

data class BacktestTrade(
    val direction: SignalDirection,
    val score: Int,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val stopLoss: Double,
    val takeProfit3: Double,
    val netRMultiple: Double,
    val exitReason: String, // "TP3", "TP2", "TP1", "STOP_LOSS", "END_OF_DATA"
    val isOutOfSample: Boolean
)

data class BacktestMetrics(
    val totalTrades: Int,
    val winningTrades: Int,
    val losingTrades: Int,
    val winRatePercent: Double,
    val profitFactor: Double,
    val averageR: Double,
    val maxDrawdownR: Double,
    val netR: Double
)

data class BacktestResult(
    val config: BacktestConfig,
    val candlesAnalyzed: Int,
    val overall: BacktestMetrics,
    val inSample: BacktestMetrics,
    val outOfSample: BacktestMetrics,
    val longMetrics: BacktestMetrics,
    val shortMetrics: BacktestMetrics,
    val equityCurveR: List<Double>,
    val trades: List<BacktestTrade>,
    val executedAtMs: Long
)

data class PerformanceWindowMetrics(
    val totalSignals: Int,
    val closedSignals: Int,
    val activeUnfinishedSignals: Int,
    val winningSignals: Int,
    val losingSignals: Int,
    val expiredSignals: Int,
    val winRatePercent: Double,      // Computed ONLY over closed wins/losses; unfinished never counted as wins
    val averageRMultiple: Double,
    val maxDrawdownR: Double,
    val byExchange: Map<ExchangeId, GroupPerformance>,
    val byTimeframe: Map<Timeframe, GroupPerformance>
)

data class GroupPerformance(
    val total: Int,
    val closed: Int,
    val wins: Int,
    val losses: Int,
    val winRatePercent: Double,
    val averageR: Double
)
