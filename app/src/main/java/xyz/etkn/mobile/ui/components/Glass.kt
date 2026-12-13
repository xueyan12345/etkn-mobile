package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.fillMaxSize

/**
 * Blur source behind the app chrome (dock, mini player); null means "no blur, paint flat".
 * Bars that float *inside* a screen cannot sample it — Haze skips sources that are ancestors of
 * the effect — so such screens wrap their scrolling content in [glassSource] with their own
 * [rememberHazeState] and pass it to [glass] explicitly.
 */
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

fun Modifier.glassSource(state: HazeState?): Modifier = if (state == null) this else hazeSource(state)

/** How far every glass layer blurs what is behind it: in-app (Haze) and behind dialog windows alike. */
val GlassBlur = 40.dp

/**
 * Glass surface: real backdrop blur (Android 12+ via Haze, translucent fallback below), a soft
 * drop shadow and a faint top highlight.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.glass(
    shape: Shape,
    elevation: Dp = 12.dp,
    blur: Dp = GlassBlur,
    border: Boolean = true,
    tint: Color? = null,
    state: HazeState? = LocalHaze.current,
): Modifier {
    val tokens = Etkn.tokens
    val surface = MaterialTheme.colorScheme.surface
    var m = this
    if (elevation > 0.dp) {
        m = m.shadow(elevation, shape, clip = false, ambientColor = tokens.glassShadow, spotColor = tokens.glassShadow)
    }
    m = m.clip(shape)
    m = if (state == null) {
        m.background(tint ?: tokens.glassFlat, shape)
    } else {
        m.hazeEffect(
            state = state,
            /**
             * 2026-11-29（#248）**底色改中性灰、噪点归零**。
             *
             * `backgroundColor = surface` 是纯白，透过模糊后被下面的内容
             * 染成各种偏色；再叠 `noiseFactor = 0.06` 的随机噪点，
             * 整体就是用户说的「不是纯色」的脏白感。
             *
             * 参考视频实测：Dock = #E8E9EE、页面 = #F1F3F4，
             * 是干净的**中性灰**，没有任何噪点。
             *
             * 现在：
             * · backgroundColor 用中性灰（和 glassFlat 同源）
             * · noiseFactor = 0（去掉颗粒）
             * · 顶部高光从 0.5 降到 0.22，只留一丝"玻璃边"的暗示
             */
            /**
             * 2026-12-05（Dock 怎么调都像实心灰条）**底色不能再写死成不透明灰**。
             *
             * `glassFlat` 是 #E8E9EE 这种完全不透明的值，它会把下方的海报/内容
             * 整片遮死，于是再怎么调 `tint` 都只是在灰上再叠灰。
             * 调用方显式传了（半透明）`tint` 时，底色应交给透明，
             * 让模糊层自己把底下色彩柔和地带上来；没传 tint 的旧调用保持原样。
             */
            style = HazeStyle(
                backgroundColor = if (tint != null) Color.Transparent else tokens.glassFlat,
                tints = listOf(
                    HazeTint(tint ?: tokens.glassTint),
                    HazeTint(Brush.verticalGradient(0f to tokens.glassHighlight, 0.15f to Color.Transparent)),
                ),
                blurRadius = blur,
                noiseFactor = 0f,
                fallbackTint = HazeTint(tint ?: tokens.glassFlat),
            ),
        ) {
            // Blur a downscaled copy: at this radius it looks the same and costs a fraction,
            // which matters while a page turn changes what is behind the glass every frame.
            inputScale = HazeInputScale.Auto
        }
    }
    if (border) m = m.border(1.dp, tokens.glassBorder, shape)
    return m
}

/**
 * One floating control of a split top bar (each control its own small glass shape). [fraction]
 * fades the glass in, for bars that start clear over artwork; [haze] is the page's own source.
 */
@Composable
fun GlassPiece(haze: HazeState, shape: Shape, modifier: Modifier = Modifier, fraction: Float = 1f, content: @Composable () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (fraction > 0f) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = fraction }.glass(shape, elevation = 8.dp, state = haze))
        }
        content()
    }
}

/**
 * Back button over artwork that turns into a glass pill with the title once the page scrolls;
 * [actions] (usually [ArtworkIconButton]s, told whether they sit on glass) go to the right.
 * [haze] must be the screen-local source wrapping that page's scrolling content.
 */
