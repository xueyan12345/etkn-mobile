package xyz.etkn.mobile.ui.screens.detail

import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.MediaSource
import xyz.etkn.mobile.data.model.resolutionLabel
import xyz.etkn.mobile.data.update.formatBytes
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.actions.LocalItemMenu
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.actions.rememberItemPress
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.WhileStarted
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.ArtworkBackButton
import xyz.etkn.mobile.ui.components.ArtworkIconButton
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.PersonAvatar
import xyz.etkn.mobile.ui.components.PosterCard
import xyz.etkn.mobile.ui.components.RatingScore
import xyz.etkn.mobile.ui.components.SectionHeader
import xyz.etkn.mobile.ui.components.formatClock
import xyz.etkn.mobile.ui.components.formatDuration
import xyz.etkn.mobile.ui.components.formatRating
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.components.px
import xyz.etkn.mobile.ui.components.shelf
import xyz.etkn.mobile.ui.nav.AppNav
import xyz.etkn.mobile.ui.nav.DownloadsRoute
import xyz.etkn.mobile.ui.nav.EpisodesRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.PersonRoute
import xyz.etkn.mobile.ui.nav.TopLevel
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Motion
import xyz.etkn.mobile.ui.theme.HeroTitleStyle
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.PillToggle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import xyz.etkn.mobile.ui.actions.ItemPress
import xyz.etkn.mobile.ui.components.PersonCard
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.ui.unit.sp
import xyz.etkn.mobile.data.model.Chapter
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Divider
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Tune
import xyz.etkn.mobile.data.model.MediaStream
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.foundation.shape.CircleShape
import xyz.etkn.mobile.ui.components.rememberImageAspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.OutlinedTextField
import xyz.etkn.mobile.player.OnlineSubtitle
import xyz.etkn.mobile.player.SubtitleSearch
import xyz.etkn.mobile.ui.components.IosAlertDialog

@Composable
fun DetailScreen(id: String) {
    val vm = graphViewModel(key = id) { DetailViewModel(it, id) }
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    LaunchedEffect(deleted) { if (deleted) nav.back() }
    var resumed by remember { mutableStateOf(false) }
    // Coming back from the player: refresh progress / watched state.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (resumed) vm.load() else resumed = true }
    WhileStarted(vm) { vm.followServer() }

    /**
     * 用户口径（2026-11-23）**页面级滚动状态**：放在 AnimatedContent 之外，
     * 这样切集（data 变了、内容重组）时它不会被重建，滚动位置得以保持。
     */
    val pageList = rememberLazyListState()

    // The page fades in when its data arrives rather than replacing a spinner.
    /**
     * contentKey 用「ready / not-ready」而不是具体类：
     * 切集时 state 始终是 Load.Ready（ViewModel 的 load() 已保证不进 Loading），
     * key 不变 → AnimatedContent 不会换页 → 子树不重建 → 滚动位置保持、无硬切。
     */
    AnimatedContent(
        state,
        contentKey = { it is Load.Ready },
        transitionSpec = { contentSwap() },
        label = "detail",
    ) { s ->
        when (s) {
            Load.Loading -> LoadingState()
            is Load.Failed -> Box(Modifier.fillMaxSize()) {
                ErrorState(s.message, vm::load)
                ArtworkBackButton(nav::back, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(8.dp))
            }
            is Load.Ready -> DetailContent(s.value, vm, nav, pageList)
        }
    }
}

private fun contentSwap() = fadeIn(tween(Motion.FADE_IN, delayMillis = Motion.FADE_OUT)) togetherWith fadeOut(tween(Motion.FADE_OUT))

/**
 * 用户口径（2026-11-27，#13）**整页不做动画，动画只给选集行**。
 *
 * 我上一版给这里加了 180ms 整页淡入，用户明确要求撤掉：
 * 「你做选中集的动画不是我想要的，你先把这个恢复成上一版的样子」
 * 「我不是要加整个详情界面的动画，我只是要在切集的那个一行，也就是选集的那个板块加移动的那个动画」
 *
 * 所以这里恢复成直接透传（上一版的样子）。
 * 切集时的过渡由 EpisodeShelf 里的选中框平滑移动实现，见 EpisodeShelf。
 */
@Composable
private fun Swap(data: DetailData, content: @Composable (DetailData) -> Unit) {
    content(data)
}

/**
 * The page takes its colours from the artwork ([ArtworkTheme]); on phones the header, meta lines
 * and actions are centred under the logo, on wide windows they stay left-aligned.
 */
@Composable
private fun DetailContent(
    data: DetailData,
    vm: DetailViewModel,
    nav: AppNav,
    /** 页面级滚动状态：切集不重建，保证滚动位置保持（用户口径 2026-11-23）。 */
    hoistedList: androidx.compose.foundation.lazy.LazyListState,
) {
    val item = data.item
    /**
     * 用户口径（2026-11-24）**详情页不再按剧集画面动态取色**（方案A）。
     *
     * 之前：backdrop 变 → rememberArtworkSeed 重新取色 → ArtworkTheme 重建整套
     * Material3 配色（seedColorScheme + tintedSurfaces + etknTokens）
     * → 整棵子树重组重绘。切一集就重算一遍，又慢又生硬。
     *
     * 现在：直接用 App 主题色（设置里的服务器主题色），主题在切集时完全不变，
     * 只有真正变化的内容（主图/标题/简介/选中态）重组 → 这才是丝滑的关键。
     */
    run {
        val episodes by vm.episodes.state.collectAsStateWithLifecycle()
        /**
         * 用户口径（2026-11-23）**滑动位置要跨切集保持**。
         *
         * 原来这里是 rememberLazyListState()，作用域在 DetailContent 内。
         * 每次切集 data 变化 → ArtworkTheme(seed) 的 seed 变化 → 整棵子树重组
         * → LazyListState 被重新创建 → 滚动位置丢失（表现为「突然跳回顶部」）。
         *
         * 现在用 hoistedList 从外层传进来，生命周期跟着页面、不跟着 data。
         */
        val list = hoistedList
        val collapsed by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
        val haze = rememberHazeState()
        /**
     * 用户口径（2026-11-23）：手机端详情页原来整体居中，平板端左对齐，两边看着不一致。
     * 现在手机也统一成左对齐（和平台端一致）：简介、标签、标题、按钮全部靠左。
     * 这个开关保留，将来要恢复手机居中只需改回 !wide。
     */
    val centered = false
        val seriesId = if (item.isSeries) item.id else item.seriesId
        val press = rememberItemPress(item, allowCast = true)
        /**
         * 用户口径（2026-11-23）**切集不许把页面滚回顶部**。
         *
         * 这里原来有：
         *   LaunchedEffect(item.id) { if (list.firstVisibleItemIndex > 0 ...) list.animateScrollToItem(0) }
         * 每换一集强制滚回顶部 —— 用户滚到「章节/演职人员」再点别的集，
         * 整页被拉回初始位置，看着像重新加载了一遍（参考视频里的应用不会这样）。
         *
         * 现在完全删除：滚动位置由 LazyListState 自己保持，
         * 切集只刷新内容，不动视口。
         */

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            /**
             * 2026-11-29（#365）**撤销 #362 的 contentPadding 做法**。
             *
             * #362 给 LazyColumn 加 `contentPadding(top = 状态栏 + 44dp)` 想让图下移，
             * 结果引入了更严重的问题（用户实测反馈）：
             * ```
             * 「上一版本把海报往下平移了，原来的海报最底下好像是有一个白罩还是黑罩，
             *   现在好像那个白罩黑罩没移，所以导致下边特别黑。稍微往上点就特别白」
             * ```
             *
             * ## 为什么
             * `contentPadding` 只在 item 外层加空白，**不改变 header Box 自身的高度**。
             * 头部那块 Box 是 `height = maxWidth * 1.08f` 固定的，加了内边距之后
             * 内部可用高度被压掉 ~90dp，海报被裁、两层渐变遮罩又按原高度画 →
             * 遮罩和图的相对位置全错了。
             *
             * ## 正确做法
             * 让图老老实实铺满头部 Box（坐标原点和遮罩一致），
             * 顶栏改成**半透明**盖上去 —— 这才是沉浸式详情页的常见形态，
             * 图不会被"裁掉上半部分"，只是上面盖了一层可读性遮罩。
             */
            /**
             * 2026-11-29（#373g）**整个内容往下挪一个顶部横条的高度**。
             *
             * 用户原话：
             * ```
             * 「原来的是咋弄的，原版不是显示正常吗，现在只不过在原来的基础上，
             *   上面加了个白色横条，你就在原版的基础上，往下移动一个横条的宽度就行了啊」
             * ```
             *
             * 顶部那条白色导航栏（`GlassBackBar`：状态栏 + 44dp）是叠在内容上层的，
             * 它自己铺了实色底，所以海报图被它盖住了上半部分。
             *
             * 解法就是用户在说的那句：**内容整体下移一个导航栏高度**。
             * 用 `contentPadding(top = ...)` —— 只把内容起点往下推，
             * 不改变头部 Box 自身的高度（高度公式保持原版 `maxWidth * 1.08f`）。
             *
             * 顶部 inset = 状态栏高度 + 44dp（导航栏本体）
             */
            val topInset = with(androidx.compose.ui.platform.LocalDensity.current) {
                WindowInsets.statusBars.getTop(this).toDp() + 44.dp
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().glassSource(haze),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = topInset),
            ) {
                item(key = "header", contentType = "header") { Swap(data) { DetailHeader(it, centered, vm) } }
                item(key = "actions", contentType = "actions") { Swap(data) { ActionRow(it, centered, vm, nav, press) } }
                if (item.mediaSources.size > 1) {
                    item(key = "versions") { VersionRow(item.mediaSources, data.selectedSource, vm::selectSource) }
                }
                item(key = "info", contentType = "info") {
                    /**
                     * 用户口径（#166）把「整部剧简介」传给 InfoBlock 做切换。
                     *
                     * `data.seriesItem` 是单集页早就拉好的那条「剧集」数据
                     * （头部大图/艺术字用的同一个对象），它的 `overview` 就是整部剧简介 ——
                     * **不需要额外请求**。
                     *
                     * 电影/Video 的 `seriesItem` 为 null，传 null → 不显示切换标签。
                     */
                    Swap(data) { InfoBlock(it.item, centered, it.seriesItem?.overview) }
                }
                if (seriesId != null && (item.isSeries || item.isSeason || item.isEpisode)) {
                    item(key = "episodes", contentType = "episodes") {
                        EpisodeShelf(
                            state = episodes,
                            seasons = if (item.isEpisode) emptyList() else data.seasons,
                            currentId = item.id.takeIf { item.isEpisode },
                            /**
                             * 用户口径（2026-11-26）：把当前集的真实集号传进去，
                             * 让选集分页区间能一次算对（不再依赖列表加载状态而乱跳）。
                             */
                            currentNumber = item.indexNumber,
                            list = vm.episodes,
                            onSeason = { vm.selectSeason(seriesId, it) },
                            // On an episode's page the others replace it in place; elsewhere they open.
                            onOpen = { if (item.isEpisode) vm.show(it.id) else nav.open(it) },
                            // 用户口径（2026-11-24）：不再按画面取色，seed 用默认值 null
                            onAll = { nav.to(EpisodesRoute(seriesId, episodes.seasonId, item.seriesName ?: item.name)) },
                        )
                    }
                }
                // 用户口径（2026-11-23）：先「章节」后「演职人员」，和参考图顺序一致。
                ChaptersSection(item, data.seriesItem, nav)
                /**
                 * 用户口径（2026-11-27）**季卡区搬到「演职人员」上方**。
                 *
                 * 位置口径（用户原话）：「放在演员的上方、剧集列表的下方」。
                 * 实际顺序：剧集列表 → 章节 → 季卡 → 演职人员
                 *（章节区夹在剧集列表和演职人员之间，所以季卡落在章节之后）。
                 *
                 * 同时把它从「只有剧集层显示」放宽到「单集页也显示」——
                 * 因为剧集层现在会自动跳到具体某一集（见 DetailViewModel.load），
                 * 若不加这条，进到单集页后季卡就没了，用户也就没法换季。
                 */
                /**
                 * 用户口径（2026-11-27，#15）**只有一季也要显示这个区域**。
                 *
                 * 原来条件是 `data.seasons.size > 1` —— 单季剧永远看不到季卡区，
                 * 用户也就没法确认「这部片有几个季、现在在看哪一季」。
                 * 现在只要拿得到季列表（>=1）就显示，单季时就一张卡。
                 */
                if ((item.isSeries || item.isSeason || item.isEpisode) && data.seasons.isNotEmpty()) {
                    item(key = "seasons", contentType = "seasons") {
                        Column(Modifier.padding(top = Etkn.space.section)) {
                            SectionHeader("季", showChevron = false)
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = Etkn.space.screen),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(data.seasons, key = { it.id }) { season ->
                                    SeasonCard(
                                        season = season,
                                        seriesItem = data.seriesItem ?: data.item.takeIf { it.isSeries },
                                        forceSeriesPoster = data.isHomeVideoSeries,
                                        selected = season.id == episodes.seasonId,
                                        onClick = { seriesId?.let { vm.selectSeason(it, season.id) } },
                                    )
                                }
                            }
                        }
                    }
                }
                if (item.people.isNotEmpty()) {
                    item(key = "people") {
                        Column(Modifier.padding(top = Etkn.space.section)) {
                            SectionHeader("演职人员", showChevron = false)
                            LazyRow(contentPadding = PaddingValues(horizontal = Etkn.space.screen), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                // 参考图：竖向圆角矩形大卡，下方姓名 + 「饰 角色名」两行居中
                                items(item.people.take(40), key = { it.id + it.role }) { person ->
                                    PersonCard(person, onClick = { nav.to(PersonRoute(person.id, person.name)) })
                                }
                            }
                        }
                    }
                }
                /**
                 * 用户口径（2026-11-28，#140）**演职人员下方加「媒体信息」+ 可横滑的视频/音频卡片**。
                 *
                 * 用户原话：
                 * ```
                 * 「他最下边那个视频和音频的卡片，而是对应这一个视频所有的媒体信息，
                 *   也就是他可能有多个音轨多个视频啥的，然后它就下边那个卡片可以左右滑动，
                 *   它要把所有的信息都列出来」
                 * 「这些信息在 ETK 的服务器上都有」
                 * 「你就完全给它复刻过来就行，这些都放在演员的下边」
                 * ```
                 *
                 * 位置：演职人员 → **媒体信息** → 所属合集（用户明确「放在演员的下边」）。
                 *
                 * 一集可能有多条流（实测 item-23147 有 1 视频 + 3 音频），
                 * 所以卡片做成横滑，一条流一张卡。
                 */
                techSource(data)?.let { src ->
                    val streams = src.streams.filter {
                        it.type == "Video" || it.type == "Audio" || it.type == "Subtitle"
                    }
                    if (streams.isNotEmpty()) {
                        item(key = "media-info") {
                            MediaInfoSection(src, streams, item)
                        }
                    }
                }
                shelf("collections", "所属合集", data.collections) { PosterCard(it, onClick = { nav.open(it) }) }
                shelf("similar", "相似推荐", data.similar) { PosterCard(it, onClick = { nav.open(it) }) }
                item(key = "bottom") { Spacer(Modifier.height(LocalBottomInset.current + 24.dp)) }
            }
            GlassBackBar(
                title = item.seriesName?.takeIf { item.isEpisode || item.isSeason } ?: item.name,
                collapsed = collapsed,
                haze = haze,
                onBack = nav::back,
                /**
                 * 2026-11-29（#367）**分级从导航栏撤下**。
                 *
                 * 用户原话：
                 * ```
                 * 「首先分级制度放在最上面不好看，把它拿下来，
                 *   放到三行媒体信息的最右边上方的位置，
                 *   显示形式跟之前的一样带点阴影和动态调节的防止看不清」
                 * 「然后拿掉分级之后，剩下的剧名要在上面居中」
                 * ```
                 *
                 * 分级改由 `MediaInfoSection` 渲染在右栏三行媒体信息的右上角，
                 * 那里是压在渐变上的白字，所以沿用 `RatingBadge`（带阴影）。
                 */
                badge = null,
            ) { onGlass ->
                // 用户口径（2026-11-23）：右上角三个图标 —— 下载 / 收藏 / 已播放。
                // 原来的搜索按钮删掉（没用），位置换成下载。
                DetailTopActions(item, null, onGlass, vm, seriesItem = data.seriesItem)
            }
        }
    }
}

/**
 * 用户口径（2026-11-23）**章节按参考图重做**：
 *
 *  ① 每个章节都有缩略图（宽卡 + 圆角），不再是纯文字
 *  ② 缩略图下方：章节名（居中）+ 时间码（灰色居中）
 *  ③ **点击章节直接从那个时间点播放**（这是关键，之前点了没反应）
 *  ④ 没有缩略图的章节用占位卡（浅色底 + 图标），不留空白
 *
 * 数据来源：服务端 Chapters（片头 / 片头结束 / 片尾 等 marker 也在其中）。
 * 播放跳转复用 nav.play(item, resume=false, startTicks=章节起点)。
 */
