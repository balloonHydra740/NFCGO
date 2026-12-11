package com.nfcgo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch

/**
 * 交互动效工具箱：克制的按压反馈 + 轻量进度。
 *
 * 早先的「分段延迟入场 + 上下滑 + 长按回弹」在多个页面层层叠加，
 * 低端机上一进页面就是一串动画，观感臃肿且拖慢首帧。现在只保留
 * 一个即时可见的淡入和跟手的进度，不再做排队式入场。
 */

/** 按下轻微缩小、松开回弹。不消费事件，卡片 / 按钮原有的点击逻辑不受影响。 */
fun Modifier.pressFeedback(scaleDown: Float = 0.975f): Modifier = composed {
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    this
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                scope.launch { scale.animateTo(scaleDown, tween(90)) }
                waitForUpOrCancellation()
                scope.launch { scale.animateTo(1f, tween(130)) }
            }
        }
}

/**
 * 内容容器：入场动画已彻底移除，内容直接显示。
 *
 * 之前这里做「按 index 排队延迟 + 淡入」，一屏元素会依次冒出，观感拖沓。
 * 现在退化为普通 Box；`index` 仅为兼容旧调用点保留，不参与任何动画。
 */
@Composable
fun AnimatedSection(
    @Suppress("UNUSED_PARAMETER") index: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    androidx.compose.foundation.layout.Box(modifier) { content() }
}

/** 进度条平滑推进；时长短一点，写卡时才跟得上每块回调。 */
@Composable
fun animatedProgress(target: Float): Float =
    animateFloatAsState(
        targetValue = target.coerceIn(0f, 1f),
        animationSpec = tween(90),
        label = "progress",
    ).value
