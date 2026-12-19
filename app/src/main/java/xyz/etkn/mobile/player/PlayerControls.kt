package xyz.etkn.mobile.player

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.formatClock
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.components.images
import androidx.compose.ui.layout.ContentScale
import java.util.Locale
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import java.text.SimpleDateFormat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import android.content.Context
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Person
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import xyz.etkn.mobile.ui.components.rememberNetSpeed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin

/**
 * 播放器控制层。
 *
 * 用户口径（2026-11-23）按参考图重排：
 * · 左上：返回 + 剧名（服务端艺术字 logo，取不到就用文字标题）
 * · 顶部右侧：版本（多版本时）/ 画面比例 / 画中画 / 旋转屏幕 / 更多
 *   投屏已从这里移除（用户要求先去掉，后续另给位置）
 * · 中央：快退 10 秒 / 播放暂停 / 快进 10 秒（保持原样不动）
 * · 进度条上方：剧名 + 集号
 * · 进度条：加缓冲位置小条
 * · 进度条下方右侧图标：弹幕开关 / 弹幕设置 / 音轨 / 字幕 / 选集
 * · 左下：锁定
 */
@Composable
internal fun Controls(
    ui: VideoUi,
    playing: Boolean,
    duration: Long,
    position: Long,
    buffered: Long,
    onPlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onBack: () -> Unit,
    onPip: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onResize: () -> Unit,
    resizeLabel: String,
    onRotate: () -> Unit,
    rotateLabel: String,
    onLock: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onSpeed: (Float) -> Unit,
    /** 用户口径（2026-11-23）：简介浮层打开状态上报，打开时不自动隐藏控制条。 */
    onInfoOpenChange: (Boolean) -> Unit = {},
    /** 超长集标题滚动期间上报 true，阻止控制条在滚动完前自动隐藏。 */
    onTitleScrollHoldChange: (Boolean) -> Unit = {},
    /**
     * 用户口径（2026-11-23）**OPPO 平板画布旋转时不能重复扣安全区**。
     *
     * 平板走「整层 90° 旋转」兜底时，画布已经是屏幕原始宽高（2520×1680），
     * 系统栏本来就是沉浸隐藏的。但 Controls 内部有 4 处
     * windowInsetsPadding(safeDrawing)，竖屏的 top/bottom inset 旋转后会变成
     * 左右方向的大留白 → 按钮被挤到中间、两侧空一大块。
     *
     * 所以旋转态传 false，让控件贴着画布边缘走；普通全屏仍为 true。
     */
    applyWindowInsets: Boolean = true,
    /**
     * 用户口径（2026-11-26）**播放界面右上角新增「切换播放内核」按钮**。
     *
     * 需求原文：「在播放器的播放界面，右上角现在不是3个按钮吗，
     * 你给我在上边再加一个按钮，就是可以切换播放内核的那个按钮」
     *
     * 做法：点一下就在 ExoPlayer / mpv 之间切换，当场生效（从当前位置续播），
     * 和设置页那个「播放内核」是同一个设置项，两边永远一致。
     * 按钮上的文字显示**当前实际在用的内核**，方便判断。
     */
    engineLabel: String = "",
    onToggleEngine: () -> Unit = {},
) {
    // 统一入口：需要扣安全区时才加这个 Modifier，避免四处各写一遍漏改
    val insetMod = if (applyWindowInsets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
    var scrubbing by remember { mutableStateOf(false) }
    var scrub by remember { mutableFloatStateOf(0f) }
    // 用户口径（2026-11-23）：点底部那一行「S1:E34:标题」弹剧集信息浮层。
    var showInfo by remember { mutableStateOf(false) }
    LaunchedEffect(showInfo) { onInfoOpenChange(showInfo) }
    // 用户口径（2026-11-23）：顶部中间显示系统时间 / 网速 / 电量，每秒刷新
    val status = rememberPlayerStatus()
    /**
     * 用户实测（#215）**右上角网速一直是 0**。
     *
     * 网速不能塞进 `rememberPlayerStatus()` 返回的 state 里 ——
     * 那个 state 在 `LaunchedEffect(Unit)` 中每秒重建一次，
     * 而 `LaunchedEffect(Unit)` 的 key 是常量、协程不会因网速变化重启，
     * 于是它捕获的永远是启动那一刻的值（`"0 B/s"`）。
     *
     * 这里在 Composable 作用域直接取，每次重组/每秒刷新都拿最新值，
     * 与缓冲动画下方的网速共用同一个 `rememberNetSpeed()`。
     */
    val netSpeed = rememberNetSpeed()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 2026-12-05（播放面板比例）按画布短边分手机 / 小平板 / 大平板三档自适应缩放
        val shortEdge = minOf(maxWidth, maxHeight)
        val uiScale = when {
            shortEdge < 480.dp -> 1.02f
            shortEdge < 720.dp -> 1.12f
            else -> 1.24f
        }
        /**
         * 2026-11-29（#279）**修「视频播放艺术字有个大黑框」**。
         *
         * 用户原话：「所有的视频播放艺术字都有个大黑框」
         * （截图《醉梦》：左上角剧名背后一块和画面明显不同的深色矩形）
         *
         * ## 根因
         *
         * 不是 logo 图片的问题（查过：服务器返回的 logo 是 RGBA 透底，
         * `Artwork` 传 `Color.Transparent` 时也不铺任何底色）。
         *
         * 是这一层**顶部遮罩**：
         * ```kotlin
         * Box(height(200.dp).background(
         *     Brush.verticalGradient(listOf(Black.copy(alpha=0.72f), Transparent))
         * ))
         * ```
         * 一条 200dp 高、从 72% 黑渐到透明的横带，本来是给白字垫底用的。
         * 但《醉梦》这种本来就暗的画面，这层 72% 黑压上去以后，
         * 左上角明显比周围更黑，**边界又是一条笔直的横线** ——
         * 看起来就是艺术字背后贴了一块黑方块。
         *
         * ## 改法（对齐 iOS / 主流播放器）
         *
         * ```
         * 高度 200 → 260dp（拉长让过渡更缓）
         * 起始 alpha 0.72 → 0.45（淡一半多）
         * 改成三段渐变：0.45 → 0.18 → 0（中间多一档，消除硬边）
         * 底部遮罩 0.84 → 0.62，同样改成三段
         * ```
         * 白字在亮画面上依然看得清，但在暗画面上不再出现"黑方块"。
         */
        Box(
            Modifier.fillMaxWidth().height(260.dp).background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.45f),
                    0.45f to Color.Black.copy(alpha = 0.18f),
                    1f to Color.Transparent,
                ),
            ),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.58f)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Black.copy(alpha = 0.28f),
                        1f to Color.Black.copy(alpha = 0.62f),
                    ),
                ),
        )

        // ===== 用户口径（2026-11-23，照参考图重排）=====
        // 正中间：只有时间。
        Text(
            status.time,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.TopCenter)
                .then(insetMod)
                .padding(top = 8.dp),
        )
        // 右上角：网速 + 电量百分比 + 电池图标（同一行，紧贴右边）。
        Row(
            Modifier.align(Alignment.TopEnd)
                .then(insetMod)
                .padding(end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 用户口径（2026-11-23）：网速要一直显示，不能时有时无。
            // 之前是 if (status.speed.isNotEmpty()) 才画 —— 取不到采样就整块消失。
            // 现在固定占位，取不到就显示 0 B/s。
            Text(
                /** 直接在 UI 层取最新值（#215），不再走 state 缓存。 */
                netSpeed.ifEmpty { "0 B/s" },
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
            )
            Text("${status.battery}%", color = Color.White, fontSize = 12.sp)
            // 电池图标：随电量变长度（像素风）
            BatteryGlyph(status.battery)
        }

        // ===== 顶栏：返回 + 剧名 + 右侧功能图标 =====
        // 用户口径（2026-11-23）：功能图标整体下移，明显低于「时间」那一行（照参考图）。
        Row(
            Modifier.fillMaxWidth().then(insetMod)
                .padding(horizontal = (12 * uiScale).dp).padding(top = (34 * uiScale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size((44 * uiScale).dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = Color.White, modifier = Modifier.size((24 * uiScale).dp))
            }
            // 用户口径（2026-11-23）：剧名要用服务端挂好的书法艺术字 logo（ImageTags.Logo），
            // 不是普通文字。取不到 logo 才退回文字标题。
            Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                // images() 是 @Composable，必须在 composable 上下文直接调，不能塞进 remember lambda
                val urls = images()
                val logoUrl = remember(ui.item?.id, urls) {
                    ui.item?.let { urls.logo(it, 480) }
                }
                if (logoUrl != null) {
                    Artwork(
                        logoUrl,
                        Modifier.height((40 * uiScale).dp).width((200 * uiScale).dp),
                        contentDescription = ui.title,
                        contentScale = ContentScale.Fit,
                        background = Color.Transparent,
                        alignment = Alignment.CenterStart,
                    )
                } else {
                    Text(
                        ui.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = (18 * uiScale).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            /**
             * 用户口径（2026-11-26）**内核切换按钮放在那排按钮的最左边，样式完全一致**。
             *
             * 需求原文：
             *  · 「你把它加在那3个按钮的左边，变成4个按钮」
             *  · 「那个设置的小图标，那个小齿轮不要，直接就显示EXO/MPV」
             *  · 「我看你好像在下边还加了一个小黑色阴影的框，不要那个框，
             *     就跟原来那3个按钮保持一致就行，相当于多加了一个按钮」
             *
             * 所以：不带底板、不带图标、不带圆角填充，
             * 只有一个同样 60dp 触控区的纯文字按钮（Exo / MPV），
             * 和右边那些图标按钮同一行、同一尺寸、同一视觉重量。
             */
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((4 * uiScale).dp),
            ) {
                if (engineLabel.isNotEmpty()) {
                    TopEngineAction(
                        engineLabel = engineLabel,
                        scale = uiScale,
                        onClick = onToggleEngine,
                    )
                }
                if (ui.sources.size > 1) {
                    /** 2026-12-14：版本按钮同步改成无字纯图标（规范要求四个按钮统一无文字）。 */
                    TopIconAction(Icons.Rounded.VideoSettings, uiScale) { onSheet(Sheet.Versions) }
                }
                TopCustomLabeledAction(resizeLabel, uiScale, onResize) { AspectFitGlyph(uiScale) }
                TopCustomLabeledAction("画中画", uiScale, onPip) { PipBadgeGlyph(uiScale) }
                TopCustomLabeledAction(rotateLabel, uiScale, onRotate) {
                    Icon(
                        Icons.Rounded.ScreenRotation,
                        contentDescription = rotateLabel,
                        tint = Color.White,
                        modifier = Modifier.size((20 * uiScale).dp),
                    )
                }
            }
            // 用户口径（2026-11-23）：右上角三点按钮 + 它打开的菜单**整个删掉**。
            // 只删显示 —— 菜单背后的功能全部保留（旋转屏幕顶栏另有按钮、
            // 跳过片头片尾/定时关闭在设置页可改、切换内核由设置页内核选项控制），
            // 不做任何功能删减。
        }

        // 左侧锁定按钮：半透明圆形底板，与右侧倍速胶囊质感对称
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = (24 * uiScale).dp)
                .size((44 * uiScale).dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.36f))
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .clickable(onClick = onLock),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.LockOpen, "锁定", tint = Color.White, modifier = Modifier.size((21 * uiScale).dp))
        }

        // 右侧倍速胶囊
        SpeedPad(
            speed = ui.speed,
            scale = uiScale,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = (24 * uiScale).dp),
            onChange = onSpeed,
            onPick = { onSheet(Sheet.Speed) },
        )

        /**
         * 用户口径（2026-11-27）**中央只留播放/暂停，去掉左右 ±10 秒按钮**。
         *
         * 原来的 70dp 快退/快进图标占掉了中央一大块，用户要求去掉。
         * 快进快退能力没丢，还有两个入口：
         *  · 双击九宫格（左上后退 10 秒 / 右上快进 10 秒，见 PlayerGestures）
         *  · 底栏进度条拖动
         * `setSeekBackIncrementMs/setSeekForwardIncrementMs`（PlayerFactory）也没动，
         * 那是耳机线控和系统媒体控制用的，和界面按钮无关。
         */
        /**
         * 用户口径（2026-11-28，#205）**缓冲时不要显示中间这个大播放键**。
         *
         * 用户原话：
         * ```
         * 「缓冲的时候中间的大播放按钮删掉，然后三点动画加大，网速也加大」
         * ```
         * 之前这个 95dp 的播放键一直画在正中，和加载中的三点动画叠在一起，
         * 视觉上就是「一个大按钮 + 下面一串小字」，很乱。
         *
         * 现在缓冲中整个不渲染它，让三点动画独占中心区域。
         */
        if (!ui.loading) {
            // 中央播放/暂停：轻盈半透明圆形底板
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size((54 * uiScale).dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.36f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size((28 * uiScale).dp),
                )
            }
        }

        // ===== 底栏：剧名+集号 / 进度条 / 功能图标 =====
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(insetMod)
                .padding(horizontal = 20.dp, vertical = 5.dp),
        ) {
            val previews = ui.previews
            if (scrubbing && previews != null && duration > 0) SeekThumbnail(previews, scrub, duration)

            // 用户口径（2026-11-23）按参考图：这一行只放「S1:E34:本集标题」，
            // 不带剧名、不带分隔点。参考图格式就是   S1:E34:关铁山识破王老五身份
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp)
                    // 用户口径（2026-11-23）：这一行可以点，弹出剧集简介浮层
                    .clickable { showInfo = true },
            ) {
                val code = ui.subtitle   // 可能是 "S1E20  标题" 或 "S1:E34:标题"
                val line = when {
                    code.isEmpty() -> ui.title
                    code.startsWith("S") -> code
                    else -> ui.title
                }
                val epMatch = Regex("""^(S\d+[:：]?E\d+)(?:[\s:：\-]+(.*))?$""", RegexOption.IGNORE_CASE).find(line)
                val epPrefix = epMatch?.groupValues?.getOrNull(1).orEmpty()
                val epBody = if (epMatch != null) epMatch.groupValues.getOrElse(2) { "" } else line
                val scrollState = rememberScrollState()
                val density = LocalDensity.current

                // 控制条隐藏/销毁时务必解除 hold，防止状态卡死
                DisposableEffect(Unit) {
                    onDispose { onTitleScrollHoldChange(false) }
                }

                // 仅在标题超出宽度时滚动一次，全程上报 hold 阻止控制条提前隐藏
                LaunchedEffect(epBody, scrollState.maxValue) {
                    scrollState.scrollTo(0)
                    val maxScroll = scrollState.maxValue
                    if (maxScroll <= 0) {
                        onTitleScrollHoldChange(false)
                        return@LaunchedEffect
                    }
                    onTitleScrollHoldChange(true)
                    try {
                        kotlinx.coroutines.delay(1500)
                        val velocityPxPerSec = with(density) { 36.dp.toPx() }.coerceAtLeast(1f)
                        val durationMs = ((maxScroll / velocityPxPerSec) * 1000f).toInt().coerceAtLeast(800)
                        scrollState.animateScrollTo(
                            value = maxScroll,
                            animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
                        )
                        kotlinx.coroutines.delay(1200)
                    } finally {
                        onTitleScrollHoldChange(false)
                    }
                }

                if (epPrefix.isNotEmpty()) {
                    // 只固定第一个集号前缀（如 S1E20 / S01E20 / S1:E34），不参与滚动
                    Text(
                        epPrefix,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = (16 * uiScale).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (epBody.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            epBody,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = (16 * uiScale).sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .horizontalScroll(scrollState, enabled = false),
                        )
                    }
                } else {
                    Text(
                        epBody,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = (16 * uiScale).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .horizontalScroll(scrollState, enabled = false),
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // 用户口径（2026-11-23）按参考图重做进度条：
                // 细轨道 + 纯白已播放 + 半透明白未播放 + 缓冲条（浅白，夹在轨道层）
                // + 实心白色圆形播放头；时间文字在左侧外侧同一行。
                // 用户口径（2026-11-23）照参考图：时间在进度条左端外侧，
                // 格式是「当前 / 总时长」同行（01:50 / 33:04）。
                Text(
                    buildString {
                        append(formatClock(if (scrubbing) (scrub * duration).toLong() else position))
                        if (duration > 0) {
                            append(" / ")
                            append(formatClock(duration))
                        }
                    },
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontSize = (13 * uiScale).sp,
                )
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    val progress = if (scrubbing) scrub
                    else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                    // 用户口径（2026-11-23）：缓冲段 = 按设置真正落盘的进度（ui.cachedPosition），
    // 不再用 player.bufferedPosition（那只是内核几秒的前向缓冲，和缓存设置无关，
    // 会让用户以为「设了 10GB 缓存怎么只有一小条」）。
    /**
     * 用户口径（2026-11-26）**缓冲条只认「我们自己的缓存进度」**。
     *
     * 旧写法 `maxOf(ui.cachedPosition, buffered)` 把播放器内核那几秒前向缓冲混进来，
     * 于是缓冲条位置一会儿是内核缓冲、一会儿是磁盘缓存，两者混着取最大值 → 忽长忽短。
     *
     * 现在：
     *  · cachedPosition > 0（有本地缓存）→ 只用它，内核缓冲不参与
     *  · cachedPosition == 0（没开缓存）→ 才退回内核缓冲
     */
    /**
     * 2026-12-03（#362）**缓冲条取「磁盘连续缓存」与「内核前向缓冲」的较大值**。
     *
     * 原来写的是 `if (ui.cachedPosition > 0) ui.cachedPosition else buffered`：
     * 只要磁盘缓存有值（`> 0`）就**完全忽略** Exo 自己的前向缓冲。
     * 而这两种缓冲在时间上并不同步：
     * ```text
     * 刚起播（PRELOAD_DELAY_MS 内）  → 磁盘还没写，cachedPosition=0，但 Exo 已缓冲几秒
     * 刚拖动进度之后                 → 新位置磁盘是空的，但 Exo 立刻缓冲了一小段
     * ```
     * 用 `maxOf` 取两者较大值，缓冲条才会在这两个时刻也正常显示。
     */
    val shownBuffered = maxOf(ui.cachedPosition, buffered)
    val bufferedFrac = if (duration > 0) (shownBuffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
                    // 整条高度 26dp，里面自绘：轨道 3dp、缓冲 3dp、播放头直径 14dp
                    Canvas(
                        Modifier.fillMaxWidth().height(39.dp)
                            .pointerInput(duration) {
                                detectTapGestures { offset ->
                                    if (duration > 0) {
                                        val frac = (offset.x / size.width).coerceIn(0f, 1f)
                                        onSeek((frac * duration).toLong())
                                    }
                                }
                            }
                            .pointerInput(duration) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        if (duration > 0) {
                                            scrubbing = true
                                            scrub = (offset.x / size.width).coerceIn(0f, 1f)
                                        }
                                    },
                                    onDragEnd = {
                                        if (duration > 0) onSeek((scrub * duration).toLong())
                                        scrubbing = false
                                    },
                                    onDragCancel = { scrubbing = false },
                                ) { change, _ ->
                                    if (duration > 0) {
                                        scrub = (change.position.x / size.width).coerceIn(0f, 1f)
                                        change.consume()
                                    }
                                }
                            },
                    ) {
                        val cy = size.height / 2f
                        val trackH = (3.0f * uiScale).dp.toPx()
                        val thumbR = (if (scrubbing) 7.5f else 6.0f).let { (it * uiScale).dp.toPx() }
                        val r = androidx.compose.ui.geometry.CornerRadius(trackH / 2f, trackH / 2f)
                        // 未播放轨道（半透明白）
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.30f),
                            topLeft = androidx.compose.ui.geometry.Offset(0f, cy - trackH / 2f),
                            size = androidx.compose.ui.geometry.Size(size.width, trackH),
                            cornerRadius = r,
                        )
                        // 缓冲进度（比轨道稍亮一点，压在轨道上）
                        if (bufferedFrac > 0.001f) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.55f),
                                topLeft = androidx.compose.ui.geometry.Offset(0f, cy - trackH / 2f),
                                size = androidx.compose.ui.geometry.Size(size.width * bufferedFrac, trackH),
                                cornerRadius = r,
                            )
                        }
                        // 已播放（纯白）
                        drawRoundRect(
                            color = Color.White,
                            topLeft = androidx.compose.ui.geometry.Offset(0f, cy - trackH / 2f),
                            size = androidx.compose.ui.geometry.Size(size.width * progress, trackH),
                            cornerRadius = r,
                        )
                        // 播放头：实心白圆
                        drawCircle(
                            color = Color.White,
                            radius = thumbR,
                            center = androidx.compose.ui.geometry.Offset(
                                /**
                                 * 2026-12-14 和缓冲条那个崩溃同源：上下界都是动态值，
                                 * 极窄画布（width < 2*thumbR）时上界会小于下界，
                                 * `coerceIn` 直接抛 IllegalArgumentException。
                                 * 上界自己也夹一下。
                                 */
                                (size.width * progress)
                                    .coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR)),
                                cy,
                            ),
                        )
                    }
                }
                // 用户口径（2026-11-23）：进度条最右侧这个总时长删掉 ——
                // 左边已经是「当前 / 总时长」，右边再写一遍是重复的。
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // 用户口径（2026-11-23）按参考图：左边 上一集 / 暂停 / 下一集；
                // 右边 弹幕开关 / 弹幕设置 / 音轨 / 字幕 / 选集（共 5 个）。
                // 弹幕那两个是这次按用户要求加回来的（之前换成了音轨/字幕/选集）。
                PlayerAction(Icons.Rounded.SkipPrevious, "上一集", onPrevious, scale = uiScale)
                PlayerAction(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "暂停" else "播放", onPlayPause, scale = uiScale)
                // 用户口径（2026-11-23）：只有「下一集已预加载好」时，才在按钮右上角
                // 显示一个白色小圆 + 黑色闪电。预加载没开 / 没跑完 / 没有下一集 → 完全不显示。
                NextEpisodeAction(onNext, warmed = ui.nextPreloaded, scale = uiScale)
                Spacer(Modifier.weight(1f))
                /**
                 * 用户口径（2026-11-27，#22）**弹幕开关和设置合并成一个按钮**。
                 *
                 * 需求原文：
                 *  「这个画圆圈的按钮，点一下是弹幕的设置，左边的那个按钮是点一下打开弹幕和关闭弹幕，
                 *    这两个我想给它融合在一块，把现在画圈的这个弹幕设置按钮给它去掉，
                 *    然后把左边的那个弹幕开关按钮移动到这块，然后点一下弹幕开关的按钮，就是正常开关，
                 *    我想在这个基础上加一个长按弹幕开关的按钮，是这个弹幕的设置，
                 *    相当于把这两个按钮合并成一个，功能还是那些，只不过操作方式变了」
                 *
                 * 所以：点一下 = 开关；长按 = 打开设置面板。
                 */
                DanmakuAction(
                    kind = 0,
                    label = if (ui.danmakuOn) "关闭弹幕" else "开启弹幕",
                    active = ui.danmakuOn,
                    onClick = onToggleDanmaku,
                    onLongClick = { onSheet(Sheet.Danmaku) },
                    scale = uiScale,
                )
                PlayerAction(Icons.Rounded.Audiotrack, "音轨", { onSheet(Sheet.Audio) }, scale = uiScale)
                PlayerAction(Icons.Rounded.ClosedCaption, "字幕", { onSheet(Sheet.Subtitle) }, scale = uiScale)
                if (ui.item?.isEpisode == true) PlayerAction(Icons.AutoMirrored.Rounded.PlaylistPlay, "选集", { onSheet(Sheet.Episodes) }, scale = uiScale)
            }
        }

        // 用户口径（2026-11-23）：点底部的「S1:E34:标题」弹出剧集信息浮层（照参考图）。
        if (showInfo) {
            EpisodeInfoSheet(ui, onDismiss = { showInfo = false })
        }
    }
}

