package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.local.UserSettings
import com.example.domain.engine.PerformancePeriod
import com.example.domain.engine.TechnicalIndicatorEngine
import com.example.domain.model.AiSignalExplanation
import com.example.domain.model.Candle
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.GroupPerformance
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.MarketTicker
import com.example.domain.model.PerformanceWindowMetrics
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.domain.model.VolatilityOverview
import com.example.ui.screens.ChartsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LiveSignalsScreen
import com.example.ui.screens.PerformanceScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SignalDetailScreen
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TradePulseTheme
import com.example.ui.viewmodel.BacktestUiState
import com.example.ui.viewmodel.ChartUiState
import com.example.ui.viewmodel.DashboardMarketState
import com.example.ui.viewmodel.SignalFilterState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sin

/**
 * Renders every redesigned screen with sample data and writes PNGs to app/build/screenshots
 * (CI publishes them to the apk-builds branch for visual review).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w393dp-h852dp-xxhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_765_000_000_000L

    private fun signal(
        id: String,
        symbol: String,
        dir: SignalDirection,
        score: Int,
        status: SignalStatus,
        entry: Double,
        r: Double? = null,
        ex: ExchangeId = ExchangeId.OKX,
        tf: Timeframe = Timeframe.H1
    ): TradingSignal {
        val risk = entry * 0.02
        val sign = if (dir == SignalDirection.LONG) 1 else -1
        return TradingSignal(
            id = id,
            exchange = ex,
            symbol = symbol,
            rawSymbol = symbol,
            direction = dir,
            timeframe = tf,
            score = score,
            scoreBreakdown = ScoreBreakdown(22, 16, 13, 13, 11, 10),
            entryPrice = entry,
            stopLoss = entry - sign * risk,
            takeProfit1 = entry + sign * risk,
            takeProfit2 = entry + sign * risk * 2,
            takeProfit3 = entry + sign * risk * 3,
            riskRewardRatio = 3.0,
            status = status,
            realizedRMultiple = r,
            createdAtMs = now - 3_600_000L * (1 + id.hashCode().mod(20)),
            candleCloseTimeMs = now - 3_600_000L,
            updatedAtMs = now,
            indicators = IndicatorSnapshot(
                ema9 = entry * 1.001, ema21 = entry * 0.998, ema50 = entry * 0.99, ema200 = entry * 0.95,
                rsi14 = 61.2, macdLine = 0.4, macdSignal = 0.2, macdHistogram = 0.2,
                bollingerUpper = entry * 1.03, bollingerMiddle = entry, bollingerLower = entry * 0.97,
                atr14 = entry * 0.012, vwap = entry * 0.997, volume = 2400.0, volumeSma20 = 1500.0,
                adx14 = 27.4, plusDi14 = 29.0, minusDi14 = 14.0,
                nearestSupport = entry * 0.985, nearestResistance = entry * 1.06
            ),
            htfConfirmation = HigherTimeframeConfirmation(Timeframe.H4, true, "BULLISH"),
            aiExplanation = AiSignalExplanation(
                summary = "Fiyat EMA'ların üzerinde, hacim ortalamanın 1,6 katı ve 4 saatlik trend yukarı yönlü.",
                whyDetected = "EMA 9/21/50 sıralı, MACD pozitif ve artıyor.",
                supportingIndicators = listOf("EMA dizilimi yukarı", "Hacim artışı", "4s trend onayı"),
                disagreeingIndicators = listOf("RSI 60'ın üzerinde, alan daralıyor"),
                higherTimeframeContext = "4s yükseliş",
                keyRisks = listOf("Direnç %6 yukarıda"),
                entryExitRationale = "Stop en yakın desteğin altında.",
                isPlaceholderFallback = false,
                providerNotice = "gemini-4-hydrogen"
            ),
            quoteVolume24h = 850_000_000.0,
            contextNote = "BTC: Yükseliş • Funding: %0.010 • Stop: destek/direnç"
        )
    }

    private val signals by lazy {
        listOf(
            signal("a", "SOL/USDT", SignalDirection.LONG, 91, SignalStatus.ACTIVE, 142.35),
            signal("b", "ETH/USDT", SignalDirection.LONG, 84, SignalStatus.TP1_HIT, 3120.5, 0.333, ExchangeId.BINANCE, Timeframe.M15),
            signal("c", "XRP/USDT", SignalDirection.SHORT, 82, SignalStatus.ACTIVE, 0.5321, null, ExchangeId.BYBIT, Timeframe.H4),
            signal("d", "DOGE/USDT", SignalDirection.LONG, 86, SignalStatus.TP3_HIT, 0.1588, 2.0),
            signal("e", "ADA/USDT", SignalDirection.SHORT, 80, SignalStatus.STOP_LOSS_HIT, 0.412, -1.0)
        )
    }

    private fun ticker(sym: String, price: Double, ch: Double, ex: ExchangeId = ExchangeId.OKX) =
        MarketTicker(ex, sym, sym, sym.substringBefore("/"), "USDT", price, ch, price * 1.02, price * 0.97, 1.2e9 / (1 + sym.length), now)

    private val settings = UserSettings(lastFeedScanAtMs = now - 600_000L)

    private fun shoot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TradePulseTheme {
                Box(Modifier.fillMaxSize().background(TerminalObsidian)) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val w = view.width.coerceAtLeast(1)
        val h = view.height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun dashboard() = shoot("1_ana_sayfa") {
        DashboardScreen(
            marketState = DashboardMarketState(
                btcTicker = ticker("BTC/USDT", 97_432.18, 2.41),
                ethTicker = ticker("ETH/USDT", 3_120.5, -0.82),
                topTickers = listOf(
                    ticker("BTC/USDT", 97_432.18, 2.41), ticker("ETH/USDT", 3_120.5, -0.82),
                    ticker("SOL/USDT", 142.35, 4.9, ExchangeId.BINANCE), ticker("XRP/USDT", 0.5321, -1.3)
                ),
                volatility = VolatilityOverview(3.4, "MODERATE", 31, 17, 48),
                lastUpdatedMs = now - 60_000L
            ),
            signals = signals,
            exchangeHealth = ExchangeId.entries.map { ExchangeHealth(it, if (it == ExchangeId.BINGX) ConnectionState.OFFLINE else ConnectionState.CONNECTED, 120L) },
            scannerStatus = ScannerStatusSnapshot(),
            settings = settings,
            onRefreshMarkets = {}, onRunScan = {}, onSyncFeed = {}, onOpenSignal = {}, onOpenSignals = {}, onOpenChartPair = {}
        )
    }

    @Test
    fun signalsList() = shoot("2_sinyaller") {
        LiveSignalsScreen(signals, signals.size, SignalFilterState(minScore = 0), {}, {}, {})
    }

    @Test
    fun scanner() = shoot("3_tarayici") {
        ScannerScreen(
            settings = settings,
            scannerStatus = ScannerStatusSnapshot(
                isRunning = true, currentExchange = ExchangeId.OKX, currentSymbol = "SOL/USDT",
                currentTimeframe = Timeframe.M15, completedTasks = 41, totalTasks = 72,
                signalsGeneratedThisRun = 2, duplicatesSkippedThisRun = 5
            ),
            isBackgroundJobScheduled = true,
            exchangeHealth = emptyList(),
            detectedSignals = emptyList(),
            onUpdateSettings = {}, onRunSingleScan = {}, onToggleBackgroundJob = {}, onStopForegroundScan = {}, onOpenSignal = {}
        )
    }

    @Test
    fun charts() = shoot("4_grafik") {
        val dur = Timeframe.H1.durationMs
        var p = 140.0
        val candles = (0 until 220).map { i ->
            val o = p
            p = (p * (1 + sin(i / 9.0) * 0.006 + (i % 7 - 3) * 0.0008)).coerceAtLeast(1.0)
            Candle(now - (220 - i) * dur, o, maxOf(o, p) * 1.004, minOf(o, p) * 0.996, p, 1000.0 + (i % 11) * 90, now - (219 - i) * dur)
        }
        ChartsScreen(
            state = ChartUiState(
                exchange = ExchangeId.OKX, symbol = "SOL/USDT", timeframe = Timeframe.H1,
                candles = candles, series = TechnicalIndicatorEngine.computeChartSeries(candles)
            ),
            onSelectExchange = {}, onSelectSymbol = {}, onSelectTimeframe = {}, onToggleOverlay = {}, onRefresh = {}
        )
    }

    @Test
    fun performance() = shoot("5_performans") {
        PerformanceScreen(
            period = PerformancePeriod.ALL,
            metrics = PerformanceWindowMetrics(
                totalSignals = 48, closedSignals = 31, activeUnfinishedSignals = 9, winningSignals = 17,
                losingSignals = 14, expiredSignals = 8, winRatePercent = 54.8, averageRMultiple = 0.21, maxDrawdownR = 4.3,
                byExchange = mapOf(
                    ExchangeId.OKX to GroupPerformance(20, 14, 8, 6, 57.1, 0.3),
                    ExchangeId.BINANCE to GroupPerformance(15, 10, 5, 5, 50.0, 0.1)
                ),
                byTimeframe = mapOf(
                    Timeframe.M15 to GroupPerformance(18, 12, 5, 7, 41.7, -0.12),
                    Timeframe.H1 to GroupPerformance(20, 13, 8, 5, 61.5, 0.42),
                    Timeframe.H4 to GroupPerformance(10, 6, 4, 2, 66.7, 0.55)
                )
            ),
            backtestState = BacktestUiState(),
            backtestHistory = emptyList(),
            onSelectPeriod = {}, onUpdateBacktest = {}, onRunBacktest = {}
        )
    }

    @Test
    fun settingsScreen() = shoot("6_ayarlar") {
        SettingsScreen(
            settings = settings,
            backendHealth = com.example.data.remote.BackendHealthStatus(connected = false),
            isBackgroundJobScheduled = true,
            exchangeHealth = emptyList(),
            notificationHistory = emptyList(),
            onUpdateSettings = {}, onSyncFeed = {}, onCheckBackend = {}, onSyncBackendSignals = {},
            onLoginBackend = { _, _, _ -> }, onRegisterBackend = { _, _, _ -> }, onBootstrapAdmin = { _, _, _ -> },
            onLogoutBackend = {}, onControlRemoteScanner = {}, onTriggerRemoteScan = {}, onTestTelegram = {}
        )
    }

    @Test
    fun detail() = shoot("7_sinyal_detay") {
        SignalDetailScreen(
            signal = signals[1],
            statusUpdates = listOf(
                com.example.data.local.SignalStatusUpdateEntity(
                    signalId = "b", previousStatus = "ACTIVE", newStatus = "TP1_HIT",
                    triggerPrice = 3182.9, realizedRMultiple = 0.333, timestampMs = now - 1_800_000L
                )
            ),
            isWatchlisted = true,
            isRegeneratingAi = false,
            onBack = {}, onOpenOnChart = {}, onSendTelegramAlert = {}, onRegenerateAi = {}, onToggleWatchlist = {}
        )
    }
}
