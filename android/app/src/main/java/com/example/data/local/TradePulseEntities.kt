package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "exchanges")
data class ExchangeEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val state: String,
    val latencyMs: Long?,
    val discoveredUsdtPairs: Int,
    val liquidUsdtPairs: Int,
    val lastCheckedMs: Long,
    val errorMessage: String?
)

@Entity(
    tableName = "markets",
    primaryKeys = ["exchangeId", "symbol"]
)
data class MarketEntity(
    val exchangeId: String,
    val symbol: String,
    val rawSymbol: String,
    val baseAsset: String,
    val quoteAsset: String,
    val lastPrice: Double,
    val priceChangePercent24h: Double,
    val high24h: Double,
    val low24h: Double,
    val quoteVolume24h: Double,
    val updatedAtMs: Long
)

@Entity(
    tableName = "market_candles",
    primaryKeys = ["exchangeId", "symbol", "timeframe", "openTimeMs"],
    indices = [Index(value = ["exchangeId", "symbol", "timeframe"])]
)
data class CandleEntity(
    val exchangeId: String,
    val symbol: String,
    val timeframe: String,
    val openTimeMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val closeTimeMs: Long
)

/**
 * Immutable creation snapshot of a qualified trading signal alongside its latest tracked status.
 * Creation-time fields (entry, SL, TPs, score breakdown, indicator telemetry) are never overwritten.
 */
@Entity(
    tableName = "signals",
    indices = [
        Index(value = ["exchangeId", "symbol", "timeframe", "direction"]),
        Index(value = ["createdAtMs"])
    ]
)
data class SignalEntity(
    @PrimaryKey val id: String,
    val exchangeId: String,
    val symbol: String,
    val rawSymbol: String,
    val direction: String,
    val timeframe: String,
    val score: Int,
    val trendScore: Int,
    val momentumScore: Int,
    val volumeScore: Int,
    val rsiMacdScore: Int,
    val srScore: Int,
    val mtfScore: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val takeProfit3: Double,
    val riskRewardRatio: Double,
    val status: String,
    val realizedRMultiple: Double?,
    val createdAtMs: Long,
    val candleCloseTimeMs: Long,
    val updatedAtMs: Long,
    val quoteVolume24h: Double,
    // Embedded immutable technical indicator snapshot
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
    val nearestResistance: Double,
    // Higher timeframe snapshot
    val htfCode: String?,
    val htfAgreed: Boolean,
    val htfTrend: String,
    val htfEma50: Double?,
    val htfEma200: Double?,
    val htfRsi14: Double?,
    // AI / deterministic explanation JSON or fields
    val explanationSummary: String?,
    val explanationJson: String?,
    // V5: market context note (BTC regime, funding, stop method). Added in DB version 2.
    val contextNote: String? = null
)

@Entity(
    tableName = "signal_status_updates",
    indices = [Index(value = ["signalId"])]
)
data class SignalStatusUpdateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val signalId: String,
    val previousStatus: String,
    val newStatus: String,
    val triggerPrice: Double,
    val realizedRMultiple: Double?,
    val timestampMs: Long
)

@Entity(
    tableName = "notification_history",
    indices = [Index(value = ["dedupKey"], unique = true)]
)
data class NotificationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val signalId: String,
    val eventType: String, // NEW_SIGNAL, TP1, TP2, TP3, STOP_LOSS, EXPIRED
    val dedupKey: String,  // "$signalId:$eventType"
    val channel: String,   // "TELEGRAM"
    val success: Boolean,
    val messagePreview: String,
    val errorMessage: String?,
    val sentAtMs: Long
)

@Entity(
    tableName = "watchlist_items",
    primaryKeys = ["exchangeId", "symbol"]
)
data class WatchlistEntity(
    val exchangeId: String,
    val symbol: String,
    val addedAtMs: Long
)

@Entity(tableName = "backtest_runs")
data class BacktestRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val exchangeId: String,
    val symbol: String,
    val timeframe: String,
    val minScore: Int,
    val totalTrades: Int,
    val winRatePercent: Double,
    val profitFactor: Double,
    val averageR: Double,
    val maxDrawdownR: Double,
    val outOfSampleWinRate: Double,
    val executedAtMs: Long
)
