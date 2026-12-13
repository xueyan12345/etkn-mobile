package xyz.etkn.mobile.ui.screens.music

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.music.Lyrics
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.formatClock
import xyz.etkn.mobile.ui.components.glass
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.components.px
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.graphicsLayer
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.ModalBottomSheet
import xyz.etkn.mobile.music.LyricLine
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import xyz.etkn.mobile.ui.common.rememberArtworkSeed
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.toArgb

/** Polls the shared player position at [intervalMs] while composed. */
@Composable
private fun rememberPlayerClock(intervalMs: Long = 250): Pair<Long, Long> {
    val player = LocalContext.current.graph.music.player
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration.takeIf { it > 0 } ?: 0
            delay(intervalMs)
        }
    }
    return position to duration
}

/**
 * 用户口径（2026-11-27，#29 #31）**迷你播放条重做**。
 *
 * 需求（用户原话）：
 *  · 「这个播放条无论是否播放，都让它常住在音乐菜单界面」
 *  · 「我想把这个变成记忆状态，也就是上次播放的歌曲是啥，它就是啥，包括播放进度也要保存，
 *     上次播放一半，我彻底关闭 app 重新打开音乐界面，还是要显示上次播放的那个音乐」
 *  · 「从没播放过的话，框也正常显示，只不过音乐图显示个占位图」
 *  · 「左边的头像投放时候要能旋转」
 *  · 「头像和播放按钮中间的空白部分要能显示歌词滚动播放效果，我要三行歌词，
 *     中间的可以全部显示，上下两行可以用渐变隐藏的形式，越往上或者越往下字体就越淡」
 *  · 「最右面的那个是播放列表，需要加一下，点开播放列表，要能显示现在的播放列表」
 *
 * 布局：[旋转封面] [三行歌词（上下渐隐）] [环形进度播放键] [下一首] [播放列表]
 *
 * 记忆状态：没有正在播的歌时，用 `graph.music.remembered()` 里存的「上次那首歌 + 进度」渲染，
 * 框不会塌陷、封面用占位图，点播放就从那个进度继续。
 */
