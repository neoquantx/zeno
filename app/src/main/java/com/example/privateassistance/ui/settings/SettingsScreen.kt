package com.example.privateassistance.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.privateassistance.assistant.ZenoNotifications
import com.example.privateassistance.data.ActionMemory
import com.example.privateassistance.data.LearnedContact
import com.example.privateassistance.data.ZenoSettings
import com.example.privateassistance.system.SpeechEngine
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.exchangesLabel
import com.example.privateassistance.ui.hud.ConfirmDialog
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudDivider
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.NavRow
import com.example.privateassistance.ui.hud.OptionList
import com.example.privateassistance.ui.hud.RowText
import com.example.privateassistance.ui.hud.ScreenHeader
import com.example.privateassistance.ui.hud.SectionTitle
import com.example.privateassistance.ui.hud.SliderRow
import com.example.privateassistance.ui.hud.SwitchRow
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Teal
import com.example.privateassistance.ui.wakeword.wakeWordSummary
import com.example.privateassistance.wakeword.WakeWordState
import java.util.Locale

private val LANGUAGES = listOf(
    "" to "Follow system language",
    "en-US" to "English (US)",
    "en-IN" to "English (India)",
    "hi-IN" to "Hindi (India)",
)

private val RETENTION = listOf(
    1 to "24 hours",
    7 to "7 days",
    30 to "30 days",
    0 to "Keep until I delete",
)

