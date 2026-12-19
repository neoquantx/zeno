package com.example.privateassistance.ui.hud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class HudIconKind { Core, History, Settings, Back, Forward, Shield, Trash, Check }

/** Line icons drawn in code so they share the HUD stroke weight instead of Material's filled style. */
@Composable
fun HudIcon(kind: HudIconKind, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val w = 1.6.dp.toPx()
        val stroke = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        when (kind) {
            HudIconKind.Core -> {
                drawCircle(tint, radius = s * 0.42f, style = stroke)
                drawCircle(tint.copy(alpha = 0.5f), radius = s * 0.28f, style = Stroke(w * 0.7f))
                drawCircle(tint, radius = s * 0.13f)
            }
            HudIconKind.History -> {
                drawCircle(tint, radius = s * 0.42f, style = stroke)
                drawLine(tint, p(0.5f, 0.5f), p(0.5f, 0.24f), w, StrokeCap.Round)
                drawLine(tint, p(0.5f, 0.5f), p(0.69f, 0.6f), w, StrokeCap.Round)
            }
            HudIconKind.Settings -> {
                drawCircle(tint, radius = s * 0.17f, style = stroke)
                for (i in 0 until 8) {
                    val a = (i * 45f) * (PI / 180f).toFloat()
                    val c = center
                    drawLine(
                        tint,
                        Offset(c.x + cos(a) * s * 0.29f, c.y + sin(a) * s * 0.29f),
                        Offset(c.x + cos(a) * s * 0.44f, c.y + sin(a) * s * 0.44f),
                        w,
                        StrokeCap.Round,
                    )
                }
            }
            HudIconKind.Back -> {
                drawPath(
                    Path().apply {
                        moveTo(s * 0.62f, s * 0.2f)
                        lineTo(s * 0.32f, s * 0.5f)
                        lineTo(s * 0.62f, s * 0.8f)
                    },
                    tint,
                    style = stroke,
                )
            }
            HudIconKind.Forward -> {
                drawPath(
                    Path().apply {
                        moveTo(s * 0.38f, s * 0.2f)
                        lineTo(s * 0.68f, s * 0.5f)
                        lineTo(s * 0.38f, s * 0.8f)
                    },
                    tint,
                    style = stroke,
                )
            }
            HudIconKind.Shield -> {
                drawPath(
                    Path().apply {
                        moveTo(s * 0.5f, s * 0.08f)
                        lineTo(s * 0.86f, s * 0.22f)
                        lineTo(s * 0.86f, s * 0.5f)
                        cubicTo(s * 0.86f, s * 0.72f, s * 0.7f, s * 0.86f, s * 0.5f, s * 0.94f)
                        cubicTo(s * 0.3f, s * 0.86f, s * 0.14f, s * 0.72f, s * 0.14f, s * 0.5f)
                        lineTo(s * 0.14f, s * 0.22f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(s * 0.35f, s * 0.5f)
                        lineTo(s * 0.46f, s * 0.61f)
                        lineTo(s * 0.66f, s * 0.4f)
                    },
                    tint,
                    style = stroke,
                )
            }
            HudIconKind.Trash -> {
                drawLine(tint, p(0.18f, 0.26f), p(0.82f, 0.26f), w, StrokeCap.Round)
                drawLine(tint, p(0.4f, 0.14f), p(0.6f, 0.14f), w, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(s * 0.26f, s * 0.26f)
                        lineTo(s * 0.31f, s * 0.86f)
                        lineTo(s * 0.69f, s * 0.86f)
                        lineTo(s * 0.74f, s * 0.26f)
                    },
                    tint,
                    style = stroke,
                )
            }
            HudIconKind.Check -> {
                drawPath(
                    Path().apply {
                        moveTo(s * 0.2f, s * 0.52f)
                        lineTo(s * 0.42f, s * 0.74f)
                        lineTo(s * 0.8f, s * 0.3f)
                    },
                    tint,
                    style = stroke,
                )
            }
        }
    }
}
