package com.example.privateassistance.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.privateassistance.assistant.ZenoBrain
import com.example.privateassistance.data.ActionMemory
import com.example.privateassistance.data.LearnedContact
import com.example.privateassistance.ui.hud.ConfirmDialog
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudDivider
import com.example.privateassistance.ui.hud.HudIconButton
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.SectionTitle
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Mist

/** Everything Zeno has learned from confirmations and teaching, each entry removable. */
@Composable
fun MemoryPanel(
    contacts: List<LearnedContact>,
    memory: ActionMemory,
    onForgetContact: (String) -> Unit,
    onForgetTrusted: (String) -> Unit,
    onForgetApp: (String) -> Unit,
    onForgetPhrase: (String) -> Unit,
    onForgetAll: () -> Unit,
) {
    var confirmForget by remember { mutableStateOf(false) }
    val total = contacts.size + memory.trusted.size + memory.apps.size + memory.phrases.size

    HudPanel(Modifier.fillMaxWidth()) {
        SectionTitle("Memory")
        Text(
            "Zeno asks before doing something new. Once you confirm, it's remembered here and runs directly next time.",
            style = MaterialTheme.typography.bodyMedium,
            color = Frost,
        )

        if (total == 0) {
            Text(
                "Nothing learned yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = Mist,
                modifier = Modifier.padding(top = 10.dp),
            )
            return@HudPanel
        }

        MemoryGroup("Taught phrases", memory.phrases.map {
            MemoryRow("\"${it.phrase}\"", it.action.describe()) { onForgetPhrase(it.phrase) }
        })
        MemoryGroup("Contacts", contacts.map {
            MemoryRow("\"${it.alias}\" → ${it.name}", ZenoBrain.formatNumber(it.number)) { onForgetContact(it.alias) }
        })
        MemoryGroup("App nicknames", memory.apps.map {
            MemoryRow("\"${it.spoken}\" → ${it.app.label}", it.app.packageName) { onForgetApp(it.spoken) }
        })
        MemoryGroup("Runs without asking", memory.trusted.map {
            MemoryRow(it.description, null) { onForgetTrusted(it.key) }
        })

        Spacer(Modifier.height(12.dp))
        HudButton("Forget everything ($total)", onClick = { confirmForget = true }, accent = Alert, modifier = Modifier.fillMaxWidth())
    }

    if (confirmForget) {
        ConfirmDialog(
            title = "Forget everything",
            message = "Zeno will ask again before every action and forget all learned contacts, apps and phrases.",
            confirmLabel = "Forget",
            destructive = true,
            onConfirm = {
                confirmForget = false
                onForgetAll()
            },
            onDismiss = { confirmForget = false },
        )
    }
}

private data class MemoryRow(val title: String, val subtitle: String?, val onForget: () -> Unit)

@Composable
private fun MemoryGroup(label: String, rows: List<MemoryRow>) {
    if (rows.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    HudDivider()
    Spacer(Modifier.height(10.dp))
    HudLabel("$label · ${rows.size}")
    rows.forEach { row ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, color = Ice)
                row.subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Frost) }
            }
            HudIconButton(HudIconKind.Trash, contentDescription = "Forget ${row.title}", onClick = row.onForget, tint = Alert)
        }
    }
}
