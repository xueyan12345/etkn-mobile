package xyz.etkn.mobile.ui.screens.me

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.etkn.mobile.ui.theme.Etkn

/**
 * iOS 风格设置页组件（2026-11-29，#228）。
 *
 * 用户口径：
 *   「现在的 app 特别安卓风、谷歌风，感觉一点也不现代化，
 *    你看我给你发的那个就很苹果风格」
 *   「尤其是上面的这个椭圆大胶囊按钮我很不喜欢」
 *
 * ## 从 Material 换成 iOS 的五个关键差别
 *
 * ```
 * ① 分组：一个大 Surface 包所有 → 每组一张独立白卡（inset grouped）
 * ② 行高：padding 驱动的 48-56dp → 固定 44dp，视觉整齐
 * ③ 选项：横向 PillToggle 胶囊 → 一行「当前值 + ›」，点进去单选
 * ④ 分隔线：无 → 组内 0.5dp，从文字列开始缩进（不过图标）
 * ⑤ 开关：Material Switch → iOS 风格（开=绿，关=灰）
 * ```
 *
 * 这些都是**换掉组件实现**就能全局生效的，页面代码基本不动。
 */

// ── iOS 系统色 ──
private val IOSGroupBg = Color(0xFFF2F2F7)
private val IOSCard = Color(0xFFFFFFFF)
private val IOSLabel = Color(0xFF8A8A8E)
internal val IOSValue = Color(0xFF8A8A8E)
private val IOSChevron = Color(0xFFC7C7CC)
internal val IOSSeparator = Color(0xFFE5E5EA)
internal val IOSText = Color(0xFF000000)
private val IOSGreen = Color(0xFF34C759)
private val IOSSwitchOff = Color(0xFFE9E9EB)

/** 分组标题（卡片外，左缩进比卡片多 16dp）。 */
@Composable
internal fun IosGroupTitle(text: String, horizontal: Dp = Etkn.space.screen) {
    Text(
        text = text,
        fontSize = 13.sp,
        color = IOSLabel,
        modifier = Modifier.padding(horizontal = horizontal + 16.dp, vertical = 0.dp)
            .padding(top = 18.dp, bottom = 7.dp),
    )
}

/**
 * 一张 iOS 分组卡片。内部行之间自动画分隔线（缩进到文字列）。
 *
 * 用法和原来的 `SettingsGroup` 一样：`IosGroup { ...行... }`
 * 行组件用 [IosNavRow] / [IosSwitchRow] / [IosValueRow]。
 */
@Composable
internal fun IosGroup(
    horizontal: Dp = Etkn.space.screen,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = IOSCard,
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontal),
    ) {
        Column(content = content)
    }
}

/**
 * 卡片内的一行（44dp 高）。
 *
 * 分隔线由 [IosRows] 统一在行之间插入 —— 不能在行内部画，
 * 否则最后一行也会带一条线，看起来像被切掉一截。
 */
@Composable
private fun IosRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val base = Modifier.fillMaxWidth().heightIn(min = 44.dp)
    Row(
        modifier = (if (onClick != null) base.clickable(onClick = onClick) else base)
            // 分隔线画在自己底部：最后一行那条和卡片底边重合，看不出来
            .drawBehind {
                val y = size.height - 0.5.dp.toPx()
                drawLine(
                    color = IOSSeparator,
                    start = Offset(16.dp.toPx(), y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.5.dp.toPx(),
                )
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}


/** 行标签。 */
@Composable
private fun RowScope.IosLabelText(text: String) {
    Text(text, fontSize = 17.sp, color = IOSText, modifier = Modifier.weight(1f))
}

/** 右侧灰色数值。 */
@Composable
private fun IosValueText(text: String) {
    Text(text, fontSize = 17.sp, color = IOSValue, maxLines = 1)
}

/** 右侧箭头。 */
@Composable
internal fun IosChevron() {
    Text("›", fontSize = 22.sp, color = IOSChevron, modifier = Modifier.padding(start = 4.dp))
}

/** 分隔线（从文字列开始，缩进 16dp）。 */
@Composable
internal fun IosDivider() {
    Box(
        Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
            .background(IOSSeparator),
    )
}

/**
 * 「标签 —— 当前值 ›」行。点击进入子页。
 *
 * 取代原来的 `ChoiceRow`：不再把选项铺成横向胶囊，
 * 而是一行显示当前选中项，点开是单选列表（见 [IosChoiceSheet]）。
 */
@Composable
internal fun IosValueRow(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    IosRow(onClick = onClick) {
        IosLabelText(label)
        IosValueText(value)
        if (onClick != null) IosChevron()
    }
}

/** 「标签 —— ›」行，无当前值。 */
@Composable
internal fun IosNavRow(label: String, onClick: () -> Unit) {
    IosRow(onClick = onClick) {
        IosLabelText(label)
        IosChevron()
    }
}

/** 「标签 + 开关」行。 */
@Composable
internal fun IosSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    IosRow(onClick = { onChange(!checked) }) {
        IosLabelText(label)
        IosSwitch(checked = checked, onChange = onChange)
    }
}

/**
 * iOS 风格开关：开=绿，关=灰，滑块白色带阴影。
 *
 * 不用 Material3 的 Switch，因为它的轨道形状和颜色都是 Material 语言。
 */
@Composable
private fun IosSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val trackW = 51.dp
    val trackH = 31.dp
    val knob = 27.dp

    Box(
        Modifier
            .size(trackW, trackH)
            .background(
                if (checked) IOSGreen else IOSSwitchOff,
                RoundedCornerShape(trackH / 2),
            )
            .clickable(role = Role.Switch) { onChange(!checked) },
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.padding(2.dp).size(knob)
                .background(Color.White, RoundedCornerShape(knob / 2)),
        )
    }
}