@Composable
fun SettingsScreen(
    settings: ZenoSettings,
    status: SystemStatus,
    historyCount: Int,
    learnedContacts: List<LearnedContact>,
    memory: ActionMemory,
    onForgetContact: (String) -> Unit,
    onForgetTrusted: (String) -> Unit,
    onForgetApp: (String) -> Unit,
    onForgetPhrase: (String) -> Unit,
    onForgetAll: () -> Unit,
    onRequestCallPermissions: () -> Unit,
    onUpdate: ((ZenoSettings) -> ZenoSettings) -> Unit,
    onClearHistory: () -> Unit,
    onClearCaughtMessages: () -> Unit = {},
    onOpenPrivacy: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onOpenAssistantSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    wakeWord: WakeWordState,
    onOpenWakeWord: () -> Unit,
) {
    val context = LocalContext.current
    val voice = rememberVoicePreview()
    // Sliders update locally while dragging and persist once on release to avoid a write per frame.
    var rate by remember(settings.speechRate) { mutableFloatStateOf(settings.speechRate) }
    var pitch by remember(settings.speechPitch) { mutableFloatStateOf(settings.speechPitch) }
    var confirmClear by remember { mutableStateOf(false) }
    val caughtMessages by ZenoNotifications.countFlow.collectAsState()
    LaunchedEffect(Unit) {
        ZenoNotifications.restoreIfNeeded(context)
    }
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader(title = "Settings", subtitle = "Tune how Zeno listens and speaks", modifier = Modifier.padding(top = 8.dp))

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Voice")
            SliderRow(
                title = "Speaking speed",
                valueLabel = String.format(Locale.US, "%.1f×", rate),
                value = rate,
                range = 0.5f..2.0f,
                steps = 14,
                onValueChange = { rate = it },
                onValueChangeFinished = { onUpdate { s -> s.copy(speechRate = rate) } },
            )
            SliderRow(
                title = "Pitch",
                valueLabel = String.format(Locale.US, "%.1f×", pitch),
                value = pitch,
                range = 0.5f..2.0f,
                steps = 14,
                onValueChange = { pitch = it },
                onValueChangeFinished = { onUpdate { s -> s.copy(speechPitch = pitch) } },
            )
            Spacer(Modifier.height(4.dp))
            HudButton(
                "Test voice",
                onClick = { voice.speak("Systems online. How can I help you?", rate, pitch) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Listening")
            SwitchRow(
                title = "Prefer on-device recognition",
                subtitle = when (status.speechEngine) {
                    SpeechEngine.OnDevice -> "Speech stays on this phone"
                    else -> "Not available on this phone right now"
                },
                checked = settings.preferOnDevice,
                onCheckedChange = { v -> onUpdate { it.copy(preferOnDevice = v) } },
            )
            HudDivider()
            SwitchRow(
                title = "Continuous conversation",
                subtitle = "Keep listening after Zeno replies",
                checked = settings.continuousConversation,
                onCheckedChange = { v -> onUpdate { it.copy(continuousConversation = v, autoDismiss = if (v) false else it.autoDismiss) } },
            )
            HudDivider()
            SwitchRow(
                title = "Auto-close after reply",
                subtitle = "Dismiss the overlay once Zeno finishes speaking",
                checked = settings.autoDismiss,
                enabled = !settings.continuousConversation,
                onCheckedChange = { v -> onUpdate { it.copy(autoDismiss = v) } },
            )
            HudDivider()
            Spacer(Modifier.height(10.dp))
            HudLabel("Recognition language")
            OptionList(
                options = LANGUAGES,
                selected = settings.recognitionLanguage,
                onSelect = { v -> onUpdate { it.copy(recognitionLanguage = v) } },
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Calls & contacts")
            val callsReady = status.contactsGranted && status.callGranted
            RowText(
                title = "Contacts & calling",
                subtitle = when {
                    callsReady -> "Allowed · contacts are read on this phone only"
                    status.contactsGranted -> "Contacts allowed · calls open the dialer"
                    else -> "Not allowed · Zeno can't find people by name"
                },
            )
            if (!callsReady) {
                Spacer(Modifier.height(10.dp))
                HudButton("Allow contacts & calls", onClick = onRequestCallPermissions, accent = Amber, modifier = Modifier.fillMaxWidth())
            }
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Phone control")
            RowText(
                title = "Control any app by voice",
                subtitle = if (status.phoneControlEnabled) {
                    "On · say \"tap\", \"type\", \"scroll\", \"go back\" or \"read the screen\""
                } else {
                    "Off · turn on \"Zeno phone control\" in Accessibility"
                },
            )
            Spacer(Modifier.height(10.dp))
            HudButton(
                if (status.phoneControlEnabled) "Accessibility settings" else "Turn on phone control",
                onClick = onOpenAccessibilitySettings,
                accent = if (status.phoneControlEnabled) Teal else Amber,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!status.phoneControlEnabled) {
                Spacer(Modifier.height(4.dp))
                NavRow(
                    title = "Greyed out? Allow restricted settings",
                    subtitle = "Android 14 · App info → ⋮ → Allow restricted settings, then turn it on",
                    onClick = onOpenAppDetails,
                )
            }
            HudDivider()
            RowText(
                title = "Always asks first",
                subtitle = "Sending, posting, paying, installing and deleting are read back and confirmed every time. Passwords are never read or typed.",
            )
        }

        MemoryPanel(
            contacts = learnedContacts,
            memory = memory,
            onForgetContact = onForgetContact,
            onForgetTrusted = onForgetTrusted,
            onForgetApp = onForgetApp,
            onForgetPhrase = onForgetPhrase,
            onForgetAll = onForgetAll,
        )

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Feedback")
            SwitchRow(
                title = "Haptic feedback",
                subtitle = "Subtle vibrations for taps and state changes",
                checked = settings.haptics,
                onCheckedChange = { v -> onUpdate { it.copy(haptics = v) } },
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Privacy")
            SwitchRow(
                title = "Save conversation history",
                subtitle = "Stored only on this phone, never backed up",
                checked = settings.saveHistory,
                onCheckedChange = { v -> onUpdate { it.copy(saveHistory = v) } },
            )
            HudDivider()
            Spacer(Modifier.height(10.dp))
            HudLabel("Keep history for")
            OptionList(
                options = RETENTION,
                selected = settings.historyRetentionDays,
                onSelect = { v -> onUpdate { it.copy(historyRetentionDays = v) } },
            )
            Spacer(Modifier.height(8.dp))
            HudButton(
                if (historyCount > 0) "Delete all history ($historyCount)" else "No history stored",
                onClick = { if (historyCount > 0) confirmClear = true },
                accent = if (historyCount > 0) Alert else Mist,
                modifier = Modifier.fillMaxWidth(),
            )
            if (caughtMessages > 0) {
                Spacer(Modifier.height(8.dp))
                HudButton(
                    "Clear caught messages ($caughtMessages)",
                    onClick = onClearCaughtMessages,
                    accent = Alert,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(4.dp))
            NavRow(title = "Privacy dashboard", subtitle = "See exactly where your data goes", onClick = onOpenPrivacy)
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Background")
            RowText(
                title = "Battery optimisation",
                subtitle = if (status.batteryUnrestricted) {
                    "Unrestricted · Zeno can stay ready"
                } else {
                    "Restricted · Android and OEM battery savers (such as Funtouch OS) may stop Zeno in the background"
                },
            )
            Spacer(Modifier.height(10.dp))
            if (!status.batteryUnrestricted) {
                HudButton(
                    "Allow unrestricted battery",
                    onClick = onRequestBatteryExemption,
                    accent = Amber,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
            } else {
                HudDivider()
            }
            NavRow(title = "Default assistant", subtitle = if (status.isDefaultAssistant) "Zeno is active" else "Not set", onClick = onOpenAssistantSettings)
            HudDivider()
            NavRow(title = "App info", subtitle = "Permissions, battery and storage", onClick = onOpenAppDetails)
            HudDivider()
            NavRow(
                title = "Wake word · \"Hey Zeno\"",
                subtitle = wakeWordSummary(settings.wakeWordEnabled, status.micGranted, wakeWord).first,
                onClick = onOpenWakeWord,
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("About")
            Text("Zeno v$versionName", style = MaterialTheme.typography.titleMedium, color = Teal)
            HudLabel("Private assistant · built for one")
            Spacer(Modifier.height(6.dp))
            HudDivider()
            NavRow(
                title = "Run setup again",
                subtitle = "Replay the onboarding walkthrough",
                onClick = { onUpdate { it.copy(onboardingDone = false) } },
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Delete history",
            message = "${exchangesLabel(historyCount).replaceFirstChar { it.uppercase() }} will be permanently erased from this phone.",
            confirmLabel = "Delete all",
            destructive = true,
            onConfirm = {
                confirmClear = false
                onClearHistory()
            },
            onDismiss = { confirmClear = false },
        )
    }
}
