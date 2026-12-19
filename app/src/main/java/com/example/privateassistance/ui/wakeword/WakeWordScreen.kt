package com.example.privateassistance.ui.wakeword

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.privateassistance.data.WAKE_THRESHOLD_BALANCED
import com.example.privateassistance.data.WAKE_THRESHOLD_RELAXED
import com.example.privateassistance.data.WAKE_THRESHOLD_STRICT
import com.example.privateassistance.data.ZenoSettings
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudDivider
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.NavRow
import com.example.privateassistance.ui.hud.OptionList
import com.example.privateassistance.ui.hud.PulseDot
import com.example.privateassistance.ui.hud.RowText
import com.example.privateassistance.ui.hud.ScreenHeader
import com.example.privateassistance.ui.hud.SectionTitle
import com.example.privateassistance.ui.hud.SwitchRow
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
import com.example.privateassistance.wakeword.WakeStatus
import com.example.privateassistance.wakeword.WakeWord
import com.example.privateassistance.wakeword.WakeWordState
import kotlinx.coroutines.delay
import java.util.Locale

private val SENSITIVITY = listOf(
    WAKE_THRESHOLD_RELAXED to "Relaxed · recommended · wakes easily for any voice",
    WAKE_THRESHOLD_BALANCED to "Balanced · fewer false wakes",
    WAKE_THRESHOLD_STRICT to "Strict · fewest false wakes, may miss some",
)

private const val FLASH_MS = 1400L

/** One-line status for "Hey Zeno", shared with the home screen. */
fun wakeWordSummary(enabled: Boolean, micGranted: Boolean, state: WakeWordState): Pair<String, Color> = when {
    !enabled -> "Off" to Mist
    !micGranted -> "Needs the microphone" to Amber
    state.problem != null && state.status != WakeStatus.Listening -> state.problem to Amber
    else -> when (state.status) {
        WakeStatus.Listening -> "Listening · on this phone" to Teal
        WakeStatus.Starting -> "Starting" to Arc
        WakeStatus.PausedForZeno -> "Paused while Zeno is open" to Arc
        WakeStatus.MicBusy -> "Paused · another app is using the mic" to Amber
        WakeStatus.Failed -> "Stopped" to Alert
        WakeStatus.Off -> "Not running · open Zeno to resume" to Amber
    }
}