/**
 * 单选弹窗（iOS 风格：一列选项 + 对勾）。
 *
 * 用来替代原来的横向胶囊：`ChoiceRow` → 点行弹出这个。
 */
@Composable
internal fun <T> IosChoiceSheet(
    title: String,
    options: List<T>,
    selected: T,
    name: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        title = { Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, option ->
                    if (i > 0) IosDivider()
                    Row(
                        Modifier.fillMaxWidth().height(44.dp)
                            .clickable(role = Role.RadioButton) {
                                onSelect(option); onDismiss()
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name(option), fontSize = 17.sp, modifier = Modifier.weight(1f))
                        if (option == selected) {
                            Text("✓", fontSize = 17.sp, color = Color(0xFF007AFF))
                        }
                    }
                }
            }
        },
    )
}

/** 设置页背景色（iOS grouped background）。 */
internal val IosSettingsBackground = IOSGroupBg

/**
 * 「我的」页用的行：彩色方块图标 + 标签 + 可选副标题 + ›。
 *
 * 2026-11-29（#232）新建。一级「我的」页原来是 Material `ListItem`，
 * 和二级 iOS 设置页两套语言，进出有色差割裂。现在统一走这里。
 *
 * 彩色方块是 iOS 设置最标志性的细节（每行左侧 29dp 圆角方块），
 * 颜色由调用方按分类给，全 App 保持一套低饱和色。
 */
@Composable
internal fun IosEntryRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    summary: String? = null,
    chipColor: Color? = null,
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    val chip = chipColor ?: IosChipColor(label)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .clickable(onClick = onClick)
            .drawBehind {
                val y = size.height - 0.5.dp.toPx()
                // 分隔线从图标右侧开始 —— 和 iOS 一致，不穿过彩色方块
                drawLine(
                    color = IOSSeparator,
                    start = Offset(44.dp.toPx() + 16.dp.toPx(), y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.5.dp.toPx(),
                )
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(29.dp).background(chip, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                icon, null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(label, fontSize = 17.sp, color = IOSText)
            if (summary != null) {
                Text(summary, fontSize = 13.sp, color = IOSValue, maxLines = 1)
            }
        }
        if (chevron) IosChevron()
    }
}

/**
 * 按标签给彩色方块一个稳定的颜色（不随主题变）。
 *
 * 规则：同一类功能用同一个色，全 App 一致 —— 这是「签名细节」，
 * 让用户扫一眼就知道「这行是播放」「那行是外观」。
 */
private fun IosChipColor(label: String): Color = when {
    label.contains("收藏") || label.contains("喜欢") -> Color(0xFFE8506B)   // 红粉
    label.contains("下载") || label.contains("缓存") -> Color(0xFF4BAE6E)   // 绿
    label.contains("外观") || label.contains("主题") -> Color(0xFF7C6BD6)   // 紫
    label.contains("播放") || label.contains("解码") -> Color(0xFF7C6BD6)   // 紫
    label.contains("媒体库") -> Color(0xFF4B8DD6)                            // 蓝
    label.contains("弹幕") || label.contains("字幕") -> Color(0xFF4BAE6E)   // 绿
    label.contains("更新") || label.contains("关于") -> Color(0xFF8E8E93)   // 灰
    label.contains("账号") || label.contains("设备") -> Color(0xFF4B8DD6)   // 蓝
    label.contains("日志") -> Color(0xFFD98E4B)                              // 橙
    else -> Color(0xFF8E8E93)
}
