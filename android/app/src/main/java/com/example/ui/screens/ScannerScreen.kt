package com.example.ui.screens

import com.example.localization.AppStrings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.UserSettings
import com.example.data.remote.BackendHealthStatus
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.components.EmptyTerminalState
import com.example.ui.components.KpiTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalPanel
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalNavyElevated
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun ScannerScreen(
    settings: UserSettings,
    scannerStatus: ScannerStatusSnapshot,
    backendHealth: BackendHealthStatus,
    isBackgroundJobScheduled: Boolean,
    exchangeHealth: List<ExchangeHealth>,
    detectedSignals: List<TradingSignal>,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onRunSingleScan: () -> Unit,
    onToggleBackgroundJob: (Boolean) -> Unit,
    onControlRemoteScanner: (Boolean) -> Unit,
    onTriggerRemoteScan: () -> Unit = {},
    onSyncBackendSignals: () -> Unit,
    onStopForegroundScan: () -> Unit,
    onOpenSignal: (TradingSignal) -> Unit
) {
    val totalDiscovered = exchangeHealth.sumOf { it.discoveredUsdtPairs }
    val totalLiquid = exchangeHealth.sumOf { it.liquidUsdtPairs }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("scanner_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Scanner Controls & Live Progress Panel
        item {
            TerminalPanel(backgroundColor = TerminalNavyElevated) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr("MULTI-EXCHANGE MARKET SCANNER"), style = MaterialTheme.typography.labelLarge, color = TerminalCyan)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = scannerStatus.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Text(
                        text = when {
                            scannerStatus.isRunning -> AppStrings.tr("LIVE")
                            backendHealth.scannerInFlight -> AppStrings.tr("SERVER BUSY")
                            backendHealth.connected && backendHealth.isStale -> AppStrings.tr("STALE")
                            backendHealth.scannerRunning -> AppStrings.tr("SERVER 24/7")
                            else -> AppStrings.tr("READY")
                        },
                        style = MonoLabelSmall,
                        color = when {
                            scannerStatus.isRunning || backendHealth.scannerRunning -> LongNeonGreen
                            backendHealth.connected && backendHealth.isStale -> TerminalAmber
                            else -> TextMuted
                        }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { scannerStatus.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = LongNeonGreen,
                    trackColor = TerminalBorder
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (scannerStatus.currentSymbol != null) {
                            AppStrings.tr("${scannerStatus.currentExchange?.displayName} • ${scannerStatus.currentSymbol} (${scannerStatus.currentTimeframe?.code})")
                        } else {
                            AppStrings.tr("Tasks: ${scannerStatus.completedTasks}/${scannerStatus.totalTasks}")
                        },
                        style = MonoLabelSmall,
                        color = TextSecondary
                    )
                    Text(
                        text = AppStrings.tr("${(scannerStatus.progress * 100).toInt()}%"),
                        style = MonoLabelSmall,
                        color = TerminalCyan
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (scannerStatus.isRunning) {
                        Button(
                            onClick = onStopForegroundScan,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ShortCrimsonRed,
                                contentColor = TextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag(AppStrings.tr("scanner_stop_button"))
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = AppStrings.tr("Stop scan"), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(AppStrings.tr("Cancel Pass"))
                        }
                    } else {
                        Button(
                            onClick = onRunSingleScan,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LongNeonGreen,
                                contentColor = TerminalObsidian
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag(AppStrings.tr("scanner_run_once_button"))
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = AppStrings.tr("Run single scan"), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(AppStrings.tr("Scan Now"))
                        }
                        if (settings.isBackendConfigured) {
                            OutlinedButton(
                                onClick = onSyncBackendSignals,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag(AppStrings.tr("scanner_sync_backend_button"))
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = AppStrings.tr("Sync backend"), tint = TerminalCyan, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(AppStrings.tr("Sync Backend"), color = TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Background Lifecycle-Independent Scheduling Card (OS JobScheduler + 24/7 Remote Backend)
        item {
            TerminalPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, tint = TerminalCyan, modifier = Modifier.size(18.dp))
                        Column {
                            Text(AppStrings.tr("OS Background Scanner (JobScheduler)"), style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                text = if (isBackgroundJobScheduled) {
                                    AppStrings.tr("Scheduled every ${settings.backgroundScanIntervalMin}m with network check & exponential retry (independent of ViewModel)")
                                } else {
                                    AppStrings.tr("Paused — enable for periodic background signal sync/scanning")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                    Switch(
                        checked = settings.backgroundJobEnabled,
                        onCheckedChange = onToggleBackgroundJob,
                        colors = SwitchDefaults.colors(checkedThumbColor = TerminalObsidian, checkedTrackColor = LongNeonGreen),
                        modifier = Modifier.testTag(AppStrings.tr("scanner_bg_job_switch"))
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr("24/7 Backend Service"), style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            text = backendHealth.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (settings.isBackendConfigured && !backendHealth.connected) ShortCrimsonRed else TextMuted
                        )
                    }
                    if (backendHealth.connected) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = onTriggerRemoteScan,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag(AppStrings.tr("scanner_remote_run_once_button"))
                            ) {
                                Text(AppStrings.tr("Run"), style = MonoLabelSmall, color = TerminalCyan)
                            }
                            OutlinedButton(
                                onClick = { onControlRemoteScanner(!backendHealth.scannerRunning) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (backendHealth.scannerRunning) AppStrings.tr("Stop 24/7") else AppStrings.tr("Start 24/7"),
                                    style = MonoLabelSmall,
                                    color = if (backendHealth.scannerRunning) ShortCrimsonRed else LongNeonGreen
                                )
                            }
                        }
                    }
                }
            }
        }

        // Scanner Telemetry KPIs
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KpiTile(
                    label = AppStrings.tr("Liquid USDT"),
                    value = AppStrings.tr("$totalLiquid"),
                    valueColor = TerminalCyan,
                    sublabel = AppStrings.tr("of $totalDiscovered pairs"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("Published"),
                    value = AppStrings.tr("${scannerStatus.signalsGeneratedThisRun}"),
                    valueColor = LongNeonGreen,
                    sublabel = AppStrings.tr("${scannerStatus.duplicatesSkippedThisRun} dup skipped"),
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = AppStrings.tr("Errors"),
                    value = AppStrings.tr("${scannerStatus.errorsThisRun}"),
                    valueColor = if (scannerStatus.errorsThisRun > 0) TerminalAmber else TextPrimary,
                    sublabel = AppStrings.tr("Rate-limited safe"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Exchange & Timeframe Scope Config
        item {
            TerminalPanel {
                Text(AppStrings.tr("EXCHANGES TO SCAN"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExchangeId.entries.forEach { ex ->
                        val active = ex in settings.enabledExchanges
                        FilterChip(
                            selected = active,
                            onClick = {
                                onUpdateSettings { curr ->
                                    val next = curr.enabledExchanges.toMutableSet()
                                    if (active && next.size > 1) next.remove(ex) else next.add(ex)
                                    curr.copy(enabledExchanges = next)
                                }
                            },
                            label = { Text(ex.displayName, style = MonoLabelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = TerminalNavy,
                                labelColor = TextSecondary,
                                selectedContainerColor = LongNeonGreen.copy(alpha = 0.16f),
                                selectedLabelColor = LongNeonGreen
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(AppStrings.tr("TIMEFRAMES"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Timeframe.entries.forEach { tf ->
                        val active = tf in settings.enabledTimeframes
                        FilterChip(
                            selected = active,
                            onClick = {
                                onUpdateSettings { curr ->
                                    val next = curr.enabledTimeframes.toMutableSet()
                                    if (active && next.size > 1) next.remove(tf) else next.add(tf)
                                    curr.copy(enabledTimeframes = next)
                                }
                            },
                            label = { Text(tf.code, style = MonoLabelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = TerminalNavy,
                                labelColor = TextSecondary,
                                selectedContainerColor = TerminalCyan.copy(alpha = 0.16f),
                                selectedLabelColor = TerminalCyan
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(AppStrings.tr("MIN 24H LIQUIDITY FILTER"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Text(Formatters.formatCompactUsd(settings.minQuoteVolumeUsdt), style = MonoLabelSmall, color = TerminalCyan)
                }
                val volMillions = (settings.minQuoteVolumeUsdt / 1_000_000.0).toFloat().coerceIn(1f, 50f)
                Slider(
                    value = volMillions,
                    onValueChange = { m ->
                        onUpdateSettings { it.copy(minQuoteVolumeUsdt = m.toInt() * 1_000_000.0) }
                    },
                    valueRange = 1f..50f,
                    colors = SliderDefaults.colors(
                        thumbColor = TerminalCyan,
                        activeTrackColor = TerminalCyan,
                        inactiveTrackColor = TerminalBorder
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(AppStrings.tr("MIN SIGNAL SCORE THRESHOLD"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Text(AppStrings.tr("${settings.minSignalScore}/100"), style = MonoLabelSmall, color = LongNeonGreen)
                }
                Slider(
                    value = settings.minSignalScore.toFloat(),
                    onValueChange = { v -> onUpdateSettings { it.copy(minSignalScore = v.toInt()) } },
                    valueRange = 70f..95f,
                    colors = SliderDefaults.colors(
                        thumbColor = LongNeonGreen,
                        activeTrackColor = LongNeonGreen,
                        inactiveTrackColor = TerminalBorder
                    )
                )
            }
        }

        // Detected Opportunities From Latest Scan
        item {
            SectionHeader(
                title = AppStrings.tr("Detected Opportunities (Latest Run)"),
                subtitle = AppStrings.tr("Duplicate suppression & completed-candle checks active")
            )
        }

        if (detectedSignals.isEmpty()) {
            item {
                EmptyTerminalState(
                    icon = Icons.Default.Radar,
                    title = if (scannerStatus.isRunning) AppStrings.tr("Scanning Live Markets...") else AppStrings.tr("Ready to Scan"),
                    description = AppStrings.tr("Press Scan Now to evaluate high-liquidity USDT spot markets across your selected exchanges and filter setups scoring >= ${settings.minSignalScore}/100.")
                )
            }
        } else {
            items(detectedSignals, key = { it.id }) { sig ->
                SignalCompactCard(signal = sig, onClick = { onOpenSignal(sig) })
            }
        }
    }
}
