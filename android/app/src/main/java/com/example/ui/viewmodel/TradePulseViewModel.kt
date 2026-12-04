package com.example.ui.viewmodel

import com.example.localization.AppStrings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiExplanationRepository
import com.example.data.ai.DeterministicFallbackAiRepository
import com.example.data.ai.FirebaseGeminiExplanationRepository
import com.example.data.local.BacktestRunEntity
import com.example.data.local.NotificationHistoryEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.SignalStatusUpdateEntity
import com.example.data.local.TradePulseDatabase
import com.example.data.local.UserSettings
import com.example.data.local.WatchlistEntity
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.remote.BackendApiClient
import com.example.data.remote.BackendHealthStatus
import com.example.data.remote.BackendHttpException
import com.example.data.remote.ExchangeApiClient
import com.example.data.remote.TelegramBotService
import com.example.data.remote.TelegramEventType
import com.example.data.remote.UserAuthSession
import com.example.data.scanner.BackgroundScannerScheduler
import com.example.data.scanner.MarketScannerEngine
import com.example.domain.engine.BacktestingEngine
import com.example.domain.engine.ChartIndicatorSeries
import com.example.domain.engine.PerformanceAnalyticsEngine
import com.example.domain.engine.PerformancePeriod
import com.example.domain.engine.TechnicalIndicatorEngine
import com.example.domain.model.BacktestConfig
import com.example.domain.model.BacktestResult
import com.example.domain.model.Candle
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.MarketTicker
import com.example.domain.model.PerformanceWindowMetrics
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.SignalDirection
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.domain.model.VolatilityOverview
import com.example.ui.components.ChartOverlayToggles
import com.example.ui.components.ChartSignalOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SignalSortMode(val label: String) {
    SCORE_DESC(AppStrings.tr("Score")),
    NEWEST(AppStrings.tr("Newest")),
    RR_DESC(AppStrings.tr("R:R Ratio"))
}

data class SignalFilterState(
    val direction: SignalDirection? = null,
    val exchange: ExchangeId? = null,
    val timeframe: Timeframe? = null,
    val minScore: Int = 80,
    val query: String = "",
    val watchlistOnly: Boolean = false,
    val sortMode: SignalSortMode = SignalSortMode.SCORE_DESC
)

