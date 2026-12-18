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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.compose.ui.draw.clip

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

/**
 * 2026-12-02（#345）**深色主题适配**（用户口径：「主题显示这两个功能都不好使」）。
 *
 * 根因：设置页所有颜色都是写死的浅色常量（0xFFF2F2F7 / 0xFFFFFFFF / 0xFF000000），
 * 切到深色后 `EtknTheme` 换了配色方案，但这里仍用常量画背景和文字 → 整页还是白的。
 *
 * 下面几个 `@Composable` 函数按当前深浅返回对应色；渲染入口
 * （IosGroup / IosNavRow 等）改成调用它们即可，其它页面不用动。
 */
/**
 * 2026-12-13 **改用 tokens.isDark 判定**。
 *
 * 原来读 `LocalSettings.current.themeMode`，但播放器等页面是用
 * `EtknTheme(forceDark = true)` 直接压深色的 —— 那里 Settings 本身可能还是浅色，
 * 于是这些页面上的 iOS 组件仍然出浅色，形成「黑底白卡」。
 *
 * `Etkn.tokens.isDark` 是主题实际渲染出来的深浅，forceDark 也包含在内，是唯一可靠来源。
 */
@Composable
internal fun iosDark(): Boolean = xyz.etkn.mobile.ui.theme.Etkn.tokens.isDark

/**
 * 2026-12-13（第 2 版）**接到 5 选 1 色板**。
 *
 * 原来这组函数只有「深色 / 浅色」两套写死值，
 * 现在四种深色各有不同的背景/卡片/搜索框/分割线，
 * 一律从 `Etkn.tokens` 暴露的当前主题取 —— 见 [EtknTokens.palette]。
 *
 * 取不到 palette 时（理论上不会）退回按 isDark 两套值，保证不崩。
 */
@Composable
internal fun iosPalette(): xyz.etkn.mobile.data.settings.ThemeMode =
    xyz.etkn.mobile.ui.theme.Etkn.tokens.palette

@Composable
internal fun iosBgColor(): Color =
    Color(iosPalette().bg.toInt())

@Composable
internal fun iosCardColor(): Color =
    Color(iosPalette().card.toInt())

/** 搜索框 / 输入框底。 */
@Composable
internal fun iosFieldColor(): Color =
    Color(iosPalette().field.toInt())

@Composable
internal fun iosTextColor(): Color = if (iosDark()) Color(0xFFFFFFFF) else Color(0xFF000000)

@Composable
internal fun iosSecondaryColor(): Color = if (iosDark()) Color(0xFF98989F) else Color(0xFF8A8A8E)

@Composable
internal fun iosSeparatorColor(): Color =
    Color(iosPalette().sep.toInt())

/** 强调色：深色用 iOS 深色蓝 #0A84FF，浅色用 #007AFF。 */
@Composable
internal fun iosBlueColor(): Color = if (iosDark()) Color(0xFF0A84FF) else Color(0xFF007AFF)

/** 弹窗/卡片拖拽条。 */
@Composable
internal fun iosGrabberColor(): Color = if (iosDark()) Color(0xFF48484A) else Color(0xFFD1D1D6)

// ── iOS 系统色 ──
/** 次要文字色（设置行右侧的值）。其它文件也在用，保留常量名。 */
/**
 * 2026-12-13 次要文字色改为 `@Composable get()`：
 * 原来是顶层 val 写死浅灰 #8A8A8E，深色主题下压在 #000000 上偏暗。
 */
internal val IOSValue: Color @Composable get() = iosSecondaryColor()
private val IOSGroupBg = Color(0xFFF2F2F7)
private val IOSCard = Color(0xFFFFFFFF)
@Composable internal fun iosText(): Color = iosTextColor()
private val IOSGreen = Color(0xFF34C759)
/** 开关关闭态轨道色：深色 #39393D / 浅色 #E9E9EB。 */
@Composable private fun iosSwitchOff(): Color = if (iosDark()) Color(0xFF39393D) else Color(0xFFE9E9EB)

