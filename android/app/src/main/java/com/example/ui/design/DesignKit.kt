package com.example.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.ExchangeId
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.example.ui.theme.Accent
import com.example.ui.theme.AccentSoft
import com.example.ui.theme.BrandGradient
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.LongNeonGreenBg
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.ShortCrimsonRedBg
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberBg
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalCyanBg
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalNavyElevated
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

// ---------------------------------------------------------------------------------------------
// Typography helpers
// ---------------------------------------------------------------------------------------------

val NumHero = TextStyle(
    fontFamily = SpaceGroteskFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 30.sp,
    lineHeight = 34.sp,
    letterSpacing = (-0.6).sp,
    fontFeatureSettings = "tnum"
)
val NumLarge = TextStyle(
    fontFamily = SpaceGroteskFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 22.sp,
    lineHeight = 26.sp,
    letterSpacing = (-0.3).sp,
    fontFeatureSettings = "tnum"
)
val NumMedium = TextStyle(
    fontFamily = SpaceGroteskFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 15.sp,
    lineHeight = 19.sp,
    fontFeatureSettings = "tnum"
)

val CardShape = RoundedCornerShape(20.dp)
val PillShape = RoundedCornerShape(50)

// ---------------------------------------------------------------------------------------------
// Turkish labels
// ---------------------------------------------------------------------------------------------

fun SignalDirection.labelTr(): String = if (this == SignalDirection.LONG) "LONG · Alış" else "SHORT · Satış"

fun SignalStatus.labelTr(): String = when (this) {
    SignalStatus.ACTIVE -> "Aktif"
    SignalStatus.TP1_HIT -> "TP1 geldi"
    SignalStatus.TP2_HIT -> "TP2 geldi"
    SignalStatus.TP3_HIT -> "TP3 geldi"
    SignalStatus.STOP_LOSS_HIT -> "Stop oldu"
    SignalStatus.EXPIRED -> "Süresi doldu"
}

fun statusColor(status: SignalStatus): Color = when (status) {
    SignalStatus.ACTIVE -> TerminalCyan
    SignalStatus.TP1_HIT, SignalStatus.TP2_HIT, SignalStatus.TP3_HIT -> LongNeonGreen
    SignalStatus.STOP_LOSS_HIT -> ShortCrimsonRed
    SignalStatus.EXPIRED -> TextMuted
}

fun directionColor(direction: SignalDirection): Color =
    if (direction == SignalDirection.LONG) LongNeonGreen else ShortCrimsonRed

fun scoreColor(score: Int): Color = when {
    score >= 90 -> LongNeonGreen
    score >= 80 -> Accent
    score >= 70 -> TerminalAmber
    else -> TextMuted
}

fun strengthTr(score: Int): String = when {
    score >= 90 -> "Çok güçlü"
    score >= 80 -> "Güçlü"
    score >= 70 -> "Orta"
    else -> "Zayıf"
}

// ---------------------------------------------------------------------------------------------
// Containers
// ---------------------------------------------------------------------------------------------

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    background: Color = TerminalNavy,
    brush: Brush? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val base = modifier
        .fillMaxWidth()
        .clip(CardShape)
        .let { if (brush != null) it.background(brush) else it.background(background) }
        .border(1.dp, TerminalBorder, CardShape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(contentPadding)
    Column(modifier = base, content = content)
}

@Composable
fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
        action?.invoke()
    }
}

@Composable
fun Pill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    icon: ImageVector? = null
) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(if (filled) color else color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (filled) Color.White else color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (filled) Color.White else color,
            maxLines = 1
        )
    }
}

@Composable
fun DirectionPill(direction: SignalDirection, modifier: Modifier = Modifier) {
    Pill(
        text = if (direction == SignalDirection.LONG) "LONG" else "SHORT",
        color = directionColor(direction),
        modifier = modifier,
        icon = if (direction == SignalDirection.LONG) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown
    )
}

@Composable
fun StatusPill(status: SignalStatus, modifier: Modifier = Modifier) {
    Pill(text = status.labelTr(), color = statusColor(status), modifier = modifier)
}