/**
 * 用户口径（2026-11-23）：剧集信息浮层 —— **完全照参考图重做**。
 *
 * 参考图结构（逐项对照，之前几版都做错了）：
 *   ① 顶部：左侧 16:9 剧照 + 右侧文字区
 *   ② 剧名（最大字号、粗体）
 *   ③ S1:E34 - 集标题（第二层，两行分开，不是挤在一行）
 *   ④ ★ + 评分 + 日期（红色五角星，小字号）
 *   ⑤ 剧情/喜剧（纯文字斜杠分隔，不用胶囊标签）
 *   ⑥ 简介正文（完整显示不截断）
 *   ⑦ 「演职人员」分区标题（中大型、左对齐、无图标）
 *   ⑧ 竖版圆角矩形人像卡（约 3:4），下方 姓名 + 角色名（饰 XXX / 导演）
 *
 * 面板：深色半透明、大圆角、点外部关闭。
 */
@Composable
private fun EpisodeInfoSheet(ui: VideoUi, onDismiss: () -> Unit) {
    val item = ui.item ?: return
    val images = xyz.etkn.mobile.ui.components.images()
    val shotUrl = remember(item.id) {
        runCatching { images.primary(item, 640) }.getOrNull()
    }
    val code = buildString {
        val season = item.parentIndexNumber
        val ep = item.indexNumber
        if (season != null && ep != null) append("S$season:E$ep")
    }
    val epTitle = item.name.takeIf { it.isNotBlank() && it != item.seriesName }
    val rating = item.communityRating ?: item.tmdbRating ?: item.doubanRating
    val date = item.premiereDate?.take(10)?.replace("-", "/")

    val metaContent: @Composable (Boolean) -> Unit = { isCompact ->
        // ② 剧名（最大字号）
        Text(
            item.seriesName ?: item.name,
            color = Color.White,
            fontSize = if (isCompact) 22.sp else 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = if (isCompact) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        // ③ 集号 - 集标题（第二层，独立一行）
        if (code.isNotEmpty() || epTitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                listOfNotNull(code.takeIf { it.isNotEmpty() }, epTitle).joinToString(" - "),
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 15.sp,
                maxLines = if (isCompact) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // ④ ★ + 评分 + 日期
        if ((rating != null && rating > 0) || date != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (rating != null && rating > 0) {
                    Text("★", color = Color(0xFFE53935), fontSize = 13.sp)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        String.format(Locale.ROOT, "%.1f", rating),
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 13.sp,
                    )
                    if (date != null) Spacer(Modifier.width(10.dp))
                }
                if (date != null) {
                    Text(
                        date,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                    )
                }
            }
        }
        // ⑤ 类型（纯文字斜杠分隔）
        if (item.genres.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                item.genres.joinToString("/"),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
                maxLines = if (isCompact) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    val bodyContent: @Composable (Boolean) -> Unit = { isCompact ->
        // ⑥ 简介（完整显示）
        item.overview?.takeIf { it.isNotBlank() }?.let { text ->
            Spacer(Modifier.height(if (isCompact) 12.dp else 16.dp))
            Text(
                text,
                color = Color.White.copy(alpha = 0.84f),
                fontSize = 14.sp,
                lineHeight = 22.sp,
            )
        }

        // ⑦⑧ 演职人员
        if (item.people.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text(
                "演职人员",
                color = Color(0xFF8E8E93),
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
            )
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(item.people.take(20), key = { it.id + it.role + it.type }) { person ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(72.dp),
                    ) {
                        // 竖版圆角矩形人像卡（3:4）
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(3f / 4f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF2A2A2A)),
                            contentAlignment = Alignment.Center,
                        ) {
                            val personUrl = remember(person.id, person.imageTag) {
                                runCatching { images.person(person, 200) }.getOrNull()
                            }
                            if (personUrl != null) {
                                xyz.etkn.mobile.ui.components.Artwork(
                                    personUrl,
                                    Modifier.fillMaxSize(),
                                    person.name,
                                    background = Color(0xFF2A2A2A),
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.35f),
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            person.name,
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        // 角色名：演员「饰 XXX」，导演「导演」
                        val subtitle = when {
                            person.type.equals("Director", true) -> "导演"
                            person.role.isNotBlank() && !person.role.equals(person.name, true) ->
                                person.role.trim().let { if (it.startsWith("饰")) it else "饰 $it" }
                            else -> ""
                        }
                        if (subtitle.isNotEmpty()) {
                            Text(
                                subtitle,
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxWidth < 520.dp
        val maxCardHeight = if (compact) (maxHeight * 0.82f).coerceAtLeast(440.dp) else 560.dp

        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = maxCardHeight)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1C1C1E).copy(alpha = 0.96f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { }
                .verticalScroll(rememberScrollState()),
        ) {
            if (compact) {
                // ① 方案 2（竖屏/窄屏）：顶部剧照铺底 + 平滑暗渐变，文字独占 100% 宽度
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 210.dp),
                ) {
                    if (shotUrl != null) {
                        xyz.etkn.mobile.ui.components.Artwork(
                            shotUrl,
                            Modifier.matchParentSize(),
                            item.name,
                            contentScale = ContentScale.Crop,
                            background = Color(0xFF1C1C1E),
                        )
                    }
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color(0xFF1C1C1E).copy(alpha = 0.14f),
                                    0.38f to Color(0xFF1C1C1E).copy(alpha = 0.56f),
                                    0.78f to Color(0xFF1C1C1E).copy(alpha = 0.92f),
                                    1.0f to Color(0xFF1C1C1E).copy(alpha = 0.98f),
                                ),
                            ),
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomStart)
                            .padding(start = 20.dp, end = 20.dp, top = 76.dp, bottom = 4.dp),
                    ) {
                        metaContent(true)
                    }
                }
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
                    bodyContent(true)
                }
            } else {
                // ① 横屏/宽屏：完全保持原样左右排布（200.dp 剧照 + 右侧文字）
                Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier
                                .width(200.dp)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF222222)),
                        ) {
                            if (shotUrl != null) {
                                xyz.etkn.mobile.ui.components.Artwork(
                                    shotUrl,
                                    Modifier.fillMaxSize(),
                                    item.name,
                                    background = Color(0xFF222222),
                                )
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            metaContent(false)
                        }
                    }
                    bodyContent(false)
                }
            }
        }
    }
}

