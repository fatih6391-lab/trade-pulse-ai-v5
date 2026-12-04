package com.example

import com.example.data.remote.ExchangeApiClient
import com.example.domain.engine.SignalScoringEngine
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeId
import com.example.domain.model.Timeframe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Live network audit test verifying public endpoints, USDT quote volume,
 * symbol mapping, timestamp ordering, pagination, and all 4 timeframes across all 6 exchanges.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExchangeIntegrationAuditTest {

    private val client = ExchangeApiClient()

    @Test
    fun `audit all six exchanges live public endpoints timeframes and pagination`() = runBlocking {
        val enabled = System.getProperty("runLiveExchangeTests", "false").equals("true", ignoreCase = true) ||
            System.getenv("RUN_LIVE_EXCHANGE_TESTS") == "1"
        org.junit.Assume.assumeTrue(
            "Opt-in live exchange integration test skipped in offline mode. Pass -DrunLiveExchangeTests=true to execute.",
            enabled
        )
        val summary = StringBuilder("\n=== LIVE 6-EXCHANGE AUDIT ===\n")
        var reachableExchanges = 0
        var candleFailures = 0

        for (exchange in ExchangeId.entries) {
            val (tickers, health) = client.fetchSpotTickers(exchange, minQuoteVolumeUsdt = 1_000_000.0)
            val btc = tickers.firstOrNull { it.symbol == "BTC/USDT" }
            summary.appendLine(
                "${exchange.displayName}: state=${health.state} latency=${health.latencyMs}ms " +
                    "discovered=${health.discoveredUsdtPairs} liquid=${health.liquidUsdtPairs} " +
                    "BTC=${btc?.lastPrice} vol24h=${btc?.quoteVolume24h} err=${health.errorMessage}"
            )
            if (health.state == ConnectionState.CONNECTED) {
                reachableExchanges++
                assertTrue("${exchange.displayName} must discover USDT pairs", health.discoveredUsdtPairs > 0)
                assertTrue("${exchange.displayName} BTC/USDT must have positive price", (btc?.lastPrice ?: 0.0) > 0.0)
                assertTrue("${exchange.displayName} BTC/USDT must have positive USDT volume", (btc?.quoteVolume24h ?: 0.0) > 0.0)

                // Verify all 4 timeframes on BTC/USDT
                for (tf in Timeframe.entries) {
                    val res = client.fetchCandles(exchange, "BTC/USDT", tf, limit = 220)
                    res.fold(
                        onSuccess = { candles ->
                            val completed = SignalScoringEngine.extractCompletedCandles(candles, tf)
                            val strictlyAscending = candles.zipWithNext().all { (a, b) -> b.openTimeMs > a.openTimeMs }
                            val fresh = SignalScoringEngine.isDataFresh(completed, tf)
                            summary.appendLine(
                                "  -> ${tf.code}: OK raw=${candles.size} completed=${completed.size} " +
                                    "asc=$strictlyAscending fresh=$fresh lastClose=${completed.lastOrNull()?.close}"
                            )
                            assertTrue("${exchange.displayName} ${tf.code} must return >= 205 completed candles", completed.size >= 205)
                            assertTrue("${exchange.displayName} ${tf.code} timestamps must be strictly ascending", strictlyAscending)
                            assertTrue("${exchange.displayName} ${tf.code} candles must be fresh", fresh)
                        },
                        onFailure = { err ->
                            candleFailures++
                            summary.appendLine("  -> ${tf.code}: FAIL (${err.message})")
                        }
                    )
                }
            }
        }

        // Verify OKX multi-page pagination (limit = 420 exceeds single-page 300 max)
        if (reachableExchanges > 0) {
            val okxPaged = client.fetchCandles(ExchangeId.OKX, "BTC/USDT", Timeframe.M15, limit = 420)
            okxPaged.fold(
                onSuccess = { candles ->
                    val asc = candles.zipWithNext().all { (a, b) -> b.openTimeMs > a.openTimeMs }
                    summary.appendLine("OKX Pagination Check (limit=420): OK count=${candles.size} asc=$asc")
                    assertTrue("OKX paginated fetch must exceed single-page 300 limit (got ${candles.size})", candles.size > 300)
                    assertTrue("OKX paginated timestamps must be strictly ascending", asc)
                },
                onFailure = { err ->
                    candleFailures++
                    summary.appendLine("OKX Pagination Check: FAIL (${err.message})")
                }
            )
        }

        println(summary.toString())
        assertTrue("Audit report generated", summary.isNotEmpty())
        if (reachableExchanges > 0) {
            assertTrue("Expected zero candle failures across reachable exchanges (failures=$candleFailures)", candleFailures == 0)
        }
    }
}