/** Selectable chip used for filters. */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Accent
) {
    val bg by animateColorAsState(if (selected) color.copy(alpha = 0.20f) else TerminalNavySubtle, label = "chipBg")
    val border by animateColorAsState(if (selected) color else TerminalBorder, label = "chipBorder")
    Box(
        modifier = modifier
            .clip(PillShape)
            .background(bg)
            .border(1.dp, border, PillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** Segmented control (no experimental APIs). */
@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(PillShape)
            .background(TerminalNavySubtle)
            .border(1.dp, TerminalBorder, PillShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val isSel = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(PillShape)
                    .let { if (isSel) it.background(BrandGradient) else it }
                    .clickable { onSelect(option) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSel) Color.White else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Buttons
// ---------------------------------------------------------------------------------------------

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    brush: Brush = BrandGradient
) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .let { if (enabled) it.background(brush) else it.background(TerminalNavyElevated) }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), color = if (enabled) Color.White else TextMuted)
    }
}

@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: Color = TextPrimary,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(TerminalNavySubtle)
            .border(1.dp, TerminalBorder, PillShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (enabled) color else TextMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) color else TextMuted, maxLines = 1)
    }
}

@Composable
fun IconCircle(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    onClick: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.15f))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

// ---------------------------------------------------------------------------------------------
// Data display
// ---------------------------------------------------------------------------------------------

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = TextPrimary,
    hint: String? = null
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(TerminalNavySubtle)
            .border(1.dp, TerminalBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(value, style = NumLarge, color = valueColor, maxLines = 1)
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = TextMuted, maxLines = 1)
        }
    }
}

@Composable
fun KeyValueRow(label: String, value: String, valueColor: Color = TextPrimary, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, modifier = Modifier.weight(1f))
        Text(value, style = NumMedium, color = valueColor)
    }
}

/** Animated circular score ring. */
@Composable
fun ScoreRing(score: Int, modifier: Modifier = Modifier, size: Dp = 56.dp, stroke: Dp = 6.dp) {
    val progress by animateFloatAsState((score / 100f).coerceIn(0f, 1f), animationSpec = tween(700), label = "score")
    val color = scoreColor(score)
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val sw = stroke.toPx()
            val d = this.size.minDimension - sw
            val topLeft = Offset(sw / 2, sw / 2)
            drawArc(
                color = TerminalBorder,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = Size(d, d),
                style = Stroke(sw)
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = topLeft,
                size = Size(d, d),
                style = Stroke(sw, cap = StrokeCap.Round)
            )
        }
        Text(
            "$score",
            style = NumMedium.copy(fontSize = (size.value * 0.30f).sp),
            color = TextPrimary
        )
    }
}

/** Horizontal labelled progress bar (score components, win rates). */
@Composable
fun MeterBar(
    label: String,
    value: Float,
    max: Float,
    modifier: Modifier = Modifier,
    color: Color = Accent,
    valueText: String? = null
) {
    val fraction by animateFloatAsState(if (max <= 0f) 0f else (value / max).coerceIn(0f, 1f), tween(600), label = "meter")
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, modifier = Modifier.weight(1f))
            Text(valueText ?: "${value.toInt()}/${max.toInt()}", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(PillShape)
                .background(TerminalNavySubtle)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(8.dp)
                    .clip(PillShape)
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), color)))
            )
        }
    }
}

@Composable
fun InfoBanner(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TerminalCyan,
    icon: ImageVector = Icons.Filled.Info
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconCircle(icon, Accent, size = 64.dp)
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Form rows
// ---------------------------------------------------------------------------------------------

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = TerminalNavySubtle,
                uncheckedBorderColor = TerminalBorder
            )
        )
    }
}