/**
 * 播放器顶部状态：系统时间 / 实时网速 / 电量。
 * 网速用 TrafficStats 两次采样差分（1 秒间隔），取不到就不显示（不编造 0.0）。
 */
/**
 * 顶部状态栏数据。
 *
 * 用户实测（2026-11-28，#215）**缓冲动画下的网速对了，右上角还是 0**。
 *
 * ## 根因：Compose 的状态捕获
 *
 * 原来把网速塞进这个 data class：
 * ```kotlin
 * val netSpeed = rememberNetSpeed()          // 每秒会更新
 * LaunchedEffect(Unit) {                     // ← 只启动一次
 *     while (true) {
 *         state = PlayerStatus(speed = netSpeed)   // ← 捕获的是第一次的值 "0 B/s"
 *         delay(1_000)
 *     }
 * }
 * ```
 * `LaunchedEffect(Unit)` 的 key 是常量，协程**不会因为 netSpeed 变化而重启**，
 * 于是里面读到的永远是启动那一刻捕获的 `"0 B/s"`。
 * 缓冲动画那边直接把 `rememberNetSpeed()` 用在 UI 里，每次重组取最新值，
 * 所以它是对的 —— 两个地方表现不一样，就是这个原因。
 *
 * ## 现在
 *
 * `PlayerStatus` 只留「时间 + 电量」，**网速不进 state**，
 * 直接在 Composable 里调 `rememberNetSpeed()` 渲染。
 * 这样和缓冲动画共用同一个数据源、同一条刷新链。
 */