data class ChartUiState(
    val exchange: ExchangeId = ExchangeId.OKX,
    val symbol: String = AppStrings.tr("BTC/USDT"),
    val timeframe: Timeframe = Timeframe.M15,
    val candles: List<Candle> = emptyList(),
    val series: ChartIndicatorSeries? = null,
    val overlay: ChartSignalOverlay? = null,
    val toggles: ChartOverlayToggles = ChartOverlayToggles(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val usingCachedData: Boolean = false
)

data class BacktestUiState(
    val exchange: ExchangeId = ExchangeId.OKX,
    val symbol: String = AppStrings.tr("BTC/USDT"),
    val timeframe: Timeframe = Timeframe.M15,
    val minScore: Int = 80,
    val feePercent: Double = 0.10,
    val spreadPercent: Double = 0.04,
    val slippagePercent: Double = 0.05,
    val isRunning: Boolean = false,
    val result: BacktestResult? = null,
    val errorMessage: String? = null
)

data class DashboardMarketState(
    val btcTicker: MarketTicker? = null,
    val ethTicker: MarketTicker? = null,
    val topTickers: List<MarketTicker> = emptyList(),
    val volatility: VolatilityOverview? = null,
    val lastUpdatedMs: Long = 0L,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class TradePulseViewModel(
    private val appContext: Context,
    private val db: TradePulseDatabase,
    private val preferencesRepository: PreferencesRepository,
    private val exchangeClient: ExchangeApiClient,
    private val backendApiClient: BackendApiClient,
    private val aiRepository: AiExplanationRepository,
    private val telegramBotService: TelegramBotService,
    private val scannerEngine: MarketScannerEngine
) : ViewModel() {

    val settings: StateFlow<UserSettings> = preferencesRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val allSignals: StateFlow<List<TradingSignal>> = db.signalDao().observeAllSignals()
        .map { entities -> entities.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val exchangeHealth: StateFlow<List<ExchangeHealth>> = db.exchangeDao().observeAll()
        .map { list ->
            val byId = list.associateBy { ExchangeId.fromId(it.id) }
            ExchangeId.entries.map { ex ->
                byId[ex]?.toDomain() ?: ExchangeHealth(ex, ConnectionState.CHECKING)
            }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            ExchangeId.entries.map { ExchangeHealth(it, ConnectionState.CHECKING) }
        )

    val discoveredMarkets: StateFlow<List<MarketTicker>> = db.marketDao().observeAll()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val watchlist: StateFlow<List<WatchlistEntity>> = db.watchlistDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val notificationHistory: StateFlow<List<NotificationHistoryEntity>> =
        db.notificationHistoryDao().observeRecent()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val backtestHistory: StateFlow<List<BacktestRunEntity>> =
        db.backtestRunDao().observeRecent()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val scannerStatus: StateFlow<ScannerStatusSnapshot> = scannerEngine.scannerStatus

    private val _backendHealth = MutableStateFlow(BackendHealthStatus(connected = false))
    val backendHealth: StateFlow<BackendHealthStatus> = _backendHealth.asStateFlow()

    private val _isBackgroundJobScheduled = MutableStateFlow(false)
    val isBackgroundJobScheduled: StateFlow<Boolean> = _isBackgroundJobScheduled.asStateFlow()

    private val _isRegeneratingAi = MutableStateFlow(false)
    val isRegeneratingAi: StateFlow<Boolean> = _isRegeneratingAi.asStateFlow()

    private val _dashboardMarket = MutableStateFlow(DashboardMarketState(isRefreshing = true))
    val dashboardMarket: StateFlow<DashboardMarketState> = _dashboardMarket.asStateFlow()

    private val _signalFilter = MutableStateFlow(SignalFilterState())
    val signalFilter: StateFlow<SignalFilterState> = _signalFilter.asStateFlow()

    private val _lastScanSignals = MutableStateFlow<List<TradingSignal>>(emptyList())
    val lastScanSignals: StateFlow<List<TradingSignal>> = _lastScanSignals.asStateFlow()

    private val _chartState = MutableStateFlow(ChartUiState())
    val chartState: StateFlow<ChartUiState> = _chartState.asStateFlow()

    private val _performancePeriod = MutableStateFlow(PerformancePeriod.WEEKLY)
    val performancePeriod: StateFlow<PerformancePeriod> = _performancePeriod.asStateFlow()

    private val _backtestState = MutableStateFlow(BacktestUiState())
    val backtestState: StateFlow<BacktestUiState> = _backtestState.asStateFlow()

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private var scannerJob: Job? = null
    private var chartJob: Job? = null

    private val geminiModelRefs = java.util.concurrent.atomic.AtomicReference(
        FirebaseGeminiExplanationRepository.DEFAULT_PRIMARY_MODEL to FirebaseGeminiExplanationRepository.DEFAULT_FALLBACK_MODEL
    )

    init {
        viewModelScope.launch {
            settings.collect { s ->
                geminiModelRefs.set(s.geminiPrimaryModel to s.geminiFallbackModel)
            }
        }
        viewModelScope.launch {
            val initialSettings = preferencesRepository.settingsFlow.first()
            geminiModelRefs.set(initialSettings.geminiPrimaryModel to initialSettings.geminiFallbackModel)
            syncBackgroundScheduler(initialSettings)
            refreshBackendStatus(initialSettings)
            if (initialSettings.isBackendConfigured) {
                syncSignalsFromBackend(silent = true)
            }
            syncFromGithubFeed(silent = true)
        }
        refreshMarketOverview()
        loadChart(ExchangeId.OKX, AppStrings.tr("BTC/USDT"), Timeframe.M15, overlay = null)
    }

    private fun syncBackgroundScheduler(current: UserSettings) {
        if (current.backgroundJobEnabled) {
            BackgroundScannerScheduler.schedulePeriodic(appContext, current.backgroundScanIntervalMin)
        } else {
            BackgroundScannerScheduler.cancelPeriodic(appContext)
        }
        _isBackgroundJobScheduled.value = BackgroundScannerScheduler.isScheduled(appContext)
    }

    fun observeSignalStatusUpdates(signalId: String): StateFlow<List<SignalStatusUpdateEntity>> =
        db.signalDao().observeStatusUpdates(signalId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private suspend fun persistUserSession(baseUrl: String, session: UserAuthSession): UserSettings {
        preferencesRepository.updateSettings {
            it.copy(
                backendBaseUrl = baseUrl.trim(),
                userEmail = session.email,
                userDisplayName = session.displayName,
                userRole = session.role,
                userAccessToken = session.accessToken,
                userRefreshToken = session.refreshToken
            )
        }
        return preferencesRepository.settingsFlow.first()
    }

    private suspend fun tryRefreshSession(settings: UserSettings): UserSettings? {
        if (!settings.isBackendConfigured || settings.userRefreshToken.isBlank()) return null
        val refreshed = backendApiClient.refreshSession(settings.backendBaseUrl, settings.userRefreshToken)
        return refreshed.fold(
            onSuccess = { session -> persistUserSession(settings.backendBaseUrl, session) },
            onFailure = { null }
        )
    }

    private suspend fun <T> withAuthenticatedBackendCall(
        initialSettings: UserSettings,
        call: suspend (accessToken: String) -> Result<T>
    ): Result<T> {
        val first = call(initialSettings.userAccessToken)
        val err = first.exceptionOrNull()
        if (first.isFailure && err is BackendHttpException && err.statusCode == 401) {
            val refreshed = tryRefreshSession(initialSettings)
            if (refreshed != null) {
                return call(refreshed.userAccessToken)
            }
        }
        return first
    }

    fun loginToBackend(baseUrl: String, email: String, password: String) {
        viewModelScope.launch {
            val cleanUrl = baseUrl.trim()
            preferencesRepository.updateSettings { it.copy(backendBaseUrl = cleanUrl) }
            val result = backendApiClient.loginUser(cleanUrl, email, password)
            result.fold(
                onSuccess = { session ->
                    val updated = persistUserSession(cleanUrl, session)
                    refreshBackendStatus(updated)
                    syncSignalsFromBackend(silent = true)
                    _toastMessages.tryEmit(AppStrings.tr("Signed in as ${session.email} (${session.role})"))
                },
                onFailure = { err ->
                    _toastMessages.tryEmit(AppStrings.tr("Sign-in failed: ${err.message}"))
                }
            )
        }
    }

    fun registerOnBackend(baseUrl: String, email: String, password: String, displayName: String = "") {
        viewModelScope.launch {
            val cleanUrl = baseUrl.trim()
            preferencesRepository.updateSettings { it.copy(backendBaseUrl = cleanUrl) }
            val result = backendApiClient.registerUser(cleanUrl, email, password, displayName)
            result.fold(
                onSuccess = { session ->
                    val updated = persistUserSession(cleanUrl, session)
                    refreshBackendStatus(updated)
                    syncSignalsFromBackend(silent = true)
                    _toastMessages.tryEmit(AppStrings.tr("Account created: ${session.email} (${session.role})"))
                },
                onFailure = { err ->
                    _toastMessages.tryEmit(AppStrings.tr("Registration failed: ${err.message}"))
                }
            )
        }
    }

    fun bootstrapBackendAdmin(baseUrl: String, email: String, password: String, displayName: String = "") {
        viewModelScope.launch {
            val cleanUrl = baseUrl.trim()
            preferencesRepository.updateSettings { it.copy(backendBaseUrl = cleanUrl) }
            val result = backendApiClient.bootstrapAdmin(cleanUrl, email, password, displayName)
            result.fold(
                onSuccess = { session ->
                    val updated = persistUserSession(cleanUrl, session)
                    refreshBackendStatus(updated)
                    syncSignalsFromBackend(silent = true)
                    _toastMessages.tryEmit(AppStrings.tr("Admin account initialized: ${session.email}"))
                },
                onFailure = { err ->
                    _toastMessages.tryEmit(AppStrings.tr("Admin bootstrap failed: ${err.message}"))
                }
            )
        }
    }

    fun logoutFromBackend() {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            if (s.isBackendConfigured && s.userRefreshToken.isNotBlank()) {
                backendApiClient.logoutUser(s.backendBaseUrl, s.userRefreshToken)
            }
            preferencesRepository.clearAuthSession()
            val updated = preferencesRepository.settingsFlow.first()
            refreshBackendStatus(updated)
            _toastMessages.tryEmit(AppStrings.tr("Signed out of backend server"))
        }
    }

    fun refreshBackendStatus(customSettings: UserSettings? = null) {
        viewModelScope.launch {
            var s = customSettings ?: preferencesRepository.settingsFlow.first()
            var health = backendApiClient.checkHealth(s.backendBaseUrl, s.userAccessToken)
            if (health.authError && s.userRefreshToken.isNotBlank()) {
                val refreshed = tryRefreshSession(s)
                if (refreshed != null) {
                    s = refreshed
                    health = backendApiClient.checkHealth(s.backendBaseUrl, s.userAccessToken)
                }
            }
            _backendHealth.value = health
            if (health.connected && health.exchangeHealth.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    db.exchangeDao().upsertAll(health.exchangeHealth.map { it.toEntity() })
                }
            }
        }
    }

    /** Inserts new remote signals and applies newer statuses to known ones. Returns (added, updated). */
    private suspend fun mergeRemoteSignals(remoteSignals: List<TradingSignal>): Pair<Int, Int> {
        var added = 0
        var updated = 0
        withContext(Dispatchers.IO) {
            for (sig in remoteSignals) {
                val existing = db.signalDao().getSignalById(sig.id)
                if (existing == null) {
                    val rowId = db.signalDao().insertImmutable(sig.toEntity())
                    if (rowId != -1L) added++
                } else if (existing.status != sig.status.name) {
                    db.signalDao().updateSignalStatus(
                        signalId = sig.id,
                        status = sig.status.name,
                        realizedR = sig.realizedRMultiple,
                        updatedAtMs = sig.updatedAtMs
                    )
                    db.signalDao().insertStatusUpdate(
                        SignalStatusUpdateEntity(
                            signalId = sig.id,
                            previousStatus = existing.status,
                            newStatus = sig.status.name,
                            triggerPrice = sig.entryPrice,
                            realizedRMultiple = sig.realizedRMultiple,
                            timestampMs = sig.updatedAtMs
                        )
                    )
                    updated++
                }
            }
        }
        return added to updated
    }

    /**
     * V5: pulls the public feed of the 24/7 GitHub Actions scanner (no server or login needed).
     */
    fun syncFromGithubFeed(silent: Boolean = false) {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            if (s.githubFeedUrl.isBlank()) {
                if (!silent) _toastMessages.tryEmit("Ayarlar'dan GitHub akış adresini girin.")
                return@launch
            }
            backendApiClient.fetchPublicFeed(s.githubFeedUrl).fold(
                onSuccess = { (remoteSignals, lastScanAt) ->
                    val (added, updated) = mergeRemoteSignals(remoteSignals)
                    preferencesRepository.updateSettings { it.copy(lastFeedScanAtMs = lastScanAt) }
                    if (!silent) {
                        _toastMessages.tryEmit("GitHub tarayıcısı: ${remoteSignals.size} sinyal ($added yeni, $updated güncellendi)")
                    }
                },
                onFailure = { err ->
                    if (!silent) _toastMessages.tryEmit("GitHub akışı alınamadı: ${err.message}")
                }
            )
        }
    }

    fun syncSignalsFromBackend(silent: Boolean = false) {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            if (!s.isBackendConfigured) {
                if (!silent) _toastMessages.tryEmit(AppStrings.tr("Configure a Backend Server URL in Settings to sync remote signals."))
                return@launch
            }
            val result = withAuthenticatedBackendCall(s) { token ->
                backendApiClient.fetchSignals(s.backendBaseUrl, token)
            }
            result.fold(
                onSuccess = { remoteSignals ->
                    val (added, updated) = mergeRemoteSignals(remoteSignals)
                    refreshBackendStatus()
                    if (!silent) {
                        _toastMessages.tryEmit(AppStrings.tr("Synced ${remoteSignals.size} backend signal(s) ($added new, $updated updated)."))
                    }
                },
                onFailure = { err ->
                    refreshBackendStatus()
                    if (!silent) _toastMessages.tryEmit(AppStrings.tr("Backend sync failed: ${err.message}"))
                }
            )
        }
    }

    fun controlRemoteBackendScanner(start: Boolean) {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            val res = withAuthenticatedBackendCall(s) { token ->
                backendApiClient.setRemoteScannerRunning(s.backendBaseUrl, token, start)
            }
            refreshBackendStatus()
            _toastMessages.tryEmit(res.fold(onSuccess = { it }, onFailure = { AppStrings.tr("Backend error: ${it.message}") }))
        }
    }

    fun triggerRemoteBackendScan() {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            val res = withAuthenticatedBackendCall(s) { token ->
                backendApiClient.triggerRemoteScanOnce(s.backendBaseUrl, token)
            }
            res.fold(
                onSuccess = { msg ->
                    _toastMessages.tryEmit(msg)
                    syncSignalsFromBackend(silent = true)
                },
                onFailure = { err ->
                    refreshBackendStatus()
                    _toastMessages.tryEmit(AppStrings.tr("Server scan failed: ${err.message}"))
                }
            )
        }
    }

    fun refreshMarketOverview() {
        viewModelScope.launch {
            _dashboardMarket.update { it.copy(isRefreshing = true, errorMessage = null) }
            try {
                val currentSettings = preferencesRepository.settingsFlow.first()
                val refresh = scannerEngine.refreshAllExchanges(currentSettings)
                val allTickers = refresh.tickersByExchange.values.flatten()
                val btc = findPrimaryPair(refresh.tickersByExchange, AppStrings.tr("BTC/USDT"))
                val eth = findPrimaryPair(refresh.tickersByExchange, AppStrings.tr("ETH/USDT"))
                val volatility = computeVolatility(allTickers)
                val connectedCount = refresh.healthList.count { it.state == ConnectionState.CONNECTED }

                _dashboardMarket.value = DashboardMarketState(
                    btcTicker = btc,
                    ethTicker = eth,
                    topTickers = allTickers
                        .distinctBy { it.symbol }
                        .sortedByDescending { it.quoteVolume24h }
                        .take(16),
                    volatility = volatility,
                    lastUpdatedMs = refresh.refreshedAtMs,
                    isRefreshing = false,
                    errorMessage = if (connectedCount == 0) {
                        AppStrings.tr("Unable to reach any public exchange API. Verify device internet connectivity.")
                    } else null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _dashboardMarket.update {
                    it.copy(
                        isRefreshing = false,
                        errorMessage = e.message ?: AppStrings.tr("Market refresh failed")
                    )
                }
            }
        }
    }

    private fun findPrimaryPair(
        map: Map<ExchangeId, List<MarketTicker>>,
        symbol: String
    ): MarketTicker? {
        val preferredOrder = listOf(
            ExchangeId.BINANCE,
            ExchangeId.OKX,
            ExchangeId.BYBIT,
            ExchangeId.MEXC,
            ExchangeId.GATEIO,
            ExchangeId.BINGX
        )
        for (ex in preferredOrder) {
            val found = map[ex]?.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
            if (found != null) return found
        }
        return null
    }

    private fun computeVolatility(tickers: List<MarketTicker>): VolatilityOverview? {
        val unique = tickers.distinctBy { it.symbol }.take(50)
        if (unique.isEmpty()) return null
        val ranges = unique.mapNotNull { t ->
            if (t.low24h > 0.0 && t.high24h >= t.low24h) {
                ((t.high24h - t.low24h) / t.low24h) * 100.0
            } else null
        }
        val avgRange = if (ranges.isNotEmpty()) ranges.average() else 0.0
        val regime = when {
            avgRange >= 12.0 -> AppStrings.tr("HIGH")
            avgRange >= 7.0 -> AppStrings.tr("ELEVATED")
            avgRange >= 3.5 -> AppStrings.tr("MODERATE")
            else -> AppStrings.tr("LOW")
        }
        return VolatilityOverview(
            averageRangePercent24h = avgRange,
            regimeLabel = regime,
            advancingCount = unique.count { it.priceChangePercent24h >= 0.0 },
            decliningCount = unique.count { it.priceChangePercent24h < 0.0 },
            sampleSize = unique.size
        )
    }

    // ==================== SCANNER (ONE-SHOT FOREGROUND + OS JOBSCHEDULER / REMOTE BACKEND) ====================

    fun runSingleScan() {
        if (scannerStatus.value.isRunning) return
        scannerJob?.cancel()
        scannerJob = viewModelScope.launch {
            try {
                val currentSettings = preferencesRepository.settingsFlow.first()
                val detected = scannerEngine.runScanPass(currentSettings, isContinuous = false)
                _lastScanSignals.value = detected
                refreshMarketOverview()
                _toastMessages.tryEmit(
                    if (detected.isNotEmpty()) {
                        AppStrings.tr("Scan complete: ${detected.size} new qualified signal(s) published")
                    } else {
                        AppStrings.tr("Scan complete: no new setups >= ${currentSettings.minSignalScore}/100")
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _toastMessages.tryEmit(AppStrings.tr("Scan error: ${e.message ?: "unknown"}"))
            }
        }
    }

    fun toggleBackgroundJob(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(backgroundJobEnabled = enabled) }
            val updated = preferencesRepository.settingsFlow.first()
            syncBackgroundScheduler(updated)
            _toastMessages.tryEmit(
                if (enabled) {
                    AppStrings.tr("OS Background Scanner scheduled every ${updated.backgroundScanIntervalMin}m (independent of ViewModel)")
                } else {
                    AppStrings.tr("OS Background Scanner paused")
                }
            )
        }
    }

    fun stopForegroundScan() {
        scannerJob?.cancel()
        scannerJob = null
        scannerEngine.markContinuousStopped()
    }

    // ==================== SIGNAL FILTERING & ACTIONS ====================

    fun updateFilter(transform: (SignalFilterState) -> SignalFilterState) {
        _signalFilter.update(transform)
    }

    fun filteredSignals(
        signals: List<TradingSignal>,
        filter: SignalFilterState,
        watchItems: List<WatchlistEntity>
    ): List<TradingSignal> {
        val watchKeys = watchItems.map { AppStrings.tr("${it.exchangeId}:${it.symbol}") }.toSet()
        val q = filter.query.trim().uppercase()
        val base = signals.filter { sig ->
            (filter.direction == null || sig.direction == filter.direction) &&
                (filter.exchange == null || sig.exchange == filter.exchange) &&
                (filter.timeframe == null || sig.timeframe == filter.timeframe) &&
                sig.score >= filter.minScore &&
                (q.isEmpty() || sig.symbol.uppercase().contains(q) || sig.exchange.displayName.uppercase().contains(q)) &&
                (!filter.watchlistOnly || AppStrings.tr("${sig.exchange.id}:${sig.symbol}") in watchKeys)
        }
        return when (filter.sortMode) {
            SignalSortMode.SCORE_DESC -> base.sortedWith(compareByDescending<TradingSignal> { it.score }.thenByDescending { it.createdAtMs })
            SignalSortMode.NEWEST -> base.sortedByDescending { it.createdAtMs }
            SignalSortMode.RR_DESC -> base.sortedWith(compareByDescending<TradingSignal> { it.riskRewardRatio }.thenByDescending { it.score })
        }
    }

    fun toggleWatchlist(exchange: ExchangeId, symbol: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val exists = watchlist.value.any { it.exchangeId == exchange.id && it.symbol == symbol }
            if (exists) {
                db.watchlistDao().remove(exchange.id, symbol)
                _toastMessages.tryEmit(AppStrings.tr("Removed $symbol from watchlist"))
            } else {
                db.watchlistDao().add(WatchlistEntity(exchange.id, symbol, System.currentTimeMillis()))
                _toastMessages.tryEmit(AppStrings.tr("Added $symbol to watchlist"))
            }
        }
    }

    fun sendManualTelegramAlert(signal: TradingSignal) {
        viewModelScope.launch {
            val currentSettings = preferencesRepository.settingsFlow.first()
            val result = telegramBotService.notifyIfEnabled(
                signal = signal,
                eventType = TelegramEventType.NEW_SIGNAL,
                settings = currentSettings,
                forceManual = true
            )
            _toastMessages.tryEmit(
                result.fold(
                    onSuccess = { AppStrings.tr("Telegram alert proxied securely for ${signal.symbol}") },
                    onFailure = { it.message ?: AppStrings.tr("Telegram delivery failed") }
                )
            )
        }
    }

    fun regenerateSignalExplanation(signal: TradingSignal) {
        if (_isRegeneratingAi.value) return
        viewModelScope.launch {
            _isRegeneratingAi.value = true
            try {
                val exp = aiRepository.explainSignal(signal)
                val entity = signal.copy(aiExplanation = exp).toEntity()
                if (entity.explanationSummary != null && entity.explanationJson != null) {
                    withContext(Dispatchers.IO) {
                        db.signalDao().updateSignalExplanation(signal.id, entity.explanationSummary, entity.explanationJson)
                    }
                }
                _toastMessages.tryEmit(
                    if (!exp.isPlaceholderFallback) AppStrings.tr("Gemini AI analysis updated") else exp.providerNotice
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _toastMessages.tryEmit(AppStrings.tr("AI refresh error: ${e.message}"))
            } finally {
                _isRegeneratingAi.value = false
            }
        }
    }

    // ==================== CHARTS ====================

    fun loadChart(
        exchange: ExchangeId,
        symbol: String,
        timeframe: Timeframe,
        overlay: ChartSignalOverlay? = _chartState.value.overlay
    ) {
        chartJob?.cancel()
        _chartState.update {
            it.copy(
                exchange = exchange,
                symbol = symbol,
                timeframe = timeframe,
                overlay = overlay,
                isLoading = true,
                errorMessage = null,
                usingCachedData = false
            )
        }
        chartJob = viewModelScope.launch {
            val res = exchangeClient.fetchCandles(exchange, symbol, timeframe, limit = 260)
            res.fold(
                onSuccess = { candles ->
                    val series = withContext(Dispatchers.Default) {
                        TechnicalIndicatorEngine.computeChartSeries(candles)
                    }
                    withContext(Dispatchers.IO) {
                        db.candleDao().upsertAll(candles.takeLast(150).map { it.toEntity(exchange, symbol, timeframe) })
                    }
                    _chartState.update {
                        it.copy(
                            candles = candles,
                            series = series,
                            isLoading = false,
                            errorMessage = null,
                            usingCachedData = false
                        )
                    }
                },
                onFailure = { err ->
                    val cached = withContext(Dispatchers.IO) {
                        db.candleDao().getCandles(exchange.id, symbol, timeframe.code).map { it.toDomain() }
                    }
                    if (cached.isNotEmpty()) {
                        val series = withContext(Dispatchers.Default) {
                            TechnicalIndicatorEngine.computeChartSeries(cached)
                        }
                        _chartState.update {
                            it.copy(
                                candles = cached,
                                series = series,
                                isLoading = false,
                                usingCachedData = true,
                                errorMessage = AppStrings.tr("Live feed unavailable (${err.message}); showing last cached candles.")
                            )
                        }
                    } else {
                        _chartState.update {
                            it.copy(
                                candles = emptyList(),
                                series = null,
                                isLoading = false,
                                usingCachedData = false,
                                errorMessage = AppStrings.tr("Unable to load ${exchange.displayName} $symbol ${timeframe.code}: ${err.message}")
                            )
                        }
                    }
                }
            )
        }
    }

    fun openSignalOnChart(signal: TradingSignal) {
        loadChart(
            exchange = signal.exchange,
            symbol = signal.symbol,
            timeframe = signal.timeframe,
            overlay = ChartSignalOverlay(
                entryPrice = signal.entryPrice,
                stopLoss = signal.stopLoss,
                tp1 = signal.takeProfit1,
                tp2 = signal.takeProfit2,
                tp3 = signal.takeProfit3
            )
        )
    }

    fun updateChartToggles(transform: (ChartOverlayToggles) -> ChartOverlayToggles) {
        _chartState.update { it.copy(toggles = transform(it.toggles)) }
    }

    // ==================== PERFORMANCE & BACKTESTING ====================

    fun setPerformancePeriod(period: PerformancePeriod) {
        _performancePeriod.value = period
    }

    fun computePerformance(signals: List<TradingSignal>, period: PerformancePeriod): PerformanceWindowMetrics =
        PerformanceAnalyticsEngine.calculate(signals, period)

    fun updateBacktestConfig(transform: (BacktestUiState) -> BacktestUiState) {
        _backtestState.update(transform)
    }

    fun runHistoricalBacktest() {
        val state = _backtestState.value
        if (state.isRunning) return
        viewModelScope.launch {
            _backtestState.update { it.copy(isRunning = true, errorMessage = null) }
            try {
                val currentSettings = preferencesRepository.settingsFlow.first()
                val candlesRes = exchangeClient.fetchCandles(
                    exchange = state.exchange,
                    symbol = state.symbol,
                    timeframe = state.timeframe,
                    limit = 500
                )
                val candles = candlesRes.getOrElse { err ->
                    _backtestState.update {
                        it.copy(
                            isRunning = false,
                            errorMessage = AppStrings.tr("Could not fetch historical candles: ${err.message}")
                        )
                    }
                    return@launch
                }

                val htf = state.timeframe.higherTimeframe()
                val htfCandles = if (htf != null) {
                    exchangeClient.fetchCandles(state.exchange, state.symbol, htf, limit = 300).getOrNull()
                } else null

                val cfg = BacktestConfig(
                    exchange = state.exchange,
                    symbol = state.symbol,
                    timeframe = state.timeframe,
                    minScore = state.minScore,
                    feePercentPerSide = state.feePercent,
                    spreadPercent = state.spreadPercent,
                    slippagePercent = state.slippagePercent,
                    riskConfig = currentSettings.riskConfig
                )

                val result = withContext(Dispatchers.Default) {
                    BacktestingEngine.runBacktest(candles, cfg, htfCandles)
                }

                withContext(Dispatchers.IO) {
                    db.backtestRunDao().insert(
                        BacktestRunEntity(
                            exchangeId = cfg.exchange.id,
                            symbol = cfg.symbol,
                            timeframe = cfg.timeframe.code,
                            minScore = cfg.minScore,
                            totalTrades = result.overall.totalTrades,
                            winRatePercent = result.overall.winRatePercent,
                            profitFactor = result.overall.profitFactor,
                            averageR = result.overall.averageR,
                            maxDrawdownR = result.overall.maxDrawdownR,
                            outOfSampleWinRate = result.outOfSample.winRatePercent,
                            executedAtMs = result.executedAtMs
                        )
                    )
                }

                _backtestState.update { it.copy(isRunning = false, result = result, errorMessage = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _backtestState.update {
                    it.copy(isRunning = false, errorMessage = e.message ?: AppStrings.tr("Backtest failed"))
                }
            }
        }
    }

    // ==================== SETTINGS & BACKEND TELEGRAM PROXY ====================

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch {
            preferencesRepository.updateSettings(transform)
            val updated = preferencesRepository.settingsFlow.first()
            syncBackgroundScheduler(updated)
            refreshBackendStatus(updated)
        }
    }

    fun sendTelegramTestAlert(backendBaseUrl: String) {
        viewModelScope.launch {
            val s = preferencesRepository.settingsFlow.first()
            val targetUrl = backendBaseUrl.trim().ifBlank { s.backendBaseUrl }
            val res = withAuthenticatedBackendCall(s.copy(backendBaseUrl = targetUrl)) { token ->
                telegramBotService.sendTestAlert(targetUrl, token)
            }
            _toastMessages.tryEmit(
                res.fold(
                    onSuccess = { it },
                    onFailure = { AppStrings.tr("Telegram test failed: ${it.message}") }
                )
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        scannerJob?.cancel()
        chartJob?.cancel()
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val appCtx = context.applicationContext
            val db = TradePulseDatabase.getInstance(appCtx)
            val prefs = PreferencesRepository(appCtx)
            val exchangeClient = ExchangeApiClient()
            val backendClient = BackendApiClient()
            val modelHolder = java.util.concurrent.atomic.AtomicReference(
                FirebaseGeminiExplanationRepository.DEFAULT_PRIMARY_MODEL to FirebaseGeminiExplanationRepository.DEFAULT_FALLBACK_MODEL
            )
            val aiRepo: AiExplanationRepository = FirebaseGeminiExplanationRepository(
                fallback = DeterministicFallbackAiRepository(),
                primaryModelNameProvider = { modelHolder.get().first },
                fallbackModelNameProvider = { modelHolder.get().second }
            )
            val telegram = TelegramBotService(db.notificationHistoryDao(), backendClient)
            val scanner = MarketScannerEngine(
                exchangeClient = exchangeClient,
                exchangeDao = db.exchangeDao(),
                marketDao = db.marketDao(),
                candleDao = db.candleDao(),
                signalDao = db.signalDao(),
                aiRepository = aiRepo,
                telegramBotService = telegram
            )
            return TradePulseViewModel(
                appContext = appCtx,
                db = db,
                preferencesRepository = prefs,
                exchangeClient = exchangeClient,
                backendApiClient = backendClient,
                aiRepository = aiRepo,
                telegramBotService = telegram,
                scannerEngine = scanner
            ).also { vm ->
                vm.bindGeminiModelHolder(modelHolder)
            } as T
        }
    }

    private fun bindGeminiModelHolder(
        holder: java.util.concurrent.atomic.AtomicReference<Pair<String, String>>
    ) {
        viewModelScope.launch {
            settings.collect { s ->
                holder.set(s.geminiPrimaryModel to s.geminiFallbackModel)
            }
        }
    }
}
