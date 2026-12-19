package com.example.privateassistance.ui.home

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.privateassistance.data.Exchange
import com.example.privateassistance.system.SpeechEngine
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudBackground
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudDivider
import com.example.privateassistance.ui.hud.HudIcon
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.PulseDot
import com.example.privateassistance.ui.hud.Reveal
import com.example.privateassistance.ui.hud.SectionTitle
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Teal
import com.example.privateassistance.ui.theme.ZenoTheme
import com.example.privateassistance.ui.wakeword.wakeWordSummary
import com.example.privateassistance.wakeword.WakeWordState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    status: SystemStatus,
    hint: String?,
    recent: List<Exchange>,
    onTalk: () -> Unit,
    onGrantMic: () -> Unit,
    onSetAssistant: () -> Unit,
    onEnablePhoneControl: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPrivacy: () -> Unit,
    wakeWordEnabled: Boolean = false,
    wakeWord: WakeWordState = WakeWordState(),
    onOpenWakeWord: () -> Unit = {},
) {
    val ready = status.micGranted && status.isDefaultAssistant
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Reveal(delayMillis = 0) { Header() }
        Spacer(Modifier.height(12.dp))
        Reveal(delayMillis = 100, modifier = Modifier.fillMaxWidth()) {
            CoreSection(ready = ready, hint = hint, onTalk = onTalk)
        }
        Spacer(Modifier.height(20.dp))
        Reveal(delayMillis = 200) {
            SystemsPanel(
                status = status,
                onGrantMic = onGrantMic,
                onSetAssistant = onSetAssistant,
                onEnablePhoneControl = onEnablePhoneControl,
                wakeWord = wakeWordSummary(wakeWordEnabled, status.micGranted, wakeWord),
                wakeWordEnabled = wakeWordEnabled,
                onOpenWakeWord = onOpenWakeWord,
            )
        }
        Spacer(Modifier.height(14.dp))
        Reveal(delayMillis = 300) {
            RecentPanel(recent = recent, onOpenHistory = onOpenHistory)
        }
        Spacer(Modifier.height(14.dp))
        Reveal(delayMillis = 400, modifier = Modifier.fillMaxWidth()) {
            PrivacyStrip(status = status, onClick = onOpenPrivacy)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("ZENO", style = MaterialTheme.typography.displaySmall, color = Ice)
            Spacer(Modifier.height(2.dp))
            HudLabel("Private assistant · sys v1.0")
        }
        LiveClock()
    }
}

@Composable
private fun LiveClock() {
    val context = LocalContext.current
    var is24Hour by remember { mutableStateOf(DateFormat.is24HourFormat(context)) }
    val timeFormat = remember(is24Hour) {
        SimpleDateFormat(if (is24Hour) "HH:mm:ss" else "hh:mm:ss a", Locale.getDefault())
    }
    val dateFormat = remember { SimpleDateFormat("EEE dd MMM", Locale.getDefault()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            is24Hour = DateFormat.is24HourFormat(context)
            delay(1000 - now % 1000)
        }
    }
    Column(horizontalAlignment = Alignment.End) {
        Text(timeFormat.format(Date(now)), style = MaterialTheme.typography.labelLarge, color = Arc)
        HudLabel(dateFormat.format(Date(now)))
    }
}

@Composable
private fun CoreSection(ready: Boolean, hint: String?, onTalk: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ZenoCore(
            mode = CoreMode.Idle,
            modifier = Modifier
                .size(250.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onTalk,
                )
                .semantics { contentDescription = "Talk to Zeno" },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (ready) "TAP THE CORE TO TALK" else "COMPLETE SETUP TO ACTIVATE",
            style = MaterialTheme.typography.labelMedium,
            color = if (ready) Frost else Amber,
            textAlign = TextAlign.Center,
        )
        AnimatedVisibility(
            visible = hint != null,
            enter = fadeIn(tween(200)) + expandVertically(),
            exit = fadeOut(tween(200)) + shrinkVertically(),
        ) {
            Text(
                text = hint.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = Amber,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, start = 12.dp, end = 12.dp),
            )
        }
    }
}