private data class PlayerStatus(val time: String, val battery: Int)

@Composable
private fun rememberPlayerStatus(): PlayerStatus {
    val context = LocalContext.current
    /**
     * 用户口径（#197）**网速算法统一到一处**。
     *
     * 原来这段 `getUidRxBytes` + 差值的逻辑内联在这里，
     * 现在抽到 `ui/components/NetSpeed.kt` 的 `rememberNetSpeed()`，
     * 让「加载动画下方的网速」和「右上角网速」用同一份实现，
     * 两个数字永远一致。
     */
    var state by remember { mutableStateOf(PlayerStatus("", 0)) }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            /**
             * 用户口径（2026-11-27）**网速只算本应用，不混入系统其他流量**。
             *
             * 原来用 getTotalRxBytes() —— 那是「全机器所有进程的接收总量」，
             * 家里别的设备/后台更新都会算进来，和播放器实际下载速度对不上。
             *
             * 现在用 getUidRxBytes(自己uid)，并且只算 wlan + 移动数据两类，
             * 这样显示的就是「本 App 实际吃到的网速」，和系统状态栏看到的同源。
             *
             * 前提：应用已经产生过网络流量（播放器必然满足），否则返回 UNSUPPORTED。
             */
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
            state = PlayerStatus(
                time = fmt.format(java.util.Date()),
                battery = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0,
            )
            kotlinx.coroutines.delay(1_000)
        }
    }
    return state
}

