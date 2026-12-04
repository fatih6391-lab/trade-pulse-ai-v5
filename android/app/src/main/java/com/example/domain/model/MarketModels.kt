package com.example.domain.model

data class Candle(
    val openTimeMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val closeTimeMs: Long
) {
    val isBullish: Boolean get() = close >= open
    val range: Double get() = (high - low).coerceAtLeast(0.0)
}

data class MarketTicker(
    val exchange: ExchangeId,
    val symbol: String,        // Normalized e.g. "BTC/USDT"
    val rawSymbol: String,     // Exchange-native e.g. "BTC-USDT", "BTCUSDT", "BTC_USDT"
    val baseAsset: String,
    val quoteAsset: String,
    val lastPrice: Double,
    val priceChangePercent24h: Double,
    val high24h: Double,
    val low24h: Double,
    val quoteVolume24h: Double,
    val timestampMs: Long
)

enum class ConnectionState {
    CONNECTED,
    DEGRADED,
    OFFLINE,
    CHECKING
}

data class ExchangeHealth(
    val exchange: ExchangeId,
    val state: ConnectionState,
    val latencyMs: Long? = null,
    val discoveredUsdtPairs: Int = 0,
    val liquidUsdtPairs: Int = 0,
    val lastCheckedMs: Long = 0L,
    val errorMessage: String? = null
)

data class VolatilityOverview(
    val averageRangePercent24h: Double,
    val regimeLabel: String, // "LOW", "MODERATE", "ELEVATED", "HIGH"
    val advancingCount: Int,
    val decliningCount: Int,
    val sampleSize: Int
)