@Composable
fun GlassBackBar(
    title: String,
    collapsed: Boolean,
    haze: HazeState,
    onBack: () -> Unit,
    /**
     * 2026-11-29（#366）**标题后面的小徽章**（详情页用来挂分级，如「青少年」）。
     *
     * 用户原话：
     * ```
     * 「那个分级制度的各种分级，放在我画红圈那块最上边的剧名后边」
     * ```
     * 即：接在导航栏居中的标题后面，不是放在海报上。
     * 传 null 就完全不渲染（有的剧没有分级）。
     */
    badge: String? = null,
    actions: @Composable RowScope.(onGlass: Boolean) -> Unit = {},
) {
    /**
     * 2026-11-29（#257）**改成 iOS 全宽顶栏，不再是悬浮胶囊**。
     *
     * 用户原话：
     *   「所有的设置页里面，最顶上这个还是跟以前一样啊，这块没改掉，
     *    这块也得改成跟现在的风格一样」
     *
     * ## 原来的样子
     *
     * ```
     * 左右各留 16dp 边距的一颗胶囊，半透明毛玻璃 + 1dp 描边，
     * 悬浮在内容上方（内容从它底下滚过去）
     * ```
     * 这是"沉浸式播放页"的做法，用在设置页上就很不搭 ——
     * 设置页是文档型页面，不是媒体背景。
     *
     * ## iOS 的样子
     *
     * ```
     * 通栏（edge-to-edge），没有左右边距、没有圆角、没有描边
     * 背景：浅灰 #F2F2F7，和页面同色（滚动时内容从底下过，但看不清）
     * 底部一条 0.5dp 分隔线（hairline），内容滚到底才显形
     * 返回箭头 + 标题左对齐，箭头是 iOS 的 chevron（不是圆底按钮）
     * ```
     *
     * 注意：`haze` 参数保留（别处可能还有引用），但这里不再用它做背景 ——
     * 设置页的顶栏是实色，模糊没有意义还费性能。
     */
    Column(
        Modifier.fillMaxWidth()
            .background(iosBgColor())
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        /**
         * #365：用 Box 叠放 —— Row 负责两侧按钮，标题层独立居中。
         * 两层都是 44dp 高，互不影响。
         */
        Box(Modifier.fillMaxWidth().height(44.dp)) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            /**
             * 2026-11-29（#259b）**返回按钮改成 iOS 的 ‹ 形状**。
             *
             * 用户原话：「然后左边一个返回按钮」
             *
             * 之前用的是 `ArrowBack`（一条横线 + 三角箭头，Material 风格），
             * iOS 的返回是**只有一根折角**（chevron.left），没有横线。
             *
             * 这里直接画一个 chevron 路径 —— 不依赖图标库里有哪个变体
             * （`ChevronLeft` 在 material-icons-extended 里，本项目未必引了）。
             * ```
             * 坐标：从 (0.62w, 0.2h) 折到 (0.32w, 0.5h) 再折到 (0.62w, 0.8h)
             * 线宽 2.2dp，圆头圆角
             * ```
             * 点击区域仍是 44dp（iOS 最小可点尺寸）。
             */
            // 2026-12-13 Canvas 的绘制 lambda 不是 @Composable，主题色必须先在外面取好。
            val backArrowColor = iosBlueColor()
            Box(
                Modifier.size(44.dp).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                /**
                 * 2026-12-02（#345）**返回箭头 13×21dp → 11×18dp，和右侧 20dp 图标同视觉高度**。
                 *
                 * 用户原话：「这个界面最上方的左边的返回键和中间的剧名你设计的是一样大的吗」
                 * 接着：「你不要以我截图上的测量数据为准…你要按照代码当前的实际数据修改」
                 *
                 * ## 代码里的实际值（不是截图量的）
                 * ```
                 * 返回箭头  Canvas 21dp 高，路径 0.08h→0.92h  = 0.84 × 21 ≈ 17.6dp 可见
                 * 右侧图标  Icon 20dp，Material 24 视口内含 ~2dp 留白 ≈ 16.7dp 可见
                 * 剧名      17sp SemiBold，汉字字面高 ≈ 0.88em ≈ 15dp
                 * ```
                 * 三者 17.6 / 16.7 / 15 逐级递减，各用一套标准，所以看着不齐。
                 *
                 * ## 现在
                 * ```
                 * Canvas 18dp 高，路径 0.84 × 18 ≈ 15.1dp 可见
                 * ```
                 * 略小于图标的 16.7dp —— 视觉上 chevron 本来就该比实心图标「轻」一点，
                 * 严格等值反而会让它显得笨重。线宽保持 2.2dp：尺寸缩小后线相对变粗，
                 * 正好补回手绘描边比 Material 图标偏细的问题。
                 * 点击区域仍是外层 44dp，不影响触控。
                 */
                Canvas(Modifier.size(11.dp, 18.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = 2.2.dp.toPx()
                    drawPath(
                        path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(w * 0.88f, h * 0.08f)
                            lineTo(w * 0.12f, h * 0.5f)
                            lineTo(w * 0.88f, h * 0.92f)
                        },
                        color = backArrowColor,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        ),
                    )
                }
            }
            /**
             * 2026-11-29（#259）**标题居中，不再是左对齐大标题**。
             *
             * 用户发来参考图说：
             *   「设置的子页面不用弄得那么复杂，你看这个参考，
             *    它上面就是一个简单的把这个设置的名称放在最上面了」
             *
             * 参考图实测：导航栏是「左圆返回按钮 + **居中** 17pt 半粗标题」，
             * 标题下面没有横线，直接是灰色留白 → 分组小标题 → 白卡。
             *
             * 上一版我做成了左对齐（那是 iOS 大标题 Large Title 的样式，
             * 用在二级页太重）。现在改回标准的居中导航标题。
             *
             * 布局用 Box 而不是 Row，这样标题真正居中（Row 里被 weight
             * 挤过的话会偏）。左右各留 44dp 让位给按钮。
             */
            /**
             * 2026-11-29（#365）**标题按「整屏宽度」居中，而不是按剩余空间**。
             *
             * 用户原话：
             * ```
             * 「这个剧名我说的居中是整个屏幕的居中，不要扣除右边那三个按钮之后的居中」
             * ```
             *
             * ## 原来是哪种
             * ```
             * Row 里：返回(44dp) + 标题区 weight(1f) + 三按钮(~120dp)
             * 标题在 weight(1f) 那一段里居中 → 实际中心偏左约 (120-44)/2 ≈ 38dp
             * ```
             * ## 现在
             * 不用 weight，改成**两侧等宽的占位**：
             * ```
             * 左占位 126dp（44 返回 + 82 余量）
             * 中间标题 Box —— 居中的位置 = 屏幕正中
             * 右占位 126dp（三个 40dp 按钮 + 余量）
             * ```
             * 但这样标题可用宽度只有 屏幕-252dp，长剧名会被截。
             * 折中：两侧占位都取「三按钮实际宽度」那么宽 —— 标题仍严格居中，
             * 且左右对称（哪边都不会压到按钮）。
             */
            // #365：标题不再放这里（见下方独立的居中层）
            Spacer(Modifier.weight(1f))
            /**
             * 2026-11-29（#362）**修：右上角三个按钮只显示一个**。
             *
             * 用户原话：
             * ```
             * 「这个界面的右上角现在只有收藏的红心，应该再添加一个已播放未播放的按钮
             *   和下载得按钮，这俩按钮得功能原来的这个界面上都有，你给搞没了」
             * ```
             *
             * ## 真正原因不是删了代码
             * `DetailTopActions` 里三个按钮（收藏 / 已播放 / 下载）全都在，
             * 但这个槽位被写死成 `Modifier.size(44.dp)` —— 44dp 见方只能放下**一个**图标，
             * 后两个被裁到组件外，看起来就是"没了"。
             *
             * ## 现在
             * ```
             * 去掉固定 44dp，改成 wrapContentWidth + 最小 44dp（触控下限）
             * 三个 40dp 按钮 = 120dp 宽，标题区自然会缩短，但标题有 Ellipsis 不会崩
             * ```
             */
            Row(
                Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) { actions(true) }
        }
        /**
         * #365：**标题层独立，按整屏宽度居中**。
         *
         * 它不吃上面 Row 的剩余宽度（Row 里只有一个 Spacer(weight1f) 占位），
         * 而是自己 `fillMaxWidth()` + `Center` —— 中心点就是屏幕中线，
         * 不会因为右侧有三个按钮、左侧只有一个返回箭头而向左偏。
         *
         * 左右各留出 132dp 的避让（返回 44 + 三按钮 ~120 的较大者），
         * 保证标题再长也不会压到两侧的按钮上。
         */
        /**
         * 2026-12-05（窄屏标题被挤断）**窄屏取消左侧 132dp 死留白**。
         *
         * 详情页右上角有 4 个按钮时，两侧各扣 132dp，手机上标题只剩不到 100dp，
         * 长一点的片名必定截断成「鬼打鬼之黄金道..」。
         * 现在窄屏从 48dp 起排、左对齐，右侧仍留 164dp 给按钮；
         * 宽屏保持左右各 164dp 的整屏居中（原来 132 在平板上会压到最右那颗按钮）。
         */
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxWidth().fillMaxHeight(),
        ) {
            val narrow = maxWidth < 540.dp
            val startPad = if (narrow) 48.dp else 164.dp
            val endPad = 164.dp
            Row(
                Modifier.fillMaxSize().padding(start = startPad, end = endPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (narrow) Arrangement.Start else Arrangement.Center,
            ) {
                Text(
                    title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = iosTextColor(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!badge.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        badge,
                        fontSize = 13.sp,
                        color = iosSecondaryColor(),
                        maxLines = 1,
                    )
                }
            }
        }
        }
    }
}