/** 像素风电池图标：外壳 + 右侧凸起 + 按电量填充的内部格子。 */
@Composable
private fun BatteryGlyph(percent: Int) {
    val level = percent.coerceIn(0, 100)
    val filled = (level / 20f).let { if (level > 0) it.coerceAtLeast(0.6f) else 0f }
    Canvas(Modifier.size(width = 24.dp, height = 12.dp)) {
        val bodyW = size.width - 3.dp.toPx()
        val stroke = 1.5.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx())
        // 外壳
        drawRoundRect(
            color = Color.White,
            size = androidx.compose.ui.geometry.Size(bodyW, size.height),
            cornerRadius = r,
            style = Stroke(width = stroke),
        )
        // 右侧凸起（正极）
        drawRoundRect(
            color = Color.White,
            topLeft = androidx.compose.ui.geometry.Offset(bodyW, size.height * 0.30f),
            size = androidx.compose.ui.geometry.Size(2.5.dp.toPx(), size.height * 0.40f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx()),
        )
        // 内部填充
        if (filled > 0f) {
            val inset = stroke + 1.dp.toPx()
            val innerW = (bodyW - inset * 2) * (filled / 5f)
            drawRoundRect(
                color = Color.White,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(innerW, size.height - inset * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun PlayerAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    scale: Float = 1f,
) {
    IconButton(onClick = onClick, modifier = Modifier.size((44 * scale).dp)) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size((24 * scale).dp))
    }
}

/**
 * 2026-12-05（播放面板比例）**顶栏带文字标签的动作按钮**。
 *
 * 原来顶栏只有图标，用户要的是「图标下面有一行小字标出它是什么」，
 * 这样第一次用的人不用挨个点一遍才知道哪个是画中画、哪个是旋转。
 */
@Composable
private fun TopLabeledAction(
    icon: ImageVector,
    label: String,
    scale: Float,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = (7 * scale).dp, vertical = (4 * scale).dp),
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size((21 * scale).dp))
        Spacer(Modifier.height((2 * scale).dp))
        Text(
            label,
            color = Color.White.copy(alpha = 0.84f),
            fontSize = (9.5f * scale).sp,
            maxLines = 1,
        )
    }
}

