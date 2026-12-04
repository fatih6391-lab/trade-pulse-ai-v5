package com.example

import com.example.data.scanner.MarketScannerEngine
import com.example.domain.engine.BacktestingEngine
import com.example.domain.engine.PerformanceAnalyticsEngine
import com.example.domain.engine.PerformancePeriod
import com.example.domain.engine.SignalScoringEngine
import com.example.domain.engine.TechnicalIndicatorEngine
import com.example.domain.model.BacktestConfig
import com.example.domain.model.Candle
import com.example.domain.model.ExchangeId
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.RiskConfig
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TechnicalIndicatorAndScoringTest {

    /**
     * Generates a realistic historical bullish breakout series with:
     * - Steady uptrend above EMA200 so EMA9 > EMA21 > EMA50 > EMA200
     * - Controlled RSI in the 52..68 momentum zone (not overbought)
     * - Clean support below & headroom to resistance above
     * - Expanding MACD histogram and strong breakout volume on final bar
     */
    private fun buildBullishBreakoutDataset(
        count: Int = 260,
        timeframe: Timeframe = Timeframe.M15,
        endTimeMs: Long = System.currentTimeMillis() - timeframe.durationMs
    ): List<Candle> {
        val list = ArrayList<Candle>(count)
        val firstOpen = endTimeMs - count * timeframe.durationMs
        var price = 40_000.0
        for (i in 0 until count) {
            val openTime = firstOpen + i * timeframe.durationMs
            val isPullback = i in (count - 12)..(count - 5)
            val isBreakout = i >= count - 4
            val step = when {
                isPullback -> -35.0
                isBreakout -> 95.0
                else -> 32.0 + sin(i * 0.35) * 45.0
            }
            val open = price
            val close = (price + step).coerceAtLeast(100.0)
            // Create clear resistance wick 16 bars ago so nearestResistance provides >= 1.8 ATR headroom
            val high = when (i) {
                count - 16 -> maxOf(open, close) + 1450.0
                else -> maxOf(open, close) + 90.0
            }
            val low = when (i) {
                count - 6 -> minOf(open, close) - 240.0
                else -> minOf(open, close) - 80.0
            }
            val vol = if (i == count - 1) 2800.0 else 1000.0 + (i % 5) * 60.0
            list.add(Candle(openTime, open, high, low, close, vol, openTime + timeframe.durationMs))
            price = close
        }
        return list
    }

    /**
     * Generates a realistic historical bearish breakdown series mirroring the bullish setup
     * so SHORT signal scoring is tested independently.
     */
    private fun buildBearishBreakdownDataset(
        count: Int = 260,
        timeframe: Timeframe = Timeframe.M15,
        endTimeMs: Long = System.currentTimeMillis() - timeframe.durationMs
    ): List<Candle> {
        val list = ArrayList<Candle>(count)
        val firstOpen = endTimeMs - count * timeframe.durationMs
        var price = 60_000.0
        for (i in 0 until count) {
            val openTime = firstOpen + i * timeframe.durationMs
            val isBounce = i in (count - 12)..(count - 5)
            val isBreakdown = i >= count - 4
            val step = when {
                isBounce -> 35.0
                isBreakdown -> -95.0
                else -> -32.0 + sin(i * 0.35) * 45.0
            }
            val open = price
            val close = (price + step).coerceAtLeast(100.0)
            val high = when (i) {
                count - 6 -> maxOf(open, close) + 240.0
                else -> maxOf(open, close) + 80.0
            }
            // Create clear lower support wick 16 bars ago so nearestSupport provides >= 1.8 ATR room downward
            val low = when (i) {
                count - 16 -> minOf(open, close) - 1450.0
                else -> minOf(open, close) - 90.0
            }
            val vol = if (i == count - 1) 2800.0 else 1000.0 + (i % 5) * 60.0
            list.add(Candle(openTime, open, high, low, close, vol, openTime + timeframe.durationMs))
            price = close
        }
        return list
    }

    private fun buildSidewaysChopDataset(
        count: Int = 260,
        timeframe: Timeframe = Timeframe.M15,
        endTimeMs: Long = System.currentTimeMillis() - timeframe.durationMs
    ): List<Candle> {
        val list = ArrayList<Candle>(count)
        val firstOpen = endTimeMs - count * timeframe.durationMs
        for (i in 0 until count) {
            val openTime = firstOpen + i * timeframe.durationMs
            val open = 50_000.0 + sin(i * 0.9) * 120.0
            val close = 50_000.0 + sin((i + 1) * 0.9) * 120.0
            val high = maxOf(open, close) + 60.0
            val low = minOf(open, close) - 60.0
            list.add(Candle(openTime, open, high, low, close, 500.0, openTime + timeframe.durationMs))
        }
        return list
    }

    @Test
    fun `technical indicators calculate accurately on uptrend series`() {
        val candles = buildBullishBreakoutDataset()
        val snap = TechnicalIndicatorEngine.computeLatestSnapshot(candles)
        assertNotNull(snap)
        snap!!

        assertTrue("EMA9 > EMA21 in uptrend", snap.ema9 > snap.ema21)
        assertTrue("EMA21 > EMA50 in uptrend", snap.ema21 > snap.ema50)
        assertTrue("EMA50 > EMA200 in uptrend", snap.ema50 > snap.ema200)
        assertTrue("RSI14 in valid range", snap.rsi14 in 0.0..100.0)
        assertTrue("Bollinger upper > middle > lower", snap.bollingerUpper > snap.bollingerMiddle && snap.bollingerMiddle > snap.bollingerLower)
        assertTrue("ATR14 positive", snap.atr14 > 0.0)
        assertTrue("Volume ratio > 1.5 on breakout bar", snap.volumeRatio > 1.5)
        assertTrue("ADX non-negative", snap.adx14 >= 0.0)
        assertTrue("Resistance >= Support", snap.nearestResistance >= snap.nearestSupport)
    }

    @Test
    fun `independent LONG signal passes 80 minimum score with valid weights and ATR levels`() {
        val now = 1_720_000_000_000L
        val m15 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs)
        val h1 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.H1, endTimeMs = now - Timeframe.H1.durationMs)

        val candidate = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = m15,
            timeframe = Timeframe.M15,
            htfCandles = h1,
            minScore = 80,
            nowMs = now,
            enforceFreshness = true
        )
        assertNotNull("Expected valid LONG signal >= 80", candidate)
        candidate!!
        assertEquals(SignalDirection.LONG, candidate.direction)
        assertTrue("Score must meet min 80, got ${candidate.score}", candidate.score >= 80)
        assertTrue("Score must not exceed 100", candidate.score <= 100)
        assertValidWeightBounds(candidate.breakdown)
        assertEquals(10, candidate.breakdown.multiTimeframe)
        assertTrue("HTF must agree", candidate.htfConfirmation.agreed)
        assertTrue("LONG SL < entry < TP1 < TP2 < TP3",
            candidate.stopLoss < candidate.entryPrice &&
                candidate.entryPrice < candidate.takeProfit1 &&
                candidate.takeProfit1 < candidate.takeProfit2 &&
                candidate.takeProfit2 < candidate.takeProfit3
        )
    }

    @Test
    fun `independent SHORT signal passes 80 minimum score with valid weights and ATR levels`() {
        val now = 1_720_000_000_000L
        val m15 = buildBearishBreakdownDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs)
        val h1 = buildBearishBreakdownDataset(count = 260, timeframe = Timeframe.H1, endTimeMs = now - Timeframe.H1.durationMs)

        val candidate = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = m15,
            timeframe = Timeframe.M15,
            htfCandles = h1,
            minScore = 80,
            nowMs = now,
            enforceFreshness = true
        )
        assertNotNull("Expected valid SHORT signal >= 80", candidate)
        candidate!!
        assertEquals(SignalDirection.SHORT, candidate.direction)
        assertTrue("Score must meet min 80, got ${candidate.score}", candidate.score >= 80)
        assertTrue("Score must not exceed 100", candidate.score <= 100)
        assertValidWeightBounds(candidate.breakdown)
        assertEquals(10, candidate.breakdown.multiTimeframe)
        assertTrue("HTF must agree", candidate.htfConfirmation.agreed)
        assertTrue("SHORT SL > entry > TP1 > TP2 > TP3",
            candidate.stopLoss > candidate.entryPrice &&
                candidate.entryPrice > candidate.takeProfit1 &&
                candidate.takeProfit1 > candidate.takeProfit2 &&
                candidate.takeProfit2 > candidate.takeProfit3
        )
    }

    @Test
    fun `sideways chop market is rejected below 80 score threshold`() {
        val now = 1_720_000_000_000L
        val chop = buildSidewaysChopDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs)
        val candidate = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = chop,
            timeframe = Timeframe.M15,
            htfCandles = null,
            minScore = 80,
            nowMs = now,
            enforceFreshness = true
        )
        assertNull("Choppy sideways market must not emit an 80+ signal", candidate)
    }

    @Test
    fun `multi-timeframe confirmation awards 10 points on agreement and 0 points on opposition`() {
        val now = 1_720_000_000_000L
        val bullM15 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs)
        val bullH1 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.H1, endTimeMs = now - Timeframe.H1.durationMs)
        val bearH1 = buildBearishBreakdownDataset(count = 260, timeframe = Timeframe.H1, endTimeMs = now - Timeframe.H1.durationMs)

        val aligned = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = bullM15,
            timeframe = Timeframe.M15,
            htfCandles = bullH1,
            minScore = 1,
            nowMs = now,
            enforceFreshness = true
        )!!
        val opposed = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = bullM15,
            timeframe = Timeframe.M15,
            htfCandles = bearH1,
            minScore = 1,
            nowMs = now,
            enforceFreshness = true
        )!!

        assertEquals(10, aligned.breakdown.multiTimeframe)
        assertTrue(aligned.htfConfirmation.agreed)
        assertEquals(0, opposed.breakdown.multiTimeframe)
        assertFalse(opposed.htfConfirmation.agreed)
        assertEquals(10, aligned.score - opposed.score)
    }

    @Test
    fun `scoring rejects insufficient and stale candles`() {
        val shortSeries = buildBullishBreakoutDataset(count = 120)
        assertNull(
            "Must reject < 205 candles",
            SignalScoringEngine.evaluateCompletedCandles(shortSeries, Timeframe.M15)
        )

        val staleEnd = System.currentTimeMillis() - (Timeframe.M15.durationMs * 10L)
        val staleSeries = buildBullishBreakoutDataset(count = 250, endTimeMs = staleEnd)
        assertNull(
            "Must reject stale data",
            SignalScoringEngine.evaluateCompletedCandles(staleSeries, Timeframe.M15, enforceFreshness = true)
        )
    }

    @Test
    fun `extractCompletedCandles strips still-forming and exchange-unconfirmed candles`() {
        val now = 1_700_000_000_000L
        val tf = Timeframe.M15
        val closed = Candle(now - tf.durationMs * 2, 100.0, 102.0, 99.0, 101.0, 50.0, now - tf.durationMs)
        val forming = Candle(now - tf.durationMs / 2, 101.0, 103.0, 100.0, 102.5, 25.0, now + tf.durationMs / 2)
        val result = SignalScoringEngine.extractCompletedCandles(listOf(closed, forming), tf, nowMs = now)
        assertEquals(1, result.size)
        assertEquals(closed.openTimeMs, result.first().openTimeMs)

        // Even if openTime + duration <= now, an exchange-unconfirmed flag pushing closeTimeMs into the future must strip it
        val unconfirmed = Candle(now - tf.durationMs * 2, 101.0, 103.0, 100.0, 102.0, 25.0, now + tf.durationMs)
        val stripped = SignalScoringEngine.extractCompletedCandles(listOf(closed, unconfirmed), tf, nowMs = now)
        assertEquals(1, stripped.size)
    }

    @Test
    fun `risk management calculates valid LONG and SHORT ATR brackets`() {
        val cfg = RiskConfig(stopLossAtrMultiplier = 1.5, tp1RMultiple = 1.0, tp2RMultiple = 2.0, tp3RMultiple = 3.0)
        val longLevels = SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.LONG, cfg)!!
        assertEquals(97.0, longLevels.stopLoss, 0.001)
        assertEquals(103.0, longLevels.tp1, 0.001)
        assertEquals(106.0, longLevels.tp2, 0.001)
        assertEquals(109.0, longLevels.tp3, 0.001)

        val shortLevels = SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.SHORT, cfg)!!
        assertEquals(103.0, shortLevels.stopLoss, 0.001)
        assertEquals(97.0, shortLevels.tp1, 0.001)
        assertEquals(94.0, shortLevels.tp2, 0.001)
        assertEquals(91.0, shortLevels.tp3, 0.001)
    }

    @Test
    fun `live signal outcome tracker resolves dual-touch SL and TP candle conservatively as STOP_LOSS_HIT`() {
        val signalClose = 1_720_000_000_000L
        val sig = makeDummySignal("dual-touch", SignalStatus.ACTIVE, null, signalClose)

        // Prior candle (before signal close) touches SL — MUST be ignored (no look-behind error)
        val preSignalCandle = Candle(signalClose - 900_000L, 100.0, 101.0, 90.0, 100.0, 500.0, signalClose)
        // Subsequent candle touches BOTH SL (97.0) and TP3 (109.0) — MUST resolve conservatively as STOP_LOSS_HIT
        val dualTouchCandle = Candle(signalClose, 100.0, 112.0, 95.0, 108.0, 2500.0, signalClose + 900_000L)

        val outcome = MarketScannerEngine.evaluateSubsequentOutcome(
            signal = sig,
            subsequentCandles = listOf(preSignalCandle, dualTouchCandle),
            livePrice = 109.5,
            nowMs = signalClose + 1_000_000L,
            expiryAgeMs = Timeframe.M15.durationMs * 48L
        )
        assertNotNull(outcome)
        assertEquals(SignalStatus.STOP_LOSS_HIT, outcome!!.status)
        assertEquals(sig.stopLoss, outcome.triggerPrice, 0.001)
    }

    @Test
    fun `backtester resolves dual-touch candle conservatively as STOP_LOSS and deducts fees and slippage`() {
        val now = 1_720_000_000_000L
        val base = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs * 2)
        val lastBar = base.last()

        // Append an entry candle that sweeps BOTH way below SL and way above TP3 on the exact same candle
        val violentBar = Candle(
            openTimeMs = lastBar.closeTimeMs,
            open = lastBar.close,
            high = lastBar.close * 1.15,
            low = lastBar.close * 0.85,
            close = lastBar.close * 1.10,
            volume = 3000.0,
            closeTimeMs = lastBar.closeTimeMs + Timeframe.M15.durationMs
        )
        val candles = base + violentBar

        val lowCostCfg = BacktestConfig(
            exchange = ExchangeId.BINANCE,
            symbol = "BTC/USDT",
            timeframe = Timeframe.M15,
            minScore = 70,
            feePercentPerSide = 0.05,
            spreadPercent = 0.02,
            slippagePercent = 0.02
        )
        val highCostCfg = lowCostCfg.copy(
            feePercentPerSide = 0.25,
            spreadPercent = 0.10,
            slippagePercent = 0.15
        )

        val lowCostRes = BacktestingEngine.runBacktest(candles, lowCostCfg)
        val highCostRes = BacktestingEngine.runBacktest(candles, highCostCfg)

        assertTrue("Expected at least one trade on bullish breakout dataset", lowCostRes.trades.isNotEmpty())
        val violentTrade = lowCostRes.trades.firstOrNull { it.entryTimeMs == violentBar.openTimeMs }
        if (violentTrade != null) {
            assertEquals("Same-candle SL+TP touch must conservatively exit at STOP_LOSS", "STOP_LOSS", violentTrade.exitReason)
            assertTrue("Net R must be < -1.0 after fees/slippage", violentTrade.netRMultiple < -1.0)
        }
        assertTrue(
            "Higher fees/spread/slippage must reduce netR (${highCostRes.overall.netR} < ${lowCostRes.overall.netR})",
            highCostRes.overall.netR < lowCostRes.overall.netR
        )
    }

    @Test
    fun `backtester has zero look-ahead bias`() {
        val now = 1_720_000_000_000L
        val prefix = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs * 10)
        val lastCloseTime = prefix.last().closeTimeMs
        val lastPrice = prefix.last().close

        // Two distinct future paths after index 259: one pumps +20%, one crashes -20%
        val futurePump = (1..8).map { k ->
            val openMs = lastCloseTime + (k - 1) * Timeframe.M15.durationMs
            val p = lastPrice * (1.0 + k * 0.02)
            Candle(openMs, p * 0.995, p * 1.01, p * 0.99, p, 1200.0, openMs + Timeframe.M15.durationMs)
        }
        val futureDump = (1..8).map { k ->
            val openMs = lastCloseTime + (k - 1) * Timeframe.M15.durationMs
            val p = lastPrice * (1.0 - k * 0.02)
            Candle(openMs, p * 1.005, p * 1.01, p * 0.99, p, 1200.0, openMs + Timeframe.M15.durationMs)
        }

        val cfg = BacktestConfig(exchange = ExchangeId.OKX, symbol = "BTC/USDT", timeframe = Timeframe.M15, minScore = 70)
        val resPump = BacktestingEngine.runBacktest(prefix + futurePump, cfg)
        val resDump = BacktestingEngine.runBacktest(prefix + futureDump, cfg)

        // All trades entered BEFORE index 260 must be strictly identical regardless of future candles
        val earlyPumpTrades = resPump.trades.filter { it.entryTimeMs <= lastCloseTime }
        val earlyDumpTrades = resDump.trades.filter { it.entryTimeMs <= lastCloseTime }
        assertEquals(earlyPumpTrades.size, earlyDumpTrades.size)
        for (i in earlyPumpTrades.indices) {
            assertEquals(earlyPumpTrades[i].entryTimeMs, earlyDumpTrades[i].entryTimeMs)
            assertEquals(earlyPumpTrades[i].direction, earlyDumpTrades[i].direction)
            assertEquals(earlyPumpTrades[i].score, earlyDumpTrades[i].score)
        }
    }

    @Test
    fun `performance analytics excludes ACTIVE, TP1_HIT, TP2_HIT, and EXPIRED from win-rate denominator and deducts transaction costs`() {
        val now = System.currentTimeMillis()
        val signals = listOf(
            makeDummySignal("1", SignalStatus.ACTIVE, null, now - 60_000L),
            makeDummySignal("2", SignalStatus.TP1_HIT, 0.3333, now - 60_000L),
            makeDummySignal("3", SignalStatus.TP2_HIT, 1.0, now - 60_000L),
            makeDummySignal("4", SignalStatus.EXPIRED, 0.2, now - 60_000L),
            makeDummySignal("5", SignalStatus.TP3_HIT, 2.0, now - 60_000L),
            makeDummySignal("6", SignalStatus.STOP_LOSS_HIT, -1.0, now - 60_000L)
        )
        val perf = PerformanceAnalyticsEngine.calculate(signals, PerformancePeriod.DAILY, nowMs = now)
        assertEquals(6, perf.totalSignals)
        assertEquals("ACTIVE + TP1_HIT + TP2_HIT must be counted as incomplete open signals", 3, perf.activeUnfinishedSignals)
        assertEquals(1, perf.expiredSignals)
        assertEquals(2, perf.closedSignals)
        assertEquals(1, perf.winningSignals)
        assertEquals(1, perf.losingSignals)
        assertEquals(50.0, perf.winRatePercent, 0.01)

        // Default round-trip cost: (2*0.10 + 0.04 + 2*0.05)% = 0.34% on 3% stop = 0.11333R
        // Net R of TP3 (+2.0 - 0.11333) and SL (-1.0 - 0.11333) -> avg net R = +0.5 - 0.11333 = +0.3867R
        val costR = PerformanceAnalyticsEngine.computeRoundTripCostInR(signals[4])
        assertEquals(0.34 / 3.0, costR, 0.001)
        assertEquals(0.5 - costR, perf.averageRMultiple, 0.01)
    }

    @Test
    fun `outcome engine emits all sequential TP1 TP2 TP3 transitions without skipping and handles SL after partial targets`() {
        val signalClose = 1_720_000_000_000L
        val dur = Timeframe.M15.durationMs
        val risk = RiskConfig(1.5, 1.0, 2.0, 3.0)
        val sig = makeDummySignal("seq-tp", SignalStatus.ACTIVE, null, signalClose)

        // Single candle jumping straight past TP3 (109) must emit TP1_HIT -> TP2_HIT -> TP3_HIT sequentially
        val megaBar = Candle(signalClose, 100.0, 111.0, 99.0, 110.0, 3000.0, signalClose + dur)
        val transitions = MarketScannerEngine.evaluateSubsequentOutcomes(
            signal = sig,
            subsequentCandles = listOf(megaBar),
            livePrice = 110.0,
            nowMs = signalClose + dur + 1000L,
            expiryAgeMs = dur * 48L,
            riskConfig = risk
        )
        assertEquals(listOf(SignalStatus.TP1_HIT, SignalStatus.TP2_HIT, SignalStatus.TP3_HIT), transitions.map { it.newStatus })
        assertEquals(1.0 / 3.0, transitions[0].realizedRMultiple, 0.001)
        assertEquals(1.0, transitions[1].realizedRMultiple, 0.001)
        assertEquals(2.0, transitions[2].realizedRMultiple, 0.001)

        // Bar 1 hits TP1, Bar 2 reverses to STOP_LOSS -> realized R = (1 - 2)/3 = -0.3333R
        val bar1Tp1 = Candle(signalClose, 100.0, 104.0, 99.0, 103.5, 1500.0, signalClose + dur)
        val bar2Sl = Candle(signalClose + dur, 103.5, 104.0, 96.0, 96.5, 2200.0, signalClose + 2 * dur)
        val tp1ThenSl = MarketScannerEngine.evaluateSubsequentOutcomes(
            signal = sig,
            subsequentCandles = listOf(bar1Tp1, bar2Sl),
            livePrice = 96.5,
            nowMs = signalClose + 2 * dur + 1000L,
            expiryAgeMs = dur * 48L,
            riskConfig = risk
        )
        assertEquals(listOf(SignalStatus.TP1_HIT, SignalStatus.STOP_LOSS_HIT), tp1ThenSl.map { it.newStatus })
        assertEquals(-1.0 / 3.0, tp1ThenSl[1].realizedRMultiple, 0.001)

        // Already at TP2_HIT then SL hit -> realized R = (1 + 2 - 1)/3 = +0.6667R
        val sigTp2 = makeDummySignal("tp2-sl", SignalStatus.TP2_HIT, 1.0, signalClose)
        val tp2ThenSl = MarketScannerEngine.evaluateSubsequentOutcomes(
            signal = sigTp2,
            subsequentCandles = listOf(bar2Sl),
            livePrice = 96.5,
            nowMs = signalClose + 2 * dur + 1000L,
            expiryAgeMs = dur * 48L,
            riskConfig = risk
        )
        assertEquals(1, tp2ThenSl.size)
        assertEquals(SignalStatus.STOP_LOSS_HIT, tp2ThenSl[0].newStatus)
        assertEquals(2.0 / 3.0, tp2ThenSl[0].realizedRMultiple, 0.001)

        // Already at TP1_HIT, dual-touch candle hits BOTH SL and TP3 -> conservatively STOP_LOSS_HIT (-0.3333R, no TP2/TP3 credit)
        val sigTp1 = makeDummySignal("tp1-dual", SignalStatus.TP1_HIT, 1.0 / 3.0, signalClose)
        val dualCandle = Candle(signalClose, 102.0, 112.0, 95.0, 110.0, 4000.0, signalClose + dur)
        val dualRes = MarketScannerEngine.evaluateSubsequentOutcomes(
            signal = sigTp1,
            subsequentCandles = listOf(dualCandle),
            livePrice = 110.0,
            nowMs = signalClose + dur + 1000L,
            expiryAgeMs = dur * 48L,
            riskConfig = risk
        )
        assertEquals(1, dualRes.size)
        assertEquals(SignalStatus.STOP_LOSS_HIT, dualRes[0].newStatus)
        assertEquals(-1.0 / 3.0, dualRes[0].realizedRMultiple, 0.001)
    }

    @Test
    fun `missing or stale HTF data awards zero MTF points and 4h is explicitly marked highest available timeframe`() {
        val now = 1_720_000_000_000L
        val bullM15 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.M15, endTimeMs = now - Timeframe.M15.durationMs)
        val staleH1 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.H1, endTimeMs = now - Timeframe.H1.durationMs * 10L)
        val bullH4 = buildBullishBreakoutDataset(count = 260, timeframe = Timeframe.H4, endTimeMs = now - Timeframe.H4.durationMs)

        val missingHtf = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = bullM15,
            timeframe = Timeframe.M15,
            htfCandles = null,
            minScore = 1,
            nowMs = now,
            enforceFreshness = true
        )!!
        assertEquals("UNAVAILABLE", missingHtf.htfConfirmation.htfTrend)
        assertFalse(missingHtf.htfConfirmation.agreed)
        assertEquals(0, missingHtf.breakdown.multiTimeframe)

        val staleHtf = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = bullM15,
            timeframe = Timeframe.M15,
            htfCandles = staleH1,
            minScore = 1,
            nowMs = now,
            enforceFreshness = true
        )!!
        assertEquals("UNAVAILABLE", staleHtf.htfConfirmation.htfTrend)
        assertFalse(staleHtf.htfConfirmation.agreed)
        assertEquals(0, staleHtf.breakdown.multiTimeframe)

        val h4 = SignalScoringEngine.evaluateCompletedCandles(
            completedCandles = bullH4,
            timeframe = Timeframe.H4,
            htfCandles = null,
            minScore = 80,
            nowMs = now,
            enforceFreshness = true
        )!!
        assertTrue(h4.htfConfirmation.isHighestTimeframe)
        assertNull(h4.htfConfirmation.higherTimeframe)
        assertEquals("HIGHEST_TIMEFRAME", h4.htfConfirmation.htfTrend)
        assertTrue(h4.htfConfirmation.confirmationNote.contains("highest available timeframe", ignoreCase = true))
    }

    @Test
    fun `all 6 exchanges and all 4 timeframes generate valid independent LONG and SHORT signals`() {
        val now = 1_720_000_000_000L
        for (exchange in ExchangeId.entries) {
            assertTrue("Exchange ${exchange.id} must have valid displayName", exchange.displayName.isNotBlank())
            for (tf in Timeframe.entries) {
                val bull = buildBullishBreakoutDataset(count = 260, timeframe = tf, endTimeMs = now - tf.durationMs)
                val bullHtf = tf.higherTimeframe()?.let { htf ->
                    buildBullishBreakoutDataset(count = 260, timeframe = htf, endTimeMs = now - htf.durationMs)
                }
                val longCandidate = SignalScoringEngine.evaluateCompletedCandles(
                    completedCandles = bull,
                    timeframe = tf,
                    htfCandles = bullHtf,
                    minScore = 80,
                    nowMs = now,
                    enforceFreshness = true
                )
                assertNotNull("Expected LONG >= 80 for ${exchange.displayName} ${tf.code}", longCandidate)
                assertEquals(SignalDirection.LONG, longCandidate!!.direction)

                val bear = buildBearishBreakdownDataset(count = 260, timeframe = tf, endTimeMs = now - tf.durationMs)
                val bearHtf = tf.higherTimeframe()?.let { htf ->
                    buildBearishBreakdownDataset(count = 260, timeframe = htf, endTimeMs = now - htf.durationMs)
                }
                val shortCandidate = SignalScoringEngine.evaluateCompletedCandles(
                    completedCandles = bear,
                    timeframe = tf,
                    htfCandles = bearHtf,
                    minScore = 80,
                    nowMs = now,
                    enforceFreshness = true
                )
                assertNotNull("Expected SHORT >= 80 for ${exchange.displayName} ${tf.code}", shortCandidate)
                assertEquals(SignalDirection.SHORT, shortCandidate!!.direction)
            }
        }
    }

    private fun assertValidWeightBounds(b: ScoreBreakdown) {
        assertTrue(b.trendAlignment in 0..25)
        assertTrue(b.momentum in 0..20)
        assertTrue(b.volumeConfirmation in 0..15)
        assertTrue(b.rsiMacdConfirmation in 0..15)
        assertTrue(b.supportResistance in 0..15)
        assertTrue(b.multiTimeframe in 0..10)
        assertEquals(
            b.trendAlignment + b.momentum + b.volumeConfirmation +
                b.rsiMacdConfirmation + b.supportResistance + b.multiTimeframe,
            b.total
        )
    }

    private fun makeDummySignal(
        id: String,
        status: SignalStatus,
        realizedR: Double?,
        ts: Long
    ): TradingSignal {
        val dummySnap = IndicatorSnapshot(
            100.0, 99.0, 98.0, 95.0, 60.0, 0.5, 0.2, 0.3,
            105.0, 100.0, 95.0, 2.0, 99.5, 1500.0, 1000.0, 28.0, 30.0, 12.0, 96.0, 108.0
        )
        return TradingSignal(
            id = id,
            exchange = ExchangeId.OKX,
            symbol = "BTC/USDT",
            rawSymbol = "BTC-USDT",
            direction = SignalDirection.LONG,
            timeframe = Timeframe.M15,
            score = 86,
            scoreBreakdown = ScoreBreakdown(22, 16, 13, 13, 12, 10),
            entryPrice = 100.0,
            stopLoss = 97.0,
            takeProfit1 = 103.0,
            takeProfit2 = 106.0,
            takeProfit3 = 109.0,
            riskRewardRatio = 3.0,
            status = status,
            realizedRMultiple = realizedR,
            createdAtMs = ts,
            candleCloseTimeMs = ts,
            updatedAtMs = ts,
            indicators = dummySnap,
            htfConfirmation = HigherTimeframeConfirmation(Timeframe.H1, true, "BULLISH"),
            aiExplanation = null,
            quoteVolume24h = 50_000_000.0
        )
    }
}
