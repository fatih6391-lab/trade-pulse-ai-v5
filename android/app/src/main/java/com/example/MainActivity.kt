package com.example

import com.example.localization.AppStrings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    DASHBOARD(AppStrings.tr("Overview"), Icons.Filled.Dashboard, Icons.Outlined.Dashboard, AppStrings.tr("nav_dashboard")),
    SIGNALS(AppStrings.tr("Signals"), Icons.Filled.Bolt, Icons.Outlined.Bolt, AppStrings.tr("nav_signals")),
    SCANNER(AppStrings.tr("Scanner"), Icons.Filled.Radar, Icons.Outlined.Radar, AppStrings.tr("nav_scanner")),
    CHARTS(AppStrings.tr("Charts"), Icons.Filled.CandlestickChart, Icons.Outlined.CandlestickChart, AppStrings.tr("nav_charts")),
    PERFORMANCE(AppStrings.tr("Perf"), Icons.Filled.Assessment, Icons.Outlined.Assessment, AppStrings.tr("nav_performance")),
    SETTINGS(AppStrings.tr("Settings"), Icons.Filled.Settings, Icons.Outlined.Settings, AppStrings.tr("nav_settings"))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor(AppStrings.tr("#080B10"))),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor(AppStrings.tr("#080B10")))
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
        viewModel.toastMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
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

    // Compact bottom bar uses 5 core tabs + Settings icon in Top Bar so labels never wrap or crowd
    val bottomTabs = listOf(
        TerminalTab.DASHBOARD,
        TerminalTab.SIGNALS,
        TerminalTab.SCANNER,
        TerminalTab.CHARTS,
        TerminalTab.PERFORMANCE
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalObsidian)
    ) {
        val isExpandedWidth = maxWidth >= 680.dp

        Scaffold(
            containerColor = TerminalObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (selectedSignal == null) {
                    TerminalTopBar(
                        connectedExchanges = connectedCount,
                        isScanning = scannerStatus.isRunning,
                        isSettingsSelected = activeTab == TerminalTab.SETTINGS,
                        onOpenSettings = { activeTab = TerminalTab.SETTINGS }
                    )
                }
            },
            bottomBar = {
                if (!isExpandedWidth && selectedSignal == null) {
                    Column {
                        HorizontalDivider(color = TerminalBorder)
                        NavigationBar(
                            containerColor = TerminalNavy,
                            contentColor = TextPrimary,
                            tonalElevation = 0.dp
                        ) {
                            bottomTabs.forEach { tab ->
                                val selected = activeTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { activeTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = LongNeonGreen,
                                        selectedTextColor = LongNeonGreen,
                                        indicatorColor = LongNeonGreenBg,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextMuted
                                    ),
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpandedWidth && selectedSignal == null) {
                    NavigationRail(
                        containerColor = TerminalNavy,
                        contentColor = TextPrimary,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        TerminalTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = LongNeonGreen,
                                    selectedTextColor = LongNeonGreen,
                                    indicatorColor = LongNeonGreenBg,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 900.dp)
                    ) {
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
                                    backendHealth = backendHealth,
                                    isBackendConfigured = settings.isBackendConfigured,
                                    onRefreshMarkets = {
                                        viewModel.refreshMarketOverview()
                                        if (settings.isBackendConfigured) {
                                            viewModel.refreshBackendStatus()
                                            viewModel.syncSignalsFromBackend(silent = true)
                                        }
                                    },
                                    onRunScan = { viewModel.runSingleScan() },
                                    onOpenSignal = { selectedSignalId = it.id },
                                    onOpenScanner = { activeTab = TerminalTab.SCANNER },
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
                                    onOpenSignal = { selectedSignalId = it.id }
                                )

                                TerminalTab.SCANNER -> ScannerScreen(
                                    settings = settings,
                                    scannerStatus = scannerStatus,
                                    backendHealth = backendHealth,
                                    isBackgroundJobScheduled = isBackgroundJobScheduled,
                                    exchangeHealth = exchangeHealth,
                                    detectedSignals = lastScanSignals,
                                    onUpdateSettings = viewModel::updateSettings,
                                    onRunSingleScan = { viewModel.runSingleScan() },
                                    onToggleBackgroundJob = viewModel::toggleBackgroundJob,
                                    onControlRemoteScanner = viewModel::controlRemoteBackendScanner,
                                    onTriggerRemoteScan = { viewModel.triggerRemoteBackendScan() },
                                    onSyncBackendSignals = { viewModel.syncSignalsFromBackend(silent = false) },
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
                                    onCheckBackend = { viewModel.refreshBackendStatus() },
                                    onSyncBackendSignals = { viewModel.syncSignalsFromBackend(silent = false) },
                                    onLoginBackend = { url, email, pass -> viewModel.loginToBackend(url, email, pass) },
                                    onRegisterBackend = { url, email, pass -> viewModel.registerOnBackend(url, email, pass) },
                                    onBootstrapAdmin = { url, email, pass -> viewModel.bootstrapBackendAdmin(url, email, pass) },
                                    onLogoutBackend = { viewModel.logoutFromBackend() },
                                    onTestTelegram = viewModel::sendTelegramTestAlert
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalTopBar(
    connectedExchanges: Int,
    isScanning: Boolean,
    isSettingsSelected: Boolean,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalNavy)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(LongNeonGreenBg)
                        .border(1.dp, LongNeonGreen.copy(alpha = 0.5f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = AppStrings.tr("Trade Pulse AI Logo"),
                        tint = LongNeonGreen,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = AppStrings.tr("TRADE PULSE AI"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = TextPrimary
                    )
                    Text(
                        text = AppStrings.tr("INSTITUTIONAL CRYPTO SIGNAL TERMINAL"),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                        color = TextMuted
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isScanning) LongNeonGreenBg else Color(0xFF0D121B))
                        .border(1.dp, if (isScanning) LongNeonGreen.copy(alpha = 0.5f) else TerminalBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isScanning) AppStrings.tr("SCANNING") else AppStrings.tr("$connectedExchanges/6 LIVE"),
                        style = MonoLabelSmall,
                        color = if (isScanning || connectedExchanges > 0) LongNeonGreen else TerminalCyan
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag(AppStrings.tr("topbar_settings_button"))
                ) {
                    Icon(
                        imageVector = if (isSettingsSelected) Icons.Filled.Settings else Icons.Outlined.Settings,
                        contentDescription = AppStrings.tr("Settings"),
                        tint = if (isSettingsSelected) LongNeonGreen else TextSecondary
                    )
                }
            }
        }
        HorizontalDivider(color = TerminalBorder)
    }
}
