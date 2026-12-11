package com.nfcgo.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * NFC 波纹图标（点 + 三段圆弧）。
 * active 时才跑无限动画；静止态一次画完，不占用每帧重绘。
 */
@Composable
fun NfcWaves(modifier: Modifier = Modifier, active: Boolean = false, tint: Color) {
    if (active) {
        val transition = rememberInfiniteTransition(label = "nfc")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 3f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
            label = "phase",
        )
        WavesCanvas(modifier, tint) { i ->
            0.18f + 0.82f * (1f - (((phase - i) % 3f + 3f) % 3f) / 3f)
        }
    } else {
        WavesCanvas(modifier, tint) { 0.85f }
    }
}

@Composable
private fun WavesCanvas(modifier: Modifier, tint: Color, alphaOf: (Int) -> Float) {
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val cx = center.x - r * 0.28f
        val cy = center.y
        val strokeW = r * 0.15f

        drawCircle(tint, radius = r * 0.11f, center = Offset(cx, cy))
        for (i in 0..2) {
            val arcR = r * (0.34f + i * 0.24f)
            drawArc(
                color = tint.copy(alpha = alphaOf(i)),
                startAngle = -60f,
                sweepAngle = 120f,
                useCenter = false,
                topLeft = Offset(cx - arcR, cy - arcR),
                size = Size(arcR * 2f, arcR * 2f),
                style = Stroke(strokeW, cap = StrokeCap.Round),
            )
        }
    }
}

/** 简易钱包图标（底部导航用）。 */
@Composable
fun WalletGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val stroke = s * 0.08f
        drawRoundRect(
            color = tint,
            topLeft = Offset(s * 0.14f, s * 0.22f),
            size = Size(s * 0.72f, s * 0.56f),
            cornerRadius = CornerRadius(s * 0.14f, s * 0.14f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(s * 0.50f, s * 0.50f),
            end = Offset(s * 0.74f, s * 0.50f),
            strokeWidth = stroke * 0.9f,
            cap = StrokeCap.Round,
        )
    }
}

/** 读取状态光环：外圈虚线圆 + 内部 NFC 波纹。 */
@Composable
fun ReaderHalo(modifier: Modifier = Modifier, active: Boolean, tint: Color, ringColor: Color) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx()))
            drawCircle(
                color = ringColor,
                radius = size.minDimension / 2f - 2.dp.toPx(),
                style = Stroke(width = 2.5.dp.toPx(), pathEffect = dash),
            )
        }
        NfcWaves(Modifier.fillMaxSize().padding(44.dp), active = active, tint = tint)
    }
}

/** 攻击图标：准星（圆 + 十字）。 */
@Composable
fun AttackGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val stroke = s * 0.08f
        drawCircle(
            color = tint,
            radius = s * 0.30f,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawCircle(color = tint, radius = s * 0.06f)
        drawLine(tint, Offset(s * 0.5f, s * 0.04f), Offset(s * 0.5f, s * 0.26f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(s * 0.5f, s * 0.74f), Offset(s * 0.5f, s * 0.96f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(s * 0.04f, s * 0.5f), Offset(s * 0.26f, s * 0.5f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(s * 0.74f, s * 0.5f), Offset(s * 0.96f, s * 0.5f), stroke, StrokeCap.Round)
    }
}
