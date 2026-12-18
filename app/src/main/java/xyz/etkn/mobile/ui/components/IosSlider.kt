package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * iOS 风格滑块（2026-11-29，#255）。
 *
 * ## 为什么要抽成公共组件
 *
 * 用户原话：
 * ```
 * 「好像还有别的设置里边也有这种条，也是灰色的，你都需要改一下，
 *   统一变一下颜色，根据咱们现在整体的感觉，弄一个颜色条，
 *   反正不能是纯灰色的吧」
 * ```
 *
 * 之前只有设置页的「封面缩放倍率」一个地方是自绘的，
 * 探索页筛选、日志导出时长还都是 Material 默认 Slider ——
 * Material 的滑块是「饱和主色轨道 + 竖线拇指」，两套视觉混在一个 App 里。
 *
 * ## iOS 规格
 *
 * ```
 * 已走过部分   系统蓝 #007AFF
 * 未走过部分   浅灰   #E5E5EA
 * 圆点         白色，24dp，带极淡投影 + 0.5dp 描边
 * 轨道         4dp 高，圆角
 * 无刻度点
 * ```
 *
 * ## 实现方式
 *
 * 不用 Material Slider 的 `thumb` / `track` slot —— 那些在不同
 * Compose 版本上签名不一致（之前踩过 "None of the following candidates
 * is applicable" 的编译错）。这里叠一层完全透明的 Slider 只吃手势，
 * 视觉由 Canvas 自己画，跨版本稳定。
 */
@Composable
fun IosSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    height: Dp = 32.dp,
    accent: Color = Color(0xFF4F5D75),
) {
    // 2026-12-13 Canvas 的绘制 lambda 不是 @Composable，轨道色要在外面取。
    val trackColor = iosSeparatorColor()
    Box(modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2
            val trackH = 3.dp.toPx()
            val r = 1.5.dp.toPx()
            val inset = 12.dp.toPx()              // 两侧留出圆点半径
            val usable = (size.width - inset * 2).coerceAtLeast(1f)
            val span = valueRange.endInclusive - valueRange.start
            val frac = if (span > 0f) {
                ((value - valueRange.start) / span).coerceIn(0f, 1f)
            } else 0f

            // 未走过：浅灰（iOS systemGray5）
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(inset, cy - trackH / 2),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(r, r),
            )
            // 已走过：强调色（默认系统蓝）
            if (frac > 0f) {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(inset, cy - trackH / 2),
                    size = Size(usable * frac, trackH),
                    cornerRadius = CornerRadius(r, r),
                )
            }
            // 白色圆点：柔和投影 → 白色主体 → 0.5dp 细描边（白底上也能看清）
            val cx = inset + usable * frac
            drawCircle(Color(0x14000000), radius = 12.dp.toPx(), center = Offset(cx, cy + 1.dp.toPx()))
            drawCircle(Color.White, radius = 11.dp.toPx(), center = Offset(cx, cy))
            drawCircle(
                Color(0x0D000000),
                radius = 11.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(0.5.dp.toPx()),
            )
        }
        // 手势层：完全透明，只负责拖动
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * iOS 风格滑块（SliderState 版）——2026-11-29（#255）。
 *
 * 有些页面（探索筛选、日志导出）用的是 `remember { SliderState(...) }`，
 * 状态由外部持有。这个重载保持同样的视觉，只是把状态透传。
 */
@Composable
fun IosSlider(
    state: androidx.compose.material3.SliderState,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    height: Dp = 32.dp,
    accent: Color = Color(0xFF4F5D75),
    onValueChange: ((Float) -> Unit)? = null,
) {
    IosSlider(
        value = state.value,
        onValueChange = { onValueChange?.invoke(it); state.value = it },
        modifier = modifier,
        valueRange = valueRange,
        steps = steps,
        height = height,
        accent = accent,
    )
}
