package com.example.data.scanner

import android.util.Log
import com.example.data.ai.AiExplanationRepository
import com.example.data.local.CandleDao
import com.example.data.local.ExchangeDao
import com.example.data.local.MarketDao
import com.example.data.local.SignalDao
import com.example.data.local.SignalStatusUpdateEntity
import com.example.data.local.UserSettings
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.remote.ExchangeApiClient
import com.example.data.remote.TelegramBotService
import com.example.data.remote.TelegramEventType
import com.example.domain.engine.DerivativesSnapshot
import com.example.domain.engine.EntryDriftVerdict
import com.example.domain.engine.MarketContextEngine
import com.example.domain.engine.MarketRegime
import com.example.domain.engine.SignalScoringEngine
import com.example.domain.model.Candle
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.MarketTicker
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.Optional
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "MarketScannerEngine"

data class MarketRefreshResult(
    val tickersByExchange: Map<ExchangeId, List<MarketTicker>>,
    val healthList: List<ExchangeHealth>,
    val refreshedAtMs: Long
)

/**
 * Multi-exchange market discovery, signal scanner, and real-time signal outcome tracker.
 * Enforces concurrency bounds, exchange rate limiting, duplicate suppression, and stale data rejection.
 */
class MarketScannerEngine(
    private val exchangeClient: ExchangeApiClient,
    private val exchangeDao: ExchangeDao,
    private val marketDao: MarketDao,
    private val candleDao: CandleDao,
    private val signalDao: SignalDao,
    private val aiRepository: AiExplanationRepository,
    private val telegramBotService: TelegramBotService
) {
    private val _scannerStatus = MutableStateFlow(ScannerStatusSnapshot())
    val scannerStatus: StateFlow<ScannerStatusSnapshot> = _scannerStatus.asStateFlow()

    /**
     * Fetches real public tickers across all 6 exchanges concurrently, computes connection telemetry,
     * persists liquid USDT markets to SQLite, and reconciles open signals against latest prices.
     */
    suspend fun refreshAllExchanges(settings: UserSettings): MarketRefreshResult = withContext(Dispatchers.IO) {
        val results = coroutineScope {
            ExchangeId.entries.map { exchange ->
                async {
                    val (tickers, health) = exchangeClient.fetchSpotTickers(
                        exchange = exchange,
                        minQuoteVolumeUsdt = settings.minQuoteVolumeUsdt
                    )
                    Triple(exchange, tickers, health)
                }
            }.awaitAll()
        }

        val healthList = results.map { it.third }
        exchangeDao.upsertAll(healthList.map { it.toEntity() })

        val tickersByExchange = results.associate { it.first to it.second }
        val topMarkets = results.flatMap { (_, tickers, _) -> tickers.take(40) }
        if (topMarkets.isNotEmpty()) {
            marketDao.upsertAll(topMarkets.map { it.toEntity() })
        }

        // Track actual outcomes of open signals using real subsequent market prices
        reconcileOpenSignals(tickersByExchange, settings)

        MarketRefreshResult(
            tickersByExchange = tickersByExchange,
            healthList = healthList,
            refreshedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Runs a full multi-exchange, multi-timeframe scan pass over liquid USDT spot pairs.
     */
    suspend fun runScanPass(
        settings: UserSettings,
        isContinuous: Boolean = false
    ): List<TradingSignal> = withContext(Dispatchers.IO) {
        _scannerStatus.value = ScannerStatusSnapshot(
            isRunning = true,
            isContinuous = isContinuous,
            statusMessage = "Discovering liquid USDT spot markets..."
        )

        val refresh = refreshAllExchanges(settings)
        val enabledExchanges = settings.enabledExchanges.ifEmpty { setOf(ExchangeId.OKX, ExchangeId.BINANCE) }
        val enabledTimeframes = settings.enabledTimeframes.ifEmpty { setOf(Timeframe.M15, Timeframe.H1) }

        data class ScanTask(
            val exchange: ExchangeId,
            val ticker: MarketTicker,
            val timeframe: Timeframe
        )

        val tasks = mutableListOf<ScanTask>()
        for (exchange in enabledExchanges) {
            val liquidPairs = refresh.tickersByExchange[exchange].orEmpty()
                .take(settings.maxPairsPerExchangeScan)
            for (ticker in liquidPairs) {
                for (tf in enabledTimeframes) {
                    tasks.add(ScanTask(exchange, ticker, tf))
                }
            }
        }

        if (tasks.isEmpty()) {
            _scannerStatus.update {
                it.copy(
                    isRunning = false,
                    lastCompletedRunMs = System.currentTimeMillis(),
                    statusMessage = "No liquid markets available (check network or lower liquidity filter)."
                )
            }
            return@withContext emptyList()
        }

        _scannerStatus.update {
            it.copy(
                totalTasks = tasks.size,
                completedTasks = 0,
                statusMessage = "Scanning ${tasks.size} market/timeframe pairs..."
            )
        }

        // Cache higher-timeframe candles within this scan pass to reduce redundant exchange requests
        val candleCache = ConcurrentHashMap<String, List<Candle>>()
        val semaphore = Semaphore(permits = 3)
        val completedCount = AtomicInteger(0)
        val generatedCount = AtomicInteger(0)
        val duplicateCount = AtomicInteger(0)
        val errorCount = AtomicInteger(0)
        val newlyDetected = mutableListOf<TradingSignal>()
        val listLock = Any()
        val filteredCount = AtomicInteger(0)

        // V5: BTC 4h regime (from OKX) for filtering counter-trend altcoin signals
        val btcRegime: MarketRegime = if (settings.regimeFilterEnabled) {
            exchangeClient.fetchCandles(ExchangeId.OKX, "BTC/USDT", Timeframe.H4, 260).getOrNull()
                ?.let { MarketContextEngine.classifyRegime(SignalScoringEngine.extractCompletedCandles(it, Timeframe.H4)) }
                ?: MarketRegime.UNKNOWN
        } else {
            MarketRegime.UNKNOWN
        }
        // V5: per-pass caches / cross-exchange reservations
        val derivativesCache = ConcurrentHashMap<String, Optional<DerivativesSnapshot>>()
        val reservationLock = Mutex()
        val reserved = HashSet<String>()

        coroutineScope {
            tasks.map { task ->
                async {
                    semaphore.withPermit {
                        _scannerStatus.update {
                            it.copy(
                                currentExchange = task.exchange,
                                currentSymbol = task.ticker.symbol,
                                currentTimeframe = task.timeframe,
                                statusMessage = "Evaluating ${task.exchange.displayName} ${task.ticker.symbol} (${task.timeframe.code})"
                            )
                        }

                        try {
                            val primaryKey = "${task.exchange.id}:${task.ticker.symbol}:${task.timeframe.code}"
                            val rawCandles = candleCache[primaryKey]
                                ?: exchangeClient.fetchCandles(
                                    exchange = task.exchange,
                                    symbol = task.ticker.symbol,
                                    timeframe = task.timeframe,
                                    limit = 260
                                ).getOrNull()?.also { fetched ->
                                    candleCache[primaryKey] = fetched
                                    candleDao.upsertAll(
                                        fetched.takeLast(120).map { it.toEntity(task.exchange, task.ticker.symbol, task.timeframe) }
                                    )
                                }

                            if (rawCandles == null) {
                                errorCount.incrementAndGet()
                                return@withPermit
                            }

                            val completedCandles = SignalScoringEngine.extractCompletedCandles(rawCandles, task.timeframe)

                            // Fetch or reuse higher-timeframe candles for MTF confirmation
                            val htf = task.timeframe.higherTimeframe()
                            val htfCandles = if (htf != null) {
                                val htfKey = "${task.exchange.id}:${task.ticker.symbol}:${htf.code}"
                                candleCache[htfKey]
                                    ?: exchangeClient.fetchCandles(
                                        exchange = task.exchange,
                                        symbol = task.ticker.symbol,
                                        timeframe = htf,
                                        limit = 260
                                    ).getOrNull()?.also { candleCache[htfKey] = it }
                            } else {
                                null
                            }

                            val candidate = SignalScoringEngine.evaluateCompletedCandles(
                                completedCandles = completedCandles,
                                timeframe = task.timeframe,
                                htfCandles = htfCandles,
                                riskConfig = settings.riskConfig,
                                minScore = settings.minSignalScore,
                                structureStops = settings.structureStopsEnabled
                            )

                            if (candidate != null) {
                                val dedupKey = "${task.ticker.symbol.uppercase()}|${task.timeframe.code}|${candidate.direction.name}"
                                val cooldownMs = task.timeframe.durationMs * 4L
                                // V5: one signal per symbol/timeframe/direction across ALL exchanges
                                val acquired = reservationLock.withLock {
                                    if (reserved.contains(dedupKey)) {
                                        false
                                    } else {
                                        val dupCount = signalDao.countRecentOrOpenDuplicateAnyExchange(
                                            symbol = task.ticker.symbol,
                                            timeframe = task.timeframe.code,
                                            direction = candidate.direction.name,
                                            sinceMs = System.currentTimeMillis() - cooldownMs
                                        )
                                        if (dupCount > 0) false else { reserved.add(dedupKey); true }
                                    }
                                }
                                if (!acquired) {
                                    duplicateCount.incrementAndGet()
                                } else {
                                    var kept = false
                                    try {
                                        val notes = mutableListOf<String>()
                                        var penalty = 0
                                        var rejected = false

                                        // V5: entry validity
                                        val driftR = MarketContextEngine.computeEntryDriftR(
                                            candidate.direction, candidate.entryPrice, candidate.stopLoss, task.ticker.lastPrice
                                        )
                                        if (MarketContextEngine.judgeEntryDrift(
                                                driftR, settings.maxFavorableDriftR, settings.maxAdverseDriftR
                                            ) != EntryDriftVerdict.OK
                                        ) {
                                            rejected = true
                                        }

                                        // V5: BTC regime
                                        if (!rejected && settings.regimeFilterEnabled &&
                                            MarketContextEngine.conflictsWithRegime(task.ticker.symbol, candidate.direction, btcRegime)
                                        ) {
                                            rejected = true
                                        }

                                        // V5: funding / open interest
                                        var deriv: DerivativesSnapshot? = null
                                        if (!rejected && settings.derivativesFilterEnabled) {
                                            val key = task.ticker.baseAsset.uppercase()
                                            val cached = derivativesCache[key]
                                            deriv = if (cached != null) cached.orElse(null) else {
                                                exchangeClient.fetchOkxDerivatives(key).also {
                                                    derivativesCache[key] = Optional.ofNullable(it)
                                                }
                                            }
                                            val dp = MarketContextEngine.derivativesPenalty(candidate.direction, deriv)
                                            penalty += dp.penalty
                                            notes.addAll(dp.notes)
                                        }

                                        val adjustedScore = (candidate.score - penalty).coerceAtLeast(0)
                                        if (!rejected && adjustedScore < settings.minSignalScore) rejected = true

                                        if (rejected) {
                                            filteredCount.incrementAndGet()
                                        } else {
                                            val contextNote = buildList {
                                                add("BTC: ${MarketContextEngine.regimeLabelTr(btcRegime)}")
                                                deriv?.fundingRate?.let {
                                                    add("Funding: %" + String.format(java.util.Locale.US, "%.3f", it * 100))
                                                }
                                                add(if (candidate.stopMethod == "STRUCTURE") "Stop: destek/direnç" else "Stop: ATR")
                                                if (penalty > 0) add("Ceza: -$penalty")
                                                addAll(notes)
                                            }.joinToString(" • ")

                                            val baseSignal = SignalScoringEngine.toTradingSignal(
                                                candidate = candidate.copy(score = adjustedScore),
                                                exchange = task.exchange,
                                                symbol = task.ticker.symbol,
                                                rawSymbol = task.ticker.rawSymbol,
                                                timeframe = task.timeframe,
                                                quoteVolume24h = task.ticker.quoteVolume24h
                                            ).copy(contextNote = contextNote)
                                            val explanation = aiRepository.explainSignal(baseSignal)
                                            val enriched = baseSignal.copy(aiExplanation = explanation)
                                            val inserted = signalDao.insertImmutable(enriched.toEntity())
                                            if (inserted != -1L) {
                                                kept = true
                                                generatedCount.incrementAndGet()
                                                synchronized(listLock) { newlyDetected.add(enriched) }
                                                telegramBotService.notifyIfEnabled(
                                                    signal = enriched,
                                                    eventType = TelegramEventType.NEW_SIGNAL,
                                                    settings = settings
                                                )
                                            }
                                        }
                                    } finally {
                                        if (!kept) reservationLock.withLock { reserved.remove(dedupKey) }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Scan task failed (${task.exchange.id} ${task.ticker.symbol}): ${e.message}")
                            errorCount.incrementAndGet()
                        } finally {
                            val done = completedCount.incrementAndGet()
                            _scannerStatus.update {
                                it.copy(
                                    completedTasks = done,
                                    signalsGeneratedThisRun = generatedCount.get(),
                                    duplicatesSkippedThisRun = duplicateCount.get(),
                                    errorsThisRun = errorCount.get()
                                )
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        val finishedAt = System.currentTimeMillis()
        _scannerStatus.update {
            it.copy(
                isRunning = false,
                currentExchange = null,
                currentSymbol = null,
                currentTimeframe = null,
                lastCompletedRunMs = finishedAt,
                statusMessage = "Tarama bitti: ${generatedCount.get()} yeni sinyal, ${duplicateCount.get()} tekrar, ${filteredCount.get()} filtrelendi (BTC ${MarketContextEngine.regimeLabelTr(btcRegime)})"
            )
        }
        newlyDetected.sortedByDescending { it.score }
    }

    /**
     * Tracks actual outcomes of open signals using subsequent market candles (conservative SL-before-TP
     * intrabar priority) and live subsequent ticker prices.
     */
    suspend fun reconcileOpenSignals(
        tickersByExchange: Map<ExchangeId, List<MarketTicker>>,
        settings: UserSettings
    ) {
        val openEntities = signalDao.getOpenSignals()
        if (openEntities.isEmpty()) return
        val now = System.currentTimeMillis()

        for (entity in openEntities) {
            val signal = entity.toDomain()
            val ticker = tickersByExchange[signal.exchange]
                ?.firstOrNull { it.symbol.equals(signal.symbol, ignoreCase = true) }

            val livePrice = ticker?.lastPrice ?: 0.0
            val subsequentCandles = candleDao.getCandles(
                exchangeId = signal.exchange.id,
                symbol = signal.symbol,
                timeframe = signal.timeframe.code
            ).map { it.toDomain() }
                .filter { it.openTimeMs >= signal.candleCloseTimeMs }

            if (livePrice <= 0.0 && subsequentCandles.isEmpty()) continue

            val expiryAgeMs = signal.timeframe.durationMs * 48L
            val transitions = evaluateSubsequentOutcomes(
                signal = signal,
                subsequentCandles = subsequentCandles,
                livePrice = livePrice.takeIf { it > 0.0 },
                riskConfig = settings.riskConfig,
                nowMs = now,
                expiryAgeMs = expiryAgeMs
            )
            if (transitions.isEmpty()) continue

            for (transition in transitions) {
                signalDao.updateSignalStatus(
                    signalId = signal.id,
                    status = transition.newStatus.name,
                    realizedR = transition.realizedRMultiple,
                    updatedAtMs = transition.timestampMs
                )
                signalDao.insertStatusUpdate(
                    SignalStatusUpdateEntity(
                        signalId = signal.id,
                        previousStatus = transition.previousStatus.name,
                        newStatus = transition.newStatus.name,
                        triggerPrice = transition.triggerPrice,
                        realizedRMultiple = transition.realizedRMultiple,
                        timestampMs = transition.timestampMs
                    )
                )

                TelegramEventType.fromStatus(transition.newStatus)?.let { eventType ->
                    telegramBotService.notifyIfEnabled(
                        signal = signal.copy(
                            status = transition.newStatus,
                            realizedRMultiple = transition.realizedRMultiple
                        ),
                        eventType = eventType,
                        settings = settings,
                        triggerPrice = transition.triggerPrice,
                        realizedR = transition.realizedRMultiple
                    )
                }
            }
        }
    }

    fun markContinuousStopped() {
        _scannerStatus.update {
            it.copy(
                isRunning = false,
                isContinuous = false,
                statusMessage = "Continuous scanner stopped"
            )
        }
    }

    data class OutcomeTransition(
        val previousStatus: SignalStatus,
        val newStatus: SignalStatus,
        val triggerPrice: Double,
        val realizedRMultiple: Double,
        val timestampMs: Long
    )

    data class OutcomeResolution(
        val status: SignalStatus,
        val triggerPrice: Double,
        val realizedRMultiple: Double
    )

    companion object {
        private fun roundR(value: Double): Double = kotlin.math.round(value * 10_000.0) / 10_000.0

        /**
         * Consistent 3-tranche realized R formula (matching backend scoring.ts & BacktestingEngine):
         * - TP1_HIT (open):            +tp1R / 3
         * - TP2_HIT (open):            +(tp1R + tp2R) / 3
         * - TP3_HIT (terminal):        +(tp1R + tp2R + tp3R) / 3
         * - STOP_LOSS_HIT from ACTIVE: -1.0R
         * - STOP_LOSS_HIT from TP1:    (tp1R - 2.0) / 3
         * - STOP_LOSS_HIT from TP2:    (tp1R + tp2R - 1.0) / 3
         * - EXPIRED:                   booked tranches + remaining tranches marked-to-market
         */
        fun computeRealizedRForTransition(
            previousStatus: SignalStatus,
            newStatus: SignalStatus,
            riskConfig: com.example.domain.model.RiskConfig = com.example.domain.model.RiskConfig(),
            marketR: Double = 0.0
        ): Double {
            val r1 = riskConfig.tp1RMultiple
            val r2 = riskConfig.tp2RMultiple
            val r3 = riskConfig.tp3RMultiple
            return when (newStatus) {
                SignalStatus.TP1_HIT -> roundR(r1 / 3.0)
                SignalStatus.TP2_HIT -> roundR((r1 + r2) / 3.0)
                SignalStatus.TP3_HIT -> roundR((r1 + r2 + r3) / 3.0)
                SignalStatus.STOP_LOSS_HIT -> when (previousStatus) {
                    SignalStatus.TP2_HIT -> roundR((r1 + r2 - 1.0) / 3.0)
                    SignalStatus.TP1_HIT -> roundR((r1 - 2.0) / 3.0)
                    else -> -1.0
                }
                SignalStatus.EXPIRED -> when (previousStatus) {
                    SignalStatus.TP2_HIT -> roundR((r1 + r2 + marketR) / 3.0)
                    SignalStatus.TP1_HIT -> roundR((r1 + 2.0 * marketR) / 3.0)
                    else -> roundR(marketR)
                }
                SignalStatus.ACTIVE -> 0.0
            }
        }

        /**
         * Evaluates subsequent OHLC candles chronologically and optional latest spot price,
         * emitting EVERY confirmed sequential transition (TP1 -> TP2 -> TP3, SL after partial TPs,
         * or EXPIRED) so no target notification or audit record is ever skipped.
         *
         * Conservative intrabar rule:
         * On ANY candle where both Stop Loss and a higher Take Profit are touched simultaneously,
         * Stop Loss is resolved FIRST (no new target on that candle is credited), and the signal terminates.
         */
        fun evaluateSubsequentOutcomes(
            signal: TradingSignal,
            subsequentCandles: List<Candle>,
            livePrice: Double?,
            riskConfig: com.example.domain.model.RiskConfig = com.example.domain.model.RiskConfig(),
            nowMs: Long,
            expiryAgeMs: Long = signal.timeframe.durationMs * 48L
        ): List<OutcomeTransition> {
            if (signal.status.isTerminal) return emptyList()

            val transitions = mutableListOf<OutcomeTransition>()
            var workingStatus = signal.status
            val isLong = signal.direction == SignalDirection.LONG
            val riskDist = SignalScoringEngine.computeRiskDistance(signal)

            fun pushTransition(
                nextStatus: SignalStatus,
                triggerPrice: Double,
                timestampMs: Long,
                marketR: Double = 0.0
            ) {
                val r = computeRealizedRForTransition(
                    previousStatus = workingStatus,
                    newStatus = nextStatus,
                    riskConfig = riskConfig,
                    marketR = marketR
                )
                transitions.add(
                    OutcomeTransition(
                        previousStatus = workingStatus,
                        newStatus = nextStatus,
                        triggerPrice = triggerPrice,
                        realizedRMultiple = r,
                        timestampMs = timestampMs
                    )
                )
                workingStatus = nextStatus
            }

            val ordered = subsequentCandles
                .filter { it.openTimeMs >= signal.candleCloseTimeMs }
                .sortedBy { it.openTimeMs }

            for (bar in ordered) {
                if (workingStatus.isTerminal) break

                val hitSl = if (isLong) bar.low <= signal.stopLoss else bar.high >= signal.stopLoss
                val hitTp1 = if (isLong) bar.high >= signal.takeProfit1 else bar.low <= signal.takeProfit1
                val hitTp2 = if (isLong) bar.high >= signal.takeProfit2 else bar.low <= signal.takeProfit2
                val hitTp3 = if (isLong) bar.high >= signal.takeProfit3 else bar.low <= signal.takeProfit3

                // Conservative intrabar resolution: SL checked BEFORE any new TP on the same candle
                // for ACTIVE, TP1_HIT, and TP2_HIT alike.
                if (hitSl) {
                    pushTransition(SignalStatus.STOP_LOSS_HIT, signal.stopLoss, bar.closeTimeMs)
                    break
                }

                // Emit every newly crossed TP sequentially in order (TP1 -> TP2 -> TP3)
                if (workingStatus == SignalStatus.ACTIVE && hitTp1) {
                    pushTransition(SignalStatus.TP1_HIT, signal.takeProfit1, bar.closeTimeMs)
                }
                if (workingStatus == SignalStatus.TP1_HIT && hitTp2) {
                    pushTransition(SignalStatus.TP2_HIT, signal.takeProfit2, bar.closeTimeMs)
                }
                if (workingStatus == SignalStatus.TP2_HIT && hitTp3) {
                    pushTransition(SignalStatus.TP3_HIT, signal.takeProfit3, bar.closeTimeMs)
                    break
                }
            }

            if (!workingStatus.isTerminal && livePrice != null && livePrice > 0.0) {
                val hitSl = if (isLong) livePrice <= signal.stopLoss else livePrice >= signal.stopLoss
                val hitTp1 = if (isLong) livePrice >= signal.takeProfit1 else livePrice <= signal.takeProfit1
                val hitTp2 = if (isLong) livePrice >= signal.takeProfit2 else livePrice <= signal.takeProfit2
                val hitTp3 = if (isLong) livePrice >= signal.takeProfit3 else livePrice <= signal.takeProfit3

                if (hitSl) {
                    pushTransition(SignalStatus.STOP_LOSS_HIT, livePrice, nowMs)
                } else {
                    if (workingStatus == SignalStatus.ACTIVE && hitTp1) {
                        pushTransition(SignalStatus.TP1_HIT, signal.takeProfit1, nowMs)
                    }
                    if (workingStatus == SignalStatus.TP1_HIT && hitTp2) {
                        pushTransition(SignalStatus.TP2_HIT, signal.takeProfit2, nowMs)
                    }
                    if (workingStatus == SignalStatus.TP2_HIT && hitTp3) {
                        pushTransition(SignalStatus.TP3_HIT, signal.takeProfit3, nowMs)
                    }
                }
            }

            if (!workingStatus.isTerminal && nowMs - signal.createdAtMs >= expiryAgeMs) {
                val fallbackPrice = livePrice ?: ordered.lastOrNull()?.close ?: signal.entryPrice
                val marketR = if (isLong) {
                    (fallbackPrice - signal.entryPrice) / riskDist
                } else {
                    (signal.entryPrice - fallbackPrice) / riskDist
                }
                pushTransition(SignalStatus.EXPIRED, fallbackPrice, nowMs, marketR)
            }

            return transitions
        }

        fun evaluateSubsequentOutcome(
            signal: TradingSignal,
            subsequentCandles: List<Candle>,
            livePrice: Double?,
            nowMs: Long,
            expiryAgeMs: Long,
            riskConfig: com.example.domain.model.RiskConfig = com.example.domain.model.RiskConfig()
        ): OutcomeResolution? {
            val transitions = evaluateSubsequentOutcomes(
                signal = signal,
                subsequentCandles = subsequentCandles,
                livePrice = livePrice,
                riskConfig = riskConfig,
                nowMs = nowMs,
                expiryAgeMs = expiryAgeMs
            )
            val last = transitions.lastOrNull() ?: return null
            return OutcomeResolution(last.newStatus, last.triggerPrice, last.realizedRMultiple)
        }
    }
}