@Composable
private fun SystemsPanel(
    status: SystemStatus,
    onGrantMic: () -> Unit,
    onSetAssistant: () -> Unit,
    onEnablePhoneControl: () -> Unit,
    wakeWord: Pair<String, Color>,
    wakeWordEnabled: Boolean,
    onOpenWakeWord: () -> Unit,
) {
    HudPanel(Modifier.fillMaxWidth()) {
        SectionTitle("System status")
        StatusRow(
            label = "Microphone",
            value = if (status.micGranted) "Granted" else "Permission required",
            color = if (status.micGranted) Teal else Amber,
            actionLabel = if (status.micGranted) null else "Grant",
            onAction = onGrantMic,
        )
        HudDivider()
        StatusRow(
            label = "Default assistant",
            value = if (status.isDefaultAssistant) "Active" else "Not set",
            color = if (status.isDefaultAssistant) Teal else Amber,
            actionLabel = if (status.isDefaultAssistant) null else "Set",
            onAction = onSetAssistant,
        )
        HudDivider()
        StatusRow(
            label = "Speech engine",
            value = when (status.speechEngine) {
                SpeechEngine.OnDevice -> "On-device available"
                SpeechEngine.Cloud -> "System recognizer (may use cloud)"
                SpeechEngine.Unavailable -> "Unavailable"
            },
            color = when (status.speechEngine) {
                SpeechEngine.OnDevice -> Teal
                SpeechEngine.Cloud -> Amber
                SpeechEngine.Unavailable -> Alert
            },
        )
        HudDivider()
        StatusRow(
            label = "Phone control",
            value = if (status.phoneControlEnabled) "Active · any app by voice" else "Off · enable in Accessibility",
            color = if (status.phoneControlEnabled) Teal else Amber,
            actionLabel = if (status.phoneControlEnabled) null else "Enable",
            onAction = onEnablePhoneControl,
        )
        HudDivider()
        StatusRow(
            label = "Wake word · \"Hey Zeno\"",
            value = wakeWord.first,
            color = wakeWord.second,
            actionLabel = if (wakeWordEnabled) "Open" else "Set up",
            onAction = onOpenWakeWord,
        )
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    color: Color,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulseDot(color = color, pulsing = actionLabel != null)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = Ice)
            Text(value.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
        }
        if (actionLabel != null) {
            Spacer(Modifier.width(12.dp))
            HudButton(text = actionLabel, onClick = onAction, accent = color, compact = true)
        }
    }
}

@Composable
private fun RecentPanel(recent: List<Exchange>, onOpenHistory: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = remember { DateFormat.getTimeFormat(context) }
    HudPanel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Recent", Modifier.weight(1f))
            if (recent.isNotEmpty()) {
                Row(
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = "View all history", onClick = onOpenHistory)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HudLabel("View all", color = Arc)
                    HudIcon(HudIconKind.Forward, Arc, size = 14.dp)
                }
            }
        }
        if (recent.isEmpty()) {
            Text(
                "No conversations yet. Tap the core to start one.",
                style = MaterialTheme.typography.bodyMedium,
                color = Frost,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            recent.take(3).forEachIndexed { index, item ->
                if (index > 0) HudDivider()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenHistory)
                        .padding(vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            item.query,
                            style = MaterialTheme.typography.titleMedium,
                            color = Ice,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        HudLabel(timeFormat.format(Date(item.timestamp)))
                    }
                    Text(
                        item.reply,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Arc.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacyStrip(status: SystemStatus, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Open privacy dashboard", onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        HudIcon(HudIconKind.Shield, Teal, size = 16.dp)
        Spacer(Modifier.width(8.dp))
        HudLabel(
            if (status.hasInternetPermission) "Privacy dashboard" else "No internet access · privacy dashboard",
            color = Teal.copy(alpha = 0.85f),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF02060A, heightDp = 1100)
@Composable
private fun HomeScreenPreview() {
    ZenoTheme {
        HudBackground {
            HomeScreen(
                status = SystemStatus(micGranted = true, speechEngine = SpeechEngine.OnDevice),
                hint = null,
                recent = listOf(Exchange(1, 0, "What time is it", "It's 9:30 AM.", true)),
                onTalk = {},
                onGrantMic = {},
                onSetAssistant = {},
                onEnablePhoneControl = {},
                onOpenHistory = {},
                onOpenPrivacy = {},
            )
        }
    }
}
