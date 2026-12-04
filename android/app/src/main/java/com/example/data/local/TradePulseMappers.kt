package com.example.data.local

import com.example.domain.model.AiSignalExplanation
import com.example.domain.model.Candle
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.MarketTicker
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import org.json.JSONArray
import org.json.JSONObject

fun ExchangeHealth.toEntity(): ExchangeEntity = ExchangeEntity(
    id = exchange.id,
    displayName = exchange.displayName,
    state = state.name,
    latencyMs = latencyMs,
    discoveredUsdtPairs = discoveredUsdtPairs,
    liquidUsdtPairs = liquidUsdtPairs,
    lastCheckedMs = lastCheckedMs,
    errorMessage = errorMessage
)

fun ExchangeEntity.toDomain(): ExchangeHealth = ExchangeHealth(
    exchange = ExchangeId.fromId(id),
    state = runCatching { ConnectionState.valueOf(state) }.getOrDefault(ConnectionState.OFFLINE),
    latencyMs = latencyMs,
    discoveredUsdtPairs = discoveredUsdtPairs,
    liquidUsdtPairs = liquidUsdtPairs,
    lastCheckedMs = lastCheckedMs,
    errorMessage = errorMessage
)

fun MarketTicker.toEntity(): MarketEntity = MarketEntity(
    exchangeId = exchange.id,
    symbol = symbol,
    rawSymbol = rawSymbol,
    baseAsset = baseAsset,
    quoteAsset = quoteAsset,
    lastPrice = lastPrice,
    priceChangePercent24h = priceChangePercent24h,
    high24h = high24h,
    low24h = low24h,
    quoteVolume24h = quoteVolume24h,
    updatedAtMs = timestampMs
)

fun MarketEntity.toDomain(): MarketTicker = MarketTicker(
    exchange = ExchangeId.fromId(exchangeId),
    symbol = symbol,
    rawSymbol = rawSymbol,
    baseAsset = baseAsset,
    quoteAsset = quoteAsset,
    lastPrice = lastPrice,
    priceChangePercent24h = priceChangePercent24h,
    high24h = high24h,
    low24h = low24h,
    quoteVolume24h = quoteVolume24h,
    timestampMs = updatedAtMs
)

fun Candle.toEntity(exchange: ExchangeId, symbol: String, timeframe: Timeframe): CandleEntity = CandleEntity(
    exchangeId = exchange.id,
    symbol = symbol,
    timeframe = timeframe.code,
    openTimeMs = openTimeMs,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
    closeTimeMs = closeTimeMs
)

fun CandleEntity.toDomain(): Candle = Candle(
    openTimeMs = openTimeMs,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
    closeTimeMs = closeTimeMs
)

fun AiSignalExplanation.toJsonString(): String {
    return JSONObject().apply {
        put("summary", summary)
        put("whyDetected", whyDetected)
        put("supportingIndicators", JSONArray(supportingIndicators))
        put("disagreeingIndicators", JSONArray(disagreeingIndicators))
        put("higherTimeframeContext", higherTimeframeContext)
        put("keyRisks", JSONArray(keyRisks))
        put("entryExitRationale", entryExitRationale)
        put("isPlaceholderFallback", isPlaceholderFallback)
        put("providerNotice", providerNotice)
    }.toString()
}

fun parseAiExplanationJson(raw: String?): AiSignalExplanation? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        fun jsonList(key: String): List<String> {
            val arr = obj.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }
        AiSignalExplanation(
            summary = obj.optString("summary"),
            whyDetected = obj.optString("whyDetected"),
            supportingIndicators = jsonList("supportingIndicators"),
            disagreeingIndicators = jsonList("disagreeingIndicators"),
            higherTimeframeContext = obj.optString("higherTimeframeContext"),
            keyRisks = jsonList("keyRisks"),
            entryExitRationale = obj.optString("entryExitRationale"),
            isPlaceholderFallback = obj.optBoolean("isPlaceholderFallback", true),
            providerNotice = obj.optString("providerNotice")
        )
    }.getOrNull()
}

