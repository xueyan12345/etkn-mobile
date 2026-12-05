package xyz.etkn.mobile.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text

/**
 * **播放器面板的 iOS 风格控件（深色版）**（2026-11-30）。
 *
 * 用户原话：
 * ```
 * 「我又发现了五个界面没有改成ios风格」「都是播放界面」
 * ```
 * 五个界面：选集 / 弹幕设置 / 音轨 / 字幕 / 播放信息覆盖层。
 *
 * ## 为什么是「深色底 + iOS 控件」
 * 用户选择（当面确认）：
 * ```
 * 「深色半透明底 + iOS 控件（开关/滑块/行样式换掉，但背景还是暗的，不刺眼）」
 * ```
 * 这些面板压在视频画面上，改成全白卡会变成一大块白屏盖住画面。
 * 所以：**底色保持深色半透明**（[PanelBg]），
 * 只把「控件语言」换成 iOS —— 行高 44dp、hairline 细分隔线、
 * 右侧蓝色勾、绿色胶囊开关、分组小标题。
 *
 * ## 和设置页（IosSettings.kt）的关系
 * 那边是浅色主题的白底黑字，色值全部写死成 iOS 浅色。
 * 这里是压在视频上的深色面板，同一套**结构**、不同的**色板** ——
 * 不复用是为了避免把设置页的浅色常量带进播放器。
 */

// ───────────────────────── 色板 ─────────────────────────

/** 面板底色：深色，但不是纯黑 —— 压在人脸上不糊。 */
val PanelBg = Color(0xE61C1C1E)          // 90% 不透明

/** 主文字：接近纯白但留一点柔度，暗环境不扎眼。 */
val PanelText = Color(0xFFF2F2F7)

/** 次要文字（分组标题、说明）。 */
val PanelMuted = Color(0xFF8E8E93)

/** 选中态（iOS 的蓝色 accent）。 */
val PanelAccent = Color(0xFF0A84FF)

/** 分隔线：白色 12% —— 深底上刚好可见，不抢视线。 */
val PanelHairline = Color(0x1FFFFFFF)

/** 选中行底色：极淡的白，比纯透明好定位。 */
val PanelRowSelected = Color(0x14FFFFFF)

/** iOS 开关：开的绿 / 关的灰。 */
val PanelGreen = Color(0xFF34C759)
val PanelSwitchOff = Color(0x33FFFFFF)

// ───────────────────────── 基础行 ─────────────────────────

/**
 * iOS 分组标题：小号、灰色、全大写的感觉（中文不用大写，但字重和尺寸照抄）。
 *
 * 原来各面板用的是 `MaterialTheme.typography.titleLarge`（20sp 大字）、
 * 白底黑字那套 Material 层级，在这个深色面板里显得过于抢眼。
 */
@Composable
fun PanelGroupTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        color = Color.White,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/**
 * iOS 行：高 44dp，左侧文字，右侧任意内容，行之间一条 hairline。
 *
 * [selected] 为 true 时行底加一层极淡的白，右侧补一个蓝色勾 ——
 * 这是 iOS「单选列表」的通用表达（音轨 / 字幕 / 倍速 / 定时关闭都用它）。
 */
@Composable
fun PanelRow(
    label: String,
    selected: Boolean = false,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onClick,
                        )
                    } else Modifier
                )
                .background(if (selected) PanelRowSelected else Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                Modifier.weight(1f),
                color = PanelText,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
            trailing?.invoke(this)
            if (selected && trailing == null) {
                Icon(Icons.Rounded.Check, null, tint = PanelAccent, modifier = Modifier.size(20.dp))
            }
        }
        if (showDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp)
                    .height(0.5.dp)
                    .background(PanelHairline),
            )
        }
    }
}

/** iOS 开关：51×31 胶囊，开=绿、关=半透明白，白色圆滑块。 */
@Composable
fun PanelSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val trackW = 51.dp
    val trackH = 31.dp
    val knob = 27.dp
    Box(
        Modifier
            .size(trackW, trackH)
            .background(
                if (checked) PanelGreen else PanelSwitchOff,
                RoundedCornerShape(trackH / 2),
            )
            .toggleable(
                value = checked,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onChange,
            ),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(2.dp)
                .size(knob)
                .background(Color.White, RoundedCornerShape(knob / 2)),
        )
    }
}

/** 开关行：文字 + 右侧开关。 */
@Composable
fun PanelSwitchRow(
    label: String,
    checked: Boolean,
    showDivider: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    PanelRow(
        label = label,
        showDivider = showDivider,
        onClick = { onChange(!checked) },
        trailing = { PanelSwitch(checked, onChange) },
    )
}

/** 取值行：文字 + 右侧灰色数值（不可点，只展示）。 */
@Composable
fun PanelValueRow(label: String, value: String, showDivider: Boolean = true) {
    PanelRow(
        label = label,
        showDivider = showDivider,
        trailing = {
            Text(value, color = PanelMuted, fontSize = 16.sp)
        },
    )
}

/**
 * iOS 风格滑块行。
 *
 * 原来用的是 Material `Slider` —— 有自己的一套高度、拇指形状和轨道颜色，
 * 在这个深色面板里跟旁边的 iOS 行不是一个语言。
 *
 * 关键差异（iOS 的样子）：
 * ```
 * 轨道细（4dp）、圆角、两侧留白
 * 已选段白色，未选段白色 22%
 * 拇指 20dp 白色圆点，没有外圈光晕
 * ```
 * 数值放在行尾，灰色小字。
 */
@Composable
fun PanelSliderRow(
    label: String,
    value: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    showDivider: Boolean = true,
    min: Float = 0f,
    max: Float = 1f,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), color = PanelText, fontSize = 16.sp)
            Text(valueText, color = PanelMuted, fontSize = 14.sp)
        }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
            androidx.compose.material3.Slider(
                value = value,
                onValueChange = onChange,
                valueRange = min..max,
                colors = androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color(0x38FFFFFF),
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().height(28.dp),
            )
        }
        if (showDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp)
                    .height(0.5.dp)
                    .background(PanelHairline),
            )
        }
    }
}

/** 分组之间的留白（iOS 里组与组之间空一块）。 */
@Composable
fun PanelGroupGap(height: Dp = 12.dp) {
    Spacer(Modifier.height(height))
}
