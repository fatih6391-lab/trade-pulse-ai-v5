package com.example.domain.model

enum class ExchangeId(
    val id: String,
    val displayName: String,
    val minRequestIntervalMs: Long
) {
    OKX("okx", "OKX", 180L),
    BINANCE("binance", "Binance", 150L),
    BYBIT("bybit", "Bybit", 180L),
    MEXC("mexc", "MEXC", 200L),
    GATEIO("gateio", "Gate.io", 200L),
    BINGX("bingx", "BingX", 220L);

    companion object {
        fun fromId(id: String): ExchangeId =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OKX
    }
}

enum class Timeframe(
    val code: String,
    val durationMs: Long,
    val okxBar: String,
    val binanceInterval: String,
    val bybitInterval: String,
    val mexcInterval: String,
    val gateInterval: String,
    val bingxInterval: String
) {
    M5("5m", 5 * 60_000L, "5m", "5m", "5", "5m", "5m", "5m"),
    M15("15m", 15 * 60_000L, "15m", "15m", "15", "15m", "15m", "15m"),
    H1("1h", 60 * 60_000L, "1H", "1h", "60", "60m", "1h", "1h"),
    H4("4h", 4 * 60 * 60_000L, "4H", "4h", "240", "4h", "4h", "4h");

    fun higherTimeframe(): Timeframe? = when (this) {
        M5 -> M15
        M15 -> H1
        H1 -> H4
        H4 -> null
    }

    companion object {
        fun fromCode(code: String): Timeframe =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: M15
    }
}
