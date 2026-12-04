package com.example

import com.example.localization.AppStrings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ai.configureAppCheck
import com.example.domain.model.ConnectionState
import com.example.ui.screens.ChartsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LiveSignalsScreen
import com.example.ui.screens.PerformanceScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SignalDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.Accent
import com.example.ui.theme.AccentSoft
import com.example.ui.theme.BrandGradient
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.LongNeonGreenBg
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TradePulseTheme
import com.example.ui.viewmodel.TradePulseViewModel

enum class TerminalTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    DASHBOARD("Ana Sayfa", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    SIGNALS("Sinyaller", Icons.Filled.Bolt, Icons.Outlined.Bolt, "nav_signals"),
    SCANNER("Tarayıcı", Icons.Filled.Radar, Icons.Outlined.Radar, "nav_scanner"),
    CHARTS("Grafik", Icons.Filled.CandlestickChart, Icons.Outlined.CandlestickChart, "nav_charts"),
    PERFORMANCE("Performans", Icons.Filled.Assessment, Icons.Outlined.Assessment, "nav_performance"),
    SETTINGS("Ayarlar", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#090C13")),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#090C13"))
        )
        setContent {
            TradePulseTheme {
                val vm: TradePulseViewModel = viewModel(
                    factory = TradePulseViewModel.Factory(applicationContext)
                )
                TradePulseTerminalApp(vm)
            }
        }
    }
}