/** 2026-12-05 顶栏带文字标签 + 自绘图标（对齐全套渲染图的车线图标样式）。 */
/**
 * 2026-12-14 **顶栏按钮统一成「纯图标、无底板、无文字」**。
 *
 * 用户口径（本次规范模块一）：
 * ```text
 * 去掉底部文字和 Spacer，只留纯白图标
 * 外层热区高 38*scale、水平内边距 8*scale、圆角 10*scale
 * 图标一律放在 22*scale 的 Box 里居中
 * 严禁任何半透明底板 / 阴影框
 * ```
 * `label` 参数保留只为调用点少改一行，实际已不绘制。
 */
@Composable
private fun TopCustomLabeledAction(
    @Suppress("UNUSED_PARAMETER") label: String,
    scale: Float,
    onClick: () -> Unit,
    glyph: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .height((38 * scale).dp)
            .clip(RoundedCornerShape((10 * scale).dp))
            .clickable(onClick = onClick)
            .padding(horizontal = (8 * scale).dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size((22 * scale).dp), contentAlignment = Alignment.Center) { glyph() }
    }
}

/** 2026-12-14 「版本」按钮：与其它三个同规格的纯图标按钮（仅多版本时出现）。 */
@Composable
private fun TopIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    scale: Float,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height((38 * scale).dp)
            .clip(RoundedCornerShape((10 * scale).dp))
            .clickable(onClick = onClick)
            .padding(horizontal = (8 * scale).dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size((22 * scale).dp),
        )
    }
}

/**
 * 2026-12-14 **画面比例图标**：四角括号 + 内部双向斜箭头（两端带箭头尖端）。
 *
 * 规范要求：22*scale 画布，四周各留 2*scale 内边距，
 * 实际视觉主体约 18*scale × 18*scale；线宽 1.85*scale，圆头圆角。
 */
@Composable
private fun AspectFitGlyph(scale: Float) {
    Canvas(Modifier.size((22 * scale).dp)) {
        val s = (1.85f * scale).dp.toPx()
        val stroke = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val c = Color.White
        // 四周内边距 2*scale，视觉主体 18*scale
        val p = (2 * scale).dp.toPx()
        val left = p
        val top = p
        val right = size.width - p
        val bottom = size.height - p
        val arm = (right - left) * 0.26f

        // 四角括号（┌ ┐ └ ┘）
        drawLine(c, Offset(left, top), Offset(left + arm, top), s, StrokeCap.Round)
        drawLine(c, Offset(left, top), Offset(left, top + arm), s, StrokeCap.Round)
        drawLine(c, Offset(right, top), Offset(right - arm, top), s, StrokeCap.Round)
        drawLine(c, Offset(right, top), Offset(right, top + arm), s, StrokeCap.Round)
        drawLine(c, Offset(left, bottom), Offset(left + arm, bottom), s, StrokeCap.Round)
        drawLine(c, Offset(left, bottom), Offset(left, bottom - arm), s, StrokeCap.Round)
        drawLine(c, Offset(right, bottom), Offset(right - arm, bottom), s, StrokeCap.Round)
        drawLine(c, Offset(right, bottom), Offset(right, bottom - arm), s, StrokeCap.Round)

        // 内部左下 → 右上双向斜箭头（两端尖端）
        val x0 = left + (right - left) * 0.30f
        val y0 = bottom - (bottom - top) * 0.30f
        val x1 = right - (right - left) * 0.30f
        val y1 = top + (bottom - top) * 0.30f
        drawLine(c, Offset(x0, y0), Offset(x1, y1), s, StrokeCap.Round)
        val head = (3.2f * scale).dp.toPx()
        // 左下端箭头（指向左下）
        drawLine(c, Offset(x0, y0), Offset(x0 + head, y0), s, StrokeCap.Round)
        drawLine(c, Offset(x0, y0), Offset(x0, y0 - head), s, StrokeCap.Round)
        // 右上端箭头（指向右上）
        drawLine(c, Offset(x1, y1), Offset(x1 - head, y1), s, StrokeCap.Round)
        drawLine(c, Offset(x1, y1), Offset(x1, y1 + head), s, StrokeCap.Round)
    }
}