@Composable
fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    subtitle: String? = null,
    onValueChangeFinished: (() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Box(
                modifier = Modifier
                    .clip(PillShape)
                    .background(AccentSoft)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(valueText, style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Accent,
                inactiveTrackColor = TerminalNavySubtle,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            )
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Signal card
// ---------------------------------------------------------------------------------------------

@Composable
fun SignalCard(signal: TradingSignal, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val dirColor = directionColor(signal.direction)
    AppCard(modifier = modifier, onClick = onClick, contentPadding = PaddingValues(0.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            // colour rail
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(132.dp)
                    .background(dirColor)
            )
            Column(modifier = Modifier.padding(14.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                signal.symbol.removeSuffix("/USDT"),
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary
                            )
                            Text("/USDT", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            Spacer(Modifier.width(8.dp))
                            DirectionPill(signal.direction)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "${signal.exchange.displayName} · ${signal.timeframe.code} · ${Formatters.formatRelativeAge(signal.createdAtMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    ScoreRing(signal.score, size = 48.dp, stroke = 5.dp)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    MiniPrice("Giriş", Formatters.formatPrice(signal.entryPrice), TextPrimary, Modifier.weight(1f))
                    MiniPrice("Stop", Formatters.formatPrice(signal.stopLoss), ShortCrimsonRed, Modifier.weight(1f))
                    MiniPrice("TP3", Formatters.formatPrice(signal.takeProfit3), LongNeonGreen, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(signal.status)
                    signal.realizedRMultiple?.let { r ->
                        Spacer(Modifier.width(6.dp))
                        Pill(Formatters.formatRMultiple(r), if (r >= 0) LongNeonGreen else ShortCrimsonRed)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(strengthTr(signal.score), style = MaterialTheme.typography.labelMedium, color = scoreColor(signal.score))
                }
            }
        }
    }
}

@Composable
private fun MiniPrice(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(TerminalNavySubtle)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = TextMuted)
        Text(value, style = NumMedium.copy(fontSize = 13.sp), color = color, maxLines = 1)
    }
}

/** Visual price ladder: TP3 ▸ TP2 ▸ TP1 ▸ Entry ▸ SL with distances. */
@Composable
fun PriceLadder(signal: TradingSignal, modifier: Modifier = Modifier) {
    val entry = signal.entryPrice
    fun pct(p: Double) = Formatters.formatPercent((p - entry) / entry * 100.0)
    val rows = listOf(
        Triple("TP3", signal.takeProfit3, LongNeonGreen),
        Triple("TP2", signal.takeProfit2, LongNeonGreen.copy(alpha = 0.85f)),
        Triple("TP1", signal.takeProfit1, LongNeonGreen.copy(alpha = 0.7f)),
        Triple("Giriş", signal.entryPrice, TextPrimary),
        Triple("Stop", signal.stopLoss, ShortCrimsonRed)
    ).let { if (signal.direction == SignalDirection.SHORT) it.reversed() else it }
    val reached = when (signal.status) {
        SignalStatus.TP1_HIT -> setOf("TP1")
        SignalStatus.TP2_HIT -> setOf("TP1", "TP2")
        SignalStatus.TP3_HIT -> setOf("TP1", "TP2", "TP3")
        SignalStatus.STOP_LOSS_HIT -> setOf("Stop")
        else -> emptySet()
    }
    Column(modifier = modifier.fillMaxWidth()) {
        rows.forEach { (label, price, color) ->
            val hit = label in reached
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (hit) color.copy(alpha = 0.16f) else TerminalNavySubtle)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.width(52.dp))
                Text(Formatters.formatPrice(price), style = NumMedium, color = color, modifier = Modifier.weight(1f))
                if (label != "Giriş") {
                    Text(pct(price), style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                }
                if (hit) {
                    Spacer(Modifier.width(8.dp))
                    Pill("✓", color, filled = true)
                }
            }
        }
    }
}

@Composable
fun ExchangeDot(name: String, ok: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(TerminalNavySubtle)
            .border(1.dp, TerminalBorder, PillShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (ok) LongNeonGreen else ShortCrimsonRed))
        Spacer(Modifier.width(6.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
    }
}

fun exchangeShort(id: ExchangeId): String = id.displayName

@Suppress("unused")
private val keepColors = listOf(LongNeonGreenBg, ShortCrimsonRedBg, TerminalAmberBg, TerminalCyanBg)
