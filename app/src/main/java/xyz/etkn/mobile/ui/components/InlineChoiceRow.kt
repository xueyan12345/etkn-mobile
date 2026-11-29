package xyz.etkn.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置页「值 + 上下箭头」的触发行 —— 展开选项**内联挂在行下面**，不是弹对话框。
 *
 * 2026-11-29（#375）按用户提供的参考视频改：
 * ```
 * 「设置的界面有好多类似于这种选项。现在的处理方式是点开这个选项，
 *   在上层中间弹出了一个对话框，效果不好，你按照视频的方式，
 *   把这种带选项的都做成这种形式。它的选项最右边有一个上下的小箭头，
 *   那个小箭头也按它的一模一样给咱们那个加上」
 * ```
 *
 * ## 参考视频实测（逐帧）
 * ```
 * 触发行：左标签 17sp 黑 / 右值 17sp 灰 / 值右侧一个浅灰「上下双箭头」
 * 展开态：白色圆角浮层紧贴在**该行下方**，不是屏幕中央的对话框
 *         覆盖住下面的内容，带轻微阴影
 *         每个选项一行，选中的那项**左侧**有一个深色 ✓
 *         收起：白层消失，行恢复原样
 * ```
 *
 * ## 和原来的差别
 * ```
 * 旧：IosChoiceDialog —— 屏幕中央白卡弹窗 + 遮罩，每次改一个值要弹整块
 * 新：InlineChoiceRow —— 就地展开，只有触发行下面那一小块，操作路径更短
 * ```
 *
 * 这两个组件都保留：真正的「模态确认」（如退出登录）仍用对话框，
 * 单纯的「选一个值」用这个。
 */
@Composable
fun InlineChoiceRow(
    label: String,
    value: String,
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                fontSize = 17.sp,
                color = Color(0xFF000000),
                modifier = Modifier.weight(1f),
            )
            Text(
                value,
                fontSize = 17.sp,
                color = Color(0xFF8E8E93),
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            ChevronUpDown(open = open)
        }

        if (open) {
            /**
             * 展开层：紧贴触发行下方。
             *
             * 只做「左侧缩进 + 白色圆角 + 轻阴影」，不再铺满整宽 ——
             * 参考视频里它是一个比整行窄一点的浮层，视觉上"从这一行长出来"。
             */
            Column(
                Modifier
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .shadow(6.dp, RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White),
            ) {
                options.forEachIndexed { index, option ->
                    val selected = index == selectedIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPick(index)
                                open = false
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 选中项：左侧一个深色 ✓（参考视频里就是对勾，不是右侧）
                        Box(Modifier.widthIn(min = 14.dp)) {
                            if (selected) {
                                Text(
                                    "✓",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF000000),
                                )
                            }
                        }
                        Text(
                            option,
                            fontSize = 16.sp,
                            color = Color(0xFF000000),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 「上下双箭头」图标 —— 与参考视频一致。
 *
 * 两个小尖角上下堆叠，浅灰色，没有圆圈/方框底。
 * 手绘而不是用 `Icons.Rounded.UnfoldMore`：
 * 后者两个三角之间间距更大、三角更宽，和参考里的细窄样式对不上。
 *
 * 展开时整体翻转 180°（视觉上变成「收起」暗示）。
 */
@Composable
private fun ChevronUpDown(open: Boolean) {
    val tint = Color(0xFFC7C7CC)
    androidx.compose.foundation.Canvas(
        Modifier
            .width(10.dp)
            .height(16.dp)
            .rotate(if (open) 180f else 0f),
    ) {
        val w = size.width
        val h = size.height
        val stroke = 1.4.dp.toPx()
        val chevronH = h * 0.26f
        val gap = h * 0.12f
        // 上箭头
        drawPath(
            androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.1f, gap + chevronH)
                lineTo(w * 0.5f, gap)
                lineTo(w * 0.9f, gap + chevronH)
            },
            color = tint,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
        // 下箭头
        drawPath(
            androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.1f, h - gap - chevronH)
                lineTo(w * 0.5f, h - gap)
                lineTo(w * 0.9f, h - gap - chevronH)
            },
            color = tint,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
    }
}