fun TradingSignal.toEntity(): SignalEntity = SignalEntity(
    id = id,
    exchangeId = exchange.id,
    symbol = symbol,
    rawSymbol = rawSymbol,
    direction = direction.name,
    timeframe = timeframe.code,
    score = score,
    trendScore = scoreBreakdown.trendAlignment,
    momentumScore = scoreBreakdown.momentum,
    volumeScore = scoreBreakdown.volumeConfirmation,
    rsiMacdScore = scoreBreakdown.rsiMacdConfirmation,
    srScore = scoreBreakdown.supportResistance,
    mtfScore = scoreBreakdown.multiTimeframe,
    entryPrice = entryPrice,
    stopLoss = stopLoss,
    takeProfit1 = takeProfit1,
    takeProfit2 = takeProfit2,
    takeProfit3 = takeProfit3,
    riskRewardRatio = riskRewardRatio,
    status = status.name,
    realizedRMultiple = realizedRMultiple,
    createdAtMs = createdAtMs,
    candleCloseTimeMs = candleCloseTimeMs,
    updatedAtMs = updatedAtMs,
    quoteVolume24h = quoteVolume24h,
    ema9 = indicators.ema9,
    ema21 = indicators.ema21,
    ema50 = indicators.ema50,
    ema200 = indicators.ema200,
    rsi14 = indicators.rsi14,
    macdLine = indicators.macdLine,
    macdSignal = indicators.macdSignal,
    macdHistogram = indicators.macdHistogram,
    bollingerUpper = indicators.bollingerUpper,
    bollingerMiddle = indicators.bollingerMiddle,
    bollingerLower = indicators.bollingerLower,
    atr14 = indicators.atr14,
    vwap = indicators.vwap,
    volume = indicators.volume,
    volumeSma20 = indicators.volumeSma20,
    adx14 = indicators.adx14,
    plusDi14 = indicators.plusDi14,
    minusDi14 = indicators.minusDi14,
    nearestSupport = indicators.nearestSupport,
    nearestResistance = indicators.nearestResistance,
    htfCode = htfConfirmation.higherTimeframe?.code,
    htfAgreed = htfConfirmation.agreed,
    htfTrend = htfConfirmation.htfTrend,
    htfEma50 = htfConfirmation.htfEma50,
    htfEma200 = htfConfirmation.htfEma200,
    htfRsi14 = htfConfirmation.htfRsi14,
    explanationSummary = aiExplanation?.summary,
    explanationJson = aiExplanation?.toJsonString(),
    contextNote = contextNote
)

fun SignalEntity.toDomain(): TradingSignal = TradingSignal(
    id = id,
    exchange = ExchangeId.fromId(exchangeId),
    symbol = symbol,
    rawSymbol = rawSymbol,
    direction = runCatching { SignalDirection.valueOf(direction) }.getOrDefault(SignalDirection.LONG),
    timeframe = Timeframe.fromCode(timeframe),
    score = score,
    scoreBreakdown = ScoreBreakdown(
        trendAlignment = trendScore,
        momentum = momentumScore,
        volumeConfirmation = volumeScore,
        rsiMacdConfirmation = rsiMacdScore,
        supportResistance = srScore,
        multiTimeframe = mtfScore
    ),
    entryPrice = entryPrice,
    stopLoss = stopLoss,
    takeProfit1 = takeProfit1,
    takeProfit2 = takeProfit2,
    takeProfit3 = takeProfit3,
    riskRewardRatio = riskRewardRatio,
    status = runCatching { SignalStatus.valueOf(status) }.getOrDefault(SignalStatus.ACTIVE),
    realizedRMultiple = realizedRMultiple,
    createdAtMs = createdAtMs,
    candleCloseTimeMs = candleCloseTimeMs,
    updatedAtMs = updatedAtMs,
    indicators = IndicatorSnapshot(
        ema9 = ema9,
        ema21 = ema21,
        ema50 = ema50,
        ema200 = ema200,
        rsi14 = rsi14,
        macdLine = macdLine,
        macdSignal = macdSignal,
        macdHistogram = macdHistogram,
        bollingerUpper = bollingerUpper,
        bollingerMiddle = bollingerMiddle,
        bollingerLower = bollingerLower,
        atr14 = atr14,
        vwap = vwap,
        volume = volume,
        volumeSma20 = volumeSma20,
        adx14 = adx14,
        plusDi14 = plusDi14,
        minusDi14 = minusDi14,
        nearestSupport = nearestSupport,
        nearestResistance = nearestResistance
    ),
    htfConfirmation = HigherTimeframeConfirmation(
        higherTimeframe = htfCode?.let { Timeframe.fromCode(it) },
        agreed = htfAgreed,
        htfTrend = htfTrend,
        htfEma50 = htfEma50,
        htfEma200 = htfEma200,
        htfRsi14 = htfRsi14,
        isHighestTimeframe = (htfCode == null && timeframe.equals("4h", ignoreCase = true)) || htfTrend == "HIGHEST_TIMEFRAME",
        confirmationNote = when {
            htfTrend == "HIGHEST_TIMEFRAME" || (htfCode == null && timeframe.equals("4h", ignoreCase = true)) ->
                "4h is the highest available timeframe"
            htfTrend == "UNAVAILABLE" -> "Higher timeframe data unavailable — not confirmed"
            else -> ""
        }
    ),
    aiExplanation = parseAiExplanationJson(explanationJson),
    quoteVolume24h = quoteVolume24h,
    contextNote = contextNote
)
