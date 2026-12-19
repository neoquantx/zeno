package com.example.privateassistance.ui.hud

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.privateassistance.ui.theme.Alert
import com.example.privateassistance.ui.theme.Arc
import com.example.privateassistance.ui.theme.Ice
import com.example.privateassistance.ui.theme.Teal
import com.example.privateassistance.ui.theme.Void
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class CoreMode { Idle, Listening, Thinking, Speaking, Error }

private const val DEG = (PI / 180.0).toFloat()

/**
 * Zeno's animated reactor core. All motion is driven by one frame clock so that state changes
 * accelerate/decelerate the rings smoothly instead of snapping between animation specs.
 *
 * @param level live microphone loudness in 0..1, only meaningful while [CoreMode.Listening].
 */
@Composable
fun ZenoCore(mode: CoreMode, modifier: Modifier = Modifier, level: Float = 0f) {
    val accent by animateColorAsState(
        targetValue = when (mode) {
            CoreMode.Thinking -> Teal
            CoreMode.Error -> Alert
            else -> Arc
        },
        animationSpec = tween(600),
        label = "accent",
    )
    val speed = animateFloatAsState(
        targetValue = when (mode) {
            CoreMode.Idle -> 0.35f
            CoreMode.Listening -> 0.9f
            CoreMode.Thinking -> 2.6f
            CoreMode.Speaking -> 1.2f
            CoreMode.Error -> 0.2f
        },
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "speed",
    )
    val intensity by animateFloatAsState(if (mode == CoreMode.Idle) 0.62f else 1f, tween(600), label = "intensity")
    val barsAlpha by animateFloatAsState(
        if (mode == CoreMode.Listening || mode == CoreMode.Speaking) 1f else 0f, tween(500), label = "bars",
    )
    val sweepAlpha by animateFloatAsState(if (mode == CoreMode.Thinking) 1f else 0f, tween(400), label = "sweep")
    val rippleAlpha by animateFloatAsState(if (mode == CoreMode.Speaking) 1f else 0f, tween(500), label = "ripple")
    val errorAlpha by animateFloatAsState(if (mode == CoreMode.Error) 1f else 0f, tween(300), label = "error")
    val smoothLevel by animateFloatAsState(
        targetValue = if (mode == CoreMode.Listening) level.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "level",
    )

    var phase by remember { mutableFloatStateOf(0f) }
    var clock by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                    // 3600 keeps every integer degrees-per-phase multiplier below seamless at wrap.
                    phase = (phase + dt * speed.value) % 3600f
                    clock = (clock + dt) % 3600f
                }
                last = now
            }
        }
    }

    Canvas(modifier.graphicsLayer()) {
        val r = size.minDimension / 2f
        val speak = rippleAlpha * (0.45f + 0.35f * sin(clock * 9f) * sin(clock * 2.3f))
        val energy = max(smoothLevel, speak)
        val flicker = 1f - errorAlpha * 0.35f * (0.5f + 0.5f * sin(clock * 40f))
        val a = intensity * flicker

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = (0.16f + 0.24f * energy) * a), Color.Transparent),
                center = center,
                radius = r,
            ),
            radius = r,
        )

        rotate(phase * 12f) { drawTicks(r, accent, a) }

        val ringR = r * 0.76f
        drawCircle(accent.copy(alpha = 0.12f * a), ringR, style = Stroke(1.dp.toPx()))
        rotate(-phase * 30f) {
            repeat(3) { k ->
                drawArcAt(ringR, k * 120f, 78f, accent.copy(alpha = 0.85f * a), 2.5.dp.toPx(), StrokeCap.Butt)
            }
        }
        rotate(phase * 50f) {
            repeat(6) { k ->
                drawArcAt(r * 0.68f, k * 60f, 22f, accent.copy(alpha = 0.4f * a), 1.2.dp.toPx(), StrokeCap.Butt)
            }
        }

        if (barsAlpha > 0.01f) {
            val base = r * 0.47f
            val barColor = accent.copy(alpha = 0.75f * barsAlpha * a)
            val barWidth = 2.dp.toPx()
            for (i in 0 until 48) {
                val ang = i * 7.5f * DEG
                val wobble = 0.55f + 0.45f * sin(i * 1.7f + clock * 7f)
                val len = r * (0.02f + 0.16f * energy * wobble)
                val cs = cos(ang)
                val sn = sin(ang)
                drawLine(
                    color = barColor,
                    start = Offset(center.x + cs * base, center.y + sn * base),
                    end = Offset(center.x + cs * (base + len), center.y + sn * (base + len)),
                    strokeWidth = barWidth,
                    cap = StrokeCap.Round,
                )
            }
        }

        if (sweepAlpha > 0.01f) {
            rotate(phase * 160f) {
                val sr = r * 0.58f
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.33f to accent.copy(alpha = 0.95f * sweepAlpha),
                        center = center,
                    ),
                    startAngle = 0f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = Offset(center.x - sr, center.y - sr),
                    size = Size(sr * 2f, sr * 2f),
                    style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        if (rippleAlpha > 0.01f) {
            repeat(3) { k ->
                val t = (clock * 0.55f + k / 3f) % 1f
                drawCircle(
                    color = accent.copy(alpha = (1f - t) * 0.5f * rippleAlpha),
                    radius = r * (0.38f + 0.55f * t),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }

        val breathe = 0.5f + 0.5f * sin(clock * 2.2f)
        val coreR = r * 0.30f * (1f + 0.05f * breathe + 0.14f * energy)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Ice.copy(alpha = 0.95f * a),
                0.55f to accent.copy(alpha = 0.9f * a),
                1f to accent.copy(alpha = 0f),
                center = center,
                radius = coreR,
            ),
            radius = coreR,
        )
        drawCircle(accent.copy(alpha = 0.55f * a), r * 0.36f, style = Stroke(1.dp.toPx()))
        rotate(-phase * 20f) {
            repeat(3) { k ->
                val ang = (k * 120f - 90f) * DEG
                val cs = cos(ang)
                val sn = sin(ang)
                drawLine(
                    color = Void.copy(alpha = 0.35f),
                    start = Offset(center.x + cs * coreR * 0.3f, center.y + sn * coreR * 0.3f),
                    end = Offset(center.x + cs * coreR * 0.72f, center.y + sn * coreR * 0.72f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

private fun DrawScope.drawTicks(r: Float, accent: Color, a: Float) {
    val major = 1.6.dp.toPx()
    val minor = 1.dp.toPx()
    for (i in 0 until 72) {
        val isMajor = i % 6 == 0
        val ang = i * 5f * DEG
        val inner = r * (if (isMajor) 0.86f else 0.895f)
        val outer = r * 0.93f
        val cs = cos(ang)
        val sn = sin(ang)
        drawLine(
            color = accent.copy(alpha = (if (isMajor) 0.55f else 0.22f) * a),
            start = Offset(center.x + cs * inner, center.y + sn * inner),
            end = Offset(center.x + cs * outer, center.y + sn * outer),
            strokeWidth = if (isMajor) major else minor,
        )
    }
}

private fun DrawScope.drawArcAt(
    radius: Float,
    start: Float,
    sweep: Float,
    color: Color,
    width: Float,
    cap: StrokeCap,
) {
    drawArc(
        color = color,
        startAngle = start,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width, cap = cap),
    )
}
