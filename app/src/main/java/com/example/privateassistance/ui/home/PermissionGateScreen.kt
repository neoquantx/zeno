package com.example.privateassistance.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudBackground
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.theme.Ice

/** Shown behind the system permission dialog when the assistant overlay asks for the microphone. */
@Composable
fun PermissionGateScreen() {
    HudBackground {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ZenoCore(mode = CoreMode.Thinking, modifier = Modifier.size(180.dp))
            Spacer(Modifier.height(24.dp))
            Text("MIC CLEARANCE", style = MaterialTheme.typography.headlineSmall, color = Ice)
            Spacer(Modifier.height(6.dp))
            HudLabel("Awaiting system permission")
        }
    }
}
