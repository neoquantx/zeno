package com.example.privateassistance.ui.hud

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Grid
import com.example.privateassistance.ui.theme.Line
import com.example.privateassistance.ui.theme.Mist
import com.example.privateassistance.ui.theme.Panel
import com.example.privateassistance.ui.theme.PanelHigh
import com.example.privateassistance.ui.theme.Void
import kotlinx.coroutines.delay

val HudShape = CutCornerShape(topStart = 0.dp, topEnd = 16.dp, bottomEnd = 0.dp, bottomStart = 16.dp)
val HudSmallShape = CutCornerShape(topStart = 0.dp, topEnd = 7.dp, bottomEnd = 0.dp, bottomStart = 7.dp)

/** Draws L-shaped targeting brackets on the two square corners of [HudShape]. */
fun Modifier.hudBrackets(color: Color, arm: Dp = 14.dp, stroke: Dp = 1.5.dp): Modifier =
    drawWithContent {
        drawContent()
        val a = arm.toPx()
        val s = stroke.toPx()
        val h = s / 2f
        val w = size.width
        val ht = size.height
        drawLine(color, Offset(h, h), Offset(a, h), s)
        drawLine(color, Offset(h, h), Offset(h, a), s)
        drawLine(color, Offset(w - h, ht - h), Offset(w - a, ht - h), s)
        drawLine(color, Offset(w - h, ht - h), Offset(w - h, ht - a), s)
    }

/** Full-screen backdrop: dot grid, top glow, vignette and a slow scan band. */
@Composable
fun HudBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val scan = rememberInfiniteTransition(label = "scan")
    val scanY by scan.animateFloat(
        initialValue = -0.15f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 8000, easing = LinearEasing)),
        label = "scanY",
    )
    Box(
        modifier
            .fillMaxSize()
            .background(Void)
            .drawWithCache {
                val step = 22.dp.toPx()
                val width = size.width
                val height = size.height
                val points = buildList {
                    var y = step / 2f
                    while (y < height) {
                        var x = step / 2f
                        while (x < width) {
                            add(Offset(x, y))
                            x += step
                        }
                        y += step
                    }
                }
                val glow = Brush.radialGradient(
                    colors = listOf(Arc.copy(alpha = 0.11f), Color.Transparent),
                    center = Offset(width / 2f, height * 0.3f),
                    radius = size.maxDimension * 0.6f,
                )
                val vignette = Brush.radialGradient(
                    colors = listOf(Color.Transparent, Void.copy(alpha = 0.9f)),
                    center = Offset(width / 2f, height / 2f),
                    radius = size.maxDimension * 0.75f,
                )
                val dot = 1.6.dp.toPx()
                onDrawBehind {
                    drawRect(glow)
                    drawPoints(points, PointMode.Points, Grid, strokeWidth = dot, cap = StrokeCap.Round)
                    drawRect(vignette)
                }
            },
    ) {
        // Own layer so the moving band doesn't force the dot grid to redraw every frame.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
                    val band = 140.dp.toPx()
                    val cy = scanY * size.height
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Arc.copy(alpha = 0.04f), Color.Transparent),
                            startY = cy - band,
                            endY = cy + band,
                        ),
                        topLeft = Offset(0f, cy - band),
                        size = Size(size.width, band * 2f),
                    )
                },
        )
        content()
    }
}

@Composable
fun HudPanel(
    modifier: Modifier = Modifier,
    accent: Color = Arc,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .clip(HudShape)
            .background(
                Brush.verticalGradient(
                    listOf(PanelHigh.copy(alpha = 0.94f), Panel.copy(alpha = 0.94f)),
                ),
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.5f), Line.copy(alpha = 0.5f))),
                shape = HudShape,
            )
            .hudBrackets(accent)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        content = content,
    )
}

@Composable
fun HudLabel(text: String, modifier: Modifier = Modifier, color: Color = Mist) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        color = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
fun PulseDot(color: Color, modifier: Modifier = Modifier, pulsing: Boolean = true) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val p by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearOutSlowInEasing)),
        label = "p",
    )
    Canvas(modifier.size(12.dp)) {
        val r = size.minDimension / 2f
        if (pulsing) {
            drawCircle(color.copy(alpha = (1f - p) * 0.55f), radius = r * (0.35f + 0.65f * p))
        }
        drawCircle(color, radius = r * 0.35f)
    }
}

@Composable
fun HudChip(text: String, color: Color, modifier: Modifier = Modifier, pulsing: Boolean = false) {
    Row(
        modifier = modifier
            .clip(HudSmallShape)
            .background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.45f), HudSmallShape)
            .padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulseDot(color, pulsing = pulsing)
        Spacer(Modifier.width(4.dp))
        Text(text.uppercase(), color = color, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun HudButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Arc,
    filled: Boolean = false,
    compact: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "scale",
    )
    val fill by animateColorAsState(
        targetValue = when {
            filled && pressed -> accent.copy(alpha = 0.34f)
            filled -> accent.copy(alpha = 0.2f)
            pressed -> accent.copy(alpha = 0.18f)
            else -> accent.copy(alpha = 0.05f)
        },
        animationSpec = tween(120),
        label = "fill",
    )
    Box(
        modifier = modifier
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(HudSmallShape)
            .background(fill)
            .border(1.dp, accent.copy(alpha = 0.75f), HudSmallShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }
            .padding(horizontal = if (compact) 14.dp else 20.dp, vertical = if (compact) 8.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text.uppercase(), color = accent, style = MaterialTheme.typography.labelLarge)
    }
}

/** Fades and lifts its content into place after [delayMillis]; used for staggered screen entrances. */
@Composable
fun Reveal(delayMillis: Long, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(delayMillis)
        progress.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
    }
    Box(
        modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * 28.dp.toPx()
        },
    ) {
        content()
    }
}
