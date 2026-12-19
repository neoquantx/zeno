package com.example.privateassistance.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.privateassistance.system.SpeechEngine
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudChip
import com.example.privateassistance.ui.hud.HudIcon
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Line
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Teal
import kotlinx.coroutines.delay

private enum class Step { Welcome, Microphone, Assistant, Calls, PhoneControl, Background, Ready }

private const val RESTRICTED_SETTINGS_NOTE =
    "Greyed out or \"Restricted setting\"? Android 14 blocks this for apps installed outside the Play Store. " +
        "Open App info, tap ⋮ in the top corner, choose \"Allow restricted settings\", then come back and turn on Zeno phone control."

/** Same core size on every step keeps the core anchored while steps change. */
private val STEP_CORE_SIZE = 210.dp

@Composable
private fun stepTitleStyle() = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 3.sp)

@Composable
fun OnboardingScreen(
    status: SystemStatus,
    onGrantMic: () -> Unit,
    onSetAssistant: () -> Unit,
    onAllowCalls: () -> Unit,
    onAllowBattery: () -> Unit,
    onEnablePhoneControl: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onFinish: () -> Unit,
) {
    val callsReady = status.contactsGranted && status.callGranted
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = Step.entries
    val step = steps[index]
    val next: () -> Unit = {
        if (index < steps.lastIndex) index += 1 else onFinish()
    }

    BackHandler(enabled = index > 0) { index-- }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        ProgressHeader(index = index, total = steps.size)
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                // Outgoing step is gone before the incoming one appears, so titles never overlap.
                val forward = targetState > initialState
                val enter = slideInHorizontally(tween(380, delayMillis = 120, easing = FastOutSlowInEasing)) {
                    if (forward) it / 6 else -it / 6
                } + fadeIn(tween(280, delayMillis = 140))
                val exit = slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) {
                    if (forward) -it / 10 else it / 10
                } + fadeOut(tween(130))
                enter togetherWith exit
            },
            label = "onboardingStep",
            modifier = Modifier.weight(1f),
        ) { target ->
            Box(Modifier.fillMaxSize().padding(top = 28.dp), contentAlignment = Alignment.TopCenter) {
                when (steps[target]) {
                    Step.Welcome -> WelcomeStep(status)
                    Step.Microphone -> PermissionStep(
                        mode = CoreMode.Listening,
                        title = "Microphone",
                        body = "Zeno needs the microphone to hear you. It only listens while the assistant overlay is open.",
                        done = status.micGranted,
                        doneLabel = "Access granted",
                    )
                    Step.Assistant -> PermissionStep(
                        mode = CoreMode.Thinking,
                        title = "Default assistant",
                        body = "Make Zeno your digital assistant so you can summon it from anywhere with your phone's assistant gesture.",
                        done = status.isDefaultAssistant,
                        doneLabel = "Zeno is your assistant",
                    )
                    Step.Calls -> PermissionStep(
                        mode = CoreMode.Listening,
                        title = "Calls & contacts",
                        body = "Say \"call Mom\" and Zeno finds her in your contacts, confirms the exact number the first time, then remembers. Contacts are read on this phone only.",
                        done = callsReady,
                        doneLabel = "Calls enabled",
                        optional = true,
                    )
                    Step.PhoneControl -> PermissionStep(
                        mode = CoreMode.Thinking,
                        title = "Phone control",
                        body = "Turn on \"Zeno phone control\" in Accessibility so Zeno can tap, type, scroll and go back in any app when you ask. " +
                            "It only looks at the screen when you give a command, keeps nothing, and always asks before sending, paying or deleting.",
                        done = status.phoneControlEnabled,
                        doneLabel = "Phone control on",
                        optional = true,
                        note = RESTRICTED_SETTINGS_NOTE.takeIf { !status.phoneControlEnabled },
                    )
                    Step.Background -> PermissionStep(
                        mode = CoreMode.Idle,
                        title = "Stay ready",
                        body = "Android and OEM battery savers (such as Funtouch OS) can stop apps in the background. Allow unrestricted battery so \"Hey Zeno\" can stay ready.",
                        done = status.batteryUnrestricted,
                        doneLabel = "Battery unrestricted",
                        optional = true,
                    )
                    Step.Ready -> ReadyStep(status)
                }
            }
        }

        Actions(
            step = step,
            status = status,
            onPrimary = {
                when (step) {
                    Step.Welcome, Step.Ready -> next()
                    Step.Microphone -> if (status.micGranted) next() else onGrantMic()
                    Step.Assistant -> if (status.isDefaultAssistant) next() else onSetAssistant()
                    Step.Calls -> if (callsReady) next() else onAllowCalls()
                    Step.PhoneControl -> if (status.phoneControlEnabled) next() else onEnablePhoneControl()
                    Step.Background -> if (status.batteryUnrestricted) next() else onAllowBattery()
                }
            },
            onSkip = next,
            onSecondary = onOpenAppDetails.takeIf { step == Step.PhoneControl && !status.phoneControlEnabled },
        )
    }
}

@Composable
private fun ProgressHeader(index: Int, total: Int) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudLabel("Zeno setup", Modifier.weight(1f), color = Arc.copy(alpha = 0.8f))
            HudLabel(String.format(java.util.Locale.US, "Step %02d / %02d", index + 1, total))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(total) { i ->
                val color by animateColorAsState(
                    targetValue = when {
                        i < index -> Teal
                        i == index -> Arc
                        else -> Line
                    },
                    animationSpec = tween(350),
                    label = "segment",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(3.dp)
                        .background(color),
                )
            }
        }
    }
}