/**
 * 2026-12-14 **画中画图标**：圆角大框 + 右下角实心小框（去掉原来的「PIP」字母）。
 *
 * 规范要求：主体约 20*scale × 15.5*scale（约 4:3）居中，
 * 大框圆角 3*scale 描边；小框 9.5*scale × 6.8*scale 实心、圆角 2*scale，
 * 略微压住大框右下角边界 —— 这是「画面里嵌画面」的标准意象。
 */
@Composable
private fun PipBadgeGlyph(scale: Float) {
    Canvas(Modifier.size((22 * scale).dp)) {
        /**
         * 2026-12-14 用户口径（真机截图）：
         * 「右下角小矩形太大且直接压在外框边线上，像一坨实心白块粘在边框上」。
         *
         * 改：线宽收细到与其它线框图标一致（1.65），
         * 小窗从 9.5×6.8 缩到 7.2×5.2，并向内退 `gap`，
         * **完全不压边线**，四周留白干净。
         */
        val s = (1.65f * scale).dp.toPx()
        val c = Color.White
        // 主体 20 x 15.5 居中
        val w = (20 * scale).dp.toPx()
        val h = (15.5f * scale).dp.toPx()
        val left = (size.width - w) / 2f
        val top = (size.height - h) / 2f
        val outer = androidx.compose.ui.geometry.Rect(left, top, left + w, top + h)
        drawRoundRect(
            color = c,
            topLeft = outer.topLeft,
            size = outer.size,
            cornerRadius = CornerRadius((3f * scale).dp.toPx()),
            style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // 右下角实心小矩形：缩小并向内退，不碰外框线
        val iw = (7.2f * scale).dp.toPx()
        val ih = (5.2f * scale).dp.toPx()
        val gap = (2.3f * scale).dp.toPx()
        val ix = outer.right - iw - gap
        val iy = outer.bottom - ih - gap
        drawRoundRect(
            color = c,
            topLeft = Offset(ix, iy),
            size = androidx.compose.ui.geometry.Size(iw, ih),
            cornerRadius = CornerRadius((1.5f * scale).dp.toPx()),
        )
    }
}

/**
 * 2026-12-14 **内核切换按钮**：只剩纯白粗体 `Exo` / `MPV`，去掉下面的「内核」小字。
 *
 * 规范要求：热区 38*scale、水平内边距 8*scale、字号 15*scale 粗体、
 * 去掉字体额外内边距并垂直居中，视觉高度与右侧图标主体（约 16–18*scale）匹配。
 */
@Composable
private fun TopEngineAction(
    engineLabel: String,
    scale: Float,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height((38 * scale).dp)
            .clip(RoundedCornerShape((10 * scale).dp))
            .clickable(onClick = onClick)
            .padding(horizontal = (8 * scale).dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            engineLabel,
            color = Color.White,
            fontSize = (15f * scale).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            style = androidx.compose.ui.text.TextStyle(
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

/**
 * 用户口径（2026-11-23）：弹幕那排两个按钮改成参考图的样式 ——
 * 圆角矩形线框（无底板），内部横线/滑块意象，纯线条描边。
 * Material Icons 没有同款，这里用 Canvas 自绘。
 *
 * [kind] = 0 弹幕开关（方框 + 内部字块）；1 弹幕设置（方框 + 内部滑块线）。
 */
@Composable
private fun DanmakuAction(
    kind: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    /**
     * 用户口径（2026-11-27，#22）弹幕设置并入开关：长按打开设置面板。
     * null = 没有长按行为（目前只有弹幕开关会传）。
     */
    onLongClick: (() -> Unit)? = null,
    scale: Float = 1f,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size((44 * scale).dp)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.ChatBubbleOutline,
            contentDescription = label,
            tint = if (active) Color.White else Color.White.copy(alpha = 0.50f),
            modifier = Modifier.size((23 * scale).dp),
        )
    }
}

/**
 * 右侧倍速控件（用户口径 2026-11-23，按参考图）：
 * 半透明深色圆角长条，垂直排列 + / 当前倍速 / −。
 * 点数字本身弹出倍速菜单可直接选。
 */
@Composable
private fun SpeedPad(
    speed: Float,
    modifier: Modifier,
    onChange: (Float) -> Unit,
    onPick: () -> Unit,
    scale: Float = 1f,
) {
    Column(
        modifier
            .clip(RoundedCornerShape((22 * scale).dp))
            .background(Color.Black.copy(alpha = 0.36f))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape((22 * scale).dp))
            .padding(horizontal = (3 * scale).dp, vertical = (6 * scale).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size((34 * scale).dp).clip(CircleShape).clickable {
                onChange((((speed * 10).toInt() + 1) / 10f).coerceIn(0.3f, 4f))
            },
            contentAlignment = Alignment.Center,
        ) { Text("+", color = Color.White, fontSize = (19 * scale).sp, fontWeight = FontWeight.Medium) }

        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onPick).padding(horizontal = (6 * scale).dp, vertical = (4 * scale).dp),
        ) {
            Text(
                String.format(Locale.ROOT, "%.1fx", speed),
                color = Color.White,
                fontSize = (13.5f * scale).sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            )
        }

        Box(
            Modifier.size((34 * scale).dp).clip(CircleShape).clickable {
                onChange((((speed * 10).toInt() - 1) / 10f).coerceIn(0.3f, 4f))
            },
            contentAlignment = Alignment.Center,
        ) { Text("−", color = Color.White, fontSize = (19 * scale).sp, fontWeight = FontWeight.Medium) }
    }
}

/** The frame under the finger while scrubbing, riding above the seek bar. */
@Composable
private fun SeekThumbnail(previews: SeekPreviews, fraction: Float, duration: Long) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        val width = 176.dp
        val height = width / previews.aspectRatio
        val x = ((maxWidth - width) * fraction.coerceIn(0f, 1f))
        Artwork(
            previews.urlAt((fraction * duration).toLong()),
            Modifier.offset(x = x).width(width).height(height).clip(Corner.card)
                .border(1.dp, Color.White.copy(alpha = 0.5f), Corner.card),
            background = Color.Black,
        )
    }
}

