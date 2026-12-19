package com.example.privateassistance.ui.history

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.privateassistance.data.Exchange
import com.example.privateassistance.ui.exchangesLabel
import com.example.privateassistance.ui.hud.ConfirmDialog
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudChip
import com.example.privateassistance.ui.hud.HudIconButton
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.HudShape
import com.example.privateassistance.ui.hud.ScreenHeader
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Line
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Panel
import com.example.privateassistance.ui.theme.Teal
import java.util.Calendar
import java.util.Date

private sealed interface HistoryRow {
    data class Day(val label: String) : HistoryRow
    data class Item(val exchange: Exchange) : HistoryRow
}

@Composable
fun HistoryScreen(
    items: List<Exchange>,
    recordingEnabled: Boolean,
    onDelete: (Long) -> Unit,
    onClearAll: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    val rows = remember(items) { groupByDay(items) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        ScreenHeader(
            title = "History",
            subtitle = if (items.isEmpty()) "Stored only on this phone" else "${exchangesLabel(items.size)} · on this phone",
            modifier = Modifier.padding(top = 8.dp),
        ) {
            if (items.isNotEmpty()) {
                HudIconButton(
                    HudIconKind.Trash,
                    contentDescription = "Delete all history",
                    onClick = { confirmClear = true },
                    tint = Alert,
                )
            }
        }

        AnimatedVisibility(
            visible = !recordingEnabled,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            HudPanel(Modifier.fillMaxWidth().padding(bottom = 12.dp), accent = Amber) {
                Text("Recording is off", style = MaterialTheme.typography.titleMedium, color = Ice)
                Text(
                    "New conversations won't be saved.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Frost,
                )
                Spacer(Modifier.height(10.dp))
                HudButton("Open settings", onClick = onOpenSettings, accent = Amber, compact = true)
            }
        }

        if (items.isEmpty()) {
            EmptyState(Modifier.weight(1f))
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    rows,
                    key = { row ->
                        when (row) {
                            is HistoryRow.Day -> "day-${row.label}"
                            is HistoryRow.Item -> row.exchange.id
                        }
                    },
                    contentType = { it::class },
                ) { row ->
                    when (row) {
                        is HistoryRow.Day -> HudLabel(
                            row.label,
                            Modifier
                                .animateItem()
                                .padding(top = 10.dp, bottom = 2.dp),
                            color = Arc.copy(alpha = 0.75f),
                        )
                        is HistoryRow.Item -> ExchangeCard(
                            exchange = row.exchange,
                            onDelete = { onDelete(row.exchange.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Delete history",
            message = "${exchangesLabel(items.size).replaceFirstChar { it.uppercase() }} will be permanently erased from this phone.",
            confirmLabel = "Delete all",
            destructive = true,
            onConfirm = {
                confirmClear = false
                onClearAll()
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun ExchangeCard(exchange: Exchange, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val time = remember(exchange.timestamp) { DateFormat.getTimeFormat(context).format(Date(exchange.timestamp)) }
    var expanded by rememberSaveable(exchange.id) { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .clip(HudShape)
            .background(Panel.copy(alpha = 0.85f))
            .border(1.dp, if (expanded) Arc.copy(alpha = 0.5f) else Line.copy(alpha = 0.7f), HudShape)
            .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand") {
                expanded = !expanded
            }
            .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudLabel(time, Modifier.weight(1f))
            HudChip(
                text = if (exchange.onDevice) "On-device" else "System STT",
                color = if (exchange.onDevice) Teal else Amber,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            exchange.query,
            style = MaterialTheme.typography.bodyLarge,
            color = Ice,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            exchange.reply,
            style = MaterialTheme.typography.bodyMedium,
            color = Arc.copy(alpha = 0.9f),
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                HudButton("Delete", onClick = onDelete, accent = Alert, compact = true)
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZenoCore(mode = CoreMode.Idle, modifier = Modifier.size(140.dp))
        Spacer(Modifier.height(16.dp))
        Text("NO RECORDS", style = MaterialTheme.typography.labelLarge, color = Frost)
        Spacer(Modifier.height(6.dp))
        Text(
            "Conversations with Zeno will appear here.",
            style = MaterialTheme.typography.bodyMedium,
            color = Mist,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.width(1.dp).height(48.dp))
    }
}

private fun groupByDay(items: List<Exchange>): List<HistoryRow> {
    val rows = mutableListOf<HistoryRow>()
    var lastKey = -1
    val cal = Calendar.getInstance()
    for (item in items) {
        cal.timeInMillis = item.timestamp
        val key = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        if (key != lastKey) {
            rows += HistoryRow.Day(dayLabel(item.timestamp))
            lastKey = key
        }
        rows += HistoryRow.Item(item)
    }
    return rows
}

private fun dayLabel(timestamp: Long): String = when {
    DateUtils.isToday(timestamp) -> "Today"
    DateUtils.isToday(timestamp + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
    else -> java.text.SimpleDateFormat("EEEE, d MMM yyyy", java.util.Locale.getDefault()).format(Date(timestamp))
}