@Composable
private fun WelcomeStep(status: SystemStatus) {
    val lines = remember(status.speechEngine) {
        listOf(
            "core reactor" to "online",
            "speech engine" to when (status.speechEngine) {
                SpeechEngine.OnDevice -> "on-device"
                SpeechEngine.Cloud -> "system"
                SpeechEngine.Unavailable -> "missing"
            },
            "secure channel" to "sealed",
            "network" to if (status.hasInternetPermission) "enabled" else "none",
        )
    }
    var shown by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        delay(500)
        while (shown < lines.size) {
            delay(380)
            shown++
        }
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZenoCore(mode = CoreMode.Idle, modifier = Modifier.size(STEP_CORE_SIZE))
        Spacer(Modifier.height(20.dp))
        Text("ZENO", style = MaterialTheme.typography.displaySmall, color = Ice)
        Spacer(Modifier.height(6.dp))
        Text(
            "Your private voice assistant.",
            style = MaterialTheme.typography.bodyLarge,
            color = Frost,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        HudPanel(Modifier.fillMaxWidth()) {
            lines.forEachIndexed { i, (name, value) ->
                val visible = i < shown
                val color by animateColorAsState(if (visible) Teal else Color.Transparent, tween(250), label = "boot")
                val labelColor by animateColorAsState(if (visible) Frost else Color.Transparent, tween(250), label = "bootLabel")
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text("> $name".uppercase(), style = MaterialTheme.typography.labelMedium, color = labelColor, modifier = Modifier.weight(1f))
                    Text(value.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
                }
            }
        }
    }
}

@Composable
private fun PermissionStep(
    mode: CoreMode,
    title: String,
    body: String,
    done: Boolean,
    doneLabel: String,
    optional: Boolean = false,
    note: String? = null,
) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            ZenoCore(mode = if (done) CoreMode.Idle else mode, modifier = Modifier.size(STEP_CORE_SIZE))
        }
        Spacer(Modifier.height(24.dp))
        Text(title.uppercase(), style = stepTitleStyle(), color = Ice, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = Frost, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        when {
            done -> HudChip(doneLabel, Teal)
            optional -> HudChip("Optional", Mist)
            else -> HudChip("Required", Amber, pulsing = true)
        }
        note?.let {
            Spacer(Modifier.height(16.dp))
            HudPanel(Modifier.fillMaxWidth(), accent = Amber) {
                HudLabel("Android 14 · sideloaded apps", color = Amber)
                Spacer(Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = Frost)
            }
        }
    }
}

@Composable
private fun ReadyStep(status: SystemStatus) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZenoCore(mode = CoreMode.Speaking, modifier = Modifier.size(STEP_CORE_SIZE))
        Spacer(Modifier.height(20.dp))
        Text("SYSTEMS ONLINE", style = stepTitleStyle(), color = Ice)
        Spacer(Modifier.height(18.dp))
        HudPanel(Modifier.fillMaxWidth()) {
            ChecklistRow("Microphone", status.micGranted)
            ChecklistRow("Default assistant", status.isDefaultAssistant)
            ChecklistRow("Calls & contacts", status.contactsGranted && status.callGranted, optional = true)
            ChecklistRow("Phone control", status.phoneControlEnabled, optional = true)
            ChecklistRow("Unrestricted battery", status.batteryUnrestricted, optional = true)
        }
    }
}

@Composable
private fun ChecklistRow(label: String, ok: Boolean, optional: Boolean = false) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        HudIcon(if (ok) HudIconKind.Check else HudIconKind.Shield, if (ok) Teal else if (optional) Mist else Amber, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, color = Ice, modifier = Modifier.weight(1f))
        HudLabel(
            when {
                ok -> "Ready"
                optional -> "Skipped"
                else -> "Pending"
            },
            color = if (ok) Teal else if (optional) Mist else Amber,
        )
    }
}

@Composable
private fun Actions(
    step: Step,
    status: SystemStatus,
    onPrimary: () -> Unit,
    onSkip: () -> Unit,
    onSecondary: (() -> Unit)? = null,
) {
    val (primary, skippable) = when (step) {
        Step.Welcome -> "Begin setup" to false
        Step.Microphone -> (if (status.micGranted) "Continue" else "Grant microphone") to !status.micGranted
        Step.Assistant -> (if (status.isDefaultAssistant) "Continue" else "Open assistant settings") to !status.isDefaultAssistant
        Step.Calls -> {
            val ready = status.contactsGranted && status.callGranted
            (if (ready) "Continue" else "Allow contacts & calls") to !ready
        }
        Step.PhoneControl -> (if (status.phoneControlEnabled) "Continue" else "Open Accessibility settings") to !status.phoneControlEnabled
        Step.Background -> (if (status.batteryUnrestricted) "Continue" else "Allow unrestricted") to !status.batteryUnrestricted
        Step.Ready -> "Enter Zeno" to false
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        onSecondary?.let {
            HudButton("Open App info", onClick = it, accent = Amber, compact = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
        HudButton(primary, onClick = onPrimary, filled = true, modifier = Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
            if (skippable) {
                HudButton("Skip for now", onClick = onSkip, accent = Mist, compact = true)
            }
        }
    }
}
