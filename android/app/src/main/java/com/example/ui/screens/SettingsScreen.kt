package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.ai.FirebaseGeminiExplanationRepository
import com.example.data.local.NotificationHistoryEntity
import com.example.data.local.UserSettings
import com.example.data.remote.BackendHealthStatus
import com.example.domain.model.ExchangeHealth
import com.example.domain.util.Formatters
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.ChoiceChip
import com.example.ui.design.GhostButton
import com.example.ui.design.InfoBanner
import com.example.ui.design.KeyValueRow
import com.example.ui.design.Pill
import com.example.ui.design.PrimaryButton
import com.example.ui.design.SectionTitle
import com.example.ui.design.SliderRow
import com.example.ui.design.SwitchRow
import com.example.ui.theme.Accent
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)

@Composable
private fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Accent,
            unfocusedBorderColor = TerminalBorder,
            focusedContainerColor = TerminalNavySubtle,
            unfocusedContainerColor = TerminalNavySubtle,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            focusedLabelColor = Accent,
            unfocusedLabelColor = TextSecondary,
            cursorColor = Accent
        )
    )
}

@Composable
fun SettingsScreen(
    settings: UserSettings,
    backendHealth: BackendHealthStatus,
    isBackgroundJobScheduled: Boolean,
    exchangeHealth: List<ExchangeHealth>,
    notificationHistory: List<NotificationHistoryEntity>,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onSyncFeed: () -> Unit,
    onCheckBackend: () -> Unit,
    onSyncBackendSignals: () -> Unit,
    onLoginBackend: (baseUrl: String, email: String, password: String) -> Unit,
    onRegisterBackend: (baseUrl: String, email: String, password: String) -> Unit,
    onBootstrapAdmin: (baseUrl: String, email: String, password: String) -> Unit,
    onLogoutBackend: () -> Unit,
    onControlRemoteScanner: (Boolean) -> Unit,
    onTriggerRemoteScan: () -> Unit,
    onTestTelegram: (backendBaseUrl: String) -> Unit
) {
    var feedDraft by remember(settings.githubFeedUrl) { mutableStateOf(settings.githubFeedUrl) }
    var backendUrlDraft by remember(settings.backendBaseUrl) { mutableStateOf(settings.backendBaseUrl) }
    var emailDraft by remember(settings.userEmail) { mutableStateOf(settings.userEmail) }
    var passwordDraft by remember { mutableStateOf("") }
    var showServer by remember { mutableStateOf(settings.isBackendConfigured) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---------------- GitHub scanner feed ----------------
        item { SectionTitle("GitHub tarayıcısı", subtitle = "7/24 çalışan tarayıcının sinyalleri") }
        item {
            AppCard {
                Field(feedDraft, { feedDraft = it }, "Akış adresi (signals.json)", keyboardType = KeyboardType.Uri)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton(
                        "Kaydet",
                        onClick = { onUpdateSettings { it.copy(githubFeedUrl = feedDraft.trim()) } },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton("Şimdi çek", onClick = onSyncFeed, icon = Icons.Filled.CloudSync, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (settings.lastFeedScanAtMs > 0) "Son tarama: ${Formatters.formatTimestampShort(settings.lastFeedScanAtMs)}"
                    else "Henüz veri çekilmedi",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        // ---------------- Risk ----------------
        item { SectionTitle("Risk ayarları", subtitle = "Stop ve hedef mesafeleri") }
        item {
            AppCard {
                var sl by remember(settings.stopLossAtrMultiplier) { mutableFloatStateOf(settings.stopLossAtrMultiplier.toFloat()) }
                SliderRow(
                    "Stop mesafesi (ATR çarpanı)", sl, 0.5f..4f, "${f1(sl.toDouble())}×",
                    onValueChange = { sl = it },
                    steps = 34,
                    subtitle = "Destek/direnç stopu uygun değilse kullanılır",
                    onValueChangeFinished = { onUpdateSettings { it.copy(stopLossAtrMultiplier = sl.toDouble()) } }
                )
                var tp1 by remember(settings.tp1RMultiple) { mutableFloatStateOf(settings.tp1RMultiple.toFloat()) }
                SliderRow(
                    "TP1", tp1, 0.5f..3f, "${f1(tp1.toDouble())}R",
                    onValueChange = { tp1 = it }, steps = 24,
                    onValueChangeFinished = { onUpdateSettings { it.copy(tp1RMultiple = tp1.toDouble()) } }
                )
                var tp2 by remember(settings.tp2RMultiple) { mutableFloatStateOf(settings.tp2RMultiple.toFloat()) }
                SliderRow(
                    "TP2", tp2, 1f..5f, "${f1(tp2.toDouble())}R",
                    onValueChange = { tp2 = it }, steps = 39,
                    onValueChangeFinished = { onUpdateSettings { it.copy(tp2RMultiple = tp2.toDouble()) } }
                )
                var tp3 by remember(settings.tp3RMultiple) { mutableFloatStateOf(settings.tp3RMultiple.toFloat()) }
                SliderRow(
                    "TP3", tp3, 1.5f..8f, "${f1(tp3.toDouble())}R",
                    onValueChange = { tp3 = it }, steps = 64,
                    onValueChangeFinished = { onUpdateSettings { it.copy(tp3RMultiple = tp3.toDouble()) } }
                )
                var vol by remember(settings.minQuoteVolumeUsdt) { mutableFloatStateOf((settings.minQuoteVolumeUsdt / 1_000_000.0).toFloat()) }
                SliderRow(
                    "En düşük 24s hacim", vol, 1f..50f, "${vol.toInt()} M$",
                    onValueChange = { vol = it }, steps = 48,
                    subtitle = "Düşük hacimli coinler taranmaz",
                    onValueChangeFinished = { onUpdateSettings { it.copy(minQuoteVolumeUsdt = vol.toDouble() * 1_000_000.0) } }
                )
            }
        }

        // ---------------- Notifications ----------------
        item { SectionTitle("Bildirimler") }
        item {
            AppCard {
                SwitchRow("Yeni sinyal", settings.notifyNewSignal, { v -> onUpdateSettings { it.copy(notifyNewSignal = v) } })
                SwitchRow("TP1", settings.notifyTp1, { v -> onUpdateSettings { it.copy(notifyTp1 = v) } })
                SwitchRow("TP2", settings.notifyTp2, { v -> onUpdateSettings { it.copy(notifyTp2 = v) } })
                SwitchRow("TP3", settings.notifyTp3, { v -> onUpdateSettings { it.copy(notifyTp3 = v) } })
                SwitchRow("Stop", settings.notifyStopLoss, { v -> onUpdateSettings { it.copy(notifyStopLoss = v) } })
                SwitchRow("Süresi dolan", settings.notifyExpired, { v -> onUpdateSettings { it.copy(notifyExpired = v) } })
                SwitchRow(
                    "Telefondan Telegram'a gönder",
                    settings.telegramEnabled,
                    { v -> onUpdateSettings { it.copy(telegramEnabled = v) } },
                    subtitle = "Sunucu bağlantısı gerekir. GitHub tarayıcısı Telegram'a zaten kendisi gönderiyor."
                )
            }
        }

        // ---------------- AI ----------------
        item { SectionTitle("Yapay zekâ yorumu", subtitle = "Gemini · Firebase AI Logic") }
        item {
            AppCard {
                Text("Ana model", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    FirebaseGeminiExplanationRepository.SUPPORTED_MODELS.forEach { id ->
                        ChoiceChip(id, settings.geminiPrimaryModel == id, { onUpdateSettings { it.copy(geminiPrimaryModel = id) } })
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Yedek model", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    FirebaseGeminiExplanationRepository.SUPPORTED_MODELS.forEach { id ->
                        ChoiceChip(id, settings.geminiFallbackModel == id, { onUpdateSettings { it.copy(geminiFallbackModel = id) } }, color = TerminalCyan)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Yapay zekâ yalnızca hesaplanmış göstergeleri yorumlar; giriş, stop ve hedefleri değiştirmez.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        // ---------------- Optional own server ----------------
        item {
            SectionTitle(
                "Kendi sunucum (isteğe bağlı)",
                subtitle = "HTTPS backend kurduysanız",
                action = {
                    ChoiceChip(if (showServer) "Gizle" else "Göster", showServer, { showServer = !showServer })
                }
            )
        }
        if (showServer) {
            item {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Durum", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
                        Pill(
                            if (backendHealth.connected) "Bağlı" else "Bağlı değil",
                            if (backendHealth.connected) LongNeonGreen else TextMuted
                        )
                    }
                    if (backendHealth.message.isNotBlank()) {
                        Text(backendHealth.message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    Spacer(Modifier.height(10.dp))
                    Field(backendUrlDraft, { backendUrlDraft = it }, "Sunucu adresi (https://…)", keyboardType = KeyboardType.Uri)
                    Spacer(Modifier.height(8.dp))
                    if (!settings.isSignedInToBackend) {
                        Field(emailDraft, { emailDraft = it }, "E-posta", keyboardType = KeyboardType.Email)
                        Spacer(Modifier.height(8.dp))
                        Field(passwordDraft, { passwordDraft = it }, "Şifre", password = true)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton("Giriş", onClick = { onLoginBackend(backendUrlDraft, emailDraft, passwordDraft) }, icon = Icons.Filled.Login, modifier = Modifier.weight(1f))
                            GhostButton("Kayıt ol", onClick = { onRegisterBackend(backendUrlDraft, emailDraft, passwordDraft) }, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton(
                            "İlk yönetici hesabını oluştur",
                            onClick = { onBootstrapAdmin(backendUrlDraft, emailDraft, passwordDraft) },
                            modifier = Modifier.fillMaxWidth(),
                            color = TerminalAmber
                        )
                    } else {
                        KeyValueRow("Hesap", settings.userEmail)
                        KeyValueRow("Rol", settings.userRole.ifBlank { "USER" })
                        KeyValueRow("Sunucudaki sinyal", "${backendHealth.totalSignalsOnServer}")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GhostButton("Kontrol et", onClick = onCheckBackend, icon = Icons.Filled.Sync, modifier = Modifier.weight(1f))
                            PrimaryButton("Senkronla", onClick = onSyncBackendSignals, icon = Icons.Filled.CloudSync, modifier = Modifier.weight(1f))
                        }
                        if (settings.isBackendAdmin) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                GhostButton(
                                    if (backendHealth.scannerRunning) "Tarayıcıyı durdur" else "Tarayıcıyı başlat",
                                    onClick = { onControlRemoteScanner(!backendHealth.scannerRunning) },
                                    icon = if (backendHealth.scannerRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    modifier = Modifier.weight(1f)
                                )
                                GhostButton("Tek tarama", onClick = onTriggerRemoteScan, modifier = Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(8.dp))
                            GhostButton(
                                "Telegram testi gönder",
                                onClick = { onTestTelegram(settings.backendBaseUrl) },
                                icon = Icons.Filled.Send,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        GhostButton("Çıkış yap", onClick = onLogoutBackend, icon = Icons.AutoMirrored.Filled.Logout, color = ShortCrimsonRed, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        // ---------------- Notification history ----------------
        if (notificationHistory.isNotEmpty()) {
            item { SectionTitle("Bildirim geçmişi") }
            items(notificationHistory.take(8), key = { it.id }) { n ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.eventType, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                n.messagePreview.lineSequence().take(2).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 2
                            )
                        }
                        Pill(if (n.success) "Gönderildi" else "Hata", if (n.success) LongNeonGreen else ShortCrimsonRed)
                    }
                }
            }
        }

        // ---------------- About ----------------
        item {
            InfoBanner(
                "Trade Pulse AI V5 · Sinyaller yatırım tavsiyesi değildir. Kendi araştırmanızı yapın; kaybetmeyi göze alamayacağınız parayla işlem yapmayın.",
                color = TextSecondary
            )
        }
        item {
            Text(
                "Arka plan taraması: " + (if (isBackgroundJobScheduled) "açık" else "kapalı") +
                    " · Bağlı borsa: ${exchangeHealth.count { it.state.name == "CONNECTED" }}/6",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}
