package com.example.privateassistance.ui.hud

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Line
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Panel
import com.example.privateassistance.ui.theme.PanelHigh

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            HudIconButton(HudIconKind.Back, contentDescription = "Back", onClick = onBack)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Ice)
            Spacer(Modifier.height(2.dp))
            HudLabel(subtitle)
        }
        trailing()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    HudLabel("// $text", modifier.padding(bottom = 6.dp), color = Arc.copy(alpha = 0.75f))
}

@Composable
fun HudIconButton(
    kind: HudIconKind,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Frost,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .size(48.dp)
            .clip(HudSmallShape)
            .border(1.dp, Line, HudSmallShape)
            .clickable(onClickLabel = contentDescription, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        HudIcon(kind, tint, size = 18.dp)
    }
}

@Composable
fun HudDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Line.copy(alpha = 0.6f)),
    )
}

@Composable
fun HudSwitch(checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val accent = if (enabled) Arc else Mist
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "thumb",
    )
    val track by animateColorAsState(if (checked) accent.copy(alpha = 0.22f) else Panel, tween(200), label = "track")
    val border by animateColorAsState(if (checked) accent else Line, tween(200), label = "border")
    val thumb by animateColorAsState(if (checked) accent else Mist, tween(200), label = "thumbColor")
    Box(
        modifier
            .size(width = 48.dp, height = 26.dp)
            .clip(HudSmallShape)
            .background(track)
            .border(1.dp, border, HudSmallShape)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .size(18.dp)
                .rotate(45f)
                .graphicsLayer { scaleX = 0.72f; scaleY = 0.72f }
                .background(thumb),
        )
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch) {
                haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onCheckedChange(it)
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, subtitle, Modifier.weight(1f), enabled)
        Spacer(Modifier.width(16.dp))
        HudSwitch(checked = checked, enabled = enabled)
    }
}

@Composable
fun NavRow(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, subtitle, Modifier.weight(1f))
        HudIcon(HudIconKind.Forward, Mist, size = 18.dp)
    }
}

@Composable
fun RowText(title: String, subtitle: String?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) Ice else Mist)
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = if (enabled) Frost else Mist)
        }
    }
}

@Composable
fun SliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ice, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = Arc)
        }
        Slider(
            value = value,
            onValueChange = {
                if (it != value) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onValueChange(it)
            },
            valueRange = range,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            colors = SliderDefaults.colors(
                thumbColor = Arc,
                activeTrackColor = Arc,
                inactiveTrackColor = Line,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun <T> OptionList(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Column(modifier) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            val fill by animateFloatAsState(if (isSelected) 1f else 0f, tween(200), label = "option")
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = isSelected, role = Role.RadioButton) {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(value)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .rotate(45f)
                            .border(1.dp, if (isSelected) Arc else Mist),
                    )
                    Box(
                        Modifier
                            .size(6.dp)
                            .rotate(45f)
                            .graphicsLayer { alpha = fill; scaleX = fill; scaleY = fill }
                            .background(Arc),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isSelected) Ice else Frost,
                )
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    val accent = if (destructive) Alert else Arc
    Dialog(onDismissRequest = onDismiss) {
        HudPanel(Modifier.fillMaxWidth(), accent = accent) {
            Text(title.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Ice)
            Spacer(Modifier.height(10.dp))
            Text(message, style = MaterialTheme.typography.bodyLarge, color = Frost)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HudButton("Cancel", onClick = onDismiss, accent = Mist, modifier = Modifier.weight(1f))
                HudButton(
                    confirmLabel,
                    onClick = onConfirm,
                    accent = accent,
                    filled = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

data class BottomTab(val route: String, val label: String, val icon: HudIconKind)

@Composable
fun HudBottomBar(tabs: List<BottomTab>, selectedRoute: String?, onSelect: (String) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Panel.copy(alpha = 0.85f), PanelHigh.copy(alpha = 0.98f)))),
    ) {
        HudDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(64.dp),
        ) {
            tabs.forEach { tab ->
                val selected = tab.route == selectedRoute
                val tint by animateColorAsState(if (selected) Arc else Mist, tween(220), label = "tabTint")
                val indicator by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
                    label = "indicator",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .selectable(selected = selected, role = Role.Tab) {
                            if (!selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(tab.route)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .width(36.dp)
                            .height(2.dp)
                            .graphicsLayer { scaleX = indicator; alpha = indicator }
                            .background(Arc),
                    )
                    Spacer(Modifier.height(10.dp))
                    HudIcon(tab.icon, tint, size = 20.dp)
                    Spacer(Modifier.height(4.dp))
                    Text(tab.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
    }
}
