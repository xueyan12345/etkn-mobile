package xyz.etkn.mobile.ui.components

import androidx.compose.ui.draw.alpha
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onGloballyPositioned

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
    /**
     * 2026-12-13 「手势操作」页需要「父开关关掉时整行置灰不可点」，
     * 这里加一个 enabled（默认 true，所有既有调用点行为不变）。
     */
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    /**
     * #403：**菜单用固定宽度**，不再测量。
     *
     * 之前用 `onGloballyPositioned` 测菜单宽度，但那个回调挂在菜单自己身上 ——
     * 首帧拿不到宽度（=0），算出的偏移等于整个行宽，菜单被推出屏幕；
     * 而测量与 offset 又互相影响，最终表现为「弹到左边、里面空白」。
     *
     * 固定 168dp：比行内最长的值（如「1200 秒」「显示按钮」）宽一点，
     * 够放下所有选项文字，也不至于占满屏。
     */
    var rowWidthPx by remember { mutableStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val menuWidth = 168.dp

    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { c -> if (rowWidthPx != c.size.width.toFloat()) rowWidthPx = c.size.width.toFloat() },
    ) {
        /** 置灰用 alpha 处理：不动字号/间距，和 iOS「不可用控件」观感一致。 */
        val rowAlpha = if (enabled) 1f else 0.4f
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { open = !open }
                .alpha(rowAlpha)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                fontSize = 17.sp,
                color = iosTextColor(),
                modifier = Modifier.weight(1f),
            )
            Text(
                value,
                fontSize = 17.sp,
                color = iosSecondaryColor(),
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            ChevronUpDown(open = open)
        }

        /**
         * 展开层：**浮在页面上的小窗**（2026-11-29 #379 第三版）。
         *
         * 用户第二个参考视频：
         * ```
         * 「点击之后人家这个相当于再上层弹出来了个小窗，咱们那个是下拉出来个弹窗，
         *   并且弹窗太大了，弹窗的大小要根据选项的内容决定高度啥的，
         *   咱们那个都快铺满屏幕了」
         * ```
         *
         * ## 上一版错在哪
         * 用 `Column` 塞在行下方 → ① 把下面所有行往下推 ② `fillMaxWidth()`
         * 撑满整行宽，看起来"快铺满屏幕"。
         *
         * ## 现在用 DropdownMenu
         * ```
         * · 真正的浮层，不参与父布局测量 → 下面的行完全不动
         * · 宽度 wrapContent（最长选项撑开）+ min 140dp → 不铺满
         * · 高度 wrapContent（项数决定）+ max 320dp → 内容多才滚动
         * · 白色 12dp 圆角 + 阴影，选中项左侧深色 ✓
         * ```
         * **为什么不用裸 `Popup`**：今天详情页把 DropdownMenu 换成
         * `Popup(focusable=true)` 后嵌在 Lazy 列表里，整页冻死点不动。
         * 设置页这些行同样在 LazyColumn 里，必须用 DropdownMenu。
         */
        /**
         * #382（待办 3）：**小窗必须从右边弹**。
         *
         * 用户原话：
         * ```
         * 「设置的小窗都跟你说了方向靠反了，不得点哪在哪弹出小窗吗，弹对面区是啥意思？」
         * 「我在右边的位置点不应该在右边的那个点的位置弹出吗，咋敢左边去了」
         * ```
         *
         * `DropdownMenu` 默认把菜单**左边缘对齐触发行左边缘**，
         * 所以点右侧的「1200 秒」时，小窗从屏幕左边冒出来 —— 方向是反的。
         *
         * 系统不给「右对齐」参数，用 `offset` 把菜单整体右移：
         * ```
         * 位移 = 行宽 - 菜单宽
         * ```
         * 菜单宽用 `onGloballyPositioned` 实测（宽度由内容决定，不能预设）。
         * 这样小窗右边缘贴行右边缘 = 「点在右边、从右边弹」。
         */
        /**
         * **位置：贴着触发行右下角弹出**（2026-11-30 修「弹到左边去了」）。
         *
         * 用户原话：
         * ```
         * 「弹出的位置不是在点开的位置，是在左边，正常不应该就跟着它下边吗」
         * ```
         *
         * ## 上一版错在哪
         * 我在 `DropdownMenu` 的 `modifier` 上加了
         * `.offset(x = 行宽 - 菜单宽)` 想让它右对齐。两个问题：
         * ```
         * ① 首帧 menuWidthPx 还是 0 → offset = 整个行宽 → 菜单被推到右侧屏外
         * ② DropdownMenu 内部自己管定位，外层再 offset 会与它的计算打架 →
         *    最终落到屏幕左边（用户看到的现象）
         * ```
         *
         * ## 现在
         * 用 `DropdownMenu` 官方的 `offset: DpOffset` 参数：
         * ```
         * offset = DpOffset(x = 行宽 - 菜单宽, y = 0)
         * ```
         * 这个偏移是**叠加在系统定位之上**的，不会把它推到屏外；
         * 而 x 用 `coerceAtLeast(0)` 保证首帧（菜单宽未知）时不会往左跑。
         * 去掉 `clip`：`containerColor` + `shape` 已经由组件本身处理圆角，
         * 外层再 clip 会把子内容裁掉（这也是「菜单里一片空白」的原因之一）。
         */
        if (enabled) DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(menuWidth),
            offset = androidx.compose.ui.unit.DpOffset(
                // 右对齐到行尾：行宽 - 菜单固定宽度；首帧行宽未知时给 0（左对齐，不会跑到屏外）
                x = with(density) { (rowWidthPx - menuWidth.toPx()).coerceAtLeast(0f).toDp() },
                y = 0.dp,
            ),
            containerColor = iosCardColor(),
            shape = RoundedCornerShape(12.dp),
        ) {
            /**
             * **必须有高度上限**（2026-11-30 修「点设置直接闪退」）。
             *
             * 上一版把 `heightIn(max = 320.dp)` 删了，只剩 `verticalScroll` ——
             * **`verticalScroll` 要求有界高度约束**，在 `DropdownMenu` 的测量里
             * 高度是无界的 → 测量无限展开 → 直接崩溃（整 App 闪退）。
             *
             * 现在恢复上限，但**不用固定 320dp**，而是按项数算：
             * ```
             * 每项 44dp，最多 6 项可见，超过就滚动
             * ```
             * 这样既给了有界高度（不崩），也不会像原来那样固定 320 把内容压没。
             */
            Column(
                Modifier
                    .heightIn(max = (options.size.coerceAtMost(6) * 44).dp)
                    .verticalScroll(rememberScrollState()),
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
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 选中项：左侧一个深色 ✓
                        Box(Modifier.widthIn(min = 14.dp)) {
                            if (selected) {
                                Text(
                                    "✓",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = iosTextColor(),
                                )
                            }
                        }
                        Text(
                            option,
                            fontSize = 17.sp,
                            color = iosTextColor(),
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