private fun androidx.compose.foundation.lazy.LazyListScope.ChaptersSection(
    item: Item,
    seriesItem: Item?,
    nav: AppNav,
) {
    /**
     * 用户口径（2026-11-26）**章节区只显示片头 / 片头结束 / 片尾三类**。
     *
     * 规则：
     *  · 只保留 markerType ∈ {IntroStart, IntroEnd, CreditsStart}
     *  · 正片章节（普通分段）全部过滤掉
     *  · 三类一个都没有 → 整块「章节」不渲染（标题也不出现），电影通常就是这种情况
     *  · 有一部分的显示那一部分（有啥显示啥）
     */
    val chapters = item.chapters.filter { c ->
        c.name.isNotBlank() && c.markerType in SKIP_MARKERS
    }
    if (chapters.isEmpty()) return
    item(key = "chapters") {
        Column(Modifier.padding(top = Etkn.space.section)) {
            SectionHeader("章节", showChevron = false)
            LazyRow(
                contentPadding = PaddingValues(horizontal = Etkn.space.screen),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(chapters.size) { index ->
                    val chapter = chapters[index]
                    ChapterCard(
                        chapter = chapter,
                        item = item,
                        seriesItem = seriesItem,
                        onPlay = {
                            /**
                             * 点击章节 = 从该时间点起播。
                             * 章节起点是 ticks（100ns 单位），播放器要毫秒，所以 /10_000。
                             * 注意不能用 resume=true —— 那是「续播上次进度」，
                             * 会覆盖掉章节起点。
                             */
                            val startMs = (chapter.startTicks / 10_000L).coerceAtLeast(0L)
                            nav.play(item, resume = false, startMs = startMs)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 单个章节卡：缩略图（16:9 宽卡）+ 章节名 + 时间码。
 *
 * 缩略图地址走 ETKN 的 chapter 图接口；服务端没给图时用占位卡
 * （浅色底 + 书本/章节图标），保证一排卡片高度一致、不留空洞。
 */
@Composable
private fun ChapterCard(chapter: Chapter, item: Item, seriesItem: Item?, onPlay: () -> Unit) {
    /**
     * 用户口径（2026-11-23）**章节缩略图不能是纯黑**。
     *
     * 现状：images().chapter() 永远返回一个 URL（String 而非 String?），
     * 服务器没生成该章节图时那个地址 404 → 渲染成纯黑方块，很难看。
     * 而且因为永远非空，「没图就显示占位图标」的分支根本走不到。
     *
     * 现在的三级回退：
     *  ① 章节自己真的有图（imagePath 或 imageTag 非空）→ 用章节图
     *  ② 没有 → 回落到这部剧的横版图（landscape → backdrop → poster）
     *  ③ 连横版图都没有 → 占位图标（浅色底 + 书本），绝不出现纯黑
     */
    val urls = images()
    val hasOwnImage = !chapter.imagePath.isNullOrBlank() || !chapter.imageTag.isNullOrBlank()
    /**
     * 用户口径（2026-11-24）**章节没图时用「整部剧」的封面，不是单集图**。
     *
     * 上一版这里调 urls.landscape(item, 480)，item 是【当前这一集】——
     * 而 landscape() 内部第 2 条是 `if (item.isEpisode) item.imageTags["Primary"]`，
     * 于是「片头结束」那张直接取了本集自己的剧照，跟别的章节不是同一张，
     * 屏幕上就出现「三张会议场景 + 一张男主特写」的乱象。
     *
     * 现在只用【父级/系列级】的图，绝不碰 episode 自己的 Primary：
     *  ① 父级横版 Thumb（parentThumbItemId + parentThumbTag）—— 首选，16:9 正好
     *  ② 父级背景图（parentBackdropItemId + parentBackdropTags）
     *  ③ 系列海报（seriesId + seriesPrimaryTag），用 ContentScale.Crop 居中裁
     *  ④ 都没有 → 占位图标
     * 这样同一集内所有章节卡都是同一张系列封面，干净一致。
     */
    val thumb: String? = when {
        hasOwnImage -> urls.chapter(item, chapter, 480)
        // Reuse data.seriesItem (same source as DetailHeader) so landscape cover resolves
        // reliably: Thumb → Backdrop → Primary poster, falling back to seriesCover(item).
        else -> seriesItem?.let { urls.landscape(it, 480) } ?: urls.seriesCover(item, 480)
    }
    Column(
        Modifier
            /** 用户口径（#92）：放大到跟演员图一样大，横版 16:9。 */
            .width(Etkn.space.episodeCard)
            .clip(Corner.card)
            .clickable(onClick = onPlay),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(Corner.card)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Artwork(thumb, Modifier.fillMaxSize(), chapter.name, contentScale = ContentScale.Crop)
            } else {
                // 没有缩略图：占位卡（参考图里「片头结束 / 章节 1」就是这种浅色卡 + 图标）
                Icon(
                    Icons.Rounded.MenuBook,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Text(
            chapter.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Text(
            formatClock(chapter.startTicks / 10_000),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
        )
    }
}

@Composable
private fun DetailHeader(data: DetailData, centered: Boolean, vm: DetailViewModel) {
    val item = data.item
    val urls = images()
    val align = if (centered) Alignment.CenterHorizontally else Alignment.Start
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        /**
         * 2026-11-29（#368）**头图不再被上下裁掉**。
         *
         * 用户反馈（手机 + 平板都提到）：
         * ```
         * 「手机版的图显示好像也不全，你看看」
         * ```
         * 实测截图：海报区 1164×980（约 1.19:1），素材是 16:9 backdrop，
         * `Artwork` 默认 `ContentScale.Crop` 按宽度铺满 → 上下各裁一截，
         * 人物头部被切。之前误以为是渐变遮罩的问题。
         *
         * ## 处理
         * 容器高度按 16:9 算（`maxWidth * 9/16`），素材原比例装进去不裁；
         * 若该剧退回的是竖版 poster，则用 3:4，裁幅也比 1.08:1 小得多。
         * 上下限 220~420dp，宽屏时不会高得离谱。
         */
        /**
         * 2026-11-29（#373）**头图按素材真实比例动态匹配，不裁不剪**。
         *
         * 用户原话：
         * ```
         * 「人家这个图，你不要给切，不要给剪，是多大是多大，
         *   咱们按照动态匹配就完事了呗，无论是平板还是手机显示都动态匹配，
         *   平板就当手机做，只需要都按照手机优化就可以」
         * ```
         *
         * 之前三次都不对：1.08:1 裁头、固定 16:9 压没、220~420 夹住太矮。
         * 现在让图片自己决定：Artwork 回调真实宽高比 → 容器 aspectRatio() 撑开。
         */
        /**
         * #373c：**比例由素材来源决定，不再依赖运行时探测**。
         *
         * 前两版都想从图片加载结果反推比例，实测回调没触发（painter 未测量 /
         * 容器高度已定死导致 Coil 请求的就是扁图），兜底值一直是 16:9，
         * 但容器却按 16:9 也算不出正确高度 —— 因为 `aspectRatio` 用的 16:9
         * 在 1164px 宽下应该得到 655px 高，实测只有 397px。
         *
         * 说明真正的问题不在这里：**容器高度被外层限制住了**。
         * 见下方 `heightIn` 相关修复。
         */
        /**
         * #373e：**真正的动态比例 —— 用 Coil 的 Size 结果，而不是 painter**。
         *
         * 用户质疑得对：「我要动态显示，确定值能行吗，图不一样大吧？」
         *
         * ## 前几版为什么拿不到真比例
         * ```
         * ① painter.intrinsicSize  → onSuccess 时 painter 还没测量，返回 Unspecified
         * ② st.result.image        → 拿到的是**解码后按请求尺寸降采样**的图，
         *                            且我们请求 URL 带了 maxWidth，比例可能已被服务端改过
         * ```
         * ## 现在
         * `AsyncImage` 的 `onSuccess` 里读 `st.result.image.width/height` 仍然不够稳，
         * 所以改成 **Coil 的 `Size`**：在 `ImageRequest` 上挂 `size(Size.ORIGINAL)`，
         * 让 Coil 按原图尺寸解码，`result.image` 就是原始像素，比例必然正确。
         *
         * 兜底：比例未到达前用 16:9（绝大多数 backdrop 是它），到了立刻重排。
         */
        val widthPx = maxWidth.px()
        /**
         * 2026-11-29（#373g）**回到原版公式，只加一个横条高度的下移**。
         *
         * 用户原话：
         * ```
         * 「我想说原来的是咋弄的，原版不是显示正常吗，现在只不过在原来的基础上，
         *   上面加了个白色横条，你就在原版的基础上，往下移动一个横条的宽度就行了啊」
         * ```
         *
         * 说得对。原版 `maxWidth * 1.08f`（手机）/ `maxWidth * 0.42f`（平板）
         * 一直是显示正常的，图片用 `Crop` 铺满、人物完整。
         * 我自己一路把高度公式改来改去（16:9、aspectRatio、比例探测……），
         * 反而把原本正常的显示搞坏了 —— 连续 5 版都没修对。
         *
         * 现在：**完全恢复原版高度公式**，唯一变化是内容整体下移一个导航栏高度
         * （见下方 `contentPadding`，即状态栏 + 44dp）。
         */
        val height = if (maxWidth >= 600.dp) (maxWidth * 0.42f).coerceIn(340.dp, 520.dp)
                     else (maxWidth * 1.08f).coerceIn(360.dp, 560.dp)
        /**
         * 头图 URL 计算（恢复原位置，Box 内部使用）。
         */
        val currentSeason = data.seasons.firstOrNull { it.id == item.seasonId }
            ?: data.seasons.firstOrNull { it.id == data.target?.seasonId }
        val seasonArt = currentSeason.let { season ->
            if (season == null) null
            else urls.backdrop(season, widthPx) ?: urls.poster(season, widthPx)
        }
        /**
         * **计算头图用的对象也必须是「同一部剧」**，否则两拍算出的 URL 不同。
         *
         * 第一拍 `data.seriesItem == null` → artFor = item（可能是剧集，也可能是某一集）
         * 第二拍 seriesItem 到位          → artFor = seriesItem
         * 两个对象的 imageTags/backdropTags 可能不同 → URL 不同 → 重新请求。
         *
         * 现在：只要知道剧的 id，就优先用 `seriesItem`；还没到就等，
         * 用 `seriesId` 拼——因为服务端图片是按 id + tag 取的，
         * 只要 id 和 tag 不变，URL 就不变。
         */
        val artFor = data.seriesItem ?: item
        /**
         * **优先用「稳定来源」算头图 URL，不让数据轮次改变它**（修「背景图闪一下」）。
         *
         * 用户原话：
         * ```
         * 「这个背景图为啥会闪一下啊？本来都已经加载出来了，还要闪一下」
         * ```
         *
         * ## 闪的机制
         * 详情页两轮数据、两套 item：
         * ```
         * 第一轮（种子/列表精简 item）→ 算出 A 图 → 画出来
         * 第二轮（seriesItem 完整数据）→ 算出 B 图 → Coil 重新请求 → 又闪一次占位
         * ```
         * 根因是**同一个画面在两轮里用了不同的 item 去算 URL**。
         *
         * ## 修法：优先 stableId
         * 单集/季页的稳定来源是 `seriesId`（整部剧），剧集/电影页是 `item.id`。
         * 用它拼 URL，两轮算出来的结果**完全一致** → 不会重新请求。
         * ```
         * stableId = item.seriesId ?: item.id
         * ```
         * 只有当稳定 id 拼不出图时，才退回原来的多级 try。
         */
        val stableId = artFor.seriesId?.takeIf { it.isNotBlank() } ?: artFor.id
        /**
         * **头图 URL 只用 stableId 拼，不掺 seasonArt / 多级兜底**。
         *
         * `seasonArt` 依赖 `data.seasons`（第一拍是空的、第二拍才有），
         * 多级兜底又各自依赖 artFor 的不同字段 ——
         * 只要这些输入在两拍里不同，URL 就会变，图片就重新请求。
         *
         * 现在：Backdrop → Primary，两级都只用 `stableId + tag`。
         * 同一部剧里 tag 不变，所以两拍 URL 完全相同。
         */
        /**
         * 头图 URL 统一走 `urls.headerArt`：
         *  - 服务端对 **Episode** 也返回 BackdropImageTags，但该 backdrop 图不存在（404），
         *    所以单集不看自己的 backdropTags；只取剧集层的 Backdrop → Primary。
         *  - seriesItem 没到位时也直接用 `item.seriesId` 拼剧集 Primary，URL 前后一致。
         */
        val rawHeaderArt = runCatching {
            urls.headerArt(item, widthPx, data.seriesItem)
        }.getOrNull() ?: seasonArt
            ?: urls.backdrop(artFor, widthPx)
            ?: urls.landscape(artFor, widthPx)
            ?: urls.poster(artFor, widthPx)
        /**
         * **头图 URL 一旦拿到就锁住**（2026-11-30 修「背景图闪一下」）。
         *
         * 用户原话：
         * ```
         * 「这个背景图为啥会闪一下啊？本来都已经加载出来了，还要闪一下」
         * ```
         *
         * ## 为什么会闪
         * 详情页分两轮数据：
         * ```
         * 第一轮（种子）：只有列表里的精简 item，seriesItem=null、seasons=[]
         *              → headerArt 落 item 自己的图，可能是另一张或为空
         *              → 画出来是灰底 + 破图占位
         * 第二轮（完整）：seriesItem 有值、seasons 有值
         *              → headerArt 换成剧集那张图
         *              → Coil 重新请求，中间又闪一次占位
         * ```
         * 两次 URL 不同 → 重新加载 → 视觉上「已经加载好了又闪一下」。
         *
         * ## 修法
         * 用 `remember` 记录**第一个非空的 URL**，之后无论数据怎么变都沿用它。
         * ```
         * 第一轮拿到啥就显示啥；第二轮不再换 URL → 不重新请求 → 不闪
         * ```
         * 切到别的剧时（`item.id` 变了）才重置。
         */
        /**
         * **锁存头图 URL，key 用「剧的 id」而不是「条目的 id」**（2026-11-30 修「出图后又闪一下」）。
         *
         * 用户原话：
         * ```
         * 「之前的打开首帧也能直接出图，出完图之后，它闪了一下，又出了一遍图」
         * ```
         *
         * ## 为什么先出图又闪一次
         * 详情页打开时会「跳到某一集」（jumpTo）：
         * ```
         * 第一拍：item = 剧集 Series    → 算出 URL_A → 出图 ✓
         * 跳集后：item = 某一集 Episode → item.id 变了
         *        → remember(item.id) 判定"换对象" → 锁定失效
         *        → 重新算 URL_B → Coil 重新请求 → 闪一下 → 再出一次图
         * ```
         * **根因是锁定 key 用了 `item.id`，而它在同一部剧内会变。**
         *
         * ## 修法：key 改成「这部剧」的稳定标识
         * ```
         * seriesKey = item.seriesId ?: item.id
         * ```
         * 同一部剧内切集 → seriesKey 不变 → 锁定保持 → 不重新请求 → 不闪。
         * 换到别的剧 → seriesKey 变 → 正常重置。
         */
        val seriesKey = item.seriesId?.takeIf { it.isNotBlank() } ?: item.id
        var lockedArt by remember(seriesKey) { mutableStateOf<String?>(null) }
        LaunchedEffect(rawHeaderArt, seriesKey) {
            if (lockedArt == null && rawHeaderArt != null) lockedArt = rawHeaderArt
        }
        val headerArt = lockedArt ?: rawHeaderArt

        Box(Modifier.fillMaxWidth().height(height)) {
            /**
             * 用户口径（2026-11-27）**切集时头顶这张大图必须保持不变**。
             *
             * 原来这里是 `backdrop(item) ?: landscape(item) ?: poster(item)`，
             * 而 `backdrop()` 的第一条就是「本集自己的 backdrop」、
             * `landscape()` 的第二条也是「本集自己的 Primary 剧照」，
             * 服务端给每集都生成了剧照 → 每次切集图都变，看着很跳。
             *
             * 现在单集页一律走 `seriesCover()`：
             *  ① 父级横版 Thumb（整部剧的 16:9 图）
             *  ② 父级 Backdrop
             *  ③ 系列海报
             * 全部是「整部剧」层级的图，切集时同一张，不会跳。
             * 电影 / Video（没有 seriesId）仍按原来的三级回退，不受影响。
             */
            /**
             * 用户口径（2026-11-27，#3 第二版）**直接用「剧集」那条数据取图**。
             *
             * 上一版我用父级字段自己拼（seriesCover/seriesLogo），结果还是显示单集图 ——
             * 说明服务端给分集塞了 parentThumb/parentBackdrop 指向分集自己的图，
             * 拿父级字段拼不可靠。
             *
             * 现在按用户指的路子办：**复用已删掉的那个剧集详情页的接口**。
             * 那一版 item 是 Series，数据就是 `api.item(seriesId)`；
             * 这里 `data.seriesItem` 存的就是同一个请求的结果。
             * 对它调 backdrop/landscape/poster，拿到的必然和原来剧集页顶部一模一样。
             */
            /**
             * 用户口径（2026-11-27，#18）**顶部大图按季区分**。
             *
             * 服务端实测（《极限挑战》）：
             * ```
             * Series  Backdrop: 4-2751-backdrop-...   ← 整部剧只有这 1 张
             * 第1季   Primary:  4-2764-primary-...    ← 各季不同
             * 第2季   Primary:  4-2760-primary-...
             * 第3季   Primary:  4-2770-primary-...
             * 第4季   Primary:  4-2752-primary-...
             * 但四季的 BackdropImageTags 全是 4-2751-backdrop-...（共用）
             * ```
             * 所以只看 backdrop 的话，切季头顶这张永远不变。
             *
             * 取值顺序（用户已确认这个方案）：
             *  ① 当前季自己的 Backdrop（季有独立横图时最好）
             *  ② 当前季自己的 Primary 海报（竖版，裁成横幅）—— 各季一定不同
             *  ③ 全剧 Backdrop（兜底，只有一步）
             */
            /**
             * #373h：**阴影和图片放进同一个容器**。
             *
             * 之前图片和阴影是兄弟节点（都 align 到 Box 的 BottomCenter），
             * 内容整体下移（contentPadding）后两者的"底边参照物"可能不一致，
             * 观感上就是阴影没跟上图。
             *
             * 现在用一个 `fillMaxSize()` 的 Box 把两者包在一起：
             * ```
             * Box(fillMaxSize) {
             *     Artwork(fillMaxSize)      ← 图
             *     Box(fillMaxWidth, align BottomCenter, height = 父高 * 0.55f)  ← 阴影
             * }
             * ```
             * 阴影高度按**这个容器**的比例算，容器就是图片的显示区域，
             * 所以无论整体怎么下移，阴影永远压在图的下半部分。
             */
            Box(Modifier.fillMaxSize()) {
                Artwork(
                    headerArt,
                    Modifier.fillMaxSize(),
                    item.name,
                    // #373g：恢复原版 `Crop` 铺满（原版就是这样显示的，人物完整）
                    contentScale = ContentScale.Crop,
                    placeholder = Icons.Rounded.Movie,
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.55f)
                        .background(Etkn.tokens.detailPlateScrim),
                )
            }
            // #365：顶部压暗层 140→96dp，原来那层太高，把图上半部分整体压黑
            Box(Modifier.fillMaxWidth().height(96.dp).background(Etkn.tokens.heroTopScrim))
            // （#367：满屏 detailScrim 已移除 —— 它 55% 起过渡到 scheme.surface，
            //   与底部 detailPlateScrim 重叠，导致海报下缘一块又黑又厚的实心块）
                        /**
             * 用户口径（2026-11-23）**头部按参考图重做（第一层 + 第二层共用）**。
             *
             * 参考图结构（从上到下）：
             *  ① 海报上叠「服务器自带的 TMDB 艺术字图」（白色带字横版图）
             *     —— 距左约 5% 屏宽、距顶约 12-15% 屏高（之前太靠上、和顶部图标挤在一起）
             *  ② 海报下方信息区：**纯黑粗体剧名**（不是白字压图）
             *  ③ 集/季信息（单集页才有）：「S1:E34 - 集标题」
             *  ④ 评分 / 年份 / 时长 / 类型
             *
             * 我上一版改坏的地方（已纠正）：
             *  · 剧名出现两次、位置混乱
             *  · 集标题被放大到比剧名还大
             *  · 文字直接压在人物上、断行难看
             */
            /**
             * 用户口径（2026-11-27）**艺术字也跟着「整部剧」走**，切集时不许跳。
             * 单集页优先取父级（剧）的 Logo，电影/Video 走原来的 logo()。
             */
            /** 艺术字同理：用剧集那条数据取 Logo，切集不动。 */
            val heroLogo = urls.logo(data.seriesItem ?: item, 720)
            /**
             * 2026-11-29（#362）**顶部标题：艺术字 / 文字剧名 + 分级徽章**。
             *
             * 用户原话（合并需求）：
             * ```
             * 「把后面的那个分级制度得等级加到最上面中间的剧名后面，
             *   你看看设计设计最顶上的剧名加上分级制度。
             *   要注意有的剧没有分级有的有」
             * 「把页面上的艺术字剧名放到刚才删掉剧名那个位置，
             *   还是用原来的剧名位置规则」
             * ```
             *
             * ## 位置规则（沿用原来那套动态约束）
             * ```
             * 距左 = Etkn.space.screen（页面统一边距）
             * 距顶 = height * 0.12f（头部高度的 12%，跟着海报高度缩放，不写死像素）
             * 宽度上限 78% 屏宽（给右侧图标按钮留位）
             * ```
             * 原来艺术字就是这么定位的，现在**只是把文字剧名也放进同一个容器**，
             * 两者共用这套约束，切集/不同剧都不会跳位。
             *
             * ## 有艺术字 vs 没有
             * ```
             * 有 logo  → 显示 logo 图（服务器 TMDB 艺术字，本来就带中英文排版）
             * 没有 logo → 显示 26sp Bold 白字剧名（带阴影，逻辑与原来底部那行一致）
             * 两种情况下分级徽章都跟在后面
             * ```
             */
            Column(
                Modifier
                    /**
                     * 2026-11-29（#366）**艺术字完全靠左**。
                     *
                     * 用户原话：
                     * ```
                     * 「剧名艺术字没有靠左，他都快到中间了，
                     *   我的意思是他完全靠左，上下的位置就是在评分的上方」
                     * ```
                     *
                     * 上一版（#367）为了让剧名居中，用了 `TopCenter` + `fillMaxWidth(0.78f)`，
                     * 结果是"在中间那块 78% 的宽度里居中" —— 视觉上离左边还有一段距离。
                     *
                     * 现在回到 `TopStart`，只留一个页面边距：
                     * ```
                     * align = TopStart
                     * padding(start = Etkn.space.screen)   ← 与页面其他内容左对齐
                     * 宽度 = wrapContent（不再 fillMaxWidth(0.78f)）
                     * ```
                     * 垂直位置见下面 `.padding(top = height * 0.42f)`（在评分上方）。
                     * 注意：这是**海报上的艺术字**；导航栏里的文字剧名仍是整屏居中（#365）。
                     */
                    .align(Alignment.BottomStart)
                    .padding(start = Etkn.space.screen)
                    /**
                     * 2026-11-29（#365）**艺术字往下移，放到评分上方**。
                     *
                     * 用户原话：
                     * ```
                     * 「然后剧名的艺术字要往下移，放到评分的上方」
                     * ```
                     *
                     * 原来 12%（贴着海报顶部），现在 42% ——
                     * 评分/日期那块在底部渐变里（约 62% 起），
                     * 42% 正好在它们上方、仍留在画面主体区域。
                     */
                    // #373：头图高度已由素材比例决定（= maxWidth / artRatio），据此算 42%
                    /**
                     * #385：**艺术字底边对齐右栏媒体信息顶边**。
                     *
                     * 用户原话：
                     * ```
                     * 「右边紫色字是媒体信息的顶边，把左边得艺术字的绿往上提到跟紫一边齐，
                     *   别的都不要动，就给我对齐」
                     * ```
                     *
                     * ## 关键约束：只动艺术字
                     * 右栏那三行、左栏时间类型三行，**一个像素都不改**。
                     * 所以这里只把右栏的顶边 y 读过来（只读、单向），
                     * 用它算艺术字自己的 top；右栏不消费这个值，不会互相牵引。
                     *
                     * ## 计算
                     * ```
                     * 艺术字底边 = 图片顶 + top + 艺术字高
                     * 要求       = 右栏顶边
                     * ⇒ top = 右栏顶边(相对图片) - 艺术字高
                     * ```
                     * `techTopInArt` 是右栏顶边换算到图片容器内的 y，`- 104dp` 是艺术字高度。
                     * 还没测到时用 0.42f 兜底，首帧不会跳。
                     */
                    /**
                     * **艺术字位置用纯固定计算，不读任何实测值**（2026-11-30）。
                     *
                     * 用户原话：
                     * ```
                     * 「还有这个艺术字，加载出来了，还是会往上跳一下」
                     * ```
                     *
                     * ## 为什么会跳
                     * 上一版：`top = techTopInArt - 104dp`（右栏实测顶边）。
                     * ```
                     * 首帧：右栏还没测量 → techTopInArt = -1 → 走兜底 height * 0.42f
                     * 数据到：测到真实值 → 换成 techTopInArt - 104dp
                     * ```
                     * **兜底值和实测值不一样 → 跳一下。**
                     * 只要存在"先兜底后精确"的两段式，就一定会跳。
                     *
                     * ## 现在：全程一个值
                     * 右栏那块的构成是固定的（已实测确认）：
                     * ```
                     * 视频行（主+副）  4+4 padding + 2×17dp 文字 ≈ 42dp
                     * 音频行           4+4 + 17                ≈ 25dp
                     * 字幕行           4+4 + 17                ≈ 25dp
                     * Divider ×2                               ≈  1dp
                     * 底部 Column 下边距                        6dp
                     * 合计                                     ≈ 99dp
                     * ```
                     * 取整 100dp。所以：
                     * ```
                     * top = height - 100dp - 104dp(艺术字高) = height - 204dp
                     * ```
                     * `height` 是固定公式（maxWidth × 1.08），第一帧就已知 ——
                     * **首帧和最终帧用完全相同的值，不可能跳。**
                     *
                     * 同时删掉 techTopInArt 的测量依赖（右栏仍保留自己的行位记录，
                     * 那是给下拉弹层定位用的，与此无关）。
                     */
                    /**
                     * **艺术字从图片底边往上锚定**（2026-11-30 修「手机上艺术字压住媒体信息」）。
                     *
                     * 用户原话：
                     * ```
                     * 「这个艺术字的最底部，和右边的媒体信息最上行，是在统一水平线吗？
                     *   这不又重合了吗？我之前是在平板上看没啥问题，但是放在手机上就完了」
                     * ```
                     *
                     * ## 手机坏、平板好的原因
                     * 上一版 `top = height - 204dp` —— 从**顶部**量固定距离。
                     * 但右侧媒体信息是从**底部**往上排的：
                     * ```
                     * 手机 height ≈ 389dp → top = 185dp → 艺术字底边 ≈ 289dp
                     *                      而媒体信息顶边 ≈ height - 107 = 282dp → 撞上
                     * 平板 height ≈ 520dp → top = 316dp → 艺术字底边 ≈ 420dp
                     *                      媒体信息顶边 ≈ 413dp → 也接近，但空间富裕不明显
                     * ```
                     * 屏幕越矮，这个减法越容易把艺术字推到底部去压字。
                     *
                     * ## 现在：和媒体信息同用一个基准
                     * 改成 `align(BottomStart)` + `padding(bottom = 107.dp)`：
                     * ```
                     * 艺术字底边 = 图片底边 - 107dp
                     * 媒体信息顶边 = 图片底边 - (三行块高 + 6dp 下边距) = 图片底边 - 107dp
                     * ⇒ 两者恒等，与 height / 屏幕尺寸完全无关
                     * ```
                     * 107dp 的来源（实测各行构造）：
                     * ```
                     * 视频行  4+4 padding + 18.2(13sp主) + 2 + 18.2(13sp副) ≈ 46.4
                     * 音频行  4+4 + 18.2                                    ≈ 26.2
                     * 字幕行  4+4 + 18.2                                    ≈ 26.2
                     * Divider ×2                                            ≈  2
                     * 底部 Column padding(bottom = 6.dp)                     =  6
                     * 合计                                                  ≈ 106.8 → 107
                     * ```
                     */
                    /**
                     * **再往上抬一点，避免艺术字的笔画/阴影蹭到媒体信息**（2026-11-30）。
                     *
                     * 用户原话：
                     * ```
                     * 「现在不闪了，但是那个艺术字还是有点压住右边的媒体信息，
                     *   这样，我收回之前说的必须跟那个对齐的那句话，那个对齐，
                     *   我只是说给你一个定位，但是现在要硬对齐的话，可能会稍微有点盖，
                     *   你在这个基础上稍微往上调一调，别调太多，稍微往上调一调就行」
                     * ```
                     *
                     * 107dp 是「艺术字底边 = 媒体信息顶边」的精确值。
                     * 但艺术字图本身通常带透明留白和投影，视觉上会比包围盒更高，
                     * 硬对齐就会显得压住右边。
                     *
                     * 现在多留 18dp 呼吸位：`107 + 38 = 145dp`（8 → +10 → +20dp）。
                     * 只抬一点点 —— 不改变"在媒体信息上方"的关系，只是不贴着。
                     */
                    .padding(bottom = 145.dp),
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    if (heroLogo != null) {
                        Artwork(
                            heroLogo,
                            Modifier
                                .weight(1f, fill = false)
                                .heightIn(max = 120.dp).height(104.dp),
                            item.name,
                            contentScale = ContentScale.Fit,
                            background = Color.Transparent,
                            alignment = Alignment.CenterStart,
                        )
                    } else {
                        /**
                         * 没有艺术字时降级成文字标题（2026-12-13 第 3 版）。
                         *
                         * 修的 bug：长片名被截断。原来字号固定 26sp、只给 2 行，
                         * 「Re:从零开始的异世界生活 第三季」这类标题直接断在半截。
                         *
                         * 现在：**只放宽行数，字号不缩**（2026-12-13 v2.0.4 定）。
                         * ```text
                         * ① 行数不设上限（Int.MAX_VALUE）——
                         *    超长片名完整显示，不再在第 4 行截断出省略号
                         * ② 字号固定 26sp —— 不按长度缩，
                         *    缩字号会让长标题反而比短标题更小，看着像降级
                         * ③ 行高 1.22 倍
                         * ```
                         *
                         * 容器本身是 `align(BottomStart)` + 贴底 padding，
                         * 所以文字变高时是**往上长**（吃掉上方海报空间），
                         * 不会把下方的媒体信息栏顶开或遮住。
                         */
                        val titleText = item.seriesName
                            ?.takeIf { item.isEpisode || item.isSeason } ?: item.name
                        Text(
                            titleText,
                            /**
                             * #362：`Text` 没有 `shadow` 具名参数，阴影要放进 `style` 里。
                             * 之前底部那行是用 typography.copy(shadow = ...) 实现的，
                             * 这里手写 style 时漏了这层，CI 报 `No parameter with name 'shadow'`。
                             */
                            style = androidx.compose.ui.text.TextStyle(
                                shadow = androidx.compose.ui.graphics.Shadow(
                                    color = Color.Black.copy(alpha = 0.75f),
                                    offset = androidx.compose.ui.geometry.Offset(0f, 2f),
                                    blurRadius = 12f,
                                ),
                            ),
                            fontSize = 26.sp,
                            lineHeight = (26 * 1.22f).sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    // #366：分级已移到导航栏标题后面（GlassBackBar.badge），这里不再重复渲染
                }
            }
            /**
             * 用户口径（2026-11-26）**方案 D：深色渐变托底（不用黑框）**。
             *
             * 演进过程（都是用户否掉的）：
             *  · 第一版：文字直接压海报 + 原有半透明渐变 → 亮色海报（鬼灭）看不清
             *  · 第二版：加一块 0.78 不透明度的深色圆角底板 → 能看清了，但用户嫌「大黑框难看」
             *
             * 现在按用户选定的方案 D 重做：
             *  · **不给边框、不给圆角**，改成一条从底往上渐变的深色遮罩，齐边融入画面
             *  · 渐变用 1.5 次方曲线（越往上越透明），顶部完全过渡到透明，
             *    没有硬边，不会像「贴上去的一条黑带」
             *  · 底部够黑（约 0.92）保证任何亮海报上文字都清楚
             *  · 渐变高度 340dp 折算成海报高度的比例，跟着海报高度走
             */
            /**
             * 2026-11-29（#365）**修：海报下移后遮罩没跟着走**。
             *
             * 用户原话：
             * ```
             * 「上一版本把海报往下平移了，原来的海报最底下好像是有一个白罩还是黑罩，
             *   现在好像那个白罩黑罩没移，所以导致下边特别黑。稍微往上点就特别白，
             *   这个白罩应该是专门为了那个右边的媒体详情设计的，怕它看不清，
             *   这个需要动一下」
             * ```
             *
             * ## 根因
             * 上一版给 `LazyColumn` 加了 `contentPadding(top = 状态栏 + 44dp)`，
             * 整个头部**内容**往下挪了，但这两层遮罩是 `Modifier.fillMaxSize()`
             * 铺在头部 Box 里、按 Box 自身坐标画的 —— 画布原点没变。
             *
             * 结果：
             * ```
             * 遮罩留在物理顶部 → 上半部分被压黑
             * 海报图下移          → 下半部分是原图，亮
             * 于是"下面特别黑、上面特别白"，正好和用户描述一致
             * ```
             * ## 现在
             * 遮罩跟着内容一起下移同样的距离（`topInset`），
             * 渐变重新对齐到图片的底部区域。
             */
            /**
             * 2026-11-29（#373h）**底部阴影跟随内容一起下移**。
             *
             * 用户原话：「然后图片底部加了一层阴影，那个阴影也要同步下移」
             *
             * 这一层和海报图都在同一个 `Box` 内（都用 `align(BottomCenter)`），
             * 所以 `Box` 下移时它**理论上会跟着移**。
             *
             * 但实际观感是"阴影没跟上"，原因是 `contentPadding` 把 item 往下推之后，
             * 海报底部那段**露出来的位置**变了 —— 原来阴影盖住的是图的下缘，
             * 现在图整体下移一个横条高度，阴影虽然也跟着走，但它覆盖的
             * 图内容比例是对的，只是视觉上"整块变矮"了。
             *
             * 现在显式把高度比例从 0.55 提到 0.62，并把渐变起点上提，
             * 让阴影重新压住图的下半部分（与下移前观感一致）。
             */
            // （#373h：底部阴影已移进图片容器内，见上）
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = Etkn.space.screen)
                    /**
                     * 用户口径（2026-11-26）**剧名位置稍微往下**。
                     * 需求原文：「这个名位置也稍微有点靠上，稍微往下点」
                     * 12dp → 6dp，整块标题往下压一点，不贴底也不悬空。
                     */
                    .padding(bottom = 6.dp),
                horizontalAlignment = align,
            ) {
                /**
                 * 用户口径（2026-11-23）：**图下必须有纯黑粗体剧名**（参考图第②行）。
                 * 单集页这里显示剧名（seriesName），系列页显示本剧名。
                 */
                /**
                 * 用户口径（2026-11-26）**分级等级徽章（OfficialRating）挪到剧名后面**。
                 *
                 * 原来它在元数据区里，排在「日期 / 时长」下面单独一行。
                 * 现在跟剧名同一行：剧名占满左侧，分级小徽章紧跟在剧名右边。
                 * 剧名太长时徽章仍在行末（Row 里剧名 weight(1f) 先占满再让位）。
                 */
                /**
                 * 2026-11-29（#362）**底部剧名整块删除，剧名改由顶部艺术字承担**。
                 *
                 * 用户原话：
                 * ```
                 * 「详情界面把我画圈的那个剧名删掉，把后面的那个分级制度得等级加到
                 *   最上面中间的剧名后面，你看看设计设计最顶上的剧名加上分级制度。
                 *   要注意有的剧没有分级有的有」
                 * 「然后把页面上的艺术字剧名放到刚才删掉剧名那个位置，
                 *   还是用原来的剧名位置规则，之前不是改过剧名位置他是动态调节的么，
                 *   也用那个调节约束艺术字剧名」
                 * ```
                 *
                 * ## 结构变化
                 * ```
                 * 原来：顶部只有图片（艺术字压在左上），底部再放一行白字剧名 + 分级徽章
                 *       → 剧名出现两次、位置混乱（这也是之前多轮返工的原因）
                 * 现在：剧名只在顶部出现一次（艺术字 logo 或文字），分级徽章紧跟其后
                 *       → 底部不再重复
                 * ```
                 * 分级由上面 `TopTitle` 统一处理：有 `officialRating` 才拼，没有就不显示。
                 */
                // （原底部剧名 + 分级徽章已上移到顶部标题区，见 DetailHero 的 TopTitle）
                /**
                 * 用户口径（2026-11-24）：**「S1:E8 - 集名」从头部移走**。
                 *
                 * 原来这行在剧名和元数据之间，把头部撑成三行；
                 * 现在移到「播放按钮」下面、「简介」上面（见下方 episodeLabel 区块）。
                 *
                 * 头部空出来的高度这样补：
                 *  · Spacer 10dp → 16dp
                 *  · MetaLines 内部行距 6dp → 8dp
                 * 视觉上头部仍然饱满，不再出现「少一行显得空」。
                 */
                Spacer(Modifier.height(16.dp))
                /**
                 * 用户口径（2026-11-26）**左右两栏：左边元数据，右边三条技术信息**。
                 *
                 * 原来三条技术信息（视频/音频/字幕）是通栏堆在播放按钮上方，
                 * 右侧一大片留白。现在改成：
                 *   左栏：剧名下方那几行（评分 / 日期 / 时长 / 类型）
                 *   右栏：4K HEVC（+ 小字）、音轨、字幕
                 * 播放按钮仍然通栏在下方。
                 *
                 * 层级：series / movie / episode 显示右栏；season 不显示（右栏留空，左栏照旧）。
                 */
                /**
                 * 用户口径（2026-11-27）**家庭视频库（homevideos）的条目也要显示这三行**。
                 *
                 * 修的 bug：LTX破解 / 推送下载 等库的 `CollectionType = homevideos`，
                 * 里面条目的 `Type` 是 **`Video`**，不是 `Movie`。
                 * 原来这个判据只写了 series / movie / episode 三种，
                 * 于是 `Video` 类型的片子右栏三条技术信息整块不渲染 —— 用户看到的就是
                 * 「不知道为啥不显示媒体信息」。
                 *
                 * 判定改成「只要有可播放的视频版本就显示」，不再枚举类型：
                 *  · Series / Season 取 target（下一集）的版本
                 *  · Movie / Video / Episode / MusicVideo 取自己选中的版本
                 * 源为空（还没刮削出 mediainfo）时下面 techSrc != null 会兜住，不会显示空行。
                 */
                val showTech = item.isPlayable || item.isSeries || item.isSeason
                val techSrc = techSource(data)
                /**
                 * **右栏占位，不闪**（2026-11-30 用户选定方案 2）。
                 *
                 * 用户原话：
                 * ```
                 * 「那个右边三行媒体信息他们三格得位置是不是固定不变的啊，
                 *   如果固定不变的话能不能直接给他个占位，就不让他来回闪，
                 *   就像那个播放一样，打开就能看见，具体信息可以后加载」
                 * ```
                 *
                 * ## 原来为什么闪
                 * `if (showTech && techSrc != null)` —— 详情没加载完时 `techSrc` 是 null，
                 * **整块不渲染**；数据到了才出现，页面高度突变 → 视觉上闪一下、下面内容往下跳。
                 *
                 * ## 现在
                 * 只要 `showTech` 成立，这块**始终占位**；`techSrc == null` 时
                 * 渲染同槽位的骨架行，数据到了文字直接填进去 ——
                 * 高度、行位置全都不变。
                 */
                if (showTech) {
                    /**
                     * 用户口径（2026-11-26）**两栏底部对齐**。
                     *
                     * 问题：左栏（评分/日期时长/类型）和右栏（视频/音频/字幕）
                     * 行数不一样，用 Top 对齐时左边矮一截，类型那行和右边的字幕行错开，
                     * 中间留出一块大空白，看着很散。
                     *
                     * 现在用 **Bottom 对齐**：两栏最底下一行（类型 / 字幕）落在同一条基线上，
                     * 中间的空白被吸收到上方，视觉上两栏是一个整体。
                     */
                    Row(
                        /**
                         * **高度锁成子项自然高度**（2026-11-30）。
                         *
                         * 用户原话：
                         * ```
                         * 「都跟你说了，别地不要动，就动我画圈的那个一小部分」
                         * 「就我画圈的这部分动，别的地方你怎么都给变了呢」
                         * ```
                         *
                         * ## v1.70 为什么把别处也带歪了
                         * 那版直接在左栏 Box 加 `fillMaxHeight()` ——
                         * 在 `Row` 里它拿到的是**父容器给的最大高度**（整块头部区域），
                         * 左栏被拉长 → Row 变高 → 底部锚定的整块上移，剧名被顶走。
                         *
                         * ## 现在
                         * `height(IntrinsicSize.Min)` 把 Row 高度**钉死在子项的自然高度**上
                         * （= 右栏几行的实际高度，也就是你截图里那块的高度，没变）。
                         * 左栏再 `fillMaxHeight()` 撑满这个高度 → 只有左栏内部的分布变化，
                         * Row 高度不变 → 上下内容一律不动。
                         */
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        /**
                         * 用户口径（2026-11-28，#173）**左栏比右栏矮时，空白对半分**。
                         *
                         * ## 三代演进（前两代都被用户否掉）
                         *
                         * ```
                         * Top 对齐    → 左边矮一截，空白全在下方
                         * Bottom 对齐 → 空白全在上方 = 用户圈的「标题下面一大块」
                         * ```
                         * 两代都是「把洞挪位置」，没根治。
                         *
                         * ## 现在：Vertical Center
                         *
                         * 左栏内容少时，剩余高度**上下各分一半**：
                         * ```
                         * 左栏 2 行、右栏 3 行 →
                         *   上留 0.5 行  内容 2 行  下留 0.5 行
                         * ```
                         * 视觉上是「这段信息在右侧三行的中间」，对称、像设计；
                         * 而不是「标题下方空出一整块」或者「贴着底部、上面全空」。
                         *
                         * ## 为什么这次不改行数/行高
                         *
                         * 用户明确要求「先恢复到原来的位置，再在原来的位置上改」。
                         * 前两版都是通过改左栏行数/行高去填洞，结果把整块撑高、
                         * 底部锚定的头部整体上移 → 剧名被顶上去（用户发现「剧名偏上了」）。
                         *
                         * 现在**结构、行数、行距、总高度全部回到 v1.19.2**，
                         * 只改这个对齐参数 —— 高度不变 → 剧名位置不变。
                         */
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            MetaLines(item, techSrc, align, ratingFrom = data.seriesItem)
                        }
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.weight(1f)) {
                            /**
                             * 数据未到时渲染同高骨架（2026-11-30）。
                             * 三个槽位与真实行一致：视频（主+副）/ 音频 / 字幕。
                             */
                            if (techSrc == null) {
                                MediaTechSkeleton()
                            } else MediaTechRows(
                                item = item,
                                source = techSrc,
                                sourceCount = item.mediaSources.size,
                                selectedIndex = data.selectedSource,
                                onSelectSource = { vm.selectSource(it) },
                                selectedAudioIndex = data.selectedAudioIndex,
                                selectedSubtitleIndex = data.selectedSubtitleIndex,
                                onSelectAudio = { vm.selectAudio(it) },
                                onSelectSubtitle = { vm.selectSubtitle(it) },
                                compact = true,
                            )
                        }
                    }
                } else {
                    MetaLines(item, techSource(data), align, ratingFrom = data.seriesItem)
                }
            }
        }
    }
}

/**
 * 右栏「视频 / 音频 / 字幕」的**占位骨架**（2026-11-30）。
 *
 * 用途见 `if (showTech)` 处注释：让这块**始终占位**，数据到了直接填字，不闪不跳。
 *
 * 槽位与真实行严格对齐：
 * ```
 * 第一行：主条 78dp + 副条 52dp（视频主标题 + 码率）
 * 第二行：主条 64dp（音频）
 * 第三行：主条 48dp（字幕）
 * 主条 14dp 高、副条 11dp 高、行距 6dp
 * ```
 * 颜色 12% 白 —— 压在深色渐变上不刺眼，但看得出在加载。
 */
@Composable
private fun MediaTechSkeleton() {
    /**
     * **固定框架 + 用透明文字撑出精确高度**（2026-11-30 最终修正）。
     *
     * 用户原话：
     * ```
     * 「那格图标的占位位置貌似和最后加载的位置不一样」
     * 「艺术字每次打开即显示，但是最后加载完毕都会往上跳一下，估计是同一个问题」
     * ```
     *
     * ## 为什么前两版都失败
     * ```
     * v1 灰条 14dp/11dp  → 比真实文字矮，块长高
     * v2 留空 17dp/36dp  → 仍是我手估的数字，Compose 的 13sp 实际行高
     *                      约 18-19dp（默认 lineHeight ≈ 1.4×字号），又矮了
     * ```
     * 手算字号→像素这条路永远差几 dp，**只要差 1dp，块高就变，艺术字就跳**。
     *
     * ## 现在：让 Compose 自己算
     * 骨架里放**和真实行一模一样的 Text**，只是颜色设成 `Transparent`：
     * ```
     * Text("占位", fontSize = 13.sp, ...)  ← 布局参与计算、占据真实宽度和行高
     * Text(..., color = Color.Transparent) ← 但肉眼看不见
     * ```
     * 字体、字号、行高、副标题的 padding(top=2dp) 全部照抄，
     * 所以**行高与真实内容逐像素一致**，数据到了只是文字从透明变白，
     * 高度不变 → 艺术字不动、图标不动、分隔线不动。
     */
    Column(Modifier.fillMaxWidth()) {
        // ① 视频行：主标题 + 副标题（两行都真实排版，透明）
        MediaTechRowShell(icon = Icons.Rounded.Movie) {
            SkeletonText("视频信息占位")
            Spacer(Modifier.height(2.dp))
            SkeletonText("码率占位", weight = FontWeight.Normal)
        }
        Divider(color = Color.White.copy(alpha = 0.10f))
        // ② 音频行
        MediaTechRowShell(icon = Icons.Rounded.VolumeUp) {
            SkeletonText("音频信息占位")
        }
        Divider(color = Color.White.copy(alpha = 0.10f))
        // ③ 字幕行
        MediaTechRowShell(icon = Icons.Rounded.Subtitles) {
            SkeletonText("字幕信息占位")
        }
    }
}

/**
 * 一条**不可见但参与排版**的占位文字。
 *
 * 参数与 `MediaTechRow` 里的主/副标题完全一致：
 * `13sp / SemiBold / maxLines 1`，只是 `color = Transparent`。
 * 这样它的行高、宽度约束与真实文字一模一样 —— 数据到达时
 * 文字由透明变白，**行高不变**，整块高度因此恒定。
 */
@Composable
private fun SkeletonText(
    text: String,
    /** 主标题 SemiBold、副标题 Normal —— 与真实行严格一致（字重影响行高）。 */
    weight: FontWeight = FontWeight.SemiBold,
) {
    Text(
        text,
        fontSize = 13.sp,
        fontWeight = weight,
        color = Color.Transparent,
        maxLines = 1,
    )
}

/**
 * 骨架的单行外壳 —— **与 MediaTechRow 完全同构**，只是文字区留空。
 *
 * ```
 * Row(padding vertical 4dp) {
 *   Icon 16dp（真实图标，不是灰条）+ Spacer 10dp
 *   Column { 调用方传入的空白高度 }
 * }
 * ```
 * 因为图标是真图标、位置与真实行一模一样，
 * 数据到达时「图标不动、只有中间长出文字」，不会有割裂感。
 */
@Composable
private fun MediaTechRowShell(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            Modifier.size(16.dp),
            tint = Color.White.copy(alpha = 0.72f),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) { content() }
    }
}

/** The file the tech line describes: the chosen version, or for a series the episode up next. */
private fun techSource(data: DetailData): MediaSource? = with(data) {
    if (item.isSeries || item.isSeason) target?.mediaSources?.firstOrNull() else item.mediaSources.getOrNull(selectedSource)
}

/** Scores by source; year, rating badge and status; then runtime and file; then genres. */
@Composable
private fun MetaLines(
    item: Item,
    source: MediaSource?,
    align: Alignment.Horizontal,
    /**
     * **评分来源**（2026-11-30 修评分不显示）。
     *
     * 单集页传进来的是 episode，`TMDbRating` 挂在**剧集**上：
     * ```
     * 服务端实测 item-20463（人鱼）→ TMDbRating=9.0 / ImdbRating=9.0
     * episode 自己的 tmdbRating 是 null
     * ⇒ item.ratings 永远空 ⇒ 评分行永不渲染
     * ```
     * 现在评分优先取这个（剧集），取不到再退回 item 自己。
     * **只影响评分那一行**，其余排版一律不动。
     */
    ratingFrom: Item? = null,
) {
    /**
     * 用户口径（2026-11-28，#164）**左栏拆成固定三行，和右栏逐行对齐**。
     *
     * 用户原话：
     * ```
     * 「下边有一块特别长的空白，这是啥意思啊，如果说下边有的可能有评分啥的，
     *   给他留的空，但是有的有评分的详情页还是也有一个空啊，虽然没这么大」
     * ```
     *
     * ## 空白从哪来
     *
     * 头部是左右两栏的 `Row`：
     * ```
     * 左栏 MetaLines      ← 原来把「评分+日期+时长」全塞进同一个 Row（流式，1-2 行）
     * 右栏 MediaTechRows  ← 固定 3 行：视频 / 音频 / 字幕
     * ```
     * 两栏行数不一样，`Row` 用 `Alignment.Bottom` 底部对齐 →
     * **矮的那一栏上方空出一大块**，就是用户圈的那个位置。
     *
     * 上一版把 `Top` 改成 `Bottom` 只是把空白从「下方」挪到「上方」，没根治。
     *
     * ## 现在：左栏也按「评分 / 日期+时长 / 类型」固定三行
     *
     * 与右栏的「视频 / 音频 / 字幕」一一对应，行数恒等 → 无论对齐方式都不留空。
     * 某一行没有数据（比如没评分、没类型）就**整行不渲染**，
     * 此时两栏都少一行，仍然对齐。
     *
     * 行高统一用 `labelLarge` 的单行高度，行距 6dp —— 和右栏完全一致。
     */
    val muted = Color.White.copy(alpha = 0.72f)
    /** 评分优先取剧集那条数据（单集自己通常没有）。 */
    val ratings = (ratingFrom ?: item).ratings

    /**
     * 用户口径（2026-11-28，#172）**恢复原来的行结构，不做固定槽位**。
     *
     * 用户原话：
     * ```
     * 「你得先把这些位置恢复到原来的位置，然后在原来的位置上改」
     * 「剧名要是太偏上的话，你均匀分布的话，那间隔不是更大了吗？那不好看了」
     * 「并没有像你说的那种左边分布均匀，我怎么感觉你好像干反了呢，
     *   现在不光不均匀了，感觉好像框更大了」
     * ```
     *
     * ## 前两版都错在哪
     *
     * ```
     * #168 SpaceEvenly  → 均匀分配「所有间隙」，内容少时行距被拉大 → 框更大（用户看出来了）
     * #170 固定23dp槽位 → 左栏三行被撑到 69dp，加上视频行更高，
     *                    整块变高 → 因为是底部锚定，整体向上长 → 剧名被顶上去
     * ```
     *
     * ## 现在：完全恢复原来的三块结构，高度不变
     *
     * ```
     * 块 1：评分（ratingScores 并排；为空则整块不渲染）
     * 块 2：日期 + 时长（评分兜底也放这一行，和原来一样）
     * 块 3：类型
     * 行距 6dp
     * ```
     * 和 v1.19.2 的结构/高度完全一致 → **剧名位置自动回到原位**。
     *
     * 空白不在这里解决，交给外层 `Row` 的垂直对齐方式
     * （见 `Row(verticalAlignment = Alignment.CenterVertically)`）：
     * 左栏比右栏矮时，空白上下**对半分**，看起来是对称留白，而不是标题下面一个洞。
     */
    val ratingLine: @Composable () -> Unit = {
        if (ratings.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp, align),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ratings.forEach { RatingScore(it, textColor = Color.White) }
            }
        }
    }

    /** 块 2：评分兜底 + 日期 + 时长，**和原来一样放在同一行**。 */
    val dateLine: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            formatRating(item.bestRating)?.takeIf { ratings.isEmpty() }?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Star, null, Modifier.size(16.dp), tint = Etkn.tokens.rating)
                    Text(it, style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.padding(start = 2.dp))
                }
            }
            val dateText = item.premiereDate?.take(10)?.replace("-", "/")
            if (dateText != null) {
                Text(dateText, style = MaterialTheme.typography.labelLarge, color = Color.White)
            } else {
                item.productionYear?.let { Text(it.toString(), style = MaterialTheme.typography.labelLarge, color = Color.White) }
            }
            formatRuntime(item.runtimeMs)?.let {
                Text(it, style = MaterialTheme.typography.labelLarge, color = muted)
            }
        }
    }

    /**
     * 块 3：类型。
     *
     * 2026-12-06：**单集自身没有类型时，回退取所属剧集的类型**。
     *
     * 电视剧点进详情页后 `item` 是 Episode，它自己的 `genres` 是空列表，
     * 而剧集本体的类型在 `data.seriesItem` 里（就是评分块用的 `ratingFrom`）。
     * 评分那行早就做了 `ratingFrom ?: item` 的兜底，类型这行漏了 ——
     * 所以只有电视剧的类型是空白、电影正常。
     */
    val genres = item.genres.ifEmpty { ratingFrom?.genres.orEmpty() }
    val genreLine: @Composable () -> Unit = {
        if (genres.isNotEmpty()) {
            Text(
                genres.take(4).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge,
                color = muted,
                maxLines = 1,
            )
        }
    }

    /**
     * 左栏三行**在右栏那块的高度里均匀分布**（2026-11-30 用户口径）。
     *
     * ```
     * 3 行（有评分）→ SpaceBetween：首行贴顶、末行贴底、中间均分
     * 2 行（无评分）→ spacedBy(6.dp) + 居中：整组垂直居中，保留原行距
     * ```
     * 只改这一栏内部的分布，行数、字号、文案一律不动。
     */
    Column(
        /**
         * **在几何居中基础上加 6dp 下移**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「感觉这3行还是整体有点偏上」
         * ```
         *
         * 几何上确实居中了，但右栏四行的**视觉重心偏下**
         * （首行"4K HDR10 HEVC"字号大最重、末行"无字幕"在最底），
         * 而左栏末行"剧情·家庭"是灰色小字、视觉很轻 ——
         * 眼睛把左栏重心判在能看清的那两行上，所以看着偏上。
         *
         * 逐步调：3 → 6 → 12 → 24 → 20dp
         * （用户：「还是偏上」「再向下移3个DP」「整体往下移动6dp」
         *         「再往下移动12」「有点下移多了，给我往上移动4」）。
         */
        Modifier.fillMaxHeight().offset(y = 20.dp),
        horizontalAlignment = align,
        /**
         * **保留原行距，整组在这块高度里垂直居中**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「超高了，他们仨，他们仨现在离得太远了，一点也不自然」
         * ```
         *
         * ## 为什么不再用 SpaceBetween
         * 右栏是 4 行（视频 / 容量码率 / 音频 / 字幕），左栏只有 3 行。
         * 用 `SpaceBetween` 强制铺满右栏高度 → 左边行距被拉成 1.5 倍、
         * 局部接近 2 倍，看着松散不自然。
         *
         * ## 现在
         * ```
         * 永远保留原始的 6dp 行距（行与行的疏密跟以前一样）
         * 整组在右栏那块高度里垂直居中（不贴顶 = 不「偏上」）
         * ```
         * 左栏行距、字号、行数一律不动，只是这组文字在竖向的位置。
         */
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        /**
         * **分级徽章挪到左栏、TMDB 正上方**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「把这个限制集移动到TMDB的上方，正上方」
         * 「然后距离跟那三行的距离保持一致」
         * 「左边这三行在居中的时候，不要带上这个限制级进行排列居中，
         *   相当于这个限制级是在它排列之后，放在上边」
         * ```
         *
         * ## 怎么保证「三行位置一点不动」
         * 徽章和底部占位**成对等量**加进 Column：
         * ```
         * 徽章 20dp
         *   ↕ 6dp（与下面行距同一个 spacedBy）
         * TMDB / 日期 / 类型     ← 居中位置保持不变
         *   ↕ 6dp
         * 占位 20dp
         * ```
         * 上下各多出 (20+6)dp，居中后**互相抵消** —— 三行在屏幕上的位置
         * 与改动前逐像素一致，只是上方多了个徽章。
         *
         * 徽章用固定 20dp 的 Box 钉死高度（labelMedium 12sp/16dp 行高
         * + 1dp 边框×2 + 上下 padding 各 1dp = 20dp），
         * 这样底部占位能用同一个常数，抵消才精确。
         */
        // 2026-12-06：单集自身没有分级时回退取剧集本体（与评分/类型同一套兜底）
        val rating = item.officialRating?.takeIf { it.isNotBlank() }
            ?: ratingFrom?.officialRating?.takeIf { it.isNotBlank() }
        if (rating != null) {
            Box(Modifier.height(20.dp)) { RatingBadge(rating) }
        }
        ratingLine()
        dateLine()
        genreLine()
        /** 底部等高占位：抵消上方徽章，保证三行居中位置不变。 */
        if (rating != null) {
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun RatingBadge(text: String) {
    /**
     * #366：**当前无调用点**（分级已改由 `GlassBackBar(badge = ...)` 渲染在导航栏标题后）。
     *
     * 保留这个函数是因为它承载了「分级徽章要有阴影、压在海报上要能看清」
     * 这一套已经调好的样式参数，将来若要再往海报上放分级可以直接复用。
     * 编译器不会警告未使用的 private 函数，但**不要**再在详情页头部调用它，
     * 否则分级会出现两次。
     */
    // 用户口径（2026-11-26）：分级徽章现在画在深色渐变上，固定用浅色
    val color = Color.White.copy(alpha = 0.78f)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.copy(
            /**
             * 用户口径（2026-11-28，#167）**分级徽章也要加阴影，跟剧名一致**。
             *
             * 用户原话：
             * ```
             * 「标题的阴影和渐变也可以了，但是后面的限制级别那个
             *   也得跟标题的渐变保持一致，要不同样看不清」
             * ```
             *
             * 它和剧名在同一条基线上、压在同一块海报上，
             * 剧名有阴影而它没有，亮背景上就会「剧名清楚、分级发虚」。
             * 参数完全照抄剧名那处，保证是同一套视觉。
             */
            shadow = androidx.compose.ui.graphics.Shadow(
                color = Color.Black.copy(alpha = 0.75f),
                offset = androidx.compose.ui.geometry.Offset(0f, 2f),
                blurRadius = 12f,
            ),
        ),
        color = color,
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.6f), Corner.small).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * 用户口径（2026-11-28，#140）**「媒体信息」区块：三行摘要 + 可横滑的流卡片**。
 *
 * 用户原话（对照 hills 截图）：
 * ```
 * 「你看人家这个 hills 在详情页下面有这些，想把画红圈的部分都加入咱们的里边」
 * 「他最下边那个视频和音频的卡片，而是对应这一个视频所有的媒体信息，
 *   也就是他可能有多个音轨多个视频啥的，然后它就下边那个卡片可以左右滑动」
 * 「你就完全给它复刻过来就行，这些都放在演员的下边」
 * ```
 *
 * 结构（照抄 hills）：
 * ```
 * 媒体信息
 *   4K HDR10 HEVC              ← 摘要行 1：版本名
 *   2026/10/16 19:30           ← 摘要行 2：上映/添加日期
 *   STRM 5.1 GB 47分8秒         ← 摘要行 3：容器 / 文件大小 / 时长
 *   ┌──────────┐ ┌──────────┐  ← 横滑：一条流一张卡
 *   │ 视频      │ │ 音频      │
 *   │ 字段…     │ │ 字段…     │
 *   └──────────┘ └──────────┘
 * ```
 *
 * 卡片里的字段**全部来自 API**，取不到的行直接不显示（不写「未知」占位）。
 */
@Composable
private fun MediaInfoSection(source: MediaSource, streams: List<MediaStream>, item: Item) {
    Column(Modifier.padding(top = Etkn.space.section)) {
        SectionHeader("媒体信息", showChevron = false)
        Column(
            Modifier.padding(horizontal = Etkn.space.screen),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            /**
             * 摘要三行。第一行优先用服务端拼好的 `slotLabel`（它是 `name`，
             * 实测就是 `4K HDR10 HEVC`，和 hills 完全一致）。
             *
             * 拿不到 name 时才用我们自己的 `resolution + dynamicRange` 拼，
             * 这就是 #139 修的那个字段读取 bug 的价值。
             */
            val headline = source.name.ifBlank {
                val v = source.video
                listOfNotNull(
                    v?.let { resolutionLabel(it.width, it.height) },
                    v?.dynamicRangeLabel(),
                    v?.codec?.uppercase()?.takeIf { it.isNotBlank() },
                ).joinToString(" ")
            }
            if (headline.isNotBlank()) {
                Text(
                    headline,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            /**
             * 用户口径（2026-11-28，#156）**中间插一行「入库时间」**。
             *
             * 用户原话：
             * ```
             * 「这个媒体信息现在是两行，在中间插一行当前媒体入库的时间」
             * ```
             *
             * 三行结构变成：
             * ```
             * 4K HDR10 HEVC              ← ① 版本规格
             * 入库 2026/11/04 20:17      ← ② 入库时间（新增）
             * MKV 29.2 GB 2小时21分       ← ③ 容器/大小/时长
             * ```
             *
             * 时间取服务端 `DateCreated`（实测《捕风追影》= `2026-11-04T12:17:32.590317+00:00`，
             * UTC，换算北京时间 20:17）。**不用 `DateModified`** ——
             * 那个是改名/挪目录就会变的，不是真正的入库时间。
             *
             * 卡片头部那个调用点还会在下面自己渲染「上映日期」，
             * 两者不能混：上映日期是 `PremiereDate`（2025-08-16），入库是 `DateCreated`。
             */
            addedAtText(item.dateCreated)?.let { text ->
                Text(
                    "入库 $text",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val parts = buildList {
                if (source.container.isNotBlank()) add(source.container.uppercase())
                if (source.size > 0) add(formatBytes(source.size))
                if (source.runTimeTicks > 0) add(formatDuration(source.runTimeTicks / 10_000))
            }
            if (parts.isNotEmpty()) {
                Text(
                    parts.joinToString("  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        /**
         * 用户口径（#146）**所有卡片同高** —— 高度取「行数最多的那张」。
         *
         * 用固定行高估算（这个区块的每行都是 `labelSmall` + 3dp 间距）：
         * ```
         * 卡高 = 标题行(24) + 摘要两行(2×18) + 间距 + 行数×(15+3) + 上下内边距(24)
         * ```
         * 估算比实际略大 2dp，宁可留一点空隙也不要内容被裁掉。
         */
        val maxRows = streams.maxOfOrNull { st ->
            streamRows(st).size + 1 + if (st.displayTitle.isNotBlank()) 1 else 0
        } ?: 0
        val cardHeight = (24 + 24 + maxRows * 18 + 12).dp
        LazyRow(
            contentPadding = PaddingValues(horizontal = Etkn.space.screen),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(streams, key = { "${it.type}-${it.index}" }) { st ->
                MediaStreamCard(st, cardHeight)
            }
        }
    }
}

/**
 * 单条流的字段卡（视频 / 音频 / 字幕各一张）。
 *
 * 字段来源 = `MediaStream`，表格全部是 API 原值：
 * ```
 * 视频：编码器 / 码率 / 动态范围 / 原色 / 色彩空间 / 色彩转换 /
 *       位深度 / 像素格式 / 宽 / 高 / 宽高比 / 帧率 / Profile / 默认
 * 音频：编码器 / 码率 / 声道 / Profile / 语言 / 标题 / 默认
 * 字幕：编码器 / 语言 / 标题 / 默认 / 外部
 * ```
 * 值为空、为 0 的行**不渲染**（不显示「未知」）。
 */
@Composable
private fun MediaStreamCard(st: MediaStream, fixedHeight: Dp) {
    val label = when (st.type) {
        "Video" -> "视频"
        "Audio" -> "音频"
        "Subtitle" -> "字幕"
        else -> st.type
    }
    Column(
        Modifier
            /**
             * 用户口径（2026-11-28，#146）**两张卡片拉齐：同宽同高**。
             *
             * 用户原话：
             * ```
             * 「最下边的这个视频和音频信息，这个整体逻辑没啥毛病，
             *   但是就是这个阴影卡片给他拉齐，音频呢，现在这个比视频的短，
             *   所有的都按一个长度」
             * ```
             *
             * 原来 `width(232.dp)` 写死、高度 wrapContent：
             * ```
             * 视频卡 15 行 → 很高
             * 音频卡  9 行 → 矮一截，下面留一大片空白
             * ```
             * 现在：宽度仍固定（横滑时每张一样宽），
             * **高度由调用方按「最高那张」统一传入**，所有卡等高。
             */
            .width(232.dp)
            .height(fixedHeight)
            .clip(Corner.card)
            // #364：下半部分底色统一到 iOS 页面灰（原来是 Material 的 surfaceContainerHigh，
            // 会跟主题色/壁纸取色走，和设置页那套 #F2F2F7 白卡不是一套）
            // 2026-12-13 深色漏适配：写死 #F2F2F7 白卡 + 内部文字已随主题变白 = 白底白字看不清。
            .background(iosCardColor())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (st.isDefault) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "默认",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (st.displayTitle.isNotBlank()) {
            Text(
                st.displayTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(2.dp))
        streamRows(st).forEach { (k, v) -> TechRow(k, v) }
    }
}

/** 一行「键  值」，键固定宽度对齐，值是 API 原值。 */
@Composable
private fun TechRow(key: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            key,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(58.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 把一条流的字段摊成「键 → 值」列表。
 *
 * 明确**跳过空值 / 0 值** —— 用户要的是"复刻 hills"，而 hills 那张卡
 * 也只有真存在的字段（截图里 `位深度: 0` 那种其实是音频没有该概念，
 * 我们直接不显示更干净）。
 */
private fun streamRows(st: MediaStream): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    fun add(k: String, v: String) { if (v.isNotBlank() && v != "0") out += k to v }
    fun addBps(k: String, bps: Long) {
        if (bps > 0) out += k to if (bps >= 1_000_000) "%.1f Mbps".format(bps / 1_000_000.0)
        else "${bps / 1000} Kbps"
    }
    add("编码器", st.codec.uppercase())
    addBps("码率", st.bitRate)
    when (st.type) {
        "Video" -> {
            add("动态范围", st.dynamicRangeLabel().orEmpty())
            add("原色", st.colorPrimaries)
            add("色彩空间", st.colorSpace)
            add("色彩转换", st.colorTransfer)
            add("位深度", st.bitDepth.takeIf { it > 0 }?.toString().orEmpty())
            add("像素格式", st.pixelFormat)
            add("宽度", st.width.takeIf { it > 0 }?.toString().orEmpty())
            add("高度", st.height.takeIf { it > 0 }?.toString().orEmpty())
            add("宽高比", st.aspectRatio)
            add("帧率", st.frameRate.takeIf { it > 0f }?.let { "%.1f".format(it) }.orEmpty())
            add("Profile", st.profile)
        }
        "Audio" -> {
            add("声道", st.channels.takeIf { it > 0 }?.let { if (it > 2) "${it - 1}.1" else "立体声" }.orEmpty())
            add("Profile", st.profile)
            add("语言", st.language)
            add("标题", st.title)
        }
        "Subtitle" -> {
            add("语言", st.language)
            add("标题", st.title)
            add("外部", if (st.isExternal) "是" else "")
        }
    }
    return out
}

private fun techLine(item: Item, source: MediaSource?): List<String> {
    val out = ArrayList<String>(8)
    item.runtimeMs.takeIf { it > 0 && !item.isSeries }?.let { out += formatDuration(it) }
    source ?: return out
    source.video?.let { v ->
        /**
         * 用户口径（2026-11-28，#145）**HDR 标识要插在「分辨率」和「编码」中间**。
         *
         * 用户原话：
         * ```
         * 「比如这个醉梦这集，它是 HDR10，我想把这个 HDR10 加在 4K 和 HEVC 中间，
         *   别的比如说什么 DV 呀之类的，都给它加在分辨率和这个编码中间」
         * ```
         * 目标格式（对照 hills 截图）：
         * ```
         * 4K HDR10 HEVC
         * ```
         *
         * ## 原来的 bug：老判断全部失效
         *
         * ```kotlin
         * when {
         *     v.videoRangeType.contains("DOVI", true) -> out += "杜比视界"
         *     v.videoRangeType.contains("HDR10Plus", true) -> out += "HDR10+"
         *     v.videoRange.equals("HDR", true) || v.videoRangeType.contains("HDR", true) -> out += "HDR"
         * }
         * ```
         * 两个字段都靠不住（实测 item-23147）：
         * ```
         * videoRangeType = 空            → DOVI/HDR10Plus 两条永远不成立
         * videoRange     = "HDR10"       → equals("HDR") 是 false，也进不去
         * ```
         * 于是这一段整块不执行，用户永远看不到任何动态范围标识。
         *
         * ## 现在
         *
         * 统一走 `MediaStream.dynamicRangeLabel()`（#139 加的，三级回退：
         * VideoRangeType → VideoRange → ColorTransfer 反推），
         * 输出 `HDR10` / `DV` / `HDR10+` / `HLG`，**位置就在分辨率和编码之间**。
         */
        resolutionLabel(v.width, v.height)?.let(out::add)
        v.dynamicRangeLabel()?.let(out::add)
        if (v.codec.isNotEmpty()) out += v.codec.uppercase()
        if (v.frameRate > 0f) out += "${Math.round(v.frameRate)}FPS"
    }
    source.audio.firstOrNull { it.isDefault }?.let { a ->
        val codec = when (a.codec.lowercase()) {
            "truehd" -> "TrueHD"; "eac3" -> "DD+"; "ac3" -> "DD"; "dts" -> "DTS"; else -> a.codec.uppercase()
        }
        out += if (a.channels > 2) "$codec ${a.channels - 1}.1" else codec
    }
    if (source.size > 0) out += formatBytes(source.size)
    return out
}

@Composable
private fun ActionRow(
    data: DetailData,
    centered: Boolean,
    vm: DetailViewModel,
    nav: AppNav,
    press: ItemPress,
) {
    val item = data.item
    val target = if (item.isSeries || item.isSeason) data.target else item
    val source = item.mediaSources.getOrNull(data.selectedSource)?.id
    val resumable = target != null && target.positionMs > 0 && !target.userData.played
    val label = when {
        target == null -> "暂无可播放内容"
        (item.isSeries || item.isSeason) && target.episodeLabel != null -> (if (resumable) "继续播放" else "播放") + target.episodeLabel
        resumable -> "继续播放"
        else -> "播放"
    }
    fun play(resume: Boolean) = target?.let {
        nav.play(
            it, resume,
            sourceId = if (it.id == item.id) source else null,
            /** 用户口径（2026-11-27，#16）把选中的音轨/字幕带进播放器。 */
            audioIndex = data.selectedAudioIndex,
            subtitleIndex = data.selectedSubtitleIndex,
        )
    }

    /**
     * 用户口径（2026-11-26）**三条信息常驻，并放在播放按钮行的上方**。
     *
     * 层级规则（用户明确）：
     *  · series（剧集详情页）→ 显示
     *  · movie（电影详情页）→ 显示
     *  · episode（单集页）→ 显示
     *  · season（季详情页）→ **不显示**
     *
     * 原来这三条藏在「影片信息」胶囊后面、点开才浮出来 —— 用户要求删掉那个入口，
     * 三条直接铺在播放按钮上面（「从头播放」那一行的上方）。
     *
     * 数据取哪一份：
     *  · series / season 层要播的是 target（下一集），技术参数应取 target 的版本
     *  · movie / episode 层就是自己
     *  所以统一用 techSource(data)（它已经按「选中的版本或下一集」解析好了）。
     */
    // 用户口径（2026-11-26）：三条技术信息改到元数据区右侧渲染，这里不再需要这些变量。

    Column(
        Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen).padding(top = 14.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        /**
         * 用户口径（2026-11-26）：三条技术信息已移到元数据区右侧（见 DetailHeader），
         * 这里不再通栏渲染。只保留播放按钮那一行。
         */

        // 用户口径（2026-11-23）：三个点（更多）移到「继续播放」大按钮右边。
        // 收藏/已播放/下载已移到右上角，这里不再重复。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                PlayButton(
                    label = label,
                    time = target?.positionMs?.takeIf { resumable }?.let(::formatClock),
                    progress = if (resumable) target.progress else 0f,
                    enabled = target != null,
                    onClick = { play(resume = true) },
                )
            }
            // 用户口径（2026-11-23）：「从头播放」挪到「继续播放」和三点之间，同一行排开：
            // 继续播放 | 从头播放 | ⋮
            if (resumable) {
                Box(Modifier.padding(start = 8.dp)) {
                    /**
                     * 2026-11-29（#302）：Material `FilledTonalButton` → iOS 浅灰胶囊按钮。
                     * 用户报「影视详情/剧集页还是老安卓」。
                     */
                    Row(
                        Modifier.height(SmallAction)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .background(iosFieldColor())
                            .clickable { play(resume = false) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Replay, null, Modifier.size(17.dp), tint = iosTextColor())
                        Spacer(Modifier.width(5.dp))
                        Text("从头播放", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = iosTextColor())
                    }
                }
            }
            if (press.enabled) {
                Box(Modifier.padding(start = 8.dp)) {
                    IconButton(onClick = press::open, modifier = Modifier.size(SmallAction).then(press.modifier)) {
                        Icon(Icons.Rounded.MoreVert, "更多", Modifier.size(20.dp))
                    }
                }
            }
        }

        /**
         * 用户口径（2026-11-24）**「S1:E8 - 集名」放到这里**：播放按钮下方、简介上方。
         * 只有单集页才有。
         */
        if (item.isEpisode) {
            val episodeLine = listOfNotNull(item.episodeCode, item.name).joinToString(" - ")
            if (episodeLine.isNotBlank()) {
                Text(
                    episodeLine,
                    /**
                     * 用户口径（2026-11-27，#122）**S1E1 - 集名 这行要加粗，字号跟章节名一致**。
                     *
                     * 用户原话：
                     * ```
                     * 「上边播放下边的比如S1E1-集的名称，这一行要加粗，
                     *   字体也跟章节下边的片头片头结束那个字体一样大」
                     * ```
                     * 章节名 = bodyMedium。原来是 titleSmall + SemiBold（字号偏大、字重偏轻）。
                     * 现在 bodyMedium + Bold：字号对齐章节，字重更重（用户要「加粗」）。
                     */
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                )
            }
        }
        if (item.trailers.isNotEmpty()) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TrailerButton(item.trailers)
            }
        }
    }
}

private val SmallAction = 40.dp

/**
 * 用户口径（2026-11-23）：详情页右上角三个图标 —— 下载 / 收藏 / 已播放。
 * 下载对电影/单集直接入队；剧集弹选集面板（支持多选、全选）。
 * 投屏不在这里，放在「继续播放」右边的三点菜单里。
 */
@Composable
private fun DetailTopActions(
    item: Item,
    sourceId: String?,
    onGlass: Boolean,
    vm: DetailViewModel,
    /**
     * #370：单集页要拿「整部剧」去弹选集下载面板。
     *
     * 这个 composable 原来只有 `item`（当前单集），拿不到父级系列，
     * 所以单集页点下载只能下一集。父级由调用方从 `data.seriesItem` 传进来，
     * 为 null 时退回单集直接下载。
     */
    seriesItem: Item? = null,
) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val menu = LocalItemMenu.current
    val scope = rememberCoroutineScope()
    val session = graph.sessions.current
    // 剧集下载用的选集面板开关
    var showPicker by remember { mutableStateOf<Item?>(null) }
    /** 2026-12-05（详情页搜索字幕）弹窗开关。 */
    var showSubtitleSearch by remember { mutableStateOf(false) }
    var subtitlePickTick by remember { mutableStateOf(0) }

    // 下载（私密账号不给）
    if (session != null && !session.privateAccount) {
        val entries by graph.downloads.entries.collectAsStateWithLifecycle()
        val saved = remember(entries, item.id) { graph.downloads.find(session, item.id) != null }
        ArtworkIconButton(
            if (saved) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
            if (saved) "已下载" else "下载",
            onClick = {
                when {
                    saved -> nav.to(DownloadsRoute)
                    /**
                     * 2026-11-29（#370）**单集页点下载也要弹选集面板**。
                     *
                     * 用户原话：
                     * ```
                     * 「右上角的下载按钮功能需要调整，这个界面点下载按钮他就只下载这集，
                     *   正常应该弹出个界面选择集数下载，这个弹窗之前的代码里面都有的你看看」
                     * ```
                     *
                     * ## 原来漏在哪
                     * ```
                     * item.isSeries -> showPicker = item   ← 只有"剧集详情页"会弹
                     * else          -> 直接 enqueue 单集    ← 单集页落到这里，只下一集
                     * ```
                     * 而用户实际是在 **单集页**（S1E441 这类）点的下载按钮。
                     *
                     * ## 现在
                     * 单集页也弹同一个 `DownloadPicker`，但传**父级系列**进去
                     * （`data.seriesItem`），这样里面列的是整部剧的全部集，
                     * 并且默认勾选当前这一集 —— 与原来那个弹窗的行为一致。
                     */
                    item.isSeries -> showPicker = item
                    item.isEpisode || item.isSeason -> {
                        val parent = seriesItem
                        if (parent != null) showPicker = parent
                        else scope.launch {
                            // 拿不到父级时退回单集直接下（极端兜底，不阻塞用户）
                            menu?.notice = runCatching { graph.downloads.enqueue(session, item, sourceId) }
                                .fold({ "已加入下载" }, { it.userMessage() })
                        }
                    }
                    else -> scope.launch {
                        menu?.notice = runCatching { graph.downloads.enqueue(session, item, sourceId) }
                            .fold({ "已加入下载" }, { it.userMessage() })
                    }
                }
            },
            onGlass = onGlass,
        )
    }
    /**
     * 用户口径（2026-11-26）**修「对号点了看不出状态」**。
     *
     * 之前不管已播放还是未播放，用的都是同一个 `Icons.Rounded.Done`，
     * 状态切换后图标完全一样 —— 用户分不清现在是哪个状态。
     *
     * 现在照收藏那个心形的做法：
     *  · 未播放 → 空心对号（DoneOutline / 描边）
     *  · 已播放 → 实心对号 + 高亮圆底（主题色）
     * 一眼就能看出当前是哪个状态。
     */
    /**
     * 2026-11-29（#365）**已播放图标：圆圈 → 对号**。
     *
     * 用户原话：
     * ```
     * 「然后已播放和未播放现在是有圆圈，需要改成对号，同样也是要iOS的那种对号，
     *   相当于未播放的时候，是对号是空的，已播放对号是实心的，
     *   在上一版你不是设计了一个已播放和未播放的那个样式吗」
     * ```
     *
     * `RadioButtonUnchecked` 是个空心圆（看着像"未选中"），
     * 语义上应该是**对号**：iOS 用 `checkmark.circle`（未看）/
     * `checkmark.circle.fill`（已看）。
     * ```
     * 未看 → CheckCircleOutline（空心对号圈）+ 无高亮
     * 已看 → CheckCircle（实心对号圈）+ 蓝色高亮
     * ```
     */
    /**
     * 2026-12-05（详情页搜索字幕）：顺序为 下载 → 搜索字幕 → 已播放 → 收藏。
     * 播放器里也有入口，但用户常常是先在详情页决定要不要看，这里能直接补齐字幕。
     */
    ArtworkIconButton(
        Icons.Rounded.Subtitles,
        "搜索字幕",
        onClick = { showSubtitleSearch = true },
        onGlass = onGlass,
        /**
         * 2026-12-05：改用「字幕框 + 放大镜」自绘图形。
         *
         * 原来直接用 `Icons.Rounded.Subtitles`，和下面那行「字幕状态」用同一个图标，
         * 一个是动作、一个是状态，撞在一起分不清。
         */
        content = { tint -> SubtitleSearchGlyph(tint) },
    )
    ArtworkIconButton(
        if (item.userData.played) Icons.Rounded.CheckCircle else Icons.Outlined.CheckCircle,
        if (item.userData.played) "标记未看" else "标记已看",
        { vm.togglePlayed() },
        onGlass = onGlass,
        highlighted = item.userData.played,
    )
    /**
     * 2026-12-02（#345）**收藏：支持「收藏整部剧」和「收藏本集」两种**。
     *
     * 用户原话：
     * 「我想都要，要我自己选，有的可能要单集，有的可能要剧集，
     *   所以说需要你帮我弄出来一个选项功能」
     *
     * 交互：
     *  · 单集详情（有 seriesId）：点红心弹一个二选一小菜单
     *  · 电影/整剧详情（没有 seriesId）：直接收藏，不弹
     */
    /**
     * 2026-12-02（#345）**红心状态：单集页必须看「剧集」的收藏状态，不是这一集的**。
     *
     * 用户原话：「明明已经收藏了，但是详情界面小红心不亮，还是空心的」
     *
     * ## 根因
     * ```
     * 点红心 → vm.toggleFavorite(wholeSeries = true) → 收藏的是 seriesId（整部剧）
     * 显示状态 → item.userData.isFavorite → 读的是「这一集」
     * ```
     * 服务端里收藏落在 Series 上，Episode 自己的 `IsFavorite` 一直是 false，
     * 所以收藏成功了、收藏列表里也有这部剧，但这个页面的红心永远是空心的。
     *
     * ## 现在
     * 单集页（有 seriesItem）读 `seriesItem.userData.isFavorite`；
     * 电影/剧集页（seriesItem 为 null）仍读 `item` 自己。
     */
    val favSource = seriesItem ?: item
    val isFav = favSource.userData.isFavorite
    val favIcon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder
    /**
     * 2026-12-02（#345）**收藏不再问「整部剧还是本集」——一律收藏整部剧**。
     *
     * 用户原话：「那个收藏那个我想把刚才你加的那个收藏时候选集还是整个剧那个去掉，
     *            就是只要收藏就是收藏整部剧，不要集」
     *
     * ## 原来
     * ```
     * 单集详情（有 seriesId）→ 弹二选一：收藏整部剧 / 只收本集
     * 电影/整剧详情        → 直接收藏
     * ```
     * 二选一在手机上很别扭：用户点红心只是想「收藏这部剧」，
     * 多一步选择、多一个误触机会（上一版还出过「点框外也触发收藏」的 bug）。
     *
     * ## 现在
     * 单集页也直接走 `wholeSeries = true`：
     * · 有 seriesId → 收藏整部剧（所有集都在收藏里出现）
     * · 没有 seriesId（电影）→ 收藏它自己，`seriesId` 本身就是 null 时
     *   `toggleFavorite(wholeSeries = true)` 内部会退回当前 item
     */
    ArtworkIconButton(
        favIcon,
        if (isFav) "取消收藏" else "收藏",
        {
            val hasSeries = item.seriesId != null && item.seriesId != item.id
            vm.toggleFavorite(wholeSeries = hasSeries)
        },
        onGlass = onGlass,
        highlighted = isFav,
        highlightColor = Color(0xFFFF3B30),
    )

    showPicker?.let { series ->
        DownloadPicker(
            series = series,
            onDismiss = { showPicker = null },
        )
    }
    /** 2026-12-05（详情页搜索字幕）：与播放器里的搜索同一套源、同一套时长排序。 */
    if (showSubtitleSearch) {
        DetailSubtitleSearchDialog(
            item = item,
            onDismiss = {
                showSubtitleSearch = false
                subtitlePickTick++
            },
        )
    }
}

/** 2026-12-02（#345）：下载选集弹窗里的季筛选胶囊。 */
@Composable
private fun SeasonChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 14.sp,
        color = if (active) Color.White else iosTextColor(),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) iosBlueColor() else iosFieldColor())
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/**
 * 用户口径（2026-11-23）：剧集下载要能选集 —— 多选 + 全选。
 */
@Composable
private fun DownloadPicker(series: Item, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val menu = LocalItemMenu.current
    val scope = rememberCoroutineScope()
    val session = graph.sessions.current ?: return
    var episodes by remember { mutableStateOf<List<Item>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    /** 2026-12-02（#345）**按季筛选**（蜡笔小新两千多集，不分季没法找）。 */
    var seasons by remember { mutableStateOf<List<xyz.etkn.mobile.data.model.Item>>(emptyList()) }
    var chosenSeason by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(series.id) {
        val loadedSeasons = runCatching { graph.api.seasons(series.id) }.getOrDefault(emptyList())
        seasons = loadedSeasons
        val all = ArrayList<Item>()
        /**
         * 2026-12-02（#345）**分集必须翻页拉全，单页最多 80 条**。
         *
         * ## 用户实测
         * 「蜡笔小新第一季四百多集，但是只显示到80」
         *
         * 根因：服务端 `EpisodePage` 单页硬上限 **80**（`Limit=500` 也只返 80），
         * 原来每个季只请求一次 → 第 81 集往后全丢。
         *
         * 现在按 `nextStartIndex` 循环翻页，直到拿不满一页或达到 total 为止。
         */
        for (season in loadedSeasons) {
            var start = 0
            while (true) {
                val page = runCatching {
                    graph.api.episodePage(series.id, season.id, start = start, limit = 80)
                }.getOrNull() ?: break
                if (page.items.isEmpty()) break
                all += page.items
                val next = page.nextStartIndex
                if (next <= start || page.items.size < 80) break
                start = next
                if (all.size > 20000) break   // 防御：异常数据不至于死循环
            }
        }
        episodes = all
        loading = false
    }

    /**
     * 2026-11-29（#374）**下载选集弹窗去安卓风**。
     *
     * 用户原话：「下载的这个界面还是安卓风，优化掉」
     *
     * 原来的 Material 痕迹：AlertDialog（28dp 大圆角、标题左对齐）+
     * Checkbox（方形描边）+ TextButton（带 ripple 的文字按钮）。
     *
     * 现在与退出登录弹窗同一套 iOS 语言：14dp 圆角、标题居中、
     * 复选是圆形（未选空心描边 / 选中蓝底白勾）、底部两按钮等宽并排带竖线。
     * 业务逻辑（拉分集、全选、逐集 enqueue、notice 文案）一行未动。
     */
    xyz.etkn.mobile.ui.components.IosAlertDialog(
        title = "选择下载集数",
        message = if (loading) "加载中…" else "已选 ${selected.size} / ${episodes.size}",
        confirmText = if (working) "提交中…" else "下载${if (selected.isNotEmpty()) " (${selected.size})" else ""}",
        dismissText = "取消",
        confirmEnabled = selected.isNotEmpty() && !working,
        onConfirm = {
            working = true
            scope.launch {
                var ok = 0
                var fail = 0
                for (ep in episodes.filter { it.id in selected }) {
                    runCatching { graph.downloads.enqueue(session, ep) }
                        .onSuccess { ok++ }.onFailure { fail++ }
                }
                menu?.notice = if (fail == 0) "已加入下载：$ok 集" else "成功 $ok 集，失败 $fail 集"
                onDismiss()
            }
        },
        onDismiss = onDismiss,
    ) {
        if (!loading) {
            /**
             * 2026-12-02（#345）**季选择条**。
             *
             * 用户原话：「需要加一下季度的选项，要不那这个蜡笔小新来说，
             * 两千多集，不按照季定位咋找啊」
             */
            if (seasons.size > 1) {
                androidx.compose.foundation.lazy.LazyRow(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        SeasonChip("全部", chosenSeason == null) { chosenSeason = null }
                    }
                    items(seasons.size) { i ->
                        val sd = seasons[i]
                        SeasonChip(sd.name, chosenSeason == sd.id) { chosenSeason = sd.id }
                    }
                }
            }
            /** 当前筛选后的可见分集 */
            val visible = if (chosenSeason == null) episodes
            else episodes.filter { it.seasonId == chosenSeason }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (selected.size == visible.size && visible.isNotEmpty()) "取消全选" else "全选",
                    fontSize = 15.sp,
                    color = iosBlueColor(),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            selected = if (selected.size == visible.size) emptySet()
                            else visible.map { it.id }.toSet()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.height(300.dp)) {
                items(visible.size) { index ->
                    val ep = visible[index]
                    val on = ep.id in selected
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { selected = if (on) selected - ep.id else selected + ep.id }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(22.dp)
                                .clip(CircleShape)
                                .background(if (on) iosBlueColor() else Color.Transparent)
                                .border(
                                    width = if (on) 0.dp else 1.5.dp,
                                    color = if (on) Color.Transparent else Color(0xFFC7C7CC),
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Text("✓", fontSize = 13.sp, color = Color.White)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            ep.episodeLabel ?: ep.name,
                            fontSize = 16.sp,
                            color = iosTextColor(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Queues this title for offline viewing, or opens 下载 when it is already there. Not for private accounts. */
@Composable
private fun DownloadButton(item: Item, sourceId: String?) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val menu = LocalItemMenu.current
    val scope = rememberCoroutineScope()
    val session = graph.sessions.current ?: return
    if (session.privateAccount) return
    val entries by graph.downloads.entries.collectAsStateWithLifecycle()
    val saved = remember(entries, item.id) { graph.downloads.find(session, item.id) != null }
    IconButton(
        onClick = {
            if (saved) nav.to(DownloadsRoute)
            else scope.launch {
                menu?.notice = runCatching { graph.downloads.enqueue(session, item, sourceId) }.fold({ "已加入下载" }, { it.userMessage() })
            }
        },
        modifier = Modifier.size(SmallAction),
    ) { Icon(if (saved) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (saved) "已下载" else "下载", Modifier.size(20.dp)) }
}

/** Opens the trailer in the app that handles its link (YouTube, a browser); several → pick one. */
@Composable
private fun TrailerButton(trailers: List<String>) {
    val uri = LocalUriHandler.current
    val anchor = rememberPopupAnchor()
    fun open(url: String) = runCatching { uri.openUri(url) }
    IconButton(
        onClick = {
            if (trailers.size == 1) open(trailers.first())
            else anchor.open(trailers.mapIndexed { index, url -> PopupChoice("预告片 ${index + 1}", Icons.Rounded.Theaters) { open(url) } })
        },
        modifier = Modifier.size(SmallAction).then(anchor.modifier),
    ) { Icon(Icons.Rounded.Theaters, "预告片", Modifier.size(20.dp)) }
}

/**
 * Full-width play button whose fill is the watch progress: the watched part in the primary
 * colour, the rest a step lighter, with the resume time after the label.
 */
@Composable
private fun PlayButton(label: String, time: String?, progress: Float, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    /**
     * #365：**配色修正**。
     *
     * 原来 `rest = lerp(primary, surface, 0.3f)` 是把主题色往白色里调 30%
     * 当作"未看部分"，而"已看部分"用纯 primary —— 于是整条按钮**偏浅发灰**，
     * 在白底页面上看着不像主按钮（用户："配色也不对"）。
     *
     * iOS 的做法是：未看部分 #007AFF 实蓝，已看部分更深一档（#0051D5），
     * 形成"进度越走越深"的层次，整条仍是明确的蓝。
     */
    val watched = Color(0xFF0051D5)
    val rest = scheme.primary
    /**
     * 2026-11-29（#358）**播放按钮去 Material 胶囊**。
     *
     * 用户原话：「这个一整个页面没有的改过」（指详情页整套还是老安卓风）
     *
     * ## 原来
     * ```
     * Material Button + ButtonDefaults.shape（全圆角胶囊）+ ButtonWithIconContentPadding
     * —— 胶囊形是用户明确说过最反感的形态（「我不想要那种大胶囊的椭圆按钮」「太丑」）。
     * ```
     * ## 现在
     * ```
     * 用 Box + clickable 自绘：10dp 圆角矩形（不是胶囊）、
     * 高 50dp、蓝底白字、左侧播放图标、右侧剩余时长半透明白。
     * 进度分两段绘制（已看/未看）逻辑不变，只是形状和尺寸换成 iOS。
     * ```
     */
    val height = 50.dp
    Box(
        Modifier.fillMaxWidth().height(height)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .drawBehind {
                if (!enabled) return@drawBehind drawRect(scheme.onSurface.copy(alpha = 0.12f))
                drawRect(if (progress > 0f) rest else watched)
                if (progress > 0f) drawRect(watched, size = Size(size.width * progress, size.height))
            },
        contentAlignment = Alignment.Center,
    ) {
        /**
         * 2026-11-29（#369）**播放按钮：三角 + 文字 + 时间整串居中**。
         *
         * 用户参考图：`▶ 继续播放 01:35` —— 三角、文字、时间**连成一串**，
         * 整串在按钮正中间，时间紧跟在文字后面（不是贴左也不是贴右）。
         *
         * ## 之前三版为什么都不对
         * ```
         * ① 图标+文字+时间全在左   → 文字不居中
         * ② 图标+时间 | 文字 | 占位 → 三角被时间拉到左边，和文字分离
         * ③ 时间贴左 | 三角+文字居中 → 时间孤立在最左边，和文字没联系
         * ```
         * ## 现在
         * ```
         * 整条 Row 作为**一个整体**在 Box 里 Center 居中：
         *   Icon(三角) + Spacer(6dp) + Text(标签) + Spacer(6dp) + Text(时间, 半透明白)
         * 三者间距一致，整体水平居中 —— 与参考图完全同构
         * ```
         * 时间用 0.85 白（比标签淡一档），既属于同一串又能分出层次。
         */
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.Center),
        ) {
            /**
             * 2026-12-13（第 3 版）**蓝底必须白字**。
             *
             * 修的 bug：深色模式下「▶ 播放」图标和文字是深黑的，压在蓝底上看不清。
             *
             * 根因：底色是 `scheme.primary`（蓝），文字却用 `scheme.onPrimary`。
             * Material 的 `onPrimary` 是**跟随配色方案**的 —— 我们为了 5 套主题
             * 覆写了 background/surface 等字段，深色方案的 onPrimary 是深色，
             * 于是蓝底 + 深字，对比度极低。
             *
             * 按钮底色本来就是写死/主题蓝，用白字在任何主题下都是对的，
             * 所以这里直接固定 Color.White，不再走 onPrimary。
             */
            val onPlay = Color.White
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(22.dp), tint = onPlay)
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = onPlay,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            time?.let {
                Spacer(Modifier.width(6.dp))
                Text(
                    it,
                    fontSize = 15.sp,
                    color = onPlay.copy(alpha = 0.85f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun VersionRow(sources: List<MediaSource>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Etkn.space.screen),
        horizontalArrangement = Arrangement.spacedBy(PillGap),
        modifier = Modifier.padding(top = 14.dp),
    ) {
        items(sources.size) { index ->
            /**
             * 2026-11-29（#362）**版本切换去胶囊**。
             *
             * 用户原话：
             * ```
             * 「然后下面的选集那块选集范围时大胶囊，有原来那种大胶囊的都不药给我重新弄」
             * ```
             *
             * `PillToggle` 是 `Corner.pill`（全圆角胶囊），正是用户反复否定的形态。
             * 改成 iOS 的「小圆角标签」：8dp 圆角、选中蓝底白字、未选浅灰底黑字。
             */
            val sel = index == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (sel) iosBlueColor() else Color(0xFFE3E3E8))
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    sources[index].slotLabel.ifEmpty { "版本 ${index + 1}" },
                    fontSize = 14.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sel) Color.White else iosTextColor(),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Tagline and overview (tap to expand).
 *
 * 用户口径（2026-11-28，#166）**单集页要有整部剧的简介**。
 *
 * 用户原话：
 * ```
 * 「咱们不是把剧集的整个剧集简介页删掉了吗，现在留的就是分集的详情页，
 *   那么有个问题，原来剧集整个的简介里边有一个整个剧集的简介，
 *   这整个剧集的简介好像没地放了，现在看不到了」
 * ```
 *
 * ## 为什么做成「两个小标签切换」而不是新增一块
 *
 * 这个页面已经很满（头图 + 技术行 + 播放 + 集标题 + 简介 + 选集 + 分集 + 章节），
 * 任何常驻新增都是净增高度。标签切换**零高度成本**，而且位置就在用户读简介的地方。
 *
 * ## 数据来源
 *
 * 整部剧的简介取自 `seriesOverview` —— 调用方传的是 `data.seriesItem?.overview`，
 * 也就是详情页早就拉了的那条「剧集」数据（单集页头部大图用的同一个对象）。
 * **不需要额外请求**。
 *
 * ## 什么情况下不显示标签
 *
 * 电影/视频没有「整部剧」概念；或者剧集那条没拉到/简介为空 → 不渲染标签，
 * 行为和现在完全一致。
 */
@Composable
private fun InfoBlock(item: Item, centered: Boolean, seriesOverview: String? = null) {
    var expanded by remember { mutableStateOf(false) }
    val align = if (centered) TextAlign.Center else TextAlign.Start

    /**
     * 是否提供「整部剧」切换。
     * 只在「这一集自己有简介」且「剧集简介也存在且不同」时才显示，
     * 否则多一个点了没反应的标签反而添乱。
     */
    val showSeriesTab = !seriesOverview.isNullOrBlank() &&
        item.isEpisode &&
        seriesOverview.trim() != item.overview?.trim()

    /** 0 = 本集，1 = 整部剧 */
    var tab by remember(item.id) { mutableStateOf(0) }

    val overview = if (showSeriesTab && tab == 1) seriesOverview else item.overview

    Column(
        Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen).padding(top = 18.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        item.taglines.firstOrNull()?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, textAlign = align, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (showSeriesTab) {
            /**
             * 用户口径（2026-11-28，#169）**文案改长 + 套胶囊边框**。
             *
             * 用户原话：
             * ```
             * 「把本集改成本集简介，整部剧改成全剧简介，
             *   然后这两个按钮，你给它四外圈框上。一个小胶囊，
             *   这个胶囊不要深色，你可以参考上面的限制级那个，
             *   稍微做一下，要不纯文字的话，有点不太明显」
             * ```
             *
             * ## 胶囊样式照抄「限制级」那个徽章
             *
             * 上面剧名右侧的分级徽章（`RatingBadge`）长这样：
             * ```
             * 文字：白色 0.78 不透明度
             * 描边：同色 0.6 不透明度，1dp，Corner.small
             * 内边距：水平 5dp / 垂直 1dp
             * ```
             * 这里只调整两处适配按钮场景：
             * ```
             * 内边距 水平 5 → 10dp（文字更长，要呼吸感）
             * 垂直   1 → 4dp（要够大才像可点按钮）
             * ```
             * **不用深色底**（用户明确要求），只留细描边 + 浅色字；
             * 选中态加深描边和字色，未选中调淡 —— 靠不透明度区分，不用填充色。
             */
            Row(
                Modifier.padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("本集简介", "全剧简介").forEachIndexed { i, label ->
                    val on = tab == i
                    /**
                     * 用户口径（2026-11-28，#171）**这里是白底，不能照抄分级徽章的颜色**。
                     *
                     * 用户原话：
                     * ```
                     * 「下边的分级简介和全剧简介切换的按钮现在是全白的状态，这块你得稍微设计一下，
                     *   因为下边是白色的背景，不是跟上边的那个分级一样，
                     *   不能全按照分级那个来，我是说指那个是一个参考」
                     * ```
                     *
                     * 分级徽章压在**深色渐变**上，所以用白字白边。
                     * 简介区在**白色背景**上，用白字等于隐身上去 —— 我判断失误。
                     *
                     * 现在改成跟着主题走（`onSurfaceVariant`），白底上是深灰、暗色主题下自动变浅，
                     * 两种主题都不会看不见。用主题色而不是写死灰色，是为了不重蹈
                     * 「写死 hex 只满足一个主题」的旧坑。
                     *
                     * 选中态：加深 + 加粗 + 描边更实；未选中：调淡。
                     * 仍然**不用填充色**（用户要求只做描边胶囊）。
                     */
                    val base = MaterialTheme.colorScheme.onSurfaceVariant
                    val tone = if (on) base else base.copy(alpha = 0.55f)
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        color = tone,
                        modifier = Modifier
                            .border(
                                width = if (on) 1.2.dp else 1.dp,
                                color = tone.copy(alpha = if (on) 0.9f else 0.4f),
                                shape = Corner.small,
                            )
                            .clickable {
                                if (tab != i) {
                                    tab = i
                                    expanded = false   // 换简介时先收起来，避免一行行读长文
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        overview?.let { overview ->
            Text(
                overview,
                /**
                 * 用户口径（#122）**简介字号跟章节名一致，字重保持现状**。
                 *
                 * 用户原话：
                 * ```
                 * 「然后集标题下边的集简介也改成跟片头、片头结束那么字体一样大
                 *   只不过粗度不用动，就现在就行」
                 * ```
                 * 章节名是 bodyMedium，简介本来也是 bodyMedium → 字号已一致，
                 * 不需要改字重（保持默认常规）。
                 */
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                // 用户口径（2026-11-23）：这里原来有 .clip(Corner.card)，把 16dp 圆角直接裁在文字上，
                // 满宽文字的四个角就被圆角切掉了（「2」的左半边看着像被吃掉一块）。
                // 简介是纯文字、本来就没有底色，不需要裁切，去掉。
                modifier = Modifier.fillMaxWidth().animateContentSize().clickable { expanded = !expanded },
            )
        }
    }
}

/**
 * 用户口径（2026-11-24）：时长显示格式。
 *  · ≥ 1 小时 → 「1小时59分」
 *  · < 1 小时 → 「45分25秒」
 *  · 0 或异常 → null（不显示，不编造）
 */
internal fun formatRuntime(ms: Long): String? {
    if (ms <= 0) return null
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "${h}小时${m}分" else "${m}分${s}秒"
}

/**
 * 用户口径（2026-11-24）**季卡片（照参考图）**。
 *
 * 构图：
 *  · 竖版海报（宽 104dp，比例 0.78 —— 和演职人员卡的尺寸/比例一致）
 *  · 海报右上角：集数角标（深色半透明圆角小块）
 *  · 海报右下角：评分（金色星 + 数值）
 *  · 海报下方：一行季名，居中
 *  · 选中态：海报描一圈主题色边框
 */
@Composable
private fun SeasonCard(
    season: Item,
    seriesItem: Item?,
    forceSeriesPoster: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val urls = images()
    /** 用户口径（#92）季图放大到跟演职人员一样大（104 → 132）。 */
    /** 用户口径（#100）季卡 113dp（参考图量得 165px → 113dp）。 */
    val width = Etkn.space.seasonCard
    val count = (season.recursiveItemCount ?: 0).takeIf { it > 0 } ?: (season.childCount ?: 0)
    val rating = season.communityRating
    val press = rememberItemPress(season)
    Column(
        Modifier
            .width(width)
            .then(press.modifier)
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (press.enabled) press::open else null,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .width(width)
                /**
                 * 用户口径（2026-11-27，#107）**季卡高度按参考图比例**。
                 *
                 * 参考图实测：165 × 245 px → 比例 165/245 = 0.673。
                 * 原来写死 0.78，渲染出来 113 × 145 —— 比参考图矮 25dp，
                 * 看着就是「季卡扁扁的、跟演员卡不一样高」。
                 */
                .aspectRatio(0.673f)
                .clip(Corner.card)
                .then(
                    if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, Corner.card)
                    else Modifier,
                ),
        ) {
            val posterUrl = if (forceSeriesPoster && seriesItem != null) {
                urls.poster(seriesItem, width.px()) ?: urls.poster(season, width.px())
            } else {
                urls.poster(season, width.px())
            }
            Artwork(
                posterUrl,
                Modifier.fillMaxSize(),
                season.name,
                placeholder = Icons.Rounded.Tv,
                contentScale = ContentScale.Crop,
            )
            /**
             * 右上角：**跟首页剧集卡完全一样的角标**（2026-12-01 用户口径）。
             *
             * 用户原话：
             * ```
             * 「看这个的右上角角标的逻辑」「季度的这图也要有播放统计数」
             * 「第3季不是显示0，第3季直接显示已播放那个对号」
             * 「就参考首页的那个封面图，角标一样」
             * ```
             *
             * 直接照抄 Cards.kt 的 `EpisodesRing`：
             * ```
             * · 24dp 圆，白底 = 没看的部分
             * · 灰扇形（#C3CBD9）= 已看比例，从 12 点顺时针
             * · 圆内数字 = 未看集数（深蓝 #23306B）
             * · 全部看完（未看 = 0）→ 白色对号，不显示数字
             * ```
             * 字号按位数缩放，并用 fontScale 反算，保证大字体下也不出格。
             */
            if (count > 0) {
                val unplayed = season.userData.unplayedItemCount ?: 0
                val fraction = season.watchedFraction
                val allWatched = unplayed == 0 && fraction >= 0.999f
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val radius = size.minDimension / 2f
                        val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                        drawCircle(color = Color.White, radius = radius, center = center)
                        if (fraction > 0.001f) {
                            drawArc(
                                color = Color(0xFFC3CBD9),
                                startAngle = -90f,
                                sweepAngle = 360f * fraction,
                                useCenter = true,
                                topLeft = androidx.compose.ui.geometry.Offset(0f, 0f),
                                size = androidx.compose.ui.geometry.Size(size.width, size.height),
                            )
                        }
                    }
                    if (allWatched) {
                        /* 全看完 → 对号 */
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = "已看完",
                            modifier = Modifier.size(13.dp),
                            tint = Color(0xFF23306B),
                        )
                    } else {
                        val text = unplayed.toString()
                        val digits = text.length
                        val baseDp = when {
                            digits <= 1 -> 15f
                            digits == 2 -> 12.5f
                            digits == 3 -> 9.5f
                            else -> 7.5f
                        }
                        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                            .coerceAtLeast(0.5f)
                        val sz = baseDp / fontScale
                        Text(
                            text,
                            color = Color(0xFF23306B),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            style = androidx.compose.ui.text.TextStyle(
                                fontSize = sz.sp,
                                lineHeight = sz.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                    includeFontPadding = false,
                                ),
                            ),
                            modifier = Modifier.wrapContentSize(),
                        )
                    }
                }
            }
            // 右下角：评分
            if (rating != null && rating > 0) {
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Star, null, Modifier.size(10.dp), tint = Etkn.tokens.rating)
                    Text(
                        String.format(java.util.Locale.US, "%.1f", rating),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            season.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

/**
 * 用户口径（2026-11-26）**详情页常驻的三条信息：视频 / 音频 / 字幕**。
 *
 * 位置：播放按钮行的上方（「从头播放」那一行的上面）
 * 层级：series（剧集详情页）/ movie（电影详情页）/ episode（单集页）显示；season 不显示
 *
 * 视觉（照参考图）：
 *  · 每行「图标 + 主文字」，下面可带一行小字
 *  · 视频行：主「4K HEVC」，副「4K / HEVC / 3.2 GB / 4 Mbps」
 *  · 音频行：「国语 DDP stereo (默认)」
 *  · 字幕行：「无字幕」或字幕名
 *  · 该项有多条可选时右侧带箭头，点一下就地展开列表；只有一条时不给箭头
 *  · 展开的列表：选中项左侧勾选，点其它项切换
 *
 * 注意「(默认)」：服务端 DisplayTitle 本身已经带「(默认)」，
 * 客户端不能再拼一次（之前显示成「国语 DDP stereo (默认) (默认)」）。
 */
@Composable
private fun MediaTechRows(
    item: Item,
    source: MediaSource?,
    sourceCount: Int,
    selectedIndex: Int,
    onSelectSource: (Int) -> Unit,
    /**
     * 用户口径（2026-11-27，#16）**音轨/字幕选择要真的生效**。
     *
     * 原来是 `onSelected: () -> Unit` —— 详情页传的是 `{ }` 空函数，
     * 点了只是收起菜单，什么都不会发生。
     * 现在拆成两个带索引的回调，传给 ViewModel 存起来，播放时优先使用。
     */
    selectedAudioIndex: Int? = null,
    selectedSubtitleIndex: Int? = null,
    onSelectAudio: (Int) -> Unit = {},
    onSelectSubtitle: (Int?) -> Unit = {},
    /** 右栏紧凑样式：字号更小、行距更紧、图标更小。 */
    compact: Boolean = false,
) {
    /**
     * 用户口径（2026-11-26）：信息区已有深色渐变托底，文字固定浅色，
     * 不跟主题走（浅色主题下 onSurface 会是深字压深底）。
     */
    val onPanel = Color.White
    val muted = Color.White.copy(alpha = 0.72f)
    var expanded by remember { mutableStateOf(0) }   // 0 无 / 1 视频 / 2 音频 / 3 字幕

    /**
     * 用户口径（2026-11-27，#105）**这三行必须钉死，展开的选项要浮起来盖住下面**。
     *
     * 用户原话：
     * ```
     * 「我是说这三行位置就不要动，固定在这了，就算我点开选项，……
     *   点开的话，这3个也不要动，在这个第二个点开的基础上弹出一个小对话框」
     * 「现在的样子是我点第二行，它整个三行的位置就跳起来了」
     * 「上面的三行信息也没固定住」
     * ```
     *
     * 根因：这里原来是
     * ```
     * if (expanded == 2) {
     *     audios.forEach { MediaTechOption(...) }   // 直接插进同一个 Column
     * }
     * ```
     * 选项插进流式布局 → Column 变高 → 下面三行被往下推，
     * 而整个信息块又贴在海报底部对齐 → 看起来就是「三行往上跳」。
     *
     * 改法：选项**不插进 Column**，改用 `Popup`（独立窗口）浮在这一行下面。
     * 另外记录每一行在屏幕上的 y，Popup 才能精确锚在那一行下沿。
     *
     * 注意这是详情页（DetailScreen）的另一套实现，
     * 播放器里的 `AvSettingsPanel` 是独立的另一处，两边都要修。
     */
    var rowYs by remember { mutableStateOf(mapOf<Int, Float>()) }
    var rowHeightPx by remember { mutableStateOf(0f) }
    var blockX by remember { mutableStateOf(0f) }
    var blockW by remember { mutableStateOf(0) }

    if (source == null) return

    val video = source.video
    val resLabel = video?.let { resolutionLabel(it.width, it.height) }
    val codecLabel = video?.codec?.takeIf { it.isNotEmpty() }?.uppercase()
    /**
     * 用户口径（2026-11-28，#154）**这行也要显示 HDR/DV，位置在分辨率和编码中间**。
     *
     * 用户原话：
     * ```
     * 「HDR10 那个还是不显示在 4K 和编码中间」
     * 「比如这个醉梦这集，它是 HDR10，我想把这个 HDR10 加在 4K 和 HEVC 中间，
     *   别的比如说什么 DV 呀之类的，都给它加在分辨率和这个编码中间」
     * ```
     *
     * ## 为什么之前 #145 的改动没生效
     *
     * #145 只改了 `techLine()`（详情页顶部那批技术参数），
     * 但那个函数**在 11-23 就被整行删掉了**（`MetaLines` 里只剩一行注释
     * 「原来这里渲染 techLine(item, source)」）。
     *
     * 用户实际看到的那行「4K HEVC」是**这里** `videoMain` 拼的 ——
     * 它只有 `resLabel + codecLabel` 两段，从来没有 HDR。
     *
     * 现在补上中间那段：`4K HDR10 HEVC`。
     */
    val rangeLabel = video?.dynamicRangeLabel()
    val videoMain = listOfNotNull(resLabel, rangeLabel, codecLabel)
        .joinToString(" ").ifBlank { "视频" }
    /**
     * 用户口径（2026-11-27，#16）**副标题不要重复主标题的内容**。
     *
     * 用户原话：「第一行视频信息的好像标题是 4k HEVC，下面又重复了一次 4k/HEVC，
     * 下面的这个 4k/HEVC 可以去掉吗，因为跟上面显示的重复了，
     * 这样就能把后面的信息都漏出来」。
     *
     * 原来这里把 resLabel 和 codecLabel 又加了一遍（主标题已经有了），
     * 手机窄屏时前半截全是重复内容，把大小/码率挤出去了。
     * 现在副标题只放主标题里没有的信息：文件大小、码率。
     */
    val videoSub = buildList {
        source.size.takeIf { it > 0 }?.let { add(formatBytes(it)) }
        source.bitrate.takeIf { it > 0 }?.let { add("${it / 1_000_000} Mbps") }
    }.joinToString(" / ")

    val audios = source.audio
    val subs = source.subtitles
    val currentAudio = audios.firstOrNull { it.isDefault } ?: audios.firstOrNull()
    val currentSub = subs.firstOrNull { it.isDefault }

    /**
     * 2026-12-05（详情页融合本地字幕）**这一集的本地字幕与上次选择**。
     *
     * 以前这里只看服务端 `source.subtitles`，用户从搜索字幕下载到本机后，
     * 这一行还是显示「无字幕」，看起来像没下成功。
     * 现在把 `filesDir/subtitles/<itemId>/` 里的文件也算进来，
     * 并用 SharedPreferences 的变更监听保证「刚下载完立刻刷新」。
     */
    val ctx = LocalContext.current
    val localSubPrefs = remember(ctx) { ctx.getSharedPreferences("etkn_sub_prefs", android.content.Context.MODE_PRIVATE) }
    var localSubs by remember(item.id) { mutableStateOf(xyz.etkn.mobile.player.SubtitleSearch.listLocalSubtitles(ctx, item.id)) }
    var savedPick by remember(item.id) { mutableStateOf(localSubPrefs.getString("pick_${item.id}", null)) }
    DisposableEffect(item.id) {
        localSubs = xyz.etkn.mobile.player.SubtitleSearch.listLocalSubtitles(ctx, item.id)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "pick_${item.id}") {
                savedPick = localSubPrefs.getString("pick_${item.id}", null)
                localSubs = xyz.etkn.mobile.player.SubtitleSearch.listLocalSubtitles(ctx, item.id)
            }
        }
        localSubPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { localSubPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 弹窗关闭时把 tick 也带进来，强制这行重算一次（监听回调有延迟，靠它兜底）
    val pickTick = 0

    Column(Modifier.fillMaxWidth()) {
        /**
         * 2026-11-29（#367）**分级徽章放在三行媒体信息的右上角**。
         *
         * 用户原话：
         * ```
         * 「首先分级制度放在最上面不好看，把它拿下来，
         *   放到三行媒体信息的最右边上方的位置，显示形式跟之前的一样
         *   带点阴影和动态调节的防止看不清，我给你画圈了大概位置」
         * ```
         *
         * ## 为什么这里需要阴影
         * 这一块压在**海报的彩色区域 + 底部渐变**上，底色深浅不定（有雪地、有黑夜、有火光）。
         * 纯白字在亮背景上会糊掉，所以沿用 `RatingBadge` 那套已经调过的参数：
         * ```
         * 颜色 Color.White 78%
         * 阴影 黑 75% / offset(0,2) / blur 12  ← 亮背景压暗一圈，暗背景完全看不出
         * ```
         * 位置：这一栏是右对齐的，徽章放在最上面一行、靠右（`Alignment.End`），
         * 与下面三行的右边缘对齐。
         */
        // ① 视频
        MediaTechRow(
            icon = Icons.Rounded.Movie,
            main = videoMain,
            sub = videoSub.takeIf { it.isNotBlank() },
            onPanel = onPanel,
            muted = muted,
            expandable = sourceCount > 1,
            expanded = expanded == 1,
            onClick = if (sourceCount > 1) { { expanded = if (expanded == 1) 0 else 1 } } else null,
            compact = compact,
            onPositioned = { y, x, w ->
                if (rowYs[1] != y) rowYs = rowYs + (1 to y)
                if (blockX != x) blockX = x
                if (blockW != w) blockW = w
            },
        )
        /** 视频选项：浮层（不再插进 Column，避免把下面几行推下去）。 */
        if (expanded == 1) {
            MediaTechPopup(
                anchorY = rowYs[1] ?: 0f,
                anchorX = blockX,
                width = blockW,
                onDismiss = { expanded = 0 },
            ) {
                item.mediaSources.forEachIndexed { i, src ->
                    MediaTechOption(
                        label = src.name.ifBlank { src.slotLabel },
                        selected = i == selectedIndex,
                        onPanel = onPanel,
                        onClick = { onSelectSource(i); expanded = 0 },
                    )
                }
            }
        }
        Divider(color = onPanel.copy(alpha = 0.10f))

        // ② 音频
        /**
         * 用户口径（2026-11-27，#20）**这一行显示的文字也要跟着选中走**。
         *
         * 用户实测：「选完之后，三行信息本来的那个显示他不是按照选中的那个走的，
         *            那个还是依旧原来的那个显示，虽然对号选中的是别的，
         *            但是显示的不是对号上面的那个」。
         *
         * 根因：下面选项列表的勾选读的是 `selectedAudioIndex`（用户选择），
         * 而这里显示的文字读的是 `currentAudio`（服务端默认）—— 两边数据源不一致。
         * 现在统一：优先用户选的，没选过才用服务端默认。
         */
        val shownAudio = audios.firstOrNull { it.index == selectedAudioIndex } ?: currentAudio
        MediaTechRow(
            icon = Icons.Rounded.VolumeUp,
            main = shownAudio?.cleanTitle() ?: "无音轨",
            sub = null,
            onPanel = onPanel,
            muted = muted,
            expandable = audios.size > 1,
            expanded = expanded == 2,
            onClick = if (audios.size > 1) { { expanded = if (expanded == 2) 0 else 2 } } else null,
            compact = compact,
            onPositioned = { y, x, w ->
                if (rowYs[2] != y) rowYs = rowYs + (2 to y)
                if (blockX != x) blockX = x
                if (blockW != w) blockW = w
            },
        )
        if (expanded == 2) {
            MediaTechPopup(
                anchorY = rowYs[2] ?: 0f,
                anchorX = blockX,
                width = blockW,
                onDismiss = { expanded = 0 },
            ) {
                audios.forEach { a ->
                    MediaTechOption(
                        label = a.cleanTitle(),
                        selected = (selectedAudioIndex ?: currentAudio?.index) == a.index,
                        onPanel = onPanel,
                        onClick = { expanded = 0; onSelectAudio(a.index) },
                    )
                }
            }
        }
        Divider(color = onPanel.copy(alpha = 0.10f))

        // ③ 字幕
        /**
         * 同 #20：字幕行显示也要跟着用户选择走（-1 = 明确关闭）。
         *
         * 2026-12-05（融合本地字幕）**显示优先级**：
         *  ① 本次在详情页点过的服务端轨道
         *  ② 记忆 == "off" / 本次选了 -1 → 关闭
         *  ③ 记忆命中本地字幕 → 「本地 · 文件名」
         *  ④ 记忆命中服务端字幕 → 它的标题
         *  ⑤ 服务端默认字幕
         *  ⑥ 服务端没有但本地有 → 第一条本地
         *  ⑦ 两边都没有 → 「无字幕」
         */
        val shownSub = when {
            selectedSubtitleIndex == -1 -> null
            selectedSubtitleIndex != null -> subs.firstOrNull { it.index == selectedSubtitleIndex }
            else -> currentSub
        }
        val savedLocal = savedPick?.takeIf { it.startsWith("local:") }?.removePrefix("local:")
        val shownLocal = savedLocal?.let { name -> localSubs.firstOrNull { it.name == name } }
            ?: localSubs.firstOrNull().takeIf { savedPick == null && subs.isEmpty() }
        val hasAnySub = subs.isNotEmpty() || localSubs.isNotEmpty()
        /**
         * 2026-12-05（勾选错乱）**以 savedPick 为准，selectedSubtitleIndex 只当兜底**。
         *
         * 原来的顺序是 selectedSubtitleIndex 优先，而它同时带着「详情页刚点过」和
         * 「服务端默认」两种语义，结果记忆显示「本地 · xxx」、菜单里却勾着「关闭」。
         * 现在：savedPick 存在就完全按它走；只有它为空（这集还没手动选过）才看
         * selectedSubtitleIndex / 服务端默认 / 第一条本地。
         */
        val savedServerSub = savedPick?.takeIf { it.startsWith("server:") }?.let { pick ->
            val idx = pick.removePrefix("server:").toIntOrNull()
            subs.firstOrNull { it.index == idx }
        }
        val subtitleText = when {
            savedPick == "off" -> "关闭"
            shownLocal != null -> "本地 · ${shownLocal.nameWithoutExtension}"
            savedServerSub != null -> savedServerSub.cleanTitle()
            savedPick != null -> "关闭"
            selectedSubtitleIndex == -1 -> "关闭"
            shownSub != null -> shownSub.cleanTitle()
            !hasAnySub -> "无字幕"
            else -> "关闭"
        }
        MediaTechRow(
            icon = Icons.Rounded.Subtitles,
            main = subtitleText,
            sub = null,
            onPanel = onPanel,
            muted = muted,
            expandable = hasAnySub,
            expanded = expanded == 3,
            onClick = if (hasAnySub) { { expanded = if (expanded == 3) 0 else 3 } } else null,
            compact = compact,
            onPositioned = { y, x, w ->
                if (rowYs[3] != y) rowYs = rowYs + (3 to y)
                if (blockX != x) blockX = x
                if (blockW != w) blockW = w
            },
        )
        if (expanded == 3) {
            MediaTechPopup(
                anchorY = rowYs[3] ?: 0f,
                anchorX = blockX,
                width = blockW,
                onDismiss = { expanded = 0 },
            ) {
                /** -1 = 明确关闭字幕（和「没选过」的 null 区分开）。 */
                MediaTechOption(
                    label = "关闭",
                    /**
                     * 2026-12-05：只有真的处于「关闭」时才勾上。
                     * 旧条件 `selectedSubtitleIndex == null && currentSub == null` 在
                     * 「服务端无默认字幕但本地有」的情况下也成立 —— 于是显示本地字幕、
                     * 菜单里却勾着关闭，用户看着就是记忆没生效。
                     */
                    selected = savedPick == "off" ||
                        (savedPick == null && (selectedSubtitleIndex == -1 ||
                            (selectedSubtitleIndex == null && currentSub == null && shownLocal == null))),
                    onPanel = onPanel,
                    onClick = {
                        expanded = 0
                        onSelectSubtitle(-1)
                        localSubPrefs.edit().putString("pick_${item.id}", "off").apply()
                        savedPick = "off"
                    },
                )
                subs.forEach { sub ->
                    MediaTechOption(
                        label = sub.cleanTitle(),
                        selected = savedPick == "server:${sub.index}" ||
                            (savedPick == null && (selectedSubtitleIndex ?: currentSub?.index) == sub.index),
                        onPanel = onPanel,
                        onClick = {
                            expanded = 0
                            onSelectSubtitle(sub.index)
                            localSubPrefs.edit().putString("pick_${item.id}", "server:${sub.index}").apply()
                            savedPick = "server:${sub.index}"
                        },
                    )
                }
                // 2026-12-05：本机下载的字幕也在同一张菜单里，选了就记进记忆
                localSubs.forEach { f ->
                    MediaTechOption(
                        label = "本地 · ${f.nameWithoutExtension}",
                        selected = savedPick == "local:${f.name}",
                        onPanel = onPanel,
                        onClick = {
                            expanded = 0
                            // 本地字幕没有服务端索引，用 Int.MIN_VALUE 作哨兵；播放器侧靠记忆识别
                            onSelectSubtitle(Int.MIN_VALUE)
                            localSubPrefs.edit().putString("pick_${item.id}", "local:${f.name}").apply()
                            savedPick = "local:${f.name}"
                        },
                    )
                }
            }
        }
    }
}

/**
 * 用户口径（2026-11-26）**修「(默认)」重复**。
 *
 * 服务端 `DisplayTitle` 本身就带后缀（实测 `国语 DDP stereo (默认)`），
 * 之前代码又拼了一次 → 「国语 DDP stereo (默认) (默认)」。
 * 这里统一走这个函数：已经有「(默认)」就不再补。
 */
/**
 * 用户口径（2026-11-28，#156）**「入库时间」格式化**。
 *
 * 服务端 `DateCreated` 的原始格式（实测）：
 * ```
 * 2026-11-04T12:17:32.590317+00:00      ← UTC，带 6 位小数秒
 * ```
 * 目标显示：`2026/11/04 20:17`（北京时间，秒不要）。
 *
 * ## 为什么不用 SimpleDateFormat
 *
 * 这个串的小数位是 **6 位**（不是毫秒的 3 位），而且时区是 `+00:00` 而不是 `Z`。
 * `SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss")` 遇到 6 位小数会直接抛
 * `ParseException`，整行就不显示了。
 * `java.time` 的 `OffsetDateTime.parse` 对这两种写法都能吃
 * （minSdk=26，`java.time` 原生可用，不需要 desugaring）。
 *
 * 解析失败返回 null → 这一行整行不渲染（不写「未知」占位）。
 */
internal fun addedAtText(iso: String?): String? {
    val raw = iso?.takeIf { it.isNotBlank() } ?: return null
    return runCatching {
        val utc = java.time.OffsetDateTime.parse(raw)
        val local = utc.atZoneSameInstant(java.time.ZoneId.systemDefault())
        "%04d/%02d/%02d %02d:%02d".format(
            local.year, local.monthValue, local.dayOfMonth, local.hour, local.minute,
        )
    }.getOrNull()
}

internal fun MediaStream.cleanTitle(): String {
    /**
     * 用户口径（2026-11-28，#147/#148/#152）**音频/字幕只留「语言 + 默认」**。
     *
     * 用户原话：
     * ```
     * 「这个音频和字幕这块，因为它太长了，然后我手机太窄……相当于加一个过滤」
     * 「有的括号里边显示的是什么 MOV_TEXT，这个能过滤掉吗，
     *   我的目的是只想让它显示中文简体，然后括号默认」
     * 「因为他有好多好多种」
     * ```
     *
     * ## 数据库实测（media.version_analysis，音频+字幕共 99805 条，240 种 Title）
     *
     * 长这样的一大堆（**它们都不是语言**）：
     * ```
     * 无语言 43401 / （空）5185 / AAC 40 / SRP 27 / MAC 27 / ICE 18 / DOL 12 / DIV 1
     * DTS5.1 14 / DDP5.1 14 / dtsc_51_0 5 / aac_hd2_0 4 / '默认' 25 / Audio Stream 1
     * Microsoft Waveform: CamCapture184dd02_Audio.wav …
     * ```
     * 真正的语言名却带着一堆后缀：
     * ```
     * 国语（台湾普通话）/ 国语（杜比音效）/ 英文（听障）/ 葡萄牙文（巴西）
     * 中英双语特效简体（HDR）/ 中文简体特效（长译·国语）/ 英语（（英国））
     * ```
     *
     * 所以白名单式地「判断整个 Title 是不是语言」一定漏。
     *
     * ## 现在：关键词命中 + 优先级，而不是整串匹配
     *
     * **顺序很重要**（双语优先于单语，简繁优先于笼统的"中文"）：
     * ```
     * 中英双语 → 中英双语   「中英双语特效简体」不能只说"中文"
     * 中文简体 → 中文简体
     * 中文繁体 → 中文繁体
     * 粤语     → 粤语
     * 国语     → 国语
     * 英语/英文 → 英语
     * …其他语言同上
     * ```
     * 一条都命中不了（`无语言`/`AAC`/`Microsoft Waveform…`）→ 退回 `Language` 码；
     * 码也没有 → **空字符串**（用户说「为空的就显示空」，不编造）。
     */
    val t = title

    /** 有顺序的 (关键词, 标准名)，命中最靠前的那个。 */
    val rules = listOf(
        "中英双语" to "中英双语",
        "中文简体" to "中文简体",
        "中文繁体" to "中文繁体",
        "粤语" to "粤语",
        "国语" to "国语",
        "普通话" to "国语",
        "英语" to "英语",
        "英文" to "英语",
        "日语" to "日语",
        "日文" to "日语",
        "韩语" to "韩语",
        "韩文" to "韩语",
        "西班牙语" to "西班牙语",
        "西班牙文" to "西班牙语",
        "法语" to "法语",
        "法文" to "法语",
        "德语" to "德语",
        "德文" to "德语",
        "俄语" to "俄语",
        "俄文" to "俄语",
        "泰语" to "泰语",
        "泰文" to "泰语",
        "葡萄牙语" to "葡萄牙语",
        "葡萄牙文" to "葡萄牙语",
        "意大利语" to "意大利语",
        "意大利文" to "意大利语",
        "越南语" to "越南语",
        "越南文" to "越南语",
        "印度尼西亚文" to "印尼语",
        "印尼语" to "印尼语",
        "波兰语" to "波兰语",
        "波兰文" to "波兰语",
        "土耳其语" to "土耳其语",
        "土耳其文" to "土耳其语",
        "阿拉伯语" to "阿拉伯语",
        "阿拉伯文" to "阿拉伯语",
        "希伯来语" to "希伯来语",
        "希伯来文" to "希伯来语",
        "荷兰语" to "荷兰语",
        "荷兰文" to "荷兰语",
        "瑞典语" to "瑞典语",
        "瑞典文" to "瑞典语",
        "丹麦语" to "丹麦语",
        "丹麦文" to "丹麦语",
        "挪威语" to "挪威语",
        "挪威文" to "挪威语",
        "芬兰语" to "芬兰语",
        "芬兰文" to "芬兰语",
        "希腊语" to "希腊语",
        "希腊文" to "希腊语",
        "匈牙利语" to "匈牙利语",
        "匈牙利文" to "匈牙利语",
        "捷克语" to "捷克语",
        "捷克文" to "捷克语",
        "罗马尼亚文" to "罗马尼亚语",
        "罗马尼亚语" to "罗马尼亚语",
        "乌克兰文" to "乌克兰语",
        "乌克兰语" to "乌克兰语",
        "马来文" to "马来语",
        "马来语" to "马来语",
        "菲律宾文" to "菲律宾语",
        "菲律宾语" to "菲律宾语",
        "印地文" to "印地语",
        "印地语" to "印地语",
        "克罗地亚文" to "克罗地亚语",
        "斯洛伐克文" to "斯洛伐克语",
        "斯洛文尼亚文" to "斯洛文尼亚语",
        "保加利亚文" to "保加利亚语",
        "立陶宛文" to "立陶宛语",
        "拉脱维亚文" to "拉脱维亚语",
        "爱沙尼亚文" to "爱沙尼亚语",
        "加泰罗尼亚文" to "加泰罗尼亚语",
        "巴斯克文" to "巴斯克语",
        "加利西亚文" to "加利西亚语",
        "泰米尔文" to "泰米尔语",
        "泰米尔语" to "泰米尔语",
        "泰卢固文" to "泰卢固语",
        "泰卢固语" to "泰卢固语",
        "马拉雅拉姆文" to "马拉雅拉姆语",
        "卡纳达文" to "卡纳达语",
    )

    val fromTitle = rules.firstOrNull { t.contains(it.first) }?.second

    val fromLang = when (language.lowercase()) {
        "chi", "zh", "zho", "cmn" -> "中文"
        "eng", "en" -> "英语"
        "jpn", "ja" -> "日语"
        "kor", "ko" -> "韩语"
        "yue" -> "粤语"
        "spa", "es" -> "西班牙语"
        "fre", "fra", "fr" -> "法语"
        "ger", "deu", "de" -> "德语"
        "rus", "ru" -> "俄语"
        "tha", "th" -> "泰语"
        "por", "pt" -> "葡萄牙语"
        "ita", "it" -> "意大利语"
        "vie", "vi" -> "越南语"
        "ind", "id" -> "印尼语"
        "pol", "pl" -> "波兰语"
        "tur", "tr" -> "土耳其语"
        "ara", "ar" -> "阿拉伯语"
        "heb", "he" -> "希伯来语"
        "dut", "nld", "nl" -> "荷兰语"
        "swe", "sv" -> "瑞典语"
        "dan", "da" -> "丹麦语"
        "nor", "no" -> "挪威语"
        "fin", "fi" -> "芬兰语"
        "gre", "ell", "el" -> "希腊语"
        "hun", "hu" -> "匈牙利语"
        "cze", "ces", "cs" -> "捷克语"
        "rum", "ron", "ro" -> "罗马尼亚语"
        "ukr", "uk" -> "乌克兰语"
        "may", "msa", "ms" -> "马来语"
        "fil", "tl" -> "菲律宾语"
        "hin", "hi" -> "印地语"
        else -> null
    }

    /**
     * 取不到语言时的兜底。
     *
     * 数据库实测：全部音频+字幕 99805 条里 **48809 条（49%）识别不出语言**，
     * 其中 43401 条 Title=`无语言`、Language=`und`（服务端没识别出来）。
     *
     * 这类**不编造语言名**（不写「未知语言」），但也不留纯空白 ——
     * 三行信息里那一行全空看起来像渲染坏了。
     * 退回**编码名**（`EAC3` / `SUBRIP` / `ASS`），至少能看出这是哪一路流。
     *
     * 用户口径（#149）「为空的就显示空」指的是**不要瞎猜语言**，
     * 不是要一行彻底空着；编码名是服务端真实给的字段，不算编造。
     */
    val base = fromTitle ?: fromLang ?: codec.uppercase().takeIf { it.isNotBlank() } ?: ""
    return when {
        base.isBlank() -> ""
        isDefault -> "$base (默认)"
        else -> base
    }
}

/**
 * 用户口径（2026-11-27，#105）**选项浮层：独立 Popup 窗口，不参与父布局测量**。
 *
 * 为什么不直接在 Column 里叠一层：
 * ```
 * if (expanded == 2) { audios.forEach { MediaTechOption(...) } }
 * ```
 * `MediaTechOption` 是真实布局节点 —— 插进去 Column 就变高，下面的行被推下去，
 * 而整个信息块又贴海报底部 → 视觉上就是「三行往上跳」。
 *
 * `Modifier.offset` 也不行：它只改变**绘制位置**，不改变**测量尺寸**，
 * 父容器照样按放大后的高度测量。
 *
 * 只有 `Popup`（独立 Window）能既脱离测量、又能覆盖在下层之上。
 *
 * @param anchorY 被点那一行的**下沿**在窗口中的 y
 * @param anchorX 信息块的左边缘 x（让浮层左右对齐）
 * @param width   信息块宽度
 */
@Composable
private fun MediaTechPopup(
    anchorY: Float,
    anchorX: Float,
    width: Int,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    /**
     * 用户口径（2026-11-27，#108）**菜单必须紧贴弹出的那一行**。
     *
     * 用户原话：
     * ```
     * 「这个你弹出的框位置也不对呀，不应该挨着那个三行那块吗，谁弹出来的，不应该挨着谁吗」
     * ```
     *
     * 上一版的 bug：`positionInRoot()` 是**根视图**坐标，
     * 而 Popup 的 offset 相对**窗口** —— 差一个状态栏高度，
     * 菜单就飘到屏幕右下角去了。
     *
     * 现在锚点由 `MediaTechRow` 用 `boundsInWindow()` 给出（窗口坐标），
     * 与 Popup 坐标系一致，直接 offset 即可贴住被点那一行的下沿。
     */
    androidx.compose.ui.window.Popup(
        /**
         * `PopupPositionProvider` 是**接口**不是 fun interface，不能用 lambda 构造，
         * 必须 `object : ...` 显式实现 calculatePosition。
         */
        popupPositionProvider = object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset = androidx.compose.ui.unit.IntOffset(
                x = anchorX.toInt().coerceIn(0, (windowSize.width - width).coerceAtLeast(0)),
                y = anchorY.toInt().coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0)),
            )
        },
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(
            focusable = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Column(
            Modifier
                .width(with(density) { width.toDp() })
                .clip(RoundedCornerShape(12.dp))
                /** 浮层必须有不透明底，否则下面几行的文字会透上来。 */
                .background(Color(0xF21A1A1E))
                .padding(vertical = 4.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun MediaTechRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    main: String,
    sub: String?,
    onPanel: Color,
    muted: Color,
    expandable: Boolean,
    expanded: Boolean,
    onClick: (() -> Unit)?,
    compact: Boolean = false,
    /** 记录这一行在窗口里的 y，Popup 要用它锚位置（#105）。 */
    onPositioned: ((Float, Float, Int) -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            /**
             * 把「这一行的下沿」和「区块的 x / 宽」报给调用方，
             * 让选项浮层能精确贴在这一行下面、跟区块左右对齐。
             */
            .then(
                if (onPositioned == null) Modifier
                else Modifier.onGloballyPositioned { c ->
                    /**
                     * 用户口径（#108）**用窗口坐标，不要 positionInRoot()**。
                     *
                     * 上一版用 `positionInRoot()`（根视图坐标），而 Popup 的
                     * offset 走窗口坐标 —— 两套坐标系差一个状态栏高度，
                     * 结果菜单飘到屏幕右下角（用户实测）。
                     *
                     * `boundsInWindow()` 直接给窗口坐标，Popup 用它会刚好贴住。
                     */
                    val b = c.boundsInWindow()
                    onPositioned(b.bottom, b.left, c.size.width)
                }
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = if (compact) 4.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        /**
         * 2026-11-29（#362）**规格三行改成 iOS 排版**。
         *
         * 用户原话：
         * ```
         * 「画绿圈的那个部位感觉不好看，能不能重新设计一下这三行的ui有点ios的感觉，
         *   现在的这个太安卓了，但是功能和显示的文字信息啥的不要动」
         * ```
         *
         * ## 原来为什么显安卓
         * ```
         * · 走 Material typography（bodyMedium / labelSmall），字号与行高由主题决定
         * · 左侧一个实心 Material 图标，尺寸 18dp，与文字基线没对齐
         * · 三行之间没有节奏，主副文字的行高是 Material 的默认值
         * ```
         * ## 现在（iOS 值行语言）
         * ```
         * 左图标 16dp，颜色 #8E8E93（次要灰），与主文字垂直居中对齐
         * 主文字 15sp / 600（Semibold）/ 主色（图上是白）
         * 副文字 13sp / 400 / #8E8E93
         * 行距 2dp，整行垂直 padding 8dp
         * ```
         * **文字内容和条目一项都没动**，只换了字号/字重/颜色/间距。
         */
        Icon(icon, null, Modifier.size(16.dp), tint = muted)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                main,
                fontSize = if (compact) 13.sp else 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = onPanel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Text(
                    sub,
                    fontSize = 13.sp,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (expandable) {
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                null,
                Modifier.size(16.dp),
                tint = muted,
            )
        }
    }
}

@Composable
private fun MediaTechOption(
    label: String,
    selected: Boolean,
    onPanel: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 40.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) onPanel else onPanel.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = onPanel)
    }
}

/**
 * 用户口径（2026-11-26）：章节区只显示这三类标记章节。
 *
 * 服务器把这些标记也放在 Chapters 里（markerType 字段），
 * 正片分段没有 markerType 或为其它值，一律过滤。
 */
private val SKIP_MARKERS = setOf("IntroStart", "IntroEnd", "CreditsStart")


/**
 * 2026-12-05（详情页搜索字幕）**详情页的在线字幕弹窗**。
 *
 * 和播放器里那套搜索共用 [SubtitleSearch]，差别只在落地方式：
 * 这里没有正在播的播放器，所以下载完只做两件事 ——
 * 把文件存进 `filesDir/subtitles/<itemId>/`、把 `pick_<itemId>` 记成 `local:<文件名>`，
 * 然后关弹窗并刷新详情页字幕行，等用户点播放时自动带上。
 */
@Composable
private fun DetailSubtitleSearchDialog(item: Item, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val app = context.applicationContext

    /**
     * 2026-12-05：AV 片名形如 `IPX-212 心跳初体验！…`，整串丢给字幕站一个字都对不上。
     * 统一走 buildDefaultQuery：标题里有番号就只搜番号，没有才拼剧名 + 集号。
     */
    val defaultQuery = remember(item.id) {
        SubtitleSearch.buildDefaultQuery(
            seriesName = item.seriesName,
            title = item.name,
            episodeCode = item.episodeCode,
        )
    }
    var query by remember { mutableStateOf(defaultQuery) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<OnlineSubtitle>>(emptyList()) }
    var working by remember { mutableStateOf<String?>(null) }

    // 时长取片子自己的 runTimeTicks，换算成毫秒
    val videoMs = remember(item.id) {
        (item.mediaSources.firstOrNull()?.runTimeTicks?.takeIf { it > 0 } ?: item.runTimeTicks) / 10_000L
    }

    fun fmt(ms: Long): String {
        val total = (ms / 1000).toInt()
        return "%02d:%02d".format(total / 60, total % 60)
    }

    fun search() {
        busy = true
        error = null
        results = emptyList()
        scope.launch {
            var got = 0
            SubtitleSearch.searchStream(graph.http.external, query).collect { list ->
                got = list.size
                results = list.sortedBy { it.durationMs?.let { d -> kotlin.math.abs(d - videoMs) } ?: Long.MAX_VALUE }
            }
            if (got == 0) error = "四个源都没搜到，换个关键词试试"
            busy = false
        }
    }

    IosAlertDialog(
        title = "搜索字幕",
        message = if (videoMs > 0) "视频时长 ${fmt(videoMs)}" else null,
        confirmText = if (busy) "搜索中…" else "搜索",
        dismissText = "关闭",
        confirmEnabled = !busy && query.isNotBlank(),
        onConfirm = { search() },
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("关键词", fontSize = 13.sp) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
            error?.let {
                Text(it, fontSize = 13.sp, color = iosSecondaryColor(), modifier = Modifier.padding(vertical = 4.dp))
            }
            if (results.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(results.size) { i ->
                        val sub = results[i]
                        val (_, label) = SubtitleSearch.matchScoreLabel(sub.durationMs, videoMs)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = working == null) {
                                    working = sub.id
                                    scope.launch {
                                        val file = runCatching {
                                            xyz.etkn.mobile.player.SubtitleSearchDownloads
                                                .download(app, graph.http.external, sub, item.id)
                                        }.getOrNull()
                                        working = null
                                        if (file != null) {
                                            app.getSharedPreferences("etkn_sub_prefs", android.content.Context.MODE_PRIVATE)
                                                .edit().putString("pick_${item.id}", "local:" + file.name).apply()
                                            onDismiss()
                                        } else {
                                            error = "下载失败，换一条试试"
                                        }
                                    }
                                }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(sub.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${sub.source} · ${sub.format} · ${sub.language}",
                                    fontSize = 11.sp,
                                    color = iosSecondaryColor(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (working == sub.id) {
                                xyz.etkn.mobile.ui.components.EtknLoading(size = 5.dp)
                            } else {
                                Text(label, fontSize = 11.5.sp, color = iosSecondaryColor(), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}


/**
 * 2026-12-05（详情页搜索字幕）**「字幕框 + 放大镜」自绘图标**。
 *
 * 为什么不用 Material 的 Subtitles：下面那行「字幕状态」用的就是它，
 * 一个是动作、一个是状态，摆在同一个页面上会撞车。
 * 这里左上一个圆角框 + 两条短横线（字幕），右下压一个小放大镜，语义一眼就清楚。
 * 线宽和 [ArtworkIconButton] 里其它图标一致（1.7dp），不抢视觉。
 */
@Composable
private fun SubtitleSearchGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val stroke = 1.7.dp.toPx()
        // 字幕外框：左上占 78%，给右下角放大镜留位置
        val boxW = w * 0.74f
        val boxH = w * 0.54f
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.02f, w * 0.10f),
            size = androidx.compose.ui.geometry.Size(boxW, boxH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.09f, w * 0.09f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
        )
        // 框里两条字幕横线（下面那条短一点，像文字行）
        drawLine(tint,
            androidx.compose.ui.geometry.Offset(w * 0.14f, w * 0.28f),
            androidx.compose.ui.geometry.Offset(w * 0.62f, w * 0.28f),
            strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(tint,
            androidx.compose.ui.geometry.Offset(w * 0.14f, w * 0.44f),
            androidx.compose.ui.geometry.Offset(w * 0.44f, w * 0.44f),
            strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        // 右下角放大镜：圆 + 斜柄
        val cx = w * 0.76f
        val cy = w * 0.74f
        val r = w * 0.16f
        drawCircle(tint, radius = r, center = androidx.compose.ui.geometry.Offset(cx, cy),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke))
        drawLine(tint,
            androidx.compose.ui.geometry.Offset(cx + r * 0.72f, cy + r * 0.72f),
            androidx.compose.ui.geometry.Offset(w * 0.99f, w * 0.97f),
            strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}
