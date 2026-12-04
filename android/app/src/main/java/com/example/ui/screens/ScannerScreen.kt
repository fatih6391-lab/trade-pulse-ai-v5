package com.example.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.local.UserSettings
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.ScannerStatusSnapshot
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.ChoiceChip
import com.example.ui.design.GhostButton
import com.example.ui.design.InfoBanner
import com.example.ui.design.NumHero
import com.example.ui.design.PrimaryButton
import com.example.ui.design.SectionTitle
import com.example.ui.design.SignalCard
import com.example.ui.design.SliderRow
import com.example.ui.design.StatTile
import com.example.ui.design.SwitchRow
import com.example.ui.theme.Accent
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.ShortGradient
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun ScannerScreen(
    settings: UserSettings,
    scannerStatus: ScannerStatusSnapshot,
    isBackgroundJobScheduled: Boolean,
    exchangeHealth: List<ExchangeHealth>,
    detectedSignals: List<TradingSignal>,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onRunSingleScan: () -> Unit,
    onToggleBackgroundJob: (Boolean) -> Unit,
    onStopForegroundScan: () -> Unit,
    onOpenSignal: (TradingSignal) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { ScanHero(scannerStatus, onRunSingleScan, onStopForegroundScan) }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Yeni", "${scannerStatus.signalsGeneratedThisRun}", Modifier.weight(1f), valueColor = LongNeonGreen)
                StatTile("Tekrar", "${scannerStatus.duplicatesSkippedThisRun}", Modifier.weight(1f), valueColor = TextSecondary)
                StatTile("Hata", "${scannerStatus.errorsThisRun}", Modifier.weight(1f), valueColor = if (scannerStatus.errorsThisRun > 0) TerminalAmber else TextSecondary)
            }
        }

        if (detectedSignals.isNotEmpty()) {
            item { SectionTitle("Son taramada bulunanlar") }
            items(detectedSignals, key = { "scan-" + it.id }) { s -> SignalCard(s, onClick = { onOpenSignal(s) }) }
        }

        item { SectionTitle("Ne taransın?") }
        item {
            AppCard {
                Text("Periyotlar", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    Timeframe.entries.forEach { tf ->
                        val sel = tf in settings.enabledTimeframes
                        ChoiceChip(tf.code, sel, {
                            onUpdateSettings { s ->
                                val next = if (sel) s.enabledTimeframes - tf else s.enabledTimeframes + tf
                                s.copy(enabledTimeframes = next.ifEmpty { setOf(tf) })
                            }
                        })
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Borsalar", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    ExchangeId.entries.forEach { ex ->
                        val sel = ex in settings.enabledExchanges
                        val health = exchangeHealth.firstOrNull { it.exchange == ex }
                        val ok = health == null || health.state == ConnectionState.CONNECTED || health.state == ConnectionState.DEGRADED
                        ChoiceChip(
                            ex.displayName + if (!ok) " ⚠" else "",
                            sel,
                            {
                                onUpdateSettings { s ->
                                    val next = if (sel) s.enabledExchanges - ex else s.enabledExchanges + ex
                                    s.copy(enabledExchanges = next.ifEmpty { setOf(ex) })
                                }
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                var minScore by remember(settings.minSignalScore) { mutableFloatStateOf(settings.minSignalScore.toFloat()) }
                SliderRow(
                    title = "En düşük puan",
                    subtitle = "Bu puanın altındaki fırsatlar sinyal sayılmaz",
                    value = minScore,
                    range = 70f..95f,
                    steps = 24,
                    valueText = "${minScore.toInt()}",
                    onValueChange = { minScore = it },
                    onValueChangeFinished = { onUpdateSettings { it.copy(minSignalScore = minScore.toInt()) } }
                )
                var pairs by remember(settings.maxPairsPerExchangeScan) { mutableFloatStateOf(settings.maxPairsPerExchangeScan.toFloat()) }
                SliderRow(
                    title = "Borsa başına coin",
                    subtitle = "En likit ilk N coin taranır",
                    value = pairs,
                    range = 4f..30f,
                    steps = 25,
                    valueText = "${pairs.toInt()}",
                    onValueChange = { pairs = it },
                    onValueChangeFinished = { onUpdateSettings { it.copy(maxPairsPerExchangeScan = pairs.toInt()) } }
                )
            }
        }

        item { SectionTitle("Akıllı filtreler", subtitle = "GitHub tarayıcısıyla aynı kurallar") }
        item {
            AppCard {
                SwitchRow(
                    title = "BTC eğilim filtresi",
                    subtitle = "BTC 4 saatlikte düşüşteyken altcoin LONG, yükselişteyken SHORT verme",
                    checked = settings.regimeFilterEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(regimeFilterEnabled = v) } }
                )
                SwitchRow(
                    title = "Funding / açık pozisyon filtresi",
                    subtitle = "Kalabalık işlemlerde puan düşür (OKX vadeli verisi)",
                    checked = settings.derivativesFilterEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(derivativesFilterEnabled = v) } }
                )
                SwitchRow(
                    title = "Destek/direnç stopu",
                    subtitle = "Stopu uygun olduğunda en yakın destek/direncin arkasına koy",
                    checked = settings.structureStopsEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(structureStopsEnabled = v) } }
                )
                InfoBanner(
                    "Fiyat giriş seviyesinden 0,35R'den fazla uzaklaştıysa sinyal \"kaçtı\" sayılır ve verilmez.",
                    color = TextSecondary
                )
            }
        }

        item { SectionTitle("Arka planda tarama") }
        item {
            AppCard {
                SwitchRow(
                    title = "Telefon kapalıyken de tara",
                    subtitle = if (isBackgroundJobScheduled) "Açık · her ${settings.backgroundScanIntervalMin} dakikada bir" else "Kapalı",
                    checked = settings.backgroundJobEnabled,
                    onCheckedChange = onToggleBackgroundJob
                )
                var interval by remember(settings.backgroundScanIntervalMin) { mutableFloatStateOf(settings.backgroundScanIntervalMin.toFloat()) }
                SliderRow(
                    title = "Tarama aralığı",
                    value = interval,
                    range = 15f..240f,
                    steps = 14,
                    valueText = "${interval.toInt()} dk",
                    onValueChange = { interval = it },
                    onValueChangeFinished = { onUpdateSettings { it.copy(backgroundScanIntervalMin = interval.toInt()) } }
                )
                Text(
                    "Android pil tasarrufu bu süreyi uzatabilir. Kesintisiz tarama için GitHub tarayıcısı zaten 7/24 çalışıyor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }
    }
}

@Composable
private fun ScanHero(status: ScannerStatusSnapshot, onRun: () -> Unit, onStop: () -> Unit) {
    val progress = if (status.totalTasks > 0) status.completedTasks.toFloat() / status.totalTasks else 0f
    val animated by animateFloatAsState(progress, tween(400), label = "scanProgress")
    val transition = rememberInfiniteTransition(label = "spin")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Restart),
        label = "spinAngle"
    )
    AppCard(contentPadding = PaddingValues(20.dp)) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier = Modifier.size(170.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.size(170.dp)) {
                    val sw = 12.dp.toPx()
                    val d = size.minDimension - sw
                    val tl = Offset(sw / 2, sw / 2)
                    drawArc(TerminalBorder, 0f, 360f, false, tl, Size(d, d), style = Stroke(sw))
                    if (status.isRunning) {
                        if (status.totalTasks > 0) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(Accent, AccentBlue, Accent)),
                                startAngle = -90f,
                                sweepAngle = 360f * animated,
                                useCenter = false,
                                topLeft = tl,
                                size = Size(d, d),
                                style = Stroke(sw, cap = StrokeCap.Round)
                            )
                        } else {
                            drawArc(Accent, spin, 70f, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (status.isRunning && status.totalTasks > 0) "%${(animated * 100).toInt()}" else if (status.isRunning) "…" else "Hazır",
                        style = NumHero,
                        color = TextPrimary
                    )
                    Text(
                        if (status.isRunning) "${status.completedTasks}/${status.totalTasks}" else
                            status.lastCompletedRunMs?.let { "Son: " + Formatters.formatRelativeAge(it) } ?: "Henüz taranmadı",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            val current = listOfNotNull(status.currentExchange?.displayName, status.currentSymbol, status.currentTimeframe?.code)
            Text(
                if (status.isRunning && current.isNotEmpty()) current.joinToString(" · ") else statusTr(status.statusMessage),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            if (status.isRunning) {
                GhostButton("Durdur", onClick = onStop, icon = Icons.Filled.Stop, color = ShortCrimsonRed, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryButton("Taramayı başlat", onClick = onRun, icon = Icons.Filled.PlayArrow, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun statusTr(msg: String): String = when {
    msg.equals("Scanner idle", ignoreCase = true) -> "Tarayıcı beklemede"
    msg.startsWith("No liquid markets", ignoreCase = true) -> "Likit coin bulunamadı (internet bağlantısını veya hacim filtresini kontrol edin)"
    msg.startsWith("Discovering", ignoreCase = true) -> "Likit coinler bulunuyor…"
    msg.startsWith("Scanning", ignoreCase = true) -> "Taranıyor…"
    else -> msg
}

@Suppress("unused")
private val keepGradient = ShortGradient