@Composable
fun TradePulseTerminalApp(viewModel: TradePulseViewModel) {
    var activeTab by rememberSaveable { mutableStateOf(TerminalTab.DASHBOARD) }
    var selectedSignalId by rememberSaveable { mutableStateOf<String?>(null) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allSignals by viewModel.allSignals.collectAsStateWithLifecycle()
    val exchangeHealth by viewModel.exchangeHealth.collectAsStateWithLifecycle()
    val marketState by viewModel.dashboardMarket.collectAsStateWithLifecycle()
    val scannerStatus by viewModel.scannerStatus.collectAsStateWithLifecycle()
    val lastScanSignals by viewModel.lastScanSignals.collectAsStateWithLifecycle()
    val signalFilter by viewModel.signalFilter.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()
    val chartState by viewModel.chartState.collectAsStateWithLifecycle()
    val perfPeriod by viewModel.performancePeriod.collectAsStateWithLifecycle()
    val backtestState by viewModel.backtestState.collectAsStateWithLifecycle()
    val backtestHistory by viewModel.backtestHistory.collectAsStateWithLifecycle()
    val notificationHistory by viewModel.notificationHistory.collectAsStateWithLifecycle()
    val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
    val isBackgroundJobScheduled by viewModel.isBackgroundJobScheduled.collectAsStateWithLifecycle()
    val isRegeneratingAi by viewModel.isRegeneratingAi.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.toastMessages.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    val filteredSignals = remember(allSignals, signalFilter, watchlist) {
        viewModel.filteredSignals(allSignals, signalFilter, watchlist)
    }
    val perfMetrics = remember(allSignals, perfPeriod) {
        viewModel.computePerformance(allSignals, perfPeriod)
    }
    val selectedSignal = remember(allSignals, selectedSignalId) {
        selectedSignalId?.let { id -> allSignals.firstOrNull { it.id == id } }
    }
    val connectedCount = exchangeHealth.count { it.state == ConnectionState.CONNECTED }
    val bottomTabs = listOf(
        TerminalTab.DASHBOARD,
        TerminalTab.SIGNALS,
        TerminalTab.SCANNER,
        TerminalTab.CHARTS,
        TerminalTab.PERFORMANCE
    )

    Scaffold(
        containerColor = TerminalObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            if (selectedSignal == null) {
                AppTopBar(
                    title = activeTab.label,
                    connectedExchanges = connectedCount,
                    isScanning = scannerStatus.isRunning,
                    isSettingsSelected = activeTab == TerminalTab.SETTINGS,
                    onOpenSettings = {
                        activeTab = if (activeTab == TerminalTab.SETTINGS) TerminalTab.DASHBOARD else TerminalTab.SETTINGS
                    }
                )
            }
        },
        bottomBar = {
            if (selectedSignal == null) {
                AppBottomBar(
                    tabs = bottomTabs,
                    active = activeTab,
                    onSelect = { activeTab = it }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TerminalObsidian)
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(modifier = Modifier.fillMaxSize().widthIn(max = 760.dp)) {
                if (selectedSignal != null) {
                    val statusUpdates by viewModel.observeSignalStatusUpdates(selectedSignal.id)
                        .collectAsStateWithLifecycle()
                    val isWatched = watchlist.any {
                        it.exchangeId == selectedSignal.exchange.id && it.symbol == selectedSignal.symbol
                    }
                    SignalDetailScreen(
                        signal = selectedSignal,
                        statusUpdates = statusUpdates,
                        isWatchlisted = isWatched,
                        isRegeneratingAi = isRegeneratingAi,
                        onBack = { selectedSignalId = null },
                        onOpenOnChart = {
                            viewModel.openSignalOnChart(selectedSignal)
                            selectedSignalId = null
                            activeTab = TerminalTab.CHARTS
                        },
                        onSendTelegramAlert = { viewModel.sendManualTelegramAlert(selectedSignal) },
                        onRegenerateAi = { viewModel.regenerateSignalExplanation(selectedSignal) },
                        onToggleWatchlist = {
                            viewModel.toggleWatchlist(selectedSignal.exchange, selectedSignal.symbol)
                        }
                    )
                } else {
                    when (activeTab) {
                        TerminalTab.DASHBOARD -> DashboardScreen(
                            marketState = marketState,
                            signals = allSignals,
                            exchangeHealth = exchangeHealth,
                            scannerStatus = scannerStatus,
                            settings = settings,
                            onRefreshMarkets = {
                                viewModel.refreshMarketOverview()
                                viewModel.syncFromGithubFeed(silent = true)
                                if (settings.isBackendConfigured) {
                                    viewModel.refreshBackendStatus()
                                    viewModel.syncSignalsFromBackend(silent = true)
                                }
                            },
                            onRunScan = {
                                viewModel.runSingleScan()
                                activeTab = TerminalTab.SCANNER
                            },
                            onSyncFeed = { viewModel.syncFromGithubFeed(silent = false) },
                            onOpenSignal = { selectedSignalId = it.id },
                            onOpenSignals = { activeTab = TerminalTab.SIGNALS },
                            onOpenChartPair = { ticker ->
                                viewModel.loadChart(ticker.exchange, ticker.symbol, chartState.timeframe, overlay = null)
                                activeTab = TerminalTab.CHARTS
                            }
                        )
                        TerminalTab.SIGNALS -> LiveSignalsScreen(
                            signals = filteredSignals,
                            totalCount = allSignals.size,
                            filter = signalFilter,
                            onUpdateFilter = viewModel::updateFilter,
                            onOpenSignal = { selectedSignalId = it.id },
                            onSyncFeed = { viewModel.syncFromGithubFeed(silent = false) }
                        )
                        TerminalTab.SCANNER -> ScannerScreen(
                            settings = settings,
                            scannerStatus = scannerStatus,
                            isBackgroundJobScheduled = isBackgroundJobScheduled,
                            exchangeHealth = exchangeHealth,
                            detectedSignals = lastScanSignals,
                            onUpdateSettings = viewModel::updateSettings,
                            onRunSingleScan = { viewModel.runSingleScan() },
                            onToggleBackgroundJob = viewModel::toggleBackgroundJob,
                            onStopForegroundScan = { viewModel.stopForegroundScan() },
                            onOpenSignal = { selectedSignalId = it.id }
                        )
                        TerminalTab.CHARTS -> ChartsScreen(
                            state = chartState,
                            onSelectExchange = { ex ->
                                viewModel.loadChart(ex, chartState.symbol, chartState.timeframe, overlay = null)
                            },
                            onSelectSymbol = { sym ->
                                viewModel.loadChart(chartState.exchange, sym, chartState.timeframe, overlay = null)
                            },
                            onSelectTimeframe = { tf ->
                                viewModel.loadChart(chartState.exchange, chartState.symbol, tf, overlay = chartState.overlay)
                            },
                            onToggleOverlay = viewModel::updateChartToggles,
                            onRefresh = {
                                viewModel.loadChart(chartState.exchange, chartState.symbol, chartState.timeframe, overlay = chartState.overlay)
                            }
                        )
                        TerminalTab.PERFORMANCE -> PerformanceScreen(
                            period = perfPeriod,
                            metrics = perfMetrics,
                            backtestState = backtestState,
                            backtestHistory = backtestHistory,
                            onSelectPeriod = viewModel::setPerformancePeriod,
                            onUpdateBacktest = viewModel::updateBacktestConfig,
                            onRunBacktest = viewModel::runHistoricalBacktest
                        )
                        TerminalTab.SETTINGS -> SettingsScreen(
                            settings = settings,
                            backendHealth = backendHealth,
                            isBackgroundJobScheduled = isBackgroundJobScheduled,
                            exchangeHealth = exchangeHealth,
                            notificationHistory = notificationHistory,
                            onUpdateSettings = viewModel::updateSettings,
                            onSyncFeed = { viewModel.syncFromGithubFeed(silent = false) },
                            onCheckBackend = { viewModel.refreshBackendStatus() },
                            onSyncBackendSignals = { viewModel.syncSignalsFromBackend(silent = false) },
                            onLoginBackend = { url, email, pass -> viewModel.loginToBackend(url, email, pass) },
                            onRegisterBackend = { url, email, pass -> viewModel.registerOnBackend(url, email, pass) },
                            onBootstrapAdmin = { url, email, pass -> viewModel.bootstrapBackendAdmin(url, email, pass) },
                            onLogoutBackend = { viewModel.logoutFromBackend() },
                            onControlRemoteScanner = viewModel::controlRemoteBackendScanner,
                            onTriggerRemoteScan = { viewModel.triggerRemoteBackendScan() },
                            onTestTelegram = viewModel::sendTelegramTestAlert
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppTopBar(
    title: String,
    connectedExchanges: Int,
    isScanning: Boolean,
    isSettingsSelected: Boolean,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalObsidian)
            .statusBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(BrandGradient),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Bolt, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Trade Pulse", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Text(title, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (isScanning) AccentSoft else TerminalNavy)
                .border(1.dp, TerminalBorder, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (isScanning) Accent else if (connectedExchanges > 0) LongNeonGreen else TextMuted)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (isScanning) "Taranıyor" else "$connectedExchanges/6 borsa",
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary
            )
        }
        Spacer(Modifier.width(6.dp))
        IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("topbar_settings_button")) {
            Icon(
                imageVector = if (isSettingsSelected) Icons.Filled.Settings else Icons.Outlined.Settings,
                contentDescription = "Ayarlar",
                tint = if (isSettingsSelected) Accent else TextSecondary
            )
        }
    }
}

@Composable
private fun AppBottomBar(
    tabs: List<TerminalTab>,
    active: TerminalTab,
    onSelect: (TerminalTab) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalObsidian)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(TerminalNavy)
                .border(1.dp, TerminalBorder, RoundedCornerShape(26.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            tabs.forEach { tab ->
                val selected = tab == active
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (selected) AccentSoft else Color.Transparent)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 8.dp)
                        .testTag(tab.testTag),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = tab.label,
                        tint = if (selected) Accent else TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                        color = if (selected) TextPrimary else TextMuted,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
