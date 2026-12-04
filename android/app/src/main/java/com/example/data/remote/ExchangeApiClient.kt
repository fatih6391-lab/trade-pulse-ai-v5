package com.example.data.remote

import android.util.Log
import com.example.domain.model.Candle
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.MarketTicker
import com.example.domain.model.Timeframe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private const val TAG = "ExchangeApiClient"

/**
 * Public market-data client for all six supported exchanges:
 * OKX, Binance, Bybit, MEXC, Gate.io, and BingX.
 *
 * Uses strictly public endpoints (zero trading keys, zero order placement).
 * Implements per-exchange rate limiting, exponential backoff retries,
 * capability-specific interval/symbol mapping, and real connection telemetry.
 */
class ExchangeApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    private val exchangeMutexes = ConcurrentHashMap<ExchangeId, Mutex>()
    private val lastRequestTimestamps = ConcurrentHashMap<ExchangeId, Long>()

    private val excludedBaseAssets = setOf(
        "USDC", "FDUSD", "TUSD", "DAI", "BUSD", "USDP", "USDE", "USDD",
        "PYUSD", "USD1", "RLUSD", "EUR", "AEUR", "EURI", "TUSDOLD", "USTC"
    )

    private fun isEligibleSpotBase(base: String): Boolean {
        val upper = base.uppercase()
        if (upper.isBlank() || upper == "USDT") return false
        if (upper in excludedBaseAssets) return false
        if (upper.endsWith("3L") || upper.endsWith("3S") ||
            upper.endsWith("5L") || upper.endsWith("5S") ||
            upper.endsWith("2L") || upper.endsWith("2S") ||
            upper.endsWith("UP") && upper.length > 4 ||
            upper.endsWith("DOWN") && upper.length > 5
        ) {
            return false
        }
        return true
    }

    fun toRawSymbol(exchange: ExchangeId, normalizedSymbol: String): String {
        val parts = normalizedSymbol.split("/")
        val base = parts.getOrNull(0)?.uppercase() ?: normalizedSymbol
        val quote = parts.getOrNull(1)?.uppercase() ?: "USDT"
        return when (exchange) {
            ExchangeId.OKX, ExchangeId.BINGX -> "$base-$quote"
            ExchangeId.BINANCE, ExchangeId.BYBIT, ExchangeId.MEXC -> "$base$quote"
            ExchangeId.GATEIO -> "${base}_$quote"
        }
    }

    suspend fun fetchSpotTickers(
        exchange: ExchangeId,
        minQuoteVolumeUsdt: Double = 0.0
    ): Pair<List<MarketTicker>, ExchangeHealth> {
        val startMs = System.currentTimeMillis()
        return try {
            val rawTickers = when (exchange) {
                ExchangeId.OKX -> fetchOkxTickers()
                ExchangeId.BINANCE -> fetchBinanceTickers()
                ExchangeId.BYBIT -> fetchBybitTickers()
                ExchangeId.MEXC -> fetchMexcTickers()
                ExchangeId.GATEIO -> fetchGateIoTickers()
                ExchangeId.BINGX -> fetchBingXTickers()
            }
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val liquid = rawTickers.filter { it.quoteVolume24h >= minQuoteVolumeUsdt }
                .sortedByDescending { it.quoteVolume24h }

            val health = ExchangeHealth(
                exchange = exchange,
                state = if (rawTickers.isNotEmpty()) ConnectionState.CONNECTED else ConnectionState.DEGRADED,
                latencyMs = latencyMs,
                discoveredUsdtPairs = rawTickers.size,
                liquidUsdtPairs = liquid.size,
                lastCheckedMs = System.currentTimeMillis(),
                errorMessage = if (rawTickers.isEmpty()) "No active USDT spot pairs returned" else null
            )
            liquid to health
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${exchange.displayName} ticker fetch failed: ${e.message}")
            val health = ExchangeHealth(
                exchange = exchange,
                state = ConnectionState.OFFLINE,
                latencyMs = null,
                discoveredUsdtPairs = 0,
                liquidUsdtPairs = 0,
                lastCheckedMs = System.currentTimeMillis(),
                errorMessage = e.message?.take(120) ?: "Connection failed"
            )
            emptyList<MarketTicker>() to health
        }
    }

    suspend fun fetchCandles(
        exchange: ExchangeId,
        symbol: String,
        timeframe: Timeframe,
        limit: Int = 300
    ): Result<List<Candle>> {
        return try {
            val rawSymbol = toRawSymbol(exchange, symbol)
            val candles = when (exchange) {
                ExchangeId.OKX -> fetchOkxCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
                ExchangeId.BINANCE -> fetchBinanceCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
                ExchangeId.BYBIT -> fetchBybitCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
                ExchangeId.MEXC -> fetchMexcCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
                ExchangeId.GATEIO -> fetchGateIoCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
                ExchangeId.BINGX -> fetchBingXCandles(rawSymbol, timeframe, limit.coerceAtMost(500))
            }
            val sanitized = candles
                .filter { it.open > 0.0 && it.high >= it.low && it.low > 0.0 && it.close > 0.0 && it.volume >= 0.0 }
                .distinctBy { it.openTimeMs }
                .sortedBy { it.openTimeMs }

            if (sanitized.isEmpty()) {
                Result.failure(IOException("${exchange.displayName} returned no valid OHLCV candles for $symbol"))
            } else {
                Result.success(sanitized)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${exchange.displayName} candle fetch failed ($symbol ${timeframe.code}): ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun executeGetWithRetry(
        exchange: ExchangeId,
        urls: List<String>,
        maxAttempts: Int = 2
    ): String {
        val mutex = exchangeMutexes.computeIfAbsent(exchange) { Mutex() }
        var lastError: Exception? = null

        for (url in urls) {
            var attempt = 0
            while (attempt < maxAttempts) {
                attempt++
                mutex.withLock {
                    val now = System.currentTimeMillis()
                    val last = lastRequestTimestamps[exchange] ?: 0L
                    val waitMs = exchange.minRequestIntervalMs - (now - last)
                    if (waitMs > 0) {
                        delay(waitMs)
                    }
                    lastRequestTimestamps[exchange] = System.currentTimeMillis()
                }

                try {
                    return withContext(Dispatchers.IO) {
                        val request = Request.Builder()
                            .url(url)
                            .header("Accept", "application/json")
                            .header("User-Agent", "TradePulseAI-Android/1.0")
                            .build()
                        httpClient.newCall(request).execute().use { response ->
                            val body = response.body?.string().orEmpty()
                            if (response.isSuccessful && body.isNotBlank()) {
                                body
                            } else {
                                val code = response.code
                                throw HttpStatusException(code, "HTTP $code from ${exchange.displayName}")
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpStatusException) {
                    lastError = e
                    // 451/403/404 -> immediately try fallback mirror URL if any
                    if (e.code == 451 || e.code == 403 || e.code == 404 || e.code == 400) {
                        break
                    }
                    if (attempt < maxAttempts) {
                        val backoffMs = if (e.code == 429) 1200L * attempt else 500L * attempt
                        delay(backoffMs)
                    }
                } catch (e: Exception) {
                    lastError = e
                    if (attempt < maxAttempts) {
                        delay(450L * attempt)
                    }
                }
            }
        }
        throw lastError ?: IOException("Request failed for ${exchange.displayName}")
    }

    // ==================== 1. OKX ====================
    private suspend fun fetchOkxTickers(): List<MarketTicker> {
        val body = executeGetWithRetry(
            ExchangeId.OKX,
            listOf("https://www.okx.com/api/v5/market/tickers?instType=SPOT")
        )
        val root = JSONObject(body)
        if (root.optString("code") != "0") {
            throw IOException("OKX error: ${root.optString("msg", "unknown")}")
        }
        val data = root.optJSONArray("data") ?: return emptyList()
        val result = ArrayList<MarketTicker>(data.length())
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val instId = item.optString("instId")
            if (!instId.endsWith("-USDT")) continue
            val base = instId.removeSuffix("-USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("last").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val open24 = item.optString("open24h").toDoubleOrNull() ?: last
            val high24 = item.optString("high24h").toDoubleOrNull() ?: last
            val low24 = item.optString("low24h").toDoubleOrNull() ?: last
            val quoteVol = item.optString("volCcy24h").toDoubleOrNull()
                ?: ((item.optString("vol24h").toDoubleOrNull() ?: 0.0) * last)
            val pct = if (open24 > 0.0) ((last - open24) / open24) * 100.0 else 0.0
            val ts = item.optString("ts").toLongOrNull() ?: System.currentTimeMillis()

            result.add(
                MarketTicker(
                    exchange = ExchangeId.OKX,
                    symbol = "$base/USDT",
                    rawSymbol = instId,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pct,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = ts
                )
            )
        }
        return result
    }

    private suspend fun fetchOkxCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val collected = mutableListOf<Candle>()
        var remaining = limit.coerceAtMost(600)
        var afterTs: Long? = null

        while (remaining > 0) {
            val pageSize = remaining.coerceAtMost(300)
            val afterParam = afterTs?.let { "&after=$it" } ?: ""
            val url = "https://www.okx.com/api/v5/market/candles?instId=$rawSymbol&bar=${timeframe.okxBar}&limit=$pageSize$afterParam"
            val body = executeGetWithRetry(ExchangeId.OKX, listOf(url))
            val root = JSONObject(body)
            if (root.optString("code") != "0") {
                throw IOException("OKX candles error: ${root.optString("msg")}")
            }
            val arr = root.optJSONArray("data") ?: break
            if (arr.length() == 0) break

            var oldestInPage = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: continue
                if (row.length() < 6) continue
                val openTime = row.optString(0).toLongOrNull() ?: continue
                val o = row.optString(1).toDoubleOrNull() ?: continue
                val h = row.optString(2).toDoubleOrNull() ?: continue
                val l = row.optString(3).toDoubleOrNull() ?: continue
                val c = row.optString(4).toDoubleOrNull() ?: continue
                val v = row.optString(5).toDoubleOrNull() ?: 0.0
                val confirmFlag = if (row.length() >= 9) row.optString(8) else ""
                val closeTime = if (confirmFlag == "0") {
                    System.currentTimeMillis() + timeframe.durationMs
                } else {
                    openTime + timeframe.durationMs
                }
                if (openTime < oldestInPage) oldestInPage = openTime
                collected.add(Candle(openTime, o, h, l, c, v, closeTime))
            }
            if (arr.length() < pageSize || oldestInPage == Long.MAX_VALUE) break
            afterTs = oldestInPage
            remaining -= arr.length()
        }
        return collected
    }

    /**
     * V5: OKX USDT perpetual context (funding rate, 4h open-interest change, 4h price change) for a base
     * asset. Returns null when the asset has no OKX perpetual or the request fails.
     */
    suspend fun fetchOkxDerivatives(baseAsset: String): com.example.domain.engine.DerivativesSnapshot? {
        val instId = "${baseAsset.uppercase()}-USDT-SWAP"
        return try {
            val funding = runCatching {
                val body = executeGetWithRetry(
                    ExchangeId.OKX,
                    listOf("https://www.okx.com/api/v5/public/funding-rate?instId=$instId")
                )
                val root = JSONObject(body)
                if (root.optString("code") != "0") null
                else root.optJSONArray("data")?.optJSONObject(0)?.optString("fundingRate")?.toDoubleOrNull()
            }.getOrNull()

            val oiChange = runCatching {
                val body = executeGetWithRetry(
                    ExchangeId.OKX,
                    listOf("https://www.okx.com/api/v5/rubik/stat/contracts/open-interest-history?instId=$instId&period=1H&limit=5")
                )
                val root = JSONObject(body)
                val arr = root.optJSONArray("data")
                if (root.optString("code") != "0" || arr == null || arr.length() < 2) null
                else {
                    // newest first: [ts, oi, oiCcy, oiUsd]
                    val newest = arr.optJSONArray(0)?.optString(1)?.toDoubleOrNull()
                    val oldest = arr.optJSONArray(arr.length() - 1)?.optString(1)?.toDoubleOrNull()
                    if (newest != null && oldest != null && oldest > 0.0) (newest - oldest) / oldest * 100.0 else null
                }
            }.getOrNull()

            val priceChange = runCatching {
                val body = executeGetWithRetry(
                    ExchangeId.OKX,
                    listOf("https://www.okx.com/api/v5/market/candles?instId=$instId&bar=1H&limit=5")
                )
                val root = JSONObject(body)
                val arr = root.optJSONArray("data")
                if (root.optString("code") != "0" || arr == null || arr.length() < 2) null
                else {
                    val lastClose = arr.optJSONArray(0)?.optString(4)?.toDoubleOrNull()
                    val firstOpen = arr.optJSONArray(arr.length() - 1)?.optString(1)?.toDoubleOrNull()
                    if (lastClose != null && firstOpen != null && firstOpen > 0.0) (lastClose - firstOpen) / firstOpen * 100.0 else null
                }
            }.getOrNull()

            if (funding == null && oiChange == null && priceChange == null) null
            else com.example.domain.engine.DerivativesSnapshot(funding, oiChange, priceChange)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    // ==================== 2. BINANCE ====================
    private suspend fun fetchBinanceTickers(): List<MarketTicker> {
        val body = executeGetWithRetry(
            ExchangeId.BINANCE,
            listOf(
                "https://data-api.binance.vision/api/v3/ticker/24hr",
                "https://api.binance.com/api/v3/ticker/24hr"
            )
        )
        val arr = JSONArray(body)
        val result = ArrayList<MarketTicker>(arr.length() / 3)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val sym = item.optString("symbol")
            if (!sym.endsWith("USDT")) continue
            val base = sym.removeSuffix("USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("lastPrice").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val pct = item.optString("priceChangePercent").toDoubleOrNull() ?: 0.0
            val high24 = item.optString("highPrice").toDoubleOrNull() ?: last
            val low24 = item.optString("lowPrice").toDoubleOrNull() ?: last
            val quoteVol = item.optString("quoteVolume").toDoubleOrNull() ?: 0.0
            val ts = item.optLong("closeTime", System.currentTimeMillis())

            result.add(
                MarketTicker(
                    exchange = ExchangeId.BINANCE,
                    symbol = "$base/USDT",
                    rawSymbol = sym,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pct,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = ts
                )
            )
        }
        return result
    }

    private suspend fun fetchBinanceCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val query = "symbol=$rawSymbol&interval=${timeframe.binanceInterval}&limit=$limit"
        val body = executeGetWithRetry(
            ExchangeId.BINANCE,
            listOf(
                "https://data-api.binance.vision/api/v3/klines?$query",
                "https://api.binance.com/api/v3/klines?$query"
            )
        )
        val arr = JSONArray(body)
        val candles = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            if (row.length() < 7) continue
            val openTime = row.optLong(0, 0L)
            if (openTime <= 0L) continue
            val o = row.optString(1).toDoubleOrNull() ?: continue
            val h = row.optString(2).toDoubleOrNull() ?: continue
            val l = row.optString(3).toDoubleOrNull() ?: continue
            val c = row.optString(4).toDoubleOrNull() ?: continue
            val v = row.optString(5).toDoubleOrNull() ?: 0.0
            val closeTime = row.optLong(6, openTime + timeframe.durationMs)
            candles.add(Candle(openTime, o, h, l, c, v, closeTime))
        }
        return candles
    }

    // ==================== 3. BYBIT ====================
    private suspend fun fetchBybitTickers(): List<MarketTicker> {
        val body = executeGetWithRetry(
            ExchangeId.BYBIT,
            listOf("https://api.bybit.com/v5/market/tickers?category=spot")
        )
        val root = JSONObject(body)
        if (root.optInt("retCode", -1) != 0) {
            throw IOException("Bybit error: ${root.optString("retMsg")}")
        }
        val list = root.optJSONObject("result")?.optJSONArray("list") ?: return emptyList()
        val now = System.currentTimeMillis()
        val result = ArrayList<MarketTicker>(list.length())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val sym = item.optString("symbol")
            if (!sym.endsWith("USDT")) continue
            val base = sym.removeSuffix("USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("lastPrice").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val pctRatio = item.optString("price24hPcnt").toDoubleOrNull() ?: 0.0
            val high24 = item.optString("highPrice24h").toDoubleOrNull() ?: last
            val low24 = item.optString("lowPrice24h").toDoubleOrNull() ?: last
            val quoteVol = item.optString("turnover24h").toDoubleOrNull() ?: 0.0

            result.add(
                MarketTicker(
                    exchange = ExchangeId.BYBIT,
                    symbol = "$base/USDT",
                    rawSymbol = sym,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pctRatio * 100.0,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = now
                )
            )
        }
        return result
    }

    private suspend fun fetchBybitCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val url = "https://api.bybit.com/v5/market/kline?category=spot&symbol=$rawSymbol&interval=${timeframe.bybitInterval}&limit=$limit"
        val body = executeGetWithRetry(ExchangeId.BYBIT, listOf(url))
        val root = JSONObject(body)
        if (root.optInt("retCode", -1) != 0) {
            throw IOException("Bybit candles error: ${root.optString("retMsg")}")
        }
        val list = root.optJSONObject("result")?.optJSONArray("list") ?: return emptyList()
        val candles = ArrayList<Candle>(list.length())
        for (i in 0 until list.length()) {
            val row = list.optJSONArray(i) ?: continue
            if (row.length() < 6) continue
            val openTime = row.optString(0).toLongOrNull() ?: continue
            val o = row.optString(1).toDoubleOrNull() ?: continue
            val h = row.optString(2).toDoubleOrNull() ?: continue
            val l = row.optString(3).toDoubleOrNull() ?: continue
            val c = row.optString(4).toDoubleOrNull() ?: continue
            val v = row.optString(5).toDoubleOrNull() ?: 0.0
            candles.add(Candle(openTime, o, h, l, c, v, openTime + timeframe.durationMs))
        }
        return candles
    }

    // ==================== 4. MEXC ====================
    private suspend fun fetchMexcTickers(): List<MarketTicker> {
        val body = executeGetWithRetry(
            ExchangeId.MEXC,
            listOf("https://api.mexc.com/api/v3/ticker/24hr")
        )
        val arr = JSONArray(body)
        val result = ArrayList<MarketTicker>(arr.length() / 2)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val sym = item.optString("symbol")
            if (!sym.endsWith("USDT")) continue
            val base = sym.removeSuffix("USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("lastPrice").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val open = item.optString("openPrice").toDoubleOrNull() ?: 0.0
            val rawPct = item.optString("priceChangePercent").toDoubleOrNull() ?: 0.0
            // Compute exact 24h percentage from open/last when available to avoid MEXC ratio ambiguity
            val pct = if (open > 0.0) ((last - open) / open) * 100.0 else if (abs(rawPct) < 2.0) rawPct * 100.0 else rawPct
            val high24 = item.optString("highPrice").toDoubleOrNull() ?: last
            val low24 = item.optString("lowPrice").toDoubleOrNull() ?: last
            val quoteVol = item.optString("quoteVolume").toDoubleOrNull() ?: 0.0
            val ts = item.optLong("closeTime", System.currentTimeMillis())

            result.add(
                MarketTicker(
                    exchange = ExchangeId.MEXC,
                    symbol = "$base/USDT",
                    rawSymbol = sym,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pct,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = ts
                )
            )
        }
        return result
    }

    private suspend fun fetchMexcCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val url = "https://api.mexc.com/api/v3/klines?symbol=$rawSymbol&interval=${timeframe.mexcInterval}&limit=$limit"
        val body = executeGetWithRetry(ExchangeId.MEXC, listOf(url))
        val arr = JSONArray(body)
        val candles = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            if (row.length() < 7) continue
            val openTime = row.optLong(0, 0L)
            if (openTime <= 0L) continue
            val o = row.optString(1).toDoubleOrNull() ?: continue
            val h = row.optString(2).toDoubleOrNull() ?: continue
            val l = row.optString(3).toDoubleOrNull() ?: continue
            val c = row.optString(4).toDoubleOrNull() ?: continue
            val v = row.optString(5).toDoubleOrNull() ?: 0.0
            val closeTime = row.optLong(6, openTime + timeframe.durationMs)
            candles.add(Candle(openTime, o, h, l, c, v, closeTime))
        }
        return candles
    }

    // ==================== 5. GATE.IO ====================
    private suspend fun fetchGateIoTickers(): List<MarketTicker> {
        val body = executeGetWithRetry(
            ExchangeId.GATEIO,
            listOf("https://api.gateio.ws/api/v4/spot/tickers")
        )
        val arr = JSONArray(body)
        val now = System.currentTimeMillis()
        val result = ArrayList<MarketTicker>(arr.length() / 2)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val pair = item.optString("currency_pair")
            if (!pair.endsWith("_USDT")) continue
            val base = pair.removeSuffix("_USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("last").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val pct = item.optString("change_percentage").toDoubleOrNull() ?: 0.0
            val high24 = item.optString("high_24h").toDoubleOrNull() ?: last
            val low24 = item.optString("low_24h").toDoubleOrNull() ?: last
            val quoteVol = item.optString("quote_volume").toDoubleOrNull() ?: 0.0

            result.add(
                MarketTicker(
                    exchange = ExchangeId.GATEIO,
                    symbol = "$base/USDT",
                    rawSymbol = pair,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pct,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = now
                )
            )
        }
        return result
    }

    private suspend fun fetchGateIoCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val url = "https://api.gateio.ws/api/v4/spot/candlesticks?currency_pair=$rawSymbol&interval=${timeframe.gateInterval}&limit=$limit"
        val body = executeGetWithRetry(ExchangeId.GATEIO, listOf(url))
        val arr = JSONArray(body)
        val candles = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            if (row.length() < 7) continue
            // Gate.io order: [ts_sec, quote_vol, close, high, low, open, base_vol, window_closed]
            val tsSec = row.optString(0).toLongOrNull() ?: continue
            val openTime = tsSec * 1000L
            val c = row.optString(2).toDoubleOrNull() ?: continue
            val h = row.optString(3).toDoubleOrNull() ?: continue
            val l = row.optString(4).toDoubleOrNull() ?: continue
            val o = row.optString(5).toDoubleOrNull() ?: continue
            val v = row.optString(6).toDoubleOrNull() ?: 0.0
            val windowClosed = if (row.length() >= 8) row.optString(7, "true") != "false" else true
            val closeTime = if (windowClosed) openTime + timeframe.durationMs else System.currentTimeMillis() + timeframe.durationMs
            candles.add(Candle(openTime, o, h, l, c, v, closeTime))
        }
        return candles
    }

    // ==================== 6. BINGX ====================
    private suspend fun fetchBingXTickers(): List<MarketTicker> {
        val tsParam = System.currentTimeMillis()
        val body = executeGetWithRetry(
            ExchangeId.BINGX,
            listOf("https://open-api.bingx.com/openApi/spot/v1/ticker/24hr?timestamp=$tsParam")
        )
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException("BingX error: ${root.optString("msg")}")
        }
        val arr = root.optJSONArray("data") ?: return emptyList()
        val now = System.currentTimeMillis()
        val result = ArrayList<MarketTicker>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val sym = item.optString("symbol")
            if (!sym.endsWith("-USDT")) continue
            val base = sym.removeSuffix("-USDT")
            if (!isEligibleSpotBase(base)) continue

            val last = item.optString("lastPrice").toDoubleOrNull() ?: continue
            if (last <= 0.0) continue
            val open = item.optString("openPrice").toDoubleOrNull() ?: last
            val pct = if (open > 0.0) ((last - open) / open) * 100.0 else 0.0
            val high24 = item.optString("highPrice").toDoubleOrNull() ?: last
            val low24 = item.optString("lowPrice").toDoubleOrNull() ?: last
            val quoteVol = item.optString("quoteVolume").toDoubleOrNull()
                ?: ((item.optString("volume").toDoubleOrNull() ?: 0.0) * last)
            val ts = item.optLong("closeTime", now)

            result.add(
                MarketTicker(
                    exchange = ExchangeId.BINGX,
                    symbol = "$base/USDT",
                    rawSymbol = sym,
                    baseAsset = base,
                    quoteAsset = "USDT",
                    lastPrice = last,
                    priceChangePercent24h = pct,
                    high24h = high24,
                    low24h = low24,
                    quoteVolume24h = quoteVol,
                    timestampMs = ts
                )
            )
        }
        return result
    }

    private suspend fun fetchBingXCandles(rawSymbol: String, timeframe: Timeframe, limit: Int): List<Candle> {
        val tsParam = System.currentTimeMillis()
        val url = "https://open-api.bingx.com/openApi/spot/v2/market/kline?symbol=$rawSymbol&interval=${timeframe.bingxInterval}&limit=$limit&timestamp=$tsParam"
        val body = executeGetWithRetry(ExchangeId.BINGX, listOf(url))
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException("BingX candles error: ${root.optString("msg")}")
        }
        val arr = root.optJSONArray("data") ?: return emptyList()
        val candles = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val rowArr = arr.optJSONArray(i)
            if (rowArr != null && rowArr.length() >= 6) {
                val openTime = rowArr.optLong(0, 0L)
                if (openTime <= 0L) continue
                val o = rowArr.optDouble(1, Double.NaN)
                val h = rowArr.optDouble(2, Double.NaN)
                val l = rowArr.optDouble(3, Double.NaN)
                val c = rowArr.optDouble(4, Double.NaN)
                val v = rowArr.optDouble(5, 0.0)
                val closeTime = rowArr.optLong(6, openTime + timeframe.durationMs)
                if (!o.isNaN() && !h.isNaN() && !l.isNaN() && !c.isNaN()) {
                    candles.add(Candle(openTime, o, h, l, c, v, closeTime))
                }
            } else {
                val obj = arr.optJSONObject(i) ?: continue
                val openTime = obj.optLong("time", 0L)
                if (openTime <= 0L) continue
                val o = obj.optString("open").toDoubleOrNull() ?: continue
                val h = obj.optString("high").toDoubleOrNull() ?: continue
                val l = obj.optString("low").toDoubleOrNull() ?: continue
                val c = obj.optString("close").toDoubleOrNull() ?: continue
                val v = obj.optString("volume").toDoubleOrNull() ?: 0.0
                candles.add(Candle(openTime, o, h, l, c, v, openTime + timeframe.durationMs))
            }
        }
        return candles
    }

    private class HttpStatusException(val code: Int, message: String) : IOException(message)
}