@Composable
fun WakeWordScreen(
    settings: ZenoSettings,
    status: SystemStatus,
    state: WakeWordState,
    onToggle: (Boolean) -> Unit,
    onUpdate: ((ZenoSettings) -> ZenoSettings) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onOpenAssistantSettings: () -> Unit,
    onBack: () -> Unit,
) {
    TestModeWhileVisible()
    val flashing = rememberDetectionFlash(state.detections)

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader(
            title = "Wake word",
            subtitle = "Say \"Hey Zeno\" to wake Zeno",
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
        )

        LivePanel(settings, status, state, flashing)

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Hey Zeno")
            SwitchRow(
                title = "Listen for \"Hey Zeno\"",
                subtitle = if (settings.wakeWordEnabled) {
                    "Always on · shows a small notification while listening"
                } else {
                    "Off · tap to start listening"
                },
                checked = settings.wakeWordEnabled,
                onCheckedChange = onToggle,
            )
            if (!status.isDefaultAssistant) {
                HudDivider()
                RowText(title = "Zeno isn't your default assistant", subtitle = "\"Hey Zeno\" can only open Zeno once it is")
                Spacer(Modifier.height(10.dp))
                HudButton("Set default assistant", onClick = onOpenAssistantSettings, accent = Amber, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
            }
            HudDivider()
            Spacer(Modifier.height(10.dp))
            HudLabel("Sensitivity")
            OptionList(
                options = SENSITIVITY,
                selected = settings.wakeWordThreshold,
                onSelect = { v -> onUpdate { it.copy(wakeWordThreshold = v) } },
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Keep it running")
            RowText(
                title = "Battery optimisation",
                subtitle = if (status.batteryUnrestricted) {
                    "Unrestricted · Android won't pause Zeno to save battery"
                } else {
                    "Restricted · Android may stop \"Hey Zeno\" when the screen is off"
                },
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (!status.batteryUnrestricted) {
                Spacer(Modifier.height(10.dp))
                HudButton("Allow unrestricted battery", onClick = onRequestBatteryExemption, accent = Amber, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
            }
            HudDivider()
            NavRow(
                title = "If Zeno still gets stopped",
                subtitle = "App info → App battery usage → Unrestricted",
                onClick = onOpenAppDetails,
            )
            HudDivider()
            RowText(
                title = "Notifications",
                subtitle = if (status.notificationsGranted) {
                    "Allowed · you'll see when Zeno is listening, and a reminder if Android stops it"
                } else {
                    "Off · you won't see the listening notice or the tap-to-resume reminder"
                },
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (!status.notificationsGranted) {
                HudButton("Open app info", onClick = onOpenAppDetails, accent = Amber, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
            }
            HudDivider()
            RowText(
                title = "After the phone restarts",
                subtitle = "Zeno tries to start listening again by itself. If Android blocks that, a reminder appears · tap it, or open Zeno, and listening resumes.",
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("About")
            RowText(
                title = "Current model",
                subtitle = "General openWakeWord model that responds to anyone saying \"Hey Zeno\". If it misses your voice or wakes too easily, adjust sensitivity above.",
                modifier = Modifier.padding(vertical = 6.dp),
            )
            HudDivider()
            RowText(
                title = "Private by design",
                subtitle = "Sound is checked 80 ms at a time, in memory, on this phone. Nothing is recorded, saved or sent.",
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun LivePanel(settings: ZenoSettings, status: SystemStatus, state: WakeWordState, flashing: Boolean) {
    val (summary, color) = wakeWordSummary(settings.wakeWordEnabled, status.micGranted, state)
    val listening = settings.wakeWordEnabled && (state.status == WakeStatus.Listening || state.status == WakeStatus.MicBusy)
    val meter by WakeWord.meter.collectAsStateWithLifecycle()
    val score = if (listening) meter.score else 0f
    HudPanel(Modifier.fillMaxWidth(), accent = if (flashing) Teal else Arc) {
        SectionTitle("Live")
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ZenoCore(
                mode = when {
                    flashing -> CoreMode.Speaking
                    listening -> CoreMode.Listening
                    state.status == WakeStatus.Failed -> CoreMode.Error
                    else -> CoreMode.Idle
                },
                level = meter.level,
                modifier = Modifier.size(170.dp),
            )
            if (flashing) {
                Text("HEARD YOU", style = MaterialTheme.typography.labelLarge, color = Teal)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            PulseDot(color, pulsing = listening)
            Spacer(Modifier.width(8.dp))
            Text(summary.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
        }
        Spacer(Modifier.height(14.dp))
        Meter(
            label = "Hey Zeno score",
            value = score,
            marker = settings.wakeWordThreshold,
            fill = if (flashing || score >= settings.wakeWordThreshold) Teal else Arc,
            reading = String.format(Locale.US, "%.2f", score),
        )
        Spacer(Modifier.height(10.dp))
        Meter(label = "Microphone", value = if (listening) meter.level else 0f, marker = null, fill = Frost, reading = null)
        Spacer(Modifier.height(12.dp))
        HudLabel(
            "Wakes at ${String.format(Locale.US, "%.2f", settings.wakeWordThreshold)} · heard ${state.detections}× · " +
                "test mode: detections flash here instead of opening Zeno",
        )
    }
}

@Composable
private fun Meter(label: String, value: Float, marker: Float?, fill: Color, reading: String?) {
    val shown by animateFloatAsState(
        targetValue = value.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "meter",
    )
    val fillColor by animateColorAsState(fill, tween(160), label = "meterColor")
    Column(Modifier.semantics { contentDescription = "$label ${(value * 100).toInt()} percent" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudLabel(label, Modifier.weight(1f))
            if (reading != null) Text(reading, style = MaterialTheme.typography.labelLarge, color = fillColor)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(12.dp),
        ) {
            val radius = CornerRadius(2.dp.toPx())
            drawRoundRect(Panel, cornerRadius = radius)
            drawRoundRect(Line, cornerRadius = radius, style = Stroke(1.dp.toPx()))
            if (shown > 0f) {
                drawRoundRect(fillColor.copy(alpha = 0.85f), size = Size(size.width * shown, size.height), cornerRadius = radius)
            }
            if (marker != null) {
                val x = size.width * marker
                drawLine(Ice, Offset(x, -3.dp.toPx()), Offset(x, size.height + 3.dp.toPx()), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

/** True for a moment after each new detection, with a haptic tick. */
@Composable
private fun rememberDetectionFlash(detections: Int): Boolean {
    val haptics = LocalHapticFeedback.current
    var seen by remember { mutableIntStateOf(detections) }
    var flashing by remember { mutableStateOf(false) }
    LaunchedEffect(detections) {
        if (detections > seen) {
            seen = detections
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            flashing = true
            delay(FLASH_MS)
            flashing = false
        }
    }
    return flashing
}

/** While this screen is actually on screen, detections only flash here; leaving it restores normal wake-ups. */
@Composable
private fun TestModeWhileVisible() {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> WakeWord.testing = true
                Lifecycle.Event.ON_PAUSE -> WakeWord.testing = false
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            WakeWord.testing = false
        }
    }
}
