package xyz.etkn.mobile.ui.nav

import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.session.SavedAccount
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.components.glass
import xyz.etkn.mobile.ui.theme.Etkn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.nav.AccountsRoute
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush

/**
 * Floating glass dock of the tab pager: a bar along the bottom, or a slim column at the side of
 * wide windows ([vertical]). The selected tab sits in one tonal pill that follows the pager.
 *
 * Tap a tab, or slide a finger along the dock: the pill and the pages follow the finger, and on
 * release they settle on the nearest tab (a flick goes on to the next one). Between two tabs the
 * pill stretches along the dock and slims across it, so it reads as one drop moving over.
 */
@Composable
internal fun Dock(
    tabs: List<TopLevel>,
    current: TopLevel?,
    nav: AppNav,
    pager: PagerState,
    vertical: Boolean,
    modifier: Modifier = Modifier,
    /** 用户口径（2026-11-22）：长按「我的」快捷切号所需数据与动作。 */
    storedAccounts: List<SavedAccount> = emptyList(),
    activeAccountKey: String? = null,
    onSwitchAccount: suspend (SavedAccount) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    /**
     * 2026-12-05（液态玻璃 Dock）**胶囊内选中块与外壳都改用真圆角**。
     *
     * 外壳从 `Corner.panel`(28dp) 换成 `CircleShape`：62dp 高的条，圆角取半径 31dp，
     * 视觉上就是完整的「胶囊/药丸」，这是液态玻璃的前提——矩形边角再磨砂也不像玻璃。
     * 内层选中块同样用 CircleShape，边缘要能贴到外壳的圆弧上而不漏直角。
     */
    val pillShape = androidx.compose.foundation.shape.CircleShape
    val dockShape = androidx.compose.foundation.shape.CircleShape
    val last = (tabs.size - 1).coerceAtLeast(0).toFloat()
    val position = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, last) }
    var held by remember { mutableStateOf(false) }
    // 2026-11-29（#249）视频里的回弹很克制：1.03（上一版 1.06 太大）
    val lift by animateFloatAsState(if (held) 1.03f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "dockLift")
    /**
     * 2026-11-29（#282）**改成悬浮胶囊，不再横贯整宽**。
     *
     * 用户原话：
     * ```
     * 「我发你的那个参考图人家那个下面 dock 栏是液体玻璃的感觉，有点半透，
     *   并且他那个图标也比咱们的好看，咱们的图标安卓风」
     * ```
     *
     * 参考图的 Dock 是**悬浮在内容之上的胶囊**：
     * 左右两侧和底部都留边距，大圆角，半透明能透出下面的内容。
     * 我们原来是 `fillMaxWidth()` 横贯整宽、贴死屏幕两边 —— 一眼安卓。
     *
     * 现在：左右各留 24dp，高度 62dp，圆角 31dp（= 高度一半，标准胶囊）。
     */
    /**
     * 2026-11-29（#284）**恢复铺满整宽**。
     *
     * 用户原话：「底部 Dock 栏怎么缩短了呢？原来是能铺满整个下边了」
     *
     * 上一版（#282）我按参考图的"悬浮胶囊"把左右各缩进 24dp，
     * 但那不是用户要的 —— 他要的是**铺满整宽**，
     * 只是质感要像参考图的液体玻璃。
     *
     * 现在：
     * ```
     * 铺满整宽（fillMaxWidth，与改之前一致）
     * 高度 62 → 68dp（恢复原来的高度）
     * 圆角保持大圆角（Corner.panel），不缩进
     * 液体玻璃的 tint 透明度保留
     * ```
     */
    /**
     * 2026-11-29（#306）**长度和高度恢复 v1.28.2**。
     *
     * 用户原话：「dock栏的长度和高度恢复到1.28.2的样子」
     * v1.28.2 的值：`fillMaxWidth()` + `height(68.dp)` + `glass(Corner.panel, elevation 14dp)` + `padding(6.dp)`。
     * 中间几版改过 62dp/悬浮胶囊/圆角 31dp，现在全部回到 v1.28.2。
     */
    /**
     * 2026-11-29（#312）**不铺满：宽度与迷你播放条一致**。
     *
     * 用户原话：
     * ```
     * 「Dock栏的长度，改成以前的长度，我有一次跟你说铺满整个下边，
     *   不要铺满整个下边，还改成以前的那个逻辑，好像跟音乐那个播放栏差不太多」
     * ```
     *
     * 迷你播放条（`MiniPlayer`）的宽度 = 屏幕宽 - 左右各 `Etkn.space.screen`。
     * Dock 用同一组左右边距，两条就对齐了。
     *
     * （`MainShell` 里 Dock 与 MiniPlayer 同在一个 Column 内，
     *   那一层已经去掉了 horizontal padding，所以边距加在这里。）
     */
    val frame = if (vertical) {
        Modifier.width(Etkn.space.sideDock)
    } else {
        Modifier.fillMaxWidth()
            .padding(horizontal = Etkn.space.screen)
            .height(62.dp)
    }
    /**
     * 2026-12-05（Dock 改亮白通透磨砂）**亮暗两套参数在这里定**。
     *
     * 用户口径：亮色下要「亮白通透的磨砂玻璃 + 纯黑实心图标」。
     * 三条一起改才成立：
     *  · tint 用半透明白（0xC8FFFFFF），配合 glass() 里「传了 tint 就把不透明底色让位」，
     *    模糊层才透得出来 —— 否则永远是那条实心灰。
     *  · blur 64 → 24dp：条高只有 68dp，64dp 的半径会把下面的海报糊成一片灰，
     *    24dp 才留着「能隐约看出色彩轮廓」的档次。
     *  · 外边框亮色走上白下淡黑，深色反过来，模拟玻璃边缘受光。
     */
    val isDarkDock = MaterialTheme.colorScheme.surface.red < 0.5f
    /**
     * 2026-12-05（液态玻璃）**底色从 78% 白拉到 27% 白**。
     *
     * 上一版是 0xC8FFFFFF（78% 不透明）+ 24dp 模糊 —— 底下海报被遮掉大半，
     * 只剩一片灰白，看不出「玻璃后面有东西」。真正的液态玻璃要满足三点：
     *  ① 底色足够透明，背后色彩能透上来（这里 0x45 = 27%）
     *  ② 模糊半径要小到还能分辨色块轮廓（14dp，不是 24/40dp 糊成一团）
     *  ③ 边缘有一道高光，模拟折射
     */
    /**
     * 2026-12-13（第 3 版）**Dock 必须是不透底的实色**。
     *
     * 修的 bug：浅色模式下底部 Dock 发黑发灰，透出底下滚动的深色海报，
     * 未选中的「音乐 / 探索 / 设置」图标和文字几乎看不见。
     *
     * 根因：前几轮为了追「液态玻璃」，把 tint 拉到 27% 白（0x45FFFFFF）、
     * blur 压到 14dp —— 条高 62dp 的细条上，14dp 模糊根本糊不住深色海报，
     * 于是海报的黑直接透上来，27% 的白盖不住。
     *
     * 现在按用户要求改成高不透明度实色：
     * ```text
     * 浅色 #FFFFFF / 92%（配合 1.2dp 浅灰描边与阴影，仍是「浮起来的一条」）
     * 深色 #1E1E22 / 96%
     * ```
     * 玻璃感留在边缘那道渐变描边上，不再靠透底实现。
     */
    val dockTint = if (isDarkDock) Color(0xF51E1E22) else Color(0xEBFFFFFF)
    val dockBorder = if (isDarkDock) {
        Brush.verticalGradient(
            0f to Color(0x66FFFFFF),
            0.45f to Color(0x14FFFFFF),
            1f to Color(0x33FFFFFF),
        )
    } else {
        Brush.verticalGradient(
            0f to Color(0xF2FFFFFF),
            0.45f to Color(0x33FFFFFF),
            1f to Color(0x55FFFFFF),
        )
    }

    BoxWithConstraints(
        modifier.then(frame)
            /**
             * #282：**液体玻璃观感**。
             *
             * 参考图的 Dock 能明显看到下面的内容透上来（模糊但能看出轮廓），
             * 我们原来用的是 `glass(...)` 默认不透明度，偏实。
             *
             * 现在把 elevation 降下来（14 → 6）让玻璃层更薄更透，
             * 并显式压一层极淡白底，配合 glass 自带的模糊形成"液体玻璃"质感。
             */
            /**
             * #282：**液体玻璃的关键在 tint 的透明度**。
             *
             * `glass()` 内部用 Haze 做真实背景模糊，但最终会盖一层
             * `tokens.glassFlat` / `tokens.glassTint` —— 这两个色是
             * **完全不透明**的 `#E8E9EE`（alpha 255），把模糊结果整个盖住，
             * 所以看起来就是一条实心灰条，一点内容都不透。
             *
             * 这里显式传半透明 tint（白色 38%），让 Haze 的模糊透出来，
             * 才有参考图那种"液体玻璃"的通透感。
             */
            /**
             * 2026-11-29（#341）**玻璃效果加重一点**。
             *
             * 用户原话：「dock栏的那个玻璃效果，现在不是特别明显，稍微加重一点点效果」
             *
             * ## 为什么之前不明显
             * ```
             * ① tint = 0x61FFFFFF（白色 38%）盖在模糊层上 —— 越白越糊，把下面的
             *    内容冲淡了，看起来就是"一条灰白条"而不是玻璃
             * ② 模糊半径沿用全局 GlassBlur = 40dp，对 Dock 这种 68dp 高的细条
             *    偏小，背景轮廓糊不开
             * ```
             *
             * ## 这次
             * ```
             * tint 0x61FFFFFF(38%) → 0x4DFFFFFF(30%)：少一层白，下面的图透得更清楚
             * blur 40dp → 56dp：Dock 高度 68dp，模糊半径接近条高的一半，
             *                  能明显看出下面卡片的色块走向
             * elevation 保持 14dp（阴影负责"浮起来"的层次，不动）
             * ```
             */
            /**
             * 2026-11-29（#347）**玻璃感再加强**（第三轮）。
             *
             * 用户原话：「下面的dock看还是不够透明，玻璃感不强需要加强一下」
             *
             * ## 前两轮做过什么
             * ```
             * 第一轮 tint 38% → 30%，blur 40 → 56dp     ← 只变透了，还是"塑料片"
             * ```
             * ## 为什么还像塑料
             * 玻璃感 = 透 + **有厚度**。只有透明没有边界层次，
             * 就是一块半透明磨砂塑料。iOS 的 Dock 靠三样东西立住：
             * ```
             * ① 内侧顶部一道亮边（光从上方打在玻璃边缘）
             * ② 外侧底部一道暗影（玻璃有厚度，落在背景上）
             * ③ 底色够淡，模糊层能透出来
             * ```
             * ## 这轮
             * ```
             * tint 30% → 22%（更透，模糊更明显）
             * blur 56 → 64dp
             * 外面再叠一层边框：上亮下暗的竖向渐变（0x66FFFFFF → 0x14000000），
             *   模拟玻璃边缘受光，1dp 宽，沿圆角走
             * ```
             * 阴影 elevation 14dp 不动（那是"浮起来"的层次）。
             */
            .glass(
                dockShape,
                elevation = 14.dp,
                tint = dockTint,
                // 底色已接近不透明，模糊只在边缘过渡用，保留小半径即可。
                blur = 14.dp,
                border = false,
            )
            // 外边框 1.2dp：亮色上缘接近纯白（受光），下缘留一点亮，模拟玻璃厚度
            .border(width = 1.2.dp, brush = dockBorder, shape = dockShape)
            .padding(6.dp),
    ) {
        val slot: Dp = if (vertical) SIDE_SLOT else maxWidth / tabs.size.coerceAtLeast(1)
        val slotPx = with(LocalDensity.current) { slot.toPx() }
        // 用户口径（2026-11-23）：禁止滑动底栏切换标签，只能点图标。
        // 之前 HorizontalPager 的 userScrollEnabled=false 只禁了页面本体，
        // 滑动底栏这条手势还在走 pager.dispatchRawDelta → 照样能换页。这里彻底去掉。
        val gestures = Modifier
        /**
         * 2026-11-29（#249）**恢复滑动胶囊，按参考视频规格**。
         *
         * #242 我把这块整个删了，理由写「iOS 标签栏没有色块」——
         * 用户发来参考视频后确认：**参考 App 恰恰有，而且做得很讲究**。
         * 原话：
         * ```
         * 「你就看底部的 Dock 栏就行，你看看他那个呼吸感看看他那个玻璃动画，
         *   没切换之前就是黑色图标感觉特别好看，切过去之后变成了那种蓝色，
         *   然后下边的字也挺大，咱们下边的字现在有点小」
         * ```
         *
         * 视频里量到的规格：
         * ```
         * 未选中图标/文字   近黑 #1C1C1E（不是灰）
         * 选中图标/文字     系统蓝 #007AFF
         * 选中胶囊底        极淡中性灰（6% 黑），不是蓝色
         * 胶囊行为          跟着选中项平滑滑动，有轻微拉伸回弹
         * 文字              高度约为图标的 55%
         * ```
         * 上一版那块是 12% 黑（0x1F）—— 太重，看着发灰。
         */
        if (current != null) {
            Box(
                Modifier.graphicsLayer {
                    val at = position()
                    val stretch = sin(PI * abs(at - floor(at))).toFloat()
                    val along = lift * (1f + 0.12f * stretch)
                    val across = lift * (1f - 0.04f * stretch)
                    transformOrigin = TransformOrigin.Center
                    if (vertical) {
                        translationY = slotPx * at
                        scaleY = along
                        scaleX = across
                    } else {
                        translationX = slotPx * at
                        scaleX = along
                        scaleY = across
                    }
                }
                    .then(if (vertical) Modifier.size(Etkn.space.sideDock - 12.dp, slot) else Modifier.width(slot).fillMaxHeight())
                    .padding(2.dp)
                    /**
                     * #282：参考图选中项背后是一颗**浅灰胶囊底块**（不是 6% 黑，
                     * 而是更明显一点的浅灰 #E5E5EA 半透明），让选中位一眼可辨。
                     */
                    /**
                     * 2026-12-13（第 3 版）**选中块在浅色下要有可见的浅灰底**。
                     *
                     * Dock 底改成 92% 白之后，原来的「33% 白」选中块
                     * 等于压在几乎同样白的底上 —— 完全看不出来选中哪个。
                     * 浅色改用 iOS 的 systemGray5 浅灰；深色保持极淡白。
                     */
                    .background(
                        if (isDarkDock) Color(0x2EFFFFFF) else Color(0xFFE5E5EA),
                        pillShape,
                    )
                    .border(
                        width = 0.8.dp,
                        color = if (isDarkDock) Color(0x3DFFFFFF) else Color(0x00000000),
                        shape = pillShape,
                    ),
            )
        }

        /**
         * 2026-11-29（#242）**删掉随页面滑动的选中胶囊**。
         *
         * 用户原话：「底部的Dock栏是不是没改」。
         *
         * 之前（v1.24.x）只把这块的颜色从 `secondaryContainer`（跟着主题变）
         * 改成了固定灰 —— 但**形态还是安卓那套**：一块 12% 黑的圆角方块
         * 在图标后面滑来滑去，还会随手指拉伸（scaleX/scaleY 动画）。
         *
         * iOS 的标签栏完全没有这东西：
         * ```
         * · 整条是半透明毛玻璃横条，无边框
         * · 选中的 tab 只是「图标+文字变蓝」
         * · 没有任何色块、没有滑动方块、没有形变
         * ```
         * 现在按 iOS 来：整条 glass 保持，去掉选中块和 `lift` 拉伸动画。
         * 选中反馈完全靠 tint 变色（见下方 items 里的 animateColorAsState）。
         */
        val items: @Composable (Modifier) -> Unit = { itemModifier ->
            tabs.forEach { tab ->
                val active = tab == current
                /**
                 * 2026-11-29（#242）**选中色改成固定 iOS 蓝**。
                 *
                 * 原来是 `onSecondaryContainer` / `onSurfaceVariant` —— 都是
                 * Material 语义色，会随 scheme 变。iOS 标签栏的选中态就是
                 * systemBlue（#007AFF），未选中是 systemGray（#8E8E93）。
                 */
                val tint by animateColorAsState(
                    // 2026-12-05：亮色纯黑、深色浅灰；选中统一 iOS 蓝
                    /**
                     * 2026-12-13 5 套主题：选中统一 iOS 蓝；未选中原来写死 #111111，
                     * 在四种深色下都是黑的看不清，改为按主题的次要文字色。
                     */
                    if (active) androidx.compose.ui.graphics.Color(0xFF007AFF)
                    /**
                     * 2026-12-05 定案：浅色未选中 = 纯黑实心图标（用户口径
                     * 「亮色下要亮白通透的磨砂玻璃 + 纯黑实心图标」）。
                     *
                     * 2026-12-13 第 3 版我曾把它改成 #4B5563 想加对比，
                     * 用户要求改回纯黑 —— 现在恢复。
                     */
                    else if (isDarkDock) Color(0xFF9A9AA0) else Color(0xFF000000),
                    label = "dockTint",
                )
                // 用户口径（2026-11-22）：长按底栏「我的」弹快捷切号浮层（不跳页，就地切）。
                // 用户口径（2026-11-23）：账号管理整个搬到这里 ——「我的」页里那个
                // 「切换账号」模块已删除。浮层底部固定加一项「管理账号 / 添加账号」，
                // 进去就是原来的账号页（AccountsRoute）。单账号时也要能长按进去添加。
                val accountMenu = if (tab == TopLevel.Me) rememberPopupAnchor() else null
                val onLongClickTab: (() -> Unit)? = if (accountMenu != null) {
                    {
                        accountMenu.open(
                            buildList {
                                storedAccounts.forEach { acc ->
                                    add(
                                        PopupChoice(
                                            label = acc.userName,
                                            icon = Icons.Rounded.Person,
                                            /**
                                             * 用户口径（2026-11-23）：这个快捷切号浮层里的两个小人，
                                             * 换成各账号在 ETKN 服务器上设置的头像。
                                             * 「管理账号 / 添加」进去那一页本来就是头像，不用动。
                                             */
                                            avatarUrl = runCatching {
                                                xyz.etkn.mobile.data.api.ImageUrls(acc.serverUrl, acc.userId)
                                                    .user(acc.userId, acc.imageTag, 72)
                                            }.getOrNull(),
                                            selected = acc.key == activeAccountKey,
                                            trailing = if (acc.sealedToken == null) Icons.Rounded.Lock else null,
                                            onClick = { scope.launch { runCatching { onSwitchAccount(acc) } } },
                                        ),
                                    )
                                }
                                add(
                                    PopupChoice(
                                        label = "管理账号 / 添加",
                                        icon = Icons.Rounded.ManageAccounts,
                                        onClick = { nav.to(AccountsRoute) },
                                    ),
                                )
                            },
                        )
                    }
                } else null
                Column(
                    itemModifier.then(accountMenu?.modifier ?: Modifier)
                        .clip(pillShape)
                        .combinedClickable(
                            role = Role.Tab,
                            onClickLabel = tab.label,
                            onLongClickLabel = if (onLongClickTab != null) "切换账号" else null,
                            onLongClick = onLongClickTab,
                            onClick = { nav.top(tab) },
                            // 2026-12-05：iOS 标签栏没有安卓圆形水波纹
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    // 2026-12-05（Dock 图标+文字没垂直居中）**间距改由布局参数承担**。
                    //
                    // 原来紧凑是靠 Text 上的 Modifier.offset(y = -3dp)：只挪绘制位置，
                    // 布局占位留在原处，所以整组内容始终偏上几 dp。
                    // 现在交给 spacedBy(0.dp, CenterVertically)：间距是真实布局参数，
                    // Column 的富余高度由自身居中处理，图标+文字这一组才是真正垂直居中。
                    // 间距取 0 而不是负值 —— 因为 Text 已关掉 includeFontPadding，
                    // 字形上下不再有 2~3dp 隐性留白，再叠负间距会贴得过紧。
                    verticalArrangement = Arrangement.spacedBy(0.dp, Alignment.CenterVertically),
                ) {
                    /**
                     * 2026-11-29（#242）**图标与文字按 iOS 标签栏规格**。
                     *
                     * iOS：图标 25pt、文字 10pt、两者间距 2pt，
                     * 选中/未选中字重一致（只变色不改粗细）——
                     * 原来是 labelMedium + SemiBold，字重会跳，视觉上"抖"。
                     */
                    /**
                     * 2026-11-29（#292）**图标放大、改实心、和文字贴紧**。
                     *
                     * 用户原话：
                     * ```
                     * 「图标我要换一换，你参考人家那个，给我换个饱满点的，
                     *   然后图标和字的间距要缩短，咱们那个间距太大了」
                     * ```
                     *
                     * 参考图量出来的规格：
                     * ```
                     * 图标 52~56px（约 Dock 高 30%）→ 我们 25dp 明显偏小
                     * 图标高 ≈ 文字的 1.8~2 倍
                     * 图标-文字间距只有 8~10px，几乎贴在一起
                     * 图标是实心填充风格，不是纯描边
                     * ```
                     *
                     * 现在：
                     * ```
                     * 图标 25 → 32dp（+28%）
                     * 一律用 selectedIcon（Rounded 实心版），未选中也用 ——
                     *   参考图未选中项同样是实心的，没有「选中实心/未选中描边」的切换
                     * 间距 Spacer 2dp → 0dp（Row 内靠 Arrangement 撑，视觉贴紧）
                     * 文字 12 → 13sp
                     * ```
                     */
                    /**
                     * 2026-11-29（#307）**图标/文字按 10→9 缩、间距压到 0**。
                     *
                     * 用户原话：
                     * ```
                     * 「图标和文字都按这个比例缩」
                     * 「然后图标和文字的间距再小点」
                     * ```
                     *
                     * 以 v1.28.2 的 25dp 图标 / 12sp 文字为基数各缩 10%：
                     * ```
                     * 图标 25 → 22dp
                     * 文字 12 → 11sp
                     * 间距 2dp → 0dp（Column 的 Arrangement.Center 自然贴紧）
                     * ```
                     */
                    /**
                     * 2026-11-29（#313）**图标 27dp / 文字 12sp / 间距 -3dp**。
                     *
                     * 用户原话：
                     * ```
                     * 「图标改成24，文字改成12」
                     * 「间距能调成-1吗」
                     * ```
                     * Compose 的 padding / Spacer 都不接受负值，负间距用
                     * `Modifier.offset(y = -3.dp)` 把文字上移 3dp 实现 ——
                     * 只影响绘制位置，不改布局占位（Dock 高 68dp，余量充足）。
                     */
                    Icon(
                        tab.selectedIcon, null,
                        tint = tint,
                        // #351：27dp（用户要求「图标改成27，文字不变，间距改成-3」）
                        modifier = Modifier.size(27.dp),
                    )
                    Text(
                        tab.label, color = tint, maxLines = 1,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        // includeFontPadding = false：中文字体自带上下留白，
                        // 开着的话文字视觉重心会比实际行高偏下，和负间距叠加后
                        // 整个组合看起来仍然不是正中。关掉后容器高度贴合字形。
                        style = androidx.compose.ui.text.TextStyle(
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                }
            }
        }
        if (vertical) {
            Column(gestures.selectableGroup()) { items(Modifier.size(Etkn.space.sideDock - 12.dp, slot)) }
        } else {
            Row(gestures.fillMaxSize().selectableGroup()) { items(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

private val SIDE_SLOT = 64.dp

/** px/s past which a released slide goes on to the next tab. */
private const val FLICK = 600f