/** Top padding that keeps scrolling content clear of a floating [GlassBackBar] at rest. */
@Composable
/**
 * 二级页顶栏下方的避让高度。
 *
 * 2026-11-29（#296）：**68dp → 44dp**。
 *
 * 用户原话：「所有的设置界面的二级菜单里面，头顶是不是空白有点太大了，
 *            统一一下，稍微缩小缩小，也别太缩小」
 *
 * `GlassBackBar` 自身只有 44dp 高（状态栏之外的那条返回栏），
 * 而这里给 68dp，等于每页顶部都多垫了 24dp。
 * 收到 44dp 后，7 个用它的页面（下载/收藏/设置/音乐搜索/音乐列表/人物/账号）
 * 顶部留白一起变紧凑，且都与顶栏高度对齐。
 */
fun glassBarClearance(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 44.dp

@Composable
fun ArtworkBackButton(onBack: () -> Unit, modifier: Modifier = Modifier, onGlass: Boolean = false) =
    ArtworkIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, modifier, onGlass)

/** Round button over artwork (dark veil, white icon) that goes flat once it sits on glass. */
@Composable
fun ArtworkIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onGlass: Boolean = false,
    /**
     * 用户口径（2026-11-26）**状态高亮**。
     *
     * 有些图标按钮是「开关」语义（收藏、已播放）：光换图标形状不够，
     * 小尺寸下空心/实心差别不明显。highlighted = true 时给一层主题色圆底 + 主题色图标，
     * 一眼就能看出当前是「已开启」状态。
     */
    highlighted: Boolean = false,
    /**
     * #365：**高亮色可指定**。
     *
     * 收藏要红色（iOS 红心 #FF3B30），已播放要蓝色（#007AFF）——
     * 两个按钮都是 `highlighted` 语义，但状态色不同，共用一个写死的颜色会串。
     */
    highlightColor: Color = Color(0xFF007AFF),
    /**
     * 2026-12-05（详情页搜索字幕）**允许用自绘图标替换 Material 图标**。
     *
     * 传了就画它（参数是当前 tint 色），不传照旧画 [icon]。
     * 刻意不改成「必须传 Composable」，其它十几处调用不动。
     */
    content: (@Composable (Color) -> Unit)? = null,
) {
    /**
     * 2026-11-29（#364）**右上角动作按钮改成 iOS 语义色**。
     *
     * 用户原话：
     * ```
     * 「最起码我点右上角的红心收藏应该是红色的填充吧」
     * 「这俩按钮得功能原来的这个界面上都有，你给搞没了，按钮图标也要跟ios走」
     * ```
     *
     * ## 原来
     * ```
     * highlighted = 主题色实心圆底（Material primary）—— 收藏了显示成主题蓝的圆，
     * 既不是红色也不像"收藏"，而且和设置页那套 iOS 白卡语言完全不是一回事。
     * ```
     * ## 现在（iOS 语言）
     * ```
     * highlighted → 白色 88% 圆底 + #FF3B30 实心图标（iOS 收藏红）
     * 普通态（压在图上）→ 黑色 45% 圆底 + 白色图标
     * onGlass（顶栏上，本身是浅灰条）→ 无底 + 黑色图标
     * ```
     * 收藏 / 已播放 / 下载 三个按钮共用，状态一眼可辨。
     */
    val colors = when {
        highlighted -> IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = Color.White.copy(alpha = 0.88f),
            contentColor = highlightColor,
        )
        onGlass -> IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = Color.Transparent,
            contentColor = iosTextColor(),
        )
        else -> IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = Color.Black.copy(alpha = 0.45f),
            contentColor = Color.White,
        )
    }
    /**
     * #364：FilledTonalIconButton 默认 40dp 见方、带 tonal 底色，
     * 这里是"压在大图上的图标按钮"，只要圆形底 + 图标，不要 tonal 容器的其他装饰。
     */
    FilledTonalIconButton(onClick = onClick, modifier = modifier.size(36.dp), colors = colors) {
        if (content != null) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                content(LocalContentColor.current)
            }
        } else {
            Icon(icon, description, Modifier.size(20.dp))
        }
    }
}
