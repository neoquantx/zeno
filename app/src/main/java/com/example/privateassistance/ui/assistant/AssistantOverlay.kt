package com.example.privateassistance.ui.assistant

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.privateassistance.ui.hud.CoreMode
import com.example.privateassistance.ui.hud.HudButton
import com.example.privateassistance.ui.hud.HudChip
import com.example.privateassistance.ui.hud.HudLabel
import com.example.privateassistance.ui.hud.HudPanel
import com.example.privateassistance.ui.hud.HudShape
import com.example.privateassistance.ui.hud.HudSmallShape
import com.example.privateassistance.ui.hud.ZenoCore
import com.example.privateassistance.ui.hud.hudBrackets
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Amber
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Frost
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Line
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Panel
import com.example.privateassistance.ui.theme.PanelHigh
import com.example.privateassistance.ui.theme.Teal
import com.example.privateassistance.ui.theme.Void
import kotlinx.coroutines.delay

enum class AssistantPhase { Idle, Listening, Thinking, Speaking, Error }

@Stable
class AssistantUiState {
    var visible by mutableStateOf(false)
    var phase by mutableStateOf(AssistantPhase.Idle)
    var level by mutableFloatStateOf(0f)
    var status by mutableStateOf("Activating")
    var transcript by mutableStateOf("")
    var response by mutableStateOf("")
    var actionLabel by mutableStateOf<String?>(null)

    /** null until a recognizer has been chosen for this session. */
    var onDeviceSpeech by mutableStateOf<Boolean?>(null)

    /** Bumped on every show so the response typewriter replays even for identical text. */
    var turn by mutableIntStateOf(0)

    var card by mutableStateOf<OverlayCard?>(null)
    var choices by mutableStateOf<List<OverlayChoice>>(emptyList())
    var cancellable by mutableStateOf(false)

    /** Zeno is acting inside another app: only a slim bar is shown and the rest of the screen is the app's. */
    var compact by mutableStateOf(false)
}

data class OverlayCard(val title: String, val subtitle: String, val tag: String)

data class OverlayChoice(val title: String, val detail: String?)

