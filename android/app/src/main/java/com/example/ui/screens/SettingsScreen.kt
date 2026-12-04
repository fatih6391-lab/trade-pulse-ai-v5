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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.NotificationHistoryEntity
import com.example.data.local.UserSettings
import com.example.data.remote.BackendHealthStatus
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.Timeframe
import com.example.domain.util.Formatters
import com.example.ui.components.ConnectionDot
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalPanel
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavyElevated
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TerminalObsidian
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun SettingsScreen(
    settings: UserSettings,
    backendHealth: BackendHealthStatus,
    isBackgroundJobScheduled: Boolean,
    exchangeHealth: List<ExchangeHealth>,
    notificationHistory: List<NotificationHistoryEntity>,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onCheckBackend: () -> Unit,
    onSyncBackendSignals: () -> Unit,
    onLoginBackend: (baseUrl: String, email: String, password: String) -> Unit,
    onRegisterBackend: (baseUrl: String, email: String, password: String) -> Unit,
    onBootstrapAdmin: (baseUrl: String, email: String, password: String) -> Unit,
    onLogoutBackend: () -> Unit,
    onTestTelegram: (backendBaseUrl: String) -> Unit
) {
    var backendUrlDraft by remember(settings.backendBaseUrl) { mutableStateOf(settings.backendBaseUrl) }
    var emailDraft by remember(settings.userEmail) { mutableStateOf(settings.userEmail) }
    var passwordDraft by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("settings_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Security & AI Architecture Status Card
        item {
            TerminalPanel(backgroundColor = TerminalNavyElevated) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = LongNeonGreen, modifier = Modifier.size(18.dp))
                    Text(AppStrings.tr("GEMINI AI (FIREBASE AI LOGIC)"), style = MaterialTheme.typography.labelLarge, color = LongNeonGreen)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    AppStrings.tr("Active with App Check attestation and deterministic fallback. AI explains verified indicator telemetry only and never modifies Entry, SL, or TP levels. Zero API keys in APK."),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(AppStrings.tr("PRIMARY GEMINI MODEL (CONFIGURABLE)"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.example.data.ai.FirebaseGeminiExplanationRepository.SUPPORTED_MODELS.forEach { modelId ->
                        val selected = settings.geminiPrimaryModel == modelId
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateSettings { it.copy(geminiPrimaryModel = modelId) } },
                            label = { Text(modelId, style = MonoLabelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = TerminalNavySubtle,
                                labelColor = TextSecondary,
                                selectedContainerColor = LongNeonGreen.copy(alpha = 0.16f),
                                selectedLabelColor = LongNeonGreen
                            )
                        )
                    }
                }
            }
        }

        // Backend Service, Per-User JWT Auth & Server-Side Telegram Security
        item {
            SectionHeader(
                title = AppStrings.tr("24/7 Backend Server & User Authentication"),
                subtitle = AppStrings.tr("Per-user JWT sessions with RBAC — zero shared tokens or Telegram bot keys in the APK")
            )
            Spacer(modifier = Modifier.height(4.dp))
            TerminalPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = TerminalCyan, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (backendHealth.connected) AppStrings.tr("BACKEND CONNECTED") else AppStrings.tr("STANDALONE MODE"),
                            style = MonoLabelSmall,
                            color = if (backendHealth.connected) LongNeonGreen else TextSecondary
                        )
                    }
                    Text(
                        text = if (backendHealth.telegramConfigured) AppStrings.tr("TG BOT ARMED") else AppStrings.tr("TG SERVER UNSET"),
                        style = MonoLabelSmall,
                        color = if (backendHealth.telegramConfigured) LongNeonGreen else TextMuted
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(AppStrings.tr(backendHealth.message), style = MaterialTheme.typography.bodySmall, color = TextMuted)

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = backendUrlDraft,
                    onValueChange = { backendUrlDraft = it },
                    label = { Text(AppStrings.tr("Backend Server URL (e.g. https://api.yourdomain.com)")) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TerminalCyan,
                        unfocusedBorderColor = TerminalBorder,
                        focusedContainerColor = TerminalNavySubtle,
                        unfocusedContainerColor = TerminalNavySubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(AppStrings.tr("backend_url_input"))
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onUpdateSettings { it.copy(backendBaseUrl = backendUrlDraft.trim()) }
                            onCheckBackend()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = TerminalCyan, contentColor = TerminalObsidian),
                        modifier = Modifier.weight(1f).testTag(AppStrings.tr("backend_save_button"))
                    ) {
                        Text(AppStrings.tr("Save & Verify"))
                    }
                    OutlinedButton(
                        onClick = onSyncBackendSignals,
                        modifier = Modifier.weight(1f).testTag(AppStrings.tr("backend_sync_button"))
                    ) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = TerminalCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(AppStrings.tr("Sync Signals"), color = TextPrimary)
                    }
                }

                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 10.dp))

                if (settings.isSignedInToBackend) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(AppStrings.tr("SIGNED IN ACCOUNT"), style = MonoLabelSmall, color = LongNeonGreen)
                            Text(settings.userEmail, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                text = AppStrings.tr("Role: ${settings.userRole.ifBlank { "USER" }} • Short-lived JWT + rotating refresh token"),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                passwordDraft = ""
                                onLogoutBackend()
                            },
                            modifier = Modifier.testTag(AppStrings.tr("backend_logout_button"))
                        ) {
                            Text(AppStrings.tr("Sign Out"), color = ShortCrimsonRed)
                        }
                    }
                } else {
                    Text(AppStrings.tr("ACCOUNT SIGN-IN (PER-USER JWT)"), style = MonoLabelSmall, color = TerminalCyan)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it },
                        label = { Text(AppStrings.tr("Account Email")) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TerminalCyan,
                            unfocusedBorderColor = TerminalBorder,
                            focusedContainerColor = TerminalNavySubtle,
                            unfocusedContainerColor = TerminalNavySubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(AppStrings.tr("backend_email_input"))
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passwordDraft,
                        onValueChange = { passwordDraft = it },
                        label = { Text(AppStrings.tr("Password (min 8 chars)")) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TerminalCyan,
                            unfocusedBorderColor = TerminalBorder,
                            focusedContainerColor = TerminalNavySubtle,
                            unfocusedContainerColor = TerminalNavySubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(AppStrings.tr("backend_password_input"))
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onLoginBackend(backendUrlDraft.trim(), emailDraft.trim(), passwordDraft) },
                            colors = ButtonDefaults.buttonColors(containerColor = LongNeonGreen, contentColor = TerminalObsidian),
                            modifier = Modifier.weight(1f).testTag(AppStrings.tr("backend_login_button"))
                        ) {
                            Text(AppStrings.tr("Sign In"))
                        }
                        OutlinedButton(
                            onClick = { onRegisterBackend(backendUrlDraft.trim(), emailDraft.trim(), passwordDraft) },
                            modifier = Modifier.weight(1f).testTag(AppStrings.tr("backend_register_button"))
                        ) {
                            Text(AppStrings.tr("Register"), color = TextPrimary)
                        }
                    }
                    if (!backendHealth.hasAdminConfigured) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { onBootstrapAdmin(backendUrlDraft.trim(), emailDraft.trim(), passwordDraft) },
                            modifier = Modifier.fillMaxWidth().testTag(AppStrings.tr("backend_bootstrap_admin_button"))
                        ) {
                            Text(AppStrings.tr("Initialize First-Run Admin Account"), color = TerminalCyan)
                        }
                    }
                }

                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 10.dp))
                ToggleSettingRow(
                    title = AppStrings.tr("Enable Backend Telegram Notifications"),
                    subtitle = AppStrings.tr("Dispatches deduplicated alerts through backend POST /api/telegram/notify (Admin RBAC)"),
                    checked = settings.telegramEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(telegramEnabled = v) } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = { onTestTelegram(backendUrlDraft.trim()) },
                    colors = ButtonDefaults.buttonColors(containerColor = LongNeonGreen, contentColor = TerminalObsidian),
                    modifier = Modifier.fillMaxWidth().testTag(AppStrings.tr("telegram_test_button"))
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(AppStrings.tr("Send Test Notification via Backend"))
                }

                HorizontalDivider(color = TerminalBorder, modifier = Modifier.padding(vertical = 10.dp))
                ToggleSettingRow(AppStrings.tr("New Qualified Signal"), AppStrings.tr("Score >= ${settings.minSignalScore}/100"), settings.notifyNewSignal) { v ->
                    onUpdateSettings { it.copy(notifyNewSignal = v) }
                }
                ToggleSettingRow(AppStrings.tr("TP1 Reached"), AppStrings.tr("First take-profit target hit"), settings.notifyTp1) { v ->
                    onUpdateSettings { it.copy(notifyTp1 = v) }
                }
                ToggleSettingRow(AppStrings.tr("TP2 Reached"), AppStrings.tr("Second take-profit target hit"), settings.notifyTp2) { v ->
                    onUpdateSettings { it.copy(notifyTp2 = v) }
                }
                ToggleSettingRow(AppStrings.tr("TP3 Reached"), AppStrings.tr("Final take-profit target hit"), settings.notifyTp3) { v ->
                    onUpdateSettings { it.copy(notifyTp3 = v) }
                }
                ToggleSettingRow(AppStrings.tr("Stop Loss Reached"), AppStrings.tr("Invalidation stop triggered"), settings.notifyStopLoss) { v ->
                    onUpdateSettings { it.copy(notifyStopLoss = v) }
                }
                ToggleSettingRow(AppStrings.tr("Signal Expired"), AppStrings.tr("Unresolved after 48 bars"), settings.notifyExpired) { v ->
                    onUpdateSettings { it.copy(notifyExpired = v) }
                }
            }
        }

        // Background OS Scheduler
        item {
            SectionHeader(title = AppStrings.tr("OS Background Scanning (JobScheduler)"))
            Spacer(modifier = Modifier.height(4.dp))
            TerminalPanel {
                ToggleSettingRow(
                    title = AppStrings.tr("Periodic Background Sync & Scan"),
                    subtitle = if (isBackgroundJobScheduled) AppStrings.tr("Active (OS JobScheduler registered)") else AppStrings.tr("Inactive"),
                    checked = settings.backgroundJobEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(backgroundJobEnabled = v) } }
                )
                SliderSettingRow(
                    label = AppStrings.tr("Background Interval"),
                    valueText = AppStrings.tr("${settings.backgroundScanIntervalMin} min"),
                    value = settings.backgroundScanIntervalMin.toFloat(),
                    range = 15f..120f,
                    onValueChange = { v -> onUpdateSettings { it.copy(backgroundScanIntervalMin = v.toInt()) } }
                )
            }
        }

        // Risk Management & Scoring Parameters
        item {
            SectionHeader(title = AppStrings.tr("Signal Scoring & ATR Risk Parameters"))
            Spacer(modifier = Modifier.height(4.dp))
            TerminalPanel {
                SliderSettingRow(
                    label = AppStrings.tr("Minimum Signal Score"),
                    valueText = AppStrings.tr("${settings.minSignalScore}/100"),
                    value = settings.minSignalScore.toFloat(),
                    range = 70f..95f,
                    onValueChange = { v -> onUpdateSettings { it.copy(minSignalScore = v.toInt()) } }
                )
                SliderSettingRow(
                    label = AppStrings.tr("Stop Loss ATR Multiplier"),
                    valueText = String.format(Locale.US, AppStrings.tr("%.1fx ATR"), settings.stopLossAtrMultiplier),
                    value = settings.stopLossAtrMultiplier.toFloat(),
                    range = 0.8f..3.0f,
                    onValueChange = { v ->
                        val rounded = (v * 10).toInt() / 10.0
                        onUpdateSettings { it.copy(stopLossAtrMultiplier = rounded) }
                    }
                )
                SliderSettingRow(
                    label = AppStrings.tr("TP1 Target"),
                    valueText = String.format(Locale.US, AppStrings.tr("%.1fR"), settings.tp1RMultiple),
                    value = settings.tp1RMultiple.toFloat(),
                    range = 0.5f..2.5f,
                    onValueChange = { v ->
                        val rounded = (v * 10).toInt() / 10.0
                        onUpdateSettings { it.copy(tp1RMultiple = rounded) }
                    }
                )
                SliderSettingRow(
                    label = AppStrings.tr("TP2 Target"),
                    valueText = String.format(Locale.US, AppStrings.tr("%.1fR"), settings.tp2RMultiple),
                    value = settings.tp2RMultiple.toFloat(),
                    range = 1.5f..4.0f,
                    onValueChange = { v ->
                        val rounded = (v * 10).toInt() / 10.0
                        onUpdateSettings { it.copy(tp2RMultiple = rounded) }
                    }
                )
                SliderSettingRow(
                    label = AppStrings.tr("TP3 Target"),
                    valueText = String.format(Locale.US, AppStrings.tr("%.1fR"), settings.tp3RMultiple),
                    value = settings.tp3RMultiple.toFloat(),
                    range = 2.0f..6.0f,
                    onValueChange = { v ->
                        val rounded = (v * 10).toInt() / 10.0
                        onUpdateSettings { it.copy(tp3RMultiple = rounded) }
                    }
                )
            }
        }

        // Enabled Exchanges
        item {
            SectionHeader(title = AppStrings.tr("Exchange Preferences (Public Spot Only)"))
            Spacer(modifier = Modifier.height(4.dp))
            TerminalPanel {
                ExchangeId.entries.forEach { ex ->
                    val health = exchangeHealth.firstOrNull { it.exchange == ex }
                    val enabled = ex in settings.enabledExchanges
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ConnectionDot(health?.state ?: ConnectionState.CHECKING)
                            Column {
                                Text(ex.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(
                                    text = health?.latencyMs?.let { AppStrings.tr("${it}ms • ${health.liquidUsdtPairs} liquid pairs") }
                                        ?: (health?.errorMessage ?: AppStrings.tr("Public REST API")),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted
                                )
                            }
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { checked ->
                                onUpdateSettings { curr ->
                                    val next = curr.enabledExchanges.toMutableSet()
                                    if (!checked && next.size > 1) next.remove(ex) else if (checked) next.add(ex)
                                    curr.copy(enabledExchanges = next)
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = TerminalObsidian, checkedTrackColor = LongNeonGreen)
                        )
                    }
                }
            }
        }

        // Enabled Timeframes
        item {
            SectionHeader(title = AppStrings.tr("Timeframe Preferences"))
            Spacer(modifier = Modifier.height(4.dp))
            TerminalPanel {
                Timeframe.entries.forEach { tf ->
                    val enabled = tf in settings.enabledTimeframes
                    ToggleSettingRow(
                        title = AppStrings.tr("${tf.code} Candles"),
                        subtitle = tf.higherTimeframe()?.let { AppStrings.tr("HTF Confirmation: ${it.code}") } ?: AppStrings.tr("Macro EMA200 Structure"),
                        checked = enabled,
                        onCheckedChange = { checked ->
                            onUpdateSettings { curr ->
                                val next = curr.enabledTimeframes.toMutableSet()
                                if (!checked && next.size > 1) next.remove(tf) else if (checked) next.add(tf)
                                curr.copy(enabledTimeframes = next)
                            }
                        }
                    )
                }
            }
        }

        if (notificationHistory.isNotEmpty()) {
            item { SectionHeader(title = AppStrings.tr("Recent Notification Delivery Log")) }
            items(notificationHistory.take(8), key = { it.id }) { log ->
                TerminalPanel(padding = 10.dp) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(log.eventType, style = MonoLabelSmall, color = if (log.success) LongNeonGreen else ShortCrimsonRed)
                        Text(Formatters.formatTimestampShort(log.sentAtMs), style = MonoLabelSmall, color = TextMuted)
                    }
                    Text(AppStrings.tr(log.messagePreview), style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 2)
                    if (!log.errorMessage.isNullOrBlank()) {
                        Text(AppStrings.tr(log.errorMessage), style = MaterialTheme.typography.bodySmall, color = ShortCrimsonRed)
                    }
                }
            }
        }

        // Institutional Risk Disclaimer
        item {
            TerminalPanel {
                Text(AppStrings.tr("RISK DISCLOSURE & SECURITY BOUNDARY"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    AppStrings.tr("TRADE PULSE AI uses public spot market data only—no exchange trading keys and no automatic order execution. Gemini AI is attested via Firebase App Check with zero embedded API keys, and Telegram bot tokens reside strictly on your self-hosted backend server."),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
private fun SliderSettingRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text(valueText, style = MonoLabelSmall, color = TerminalCyan)
    }
    Slider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        valueRange = range,
        colors = SliderDefaults.colors(
            thumbColor = TerminalCyan,
            activeTrackColor = TerminalCyan,
            inactiveTrackColor = TerminalBorder
        )
    )
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = TerminalObsidian, checkedTrackColor = LongNeonGreen)
        )
    }
}
