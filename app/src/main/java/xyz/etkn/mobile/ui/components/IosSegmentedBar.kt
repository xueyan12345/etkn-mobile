package xyz.etkn.mobile.ui.components

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState

/**
 * 2026-12-05（iOS 圆角分段胶囊）**音乐页与探索页顶栏统一到同一套控件**。
 *
 * 之前两页各写一套：底色槽 `#E3E3E8`、选中块白底、9dp 圆角——
 * 圆角小、方框感重，和 App 其余部分的胶囊语言不一致。
 *
 * 这里改成 iOS `UISegmentedControl` 的形状：整条是完整胶囊，
 * 选中块是同样半径的胶囊并带 2dp 投影，沿着槽平滑滑动（弹簧曲线）。
 * 颜色按主题分两套，深色/纯黑主题下不会出现一块发白的底。
 */
@Composable
fun <T> IosSegmentedCapsule(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    fontSize: TextUnit = 14.sp,
) {
    if (items.isEmpty()) return
    val isDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val trackColor = if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    val thumbColor = if (isDark) Color(0xFF48484A) else Color.White
    val activeText = if (isDark) Color.White else Color(0xFF000000)
    val inactiveText = if (isDark) Color(0xFFAEAEB2) else Color(0xFF3C3C43)
    val dividerColor = if (isDark) Color(0x26FFFFFF) else Color(0x22000000)

    val selectedIndex = items.indexOf(selected).coerceAtLeast(0)
    BoxWithConstraints(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
            .padding(2.dp),
    ) {
        /**
         * 2026-12-06（分段条呼吸）**浮点索引 + 欠阻尼弹簧 + 液态微滴拉伸**。
         *
         * 原来用 animateDpAsState 直奔目标像素，没有回弹；现在按「浮点索引」驱动，
         * 位移与拉伸都从同一个值推导：
         * · dampingRatio 0.58 / stiffness 340 → 到位时轻轻过头再回弹
         * · 位移走到两格之间时（sin 峰值）横向拉长 10%、纵向压扁 5%，
         *   就是 iOS 液态玻璃那种「被拖着走」的形变
         */
        val slotWidth = maxWidth / items.size
        val slotPx = with(androidx.compose.ui.platform.LocalDensity.current) { slotWidth.toPx() }
        val animatedIndex by androidx.compose.animation.core.animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = 0.58f,
                stiffness = 340f,
            ),
            label = "segThumb",
        )
        Box(
            Modifier
                .graphicsLayer {
                    val stretch = kotlin.math.sin(
                        kotlin.math.PI * kotlin.math.abs(animatedIndex - kotlin.math.floor(animatedIndex)),
                    ).toFloat()
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                    translationX = slotPx * animatedIndex
                    scaleX = 1f + 0.10f * stretch
                    scaleY = 1f - 0.05f * stretch
                }
                .width(slotWidth)
                .fillMaxHeight()
                .shadow(2.dp, CircleShape, clip = false)
                .clip(CircleShape)
                .background(thumbColor),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { idx, item ->
                val sel = idx == selectedIndex
                // 未选中的两段之间画一条细分隔线（iOS 的分段控件就是这样）；
                // 紧邻选中块的那一侧不画，否则会和选中块的投影打架。
                if (idx > 0 && idx != selectedIndex && idx - 1 != selectedIndex) {
                    Box(
                        Modifier
                            .width(0.6.dp)
                            .height(14.dp)
                            .background(dividerColor),
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(item),
                        fontSize = fontSize,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) activeText else inactiveText,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 2026-12-05（圆形图标按钮）**与分段胶囊同一套底色与圆角**。
 *
 * 探索页/音乐页右侧的搜索、筛选原来是 40dp 方形浅底，
 * 和左边的胶囊不是一种形状。这里统一成 34dp 正圆。
 */
@Composable
fun IosCircleIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    content: @Composable () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val bg = if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