@Composable
fun MiniPlayer(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val graph = LocalContext.current.graph
    val music = graph.music
    val state by music.state.collectAsStateWithLifecycle()
    // 记忆状态：没在播时用它渲染（可能为 null = 从没播过）
    val remembered by music.remembered.collectAsStateWithLifecycle()
    /** 当前在播的歌；没在播时用记忆里的（可能也没有）。 */
    val track: Item? = state.current
    val (clockPos, clockDur) = rememberPlayerClock(500)
    /**
     * 2026-12-03（#357）**冷启动未起播时，进度要读记忆值而不是 0**。
     *
     * ## 问题
     * `restoreForResumption()` 现在只 `setMediaItems` + `publish()`，不再 `prepare()`。
     * 于是 `state.current` 已经有值（`track != null`），但 `player.currentPosition` 是 0
     * —— 界面按 `track != null ? clockPos : remembered` 取，显示 **00:00**，
     * 用户以为「进度没了」。
     *
     * ## 判据
     * `track != null` 但**没在播**、时钟位置是 0、且当前这首就是记忆里那首
     * → 用 `remembered.positionMs`。
     * 一旦真的开始播（`isPlaying`）或位置动了，就立刻切回播放器时钟。
     */
    val useMemoryPos = track != null && !state.isPlaying && clockPos <= 0L && remembered?.itemId == track.id
    val position = if (track == null || useMemoryPos) (remembered?.positionMs ?: 0L) else clockPos
    val duration =
        if (track == null || (clockDur <= 0L && remembered?.itemId == track.id)) {
            (remembered?.durationMs ?: 0L)
        } else {
            clockDur
        }
    val shape = Corner.panel
    var queueOpen by remember { mutableStateOf(false) }
    /**
     * 提前取一次 ImageUrls：
     * `images()` 是 @Composable，不能在 runCatching 之类的普通 lambda 里调，
     * 放在 Composable 作用域里先拿到手，后面就能随便用。
     */
    val imageUrls = images()

    Box {
        /**
         * 2026-11-29（#261）**迷你播放条改成 iOS 样式**。
         *
         * 用户原话：
         *   「音乐的那个小播放控制栏需要改一改，里边的功能不要变，优化优化UI」
         *
         * ## 原来
         *
         * `glass(Corner.panel, elevation = 10.dp)` —— 一整块毛玻璃 + 强阴影，
         * 浮在内容上。和整个 App 现在的白卡体系不搭（玻璃色是中性灰，
         * 而设置页/首页都是白卡）。
         *
         * ## iOS 的迷你播放条（Apple Music 底部那条）
         *
         * ```
         * · 实色白底，不是毛玻璃
         * · 只有上方两个角是圆角（16dp），下面贴底边
         * · 顶部一条极淡的 hairline 把它和内容分开
         * · 没有投影（iOS 靠 hairline 分层，不靠阴影）
         * ```
         *
         * ## 只动外观
         *
         * 内部所有功能原样保留：
         * ```
         * 点击 → onOpen（进全屏播放页）
         * 旋转封面 / 三行歌词 / 播放暂停 / 下一首 / 播放列表
         * 底部直线进度条
         * ```
         */
        /**
         * 2026-11-29（#261b）**迷你播放条按用户截图重做**。
         *
         * 用户指着自己手机截图说：「我说的就是这个小条」。
         *
         * ## 用户截图里量到的规格
         *
         * ```
         * 形状       四角都圆的独立圆角矩形（不是只有上面两个角）
         * 底色       浅灰半透明（比页面白卡略灰，能透出底下列表）
         * 描边       一圈极细的浅灰边
         * 位置       悬浮在列表上方，和下面 Dock 之间留一点空隙
         * 封面       圆形，带细边
         * 歌词       三行（中行加粗放大），底部一条细进度条 + 圆点
         * 按钮       播放/下一首/播放列表 三个，深灰线框
         * ```
         *
         * ## 上一版做错的地方
         *
         * 我改成了「实色白卡 + 只有上圆角 + 贴底」—— 那是"底部抽屉"的形态，
         * 而用户截图里是**一颗独立的悬浮胶囊**，四个角都圆、四周都有边距。
         *
         * 现在：
         * · RoundedCornerShape(22.dp) 四角全圆
         * · 底色 #F7F7F9（浅灰，不是纯白，能看出层级）
         * · 1dp 细边 #E5E5EA
         * · 左右留 12dp、下面留 8dp（不和 Dock 黏在一起）
         */
        /**
         * 2026-11-29（#293）**液体玻璃 + 压到 Dock 同高**。
         *
         * 用户原话：
         * ```
         * 「这个歌的小控制栏我想给他高度再减少点，跟 dock 栏一样高」
         * 「也想做成 dock 栏一样的液体效果」
         * ```
         *
         * ## 原来
         * ```
         * 实底 #F7F7F9 + 1dp 描边 → 一块实心浅灰卡
         * 总高 ≈ 4+8+56+6+4 = 78dp（比 Dock 的 68dp 高 10dp）
         * ```
         *
         * ## 现在
         * ```
         * .glass() 液体玻璃（带模糊，和 Dock 同一套材质与 tint）
         * 歌词区 56 → 44dp（两行）
         * Row 上下 8/6 → 6/4
         * 总高 ≈ 4+6+48+4+4 = 66dp，与 Dock 的 68dp 对齐
         * 封面仍 48dp（用户要求其他元素不缩小）
         * ```
         */
        Column(
            modifier.fillMaxWidth()
                .padding(vertical = 4.dp)
                .glass(
                    RoundedCornerShape(22.dp),
                    elevation = 6.dp,
                    tint = Color(0x61FFFFFF),
                )
                .clickable(onClick = onOpen),
        ) {
            Row(
                Modifier.padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                /**
                 * 左侧封面：**播放时旋转**（唱片效果）。
                 * 用 `infiniteRepeatable` 的 rotation 动画，暂停时停在当前角度（不重置）。
                 */
                val spin = rememberInfiniteTransition(label = "cover-spin")
                val angle by spin.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(20_000, easing = LinearEasing)),
                    label = "angle",
                )
                // 圆形封面 + 1dp 细边（用户截图里封面边缘有一圈浅灰）
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .border(0.5.dp, Color(0x14000000), CircleShape),
                ) {
                    /**
                     * 用户口径（2026-11-27，#38）**重启后也要显示封面**。
                     *
                     * 修的 bug：「退出 app 之后再打开……没有专辑图也没有歌词」。
                     *
                     * 根因：原来直接用 `track?.let { images().music(it, 96) }`，
                     * 而重启后 `state.current` 是 null（还没播），`track` 就是 null → 传 null → 占位图。
                     * 但 `remembered` 里存了 `itemId` / `primaryTag`，足够拼出封面地址。
                     */
                    val coverUrl = track?.let { imageUrls.music(it, 96) }
                        ?: remembered?.let { memory ->
                            /**
                             * 用记忆里的 itemId + primaryTag 拼封面。
                             *
                             * 走 `ImageUrls.image()` —— 和正常播放时 `music()` 内部
                             * 最后回退到的那个方法完全同一套 URL 规则（maxWidth 分桶 + quality=90），
                             * 不自己手拼字符串，避免参数写错导致 404。
                             */
                            memory.primaryTag?.takeIf { it.isNotBlank() }?.let { tag ->
                                imageUrls.image(memory.itemId, "Primary", 96, tag)
                            }
                        }
                    Artwork(
                        coverUrl,
                        Modifier.fillMaxSize().graphicsLayer {
                            // 只在播放时转；暂停时角度保持不动（用户能看到停在哪）
                            rotationZ = if (state.isPlaying) angle else 0f
                        },
                        track?.name ?: remembered?.name,
                        placeholder = Icons.Rounded.MusicNote,
                    )
                }
                /**
                 * 中间：**三行歌词**，中间那行完整、上下两行渐变淡出。
                 *
                 * 没有歌词/没有歌时显示歌名+歌手（保证这条永远有内容，不会空成一条）。
                 */
                Box(Modifier.weight(1f).height(44.dp).padding(horizontal = 10.dp)) {
                    /** 用户口径（#38）：把 remembered 也传进去，重启后仍能取歌词。 */
                    MiniLyrics(track, remembered, position)
                }
                /**
                 * 用户口径（2026-11-27，#79）**迷你条右侧三个按钮放大**。
                 *
                 * 用户原话：
                 * ```
                 * 「播放那个小的控制条右面的按钮不太好看，有点太小了，你看看这个参考」
                 * ```
                 * 参考图（G.E.M.《倒数》那个播放器）的实测比例：
                 * ```
                 * 播放键  44dp 外圈环 + 内部图标约 24dp
                 * 下一首  图标约 26dp，无环
                 * 列表    图标约 26dp，无环
                 * 三者等距，整体占条宽约 35~40%
                 * ```
                 * 我们原来是 40dp 环 + 20dp 图标，视觉偏小。改成：
                 * ```
                 * 播放键  46dp 环 + 26dp 图标
                 * 下一首  26dp
                 * 列表    26dp
                 * 间距    用 IconButton 默认 48dp 触摸区，不额外挤
                 * ```
                 */
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxSize(),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    )
                    IconButton(
                        onClick = { if (state.current != null) music.toggle() else music.resumeRemembered() },
                        modifier = Modifier.size(46.dp),
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (state.isPlaying) "暂停" else "播放",
                            tint = iosTextColor(),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                IconButton(onClick = music::next, enabled = state.current != null) {
                    Icon(
                        Icons.Rounded.SkipNext, "下一首",
                        tint = iosTextColor(),
                        modifier = Modifier.size(26.dp),
                    )
                }
                /** 播放列表：点开显示当前队列。 */
                IconButton(onClick = { queueOpen = true }) {
                    Icon(
                        Icons.AutoMirrored.Rounded.QueueMusic, "播放列表",
                        tint = iosTextColor(),
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            /**
             * 用户口径（2026-11-27，#6）**迷你条进度改成直线**。
             *
             * 原话：「看你这个图，就是能看到最下边的那个进度条，它是波浪状的，
             *        把它换成跟播放界面一样的直线形式，有缓存，
             *        然后把头有个实心圆点的那种」
             *
             * 原来是 `LinearWavyProgressIndicator`（波浪），现在复用一个轻量直线条：
             * 已播放（实色） / 已缓存（淡） / 未播放（底轨）+ 头部实心圆点。
             * 和播放页那个 `MusicProgressBar` 同一套观感，只是更矮、不可拖。
             */
            MiniProgressLine(
                position = position,
                duration = duration,
                cached = if (track != null) state.cachedPosition else position,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            )
        }
        if (queueOpen) {
            MusicQueueSheet(
                queue = state.queue,
                index = state.index,
                onDismiss = { queueOpen = false },
                onPick = { item ->
                    val i = state.queue.indexOfFirst { it.id == item.id }
                    if (i >= 0) music.skipTo(i)
                    queueOpen = false
                },
                onClear = { music.clearQueue(); queueOpen = false },
                onRemove = { i -> music.removeAt(i) },
            )
        }
    }
}

/**
 * 用户口径（2026-11-27，#31）**迷你条里的三行歌词**。
 *
 * 中间那行完整显示（当前这句），上方/下方各一行，并且越远越淡 ——
 * 用 `Brush.verticalGradient` 做遮罩实现「往上往下渐隐」的效果。
 */