/**
 * 分组标题（卡片外，左缩进比卡片多 16dp）。
 *
 * @param first 是否是页面里的第一组。
 *   2026-11-29（#296）：第一个分组不需要"和上一组隔开"的 18dp，
 *   只留 8dp 呼吸空间。用户报「二级菜单头顶空白太大」与
 *   「我的页收藏上面空白比设置的大」都是这个 18dp 在第一组上多垫出来的。
 *   不直接改公共 top 值，否则组间距会一起变紧。
 */
@Composable
internal fun IosGroupTitle(
    text: String,
    horizontal: Dp = Etkn.space.screen,
    first: Boolean = false,
) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = iosSecondaryColor(),
        modifier = Modifier.padding(horizontal = horizontal + 16.dp, vertical = 0.dp)
            /**
             * 2026-12-02（#345）**所有分组标题的上边距必须一致**（用户口径）。
             *
             * 用户原话：「这三处不一样大」（圈出「收藏」「设置」「其它」）
             *
             * 原来 `first` 走 10dp、其余走 46dp，差了 4 倍多 ——
             * 截图上「收藏」几乎贴着搜索框，而「设置」「其它」离上一张卡片很远。
             *
             * 现在统一 18dp；`first` 参数保留（调用方还在传），但不再影响间距。
             */
            .padding(top = 18.dp, bottom = 10.dp),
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
        /**
         * 2026-11-29（#239）**圆角统一到 10dp 并强制裁剪**。
         *
         * 用户说「感觉咱们这不像是一套的东西」—— 其中一条是圆角对不上：
         * 一级页旧 `SettingsGroup` 也是 10dp，但行内分隔线画到了卡片最底部、
         * 最后一行还多一条线，视觉上像「没收边」的表格。
         *
         * iOS 的分组卡片：10dp 圆角（`insetGrouped` 用的是 10pt）、
         * 内容被裁在圆角内、**最后一行没有分隔线**。
         */
        // #316：参考图量出卡片圆角 44px @2x = 22dp；原 10dp 偏小，看着生硬
        shape = RoundedCornerShape(22.dp),
        color = iosCardColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontal).clip(RoundedCornerShape(22.dp)),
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
    /**
     * 是否在行底部画分隔线。
     *
     * 默认 true —— 设置页所有卡片一直是这个行为，不能动。
     * 缓存卡改成「每行之间用 IosDivider() 显式插入」的模式，
     * 那些行传 false，避免双重线。
     */
    showDivider: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    /**
     * 2026-11-29（#349）**行高与分隔线统一**。
     *
     * 用户原话：
     * ```
     * 「预加载项和内存缓存我的意思是他们不要主次关系，都是主标题，
     *   不要副标题矮一头，就是所有的都变成主标题的样式，左边对齐，中间加横线」
     * ```
     *
     * ## 原来"矮一头"的两个原因
     * 1. **垂直间距不同**：这里只有 `heightIn(min = 44.dp)` 没有垂直 padding，
     *    文字靠 44dp 最小高度撑开；而 `NumberRow` 是 `padding(vertical = 14.dp)`，
     *    内容高 24dp + 28dp = 52dp。两种行混排，开关行明显矮一截。
     * 2. **左边距不同**：这里是 16dp，`NumberRow` 用 `ROW_INSET = 20dp`，
     *    同一张卡里左边框对不齐。
     *
     * ## 现在
     * ```
     * · 统一 padding(horizontal = 16.dp, vertical = 14.dp)
     * · 统一 heightIn(min = 44.dp) 作下限（内容更高时自然撑开）
     * · 分隔线由调用处 IosDivider() 显式插入，这里不再自己画
     *   （自己画的话最后一行也会带线，贴到卡片底边）
     * ```
     */
    val base = Modifier.fillMaxWidth()
    // drawBehind 的 lambda 不是 @Composable 上下文，颜色必须先取出来
    val sepColor = iosSeparatorColor()
    Row(
        modifier = (if (onClick != null) base.clickable(onClick = onClick) else base)
            .then(
                if (showDivider) {
                    Modifier.drawBehind {
                        val y = size.height - 0.5.dp.toPx()
                        drawLine(
                            color = sepColor,
                            start = Offset(16.dp.toPx(), y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.5.dp.toPx(),
                        )
                    }
                } else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}


/** 行标签。 */
@Composable
private fun RowScope.IosLabelText(text: String) {
    Text(text, fontSize = 17.sp, color = iosText(), modifier = Modifier.weight(1f))
}

/** 右侧灰色数值。 */
@Composable
private fun IosValueText(text: String) {
    Text(text, fontSize = 17.sp, color = iosSecondaryColor(), maxLines = 1)
}

/** 右侧箭头。 */
@Composable
internal fun IosChevron() {
    Text("›", fontSize = 22.sp, color = iosSecondaryColor(), modifier = Modifier.padding(start = 4.dp))
}

/** 分隔线（从文字列开始，缩进 16dp）。 */
@Composable
internal fun IosDivider() {
    Box(
        Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
            .background(iosSeparatorColor()),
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
internal fun IosSwitchRow(
    label: String,
    checked: Boolean,
    /** 见 [IosRow] 的 showDivider；缓存卡用自己的 IosDivider() 所以传 false。 */
    showDivider: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    IosRow(onClick = { onChange(!checked) }, showDivider = showDivider) {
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
internal fun IosSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val trackW = 52.dp
    val trackH = 26.dp
    val knobW = 30.dp
    val knobH = 22.dp
    val activeColor = if (iosDark()) Color(0xFF7E8FA6) else Color(0xFF4F5D75)

    Box(
        Modifier
            .size(trackW, trackH)
            .background(
                if (checked) activeColor else iosSwitchOff(),
                RoundedCornerShape(trackH / 2),
            )
            .clickable(role = Role.Switch) { onChange(!checked) },
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.padding(2.dp).size(knobW, knobH)
                .background(Color.White, RoundedCornerShape(knobH / 2)),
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
    /**
     * 2026-11-29（#263）**从 Material AlertDialog 换成 iOS 卡片**。
     *
     * 用户发来主题选择的截图说：「主题这个菜单选项也是老安卓风」。
     *
     * 原来是 `AlertDialog` + 自绘的选项列 —— 内容对，但外壳是 Material：
     * 圆角 28dp、标题左对齐、宽度贴边、背景带主题色相。
     *
     * 现在用公共的 [IosChoiceDialog]：
     * ```
     * 270dp 宽 / 14dp 圆角 / 纯白
     * 标题 13sp 灰字居中
     * 选项 44dp 高、选中项右侧蓝色 ✓
     * 底部"取消"17sp 蓝色
     * ```
     * 这是 iOS UIActionSheet 的标准样子。
     */
    val labels = options.map(name)
    val selIndex = options.indexOfFirst { it == selected }
    xyz.etkn.mobile.ui.components.IosChoiceDialog(
        title = title,
        options = labels,
        selectedIndex = selIndex,
        onPick = { idx ->
            options.getOrNull(idx)?.let(onSelect)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 设置页背景色（iOS grouped background）。 */
/**
 * 全 App 通用背景（首页/探索/连接页都在用，**不能改名**）。
 * 深色主题下由 [IOSGroupBgLight] 换成更暗的值。
 */
/**
 * 2026-12-13 写死浅色常量**仅供非 @Composable 场景兜底**。
 *
 * 页面背景一律改用 `iosBgColor()`（读得到主题深浅）。
 * 这里保留名字是为了不让其它引用一下子全断，但新代码不要再用它。
 */
internal val IosSettingsBackground = Color(0xFFF2F2F7)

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
    /** 组内最后一行不画分隔线（iOS 的分组卡片就是这样收底的）。 */
    isLast: Boolean = false,
    /**
     * 标签文字颜色。默认黑色；「退出登录」这类危险操作用红色。
     *
     * 2026-11-29（#283）：之前这个信息在 `MeScreen.Entry` 里被静默丢弃，
     * 导致「退出登录」显示成普通蓝色图标，无法和正常入口区分。
     */
    textColor: Color? = null,
    onClick: () -> Unit,
) {
    /**
     * 2026-12-04（#373）**方块底色改成上浅下深的微渐变**。
     *
     * 参考图（iOS SF Symbols 那套）的图标底不是纯色，而是自上而下略深的
     * 竖向渐变，看起来有轻微立体感、不呆板。
     * 纯色在小尺寸下会显得"贴"在卡片上，渐变能把它"托"起来。
     */
    /**
     * 2026-12-18 用户口径：去掉高饱和彩虹色块，改为克制的低饱和淡底 + 单色图标；
     * 仅「退出 / 删除」保留柔和红色。方块尺寸/圆角/图标大小全部不变。
     */
    val isDanger = label.contains("退出") || label.contains("删除")
    val chipBg = if (chipColor != null) {
        chipColor.copy(alpha = 0.12f)
    } else if (isDanger) {
        Color(0xFFE5484D).copy(alpha = 0.12f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val iconTint = if (chipColor != null) {
        chipColor
    } else if (isDanger) {
        Color(0xFFE5484D)
    } else {
        Color(0xFF4F5D75)
    }
    // drawBehind 的 lambda 不是 @Composable 上下文，颜色必须先取出来
    val sepColor2 = iosSeparatorColor()
    Row(
        // #316：行高按参考图 113px @2x = 56dp（原 44dp 偏挤）
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .drawBehind {
                if (isLast) return@drawBehind          // 组内最后一行不画线
                val y = size.height - 0.5.dp.toPx()
                // 分隔线从图标右侧开始 —— 和 iOS 一致，不穿过彩色方块
                drawLine(
                    color = sepColor2,
                    start = Offset(16.dp.toPx() + 30.dp.toPx() + 14.dp.toPx(), y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.5.dp.toPx(),
                )
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        /**
         * 2026-11-29（#281）**彩色方块放大，颜色才"够看"**。
         *
         * 用户原话：
         *   「我总觉得你做的那个我的页里面的那些小图标彩色的
         *     没有人家那个看着好看呢」
         *
         * 色值本身已经是苹果系统色（#FF2D55 / #34C759 / #AF52DE …），
         * 问题不在颜色，在**面积**：
         * ```
         * 原来 29dp 方块 + 18dp 图标 + 7dp 圆角
         * 苹果「设置」实际是 29×29，但那是配合 44dp 行的比例；
         * 参考图里图标占行高约 60-70%，色块更饱满、更像 App 图标
         * ```
         * 现在：
         * ```
         * 方块 29 → 34dp（更饱满）
         * 圆角 7 → 9dp（保持视觉上的连续圆角比例）
         * 图标 18 → 20dp
         * 行上下 padding 6 → 8dp（给大图标留空间，44dp 最小高度不变）
         * 分隔线起点跟着 34+16 调整，不再错位
         * ```
         */
        Box(
            /**
             * #339：**方块回到 34dp，圆角保持 10dp**。
             *
             * 用户原话：
             * ```
             * 「设置页的尺寸方块，你给我恢复成34，我啥时候说改设置页的尺寸方块了」
             * 「圆角保持10吧」
             * ```
             * 41dp 是我从参考图量出来的（82px @2x），不是用户要求的，属于我自己加的改动。
             * 现在尺寸回 34dp，圆角按用户选择保持 10dp（比原来的 9dp 稍圆一点）。
             * 图标 25dp 不变。
             */
            /**
             * 2026-12-04（#373）**方块 30dp / 圆角 8dp / 图标 17dp**。
             *
             * 用户要求对齐参考图（iOS SF Symbols）的精致度：
             * 小一号的方块 + 更细的矢量图标，比原来 36dp 大色块更"精致"。
             * 图标 17dp / 方块 30dp ≈ 57%，接近参考图的比例。
             */
            Modifier.size(30.dp).background(chipBg, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                imageVector = sfIconFor(label) ?: icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            // #283：危险操作（退出登录）用传入的红色，其余用标准黑
            Text(label, fontSize = 17.sp, color = textColor ?: iosText())
            if (summary != null) {
                Text(summary, fontSize = 13.sp, color = iosSecondaryColor(), maxLines = 1)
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
    /**
     * 2026-11-29（#239）**配色换成苹果原生色板的高饱和版**。
     *
     * 用户原话：
     *   「首先那小图标的颜色就没有人家的鲜艳」
     *   「你弄的那个小图标就感觉阴死阳活的」
     *
     * 上一版我用的是自己调的"低饱和"色（#4BAE6E / #7C6BD6 …），
     * 每个都往灰里压了一档，看着发闷、没有生命力。
     * 参考图用的是 iOS 系统 App 图标那套原色：
     *   红 #FF3B30、橙 #FF9500、黄 #FFCC00、绿 #34C759、
     *   青 #32ADE6、蓝 #007AFF、紫 #AF52DE、粉 #FF2D55、灰 #8E8E93
     * 这些是苹果系统色，饱和度本来就高，直接用就对。
     */
    /**
     * 2026-11-29（#284）**降一档饱和度，找中间值**。
     *
     * 用户三个阶段的反馈（都记录在案，别再走回头路）：
     * ```
     * ① 「那小图标的颜色就没有人家的鲜艳」「阴死阳活的」
     *    → 从自调低饱和色抬到苹果系统色原值（#FF2D55 等满饱和）
     * ② 「对比度太高了，太亮了，太艳了有点」
     *    → 现在这版：满饱和确实过头
     * ```
     *
     * 所以取**中间值**：把苹果系统色往深、往灰各压一档（约 -18% 亮度、
     * 略降饱和），既保留识别度，又不会在浅灰页面上"跳"。
     * 对应 iOS 系统设置里那套图标色其实也不是满饱和 ——
     * 它在小白块上是偏沉稳的（如 #E8633E / #2FA25B / #9A6BD1）。
     */
    /**
     * 2026-11-29（#291）**恢复成用户认可的那一版配色**。
     *
     * 用户原话：「我的那个图标颜色不好看，你还是给我恢复成，
     *            我说半死不活（阴死阳活）那个版本吧」
     *
     * 三版配色走了一圈（记录在案，别再重算第四套）：
     * ```
     * ① 本版这组自调低饱和色  → 用户：「阴死阳活的」（这是他要恢复的）
     * ② 苹果系统满饱和色      → 用户：「太亮了、太艳了、对比度太高」
     * ③ 我压一档的中间值      → 用户：「还是不好看，恢复成①」
     * ```
     * 色值从 git 历史 49c4f1b 原样取回，不重新设计。
     */
    /**
     * 2026-11-29（#308）**整体恢复 v1.28.2**（尺寸 + 配色都回那一版）。
     *
     * 用户原话：「我的页那些设置图标也恢复到1.28.2版本」
     *           「没事，图标就是恢复到1.28.2」
     *
     * 明确确认了连配色一起回 —— 即便这一版是苹果系统满饱和色
     * （中间我一度按"太艳"的反馈降过饱和，用户现在要求回到这一版）。
     * 尺寸：34dp 方块 / 20dp 图标 / 9dp 圆角 / 行内边距 6dp。
     */
    /**
     * 2026-11-29（#334）**对比度整体降 5%**。
     *
     * 用户原话：「对比度稍微有一点点高，整体都调低5%」
     *
     * 白图标压在色块上，要降对比度就是让色块**变浅**（不是变深）。
     * 以下色值用二分法反解 HSL 明度，使 WCAG 对比度精确等于原来的 0.95 倍
     * （原来 3.65 → 3.46、5.65 → 5.34、1.51 → 1.43 …），
     * 色相与饱和度保持不变，肉眼只感觉"柔和一点"。
     */
    label.contains("收藏") || label.contains("喜欢") -> Color(0xFFFF3C61)   // systemPink
    label.contains("下载") -> Color(0xFF3ACC5F)                              // systemGreen
    label.contains("外观") || label.contains("主题") -> Color(0xFFB258DF)   // systemPurple
    label.contains("播放") || label.contains("解码") -> Color(0xFF0B80FF)   // systemBlue
    label.contains("媒体库") -> Color(0xFFFF9D12)                            // systemOrange
    label.contains("弹幕") || label.contains("字幕") -> Color(0xFFFF483D)   // systemRed
    label.contains("关于") || label.contains("更新") -> Color(0xFF3DB2E7)   // systemCyan
    label.contains("账号") || label.contains("设备") -> Color(0xFF5C5BD7)   // systemIndigo
    label.contains("日志") || label.contains("诊断") -> Color(0xFFFFD426)   // systemYellow
    label.contains("搜索") -> Color(0xFF929297)                              // systemGray
    /**
     * 2026-11-29（#283）：**危险操作用红**。
     *
     * 「退出登录」原来不在任何关键词里 → 落到兜底蓝 #007AFF，
     * 和「外观」「播放」这些普通入口一个色，看不出是危险操作。
     */
    label.contains("退出") || label.contains("删除") -> Color(0xFFFF483D)   // systemRed
    else -> Color(0xFF0B80FF)
}

/**
 * 2026-12-04（#373）**彩色方块的竖向微渐变**（上浅下深）。
 *
 * 与 [IosChipColor] 的区别只在于「一层色」变「两层色」：
 * 色相完全相同，只是顶部 +8% 亮度、底部 -8% 亮度。
 * 小尺寸下纯色会贴平，渐变能托出一点体积感。
 *
 * 关键词与 [IosChipColor] 保持一致（两处要同步改）。
 */
private fun iosChipBrush(label: String): Brush {
    val (top, bottom) = when {
        label.contains("收藏") || label.contains("喜欢") -> Color(0xFFFF5C80) to Color(0xFFFF2D55)
        label.contains("下载") -> Color(0xFF5AD978) to Color(0xFF28B94E)
        label.contains("外观") || label.contains("主题") -> Color(0xFFC774F0) to Color(0xFFA044D4)
        label.contains("播放") || label.contains("解码") -> Color(0xFF3699FF) to Color(0xFF006EE6)
        label.contains("媒体库") -> Color(0xFFFFB240) to Color(0xFFF08800)
        label.contains("弹幕") || label.contains("字幕") -> Color(0xFFFF6459) to Color(0xFFE83328)
        label.contains("缓存") -> Color(0xFF5AC8FA) to Color(0xFF2196D3)
        label.contains("关于") || label.contains("更新") -> Color(0xFF7B79F2) to Color(0xFF5250CC)
        label.contains("账号") || label.contains("设备") -> Color(0xFF7675E8) to Color(0xFF4F4EC4)
        label.contains("日志") || label.contains("诊断") -> Color(0xFFFFDF4D) to Color(0xFFF5B800)
        label.contains("搜索") -> Color(0xFFA8A8AE) to Color(0xFF838388)
        label.contains("退出") || label.contains("删除") -> Color(0xFFFF6459) to Color(0xFFE83328)
        else -> Color(0xFF3699FF) to Color(0xFF006EE6)
    }
    return Brush.verticalGradient(listOf(top, bottom))
}

/**
 * 2026-12-04（#373）**按标签换用更精细的自绘矢量图标**。
 *
 * 为什么不用 Material Icons：Material 的线条粗细固定（stroke 约 2/24），
 * 缩到 17dp 后细节糊成一块，而且很多图标是"实心块"风格，跟 iOS 的
 * 干净线性/实心混合风格不像。这里按 SF Symbols 的造型手写路径：
 * 圆角更大、留白更多、负空间（播放三角、弹幕横线、调色板色点）更明确。
 *
 * 返回 null → 调用方回退到原来传入的 Material 图标（未覆盖的项行为不变）。
 */
private fun sfIconFor(label: String): ImageVector? = when {
    label.contains("收藏") || label.contains("喜欢") -> sfHeartIcon
    label.contains("下载") -> sfDownloadCircleIcon
    label.contains("主题") || label.contains("外观") -> sfPaletteIcon
    label.contains("媒体库") -> sfGridIcon
    label.contains("播放") -> sfPlayScreenIcon
    label.contains("弹幕") -> sfDanmakuBubbleIcon
    label.contains("缓存") -> sfFolderIcon
    label.contains("关于") -> sfInfoCircleIcon
    else -> null
}

/** 心形（收藏）。 */
private val sfHeartIcon: ImageVector by lazy {
    ImageVector.Builder("sf_heart", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(12f, 20.4f)
            curveTo(11.6f, 20.4f, 3.2f, 15.1f, 3.2f, 8.9f)
            curveTo(3.2f, 5.8f, 5.6f, 3.6f, 8.3f, 3.6f)
            curveTo(9.9f, 3.6f, 11.2f, 4.4f, 12f, 5.6f)
            curveTo(12.8f, 4.4f, 14.1f, 3.6f, 15.7f, 3.6f)
            curveTo(18.4f, 3.6f, 20.8f, 5.8f, 20.8f, 8.9f)
            curveTo(20.8f, 15.1f, 12.4f, 20.4f, 12f, 20.4f)
            close()
        }
    }.build()
}

/** 圆形下载（外圆 + 镂空向下箭头）。 */
private val sfDownloadCircleIcon: ImageVector by lazy {
    ImageVector.Builder("sf_download", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(12f, 2.2f)
            arcTo(9.8f, 9.8f, 0f, true, true, 11.99f, 2.2f)
            close()
            moveTo(11.1f, 7.2f)
            horizontalLineTo(12.9f)
            verticalLineTo(13.2f)
            lineTo(15.2f, 10.9f)
            lineTo(16.5f, 12.2f)
            lineTo(12f, 16.7f)
            lineTo(7.5f, 12.2f)
            lineTo(8.8f, 10.9f)
            lineTo(11.1f, 13.2f)
            close()
        }
    }.build()
}

/** 调色板（外观/主题）。 */
private val sfPaletteIcon: ImageVector by lazy {
    ImageVector.Builder("sf_palette", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(12f, 2.5f)
            curveTo(6.75f, 2.5f, 2.5f, 6.75f, 2.5f, 12f)
            curveTo(2.5f, 17.25f, 6.75f, 21.5f, 12f, 21.5f)
            curveTo(13.3f, 21.5f, 14.3f, 20.5f, 14.3f, 19.3f)
            curveTo(14.3f, 18.7f, 14.1f, 18.2f, 13.7f, 17.8f)
            curveTo(13.3f, 17.4f, 13.1f, 16.9f, 13.1f, 16.4f)
            curveTo(13.1f, 15.2f, 14.1f, 14.3f, 15.3f, 14.3f)
            horizontalLineTo(17.6f)
            curveTo(19.8f, 14.3f, 21.5f, 12.6f, 21.5f, 10.4f)
            curveTo(21.5f, 5.9f, 17.3f, 2.5f, 12f, 2.5f)
            close()
            moveTo(6.8f, 11.2f)
            arcTo(1.3f, 1.3f, 0f, true, true, 6.79f, 11.2f)
            close()
            moveTo(9.3f, 7.2f)
            arcTo(1.3f, 1.3f, 0f, true, true, 9.29f, 7.2f)
            close()
            moveTo(14.5f, 7.2f)
            arcTo(1.3f, 1.3f, 0f, true, true, 14.49f, 7.2f)
            close()
            moveTo(17.3f, 10.7f)
            arcTo(1.3f, 1.3f, 0f, true, true, 17.29f, 10.7f)
            close()
        }
    }.build()
}

/** 四宫格（媒体库）。 */
private val sfGridIcon: ImageVector by lazy {
    ImageVector.Builder("sf_grid", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White)) {
            fun box(x: Float, y: Float, s: Float = 7.6f, r: Float = 2.1f) {
                moveTo(x + r, y)
                horizontalLineTo(x + s - r)
                quadTo(x + s, y, x + s, y + r)
                verticalLineTo(y + s - r)
                quadTo(x + s, y + s, x + s - r, y + s)
                horizontalLineTo(x + r)
                quadTo(x, y + s, x, y + s - r)
                verticalLineTo(y + r)
                quadTo(x, y, x + r, y)
                close()
            }
            box(3.4f, 3.4f)
            box(13.0f, 3.4f)
            box(3.4f, 13.0f)
            box(13.0f, 13.0f)
        }
    }.build()
}

/** 屏幕 + 播放三角（播放设置）。 */
private val sfPlayScreenIcon: ImageVector by lazy {
    ImageVector.Builder("sf_play_screen", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(5.2f, 4.5f)
            horizontalLineTo(18.8f)
            quadTo(21.2f, 4.5f, 21.2f, 6.9f)
            verticalLineTo(17.1f)
            quadTo(21.2f, 19.5f, 18.8f, 19.5f)
            horizontalLineTo(5.2f)
            quadTo(2.8f, 19.5f, 2.8f, 17.1f)
            verticalLineTo(6.9f)
            quadTo(2.8f, 4.5f, 5.2f, 4.5f)
            close()
            moveTo(9.8f, 8.6f)
            lineTo(15.8f, 12f)
            lineTo(9.8f, 15.4f)
            close()
        }
    }.build()
}

/** 弹幕气泡（气泡 + 两条镂空横线）。 */
private val sfDanmakuBubbleIcon: ImageVector by lazy {
    ImageVector.Builder("sf_danmaku", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(5.5f, 4.2f)
            horizontalLineTo(18.5f)
            quadTo(21f, 4.2f, 21f, 6.7f)
            verticalLineTo(14.5f)
            quadTo(21f, 17f, 18.5f, 17f)
            horizontalLineTo(10.2f)
            lineTo(6.4f, 20.1f)
            lineTo(6.4f, 17f)
            horizontalLineTo(5.5f)
            quadTo(3f, 17f, 3f, 14.5f)
            verticalLineTo(6.7f)
            quadTo(3f, 4.2f, 5.5f, 4.2f)
            close()
            moveTo(6.8f, 8.4f)
            horizontalLineTo(17.2f)
            verticalLineTo(10.0f)
            horizontalLineTo(6.8f)
            close()
            moveTo(6.8f, 11.6f)
            horizontalLineTo(14.0f)
            verticalLineTo(13.2f)
            horizontalLineTo(6.8f)
            close()
        }
    }.build()
}

/** 文件夹（缓存管理）。 */
private val sfFolderIcon: ImageVector by lazy {
    ImageVector.Builder("sf_folder", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(4.2f, 5.2f)
            horizontalLineTo(9.2f)
            lineTo(11.0f, 7.2f)
            horizontalLineTo(19.8f)
            quadTo(21.4f, 7.2f, 21.4f, 8.8f)
            verticalLineTo(17.4f)
            quadTo(21.4f, 19.0f, 19.8f, 19.0f)
            horizontalLineTo(4.2f)
            quadTo(2.6f, 19.0f, 2.6f, 17.4f)
            verticalLineTo(6.8f)
            quadTo(2.6f, 5.2f, 4.2f, 5.2f)
            close()
        }
    }.build()
}

/** 圆形 i（关于软件）。 */
private val sfInfoCircleIcon: ImageVector by lazy {
    ImageVector.Builder("sf_info", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(12f, 2.2f)
            arcTo(9.8f, 9.8f, 0f, true, true, 11.99f, 2.2f)
            close()
            moveTo(12f, 6.8f)
            arcTo(1.1f, 1.1f, 0f, true, true, 11.99f, 6.8f)
            close()
            moveTo(11.0f, 10.5f)
            horizontalLineTo(13.0f)
            verticalLineTo(17.0f)
            horizontalLineTo(11.0f)
            close()
        }
    }.build()
}
