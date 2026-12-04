package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.domain.model.ExchangeId
import com.example.domain.model.SignalDirection
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import com.example.ui.design.AppCard
import com.example.ui.design.ChipRow
import com.example.ui.design.ChoiceChip
import com.example.ui.design.EmptyState
import com.example.ui.design.GhostButton
import com.example.ui.design.Segmented
import com.example.ui.design.SignalCard
import com.example.ui.theme.Accent
import com.example.ui.theme.LongNeonGreen
import com.example.ui.theme.ShortCrimsonRed
import com.example.ui.theme.TerminalBorder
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
    onOpenSignal: (TradingSignal) -> Unit,
    onSyncFeed: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = filter.query,
                onValueChange = { q -> onUpdateFilter { it.copy(query = q) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Coin ara (BTC, SOL…)", color = TextMuted) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TextSecondary) },
                shape = RoundedCornerShape(50),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = TerminalBorder,
                    focusedContainerColor = TerminalNavySubtle,
                    unfocusedContainerColor = TerminalNavySubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = Accent
                )
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow {
                    ChoiceChip("Tümü", filter.direction == null, { onUpdateFilter { it.copy(direction = null) } })
                    ChoiceChip("Long", filter.direction == SignalDirection.LONG, { onUpdateFilter { it.copy(direction = SignalDirection.LONG) } }, color = LongNeonGreen)
                    ChoiceChip("Short", filter.direction == SignalDirection.SHORT, { onUpdateFilter { it.copy(direction = SignalDirection.SHORT) } }, color = ShortCrimsonRed)
                    ChoiceChip("★ Takip", filter.watchlistOnly, { onUpdateFilter { it.copy(watchlistOnly = !it.watchlistOnly) } })
                }
                ChipRow {
                    ChoiceChip("Her periyot", filter.timeframe == null, { onUpdateFilter { it.copy(timeframe = null) } })
                    Timeframe.entries.forEach { tf ->
                        ChoiceChip(tf.code, filter.timeframe == tf, { onUpdateFilter { it.copy(timeframe = if (it.timeframe == tf) null else tf) } })
                    }
                }
                ChipRow {
                    ChoiceChip("Her borsa", filter.exchange == null, { onUpdateFilter { it.copy(exchange = null) } })
                    ExchangeId.entries.forEach { ex ->
                        ChoiceChip(ex.displayName, filter.exchange == ex, { onUpdateFilter { it.copy(exchange = if (it.exchange == ex) null else ex) } })
                    }
                }
                ChipRow {
                    listOf(0, 70, 80, 85, 90).forEach { min ->
                        ChoiceChip(if (min == 0) "Her puan" else "$min+", filter.minScore == min, { onUpdateFilter { it.copy(minScore = min) } })
                    }
                }
                Segmented(
                    options = SignalSortMode.entries.toList(),
                    selected = filter.sortMode,
                    label = {
                        when (it) {
                            SignalSortMode.SCORE_DESC -> "Puan"
                            SignalSortMode.NEWEST -> "En yeni"
                            SignalSortMode.RR_DESC -> "Risk/Ödül"
                        }
                    },
                    onSelect = { mode -> onUpdateFilter { it.copy(sortMode = mode) } }
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "${signals.size} / $totalCount sinyal",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                GhostButton("Yenile", onClick = onSyncFeed, icon = Icons.Filled.CloudSync)
            }
        }
        if (signals.isEmpty()) {
            item {
                AppCard {
                    EmptyState(
                        icon = Icons.Filled.Bolt,
                        title = if (totalCount == 0) "Henüz sinyal yok" else "Filtreye uyan sinyal yok",
                        message = if (totalCount == 0) "Tarayıcı sekmesinden tarama başlatın veya GitHub tarayıcısından sinyalleri çekin."
                        else "Filtreleri gevşetmeyi deneyin."
                    )
                }
            }
        } else {
            items(signals, key = { it.id }) { s ->
                SignalCard(s, onClick = { onOpenSignal(s) }, modifier = Modifier.padding(0.dp))
            }
        }
    }
}