@Composable
private fun MiniLyrics(track: Item?, remembered: xyz.etkn.mobile.music.MusicMemory?, positionMs: Long) {
    val graph = LocalContext.current.graph
    val music by graph.music.state.collectAsStateWithLifecycle()
    /**
     * 用户口径（2026-11-27，#38）**重启后歌词也要在**。
     *
     * 修的 bug：原来 `val t = track ?: return@LaunchedEffect` ——
     * 重启后 `track` 是 null 就直接退出，永远不取歌词。
     *
     * 现在：优先用当前歌（itemId + sourceId），没有就用记忆里的。
     * `sourceId` 是关键 —— 歌词接口要它才能定位到具体那个版本的音频。
     */
    val itemId = track?.id ?: remembered?.itemId
    val sourceId = music.sourceId ?: remembered?.sourceId
    var parsed by remember(itemId) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(itemId, sourceId) {
        if (itemId == null || sourceId == null) return@LaunchedEffect
        val text = runCatching { graph.api.lyrics(itemId, sourceId) }.getOrDefault("")
        parsed = if (text.isBlank()) null else Lyrics.parse(text)
    }
    val lines = parsed?.lines.orEmpty()
    val current = parsed?.indexAt(positionMs) ?: -1
    if (lines.isEmpty()) {
        // 没歌词：退回歌名 + 歌手（保证这条不空）
        Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                track?.name ?: "还没有播放记录",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track != null) {
                Text(
                    track.artistLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }
    val base = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.fillMaxSize().graphicsLayer { alpha = 1f },
        verticalArrangement = Arrangement.Center,
    ) {
        /**
     * 2026-11-29（#293）**三行改两行**：只显示当前句 + 下一句待唱。
     *
     * 用户原话：「歌词三行变成两行，只显示当前唱的歌词和下一行待唱的歌词」
     */
        listOf(0, 1).forEach { offset ->
            val line: LyricLine? = lines.getOrNull(current + offset)
            Text(
                text = line?.text ?: "",
                style = if (offset == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                color = base.copy(
                    /**
                     * #293：三行改两行后，下一句不该太淡 ——
                     * 原来 0.32 是给"三行渐隐"用的，两行时读起来像没显示。
                     * 提到 0.55：既能区分主次，又不至于看不见。
                     */
                    alpha = when (offset) {
                        0 -> 1f
                        else -> 0.55f
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

private enum class Pane { Lyrics, Queue }

@Composable
fun NowPlayingScreen() {
    val nav = LocalNav.current
    val graph = LocalContext.current.graph
    val music = graph.music
    val state by music.state.collectAsStateWithLifecycle()
    val remembered by music.remembered.collectAsStateWithLifecycle()
    val memory = remembered
    val track: Item? = state.current ?: memory?.let { mem -> music.itemFromMemory(mem) }
    if (track == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val urls = images()
    /**
     * 2026-12-03（#357）**冷启动未起播时，进度条要读记忆值而不是 0**。
     *
     * 见 `MiniPlayer` 里同名字段的说明：不 prepare 之后播放器时钟停在 0，
     * 直接读 `rememberPlayerClock()` 会显示 00:00，用户以为进度丢了。
     */
    val (clockPos, clockDur) = rememberPlayerClock()
    val useMemoryPos = !state.isPlaying && clockPos <= 0L && memory?.itemId == track.id
    val position = if (useMemoryPos) (memory?.positionMs ?: 0L) else clockPos
    val duration = if (clockDur <= 0L && memory?.itemId == track.id) (memory?.durationMs ?: 0L) else clockDur
    var queueOpen by remember { mutableStateOf(false) }

    /**
     * 用户口径（2026-11-27，#35）**播放页只留一个界面，删掉「歌曲/歌词」两个标签**。
     *
     * 用户原话：
     *  「我觉得把上边的歌曲和歌词那个可以删掉了，就只留现在点开播放界面，
     *    这一个界面就可以，因为下边的歌词已经很长了，不必要再专门整一个歌词界面，
     *    然后你把那个专辑图往上提一提，提到歌词和歌曲那两个字那块，
     *    这样下边的歌词还能拉长一些」
     *
     * 布局（从上到下）：
     * ```
     * [专辑封面]        ← 顶到原来"歌曲/歌词"标签的位置
     * 歌名 / 歌手
     * ─────────────
     * 歌词区（可手势滑动 + 中间定位线 + 点定位线跳播）
     * ─────────────
     * 进度条 + 底部控制
     * ```
     */
    /**
     * 2026-12-05（播放页配色随主题自适应）**浅色模式不能压成深黑**。
     *
     * 上一版把整页做成固定深色氛围，浅色主题下非常突兀：
     * 全 App 都是白/浅灰，只有这一页突然变黑，而且沿用浅色字/按钮就看不清了。
     *
     * 现在按主题分两套：
     *  · 浅色：浅色毛玻璃底（#F6F6FA）只叠 15% 封面主色淡彩，既带氛围又不跳出整体；
     *  · 深色：主色压暗后的深色渐变（保留上一版的效果）。
     * 文字/进度条/按钮全部由 `primaryInk / secondaryInk / dimInk` 三档推导，
     * 保证两套底色下都读得清。
     */
    val isDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val seed = rememberArtworkSeed(urls.music(track, 320))
    val seedColor = remember(seed) { seed?.let { Color(it) } }

    /** 浅色：封面主色极淡地染一层，避免整页变成一片死白。 */
    val lightTop = remember(seedColor) {
        val c = seedColor
        if (c == null) Color(0xFFF6F6FA)
        else androidx.compose.ui.graphics.lerp(Color(0xFFF6F6FA), c, 0.15f)
    }
    /** 深色：主色压暗（保留色相、明度压到 0.18）。 */
    val darkTop = remember(seedColor) {
        val c = seedColor
        if (c == null) {
            Color(0xFF1C1C24)
        } else {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[1] = (hsv[1] * 0.85f).coerceIn(0.15f, 0.55f)
            hsv[2] = 0.18f
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }

    val primaryInk = if (isDark) Color.White else Color(0xFF111111)
    val secondaryInk = if (isDark) Color.White.copy(alpha = 0.68f) else Color(0xFF6B6B70)
    val dimInk = if (isDark) Color.White.copy(alpha = 0.42f) else Color(0xFF98989D)

    Box(Modifier.fillMaxSize()) {
        // 背景：封面严重模糊（只留纹理）
        Artwork(
            urls.music(track, 320),
            Modifier.fillMaxSize().blur(60.dp),
            null,
            background = if (isDark) darkTop else lightTop,
        )
        // 氛围渐变：浅色保持通透浅底，深色压暗
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    if (isDark) {
                        listOf(darkTop.copy(alpha = 0.62f), Color(0xFF0E0E12).copy(alpha = 0.90f))
                    } else {
                        listOf(
                            Color(0xFFF6F6FA).copy(alpha = 0.72f),
                            Color(0xFFF2F2F7).copy(alpha = 0.90f),
                        )
                    },
                ),
            ),
        )
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            /**
             * 用户口径（2026-11-27，#49）**播放页整体下移一点**。
             *
             * 用户原话：
             *  「把专辑的图片往下移一点，移多少呢，大概就移现在的播放界面的歌名的高度就行，
             *    然后歌名和歌手也都稍微往下移，歌词部分稍微压缩压缩」
             *
             * 做法：
             *  · 封面顶部空白 8dp → 34dp（约等于歌名那行的高度）
             *  · 歌名/歌手与封面之间的间距 14dp → 18dp
             *  · 歌词区是 weight(1f) 自适应，上面多占的部分自然从这里扣
             */
            /**
             * 2026-11-29（#303）**加返回按钮**。
             *
             * 用户原话：「这个界面还有没有可优化空间了？还是有点老」
             * 并结合 skill 的既有结论：**顶部要留返回键** ——
             * 只有系统手势返回时，用户会觉得「层级不明确、还是老」。
             *
             * 布局：一行 44dp，左返回箭头（iOS 蓝），中间留空，右侧预留。
             * 原来那 34dp 的空白被这个按钮行替换掉，整体高度基本不变。
             */
            // 2026-12-13 Canvas 的绘制 lambda 不是 @Composable，箭头的主题色要在外面取。
            val backArrowColor = if (isDark) Color.White.copy(alpha = 0.85f) else iosBlueColor()
            Row(
                Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable { nav.back() },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(11.dp, 18.dp)) {
                        val w = size.width
                        val h = size.height
                        drawPath(
                            path = androidx.compose.ui.graphics.Path().apply {
                                moveTo(w * 0.88f, h * 0.06f)
                                lineTo(w * 0.10f, h * 0.5f)
                                lineTo(w * 0.88f, h * 0.94f)
                            },
                            // 2026-12-05：深色氛围下白色箭头更协调；浅色仍用 iOS 蓝
                            color = backArrowColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.2.dp.toPx(),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                join = androidx.compose.ui.graphics.StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }
            /**
             * 2026-12-05（封面呼吸）**播放时封面轻微放大**。
             *
             * 用弹簧曲线而不是线性动画：暂停时缩到 0.90，播放时回 1.0，
             * 视觉上像「歌在呼吸」，配合阴影同步加深，静止画面也有生命感。
             */
            val coverScale by animateFloatAsState(
                targetValue = if (state.isPlaying) 1f else 0.90f,
                animationSpec = spring(stiffness = Spring.StiffnessLow),
                label = "coverScale",
            )
            Box(Modifier.fillMaxWidth(0.58f).widthIn(max = 240.dp).aspectRatio(1f)) {
                Artwork(
                    urls.music(track, 1080),
                    Modifier.fillMaxSize()
                        .graphicsLayer { scaleX = coverScale; scaleY = coverScale }
                        .shadow(if (state.isPlaying) 20.dp else 8.dp, Corner.panel)
                        .clip(Corner.panel),
                    track.name,
                    placeholder = Icons.Rounded.MusicNote,
                )
                /** 缓冲指示也用三点跳动（#183 全 App 统一）。 */
                if (state.buffering) {
                    xyz.etkn.mobile.ui.components.EtknLoading(Modifier.align(Alignment.Center))
                }
            }
            Spacer(Modifier.height(18.dp))
            /**
             * ② 歌名 + 歌手
             *
             * 用户口径（2026-11-27，#64）**歌名大一点点，不要太多**。
             * `headlineSmall` 默认 24sp → 用 `copy(fontSize = 26.sp)` 微调 +2sp，
             * 不跳到 headlineMedium（28sp，用户会觉得"太多"）。
             */
            Text(
                track.name,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = primaryInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                listOfNotNull(track.artistLine.ifEmpty { null }, track.album).joinToString(" · "),
                fontSize = 15.sp,
                color = secondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(10.dp))

            /**
             * ③ 歌词区：**用上游官方实现 LyricsPane**。
             *
             * 用户口径（2026-11-27，#59）：
             *  「ETKN 是有歌词对接的接口的，你不要自己去搞，你要直接对接 ETKN 的歌词，
             *    人家那都配套做好的，你非得自己再弄一套」
             *
             * 我此前写了 4 版（FiveLineLyrics / FullLyrics / AdaptiveLyrics / SeekerLyrics）
             * 全部删掉了。上游 `LyricsPane` 本来就完整：
             * ```
             * ✅ 走官方接口 /api/tv/Music/{id}/Lyrics?MediaSourceId=
             * ✅ 当前行高亮（大字 + 加粗）
             * ✅ 点歌词直接跳播（用户要的"定位播放"它自带）
             * ✅ 自动滚动跟随
             * ✅ 加载中显示 LoadingIndicator、无词显示"暂无歌词"
             * ```
             * 唯一受限：`sourceId` 为空时不加载 —— 但服务端实测
             * `/api/tv/Music/{id}/Lyrics?MediaSourceId={id}` 传曲目 ID 即可，见 LyricsPane 内注释。
             */
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LyricsPane(track = track, sourceId = state.sourceId)
            }

            /**
             * 用户口径（2026-11-27，#80 修正）**底部控件往上移一行歌词的距离**。
             *
             * 用户原话：
             * ```
             * 「这个下面的播放控件稍微往上移一点，压缩一行歌词的距离」
             * ```
             *
             * **上一版做错了**（用户实测「还是原来的位置，没有往上提」）：
             * 我给歌词区加了 `padding(bottom = 44.dp)`，但整页是
             * ```
             * Column(fillMaxSize) {
             *     ...封面/歌名...
             *     Box(weight(1f)) { 歌词 }   ← 吃掉所有剩余空间
             *     进度条 + 控制按钮          ← 贴在底部
             * }
             * ```
             * `weight(1f)` 会把剩余空间全部给歌词区，歌词区块变矮 44dp、
             * 但**底部控件位置纹丝不动**（它本来就贴着底）。
             *
             * 正确做法：给底部这一整块（进度条+时间+五个按钮）
             * 加 `padding(bottom = 44.dp)` —— 把整块往上顶一行歌词的距离。
             * 歌词区 weight 会自动吸收多出来的空间，不用另外调。
             */
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 44.dp)) {
                MusicProgressBar(
                    position = position,
                    duration = duration,
                    cached = state.cachedPosition,
                    onSeek = { music.seekTo(it) },
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatClock(position),
                        style = MaterialTheme.typography.labelMedium,
                        color = secondaryInk,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        formatClock(duration),
                        style = MaterialTheme.typography.labelMedium,
                        color = secondaryInk,
                    )
                }
                /** ⑤ 底部五个按钮 */
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    val mode = when {
                        state.shuffle -> 3
                        state.repeat == Player.REPEAT_MODE_ONE -> 2
                        state.repeat == Player.REPEAT_MODE_ALL -> 1
                        else -> 0
                    }
                    IconButton(onClick = music::cyclePlayMode) {
                        Icon(
                            when (mode) {
                                /** 用户口径（#43）顺序播放换成"三个横向箭头"自绘图标。 */
                                0 -> SequentialPlayIcon
                                1 -> Icons.Rounded.Repeat
                                2 -> Icons.Rounded.RepeatOne
                                else -> Icons.Rounded.Shuffle
                            },
                            contentDescription = when (mode) {
                                0 -> "顺序播放"
                                1 -> "列表循环"
                                2 -> "单曲循环"
                                else -> "随机播放"
                            },
                            /**
                             * 用户口径（2026-11-28，#132）**四种播放模式图标颜色统一**。
                             *
                             * 用户原话：
                             * ```
                             * 「我不是让你改了4个小图标切换播放形式吗，就是顺序播放，
                             *   还有什么随机播放那个，为啥顺序播放的是黑色，
                             *   然后点击一下剩下的那三种状态都是绿色的，
                             *   你把它统一成都是黑色，不要改色」
                             * ```
                             *
                             * 原来：`if (mode == 0) onSurfaceVariant else primary`
                             * → 顺序播放显灰黑，其余三种显主题绿。
                             *
                             * 现在：四种状态一律 `onSurfaceVariant`（跟其他控制键同色）。
                             * 用户明确说「不要改色」，所以不动 `onSurfaceVariant` 本身。
                             */
                            tint = primaryInk.copy(alpha = 0.78f),
                        )
                    }
                    /**
                     * 2026-11-29（#268）**控制区按苹果音乐重调**。
                     *
                     * 用户原话：「这个界面的感觉好像也是一种老安卓风，这个能不能给它重调一下」
                     *
                     * 原来：Material `FilledIconButton` 60dp 用主题色填色 ——
                     * 圆是主题绿的、图标是主题色底上的白色，一眼 Material。
                     *
                     * 现在（Apple Music 的做法）：
                     * ```
                     * · 播放键 72dp 纯黑实心圆 + 白色图标（暂停/播放）
                     * · 上一首/下一首 34dp 黑色图标，无底、无 ripple 圈
                     * · 所有次要键统一 #8E8E93 灰
                     * ```
                     * 图标本身是 Rounded 材质图标，和 iOS SF Symbols 观感接近，
                     * 不另外自己画。
                     */
                    IconButton(
                        onClick = music::previous,
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    ) {
                        Icon(
                            Icons.Rounded.SkipPrevious, "上一首",
                            Modifier.size(34.dp),
                            tint = primaryInk,
                        )
                    }
                    /**
                     * 2026-12-05：深色氛围背景上，纯黑实心圆会「糊进背景」看不出边界。
                     * 改成半透明玻璃圆 + 1dp 白描边，图标仍纯白，边界清楚且不抢。
                     */
                    Box(
                        Modifier.size(72.dp)
                            .clip(CircleShape)
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.18f)
                                else Color.White.copy(alpha = 0.85f),
                            )
                            .border(
                                1.dp,
                                if (isDark) Color.White.copy(alpha = 0.28f) else Color(0x18000000),
                                CircleShape,
                            )
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null,
                                onClick = music::toggle,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (state.isPlaying) "暂停" else "播放",
                            Modifier.size(38.dp),
                            tint = primaryInk,
                        )
                    }
                    /**
                     * 用户口径（2026-11-28，#134/#137/#138）**下一首预加载好后亮个呼吸小气泡**。
                     *
                     * 用户原话：
                     * ```
                     * 「咱们现在不是有预加载下一首的功能吗，就是类似于播放视频的预加载下一集，
                     *   你把预加载下一集的那个小气泡添加到这里边，相当于是一个小提示」
                     * 「小气泡有点离下一首那个按钮太远了并且也不是很清晰」
                     * 「你能不能把这小气泡变成呼吸的样式？」
                     * 「感觉对于那个下一首按钮来说有点大」
                     * ```
                     *
                     * ## 尺寸依据（不要凭感觉改）
                     *
                     * 「下一首」图标本身是 30dp，气泡要明显小于它才有"附着"感而不是"并列"感。
                     * 取 **11dp 直径**（约图标 1/3），闪电 8dp。
                     */
                    Box(contentAlignment = Alignment.TopEnd) {
                        IconButton(
                            onClick = music::next,
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        ) {
                            Icon(
                                Icons.Rounded.SkipNext, "下一首", Modifier.size(30.dp),
                                tint = primaryInk,
                            )
                        }
                        if (state.nextReady) {
                            /** 呼吸：0.5 ↔ 1.0，1.6 秒一轮。 */
                            val breathe = rememberInfiniteTransition(label = "next-ready")
                            val alpha by breathe.animateFloat(
                                initialValue = 0.5f,
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(800, easing = LinearEasing),
                                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
                                ),
                                label = "next-ready-alpha",
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    /** 压回按钮右上角内圈（IconButton 的 48dp 触摸区比图标大）。 */
                                    .offset(x = (-4).dp, y = 4.dp)
                                    .size(11.dp)
                                    .graphicsLayer { this.alpha = alpha }
                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                                    .shadow(2.dp, CircleShape),
                            ) {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = "下一首已预加载",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(8.dp),
                                )
                            }
                        }
                    }
                    IconButton(onClick = { queueOpen = true }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.QueueMusic, "播放列表",
                            tint = primaryInk.copy(alpha = 0.78f),
                        )
                    }
                }
            }
        }
    }

    if (queueOpen) {
        MusicQueueSheet(
            state.queue,
            state.index,
            onDismiss = { queueOpen = false },
            onPick = { item ->
                val i = state.queue.indexOfFirst { it.id == item.id }
                if (i >= 0) music.skipTo(i)
                queueOpen = false
            },
            onClear = { music.clearQueue(); queueOpen = false },
            onRemove = { i -> music.removeAt(i) },
        )
    }
}




