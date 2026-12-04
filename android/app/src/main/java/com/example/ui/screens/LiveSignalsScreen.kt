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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.ExchangeId
import com.example.domain.model.SignalDirection
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.ui.components.EmptyTerminalState
import com.example.ui.components.TerminalPanel
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.MonoLabelSmall
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalBorder
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalCyanBg
import com.example.ui.theme.TerminalNavy
import com.example.ui.theme.TerminalNavySubtle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.SignalFilterState
import com.example.ui.viewmodel.SignalSortMode

@Composable
fun LiveSignalsScreen(
    signals: List<TradingSignal>,
    totalCount: Int,
    filter: SignalFilterState,
    onUpdateFilter: ((SignalFilterState) -> SignalFilterState) -> Unit,
    onOpenSignal: (TradingSignal) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(AppStrings.tr("live_signals_screen")),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = filter.query,
                onValueChange = { q -> onUpdateFilter { it.copy(query = q) } },
                placeholder = { Text(AppStrings.tr("Filter pair or exchange (e.g. BTC, SOL, OKX)"), color = TextMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = AppStrings.tr("Search signals"), tint = TextSecondary) },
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
                    .testTag(AppStrings.tr("signal_search_input"))
            )
        }

        // Direction + Watchlist + Sort Chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TerminalFilterChip(
                    selected = filter.direction == null,
                    label = AppStrings.tr("ALL ($totalCount)"),
                    onClick = { onUpdateFilter { it.copy(direction = null) } }
                )
                TerminalFilterChip(
                    selected = filter.direction == SignalDirection.LONG,
                    label = AppStrings.tr("LONG"),
                    accentColor = LongNeonGreen,
                    onClick = {
                        onUpdateFilter {
                            it.copy(direction = if (it.direction == SignalDirection.LONG) null else SignalDirection.LONG)
                        }
                    }
                )
                TerminalFilterChip(
                    selected = filter.direction == SignalDirection.SHORT,
                    label = AppStrings.tr("SHORT"),
                    accentColor = ShortCrimsonRed,
                    onClick = {
                        onUpdateFilter {
                            it.copy(direction = if (it.direction == SignalDirection.SHORT) null else SignalDirection.SHORT)
                        }
                    }
                )
                TerminalFilterChip(
                    selected = filter.watchlistOnly,
                    label = AppStrings.tr("Watchlist"),
                    onClick = { onUpdateFilter { it.copy(watchlistOnly = !it.watchlistOnly) } }
                )
                SignalSortMode.entries.forEach { sort ->
                    TerminalFilterChip(
                        selected = filter.sortMode == sort,
                        label = AppStrings.tr("Sort: ${AppStrings.tr(sort.label)}"),
                        onClick = { onUpdateFilter { it.copy(sortMode = sort) } }
                    )
                }
            }
        }

        // Timeframe & Exchange Filter Rows
        item {
            TerminalPanel(padding = 12.dp) {
                Text(AppStrings.tr("TIMEFRAME"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TerminalFilterChip(
                        selected = filter.timeframe == null,
                        label = AppStrings.tr("All TFs"),
                        onClick = { onUpdateFilter { it.copy(timeframe = null) } }
                    )
                    Timeframe.entries.forEach { tf ->
                        TerminalFilterChip(
                            selected = filter.timeframe == tf,
                            label = tf.code,
                            onClick = {
                                onUpdateFilter {
                                    it.copy(timeframe = if (it.timeframe == tf) null else tf)
                                }
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(AppStrings.tr("EXCHANGE"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TerminalFilterChip(
                        selected = filter.exchange == null,
                        label = AppStrings.tr("All 6"),
                        onClick = { onUpdateFilter { it.copy(exchange = null) } }
                    )
                    ExchangeId.entries.forEach { ex ->
                        TerminalFilterChip(
                            selected = filter.exchange == ex,
                            label = ex.displayName,
                            onClick = {
                                onUpdateFilter {
                                    it.copy(exchange = if (it.exchange == ex) null else ex)
                                }
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(AppStrings.tr("MIN SCORE FILTER"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Text(AppStrings.tr("${filter.minScore}/100"), style = MonoLabelSmall, color = TerminalCyan)
                }
                Slider(
                    value = filter.minScore.toFloat(),
                    onValueChange = { v -> onUpdateFilter { it.copy(minScore = v.toInt()) } },
                    valueRange = 70f..95f,
                    steps = 24,
                    colors = SliderDefaults.colors(
                        thumbColor = TerminalCyan,
                        activeTrackColor = TerminalCyan,
                        inactiveTrackColor = TerminalBorder
                    )
                )
            }
        }

        if (signals.isEmpty()) {
            item {
                EmptyTerminalState(
                    icon = Icons.Default.FilterList,
                    title = AppStrings.tr("No Matching Signals"),
                    description = if (totalCount == 0) {
                        AppStrings.tr("No signals have been recorded yet. Launch the Market Scanner to discover setups meeting the >= 80/100 score threshold.")
                    } else {
                        AppStrings.tr("Adjust your direction, exchange, timeframe, or score filters to view the $totalCount recorded signal(s).")
                    }
                )
            }
        } else {
            items(signals, key = { it.id }) { signal ->
                SignalCompactCard(signal = signal, onClick = { onOpenSignal(signal) })
            }
        }
    }
}

@Composable
private fun TerminalFilterChip(
    selected: Boolean,
    label: String,
    accentColor: androidx.compose.ui.graphics.Color = TerminalCyan,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MonoLabelSmall) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = TerminalNavy,
            labelColor = TextSecondary,
            selectedContainerColor = accentColor.copy(alpha = 0.16f),
            selectedLabelColor = accentColor
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = TerminalBorder,
            selectedBorderColor = accentColor.copy(alpha = 0.6f)
        )
    )
}