@Composable
fun AssistantOverlay(
    state: AssistantUiState,
    onCoreTap: () -> Unit,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    onChoice: (Int) -> Unit = {},
    onCancelChoice: () -> Unit = {},
    onCompactBounds: (android.graphics.Rect) -> Unit = {},
) {
    val enter = remember { MutableTransitionState(false) }
    LaunchedEffect(state.visible, state.compact) { enter.targetState = state.visible && !state.compact }
    val compactEnter = remember { MutableTransitionState(false) }
    LaunchedEffect(state.visible, state.compact) { compactEnter.targetState = state.visible && state.compact }

    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state.phase) {
        when (state.phase) {
            AssistantPhase.Listening -> haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            AssistantPhase.Speaking -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            AssistantPhase.Error -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            else -> Unit
        }
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = enter,
            enter = fadeIn(tween(280)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Void.copy(alpha = 0.35f),
                            0.45f to Void.copy(alpha = 0.82f),
                            1f to Void.copy(alpha = 0.97f),
                        ),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Dismiss Zeno",
                        onClick = onDismiss,
                    ),
            )
        }

        AnimatedVisibility(
            visibleState = enter,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { it / 3 } +
                fadeIn(tween(260)),
            exit = slideOutVertically(tween(180)) { it / 4 } + fadeOut(tween(160)),
        ) {
            HudPanel(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .fillMaxWidth()
                    // Swallow taps on the panel so they don't fall through to the dismiss scrim.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
                accent = phaseColor(state.phase),
            ) {
                Header(state, onDismiss)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ZenoCore(
                        mode = state.phase.toCoreMode(),
                        level = state.level,
                        modifier = Modifier
                            .size(196.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onCoreTap,
                            )
                            .semantics { contentDescription = coreDescription(state.phase) },
                    )
                }
                StatusReadout(state)
                Spacer(Modifier.height(12.dp))
                Conversation(state)
                AnimatedVisibility(
                    visible = state.card != null,
                    enter = fadeIn(tween(200)) + expandVertically(),
                    exit = fadeOut(tween(150)) + shrinkVertically(),
                ) {
                    state.card?.let { ContactCardView(it, Modifier.padding(top = 12.dp)) }
                }
                AnimatedVisibility(
                    visible = state.choices.isNotEmpty(),
                    enter = fadeIn(tween(220)) + expandVertically(),
                    exit = fadeOut(tween(150)) + shrinkVertically(),
                ) {
                    ChoiceList(state.choices, state.cancellable, onChoice, onCancelChoice, Modifier.padding(top = 12.dp))
                }
                state.actionLabel?.let { label ->
                    Spacer(Modifier.height(14.dp))
                    HudButton(
                        text = label,
                        onClick = onAction,
                        accent = Amber,
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        AnimatedVisibility(
            visibleState = compactEnter,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { -it } +
                fadeIn(tween(220)),
            exit = slideOutVertically(tween(180)) { -it } + fadeOut(tween(140)),
        ) {
            CompactBar(state, onCoreTap, onDismiss, onChoice, onCancelChoice, onCompactBounds)
        }
    }
}

/** Slim HUD bar shown while Zeno works inside another app; everything outside it stays touchable. */
@Composable
private fun CompactBar(
    state: AssistantUiState,
    onCoreTap: () -> Unit,
    onClose: () -> Unit,
    onChoice: (Int) -> Unit,
    onCancelChoice: () -> Unit,
    onBounds: (android.graphics.Rect) -> Unit,
) {
    val accent by animateColorAsState(phaseColor(state.phase), tween(400), label = "barAccent")
    Column(
        Modifier
            // Measured unbounded so the session can grow its shrunken window to fit the bar.
            .wrapContentHeight(align = Alignment.Top, unbounded = true)
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .fillMaxWidth()
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow()
                onBounds(android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))
            }
            .clip(HudShape)
            .background(Brush.verticalGradient(listOf(PanelHigh.copy(alpha = 0.97f), Panel.copy(alpha = 0.97f))))
            .border(1.dp, Brush.horizontalGradient(listOf(accent.copy(alpha = 0.8f), Line.copy(alpha = 0.6f))), HudShape)
            .hudBrackets(accent, arm = 10.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = coreDescription(state.phase),
                onClick = onCoreTap,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZenoCore(mode = state.phase.toCoreMode(), level = state.level, modifier = Modifier.size(48.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HudLabel("Zeno · phone control", Modifier.weight(1f), color = Arc.copy(alpha = 0.75f))
                    Text(state.status.uppercase(), style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
                }
                Spacer(Modifier.height(2.dp))
                val listening = state.phase == AssistantPhase.Listening || state.phase == AssistantPhase.Thinking
                Text(
                    text = compactLine(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (listening) Ice else Arc,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            CloseButton(onClose, buttonSize = 36.dp)
        }
        if (state.choices.isNotEmpty()) {
            ChoiceList(state.choices, state.cancellable, onChoice, onCancelChoice, Modifier.padding(top = 8.dp), maxHeight = 220.dp)
        }
    }
}

private fun compactLine(state: AssistantUiState): String = when (state.phase) {
    AssistantPhase.Listening -> state.transcript.ifBlank { "Say what to do, or \"stop\"" }
    AssistantPhase.Thinking -> state.transcript.ifBlank { "Working…" }
    else -> state.response.ifBlank { state.transcript.ifBlank { "Tap to talk · say \"stop\" when done" } }
}

@Composable
private fun Header(state: AssistantUiState, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("ZENO", style = MaterialTheme.typography.headlineSmall, color = Ice)
            HudLabel("Secure channel")
        }
        state.onDeviceSpeech?.let { onDevice ->
            HudChip(
                text = if (onDevice) "On-device" else "System STT",
                color = if (onDevice) Teal else Amber,
            )
            Spacer(Modifier.width(10.dp))
        }
        CloseButton(onDismiss)
    }
}

@Composable
private fun CloseButton(onClick: () -> Unit, buttonSize: Dp = 44.dp) {
    Box(
        Modifier
            .size(maxOf(buttonSize, 48.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Close",
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(buttonSize)
                .clip(HudSmallShape)
                .border(1.dp, Line, HudSmallShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(12.dp)) {
                val s = 1.6.dp.toPx()
                drawLine(Frost, Offset.Zero, Offset(size.width, size.height), s, StrokeCap.Round)
                drawLine(Frost, Offset(size.width, 0f), Offset(0f, size.height), s, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun StatusReadout(state: AssistantUiState) {
    val color by animateColorAsState(phaseColor(state.phase), tween(400), label = "statusColor")
    AnimatedContent(
        targetState = state.status,
        transitionSpec = {
            (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 2 }) togetherWith
                (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 2 })
        },
        label = "status",
        modifier = Modifier.fillMaxWidth(),
    ) { status ->
        Text(
            text = status.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Conversation(state: AssistantUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AnimatedVisibility(
            visible = state.transcript.isNotBlank(),
            enter = fadeIn(tween(200)) + expandVertically(),
            exit = fadeOut(tween(150)) + shrinkVertically(),
        ) {
            Column {
                HudLabel("// You")
                Spacer(Modifier.height(2.dp))
                Text(state.transcript, style = MaterialTheme.typography.bodyLarge, color = Ice)
            }
        }
        AnimatedVisibility(
            visible = state.response.isNotBlank(),
            enter = fadeIn(tween(200)) + expandVertically(),
            exit = fadeOut(tween(150)) + shrinkVertically(),
        ) {
            Column {
                HudLabel("// Zeno", color = Arc.copy(alpha = 0.7f))
                Spacer(Modifier.height(2.dp))
                Typewriter(
                    text = state.response,
                    turn = state.turn,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Arc,
                )
            }
        }
    }
}

@Composable
private fun ContactCardView(card: OverlayCard, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(HudSmallShape)
            .background(Arc.copy(alpha = 0.06f))
            .border(1.dp, Arc.copy(alpha = 0.45f), HudSmallShape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(card.title, style = MaterialTheme.typography.titleLarge, color = Ice)
            Text(card.subtitle, style = MaterialTheme.typography.labelLarge, color = Arc)
        }
        HudChip(card.tag, Teal)
    }
}

@Composable
private fun ChoiceList(
    choices: List<OverlayChoice>,
    cancellable: Boolean,
    onChoice: (Int) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 300.dp,
) {
    val simple = choices.size <= 3 && choices.all { it.detail == null }
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (simple) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.forEachIndexed { i, choice ->
                    val isCancel = choice.title.equals("Cancel", ignoreCase = true)
                    val isConfirm = i == 0 && !isCancel
                    HudButton(
                        text = choice.title,
                        onClick = { onChoice(i) },
                        accent = if (isCancel) Mist else Teal,
                        filled = isConfirm,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            choices.forEachIndexed { i, choice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(HudSmallShape)
                        .border(1.dp, Line, HudSmallShape)
                        .clickable(role = Role.Button) { onChoice(i) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = Arc,
                        modifier = Modifier.width(22.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(choice.title, style = MaterialTheme.typography.titleMedium, color = Ice)
                        choice.detail?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = Frost)
                        }
                    }
                }
            }
            if (cancellable) {
                HudButton("Cancel", onClick = onCancel, accent = Mist, compact = true)
            }
        }
    }
}

/** Reveals text smoothly while capping total reveal duration so long answers don't drag out. */
@Composable
private fun Typewriter(text: String, turn: Int, style: TextStyle, color: Color) {
    var shown by remember(text, turn) { mutableIntStateOf(0) }
    LaunchedEffect(text, turn) {
        val charsPerStep = (text.length / 45).coerceAtLeast(1)
        val steps = (text.length + charsPerStep - 1) / charsPerStep
        val stepMillis = (1100L / steps.coerceAtLeast(1)).coerceIn(12L, 28L)
        while (shown < text.length) {
            delay(stepMillis)
            shown = (shown + charsPerStep).coerceAtMost(text.length)
        }
    }
    Text(
        text = buildAnnotatedString {
            append(text.take(shown))
            withStyle(SpanStyle(color = Color.Transparent)) { append(text.drop(shown)) }
        },
        style = style,
        color = color,
    )
}

private fun AssistantPhase.toCoreMode(): CoreMode = when (this) {
    AssistantPhase.Idle -> CoreMode.Idle
    AssistantPhase.Listening -> CoreMode.Listening
    AssistantPhase.Thinking -> CoreMode.Thinking
    AssistantPhase.Speaking -> CoreMode.Speaking
    AssistantPhase.Error -> CoreMode.Error
}

private fun phaseColor(phase: AssistantPhase): Color = when (phase) {
    AssistantPhase.Idle -> Mist
    AssistantPhase.Listening, AssistantPhase.Speaking -> Arc
    AssistantPhase.Thinking -> Teal
    AssistantPhase.Error -> Alert
}

private fun coreDescription(phase: AssistantPhase): String = when (phase) {
    AssistantPhase.Listening -> "Stop listening"
    AssistantPhase.Speaking -> "Stop speaking"
    AssistantPhase.Thinking -> "Processing"
    AssistantPhase.Idle, AssistantPhase.Error -> "Talk to Zeno"
}
