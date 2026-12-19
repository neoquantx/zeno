package com.example.privateassistance.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

private val ZenoColorScheme = darkColorScheme(
    primary = Arc,
    onPrimary = Void,
    primaryContainer = ArcDeep,
    onPrimaryContainer = Ice,
    secondary = Teal,
    onSecondary = Void,
    tertiary = Amber,
    onTertiary = Void,
    background = Void,
    onBackground = Ice,
    surface = Panel,
    onSurface = Ice,
    surfaceVariant = PanelHigh,
    onSurfaceVariant = Frost,
    outline = Line,
    outlineVariant = Grid,
    error = Alert,
    onError = Void,
)

private object SilentHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Composable
fun ZenoTheme(hapticsEnabled: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZenoColorScheme,
        typography = Typography,
    ) {
        if (hapticsEnabled) {
            content()
        } else {
            CompositionLocalProvider(LocalHapticFeedback provides SilentHaptics, content = content)
        }
    }
}
