package com.example.ui.components

import com.example.localization.AppStrings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.ConnectionState
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.LongNeonGreenBg
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.ShortCrimsonRedBg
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

@Composable
fun TerminalPanel(
    modifier: Modifier = Modifier,
    backgroundColor: Color = TerminalNavy,
    borderColor: Color = TerminalBorder,
    padding: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(10.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(padding),
            content = content
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelLarge.copy(
                    letterSpacing = 1.1.sp,
                    color = TextSecondary
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun DirectionBadge(direction: SignalDirection, modifier: Modifier = Modifier) {
    val isLong = direction == SignalDirection.LONG
    val accent = if (isLong) LongNeonGreen else ShortCrimsonRed
    val bg = if (isLong) LongNeonGreenBg else ShortCrimsonRedBg
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (isLong) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
            contentDescription = direction.name,
            tint = accent,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = direction.name,
            style = MonoLabelSmall.copy(fontWeight = FontWeight.Bold),
            color = accent
        )
    }
}

@Composable
fun ScoreBadge(score: Int, modifier: Modifier = Modifier) {
    val (accent, bg) = when {
        score >= 90 -> LongNeonGreen to LongNeonGreenBg
        score >= 80 -> TerminalCyan to TerminalCyanBg
        score >= 70 -> TerminalAmber to TerminalAmberBg
        else -> TextSecondary to TerminalNavyElevated
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = AppStrings.tr("$score/100"),
            style = MonoLabelSmall.copy(fontWeight = FontWeight.Bold),
            color = accent
        )
    }
}

@Composable
fun ScoreGaugeRing(
    score: Int,
    size: Dp = 74.dp,
    modifier: Modifier = Modifier
) {
    val color = when {
        score >= 90 -> LongNeonGreen
        score >= 80 -> TerminalCyan
        score >= 70 -> TerminalAmber
        else -> ShortCrimsonRed
    }
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = TerminalBorder,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = (score.coerceIn(0, 100) / 100f) * 360f,
                useCenter = false,
                style = stroke
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = AppStrings.tr("$score"),
                style = MonoPriceMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary
            )
            Text(
                text = AppStrings.tr("/100"),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}

@Composable
fun StatusPill(status: SignalStatus, modifier: Modifier = Modifier) {
    val (color, bg) = when (status) {
        SignalStatus.ACTIVE -> TerminalCyan to TerminalCyanBg
        SignalStatus.TP1_HIT, SignalStatus.TP2_HIT, SignalStatus.TP3_HIT -> LongNeonGreen to LongNeonGreenBg
        SignalStatus.STOP_LOSS_HIT -> ShortCrimsonRed to ShortCrimsonRedBg
        SignalStatus.EXPIRED -> TerminalAmber to TerminalAmberBg
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = status.label.uppercase(),
            style = MonoLabelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = color
        )
    }
}

@Composable
fun ConnectionDot(state: ConnectionState) {
    val color = when (state) {
        ConnectionState.CONNECTED -> LongNeonGreen
        ConnectionState.DEGRADED -> TerminalAmber
        ConnectionState.OFFLINE -> ShortCrimsonRed
        ConnectionState.CHECKING -> TerminalCyan
    }
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun TerminalTag(
    text: String,
    accent: Color = TextSecondary,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(TerminalNavySubtle)
            .border(1.dp, TerminalBorder, RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MonoLabelSmall,
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
fun KpiTile(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
    sublabel: String? = null,
    modifier: Modifier = Modifier
) {
    TerminalPanel(
        modifier = modifier,
        backgroundColor = TerminalNavy,
        padding = 12.dp
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = value,
            style = MonoPriceMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!sublabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = sublabel,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun EmptyTerminalState(
    icon: ImageVector,
    title: String,
    description: String,
    action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    TerminalPanel(
        modifier = modifier.fillMaxWidth(),
        backgroundColor = TerminalNavySubtle,
        padding = 24.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = TextMuted,
                modifier = Modifier.size(34.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            if (action != null) {
                Spacer(modifier = Modifier.height(14.dp))
                action()
            }
        }
    }
}

@Composable
fun NoticeBanner(
    text: String,
    isError: Boolean = false,
    modifier: Modifier = Modifier
) {
    val accent = if (isError) ShortCrimsonRed else TerminalAmber
    val bg = if (isError) ShortCrimsonRedBg else TerminalAmberBg
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.Info,
            contentDescription = if (isError) AppStrings.tr("Error") else AppStrings.tr("Notice"),
            tint = accent,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary
        )
    }
}