/**
 * 用户口径（2026-11-23）：下一集按钮 + 预加载指示。
 * 那个白色小圆里的黑闪电 = 「下一集已经缓存到本地，点了秒开」。
 * 只由 warmed 决定显不显示；warmed 来自 PlaybackCache.isWarmed(下一集 id)。
 */
@Composable
/**
 * 用户口径（2026-11-27，#25）**预加载气泡改小、去掉白圈、往按钮贴近**。
 *
 * 需求原文：
 *  「稍微改一改那个预加载的小气泡，有点太大了，样式也不好看，把那个圈去掉，
 *    就留那个闪电就行，然后也有点太往上了，给它离下一集按钮近一点」
 *
 * 改动：
 *  · 去掉白色实心圆底 —— 只留一个闪电图标，靠阴影保证在浅色画面上也看得清
 *  · 尺寸 17.5dp → 12dp
 *  · 位置从 TopEnd 改成 BottomEnd 的偏移量收小，让它贴着按钮右上角
 */
private fun NextEpisodeAction(onClick: () -> Unit, warmed: Boolean, scale: Float = 1f) {
    Box(contentAlignment = Alignment.TopEnd) {
        PlayerAction(Icons.Rounded.SkipNext, "下一集", onClick, scale = scale)
        if (warmed) {
            /**
             * 用户口径（2026-11-28，#151）**视频播放器的气泡也改成呼吸样式**。
             *
             * 用户原话：
             * ```
             * 「我想把这个效果也放在视频播放器里面，
             *   但是你要注意，视频播放器的组件是白色的」
             * ```
             *
             * ## 配色为什么不能照抄音乐页
             *
             * 音乐页那张卡的底色是 `surfaceContainerHigh`（浅灰），
             * 所以气泡用 `primary`（主题色）+ `onPrimary` 的文字。
             *
             * 而视频播放器这一层是**压在视频画面上**、所有控件都是纯白
             * （见 `PlayerAction`：`tint = Color.White`）。
             * 如果气泡也用白色，会和「下一集」图标糊成一片、看不出边界；
             * 所以这里反过来：
             * ```
             * 底：Color.White        白圆 —— 和图标同色系但更实
             * 图标：Color.Black      黑闪电 —— 在白圆上对比最强
             * ```
             * 白圆 + 黑闪在任何画面上都清楚，也和白色控制组件统一。
             *
             * 呼吸：透明度 0.5 ↔ 1.0，1.6 秒一轮（和音乐页参数一致）。
             */
            val breathe = rememberInfiniteTransition(label = "next-ep-ready")
            val alpha by breathe.animateFloat(
                initialValue = 0.5f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(800, easing = LinearEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
                ),
                label = "next-ep-ready-alpha",
            )
            /**
             * 位置与比例**照抄音乐页的下一首气泡**（用户口径 #153）。
             *
             * 用户原话：
             * ```
             * 「播放器的下一集预加载的小气泡，你参考一下现在音频的那个播放小气泡。
             *   位置和整体的比例，你给我改一改，那个有点不对劲」
             * ```
             *
             * 音乐页（`NowPlaying.kt`）的参数：
             * ```
             * IconButton 48dp / 图标 30dp / 气泡 11dp / 闪电 8dp / offset(-4, 4)
             * ```
             * 视频页的 `PlayerAction` 是 **60dp 按钮 / 30dp 图标**
             * （用户 11-23 要求播放界面整体放大 1.5 倍）。
             *
             * 按钮大 1.25 倍（60÷48），所以气泡和偏移也乘 1.25，
             * 这样相对位置才和音乐页一致 —— 之前用固定 13dp/-4dp 是「按绝对像素抄」，
             * 放在 60dp 按钮上气泡离图标角远了、显得小，就是用户说的「有点不对劲」：
             * ```
             * 气泡  11 × 1.25 = 14dp
             * 闪电   8 × 1.25 = 10dp
             * 偏移  (-4, 4) × 1.25 = (-5, 5)
             * 阴影 2dp（不动，视觉厚度不该放大）
             * ```
             */
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    /**
                     * 用户口径（2026-11-28，#160）**气泡必须贴着「下一集」图标本身**。
                     *
                     * 用户原话：
                     * ```
                     * 「我怎么感觉你那个预加载下一集的小气泡，越改离那个下一集播放的按钮越远呢，
                     *   说的是视频播放的界面啊，不是音频」
                     * ```
                     *
                     * ## 用户是对的，我上一版改反了
                     *
                     * 关键在这个 `Box` 的对齐是 `TopEnd`，而里面的 `PlayerAction`
                     * 是 **60dp 的 IconButton，图标只有 30dp 居中**——
                     * 图标四周各有 **15dp 空白触摸区**。
                     *
                     * 所以气泡（TopEnd 对齐）的偏移量越大，就越靠盒子边缘；
                     * 偏移量越小，反而离居中的图标越远：
                     * ```
                     * offset(-2, 2) → 气泡中心(51, 9)  距图标右上角 8.5dp   ← 上一版，最远
                     * offset(-5, 5) → 气泡中心(48,12)  距图标右上角 4.2dp
                     * offset(-6, 6) → 气泡中心(47,13)  距图标右上角 2.8dp   ← 现在这版
                     * ```
                     * 上一版我把「收小偏移」当成「贴近」了，方向刚好相反。
                     *
                     * ## 为什么不用音乐页的 (-4, 4)
                     *
                     * 音乐页 `IconButton` 是默认 **48dp**（图标 30dp → 每边内缩 9dp），
                     * (-4,4) 在那里距图标约 4dp，视觉上正好。
                     * 视频页内缩是 15dp，同样的 -4 会跑到 10dp 以外。
                     * 所以要按「内缩量之差」补：15-9=6dp 以上。
                     *
                     * 取 (-6, 6)：2.8dp，贴得最紧又不压住图标笔画。
                     */
                    /**
                     * 用户口径（2026-11-28，#162）**还要再近一点**。
                     *
                     * 距图标右上角：
                     * ```
                     * (-6,6) → 2.8dp   上一版
                     * (-7,7) → 1.4dp   现在
                     * ```
                     * 再往外调就会压到图标笔画上了，1.4dp 是「贴着但不重叠」的极限。
                     */
                    .offset(x = (-5 * scale).dp, y = (5 * scale).dp)
                    .size((12 * scale).dp)
                    .graphicsLayer { this.alpha = alpha }
                    .background(Color.White, CircleShape)
                    .shadow(2.dp, CircleShape),
            ) {
                Icon(
                    Icons.Rounded.Bolt,
                    contentDescription = "下一集已预加载",
                    tint = Color.Black,
                    modifier = Modifier.size((8.5f * scale).dp),
                )
            }
        }
    }
}