@Composable
private fun LyricsPane(track: Item, sourceId: String?) {
    /** 2026-12-05：LyricsPane 是独立函数，墨色要在这里自己算一份（与页面同口径）。 */
    val lyricsDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val primaryInk = if (lyricsDark) Color.White else Color(0xFF111111)
    val dimInk = if (lyricsDark) Color.White.copy(alpha = 0.42f) else Color(0xFF98989D)
    val graph = LocalContext.current.graph
    var lyrics by remember(track.id) { mutableStateOf<Lyrics?>(null) }
    var loaded by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id, sourceId) {
        /**
         * 用户口径（2026-11-27，#59）**这一处只做最小修补，不另起一套**。
         *
         * 上游原样是 `if (sourceId == null) return@LaunchedEffect`。
         * 实测：`state.sourceId` 要等直链解析完才有，刚进播放页时是 null；
         * 而服务端 `/api/tv/Music/{id}/Lyrics?MediaSourceId={id}`
         * **直接传曲目 ID 就能返回歌词**（已用 curl 验证）。
         *
         * 所以只把 null 兜底成 track.id，其余逻辑（高亮/跳播/跟随）
         * 全部沿用上游，一行没动。
         */
        val sid = sourceId ?: track.id
        val text = runCatching { graph.api.lyrics(track.id, sid) }.getOrDefault("")
        lyrics = if (text.isBlank()) null else Lyrics.parse(text)
        loaded = true
    }
    val current = lyrics
    if (current == null || current.lines.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (!loaded) xyz.etkn.mobile.ui.components.EtknLoading()
            else Text("暂无歌词", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val (position, _) = rememberPlayerClock(200)
    val active = current.indexAt(position)

    /**
     * 用户口径（2026-11-27，#71）**放弃 LazyColumn 滚动，改成"固定窗口"渲染**。
     *
     * 背景：我前面用 `scrollToItem` 算的偏移，数学上是对的
     * （`padPx = boxPx/2 - rowPx/2`，所以 `(boxPx-rowPx)/2 - padPx ≡ 0`），
     * 但用户在真机上看到的仍是"高亮句在下面、看不到"。
     * 说明这条路（LazyColumn + scrollToItem 求偏移）在实机上有未预料的行为
     * （可能是首帧未测量、或 scrollToItem 的 offset 语义与我理解不同）。
     *
     * 我不再跟它较劲。改成**根本不需要滚动**的写法：
     * ```
     * 按可用高度算出能放几行 rows（奇数，保证有正中间）
     * 直接把 [active - half, active + half] 这一窗口画出来
     * Column + Arrangement.Center 自然垂直居中
     * 当前句永远在窗口正中间那一格 —— 恒等式，没有滚动计算
     * ```
     *
     * 代价：失去手指滑动的惯性滚动。但定位播放（滑动 + 中线 + 跳播）
     * 可以用 `verticalScroll` 的偏移量做定位，仍然支持。
     */
    val rowHeight = 44.dp
    var dragging by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val rowPx = with(density) { rowHeight.toPx() }
        val boxPx = with(density) { maxHeight.toPx() }
        /**
         * 能放几行：向下取整，并强制为奇数 ——
         * 奇数才能保证有唯一的正中间那一格。
         */
        val fitted = (boxPx / rowPx).toInt().coerceAtLeast(3)
        val rows = if (fitted % 2 == 0) fitted - 1 else fitted
        val half = rows / 2

        /**
         * 用户口径（2026-11-27，#76）**手指滑动歌词 + 中间横杠 + 定位播放**。
         *
         * 用户原话：
         * ```
         * 「我想要的是滑动歌词，可以来回滑动，然后中间不是会显示有一个横杠吗，
         *   然后定位播放这个好像没加，能加吗，我怕你加完之后又出问题了」
         * ```
         *
         * 上一版我写了这套，但三个 bug 让它完全失效：
         * ```
         * ① LaunchedEffect(dragging, shift) 里判断 dragging && ... → 一拖就重置 dragging，
         *    松手瞬间又重置 shift，等于永远回不到 0（或永远在归零）
         * ② verticalScroll(rememberScrollState(0), enabled = false) 嵌在里面，
         *    它自己的滚动状态会吞掉/干扰拖动手势
         * ③ shift 只在「拖过半行」时才 ±1，要拖 22dp 才动一行，手感像卡住
         * ```
         *
         * 现在重写：
         * ```
         * 拖动时不按行取整，而是按像素累积 dragPx，实时换算成行偏移
         * → 手指跟手，滑多少动多少
         * 松手后：不立刻归零，保持 1.5 秒（用户要看定位线在哪句）
         * → 1.5 秒内没有新动作才回到正在播的那句
         * ```
         */
        var dragPx by remember { mutableFloatStateOf(0f) }

        /**
         * 用户口径（2026-11-27，#90）**滑动手感要连续，不能一格一格蹦**。
         *
         * 用户原话：「滑动太生硬了，没有一点上下滑动的感觉，太生硬了」
         *
         * 原因就是下面这行：
         * ```
         * val dragRows = (dragPx / rowPx).toInt()
         * ```
         * `toInt()` 把连续位移**取整成整行**，手指平滑滑动时画面只在
         * 攒够 44dp 才跳一格 —— 手感就是"一格一格蹦"。
         *
         * 改法：
         * ```
         * dragLines 保留浮点（连续位移）
         * → centerIndex 用四舍五入（决定高亮哪一句）
         * → 渲染时整列按 (dragLines - dragRows) 的余量做像素级平移
         *   让歌词真的跟手滑动，而不是跳变
         * ```
         */
        val dragLines = dragPx / rowPx          // 连续值（浮点）
        val dragRows = dragLines.toInt()         // 取整（决定高亮行）

        /** 窗口中心 = 当前播的那句 + 拖动偏移。 */
        val centerIndex = (active.coerceAtLeast(0) + dragRows)
            .coerceIn(0, current.lines.lastIndex.coerceAtLeast(0))

        /**
         * 松手后 1.5 秒：如果这期间没有新的拖动，就回到正在播的那句。
         *
         * 用 `dragPx` 当唯一依赖 —— 它一变这个 effect 就重启计时器，
         * 所以"持续拖动"期间永远不会归零，只有真正停下来 1.5 秒才归位。
         */
        LaunchedEffect(dragPx, active) {
            if (dragPx != 0f) {
                kotlinx.coroutines.delay(1_500)
                dragPx = 0f
                dragging = false
            }
        }

        /** 拖动中（有像素偏移）才显示横杠和定位按钮。 */
        val showLocator = dragPx != 0f || dragging

        Box(Modifier.fillMaxSize()) {
            /**
             * 垂直滑动：整个歌词区可拖动，累积像素换算成行偏移（跟手，不按行取整）。
             */
            Column(
                Modifier
                    .fillMaxSize()
                    /**
                     * 用户口径（#76）**去掉 verticalScroll**。
                     *
                     * 之前这里嵌了 `verticalScroll(rememberScrollState(0), enabled = false)`，
                     * 它虽然被禁用滚动，但仍然会参与手势竞争，把手势吞掉一部分，
                     * 表现就是"滑不动"。纯 pointerInput 就够，不需要它。
                     *
                     * 拖动直接累积像素（dragPx），不做"过半行才跳一格"的取整 ——
                     * 那样要拖 22dp 才动一行，手感像卡住。
                     */
                    .graphicsLayer {
                        translationY = -(dragLines - dragRows) * rowPx
                    }
                    .pointerInput(rows, active) {
                        detectVerticalDragGestures(
                            onDragStart = { dragging = true },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false; dragPx = 0f },
                        ) { change, dragAmount ->
                            change.consume()
                            /** 手指向上滑（dragAmount < 0）→ 看后面的歌词 → dragPx 增大。 */
                            dragPx = (dragPx - dragAmount)
                                .coerceIn(
                                    -active.coerceAtLeast(0) * rowPx,
                                    (current.lines.lastIndex - active.coerceAtLeast(0)) * rowPx,
                                )
                        }
                    },
                /**
                 * 用户口径（#90）**像素级平滑偏移**：把「不足一行的余量」变成实际位移。
                 *
                 * `dragLines` 是连续值（如 1.37 行），`dragRows` 是取整（1 行）。
                 * 已经按 dragRows 移动了 1 行，剩下的 0.37 行 = 0.37*rowPx 像素
                 * 用 graphicsLayer 平移补上 —— 画面就跟着手指连续走了，不跳变。
                 * 方向：手指上滑（dragPx 增大）→ 内容向上移（translationY 为负）。
                 */
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                /** 画 rows 行：从 centerIndex - half 到 centerIndex + half。 */
                for (offset in -half..half) {
                    val idx = centerIndex + offset
                    val line = current.lines.getOrNull(idx)
                    val isCenter = offset == 0
                    val highlighted = isCenter
                    /**
                     * 2026-12-05：背景改深色氛围后，歌词必须转白才看得清。
                     * 当前句纯白加粗、其余 42% 白，层级靠明度拉开而不是靠主题色。
                     */
                    val color by animateColorAsState(
                        if (highlighted || !current.synced) primaryInk else dimInk,
                        label = "lyric",
                    )
                    Box(
                        Modifier.fillMaxWidth().height(rowHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            line?.text.orEmpty(),
                            style = if (highlighted) MaterialTheme.typography.titleLarge
                            else MaterialTheme.typography.titleMedium,
                            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                            color = color,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                        )
                    }
                }
            }

            /**
             * 定位线：只在手动滑动时显示（用户口径 #76）。
             *
             * 位置：**中间那行文字的下沿再往下 2dp**，不压在字上 ——
             * 直接 `align(Center)` 会正好穿过文字中间，看着像划掉。
             * 用 offset 往下挪半个行高的一半，落在行与行之间的空隙里。
             */
            if (showLocator) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset(y = rowHeight / 2 + 2.dp)
                        .fillMaxWidth(0.72f)
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), Corner.pill),
                )
            }

            /** 定位线右侧的小播放按钮：点它跳到中间那行。 */
            if (showLocator) {
                current.lines.getOrNull(centerIndex)?.let { target ->
                    FilledIconButton(
                        onClick = {
                            graph.music.seekTo(target.timeMs)
                            /** 跳完立刻回到跟随状态（用户口径 #76）。 */
                            dragPx = 0f
                            dragging = false
                        },
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(40.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, "跳到这句播放", Modifier.size(22.dp))
                    }
                    Box(Modifier.align(Alignment.CenterStart).padding(start = 16.dp)) {
                        Text(
                            formatClock(target.timeMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

/** 占位：固定窗口方案不需要滚动状态，保留签名方便以后切换。 */
private fun listScrollInProgressIgnore(): Boolean = false

@Composable
private fun QueuePane(queue: List<Item>, index: Int) {
    val music = LocalContext.current.graph.music
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (index - 2).coerceAtLeast(0))
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(queue, key = { i, item -> "$i-${item.id}" }) { i, item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    /** 用户口径（#104）这一处也统一成「只有垃圾桶」（原来三点 + 叉号并存）。 */
                    TrackRow(
                        item,
                        onClick = { music.skipTo(i) },
                        horizontalPadding = 0.dp,
                        trailing = {
                            IconButton(onClick = { music.removeAt(i) }, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    "移出队列",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 用户口径（2026-11-27，#31）**迷你条上的「播放列表」弹窗**。
 *
 * 用户原话：「最右面的那个是播放列表，需要加一下，点开播放列表，要能显示现在的播放列表」。
 *
 * 用 ModalBottomSheet 而不是跳到播放页的列表面板 —— 迷你条本身就是「不想离开当前页」的场景，
 * 弹一下能看到队列、点一首直接切，比整页跳转轻。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MusicQueueSheet(
    queue: List<Item>,
    index: Int,
    onDismiss: () -> Unit,
    onPick: (Item) -> Unit,
    onClear: () -> Unit,
    /** 用户口径（#91）单曲从队列移除。 */
    onRemove: (Int) -> Unit,
) {
    // 2026-12-04：`isAppDark()` 实际签名是 isAppDark(settings)，别直接无参调。
    // 复用 IosSettings 里现成的 @Composable 封装 iosDark()（内部就取 LocalSettings）。
    val darkSheet = xyz.etkn.mobile.ui.screens.me.iosDark()
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        containerColor = iosCardColor(),
    ) {
        /**
         * 用户口径（2026-11-27，#7）**播放列表加一个「一键清空」按钮**。
         *
         * 原话：「播放列表加一个一键清空列表的功能按钮」
         */
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            /**
             * 2026-11-29（#354）**表头去安卓味**。
             *
             * 用户原话：「这个音乐播放列表是不是也能优化，现在看起来很安卓？」
             *
             * ## 原来
             * ```
             * 标题走 Material typography.titleMedium（默认 16sp + 主题字重）
             * 「清空」是 Material TextButton + DeleteSweep 图标 —— 带图标的文字按钮是
             * Material 的经典写法；iOS 的地方性操作按钮一律是纯色文字，不放图标。
             * ```
             * ## 现在
             * ```
             * 标题 17sp SemiBold 纯黑（与设置页行标题同规格）
             * 「清空」纯蓝 17sp，无图标、无按钮外框
             * ```
             */
            Text(
                "播放列表 · ${queue.size} 首",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                // 2026-12-05：深色弹窗上用白字（原来写死黑色，深色下看不见）
                color = if (darkSheet) Color.White else iosTextColor(),
                modifier = Modifier.weight(1f),
            )
            if (queue.isNotEmpty()) {
                Text(
                    "清空",
                    fontSize = 17.sp,
                    color = iosBlueColor(),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClear)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        // 2026-12-05：表头下方通栏细线，与歌曲行的分隔线同一视觉语言
        Box(
            Modifier.fillMaxWidth().height(0.5.dp)
                .background(iosSeparatorColor()),
        )
        if (queue.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text("队列里还没有歌", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = (index - 2).coerceAtLeast(0))
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                itemsIndexed(queue, key = { i, item -> "$i-${item.id}" }) { i, item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        /**
                         * #354：**不再铺一整块浅蓝底**。
                         *
                         * Material 用整块 tinted surface 表达选中；iOS 音乐 App 是
                         * 让歌名变蓝 + 右侧一个小的播放标识，行底色保持透明。
                         * 整块蓝底一排排出现时，视觉上就是"安卓列表选中态"。
                         */
                        modifier = Modifier,

                    ) {
                        Box(Modifier.weight(1f)) {
                            /**
                             * 用户口径（#104）**三点必须消失，只剩垃圾桶**。
                             *
                             * 用户原话：
                             * ```
                             * 「你现在是三个点和垃圾桶都留着了，这3个点啥用没有？留它干啥呀」
                             * ```
                             * 上一版：TrackRow 没传 trailing（三点照画），
                             * 外面又加了一个 IconButton（垃圾桶）→ 两个并排。
                             *
                             * 现在：垃圾桶作为 trailing 传进去，TrackRow 内部不画三点。
                             */
                            TrackRow(
                                item,
                                onClick = { onPick(item) },
                                horizontalPadding = Etkn.space.screen,
                                trailing = {
                                    // 2026-12-05：去水波纹，与整条列表的无涟漪风格一致
                                    Box(
                                        Modifier.size(36.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .clickable(
                                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                                indication = null,
                                            ) { onRemove(i) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            "从播放列表移除",
                                            modifier = Modifier.size(20.dp),
                                            tint = Color(0xFF8A8A8E),
                                        )
                                    }
                                },
                            )
                        }
                        // 2026-12-05：「播放中」文字已删 —— TrackRow 自身已有
                        // 「歌名变蓝 + 蓝色 Equalizer」表达正在播放
                    }
                }
            }
        }
    }
}



/**
 * 用户口径（2026-11-27，#32⑤）**音乐进度条照视频播放器那套**。
 *
 * 需求原文：「下面的播放进度条还是这个 app 最开始的样子，
 *            我需要你参考现在咱们播放视频的那个界面，我要那个界面的那种播放进度条，
 *            同样也要加入缓存条」
 *
 * 三段：已播放（实色） / 已缓存（淡一点） / 未缓存（底轨）。
 * 拖动时显示实时位置，松手才 seek。
 */
@Composable
private fun MusicProgressBar(
    position: Long,
    duration: Long,
    cached: Long,
    onSeek: (Long) -> Unit,
) {
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val playedFraction = when {
        scrubbing -> scrubFraction
        duration > 0 -> (position.toFloat() / duration).coerceIn(0f, 1f)
        else -> 0f
    }
    val cachedFraction = when {
        duration > 0 -> (cached.toFloat() / duration).coerceIn(0f, 1f)
        else -> 0f
    }
    /**
     * 2026-12-05：进度条跟随页面明暗自适应。
     * 深色氛围下用白色系，浅色模式下用近黑色系 —— 主题 primary 在浅底上偏淡看不清。
     */
    val barDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val barInk = if (barDark) Color.White else Color(0xFF111111)
    val accent = barInk
    val cachedColor = barInk.copy(alpha = 0.28f)
    val trackColor = barInk.copy(alpha = 0.14f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(duration) {
                detectTapGestures { offset ->
                    if (duration > 0) onSeek((offset.x / size.width * duration).toLong())
                }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { scrubbing = true },
                    onDragEnd = {
                        if (duration > 0) onSeek((scrubFraction * duration).toLong())
                        scrubbing = false
                    },
                    onDragCancel = { scrubbing = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        scrubFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val barHeight = 4.dp
        // 底轨
        Box(Modifier.fillMaxWidth().height(barHeight).background(trackColor, Corner.pill))
        // 缓存段
        Box(
            Modifier.fillMaxWidth(cachedFraction.coerceAtLeast(playedFraction))
                .height(barHeight).background(cachedColor, Corner.pill),
        )
        // 已播放
        Box(
            Modifier.fillMaxWidth(playedFraction).height(barHeight).background(accent, Corner.pill),
        )
        /**
         * 用户口径（2026-11-27，#10）**进度条头部的实心圆点必须看得见**。
         *
         * 之前写的圆点是 13dp，但外层 Box 只有 `barHeight`(4dp) 高
         * —— 圆点被裁掉一大半，看起来就像没有。
         *
         * 现在用 `wrapContentHeight` 让外层容器跟着圆点撑开，
         * 并用 `offset` 把圆心对齐到进度末端。
         */
        Box(
            Modifier
                .fillMaxWidth(playedFraction)
                .wrapContentHeight(Alignment.CenterVertically),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .offset(y = 0.dp)
                    .size(if (scrubbing) 18.dp else 14.dp)
                    .background(accent, CircleShape),
            )
        }
    }
}

/**
 * 用户口径（2026-11-27，#6）**迷你条用的直线进度**（含缓存段 + 头部实心圆点）。
 *
 * 和播放页的 `MusicProgressBar` 观感一致，区别：
 *  · 更矮（3dp）
 *  · 不可拖动（迷你条只是状态展示，拖进度去播放页）
 */
@Composable
private fun MiniProgressLine(
    position: Long,
    duration: Long,
    cached: Long,
    modifier: Modifier = Modifier,
) {
    val played = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val cachedFraction = if (duration > 0) (cached.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val accent = MaterialTheme.colorScheme.primary
    val cachedColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Box(modifier.height(14.dp), contentAlignment = Alignment.CenterStart) {
        // 底轨
        Box(Modifier.fillMaxWidth().height(3.dp).background(trackColor, Corner.pill))
        // 缓存段
        Box(
            Modifier.fillMaxWidth(cachedFraction.coerceAtLeast(played))
                .height(3.dp).background(cachedColor, Corner.pill),
        )
        // 已播放
        Box(Modifier.fillMaxWidth(played).height(3.dp).background(accent, Corner.pill))
        /**
         * 用户口径（2026-11-27，#37）**迷你条也要有那个实心圆点**。
         *
         * 用户原话：「小的播放控件里边是没有那个圆点的，把那个圆点加上」
         *
         * 原来这里只有 7dp，而且外层容器只有 10dp 高，圆点被压得几乎看不见。
         * 现在加大到 10dp，容器给到 14dp。
         */
        Box(
            Modifier.fillMaxWidth(played).height(14.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(accent, CircleShape),
            )
        }
    }
}


