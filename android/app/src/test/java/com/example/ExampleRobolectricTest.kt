package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.DeterministicFallbackAiRepository
import com.example.data.local.TradePulseDatabase
import com.example.data.local.UserSettings
import com.example.data.local.toEntity
import com.example.data.remote.ExchangeApiClient
import com.example.data.remote.TelegramBotService
import com.example.data.remote.TelegramEventType
import com.example.data.scanner.BackgroundScannerScheduler
import com.example.domain.model.ExchangeId
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Trade Pulse AI`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Trade Pulse AI", context.getString(R.string.app_name))
    }

    @Test
    fun `deterministic AI fallback uses verified signal levels and never invents prices`() = runTest {
        val repo = DeterministicFallbackAiRepository()
        val signal = sampleSignal("sig-1")
        val explanation = repo.explainSignal(signal)

        assertTrue(explanation.isPlaceholderFallback)
        assertTrue(explanation.whyDetected.contains("BTC/USDT"))
        assertTrue(explanation.entryExitRationale.contains("95,000.00"))
        assertTrue(explanation.entryExitRationale.contains("93,500.00"))
        assertTrue(explanation.supportingIndicators.isNotEmpty())
        assertTrue(explanation.keyRisks.isNotEmpty())
    }

    @Test
    fun `room database persists immutable signal snapshot and detects duplicates`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TradePulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sig = sampleSignal("sig-db-1")
            val inserted = db.signalDao().insertImmutable(sig.toEntity())
            assertTrue(inserted != -1L)

            val dupCount = db.signalDao().countRecentOrOpenDuplicate(
                exchangeId = sig.exchange.id,
                symbol = sig.symbol,
                timeframe = sig.timeframe.code,
                direction = sig.direction.name,
                sinceMs = sig.createdAtMs - 60_000L
            )
            assertEquals(1, dupCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun `OS background scanner JobScheduler schedules and cancels independently of ViewModel`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BackgroundScannerScheduler.cancelPeriodic(context)
        assertFalse(BackgroundScannerScheduler.isScheduled(context))

        val scheduled = BackgroundScannerScheduler.schedulePeriodic(context, intervalMinutes = 15)
        assertTrue("JobScheduler must schedule periodic background scan", scheduled)
        assertTrue(BackgroundScannerScheduler.isScheduled(context))

        BackgroundScannerScheduler.cancelPeriodic(context)
        assertFalse(BackgroundScannerScheduler.isScheduled(context))
    }

    @Test
    fun `telegram service enforces server-side bot token boundary when backend URL is missing`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TradePulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val service = TelegramBotService(db.notificationHistoryDao())
            val signal = sampleSignal("sig-tg-1")
            val settings = UserSettings(telegramEnabled = true, backendBaseUrl = "")

            val result = service.notifyIfEnabled(
                signal = signal,
                eventType = TelegramEventType.NEW_SIGNAL,
                settings = settings
            )
            assertTrue("Must refuse client-side delivery without backend URL", result.isFailure)
            assertTrue(
                result.exceptionOrNull()?.message.orEmpty().contains("Backend", ignoreCase = true)
            )

            val formatted = service.formatNewSignalMessage(signal)
            assertTrue(formatted.contains("TRADE PULSE AI"))
            assertTrue(formatted.contains("BTC/USDT"))
            assertTrue(formatted.contains("88/100"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `exchange client maps normalized USDT pairs accurately for all six exchanges`() {
        val client = ExchangeApiClient()
        assertEquals("BTC-USDT", client.toRawSymbol(ExchangeId.OKX, "BTC/USDT"))
        assertEquals("BTCUSDT", client.toRawSymbol(ExchangeId.BINANCE, "BTC/USDT"))
        assertEquals("BTCUSDT", client.toRawSymbol(ExchangeId.BYBIT, "BTC/USDT"))
        assertEquals("BTCUSDT", client.toRawSymbol(ExchangeId.MEXC, "BTC/USDT"))
        assertEquals("BTC_USDT", client.toRawSymbol(ExchangeId.GATEIO, "BTC/USDT"))
        assertEquals("BTC-USDT", client.toRawSymbol(ExchangeId.BINGX, "BTC/USDT"))
    }

    private fun sampleSignal(id: String): TradingSignal {
        val now = System.currentTimeMillis()
        return TradingSignal(
            id = id,
            exchange = ExchangeId.OKX,
            symbol = "BTC/USDT",
            rawSymbol = "BTC-USDT",
            direction = SignalDirection.LONG,
            timeframe = Timeframe.M15,
            score = 88,
            scoreBreakdown = ScoreBreakdown(23, 18, 13, 13, 11, 10),
            entryPrice = 95000.0,
            stopLoss = 93500.0,
            takeProfit1 = 96500.0,
            takeProfit2 = 98000.0,
            takeProfit3 = 99500.0,
            riskRewardRatio = 3.0,
            status = SignalStatus.ACTIVE,
            realizedRMultiple = null,
            createdAtMs = now,
            candleCloseTimeMs = now,
            updatedAtMs = now,
            indicators = IndicatorSnapshot(
                ema9 = 94800.0, ema21 = 94400.0, ema50 = 93900.0, ema200 = 92000.0,
                rsi14 = 61.5, macdLine = 120.0, macdSignal = 85.0, macdHistogram = 35.0,
                bollingerUpper = 96000.0, bollingerMiddle = 94500.0, bollingerLower = 93000.0,
                atr14 = 1000.0, vwap = 94600.0, volume = 2200.0, volumeSma20 = 1500.0,
                adx14 = 29.4, plusDi14 = 32.0, minusDi14 = 14.0,
                nearestSupport = 93800.0, nearestResistance = 97500.0
            ),
            htfConfirmation = HigherTimeframeConfirmation(Timeframe.H1, true, "BULLISH", 93500.0, 91200.0, 58.2),
            aiExplanation = null,
            quoteVolume24h = 850_000_000.0
        )
    }
}
