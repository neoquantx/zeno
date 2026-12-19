package com.example.privateassistance.ui.privacy

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.privateassistance.data.ZenoSettings
import com.example.privateassistance.system.SpeechEngine
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.exchangesLabel
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudDivider
import com.example.privateassistance.ui.hud.HudIcon
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.PulseDot
import com.example.privateassistance.ui.hud.ScreenHeader
import com.example.privateassistance.ui.hud.SectionTitle
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Teal

@Composable
fun PrivacyScreen(
    status: SystemStatus,
    settings: ZenoSettings,
    historyCount: Int,
    onBack: () -> Unit,
) {
    val onDeviceSpeech = settings.preferOnDevice && status.speechEngine == SpeechEngine.OnDevice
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
            title = "Privacy",
            subtitle = "Where your data goes",
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
        )

        HudPanel(Modifier.fillMaxWidth(), accent = if (status.hasInternetPermission) Amber else Teal) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZenoCore(mode = CoreMode.Idle, modifier = Modifier.size(72.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    HudLabel("Network access")
                    Text(
                        if (status.hasInternetPermission) "Internet enabled" else "No internet access",
                        style = MaterialTheme.typography.titleLarge,
                        color = if (status.hasInternetPermission) Amber else Teal,
                    )
                    Text(
                        if (status.hasInternetPermission) {
                            "Zeno can connect to online services you enable."
                        } else {
                            "Zeno has no internet permission. It cannot send anything anywhere."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Frost,
                    )
                }
            }
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Data flow")
            FlowRow(
                title = "Your voice",
                detail = if (onDeviceSpeech) {
                    "Transcribed by Google's on-device engine. Audio stays on this phone."
                } else {
                    "Transcribed by the system recognizer, which may send audio to Google."
                },
                color = if (onDeviceSpeech) Teal else Amber,
            )
            HudDivider()
            FlowRow(
                title = "\"Hey Zeno\"",
                detail = if (settings.wakeWordEnabled) {
                    "Listened for on this phone, 80 ms at a time, in memory. Nothing is recorded, saved or sent."
                } else {
                    "Off. The microphone is only used while the overlay is listening."
                },
                color = Teal,
            )
            HudDivider()
            FlowRow(
                title = "Zeno's voice",
                detail = "Spoken by the phone's text-to-speech engine.",
                color = Teal,
            )
            HudDivider()
            FlowRow(
                title = "Conversation history",
                detail = when {
                    !settings.saveHistory && historyCount == 0 -> "Recording off. Nothing is stored."
                    !settings.saveHistory -> "Recording off. ${exchangesLabel(historyCount)} still on this phone."
                    else -> "${exchangesLabel(historyCount).replaceFirstChar { it.uppercase() }} in app-private storage on this phone · ${retentionLabel(settings.historyRetentionDays)}."
                },
                color = if (settings.saveHistory) Teal else Mist,
            )
            HudDivider()
            FlowRow(
                title = "Contacts",
                detail = if (status.contactsGranted) {
                    "Read on this phone only to find who you ask for. Only contacts you confirm are remembered."
                } else {
                    "Not accessed."
                },
                color = Teal,
            )
            HudDivider()
            FlowRow(
                title = "Screen content",
                detail = if (status.phoneControlEnabled) {
                    "Read on this phone only when you ask Zeno to act on the screen. Never stored, never sent anywhere. Password fields are never read."
                } else {
                    "Not accessed. Phone control is off."
                },
                color = Teal,
            )
            HudDivider()
            FlowRow(
                title = "WhatsApp notifications",
                detail = if (status.notificationAccessEnabled) {
                    "If Notification access is enabled, up to 100 recent incoming WhatsApp message texts are kept in app-private storage on this phone so Zeno can read new messages aloud. Never backed up or sent anywhere."
                } else {
                    "Not accessed. Notification access is off."
                },
                color = if (status.notificationAccessEnabled) Teal else Mist,
            )
            HudDivider()
            FlowRow(
                title = "Backups",
                detail = "Excluded from Google backup and device-to-device transfer.",
                color = Teal,
            )
            HudDivider()
            FlowRow(
                title = "Accounts & analytics",
                detail = "None. No sign-in, no tracking, no crash reporting.",
                color = Teal,
            )
        }

        HudPanel(Modifier.fillMaxWidth()) {
            SectionTitle("Permissions")
            PermissionRow(
                "Microphone",
                when {
                    !status.micGranted -> "Not granted"
                    settings.wakeWordEnabled -> "Granted · overlay, and \"Hey Zeno\" while its notification shows"
                    else -> "Granted · used only while the overlay is listening"
                },
                granted = status.micGranted,
                required = true,
            )
            HudDivider()
            PermissionRow(
                "Contacts",
                if (status.contactsGranted) "Granted · read on this phone only" else "Not granted",
                granted = status.contactsGranted,
            )
            HudDivider()
            PermissionRow(
                "Phone calls",
                if (status.callGranted) "Granted · only after you confirm who to call" else "Not granted · calls open the dialer",
                granted = status.callGranted,
            )
            HudDivider()
            PermissionRow(
                "Accessibility · phone control",
                if (status.phoneControlEnabled) {
                    "On · used only for your commands; irreversible steps always confirmed"
                } else {
                    "Off"
                },
                granted = status.phoneControlEnabled,
            )
            HudDivider()
            PermissionRow(
                "Notification access",
                if (status.notificationAccessEnabled) {
                    "On · catches incoming WhatsApp messages on this phone only"
                } else {
                    "Off"
                },
                granted = status.notificationAccessEnabled,
            )
            HudDivider()
            PermissionRow(
                "Internet",
                if (status.hasInternetPermission) "Requested" else "Not requested",
                granted = !status.hasInternetPermission,
                required = true,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun FlowRow(title: String, detail: String, color: Color) {
    Row(Modifier.padding(vertical = 10.dp)) {
        PulseDot(color, pulsing = false, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ice)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Frost)
        }
    }
}

@Composable
private fun PermissionRow(name: String, detail: String, granted: Boolean, required: Boolean = false) {
    val color = when {
        granted -> Teal
        required -> Amber
        else -> Mist
    }
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        HudIcon(if (granted) HudIconKind.Check else HudIconKind.Shield, color, size = 18.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, style = MaterialTheme.typography.titleMedium, color = Ice)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Frost)
        }
    }
}

private fun retentionLabel(days: Int) = when (days) {
    0 -> "kept until you delete"
    1 -> "auto-deleted after 24 hours"
    else -> "auto-deleted after $days days"
}
